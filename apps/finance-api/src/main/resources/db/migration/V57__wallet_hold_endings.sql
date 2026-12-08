-- The distributor's wallet shows money coming back to spend when an order's hold ends (collection time ran out, the
-- order was cancelled, a payment was reversed). Keep when and why each hold ended.
ALTER TABLE creditcontrol.reservations
  ADD COLUMN IF NOT EXISTS released_at    timestamptz,
  ADD COLUMN IF NOT EXISTS release_reason text;

-- Holds released before this: the audit trail has when and why.
UPDATE creditcontrol.reservations r
   SET released_at = a.at, release_reason = a.after_state ->> 'reason'
  FROM (SELECT DISTINCT ON (entity_id) entity_id, at, after_state
          FROM platform.audit_log
         WHERE action = 'credit.reservation_released'
         ORDER BY entity_id, at DESC) a
 WHERE r.status = 'RELEASED' AND r.released_at IS NULL AND a.entity_id = r.id::text;

-- Holds that simply ran out ended at their expiry.
UPDATE creditcontrol.reservations
   SET released_at = expires_at, release_reason = 'The hold ran out'
 WHERE status = 'EXPIRED' AND released_at IS NULL;

CREATE INDEX IF NOT EXISTS reservations_customer_ended
    ON creditcontrol.reservations (customer_id, released_at DESC) WHERE released_at IS NOT NULL;
