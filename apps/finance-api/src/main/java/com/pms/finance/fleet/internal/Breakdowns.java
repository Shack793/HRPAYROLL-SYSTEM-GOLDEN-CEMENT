package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.ReliefInput;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company trucks that break down. Reporting a breakdown takes the truck out of service at once: it can't be booked or
 * leave, its bookings move to other trucks, and a trip it was on is taken over by a relief truck. The truck goes back
 * into service (or to maintenance, or retires) when the breakdown is resolved, which also goes into its service log.
 */
@Service
@Transactional
public class Breakdowns {

    static final Set<String> SERVICE_KINDS = Set.of("SERVICE", "REPAIR", "TYRES", "INSPECTION", "OTHER");
    static final Set<String> INCIDENT_KINDS = Set.of("BREAKDOWN", "ACCIDENT", "TYRE", "OTHER");
    private static final int MOST_PHOTOS = 3;
    private static final int MOST_PHOTO_BYTES = 3_145_728;
    private static final Set<String> BACK_TO = Set.of("AVAILABLE", "MAINTENANCE", "RETIRED");
    private static final BigDecimal MOST_COST = new BigDecimal("100000000");
    private static final int MOST_KM = 5_000_000;

    private static final String SELECT = """
            SELECT b.id, b.breakdown_no, b.status, b.vehicle_id, v.reg_no AS vehicle_reg, v.fleet_no, v.kind AS vehicle_kind,
                   b.appointment_id, t.appt_no AS trip_no, t.purpose AS trip_purpose, t.status AS trip_status, t.order_no AS trip_order_no,
                   t.customer_name AS trip_customer, t.destination AS trip_destination, t.trip_ref,
                   b.relief_appointment_id, r.appt_no AS relief_no, r.status AS relief_status, rv.reg_no AS relief_reg,
                   b.occurred_at, b.location, b.description, b.odometer_km, b.resolution, b.repair_cost, b.returned_status,
                   b.resolved_at, b.resolved_name, b.reported_name, b.created_at, b.version, b.kind,
                   (SELECT count(*) FROM fleet.incident_photos ph WHERE ph.breakdown_id = b.id) AS photos,
                   (SELECT count(*) FROM fleet.appointments x WHERE x.vehicle_id = b.vehicle_id AND x.status IN ('SCHEDULED','BETWEEN_TRIPS')) AS bookings
            FROM fleet.breakdowns b
            JOIN fleet.vehicles v ON v.id = b.vehicle_id
            LEFT JOIN fleet.appointments t ON t.id = b.appointment_id
            LEFT JOIN fleet.appointments r ON r.id = b.relief_appointment_id
            LEFT JOIN fleet.vehicles rv ON rv.id = r.vehicle_id
            """;

    private static final String SERVICE_SELECT = """
            SELECT s.id, s.vehicle_id, s.kind, s.done_on, s.odometer_km, s.workshop, s.cost, s.description, s.next_due_on,
                   s.breakdown_id, b.breakdown_no, s.recorded_name, s.created_at
            FROM fleet.service_records s LEFT JOIN fleet.breakdowns b ON b.id = s.breakdown_id
            """;

    private final JdbcClient jdbc;
    private final Appointments appointments;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final TripLog log;

    public Breakdowns(JdbcClient jdbc, Appointments appointments, NumberSeries numbers, AuditService audit, FinanceClock clock,
                      OperationsAccess access, TripLog log) {
        this.jdbc = jdbc;
        this.appointments = appointments;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.log = log;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<BreakdownView> list(String status) {
        return list(status, null, null, 200);
    }

    @Transactional(readOnly = true)
    public List<BreakdownView> list(String status, LocalDate from, LocalDate to, int limit) {
        if (from != null && to != null && (from.isAfter(to) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366)) {
            throw new BusinessRuleException("BAD_RANGE", "Choose a date range of up to a year, the start before the end.");
        }
        String s = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status.strip()) ? null : status.strip().toUpperCase(Locale.ROOT);
        return jdbc.sql(SELECT + """
                 WHERE (CAST(:status AS text) IS NULL OR b.status = :status)
                   AND (CAST(:from AS date) IS NULL OR (b.occurred_at AT TIME ZONE :zone)::date >= :from)
                   AND (CAST(:to AS date) IS NULL OR (b.occurred_at AT TIME ZONE :zone)::date <= :to)
                 ORDER BY b.status = 'RESOLVED', b.occurred_at DESC LIMIT :limit""")
                .param("status", s).param("from", from).param("to", to).param("zone", clock.zone().getId()).param("limit", limit)
                .query(BreakdownView.class).list();
    }

