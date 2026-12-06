package com.pms.finance.fleet.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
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
import tools.jackson.core.type.TypeReference;

/**
 * The places company trucks go (the plant, the port, quarries, suppliers, customers) and the routes between them, drawn on
 * the map. A route keeps its own line: retiring it later, or moving a place, never changes a trip that used it.
 */
@Service
@Transactional
public class RouteLibrary {

    static final Set<String> PLACE_KINDS = Set.of("PLANT", "PORT", "QUARRY", "SUPPLIER", "CUSTOMER", "DEPOT", "FUEL_STATION", "OTHER");
    /** A route must start and end this close to its two places. */
    private static final double ENDS_WITHIN_M = 3000;
    private static final TypeReference<List<double[]>> POINTS = new TypeReference<>() { };

    private static final String PLACE_SELECT = """
            SELECT p.id, p.name, p.kind, p.lat, p.lng, p.address, p.active, p.version,
                   (SELECT count(*) FROM fleet.routes r WHERE r.status = 'ACTIVE' AND (r.origin_id = p.id OR r.destination_id = p.id)) AS routes
            FROM fleet.places p
            """;

    static final String ROUTE_SELECT = """
            SELECT r.id, r.route_no, r.name, r.origin_id, o.name AS origin_name, r.destination_id, d.name AS destination_name,
                   r.via::text AS via, r.path::text AS path, r.source, r.distance_km, r.duration_min, r.notes, r.status, r.created_name,
                   r.created_at, r.version,
                   (SELECT count(*) FROM fleet.trip_routes t WHERE t.route_id = r.id AND t.status = 'APPROVED') AS trips
            FROM fleet.routes r JOIN fleet.places o ON o.id = r.origin_id JOIN fleet.places d ON d.id = r.destination_id
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final RoutePlanner planner;
    private final Json json;
    private final RowMapper<RouteView> routeRows = this::mapRoute;

    RouteLibrary(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, RoutePlanner planner, Json json) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.planner = planner;
        this.json = json;
    }

    /* ================================================================ places */

    @Transactional(readOnly = true)
    public List<PlaceView> places(boolean all) {
        return jdbc.sql(PLACE_SELECT + (all ? "" : " WHERE p.active") + " ORDER BY p.kind <> 'PLANT', NOT p.active, p.name")
                .query(PlaceView.class).list();
    }

    @Transactional(readOnly = true)
    public PlaceView place(UUID id) {
        return jdbc.sql(PLACE_SELECT + " WHERE p.id = :id").param("id", id).query(PlaceView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Place", id));
    }

    /** The plant: where every company trip starts and ends. */
    @Transactional(readOnly = true)
    public Optional<PlaceView> plant() {
        return jdbc.sql(PLACE_SELECT + " WHERE p.kind = 'PLANT' AND p.active").query(PlaceView.class).optional();
    }

    public PlaceView savePlace(UUID id, PlaceInput in) {
        PlaceInput p = in == null ? new PlaceInput(null, null, null, null, null, null, null) : in;
        String name = OperationsAccess.requiredText(p.name(), 120, "Name the place.");
        if (name.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Name the place.");
        }
        String kind = p.kind() == null ? "OTHER" : p.kind().strip().toUpperCase(Locale.ROOT);
        if (!PLACE_KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose what kind of place it is.");
        }
        if (p.lat() == null || p.lng() == null || !Geo.valid(p.lat(), p.lng())) {
            throw new BusinessRuleException("BAD_POINT", "Put the place on the map.");
        }
        boolean active = p.active() == null || p.active();
        String address = OperationsAccess.text(p.address(), 300, "The address");
        jdbc.sql("SELECT id FROM fleet.places WHERE lower(name) = lower(:n) AND active").param("n", name).query(UUID.class).optional()
                .filter(other -> !other.equals(id)).ifPresent(other -> {
                    throw new BusinessRuleException("DUPLICATE_NAME", "There is already a place called " + name + ".");
                });
        if ("PLANT".equals(kind) && active) {
            jdbc.sql("SELECT name FROM fleet.places WHERE kind = 'PLANT' AND active AND (CAST(:id AS uuid) IS NULL OR id <> :id)").param("id", id)
                    .query(String.class).optional().ifPresent(other -> {
                        throw new BusinessRuleException("ONE_PLANT", other + " is already the plant. Move it instead of adding another.");
                    });
        }
        CurrentUser u = access.user();
        if (id == null) {
            UUID newId = Ids.newId();
            jdbc.sql("""
                    INSERT INTO fleet.places (id, name, kind, lat, lng, address, active, created_by, created_name)
                    VALUES (:id, :name, :kind, :lat, :lng, :address, :active, :by, :byName)
                    """).param("id", newId).param("name", name).param("kind", kind).param("lat", Geo.round6(p.lat())).param("lng", Geo.round6(p.lng()))
                    .param("address", address).param("active", active).param("by", u.id()).param("byName", u.label()).update();
            PlaceView created = place(newId);
            audit.record("fleet.place_added", "place", newId, null, created);
            return created;
        }
        PlaceView before = place(id);
        if ("PLANT".equals(before.kind()) && (!"PLANT".equals(kind) || !active)) {
            throw new BusinessRuleException("PLANT_STAYS", "The plant stays the plant: move its pin instead.");
        }
        if (!active && before.routes() > 0) {
            throw new BusinessRuleException("IN_USE", before.name() + " is on " + before.routes() + " active route" + (before.routes() > 1 ? "s" : "")
                    + ". Retire them first.");
        }
        int n = jdbc.sql("""
                UPDATE fleet.places SET name = :name, kind = :kind, lat = :lat, lng = :lng, address = :address, active = :active,
                    version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("name", name).param("kind", kind).param("lat", Geo.round6(p.lat())).param("lng", Geo.round6(p.lng()))
                .param("address", address).param("active", active).param("id", id)
                .param("v", p.version() == null ? before.version() : p.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this place at the same time. Open it again.");
        }
        PlaceView after = place(id);
        audit.record("fleet.place_updated", "place", id, before, after);
        return after;
    }

    /** Saved places matching the words, then places found on the map service. */
    @Transactional(readOnly = true)
    public List<RoutePlanner.Found> search(String words) {
        String q = words == null ? "" : words.strip();
        if (q.length() < 2) {
            return List.of();
        }
        List<RoutePlanner.Found> out = new ArrayList<>(jdbc.sql("""
                SELECT name, coalesce(address, initcap(replace(kind, '_', ' '))) AS detail, lat, lng FROM fleet.places
                WHERE active AND (name ILIKE :q OR address ILIKE :q) ORDER BY name LIMIT 8
                """).param("q", "%" + q.replace("%", "\\%").replace("_", "\\_") + "%").query(RoutePlanner.Found.class).list());
        if (q.length() >= 3) {
            out.addAll(planner.search(q));
        }
        return out;
    }

    /* ================================================================ routes */

    @Transactional(readOnly = true)
    public List<RouteView> routes(String status, UUID placeId) {
        String s = status == null || status.isBlank() ? "ACTIVE" : status.strip().toUpperCase(Locale.ROOT);
        return jdbc.sql(ROUTE_SELECT + """
                 WHERE (:s = 'ALL' OR r.status = :s)
                   AND (CAST(:place AS uuid) IS NULL OR r.origin_id = :place OR r.destination_id = :place)
                 ORDER BY r.status, o.name, d.name, r.name""").param("s", s).param("place", placeId).query(routeRows).list();
    }

    @Transactional(readOnly = true)
    public RouteView route(UUID id) {
        return jdbc.sql(ROUTE_SELECT + " WHERE r.id = :id").param("id", id).query(routeRows).optional()
                .orElseThrow(() -> NotFoundException.of("Route", id));
    }

    /** Ways to drive through the points (the first is where the truck starts, the last where it goes). */
    public RoutePlanner.Planned plan(List<double[]> points) {
        List<double[]> pts = Geo.line(points, 2, 25, "The route");
        if (pts.size() > 25) {
            throw new BusinessRuleException("TOO_MANY_POINTS", "A route goes through at most 25 points.");
        }
        return planner.plan(pts);
    }

    public RouteView saveRoute(UUID id, RouteInput in) {
        RouteInput r = in == null ? new RouteInput(null, null, null, null, null, null, null, null, null) : in;
        String name = OperationsAccess.requiredText(r.name(), 120, "Name the route, for example Plant to Tema Port via the motorway.");
        if (name.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Name the route.");
        }
        if (r.originId() == null || r.destinationId() == null) {
            throw new BusinessRuleException("PLACES_REQUIRED", "Choose where the route starts and where it goes.");
        }
        if (r.originId().equals(r.destinationId())) {
            throw new BusinessRuleException("SAME_PLACE", "A route goes from one place to another.");
        }
        PlaceView origin = activePlace(r.originId());
        PlaceView destination = activePlace(r.destinationId());
        List<double[]> path = Geo.line(r.path(), 2, Geo.MAX_POINTS, "The route");
        List<double[]> via = r.via() == null ? List.of() : Geo.line(r.via(), 0, 25, "The route's stops");
        ends(path, origin, destination);
        String source = r.source() == null ? "DRAWN" : r.source().strip().toUpperCase(Locale.ROOT);
        if (!Set.of("ROAD", "DRAWN").contains(source)) {
            throw new BusinessRuleException("BAD_SOURCE", "Say whether the route follows the roads or was drawn.");
        }
        double km = Geo.round2(Geo.lengthKm(path));
        if (km <= 0.05) {
            throw new BusinessRuleException("TOO_SHORT", "The route is too short.");
        }
        int minutes = duration(r.durationMin(), km);
        String notes = OperationsAccess.text(r.notes(), 1000, "The notes");
        jdbc.sql("SELECT id FROM fleet.routes WHERE lower(name) = lower(:n) AND status = 'ACTIVE'").param("n", name).query(UUID.class).optional()
                .filter(other -> !other.equals(id)).ifPresent(other -> {
                    throw new BusinessRuleException("DUPLICATE_NAME", "There is already a route called " + name + ".");
                });
        CurrentUser u = access.user();
        if (id == null) {
            UUID newId = Ids.newId();
            jdbc.sql("""
                    INSERT INTO fleet.routes (id, route_no, name, origin_id, destination_id, via, path, source, distance_km, duration_min, notes,
                        created_by, created_name)
                    VALUES (:id, :no, :name, :o, :d, CAST(:via AS jsonb), CAST(:path AS jsonb), :source, :km, :min, :notes, :by, :byName)
                    """).param("id", newId).param("no", numbers.nextPlain("RTE")).param("name", name).param("o", origin.id())
                    .param("d", destination.id()).param("via", json.write(via)).param("path", json.write(path)).param("source", source)
                    .param("km", km).param("min", minutes).param("notes", notes).param("by", u.id()).param("byName", u.label()).update();
            RouteView created = route(newId);
            audit.record("fleet.route_added", "route", newId, null, Map.of("name", name, "from", origin.name(), "to", destination.name(),
                    "km", km, "source", source));
            return created;
        }
        RouteView before = route(id);
        if (!"ACTIVE".equals(before.status())) {
            throw new BusinessRuleException("RETIRED", before.name() + " is retired. Add a new route instead.");
        }
        int n = jdbc.sql("""
                UPDATE fleet.routes SET name = :name, origin_id = :o, destination_id = :d, via = CAST(:via AS jsonb), path = CAST(:path AS jsonb),
                    source = :source, distance_km = :km, duration_min = :min, notes = :notes, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("name", name).param("o", origin.id()).param("d", destination.id()).param("via", json.write(via))
                .param("path", json.write(path)).param("source", source).param("km", km).param("min", minutes).param("notes", notes)
                .param("id", id).param("v", r.version() == null ? before.version() : r.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this route at the same time. Open it again.");
        }
        audit.record("fleet.route_updated", "route", id, Map.of("name", before.name(), "km", before.distanceKm()),
                Map.of("name", name, "km", km, "source", source));
        return route(id);
    }

    /** No longer offered for new trips. Trips that took it keep their own copy of the line. */
    public RouteView retire(UUID id, String reason) {
        RouteView before = route(id);
        if (!"ACTIVE".equals(before.status())) {
            throw new BusinessRuleException("RETIRED", before.name() + " is already retired.");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why the route is no longer used (road closed, too slow, ...).");
        jdbc.sql("UPDATE fleet.routes SET status = 'RETIRED', version = version + 1, updated_at = now() WHERE id = :id").param("id", id).update();
        audit.record("fleet.route_retired", "route", id, Map.of("status", "ACTIVE"), Map.of("status", "RETIRED", "reason", why));
        return route(id);
    }

    /* ================================================================ rules */

    private PlaceView activePlace(UUID id) {
        PlaceView p = jdbc.sql(PLACE_SELECT + " WHERE p.id = :id").param("id", id).query(PlaceView.class).optional()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_PLACE", "That place is not on the map."));
        if (!p.active()) {
            throw new BusinessRuleException("PLACE_INACTIVE", p.name() + " is no longer used.");
        }
        return p;
    }

    /** The line must start at the first place and end at the second, give or take the last stretch of road. */
    static void ends(List<double[]> path, PlaceView origin, PlaceView destination) {
        double start = Geo.metres(path.getFirst()[0], path.getFirst()[1], origin.lat(), origin.lng());
        double end = Geo.metres(path.getLast()[0], path.getLast()[1], destination.lat(), destination.lng());
        if (start > ENDS_WITHIN_M) {
            throw new BusinessRuleException("WRONG_START", "The route starts " + km(start) + " from " + origin.name() + ". Start it at the place.");
        }
        if (end > ENDS_WITHIN_M) {
            throw new BusinessRuleException("WRONG_END", "The route ends " + km(end) + " from " + destination.name() + ". End it at the place.");
        }
    }

    /** The time from the router, if it is believable for the distance; otherwise the distance at 40 km/h. */
    static int duration(Integer given, double km) {
        int fallback = Math.max(1, (int) Math.ceil(km / RoutePlanner.DRAWN_KMH * 60));
        if (given == null || given <= 0) {
            return fallback;
        }
        double kmh = km / (given / 60.0);
        return kmh < 3 || kmh > 110 ? fallback : given;
    }

    private static String km(double metres) {
        return String.format(Locale.ROOT, "%.1f km", metres / 1000);
    }

    List<double[]> points(String text) {
        return text == null ? List.of() : json.read(text, POINTS);
    }

    private RouteView mapRoute(ResultSet rs, int row) throws SQLException {
        return new RouteView(rs.getObject("id", UUID.class), rs.getString("route_no"), rs.getString("name"), rs.getObject("origin_id", UUID.class),
                rs.getString("origin_name"), rs.getObject("destination_id", UUID.class), rs.getString("destination_name"),
                points(rs.getString("via")), points(rs.getString("path")), rs.getString("source"), rs.getDouble("distance_km"),
                rs.getInt("duration_min"), rs.getString("notes"), rs.getString("status"), rs.getString("created_name"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getInt("version"), rs.getLong("trips"));
    }

    /* ================================================================ shapes */

    public record PlaceView(UUID id, String name, String kind, double lat, double lng, String address, boolean active, int version, long routes) {
    }

    public record PlaceInput(String name, String kind, Double lat, Double lng, String address, Boolean active, Integer version) {
    }

    public record RouteView(UUID id, String routeNo, String name, UUID originId, String originName, UUID destinationId, String destinationName,
                            List<double[]> via, List<double[]> path, String source, double distanceKm, int durationMin, String notes,
                            String status, String createdName, OffsetDateTime createdAt, int version, long trips) {
    }

    public record RouteInput(String name, UUID originId, UUID destinationId, List<double[]> via, List<double[]> path, String source,
                             Integer durationMin, String notes, Integer version) {
    }
}
