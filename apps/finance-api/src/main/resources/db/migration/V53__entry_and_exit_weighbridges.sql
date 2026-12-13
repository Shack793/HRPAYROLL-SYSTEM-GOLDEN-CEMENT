-- Two weighbridges: the entry bridge weighs a truck as it comes in, the exit bridge as it leaves. A cement truck is
-- weighed empty at entry (its tare) and loaded at exit (its gross); a delivery of raw material the other way round.
-- The net is always the exit weighing against the same visit's entry weighing, on one ticket.
--
-- Each weight now says where, when and how it was taken. When the exit bridge prints its own ticket number, that
-- number is kept on the visit's ticket, so the software sending it again never counts it twice.
--
-- A ticket is tied to the truck's gate pass when it is first weighed. One weighed at the entry bridge with no gate
-- entry is flagged for the gate. The empty weight is compared with the truck's usual one, and a large difference is
-- noted (never blocked).

ALTER TABLE weighbridge.tickets
  ADD COLUMN tare_bridge        text          CHECK (tare_bridge IN ('ENTRY', 'EXIT')),
  ADD COLUMN tare_at            timestamptz,
  ADD COLUMN tare_by            text          CHECK (char_length(tare_by) <= 120),
  ADD COLUMN tare_source        text          CHECK (tare_source IN ('SCALE', 'MANUAL')),
  ADD COLUMN gross_bridge       text          CHECK (gross_bridge IN ('ENTRY', 'EXIT')),
  ADD COLUMN gross_at           timestamptz,
  ADD COLUMN gross_by           text          CHECK (char_length(gross_by) <= 120),
  ADD COLUMN gross_source       text          CHECK (gross_source IN ('SCALE', 'MANUAL')),
  -- The other bridge's own ticket number, when it printed one for the second weighing.
  ADD COLUMN second_ticket_no   text          UNIQUE CHECK (length(second_ticket_no) BETWEEN 1 AND 64),
  -- A second weighing logged by hand from a tablet: sent again, it counts once.
  ADD COLUMN second_client_ref  text          UNIQUE CHECK (char_length(second_client_ref) <= 100),
  ADD COLUMN gate_pass_id       uuid          REFERENCES weighbridge.gate_passes (id),
  ADD COLUMN usual_tare_kg      numeric(12,1) CHECK (usual_tare_kg > 0),
  ADD COLUMN tare_note          text          CHECK (char_length(tare_note) <= 300),
  ADD COLUMN gate_note          text          CHECK (char_length(gate_note) <= 300);

CREATE INDEX ix_wb_tickets_gate_pass ON weighbridge.tickets (gate_pass_id) WHERE gate_pass_id IS NOT NULL;
-- The exit bridge looks for this truck's open weighing: one weight, not voided.
CREATE INDEX ix_wb_tickets_open ON weighbridge.tickets (vehicle_key, weighed_at DESC)
  WHERE voided_at IS NULL AND (gross_kg IS NULL) <> (tare_kg IS NULL);
CREATE INDEX ix_wb_tickets_gate_note ON weighbridge.tickets (weighed_at DESC) WHERE gate_note IS NOT NULL AND voided_at IS NULL;

-- What is already recorded: each weight was taken when the ticket says, and a second weight from the software when
-- its history says it came. Which bridge is not known for these.
ALTER TABLE weighbridge.tickets DISABLE TRIGGER tickets_guard;
UPDATE weighbridge.tickets SET
  tare_at = CASE WHEN tare_kg IS NOT NULL THEN weighed_at END,
  tare_source = CASE WHEN tare_kg IS NOT NULL THEN source END,
  tare_by = CASE WHEN tare_kg IS NOT NULL THEN operator_name END,
  gross_at = CASE WHEN gross_kg IS NOT NULL THEN weighed_at END,
  gross_source = CASE WHEN gross_kg IS NOT NULL THEN source END,
  gross_by = CASE WHEN gross_kg IS NOT NULL THEN operator_name END;
