-- The entry on a gate pass stays as written, with one exception: a truck still on site that the weighbridge weighed on another
-- of its own slips takes its pass along to that slip. Only the weighbridge does it, inside its own transaction.
CREATE OR REPLACE FUNCTION weighbridge.guard_pass() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Gate passes are never deleted' USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status = 'LEFT' THEN
    RAISE EXCEPTION 'Gate pass % is closed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF NEW.entered_at IS DISTINCT FROM OLD.entered_at OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg THEN
    RAISE EXCEPTION 'Gate pass %: the entry is not changed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF NEW.slip_id IS DISTINCT FROM OLD.slip_id
     AND NOT (OLD.status = 'ON_SITE' AND coalesce(current_setting('weighbridge.pass_follows_load', true), '') = 'on') THEN
    RAISE EXCEPTION 'Gate pass %: the entry is not changed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;

-- A truck on site that the weighbridge weighed on another of its own slips than the one the gate let it in on, while that slip was
-- never weighed: its gate pass follows the load, as the weighbridge now does itself, so the gate checks the papers of what the
-- truck carries and can let it out. The slip it came in on waits for the truck's next trip.
SELECT set_config('weighbridge.pass_follows_load', 'on', true);

WITH moved AS (
    SELECT DISTINCT ON (p.id) p.id, s.id AS slip_id, s.slip_no, o.order_no, c.name AS party, came.slip_no AS came_no
    FROM weighbridge.gate_passes p
    JOIN weighbridge.tickets t ON t.gate_pass_id = p.id AND t.voided_at IS NULL AND t.operation = 'DISPATCH'
                              AND t.slip_id IS NOT NULL AND t.slip_id <> p.slip_id
    JOIN sales.loading_slips came ON came.id = p.slip_id AND came.status = 'ISSUED'
    JOIN sales.loading_slips s ON s.id = t.slip_id AND upper(regexp_replace(coalesce(s.vehicle_reg, ''), '[\s-]', '', 'g')) = p.vehicle_key
    JOIN sales.orders o ON o.id = s.order_id
    JOIN customers.customers c ON c.id = o.customer_id
    WHERE p.status = 'ON_SITE'
      AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes q WHERE q.slip_id = s.id)
    ORDER BY p.id, t.weighed_at DESC
)
UPDATE weighbridge.gate_passes p
SET slip_id = m.slip_id, slip_no = m.slip_no, order_no = m.order_no, party = m.party,
    note = concat_ws(' ', p.note, 'Came in on ' || m.came_no || '; weighed on ' || m.slip_no || '.')
FROM moved m
WHERE p.id = m.id;

SELECT set_config('weighbridge.pass_follows_load', '', true);
