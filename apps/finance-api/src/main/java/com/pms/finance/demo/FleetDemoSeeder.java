package com.pms.finance.demo;

import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.fleet.internal.FuelRequests;
import com.pms.finance.fleet.internal.RouteLibrary;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceInput;
import com.pms.finance.fleet.internal.RouteLibrary.RouteInput;
import com.pms.finance.fleet.internal.RoutePlanner;
import com.pms.finance.fleet.internal.Tracking;
import com.pms.finance.fleet.internal.TripRoutes;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.supply.internal.Discharges;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Development only: the fleet's map and a bulk discharge. Places (the plant, the port, the gypsum depot, a customer's
 * depot, a fuel station) and the routes between them; a driver with a sign-in of their own (user "driver" in
 * infra/keycloak/realm-pms.json) out on a pickup for the clinker discharge, sharing the truck's position; a booking for
 * several loads; fuel asked for and issued; a route waiting for approval.
 *
 * <p>The plant's location here is for the demo only: in production the appointments office puts the plant on the map.
 * A database seeded before the fleet had a map gets this on its next start; a new one gets it with the plant demo.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.demo-data", havingValue = "true")
public class FleetDemoSeeder {

    private static final Logger log = LoggerFactory.getLogger(FleetDemoSeeder.class);

    /** Pinned in infra/keycloak/realm-pms.json: Kwabena Darko's own sign-in. */
    static final CurrentUser DRIVER = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e10", "driver", "Kwabena Darko", Roles.DRIVER);

    private final JdbcClient jdbc;
    private final RouteLibrary library;
    private final TripRoutes tripRoutes;
    private final Tracking tracking;
    private final Appointments appointments;
    private final FuelRequests fuel;
    private final Discharges discharges;
    private final FinanceClock clock;
    private final Map<String, UUID> places = new HashMap<>();
    private final Map<String, UUID> routes = new HashMap<>();

    public FleetDemoSeeder(JdbcClient jdbc, RouteLibrary library, TripRoutes tripRoutes, Tracking tracking, Appointments appointments,
                           FuelRequests fuel, Discharges discharges, FinanceClock clock) {
        this.jdbc = jdbc;
        this.library = library;
        this.tripRoutes = tripRoutes;
        this.tracking = tracking;
        this.appointments = appointments;
        this.fuel = fuel;
        this.discharges = discharges;
        this.clock = clock;
    }

    /** A database whose plant demo was seeded before the fleet had a map gets the rest now. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread.ofVirtual().name("fleet-demo-seeder").start(() -> {
            try {
                long until = System.currentTimeMillis() + 50 * 60_000L;
                while (System.currentTimeMillis() < until && (SeedFlag.active() || count("fleet.vehicles") == 0)) {
                    Thread.sleep(3_000);
                }
                if (count("fleet.vehicles") == 0 || count("fleet.places") > 0) {
                    return;
                }
                log.info("Seeding the fleet map, routes, a bulk discharge, a tracked trip and fuel ...");
                SeedFlag.set(true);
                try {
                    places();
                    extras();
                } finally {
                    SeedFlag.set(false);
                }
                log.info("Fleet demo ready");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("Fleet demo seeding stopped", e);
            }
        });
    }

    /* ================================================================ the map */

    /** The places and the routes between them. Called by the plant demo before its trucks go out. */
    void places() {
        if (count("fleet.places") > 0) {
            return;
        }
        as(PlantDemoSeeder.APPOINTMENTS, () -> {
            place("plant", "Golden Cement plant, Tsopoli", "PLANT", 5.8347, 0.2182, "Tsopoli, Ningo-Prampram District, Greater Accra");
            place("port", "Tema Port, clinker berth", "PORT", 5.6370, 0.0160, "Tema Harbour");
            place("gypsum", "Gypsum depot, Tema Free Zone", "SUPPLIER", 5.6720, 0.0330, "Tema Free Zones Enclave");
            place("kasoa", "Kasoa depot", "CUSTOMER", 5.5340, -0.4250, "Kasoa Old Market Road");
            place("fuel", "Fuel station, Dawhenya", "FUEL_STATION", 5.7648, 0.0563, "Dawhenya junction, Accra-Aflao road");
        });
        step("route to the port", () -> route("port", "Plant to Tema Port", "Clinker runs. Weigh in at the port gate before loading."));
        step("route to the gypsum depot", () -> route("gypsum", "Plant to the gypsum depot", "Free Zone gate 2 for trucks."));
        step("route to Kasoa", () -> route("kasoa", "Plant to Kasoa depot", "Avoid the Kasoa market at midday."));
    }

