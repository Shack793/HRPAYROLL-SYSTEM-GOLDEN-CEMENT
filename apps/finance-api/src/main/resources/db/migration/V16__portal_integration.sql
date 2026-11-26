CREATE SCHEMA IF NOT EXISTS portal;

-- Read-only account links for customers without a login. Only a hash of the secret is stored.
CREATE TABLE portal.access_links (
  id             uuid        PRIMARY KEY,
  customer_id    uuid        NOT NULL REFERENCES customers.customers (id),
  token_hash     char(64)    NOT NULL UNIQUE,
  token_prefix   text        NOT NULL,
  sent_to        text,
  expires_at     timestamptz NOT NULL,
  revoked_at     timestamptz,
  last_opened_at timestamptz,
  open_count     int         NOT NULL DEFAULT 0,
  created_by     text,
  created_name   text,
  created_at     timestamptz NOT NULL DEFAULT now()
);

CREATE SCHEMA IF NOT EXISTS integration;

-- Messages consumed from other modules over RabbitMQ, so a redelivered message is applied once.
CREATE TABLE integration.inbox (
  message_id   text        PRIMARY KEY,
  source       text        NOT NULL,
  message_type text        NOT NULL,
  received_at  timestamptz NOT NULL DEFAULT now(),
  outcome      text
);
