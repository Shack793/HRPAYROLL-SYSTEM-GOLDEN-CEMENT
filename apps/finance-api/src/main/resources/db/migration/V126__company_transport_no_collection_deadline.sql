-- Golden Cement's own trucks deliver company-transport orders. The plant books those trucks, so a load waiting for one is
-- never cancelled: open orders lose the 48-hour collection deadline they were given when paid.
UPDATE sales.loading_slips l SET collect_by = NULL
FROM sales.orders o
WHERE o.id = l.order_id AND o.transport_source = 'COMPANY' AND o.pickup_expired_at IS NULL
  AND o.status IN ('SUBMITTED', 'CREDIT_HOLD', 'CONFIRMED', 'LOADING')
  AND l.status = 'ISSUED' AND l.expired_at IS NULL AND l.collect_by IS NOT NULL;

UPDATE sales.orders SET pickup_deadline = NULL
WHERE transport_source = 'COMPANY' AND pickup_expired_at IS NULL AND pickup_deadline IS NOT NULL
  AND status IN ('SUBMITTED', 'CREDIT_HOLD', 'CONFIRMED', 'LOADING');
