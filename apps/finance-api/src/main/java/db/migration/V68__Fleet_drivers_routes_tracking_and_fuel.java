package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * The fleet, run end to end.
 *
 * <ul>
 *   <li>Drivers: a fuller profile, a sign-in of their own (so they can work from their phone), a status beyond
 *       "active" and a log of what happens to them.</li>
 *   <li>Places and routes: the plant, the port, quarries and customers on the map, and the roads between them.</li>
 *   <li>A route for every trip: the driver proposes one, a supervisor or the fleet manager approves it.</li>
 *   <li>Live tracking: the driver's phone sends its position while the truck is out; the trip keeps a timeline.</li>
 *   <li>Several loads on one booking: a raw-material pickup can go back and forth until its trips are done.</li>
 *   <li>Deliveries confirmed at the customer's site, and fuel asked for, approved and issued.</li>
 * </ul>
 */
public class V68__Fleet_drivers_routes_tracking_and_fuel extends BaseJavaMigration {

    private static final String[] SQL = {
            // ------------------------------------------------------------ drivers
            """
            ALTER TABLE fleet.drivers
              ADD COLUMN staff_no           text,
              ADD COLUMN status             text NOT NULL DEFAULT 'ACTIVE',
              ADD COLUMN status_reason      text,
              ADD COLUMN status_until       date,
              ADD COLUMN user_id            text,
              ADD COLUMN user_name          text,
              ADD COLUMN national_id        text,
              ADD COLUMN address            text,
              ADD COLUMN emergency_name     text,
              ADD COLUMN emergency_phone    text,
              ADD COLUMN hired_on           date,
              ADD COLUMN medical_until      date,
              ADD COLUMN default_vehicle_id uuid REFERENCES fleet.vehicles (id),
              ADD COLUMN notes              text
            """,
            "UPDATE fleet.drivers SET status = CASE WHEN active THEN 'ACTIVE' ELSE 'LEFT' END",
            // Active now follows the status, so nothing can say a suspended driver is active.
            "ALTER TABLE fleet.drivers DROP COLUMN active",
            "ALTER TABLE fleet.drivers ADD COLUMN active boolean GENERATED ALWAYS AS (status = 'ACTIVE') STORED",
            """
            ALTER TABLE fleet.drivers
              ADD CONSTRAINT drivers_status_check CHECK (status IN ('ACTIVE','ON_LEAVE','SUSPENDED','LEFT')),
              ADD CONSTRAINT drivers_status_reason CHECK (status IN ('ACTIVE','LEFT') OR status_reason IS NOT NULL)
            """,
            // A sign-in belongs to one driver, and a staff number to one person.
            "CREATE UNIQUE INDEX ux_drivers_user ON fleet.drivers (user_id) WHERE user_id IS NOT NULL",
            "CREATE UNIQUE INDEX ux_drivers_staff_no ON fleet.drivers (upper(staff_no)) WHERE staff_no IS NOT NULL",
            """
            CREATE TABLE fleet.driver_events (
              id             uuid        PRIMARY KEY,
              driver_id      uuid        NOT NULL REFERENCES fleet.drivers (id),
              kind           text        NOT NULL CHECK (kind IN ('INCIDENT','WARNING','TRAINING','COMMENDATION','LICENCE','MEDICAL','STATUS','NOTE')),
              happened_on    date        NOT NULL,
              title          text        NOT NULL CHECK (length(title) BETWEEN 3 AND 200),
              detail         text,
              appointment_id uuid        REFERENCES fleet.appointments (id),
              recorded_by    text        NOT NULL,
              recorded_name  text        NOT NULL,
              created_at     timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_driver_events_driver ON fleet.driver_events (driver_id, happened_on DESC, created_at DESC)",
            "CREATE TRIGGER driver_events_keep BEFORE DELETE ON fleet.driver_events FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",

            // ------------------------------------------------------------ trucks: fuel and the last odometer reading
            """
            ALTER TABLE fleet.vehicles
              ADD COLUMN fuel_type   text NOT NULL DEFAULT 'DIESEL' CHECK (fuel_type IN ('DIESEL','PETROL')),
              ADD COLUMN tank_litres numeric(6,1) CHECK (tank_litres > 0 AND tank_litres <= 2000),
              ADD COLUMN odometer_km integer CHECK (odometer_km >= 0),
              ADD COLUMN odometer_at timestamptz
            """,

            // ------------------------------------------------------------ places and routes
            """
            CREATE TABLE fleet.places (
              id           uuid          PRIMARY KEY,
              name         text          NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
              kind         text          NOT NULL CHECK (kind IN ('PLANT','PORT','QUARRY','SUPPLIER','CUSTOMER','DEPOT','FUEL_STATION','OTHER')),
              lat          numeric(9,6)  NOT NULL CHECK (lat BETWEEN -90 AND 90),
              lng          numeric(9,6)  NOT NULL CHECK (lng BETWEEN -180 AND 180),
              address      text,
              active       boolean       NOT NULL DEFAULT true,
              created_by   text          NOT NULL,
              created_name text          NOT NULL,
              created_at   timestamptz   NOT NULL DEFAULT now(),
              updated_at   timestamptz   NOT NULL DEFAULT now(),
              version      int           NOT NULL DEFAULT 0
            )
            """,
            "CREATE UNIQUE INDEX ux_places_name ON fleet.places (lower(name)) WHERE active",
            // One plant: where every company trip starts.
            "CREATE UNIQUE INDEX ux_places_plant ON fleet.places (kind) WHERE kind = 'PLANT' AND active",
            "CREATE TRIGGER places_keep BEFORE DELETE ON fleet.places FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            """
            CREATE TABLE fleet.routes (
              id             uuid          PRIMARY KEY,
              route_no       text          NOT NULL UNIQUE,
              name           text          NOT NULL CHECK (length(name) BETWEEN 3 AND 120),
              origin_id      uuid          NOT NULL REFERENCES fleet.places (id),
              destination_id uuid          NOT NULL REFERENCES fleet.places (id),
              via            jsonb         NOT NULL DEFAULT '[]',
              path           jsonb         NOT NULL CHECK (jsonb_typeof(path) = 'array' AND jsonb_array_length(path) >= 2),
              source         text          NOT NULL CHECK (source IN ('ROAD','DRAWN')),
              distance_km    numeric(8,2)  NOT NULL CHECK (distance_km > 0),
              duration_min   integer       NOT NULL CHECK (duration_min > 0),
              notes          text,
              status         text          NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
              created_by     text          NOT NULL,
              created_name   text          NOT NULL,
              created_at     timestamptz   NOT NULL DEFAULT now(),
              updated_at     timestamptz   NOT NULL DEFAULT now(),
              version        int           NOT NULL DEFAULT 0,
              CHECK (origin_id <> destination_id)
            )
            """,
            "CREATE UNIQUE INDEX ux_routes_name ON fleet.routes (lower(name)) WHERE status = 'ACTIVE'",
            "CREATE INDEX ix_routes_places ON fleet.routes (origin_id, destination_id) WHERE status = 'ACTIVE'",
            "CREATE TRIGGER routes_keep BEFORE DELETE ON fleet.routes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",

            // ------------------------------------------------------------ appointments: where to, several loads, delivery
            """
            ALTER TABLE fleet.appointments
              ADD COLUMN place_id        uuid REFERENCES fleet.places (id),
              ADD COLUMN trips_planned   integer NOT NULL DEFAULT 1 CHECK (trips_planned BETWEEN 1 AND 60),
              ADD COLUMN trips_done      integer NOT NULL DEFAULT 0 CHECK (trips_done >= 0),
              ADD COLUMN discharge_id    uuid,
              ADD COLUMN discharge_no    text,
              ADD COLUMN finished_note   text,
              ADD COLUMN delivered_at    timestamptz,
              ADD COLUMN delivered_lat   numeric(9,6),
              ADD COLUMN delivered_lng   numeric(9,6),
              ADD COLUMN received_by     text,
              ADD COLUMN receiver_phone  text,
              ADD COLUMN delivery_note   text,
              ADD CONSTRAINT appointments_trips_done CHECK (trips_done <= trips_planned),
              ADD CONSTRAINT appointments_multi_trip CHECK (trips_planned = 1 OR purpose = 'RAW_MATERIAL_PICKUP'),
              ADD CONSTRAINT appointments_delivered CHECK (delivered_at IS NULL OR received_by IS NOT NULL)
            """,
            // BETWEEN_TRIPS: a booking for several loads whose truck is back at the plant, ready for its next load.
            """
            ALTER TABLE fleet.appointments DROP CONSTRAINT appointments_status_check,
              ADD CONSTRAINT appointments_status_check
                CHECK (status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS','RETURNED','COMPLETED','CANCELLED','REPLACED'))
            """,
            // The truck and driver stay booked between loads, so nobody else can take them for those hours.
            """
            ALTER TABLE fleet.appointments DROP CONSTRAINT appointments_vehicle_free,
              ADD CONSTRAINT appointments_vehicle_free EXCLUDE USING gist (vehicle_id WITH =, tstzrange(depart_at, return_by) WITH &&)
                WHERE (status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS'))
            """,
            """
            ALTER TABLE fleet.appointments DROP CONSTRAINT appointments_driver_free,
              ADD CONSTRAINT appointments_driver_free EXCLUDE USING gist (driver_id WITH =, tstzrange(depart_at, return_by) WITH &&)
                WHERE (status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS'))
            """,
            // The printed pass works again for each load: back between trips, both directions are unused once more.
            """
            CREATE OR REPLACE FUNCTION fleet.consume_appointment_passes() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
             IF NEW.status = 'BETWEEN_TRIPS' THEN
               NEW.outbound_used_at := NULL;
               NEW.inbound_used_at := NULL;
               RETURN NEW;
             END IF;
             IF NEW.status IN ('DEPARTED','RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.outbound_used_at := coalesce(NEW.outbound_used_at, now()); END IF;
             IF NEW.status IN ('RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.inbound_used_at := coalesce(NEW.inbound_used_at, now()); END IF;
             RETURN NEW;
            END $$
            """,
            "CREATE INDEX ix_appointments_driver ON fleet.appointments (driver_id, depart_at)",
            """
            CREATE TABLE fleet.appointment_trips (
              id             uuid          PRIMARY KEY,
              appointment_id uuid          NOT NULL REFERENCES fleet.appointments (id),
              trip_no        integer       NOT NULL CHECK (trip_no BETWEEN 1 AND 60),
              status         text          NOT NULL CHECK (status IN ('OUT','LOADED','IN','ABANDONED')),
              departed_at    timestamptz,
              loaded_at      timestamptz,
              waybill_no     text,
              waybill_tonnes numeric(10,3) CHECK (waybill_tonnes > 0),
              returned_at    timestamptz,
              ticket_no      text,
              note           text,
              created_at     timestamptz   NOT NULL DEFAULT now(),
              UNIQUE (appointment_id, trip_no),
              CHECK (status <> 'IN' OR returned_at IS NOT NULL)
            )
            """,
            "CREATE UNIQUE INDEX ux_appointment_trips_open ON fleet.appointment_trips (appointment_id) WHERE status IN ('OUT','LOADED')",
            "CREATE TRIGGER appointment_trips_keep BEFORE DELETE ON fleet.appointment_trips FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
            """
            CREATE TABLE fleet.delivery_photos (
              appointment_id uuid        PRIMARY KEY REFERENCES fleet.appointments (id),
              file_name      text        NOT NULL,
              content_type   text        NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/webp')),
              bytes          bytea       NOT NULL CHECK (octet_length(bytes) <= 5242880),
              created_at     timestamptz NOT NULL DEFAULT now()
            )
            """,

            // ------------------------------------------------------------ the route a trip takes, and its approval
            """
            CREATE TABLE fleet.trip_routes (
              id             uuid          PRIMARY KEY,
              appointment_id uuid          NOT NULL REFERENCES fleet.appointments (id),
              route_id       uuid          REFERENCES fleet.routes (id),
              name           text          NOT NULL CHECK (length(name) BETWEEN 2 AND 160),
              path           jsonb         NOT NULL CHECK (jsonb_typeof(path) = 'array' AND jsonb_array_length(path) >= 2),
              distance_km    numeric(8,2)  NOT NULL CHECK (distance_km > 0),
              duration_min   integer       NOT NULL CHECK (duration_min > 0),
              source         text          NOT NULL CHECK (source IN ('LIBRARY','ROAD','DRAWN')),
              status         text          NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED','APPROVED','REJECTED','WITHDRAWN')),
              proposed_by    text          NOT NULL,
              proposed_name  text          NOT NULL,
              proposed_at    timestamptz   NOT NULL DEFAULT now(),
              proposer_note  text,
              decided_by     text,
              decided_name   text,
              decided_at     timestamptz,
              decision_note  text,
              CHECK (status IN ('PROPOSED','WITHDRAWN') OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (status <> 'REJECTED' OR decision_note IS NOT NULL),
              -- whoever proposed a route never approves it
              CHECK (decided_by IS NULL OR decided_by <> proposed_by)
            )
            """,
            "CREATE UNIQUE INDEX ux_trip_routes_live ON fleet.trip_routes (appointment_id) WHERE status IN ('PROPOSED','APPROVED')",
            "CREATE INDEX ix_trip_routes_waiting ON fleet.trip_routes (proposed_at) WHERE status = 'PROPOSED'",
            "CREATE INDEX ix_trip_routes_trip ON fleet.trip_routes (appointment_id, proposed_at DESC)",
            "CREATE TRIGGER trip_routes_keep BEFORE DELETE ON fleet.trip_routes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",

            // ------------------------------------------------------------ live tracking and the trip's timeline
            """
            CREATE TABLE fleet.positions (
              id             bigserial     PRIMARY KEY,
              appointment_id uuid          NOT NULL REFERENCES fleet.appointments (id),
              vehicle_id     uuid          NOT NULL REFERENCES fleet.vehicles (id),
              driver_id      uuid          NOT NULL REFERENCES fleet.drivers (id),
              lat            numeric(9,6)  NOT NULL CHECK (lat BETWEEN -90 AND 90),
              lng            numeric(9,6)  NOT NULL CHECK (lng BETWEEN -180 AND 180),
              accuracy_m     numeric(8,1)  CHECK (accuracy_m >= 0),
              speed_kmh      numeric(6,1)  CHECK (speed_kmh >= 0),
              heading        numeric(5,1)  CHECK (heading >= 0 AND heading < 360),
              off_route_m    integer       CHECK (off_route_m >= 0),
              recorded_at    timestamptz   NOT NULL,
              received_at    timestamptz   NOT NULL DEFAULT now()
            )
            """,
            // A point sent twice (the phone retried) is kept once.
            "CREATE UNIQUE INDEX ux_positions_point ON fleet.positions (appointment_id, recorded_at)",
            """
            CREATE TABLE fleet.trip_tracking (
              appointment_id  uuid          PRIMARY KEY REFERENCES fleet.appointments (id),
              started_at      timestamptz   NOT NULL,
              last_lat        numeric(9,6),
              last_lng        numeric(9,6),
              last_accuracy_m numeric(8,1),
              last_speed_kmh  numeric(6,1),
              last_heading    numeric(5,1),
              last_seen_at    timestamptz,
              points          integer       NOT NULL DEFAULT 0,
              distance_km     numeric(9,3)  NOT NULL DEFAULT 0,
              off_route_m     integer,
              off_route_since timestamptz,
              device          text
            )
            """,
            """
            CREATE TABLE fleet.trip_events (
              id             uuid          PRIMARY KEY,
              appointment_id uuid          NOT NULL REFERENCES fleet.appointments (id),
              kind           text          NOT NULL CHECK (kind IN ('ROUTE_PROPOSED','ROUTE_APPROVED','ROUTE_REJECTED','ROUTE_WITHDRAWN',
                                                                  'TRACKING_STARTED','OFF_ROUTE','BACK_ON_ROUTE','LOADED','DELIVERED',
                                                                  'ERRAND_DONE','TRIP_OUT','TRIP_IN','FINISHED','LEFT_WITHOUT_ROUTE',
                                                                  'FUEL','BREAKDOWN','NOTE')),
              at             timestamptz   NOT NULL,
              lat            numeric(9,6),
              lng            numeric(9,6),
              detail         text,
              actor_id       text,
              actor_name     text,
              created_at     timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_trip_events_trip ON fleet.trip_events (appointment_id, at)",
            "CREATE TRIGGER trip_events_keep BEFORE DELETE ON fleet.trip_events FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",

            // ------------------------------------------------------------ fuel
            """
            CREATE TABLE fleet.fuel_requests (
              id                 uuid          PRIMARY KEY,
              request_no         text          NOT NULL UNIQUE,
              vehicle_id         uuid          NOT NULL REFERENCES fleet.vehicles (id),
              driver_id          uuid          REFERENCES fleet.drivers (id),
              appointment_id     uuid          REFERENCES fleet.appointments (id),
              fuel_type          text          NOT NULL CHECK (fuel_type IN ('DIESEL','PETROL')),
              litres             numeric(7,1)  NOT NULL CHECK (litres > 0 AND litres <= 2000),
              odometer_km        integer       NOT NULL CHECK (odometer_km >= 0),
              reason             text          NOT NULL CHECK (length(reason) BETWEEN 3 AND 500),
              station            text,
              status             text          NOT NULL DEFAULT 'PENDING'
                                               CHECK (status IN ('PENDING','APPROVED','REJECTED','ISSUED','CANCELLED')),
              requested_by       text          NOT NULL,
              requested_name     text          NOT NULL,
              requested_at       timestamptz   NOT NULL DEFAULT now(),
              approved_litres    numeric(7,1)  CHECK (approved_litres > 0),
              decided_by         text,
              decided_name       text,
              decided_at         timestamptz,
              decision_note      text,
              issued_litres      numeric(7,1)  CHECK (issued_litres > 0),
              price_per_litre    numeric(8,3)  CHECK (price_per_litre > 0),
              amount             numeric(14,2) CHECK (amount >= 0),
              receipt_no         text,
              issued_odometer_km integer       CHECK (issued_odometer_km >= 0),
              issued_by          text,
              issued_name        text,
              issued_at          timestamptz,
              issue_note         text,
              cancelled_by       text,
              cancelled_at       timestamptz,
              cancel_reason      text,
              version            int           NOT NULL DEFAULT 0,
              updated_at         timestamptz   NOT NULL DEFAULT now(),
              -- whoever asked for the fuel never approves it
              CHECK (decided_by IS NULL OR decided_by <> requested_by),
              CHECK (status NOT IN ('APPROVED','ISSUED') OR (approved_litres IS NOT NULL AND decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (status <> 'REJECTED' OR (decided_by IS NOT NULL AND decision_note IS NOT NULL)),
              CHECK (status <> 'ISSUED' OR (issued_litres IS NOT NULL AND issued_by IS NOT NULL AND issued_at IS NOT NULL
                                            AND issued_litres <= approved_litres)),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            // One request open per truck: a second one waits until the first is issued, refused or withdrawn.
            "CREATE UNIQUE INDEX ux_fuel_open ON fleet.fuel_requests (vehicle_id) WHERE status IN ('PENDING','APPROVED')",
            "CREATE INDEX ix_fuel_vehicle ON fleet.fuel_requests (vehicle_id, requested_at DESC)",
            "CREATE INDEX ix_fuel_waiting ON fleet.fuel_requests (requested_at) WHERE status = 'PENDING'",
            "CREATE TRIGGER fuel_requests_keep BEFORE DELETE ON fleet.fuel_requests FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete()",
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
