-- The weighbridge, SmartPort's way. Every weighing is one ticket: the truck, its gross and tare and the
-- net between them. A ticket comes either from the weighbridge software through the API (its own ticket
-- number; a second post with the same number adds the weight that was missing) or from Manual Entry,
-- when the scale or its software is down (our own number, a reason, and the supervisor's review).
--
-- Weights are never edited. A manual ticket that was wrong is voided, or corrected by a replacement that
-- voids it; both stay. Every action on a ticket is on its history, which is never changed.
--
-- This replaces the two-step tickets of V33/V36 (open on the first weighing, close on the second) and
-- their corrections; V37's per-weighing gateway receipts go with them.

DROP TABLE IF EXISTS weighbridge.gateway_receipts;
DROP TABLE IF EXISTS weighbridge.corrections CASCADE;
DROP TABLE IF EXISTS weighbridge.tickets CASCADE;
DROP FUNCTION IF EXISTS weighbridge.guard_ticket() CASCADE;
DROP FUNCTION IF EXISTS weighbridge.lock_correction() CASCADE;

CREATE TABLE weighbridge.tickets (
  id               uuid          PRIMARY KEY,
  ticket_no        text          NOT NULL UNIQUE CHECK (length(ticket_no) BETWEEN 1 AND 64),
  source           text          NOT NULL CHECK (source IN ('SCALE', 'MANUAL')),
  -- DISPATCH: cement out on a loading slip. RECEIPT: raw material in, from a supplier or on a company truck.
  operation        text          NOT NULL CHECK (operation IN ('DISPATCH', 'RECEIPT')),
  weighed_at       timestamptz   NOT NULL,
  vehicle_reg      text          NOT NULL CHECK (length(vehicle_reg) BETWEEN 2 AND 20),
  vehicle_key      text          GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]', '', 'g'))) STORED,
  vehicle_id       uuid          REFERENCES fleet.vehicles (id),
  gross_kg         numeric(12,1) CHECK (gross_kg > 0 AND gross_kg <= 150000),
  tare_kg          numeric(12,1) CHECK (tare_kg > 0 AND tare_kg <= 150000),
  net_kg           numeric(12,1) GENERATED ALWAYS AS (gross_kg - tare_kg) STORED,
  -- The weighbridge software's own state for the truck (SmartPort: Pending, Exited, Flagged).
  status           text          NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'EXITED', 'FLAGGED')),
  scale_name       text,

  -- cement out
  slip_id          uuid          REFERENCES sales.loading_slips (id),
  slip_no          text,
  order_no         text,
  customer_name    text,
  product          text,
  expected_kg      numeric(12,1),
  -- material in
  supplier_id      uuid          REFERENCES payables.suppliers (id),
  supplier_name    text,
  item_id          uuid          REFERENCES inventory.items (id),
  material         text,
  waybill_no       text,
  waybill_kg       numeric(12,1) CHECK (waybill_kg > 0),
  appointment_id   uuid          REFERENCES fleet.appointments (id),
  driver_name      text,
  driver_phone     text,
  trailer_no       text,

  -- What the ticket did in the business.
  outcome          text          NOT NULL DEFAULT 'RECORDED'
                   CHECK (outcome IN ('RECORDED', 'UNMATCHED', 'NOT_CLEARED', 'WEIGHED_IN', 'SALES_HOLD', 'DISPATCHED', 'RELOADED', 'RECEIVED')),
  outcome_note     text,
  dispatched_at    timestamptz,
  invoice_no       text,
  received_kg      numeric(12,1),

  -- Who logged it, and for a manual entry why and with whose say-so.
  operator_id      text,
  operator_name    text,
  reason           text,
  supervisor       text,
  client_ref       text          UNIQUE,
  duplicate_ack    boolean       NOT NULL DEFAULT false,
  has_photo        boolean       NOT NULL DEFAULT false,
  raw              jsonb,

  -- Manual entries only: the supervisor's review.
  review_status    text          CHECK (review_status IN ('PENDING', 'APPROVED', 'REJECTED')),
  reviewed_by      text,
  reviewed_name    text,
  reviewed_at      timestamptz,
  review_note      text,
  -- Withdrawn, never deleted; a correction points back at what it replaces.
  voided_at        timestamptz,
  voided_by        text,
  voided_name      text,
  void_reason      text,
  corrects_ticket_no text,
  corrected_by     text,

  alerted_at       timestamptz,
  version          int           NOT NULL DEFAULT 0,
  created_at       timestamptz   NOT NULL DEFAULT now(),
  updated_at       timestamptz   NOT NULL DEFAULT now(),

  CHECK (gross_kg IS NULL OR tare_kg IS NULL OR gross_kg > tare_kg),
  CHECK ((source = 'MANUAL') = (review_status IS NOT NULL)),
  CHECK (source = 'SCALE' OR (reason IS NOT NULL AND gross_kg IS NOT NULL AND tare_kg IS NOT NULL)),
  CHECK (operation = 'DISPATCH' OR slip_id IS NULL),
  CHECK (operation = 'RECEIPT' OR (supplier_id IS NULL AND item_id IS NULL AND appointment_id IS NULL)),
  CHECK (voided_at IS NULL OR (voided_by IS NOT NULL AND void_reason IS NOT NULL))
);
CREATE INDEX ix_wb_tickets_weighed ON weighbridge.tickets (weighed_at DESC);
CREATE INDEX ix_wb_tickets_vehicle ON weighbridge.tickets (vehicle_key, weighed_at DESC);
CREATE INDEX ix_wb_tickets_slip ON weighbridge.tickets (slip_id) WHERE slip_id IS NOT NULL;
CREATE INDEX ix_wb_tickets_review ON weighbridge.tickets (review_status, weighed_at DESC) WHERE source = 'MANUAL';
CREATE INDEX ix_wb_tickets_outcome ON weighbridge.tickets (outcome) WHERE voided_at IS NULL;
CREATE INDEX ix_wb_tickets_corrects ON weighbridge.tickets (corrects_ticket_no) WHERE corrects_ticket_no IS NOT NULL;