    private void place(String key, String name, String kind, double lat, double lng, String address) {
        places.put(key, library.savePlace(null, new PlaceInput(name, kind, lat, lng, address, true, null)).id());
    }

    private void route(String to, String name, String notes) {
        UUID plant = places.get("plant");
        UUID dest = places.get(to);
        RouteLibrary.PlaceView a = library.place(plant);
        RouteLibrary.PlaceView b = library.place(dest);
        RoutePlannerResult plan = planned(List.of(new double[] {a.lat(), a.lng()}, new double[] {b.lat(), b.lng()}));
        RouteLibrary.RouteView saved = as(PlantDemoSeeder.APPOINTMENTS, () -> library.saveRoute(null, new RouteInput(name, plant, dest, List.of(),
                plan.path(), plan.source(), plan.minutes(), notes, null)));
        routes.put(to, saved.id());
    }

    private RoutePlannerResult planned(List<double[]> points) {
        RoutePlanner.Plan p = library.plan(points).routes().getFirst();
        return new RoutePlannerResult(p.path(), p.source(), p.durationMin());
    }

    private record RoutePlannerResult(List<double[]> path, String source, int minutes) {
    }

    /** The trip's route chosen (by its driver, or the office for them) and approved by the operations supervisor. */
    void approveRoute(UUID tripId, String to, CurrentUser proposer) {
        if (routes.isEmpty()) {
            loadRoutes();
        }
        UUID route = routes.get(to);
        if (route == null) {
            return;
        }
        TripRoutes.TripRouteView proposed = as(proposer, () -> tripRoutes.propose(tripId, new TripRoutes.ProposeInput(route, null, null, null, null,
                proposer == DRIVER ? "The usual road" : "Chosen for the driver")));
        as(PlantDemoSeeder.SUPERVISOR, () -> tripRoutes.approve(proposed.id(), null));
    }

    private void loadRoutes() {
        jdbc.sql("""
                SELECT r.id, d.kind, d.name FROM fleet.routes r JOIN fleet.places d ON d.id = r.destination_id WHERE r.status = 'ACTIVE'
                """).query().listOfRows().forEach(r -> {
            String name = (String) r.get("name");
            String key = name.startsWith("Tema Port") ? "port" : name.startsWith("Gypsum") ? "gypsum" : name.startsWith("Kasoa") ? "kasoa" : name;
            routes.put(key, (UUID) r.get("id"));
        });
        jdbc.sql("SELECT id, name FROM fleet.places WHERE active").query().listOfRows().forEach(r -> {
            String name = (String) r.get("name");
            String key = name.startsWith("Golden Cement") ? "plant" : name.startsWith("Tema Port") ? "port" : name.startsWith("Gypsum") ? "gypsum"
                    : name.startsWith("Kasoa") ? "kasoa" : name.startsWith("Fuel") ? "fuel" : name;
            places.put(key, (UUID) r.get("id"));
        });
    }

    /* ================================================================ trips, a discharge and fuel */

