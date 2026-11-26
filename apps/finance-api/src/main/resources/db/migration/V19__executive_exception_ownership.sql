CREATE TABLE platform.executive_cases (
  exception_key text PRIMARY KEY,
  owner_id text NOT NULL,
  owner_name text NOT NULL,
  due_date date NOT NULL,
  next_action text NOT NULL CHECK (length(next_action) BETWEEN 5 AND 500),
  status text NOT NULL CHECK (status IN ('IN_PROGRESS', 'ACKNOWLEDGED')),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_executive_cases_due ON platform.executive_cases (due_date);
