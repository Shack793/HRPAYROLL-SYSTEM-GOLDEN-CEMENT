-- A Golden Cement truck delivering to the distributor's site is invoiced when the distributor confirms the delivery, not as it
-- leaves the plant. The slip says it is a company truck; the driver's report and the distributor's confirmation are kept apart.
ALTER TABLE sales.loading_slips
    ADD COLUMN company_truck boolean NOT NULL DEFAULT false,
    ADD COLUMN driver_delivered_at timestamptz,
    ADD COLUMN driver_received_by text,
    ADD COLUMN delivery_confirmed_at timestamptz,
    ADD COLUMN delivery_confirmed_by text,
    ADD COLUMN delivery_auto_confirmed boolean NOT NULL DEFAULT false,
    ADD COLUMN released_over_tolerance text;

-- Trucks the appointment officer has already booked from the company fleet.
UPDATE sales.loading_slips l SET company_truck = true
FROM fleet.appointments a
WHERE a.trip_ref = l.slip_no AND a.purpose = 'FINISHED_PRODUCT_DELIVERY' AND a.status <> 'CANCELLED' AND l.status <> 'CANCELLED';

-- Company trucks already billed at the exit before this change count as confirmed, so nothing bills them twice.
UPDATE sales.loading_slips SET delivery_confirmed_at = coalesce(received_at, dispatched_at), delivery_confirmed_by = 'Billed at the exit'
WHERE company_truck AND status = 'DISPATCHED' AND invoice_id IS NOT NULL;
-- Waiting for the distributor: the auto-invoice job and the portal look these up.
CREATE INDEX loading_slips_awaiting_confirmation ON sales.loading_slips (dispatched_at)
    WHERE company_truck AND status = 'DISPATCHED' AND delivery_confirmed_at IS NULL;
