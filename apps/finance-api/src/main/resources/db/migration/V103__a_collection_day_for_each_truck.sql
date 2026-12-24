-- Each truck on an order has its own collection day: chosen when ordering, adjusted by the sales manager at approval, and
-- moved by the distributor afterwards while the truck hasn't come. Once the order is paid, each truck must come within 48
-- hours of its own day (or of payment, if later); a truck that misses its time is cancelled on its own.

CREATE TABLE sales.order_load_days (
    order_id   uuid    NOT NULL REFERENCES sales.orders (id) ON DELETE CASCADE,
    sku        text    NOT NULL,
    load_index integer NOT NULL CHECK (load_index > 0),
    collect_on date    NOT NULL,
    PRIMARY KEY (order_id, sku, load_index)
);

ALTER TABLE sales.loading_slips
    ADD COLUMN load_index integer,
    ADD COLUMN collect_on date,
    ADD COLUMN collect_by timestamptz,
    ADD COLUMN expired_at timestamptz;

-- Orders placed before: every truck keeps the order's one day.
INSERT INTO sales.order_load_days (order_id, sku, load_index, collect_on)
SELECT o.id, l.sku, i, coalesce(o.scheduled_date, o.requested_date)
FROM sales.orders o
JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
CROSS JOIN LATERAL generate_series(1, CASE
    WHEN l.loads IS NOT NULL THEN cardinality(l.loads)
    WHEN l.per_truck IS NULL OR l.per_truck <= 0 OR l.quantity <= 0 THEN 1
    ELSE ceil(l.quantity / l.per_truck)::int END) AS i
WHERE coalesce(o.scheduled_date, o.requested_date) IS NOT NULL
ON CONFLICT DO NOTHING;

UPDATE sales.loading_slips l
SET load_index = n.load_index
FROM (SELECT id, row_number() OVER (PARTITION BY order_id, sku ORDER BY truck_seq) AS load_index FROM sales.loading_slips WHERE status <> 'CANCELLED') n
WHERE n.id = l.id;

UPDATE sales.loading_slips l
SET collect_on = coalesce(o.scheduled_date, o.requested_date),
    collect_by = CASE WHEN l.status = 'ISSUED' THEN o.pickup_deadline END
FROM sales.orders o
WHERE o.id = l.order_id;

CREATE INDEX loading_slips_due ON sales.loading_slips (collect_by) WHERE status = 'ISSUED' AND expired_at IS NULL;
CREATE INDEX loading_slips_day ON sales.loading_slips (collect_on);
CREATE INDEX order_load_days_day ON sales.order_load_days (collect_on);
