package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where company trucks are. The driver's phone sends the truck's position while the trip page is open; each point is kept
 * once (a retried send is ignored), checked against the approved route, and the trip's live state follows: last seen,
 * distance driven, off its road since when. The office sees every truck out, how far it has to go and roughly when it
 * gets there. Positions are kept for 180 days; the trip's timeline is kept for good.
 */
@Service
@Transactional
public class Tracking {

    private static final int MOST_POINTS = 200;
    /** Positions vaguer than this say nothing useful and are dropped. */
    private static final double VAGUE_M = 5000;
    /** Only positions at least this sure are compared with the route. */
    private static final double SURE_M = 250;
    /** Faster than a truck can go: a jump in the phone's position, not driving. */
    private static final double FASTEST_KMH = 150;
    /** A truck may send its position from this long before its booked departure (waiting at the gate). */
    private static final Duration BEFORE_DEPARTURE = Duration.ofHours(1);
    private static final int KEEP_DAYS = 180;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

    private final JdbcClient jdbc;
    private final TripRoutes routes;
    private final RouteLibrary library;
    private final TripLog log;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final FinanceProperties properties;

    Tracking(JdbcClient jdbc, TripRoutes routes, RouteLibrary library, TripLog log, SettingsService settings, FinanceClock clock,
             FinanceProperties properties) {
        this.jdbc = jdbc;
        this.routes = routes;
        this.library = library;
        this.log = log;
        this.settings = settings;
        this.clock = clock;
        this.properties = properties;
    }

    /* ================================================================ the phone sends */

