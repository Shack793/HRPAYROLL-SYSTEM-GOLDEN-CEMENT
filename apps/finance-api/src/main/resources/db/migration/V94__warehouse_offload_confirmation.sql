-- A delivery is offloaded at the raw materials warehouse between its two weighings. The warehouse confirms it, into a bay,
-- before the exit bridge weighs the truck empty and the load goes into stock; or refuses the load, and the truck leaves with it.
ALTER TABLE weighbridge.tickets
  ADD COLUMN offloaded_at   timestamptz,
  ADD COLUMN offloaded_by   text,
  ADD COLUMN offloaded_name text,
  ADD COLUMN offload_bay    text CHECK (offload_bay IN ('CLINKER', 'GYPSUM', 'LIMESTONE', 'OTHER')),
  ADD COLUMN offload_note   text,
  ADD COLUMN refused_at     timestamptz,
  ADD COLUMN refused_by     text,
  ADD COLUMN refused_name   text,
  ADD COLUMN refusal_reason text,
  ADD CONSTRAINT tickets_offloaded_or_refused CHECK (offloaded_at IS NULL OR refused_at IS NULL),
  ADD CONSTRAINT tickets_refusal_has_reason CHECK (refused_at IS NULL OR refusal_reason IS NOT NULL),
  ADD CONSTRAINT tickets_offload_is_material_in CHECK (operation = 'RECEIPT' OR (offloaded_at IS NULL AND refused_at IS NULL));

ALTER TABLE weighbridge.tickets DROP CONSTRAINT tickets_outcome_check,
  ADD CONSTRAINT tickets_outcome_check CHECK (outcome IN ('RECORDED', 'UNMATCHED', 'NOT_CLEARED', 'WEIGHED_IN', 'SALES_HOLD', 'DISPATCHED',
                                                          'RELOADED', 'RECEIVED', 'REFUSED'));

-- Loads weighed in full before this step had no warehouse confirmation: they count as offloaded when the visit's last weight was taken.
UPDATE weighbridge.tickets
   SET offloaded_at = greatest(coalesce(tare_at, weighed_at), coalesce(gross_at, weighed_at))
 WHERE operation = 'RECEIPT' AND gross_kg IS NOT NULL AND tare_kg IS NOT NULL;

CREATE INDEX ix_tickets_to_offload ON weighbridge.tickets (weighed_at)
  WHERE operation = 'RECEIPT' AND voided_at IS NULL AND gross_kg IS NOT NULL AND offloaded_at IS NULL AND refused_at IS NULL;

-- A booked delivery the warehouse refused: the truck takes the load back, and Procurement books the next one.
ALTER TABLE procurement.delivery_appointments DROP CONSTRAINT delivery_appointments_status_check,
  ADD CONSTRAINT delivery_appointments_status_check CHECK (status IN ('SCHEDULED', 'AWAITING_EXCEPTION', 'ARRIVED', 'RECEIVED', 'COMPLETED',
                                                                      'CANCELLED', 'VOIDED', 'REFUSED')),
  ADD COLUMN refusal_reason text,
  ADD COLUMN refused_at     timestamptz;
