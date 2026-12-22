CREATE TABLE procurement.delivery_appointments (
  id uuid PRIMARY KEY,
  appointment_no text NOT NULL UNIQUE,
  order_id uuid NOT NULL REFERENCES procurement.orders(id),
  order_line_id uuid NOT NULL REFERENCES procurement.order_lines(id),
  vehicle_reg text NOT NULL,
  vehicle_key text GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]', '', 'g'))) STORED,
  driver_name text NOT NULL,
  driver_phone text NOT NULL,
  expected_quantity numeric(19,3) NOT NULL CHECK (expected_quantity > 0),
  arrival_from timestamptz NOT NULL,
  arrival_to timestamptz NOT NULL CHECK (arrival_to > arrival_from),
  status text NOT NULL CHECK (status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED','RECEIVED','COMPLETED','CANCELLED','VOIDED')),
  exception_reason text,
  exception_requested_by text,
  exception_approved_by text,
  exception_approved_name text,
  exception_approved_at timestamptz,
  cancellation_reason text,
  gate_pass_id uuid UNIQUE,
  ticket_id uuid UNIQUE,
  received_quantity numeric(19,3),
  created_by text NOT NULL,
  created_name text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  arrived_at timestamptz,
  received_at timestamptz,
  departed_at timestamptz
);
CREATE INDEX ix_supplier_arrival_day ON procurement.delivery_appointments(arrival_from, status);
CREATE INDEX ix_supplier_arrival_vehicle ON procurement.delivery_appointments(vehicle_key, status);
ALTER TABLE weighbridge.gate_passes ADD COLUMN delivery_appointment_id uuid UNIQUE REFERENCES procurement.delivery_appointments(id);
ALTER TABLE weighbridge.tickets ADD COLUMN delivery_appointment_id uuid REFERENCES procurement.delivery_appointments(id);
ALTER TABLE procurement.receipts ADD COLUMN delivery_appointment_id uuid UNIQUE REFERENCES procurement.delivery_appointments(id);
CREATE TRIGGER delivery_appointments_keep BEFORE DELETE ON procurement.delivery_appointments
  FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();