    /** Positions for the driver's trip (the caller has checked it is theirs). Points come oldest first or in any order. */
    public Accepted record(AppointmentView a, PositionsInput in) {
        OffsetDateTime now = clock.now();
        boolean out = "DEPARTED".equals(a.status()) || "BETWEEN_TRIPS".equals(a.status());
        boolean leaving = "SCHEDULED".equals(a.status()) && !now.isBefore(a.departAt().minus(BEFORE_DEPARTURE));
        if (!out && !leaving) {
            throw new BusinessRuleException("NOT_TRACKING", "SCHEDULED".equals(a.status())
                    ? a.apptNo() + " leaves at " + a.departAt().atZoneSameInstant(clock.zone()).format(TIME) + ": share the location from an hour before."
                    : a.apptNo() + " is " + Appointments.label(a.status()) + ": the location is shared only while the truck is out.");
        }
        List<PointInput> points = in == null || in.points() == null ? List.of() : in.points();
        if (points.isEmpty()) {
            throw new BusinessRuleException("NO_POINTS", "No position was sent.");
        }
        if (points.size() > MOST_POINTS) {
            throw new BusinessRuleException("TOO_MANY_POINTS", "Send at most " + MOST_POINTS + " positions at a time.");
        }
        Optional<TripRoutes.TripRouteView> approved = routes.approved(a.id());
        List<double[]> path = approved.map(TripRoutes.TripRouteView::path).orElse(List.of());
        int routeMin = approved.map(TripRoutes.TripRouteView::durationMin).orElse(0);
        int threshold = Math.max(100, settings.integer(SettingKey.FLEET_OFF_ROUTE_METRES));
        String device = in.device() == null ? null : in.device().strip();
        // Sharing started with the earliest position sent (a phone that was offline sends what it kept).
        OffsetDateTime first = points.stream().filter(p -> p != null && p.at() != null && !p.at().isAfter(now.plusMinutes(2))
                && !p.at().isBefore(now.minusHours(12))).map(PointInput::at).min(Comparator.naturalOrder()).orElse(now);
        int started = jdbc.sql("""
                INSERT INTO fleet.trip_tracking (appointment_id, started_at, device) VALUES (:a, :at, :device) ON CONFLICT DO NOTHING
                """).param("a", a.id()).param("at", first).param("device", device == null || device.isEmpty() ? null
                        : device.substring(0, Math.min(120, device.length()))).update();
        if (started > 0) {
            log.add(a.id(), "TRACKING_STARTED", first, null, null, "Location shared by " + a.driverName() + "'s phone");
        }
        State s = jdbc.sql("""
                SELECT last_lat, last_lng, last_seen_at, off_route_since, distance_km, points FROM fleet.trip_tracking WHERE appointment_id = :a FOR UPDATE
                """).param("a", a.id()).query((rs, n) -> new State(nullable(rs, "last_lat"), nullable(rs, "last_lng"),
                rs.getObject("last_seen_at", OffsetDateTime.class), rs.getObject("off_route_since", OffsetDateTime.class),
                rs.getDouble("distance_km"), rs.getInt("points"))).single();
        List<PointInput> sorted = points.stream().filter(p -> p != null && p.at() != null).sorted(Comparator.comparing(PointInput::at)).toList();
        int accepted = 0;
        int ignored = points.size() - sorted.size();
        Integer lastOff = null;
        PointInput latest = null;
        for (PointInput p : sorted) {
            if (p.lat() == null || p.lng() == null || !Geo.valid(p.lat(), p.lng()) || p.at().isAfter(now.plusMinutes(2))
                    || p.at().isBefore(now.minusHours(12)) || (p.accuracy() != null && (p.accuracy() < 0 || p.accuracy() > VAGUE_M))) {
                ignored++;
                continue;
            }
            Integer off = null;
            if (path.size() >= 2 && (p.accuracy() == null || p.accuracy() <= SURE_M)) {
                double metres = Geo.nearest(path, p.lat(), p.lng()).metres() - (p.accuracy() == null ? 0 : p.accuracy());
                off = (int) Math.max(0, Math.round(metres));
            }
            Double speed = p.speed() == null || p.speed() < 0 || p.speed() > 300 ? null : Math.round(p.speed() * 10) / 10.0;
            Double heading = p.heading() == null || p.heading() < 0 || p.heading() >= 360 ? null : Math.round(p.heading() * 10) / 10.0;
            int inserted = jdbc.sql("""
                    INSERT INTO fleet.positions (appointment_id, vehicle_id, driver_id, lat, lng, accuracy_m, speed_kmh, heading, off_route_m, recorded_at)
                    VALUES (:a, :v, :d, :lat, :lng, :acc, :speed, :heading, :off, :at) ON CONFLICT DO NOTHING
                    """).param("a", a.id()).param("v", a.vehicleId()).param("d", a.driverId()).param("lat", Geo.round6(p.lat()))
                    .param("lng", Geo.round6(p.lng())).param("acc", p.accuracy() == null ? null : Math.round(p.accuracy() * 10) / 10.0)
                    .param("speed", speed).param("heading", heading).param("off", off).param("at", p.at()).update();
            if (inserted == 0) {
                ignored++;
                continue;
            }
            accepted++;
            if (s.seenAt() != null && !p.at().isAfter(s.seenAt())) {
                continue; // an older point that arrived late: kept for the trail, but it isn't where the truck is now
            }
            if (s.lat() != null && s.seenAt() != null) {
                double km = Geo.metres(s.lat(), s.lng(), p.lat(), p.lng()) / 1000;
                double hours = Math.max(1, Duration.between(s.seenAt(), p.at()).toSeconds()) / 3600.0;
                if (km / hours <= FASTEST_KMH) {
                    s = s.withDistance(s.distanceKm() + km);
                }
            }
            if (off != null) {
                lastOff = off;
                if (off > threshold && s.offSince() == null) {
                    s = s.withOffSince(p.at());
                    log.add(a.id(), "OFF_ROUTE", p.at(), p.lat(), p.lng(), String.format(Locale.ROOT, "%.1f km off the approved route", off / 1000.0));
                } else if (off <= threshold && s.offSince() != null) {
                    s = s.withOffSince(null);
                    log.add(a.id(), "BACK_ON_ROUTE", p.at(), p.lat(), p.lng(), "Back on the approved route");
                }
            }
            s = new State(p.lat(), p.lng(), p.at(), s.offSince(), s.distanceKm(), s.points());
            latest = p;
        }
        if (latest != null) {
            jdbc.sql("""
                    UPDATE fleet.trip_tracking SET last_lat = :lat, last_lng = :lng, last_accuracy_m = :acc, last_speed_kmh = :speed,
                        last_heading = :heading, last_seen_at = :at, off_route_m = coalesce(:off, off_route_m), off_route_since = :since,
                        distance_km = :km, points = points + :n
                    WHERE appointment_id = :a
                    """).param("lat", Geo.round6(latest.lat())).param("lng", Geo.round6(latest.lng()))
                    .param("acc", latest.accuracy() == null ? null : Math.round(latest.accuracy() * 10) / 10.0)
                    .param("speed", latest.speed() == null || latest.speed() < 0 || latest.speed() > 300 ? null : Math.round(latest.speed() * 10) / 10.0)
                    .param("heading", latest.heading() == null || latest.heading() < 0 || latest.heading() >= 360 ? null : latest.heading())
                    .param("at", latest.at()).param("off", lastOff).param("since", s.offSince())
                    .param("km", Math.round(s.distanceKm() * 1000) / 1000.0).param("n", accepted).param("a", a.id()).update();
        } else if (accepted > 0) {
            jdbc.sql("UPDATE fleet.trip_tracking SET points = points + :n WHERE appointment_id = :a").param("n", accepted).param("a", a.id()).update();
        }
        // When it gets there (or back to the plant, once loaded or delivered), from where the phone is now.
        boolean homeward = a.deliveredAt() != null || "LOADED".equals(jdbc.sql(
                "SELECT status FROM fleet.appointment_trips WHERE appointment_id = :a AND status IN ('OUT','LOADED')")
                .param("a", a.id()).query(String.class).optional().orElse(null));
        Eta eta = "DEPARTED".equals(a.status()) && s.lat() != null ? eta(path, routeMin, s.lat(), s.lng(), homeward, s.seenAt()) : null;
        return new Accepted(accepted, ignored, s.seenAt(), lastOff, s.offSince() != null, threshold, path.size() >= 2,
                eta == null ? null : eta.leftKm(), eta == null ? null : eta.minutes(), eta == null ? null : eta.at(), homeward);
    }

