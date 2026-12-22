-- Finance controls from the procurement review (December 2026), on the finance side only:
-- bills held on a match variance, purchase price variance, withholding tax by line with exemption certificates,
-- supplier advances and debit notes, returns before the invoice, landed cost, and two signatures on payment runs.

-- ---------------------------------------------------------------- accounts
INSERT INTO ledger.accounts (code, name, type, normal_side, purpose, pms_code, is_control, currency, description) VALUES
  ('1150', 'Advances to suppliers',                'ASSET',   'DEBIT', 'supplier_advances', '1150', true,  NULL, 'Prepayments to suppliers, cleared against their bills'),
  ('5050', 'Purchase price variance',              'EXPENSE', 'DEBIT', 'ppv',               '5050', false, NULL, 'Bill price against the received cost; closed to cost of sales each month'),
  ('6410', 'Demurrage and abnormal import costs',  'EXPENSE', 'DEBIT', 'demurrage',         '7110', false, NULL, 'Not added to the cost of stock (IAS 2)')
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------- suppliers: withholding exemption
ALTER TABLE payables.suppliers
  ADD COLUMN wht_exempt            boolean NOT NULL DEFAULT false,
  ADD COLUMN wht_exempt_cert_no    text,
  ADD COLUMN wht_exempt_expires_on date;
-- "Exempt" was a withholding type; it is now a flag with a certificate and an expiry date.
UPDATE payables.suppliers SET wht_exempt = true, wht_type = 'GOODS' WHERE wht_type = 'EXEMPT';
ALTER TABLE payables.suppliers DROP CONSTRAINT suppliers_wht_type_check;
ALTER TABLE payables.suppliers ADD CONSTRAINT suppliers_wht_type_check CHECK (wht_type IN ('GOODS','SERVICES','WORKS'));

