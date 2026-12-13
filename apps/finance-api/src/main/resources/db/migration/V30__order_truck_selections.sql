CREATE TABLE sales.order_trucks (
 order_id uuid NOT NULL REFERENCES sales.orders(id),
 sku text NOT NULL REFERENCES pricing.products(sku),
 load_index integer NOT NULL CHECK(load_index>0),
 truck_id uuid NOT NULL REFERENCES sales.trucks(id),
 PRIMARY KEY(order_id,sku,load_index),
 UNIQUE(order_id,truck_id)
);
