-- Retailers buy only from their distributor's own stock. Golden Cement never sees a retailer's order:
-- distributors buy from Golden Cement, keep the cement in their store, and sell it on to their retailers.
--
--   sales.distributor_stock    one row per distributor per product: their price to retailers, how much they keep
--                              back from retailers, when to warn them that stock is low, and when they last counted.
--   sales.stock_moves          the stock record: every bag in and out, with the balance after it. Never changed or
--                              removed (afterMigrate takes UPDATE and DELETE away from the application); a correction
--                              is a new line.
--   sales.retailer_orders      a retailer's order from their distributor's stock: waiting for the distributor,
--                              approved, then delivered (or declined, or cancelled). Its bags are set aside from the
--                              moment it is placed, so two retailers can't take the same bags.

CREATE TABLE sales.distributor_stock (
  customer_id  uuid          NOT NULL REFERENCES customers.customers (id),
  sku          text          NOT NULL,
  price        numeric(19,2) CHECK (price IS NULL OR price > 0),
  keep_back    numeric(14,3) NOT NULL DEFAULT 0 CHECK (keep_back >= 0),
  alert_below  numeric(14,3) CHECK (alert_below IS NULL OR alert_below >= 0),
  counted_at   timestamptz,
  updated_at   timestamptz   NOT NULL DEFAULT now(),
  updated_by   text,
  PRIMARY KEY (customer_id, sku)
);

CREATE TABLE sales.retailer_orders (
  id             uuid          PRIMARY KEY,
  order_no       text          NOT NULL UNIQUE,
  customer_id    uuid          NOT NULL REFERENCES customers.customers (id),
  retailer_id    text          NOT NULL,
  retailer_name  text          NOT NULL,
  status         text          NOT NULL CHECK (status IN ('WAITING', 'APPROVED', 'DELIVERED', 'DECLINED', 'CANCELLED')),
  handover       text          NOT NULL CHECK (handover IN ('COLLECT', 'DELIVER')),
  deliver_to     text,
  wanted_on      date          NOT NULL,
  note           text,
  tonnes         numeric(14,3) NOT NULL DEFAULT 0,
  total          numeric(19,2),
  decided_by     text,
  decided_name   text,
  decided_at     timestamptz,
  decision_note  text,
  delivered_at   timestamptz,
  delivered_name text,
  cancelled_at   timestamptz,
  cancelled_name text,
  cancel_note    text,
  moved_from     uuid,
  created_at     timestamptz   NOT NULL DEFAULT now(),
  updated_at     timestamptz   NOT NULL DEFAULT now(),
  CONSTRAINT ck_retailer_orders_deliver_to CHECK (handover = 'COLLECT' OR deliver_to IS NOT NULL)
);

CREATE INDEX ix_retailer_orders_customer ON sales.retailer_orders (customer_id, status, created_at DESC);
CREATE INDEX ix_retailer_orders_retailer ON sales.retailer_orders (customer_id, retailer_id, created_at DESC);

CREATE TABLE sales.retailer_order_lines (
  order_id    uuid          NOT NULL REFERENCES sales.retailer_orders (id) ON DELETE CASCADE,
  line_no     integer       NOT NULL,
  sku         text          NOT NULL,
  description text          NOT NULL,
  quantity    numeric(14,3) NOT NULL CHECK (quantity > 0),
  uom         text          NOT NULL,
  unit_price  numeric(19,2),
  amount      numeric(19,2),
  tonnes      numeric(14,3) NOT NULL DEFAULT 0,
  PRIMARY KEY (order_id, line_no)
);

CREATE INDEX ix_retailer_order_lines_sku ON sales.retailer_order_lines (sku);