    /**
     * How far is left along the route and when the truck should get there: the route's time in proportion to the distance
     * left, counted from the moment of the position. Heading back to the plant, what is left is the way already driven.
     */
    private static Eta eta(List<double[]> path, int routeMin, double lat, double lng, boolean homeward, OffsetDateTime seen) {
        if (path.size() < 2 || routeMin <= 0) {
            return null;
        }
        double total = Geo.lengthKm(path);
        if (total <= 0) {
            return null;
        }
        double along = Math.min(total, Geo.nearest(path, lat, lng).alongKm());
        double done = Geo.round2(homeward ? total - along : along);
        double left = Geo.round2(homeward ? along : total - along);
        int minutes = (int) Math.ceil(routeMin * (left / total));
        return new Eta(done, left, minutes, seen == null ? null : seen.plusMinutes(minutes));
    }

    /* ================================================================ the office sees */

    /** Every truck out now (or between loads), and the trips leaving today. */
    @Transactional(readOnly = true)
    public List<LiveTrip> live() {
        OffsetDateTime dayStart = clock.today().atStartOfDay(clock.zone()).toOffsetDateTime();
        return jdbc.sql(LIVE + """
                 WHERE a.status IN ('DEPARTED','BETWEEN_TRIPS')
                    OR (a.status = 'SCHEDULED' AND a.depart_at >= :from AND a.depart_at < :to)
                 ORDER BY a.status = 'SCHEDULED', a.depart_at""")
                .param("from", dayStart).param("to", dayStart.plusDays(1)).query((rs, n) -> liveTrip(rs, 120)).list();
    }

