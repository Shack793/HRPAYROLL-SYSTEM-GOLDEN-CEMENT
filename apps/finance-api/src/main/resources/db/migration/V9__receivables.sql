CREATE SCHEMA IF NOT EXISTS receivables;

CREATE TABLE receivables.receipts (
  id                             uuid          PRIMARY KEY,
  receipt_no                     text          NOT NULL UNIQUE,
  customer_id                    uuid          NOT NULL REFERENCES customers.customers (id),
  method                         text          NOT NULL CHECK (method IN ('CASH','BANK_TRANSFER','CHEQUE','MTN_MOMO','TELECEL_CASH','AT_MONEY','CARD')),
  amount                         numeric(19,2) NOT NULL CHECK (amount >= 0),
  wht_amount                     numeric(19,2) NOT NULL DEFAULT 0 CHECK (wht_amount >= 0),
  wht_certificate_no             text,
  vat_withheld_amount            numeric(19,2) NOT NULL DEFAULT 0 CHECK (vat_withheld_amount >= 0),
  vat_withholding_certificate_no text,
  settled_amount                 numeric(19,2) NOT NULL CHECK (settled_amount > 0),
  reference                      text,
  payer_name                     text,
  received_at                    timestamptz   NOT NULL,
  payment_id                     text          UNIQUE,
  ledger_account                 text,
  note                           text,
  status                         text          NOT NULL CHECK (status IN ('POSTED','REVERSED')),
  reversal_reason                text,
  reversed_at                    timestamptz,
  reversal_entry_id              uuid,
  posted_entry_id                uuid,
  document_id                    uuid,
  verify_token                   char(32)      UNIQUE,
  cashier_id                     text,
  cashier_name                   text,
  created_at                     timestamptz   NOT NULL DEFAULT now(),
  CHECK (settled_amount = amount + wht_amount + vat_withheld_amount)
);
CREATE INDEX ix_receipts_customer ON receivables.receipts (customer_id, received_at);
CREATE INDEX ix_receipts_date ON receivables.receipts (received_at);
CREATE UNIQUE INDEX ux_receipts_reference ON receivables.receipts (method, reference) WHERE reference IS NOT NULL AND status = 'POSTED';

-- RECEIPT allocations come from a receipt; DEPOSIT allocations apply earlier customer credit.
CREATE TABLE receivables.allocations (
  id           uuid          PRIMARY KEY,
  receipt_id   uuid REFERENCES receivables.receipts (id),
  invoice_id   uuid          NOT NULL REFERENCES billing.invoices (id),
  customer_id  uuid          NOT NULL,
  kind         text          NOT NULL CHECK (kind IN ('RECEIPT','DEPOSIT')),
  amount       numeric(19,2) NOT NULL CHECK (amount > 0),
  created_by   text,
  created_name text,
  created_at   timestamptz   NOT NULL DEFAULT now(),
  reversed_at  timestamptz,
  CHECK (kind = 'DEPOSIT' OR receipt_id IS NOT NULL)
);
CREATE INDEX ix_alloc_invoice ON receivables.allocations (invoice_id);
CREATE INDEX ix_alloc_receipt ON receivables.allocations (receipt_id);

CREATE TABLE receivables.credit_notes (
  id                  uuid          PRIMARY KEY,
  cn_no               text          UNIQUE,
  invoice_id          uuid          NOT NULL REFERENCES billing.invoices (id),
  customer_id         uuid          NOT NULL REFERENCES customers.customers (id),
  kind                text          NOT NULL CHECK (kind IN ('PARTIAL','FULL','VOID')),
  net_amount          numeric(19,2) NOT NULL,
  tax_amount          numeric(19,2) NOT NULL,
  total               numeric(19,2) NOT NULL CHECK (total > 0),
  tax_split           jsonb         NOT NULL DEFAULT '[]',
  reason              text          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('REQUESTED','APPROVED','REJECTED','CANCELLED')),
  approval_request_id uuid,
  requested_by        text          NOT NULL,
  requested_name      text,
  requested_at        timestamptz   NOT NULL DEFAULT now(),
  decided_by          text,
  decided_name        text,
  decided_at          timestamptz,
  decision_note       text,
  posted_entry_id     uuid,
  document_id         uuid,
  verify_token        char(32)      UNIQUE,
  CHECK (total = net_amount + tax_amount)
);
CREATE INDEX ix_cn_invoice ON receivables.credit_notes (invoice_id);
CREATE INDEX ix_cn_status ON receivables.credit_notes (status);

