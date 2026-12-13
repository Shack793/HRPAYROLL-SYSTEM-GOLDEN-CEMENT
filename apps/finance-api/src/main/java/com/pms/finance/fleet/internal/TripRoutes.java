package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceView;
import com.pms.finance.fleet.internal.RouteLibrary.RouteView;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The route each trip takes. The driver chooses one before the truck leaves (a saved route, or a road found on the map);
 * a supervisor or the appointments office approves it, never the person who chose it. Choosing again withdraws the route
 * chosen before, so a trip only ever has one route waiting or approved. The trip keeps its own copy of the line.
 */
@Service
@Transactional
public class TripRoutes {

    private static final Set<String> OPEN = Set.of("SCHEDULED", "BETWEEN_TRIPS");
    private static final Set<String> FINAL = Set.of("COMPLETED", "CANCELLED", "REPLACED");

    private static final String SELECT = """
            SELECT t.id, t.appointment_id, t.route_id, r.route_no, t.name, t.path::text AS path, t.distance_km, t.duration_min, t.source,
                   t.status, t.proposed_by, t.proposed_name, t.proposed_at, t.proposer_note, t.decided_name, t.decided_at, t.decision_note
            FROM fleet.trip_routes t LEFT JOIN fleet.routes r ON r.id = t.route_id
            """;

    private final JdbcClient jdbc;
    private final Appointments appointments;
    private final RouteLibrary library;
    private final FleetAccess access;
    private final TripLog log;
    private final AuditService audit;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final Json json;
    private final RowMapper<TripRouteView> rows = this::map;

    TripRoutes(JdbcClient jdbc, Appointments appointments, RouteLibrary library, FleetAccess access, TripLog log, AuditService audit,
               SettingsService settings, FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.appointments = appointments;
        this.library = library;
        this.access = access;
        this.log = log;
        this.audit = audit;
        this.settings = settings;
        this.clock = clock;
        this.json = json;
    }

    /* ================================================================ reading */

    /**
     * What a trip's route can be: the saved routes between the plant and where the trip goes (others after them), the route
     * waiting or approved now, and the ones chosen before.
     */
    @Transactional(readOnly = true)
    public Options options(UUID appointmentId) {
        AppointmentView a = appointments.get(appointmentId);
        PlaceView plant = library.plant().orElse(null);
        PlaceView place = a.placeId() == null ? null : library.place(a.placeId());
        List<RouteView> suggested = new ArrayList<>();
        List<RouteView> others = new ArrayList<>();
        for (RouteView r : library.routes("ACTIVE", null)) {
            boolean fits = plant != null && place != null
                    && ((r.originId().equals(plant.id()) && r.destinationId().equals(place.id()))
                    || (r.originId().equals(place.id()) && r.destinationId().equals(plant.id())));
            (fits ? suggested : others).add(r);
        }
        List<TripRouteView> history = jdbc.sql(SELECT + " WHERE t.appointment_id = :a ORDER BY t.proposed_at DESC").param("a", appointmentId)
                .query(rows).list();
        TripRouteView current = history.stream().filter(t -> Set.of("PROPOSED", "APPROVED").contains(t.status())).findFirst().orElse(null);
        return new Options(a.id(), a.apptNo(), a.status(), plant, place, suggested, others, current, history,
                settings.flag(SettingKey.FLEET_ROUTE_APPROVAL), OPEN.contains(a.status()));
    }

    /** The route a trip follows now: approved, or else waiting. */
    @Transactional(readOnly = true)
    public Optional<TripRouteView> live(UUID appointmentId) {
        return jdbc.sql(SELECT + " WHERE t.appointment_id = :a AND t.status IN ('PROPOSED','APPROVED')").param("a", appointmentId)
                .query(rows).optional();
    }

    @Transactional(readOnly = true)
    public Optional<TripRouteView> approved(UUID appointmentId) {
        return live(appointmentId).filter(t -> "APPROVED".equals(t.status()));
    }

