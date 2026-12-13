-- A truck weighed at two bridges was dispatched as of its ticket's first weighing, the empty one, not when it was weighed
-- out loaded. Its slip and ticket now carry the loaded weighing's time. A truck the sales manager released later keeps the
-- release time; a truck that left with no gate record left when it was dispatched.
UPDATE sales.loading_slips l
SET dispatched_at = t.gross_at,
    left_at = CASE WHEN l.left_at = l.dispatched_at THEN t.gross_at ELSE l.left_at END
FROM weighbridge.tickets t
WHERE t.slip_id = l.id AND t.voided_at IS NULL AND t.outcome = 'DISPATCHED' AND t.gross_at IS NOT NULL
  AND l.status = 'DISPATCHED' AND l.dispatched_at < t.gross_at;

UPDATE weighbridge.tickets
SET dispatched_at = gross_at
WHERE outcome = 'DISPATCHED' AND gross_at IS NOT NULL AND dispatched_at < gross_at;
