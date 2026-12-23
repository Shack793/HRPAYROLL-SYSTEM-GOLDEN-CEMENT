-- One quantity per truck for each product line: bags shared evenly over trucks of 800-1,000 bags, or the bulk
-- tankers chosen (30 t, 50 t). Lines saved before this keep splitting into whole trucks of per_truck.
ALTER TABLE sales.order_lines ADD COLUMN loads numeric(14,3)[];
ALTER TABLE sales.order_lines ADD CONSTRAINT order_lines_loads_positive
    CHECK (loads IS NULL OR (cardinality(loads) BETWEEN 1 AND 200 AND 0 < ALL (loads)));
