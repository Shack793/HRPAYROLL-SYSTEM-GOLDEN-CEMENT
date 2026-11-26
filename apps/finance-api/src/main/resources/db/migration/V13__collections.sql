CREATE SCHEMA IF NOT EXISTS collections;

CREATE TABLE collections.reminder_policies (
  id             uuid    PRIMARY KEY,
  name           text    NOT NULL,
  days_after_due int     NOT NULL,
  channel        text    NOT NULL CHECK (channel IN ('EMAIL','SMS','BOTH')),
  message        text    NOT NULL,
  active         boolean NOT NULL DEFAULT true
);

CREATE TABLE collections.reminders (
  invoice_id  uuid        NOT NULL REFERENCES billing.invoices (id),
  policy_id   uuid        NOT NULL REFERENCES collections.reminder_policies (id),
  customer_id uuid        NOT NULL,
  channel     text        NOT NULL,
  sent_at     timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (invoice_id, policy_id)
);

CREATE TABLE collections.notes (
  id           uuid        PRIMARY KEY,
  customer_id  uuid        NOT NULL REFERENCES customers.customers (id),
  kind         text        NOT NULL CHECK (kind IN ('NOTE','CALL','VISIT','EMAIL','SMS')),
  body         text        NOT NULL,
  follow_up_on date,
  created_by   text,
  created_name text,
  created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_notes_customer ON collections.notes (customer_id, created_at);

CREATE TABLE collections.promises (
  id            uuid          PRIMARY KEY,
  customer_id   uuid          NOT NULL REFERENCES customers.customers (id),
  invoice_id    uuid REFERENCES billing.invoices (id),
  amount        numeric(19,2) NOT NULL CHECK (amount > 0),
  promised_date date          NOT NULL,
  status        text          NOT NULL CHECK (status IN ('OPEN','KEPT','BROKEN')),
  note          text,
  created_by    text,
  created_name  text,
  created_at    timestamptz   NOT NULL DEFAULT now(),
  resolved_at   timestamptz
);

CREATE TABLE collections.assignments (
  customer_id    uuid        PRIMARY KEY REFERENCES customers.customers (id),
  collector_id   text        NOT NULL,
  collector_name text,
  assigned_at    timestamptz NOT NULL DEFAULT now()
);

INSERT INTO collections.reminder_policies (id, name, days_after_due, channel, message) VALUES
  (gen_random_uuid(), 'Friendly reminder before due', -3, 'BOTH',
   '{company}: invoice {invoice} for {amount} is due on {due}. Thank you for your business. {bank}'),
  (gen_random_uuid(), 'Overdue: 7 days', 7, 'BOTH',
   '{company}: invoice {invoice} for {amount} was due on {due} and is now overdue. Please pay to keep your account open. {bank}'),
  (gen_random_uuid(), 'Overdue: 30 days', 30, 'BOTH',
   '{company}: invoice {invoice} ({amount}) is 30 days overdue. Loading may be held until it is paid. Call us if there is a problem. {bank}'),
  (gen_random_uuid(), 'Final notice: 60 days', 60, 'BOTH',
   '{company}: final notice. Invoice {invoice} ({amount}) is 60 days overdue. Please settle it now to avoid further action.');