    /** One trip: where it is, its whole route and its trail. */
    @Transactional(readOnly = true)
    public TripDetail trip(UUID appointmentId) {
        LiveTrip t = jdbc.sql(LIVE + " WHERE a.id = :a").param("a", appointmentId).query((rs, n) -> liveTrip(rs, Geo.MAX_POINTS)).optional()
                .orElseThrow(() -> com.pms.finance.platform.error.NotFoundException.of("Appointment", appointmentId));
        return new TripDetail(t, trail(appointmentId, 1500), log.list(appointmentId));
    }

    /** Where the truck has been, oldest first, thinned to at most {@code most} points. */
    @Transactional(readOnly = true)
    public List<Fix> trail(UUID appointmentId, int most) {
        long count = jdbc.sql("SELECT count(*) FROM fleet.positions WHERE appointment_id = :a").param("a", appointmentId).query(Long.class).single();
        long step = Math.max(1, (count + most - 1) / most);
        return jdbc.sql("""
                SELECT lat, lng, recorded_at, speed_kmh, off_route_m FROM (
                  SELECT lat, lng, recorded_at, speed_kmh, off_route_m, row_number() OVER (ORDER BY recorded_at) AS n,
                         count(*) OVER () AS total
                  FROM fleet.positions WHERE appointment_id = :a) p
                WHERE (n - 1) % :step = 0 OR n = total ORDER BY recorded_at
                """).param("a", appointmentId).param("step", step)
                .query((rs, n) -> new Fix(rs.getDouble("lat"), rs.getDouble("lng"), rs.getObject("recorded_at", OffsetDateTime.class),
                        nullable(rs, "speed_kmh"), rs.getObject("off_route_m") == null ? null : rs.getInt("off_route_m"))).list();
    }

    /** Trucks out and not where they should be, for the office's attention: off route, silent or overdue. */
    @Transactional(readOnly = true)
    public long attention() {
        return live().stream().filter(t -> !t.alerts().isEmpty() && !"SCHEDULED".equals(t.status())).count();
    }

    private static final String LIVE = """
            SELECT a.id, a.appt_no, a.purpose, a.status, a.trips_planned, a.trips_done, a.depart_at, a.return_by, a.departed_at,
                   v.reg_no, v.fleet_no, v.kind AS vehicle_kind, d.name AS driver_name, d.phone AS driver_phone,
                   a.supplier_name, a.pickup_location, a.customer_name, a.destination, a.note, a.trip_ref, a.discharge_no, a.delivered_at,
                   p.name AS place_name, p.lat AS place_lat, p.lng AS place_lng,
                   t.last_lat, t.last_lng, t.last_accuracy_m, t.last_speed_kmh, t.last_heading, t.last_seen_at, t.off_route_m,
                   t.off_route_since, t.distance_km, t.points,
                   r.id AS route_id, r.name AS route_name, r.status AS route_status, r.path::text AS route_path, r.distance_km AS route_km,
                   r.duration_min AS route_min,
                   (SELECT l.status FROM fleet.appointment_trips l WHERE l.appointment_id = a.id AND l.status IN ('OUT','LOADED')) AS load_status,
                   EXISTS (SELECT 1 FROM fleet.trip_events e WHERE e.appointment_id = a.id AND e.kind = 'LEFT_WITHOUT_ROUTE') AS left_without_route
            FROM fleet.appointments a
            JOIN fleet.vehicles v ON v.id = a.vehicle_id
            JOIN fleet.drivers d ON d.id = a.driver_id
            LEFT JOIN fleet.places p ON p.id = a.place_id
            LEFT JOIN fleet.trip_tracking t ON t.appointment_id = a.id
            LEFT JOIN fleet.trip_routes r ON r.appointment_id = a.id AND r.status IN ('PROPOSED','APPROVED')
            """;