CREATE TABLE sales.stock_moves (
  seq               bigserial     PRIMARY KEY,
  id                uuid          NOT NULL UNIQUE,
  customer_id       uuid          NOT NULL REFERENCES customers.customers (id),
  sku               text          NOT NULL,
  kind              text          NOT NULL CHECK (kind IN ('RECEIVED', 'DELIVERED', 'COUNTED', 'DAMAGED', 'SOLD_OUTSIDE', 'CLAIM', 'ADJUSTED')),
  quantity          numeric(14,3) NOT NULL CHECK (quantity <> 0),
  balance           numeric(14,3) NOT NULL CHECK (balance >= 0),
  note              text,
  ref               text,
  order_id          uuid,
  retailer_order_id uuid REFERENCES sales.retailer_orders (id),
  created_at        timestamptz   NOT NULL DEFAULT now(),
  created_by        text,
  created_name      text
);

CREATE INDEX ix_stock_moves_product ON sales.stock_moves (customer_id, sku, seq DESC);
CREATE INDEX ix_stock_moves_customer ON sales.stock_moves (customer_id, seq DESC);
-- A Golden Cement order adds to stock once per product, and a claim takes its bags off once.
CREATE UNIQUE INDEX ux_stock_moves_received ON sales.stock_moves (order_id, sku) WHERE kind = 'RECEIVED';
CREATE UNIQUE INDEX ux_stock_moves_claim ON sales.stock_moves (ref) WHERE kind = 'CLAIM';
CREATE UNIQUE INDEX ux_stock_moves_handed_over ON sales.stock_moves (retailer_order_id, sku) WHERE kind = 'DELIVERED';

-- Retailer orders waiting for their distributor today move over as orders from the distributor's stock, with the
-- same lines; the Golden Cement drafts they were are cancelled (sales never saw them).
DO $$
DECLARE
    o record;
    n bigint;
    rid uuid;
    yr int := extract(year FROM now() AT TIME ZONE 'Africa/Accra');
BEGIN
    FOR o IN
        SELECT so.*, s.name AS site_name
        FROM sales.orders so LEFT JOIN sales.delivery_sites s ON s.id = so.site_id
        WHERE so.review_status = 'PENDING' AND so.status IN ('DRAFT', 'RETURNED')
        ORDER BY so.review_requested_at NULLS LAST, so.created_at
    LOOP
        INSERT INTO platform.number_series (series, year, next_no) VALUES ('RO', yr, 1) ON CONFLICT DO NOTHING;
        UPDATE platform.number_series SET next_no = next_no + 1 WHERE series = 'RO' AND year = yr RETURNING next_no - 1 INTO n;
        rid := gen_random_uuid();
        INSERT INTO sales.retailer_orders (id, order_no, customer_id, retailer_id, retailer_name, status, handover, deliver_to,
                                           wanted_on, note, tonnes, moved_from, created_at, updated_at)
        VALUES (rid, format('RO-%s-%s', yr, lpad(n::text, 6, '0')), o.customer_id, o.created_by, coalesce(o.created_name, 'Retailer'),
                'WAITING', CASE WHEN o.collection = 'DELIVERY' THEN 'DELIVER' ELSE 'COLLECT' END,
                CASE WHEN o.collection = 'DELIVERY' THEN coalesce(o.site_name, 'Their site') END,
                greatest(o.requested_date, (now() AT TIME ZONE 'Africa/Accra')::date), o.notes, o.tonnes, o.id,
                coalesce(o.review_requested_at, o.created_at), now());
        INSERT INTO sales.retailer_order_lines (order_id, line_no, sku, description, quantity, uom, tonnes)
        SELECT rid, row_number() OVER (ORDER BY l.line_no), l.sku, l.description, l.quantity, l.uom, l.tonnes
        FROM sales.order_lines l WHERE l.order_id = o.id AND l.kind = 'PRODUCT';
        UPDATE sales.orders SET status = 'CANCELLED', review_status = 'DECLINED', review_note = 'Moved to your distributor''s stock as '
                || format('RO-%s-%s', yr, lpad(n::text, 6, '0')), updated_at = now()
        WHERE id = o.id;
        INSERT INTO sales.order_events (order_id, actor_name, kind, from_status, to_status, note)
        VALUES (o.id, 'System', 'MOVED_TO_STOCK', o.status, 'CANCELLED',
                'Retailers now order from their distributor''s stock: moved to ' || format('RO-%s-%s', yr, lpad(n::text, 6, '0')));
    END LOOP;
END
$$;
