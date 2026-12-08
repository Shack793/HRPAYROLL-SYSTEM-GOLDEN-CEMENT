-- Weighings logged by hand no longer wait for a supervisor, and no longer need a reason: each is approved as it is logged.

-- A ticket logged by hand needs a weight, not a reason.
ALTER TABLE weighbridge.tickets
  DROP CONSTRAINT IF EXISTS tickets_review_has_reason,
  DROP CONSTRAINT IF EXISTS tickets_manual_weight;
ALTER TABLE weighbridge.tickets
  ADD CONSTRAINT tickets_manual_weight CHECK (source = 'SCALE' OR gross_kg IS NOT NULL OR tare_kg IS NOT NULL);

-- The ones still waiting from before are approved the same way, so none is left waiting for a review that no longer happens.
-- Rejected ones stay rejected (they still need correcting or voiding), and voided ones keep their state.
UPDATE weighbridge.tickets
SET review_status = 'APPROVED', reviewed_by = NULL, reviewed_name = 'Approved automatically', reviewed_at = now()
WHERE review_status = 'PENDING' AND voided_at IS NULL;
