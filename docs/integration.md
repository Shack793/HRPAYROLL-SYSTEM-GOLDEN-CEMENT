# Integrating with Finance & Billing

For the teams building Inventory and weighbridge, Sales, Payments and Products. This guide covers what finance needs from each module, what finance gives back, and how to call it.

The full contract is in [`contracts/openapi.json`](../contracts/openapi.json) (REST) and [`contracts/asyncapi.yaml`](../contracts/asyncapi.yaml) (events). When finance-api is running, interactive docs are at http://localhost:8080/swagger-ui.html.

## The rules

1. **Never read or write the finance database.** Use the API. Finance does not read yours either.
2. **Send an `Idempotency-Key` header on every write** (a UUID you keep with your record). If the call times out, send it again with the same key. You get the first answer back with `Idempotent-Replayed: true`, and nothing is posted twice.
3. **Money is a decimal string in cedis**, such as `"57600.00"`, never a floating-point number. Quantities can be numbers.
4. **Refer to customers by any key you hold**: finance id (UUID), customer code (`CUS-00012`), TIN, or your Sales system id (stored on the customer as `externalRef`).
5. **Errors are RFC 9457 problem documents** with a stable `code` you can branch on, for example `{"status":422,"code":"CUSTOMER_ON_HOLD","detail":"..."}`.

## Getting a token

Each module has a Keycloak client in realm `pms` with only the permissions it needs.

| Client | Secret (local only) | Can call |
|---|---|---|
| `inventory-service` | `inventory-dev-secret` | billable events, deliveries reversed, goods received, production costs, read |
| `sales-service` | `sales-dev-secret` | credit checks, billable events, read |
| `payments-service` | `payments-dev-secret` | payments confirmed, payouts confirmed, read |
| `products-service` | `products-dev-secret` | product sync, read |

```bash
curl -s -X POST http://localhost:8180/realms/pms/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=inventory-service -d client_secret=inventory-dev-secret
```

Use the `access_token` as `Authorization: Bearer <token>`. Tokens last 5 minutes, so cache one and fetch a new one when it is about to expire. Production secrets come from the plant's secret store, never from this file.

## Inventory and weighbridge

**When a truck leaves the weighbridge**, report the delivery. Finance prices it, checks it against the customer's account type, and either bills it at once (cash and prepaid customers) or queues it for the next billing run (account customers).

```bash
curl -X POST http://localhost:8080/api/v1/billable-events \
  -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: 7f1c…" -H "Content-Type: application/json" \
  -d '{
    "source": { "module": "inventory", "type": "DELIVERY_NOTE", "ref": "DN-2026-004366" },
    "occurredAt": "2026-11-24T09:10:00Z",
    "customerRef": "CUS-00001",
    "orderRef": "SO-2026-009001",
    "lines": [ { "sku": "CEM-II-42.5R-50KG", "quantity": 600, "uom": "BAG" } ],
    "weighbridge": { "ticket": "WB-2026-114366", "netKg": 30012.5, "vehicle": "GR 4410-24" }
  }'
```

Answer `202 Accepted`:

```json
{ "billableItemIds": ["01a2…"], "status": "QUEUED_FOR_BILLING", "invoiceId": null, "invoiceNo": null,
  "estimatedTotal": "57600.00", "warnings": [] }
```

`status` is `QUEUED_FOR_BILLING`, `INVOICED` (with `invoiceNo`, for cash and prepaid customers) or `DUPLICATE` (this delivery was already reported; the original items are returned). `source` is unique: the same delivery note is never billed twice, even if it is sent again with a new key. Send `unitPrice` on a line only when the sales order carries an agreed price; otherwise the price list decides.

