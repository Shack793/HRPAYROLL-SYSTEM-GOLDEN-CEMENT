package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * <ul>
 *   <li>Discharges: on hold (with why, who and when) beside in progress and completed, and the vessel's details: name,
 *       voyage, bill of lading, port and berth, and the day it arrived.</li>
 *   <li>Bulk bookings: several trucks booked at once for one bulk job, a vessel's discharge of raw material or a large
 *       order of cement; each truck's booking names its bulk booking.</li>
 *   <li>Fuel requests: the photo of the odometer the driver takes when asking.</li>
 * </ul>
 */
public class V70__Bulk_bookings_discharge_hold_and_fuel_photos extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE supply.discharges DROP CONSTRAINT discharges_status_check",
            """
            ALTER TABLE supply.discharges
              ADD CONSTRAINT discharges_status_check CHECK (status IN ('OPEN','ON_HOLD','AWAITING_SIGN_OFF','FINISHED','CANCELLED')),
              ADD COLUMN vessel_name       text CHECK (vessel_name IS NULL OR length(vessel_name) BETWEEN 2 AND 120),
              ADD COLUMN voyage_no         text CHECK (voyage_no IS NULL OR length(voyage_no) <= 40),
              ADD COLUMN bill_of_lading    text CHECK (bill_of_lading IS NULL OR length(bill_of_lading) <= 60),
              ADD COLUMN port_berth        text CHECK (port_berth IS NULL OR length(port_berth) <= 120),
              ADD COLUMN vessel_arrived_on date,
              ADD COLUMN hold_reason       text,
              ADD COLUMN held_by           text,
              ADD COLUMN held_name         text,
              ADD COLUMN held_at           timestamptz,
              ADD CONSTRAINT discharges_hold CHECK (status <> 'ON_HOLD' OR (hold_reason IS NOT NULL AND held_at IS NOT NULL))
            """,
            """
            CREATE TABLE fleet.bulk_bookings (
              id               uuid          PRIMARY KEY,
              bulk_no          text          NOT NULL UNIQUE,
              purpose          text          NOT NULL CHECK (purpose IN ('RAW_MATERIAL_PICKUP','FINISHED_PRODUCT_DELIVERY')),
              discharge_id     uuid          REFERENCES supply.discharges (id),
              discharge_no     text,
              order_id         uuid,
              order_no         text,
              customer_name    text,
              supplier_id      uuid,
              supplier_name    text,
              item_code        text,
              item_name        text,
              trucks           integer       NOT NULL CHECK (trucks BETWEEN 1 AND 60),
              loads_per_truck  integer       NOT NULL CHECK (loads_per_truck BETWEEN 1 AND 60),
              depart_at        timestamptz   NOT NULL,
              return_by        timestamptz   NOT NULL,
              note             text,
              created_by       text          NOT NULL,
              created_name     text          NOT NULL,
              created_at       timestamptz   NOT NULL DEFAULT now(),
              CHECK (return_by > depart_at),
              CHECK ((purpose = 'RAW_MATERIAL_PICKUP' AND discharge_id IS NOT NULL AND order_id IS NULL)
                  OR (purpose = 'FINISHED_PRODUCT_DELIVERY' AND order_id IS NOT NULL AND discharge_id IS NULL AND loads_per_truck = 1))
            )
            """,
            "CREATE INDEX ix_bulk_bookings_created ON fleet.bulk_bookings (created_at DESC)",
            "CREATE INDEX ix_bulk_bookings_discharge ON fleet.bulk_bookings (discharge_id) WHERE discharge_id IS NOT NULL",
            "CREATE TRIGGER bulk_bookings_keep BEFORE DELETE ON fleet.bulk_bookings FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            """
            ALTER TABLE fleet.appointments
              ADD COLUMN bulk_id uuid REFERENCES fleet.bulk_bookings (id),
              ADD COLUMN bulk_no text
            """,
            "CREATE INDEX ix_appointments_bulk ON fleet.appointments (bulk_id) WHERE bulk_id IS NOT NULL",
            """
            CREATE TABLE fleet.fuel_photos (
              request_id     uuid        PRIMARY KEY REFERENCES fleet.fuel_requests (id),
              content_type   text        NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/webp')),
              bytes          bytea       NOT NULL CHECK (octet_length(bytes) BETWEEN 1 AND 5242880),
              created_at     timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE TRIGGER fuel_photos_keep BEFORE DELETE ON fleet.fuel_photos FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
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
