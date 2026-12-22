-- A corrected weighing keeps the voided receipt in history and creates one new active receipt for the same booking.
ALTER TABLE procurement.receipts DROP CONSTRAINT receipts_delivery_appointment_id_key;
CREATE UNIQUE INDEX ux_procurement_active_delivery_appointment
  ON procurement.receipts(delivery_appointment_id)
  WHERE delivery_appointment_id IS NOT NULL AND voided_at IS NULL;