    /** Routes waiting for a decision, the soonest trip first. */
    @Transactional(readOnly = true)
    public List<Waiting> waiting() {
        return jdbc.sql(SELECT.replace("FROM fleet.trip_routes t", ", a.appt_no, a.purpose, a.status AS trip_status, a.depart_at, v.reg_no,"
                        + " d.name AS driver_name, a.supplier_name, a.pickup_location, a.customer_name, a.destination, a.note, a.trips_planned,"
                        + " p.name AS place_name FROM fleet.trip_routes t JOIN fleet.appointments a ON a.id = t.appointment_id"
                        + " JOIN fleet.vehicles v ON v.id = a.vehicle_id JOIN fleet.drivers d ON d.id = a.driver_id"
                        + " LEFT JOIN fleet.places p ON p.id = a.place_id")
                        + " WHERE t.status = 'PROPOSED' ORDER BY a.depart_at, t.proposed_at")
                .query((rs, n) -> new Waiting(map(rs, n), rs.getString("appt_no"), rs.getString("purpose"), rs.getString("trip_status"),
                        rs.getObject("depart_at", OffsetDateTime.class), rs.getString("reg_no"), rs.getString("driver_name"),
                        goingTo(rs.getString("purpose"), rs.getString("supplier_name"), rs.getString("pickup_location"), rs.getString("customer_name"),
                                rs.getString("destination"), rs.getString("note")),
                        rs.getString("place_name"), rs.getInt("trips_planned")))
                .list();
    }

    @Transactional(readOnly = true)
    public long waitingCount() {
        return jdbc.sql("SELECT count(*) FROM fleet.trip_routes WHERE status = 'PROPOSED'").query(Long.class).single();
    }

    /* ================================================================ choosing */

    /** Ways to drive from the plant to where the trip goes, through any points chosen on the map. */
    public RoutePlanner.Planned plan(UUID appointmentId, List<double[]> via, double[] to) {
        AppointmentView a = appointments.get(appointmentId);
        PlaceView plant = library.plant().orElseThrow(() -> new BusinessRuleException("NO_PLANT",
                "The plant isn't on the map yet: the appointments office puts it there on the Routes page."));
        double[] end = to != null ? to : a.placeId() != null ? new double[] {a.placeLat(), a.placeLng()} : null;
        if (end == null) {
            throw new BusinessRuleException("NO_DESTINATION", "Tap where the truck is going on the map.");
        }
        List<double[]> points = new ArrayList<>();
        points.add(new double[] {plant.lat(), plant.lng()});
        if (via != null) {
            points.addAll(via);
        }
        points.add(end);
        return library.plan(points);
    }

