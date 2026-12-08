CREATE SCHEMA IF NOT EXISTS notifications;

CREATE TABLE notifications.outbox (
  id              uuid        PRIMARY KEY,
  channel         text        NOT NULL CHECK (channel IN ('EMAIL','SMS')),
  recipient       text        NOT NULL,
  subject         text,
  body            text        NOT NULL,
  related_type    text,
  related_id      uuid,
  dedupe_key      text        UNIQUE,
  status          text        NOT NULL CHECK (status IN ('PENDING','SENT','FAILED')),
  attempts        int         NOT NULL DEFAULT 0,
  last_error      text,
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  created_at      timestamptz NOT NULL DEFAULT now(),
  sent_at         timestamptz
);
CREATE INDEX ix_outbox_due ON notifications.outbox (status, next_attempt_at);
