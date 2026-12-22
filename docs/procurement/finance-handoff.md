# Procurement → Finance handoff

Procurement owns requisitions, supplier quotations, purchase-order approval and issue, and delivery acceptance. Finance records supplier invoices against those orders and accepted deliveries, then manages bill approval, credits, advances, payments and bank reconciliation.

## Walkthrough

1. Sign in as Procurement. Open **Requisitions → Quotes → Purchase orders**. Issue an approved PO before receiving or invoicing it.
2. Book the truck through **Purchase orders → Book supplier delivery**. Share its QR/PDF and have Gate verify and admit the booked truck.
3. Open **Receiving**. Store deliveries record received and rejected quantities; weighbridge deliveries attach by supplier and material. Only accepted, uninvoiced deliveries are offered for invoicing.
4. Sign in as a Finance officer. Open **Payables → Purchase invoices**. Choose the PO, select accepted deliveries, enter the supplier invoice and prices, and attach its scan (required; the supplier needs a TIN on file). Supplier, currency, agreed FX rate, PO reference and material references flow into one linked bill. An invoice that does not match the order is saved **On hold** with its reasons and makes no bill until it is checked again or rejected.
5. Open **Supplier bills** to review the match, approval state and Procurement source. The source links to the original invoice; its attachments remain in Procurement's existing authenticated document store.
6. Finance completes bill approval, any supplier credits or advance applications, payment runs and bank matching through the existing Finance controls. Procurement's recorded invoices show the live Finance bill status, credited amount and remaining balance.

## Controls

- Every supplier bill waits for the finance manager before it posts, including a bill Procurement matched to its order and delivery (decided 22 December 2026; there is no setting to skip it). Recording the invoice creates the bill as Pending approval, and Procurement's screens say it is waiting for Finance approval; the finance manager approves it in Finance → Approvals, which posts it. A mismatch is still saved On hold and never reaches approval. Bills already posted are not changed.
- Supplier invoice uniqueness, delivery locks and cumulative GRN checks prevent duplicate invoices or overbilling accepted receipts.
- Each material retains its SKU when several materials share a GRN.
- A changed supplier tax profile cannot silently create a Finance liability that differs from the matched PO calculation: recording fails atomically with an explanation.
- Procurement users can inspect settlement status without receiving payment or bill-approval authority. Finance document links retain the existing access checks.
- Direct Finance bill entry remains available for non-PO invoices and landed costs. Use **From a purchase order** for Procurement purchases so their delivery reservations and source links remain connected.

## Accounting behavior retained

Priced store receipts create valued Finance GRNs and GRNI accruals at the PO price, cleared by the matched bill. A weighed load is accrued the same way once Procurement links its ticket to a priced order line in tonnes: its GRN (GRN-<ticket>) is valued at the PO price per tonne on the day it was weighed (Dr raw materials / Cr GRNI), and the bill clears it with any price or exchange difference. A load not linked to an order, or already on a bill, stays unpriced and is valued by its bill as before. Spares and service invoices retain Procurement's configured expense-account mapping. Physical returns and amendments continue through the existing operational processes.

## Recovery when a purchase stops moving

- **Rejected or void Procurement invoice:** open **Payables → Purchase invoices → Recorded**, open the original invoice and choose **Release deliveries for replacement**. Give a reason, then return to **To record** and enter the corrected invoice. The original bill, invoice and attachments remain available. Active or posted bills cannot release deliveries this way.
- **Mistaken draft payment batch:** open **Payment runs**, open the draft, and choose **Cancel draft** with a reason. Its bills become available again. A batch already awaiting approval must be withdrawn through its approval request; approved or paid batches cannot use draft cancellation.
- **Bill absent from the payment picker:** check that its bill is posted, has a remaining balance, has no supplier credit awaiting approval, and is not reserved in another active run. The picker now excludes these unavailable bills. If availability changes while preparing a batch, the server rejects the stale selection rather than silently omitting a bill.
- **Waiting for approval:** bill and run details provide **Open approval request**. The decision remains with the authorized approver. Posted bills link to Payment runs for settlement.

