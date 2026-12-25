-- The sales controls document, sections 4 to 6: who signs credit limits and hold releases, the bank reconciliation
-- review, cost of sales at direct cost, and the review of typed weighings.

-- A role besides the approver's that may give the final signature (the general manager, beside the finance manager).
ALTER TABLE approvals.policies ADD COLUMN IF NOT EXISTS alt_role text;
ALTER TABLE approvals.requests ADD COLUMN IF NOT EXISTS alt_role text;

-- Set or raise a credit limit: the credit controller reviews, the finance manager or general manager approves, at any amount.
DELETE FROM approvals.policies WHERE action_type = 'CREDIT_LIMIT_CHANGE';
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                                approvals_required, co_signer_role, alt_role)
VALUES (gen_random_uuid(), 'CREDIT_LIMIT_CHANGE', 0, NULL, 'finance_manager', true,
        'Every new or raised credit limit: the credit controller reviews, the finance manager or general manager approves', true,
        2, 'credit_controller', 'general_manager');

-- Load over the credit position: the finance manager or general manager only, with a reason, at any amount.
DELETE FROM approvals.policies WHERE action_type = 'CREDIT_OVERRIDE';
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                                approvals_required, co_signer_role, alt_role)
VALUES (gen_random_uuid(), 'CREDIT_OVERRIDE', 0, NULL, 'finance_manager', true,
        'Loading over the credit position: the finance manager or general manager approves, with a reason', true, 1, NULL, 'general_manager');

-- Release a credit or overdue hold: asked with a reason, the finance manager or general manager approves.
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                                approvals_required, co_signer_role, alt_role)
VALUES (gen_random_uuid(), 'CREDIT_HOLD_RELEASE', 0, NULL, 'finance_manager', true,
        'Releasing a credit or overdue hold: the finance manager or general manager approves, with a reason', true, 1, NULL, 'general_manager');

-- A reconciled bank statement: the finance manager reviews it.
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                                approvals_required, co_signer_role, alt_role)
VALUES (gen_random_uuid(), 'BANK_RECONCILIATION', 0, NULL, 'finance_manager', false,
        'A reconciled bank statement: the finance manager reviews it', true, 1, NULL, NULL);

CREATE TABLE IF NOT EXISTS creditcontrol.hold_releases (
    id                  uuid PRIMARY KEY,
    hold_id             uuid NOT NULL REFERENCES creditcontrol.holds (id),
    reason              text NOT NULL,
    status              text NOT NULL DEFAULT 'REQUESTED',
    approval_request_id uuid,
    requested_by        text NOT NULL,
    requested_name      text NOT NULL,
    requested_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_hold_releases_hold ON creditcontrol.hold_releases (hold_id);

-- The finance manager's review of a reconciled statement.
ALTER TABLE banking.statement_imports
    ADD COLUMN IF NOT EXISTS review_status       text,
    ADD COLUMN IF NOT EXISTS review_request_id   uuid,
    ADD COLUMN IF NOT EXISTS submitted_name      text,
    ADD COLUMN IF NOT EXISTS submitted_at        timestamptz,
    ADD COLUMN IF NOT EXISTS reviewed_name       text,
    ADD COLUMN IF NOT EXISTS reviewed_at         timestamptz,
    ADD COLUMN IF NOT EXISTS review_note         text;

-- Cost of sales is the direct cost of making the cement: factory overhead stays a period cost. Reports already posted
-- keep the overhead they capitalised, so the store's value still agrees with the ledger; new and corrected ones leave it out.
ALTER TABLE costing.production_output ADD COLUMN IF NOT EXISTS overhead_in_cost boolean NOT NULL DEFAULT false;
UPDATE costing.production_output o SET overhead_in_cost = true
WHERE o.entry_id IS NOT NULL
  AND EXISTS (SELECT 1 FROM costing.production_inputs i WHERE i.period = o.period AND i.sku = o.sku AND i.input_type = 'OVERHEAD');
