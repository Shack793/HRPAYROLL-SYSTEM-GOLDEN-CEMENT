CREATE SCHEMA IF NOT EXISTS billing;

-- What other modules report for billing. A source line is recorded once (the unique key), so a
-- re-sent delivery note never bills twice.
CREATE TABLE billing.billable_items (
  id                  uuid          PRIMARY KEY,
  source_module       text          NOT NULL,
  source_type         text          NOT NULL,
  source_ref          text          NOT NULL,
  line_no             int           NOT NULL,
  occurred_at         timestamptz   NOT NULL,
  delivery_date       date          NOT NULL,
  customer_id         uuid          NOT NULL REFERENCES customers.customers (id),
  order_ref           text,
  sku                 text          NOT NULL REFERENCES pricing.products (sku),
  description         text,
  quantity            numeric(19,3) NOT NULL CHECK (quantity > 0),
  uom                 text          NOT NULL,
  tonnes              numeric(19,3),
  net_kg              numeric(19,3),
  vehicle             text,
  weighbridge_ticket  text,
  unit_price_override numeric(19,4),
  estimated_net       numeric(19,2),
  estimated_total     numeric(19,2),
  price_error         text,
  attributes          jsonb         NOT NULL DEFAULT '{}',
  status              text          NOT NULL CHECK (status IN ('UNBILLED','ON_DRAFT','INVOICED','CANCELLED')),
  invoice_id          uuid,
  received_by         text,
  received_at         timestamptz   NOT NULL DEFAULT now(),
  UNIQUE (source_module, source_type, source_ref, line_no)
);
CREATE INDEX ix_items_status_date ON billing.billable_items (status, delivery_date);
CREATE INDEX ix_items_customer ON billing.billable_items (customer_id, status);
CREATE INDEX ix_items_order ON billing.billable_items (order_ref) WHERE order_ref IS NOT NULL;

CREATE TABLE billing.billing_runs (
  id             uuid          PRIMARY KEY,
  run_no         text          NOT NULL UNIQUE,
  date_from      date,
  date_to        date          NOT NULL,
  scope          jsonb,
  status         text          NOT NULL CHECK (status IN ('RUNNING','COMPLETED','FAILED')),
  drafts_created int,
  items_billed   int,
  total          numeric(19,2),
  exceptions     jsonb,
  created_by     text,
  created_name   text,
  created_at     timestamptz   NOT NULL DEFAULT now(),
  finished_at    timestamptz
);

CREATE TABLE billing.invoices (
  id                 uuid          PRIMARY KEY,
  invoice_no         text          UNIQUE,
  kind               text          NOT NULL CHECK (kind IN ('INVOICE','DEBIT_NOTE','PROFORMA')),
  customer_id        uuid          NOT NULL REFERENCES customers.customers (id),
  billing_policy     text,
  group_key          text,
  order_ref          text,
  bill_date          date          NOT NULL,
  invoice_date       date,
  due_date           date,
  valid_until        date,
  currency           char(3)       NOT NULL DEFAULT 'GHS',
  subtotal           numeric(19,2) NOT NULL DEFAULT 0,
  tax_total          numeric(19,2) NOT NULL DEFAULT 0,
  total              numeric(19,2) NOT NULL DEFAULT 0,
  paid_total         numeric(19,2) NOT NULL DEFAULT 0 CHECK (paid_total >= 0),
  credited_total     numeric(19,2) NOT NULL DEFAULT 0 CHECK (credited_total >= 0),
  written_off_total  numeric(19,2) NOT NULL DEFAULT 0 CHECK (written_off_total >= 0),
  status             text          NOT NULL CHECK (status IN ('DRAFT','ISSUED','PART_PAID','PAID','CREDITED','WRITTEN_OFF',
                                                            'VOID','DISCARDED','OPEN','CANCELLED','EXPIRED')),
  billing_run_id     uuid REFERENCES billing.billing_runs (id),
  related_invoice_id uuid REFERENCES billing.invoices (id),
  notes              text,
  verify_token       char(32)      UNIQUE,
  evat_status        text          NOT NULL DEFAULT 'NOT_REQUIRED' CHECK (evat_status IN ('NOT_REQUIRED','PENDING','SIGNED','FAILED')),
  evat_reference     text,
  evat_signature     text,
  evat_qr            text,
  evat_signed_at     timestamptz,
  evat_error         text,
  document_id        uuid,
  posted_entry_id    uuid,
  cogs_entry_id      uuid,
  created_by         text,
  created_name       text,
  created_at         timestamptz   NOT NULL DEFAULT now(),
  issued_by          text,
  issued_name        text,
  issued_at          timestamptz,
  version            int           NOT NULL DEFAULT 0,
  CHECK (total = subtotal + tax_total),
  CHECK (paid_total + credited_total + written_off_total <= total),
  CHECK (status = 'DRAFT' OR status = 'DISCARDED' OR invoice_no IS NOT NULL)
);
CREATE INDEX ix_invoices_customer ON billing.invoices (customer_id, status);
CREATE INDEX ix_invoices_status_due ON billing.invoices (status, due_date);
CREATE INDEX ix_invoices_date ON billing.invoices (invoice_date);

