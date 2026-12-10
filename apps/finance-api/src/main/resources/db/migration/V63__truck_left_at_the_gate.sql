-- When a truck left the plant: the moment the gate let it out, not its weigh-out. The distributor hears it then.
ALTER TABLE sales.loading_slips ADD COLUMN left_at timestamptz;

-- Trucks already out: the gate's exit time, or, with no gate record, their dispatch as before. A truck the gate still has on
-- site has not left.
UPDATE sales.loading_slips l
SET left_at = coalesce((SELECT max(p.exited_at) FROM weighbridge.gate_passes p WHERE p.slip_id = l.id AND p.status = 'LEFT'), l.dispatched_at)
WHERE l.status = 'DISPATCHED'
  AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes p WHERE p.slip_id = l.id AND p.status = 'ON_SITE');
