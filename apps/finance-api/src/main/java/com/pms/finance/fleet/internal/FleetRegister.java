package com.pms.finance.fleet.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The company's trucks and drivers. Nothing is deleted: a truck is retired, a driver made inactive. */
@Service
@Transactional
public class FleetRegister {

    static final Set<String> KINDS = Set.of("TIPPER", "FLATBED", "TANKER");
    private static final Set<String> STATUSES = Set.of("AVAILABLE", "MAINTENANCE", "RETIRED");
    private static final Pattern REG = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{9,16}$");

    private static final String VEHICLE_SELECT = """
            SELECT v.id, v.fleet_no, v.reg_no, v.kind, v.make_model, v.capacity_t, v.status, v.roadworthy_until, v.insurance_until,
                   v.stored_tare_kg, v.stored_tare_at, v.notes, v.version, v.updated_at,
                   (SELECT a.appt_no FROM fleet.appointments a WHERE a.vehicle_id = v.id AND a.status IN ('DEPARTED','RETURNED') LIMIT 1) AS on_trip,
                   (SELECT min(a.depart_at) FROM fleet.appointments a WHERE a.vehicle_id = v.id AND a.status = 'SCHEDULED') AS next_booking,
                   (SELECT b.id FROM fleet.breakdowns b WHERE b.vehicle_id = v.id AND b.status = 'OPEN') AS open_breakdown_id,
                   (SELECT b.breakdown_no FROM fleet.breakdowns b WHERE b.vehicle_id = v.id AND b.status = 'OPEN') AS open_breakdown,
                   (SELECT s.next_due_on FROM fleet.service_records s WHERE s.vehicle_id = v.id
                     ORDER BY s.done_on DESC, s.created_at DESC LIMIT 1) AS service_due
            FROM fleet.vehicles v
            """;

