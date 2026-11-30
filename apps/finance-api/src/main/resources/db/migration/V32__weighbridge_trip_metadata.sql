ALTER TABLE sales.weighbridge_trips ADD COLUMN metadata jsonb NOT NULL DEFAULT '{}'::jsonb;