CREATE TABLE payables.supplier_files (
  id            uuid        PRIMARY KEY,
  supplier_id   uuid        NOT NULL REFERENCES payables.suppliers (id),
  kind          text        NOT NULL CHECK (kind IN ('WHT_EXEMPTION')),
  file_name     text        NOT NULL,
  content_type  text        NOT NULL,
  content       bytea       NOT NULL,
  uploaded_by   text,
  uploaded_name text,
  uploaded_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_supplier_files ON payables.supplier_files (supplier_id, kind, uploaded_at DESC);

-- ---------------------------------------------------------------- bills: hold, void, credits and advances
ALTER TABLE payables.bills DROP CONSTRAINT bills_status_check;
ALTER TABLE payables.bills ADD CONSTRAINT bills_status_check
  CHECK (status IN ('DRAFT','ON_HOLD','PENDING_APPROVAL','POSTED','PART_PAID','PAID','REJECTED','VOID'));
ALTER TABLE payables.bills
  ADD COLUMN credited_total  numeric(19,2) NOT NULL DEFAULT 0,
  ADD COLUMN advance_applied numeric(19,2) NOT NULL DEFAULT 0,
  ADD COLUMN hold_reason     text,
  ADD COLUMN held_at         timestamptz,
  ADD COLUMN release_kind    text CHECK (release_kind IN ('CREDIT_NOTE','PO_AMENDMENT')),
  ADD COLUMN release_ref     text,
  ADD COLUMN release_note    text,
  ADD COLUMN released_by     text,
  ADD COLUMN released_name   text,
  ADD COLUMN released_at     timestamptz,
  ADD COLUMN void_reason     text,
  ADD COLUMN voided_name     text,
  ADD COLUMN voided_at       timestamptz;
ALTER TABLE payables.bills DROP CONSTRAINT bills_check1;
ALTER TABLE payables.bills ADD CONSTRAINT bills_settled_check CHECK (paid_total + credited_total <= total);
-- A voided bill frees its supplier invoice number for the corrected invoice.
DROP INDEX payables.ux_bills_supplier_invoice;
CREATE UNIQUE INDEX ux_bills_supplier_invoice ON payables.bills (supplier_id, supplier_invoice_no) WHERE status NOT IN ('REJECTED','VOID');

ALTER TABLE payables.bill_lines
  ADD COLUMN withhold      boolean       NOT NULL DEFAULT true,
  ADD COLUMN grn_cost      numeric(19,2),
  ADD COLUMN fx_difference numeric(19,2),
  ADD COLUMN ppv           numeric(19,2),
  ADD COLUMN landed_method text CHECK (landed_method IN ('VALUE','WEIGHT','QUANTITY'));
COMMENT ON COLUMN payables.bill_lines.withhold IS 'Withholding tax applies to this line (false for duties and other costs passed on at cost)';
COMMENT ON COLUMN payables.bill_lines.grn_cost IS 'Cedis that clear goods received not invoiced: the received cost of what this line bills';
COMMENT ON COLUMN payables.bill_lines.ppv IS 'Purchase price variance in cedis: bill price against the received cost';
-- Lines already billed against valued receipts cleared their whole amount from GRNI.
UPDATE payables.bill_lines l SET grn_cost = round(l.net_amount * b.fx_rate, 2), fx_difference = 0, ppv = 0
FROM payables.bills b
WHERE b.id = l.bill_id AND l.account_code IN ('grni', (SELECT code FROM ledger.accounts WHERE purpose = 'grni'));

-- A freight, clearing or haulage line spread over the goods it brought in.
CREATE TABLE payables.landed_cost_allocations (
  id                uuid          PRIMARY KEY,
  bill_id           uuid          NOT NULL REFERENCES payables.bills (id),
  line_no           int           NOT NULL,
  grn_no            text          NOT NULL,
  method            text          NOT NULL CHECK (method IN ('VALUE','WEIGHT','QUANTITY')),
  basis             numeric(19,4) NOT NULL,
  share             numeric(9,6)  NOT NULL CHECK (share > 0 AND share <= 1),
  txn_amount        numeric(19,2) NOT NULL,
  base_amount       numeric(19,2) NOT NULL,
  inventory_account text          NOT NULL,
  created_at        timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_landed_bill ON payables.landed_cost_allocations (bill_id);
CREATE INDEX ix_landed_grn ON payables.landed_cost_allocations (grn_no);

-- ---------------------------------------------------------------- supplier credit notes (our debit notes)
CREATE TABLE payables.debit_notes (
  id                  uuid          PRIMARY KEY,
  note_no             text          NOT NULL UNIQUE,
  supplier_id         uuid          NOT NULL REFERENCES payables.suppliers (id),
  bill_id             uuid          NOT NULL REFERENCES payables.bills (id),
  supplier_credit_ref text          NOT NULL,
  note_date           date          NOT NULL,
  currency            char(3)       NOT NULL,
  fx_rate             numeric(18,8) NOT NULL CHECK (fx_rate > 0),
  net_amount          numeric(19,2) NOT NULL CHECK (net_amount > 0),
  tax_amount          numeric(19,2) NOT NULL DEFAULT 0 CHECK (tax_amount >= 0),
  total               numeric(19,2) NOT NULL,
  account_code        text          NOT NULL,
  reason              text          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('WAITING_BILL','PENDING_APPROVAL','POSTED','REJECTED','CANCELLED')),
  approval_request_id uuid,
  posted_entry_id     uuid,
  approved_name       text,
  approved_at         timestamptz,
  created_by          text,
  created_name        text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  CHECK (total = net_amount + tax_amount)
);
CREATE UNIQUE INDEX ux_debit_notes_ref ON payables.debit_notes (supplier_id, supplier_credit_ref) WHERE status NOT IN ('REJECTED','CANCELLED');
CREATE INDEX ix_debit_notes_bill ON payables.debit_notes (bill_id);

-- ---------------------------------------------------------------- supplier advances
CREATE TABLE payables.advances (
  id                  uuid          PRIMARY KEY,
  advance_no          text          NOT NULL UNIQUE,
  supplier_id         uuid          NOT NULL REFERENCES payables.suppliers (id),
  currency            char(3)       NOT NULL,
  amount              numeric(19,2) NOT NULL CHECK (amount > 0),
  fx_rate             numeric(18,8),
  applied_total       numeric(19,2) NOT NULL DEFAULT 0,
  po_ref              text,
  purpose             text          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('PENDING_APPROVAL','APPROVED','PAID','CLOSED','REJECTED')),
  approval_request_id uuid,
  approved_name       text,
  approved_at         timestamptz,
  paid_ref            text,
  paid_at             timestamptz,
  paid_entry_id       uuid,
  paid_name           text,
  created_by          text,
  created_name        text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  CHECK (applied_total <= amount)
);
CREATE INDEX ix_advances_supplier ON payables.advances (supplier_id, status);

