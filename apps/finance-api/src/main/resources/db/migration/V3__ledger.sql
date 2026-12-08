CREATE SCHEMA IF NOT EXISTS ledger;

CREATE TABLE ledger.accounts (
  code        text        PRIMARY KEY CHECK (code ~ '^[0-9]{3,8}$'),
  name        text        NOT NULL,
  type        text        NOT NULL CHECK (type IN ('ASSET','LIABILITY','EQUITY','REVENUE','EXPENSE')),
  normal_side text        NOT NULL CHECK (normal_side IN ('DEBIT','CREDIT')),
  purpose     text        UNIQUE,
  sage_code   text,
  parent_code text        REFERENCES ledger.accounts (code),
  is_control  boolean     NOT NULL DEFAULT false,
  is_active   boolean     NOT NULL DEFAULT true,
  currency    char(3),
  description text,
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ledger.fiscal_periods (
  period           char(7)     PRIMARY KEY CHECK (period ~ '^[0-9]{4}-[0-9]{2}$'),
  fiscal_year      int         NOT NULL,
  starts_on        date        NOT NULL,
  ends_on          date        NOT NULL,
  status           text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','SOFT_CLOSED','CLOSED')),
  soft_closed_by   text,
  soft_closed_name text,
  soft_closed_at   timestamptz,
  closed_by        text,
  closed_name      text,
  closed_at        timestamptz,
  reopened_by      text,
  reopened_name    text,
  reopened_at      timestamptz,
  note             text
);

CREATE TABLE ledger.journal_entries (
  id           uuid          PRIMARY KEY,
  entry_no     text          NOT NULL UNIQUE,
  entry_date   date          NOT NULL,
  period       char(7)       NOT NULL REFERENCES ledger.fiscal_periods (period),
  source_type  text          NOT NULL,
  source_id    uuid,
  source_no    text,
  memo         text,
  currency     char(3)       NOT NULL DEFAULT 'GHS',
  total        numeric(19,2) NOT NULL CHECK (total > 0),
  reversal_of  uuid          UNIQUE REFERENCES ledger.journal_entries (id),
  created_by   text,
  created_name text,
  created_at   timestamptz   NOT NULL DEFAULT now(),
  CHECK (period = to_char(entry_date, 'YYYY-MM'))
);
CREATE INDEX ix_entries_date ON ledger.journal_entries (entry_date);
CREATE INDEX ix_entries_source ON ledger.journal_entries (source_type, source_id);
CREATE INDEX ix_entries_source_id ON ledger.journal_entries (source_id);

CREATE TABLE ledger.journal_lines (
  id           bigserial     PRIMARY KEY,
  entry_id     uuid          NOT NULL REFERENCES ledger.journal_entries (id),
  line_no      int           NOT NULL,
  entry_date   date          NOT NULL,
  account_code text          NOT NULL REFERENCES ledger.accounts (code),
  debit        numeric(19,2) NOT NULL DEFAULT 0 CHECK (debit >= 0),
  credit       numeric(19,2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
  customer_id  uuid,
  supplier_id  uuid,
  sku          text,
  cost_centre  text,
  memo         text,
  txn_currency char(3),
  txn_amount   numeric(19,2),
  fx_rate      numeric(18,8),
  CHECK (NOT (debit > 0 AND credit > 0)),
  CHECK (debit > 0 OR credit > 0),
  UNIQUE (entry_id, line_no)
);
CREATE INDEX ix_lines_account_date ON ledger.journal_lines (account_code, entry_date);
CREATE INDEX ix_lines_customer ON ledger.journal_lines (customer_id, account_code) WHERE customer_id IS NOT NULL;
CREATE INDEX ix_lines_supplier ON ledger.journal_lines (supplier_id, account_code) WHERE supplier_id IS NOT NULL;
CREATE INDEX ix_lines_date ON ledger.journal_lines (entry_date);

-- Posted entries and lines are permanent. Corrections are new, reversing entries.
CREATE TRIGGER trg_entries_immutable BEFORE UPDATE OR DELETE ON ledger.journal_entries
  FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_lines_immutable BEFORE UPDATE OR DELETE ON ledger.journal_lines
  FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_entries_no_truncate BEFORE TRUNCATE ON ledger.journal_entries
  FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_lines_no_truncate BEFORE TRUNCATE ON ledger.journal_lines
  FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();

-- Nothing posts into a closed month.
CREATE FUNCTION ledger.check_period_open() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM ledger.fiscal_periods WHERE period = NEW.period AND status = 'CLOSED') THEN
    RAISE EXCEPTION 'The month % is closed; post in an open month', NEW.period USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_entries_period_open BEFORE INSERT ON ledger.journal_entries
  FOR EACH ROW EXECUTE FUNCTION ledger.check_period_open();

-- Every entry balances, checked when the transaction commits (after all its lines are in).
CREATE FUNCTION ledger.check_entry_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE entry uuid; d numeric; c numeric; n int; header_total numeric;
BEGIN
  IF TG_TABLE_NAME = 'journal_entries' THEN
    entry := NEW.id;
  ELSE
    entry := NEW.entry_id;
  END IF;
  SELECT coalesce(sum(debit), 0), coalesce(sum(credit), 0), count(*) INTO d, c, n
    FROM ledger.journal_lines WHERE entry_id = entry;
  SELECT total INTO header_total FROM ledger.journal_entries WHERE id = entry;
  IF n < 2 OR d <> c OR d <> header_total THEN
    RAISE EXCEPTION 'Journal entry % does not balance (debits %, credits %, total %)', entry, d, c, header_total
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_entry_balanced AFTER INSERT ON ledger.journal_entries
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger.check_entry_balanced();
CREATE CONSTRAINT TRIGGER trg_lines_balanced AFTER INSERT ON ledger.journal_lines
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger.check_entry_balanced();

-- Lines carry the entry's date (denormalised for fast account and date queries).
CREATE FUNCTION ledger.check_line_date() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.entry_date <> (SELECT entry_date FROM ledger.journal_entries WHERE id = NEW.entry_id) THEN
    RAISE EXCEPTION 'A journal line must carry its entry''s date' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_lines_date BEFORE INSERT ON ledger.journal_lines FOR EACH ROW EXECUTE FUNCTION ledger.check_line_date();

-- Manual journals wait here for approval, then post.
CREATE TABLE ledger.manual_journals (
  id                  uuid          PRIMARY KEY,
  journal_no          text          NOT NULL UNIQUE,
  entry_date          date          NOT NULL,
  memo                text          NOT NULL,
  lines               jsonb         NOT NULL,
  total               numeric(19,2) NOT NULL,
  status              text          NOT NULL CHECK (status IN ('PENDING_APPROVAL','POSTED','REJECTED','CANCELLED')),
  approval_request_id uuid,
  requested_by        text          NOT NULL,
  requested_name      text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  posted_entry_id     uuid REFERENCES ledger.journal_entries (id),
  posted_entry_no     text
);

-- Cedis per unit of foreign currency.
CREATE TABLE ledger.fx_rates (
  currency     char(3)       NOT NULL,
  rate_date    date          NOT NULL,
  rate         numeric(18,8) NOT NULL CHECK (rate > 0),
  source       text,
  created_name text,
  created_at   timestamptz   NOT NULL DEFAULT now(),
  PRIMARY KEY (currency, rate_date)
);
