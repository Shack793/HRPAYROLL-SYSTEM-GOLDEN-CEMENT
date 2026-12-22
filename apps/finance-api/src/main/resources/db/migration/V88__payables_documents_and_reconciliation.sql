-- ---------------------------------------------------------------- the supplier's documents behind a bill
-- The scanned invoice, the waybill and the weighbridge ticket, kept with the bill for the approver and the auditor.
CREATE TABLE payables.bill_files (
  id            uuid        PRIMARY KEY,
  bill_id       uuid        NOT NULL REFERENCES payables.bills (id),
  kind          text        NOT NULL CHECK (kind IN ('INVOICE','WAYBILL','WEIGHBRIDGE_TICKET','OTHER')),
  file_name     text        NOT NULL,
  content_type  text        NOT NULL,
  size_bytes    int         NOT NULL CHECK (size_bytes > 0),
  content       bytea       NOT NULL,
  uploaded_by   text,
  uploaded_name text,
  uploaded_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_bill_files ON payables.bill_files (bill_id, uploaded_at);

-- ---------------------------------------------------------------- landed cost on goods already used
-- When the bill posts, the share of the goods still in stock keeps its landed cost; the rest goes to cost of sales.
ALTER TABLE payables.landed_cost_allocations
  ADD COLUMN on_hand_share    numeric(9,6) CHECK (on_hand_share BETWEEN 0 AND 1),
  ADD COLUMN to_stock         numeric(19,2),
  ADD COLUMN to_cost_of_sales numeric(19,2);

-- ---------------------------------------------------------------- money out on the bank statement
-- A money-out line is matched to the supplier payments (payment-run items) or the advance it paid.
ALTER TABLE banking.statement_lines
  ADD COLUMN suggested_supplier_id uuid,
  ADD COLUMN payment_ref           text;

CREATE TABLE banking.payment_matches (
  line_id    uuid          NOT NULL REFERENCES banking.statement_lines (id),
  kind       text          NOT NULL CHECK (kind IN ('PAYMENT','ADVANCE')),
  payment_id uuid          NOT NULL,
  amount     numeric(19,2) NOT NULL,
  matched    boolean       NOT NULL DEFAULT false,
  PRIMARY KEY (line_id, kind, payment_id)
);
-- A payment is on one statement line only.
CREATE UNIQUE INDEX ux_payment_matched ON banking.payment_matches (kind, payment_id) WHERE matched;
CREATE INDEX ix_payment_matches ON banking.payment_matches (kind, payment_id);

-- Preserve the payment-day FX rate for the independent withholding schedule and reconciliation.
ALTER TABLE payables.payment_run_items ADD COLUMN payment_fx_rate numeric(18,8) CHECK (payment_fx_rate > 0);
UPDATE payables.payment_run_items i SET payment_fx_rate = (
  SELECT l.fx_rate FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code = l.account_code
  WHERE l.entry_id = i.paid_entry_id AND a.purpose IN ('bank','bank_usd') AND l.credit > 0 LIMIT 1
) WHERE i.status = 'PAID';
