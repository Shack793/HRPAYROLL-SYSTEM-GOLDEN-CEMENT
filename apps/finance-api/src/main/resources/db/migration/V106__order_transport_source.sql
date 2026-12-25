ALTER TABLE sales.orders ADD COLUMN transport_source text NOT NULL DEFAULT 'OWN' CHECK (transport_source IN ('OWN', 'COMPANY'));
