-- Every retailer's order waits for its distributor's approval: Golden Cement sees it only once the distributor
-- approves. The per-retailer "straight to Golden Cement" switch is gone. The column stays, always true, so older
-- audit entries and reports still read.
UPDATE sales.distributor_users SET needs_approval = true, updated_at = now() WHERE NOT needs_approval;

ALTER TABLE sales.distributor_users ADD CONSTRAINT ck_distributor_users_approval CHECK (needs_approval);
