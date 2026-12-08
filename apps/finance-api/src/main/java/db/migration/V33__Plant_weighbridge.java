package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Weighbridge tickets for raw materials. A supplier truck is weighed loaded on arrival and empty on
 * leaving; a company truck is weighed empty on departure (its trip ticket opens) and loaded on return.
 * One ticket in progress per truck. Tickets are never deleted, a recorded weight never changes, and a
 * correction is its own record approved by a second person. Typed weights and stored tares are
 * approved by someone other than whoever recorded them.
 */
public class V33__Plant_weighbridge extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS weighbridge",
            """
            CREATE TABLE weighbridge.tickets (
              id                uuid          PRIMARY KEY,
              ticket_no         text          NOT NULL UNIQUE,
              kind              text          NOT NULL CHECK (kind IN ('SUPPLIER_DELIVERY','FLEET_PICKUP')),
              status            text          NOT NULL CHECK (status IN ('OPEN','HELD','AWAITING_OFFLOAD','COMPLETED','CANCELLED')),
              vehicle_reg       text          NOT NULL CHECK (length(vehicle_reg) BETWEEN 3 AND 20),
              vehicle_key       text          GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\\s-]', '', 'g'))) STORED,
              vehicle_id        uuid          REFERENCES fleet.vehicles (id),
              appointment_id    uuid          REFERENCES fleet.appointments (id),
              item_id           uuid          NOT NULL REFERENCES inventory.items (id),
              supplier_id       uuid,
              supplier_name     text,
              waybill_no        text,
              waybill_kg        numeric(12,1) CHECK (waybill_kg > 0 AND waybill_kg < 200000),
              driver_name       text,
              driver_phone      text,
              first_kg          numeric(12,1) NOT NULL CHECK (first_kg > 0 AND first_kg < 200000),
              first_at          timestamptz   NOT NULL,
              first_source      text          NOT NULL CHECK (first_source IN ('SCALE','MANUAL')),
              first_by          text          NOT NULL,
              first_name        text          NOT NULL,
              second_kg         numeric(12,1) CHECK (second_kg > 0 AND second_kg < 200000),
              second_at         timestamptz,
              second_source     text          CHECK (second_source IN ('SCALE','MANUAL')),
              second_by         text,
              second_name       text,
              tare_source       text          CHECK (tare_source IN ('WEIGHED','STORED')),
              gross_kg          numeric(12,1),
              tare_kg           numeric(12,1),
              net_kg            numeric(12,1) CHECK (net_kg > 0),
              received_kg       numeric(12,1) CHECK (received_kg >= 0),
              hold_reason       text,
              approved_by       text,
              approved_name     text,
              approved_at       timestamptz,
              offload_by        text,
              offload_name      text,
              offload_at        timestamptz,
              offload_note      text,
              flag              text,
              flag_closed_by    text,
              flag_closed_name  text,
              flag_closed_at    timestamptz,
              flag_note         text,
              alerted_at        timestamptz,
              cancelled_by      text,
              cancelled_name    text,
              cancelled_at      timestamptz,
              cancel_reason     text,
              client_ref        text          UNIQUE,
              second_client_ref text          UNIQUE,
              created_at        timestamptz   NOT NULL DEFAULT now(),
              updated_at        timestamptz   NOT NULL DEFAULT now(),
              version           int           NOT NULL DEFAULT 0,
              CHECK (kind <> 'FLEET_PICKUP' OR (vehicle_id IS NOT NULL AND appointment_id IS NOT NULL)),
              CHECK (kind <> 'SUPPLIER_DELIVERY' OR supplier_name IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_by IS NOT NULL)),
              CHECK (status NOT IN ('AWAITING_OFFLOAD','COMPLETED') OR (net_kg IS NOT NULL AND gross_kg - tare_kg = net_kg)),
              CHECK (status <> 'COMPLETED' OR (offload_by IS NOT NULL AND received_kg IS NOT NULL)),
              CHECK (status <> 'HELD' OR hold_reason IS NOT NULL),
              CHECK (approved_by IS NULL OR (approved_by <> first_by AND approved_by IS DISTINCT FROM second_by)),
              -- whoever weighed the truck does not also confirm what was received
              CHECK (offload_by IS NULL OR (offload_by <> first_by AND offload_by IS DISTINCT FROM second_by))
            )
            """,
            "CREATE UNIQUE INDEX ux_tickets_vehicle_in_progress ON weighbridge.tickets (vehicle_key) WHERE status IN ('OPEN','HELD','AWAITING_OFFLOAD')",
            "CREATE UNIQUE INDEX ux_tickets_appointment ON weighbridge.tickets (appointment_id) WHERE appointment_id IS NOT NULL AND status <> 'CANCELLED'",
            "CREATE INDEX ix_tickets_status ON weighbridge.tickets (status, first_at)",
            "CREATE INDEX ix_tickets_vehicle ON weighbridge.tickets (vehicle_id, first_at DESC) WHERE vehicle_id IS NOT NULL",
            """
            CREATE FUNCTION weighbridge.guard_ticket() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF TG_OP = 'DELETE' THEN
                RAISE EXCEPTION 'Weighbridge tickets are never deleted; cancel it with a reason' USING ERRCODE = 'P0001';
              END IF;
              IF NEW.first_kg IS DISTINCT FROM OLD.first_kg OR NEW.first_at IS DISTINCT FROM OLD.first_at
                 OR NEW.first_source IS DISTINCT FROM OLD.first_source OR NEW.kind IS DISTINCT FROM OLD.kind
                 OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg OR NEW.ticket_no IS DISTINCT FROM OLD.ticket_no
                 OR (OLD.second_kg IS NOT NULL AND (NEW.second_kg IS DISTINCT FROM OLD.second_kg OR NEW.second_at IS DISTINCT FROM OLD.second_at))
                 OR (OLD.net_kg IS NOT NULL AND (NEW.net_kg IS DISTINCT FROM OLD.net_kg OR NEW.gross_kg IS DISTINCT FROM OLD.gross_kg
                                                OR NEW.tare_kg IS DISTINCT FROM OLD.tare_kg)) THEN
                RAISE EXCEPTION 'Ticket %: recorded weights never change; request a correction', OLD.ticket_no USING ERRCODE = 'P0001';
              END IF;
              IF OLD.status IN ('COMPLETED','CANCELLED') AND NEW.status IS DISTINCT FROM OLD.status THEN
                RAISE EXCEPTION 'Ticket % is % and stays that way', OLD.ticket_no, lower(OLD.status) USING ERRCODE = 'P0001';
              END IF;
              NEW.updated_at := now();
              RETURN NEW;
            END $$
            """,
            "CREATE TRIGGER tickets_guard BEFORE UPDATE OR DELETE ON weighbridge.tickets FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_ticket()",
            """
            CREATE TABLE weighbridge.corrections (
              id             uuid          PRIMARY KEY,
              ticket_id      uuid          NOT NULL REFERENCES weighbridge.tickets (id),
              from_kg        numeric(12,1) NOT NULL,
              to_kg          numeric(12,1) NOT NULL CHECK (to_kg >= 0),
              reason         text          NOT NULL CHECK (length(reason) BETWEEN 3 AND 500),
              status         text          NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
              requested_by   text          NOT NULL,
              requested_name text          NOT NULL,
              requested_at   timestamptz   NOT NULL DEFAULT now(),
              decided_by     text,
              decided_name   text,
              decided_at     timestamptz,
              decision_note  text,
              CHECK (to_kg <> from_kg),
              CHECK (status = 'PENDING' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decided_by IS NULL OR decided_by <> requested_by)
            )
            """,
            "CREATE UNIQUE INDEX ux_corrections_pending ON weighbridge.corrections (ticket_id) WHERE status = 'PENDING'",
            """
            CREATE FUNCTION weighbridge.lock_correction() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF TG_OP = 'DELETE' OR OLD.status <> 'PENDING' THEN
                RAISE EXCEPTION 'A decided correction cannot be changed' USING ERRCODE = 'P0001';
              END IF;
              RETURN NEW;
            END $$
            """,
            "CREATE TRIGGER corrections_lock BEFORE UPDATE OR DELETE ON weighbridge.corrections FOR EACH ROW EXECUTE FUNCTION weighbridge.lock_correction()",
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement st = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                st.execute(sql);
            }
        }
    }
}
