CREATE SCHEMA IF NOT EXISTS payables;

CREATE TABLE payables.suppliers (
  id                      uuid        PRIMARY KEY,
  code                    text        NOT NULL UNIQUE,
  name                    text        NOT NULL,
  tin                     text,
  category                text        NOT NULL DEFAULT 'OTHER'
                            CHECK (category IN ('RAW_MATERIAL','ENERGY','PACKAGING','SERVICES','LOGISTICS','SPARES','OTHER')),
  currency                char(3)     NOT NULL DEFAULT 'GHS',
  terms_days              int         NOT NULL DEFAULT 30,
  wht_type                text        NOT NULL DEFAULT 'GOODS' CHECK (wht_type IN ('GOODS','SERVICES','WORKS','EXEMPT')),
  resident                boolean     NOT NULL DEFAULT true,
  vat_registered          boolean     NOT NULL DEFAULT false,
  email                   text,
  phone                   text,
  address                 text,
  bank_name               text,
  bank_account            text,
  momo_number             text,
  default_expense_account text,
  status                  text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','BLOCKED','CLOSED')),
  created_at              timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE payables.goods_received (
  id                uuid          PRIMARY KEY,
  grn_no            text          NOT NULL UNIQUE,
  po_ref            text,
  supplier_id       uuid          NOT NULL REFERENCES payables.suppliers (id),
  received_on       date          NOT NULL,
  currency          char(3)       NOT NULL,
  fx_rate           numeric(18,8) NOT NULL,
  txn_total         numeric(19,2) NOT NULL,
  base_total        numeric(19,2) NOT NULL,
  inventory_account text          NOT NULL,
  lines             jsonb         NOT NULL,
  posted_entry_id   uuid,
  received_by       text,
  created_at        timestamptz   NOT NULL DEFAULT now()
);

CREATE TABLE payables.bills (
  id                  uuid          PRIMARY KEY,
  bill_no             text          NOT NULL UNIQUE,
  supplier_invoice_no text          NOT NULL,
  supplier_id         uuid          NOT NULL REFERENCES payables.suppliers (id),
  bill_date           date          NOT NULL,
  due_date            date          NOT NULL,
  currency            char(3)       NOT NULL,
  fx_rate             numeric(18,8) NOT NULL CHECK (fx_rate > 0),
  subtotal            numeric(19,2) NOT NULL,
  tax_total           numeric(19,2) NOT NULL,
  total               numeric(19,2) NOT NULL CHECK (total > 0),
  wht_rate            numeric(7,4)  NOT NULL DEFAULT 0,
  wht_amount          numeric(19,2) NOT NULL DEFAULT 0,
  wht_withheld        numeric(19,2) NOT NULL DEFAULT 0,
  paid_total          numeric(19,2) NOT NULL DEFAULT 0,
  status              text          NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','POSTED','PART_PAID','PAID','REJECTED','VOID')),
  match_status        text          NOT NULL DEFAULT 'NOT_REQUIRED' CHECK (match_status IN ('NOT_REQUIRED','MATCHED','VARIANCE','NO_GRN')),
  match_notes         text,
  po_ref              text,
  notes               text,
  approval_request_id uuid,
  posted_entry_id     uuid,
  approved_name       text,
  approved_at         timestamptz,
  created_by          text,
  created_name        text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  CHECK (total = subtotal + tax_total),
  CHECK (paid_total <= total)
);
CREATE UNIQUE INDEX ux_bills_supplier_invoice ON payables.bills (supplier_id, supplier_invoice_no) WHERE status <> 'REJECTED';
CREATE INDEX ix_bills_status_due ON payables.bills (status, due_date);

CREATE TABLE payables.bill_lines (
  id           uuid          PRIMARY KEY,
  bill_id      uuid          NOT NULL REFERENCES payables.bills (id),
  line_no      int           NOT NULL,
  description  text          NOT NULL,
  account_code text          NOT NULL,
  grn_no       text,
  sku          text,
  quantity     numeric(19,3) NOT NULL,
  unit_price   numeric(19,4) NOT NULL,
  net_amount   numeric(19,2) NOT NULL,
  tax_code     text,
  tax_amount   numeric(19,2) NOT NULL DEFAULT 0
);
CREATE INDEX ix_bill_lines_grn ON payables.bill_lines (grn_no) WHERE grn_no IS NOT NULL;

CREATE TABLE payables.bill_taxes (
  bill_id       uuid          NOT NULL REFERENCES payables.bills (id),
  component     text          NOT NULL,
  rate          numeric(7,4)  NOT NULL,
  amount        numeric(19,2) NOT NULL,
  input_account text          NOT NULL,
  PRIMARY KEY (bill_id, component)
);

CREATE TABLE payables.payment_runs (
  id                  uuid          PRIMARY KEY,
  run_no              text          NOT NULL UNIQUE,
  run_date            date          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','PROCESSING','COMPLETED','REJECTED')),
  total               numeric(19,2) NOT NULL DEFAULT 0,
  wht_total           numeric(19,2) NOT NULL DEFAULT 0,
  net_total           numeric(19,2) NOT NULL DEFAULT 0,
  approval_request_id uuid,
  approved_name       text,
  approved_at         timestamptz,
  created_by          text,
  created_name        text,
  created_at          timestamptz   NOT NULL DEFAULT now()
);

CREATE TABLE payables.payment_run_items (
  id            uuid          PRIMARY KEY,
  run_id        uuid          NOT NULL REFERENCES payables.payment_runs (id),
  bill_id       uuid          NOT NULL REFERENCES payables.bills (id),
  supplier_id   uuid          NOT NULL REFERENCES payables.suppliers (id),
  currency      char(3)       NOT NULL,
  amount        numeric(19,2) NOT NULL,
  wht_amount    numeric(19,2) NOT NULL,
  net_amount    numeric(19,2) NOT NULL,
  status        text          NOT NULL CHECK (status IN ('PENDING','PAID','FAILED')),
  payout_ref    text,
  paid_at       timestamptz,
  paid_entry_id uuid
);
CREATE INDEX ix_run_items_run ON payables.payment_run_items (run_id);

-- A posted bill keeps its supplier, number and amounts.
CREATE FUNCTION payables.lock_posted_bill() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.status NOT IN ('DRAFT','PENDING_APPROVAL') AND (
       NEW.total IS DISTINCT FROM OLD.total OR NEW.supplier_id IS DISTINCT FROM OLD.supplier_id
    OR NEW.bill_no IS DISTINCT FROM OLD.bill_no OR NEW.fx_rate IS DISTINCT FROM OLD.fx_rate
    OR NEW.currency IS DISTINCT FROM OLD.currency) THEN
    RAISE EXCEPTION 'Bill % is posted and cannot be edited', OLD.bill_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_bills_locked BEFORE UPDATE ON payables.bills FOR EACH ROW EXECUTE FUNCTION payables.lock_posted_bill();
CREATE TRIGGER trg_bills_no_delete BEFORE DELETE ON payables.bills FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
