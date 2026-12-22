-- Sales controls, phase 2: who the customer is, how they are taxed, and Golden Cement's own withholding exemption.

-- 1. Customer category. Nine categories replace the five segments for tax purposes; the segment stays, worked out from
--    the category, because price lists are matched on it.
ALTER TABLE customers.customers
  ADD COLUMN category            text,
  ADD COLUMN trade_name          text,
  ADD COLUMN gps_address         text,
  ADD COLUMN tax_class           text NOT NULL DEFAULT 'STANDARD',
  ADD COLUMN approval_request_id uuid,
  ADD COLUMN submitted_by_name   text,
  ADD COLUMN submitted_at        timestamptz,
  ADD COLUMN approved_by_name    text,
  ADD COLUMN approved_at         timestamptz;

UPDATE customers.customers SET category = CASE segment
    WHEN 'CONTRACTOR'  THEN 'CONSTRUCTION'
    WHEN 'INSTITUTION' THEN 'GOVERNMENT'
    WHEN 'RETAILER'    THEN 'RETAILER'
    WHEN 'WALK_IN'     THEN 'INDIVIDUAL'
    ELSE 'DISTRIBUTOR' END;

ALTER TABLE customers.customers
  ALTER COLUMN category SET NOT NULL,
  ADD CONSTRAINT customers_category_check CHECK (category IN
    ('DISTRIBUTOR','WHOLESALER','RETAILER','CONSTRUCTION','REAL_ESTATE','FACTORY','NGO','GOVERNMENT','INDIVIDUAL')),
  ADD CONSTRAINT customers_tax_class_check CHECK (tax_class IN ('STANDARD','EXEMPT','ZERO_RATED'));

-- 2. Only construction firms, real-estate developers, factories, NGOs and government agencies withhold tax from
--    Golden Cement. Distributors, wholesalers, retailers and individuals don't: switch it off where it was on
--    (the audit log is a hash chain written by the API, so this one-off change is recorded here, not there).
UPDATE customers.customers SET wht_agent = false, version = version + 1, updated_at = now()
WHERE wht_agent AND category NOT IN ('CONSTRUCTION','REAL_ESTATE','FACTORY','NGO','GOVERNMENT');

ALTER TABLE customers.customers
  ADD CONSTRAINT customers_wht_category_check
    CHECK (NOT wht_agent OR category IN ('CONSTRUCTION','REAL_ESTATE','FACTORY','NGO','GOVERNMENT'));

-- 3. New customers wait for approval before they can order or be invoiced. Existing customers stay as they are.
ALTER TABLE customers.customers DROP CONSTRAINT IF EXISTS customers_status_check;
ALTER TABLE customers.customers
  ADD CONSTRAINT customers_status_check CHECK (status IN ('PENDING','ACTIVE','BLOCKED','CLOSED'));
CREATE INDEX ix_customers_pending ON customers.customers (status) WHERE status = 'PENDING';

-- Opened in finance: the sales manager reviews and the finance manager approves (two signatures).
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description,
                                approvals_required, co_signer_role)
SELECT gen_random_uuid(), 'CUSTOMER_ACTIVATION', 0, NULL, 'finance_manager', false,
       'Every new customer opened in finance: the sales manager reviews, the finance manager approves', 2, 'sales_manager'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'CUSTOMER_ACTIVATION');
-- From a distributor application the sales manager already approved: the finance manager approves.
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'DISTRIBUTOR_ACTIVATION', 0, NULL, 'finance_manager', false,
       'Every distributor account opened from an approved application'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'DISTRIBUTOR_ACTIVATION');

-- 4. Golden Cement's own withholding-tax exemption certificate. While one is valid, customers do not withhold tax.
CREATE TABLE pricing.wht_exemptions (
  id              uuid        PRIMARY KEY,
  certificate_no  text        NOT NULL,
  valid_from      date        NOT NULL,
  valid_to        date        NOT NULL,
  notes           text,
  file_name       text,
  content_type    text,
  size_bytes      int,
  content         bytea,
  created_by      text        NOT NULL,
  created_name    text        NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT now(),
  revoked_at      timestamptz,
  revoked_name    text,
  revoke_reason   text,
  expiry_alerted  date,
  CHECK (valid_to >= valid_from)
);
CREATE INDEX ix_wht_exemptions_valid ON pricing.wht_exemptions (valid_from, valid_to) WHERE revoked_at IS NULL;