CREATE TABLE payables.advance_applications (
  id           uuid          PRIMARY KEY,
  advance_id   uuid          NOT NULL REFERENCES payables.advances (id),
  bill_id      uuid          NOT NULL REFERENCES payables.bills (id),
  amount       numeric(19,2) NOT NULL CHECK (amount > 0),
  base_amount  numeric(19,2) NOT NULL,
  entry_id     uuid          NOT NULL,
  applied_by   text,
  applied_name text,
  applied_at   timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_advance_applications_bill ON payables.advance_applications (bill_id);

-- ---------------------------------------------------------------- goods returned before the invoice
CREATE TABLE payables.grn_returns (
  id           uuid          PRIMARY KEY,
  return_no    text          NOT NULL UNIQUE,
  grn_id       uuid          NOT NULL REFERENCES payables.goods_received (id),
  sku          text,
  quantity     numeric(19,3) NOT NULL CHECK (quantity > 0),
  base_amount  numeric(19,2) NOT NULL DEFAULT 0,
  reason       text          NOT NULL,
  entry_id     uuid,
  created_by   text,
  created_name text,
  created_at   timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_grn_returns_grn ON payables.grn_returns (grn_id);

-- ---------------------------------------------------------------- month-end close of purchase price variance
CREATE TABLE payables.ppv_closes (
  id               uuid          PRIMARY KEY,
  period           char(7)       NOT NULL,
  ppv_total        numeric(19,2) NOT NULL,
  to_inventory     numeric(19,2) NOT NULL DEFAULT 0,
  to_cost_of_sales numeric(19,2) NOT NULL,
  entry_id         uuid          NOT NULL,
  closed_by        text,
  closed_name      text,
  closed_at        timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_ppv_closes_period ON payables.ppv_closes (period);

-- ---------------------------------------------------------------- approvals: more than one signature
ALTER TABLE approvals.policies
  ADD COLUMN approvals_required int NOT NULL DEFAULT 1 CHECK (approvals_required BETWEEN 1 AND 3),
  ADD COLUMN co_signer_role     text;
ALTER TABLE approvals.requests
  ADD COLUMN approvals_required int NOT NULL DEFAULT 1,
  ADD COLUMN co_signer_role     text;
CREATE TABLE approvals.signatures (
  request_id  uuid        NOT NULL REFERENCES approvals.requests (id),
  signer_id   text        NOT NULL,
  signer_name text,
  as_approver boolean     NOT NULL,
  note        text,
  signed_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (request_id, signer_id)
);
CREATE TRIGGER trg_signatures_no_update BEFORE UPDATE ON approvals.signatures FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_signatures_no_delete BEFORE DELETE ON approvals.signatures FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();

-- Supplier payment runs: the finance manager and a second signatory, the general manager.
UPDATE approvals.policies SET approvals_required = 2, co_signer_role = 'executive',
  description = 'Every supplier payment run: the finance manager and a second signatory (the GM)'
WHERE action_type = 'PAYMENT_RUN';
-- Every supplier bill is approved and posted by the finance manager.
UPDATE approvals.policies SET required_role = 'finance_manager', description = 'Supplier bills up to GHS 50,000'
WHERE action_type = 'SUPPLIER_BILL' AND required_role = 'finance_supervisor';
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'SUPPLIER_ADVANCE', 0, NULL, 'finance_manager', true, 'Every advance to a supplier'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'SUPPLIER_ADVANCE');
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'SUPPLIER_DEBIT_NOTE', 0, NULL, 'finance_manager', false, 'Every supplier credit note against a posted bill'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'SUPPLIER_DEBIT_NOTE');