    @Transactional(readOnly = true)
    public com.pms.finance.platform.Excel.Download excel(String status, LocalDate from, LocalDate to) {
        LocalDate end = to == null ? clock.today() : to;
        LocalDate start = from == null ? end.minusDays(89) : from;
        List<List<Object>> rows = new java.util.ArrayList<>();
        for (BreakdownView b : list(status, start, end, 100_000)) {
            rows.add(java.util.Arrays.asList(b.breakdownNo(), kindLabel(b.kind()), b.occurredAt(), b.vehicleReg(), b.location(), b.description(), b.reportedName(),
                    b.tripNo(), b.reliefNo(), "OPEN".equals(b.status()) ? "Open" : "Resolved", b.resolution(), b.repairCost(), b.resolvedAt(), b.photos()));
        }
        return com.pms.finance.platform.Excel.download("truck-incidents-" + start + "-to-" + end, "Truck incidents, " + start + " to " + end,
                List.of("Number", "Kind", "When", "Truck", "Where", "What happened", "Reported by", "Trip", "Relief trip", "Status", "How it was dealt with",
                        "Repair cost (GHS)", "Resolved", "Photos"), rows);
    }

    @Transactional(readOnly = true)
    public Optional<Appointments.Photo> photo(UUID id, int seq) {
        return jdbc.sql("SELECT content_type, bytes FROM fleet.incident_photos WHERE breakdown_id = :id AND seq = :seq").param("id", id).param("seq", seq)
                .query((rs, n) -> new Appointments.Photo("incident-" + seq + Appointments.photoExtension(rs.getString("content_type")),
                        rs.getString("content_type"), rs.getBytes("bytes"))).optional();
    }

    static String kindLabel(String kind) {
        return switch (kind == null ? "BREAKDOWN" : kind) {
            case "ACCIDENT" -> "Accident";
            case "TYRE" -> "Tyre";
            case "OTHER" -> "Other incident";
            default -> "Breakdown";
        };
    }

