-- Other goods (not over the weighbridge) are counted at the gate before they come in. The count is what the
-- truck brought: nothing more can be received against its booking.
ALTER TABLE procurement.delivery_appointments
  ADD COLUMN gate_counted_quantity numeric(19,3) CHECK (gate_counted_quantity IS NULL OR gate_counted_quantity > 0),
  ADD COLUMN gate_counted_at timestamptz,
  ADD COLUMN gate_counted_name text;

-- A supplier bill for a purchase order waits until every truck on the order is in (offloaded and confirmed),
-- and the order is fully delivered or closed short. waiting_since marks a bill parked before approval: it goes to
-- the finance manager by itself once the trucks are in.
ALTER TABLE payables.bills
  ADD COLUMN waiting_for_trucks text,
  ADD COLUMN waiting_since timestamptz;
