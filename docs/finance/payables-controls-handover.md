# Payables controls implementation and handover

Audience: Finance/AP officers, the finance manager, executive signatories, and the procurement/inventory developers.

Date: 21 December 2026. Source: `Procurement Module- suggestions.docx` supplied in Downloads.

## Delivery status

The finance implementation extends supplier bills, approvals, supplier tax profiles, settlement, accounting controls and reports. It preserves the existing procurement integration and does not change procurement source code. This is a local delivery; no production deployment or GitHub push forms part of this handover.

Completed in finance: held bills and their resolutions; cumulative receipt quantity matching; purchase price variance and receipt-to-bill FX separation; supplier credit notes; approved supplier advances and application; pre-invoice goods returns; landed-cost allocation; manager-controlled withholding profiles and certificates; distinct manager/executive payment-run signatures; AP manual-journal restrictions; reconciliation and month-end checks; eleven new reports; invoice-pack attachments; supplier-detail and unapplied-advance warnings; outgoing bank matching; tax reconciliation; automatic mapped-stock landed-cost splitting; web workflows and generated API types.

The cross-module requirements listed under “Integration limitations” remain open. This delivery must not be described as completing the entire procurement proposal.

## 1. Bills, matching and exception handling

Navigate to Finance > Payables > Supplier bills. Enter the supplier invoice reference, date, currency/rate and invoice lines. Cite a GRN and material code for receipt-backed lines. A single-material receipt supplies its material code automatically; multi-material receipts require an explicit code. Earlier non-voided/non-rejected bills and recorded returns reduce available receipt quantities. Receipt locks serialize bill reservations against goods returns. A receipt cannot support a bill for another supplier.

The price tolerance defaults to 1% and is configurable under Finance > Settings > Payables. Price or quantity differences outside the allowed match move a bill to ON_HOLD. A held bill cannot be submitted for posting or included in a payment run.

Resolve a hold by one of three routes:

- Void for a corrected invoice: the AP officer enters a reason; the supplier invoice number becomes reusable for the replacement. Posted bills cannot be voided through this route.
- Supplier credit note: enter its reference, net amount and reason. The bill returns to draft; the related credit posts together with the approved bill.
- PO amendment: the finance manager records the amendment reference and justification. The bill returns to draft for the ordinary submit/approve flow. Finance records this reference; it does not amend the procurement PO.

AP submits a draft bill and the finance manager approves it in Finance > Approvals. Approval posts the accounting entry. The bill drawer shows receipt matching, PPV, FX differences, withholding applicability, landed-cost allocation, credit notes and applied advances. The list includes On hold and Void filters. Partial receipt billing remains possible; a receipt appearing on an earlier bill does not disappear from the bill-entry picker.

## 2. Posting and purchase price variance

For receipts already valued, the bill clears the receipt cost from GRNI. The difference caused by the exchange rate moving between receipt and invoice posts to exchange gain/loss; the supplier price difference posts to PPV. Recoverable input tax posts separately and the gross liability posts to AP. For an unpriced receipt, the invoice establishes inventory cost directly; this limitation is described later.

Example: 1,000 units received at USD 50 and GHS 12/USD produce a GHS 600,000 receipt accrual. An invoice at USD 50.40 and GHS 12.50/USD clears GHS 600,000 GRNI, records GHS 25,000 exchange difference and GHS 5,000 price variance, and creates GHS 630,000 AP before input tax.

The added chart accounts are 1150 Advances to suppliers (asset/control), 5050 Purchase price variance (expense), and 6410 Demurrage and abnormal import costs (expense). Ordinary manual journals directly to the AP control account are refused; bills, notes, advances and settlements maintain it.

## 3. Supplier tax profile and exemption documents

Navigate to Payables > Suppliers and open a supplier. The profile displays residence, VAT registration, withholding type, current calculated rate and exemption expiry. The finance manager can edit an existing supplier’s tax profile and record an exemption certificate number and expiry. AP can maintain ordinary contact/payment details; tax controls are locked for existing suppliers. Initial non-exempt supplier setup remains available to AP.

Upload a PDF, JPEG or PNG exemption certificate, up to 3 MB, from the supplier drawer. Files are stored against the supplier and served through authenticated endpoints with private/no-store headers. The profile shows when no attachment exists and warns about expired or soon-expiring certificates.

Configured defaults are goods 3%, works 5%, resident services 7.5%, non-resident services/works 20%, and non-resident physical goods 0%. These values implement the supplied business rules; this report is not a statutory tax opinion. Existing tax settings remain configurable. Rates follow the supplier's withholding type and the global rate settings; since 22 December the finance manager can also set a supplier's own rate (section 13).

