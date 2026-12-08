-- One weighbridge for every truck. Cement collections join the raw-material tickets (V33): a distributor's
-- or company truck is weighed empty on arrival and loaded on leaving, against its loading slip. The gate
-- records each truck in and out. The separate cement-ticket intake and site-trip tables from V23-V27,
-- which duplicated this, are retired.

-- ---------------------------------------------------------------- cement tickets
ALTER TABLE weighbridge.tickets DROP CONSTRAINT IF EXISTS tickets_kind_check;
ALTER TABLE weighbridge.tickets ADD CONSTRAINT tickets_kind_check
    CHECK (kind IN ('SUPPLIER_DELIVERY', 'FLEET_PICKUP', 'CEMENT_DISPATCH'));

-- SALES_HOLD: weighed loaded but outside the slip's tolerance, waiting for the sales manager.
-- RELOADED: sent back to be loaded again; a new ticket continues on the same empty weight.
ALTER TABLE weighbridge.tickets DROP CONSTRAINT IF EXISTS tickets_status_check;
ALTER TABLE weighbridge.tickets ADD CONSTRAINT tickets_status_check
    CHECK (status IN ('OPEN', 'HELD', 'AWAITING_OFFLOAD', 'SALES_HOLD', 'COMPLETED', 'RELOADED', 'CANCELLED'));