Other calls:
- **A delivery was cancelled or reversed**: `POST /api/v1/integration/deliveries/reversed` with `{ "module", "type", "ref", "reason" }`. If it is not invoiced yet it is withdrawn; if it is, the answer lists the invoice and finance raises a credit note.
- **Goods received from a supplier** (clinker, gypsum, sacks): `POST /api/v1/integration/goods-received`. Supplier bills are matched against it (three-way match).
- **Monthly production costs**: `POST /api/v1/integration/production-costs` with tonnes produced and inputs (material, energy, packaging, labour, overhead). This sets the standard cost per tonne used for cost of sales.

## Sales

**Before releasing a load on credit**, ask finance. Set `reserve: true` to hold the amount while the truck loads, so two trucks cannot both use the last of the limit.

```bash
curl -X POST http://localhost:8080/api/v1/credit-checks -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{ "customerRef": "CUS-00001", "amount": "57600.00", "orderRef": "SO-2026-009001", "reserve": true, "ttlHours": 12 }'
```

```json
{ "decision": "APPROVED", "customerName": "Tema Depot Distributors", "creditLimit": "3500000.00",
  "exposure": "2231460.04", "available": "1268539.96", "reasons": [], "message": "Approved.",
  "reservationId": "01a2…", "reservationExpiresAt": "2026-11-24T21:10:00Z" }
```

`decision` is `APPROVED` or `HOLD`. On `HOLD`, `reasons` lists why: `ON_HOLD`, `OVERDUE`, `OVER_CREDIT_LIMIT`, `ACCOUNT_BLOCKED`, or `PAYMENT_REQUIRED` for prepaid and cash customers without enough funds. `message` is a sentence you can show the dispatcher. A credit controller can approve a one-off override in finance; the next check for that order then passes with `OVERRIDE_APPLIED`. The reservation is used up when the delivery for that order is billed, or it expires.

- **Look up a customer**: `GET /api/v1/integration/customers/{ref}`.
- **What a customer owes**: `GET /api/v1/integration/customers/{ref}/open-items`.

## Payments

**When a payment is confirmed** (cash till, MoMo callback, bank credit, card), tell finance. It records the receipt, settles invoices (the ones you name, otherwise oldest first) and keeps any surplus as credit on the account.

```bash
curl -X POST http://localhost:8080/api/v1/integration/payments/confirmed -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{ "paymentId": "PAY-0001", "customerRef": "CUS-00001", "method": "MTN_MOMO", "amount": "25000.00",
        "reference": "MP771234567", "payerName": "Tema Depot Distributors", "paidAt": "2026-11-24T09:12:00Z" }'
```

`method` is one of `CASH`, `BANK_TRANSFER`, `CHEQUE`, `MTN_MOMO`, `TELECEL_CASH`, `AT_MONEY`, `CARD`. `paymentId` is your id: a repeat is recognised and nothing is posted twice. If the customer deducted withholding tax, send `whtAmount` and `whtCertificateNo` (and `vatWithheldAmount` with `vatWithholdingCertificateNo` for VAT withholding agents).

**Paying out.** When finance approves a supplier payment or a customer refund, it publishes `payout.requested` or `refund.requested` (see events below). Pay it, then confirm:

`POST /api/v1/integration/payouts/confirmed` with `{ "type": "SUPPLIER" | "REFUND", "id": "<runItemId or refundId>", "payoutRef", "method", "status": "PAID", "paidAt", "amount" }`.

## Products

Products are owned by your module; finance keeps a copy for pricing and revenue accounts. Send every create or change:

```bash
curl -X PUT http://localhost:8080/api/v1/integration/products/CEM-II-42.5R-50KG -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{ "name": "Cement CEM II/A-L 42.5R, 50 kg bag", "category": "CEMENT_BAGGED", "baseUom": "BAG", "kgPerUnit": 50, "active": true }'
```

Categories: `CEMENT_BAGGED`, `CEMENT_BULK`, `SERVICE`, `OTHER`. Prices are set in finance (price lists with approval), not in the product message.

## Events finance publishes

With RabbitMQ enabled (`rabbit` profile), finance publishes to the topic exchange `finance.events`. Bind your own queue to the routing keys you need:

