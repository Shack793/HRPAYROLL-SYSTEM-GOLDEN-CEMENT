-- The loaded weight the loading bay notes when it marks a truck loaded. The exit bridge's weigh-out starts from it;
-- until then it is only a note, and the ticket's own weights stay as the bridges logged them.
ALTER TABLE weighbridge.tickets
  ADD COLUMN bay_gross_kg numeric(12,1) CHECK (bay_gross_kg > 0 AND bay_gross_kg <= 150000),
  ADD CONSTRAINT tickets_bay_gross_over_tare CHECK (bay_gross_kg IS NULL OR tare_kg IS NULL OR bay_gross_kg > tare_kg);
