-- Payment vouchers follow the voucher lifecycle: numbered when the payment is prepared, then pending approval,
-- approved (or rejected / cancelled), partly paid, paid and reconciled against the bank statement. The status is
-- worked out from the run, its payments and the bank matches, so it is never out of step with them.

-- Who confirmed each payment: the officer who released the money and typed the bank reference.
ALTER TABLE payables.payment_run_items ADD COLUMN paid_by text, ADD COLUMN paid_name text;

-- A supplier's bank details change only when someone else approves the change (maker-checker). Until then payments
-- keep going to the details already on file.
ALTER TABLE payables.suppliers ADD COLUMN bank_checked_name text, ADD COLUMN bank_checked_at timestamptz;

CREATE TABLE payables.supplier_bank_changes (
    id                  uuid PRIMARY KEY,
    supplier_id         uuid NOT NULL REFERENCES payables.suppliers (id),
    old_bank_name       text,
    old_bank_account    text,
    old_momo_number     text,
    new_bank_name       text,
    new_bank_account    text,
    new_momo_number     text,
    reason              text NOT NULL,
    status              text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    approval_request_id uuid,
    requested_by        text,
    requested_name      text,
    requested_at        timestamptz NOT NULL DEFAULT now(),
    decided_name        text,
    decided_at          timestamptz,
    decision_note       text
);
-- One change waiting per supplier.
CREATE UNIQUE INDEX supplier_bank_changes_one_pending ON payables.supplier_bank_changes (supplier_id) WHERE status = 'PENDING';

INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                                approvals_required, co_signer_role, alt_role)
SELECT gen_random_uuid(), 'SUPPLIER_BANK_CHANGE', 0, NULL, 'finance_manager', true,
       'A change to a supplier''s bank account or mobile money number: approved by someone other than the person who made it', true,
       1, NULL, 'general_manager'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'SUPPLIER_BANK_CHANGE');

-- Where each voucher stands, worked out from its run or advance, the payments made and the bank statement matches.
-- Draft and pending vouchers are not an authority to pay; reconciled means every payment that moved money is matched
-- to a bank statement line.
CREATE VIEW payables.payment_voucher_status AS
WITH parts AS (
    SELECT v.id, r.status AS subject_status, r.run_no AS source_no, r.run_date AS pay_on,
           min(i.currency) AS currency, sum(i.amount) AS gross, sum(i.wht_amount) AS wht, sum(i.net_amount) AS net,
           count(*) AS items,
           count(*) FILTER (WHERE i.status = 'PAID') AS paid_items,
           coalesce(sum(i.net_amount) FILTER (WHERE i.status = 'PAID'), 0) AS paid_net,
           count(*) FILTER (WHERE i.status = 'PAID' AND i.net_amount > 0) AS bank_items,
           count(*) FILTER (WHERE i.status = 'PAID' AND i.net_amount > 0 AND EXISTS (
               SELECT 1 FROM banking.payment_matches m WHERE m.kind = 'PAYMENT' AND m.payment_id = i.id AND m.matched)) AS matched_items,
           max(i.paid_at) AS paid_at,
           string_agg(DISTINCT i.payout_ref, ', ') AS reference
    FROM payables.payment_vouchers v
    JOIN payables.payment_runs r ON r.id = v.run_id
    JOIN payables.payment_run_items i ON i.run_id = v.run_id AND i.supplier_id = v.supplier_id
    GROUP BY v.id, r.status, r.run_no, r.run_date
    UNION ALL
    SELECT v.id, a.status, a.advance_no, (a.approved_at AT TIME ZONE 'Africa/Accra')::date,
           a.currency, a.amount, 0, a.amount,
           1,
           CASE WHEN a.paid_at IS NOT NULL THEN 1 ELSE 0 END,
           CASE WHEN a.paid_at IS NOT NULL THEN a.amount ELSE 0 END,
           CASE WHEN a.paid_at IS NOT NULL AND a.amount > 0 THEN 1 ELSE 0 END,
           CASE WHEN a.paid_at IS NOT NULL AND EXISTS (
               SELECT 1 FROM banking.payment_matches m WHERE m.kind = 'ADVANCE' AND m.payment_id = a.id AND m.matched) THEN 1 ELSE 0 END,
           a.paid_at, a.paid_ref
    FROM payables.payment_vouchers v
    JOIN payables.advances a ON a.id = v.advance_id
)
SELECT v.id AS voucher_id, v.voucher_no, v.run_id, v.advance_id, v.supplier_id, v.created_at, p.subject_status, p.source_no,
       p.pay_on, p.currency, p.gross, p.wht, p.net, p.items, p.paid_items, p.paid_net, p.bank_items, p.matched_items, p.paid_at,
       p.reference,
       CASE
           WHEN p.subject_status = 'DRAFT' THEN 'DRAFT'
           WHEN p.subject_status = 'PENDING_APPROVAL' THEN 'PENDING_APPROVAL'
           WHEN p.subject_status = 'REJECTED' THEN 'REJECTED'
           WHEN p.subject_status = 'CANCELLED' THEN 'CANCELLED'
           WHEN p.paid_items = 0 THEN 'APPROVED'
           WHEN p.paid_items < p.items THEN 'PARTIALLY_PAID'
           WHEN p.matched_items >= p.bank_items THEN 'RECONCILED'
           ELSE 'PAID'
       END AS status
FROM payables.payment_vouchers v
JOIN parts p ON p.id = v.id;
