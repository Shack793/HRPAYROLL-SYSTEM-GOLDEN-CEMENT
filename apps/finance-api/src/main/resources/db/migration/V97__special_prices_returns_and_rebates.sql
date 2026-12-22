-- Sales controls, phase 3 (sales module review, December 2026):
--   10. a special price or discount on an order: the sales manager reviews, the finance manager approves;
--   11. every credit note, at any amount: the sales manager reviews, the finance manager approves;
--   12. undamaged cement returned to the store against a credit note, confirmed by the warehouse;
--   13. volume rebates on tonnage, worked out at the end of each month or quarter and credited to the customer's account.

-- ---------------------------------------------------------------- accounts
INSERT INTO ledger.accounts (code, name, type, normal_side, purpose, pms_code, is_control, currency, description) VALUES
  ('4910', 'Volume rebates', 'REVENUE', 'DEBIT', 'volume_rebates', '4910', false, NULL,
   'Rebates earned on tonnage (contra revenue); kept out of profit per bag')
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------- 10. special prices
CREATE TABLE sales.price_requests (
  id                  uuid          PRIMARY KEY,
  order_id            uuid          NOT NULL REFERENCES sales.orders (id),
  status              text          NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
  reason              text          NOT NULL,
  lines               jsonb         NOT NULL,   -- [{sku, description, quantity, uom, listPrice, price, taxCode}]
  net_before          numeric(19,2) NOT NULL,
  net_after           numeric(19,2) NOT NULL,
  discount            numeric(19,2) NOT NULL CHECK (discount > 0),
  approval_request_id uuid,
  requested_by        text          NOT NULL,
  requested_name      text,
  requested_at        timestamptz   NOT NULL DEFAULT now(),
  decided_name        text,
  decided_at          timestamptz,
  decision_note       text
);
CREATE UNIQUE INDEX ux_price_requests_pending ON sales.price_requests (order_id) WHERE status = 'PENDING';
CREATE INDEX ix_price_requests_order ON sales.price_requests (order_id, requested_at DESC);

-- The approved special price the order's lines carry. Cleared when the order's products change.
ALTER TABLE sales.orders ADD COLUMN special_price_id uuid REFERENCES sales.price_requests (id);

INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description,
                                approvals_required, co_signer_role)
SELECT gen_random_uuid(), 'SPECIAL_PRICE', 0, NULL, 'finance_manager', true,
       'Special price or discount on an order: the sales manager reviews, the finance manager approves', 2, 'sales_manager'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'SPECIAL_PRICE');
-- Asked for by the sales manager, who can't review their own request: the finance manager approves.
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'SPECIAL_PRICE_BY_MANAGER', 0, NULL, 'finance_manager', true,
       'Special price asked for by the sales manager: the finance manager approves'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'SPECIAL_PRICE_BY_MANAGER');

-- ---------------------------------------------------------------- 11. credit notes: sales manager, then finance manager
UPDATE approvals.policies SET active = false WHERE action_type = 'CREDIT_NOTE' AND active;
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description,
                                approvals_required, co_signer_role)
VALUES (gen_random_uuid(), 'CREDIT_NOTE', 0, NULL, 'finance_manager', true,
        'Credit notes, voids, returns and volume rebates at any amount: the sales manager reviews, the finance manager approves',
        2, 'sales_manager');

-- ---------------------------------------------------------------- credit notes: returns, rebates, credit to the account
ALTER TABLE receivables.credit_notes DROP CONSTRAINT credit_notes_kind_check;
ALTER TABLE receivables.credit_notes ADD CONSTRAINT credit_notes_kind_check
  CHECK (kind IN ('PARTIAL','FULL','VOID','RETURN','REBATE'));
ALTER TABLE receivables.credit_notes ALTER COLUMN invoice_id DROP NOT NULL;
ALTER TABLE receivables.credit_notes ADD CONSTRAINT credit_notes_invoice_check CHECK (kind = 'REBATE' OR invoice_id IS NOT NULL);
ALTER TABLE receivables.credit_notes
  -- The part of the credit put on the customer's account (their wallet): above what the invoice still owed, or all of a rebate.
  ADD COLUMN to_account               numeric(19,2) NOT NULL DEFAULT 0 CHECK (to_account >= 0),
  -- 12. Undamaged cement coming back to the store.
  ADD COLUMN return_sku               text,
  ADD COLUMN return_description       text,
  ADD COLUMN return_quantity          numeric(19,3),
  ADD COLUMN return_uom               text,
  ADD COLUMN return_tonnes            numeric(19,3),
  ADD COLUMN return_status            text CHECK (return_status IN ('AWAITING_STORE','RECEIVED')),
  ADD COLUMN return_received_quantity numeric(19,3),
  ADD COLUMN return_received_by       text,
  ADD COLUMN return_received_name     text,
  ADD COLUMN return_received_at       timestamptz,
  ADD COLUMN return_cost              numeric(19,2),
  ADD COLUMN return_entry_id          uuid,
  ADD COLUMN rebate_id                uuid,
  ADD CONSTRAINT credit_notes_return_check CHECK (kind <> 'RETURN' OR (return_sku IS NOT NULL AND return_quantity > 0));