    private LiveTrip liveTrip(ResultSet rs, int pathPoints) throws SQLException {
        OffsetDateTime now = clock.now();
        String status = rs.getString("status");
        String purpose = rs.getString("purpose");
        Double lat = nullable(rs, "last_lat");
        Double lng = nullable(rs, "last_lng");
        OffsetDateTime seen = rs.getObject("last_seen_at", OffsetDateTime.class);
        OffsetDateTime offSince = rs.getObject("off_route_since", OffsetDateTime.class);
        OffsetDateTime returnBy = rs.getObject("return_by", OffsetDateTime.class);
        String routeStatus = rs.getString("route_status");
        List<double[]> path = rs.getString("route_path") == null ? List.of() : library.points(rs.getString("route_path"));
        double routeKm = rs.getObject("route_km") == null ? 0 : rs.getDouble("route_km");
        int routeMin = rs.getInt("route_min");
        int silentAfter = Math.max(1, settings.integer(SettingKey.FLEET_SIGNAL_MINUTES));
        String signal = seen == null ? "NONE" : Duration.between(seen, now).toMinutes() >= silentAfter ? "SILENT" : "LIVE";
        // On the way back (loaded at the supplier, or the cement handed over), the truck heads for the plant.
        boolean homeward = "LOADED".equals(rs.getString("load_status")) || rs.getObject("delivered_at") != null;
        Eta eta = lat != null && routeKm > 0 && !"BETWEEN_TRIPS".equals(status) ? eta(path, routeMin, lat, lng, homeward, seen) : null;
        Double doneKm = eta == null ? null : eta.doneKm();
        Double leftKm = eta == null ? null : eta.leftKm();
        Integer etaMin = eta == null ? null : eta.minutes();
        List<String> alerts = new ArrayList<>();
        boolean out = "DEPARTED".equals(status);
        if (offSince != null && out) {
            Integer off = rs.getObject("off_route_m") == null ? null : rs.getInt("off_route_m");
            alerts.add((off == null ? "Off the approved route" : String.format(Locale.ROOT, "%.1f km off the approved route", off / 1000.0))
                    + " since " + offSince.atZoneSameInstant(clock.zone()).format(TIME));
        }
        if (out && "SILENT".equals(signal)) {
            alerts.add("No location for " + Duration.between(seen, now).toMinutes() + " min");
        }
        if (out && "NONE".equals(signal)) {
            alerts.add("Not sharing its location");
        }
        if (rs.getBoolean("left_without_route")) {
            alerts.add("Left without an approved route");
        }
        if (out && returnBy != null && now.isAfter(returnBy)) {
            alerts.add("Overdue: due back " + returnBy.atZoneSameInstant(clock.zone()).format(TIME));
        }
        if ("SCHEDULED".equals(status) && !"APPROVED".equals(routeStatus) && settings.flag(SettingKey.FLEET_ROUTE_APPROVAL)) {
            alerts.add(routeStatus == null ? "No route chosen yet" : "Route waiting for approval");
        }
        return new LiveTrip(rs.getObject("id", UUID.class), rs.getString("appt_no"), purpose, status, rs.getInt("trips_planned"),
                rs.getInt("trips_done"), rs.getObject("depart_at", OffsetDateTime.class), returnBy, rs.getObject("departed_at", OffsetDateTime.class),
                rs.getString("reg_no"), rs.getString("fleet_no"), rs.getString("vehicle_kind"), rs.getString("driver_name"), rs.getString("driver_phone"),
                TripRoutes.goingTo(purpose, rs.getString("supplier_name"), rs.getString("pickup_location"), rs.getString("customer_name"),
                        rs.getString("destination"), rs.getString("note")),
                rs.getString("place_name"), nullable(rs, "place_lat"), nullable(rs, "place_lng"), rs.getString("trip_ref"), rs.getString("discharge_no"),
                lat, lng, nullable(rs, "last_accuracy_m"), nullable(rs, "last_speed_kmh"), nullable(rs, "last_heading"), seen, signal,
                rs.getObject("off_route_m") == null ? null : rs.getInt("off_route_m"), offSince,
                rs.getObject("distance_km") == null ? null : Geo.round2(rs.getDouble("distance_km")),
                rs.getObject("route_id", UUID.class), rs.getString("route_name"), routeStatus, Geo.simplify(path, pathPoints),
                routeKm == 0 ? null : routeKm, routeMin == 0 ? null : routeMin, doneKm, leftKm, etaMin, eta == null ? null : eta.at(), homeward,
                rs.getString("load_status"), rs.getObject("delivered_at", OffsetDateTime.class), alerts);
    }

