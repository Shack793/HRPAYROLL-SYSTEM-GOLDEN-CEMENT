// Trucks can be put on hold, drivers report incidents with photos, every truck change on a booking is kept, and a truck can be booked to take dumped raw material out.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V105__Truck_incidents_holds_changes_and_dumping_trips extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            ALTER TABLE fleet.vehicles DROP CONSTRAINT vehicles_status_check,
              ADD CONSTRAINT vehicles_status_check CHECK (status IN ('AVAILABLE','MAINTENANCE','BROKEN_DOWN','ON_HOLD','RETIRED')),
              ADD COLUMN hold_reason text CHECK (hold_reason IS NULL OR length(hold_reason) BETWEEN 3 AND 300),
              ADD COLUMN held_at timestamptz,
              ADD COLUMN held_by text,
              ADD COLUMN held_name text,
              ADD CONSTRAINT vehicles_hold_check CHECK (status <> 'ON_HOLD' OR (hold_reason IS NOT NULL AND held_at IS NOT NULL))
            """,
            """
            ALTER TABLE fleet.breakdowns ADD COLUMN kind text NOT NULL DEFAULT 'BREAKDOWN'
              CHECK (kind IN ('BREAKDOWN','ACCIDENT','TYRE','OTHER'))
            """,
            """
            CREATE TABLE fleet.incident_photos (
              id            uuid          PRIMARY KEY,
              breakdown_id  uuid          NOT NULL REFERENCES fleet.breakdowns (id),
              seq           smallint      NOT NULL CHECK (seq BETWEEN 1 AND 3),
              content_type  text          NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/webp')),
              bytes         bytea         NOT NULL CHECK (octet_length(bytes) BETWEEN 1 AND 3145728),
              created_at    timestamptz   NOT NULL DEFAULT now(),
              UNIQUE (breakdown_id, seq)
            )
            """,
            "CREATE TRIGGER incident_photos_keep BEFORE DELETE ON fleet.incident_photos FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            """
            CREATE TABLE fleet.truck_changes (
              id              uuid          PRIMARY KEY,
              appointment_id  uuid          NOT NULL REFERENCES fleet.appointments (id),
              from_vehicle_id uuid          NOT NULL REFERENCES fleet.vehicles (id),
              to_vehicle_id   uuid          NOT NULL REFERENCES fleet.vehicles (id),
              from_reg        text          NOT NULL,
              to_reg          text          NOT NULL,
              from_driver     text          NOT NULL,
              to_driver       text          NOT NULL,
              reason          text          NOT NULL CHECK (length(reason) BETWEEN 3 AND 300),
              changed_by      text          NOT NULL,
              changed_name    text          NOT NULL,
              changed_at      timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_truck_changes_appointment ON fleet.truck_changes (appointment_id, changed_at)",
            """
            ALTER TABLE fleet.trip_events DROP CONSTRAINT trip_events_kind_check,
              ADD CONSTRAINT trip_events_kind_check CHECK (kind IN ('ROUTE_PROPOSED','ROUTE_APPROVED','ROUTE_REJECTED','ROUTE_WITHDRAWN','TRACKING_STARTED',
                'OFF_ROUTE','BACK_ON_ROUTE','LOADED','DELIVERED','ERRAND_DONE','TRIP_OUT','TRIP_IN','FINISHED','LEFT_WITHOUT_ROUTE','FUEL','BREAKDOWN','NOTE',
                'TRUCK_CHANGED'))
            """,
            "CREATE TRIGGER truck_changes_keep BEFORE DELETE ON fleet.truck_changes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            """
            ALTER TABLE fleet.appointments ADD COLUMN disposal_id uuid, ADD COLUMN disposal_no text,
              DROP CONSTRAINT appointments_purpose_check,
              ADD CONSTRAINT appointments_purpose_check CHECK (purpose IN ('RAW_MATERIAL_PICKUP','FINISHED_PRODUCT_DELIVERY','RAW_MATERIAL_DUMPING','OTHER')),
              ADD CONSTRAINT appointments_dumping_check CHECK (purpose <> 'RAW_MATERIAL_DUMPING'
                OR (disposal_id IS NOT NULL AND item_code IS NOT NULL AND expected_tonnes IS NOT NULL))
            """,
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                s.execute(sql);
            }
        }
    }
}
