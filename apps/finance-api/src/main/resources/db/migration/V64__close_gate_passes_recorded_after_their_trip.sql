-- A truck the gate recorded late on a weighing whose trip had already ended (the truck had come through the gate again since)
-- was put on site with no weighing of its own: it could never be let out, and it kept the truck from coming in. The gate no
-- longer offers such a trip; passes already recorded that way are closed as recorded in error, at the time they were made.
WITH ghost AS (
    SELECT p.id, p.slip_id, min(q.pass_no) AS since
    FROM weighbridge.gate_passes p
    JOIN weighbridge.tickets t ON t.slip_id = p.slip_id AND t.voided_at IS NULL AND t.gate_pass_id IS NULL
    JOIN weighbridge.gate_passes q ON q.vehicle_key = p.vehicle_key AND q.id <> p.id AND q.entered_at > t.weighed_at AND q.entered_at < p.entered_at
    WHERE p.status = 'ON_SITE' AND p.purpose = 'CEMENT_DISPATCH'
      AND NOT EXISTS (SELECT 1 FROM weighbridge.tickets x WHERE x.gate_pass_id = p.id)
    GROUP BY p.id, p.slip_id
), closed AS (
    UPDATE weighbridge.gate_passes p
    SET status = 'LEFT', exited_at = p.entered_at, exited_by = 'system', exited_name = 'System',
        note = concat_ws(' ', p.note, 'Closed: recorded in error, after its trip had ended (' || g.since || ' came in since).')
    FROM ghost g
    WHERE p.id = g.id
    RETURNING p.slip_id
)
UPDATE sales.loading_slips l SET left_at = l.dispatched_at
WHERE l.id IN (SELECT slip_id FROM closed) AND l.status = 'DISPATCHED' AND l.left_at IS NULL;