-- A recorded weight never changes; a missing one may be filled in once (the scale's second pass).
CREATE FUNCTION weighbridge.guard_ticket() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Weighbridge tickets are never deleted; void it with a reason' USING ERRCODE = 'P0001';
  END IF;
  IF NEW.ticket_no IS DISTINCT FROM OLD.ticket_no OR NEW.source IS DISTINCT FROM OLD.source
     OR NEW.operation IS DISTINCT FROM OLD.operation OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg
     OR (OLD.gross_kg IS NOT NULL AND NEW.gross_kg IS DISTINCT FROM OLD.gross_kg)
     OR (OLD.tare_kg IS NOT NULL AND NEW.tare_kg IS DISTINCT FROM OLD.tare_kg)
     OR NEW.weighed_at < OLD.weighed_at THEN
    RAISE EXCEPTION 'Ticket %: recorded weights never change; void it and log a correction', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.voided_at IS NOT NULL AND (NEW.voided_at IS DISTINCT FROM OLD.voided_at OR NEW.outcome IS DISTINCT FROM OLD.outcome) THEN
    RAISE EXCEPTION 'Ticket % is voided and stays that way', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END $$;
CREATE TRIGGER tickets_guard BEFORE UPDATE OR DELETE ON weighbridge.tickets FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_ticket();

-- The evidence photo for a manual entry (camera failure, a printout), kept apart so lists stay light.
CREATE TABLE weighbridge.ticket_photos (
  ticket_id    uuid        PRIMARY KEY REFERENCES weighbridge.tickets (id),
  file_name    text        NOT NULL,
  content_type text        NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
  bytes        bytea       NOT NULL CHECK (octet_length(bytes) <= 5242880),
  created_at   timestamptz NOT NULL DEFAULT now()
);

-- Who did what to a ticket, append-only: only the fields that changed.
CREATE TABLE weighbridge.ticket_logs (
  id          bigserial   PRIMARY KEY,
  ticket_id   uuid        NOT NULL REFERENCES weighbridge.tickets (id),
  ticket_no   text        NOT NULL,
  action      text        NOT NULL,
  actor_id    text,
  actor_name  text,
  message     text,
  before_json jsonb,
  after_json  jsonb,
  at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_wb_ticket_logs ON weighbridge.ticket_logs (ticket_id, at);

CREATE FUNCTION weighbridge.guard_log() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'The ticket history is never changed' USING ERRCODE = 'P0001';
END $$;
CREATE TRIGGER ticket_logs_guard BEFORE UPDATE OR DELETE ON weighbridge.ticket_logs FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_log();