    void extras() {
        if (places.isEmpty() || routes.isEmpty()) {
            loadRoutes();
        }
        LocalDate today = clock.today();
        OffsetDateTime now = clock.now();
        UUID clinker = jdbc.sql("""
                SELECT id FROM payables.suppliers WHERE status = 'ACTIVE' AND category = 'RAW_MATERIAL' AND name ILIKE '%clinker%' ORDER BY code LIMIT 1
                """).query(UUID.class).optional().orElse(null);
        UUID kwabena = jdbc.sql("SELECT id FROM fleet.drivers WHERE name = 'Kwabena Darko'").query(UUID.class).optional().orElse(null);
        UUID tipper = vehicle("GT 4410-24");
        step("driver sign-in", () -> {
            if (kwabena != null) {
                jdbc.sql("""
                        UPDATE fleet.drivers SET user_id = :u, user_name = 'Kwabena Darko (driver)', default_vehicle_id = :v
                        WHERE id = :id AND user_id IS NULL
                        """).param("u", DRIVER.id()).param("v", tipper).param("id", kwabena).update();
            }
            jdbc.sql("UPDATE fleet.vehicles SET tank_litres = CASE kind WHEN 'TANKER' THEN 600 ELSE 400 END WHERE tank_litres IS NULL").update();
            jdbc.sql("""
                    UPDATE fleet.vehicles SET odometer_km = 48210 + (abs(hashtext(reg_no)) % 40000), odometer_at = now() WHERE odometer_km IS NULL
                    """).update();
        });
        UUID[] discharge = new UUID[1];
        step("clinker discharge", () -> {
            if (clinker != null) {
                discharge[0] = as(PlantDemoSeeder.RAW, () -> discharges.open(new Discharges.DischargeInput("CLINKER", clinker,
                        "Tema Port, MV Atlantic Star", "TMA-BL-2026-1184", new BigDecimal("3000"), null, today.minusDays(2), today.plusDays(5),
                        "Vessel discharge: company tippers and the supplier's hauliers shuttle from the berth.", null))).id();
            }
        });
        step("tracked pickup for the discharge", () -> {
            if (kwabena == null || tipper == null || discharge[0] == null) {
                return;
            }
            AppointmentView trip = as(PlantDemoSeeder.APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", tipper, kwabena,
                    now.minusMinutes(35), now.plusHours(5), null, null, new BigDecimal("28"), "Tema Port, clinker berth", null, null,
                    "Shuttle for the MV Atlantic Star discharge", null, 3, places.get("port"), discharge[0])));
            approveRoute(trip.id(), "port", DRIVER);
            as(PlantDemoSeeder.GATE, () -> appointments.depart(trip.id()));
            simulate(trip.id(), 0.42);
        });
        step("booking for several loads", () -> {
            if (discharge[0] == null) {
                return;
            }
            OffsetDateTime from = today.plusDays(1).atTime(6, 0).atZone(clock.zone()).toOffsetDateTime();
            OffsetDateTime to = today.plusDays(1).atTime(18, 0).atZone(clock.zone()).toOffsetDateTime();
            UUID truck = freeTruck(from, to);
            UUID driver = freeDriver(from, to);
            if (truck != null && driver != null) {
                AppointmentView loads = as(PlantDemoSeeder.APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck, driver,
                        from, to, null, null, new BigDecimal("28"), "Tema Port, clinker berth", null, null, null, null, 4, places.get("port"),
                        discharge[0])));
                as(PlantDemoSeeder.APPOINTMENTS, () -> tripRoutes.propose(loads.id(), new TripRoutes.ProposeInput(routes.get("port"), null, null, null,
                        null, "Chosen for the driver")));
            }
        });
        step("delivery route waiting", () -> jdbc.sql("""
                SELECT id FROM fleet.appointments WHERE purpose = 'FINISHED_PRODUCT_DELIVERY' AND status = 'SCHEDULED'
                  AND NOT EXISTS (SELECT 1 FROM fleet.trip_routes t WHERE t.appointment_id = fleet.appointments.id) ORDER BY depart_at LIMIT 1
                """).query(UUID.class).optional().ifPresent(id -> as(PlantDemoSeeder.APPOINTMENTS, () -> tripRoutes.propose(id,
                new TripRoutes.ProposeInput(routes.get("kasoa"), null, null, null, null, "Chosen for the driver")))));
        step("fuel", () -> {
            UUID other = vehicle("GT 4411-24");
            if (other != null) {
                int km = jdbc.sql("SELECT odometer_km FROM fleet.vehicles WHERE id = :v").param("v", other).query(Integer.class).single();
                for (int[] fill : new int[][] {{km, 240}, {km + 615, 250}, {km + 1240, 245}}) {
                    FuelRequests.FuelView f = as(PlantDemoSeeder.APPOINTMENTS, () -> fuel.request(new FuelRequests.RequestInput(other, null,
                            new BigDecimal(fill[1]), fill[0], "Port shuttles this week", "Fuel station, Dawhenya"), null));
                    as(PlantDemoSeeder.SUPERVISOR, () -> fuel.approve(f.id(), null));
                    as(PlantDemoSeeder.APPOINTMENTS, () -> fuel.issue(f.id(), new FuelRequests.IssueInput(new BigDecimal(fill[1]), new BigDecimal("15.20"),
                            null, "DWH-" + (40211 + fill[0] % 1000), fill[0], null, null)));
                }
            }
            if (tipper != null && kwabena != null) {
                int km = jdbc.sql("SELECT odometer_km FROM fleet.vehicles WHERE id = :v").param("v", tipper).query(Integer.class).single();
                as(DRIVER, () -> fuel.request(new FuelRequests.RequestInput(tipper, null, new BigDecimal("180"), km + 35,
                        "Three port runs today", "Fuel station, Dawhenya"), kwabena));
            }
        });
    }

    /** Positions along the trip's approved route, from the plant to {@code share} of the way, over the time since it left. */
    private void simulate(UUID tripId, double share) {
        TripRoutes.TripRouteView route = tripRoutes.approved(tripId).orElse(null);
        AppointmentView trip = appointments.get(tripId);
        if (route == null || trip.departedAt() == null) {
            return;
        }
        List<double[]> path = route.path();
        double total = 0;
        double[] cumulative = new double[path.size()];
        for (int i = 1; i < path.size(); i++) {
            total += distance(path.get(i - 1), path.get(i));
            cumulative[i] = total;
        }
        OffsetDateTime start = trip.departedAt();
        long seconds = Math.max(60, java.time.Duration.between(start, clock.now()).toSeconds() - 30);
        int points = 40;
        List<Tracking.PointInput> fixes = new ArrayList<>();
        for (int k = 0; k <= points; k++) {
            double target = total * share * k / points;
            int i = 1;
            while (i < path.size() - 1 && cumulative[i] < target) {
                i++;
            }
            double segment = cumulative[i] - cumulative[i - 1];
            double t = segment == 0 ? 0 : (target - cumulative[i - 1]) / segment;
            double lat = path.get(i - 1)[0] + (path.get(i)[0] - path.get(i - 1)[0]) * t;
            double lng = path.get(i - 1)[1] + (path.get(i)[1] - path.get(i - 1)[1]) * t;
            fixes.add(new Tracking.PointInput(lat, lng, 12.0, k == 0 ? 0.0 : 38.0 + (k % 5) * 3, null,
                    start.plusSeconds(seconds * k / points)));
        }
        as(DRIVER, () -> tracking.record(appointments.get(tripId), new Tracking.PositionsInput(fixes, "Demo phone")));
    }

    private static double distance(double[] a, double[] b) {
        double dLat = Math.toRadians(b[0] - a[0]);
        double dLng = Math.toRadians(b[1] - a[1]) * Math.cos(Math.toRadians((a[0] + b[0]) / 2));
        return Math.sqrt(dLat * dLat + dLng * dLng) * 6_371_000;
    }

    private UUID vehicle(String reg) {
        return jdbc.sql("SELECT id FROM fleet.vehicles WHERE reg_no = :r").param("r", reg).query(UUID.class).optional().orElse(null);
    }

    private UUID freeTruck(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("""
                SELECT v.id FROM fleet.vehicles v WHERE v.status = 'AVAILABLE' AND v.kind <> 'TANKER'
                  AND NOT EXISTS (SELECT 1 FROM fleet.appointments a WHERE a.vehicle_id = v.id
                                  AND a.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS','RETURNED')
                                  AND (a.status IN ('DEPARTED','RETURNED') OR tstzrange(a.depart_at, a.return_by) && tstzrange(:f, :t)))
                ORDER BY v.fleet_no LIMIT 1
                """).param("f", from).param("t", to).query(UUID.class).optional().orElse(null);
    }

    private UUID freeDriver(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("""
                SELECT d.id FROM fleet.drivers d WHERE d.active AND d.licence_until >= CAST(:t AS date)
                  AND NOT EXISTS (SELECT 1 FROM fleet.appointments a WHERE a.driver_id = d.id AND a.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS')
                                  AND tstzrange(a.depart_at, a.return_by) && tstzrange(:f, :t))
                ORDER BY d.name DESC LIMIT 1
                """).param("f", from).param("t", to).query(UUID.class).optional().orElse(null);
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private static void step(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("Fleet demo step '{}' skipped: {}", what, e.getMessage());
        }
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void as(CurrentUser user, Runnable work) {
        CurrentUserProvider.runAs(user, work);
    }
}
