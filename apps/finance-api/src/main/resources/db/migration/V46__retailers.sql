-- A distributor's team is its retailers: shops it supplies, who order through the distributor's account.
-- The account's main owner stays the distributor; everyone else becomes a retailer (stored as BUYER) and
-- gets the "retailer" sign-in role (set by the application, which records retailer_role_at once done).
--
-- Each retailer's orders wait for the distributor's approval before Golden Cement sees them (on unless the
-- owner turns it off for that retailer), and may be capped per calendar month in tonnes or cedis.
-- Prices are hidden from retailers unless the distributor chooses to show them.

ALTER TABLE sales.distributor_users
  ADD COLUMN needs_approval   boolean       NOT NULL DEFAULT true,
  ADD COLUMN monthly_limit    numeric(19,2) CHECK (monthly_limit IS NULL OR monthly_limit > 0),
  ADD COLUMN limit_unit       text          CHECK (limit_unit IN ('TONNES', 'GHS')),
  ADD COLUMN retailer_role_at timestamptz,
  ADD CONSTRAINT ck_distributor_users_limit CHECK ((monthly_limit IS NULL) = (limit_unit IS NULL));

-- Co-owners, accounts and viewers become retailers. People Golden Cement added as owners without a team row
-- are unaffected: they have no row until they open the team page, and then they are owners.
UPDATE sales.distributor_users SET access = 'BUYER', updated_at = now()
 WHERE NOT primary_owner AND deleted_at IS NULL AND access <> 'BUYER';

CREATE TABLE sales.distributor_settings (
  customer_id              uuid        PRIMARY KEY REFERENCES customers.customers (id),
  show_prices_to_retailers boolean     NOT NULL DEFAULT false,
  updated_at               timestamptz NOT NULL DEFAULT now(),
  updated_by               text
);

-- A retailer's order waiting for (or decided by) their distributor. It stays a draft until approved, so Golden
-- Cement never sees it before then; approving sends it on as the distributor's order.
ALTER TABLE sales.orders
  ADD COLUMN review_status       text CHECK (review_status IN ('PENDING', 'APPROVED', 'DECLINED')),
  ADD COLUMN review_requested_at timestamptz,
  ADD COLUMN reviewed_by         text,
  ADD COLUMN reviewed_name       text,
  ADD COLUMN reviewed_at         timestamptz,
  ADD COLUMN review_note         text;

CREATE INDEX ix_orders_review_pending ON sales.orders (customer_id, review_requested_at) WHERE review_status = 'PENDING';
