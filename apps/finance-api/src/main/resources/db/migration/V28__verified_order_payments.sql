ALTER TABLE sales.payment_notices
 ADD COLUMN receipt_id uuid REFERENCES receivables.receipts(id),
 ADD COLUMN verified_amount numeric(19,2),
 ADD COLUMN checked_by text, ADD COLUMN checked_name text,
 ADD COLUMN checked_at timestamptz, ADD COLUMN check_note text,
 ADD COLUMN reference_key text,
 ADD COLUMN verified_reference_key text;
UPDATE sales.payment_notices SET reference_key =
 CASE WHEN method='MOMO' THEN 'MOMO:' ELSE 'BANK:' END || upper(trim(reference));
CREATE INDEX idx_payment_notice_reference ON sales.payment_notices(reference_key);
CREATE UNIQUE INDEX uq_verified_notice_reference ON sales.payment_notices(verified_reference_key) WHERE verified_reference_key IS NOT NULL;
CREATE UNIQUE INDEX uq_verified_notice_receipt ON sales.payment_notices(receipt_id) WHERE receipt_id IS NOT NULL;
-- Existing Found labels are not backfilled as verified receipts: a cashier must reconcile them.
