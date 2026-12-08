CREATE SCHEMA IF NOT EXISTS costing;

CREATE TABLE costing.production_inputs (
  id          uuid          PRIMARY KEY,
  period      char(7)       NOT NULL,
  sku         text          NOT NULL REFERENCES pricing.products (sku),
  input_type  text          NOT NULL CHECK (input_type IN ('MATERIAL','ENERGY','PACKAGING','LABOUR','OVERHEAD')),
  description text,
  quantity    numeric(19,3),
  uom         text,
  amount      numeric(19,2) NOT NULL,
  source_ref  text          NOT NULL,
  created_by  text,
  created_at  timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_inputs_period ON costing.production_inputs (period, sku);

CREATE TABLE costing.production_output (
  period     char(7)       NOT NULL,
  sku        text          NOT NULL REFERENCES pricing.products (sku),
  tonnes     numeric(19,3) NOT NULL CHECK (tonnes > 0),
  source_ref text,
  entry_id   uuid,
  updated_at timestamptz   NOT NULL DEFAULT now(),
  PRIMARY KEY (period, sku)
);

CREATE TABLE costing.standard_costs (
  id             uuid          NOT NULL,
  period         char(7)       NOT NULL,
  sku            text          NOT NULL,
  tonnes         numeric(19,3) NOT NULL,
  total_cost     numeric(19,2) NOT NULL,
  cost_per_tonne numeric(19,2) NOT NULL,
  components     jsonb         NOT NULL,
  computed_at    timestamptz   NOT NULL DEFAULT now(),
  PRIMARY KEY (period, sku)
);

CREATE TABLE costing.cogs_postings (
  invoice_id        uuid          PRIMARY KEY,
  invoice_no        text,
  customer_id       uuid,
  entry_id          uuid,
  reversed_entry_id uuid,
  tonnes            numeric(19,3) NOT NULL DEFAULT 0,
  amount            numeric(19,2) NOT NULL DEFAULT 0,
  missing_costs     text,
  created_at        timestamptz   NOT NULL DEFAULT now()
);

CREATE SCHEMA IF NOT EXISTS budgets;

CREATE TABLE budgets.budgets (
  id            uuid        PRIMARY KEY,
  fiscal_year   int         NOT NULL,
  name          text        NOT NULL,
  version       int         NOT NULL,
  status        text        NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED')),
  created_by    text,
  created_name  text,
  created_at    timestamptz NOT NULL DEFAULT now(),
  approved_name text,
  approved_at   timestamptz,
  UNIQUE (fiscal_year, version)
);

CREATE TABLE budgets.lines (
  budget_id    uuid          NOT NULL REFERENCES budgets.budgets (id),
  account_code text          NOT NULL REFERENCES ledger.accounts (code),
  period       char(7)       NOT NULL,
  amount       numeric(19,2) NOT NULL,
  PRIMARY KEY (budget_id, account_code, period)
);
