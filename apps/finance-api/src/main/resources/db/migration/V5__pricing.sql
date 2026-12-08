CREATE SCHEMA IF NOT EXISTS pricing;

-- Product reference, owned by the Products module and synced here (source PRODUCTS) or kept locally.
CREATE TABLE pricing.products (
  sku             text          PRIMARY KEY,
  name            text          NOT NULL,
  category        text          NOT NULL CHECK (category IN ('CEMENT_BAGGED','CEMENT_BULK','SERVICE','OTHER')),
  base_uom        text          NOT NULL CHECK (base_uom IN ('BAG','TONNE','KG','TRIP','EACH')),
  kg_per_unit     numeric(12,3),
  revenue_purpose text          NOT NULL,
  tax_code        text          NOT NULL DEFAULT 'STD',
  active          boolean       NOT NULL DEFAULT true,
  source          text          NOT NULL DEFAULT 'LOCAL',
  updated_at      timestamptz   NOT NULL DEFAULT now()
);

CREATE TABLE pricing.tax_codes (
  code        text    PRIMARY KEY,
  name        text    NOT NULL,
  description text,
  active      boolean NOT NULL DEFAULT true
);

CREATE TABLE pricing.tax_components (
  tax_code       text         NOT NULL REFERENCES pricing.tax_codes (code),
  seq            int          NOT NULL,
  component      text         NOT NULL,
  rate           numeric(7,4) NOT NULL CHECK (rate >= 0),
  compound       boolean      NOT NULL DEFAULT false,
  output_purpose text         NOT NULL,
  input_purpose  text,
  PRIMARY KEY (tax_code, seq)
);

CREATE TABLE pricing.price_lists (
  id           uuid        PRIMARY KEY,
  code         text        NOT NULL UNIQUE,
  name         text        NOT NULL,
  currency     char(3)     NOT NULL DEFAULT 'GHS',
  segment      text,
  customer_id  uuid        REFERENCES customers.customers (id),
  priority     int         NOT NULL DEFAULT 0,
  status       text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
  created_name text,
  created_at   timestamptz NOT NULL DEFAULT now()
);

-- One price per list, product, unit and volume tier on any day: the database refuses overlaps.
CREATE TABLE pricing.price_list_items (
  id            uuid          PRIMARY KEY,
  price_list_id uuid          NOT NULL REFERENCES pricing.price_lists (id),
  sku           text          NOT NULL REFERENCES pricing.products (sku),
  uom           text          NOT NULL,
  min_qty       numeric(19,3) NOT NULL DEFAULT 0,
  unit_price    numeric(19,4) NOT NULL CHECK (unit_price > 0),
  tax_code      text          REFERENCES pricing.tax_codes (code),
  valid_from    date          NOT NULL,
  valid_to      date,
  CHECK (valid_to IS NULL OR valid_to >= valid_from),
  EXCLUDE USING gist (
    price_list_id WITH =, sku WITH =, uom WITH =, min_qty WITH =,
    daterange(valid_from, coalesce(valid_to, 'infinity'::date), '[]') WITH &&)
);
CREATE INDEX ix_price_items_lookup ON pricing.price_list_items (sku, uom, valid_from);

CREATE TABLE pricing.price_changes (
  id                  uuid        PRIMARY KEY,
  change_no           text        NOT NULL UNIQUE,
  price_list_id       uuid        NOT NULL REFERENCES pricing.price_lists (id),
  effective_from      date        NOT NULL,
  items               jsonb       NOT NULL,
  reason              text,
  status              text        NOT NULL CHECK (status IN ('PENDING_APPROVAL','APPLIED','REJECTED','CANCELLED')),
  approval_request_id uuid,
  requested_by        text,
  requested_name      text,
  created_at          timestamptz NOT NULL DEFAULT now()
);

-- Ghana tax codes ------------------------------------------------------------------------------
-- STD: VAT Act 2025 (Act 1151), from 1 January 2026. NHIL 2.5%, GETFund 2.5% and VAT 15% are all
-- charged on the same taxable value (20% in total), and the levies are deductible input tax.
INSERT INTO pricing.tax_codes (code, name, description) VALUES
  ('STD',      'Standard rate (20%)',  'VAT 15% + NHIL 2.5% + GETFund 2.5% on the taxable value. VAT Act 2025 (Act 1151), from 1 Jan 2026.'),
  ('STD_2025', 'Standard rate before 2026 (21.9%)', 'NHIL 2.5%, GETFund 2.5% and COVID-19 levy 1% on value; VAT 15% on value plus levies. Kept for documents dated before 1 Jan 2026.'),
  ('ZERO',     'Zero-rated (0%)',      'Taxable at 0%, for example exports.'),
  ('EXEMPT',   'Exempt',               'Outside VAT and levies.');
UPDATE pricing.tax_codes SET active = false WHERE code = 'STD_2025';

INSERT INTO pricing.tax_components (tax_code, seq, component, rate, compound, output_purpose, input_purpose) VALUES
  ('STD', 1, 'NHIL',    2.5000, false, 'nhil_output',    'nhil_input'),
  ('STD', 2, 'GETFund', 2.5000, false, 'getfund_output', 'getfund_input'),
  ('STD', 3, 'VAT',    15.0000, false, 'vat_output',     'vat_input'),
  ('STD_2025', 1, 'NHIL',     2.5000, false, 'nhil_output',    'nhil_input'),
  ('STD_2025', 2, 'GETFund',  2.5000, false, 'getfund_output', 'getfund_input'),
  ('STD_2025', 3, 'COVID-19', 1.0000, false, 'covid_output',   NULL),
  ('STD_2025', 4, 'VAT',     15.0000, true,  'vat_output',     'vat_input'),
  ('ZERO', 1, 'VAT', 0.0000, false, 'vat_output', 'vat_input');
