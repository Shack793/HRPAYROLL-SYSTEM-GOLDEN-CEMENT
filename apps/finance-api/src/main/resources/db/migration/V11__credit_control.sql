CREATE SCHEMA IF NOT EXISTS creditcontrol;

CREATE TABLE creditcontrol.reservations (
  id          uuid          PRIMARY KEY,
  customer_id uuid          NOT NULL REFERENCES customers.customers (id),
  order_ref   text,
  amount      numeric(19,2) NOT NULL CHECK (amount > 0),
  remaining   numeric(19,2) NOT NULL CHECK (remaining >= 0),
  status      text          NOT NULL CHECK (status IN ('ACTIVE','CONSUMED','RELEASED','EXPIRED')),
  expires_at  timestamptz   NOT NULL,
  created_by  text,
  created_at  timestamptz   NOT NULL DEFAULT now(),
  consumed_at timestamptz
);
CREATE INDEX ix_reservations_active ON creditcontrol.reservations (customer_id, status, expires_at);

CREATE TABLE creditcontrol.checks (
  id             uuid          PRIMARY KEY,
  customer_id    uuid          NOT NULL REFERENCES customers.customers (id),
  order_ref      text,
  amount         numeric(19,2) NOT NULL,
  decision       text          NOT NULL CHECK (decision IN ('APPROVED','HOLD','REJECTED')),
  reasons        text,
  credit_limit   numeric(19,2),
  exposure       numeric(19,2),
  available      numeric(19,2),
  reservation_id uuid,
  requested_by   text,
  created_at     timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_checks_customer ON creditcontrol.checks (customer_id, created_at);

CREATE TABLE creditcontrol.holds (
  id            uuid        PRIMARY KEY,
  customer_id   uuid        NOT NULL REFERENCES customers.customers (id),
  reason        text        NOT NULL CHECK (reason IN ('MANUAL','OVERDUE','OVER_LIMIT')),
  note          text,
  active        boolean     NOT NULL DEFAULT true,
  placed_by     text,
  placed_name   text,
  placed_at     timestamptz NOT NULL DEFAULT now(),
  released_by   text,
  released_name text,
  released_at   timestamptz,
  release_note  text
);
CREATE INDEX ix_holds_active ON creditcontrol.holds (customer_id) WHERE active;

CREATE TABLE creditcontrol.overrides (
  id                  uuid          PRIMARY KEY,
  customer_id         uuid          NOT NULL REFERENCES customers.customers (id),
  order_ref           text,
  amount              numeric(19,2) NOT NULL CHECK (amount > 0),
  reason              text          NOT NULL,
  valid_hours         int           NOT NULL DEFAULT 24,
  status              text          NOT NULL CHECK (status IN ('REQUESTED','APPROVED','REJECTED','CANCELLED','USED')),
  valid_until         timestamptz,
  approval_request_id uuid,
  requested_by        text,
  requested_name      text,
  created_at          timestamptz   NOT NULL DEFAULT now(),
  decided_name        text,
  decided_at          timestamptz,
  used_at             timestamptz
);

-- Prepaid wallet alert thresholds are on the customer; this records when each alert was sent.
CREATE SCHEMA IF NOT EXISTS wallets;
CREATE TABLE wallets.alerts (
  customer_id uuid          NOT NULL REFERENCES customers.customers (id),
  alert_date  date          NOT NULL,
  balance     numeric(19,2) NOT NULL,
  threshold   numeric(19,2) NOT NULL,
  created_at  timestamptz   NOT NULL DEFAULT now(),
  PRIMARY KEY (customer_id, alert_date)
);