A bill’s withholding is calculated for its invoice date. An exemption no longer covers bills dated after its expiry. Previously calculated/posted bills are not retrospectively recalculated on a later payment date. Legacy exemptions without an expiry remain valid until the finance manager updates the profile; they should be reviewed during rollout.

Each bill line has a Withhold checkbox. Leave it checked for applicable fees; clear it for reimbursable duties or other excluded amounts. Withholding remains recognized on settlement under the application’s existing accounting policy, rather than being split out when the invoice first posts. Finance must confirm that timing before production acceptance.

## 4. Supplier credit notes and returns

For an already posted bill, open the bill and select Record credit note. Enter the supplier’s reference, net amount and reason. The note goes to the finance manager for approval. On approval it reduces AP and reverses the associated tax/cost amounts. A pending note prevents the bill being selected for a payment run. The Advances and credits page lists note references, bills, status and amounts.

For goods returned before invoicing, navigate to Payables > Goods received and select Record return. Select the material for a multi-line receipt, enter quantity and reason, then confirm. The quantity cannot exceed what has neither been billed nor returned. For a valued receipt the entry is Dr GRNI / Cr inventory. For an unpriced receipt no financial reversal is posted. Subsequent bills see the reduced available quantity.

The finance return register is an accounting record. It does not update the warehouse’s physical stock movements or replace procurement’s receiving/return authorization. Warehouse/inventory integration must be coordinated with its owner.

## 5. Advances and settlement

Navigate to Payables > Advances and credits > Request advance. Choose an active supplier and enter the amount, purpose and optional PO reference. The request goes to the finance manager for approval. Once approved, a user with PAYMENT_RUN records the actual transfer reference. Payment posts Dr supplier advances / Cr bank using the payment-date exchange rate.

Apply a paid advance from a posted or partly paid bill’s drawer. Only advances in the same supplier and currency are eligible. An application reduces AP and the advance asset, with an FX difference where the carrying rates differ. It stops short of the remaining withholding amount, leaving sufficient balance for the final payment to withhold tax. Bills in open payment runs cannot be changed by applying an advance.

Example: a GHS 10,000 bill with a GHS 1,000 approved credit becomes GHS 9,000 with GHS 270 withholding. Apply a GHS 5,000 paid advance, then settle the remaining GHS 4,000 gross through the run: GHS 3,730 to the supplier and GHS 270 withholding liability.

Unapplied advances produce warnings while preparing a run, in its detail drawer and in the approval summary. They are not automatically applied and do not create a universal supplier-level payment block. AP reviews and applies them from an eligible bill.

## 6. Payment approvals

Prepare a payment run from open, posted bills. Submit it in Payables > Payment runs. The migrated policy requires two different people: a finance manager approver and an executive co-signer. A second finance manager cannot replace the named executive co-signature. The requester cannot sign their own request; one person cannot sign twice. Requests remain pending until the required signatures are complete. Existing authenticator/step-up requirements apply when enabled.

The approvals screen displays signature progress, signer names and the co-signer role. After the first signature, the success message says that signatures remain. Approval-policy editors can configure one to three signatures and an additional role. The payment run becomes payable only after the final required signature. Confirm each actual bank transfer using its reference; confirmation posts the settlement and withholding.

The configured co-signer is the `executive` role. The separate `general_manager`/GM account is not automatically that role. Assign the intended authorized signatory the correct role before rollout; do not assume the account called “gm” qualifies.

## 7. Landed cost and month-end close

Enter freight, duty, clearing or haulage as a supplier-bill line. Select a landed-cost basis: value, weight or quantity. Enter the original GRN numbers, separated by commas. A landed-cost line allocates over those receipts rather than also directly billing one GRN. Receipt value must be available for value-based allocation; weight/quantity can support unpriced receipts. Recoverable tax remains separate. Use expense account 6410 for abnormal demurrage instead of allocating it into inventory.

At posting, mapped receipt materials use their current stock-pool balances to split allocated cost between inventory and cost of sales. The split is stored on each allocation and shown in the bill and landed-cost report. This uses a pooled quantity estimate, rather than lot-specific consumption tracking. Unmapped materials or incompatible units retain inventory allocation. Physical quantities and warehouse weighted-average cost are not changed by this finance posting.

At month end, open Goods received and choose the month. Review the open PPV and choose Close variance as the finance manager. Enter the percentage attributable to inventory still held. The selected portion posts to raw-material inventory and the rest to cost of sales, dated the last day of the month. A zero balance cannot be closed again. A later backdated bill can create another balance requiring close.

