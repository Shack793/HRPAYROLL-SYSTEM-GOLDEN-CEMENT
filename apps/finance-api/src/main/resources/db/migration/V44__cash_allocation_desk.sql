-- Cash allocation desk.
-- Credit applied from the desk is grouped in a batch: one remittance advice for the distributor, one journal, and one
-- thing to undo. Each allocation row also says which receipt's money paid the invoice.

CREATE TABLE receivables.allocation_batches (
  id            uuid          PRIMARY KEY,
  batch_no      text          NOT NULL UNIQUE,
  customer_id   uuid          NOT NULL,
  amount        numeric(19,2) NOT NULL CHECK (amount > 0),
  invoices      int           NOT NULL,
  strategy      text,
  auto          boolean       NOT NULL DEFAULT false,
  entry_id      uuid,
  document_id   uuid,
  verify_token  text,
  created_by    text,
  created_name  text,
  created_at    timestamptz   NOT NULL DEFAULT now(),
  undone_at     timestamptz,
  undone_by     text,
  undone_name   text,
  undo_reason   text,
  undo_entry_id uuid
);
CREATE INDEX ix_alloc_batches_customer ON receivables.allocation_batches (customer_id, created_at DESC);
CREATE INDEX ix_alloc_batches_created ON receivables.allocation_batches (created_at DESC);
COMMENT ON TABLE receivables.allocation_batches IS 'Credit on account applied to invoices in one go from the cash allocation desk (RA- remittance advice).';

ALTER TABLE receivables.allocations
  ADD COLUMN batch_id          uuid REFERENCES receivables.allocation_batches (id),
  ADD COLUMN source_receipt_id uuid REFERENCES receivables.receipts (id);
CREATE INDEX ix_alloc_batch ON receivables.allocations (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX ix_alloc_source ON receivables.allocations (source_receipt_id) WHERE source_receipt_id IS NOT NULL;

-- Distributors whose new credit is applied to their oldest invoices every night.
CREATE TABLE receivables.auto_apply (
  customer_id uuid        PRIMARY KEY,
  enabled     boolean     NOT NULL,
  set_by      text,
  set_name    text,
  set_at      timestamptz NOT NULL DEFAULT now()
);

-- A withholding tax or withholding VAT certificate received on its own, after the payment: it settles part of an
-- invoice with no money moving, so it is a receipt of 0.00 plus the amount withheld.
ALTER TABLE receivables.receipts DROP CONSTRAINT IF EXISTS receipts_method_check;
ALTER TABLE receivables.receipts ADD CONSTRAINT receipts_method_check
  CHECK (method IN ('CASH','BANK_TRANSFER','CHEQUE','MTN_MOMO','TELECEL_CASH','AT_MONEY','CARD','WITHHOLDING'));

-- Undoing credit applied on an earlier day needs a finance supervisor (the same day, the desk undoes it directly).
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'CREDIT_UNAPPLY', 0, NULL, 'finance_supervisor', false,
       'Undoing credit applied to invoices on an earlier day'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'CREDIT_UNAPPLY');
