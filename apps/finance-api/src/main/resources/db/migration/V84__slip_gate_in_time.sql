-- When the gate let each truck in on its slip, so the distributor's truck board shows every time: in at the gate,
-- weighed empty, loaded, weighed full, out of the gate.
ALTER TABLE sales.loading_slips ADD COLUMN entered_at timestamptz;

UPDATE sales.loading_slips l SET entered_at = p.entered_at
FROM (SELECT DISTINCT ON (slip_id) slip_id, entered_at FROM weighbridge.gate_passes
      WHERE slip_id IS NOT NULL ORDER BY slip_id, entered_at) p
WHERE p.slip_id = l.id AND l.entered_at IS NULL;
