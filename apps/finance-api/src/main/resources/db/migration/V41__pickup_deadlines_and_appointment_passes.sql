ALTER TABLE sales.orders ADD COLUMN fully_paid_at timestamptz, ADD COLUMN pickup_deadline timestamptz, ADD COLUMN pickup_expired_at timestamptz;
CREATE INDEX ON sales.orders(pickup_deadline) WHERE pickup_deadline IS NOT NULL AND pickup_expired_at IS NULL;
-- Existing orders are not retroactively cancelled by installing this policy.
ALTER TABLE fleet.appointments ADD COLUMN outbound_token text NOT NULL DEFAULT encode(gen_random_bytes(16), 'hex'),
 ADD COLUMN inbound_token text NOT NULL DEFAULT encode(gen_random_bytes(16), 'hex'),
 ADD COLUMN outbound_used_at timestamptz, ADD COLUMN inbound_used_at timestamptz;
CREATE UNIQUE INDEX ON fleet.appointments(outbound_token);
CREATE UNIQUE INDEX ON fleet.appointments(inbound_token);
CREATE FUNCTION fleet.consume_appointment_passes() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.status IN ('DEPARTED','RETURNED','COMPLETED','CANCELLED') THEN NEW.outbound_used_at := coalesce(NEW.outbound_used_at, now()); END IF;
 IF NEW.status IN ('RETURNED','COMPLETED','CANCELLED') THEN NEW.inbound_used_at := coalesce(NEW.inbound_used_at, now()); END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER consume_appointment_passes BEFORE INSERT OR UPDATE ON fleet.appointments FOR EACH ROW EXECUTE FUNCTION fleet.consume_appointment_passes();
UPDATE fleet.appointments SET status = status WHERE status <> 'SCHEDULED';

ALTER TABLE sales.loading_slips ADD COLUMN pickup_at timestamptz;
