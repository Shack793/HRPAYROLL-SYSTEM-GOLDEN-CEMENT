-- Preserve an invoice whose Finance bill was rejected or voided, and its documents, while allowing a corrected invoice on its deliveries.
-- (An invoice rejected while on hold, V89, frees its number the same way.)
ALTER TABLE procurement.invoices
  ADD COLUMN superseded_at timestamptz,
  ADD COLUMN superseded_by text,
  ADD COLUMN superseded_reason text;
DROP INDEX procurement.ux_procurement_invoices_supplier_no;
CREATE UNIQUE INDEX ux_procurement_invoices_supplier_no
  ON procurement.invoices (supplier_id, lower(invoice_no)) WHERE status <> 'REJECTED' AND superseded_at IS NULL;

-- A mistaken draft batch can release its bills without deleting its audit history.
ALTER TABLE payables.payment_runs DROP CONSTRAINT payment_runs_status_check;
ALTER TABLE payables.payment_runs ADD CONSTRAINT payment_runs_status_check
  CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','PROCESSING','COMPLETED','REJECTED','CANCELLED'));
ALTER TABLE payables.payment_runs ADD COLUMN cancellation_reason text;