CREATE TABLE billing.invoice_lines (
  id               uuid          PRIMARY KEY,
  invoice_id       uuid          NOT NULL REFERENCES billing.invoices (id),
  line_no          int           NOT NULL,
  billable_item_id uuid REFERENCES billing.billable_items (id),
  active_item_id   uuid,
  sku              text,
  description      text          NOT NULL,
  quantity         numeric(19,3) NOT NULL,
  uom              text          NOT NULL,
  tonnes           numeric(19,3),
  unit_price       numeric(19,4) NOT NULL,
  net_amount       numeric(19,2) NOT NULL,
  tax_code         text,
  tax_amount       numeric(19,2) NOT NULL DEFAULT 0,
  line_total       numeric(19,2) NOT NULL,
  revenue_account  text          NOT NULL,
  source_ref       text,
  order_ref        text,
  delivery_date    date,
  UNIQUE (invoice_id, line_no)
);
-- A delivery line is on at most one live invoice: this index is the "never billed twice" guarantee.
CREATE UNIQUE INDEX ux_lines_active_item ON billing.invoice_lines (active_item_id) WHERE active_item_id IS NOT NULL;
CREATE INDEX ix_lines_invoice ON billing.invoice_lines (invoice_id);

CREATE TABLE billing.invoice_taxes (
  invoice_id     uuid          NOT NULL REFERENCES billing.invoices (id),
  component      text          NOT NULL,
  rate           numeric(7,4)  NOT NULL,
  base           numeric(19,2) NOT NULL,
  amount         numeric(19,2) NOT NULL,
  output_account text          NOT NULL,
  PRIMARY KEY (invoice_id, component)
);

-- An issued document is locked: number, date, customer and amounts never change.
CREATE FUNCTION billing.lock_issued_invoice() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.status NOT IN ('DRAFT') AND (
       NEW.subtotal IS DISTINCT FROM OLD.subtotal OR NEW.tax_total IS DISTINCT FROM OLD.tax_total
    OR NEW.total IS DISTINCT FROM OLD.total OR NEW.customer_id IS DISTINCT FROM OLD.customer_id
    OR NEW.invoice_no IS DISTINCT FROM OLD.invoice_no OR NEW.invoice_date IS DISTINCT FROM OLD.invoice_date
    OR NEW.kind IS DISTINCT FROM OLD.kind OR NEW.currency IS DISTINCT FROM OLD.currency) THEN
    RAISE EXCEPTION 'Invoice % is issued and cannot be edited; correct it with a credit or debit note', OLD.invoice_no
      USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status IN ('VOID','DISCARDED','CANCELLED') AND NEW.status IS DISTINCT FROM OLD.status THEN
    RAISE EXCEPTION 'Invoice % is % and cannot change status', coalesce(OLD.invoice_no, OLD.id::text), lower(OLD.status)
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_invoices_locked BEFORE UPDATE ON billing.invoices FOR EACH ROW EXECUTE FUNCTION billing.lock_issued_invoice();
CREATE TRIGGER trg_invoices_no_delete BEFORE DELETE ON billing.invoices FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();

-- Lines of an issued invoice are frozen, except that voiding or discarding releases their delivery.
CREATE FUNCTION billing.lock_issued_lines() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE parent_status text;
BEGIN
  SELECT status INTO parent_status FROM billing.invoices WHERE id = OLD.invoice_id;
  IF TG_OP = 'DELETE' THEN
    IF parent_status <> 'DRAFT' THEN
      RAISE EXCEPTION 'Lines of an issued invoice cannot be removed' USING ERRCODE = 'P0001';
    END IF;
    RETURN OLD;
  END IF;
  IF parent_status <> 'DRAFT' AND (ROW(NEW.*) IS DISTINCT FROM ROW(OLD.*))
     AND NOT (NEW.active_item_id IS NULL AND (ROW(NEW.id, NEW.invoice_id, NEW.line_no, NEW.net_amount, NEW.tax_amount, NEW.line_total, NEW.description)
              IS NOT DISTINCT FROM ROW(OLD.id, OLD.invoice_id, OLD.line_no, OLD.net_amount, OLD.tax_amount, OLD.line_total, OLD.description))) THEN
    RAISE EXCEPTION 'Lines of an issued invoice cannot be edited' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_lines_locked BEFORE UPDATE OR DELETE ON billing.invoice_lines FOR EACH ROW EXECUTE FUNCTION billing.lock_issued_lines();
