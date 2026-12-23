# Distributor order, invoice and verified-payment flow

## Operational sequence

1. The distributor (or assigned sales officer) submits an order. A stored **pro-forma invoice PDF** appears on the order and under **Order invoices and pro-formas**. It says **please don’t pay yet**. A draft creates no payable document; changes/resubmission and repricing refresh the PDF, preserving previous versions.
2. The **Sales Manager approves first**, confirming the loading date and point. Approval reprints the pro-forma as approved, for the distributor to **pay against**. It stays a pro-forma: it creates no receivable or revenue posting, and the only invoice is made as each truck leaves the plant. An upfront-payment order with insufficient cleared funds shows **Waiting for payment**; the distributor is told to pay against the pro-forma.
3. Only after approval may the distributor report a bank transfer/deposit or mobile-money payment with a locked outstanding amount, the original order payment method, reference, date and mandatory photo/PDF proof. The server rejects pre-approval reports, missing/invalid proof, changed methods and mismatched or stale amounts. Outstanding amounts deduct verified payments, cleared account credit reserved for the order, and notices awaiting verification. Only orders originally using bank transfer or mobile money offer external payment reporting; wallet top-ups and cash collections continue through the cashier’s receipts workflow. The portal hides the payment action when the outstanding amount is covered. Reporting alone creates no receipt or loading authorisation.
4. The cashier reviews the notice against the actual bank/provider statement, verifies amount and method, and posts or links one matching receipt. Differences require a note. Payment verification, receipt link, audit and order-funding check commit together. A pending notice cannot bypass renewed manager approval after the order changes.
5. Partial cleared payments are reserved against the approved order while it waits for the remainder. Once sufficient verified funds cover the order, it becomes **Confirmed** and loading slips are issued. Existing cleared account credit may cover the invoice at approval without another payment. Explicit credit orders retain approved account terms.
6. Each slip gets its truck and driver. In the default weighbridge-controlled flow, gate entry → empty weight on the entry bridge → loading bay → loaded weight on the exit bridge → dispatch and gate exit. Gate/weigh-in and dispatch recheck live funds and account holds.
7. Actual dispatch creates billable delivery facts and the **final tax invoice** under billing settings, based on the dispatched load. The pro-forma charges nothing, so the cement is invoiced once. Cleared deposits settle the final invoices, including eligible prepaid portions of mixed account invoices. The distributor confirms delivery in the portal.

Orders explicitly placed on **CREDIT** retain approved account terms. An ACCOUNT customer choosing BANK_TRANSFER or MOMO must use cleared deposits rather than their credit limit. A credit override cannot replace required prepayment.

## Cashier decision API

`POST /api/v1/sales/payment-notices/{id}` requires RECEIPTS_RECORD permission. Sales Manager/Officer and distributor accounts cannot verify money.

```json
{
  "status": "CONFIRMED",
  "verifiedAmount": "54000.00",
  "receiptMethod": "BANK_TRANSFER",
  "note": "Matched bank statement transaction"
}
```

Use BANK_TRANSFER for bank deposits/transfers, or MTN_MOMO / TELECEL_CASH / AT_MONEY for mobile money. An optional receiptId selects a pre-existing receipt. It must be POSTED for the same customer, method, reference and verified amount. A matching existing receipt is found automatically when unambiguous. A receipt already linked to another notice cannot be reused as a second payment.

```json
{ "status": "NOT_FOUND", "note": "The reference does not appear on the provider statement; please check it." }
```

Not-found decisions require a reason, preserve the notice and notify the distributor. They do not credit the account. A cashier may recheck a not-found notice later. A confirmed receipt cannot be undone through this endpoint.

The response includes status, receipt_id, receipt_no, verified_amount, check_note, order_status and credit_message. CONFIRMED means the payment verification committed, not necessarily that the order is ready: partial funds or an account hold can still prevent loading.

`GET /api/v1/portal/proformas` returns only the signed-in distributor's submitted orders, newest first (up to 200). Their authorised order PDF remains at `GET /api/v1/portal/orders/{id}/pdf`. The portal's normal tax invoices and receipts remain in their existing account endpoints.

## Duplicate and legacy handling

Repeated notice submissions for the same active reference/order/amount/date return the existing notice. Repeated and simultaneous cashier confirmations return the same posted receipt. The central receipt service also serialises payment-ID retries, rejects reuse of a payment ID with different customer/amount/method/reference details, and checks references without case differences creating another posting. Bank transfer/deposit references are grouped together; mobile-money references are a separate group. A reference cannot verify a second notice/order, and retries cannot post a second receipt. A single genuine overpayment remains customer credit for later orders rather than a second payment notice.

