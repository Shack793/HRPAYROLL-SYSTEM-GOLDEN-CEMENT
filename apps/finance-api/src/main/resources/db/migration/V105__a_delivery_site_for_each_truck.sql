-- A delivery order's trucks can all go to one site, or each to its own site. Delivery is priced by each site's zone, and
-- each loading slip carries its truck's site, so the waybill, the driver's slip and the warehouse show where it goes.

CREATE TABLE sales.order_load_sites (
    order_id   uuid    NOT NULL REFERENCES sales.orders (id) ON DELETE CASCADE,
    sku        text    NOT NULL,
    load_index integer NOT NULL CHECK (load_index > 0),
    site_id    uuid    NOT NULL REFERENCES sales.delivery_sites (id),
    PRIMARY KEY (order_id, sku, load_index)
);

ALTER TABLE sales.loading_slips ADD COLUMN site_id uuid REFERENCES sales.delivery_sites (id);

-- Delivery orders placed before: every truck goes to the order's one site.
UPDATE sales.loading_slips l SET site_id = o.site_id
FROM sales.orders o
WHERE o.id = l.order_id AND o.collection = 'DELIVERY' AND o.site_id IS NOT NULL;