-- A completed raw-material ticket needs its offload; a cement truck has nothing to offload here.
DO $$
DECLARE c record;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint
             WHERE conrelid = 'weighbridge.tickets'::regclass AND contype = 'c'
               AND pg_get_constraintdef(oid) LIKE '%offload_by IS NOT NULL%' AND pg_get_constraintdef(oid) LIKE '%received_kg IS NOT NULL%'
    LOOP
        EXECUTE format('ALTER TABLE weighbridge.tickets DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;
ALTER TABLE weighbridge.tickets ADD CONSTRAINT tickets_completed_offload_check
    CHECK (status <> 'COMPLETED' OR kind = 'CEMENT_DISPATCH' OR (offload_by IS NOT NULL AND received_kg IS NOT NULL));

ALTER TABLE weighbridge.tickets
    ADD COLUMN slip_id       uuid REFERENCES sales.loading_slips (id),
    ADD COLUMN slip_no       text,
    ADD COLUMN order_no      text,
    ADD COLUMN customer_name text,
    ADD COLUMN expected_kg   numeric(12,1),
    ADD COLUMN dispatched_at timestamptz,
    ADD COLUMN invoice_no    text,
    ADD COLUMN reload_of     uuid REFERENCES weighbridge.tickets (id);
ALTER TABLE weighbridge.tickets ADD CONSTRAINT tickets_cement_slip_check
    CHECK (kind <> 'CEMENT_DISPATCH' OR (slip_id IS NOT NULL AND slip_no IS NOT NULL));

-- One live ticket per loading slip; a reloaded or cancelled one doesn't count.
CREATE UNIQUE INDEX ux_tickets_slip_live ON weighbridge.tickets (slip_id)
    WHERE slip_id IS NOT NULL AND status IN ('OPEN', 'HELD', 'SALES_HOLD', 'COMPLETED');

-- The trucks on site now include cement trucks waiting for the sales manager.
DROP INDEX IF EXISTS weighbridge.ux_tickets_vehicle_in_progress;
CREATE UNIQUE INDEX ux_tickets_vehicle_in_progress ON weighbridge.tickets (vehicle_key)
    WHERE status IN ('OPEN', 'HELD', 'AWAITING_OFFLOAD', 'SALES_HOLD');

-- Recorded weights still never change; a reloaded ticket is finished like a completed or cancelled one.
CREATE OR REPLACE FUNCTION weighbridge.guard_ticket() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Weighbridge tickets are never deleted; cancel it with a reason' USING ERRCODE = 'P0001';
  END IF;
  IF NEW.first_kg IS DISTINCT FROM OLD.first_kg OR NEW.first_at IS DISTINCT FROM OLD.first_at
     OR NEW.first_source IS DISTINCT FROM OLD.first_source OR NEW.kind IS DISTINCT FROM OLD.kind
     OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg OR NEW.ticket_no IS DISTINCT FROM OLD.ticket_no
     OR NEW.slip_id IS DISTINCT FROM OLD.slip_id
     OR (OLD.second_kg IS NOT NULL AND (NEW.second_kg IS DISTINCT FROM OLD.second_kg OR NEW.second_at IS DISTINCT FROM OLD.second_at))
     OR (OLD.net_kg IS NOT NULL AND (NEW.net_kg IS DISTINCT FROM OLD.net_kg OR NEW.gross_kg IS DISTINCT FROM OLD.gross_kg
                                    OR NEW.tare_kg IS DISTINCT FROM OLD.tare_kg)) THEN
    RAISE EXCEPTION 'Ticket %: recorded weights never change; request a correction', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status IN ('COMPLETED', 'CANCELLED', 'RELOADED') AND NEW.status IS DISTINCT FROM OLD.status THEN
    RAISE EXCEPTION 'Ticket % is % and stays that way', OLD.ticket_no, lower(OLD.status) USING ERRCODE = 'P0001';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END $$;

-- ---------------------------------------------------------------- the gate
-- Each truck in and out. A cement truck is let in on its loading slip and let out once it has been
-- dispatched and its documents checked; any other truck is recorded with its purpose.
CREATE TABLE weighbridge.gate_passes (
  id            uuid        PRIMARY KEY,
  pass_no       text        NOT NULL UNIQUE,
  purpose       text        NOT NULL CHECK (purpose IN ('CEMENT_DISPATCH', 'SUPPLIER_DELIVERY', 'OTHER')),
  vehicle_reg   text        NOT NULL CHECK (length(vehicle_reg) BETWEEN 3 AND 20),
  vehicle_key   text        GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]', '', 'g'))) STORED,
  slip_id       uuid        REFERENCES sales.loading_slips (id),
  slip_no       text,
  order_no      text,
  party         text,
  driver_name   text,
  note          text,
  status        text        NOT NULL DEFAULT 'ON_SITE' CHECK (status IN ('ON_SITE', 'LEFT')),
  entered_at    timestamptz NOT NULL,
  entered_by    text        NOT NULL,
  entered_name  text        NOT NULL,
  exited_at     timestamptz,
  exited_by     text,
  exited_name   text,
  exit_ref      text,
  CHECK (purpose <> 'CEMENT_DISPATCH' OR slip_id IS NOT NULL),
  CHECK (status <> 'LEFT' OR (exited_at IS NOT NULL AND exited_by IS NOT NULL AND exited_at >= entered_at))
);
CREATE UNIQUE INDEX ux_gate_on_site ON weighbridge.gate_passes (vehicle_key) WHERE status = 'ON_SITE';
CREATE UNIQUE INDEX ux_gate_slip ON weighbridge.gate_passes (slip_id) WHERE slip_id IS NOT NULL;
CREATE INDEX ix_gate_entered ON weighbridge.gate_passes (entered_at);

CREATE FUNCTION weighbridge.guard_pass() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Gate passes are never deleted' USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status = 'LEFT' THEN
    RAISE EXCEPTION 'Gate pass % is closed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF NEW.entered_at IS DISTINCT FROM OLD.entered_at OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg OR NEW.slip_id IS DISTINCT FROM OLD.slip_id THEN
    RAISE EXCEPTION 'Gate pass %: the entry is not changed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER gate_passes_guard BEFORE UPDATE OR DELETE ON weighbridge.gate_passes FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_pass();

-- ---------------------------------------------------------------- retired duplicates (V23-V27)
DROP TABLE IF EXISTS sales.weighbridge_gate_exits, sales.weighbridge_receipt_ledger, sales.weighbridge_trip_events,
    sales.weighbridge_trips, sales.weighbridge_ticket_events, sales.weighbridge_tickets, sales.weighbridge_site_policy,
    sales.weighbridge_sources CASCADE;
