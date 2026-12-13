CREATE SCHEMA IF NOT EXISTS approvals;

-- Who must approve what. The policy with the highest min_amount at or below the request amount
-- applies. required_role NULL means the action is approved automatically by the policy.
CREATE TABLE approvals.policies (
  id              uuid          PRIMARY KEY,
  action_type     text          NOT NULL,
  min_amount      numeric(19,2) NOT NULL DEFAULT 0,
  max_amount      numeric(19,2),
  required_role   text,
  require_step_up boolean       NOT NULL DEFAULT true,
  description     text,
  active          boolean       NOT NULL DEFAULT true,
  CHECK (max_amount IS NULL OR max_amount > min_amount)
);
CREATE INDEX ix_policies_action ON approvals.policies (action_type, min_amount);

CREATE TABLE approvals.requests (
  id              uuid          PRIMARY KEY,
  request_no      text          NOT NULL UNIQUE,
  action_type     text          NOT NULL,
  subject_type    text          NOT NULL,
  subject_id      uuid,
  subject_ref     text,
  amount          numeric(19,2) NOT NULL DEFAULT 0,
  summary         text,
  payload         jsonb         NOT NULL DEFAULT '{}',
  before_state    jsonb,
  after_state     jsonb,
  status          text          NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
  required_role   text,
  require_step_up boolean       NOT NULL DEFAULT true,
  policy_id       uuid,
  requested_by    text          NOT NULL,
  requested_name  text,
  requested_at    timestamptz   NOT NULL DEFAULT now(),
  decided_by      text,
  decided_name    text,
  decided_at      timestamptz,
  decision_note   text,
  CHECK (status = 'PENDING' OR decided_at IS NOT NULL)
);
CREATE INDEX ix_requests_status ON approvals.requests (status, requested_at);
CREATE INDEX ix_requests_subject ON approvals.requests (subject_type, subject_id);

-- A decided request keeps its decision.
CREATE FUNCTION approvals.lock_decided() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.status <> 'PENDING' THEN
    RAISE EXCEPTION 'Approval request % has already been decided', OLD.request_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_requests_locked BEFORE UPDATE ON approvals.requests FOR EACH ROW EXECUTE FUNCTION approvals.lock_decided();
CREATE TRIGGER trg_requests_no_delete BEFORE DELETE ON approvals.requests FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