UPDATE weighbridge.tickets t SET
  gross_at = CASE WHEN t.operation = 'DISPATCH' THEN w.at ELSE t.gross_at END,
  tare_at = CASE WHEN t.operation = 'RECEIPT' THEN w.at ELSE t.tare_at END
FROM (SELECT ticket_id, min(at) AS at FROM weighbridge.ticket_logs WHERE action = 'weight' GROUP BY ticket_id) w
WHERE w.ticket_id = t.id AND t.gross_kg IS NOT NULL AND t.tare_kg IS NOT NULL;
ALTER TABLE weighbridge.tickets ENABLE TRIGGER tickets_guard;

-- A hand-logged ticket may now carry one weight, the other coming from either bridge later. A weighing logged by hand
-- on the software's ticket brings that ticket to the supervisor's review, with its reason.
DO $body$
DECLARE c record;
BEGIN
  FOR c IN SELECT conname, pg_get_constraintdef(oid) AS def FROM pg_constraint
           WHERE conrelid = 'weighbridge.tickets'::regclass AND contype = 'c' LOOP
    IF c.def LIKE '%(source = ''MANUAL''::text) = (review_status IS NOT NULL)%'
       OR (c.def LIKE '%source = ''SCALE''::text%' AND c.def LIKE '%reason IS NOT NULL%' AND c.def LIKE '%tare_kg IS NOT NULL%') THEN
      EXECUTE format('ALTER TABLE weighbridge.tickets DROP CONSTRAINT %I', c.conname);
    END IF;
  END LOOP;
END $body$;

ALTER TABLE weighbridge.tickets
  ADD CONSTRAINT tickets_manual_reviewed CHECK (source <> 'MANUAL' OR review_status IS NOT NULL),
  ADD CONSTRAINT tickets_review_has_reason CHECK (review_status IS NULL OR reason IS NOT NULL),
  ADD CONSTRAINT tickets_manual_weight CHECK (source = 'SCALE' OR (reason IS NOT NULL AND (gross_kg IS NOT NULL OR tare_kg IS NOT NULL))),
  ADD CONSTRAINT tickets_weight_details CHECK ((tare_kg IS NULL) = (tare_at IS NULL) AND (gross_kg IS NULL) = (gross_at IS NULL));

-- Once a weight is recorded, where, when and how it was taken never change either.
CREATE OR REPLACE FUNCTION weighbridge.guard_ticket() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Weighbridge tickets are never deleted; void it with a reason' USING ERRCODE = 'P0001';
  END IF;
  IF NEW.ticket_no IS DISTINCT FROM OLD.ticket_no OR NEW.source IS DISTINCT FROM OLD.source
     OR NEW.operation IS DISTINCT FROM OLD.operation OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg
     OR (OLD.gross_kg IS NOT NULL AND NEW.gross_kg IS DISTINCT FROM OLD.gross_kg)
     OR (OLD.tare_kg IS NOT NULL AND NEW.tare_kg IS DISTINCT FROM OLD.tare_kg)
     OR (OLD.tare_at IS NOT NULL AND (NEW.tare_at IS DISTINCT FROM OLD.tare_at OR NEW.tare_bridge IS DISTINCT FROM OLD.tare_bridge
         OR NEW.tare_source IS DISTINCT FROM OLD.tare_source))
     OR (OLD.gross_at IS NOT NULL AND (NEW.gross_at IS DISTINCT FROM OLD.gross_at OR NEW.gross_bridge IS DISTINCT FROM OLD.gross_bridge
         OR NEW.gross_source IS DISTINCT FROM OLD.gross_source))
     OR (OLD.second_ticket_no IS NOT NULL AND NEW.second_ticket_no IS DISTINCT FROM OLD.second_ticket_no)
     OR NEW.weighed_at < OLD.weighed_at THEN
    RAISE EXCEPTION 'Ticket %: recorded weights never change; void it and log a correction', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.voided_at IS NOT NULL AND (NEW.voided_at IS DISTINCT FROM OLD.voided_at OR NEW.outcome IS DISTINCT FROM OLD.outcome) THEN
    RAISE EXCEPTION 'Ticket % is voided and stays that way', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END $fn$;
