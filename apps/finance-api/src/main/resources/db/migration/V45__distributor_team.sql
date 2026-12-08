-- The distributor's own team, managed by its owners from the portal.
-- Suspending keeps someone on the team without sign-in; deleting removes the sign-in for good but keeps
-- the row (active = false), so their name stays on the orders they placed and a deleted sign-in never
-- reads as "no row, so the owner". The main owner is the person the account was opened for: co-owners
-- can't suspend, delete, demote or reset them.

ALTER TABLE sales.distributor_users
  ADD COLUMN primary_owner  boolean     NOT NULL DEFAULT false,
  ADD COLUMN suspended_at   timestamptz,
  ADD COLUMN suspended_by   text,
  ADD COLUMN suspend_reason text,
  ADD COLUMN deleted_at     timestamptz,
  ADD COLUMN deleted_by     text,
  ADD COLUMN last_seen_at   timestamptz,
  ADD COLUMN updated_at     timestamptz;

-- People removed before this release read as suspended: their owner can bring them back.
UPDATE sales.distributor_users SET suspended_at = created_at WHERE NOT active;

-- The earliest owner on each account is its main owner.
UPDATE sales.distributor_users u SET primary_owner = true
  FROM (SELECT DISTINCT ON (customer_id) user_id FROM sales.distributor_users
         WHERE access = 'OWNER' AND active ORDER BY customer_id, created_at, user_id) f
 WHERE u.user_id = f.user_id;

CREATE UNIQUE INDEX ux_distributor_users_primary ON sales.distributor_users (customer_id) WHERE primary_owner AND deleted_at IS NULL;
CREATE INDEX ix_orders_created_by ON sales.orders (created_by, created_at DESC);
CREATE INDEX ix_payment_notices_raised_by ON sales.payment_notices (raised_by, created_at DESC);
