-- Receipts, invoices and debit notes issued before 23 Dec 2026 take Golden Cement Ghana Ltd's prefix too, so every one
-- reads the same: RCT-2026-000169 becomes GCGL-RCT-2026-000169, INV-2026-000412 becomes GCGL-INV-2026-000412.
-- Only the prefix is added; the count, money, dates and customer stay. These numbers are otherwise locked
-- (trg_receipts_locked, trg_invoices_locked), so each lock is lifted for this one change only and put straight back.
-- Ledger entries keep the number each document was posted with (RCT-…, INV-…): they never change, and share the count.
-- Pro-formas (PF-…) are quotes customers pay against by number, and a distributor's own retailer documents are theirs:
-- both are left as they are.

ALTER TABLE receivables.receipts DISABLE TRIGGER trg_receipts_locked;
UPDATE receivables.receipts SET receipt_no = 'GCGL-' || receipt_no WHERE receipt_no ~ '^RCT-\d{4}-\d{6}$';
ALTER TABLE receivables.receipts ENABLE TRIGGER trg_receipts_locked;

ALTER TABLE billing.invoices DISABLE TRIGGER trg_invoices_locked;
UPDATE billing.invoices SET invoice_no = 'GCGL-' || invoice_no WHERE invoice_no ~ '^(INV|DN)-\d{4}-\d{6}$';
ALTER TABLE billing.invoices ENABLE TRIGGER trg_invoices_locked;

-- Where the invoice number is carried alongside: the truck's loading slip, its weighbridge ticket, and cost of sales.
UPDATE sales.loading_slips   SET invoice_no = 'GCGL-' || invoice_no WHERE invoice_no ~ '^(INV|DN)-\d{4}-\d{6}$';
UPDATE weighbridge.tickets   SET invoice_no = 'GCGL-' || invoice_no WHERE invoice_no ~ '^(INV|DN)-\d{4}-\d{6}$';
UPDATE costing.cogs_lines    SET invoice_no = 'GCGL-' || invoice_no WHERE invoice_no ~ '^(INV|DN)-\d{4}-\d{6}$';
UPDATE costing.cogs_postings SET invoice_no = 'GCGL-' || invoice_no WHERE invoice_no ~ '^(INV|DN)-\d{4}-\d{6}$';
