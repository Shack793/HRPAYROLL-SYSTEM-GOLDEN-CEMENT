-- A second scale pass updates the same ticket. Preserve its latest import time independently of
-- creation time and subsequent business actions so the intake feed shows the latest actual arrivals.
ALTER TABLE weighbridge.tickets ADD COLUMN last_imported_at timestamptz;
UPDATE weighbridge.tickets SET last_imported_at = updated_at WHERE source = 'SCALE';
CREATE INDEX ix_wb_latest_import ON weighbridge.tickets(last_imported_at DESC, id DESC) WHERE source = 'SCALE';
