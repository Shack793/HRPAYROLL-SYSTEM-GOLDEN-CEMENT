package com.pms.finance.fleet.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fuel for company trucks: asked for (by the driver from their phone, or by the appointments office), approved by someone
 * else, then issued at the pump with the litres and the cost. One request per truck is open at a time. The odometer never
 * goes back, and each fill shows the kilometres per litre since the one before.
 */
@Service
@Transactional
public class FuelRequests {

    private static final BigDecimal MOST_LITRES = new BigDecimal("2000");
    private static final BigDecimal MOST_PRICE = new BigDecimal("1000");
    private static final BigDecimal MOST_AMOUNT = new BigDecimal("10000000");
    private static final int MOST_KM = 5_000_000;
    private static final Set<String> OPEN = Set.of("PENDING", "APPROVED");

    static final String SELECT = """
            SELECT f.id, f.request_no, f.vehicle_id, v.reg_no AS vehicle_reg, v.fleet_no, v.tank_litres, f.driver_id, d.name AS driver_name,
                   f.appointment_id, a.appt_no, f.fuel_type, f.litres, f.odometer_km, f.reason, f.station, f.status, f.requested_by,
                   f.requested_name, f.requested_at, f.approved_litres, f.decided_name, f.decided_at, f.decision_note, f.issued_litres,
                   f.price_per_litre, f.amount, f.receipt_no, f.issued_odometer_km, f.issued_name, f.issued_at, f.issue_note,
                   f.cancelled_at, f.cancel_reason, f.version,
                   EXISTS (SELECT 1 FROM fleet.fuel_photos ph WHERE ph.request_id = f.id) AS odometer_photo
            FROM fleet.fuel_requests f
            JOIN fleet.vehicles v ON v.id = f.vehicle_id
            LEFT JOIN fleet.drivers d ON d.id = f.driver_id
            LEFT JOIN fleet.appointments a ON a.id = f.appointment_id
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FleetAccess access;
    private final TripLog log;
    private final FinanceClock clock;

    FuelRequests(JdbcClient jdbc, NumberSeries numbers, AuditService audit, FleetAccess access, TripLog log, FinanceClock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.log = log;
        this.clock = clock;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<FuelView> list(String status, UUID vehicleId, UUID driverId, LocalDate from, LocalDate to) {
        String s = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.strip().toUpperCase(Locale.ROOT);
        LocalDate f = from != null ? from : clock.today().minusDays(90);
        LocalDate t = to != null ? to : clock.today();
        return jdbc.sql(SELECT + """
                 WHERE (CAST(:s AS text) IS NULL OR f.status = :s OR (:s = 'OPEN' AND f.status IN ('PENDING','APPROVED')))
                   AND (CAST(:v AS uuid) IS NULL OR f.vehicle_id = :v)
                   AND (CAST(:d AS uuid) IS NULL OR f.driver_id = :d)
                   AND (f.status IN ('PENDING','APPROVED') OR (f.requested_at >= :from AND f.requested_at < :to))
                 ORDER BY f.status NOT IN ('PENDING','APPROVED'), f.requested_at DESC LIMIT 500""")
                .param("s", s).param("v", vehicleId).param("d", driverId)
                .param("from", f.atStartOfDay(clock.zone()).toOffsetDateTime()).param("to", t.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query(FuelView.class).list();
    }

    @Transactional(readOnly = true)
    public FuelView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE f.id = :id").param("id", id).query(FuelView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Fuel request", id));
    }

    @Transactional(readOnly = true)
    public long waitingCount() {
        return jdbc.sql("SELECT count(*) FROM fleet.fuel_requests WHERE status = 'PENDING'").query(Long.class).single();
    }

    /** A truck's fills, newest first, each with the kilometres since the fill before and what that makes per litre. */
    @Transactional(readOnly = true)
    public List<Fill> fills(UUID vehicleId) {
        jdbc.sql("SELECT id FROM fleet.vehicles WHERE id = :id").param("id", vehicleId).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Truck", vehicleId));
        List<Fill> filled = jdbc.sql("""
                SELECT f.id, f.request_no, f.issued_at, f.issued_litres, f.amount, f.price_per_litre, f.station, f.receipt_no,
                       coalesce(f.issued_odometer_km, f.odometer_km) AS odometer_km, d.name AS driver_name, f.issued_name
                FROM fleet.fuel_requests f LEFT JOIN fleet.drivers d ON d.id = f.driver_id
                WHERE f.vehicle_id = :v AND f.status = 'ISSUED' ORDER BY f.issued_at
                """).param("v", vehicleId).query((rs, n) -> new Fill(rs.getObject("id", UUID.class), rs.getString("request_no"),
                rs.getObject("issued_at", OffsetDateTime.class), rs.getBigDecimal("issued_litres"), rs.getBigDecimal("amount"),
                rs.getBigDecimal("price_per_litre"), rs.getString("station"), rs.getString("receipt_no"),
                rs.getObject("odometer_km") == null ? null : rs.getInt("odometer_km"), null, null, rs.getString("driver_name"),
                rs.getString("issued_name"))).list();
        List<Fill> out = new ArrayList<>();
        Integer previous = null;
        for (Fill f : filled) {
            Integer km = f.odometerKm();
            Integer since = km != null && previous != null && km >= previous ? km - previous : null;
            BigDecimal perLitre = since != null && f.litres().signum() > 0
                    ? BigDecimal.valueOf(since).divide(f.litres(), 2, RoundingMode.HALF_UP) : null;
            out.add(new Fill(f.id(), f.requestNo(), f.issuedAt(), f.litres(), f.amount(), f.pricePerLitre(), f.station(), f.receiptNo(), km,
                    since, perLitre, f.driverName(), f.issuedName()));
            if (km != null) {
                previous = km;
            }
        }
        List<BigDecimal> rates = out.stream().map(Fill::kmPerLitre).filter(java.util.Objects::nonNull).sorted().toList();
        BigDecimal median = rates.isEmpty() ? null : rates.get(rates.size() / 2);
        List<Fill> marked = new ArrayList<>();
        for (Fill f : out) {
            // Well under the truck's usual consumption is worth a look (a leak, a long idle, or fuel that went elsewhere).
            boolean low = median != null && f.kmPerLitre() != null && rates.size() >= 3
                    && f.kmPerLitre().compareTo(median.multiply(new BigDecimal("0.6"))) < 0;
            marked.add(f.withLow(low));
        }
        java.util.Collections.reverse(marked);
        return marked;
    }

    /** Litres and cedis this month and last, and what is waiting. */
    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        LocalDate first = clock.today().withDayOfMonth(1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", waitingCount());
        out.put("approved", jdbc.sql("SELECT count(*) FROM fleet.fuel_requests WHERE status = 'APPROVED'").query(Long.class).single());
        Map<String, Object> month = jdbc.sql("""
                SELECT coalesce(sum(issued_litres) FILTER (WHERE issued_at >= :m), 0) AS litres,
                       coalesce(sum(amount) FILTER (WHERE issued_at >= :m), 0) AS amount,
                       coalesce(sum(issued_litres) FILTER (WHERE issued_at >= :p AND issued_at < :m), 0) AS last_litres,
                       coalesce(sum(amount) FILTER (WHERE issued_at >= :p AND issued_at < :m), 0) AS last_amount
                FROM fleet.fuel_requests WHERE status = 'ISSUED' AND issued_at >= :p
                """).param("m", first.atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("p", first.minusMonths(1).atStartOfDay(clock.zone()).toOffsetDateTime()).query().singleRow();
        out.putAll(month);
        out.put("byTruck", jdbc.sql("""
                SELECT v.id, v.reg_no, v.fleet_no, sum(f.issued_litres) AS litres, coalesce(sum(f.amount), 0) AS amount, count(*) AS fills
                FROM fleet.fuel_requests f JOIN fleet.vehicles v ON v.id = f.vehicle_id
                WHERE f.status = 'ISSUED' AND f.issued_at >= :m GROUP BY v.id ORDER BY sum(f.issued_litres) DESC
                """).param("m", first.atStartOfDay(clock.zone()).toOffsetDateTime()).query().listOfRows());
        return out;
    }

    /* ================================================================ the steps */

    /**
     * Fuel asked for a truck. {@code driverId} is the driver asking from their phone (or, from the office, the driver of the
     * trip named); the truck's last odometer reading is the floor. A driver sends a photo of the odometer with it, so the
     * reading can be checked; from the office the photo is optional.
     */
    public FuelView request(RequestInput in, UUID driverId) {
        RequestInput r = in == null ? new RequestInput(null, null, null, null, null, null) : in;
        Appointments.Photo photo = Appointments.photo(r.odometerPhoto());
        if (photo == null && driverId != null) {
            throw new BusinessRuleException("PHOTO_REQUIRED", "Take a photo of the odometer, showing the reading, and send it with the request.");
        }
        if (r.vehicleId() == null) {
            throw new BusinessRuleException("TRUCK_REQUIRED", "Choose the truck.");
        }
        Map<String, Object> v = jdbc.sql("""
                SELECT reg_no, status, fuel_type, tank_litres, odometer_km, odometer_at FROM fleet.vehicles WHERE id = :id FOR UPDATE
                """).param("id", r.vehicleId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRUCK", "That truck is not in the fleet register."));
        String reg = (String) v.get("reg_no");
        if ("RETIRED".equals(v.get("status"))) {
            throw new BusinessRuleException("RETIRED", reg + " is retired.");
        }
        BigDecimal tank = (BigDecimal) v.get("tank_litres");
        BigDecimal litres = litres(r.litres(), tank, reg, "Enter the litres needed");
        Integer km = r.odometerKm();
        if (km == null || km < 0 || km > MOST_KM) {
            throw new BusinessRuleException("ODOMETER_REQUIRED", "Enter the odometer reading in kilometres.");
        }
        Integer last = v.get("odometer_km") == null ? null : ((Number) v.get("odometer_km")).intValue();
        if (last != null && km < last) {
            throw new BusinessRuleException("ODOMETER_BACKWARDS", reg + "'s odometer read " + String.format(Locale.ROOT, "%,d", last)
                    + " km before. Enter today's reading.");
        }
        String reason = OperationsAccess.requiredText(r.reason(), 500, "Say what the fuel is for (the trip, the week's runs, ...).");
        if (reason.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Say what the fuel is for.");
        }
        String station = OperationsAccess.text(r.station(), 120, "The fuel station");
        UUID trip = r.appointmentId();
        UUID driver = driverId;
        if (trip != null) {
            Map<String, Object> a = jdbc.sql("SELECT appt_no, vehicle_id, driver_id, status FROM fleet.appointments WHERE id = :id").param("id", trip)
                    .query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRIP", "That trip doesn't exist."));
            if (!r.vehicleId().equals(a.get("vehicle_id"))) {
                throw new BusinessRuleException("WRONG_TRUCK", a.get("appt_no") + " is for another truck.");
            }
            if (Set.of("COMPLETED", "CANCELLED", "REPLACED").contains(a.get("status"))) {
                throw new BusinessRuleException("TRIP_OVER", a.get("appt_no") + " is " + Appointments.label((String) a.get("status")) + ".");
            }
            if (driver == null) {
                driver = (UUID) a.get("driver_id");
            }
        }
        jdbc.sql("SELECT request_no, status FROM fleet.fuel_requests WHERE vehicle_id = :v AND status IN ('PENDING','APPROVED')")
                .param("v", r.vehicleId()).query().listOfRows().stream().findFirst().ifPresent(o -> {
                    throw new BusinessRuleException("ALREADY_OPEN", reg + " already has " + o.get("request_no") + " "
                            + ("PENDING".equals(o.get("status")) ? "waiting for approval" : "approved and waiting at the pump") + ".");
                });
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.fuel_requests (id, request_no, vehicle_id, driver_id, appointment_id, fuel_type, litres, odometer_km, reason,
                    station, requested_by, requested_name)
                VALUES (:id, :no, :v, :d, :a, :fuel, :litres, :km, :reason, :station, :by, :byName)
                """).param("id", id).param("no", numbers.next("FUEL", clock.today().getYear())).param("v", r.vehicleId()).param("d", driver)
                .param("a", trip).param("fuel", v.get("fuel_type")).param("litres", litres).param("km", km).param("reason", reason)
                .param("station", station).param("by", u.id()).param("byName", u.label()).update();
        odometer(r.vehicleId(), km);
        if (photo != null) {
            jdbc.sql("INSERT INTO fleet.fuel_photos (request_id, content_type, bytes) VALUES (:r, :t, :b)").param("r", id)
                    .param("t", photo.contentType()).param("b", photo.bytes()).update();
        }
        FuelView created = get(id);
        if (trip != null) {
            log.add(trip, "FUEL", clock.now(), null, null, created.requestNo() + ": " + plain(litres) + " litres asked for");
        }
        audit.record("fleet.fuel_requested", "fuel_request", id, null, Map.of("truck", reg, "litres", litres, "odometer", km));
        return created;
    }

    /** Approved, for as many litres as asked or fewer. Never by the person who asked. */
    public FuelView approve(UUID id, DecideInput in) {
        FuelView f = lock(id);
        if (!"PENDING".equals(f.status())) {
            throw new BusinessRuleException("NOT_WAITING", f.requestNo() + " is " + f.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.approver(f.requestedBy(), "fuel");
        DecideInput d = in == null ? new DecideInput(null, null) : in;
        BigDecimal litres = d.approvedLitres() == null ? f.litres() : litres(d.approvedLitres(), f.tankLitres(), f.vehicleReg(), "Enter the litres approved");
        if (litres.compareTo(f.litres()) > 0) {
            throw new BusinessRuleException("MORE_THAN_ASKED", "Approve at most the " + plain(f.litres()) + " litres asked for.");
        }
        String note = OperationsAccess.text(d.note(), 500, "The note");
        jdbc.sql("""
                UPDATE fleet.fuel_requests SET status = 'APPROVED', approved_litres = :l, decided_by = :by, decided_name = :byName,
                    decided_at = now(), decision_note = :note, version = version + 1, updated_at = now() WHERE id = :id
                """).param("l", litres).param("by", u.id()).param("byName", u.label()).param("note", note).param("id", id).update();
        if (f.appointmentId() != null) {
            log.add(f.appointmentId(), "FUEL", clock.now(), null, null, f.requestNo() + ": " + plain(litres) + " litres approved by " + u.label());
        }
        audit.record("fleet.fuel_approved", "fuel_request", id, Map.of("status", "PENDING"), Map.of("status", "APPROVED", "litres", litres));
        return get(id);
    }

    public FuelView reject(UUID id, DecideInput in) {
        FuelView f = lock(id);
        if (!"PENDING".equals(f.status())) {
            throw new BusinessRuleException("NOT_WAITING", f.requestNo() + " is " + f.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.approver(f.requestedBy(), "fuel");
        String why = OperationsAccess.requiredText(in == null ? null : in.note(), 500, "Say why the fuel isn't approved.");
        jdbc.sql("""
                UPDATE fleet.fuel_requests SET status = 'REJECTED', decided_by = :by, decided_name = :byName, decided_at = now(),
                    decision_note = :note, version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("byName", u.label()).param("note", why).param("id", id).update();
        audit.record("fleet.fuel_rejected", "fuel_request", id, Map.of("status", "PENDING"), Map.of("status", "REJECTED", "reason", why));
        return get(id);
    }

    /** The fuel went into the truck: litres (up to what was approved), the cost and the pump's receipt. */
    public FuelView issue(UUID id, IssueInput in) {
        FuelView f = lock(id);
        if (!"APPROVED".equals(f.status())) {
            throw new BusinessRuleException("NOT_APPROVED", "PENDING".equals(f.status())
                    ? f.requestNo() + " is waiting for approval." : f.requestNo() + " is " + f.status().toLowerCase(Locale.ROOT) + ".");
        }
        IssueInput i = in == null ? new IssueInput(null, null, null, null, null, null, null) : in;
        BigDecimal litres = litres(i.litres(), f.tankLitres(), f.vehicleReg(), "Enter the litres put in the truck");
        if (litres.compareTo(f.approvedLitres()) > 0) {
            throw new BusinessRuleException("MORE_THAN_APPROVED", "Only " + plain(f.approvedLitres()) + " litres were approved. Ask again for more.");
        }
        BigDecimal price = i.pricePerLitre();
        if (price != null && (price.signum() <= 0 || price.compareTo(MOST_PRICE) > 0 || price.stripTrailingZeros().scale() > 3)) {
            throw new BusinessRuleException("BAD_PRICE", "Enter the price per litre in cedis.");
        }
        BigDecimal amount = i.amount();
        if (amount == null && price != null) {
            amount = price.multiply(litres).setScale(2, RoundingMode.HALF_UP);
        }
        if (amount != null && (amount.signum() < 0 || amount.compareTo(MOST_AMOUNT) >= 0 || amount.stripTrailingZeros().scale() > 2)) {
            throw new BusinessRuleException("BAD_AMOUNT", "Enter the amount in cedis, with at most 2 decimals.");
        }
        if (price == null && amount != null && litres.signum() > 0) {
            price = amount.divide(litres, 3, RoundingMode.HALF_UP);
        }
        Integer km = i.odometerKm();
        if (km != null && (km < f.odometerKm() || km > MOST_KM)) {
            throw new BusinessRuleException("ODOMETER_BACKWARDS", "The odometer read " + String.format(Locale.ROOT, "%,d", f.odometerKm())
                    + " km when the fuel was asked for.");
        }
        String receipt = OperationsAccess.text(i.receiptNo(), 60, "The receipt number");
        String station = OperationsAccess.text(i.station(), 120, "The fuel station");
        String note = OperationsAccess.text(i.note(), 500, "The note");
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE fleet.fuel_requests SET status = 'ISSUED', issued_litres = :l, price_per_litre = :p, amount = :amt, receipt_no = :r,
                    issued_odometer_km = :km, station = coalesce(:station, station), issued_by = :by, issued_name = :byName, issued_at = now(),
                    issue_note = :note, version = version + 1, updated_at = now() WHERE id = :id
                """).param("l", litres).param("p", price).param("amt", amount).param("r", receipt).param("km", km).param("station", station)
                .param("by", u.id()).param("byName", u.label()).param("note", note).param("id", id).update();
        if (km != null) {
            odometer(f.vehicleId(), km);
        }
        if (f.appointmentId() != null) {
            log.add(f.appointmentId(), "FUEL", clock.now(), null, null, f.requestNo() + ": " + plain(litres) + " litres put in"
                    + (amount != null ? " (GHS " + amount.toPlainString() + ")" : ""));
        }
        audit.record("fleet.fuel_issued", "fuel_request", id, Map.of("status", "APPROVED"),
                Map.of("status", "ISSUED", "litres", litres, "amount", String.valueOf(amount)));
        return get(id);
    }

    /** Withdrawn before the fuel is issued, by whoever asked or the appointments office. */
    public FuelView cancel(UUID id, String reason) {
        FuelView f = lock(id);
        if (!OPEN.contains(f.status())) {
            throw new BusinessRuleException("NOT_OPEN", f.requestNo() + " is " + f.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.user();
        if (!u.id().equals(f.requestedBy()) && !u.has(com.pms.finance.platform.security.Permission.FUEL_ISSUE)) {
            throw new BusinessRuleException("NOT_YOURS", "Only whoever asked for the fuel, or the appointments office, withdraws it.");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why the request is withdrawn.");
        jdbc.sql("""
                UPDATE fleet.fuel_requests SET status = 'CANCELLED', cancelled_by = :by, cancelled_at = now(), cancel_reason = :r,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("r", why).param("id", id).update();
        audit.record("fleet.fuel_cancelled", "fuel_request", id, Map.of("status", f.status()), Map.of("status", "CANCELLED", "reason", why));
        return get(id);
    }

    /* ================================================================ rules */

    private FuelView lock(UUID id) {
        jdbc.sql("SELECT id FROM fleet.fuel_requests WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Fuel request", id));
        return get(id);
    }

    private static BigDecimal litres(BigDecimal value, BigDecimal tank, String reg, String message) {
        if (value == null || value.signum() <= 0 || value.compareTo(MOST_LITRES) > 0 || value.stripTrailingZeros().scale() > 1) {
            throw new BusinessRuleException("BAD_LITRES", message + ", up to " + plain(MOST_LITRES) + " with at most one decimal.");
        }
        if (tank != null && value.compareTo(tank) > 0) {
            throw new BusinessRuleException("MORE_THAN_TANK", reg + "'s tank holds " + plain(tank) + " litres.");
        }
        return value.setScale(1, RoundingMode.HALF_UP);
    }

    /** The truck's latest odometer reading, never going back. */
    void odometer(UUID vehicleId, int km) {
        jdbc.sql("""
                UPDATE fleet.vehicles SET odometer_km = :km, odometer_at = now() WHERE id = :id AND (odometer_km IS NULL OR odometer_km <= :km)
                """).param("km", km).param("id", vehicleId).update();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    /* ================================================================ shapes */

    public record FuelView(UUID id, String requestNo, UUID vehicleId, String vehicleReg, String fleetNo, BigDecimal tankLitres, UUID driverId,
                           String driverName, UUID appointmentId, String apptNo, String fuelType, BigDecimal litres, int odometerKm, String reason,
                           String station, String status, String requestedBy, String requestedName, OffsetDateTime requestedAt,
                           BigDecimal approvedLitres, String decidedName, OffsetDateTime decidedAt, String decisionNote, BigDecimal issuedLitres,
                           BigDecimal pricePerLitre, BigDecimal amount, String receiptNo, Integer issuedOdometerKm, String issuedName,
                           OffsetDateTime issuedAt, String issueNote, OffsetDateTime cancelledAt, String cancelReason, int version,
                           boolean odometerPhoto) {
    }

    /** {@code low}: well under this truck's usual kilometres per litre. */
    public record Fill(UUID id, String requestNo, OffsetDateTime issuedAt, BigDecimal litres, BigDecimal amount, BigDecimal pricePerLitre,
                       String station, String receiptNo, Integer odometerKm, Integer kmSince, BigDecimal kmPerLitre, String driverName,
                       String issuedName, boolean low) {

        Fill(UUID id, String requestNo, OffsetDateTime issuedAt, BigDecimal litres, BigDecimal amount, BigDecimal pricePerLitre, String station,
             String receiptNo, Integer odometerKm, Integer kmSince, BigDecimal kmPerLitre, String driverName, String issuedName) {
            this(id, requestNo, issuedAt, litres, amount, pricePerLitre, station, receiptNo, odometerKm, kmSince, kmPerLitre, driverName, issuedName,
                    false);
        }

        Fill withLow(boolean isLow) {
            return new Fill(id, requestNo, issuedAt, litres, amount, pricePerLitre, station, receiptNo, odometerKm, kmSince, kmPerLitre, driverName,
                    issuedName, isLow);
        }
    }

    /** {@code odometerPhoto}: a photo of the odometer as a data address (data:image/jpeg;base64,...); a driver must send one. */
    public record RequestInput(UUID vehicleId, UUID appointmentId, BigDecimal litres, Integer odometerKm, String reason, String station,
                               String odometerPhoto) {

        public RequestInput(UUID vehicleId, UUID appointmentId, BigDecimal litres, Integer odometerKm, String reason, String station) {
            this(vehicleId, appointmentId, litres, odometerKm, reason, station, null);
        }
    }

    /** The photo of the odometer sent with the request, if there is one. */
    @Transactional(readOnly = true)
    public Optional<Appointments.Photo> odometerPhoto(UUID id) {
        return jdbc.sql("SELECT f.request_no, ph.content_type, ph.bytes FROM fleet.fuel_photos ph JOIN fleet.fuel_requests f ON f.id = ph.request_id "
                        + "WHERE ph.request_id = :r").param("r", id)
                .query((rs, n) -> new Appointments.Photo(rs.getString("request_no") + "-odometer" + Appointments.photoExtension(rs.getString("content_type")),
                        rs.getString("content_type"), rs.getBytes("bytes"))).optional();
    }

    public record DecideInput(BigDecimal approvedLitres, String note) {
    }

    public record IssueInput(BigDecimal litres, BigDecimal pricePerLitre, BigDecimal amount, String receiptNo, Integer odometerKm, String station,
                             String note) {
    }
}