Before the explicitly authorized demo completion, the local check on 22 December found four POs with accepted deliveries still awaiting invoice entry, two bills awaiting Finance approval, and four posted bills awaiting payment. These are business steps, not records to auto-approve or mark paid. No live approvals, invoice postings or payments were executed during the recovery checks. Trade payables, advances and GRNI all tied to the ledger with zero differences.


## Demo completion

The user subsequently authorized completing these as demo transactions. Four sample invoices were created, six bills approved, and ten simulated payments completed in PR-2026-000003 with both signatures. The accepted-delivery invoice queue and open-bill queue are now empty; all three payables controls tie out. See [the completion record](finance-demo-completion.md).


## Full-flow verification and team PDF

The final audit added an integration test that follows a raw-material purchase through requisition approval, PO issue, both weighbridge weights, automatic inventory and Procurement receipts, Finance invoice approval, both payment-run signatures, payment confirmation, and bank matching. The bank match is checked to create no second journal.

Weighed loads must now fit the remaining quantity of a matching PO line. Oversized loads remain unlinked for review; manual linking reports the quantity issue. An issued PO with no accepted deliveries is not an invoice candidate. The empty Finance queue now explains the receiving prerequisites and points to Recorded.

In this build a valid raw-material ticket with both weights creates the stock receipt automatically. There is no separate mandatory Warehouse confirmation click. Warehouse monitors stock and the operational receipt.

The shareable 22-page guide is generated by `scripts/render-procurement-finance-guide.py` and saved as `~/Downloads/Golden Cement - Procurement to Finance - Team Workflow Guide - 22 Dec 2026.pdf`. It includes a role map, visual handoffs, receiving branches, Finance steps, recovery paths, local examples, a presenter runbook and glossary. Passwords are excluded.

## Supplier delivery appointments and gate clearance

The normal physical supplier-delivery flow is now **issued PO → supplier appointment → gate verification → booked receipt (GRNI at the PO price) → supplier invoice → posted bill (Finance approval only when the setting requires it) → payment → bank match**. Company collection trips retain the existing fleet appointments process; service acceptance does not require a truck booking.

Procurement opens the PO's **Book supplier delivery** action or **Procurement → Supplier deliveries**. Each appointment reserves one PO line's quantity and records the truck plate, driver name/phone and arrival window. It has a printable QR/PDF reference. Active appointments cannot overbook a line or overlap the same truck's arrival windows.

Gate searches the plate or scans/enters the DAP reference, checks the live booking and admits the booked truck. Admission checks the supplier, driver, truck, PO status and arrival window with a 30-minute timing margin. Cancelled, pending-exception or already-used bookings cannot admit a truck. Unscheduled/out-of-window arrivals need a recorded exception approved by a different GM or operations supervisor; the approval is recorded by name/time and valid for 24 hours.

Completed raw weighings use the booked PO/line, even if older POs for the same supplier/material exist. An unbooked external supplier ticket retains its weights but cannot receive stock under the default policy. An approved late-entry appointment can recover that ticket. Wrong supplier/material or excess booking quantity blocks receipt. Store deliveries select their arrived appointment in Receiving and can exit after that receipt, without fictitious weighing. The appointment completes on gate exit. Cancel unused appointments to release their reserved quantities. PO close/cancel is blocked while appointments remain active.

The invoice read model includes the originating DAP, truck and ticket/GRN; Finance can open that appointment from its source invoice or bill. Earlier records remain readable. The controlled legacy-feed setting is `OPS_SUPPLIER_APPOINTMENTS_REQUIRED`; its production default is **true**. Legacy-focused integration suites explicitly disable it only within their tests and restore it afterward; the new end-to-end tests exercise strict mode.

The team guide now contains **22 pages**, including appointment booking and gate verification before the receiving stages. A clearly labelled UI-verification booking was created on the local Gypsum PO and cancelled after checking its QR/PDF and gate lookup. No gate entry, stock receipt, invoice or payment was made by that UI check.