CREATE TABLE receivables.write_offs (
  id                  uuid          PRIMARY KEY,
  write_off_no        text          UNIQUE,
  invoice_id          uuid          NOT NULL REFERENCES billing.invoices (id),
  customer_id         uuid          NOT NULL REFERENCES customers.customers (id),
  amount              numeric(19,2) NOT NULL CHECK (amount > 0),
  reason              text          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('REQUESTED','APPROVED','REJECTED','CANCELLED')),
  approval_request_id uuid,
  requested_by        text          NOT NULL,
  requested_name      text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  decided_name        text,
  decided_at          timestamptz,
  posted_entry_id     uuid
);

CREATE TABLE receivables.refunds (
  id                  uuid          PRIMARY KEY,
  refund_no           text          UNIQUE,
  customer_id         uuid          NOT NULL REFERENCES customers.customers (id),
  amount              numeric(19,2) NOT NULL CHECK (amount > 0),
  method              text          NOT NULL,
  payee_name          text,
  payee_account       text,
  reason              text          NOT NULL,
  status              text          NOT NULL CHECK (status IN ('REQUESTED','APPROVED','PAID','REJECTED','CANCELLED')),
  approval_request_id uuid,
  requested_by        text          NOT NULL,
  requested_name      text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  decided_name        text,
  decided_at          timestamptz,
  approved_entry_id   uuid,
  payout_ref          text,
  paid_at             timestamptz,
  paid_entry_id       uuid
);

-- Receipts and corrections are records. A receipt's money, customer and number never change;
-- a dishonoured cheque is a reversal (status REVERSED plus a reversing entry), never an edit.
CREATE FUNCTION receivables.lock_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.receipt_no IS DISTINCT FROM OLD.receipt_no OR NEW.customer_id IS DISTINCT FROM OLD.customer_id
     OR NEW.amount IS DISTINCT FROM OLD.amount OR NEW.settled_amount IS DISTINCT FROM OLD.settled_amount
     OR NEW.method IS DISTINCT FROM OLD.method OR NEW.received_at IS DISTINCT FROM OLD.received_at THEN
    RAISE EXCEPTION 'Receipt % cannot be edited; reverse it instead', OLD.receipt_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status = 'REVERSED' AND NEW.status <> 'REVERSED' THEN
    RAISE EXCEPTION 'A reversed receipt stays reversed' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_receipts_locked BEFORE UPDATE ON receivables.receipts FOR EACH ROW EXECUTE FUNCTION receivables.lock_receipt();

CREATE FUNCTION receivables.lock_decided_correction() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.status IN ('APPROVED','REJECTED','CANCELLED','PAID') AND TG_TABLE_NAME <> 'refunds' THEN
    IF NEW.status IS DISTINCT FROM OLD.status OR row_to_json(NEW)::jsonb - 'document_id' IS DISTINCT FROM row_to_json(OLD)::jsonb - 'document_id' THEN
      RAISE EXCEPTION 'A decided % cannot be changed', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_cn_locked BEFORE UPDATE ON receivables.credit_notes FOR EACH ROW EXECUTE FUNCTION receivables.lock_decided_correction();
CREATE TRIGGER trg_wo_locked BEFORE UPDATE ON receivables.write_offs FOR EACH ROW EXECUTE FUNCTION receivables.lock_decided_correction();

CREATE TRIGGER trg_receipts_no_delete BEFORE DELETE ON receivables.receipts FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_alloc_no_delete BEFORE DELETE ON receivables.allocations FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_cn_no_delete BEFORE DELETE ON receivables.credit_notes FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_wo_no_delete BEFORE DELETE ON receivables.write_offs FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_refunds_no_delete BEFORE DELETE ON receivables.refunds FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
