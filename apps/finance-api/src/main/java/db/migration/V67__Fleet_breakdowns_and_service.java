package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Company trucks that break down: the breakdown is logged, the truck stops taking bookings, its bookings move to
 * other trucks and a trip it was on is taken over by a relief truck. Every service and repair is kept per truck.
 */
public class V67__Fleet_breakdowns_and_service extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            ALTER TABLE fleet.vehicles DROP CONSTRAINT vehicles_status_check,
              ADD CONSTRAINT vehicles_status_check CHECK (status IN ('AVAILABLE','MAINTENANCE','BROKEN_DOWN','RETIRED'))
            """,
            """
            CREATE TABLE fleet.breakdowns (
              id                    uuid          PRIMARY KEY,
              breakdown_no          text          NOT NULL UNIQUE,
              vehicle_id            uuid          NOT NULL REFERENCES fleet.vehicles (id),
              appointment_id        uuid          REFERENCES fleet.appointments (id),
              occurred_at           timestamptz   NOT NULL,
              location              text          NOT NULL CHECK (length(location) BETWEEN 2 AND 200),
              description           text          NOT NULL CHECK (length(description) BETWEEN 3 AND 1000),
              odometer_km           integer       CHECK (odometer_km >= 0),
              status                text          NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','RESOLVED')),
              relief_appointment_id uuid          REFERENCES fleet.appointments (id),
              resolution            text,
              repair_cost           numeric(14,2) CHECK (repair_cost >= 0),
              returned_status       text          CHECK (returned_status IN ('AVAILABLE','MAINTENANCE','RETIRED')),
              resolved_at           timestamptz,
              resolved_by           text,
              resolved_name         text,
              reported_by           text          NOT NULL,
              reported_name         text          NOT NULL,
              created_at            timestamptz   NOT NULL DEFAULT now(),
              updated_at            timestamptz   NOT NULL DEFAULT now(),
              version               int           NOT NULL DEFAULT 0,
              CHECK (status <> 'RESOLVED' OR (resolution IS NOT NULL AND resolved_at IS NOT NULL AND returned_status IS NOT NULL))
            )
            """,
            // A truck has at most one breakdown open at a time.
            "CREATE UNIQUE INDEX ux_breakdowns_open ON fleet.breakdowns (vehicle_id) WHERE status = 'OPEN'",
            "CREATE INDEX ix_breakdowns_trip ON fleet.breakdowns (appointment_id) WHERE appointment_id IS NOT NULL",
            "CREATE TRIGGER breakdowns_keep BEFORE DELETE ON fleet.breakdowns FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            // A relief trip takes over a trip whose truck broke down; that trip is then REPLACED, freeing its truck and driver.
            """
            ALTER TABLE fleet.appointments ADD COLUMN replaces_id uuid REFERENCES fleet.appointments (id),
              ADD COLUMN replaced_at timestamptz,
              DROP CONSTRAINT appointments_status_check,
              ADD CONSTRAINT appointments_status_check
                CHECK (status IN ('SCHEDULED','DEPARTED','RETURNED','COMPLETED','CANCELLED','REPLACED')),
              ADD CONSTRAINT appointments_replaced_at CHECK (status <> 'REPLACED' OR replaced_at IS NOT NULL)
            """,
            // A trip is taken over by at most one live relief trip.
            "CREATE UNIQUE INDEX ux_appointments_relief ON fleet.appointments (replaces_id) WHERE replaces_id IS NOT NULL AND status <> 'CANCELLED'",
            // A replaced trip's printed pass no longer lets anyone through.
            """
            CREATE OR REPLACE FUNCTION fleet.consume_appointment_passes() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
             IF NEW.status IN ('DEPARTED','RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.outbound_used_at := coalesce(NEW.outbound_used_at, now()); END IF;
             IF NEW.status IN ('RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.inbound_used_at := coalesce(NEW.inbound_used_at, now()); END IF;
             RETURN NEW;
            END $$
            """,
            """
            CREATE TABLE fleet.service_records (
              id            uuid          PRIMARY KEY,
              vehicle_id    uuid          NOT NULL REFERENCES fleet.vehicles (id),
              kind          text          NOT NULL CHECK (kind IN ('SERVICE','REPAIR','TYRES','INSPECTION','OTHER')),
              done_on       date          NOT NULL,
              odometer_km   integer       CHECK (odometer_km >= 0),
              workshop      text,
              cost          numeric(14,2) CHECK (cost >= 0),
              description   text          NOT NULL CHECK (length(description) BETWEEN 3 AND 1000),
              next_due_on   date          CHECK (next_due_on IS NULL OR next_due_on > done_on),
              breakdown_id  uuid          REFERENCES fleet.breakdowns (id),
              recorded_by   text          NOT NULL,
              recorded_name text          NOT NULL,
              created_at    timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_service_records_vehicle ON fleet.service_records (vehicle_id, done_on DESC)",
            "CREATE TRIGGER service_records_keep BEFORE DELETE ON fleet.service_records FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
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