    /**
     * The driver (or the appointments office for them) chooses the trip's route: a saved route by {@code routeId}, or a line
     * from the map with its name and time. The route chosen before is withdrawn and the new one waits for approval.
     */
    public TripRouteView propose(UUID appointmentId, ProposeInput in) {
        AppointmentView a = appointments.lock(appointmentId);
        if (!OPEN.contains(a.status())) {
            throw new BusinessRuleException("ROUTE_FIXED", a.apptNo() + " is " + Appointments.label(a.status())
                    + ": the route is chosen before the truck leaves.");
        }
        ProposeInput p = in == null ? new ProposeInput(null, null, null, null, null, null) : in;
        String note = OperationsAccess.text(p.note(), 500, "The note");
        String name;
        List<double[]> path;
        double km;
        int minutes;
        String source;
        UUID routeId = null;
        if (p.routeId() != null) {
            RouteView r = library.route(p.routeId());
            if (!"ACTIVE".equals(r.status())) {
                throw new BusinessRuleException("RETIRED", r.name() + " is no longer used. Choose another route.");
            }
            routeId = r.id();
            name = r.name();
            path = r.path();
            km = r.distanceKm();
            minutes = r.durationMin();
            source = "LIBRARY";
        } else {
            path = Geo.line(p.path(), 2, Geo.MAX_POINTS, "The route");
            source = p.source() == null ? "DRAWN" : p.source().strip().toUpperCase(Locale.ROOT);
            if (!Set.of("ROAD", "DRAWN").contains(source)) {
                throw new BusinessRuleException("BAD_SOURCE", "Say whether the route follows the roads or was drawn.");
            }
            km = Geo.round2(Geo.lengthKm(path));
            if (km <= 0.05) {
                throw new BusinessRuleException("TOO_SHORT", "The route is too short.");
            }
            minutes = RouteLibrary.duration(p.durationMin(), km);
            String given = OperationsAccess.text(p.name(), 160, "The route's name");
            name = given != null ? given : "ROAD".equals(source) ? "Road route, " + Geo.round2(km) + " km" : "Drawn route, " + Geo.round2(km) + " km";
            PlaceView plant = library.plant().orElse(null);
            PlaceView place = a.placeId() == null ? null : library.place(a.placeId());
            if (plant != null && place != null) {
                RouteLibrary.ends(path, plant, place);
            }
        }
        CurrentUser u = access.user();
        OffsetDateTime now = clock.now();
        live(appointmentId).ifPresent(old -> {
            jdbc.sql("UPDATE fleet.trip_routes SET status = 'WITHDRAWN' WHERE id = :id").param("id", old.id()).update();
            log.add(appointmentId, "ROUTE_WITHDRAWN", now, null, null, old.name() + " withdrawn: another route chosen");
        });
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, route_id, name, path, distance_km, duration_min, source, proposed_by,
                    proposed_name, proposed_at, proposer_note)
                VALUES (:id, :a, :route, :name, CAST(:path AS jsonb), :km, :min, :source, :by, :byName, :at, :note)
                """).param("id", id).param("a", appointmentId).param("route", routeId).param("name", name).param("path", json.write(path))
                .param("km", km).param("min", minutes).param("source", source).param("by", u.id()).param("byName", u.label()).param("at", now)
                .param("note", note).update();
        log.add(appointmentId, "ROUTE_PROPOSED", now, null, null, name + ", " + Geo.round2(km) + " km, about " + minutes + " min"
                + (note != null ? ". " + note : ""));
        audit.record("fleet.route_proposed", "appointment", appointmentId, null, Map.of("route", name, "km", km, "by", u.label()));
        return get(id);
    }

    /** A supervisor or the appointments office approves the route chosen; never the person who chose it. */
    public TripRouteView approve(UUID id, String note) {
        TripRouteView t = lock(id);
        waitingDecision(t);
        CurrentUser u = access.approver(t.proposedBy(), "a route");
        String n = OperationsAccess.text(note, 500, "The note");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE fleet.trip_routes SET status = 'APPROVED', decided_by = :by, decided_name = :byName, decided_at = :at, decision_note = :note
                WHERE id = :id
                """).param("by", u.id()).param("byName", u.label()).param("at", now).param("note", n).param("id", id).update();
        log.add(t.appointmentId(), "ROUTE_APPROVED", now, null, null, t.name() + " approved by " + u.label() + (n != null ? ": " + n : ""));
        audit.record("fleet.route_approved", "appointment", t.appointmentId(), Map.of("status", "PROPOSED"),
                Map.of("status", "APPROVED", "route", t.name()));
        return get(id);
    }

    /** Sent back with the reason: the driver chooses again. */
    public TripRouteView reject(UUID id, String note) {
        TripRouteView t = lock(id);
        waitingDecision(t);
        CurrentUser u = access.approver(t.proposedBy(), "a route");
        String why = OperationsAccess.requiredText(note, 500, "Say why the route isn't approved, so the driver can choose a better one.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE fleet.trip_routes SET status = 'REJECTED', decided_by = :by, decided_name = :byName, decided_at = :at, decision_note = :note
                WHERE id = :id
                """).param("by", u.id()).param("byName", u.label()).param("at", now).param("note", why).param("id", id).update();
        log.add(t.appointmentId(), "ROUTE_REJECTED", now, null, null, t.name() + " not approved by " + u.label() + ": " + why);
        audit.record("fleet.route_rejected", "appointment", t.appointmentId(), Map.of("status", "PROPOSED"),
                Map.of("status", "REJECTED", "route", t.name(), "reason", why));
        return get(id);
    }

    @Transactional(readOnly = true)
    public TripRouteView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE t.id = :id").param("id", id).query(rows).optional().orElseThrow(() -> NotFoundException.of("Trip route", id));
    }

    /* ================================================================ rules */

    private void waitingDecision(TripRouteView t) {
        if (!"PROPOSED".equals(t.status())) {
            throw new BusinessRuleException("NOT_WAITING", t.name() + " is " + t.status().toLowerCase(Locale.ROOT) + ", not waiting for a decision.");
        }
        String trip = jdbc.sql("SELECT status FROM fleet.appointments WHERE id = :a").param("a", t.appointmentId()).query(String.class).single();
        if (FINAL.contains(trip)) {
            throw new BusinessRuleException("TRIP_OVER", "The trip is " + Appointments.label(trip) + ": there is no route to decide.");
        }
    }

    private TripRouteView lock(UUID id) {
        UUID trip = jdbc.sql("SELECT appointment_id FROM fleet.trip_routes WHERE id = :id").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Trip route", id));
        appointments.lock(trip);
        jdbc.sql("SELECT id FROM fleet.trip_routes WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).single();
        return get(id);
    }

    static String goingTo(String purpose, String supplier, String pickup, String customer, String destination, String note) {
        return switch (purpose) {
            case "RAW_MATERIAL_PICKUP" -> supplier + (pickup != null ? ", " + pickup : "");
            case "FINISHED_PRODUCT_DELIVERY" -> customer + (destination != null ? ", " + destination : "");
            default -> destination != null ? destination : note;
        };
    }

    private TripRouteView map(ResultSet rs, int row) throws SQLException {
        return new TripRouteView(rs.getObject("id", UUID.class), rs.getObject("appointment_id", UUID.class), rs.getObject("route_id", UUID.class),
                rs.getString("route_no"), rs.getString("name"), library.points(rs.getString("path")), rs.getDouble("distance_km"),
                rs.getInt("duration_min"), rs.getString("source"), rs.getString("status"), rs.getString("proposed_by"),
                rs.getString("proposed_name"), rs.getObject("proposed_at", OffsetDateTime.class), rs.getString("proposer_note"),
                rs.getString("decided_name"), rs.getObject("decided_at", OffsetDateTime.class), rs.getString("decision_note"));
    }

    /* ================================================================ shapes */

    public record TripRouteView(UUID id, UUID appointmentId, UUID routeId, String routeNo, String name, List<double[]> path, double distanceKm,
                                int durationMin, String source, String status, String proposedBy, String proposedName, OffsetDateTime proposedAt,
                                String proposerNote, String decidedName, OffsetDateTime decidedAt, String decisionNote) {
    }

    /**
     * {@code editable}: the route can still be chosen (the truck hasn't left, or is back between loads).
     * {@code required}: trucks leave only on an approved route.
     */
    public record Options(UUID appointmentId, String apptNo, String status, PlaceView plant, PlaceView destination, List<RouteView> suggested,
                          List<RouteView> others, TripRouteView current, List<TripRouteView> history, boolean required, boolean editable) {
    }

    public record ProposeInput(UUID routeId, String name, List<double[]> path, Integer durationMin, String source, String note) {
    }

    public record Waiting(TripRouteView route, String apptNo, String purpose, String tripStatus, OffsetDateTime departAt, String vehicleReg,
                          String driverName, String goingTo, String placeName, int tripsPlanned) {
    }
}