| Routing key | When | Typical consumer |
|---|---|---|
| `invoice.issued` | an invoice is numbered and posted | Sales (mark orders invoiced) |
| `invoice.settled` | an invoice is paid, credited or written off | Sales |
| `invoice.voided` | an issued invoice is voided | Sales, Inventory |
| `receipt.posted` / `receipt.reversed` | money received, or a receipt reversed | Payments |
| `credit-note.approved` | a credit note is posted | Sales |
| `customer.credit-status.changed` | a customer is put on or released from hold | Sales, dispatch |
| `wallet.balance-low` | a prepaid wallet is below its warning level | Sales (call the customer) |
| `payout.requested` / `refund.requested` | approved money to pay out | Payments |

Delivery is at least once, from a transactional outbox: an event is sent if and only if the change committed. Every message has an `eventId`; ignore one you have already handled.

Finance also consumes `payment.confirmed` from the exchange `payments.events` (queue `finance.payment-confirmed`, dead letters to `.dlq`), with the same body as the REST call above. Use whichever suits the Payments module.

## Testing your integration locally

1. Start the stack (see the main README).
2. Get a token for your client as shown above.
3. Make your call, then look at the result in the finance app (http://localhost:3000): unbilled deliveries, receipts, credit desk.
4. Every call is in the audit trail (**Administration → Audit trail**), with your client id.

## Weighbridge and site operations

Every weighing is one ticket, SmartPort-style: the weighbridge software posts it to `POST /api/v1/integration/weighbridge/tickets` under its own number (once with the first weight, again with the second), and Manual entry covers the times it can't. A cement ticket weighs its loading slip in and out, which dispatches and bills the truck or holds it for the sales manager; a receipt puts the net into the raw-material store. Recorded weights never change. The API, the site bridge, the heartbeat and commissioning are in [weighbridge.md](weighbridge.md).


## The order flow, from order to delivery

1. **The distributor orders** in the portal (or their sales officer takes it). A pro-forma invoice is issued at once.
2. **The distributor pays and reports it**; the cashier verifies the payment and posts the receipt.
3. **The sales manager approves** the order. With credit or cleared funds in place it is `CONFIRMED` and one loading slip is issued per truck.
4. **The sales officer sends it for loading** (`POST /api/v1/sales/orders/{id}/send-for-loading`) once every slip has a truck. The order is `LOADING` and the gate admits its trucks from now on.
5. **Plant operations process each truck**: gate admission, tare weighing, loading and gross weighing. Nobody marks a truck loaded: the gross weighing records it loaded, then dispatches and bills it once the checks pass, and the distributor gets a text for each truck that leaves. Exceptions remain on hold for sales follow-up. The order becomes `DISPATCHED` when all its loads are dispatched.
6. **The distributor confirms receipt** in the portal. The order is `DELIVERED`.

The gate and scale require a released loading slip that is paid for: credit orders need an open account, and other orders need cleared payment covering every truck still to leave. Each slip check (`GET /api/v1/integration/loading-slips/{ref}`, and the gate and Manual Entry screens) returns `payment`: method, status (`PAID`, `ON_CREDIT`, `NOT_PAID`, `ON_HOLD`), order total, this truck's value, verified payments and their receipts, payments waiting for the cashier, and any shortfall. The bridge parks a refused weighing with the rejection reason for investigation; operators should resolve the clearance issue before retrying it. Original measured weights remain immutable.

## Distributor order payments

Automatic order pro-formas, cashier verification/receipt posting, payment reservations and dispatch settlement are documented in [order-payment-flow.md](order-payment-flow.md). A distributor payment notice is not proof of received funds.

## Transaction table ordering

Transaction lists default to newest recorded entries first, with stable identifier tie-breakers applied before server pagination. Invoice lists use issue time with creation time as the draft fallback. Statement and account-activity balances are calculated in chronological order, then their on-screen transaction rows are displayed newest first. Allocation rules, background processing, document line order and chronological charts retain their operational ordering.
