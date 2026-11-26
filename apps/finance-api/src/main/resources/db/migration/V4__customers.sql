CREATE SCHEMA IF NOT EXISTS customers;

CREATE TABLE customers.customers (
  id                    uuid          PRIMARY KEY,
  code                  text          NOT NULL UNIQUE,
  name                  text          NOT NULL,
  tin                   text,
  segment               text          NOT NULL CHECK (segment IN ('DISTRIBUTOR','RETAILER','CONTRACTOR','INSTITUTION','WALK_IN')),
  account_type          text          NOT NULL CHECK (account_type IN ('ACCOUNT','CASH','PREPAID')),
  terms_days            int           NOT NULL DEFAULT 30 CHECK (terms_days BETWEEN 0 AND 365),
  credit_limit          numeric(19,2) NOT NULL DEFAULT 0 CHECK (credit_limit >= 0),
  currency              char(3)       NOT NULL DEFAULT 'GHS',
  status                text          NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','BLOCKED','CLOSED')),
  billing_policy        text          NOT NULL DEFAULT 'ORDER_ELSE_DAILY'
                          CHECK (billing_policy IN ('PER_DELIVERY','PER_ORDER','ORDER_ELSE_DAILY','DAILY','WEEKLY','MONTHLY')),
  price_list_id         uuid,
  vat_registered        boolean       NOT NULL DEFAULT false,
  wht_agent             boolean       NOT NULL DEFAULT false,
  vat_withholding_agent boolean       NOT NULL DEFAULT false,
  email                 text,
  phone                 text,
  address               text,
  region                text,
  external_ref          text          UNIQUE,
  wallet_low_threshold  numeric(19,2) NOT NULL DEFAULT 20000,
  version               int           NOT NULL DEFAULT 0,
  created_at            timestamptz   NOT NULL DEFAULT now(),
  updated_at            timestamptz   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_customers_tin ON customers.customers (upper(tin)) WHERE tin IS NOT NULL;
CREATE INDEX ix_customers_name ON customers.customers (lower(name));
CREATE INDEX ix_customers_type ON customers.customers (account_type, status);

CREATE TABLE customers.contacts (
  id                  uuid        PRIMARY KEY,
  customer_id         uuid        NOT NULL REFERENCES customers.customers (id),
  name                text        NOT NULL,
  role                text,
  email               text,
  phone               text,
  receives_statements boolean     NOT NULL DEFAULT false,
  created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_contacts_customer ON customers.contacts (customer_id);
