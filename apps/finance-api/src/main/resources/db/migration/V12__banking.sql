CREATE SCHEMA IF NOT EXISTS banking;

CREATE TABLE banking.bank_accounts (
  id             uuid    PRIMARY KEY,
  name           text    NOT NULL,
  bank_name      text,
  account_number text,
  currency       char(3) NOT NULL DEFAULT 'GHS',
  ledger_account text    NOT NULL REFERENCES ledger.accounts (code),
  kind           text    NOT NULL DEFAULT 'BANK' CHECK (kind IN ('BANK','MOMO')),
  active         boolean NOT NULL DEFAULT true
);

CREATE TABLE banking.statement_imports (
  id              uuid        PRIMARY KEY,
  bank_account_id uuid        NOT NULL REFERENCES banking.bank_accounts (id),
  file_name       text        NOT NULL,
  file_sha256     char(64)    NOT NULL UNIQUE,
  lines_total     int         NOT NULL,
  imported_by     text,
  imported_name   text,
  imported_at     timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE banking.statement_lines (
  id                    uuid          PRIMARY KEY,
  import_id             uuid          NOT NULL REFERENCES banking.statement_imports (id),
  line_date             date          NOT NULL,
  description           text          NOT NULL,
  reference             text,
  amount                numeric(19,2) NOT NULL CHECK (amount > 0),
  direction             text          NOT NULL CHECK (direction IN ('IN','OUT')),
  status                text          NOT NULL CHECK (status IN ('UNMATCHED','SUGGESTED','MATCHED','IGNORED')),
  suggested_customer_id uuid,
  suggested_invoice_id  uuid,
  receipt_id            uuid,
  confidence            int           NOT NULL DEFAULT 0,
  match_reason          text,
  decided_by            text,
  decided_name          text,
  decided_at            timestamptz
);
CREATE INDEX ix_lines_import ON banking.statement_lines (import_id);
CREATE INDEX ix_lines_status ON banking.statement_lines (status, line_date);

INSERT INTO banking.bank_accounts (id, name, bank_name, account_number, currency, ledger_account, kind) VALUES
  ('0193f6c0-0000-7000-8000-000000000001', 'Operating account (GHS)', 'Bank (set in Banking)', 'xxxx-0001', 'GHS', '1010', 'BANK'),
  ('0193f6c0-0000-7000-8000-000000000002', 'USD account',            'Bank (set in Banking)', 'xxxx-0002', 'USD', '1011', 'BANK'),
  ('0193f6c0-0000-7000-8000-000000000003', 'MTN MoMo merchant',      'MTN Mobile Money',      'merchant',  'GHS', '1020', 'MOMO'),
  ('0193f6c0-0000-7000-8000-000000000004', 'Telecel Cash merchant',  'Telecel Cash',          'merchant',  'GHS', '1021', 'MOMO'),
  ('0193f6c0-0000-7000-8000-000000000005', 'AT Money merchant',      'AT Money',              'merchant',  'GHS', '1022', 'MOMO');