The period-close checks block unposted draft/pending bills. Warnings identify held bills, GRNI older than 30 days, expired exemptions, unclosed PPV and sub-ledger differences above GHS 1.00. These warnings require finance review but are not all hard-close blockers. The tie-out excludes FX revaluation journals and their reversals to compare transaction carrying values consistently.

## 8. Reports and navigation

Reports are available under Finance > Reports, with existing print and CSV/Excel export controls retained. Supplier statement requires choosing a supplier; the same filter is included in exports.

- Goods received not invoiced: open valued receipt accruals, grouped into ageing buckets.
- Bills on hold: discrepancy and resolution register.
- Purchase price variance: receipt/bill cost variance and FX difference.
- Landed cost: allocation basis, receipt and allocated value.
- Supplier advances: original paid amount, applied amount and outstanding advance asset.
- Supplier statement: opening balance, bills, payments, approved credits and advance applications with running supplier-currency balance.
- Withholding tax withheld: payment withholding schedule.
- Withholding exemptions: supplier certificate metadata and expiry flags.
- Payables tie-out: AP, supplier advances and GRNI records compared with their ledger controls.

Aged payables, supplier balances and executive payable metrics now subtract approved credits. Banking now suggests and manually matches outgoing statement lines to already-paid supplier bills or advances, checking bank ledger account, currency and exact amount. A payment can be matched once; matching does not post a second payment. The outstanding-supplier-payments report lists unmatched transfers. Tax reconciliation compares input/output schedules and withholding credits with the ledger and contributes a close warning over GHS 1.00. No bank feeds or filing integrations are introduced. Some ageing views use the current settlement state with a selected ageing date rather than reconstructing every historical change; use the dedicated statement and tie-out for transaction-date reconciliation.

## 9. Integration limitations and teammate handover

Procurement ownership remains unchanged. The following need coordination before claiming the full end-to-end proposal is delivered:

- Priced GRNs from all receiving paths: resolved on 22 December (section 13). Store deliveries and weighed loads linked to a priced PO now accrue GRNI at the PO price; procurement bill lines carry the material code.
- Procurement invoice approval: every bill recorded in Procurement waits for the finance manager, like bills entered in Finance (22 December 2026, section 13). The former PAYABLES_PROCUREMENT_BILL_APPROVAL switch is removed. Procurement's invoice list shows the pending and held states.
- Procurement now saves a mismatched invoice On hold with its reasons, and offers Check again and Reject; the Bills on hold report and Procurement's Invoices on hold report cover both sides. Finance does not amend procurement POs when accepting a documented amendment reference.
- Physical returns, warehouse bin movements, per-receipt consumed quantities and weighted-average valuation require inventory-owner integration. Finance returns currently affect payables quantities and GL only.
- Finance implements the mapped-stock landed-cost split. Purchase-order short close/cancellation, blind counts, QC quarantine, receiving approvals and open-PO controls remain with procurement/operations/inventory.
- Invoice packs are implemented: invoice, waybill, weighbridge-ticket and other supporting PDF/JPEG/PNG uploads up to 3 MB. AP can remove a mistaken attachment only while a bill is draft or held; submitted documents stay with the record. Approval summaries state whether an invoice copy is attached.
- A supplier-specific withholding rate is now available (section 13). No retrospective payment-date exemption recalculation or automatic supplier-wide advance block was added.

## 10. Technical delivery and rollout

Database migration V87 adds the new accounts, supplier certificate storage, held/void bill fields, credit totals, bill variance/allocation fields, credit notes, advances/application records, returns, PPV closes and approval signature storage. It updates default supplier-bill/payment-run policies. Existing pending requests retain their captured approval requirements; review them before rollout if two signatures must apply immediately to existing runs.

The API adds supplier profile/certificate endpoints; bill hold/void/credit/advance actions; advance and credit-note reads; receipt return endpoints; PPV read/close; tie-out; and supplierId report/export filtering. The checked-in OpenAPI contract and generated TypeScript schema are refreshed. Finance-manager PAYABLES_MANAGE controls supplier tax management, hold release and PPV close.

For a future authorized release: back up the production database; review existing exemption profiles and pending payment runs; apply the normal application migration process; verify the three new account purposes; confirm the manager and intended executive permissions; review tolerance and the procurement approval switch; run finance acceptance on one receipt-backed bill, hold resolution, advance, credit and two-signature settlement; reconcile AP/GRNI/advances; then coordinate procurement/inventory items above. No push or deployment is authorized by this document.