    @Transactional(readOnly = true)
    public BreakdownView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE b.id = :id").param("id", id).query(BreakdownView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Breakdown", id));
    }

    /** The breakdown with the bookings its truck still has, which need another truck. */
    @Transactional(readOnly = true)
    public BreakdownDetail detail(UUID id) {
        BreakdownView b = get(id);
        List<AppointmentView> bookings = jdbc.sql(Appointments.SELECT
                        + " WHERE a.vehicle_id = :v AND a.status IN ('SCHEDULED','BETWEEN_TRIPS') ORDER BY a.depart_at")
                .param("v", b.vehicleId()).query(AppointmentView.class).list();
        return new BreakdownDetail(b, bookings);
    }

    /** A truck's breakdowns and service log, newest first. */
    @Transactional(readOnly = true)
    public Map<String, Object> history(UUID vehicleId) {
        requireTruck(vehicleId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("breakdowns", jdbc.sql(SELECT + " WHERE b.vehicle_id = :v ORDER BY b.occurred_at DESC LIMIT 100")
                .param("v", vehicleId).query(BreakdownView.class).list());
        out.put("services", jdbc.sql(SERVICE_SELECT + " WHERE s.vehicle_id = :v ORDER BY s.done_on DESC, s.created_at DESC LIMIT 200")
                .param("v", vehicleId).query(ServiceView.class).list());
        return out;
    }

    /* ================================================================ a breakdown */

    /** The truck broke down: it stops taking bookings and can't leave. A trip it was out on is linked for relief. */
    public BreakdownDetail report(UUID vehicleId, ReportInput in) {
        Map<String, Object> v = jdbc.sql("SELECT reg_no, status FROM fleet.vehicles WHERE id = :id FOR UPDATE").param("id", vehicleId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Truck", vehicleId));
        String reg = (String) v.get("reg_no");
        String before = (String) v.get("status");
        if ("RETIRED".equals(before)) {
            throw new BusinessRuleException("RETIRED", reg + " is retired.");
        }
        jdbc.sql("SELECT breakdown_no FROM fleet.breakdowns WHERE vehicle_id = :v AND status = 'OPEN'").param("v", vehicleId)
                .query(String.class).optional().ifPresent(no -> {
                    throw new BusinessRuleException("ALREADY_REPORTED", reg + " is already reported broken down on " + no + ".");
                });
        ReportInput r = in == null ? new ReportInput(null, null, null, null, null, null) : in;
        String kind = r.kind() == null || r.kind().isBlank() ? "BREAKDOWN" : r.kind().strip().toUpperCase(Locale.ROOT);
        if (!INCIDENT_KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose breakdown, accident, tyre or other.");
        }
        List<String> sent = r.photos() == null ? List.of() : r.photos().stream().filter(p -> p != null && !p.isBlank()).toList();
        if (sent.size() > MOST_PHOTOS) {
            throw new BusinessRuleException("TOO_MANY_PHOTOS", "Send up to " + MOST_PHOTOS + " photos.");
        }
        List<Appointments.Photo> photos = sent.stream().map(p -> Appointments.photo(p, MOST_PHOTO_BYTES)).toList();
        String place = OperationsAccess.requiredText(r.location(), 200, "Say where it happened.");
        String what = OperationsAccess.requiredText(r.description(), 1000, "Say what went wrong.");
        if (what.length() < 3) {
            throw new BusinessRuleException("DESCRIPTION_REQUIRED", "Say what went wrong.");
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime at = r.occurredAt() != null ? r.occurredAt() : now;
        if (at.isAfter(now.plusMinutes(5))) {
            throw new BusinessRuleException("IN_THE_FUTURE", "The breakdown can't be in the future.");
        }
        if (at.isBefore(now.minus(Duration.ofDays(7)))) {
            throw new BusinessRuleException("TOO_OLD", "Report a breakdown within 7 days.");
        }
        Integer km = r.odometerKm();
        if (km != null && (km < 0 || km > MOST_KM)) {
            throw new BusinessRuleException("BAD_ODOMETER", "Enter the odometer reading in kilometres.");
        }
        if ((r.lat() == null) != (r.lng() == null) || (r.lat() != null && !Geo.valid(r.lat(), r.lng()))) {
            throw new BusinessRuleException("BAD_POINT", "The location isn't on the map.");
        }
        UUID trip = jdbc.sql("SELECT id FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED') LIMIT 1")
                .param("v", vehicleId).query(UUID.class).optional().orElse(null);
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        boolean broke = "BREAKDOWN".equals(kind);
        String no = numbers.next(broke ? "BRK" : "INC", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO fleet.breakdowns (id, breakdown_no, vehicle_id, appointment_id, occurred_at, location, description, odometer_km,
                    reported_by, reported_name, kind)
                VALUES (:id, :no, :v, :trip, :at, :place, :what, :km, :by, :byName, :kind)
                """).param("id", id).param("no", no).param("v", vehicleId).param("trip", trip)
                .param("at", at).param("place", place).param("what", what).param("km", km).param("by", u.id()).param("byName", u.label())
                .param("kind", kind).update();
        for (int i = 0; i < photos.size(); i++) {
            jdbc.sql("INSERT INTO fleet.incident_photos (id, breakdown_id, seq, content_type, bytes) VALUES (:pid, :b, :seq, :type, :bytes)")
                    .param("pid", Ids.newId()).param("b", id).param("seq", i + 1).param("type", photos.get(i).contentType())
                    .param("bytes", photos.get(i).bytes()).update();
        }
        String status = broke ? "BROKEN_DOWN" : "ON_HOLD";
        String hold = broke ? null : (kindLabel(kind) + " " + no + ": " + what);
        jdbc.sql("""
                UPDATE fleet.vehicles SET status = :st, hold_reason = :hold, held_at = CASE WHEN :st = 'ON_HOLD' THEN now() END,
                    held_by = CASE WHEN :st = 'ON_HOLD' THEN :by END, held_name = CASE WHEN :st = 'ON_HOLD' THEN :name END,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("st", status).param("hold", hold == null ? null : hold.length() > 300 ? hold.substring(0, 297) + "..." : hold)
                .param("by", u.id()).param("name", u.label()).param("id", vehicleId).update();
        BreakdownDetail detail = detail(id);
        if (trip != null) {
            log.add(trip, "BREAKDOWN", at, r.lat(), r.lng(), (broke ? reg + " broke down at " : kindLabel(kind) + " with " + reg + " at ") + place + ": " + what
                    + " (" + no + (photos.isEmpty() ? "" : ", " + photos.size() + (photos.size() == 1 ? " photo" : " photos")) + ")");
        }
        audit.record(broke ? "fleet.breakdown_reported" : "fleet.incident_reported", "vehicle", vehicleId, Map.of("status", before),
                Map.of("status", status, "breakdown", no, "kind", kind, "location", place, "photos", photos.size()));
        return detail;
    }

    /** A relief truck takes over the trip the broken-down truck was out on. */
    public BreakdownDetail relieve(UUID id, ReliefInput in) {
        BreakdownView b = lock(id);
        open(b);
        if (b.appointmentId() == null) {
            throw new BusinessRuleException("NO_TRIP", b.vehicleReg() + " wasn't out on a trip when it broke down: replace it on its bookings instead.");
        }
        if (b.reliefAppointmentId() != null) {
            throw new BusinessRuleException("ALREADY_RELIEVED", b.tripNo() + " is already taken over by " + b.reliefNo() + ".");
        }
        AppointmentView relief = appointments.relieve(b.appointmentId(), in, b.breakdownNo(), b.location());
        jdbc.sql("UPDATE fleet.breakdowns SET relief_appointment_id = :r, version = version + 1, updated_at = now() WHERE id = :id")
                .param("r", relief.id()).param("id", id).update();
        return detail(id);
    }

    /** The truck is repaired (or written off): the breakdown closes and the truck goes back to service, maintenance or retirement. */
    public BreakdownDetail resolve(UUID id, ResolveInput in) {
        BreakdownView b = lock(id);
        open(b);
        ResolveInput r = in == null ? new ResolveInput(null, null, null, null, null, null) : in;
        String resolution = OperationsAccess.requiredText(r.resolution(), 1000, "Say how the breakdown was dealt with.");
        if (resolution.length() < 3) {
            throw new BusinessRuleException("RESOLUTION_REQUIRED", "Say how the breakdown was dealt with.");
        }
        String back = r.returnTo() == null || r.returnTo().isBlank() ? "AVAILABLE" : r.returnTo().strip().toUpperCase(Locale.ROOT);
        if (!BACK_TO.contains(back)) {
            throw new BusinessRuleException("BAD_STATUS", "Choose back in service, in maintenance or retired.");
        }
        BigDecimal cost = cost(r.repairCost());
        String workshop = OperationsAccess.text(r.workshop(), 120, "The workshop");
        Integer km = r.odometerKm() != null ? r.odometerKm() : b.odometerKm();
        if (km != null && (km < 0 || km > MOST_KM)) {
            throw new BusinessRuleException("BAD_ODOMETER", "Enter the odometer reading in kilometres.");
        }
        LocalDate today = clock.today();
        if (r.nextServiceDue() != null && !r.nextServiceDue().isAfter(today)) {
            throw new BusinessRuleException("BAD_DUE_DATE", "The next service is due after today.");
        }
        if (!"AVAILABLE".equals(back)) {
            jdbc.sql("SELECT appt_no FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED') LIMIT 1")
                    .param("v", b.vehicleId()).query(String.class).optional().ifPresent(no -> {
                        throw new BusinessRuleException("ON_TRIP", b.vehicleReg() + " is still out on " + no
                                + ": send a relief truck first, or put it back in service.");
                    });
            if (b.bookings() > 0) {
                throw new BusinessRuleException("HAS_BOOKINGS", b.vehicleReg() + " has " + b.bookings() + " booking" + (b.bookings() > 1 ? "s" : "")
                        + ": replace the truck on them first.");
            }
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE fleet.breakdowns SET status = 'RESOLVED', resolution = :res, repair_cost = :cost, returned_status = :back,
                    odometer_km = coalesce(odometer_km, :km), resolved_at = now(), resolved_by = :by, resolved_name = :byName,
                    version = version + 1, updated_at = now()
                WHERE id = :id
                """).param("res", resolution).param("cost", cost).param("back", back).param("km", km).param("by", u.id())
                .param("byName", u.label()).param("id", id).update();
        jdbc.sql("""
                UPDATE fleet.vehicles SET status = :back, hold_reason = NULL, held_at = NULL, held_by = NULL, held_name = NULL, version = version + 1,
                    updated_at = now() WHERE id = :id AND status IN ('BROKEN_DOWN','ON_HOLD')
                """).param("back", back).param("id", b.vehicleId()).update();
        insertService(b.vehicleId(), "REPAIR", today, km, workshop, cost, b.breakdownNo() + ": " + resolution, r.nextServiceDue(), id, u);
        audit.record("fleet.breakdown_resolved", "vehicle", b.vehicleId(), Map.of("status", "BROKEN_DOWN", "breakdown", b.breakdownNo()),
                Map.of("status", back, "resolution", resolution));
        return detail(id);
    }

    /* ================================================================ service log */

    public ServiceView addService(UUID vehicleId, ServiceInput in) {
        String reg = requireTruck(vehicleId);
        ServiceInput s = in == null ? new ServiceInput(null, null, null, null, null, null, null) : in;
        String kind = s.kind() == null ? "" : s.kind().strip().toUpperCase(Locale.ROOT);
        if (!SERVICE_KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose service, repair, tyres, inspection or other.");
        }
        LocalDate today = clock.today();
        LocalDate done = s.doneOn() != null ? s.doneOn() : today;
        if (done.isAfter(today)) {
            throw new BusinessRuleException("IN_THE_FUTURE", "Record work that has been done.");
        }
        String what = OperationsAccess.requiredText(s.description(), 1000, "Say what was done.");
        if (what.length() < 3) {
            throw new BusinessRuleException("DESCRIPTION_REQUIRED", "Say what was done.");
        }
        Integer km = s.odometerKm();
        if (km != null && (km < 0 || km > MOST_KM)) {
            throw new BusinessRuleException("BAD_ODOMETER", "Enter the odometer reading in kilometres.");
        }
        if (s.nextDueOn() != null && !s.nextDueOn().isAfter(done)) {
            throw new BusinessRuleException("BAD_DUE_DATE", "The next service is due after this one.");
        }
        UUID id = insertService(vehicleId, kind, done, km, OperationsAccess.text(s.workshop(), 120, "The workshop"), cost(s.cost()), what,
                s.nextDueOn(), null, access.user());
        ServiceView created = jdbc.sql(SERVICE_SELECT + " WHERE s.id = :id").param("id", id).query(ServiceView.class).single();
        audit.record("fleet.service_recorded", "vehicle", vehicleId, null, Map.of("truck", reg, "kind", kind, "doneOn", done.toString()));
        return created;
    }

    private UUID insertService(UUID vehicleId, String kind, LocalDate done, Integer km, String workshop, BigDecimal cost, String description,
                               LocalDate nextDue, UUID breakdownId, CurrentUser u) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.service_records (id, vehicle_id, kind, done_on, odometer_km, workshop, cost, description, next_due_on,
                    breakdown_id, recorded_by, recorded_name)
                VALUES (:id, :v, :kind, :done, :km, :workshop, :cost, :what, :due, :breakdown, :by, :byName)
                """).param("id", id).param("v", vehicleId).param("kind", kind).param("done", done).param("km", km).param("workshop", workshop)
                .param("cost", cost).param("what", description.length() > 1000 ? description.substring(0, 1000) : description)
                .param("due", nextDue).param("breakdown", breakdownId).param("by", u.id()).param("byName", u.label()).update();
        return id;
    }

    /* ================================================================ rules */

    private BreakdownView lock(UUID id) {
        jdbc.sql("SELECT id FROM fleet.breakdowns WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Breakdown", id));
        return get(id);
    }

    private static void open(BreakdownView b) {
        if (!"OPEN".equals(b.status())) {
            throw new BusinessRuleException("NOT_OPEN", b.breakdownNo() + " is already resolved.");
        }
    }

    private String requireTruck(UUID vehicleId) {
        return jdbc.sql("SELECT reg_no FROM fleet.vehicles WHERE id = :id").param("id", vehicleId).query(String.class).optional()
                .orElseThrow(() -> NotFoundException.of("Truck", vehicleId));
    }

    private static BigDecimal cost(BigDecimal cost) {
        if (cost != null && (cost.signum() < 0 || cost.compareTo(MOST_COST) >= 0 || cost.scale() > 2)) {
            throw new BusinessRuleException("BAD_COST", "Enter the cost in cedis, with at most 2 decimals.");
        }
        return cost;
    }

    /* ================================================================ shapes */

    /** {@code lat}/{@code lng}: where the driver's phone was, when the driver reports it. */
    public record ReportInput(OffsetDateTime occurredAt, String location, String description, Integer odometerKm, Double lat, Double lng,
                              String kind, List<String> photos) {

        public ReportInput(OffsetDateTime occurredAt, String location, String description, Integer odometerKm, Double lat, Double lng) {
            this(occurredAt, location, description, odometerKm, lat, lng, null, null);
        }

        public ReportInput(OffsetDateTime occurredAt, String location, String description, Integer odometerKm) {
            this(occurredAt, location, description, odometerKm, null, null, null, null);
        }
    }

    public record ResolveInput(String resolution, String returnTo, BigDecimal repairCost, String workshop, Integer odometerKm,
                               LocalDate nextServiceDue) {
    }

    public record ServiceInput(String kind, LocalDate doneOn, String description, String workshop, BigDecimal cost, Integer odometerKm,
                               LocalDate nextDueOn) {
    }

    public record BreakdownView(UUID id, String breakdownNo, String status, UUID vehicleId, String vehicleReg, String fleetNo, String vehicleKind,
                                UUID appointmentId, String tripNo, String tripPurpose, String tripStatus, String tripOrderNo, String tripCustomer,
                                String tripDestination, String tripRef, UUID reliefAppointmentId, String reliefNo, String reliefStatus,
                                String reliefReg, OffsetDateTime occurredAt, String location, String description, Integer odometerKm,
                                String resolution, BigDecimal repairCost, String returnedStatus, OffsetDateTime resolvedAt, String resolvedName,
                                String reportedName, OffsetDateTime createdAt, int version, String kind, long photos, long bookings) {
    }

    public record BreakdownDetail(BreakdownView breakdown, List<AppointmentView> bookings) {
    }

    public record ServiceView(UUID id, UUID vehicleId, String kind, LocalDate doneOn, Integer odometerKm, String workshop, BigDecimal cost,
                              String description, LocalDate nextDueOn, UUID breakdownId, String breakdownNo, String recordedName,
                              OffsetDateTime createdAt) {
    }
}