    /* ================================================================ housekeeping */

    @Scheduled(cron = "0 40 2 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "fleet.positions-purge")
    public void purge() {
        if (!properties.jobs().enabled()) {
            return;
        }
        jdbc.sql("DELETE FROM fleet.positions WHERE recorded_at < now() - make_interval(days => :d)").param("d", KEEP_DAYS).update();
    }

    private static Double nullable(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    /* ================================================================ shapes */

    private record Eta(double doneKm, double leftKm, int minutes, OffsetDateTime at) {
    }

    private record State(Double lat, Double lng, OffsetDateTime seenAt, OffsetDateTime offSince, double distanceKm, int points) {

        State withDistance(double km) {
            return new State(lat, lng, seenAt, offSince, km, points);
        }

        State withOffSince(OffsetDateTime since) {
            return new State(lat, lng, seenAt, since, distanceKm, points);
        }
    }

    /** One position from the phone. {@code speed} in km/h, {@code heading} in degrees from north, {@code accuracy} in metres. */
    public record PointInput(Double lat, Double lng, Double accuracy, Double speed, Double heading, OffsetDateTime at) {
    }

    public record PositionsInput(List<PointInput> points, String device) {
    }

    /**
     * What happened to the positions sent: how many were kept, how far the latest is from the approved route (if there is one)
     * and whether that is off route; on the road, the kilometres left along it and when the truck should arrive ({@code etaAt}),
     * at the destination or, {@code homeward}, back at the plant.
     */
    public record Accepted(int accepted, int ignored, OffsetDateTime lastSeenAt, Integer offRouteM, boolean offRoute, int offRouteLimitM,
                           boolean hasRoute, Double leftKm, Integer etaMin, OffsetDateTime etaAt, boolean homeward) {
    }

    public record Fix(double lat, double lng, OffsetDateTime at, Double speedKmh, Integer offRouteM) {
    }

    /**
     * A truck on a trip as the office sees it. {@code signal}: LIVE, SILENT (nothing lately) or NONE (never shared).
     * {@code homeward}: loaded or delivered, heading back to the plant; distances and arrival then count towards the plant.
     * {@code etaAt}: when it should arrive, from its last position along the route.
     */
    public record LiveTrip(UUID appointmentId, String apptNo, String purpose, String status, int tripsPlanned, int tripsDone,
                           OffsetDateTime departAt, OffsetDateTime returnBy, OffsetDateTime departedAt, String vehicleReg, String fleetNo,
                           String vehicleKind, String driverName, String driverPhone, String goingTo, String placeName, Double placeLat,
                           Double placeLng, String tripRef, String dischargeNo, Double lat, Double lng, Double accuracyM, Double speedKmh,
                           Double heading, OffsetDateTime lastSeenAt, String signal, Integer offRouteM, OffsetDateTime offRouteSince,
                           Double drivenKm, UUID routeId, String routeName, String routeStatus, List<double[]> routePath, Double routeKm,
                           Integer routeMin, Double doneKm, Double leftKm, Integer etaMin, OffsetDateTime etaAt, boolean homeward, String loadStatus,
                           OffsetDateTime deliveredAt, List<String> alerts) {
    }

    public record TripDetail(LiveTrip trip, List<Fix> trail, List<TripLog.TripEvent> events) {
    }
}