Migration V28 adds receipt links and verification evidence without treating historical Found labels as financial proof. Old Found notices lacking a receipt show **Complete verification**: accounts must reconcile them against an existing receipt or complete verified posting. Historic financial records are not reset. If duplicate legacy references/receipts need reconciliation, the API refuses to guess.

A receipt recorded manually elsewhere may already be allocated to other invoices. Linking it proves that money was received; it does not manufacture fresh available funds. The order remains on hold if the current cleared balance does not cover it.

## Acceptance checks

- Immediate stored pro-forma, PDF bytes, account listing and isolation from other distributors.
- Reported payment leaves funds/order unchanged until a cashier verifies it.
- Pre-approval payment reports and cashier posting are blocked; approval keeps the pro-forma, now to pay against; verified partial funds stay reserved against the approved order.
- Correct bank/MoMo ledger account, required difference note and explicit receipt linking.
- Replayed/simultaneous Found actions create one receipt; already-posted payments cannot be toggled away.
- Credit-account bank/MoMo orders cannot borrow their credit limit; explicit approved-credit orders still work.
- Dispatch creates one final invoice and applies cleared deposits without charging the pro-forma again.
- A lost/reversed cleared deposit prevents loading/dispatch, despite a previously confirmed order. Approved receipt reversal is shown as Reversed; unused slips are cancelled and an underfunded confirmed order returns to payment hold. A replacement verified payment can issue new slips without reusing old QR codes or unique sequence numbers.
- Distributor and cashier forms work at desktop and phone widths; browser confirmation posts only after the cashier reviews the dialog.

Backend financial tests use finance_test. Browser form tests intercept posting requests, avoiding artificial payments in the local working accounts. No external bank or mobile-money statement verification is automated by this manual-cashier flow; a cashier must actually check the statement before confirming.

## Cross-module consistency

The distributor account uses the same credit-control position as the home/sales views, including active reservations and unbilled exposure; it does not show reserved money as freely available. Receipt numbers, actual received amounts and reversal status are read from the posted finance records. Cancelled slips remain in history; re-approval assigns new unique sequence numbers. The general finance integration suite also checks billing-run deduplication, invoice/receipt allocation, approval controls, balanced journals and ledger/audit immutability.

## Local walkthrough

Backend integration checks cover approval-first payment reporting, invoice PDFs, account isolation, partial funding, duplicate verification and dispatch billing. Browser payment tests intercept posting to avoid adding test money to working accounts.

- portal: submit an order; find its pro-forma on the order and Account → Invoices; wait for sales manager approval before paying or reporting a transfer reference.
- salesmanager: approve the order in Order approvals. An upfront-payment order waits if cleared funds are insufficient.
- cashier: open Payment notices; check the statement and choose Found → Verify & post receipt. Partial amounts stay on payment hold; a sufficient verified receipt continues an already-approved order.
- salesofficer: follow the assigned distributor/order, without posting payments or approving orders unless an authorised stand-in applies.
- officer (finance): inspect receipts, final invoices/allocations and account balances after dispatch. The approved pro-forma is not an invoice and creates no receivable/revenue charge; the dispatch invoice is the only one.

Cashier verification remains a real operational check against the bank/provider statement. The tests do not certify external bank, mobile-money, scale or E-VAT connections.

## Verification — 6 December 2026

149 backend tests, 31 frontend unit tests and 11 browser scenarios passed. Browser coverage includes approval-first invoice/payment actions, cashier confirmation, statements, gate clearance and the entry/exit weighbridges. The Next.js production build passed with Webpack, including TypeScript checking. PDF integration checks cover the pro-forma-to-invoice transition, retained versions, legacy cached document refresh and cancellation instructions. Migration V54 adds the cached PDF stage without altering financial postings.

Both Downloads flow guides (HTML and PDF) were updated to approval-first sequencing; the PDF remains six A4 pages and every HTML sheet fits without overflow. Cashier payment posting in browser scenarios is intercepted; integration tests use the separate test database.

## Manual loading selection

With weighbridge dispatch switched off, sales staff can select individual trucks or all available trucks in **Mark as loaded**. The API accepts `slipIds`; it rejects empty, duplicate, foreign, held or closed selections. Selected trucks dispatch and bill in one transaction, while unselected trucks remain open. Weighbridge-controlled loading continues per truck at its own bridge.

Verification for the locked payment form and bulk loading: 152 backend tests, 31 frontend unit tests and five browser scenarios passed; repository type checking and API client generation passed. Bank transfer and mobile-money browser checks assert locked amount/method fields, mandatory proof before Send is enabled and attached proof in the request. The bulk loading browser check selects all trucks, deselects/reselects one and verifies both IDs in one request. Backend checks cover amount/method tampering, missing proof, reserved account credit, invalid/duplicate/held batches and unselected trucks remaining open.
