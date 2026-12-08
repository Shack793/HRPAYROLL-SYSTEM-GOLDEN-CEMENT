-- A distributor tops up their wallet: a payment they tell us about that isn't for one order. The cashier checks it like
-- any other; once verified, the receipt puts the money in the wallet. A notice now belongs to its distributor, and to an
-- order only when it pays one.
ALTER TABLE sales.payment_notices ADD COLUMN IF NOT EXISTS customer_id uuid;

UPDATE sales.payment_notices n SET customer_id = o.customer_id
  FROM sales.orders o
 WHERE o.id = n.order_id AND n.customer_id IS NULL;

ALTER TABLE sales.payment_notices ALTER COLUMN customer_id SET NOT NULL;
ALTER TABLE sales.payment_notices ALTER COLUMN order_id DROP NOT NULL;

CREATE INDEX IF NOT EXISTS payment_notices_customer ON sales.payment_notices (customer_id, created_at DESC);
