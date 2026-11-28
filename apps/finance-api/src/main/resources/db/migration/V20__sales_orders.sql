-- Sales and orders: distributors order in the portal (or a sales officer orders for them), the sales
-- manager approves, finance reserves credit, each truck gets a loading slip, the weighbridge reports
-- it in and out, and billing invoices it.
CREATE SCHEMA IF NOT EXISTS sales;

-- Which sales officer looks after a distributor.
CREATE TABLE sales.assignments (
  customer_id  uuid        PRIMARY KEY REFERENCES customers.customers (id),
  officer_id   text        NOT NULL,
  officer_name text        NOT NULL,
  territory    text,
  assigned_by  text,
  assigned_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_assignments_officer ON sales.assignments (officer_id);

-- What each person at a distributor may do in the portal (no row: the account owner).
CREATE TABLE sales.distributor_users (
  user_id     text        PRIMARY KEY,
  customer_id uuid        NOT NULL REFERENCES customers.customers (id),
  name        text        NOT NULL,
  email       text        NOT NULL,
  access      text        NOT NULL CHECK (access IN ('OWNER','BUYER','ACCOUNTS','VIEWER')),
  active      boolean     NOT NULL DEFAULT true,
  invited_by  text,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_distributor_users_customer ON sales.distributor_users (customer_id);

CREATE TABLE sales.delivery_sites (
  id              uuid        PRIMARY KEY,
  customer_id     uuid        NOT NULL REFERENCES customers.customers (id),
  name            text        NOT NULL,
  address         text        NOT NULL,
  digital_address text,
  zone            text        NOT NULL DEFAULT 'A' CHECK (zone IN ('A','B')),
  contact_phone   text,
  active          boolean     NOT NULL DEFAULT true,
  created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE sales.trucks (
  id           uuid          PRIMARY KEY,
  customer_id  uuid          NOT NULL REFERENCES customers.customers (id),
  reg_no       text          NOT NULL,
  kind         text          NOT NULL DEFAULT 'FLATBED' CHECK (kind IN ('FLATBED','TANKER')),
  capacity_t   numeric(8,2)  NOT NULL CHECK (capacity_t > 0),
  driver_name  text,
  driver_phone text,
  active       boolean       NOT NULL DEFAULT true,
  created_at   timestamptz   NOT NULL DEFAULT now(),
  UNIQUE (customer_id, reg_no)
);

CREATE TABLE sales.orders (
  id                 uuid          PRIMARY KEY,
  order_no           text          NOT NULL UNIQUE,
  customer_id        uuid          NOT NULL REFERENCES customers.customers (id),
  channel            text          NOT NULL CHECK (channel IN ('PORTAL','OFFICER')),
  status             text          NOT NULL CHECK (status IN ('DRAFT','SUBMITTED','RETURNED','APPROVED','CREDIT_HOLD',
                                     'CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED','REJECTED','CANCELLED')),
  collection         text          NOT NULL DEFAULT 'PICKUP' CHECK (collection IN ('PICKUP','DELIVERY')),
  site_id            uuid          REFERENCES sales.delivery_sites (id),
  requested_date     date          NOT NULL,
  scheduled_date     date,
  loading_point      int,
  payment_method     text          NOT NULL CHECK (payment_method IN ('CREDIT','WALLET','BANK_TRANSFER','MOMO','CASH')),
  price_fixed_at     timestamptz,
  price_valid_until  date,
  net                numeric(19,2) NOT NULL DEFAULT 0,
  tax                numeric(19,2) NOT NULL DEFAULT 0,
  total              numeric(19,2) NOT NULL DEFAULT 0,
  tonnes             numeric(14,3) NOT NULL DEFAULT 0,
  trucks             int           NOT NULL DEFAULT 0,
  notes              text,
  decision_note      text,
  created_by         text          NOT NULL,
  created_name       text          NOT NULL,
  submitted_at       timestamptz,
  decided_by         text,
  decided_name       text,
  decided_at         timestamptz,
  reservation_id     uuid,
  credit_reasons     text,
  credit_message     text,
  proforma_doc_id    uuid,
  delivered_at       timestamptz,
  version            int           NOT NULL DEFAULT 0,
  created_at         timestamptz   NOT NULL DEFAULT now(),
  updated_at         timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_orders_customer ON sales.orders (customer_id, created_at DESC);
CREATE INDEX ix_orders_status ON sales.orders (status, submitted_at);
CREATE INDEX ix_orders_date ON sales.orders (scheduled_date) WHERE status IN ('CONFIRMED','LOADING','APPROVED','CREDIT_HOLD');

CREATE TABLE sales.order_lines (
  id          uuid          PRIMARY KEY,
  order_id    uuid          NOT NULL REFERENCES sales.orders (id) ON DELETE CASCADE,
  line_no     int           NOT NULL,
  sku         text          NOT NULL,
  description text          NOT NULL,
  quantity    numeric(14,3) NOT NULL CHECK (quantity > 0),
  uom         text          NOT NULL,
  unit_price  numeric(19,4) NOT NULL,
  list_price  numeric(19,4) NOT NULL,
  net         numeric(19,2) NOT NULL,
  tax_code    text          NOT NULL,
  tax         numeric(19,2) NOT NULL,
  tonnes      numeric(14,3) NOT NULL DEFAULT 0,
  per_truck   numeric(14,3),
  kind        text          NOT NULL DEFAULT 'PRODUCT' CHECK (kind IN ('PRODUCT','DELIVERY')),
  UNIQUE (order_id, line_no)
);

-- Everything that happened to an order, in order: the timeline people see.
CREATE TABLE sales.order_events (
  id          bigserial   PRIMARY KEY,
  order_id    uuid        NOT NULL REFERENCES sales.orders (id) ON DELETE CASCADE,
  at          timestamptz NOT NULL DEFAULT now(),
  actor_id    text,
  actor_name  text,
  kind        text        NOT NULL,
  from_status text,
  to_status   text,
  note        text,
  data        jsonb
);
CREATE INDEX ix_order_events_order ON sales.order_events (order_id, id);

-- One per truck.
CREATE TABLE sales.loading_slips (
  id                 uuid          PRIMARY KEY,
  slip_no            text          NOT NULL UNIQUE,
  token              text          NOT NULL UNIQUE,
  order_id           uuid          NOT NULL REFERENCES sales.orders (id),
  truck_seq          int           NOT NULL,
  sku                text          NOT NULL,
  quantity           numeric(14,3) NOT NULL,
  uom                text          NOT NULL,
  tonnes             numeric(14,3) NOT NULL,
  status             text          NOT NULL DEFAULT 'ISSUED' CHECK (status IN ('ISSUED','WEIGHED_IN','LOADED','HELD','DISPATCHED','CANCELLED')),
  truck_id           uuid          REFERENCES sales.trucks (id),
  vehicle_reg        text,
  driver_name        text,
  driver_phone       text,
  loading_point      int,
  tare_kg            numeric(12,1),
  gross_kg           numeric(12,1),
  net_kg             numeric(12,1),
  bags_loaded        numeric(14,3),
  weighbridge_ticket text,
  hold_reason        text,
  weighed_in_at      timestamptz,
  loaded_at          timestamptz,
  dispatched_at      timestamptz,
  received_at        timestamptz,
  invoice_id         uuid,
  invoice_no         text,
  created_at         timestamptz   NOT NULL DEFAULT now(),
  UNIQUE (order_id, truck_seq)
);
CREATE INDEX ix_slips_status ON sales.loading_slips (status);

-- Short or broken bags reported by the distributor.
CREATE TABLE sales.claims (
  id           uuid          PRIMARY KEY,
  claim_no     text          NOT NULL UNIQUE,
  order_id     uuid          NOT NULL REFERENCES sales.orders (id),
  slip_id      uuid          REFERENCES sales.loading_slips (id),
  kind         text          NOT NULL CHECK (kind IN ('SHORT','BROKEN','OTHER')),
  quantity     numeric(14,3),
  description  text          NOT NULL,
  status       text          NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','ACCEPTED','REJECTED')),
  resolution   text,
  raised_by    text          NOT NULL,
  raised_name  text          NOT NULL,
  decided_by   text,
  decided_name text,
  decided_at   timestamptz,
  created_at   timestamptz   NOT NULL DEFAULT now()
);
CREATE TABLE sales.claim_photos (
  id           uuid        PRIMARY KEY,
  claim_id     uuid        NOT NULL REFERENCES sales.claims (id) ON DELETE CASCADE,
  filename     text        NOT NULL,
  content_type text        NOT NULL,
  bytes        bytea       NOT NULL,
  created_at   timestamptz NOT NULL DEFAULT now()
);

-- "I've paid": a distributor tells accounts about a bank deposit or transfer against an order.
CREATE TABLE sales.payment_notices (
  id           uuid          PRIMARY KEY,
  order_id     uuid          NOT NULL REFERENCES sales.orders (id),
  amount       numeric(19,2) NOT NULL CHECK (amount > 0),
  method       text          NOT NULL CHECK (method IN ('BANK_TRANSFER','BANK_DEPOSIT','MOMO')),
  reference    text          NOT NULL,
  paid_on      date          NOT NULL,
  slip_name    text,
  slip_type    text,
  slip_bytes   bytea,
  status       text          NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW','CONFIRMED','NOT_FOUND')),
  raised_by    text          NOT NULL,
  raised_name  text          NOT NULL,
  created_at   timestamptz   NOT NULL DEFAULT now()
);

-- Calls, visits and notes by sales officers.
CREATE TABLE sales.activities (
  id          uuid        PRIMARY KEY,
  customer_id uuid        NOT NULL REFERENCES customers.customers (id),
  officer_id  text        NOT NULL,
  officer_name text       NOT NULL,
  kind        text        NOT NULL CHECK (kind IN ('CALL','VISIT','NOTE')),
  note        text        NOT NULL,
  due_on      date,
  done        boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_activities_customer ON sales.activities (customer_id, created_at DESC);

-- Monthly targets per officer (tonnes).
CREATE TABLE sales.targets (
  officer_id   text          NOT NULL,
  month        date          NOT NULL,
  officer_name text          NOT NULL,
  tonnes       numeric(14,3) NOT NULL CHECK (tonnes >= 0),
  set_by       text,
  PRIMARY KEY (officer_id, month)
);

-- The sales manager's stand-in while away.
CREATE TABLE sales.stand_ins (
  id          uuid        PRIMARY KEY,
  deputy_id   text        NOT NULL,
  deputy_name text        NOT NULL,
  from_date   date        NOT NULL,
  until_date  date        NOT NULL,
  named_by    text        NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  CHECK (until_date >= from_date)
);

-- New distributors, prepared by an officer and approved by the sales manager.
CREATE TABLE sales.applications (
  id               uuid        PRIMARY KEY,
  app_no           text        NOT NULL UNIQUE,
  business_name    text        NOT NULL,
  tin              text,
  segment          text        NOT NULL DEFAULT 'DISTRIBUTOR',
  account_type     text        NOT NULL DEFAULT 'PREPAID' CHECK (account_type IN ('ACCOUNT','CASH','PREPAID')),
  contact_first    text        NOT NULL,
  contact_last     text        NOT NULL,
  email            text        NOT NULL,
  phone            text        NOT NULL,
  region           text,
  address          text,
  digital_address  text,
  officer_id       text        NOT NULL,
  officer_name     text        NOT NULL,
  status           text        NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','SUBMITTED','APPROVED','REJECTED')),
  note             text,
  decided_by       text,
  decided_name     text,
  decided_at       timestamptz,
  customer_id      uuid        REFERENCES customers.customers (id),
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.application_files (
  id             uuid        PRIMARY KEY,
  application_id uuid        NOT NULL REFERENCES sales.applications (id) ON DELETE CASCADE,
  kind           text        NOT NULL CHECK (kind IN ('REGISTRATION','TIN','GHANA_CARD','OTHER')),
  filename       text        NOT NULL,
  content_type   text        NOT NULL,
  bytes          bytea       NOT NULL,
  uploaded_at    timestamptz NOT NULL DEFAULT now()
);
