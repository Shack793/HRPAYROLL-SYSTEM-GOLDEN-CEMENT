package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Plant fleet: the company's own trucks and drivers, and appointments for trucks going out to pick up
 * raw materials, deliver finished product or run another errand. A truck or driver is never booked
 * twice for overlapping times, and nothing here is ever deleted.
 */
public class V31__Plant_fleet extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS fleet",
            """
            CREATE FUNCTION fleet.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE fleet.vehicles (
              id               uuid          PRIMARY KEY,
              fleet_no         text          NOT NULL UNIQUE,
              reg_no           text          NOT NULL CHECK (length(reg_no) BETWEEN 3 AND 20),
              reg_key          text          GENERATED ALWAYS AS (upper(regexp_replace(reg_no, '[\\s-]', '', 'g'))) STORED UNIQUE,
              kind             text          NOT NULL CHECK (kind IN ('TIPPER','FLATBED','TANKER')),
              make_model       text,
              capacity_t       numeric(8,2)  NOT NULL CHECK (capacity_t > 0 AND capacity_t <= 100),
              status           text          NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE','MAINTENANCE','RETIRED')),
              roadworthy_until date,
              insurance_until  date,
              stored_tare_kg   numeric(12,1) CHECK (stored_tare_kg > 0 AND stored_tare_kg < 100000),
              stored_tare_at   timestamptz,
              notes            text,
              version          int           NOT NULL DEFAULT 0,
              created_at       timestamptz   NOT NULL DEFAULT now(),
              updated_at       timestamptz   NOT NULL DEFAULT now()
            )
            """,
            """
            CREATE TABLE fleet.drivers (
              id             uuid        PRIMARY KEY,
              name           text        NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
              phone          text,
              licence_no     text        NOT NULL CHECK (length(licence_no) BETWEEN 3 AND 40),
              licence_class  text,
              licence_until  date        NOT NULL,
              active         boolean     NOT NULL DEFAULT true,
              version        int         NOT NULL DEFAULT 0,
              created_at     timestamptz NOT NULL DEFAULT now(),
              updated_at     timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE UNIQUE INDEX ux_drivers_licence ON fleet.drivers (upper(licence_no))",
            """
            CREATE TABLE fleet.appointments (
              id              uuid          PRIMARY KEY,
              appt_no         text          NOT NULL UNIQUE,
              purpose         text          NOT NULL CHECK (purpose IN ('RAW_MATERIAL_PICKUP','FINISHED_PRODUCT_DELIVERY','OTHER')),
              vehicle_id      uuid          NOT NULL REFERENCES fleet.vehicles (id),
              driver_id       uuid          NOT NULL REFERENCES fleet.drivers (id),
              depart_at       timestamptz   NOT NULL,
              return_by       timestamptz   NOT NULL,
              status          text          NOT NULL DEFAULT 'SCHEDULED'
                                            CHECK (status IN ('SCHEDULED','DEPARTED','RETURNED','COMPLETED','CANCELLED')),
              supplier_id     uuid,
              supplier_name   text,
              item_code       text,
              expected_tonnes numeric(10,3) CHECK (expected_tonnes > 0),
              pickup_location text,
              order_id        uuid,
              order_no        text,
              customer_name   text,
              destination     text,
              note            text,
              trip_ref        text,
              departed_at     timestamptz,
              returned_at     timestamptz,
              completed_at    timestamptz,
              cancelled_at    timestamptz,
              cancel_reason   text,
              created_by      text          NOT NULL,
              created_name    text          NOT NULL,
              created_at      timestamptz   NOT NULL DEFAULT now(),
              updated_at      timestamptz   NOT NULL DEFAULT now(),
              version         int           NOT NULL DEFAULT 0,
              CHECK (return_by > depart_at),
              CHECK (purpose <> 'RAW_MATERIAL_PICKUP' OR (supplier_name IS NOT NULL AND item_code IS NOT NULL AND expected_tonnes IS NOT NULL)),
              CHECK (purpose <> 'FINISHED_PRODUCT_DELIVERY' OR (order_id IS NOT NULL AND order_no IS NOT NULL)),
              CHECK (purpose <> 'OTHER' OR note IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL)),
              CHECK (status NOT IN ('DEPARTED','RETURNED','COMPLETED') OR departed_at IS NOT NULL),
              CONSTRAINT appointments_vehicle_free EXCLUDE USING gist (vehicle_id WITH =, tstzrange(depart_at, return_by) WITH &&)
                WHERE (status IN ('SCHEDULED','DEPARTED')),
              CONSTRAINT appointments_driver_free EXCLUDE USING gist (driver_id WITH =, tstzrange(depart_at, return_by) WITH &&)
                WHERE (status IN ('SCHEDULED','DEPARTED'))
            )
            """,
            // A truck is out on at most one trip at a time.
            "CREATE UNIQUE INDEX ux_appointments_one_trip ON fleet.appointments (vehicle_id) WHERE status IN ('DEPARTED','RETURNED')",
            "CREATE INDEX ix_appointments_depart ON fleet.appointments (depart_at)",
            "CREATE INDEX ix_appointments_order ON fleet.appointments (order_id) WHERE order_id IS NOT NULL",
            "CREATE TRIGGER vehicles_keep BEFORE DELETE ON fleet.vehicles FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            "CREATE TRIGGER drivers_keep BEFORE DELETE ON fleet.drivers FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            "CREATE TRIGGER appointments_keep BEFORE DELETE ON fleet.appointments FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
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