## 11. Verification evidence

- Backend: offline Maven verify passed, 321 tests, zero failures/errors/skips. This includes 19 payables-controls integration tests, module-boundary verification and the existing procurement suite.
- Frontend/shared packages: TypeScript checks passed. The production Next.js build passed, including both added payables routes.
- Frontend unit tests: 190 passed across 23 files.
- Browser smoke: 10 checks passed using the local stack. Officer and manager opened all four payables screens; officer bill-entry and advance-request dialogs opened; supplier statement selection worked; executive opened Approvals. No browser page errors were reported. Smoke checks opened/cancelled forms and did not execute real transfers.
- Regression coverage includes omitted-SKU quantity reservations, multi-material receipt selection, wrong-supplier receipt rejection, and the mandatory executive co-signature.
- API contract and TypeScript schema regenerated from the local API. Whitespace/diff validation passed.

Browser checks do not certify live-bank integration, physical warehouse stock movement, statutory tax correctness or production behavior. The full unrelated browser end-to-end suite was not run for this change. Production acceptance remains necessary after an authorized release.


## 12. Final control additions — 21 December 2026

Supplier checks flag missing TIN/payment details and missing, expired or soon-expiring exemption dates at bill entry and in bill review. These are review warnings. Invoice packs have authenticated upload/view endpoints and audited removal; they are available to approvers from the bill drawer.

Outgoing bank matches can contain multiple existing payments or advances, require an exact sum and the same bank ledger account/currency, and prevent duplicate matching. The manual picker covers payments from 90 days before to 7 days after the statement date. Matching never initiates a transfer. Debit-only CSV files are accepted. Unmatched money-out lines also appear on the month-close checklist.

Tax reconciliation independently compares posted tax controls with transaction schedules. WHT uses the stored payment-day rate, including a migration backfill from existing bank journal lines. WHT reconciliation compares liability credits raised, excluding remittance debits; input/output tax compares net movements. Credit notes reduce return input tax. Differences above GHS 1.00 produce review warnings.

Landed-cost allocation uses the current mapped material stock pool at posting. A GHS 1,000 cost for a pool 40% on hand produces GHS 400 inventory and GHS 600 cost of sales. Unmapped receipt material retains inventory treatment; no physical stock or weighted-average master valuation is changed.

V88 adds bill document storage, bank-payment match records, landed-cost posting splits and the supplier-payment FX rate. The generated OpenAPI contract and client include the additions. Browser checks cover the invoice pack, supplier warnings, new reports and money-out picker on desktop/mobile; backend tests cover documents locking, warning summaries, duplicate/currency matching, payment-day WHT and stock/COGS allocation.

## 13. Additions — 22 December 2026

**The finance manager approves every invoice before it posts.** A bill Procurement matched to its order and delivery is created as Pending approval and posts only when the finance manager approves it in Finance → Approvals, exactly like a bill entered in Finance; a mismatch is still saved On hold. The `PAYABLES_PROCUREMENT_BILL_APPROVAL` switch that let matched bills post at once is removed, so no setting can bypass the approval.

**Weighed loads accrue on arrival.** When Procurement links a weighbridge ticket to a priced PO line in tonnes (automatically for a booked truck, or by Link ticket), Finance values that load's goods received note, GRN-<ticket no>, at the PO price per tonne: Dr raw materials / Cr GRNI, dated the day it was weighed. The supplier's bill then clears GRNI, with any price difference to PPV and any exchange difference to FX gain/loss, as for store deliveries. A load that is voided, unlinked, already on a bill or partly returned is left unpriced and is valued by its bill as before.

**A supplier's own withholding rate.** Payables → Suppliers → Edit → Tax and compliance → Own rate (%). Only the finance manager sets or clears it (0% to 30%, up to two decimals). Blank means the rate for the supplier's withholding type. A valid GRA exemption still means nothing is withheld; after it expires, the supplier's own rate applies. The supplier shows "Withholding at X% for this supplier, set by the finance manager" on bill entry.

**Import relief tax code.** Bill lines can use RELIEF, Import relief (0%), for imports under a GRA import relief licence (VAT Act 2025, Third Schedule): no VAT, NHIL or GETFund. A bill with a relief line needs the licence number (3 to 60 characters); it is shown in the bill details. The VAT return adds a memo line with the value of relieved imports in the period and their licence numbers. Duties and levies on those imports still go through landed cost.

Database migration V93 adds the supplier rate, the RELIEF tax code and the bill's licence number. API and web types are regenerated.

