# Distributor order, invoice and verified-payment flow

## Operational sequence

1. The distributor (or their assigned sales officer) submits an order. A stored **pro-forma invoice PDF** is generated in that transaction and appears on the order and under **Account → Invoices → Order pro-forma invoices**. A draft does not create a payable document. Changes/resubmission and repricing refresh the PDF; previous document versions remain on record.
2. The distributor reports their bank transfer/deposit or mobile-money payment with amount, reference, date and optional evidence. This creates a payment notice only: no receipt, ledger posting, approval or loading authorisation.
3. The cashier opens **Payment notices → Found**, compares it with the bank/provider statement and confirms the actual amount and payment method. Mobile money requires its actual provider. A difference from the reported amount requires a note. **Verify & post receipt** records a real receipt, or reuses the matching already-posted receipt instead of posting twice.
4. The receipt, notice link, verification actor/time, audit and immediate order-funding check commit together. The distributor sees the verified amount and receipt number. A notice cannot be labelled Not found after it has posted money; reversals use the existing controlled receipt-reversal process.
5. Sales Manager approval and sufficient cleared funds are both required for upfront-payment orders. Either verification or manager approval may happen first. Before approval, received funds are earmarked for the intended order; they cannot fund another order. Partial funding remains reserved while the order waits for the remainder. Rejecting, returning, changing or cancelling an order releases/rechecks that reservation; it does not automatically refund the customer.
6. Once approved and fully funded, loading slips are issued. Gate/weigh-in and dispatch recheck live funds and account holds. A confirmation label does not permit loading if cleared deposits have since been reversed or are no longer available.
7. The sales officer sends the confirmed order for loading once every slip has a truck, then marks it loaded: the trucks leave for delivery, the invoice is issued, and the distributor confirms receipt in the portal.
8. Actual dispatch creates billable delivery facts. The **final invoice** follows billing policy/settings; the pro-forma creates neither receivables nor revenue and cannot double-bill the cement. The existing automatic cash/prepaid invoicing setting also covers explicitly prepaid sales loads for credit-account customers. Cleared deposits settle those final invoices, including the eligible prepaid portions of mixed account invoices.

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

The response includes status, receipt_id, receipt_no, verified_amount, check_note, order_status and credit_message. CONFIRMED means the payment verification committed, not necessarily that the order is ready: partial funds, outstanding approval or an account hold can still prevent loading.

`GET /api/v1/portal/proformas` returns only the signed-in distributor's submitted orders, newest first (up to 200). Their authorised order PDF remains at `GET /api/v1/portal/orders/{id}/pdf`. The portal's normal tax invoices and receipts remain in their existing account endpoints.

## Duplicate and legacy handling

Repeated notice submissions for the same active reference/order/amount/date return the existing notice. Repeated and simultaneous cashier confirmations return the same posted receipt. The central receipt service also serialises payment-ID retries, rejects reuse of a payment ID with different customer/amount/method/reference details, and checks references without case differences creating another posting. Bank transfer/deposit references are grouped together; mobile-money references are a separate group. A reference cannot verify a second notice/order, and retries cannot post a second receipt. A single genuine overpayment remains customer credit for later orders rather than a second payment notice.

Migration V28 adds receipt links and verification evidence without treating historical Found labels as financial proof. Old Found notices lacking a receipt show **Complete verification**: accounts must reconcile them against an existing receipt or complete verified posting. Historic financial records are not reset. If duplicate legacy references/receipts need reconciliation, the API refuses to guess.

A receipt recorded manually elsewhere may already be allocated to other invoices. Linking it proves that money was received; it does not manufacture fresh available funds. The order remains on hold if the current cleared balance does not cover it.

## Acceptance checks

- Immediate stored pro-forma, PDF bytes, account listing and isolation from other distributors.
- Reported payment leaves funds/order unchanged until a cashier verifies it.
- Cleared payment before approval, approval before payment, partial payments and funds reserved against the intended order.
- Correct bank/MoMo ledger account, required difference note and explicit receipt linking.
- Replayed/simultaneous Found actions create one receipt; already-posted payments cannot be toggled away.
- Credit-account bank/MoMo orders cannot borrow their credit limit; explicit approved-credit orders still work.
- Dispatch creates one final invoice and applies cleared deposits without charging the pro-forma again.
- A lost/reversed cleared deposit prevents loading/dispatch, despite a previously confirmed order. Approved receipt reversal is shown as Reversed; unused slips are cancelled and an underfunded confirmed order returns to payment hold. A replacement verified payment can issue new slips without reusing old QR codes or unique sequence numbers.
- Distributor and cashier forms work at desktop and phone widths; browser confirmation posts only after the cashier reviews the dialog.

Backend financial tests use finance_test. Browser form tests intercept posting requests, avoiding artificial payments in the local working accounts. No external bank or mobile-money statement verification is automated by this manual-cashier flow; a cashier must actually check the statement before confirming.

## Cross-module consistency

The distributor account uses the same credit-control position as the home/sales views, including active reservations and unbilled exposure; it does not show reserved money as freely available. Receipt numbers, actual received amounts and reversal status are read from the posted finance records. Cancelled slips remain in history; re-approval assigns new unique sequence numbers. The general finance integration suite also checks billing-run deduplication, invoice/receipt allocation, approval controls, balanced journals and ledger/audit immutability.

## Verification and local walkthrough — 30 November 2026

83 backend tests passed, including the full finance/billing suite and the new order-payment cases. Six browser scenarios passed across the distributor portal, cashier form and sales dashboards (the payment scenarios intercept posting to avoid test money in working accounts). Live authenticated reads across five roles and 16 endpoints returned 200. Generated API types and repository type checks passed; local database, API, web, Keycloak and mail services are ready.

- portal: submit an order; find its pro-forma on the order and Account → Invoices; report a genuine test-environment transfer reference.
- salesmanager: approve the order in Order approvals. An upfront-payment order waits if cleared funds are insufficient.
- cashier: open Payment notices; check the statement and choose Found → Verify & post receipt. Partial amounts stay on payment hold; a sufficient verified receipt continues an already-approved order.
- salesofficer: follow the assigned distributor/order, without posting payments or approving orders unless an authorised stand-in applies.
- officer (finance): inspect receipts, final invoices/allocations and account balances after dispatch. Pro-formas are payment documents, not an additional receivable/revenue charge.

Cashier verification remains a real operational check against the bank/provider statement. The tests do not certify external bank, mobile-money, scale or E-VAT connections.
