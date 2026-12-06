package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Supply: bulk discharges of raw material (a vessel at the port, a quarry run, a supplier's contract quantity).
 * Every load weighed in for a discharge is counted against it, whether a company truck or the supplier's own
 * brought it. When the discharge is finished, what arrived is compared with what was expected; a difference
 * beyond the tolerance needs a second person's sign-off. Nothing here is ever deleted.
 */
public class V46__Supply_bulk_discharges extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS supply",
            """
            CREATE FUNCTION supply.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE supply.discharges (
              id               uuid          PRIMARY KEY,
              discharge_no     text          NOT NULL UNIQUE,
              item_id          uuid          NOT NULL REFERENCES inventory.items (id),
              supplier_id      uuid          NOT NULL REFERENCES payables.suppliers (id),
              supplier_name    text          NOT NULL,
              source           text          NOT NULL CHECK (length(source) BETWEEN 2 AND 200),
              reference        text,
              expected_tonnes  numeric(12,3) NOT NULL CHECK (expected_tonnes > 0 AND expected_tonnes <= 1000000),
              tolerance_pct    numeric(5,2)  NOT NULL CHECK (tolerance_pct >= 0 AND tolerance_pct <= 20),
              starts_on        date          NOT NULL,
              due_by           date,
              status           text          NOT NULL DEFAULT 'OPEN'
                                             CHECK (status IN ('OPEN','AWAITING_SIGN_OFF','FINISHED','CANCELLED')),
              note             text,
              created_by       text          NOT NULL,
              created_name     text          NOT NULL,
              created_at       timestamptz   NOT NULL DEFAULT now(),
              finished_by      text,
              finished_name    text,
              finished_at      timestamptz,
              finish_note      text,
              received_tonnes  numeric(12,3),
              loads            integer,
              variance_tonnes  numeric(12,3),
              variance_pct     numeric(7,2),
              within_tolerance boolean,
              signed_by        text,
              signed_name      text,
              signed_at        timestamptz,
              sign_note        text,
              cancelled_by     text,
              cancelled_name   text,
              cancelled_at     timestamptz,
              cancel_reason    text,
              version          int           NOT NULL DEFAULT 0,
              updated_at       timestamptz   NOT NULL DEFAULT now(),
              CHECK (due_by IS NULL OR due_by >= starts_on),
              CHECK (status NOT IN ('AWAITING_SIGN_OFF','FINISHED')
                     OR (finished_at IS NOT NULL AND finished_by IS NOT NULL AND received_tonnes IS NOT NULL AND within_tolerance IS NOT NULL)),
              -- a difference beyond the tolerance waits for a sign-off, and is never finished without one
              CHECK (status <> 'AWAITING_SIGN_OFF' OR NOT within_tolerance),
              CHECK (status <> 'FINISHED' OR within_tolerance OR signed_by IS NOT NULL),
              CHECK (status <> 'AWAITING_SIGN_OFF' OR finish_note IS NOT NULL),
              -- whoever finished the discharge never signs off its difference
              CHECK (signed_by IS NULL OR signed_by <> finished_by),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_discharges_open ON supply.discharges (item_id, supplier_id) WHERE status = 'OPEN'",
            "CREATE INDEX ix_discharges_status ON supply.discharges (status, starts_on DESC)",
            "CREATE TRIGGER discharges_keep BEFORE DELETE ON supply.discharges FOR EACH ROW EXECUTE FUNCTION supply.refuse_delete()",
            """
            CREATE TABLE supply.loads (
              ticket_id      uuid        PRIMARY KEY REFERENCES weighbridge.tickets (id),
              discharge_id   uuid        NOT NULL REFERENCES supply.discharges (id),
              ticket_no      text        NOT NULL,
              how            text        NOT NULL CHECK (how IN ('BOOKING','SUPPLIER','CORRECTION','MANUAL')),
              assigned_by    text        NOT NULL,
              assigned_name  text        NOT NULL,
              assigned_at    timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_loads_discharge ON supply.loads (discharge_id, assigned_at)",
            // A company truck booked for a discharge: its loads count against it.
            """
            ALTER TABLE fleet.appointments
              ADD CONSTRAINT appointments_discharge_fk FOREIGN KEY (discharge_id) REFERENCES supply.discharges (id)
            """,
            "CREATE INDEX ix_appointments_discharge ON fleet.appointments (discharge_id) WHERE discharge_id IS NOT NULL",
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