    private static final String DRIVER_SELECT = """
            SELECT d.id, d.name, d.phone, d.licence_no, d.licence_class, d.licence_until, d.active, d.version, d.updated_at,
                   (SELECT a.appt_no FROM fleet.appointments a WHERE a.driver_id = d.id AND a.status IN ('DEPARTED','RETURNED') LIMIT 1) AS on_trip
            FROM fleet.drivers d
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SettingsService settings;

    public FleetRegister(JdbcClient jdbc, NumberSeries numbers, AuditService audit, FinanceClock clock, SettingsService settings) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
    }

    /* ================================================================ trucks */

    @Transactional(readOnly = true)
    public List<VehicleView> vehicles() {
        return jdbc.sql(VEHICLE_SELECT + " ORDER BY v.status = 'RETIRED', v.fleet_no").query(VehicleView.class).list();
    }

    @Transactional(readOnly = true)
    public VehicleView vehicle(UUID id) {
        return jdbc.sql(VEHICLE_SELECT + " WHERE v.id = :id").param("id", id).query(VehicleView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Truck", id));
    }

    public VehicleView saveVehicle(UUID id, VehicleInput in) {
        String reg = OperationsAccess.requiredText(in.regNo(), 20, "Enter the registration number.");
        if (!REG.matcher(reg).matches()) {
            throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");
        }
        String kind = upper(in.kind());
        if (!KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose tipper (raw materials), flatbed (bagged cement) or tanker (bulk cement).");
        }
        BigDecimal capacity = in.capacityT();
        if (capacity == null || capacity.signum() <= 0 || capacity.compareTo(new BigDecimal("100")) > 0 || capacity.scale() > 2) {
            throw new BusinessRuleException("BAD_CAPACITY", "Enter the load capacity in tonnes (up to 100).");
        }
        BigDecimal tare = in.storedTareKg();
        if (tare != null && (tare.compareTo(new BigDecimal("1000")) < 0 || tare.compareTo(new BigDecimal("60000")) > 0 || tare.scale() > 1)) {
            throw new BusinessRuleException("BAD_TARE", "An empty truck weighs between 1,000 and 60,000 kg.");
        }
        String status = in.status() == null ? "AVAILABLE" : upper(in.status());
        // Broken down is set by reporting a breakdown and ends by resolving it, never by editing the truck.
        boolean keepsBreakdown = "BROKEN_DOWN".equals(status) && id != null && "BROKEN_DOWN".equals(vehicle(id).status());
        if (!STATUSES.contains(status) && !keepsBreakdown) {
            throw new BusinessRuleException("BAD_STATUS", "BROKEN_DOWN".equals(status)
                    ? "Report the breakdown from the truck instead: it records what happened and moves its bookings."
                    : "Choose available, in maintenance or retired.");
        }
        String make = OperationsAccess.text(in.makeModel(), 80, "Make and model");
        String notes = OperationsAccess.text(in.notes(), 500, "Notes");
        UUID other = jdbc.sql("SELECT id FROM fleet.vehicles WHERE reg_key = :k").param("k", OperationsAccess.regKey(reg))
                .query(UUID.class).optional().orElse(null);
        if (other != null && !other.equals(id)) {
            throw new BusinessRuleException("DUPLICATE_REG", reg + " is already in the fleet register.");
        }
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, make_model, capacity_t, status, roadworthy_until,
                        insurance_until, stored_tare_kg, stored_tare_at, notes)
                    VALUES (:id, :no, :reg, :kind, :make, :cap, :status, :rw, :ins, :tare, :tareAt, :notes)
                    """).param("id", id).param("no", numbers.nextPlain("FLT")).param("reg", reg).param("kind", kind).param("make", make)
                    .param("cap", capacity).param("status", status).param("rw", in.roadworthyUntil()).param("ins", in.insuranceUntil())
                    .param("tare", tare).param("tareAt", tare == null ? null : clock.now()).param("notes", notes).update();
            VehicleView created = vehicle(id);
            audit.record("fleet.vehicle_added", "vehicle", id, null, created);
            return created;
        }
        VehicleView before = vehicle(id);
        if ("BROKEN_DOWN".equals(before.status()) && !status.equals(before.status())) {
            throw new BusinessRuleException("OPEN_BREAKDOWN", before.regNo() + " is broken down (" + before.openBreakdown()
                    + "): put it back in service from the breakdown.");
        }
        if (!"AVAILABLE".equals(status) && !status.equals(before.status())) {
            if (before.onTrip() != null) {
                throw new BusinessRuleException("ON_TRIP", before.regNo() + " is out on " + before.onTrip() + ". Wait until it is back.");
            }
            long booked = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE vehicle_id = :v AND status = 'SCHEDULED'")
                    .param("v", id).query(Long.class).single();
            if (booked > 0) {
                throw new BusinessRuleException("HAS_BOOKINGS", before.regNo() + " has " + booked + " booking" + (booked > 1 ? "s" : "")
                        + ". Cancel or move them first.");
            }
        }
        boolean tareChanged = tare != null && (before.storedTareKg() == null || tare.compareTo(before.storedTareKg()) != 0);
        int n = jdbc.sql("""
                UPDATE fleet.vehicles SET reg_no = :reg, kind = :kind, make_model = :make, capacity_t = :cap, status = :status,
                    roadworthy_until = :rw, insurance_until = :ins, stored_tare_kg = coalesce(:tare, stored_tare_kg),
                    stored_tare_at = CASE WHEN :tareChanged THEN now() ELSE stored_tare_at END, notes = :notes,
                    version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("reg", reg).param("kind", kind).param("make", make).param("cap", capacity).param("status", status)
                .param("rw", in.roadworthyUntil()).param("ins", in.insuranceUntil()).param("tare", tare).param("tareChanged", tareChanged)
                .param("notes", notes).param("id", id).param("v", in.version() == null ? before.version() : in.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this truck at the same time. Open it again.");
        }
        VehicleView after = vehicle(id);
        audit.record("fleet.vehicle_updated", "vehicle", id, before, after);
        return after;
    }

    /* ================================================================ drivers */

    @Transactional(readOnly = true)
    public List<DriverView> drivers() {
        return jdbc.sql(DRIVER_SELECT + " ORDER BY NOT d.active, d.name").query(DriverView.class).list();
    }

    @Transactional(readOnly = true)
    public DriverView driver(UUID id) {
        return jdbc.sql(DRIVER_SELECT + " WHERE d.id = :id").param("id", id).query(DriverView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Driver", id));
    }

    public DriverView saveDriver(UUID id, DriverInput in) {
        String name = OperationsAccess.requiredText(in.name(), 120, "Enter the driver's name.");
        String licence = OperationsAccess.requiredText(in.licenceNo(), 40, "Enter the driving licence number.").toUpperCase(Locale.ROOT);
        if (in.licenceUntil() == null) {
            throw new BusinessRuleException("LICENCE_DATE", "Enter the date the driving licence expires.");
        }
        String phone = OperationsAccess.text(in.phone(), 20, "Phone");
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the phone number in digits, for example 024 412 3456.");
        }
        String licenceClass = OperationsAccess.text(in.licenceClass(), 10, "Licence class");
        boolean active = in.active() == null || in.active();
        UUID other = jdbc.sql("SELECT id FROM fleet.drivers WHERE upper(licence_no) = :l").param("l", licence).query(UUID.class)
                .optional().orElse(null);
        if (other != null && !other.equals(id)) {
            throw new BusinessRuleException("DUPLICATE_LICENCE", "A driver with licence " + licence + " is already registered.");
        }
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_class, licence_until, active)
                    VALUES (:id, :name, :phone, :licence, :cls, :until, :active)
                    """).param("id", id).param("name", name).param("phone", phone).param("licence", licence).param("cls", licenceClass)
                    .param("until", in.licenceUntil()).param("active", active).update();
            DriverView created = driver(id);
            audit.record("fleet.driver_added", "driver", id, null, created);
            return created;
        }
        DriverView before = driver(id);
        if (!active && before.active()) {
            if (before.onTrip() != null) {
                throw new BusinessRuleException("ON_TRIP", before.name() + " is out on " + before.onTrip() + ".");
            }
            long booked = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE driver_id = :d AND status = 'SCHEDULED'")
                    .param("d", id).query(Long.class).single();
            if (booked > 0) {
                throw new BusinessRuleException("HAS_BOOKINGS", before.name() + " is booked on " + booked + " trip" + (booked > 1 ? "s" : "")
                        + ". Cancel or move them first.");
            }
        }
        int n = jdbc.sql("""
                UPDATE fleet.drivers SET name = :name, phone = :phone, licence_no = :licence, licence_class = :cls,
                    licence_until = :until, active = :active, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("name", name).param("phone", phone).param("licence", licence).param("cls", licenceClass)
                .param("until", in.licenceUntil()).param("active", active).param("id", id)
                .param("v", in.version() == null ? before.version() : in.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this driver at the same time. Open it again.");
        }
        DriverView after = driver(id);
        audit.record("fleet.driver_updated", "driver", id, before, after);
        return after;
    }

    /* ================================================================ overview */

    @Transactional(readOnly = true)
    public Summary summary() {
        LocalDate today = clock.today();
        int warnDays = settings.integer(SettingKey.OPS_DOCUMENT_WARNING_DAYS);
        LocalDate warnBy = today.plusDays(Math.max(0, warnDays));
        long available = count("SELECT count(*) FROM fleet.vehicles WHERE status = 'AVAILABLE'");
        long maintenance = count("SELECT count(*) FROM fleet.vehicles WHERE status = 'MAINTENANCE'");
        long brokenDown = count("SELECT count(*) FROM fleet.vehicles WHERE status = 'BROKEN_DOWN'");
        long onTrip = count("SELECT count(*) FROM fleet.appointments WHERE status IN ('DEPARTED','RETURNED')");
        long bookedToday = jdbc.sql("""
                SELECT count(*) FROM fleet.appointments WHERE status <> 'CANCELLED' AND depart_at >= :from AND depart_at < :to
                """).param("from", today.atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("to", today.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime()).query(Long.class).single();
        List<Expiring> expiring = jdbc.sql("""
                SELECT 'TRUCK' AS kind, id, reg_no AS label, 'Roadworthy certificate' AS document, roadworthy_until AS expires
                  FROM fleet.vehicles WHERE status <> 'RETIRED' AND (roadworthy_until IS NULL OR roadworthy_until <= :by)
                UNION ALL
                SELECT 'TRUCK', id, reg_no, 'Insurance', insurance_until
                  FROM fleet.vehicles WHERE status <> 'RETIRED' AND (insurance_until IS NULL OR insurance_until <= :by)
                UNION ALL
                SELECT 'DRIVER', id, name, 'Driving licence', licence_until FROM fleet.drivers WHERE active AND licence_until <= :by
                UNION ALL
                SELECT 'TRUCK', v.id, v.reg_no, 'Service', s.next_due_on FROM fleet.vehicles v
                  JOIN LATERAL (SELECT next_due_on FROM fleet.service_records r WHERE r.vehicle_id = v.id
                                ORDER BY r.done_on DESC, r.created_at DESC LIMIT 1) s ON true
                  WHERE v.status <> 'RETIRED' AND s.next_due_on <= :by
                ORDER BY expires NULLS FIRST
                """).param("by", warnBy).query(Expiring.class).list();
        return new Summary(available, maintenance, onTrip, bookedToday, warnDays, expiring, brokenDown);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private static String upper(String s) {
        return s == null ? "" : s.strip().toUpperCase(Locale.ROOT);
    }

    /* ================================================================ shapes */

    public record VehicleView(UUID id, String fleetNo, String regNo, String kind, String makeModel, BigDecimal capacityT, String status,
                              LocalDate roadworthyUntil, LocalDate insuranceUntil, BigDecimal storedTareKg, OffsetDateTime storedTareAt,
                              String notes, int version, OffsetDateTime updatedAt, String onTrip, OffsetDateTime nextBooking,
                              UUID openBreakdownId, String openBreakdown, LocalDate serviceDue) {
    }

    public record VehicleInput(String regNo, String kind, String makeModel, BigDecimal capacityT, String status, LocalDate roadworthyUntil,
                               LocalDate insuranceUntil, BigDecimal storedTareKg, String notes, Integer version) {
    }

    public record DriverView(UUID id, String name, String phone, String licenceNo, String licenceClass, LocalDate licenceUntil,
                             boolean active, int version, OffsetDateTime updatedAt, String onTrip) {
    }

    public record DriverInput(String name, String phone, String licenceNo, String licenceClass, LocalDate licenceUntil, Boolean active,
                              Integer version) {
    }

    public record Expiring(String kind, UUID id, String label, String document, LocalDate expires) {
    }

    public record Summary(long available, long maintenance, long onTrip, long bookedToday, int warningDays, List<Expiring> expiring,
                          long brokenDown) {
    }
}