CREATE INDEX ix_credit_notes_awaiting_store ON receivables.credit_notes (decided_at) WHERE return_status = 'AWAITING_STORE';

-- Cement back in the store from a customer.
ALTER TABLE inventory.movements DROP CONSTRAINT movements_kind_check;
ALTER TABLE inventory.movements ADD CONSTRAINT movements_kind_check CHECK (kind IN ('OPENING','RECEIPT','CORRECTION','ISSUE','RETURN',
  'CONSUMPTION','LOSS','OUTPUT','DISPATCH','ADJUSTMENT','COUNT','SALES_RETURN'));
ALTER TABLE inventory.movements DROP CONSTRAINT movements_check;
ALTER TABLE inventory.movements ADD CONSTRAINT movements_check CHECK (CASE kind
  WHEN 'RECEIPT'      THEN quantity > 0 AND location IN ('RAW_MATERIALS','STORES')
  WHEN 'CORRECTION'   THEN location = 'RAW_MATERIALS'
  WHEN 'ISSUE'        THEN (quantity < 0 AND location IN ('RAW_MATERIALS','STORES')) OR (quantity > 0 AND location = 'PRODUCTION')
  WHEN 'RETURN'       THEN (quantity < 0 AND location = 'PRODUCTION') OR (quantity > 0 AND location = 'RAW_MATERIALS')
  WHEN 'CONSUMPTION'  THEN quantity < 0 AND location = 'PRODUCTION'
  WHEN 'LOSS'         THEN quantity < 0 AND location = 'PRODUCTION'
  WHEN 'OUTPUT'       THEN quantity > 0 AND location = 'FINISHED_GOODS'
  WHEN 'DISPATCH'     THEN quantity < 0 AND location = 'FINISHED_GOODS'
  WHEN 'SALES_RETURN' THEN quantity > 0 AND location = 'FINISHED_GOODS'
  ELSE true END);

-- ---------------------------------------------------------------- 13. volume rebates
CREATE TABLE receivables.rebate_agreements (
  id           uuid        PRIMARY KEY,
  customer_id  uuid        NOT NULL REFERENCES customers.customers (id),
  period       text        NOT NULL CHECK (period IN ('MONTH','QUARTER')),
  valid_from   date        NOT NULL,
  valid_to     date,
  tiers        jsonb       NOT NULL,   -- [{minTonnes, ratePerTonne}], lowest first; the highest tier reached applies to every tonne
  notes        text,
  created_by   text        NOT NULL,
  created_name text,
  created_at   timestamptz NOT NULL DEFAULT now(),
  ended_name   text,
  ended_at     timestamptz,
  CHECK (valid_to IS NULL OR valid_to >= valid_from)
);
CREATE INDEX ix_rebate_agreements_customer ON receivables.rebate_agreements (customer_id);

CREATE TABLE receivables.rebates (
  id             uuid          PRIMARY KEY,
  agreement_id   uuid          NOT NULL REFERENCES receivables.rebate_agreements (id),
  customer_id    uuid          NOT NULL REFERENCES customers.customers (id),
  period_start   date          NOT NULL,
  period_end     date          NOT NULL,
  tonnes         numeric(19,3) NOT NULL,
  tier_min       numeric(19,3) NOT NULL,
  rate           numeric(19,2) NOT NULL,
  net            numeric(19,2) NOT NULL CHECK (net > 0),
  tax            numeric(19,2) NOT NULL,
  total          numeric(19,2) NOT NULL,
  tax_split      jsonb         NOT NULL DEFAULT '[]',
  status         text          NOT NULL CHECK (status IN ('DUE','REQUESTED','CREDITED','REJECTED')),
  credit_note_id uuid          REFERENCES receivables.credit_notes (id),
  worked_out_at  timestamptz   NOT NULL DEFAULT now(),
  UNIQUE (agreement_id, period_start)
);
CREATE INDEX ix_rebates_status ON receivables.rebates (status, period_end DESC);

-- A decided credit note stays locked, except for the warehouse confirming a return came back and its cost.
CREATE OR REPLACE FUNCTION receivables.lock_decided_correction() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  open_keys text[] := ARRAY['document_id','return_status','return_received_quantity','return_received_by',
                            'return_received_name','return_received_at','return_cost','return_entry_id'];
BEGIN
  IF OLD.status IN ('APPROVED','REJECTED','CANCELLED','PAID') AND TG_TABLE_NAME <> 'refunds' THEN
    IF NEW.status IS DISTINCT FROM OLD.status
       OR row_to_json(NEW)::jsonb - open_keys IS DISTINCT FROM row_to_json(OLD)::jsonb - open_keys THEN
      RAISE EXCEPTION 'A decided % cannot be changed', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
    END IF;
    IF TG_TABLE_NAME = 'credit_notes' AND OLD.return_status = 'RECEIVED'
       AND row_to_json(NEW)::jsonb - 'document_id' IS DISTINCT FROM row_to_json(OLD)::jsonb - 'document_id'
       AND (NEW.return_status IS DISTINCT FROM OLD.return_status
         OR NEW.return_received_quantity IS DISTINCT FROM OLD.return_received_quantity) THEN
      RAISE EXCEPTION 'This return has already been received' USING ERRCODE = 'P0001';
    END IF;
  END IF;
  RETURN NEW;
END $$;
