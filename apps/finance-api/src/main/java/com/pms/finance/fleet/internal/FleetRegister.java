package com.pms.finance.fleet.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The company's trucks and drivers. Nothing is deleted: a truck is retired, a driver leaves (or is on leave, or suspended,
 * with the reason). A driver can have a sign-in of their own, to work their trips from their phone; each driver keeps a
 * log of incidents, warnings, training and changes of status.
 */
@Service
@Transactional
public class FleetRegister {

    static final Set<String> KINDS = Set.of("TIPPER", "FLATBED", "TANKER");
    private static final Set<String> STATUSES = Set.of("AVAILABLE", "MAINTENANCE", "RETIRED");
    static final Set<String> DRIVER_STATUSES = Set.of("ACTIVE", "ON_LEAVE", "SUSPENDED", "LEFT");
    static final Set<String> EVENT_KINDS = Set.of("INCIDENT", "WARNING", "TRAINING", "COMMENDATION", "LICENCE", "MEDICAL", "NOTE");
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
                     ORDER BY s.done_on DESC, s.created_at DESC LIMIT 1) AS service_due,
                   v.fuel_type, v.tank_litres, v.odometer_km, v.odometer_at,
                   (SELECT a.appt_no FROM fleet.appointments a WHERE a.vehicle_id = v.id AND a.status = 'BETWEEN_TRIPS' LIMIT 1) AS between_loads,
                   v.hold_reason, v.held_at, v.held_name,
                   (SELECT count(*) FROM fleet.appointments a WHERE a.vehicle_id = v.id AND a.status = 'SCHEDULED') AS bookings
            FROM fleet.vehicles v
            """;

    private static final String DRIVER_SELECT = """
            SELECT d.id, d.name, d.phone, d.licence_no, d.licence_class, d.licence_until, d.active, d.version, d.updated_at,
                   (SELECT a.appt_no FROM fleet.appointments a WHERE a.driver_id = d.id AND a.status IN ('DEPARTED','RETURNED') LIMIT 1) AS on_trip,
                   d.staff_no, d.status, d.status_reason, d.status_until, d.user_id, d.user_name, d.national_id, d.address, d.emergency_name,
                   d.emergency_phone, d.hired_on, d.medical_until, d.default_vehicle_id, dv.reg_no AS default_vehicle_reg, d.notes,
                   (SELECT min(a.depart_at) FROM fleet.appointments a WHERE a.driver_id = d.id AND a.status = 'SCHEDULED') AS next_booking
            FROM fleet.drivers d LEFT JOIN fleet.vehicles dv ON dv.id = d.default_vehicle_id
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SettingsService settings;
    private final StaffApi staff;

    public FleetRegister(JdbcClient jdbc, NumberSeries numbers, AuditService audit, FinanceClock clock, SettingsService settings, StaffApi staff) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
        this.staff = staff;
    }

    /* ================================================================ trucks */

    public VehicleView hold(UUID id, String reason) {
        String why = OperationsAccess.requiredText(reason, 300, "Say why the truck is on hold.");
        if (why.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Say why the truck is on hold.");
        }
        VehicleView v = lockVehicle(id);
        if (!Set.of("AVAILABLE", "MAINTENANCE").contains(v.status())) {
            throw new BusinessRuleException("NOT_AVAILABLE", v.regNo() + " is " + v.status().toLowerCase(Locale.ROOT).replace('_', ' ') + ": it can't be put on hold.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE fleet.vehicles SET status = 'ON_HOLD', hold_reason = :why, held_at = now(), held_by = :by, held_name = :name,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("why", why).param("by", u.id()).param("name", u.label()).param("id", id).update();
        VehicleView after = vehicle(id);
        audit.record("fleet.truck_held", "vehicle", id, Map.of("status", v.status()), Map.of("status", "ON_HOLD", "reason", why));
        return after;
    }

    public VehicleView release(UUID id) {
        VehicleView v = lockVehicle(id);
        if (!"ON_HOLD".equals(v.status())) {
            throw new BusinessRuleException("NOT_ON_HOLD", v.regNo() + " is not on hold.");
        }
        if (v.openBreakdown() != null) {
            throw new BusinessRuleException("INCIDENT_OPEN", v.regNo() + " is held for incident " + v.openBreakdown() + ": resolve the incident, which puts it back.");
        }
        jdbc.sql("""
                UPDATE fleet.vehicles SET status = 'AVAILABLE', hold_reason = NULL, held_at = NULL, held_by = NULL, held_name = NULL,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("id", id).update();
        VehicleView after = vehicle(id);
        audit.record("fleet.truck_released", "vehicle", id, Map.of("status", "ON_HOLD", "reason", String.valueOf(v.holdReason())),
                Map.of("status", "AVAILABLE"));
        return after;
    }

    private VehicleView lockVehicle(UUID id) {
        jdbc.sql("SELECT id FROM fleet.vehicles WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Truck", id));
        return vehicle(id);
    }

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
        String fuel = in.fuelType() == null || in.fuelType().isBlank() ? "DIESEL" : upper(in.fuelType());
        if (!Set.of("DIESEL", "PETROL").contains(fuel)) {
            throw new BusinessRuleException("BAD_FUEL", "Choose diesel or petrol.");
        }
        BigDecimal tank = in.tankLitres();
        if (tank != null && (tank.signum() <= 0 || tank.compareTo(new BigDecimal("2000")) > 0 || tank.stripTrailingZeros().scale() > 1)) {
            throw new BusinessRuleException("BAD_TANK", "Enter the fuel tank size in litres (up to 2,000).");
        }
        Integer odometer = in.odometerKm();
        if (odometer != null && (odometer < 0 || odometer > 5_000_000)) {
            throw new BusinessRuleException("BAD_ODOMETER", "Enter the odometer reading in kilometres.");
        }
        String status = in.status() == null ? "AVAILABLE" : upper(in.status());
        boolean held = id != null && "ON_HOLD".equals(vehicle(id).status());
        if (held != "ON_HOLD".equals(status)) {
            throw new BusinessRuleException("ON_HOLD", held ? "This truck is on hold: put it back in service with Back in service."
                    : "Put a truck on hold with Put on hold, saying why.");
        }
        // Broken down is set by reporting a breakdown and ends by resolving it, never by editing the truck.
        boolean keepsBreakdown = "BROKEN_DOWN".equals(status) && id != null && "BROKEN_DOWN".equals(vehicle(id).status());
        if (!STATUSES.contains(status) && !keepsBreakdown && !held) {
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
                        insurance_until, stored_tare_kg, stored_tare_at, notes, fuel_type, tank_litres, odometer_km, odometer_at)
                    VALUES (:id, :no, :reg, :kind, :make, :cap, :status, :rw, :ins, :tare, :tareAt, :notes, :fuel, :tank, :km, :kmAt)
                    """).param("id", id).param("no", numbers.nextPlain("FLT")).param("reg", reg).param("kind", kind).param("make", make)
                    .param("cap", capacity).param("status", status).param("rw", in.roadworthyUntil()).param("ins", in.insuranceUntil())
                    .param("tare", tare).param("tareAt", tare == null ? null : clock.now()).param("notes", notes).param("fuel", fuel)
                    .param("tank", tank).param("km", odometer).param("kmAt", odometer == null ? null : clock.now()).update();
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
            long booked = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('SCHEDULED','BETWEEN_TRIPS')")
                    .param("v", id).query(Long.class).single();
            if (booked > 0) {
                throw new BusinessRuleException("HAS_BOOKINGS", before.regNo() + " has " + booked + " booking" + (booked > 1 ? "s" : "")
                        + ". Cancel or move them first.");
            }
        }
        if (odometer != null && before.odometerKm() != null && odometer < before.odometerKm()) {
            throw new BusinessRuleException("ODOMETER_BACKWARDS", before.regNo() + "'s odometer already reads "
                    + String.format(Locale.ROOT, "%,d", before.odometerKm()) + " km.");
        }
        boolean tareChanged = tare != null && (before.storedTareKg() == null || tare.compareTo(before.storedTareKg()) != 0);
        boolean kmChanged = odometer != null && !odometer.equals(before.odometerKm());
        int n = jdbc.sql("""
                UPDATE fleet.vehicles SET reg_no = :reg, kind = :kind, make_model = :make, capacity_t = :cap, status = :status,
                    roadworthy_until = :rw, insurance_until = :ins, stored_tare_kg = coalesce(:tare, stored_tare_kg),
                    stored_tare_at = CASE WHEN :tareChanged THEN now() ELSE stored_tare_at END, notes = :notes, fuel_type = :fuel,
                    tank_litres = :tank, odometer_km = coalesce(:km, odometer_km),
                    odometer_at = CASE WHEN :kmChanged THEN now() ELSE odometer_at END, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("reg", reg).param("kind", kind).param("make", make).param("cap", capacity).param("status", status)
                .param("rw", in.roadworthyUntil()).param("ins", in.insuranceUntil()).param("tare", tare).param("tareChanged", tareChanged)
                .param("notes", notes).param("fuel", fuel).param("tank", tank).param("km", odometer).param("kmChanged", kmChanged)
                .param("id", id).param("v", in.version() == null ? before.version() : in.version()).update();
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
        return jdbc.sql(DRIVER_SELECT + " ORDER BY d.status = 'LEFT', NOT d.active, d.name").query(DriverView.class).list();
    }

    @Transactional(readOnly = true)
    public DriverView driver(UUID id) {
        return jdbc.sql(DRIVER_SELECT + " WHERE d.id = :id").param("id", id).query(DriverView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Driver", id));
    }

    /** The driver whose sign-in this is, if it is a driver's. */
    @Transactional(readOnly = true)
    public Optional<DriverView> driverForUser(String userId) {
        return userId == null ? Optional.empty()
                : jdbc.sql(DRIVER_SELECT + " WHERE d.user_id = :u").param("u", userId).query(DriverView.class).optional();
    }

    public DriverView saveDriver(UUID id, DriverInput in) {
        String name = OperationsAccess.requiredText(in.name(), 120, "Enter the driver's name.");
        String licence = OperationsAccess.requiredText(in.licenceNo(), 40, "Enter the driving licence number.").toUpperCase(Locale.ROOT);
        if (in.licenceUntil() == null) {
            throw new BusinessRuleException("LICENCE_DATE", "Enter the date the driving licence expires.");
        }
        String phone = phone(in.phone(), "Phone");
        String licenceClass = OperationsAccess.text(in.licenceClass(), 10, "Licence class");
        String staffNo = OperationsAccess.text(in.staffNo(), 30, "Staff number");
        String nationalId = OperationsAccess.text(in.nationalId(), 30, "Ghana Card number");
        String address = OperationsAccess.text(in.address(), 300, "Address");
        String emergencyName = OperationsAccess.text(in.emergencyName(), 120, "Emergency contact");
        String emergencyPhone = phone(in.emergencyPhone(), "Emergency phone");
        String notes = OperationsAccess.text(in.notes(), 1000, "Notes");
        LocalDate today = clock.today();
        if (in.hiredOn() != null && in.hiredOn().isAfter(today)) {
            throw new BusinessRuleException("BAD_DATE", "The hire date can't be in the future.");
        }
        String status = in.status() != null && !in.status().isBlank() ? upper(in.status())
                : in.active() == null || in.active() ? "ACTIVE" : "LEFT";
        if (!DRIVER_STATUSES.contains(status)) {
            throw new BusinessRuleException("BAD_STATUS", "Choose active, on leave, suspended or left.");
        }
        String reason = OperationsAccess.text(in.statusReason(), 300, "The reason");
        if (Set.of("ON_LEAVE", "SUSPENDED").contains(status) && (reason == null || reason.length() < 3)) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the driver is " + ("ON_LEAVE".equals(status) ? "on leave." : "suspended."));
        }
        LocalDate until = Set.of("ON_LEAVE", "SUSPENDED").contains(status) ? in.statusUntil() : null;
        if (until != null && until.isBefore(today)) {
            throw new BusinessRuleException("BAD_DATE", "The leave or suspension ends today or later.");
        }
        if (in.defaultVehicleId() != null) {
            jdbc.sql("SELECT status FROM fleet.vehicles WHERE id = :id").param("id", in.defaultVehicleId()).query(String.class).optional()
                    .filter(st -> !"RETIRED".equals(st))
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRUCK", "Choose a truck in service as the driver's usual truck."));
        }
        UUID other = jdbc.sql("SELECT id FROM fleet.drivers WHERE upper(licence_no) = :l").param("l", licence).query(UUID.class)
                .optional().orElse(null);
        if (other != null && !other.equals(id)) {
            throw new BusinessRuleException("DUPLICATE_LICENCE", "A driver with licence " + licence + " is already registered.");
        }
        if (staffNo != null) {
            jdbc.sql("SELECT name FROM fleet.drivers WHERE upper(staff_no) = upper(:s) AND (CAST(:id AS uuid) IS NULL OR id <> :id)")
                    .param("s", staffNo).param("id", id).query(String.class).optional().ifPresent(n -> {
                        throw new BusinessRuleException("DUPLICATE_STAFF_NO", "Staff number " + staffNo + " is " + n + "'s.");
                    });
        }
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_class, licence_until, status, status_reason, status_until,
                        staff_no, national_id, address, emergency_name, emergency_phone, hired_on, medical_until, default_vehicle_id, notes)
                    VALUES (:id, :name, :phone, :licence, :cls, :until, :status, :reason, :statusUntil, :staffNo, :nationalId, :address,
                        :emergencyName, :emergencyPhone, :hired, :medical, :vehicle, :notes)
                    """).param("id", id).param("name", name).param("phone", phone).param("licence", licence).param("cls", licenceClass)
                    .param("until", in.licenceUntil()).param("status", status).param("reason", "ACTIVE".equals(status) ? null : reason)
                    .param("statusUntil", until).param("staffNo", staffNo).param("nationalId", nationalId).param("address", address)
                    .param("emergencyName", emergencyName).param("emergencyPhone", emergencyPhone).param("hired", in.hiredOn())
                    .param("medical", in.medicalUntil()).param("vehicle", in.defaultVehicleId()).param("notes", notes).update();
            DriverView created = driver(id);
            audit.record("fleet.driver_added", "driver", id, null, created);
            return created;
        }
        DriverView before = driver(id);
        if (!"ACTIVE".equals(status) && before.active()) {
            if (before.onTrip() != null) {
                throw new BusinessRuleException("ON_TRIP", before.name() + " is out on " + before.onTrip() + ".");
            }
            long booked = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE driver_id = :d AND status IN ('SCHEDULED','BETWEEN_TRIPS')")
                    .param("d", id).query(Long.class).single();
            if (booked > 0) {
                throw new BusinessRuleException("HAS_BOOKINGS", before.name() + " is booked on " + booked + " trip" + (booked > 1 ? "s" : "")
                        + ". Cancel or move them first.");
            }
        }
        int n = jdbc.sql("""
                UPDATE fleet.drivers SET name = :name, phone = :phone, licence_no = :licence, licence_class = :cls, licence_until = :until,
                    status = :status, status_reason = :reason, status_until = :statusUntil, staff_no = :staffNo, national_id = :nationalId,
                    address = :address, emergency_name = :emergencyName, emergency_phone = :emergencyPhone, hired_on = :hired,
                    medical_until = :medical, default_vehicle_id = :vehicle, notes = :notes, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("name", name).param("phone", phone).param("licence", licence).param("cls", licenceClass)
                .param("until", in.licenceUntil()).param("status", status).param("reason", "ACTIVE".equals(status) ? null : reason)
                .param("statusUntil", until).param("staffNo", staffNo).param("nationalId", nationalId).param("address", address)
                .param("emergencyName", emergencyName).param("emergencyPhone", emergencyPhone).param("hired", in.hiredOn())
                .param("medical", in.medicalUntil()).param("vehicle", in.defaultVehicleId()).param("notes", notes).param("id", id)
                .param("v", in.version() == null ? before.version() : in.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this driver at the same time. Open it again.");
        }
        if (!status.equals(before.status())) {
            event(id, "STATUS", today, statusLabel(status) + (reason != null && !"ACTIVE".equals(status) ? ": " + reason : "")
                    + (until != null ? " (until " + until + ")" : ""), null, null);
        }
        DriverView after = driver(id);
        audit.record("fleet.driver_updated", "driver", id, before, after);
        return after;
    }

    /** Everything about a driver: the record, their log, their recent trips, fuel and breakdowns, and how much they drove. */
    @Transactional(readOnly = true)
    public Map<String, Object> profile(UUID id) {
        DriverView d = driver(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("driver", d);
        out.put("events", jdbc.sql("""
                SELECT e.id, e.kind, e.happened_on, e.title, e.detail, e.appointment_id, a.appt_no, e.recorded_name, e.created_at
                FROM fleet.driver_events e LEFT JOIN fleet.appointments a ON a.id = e.appointment_id
                WHERE e.driver_id = :d ORDER BY e.happened_on DESC, e.created_at DESC LIMIT 200
                """).param("d", id).query(DriverEvent.class).list());
        out.put("trips", jdbc.sql(Appointments.SELECT + " WHERE a.driver_id = :d ORDER BY a.depart_at DESC LIMIT 30").param("d", id)
                .query(Appointments.AppointmentView.class).list());
        out.put("fuel", jdbc.sql(FuelRequests.SELECT + " WHERE f.driver_id = :d ORDER BY f.requested_at DESC LIMIT 20").param("d", id)
                .query(FuelRequests.FuelView.class).list());
        out.put("breakdowns", jdbc.sql("""
                SELECT b.id, b.breakdown_no, b.occurred_at, b.location, b.description, b.status, v.reg_no AS vehicle_reg, a.appt_no
                FROM fleet.breakdowns b JOIN fleet.appointments a ON a.id = b.appointment_id JOIN fleet.vehicles v ON v.id = b.vehicle_id
                WHERE a.driver_id = :d ORDER BY b.occurred_at DESC LIMIT 20
                """).param("d", id).query().listOfRows().stream().map(r -> {
                    Map<String, Object> row = new LinkedHashMap<>(r);
                    row.put("occurred_at", r.get("occurred_at") instanceof java.sql.Timestamp t
                            ? t.toInstant().atZone(clock.zone()).toOffsetDateTime() : r.get("occurred_at"));
                    return row;
                }).toList());
        OffsetDateTime since = clock.today().minusDays(90).atStartOfDay(clock.zone()).toOffsetDateTime();
        out.put("stats", jdbc.sql("""
                SELECT count(*) FILTER (WHERE a.status = 'COMPLETED') AS trips,
                       count(*) FILTER (WHERE a.status = 'COMPLETED' AND a.purpose = 'FINISHED_PRODUCT_DELIVERY') AS deliveries,
                       coalesce(sum(a.trips_done) FILTER (WHERE a.purpose = 'RAW_MATERIAL_PICKUP'), 0) AS loads,
                       coalesce((SELECT sum(t.distance_km) FROM fleet.trip_tracking t JOIN fleet.appointments x ON x.id = t.appointment_id
                                 WHERE x.driver_id = :d AND x.depart_at >= :since), 0) AS tracked_km,
                       (SELECT count(*) FROM fleet.trip_events e JOIN fleet.appointments x ON x.id = e.appointment_id
                        WHERE x.driver_id = :d AND x.depart_at >= :since AND e.kind = 'OFF_ROUTE') AS off_route,
                       (SELECT count(*) FROM fleet.driver_events e WHERE e.driver_id = :d AND e.kind IN ('INCIDENT','WARNING')
                        AND e.happened_on >= CAST(:since AS date)) AS incidents
                FROM fleet.appointments a WHERE a.driver_id = :d AND a.depart_at >= :since
                """).param("d", id).param("since", since).query().singleRow());
        return out;
    }

    /** Something to remember about a driver: an incident, a warning, training, a renewed licence or medical. */
    public DriverEvent addEvent(UUID driverId, EventInput in) {
        driver(driverId);
        EventInput e = in == null ? new EventInput(null, null, null, null, null) : in;
        String kind = upper(e.kind());
        if (!EVENT_KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose incident, warning, training, commendation, licence, medical or note.");
        }
        String title = OperationsAccess.requiredText(e.title(), 200, "Say what happened in a few words.");
        if (title.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Say what happened in a few words.");
        }
        LocalDate on = e.happenedOn() != null ? e.happenedOn() : clock.today();
        if (on.isAfter(clock.today())) {
            throw new BusinessRuleException("IN_THE_FUTURE", "Record what has happened.");
        }
        if (e.appointmentId() != null) {
            UUID who = jdbc.sql("SELECT driver_id FROM fleet.appointments WHERE id = :a").param("a", e.appointmentId()).query(UUID.class).optional()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRIP", "That trip doesn't exist."));
            if (!who.equals(driverId)) {
                throw new BusinessRuleException("WRONG_TRIP", "That trip was driven by someone else.");
            }
        }
        UUID id = event(driverId, kind, on, title, OperationsAccess.text(e.detail(), 2000, "The detail"), e.appointmentId());
        audit.record("fleet.driver_event", "driver", driverId, null, Map.of("kind", kind, "title", title, "on", on.toString()));
        return jdbc.sql("""
                SELECT e.id, e.kind, e.happened_on, e.title, e.detail, e.appointment_id, a.appt_no, e.recorded_name, e.created_at
                FROM fleet.driver_events e LEFT JOIN fleet.appointments a ON a.id = e.appointment_id WHERE e.id = :id
                """).param("id", id).query(DriverEvent.class).single();
    }

    /**
     * Ties a driver to a sign-in with the driver role, so they see their own trips on their phone; null unlinks it. A sign-in
     * belongs to one driver.
     */
    public DriverView linkSignIn(UUID driverId, String userId) {
        DriverView before = driver(driverId);
        String user = userId == null || userId.isBlank() ? null : userId.strip();
        String name = null;
        if (user != null) {
            StaffApi.Member m = staff.withRole(Roles.DRIVER).stream().filter(x -> x.id().equals(user)).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("NOT_A_DRIVER_SIGN_IN",
                            "Choose an active sign-in with the driver role. Give the role in Manage Staff first."));
            name = m.name() + " (" + m.username() + ")";
            jdbc.sql("SELECT name FROM fleet.drivers WHERE user_id = :u AND id <> :id").param("u", user).param("id", driverId).query(String.class)
                    .optional().ifPresent(other -> {
                        throw new BusinessRuleException("SIGN_IN_TAKEN", "That sign-in is already " + other + "'s.");
                    });
        }
        jdbc.sql("UPDATE fleet.drivers SET user_id = :u, user_name = :n, version = version + 1, updated_at = now() WHERE id = :id")
                .param("u", user).param("n", name).param("id", driverId).update();
        DriverView after = driver(driverId);
        audit.record("fleet.driver_sign_in", "driver", driverId, Map.of("signIn", String.valueOf(before.userName())),
                Map.of("signIn", String.valueOf(name)));
        return after;
    }

    /** Sign-ins with the driver role, and which driver each belongs to. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> driverSignIns() {
        Map<String, String> linked = new LinkedHashMap<>();
        jdbc.sql("SELECT user_id, name FROM fleet.drivers WHERE user_id IS NOT NULL").query().listOfRows()
                .forEach(r -> linked.put((String) r.get("user_id"), (String) r.get("name")));
        return staff.withRole(Roles.DRIVER).stream().map(m -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", m.id());
            row.put("username", m.username());
            row.put("name", m.name());
            row.put("email", m.email());
            row.put("driver", linked.get(m.id()));
            return row;
        }).toList();
    }

    private UUID event(UUID driverId, String kind, LocalDate on, String title, String detail, UUID appointmentId) {
        CurrentUser u = CurrentUserProvider.current();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.driver_events (id, driver_id, kind, happened_on, title, detail, appointment_id, recorded_by, recorded_name)
                VALUES (:id, :d, :kind, :on, :title, :detail, :a, :by, :byName)
                """).param("id", id).param("d", driverId).param("kind", kind).param("on", on)
                .param("title", title.length() > 200 ? title.substring(0, 200) : title).param("detail", detail).param("a", appointmentId)
                .param("by", u.id()).param("byName", u.label()).update();
        return id;
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "ON_LEAVE" -> "On leave";
            case "SUSPENDED" -> "Suspended";
            case "LEFT" -> "Left the company";
            default -> "Back driving";
        };
    }

    private static String phone(String value, String field) {
        String phone = OperationsAccess.text(value, 20, field);
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the phone number in digits, for example 024 412 3456.");
        }
        return phone;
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
                SELECT 'DRIVER', id, name, 'Driving licence', licence_until FROM fleet.drivers WHERE status <> 'LEFT' AND licence_until <= :by
                UNION ALL
                SELECT 'DRIVER', id, name, 'Medical certificate', medical_until FROM fleet.drivers
                  WHERE status <> 'LEFT' AND medical_until IS NOT NULL AND medical_until <= :by
                UNION ALL
                SELECT 'TRUCK', v.id, v.reg_no, 'Service', s.next_due_on FROM fleet.vehicles v
                  JOIN LATERAL (SELECT next_due_on FROM fleet.service_records r WHERE r.vehicle_id = v.id
                                ORDER BY r.done_on DESC, r.created_at DESC LIMIT 1) s ON true
                  WHERE v.status <> 'RETIRED' AND s.next_due_on <= :by
                ORDER BY expires NULLS FIRST
                """).param("by", warnBy).query(Expiring.class).list();
        long betweenLoads = count("SELECT count(*) FROM fleet.appointments WHERE status = 'BETWEEN_TRIPS'");
        long driversAway = count("SELECT count(*) FROM fleet.drivers WHERE status IN ('ON_LEAVE','SUSPENDED')");
        return new Summary(available, maintenance, onTrip, bookedToday, warnDays, expiring, brokenDown, betweenLoads, driversAway);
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
                              UUID openBreakdownId, String openBreakdown, LocalDate serviceDue, String fuelType, BigDecimal tankLitres,
                              Integer odometerKm, OffsetDateTime odometerAt, String betweenLoads, String holdReason, OffsetDateTime heldAt,
                              String heldName, long bookings) {
    }

    public record VehicleInput(String regNo, String kind, String makeModel, BigDecimal capacityT, String status, LocalDate roadworthyUntil,
                               LocalDate insuranceUntil, BigDecimal storedTareKg, String notes, Integer version, String fuelType,
                               BigDecimal tankLitres, Integer odometerKm) {

        public VehicleInput(String regNo, String kind, String makeModel, BigDecimal capacityT, String status, LocalDate roadworthyUntil,
                            LocalDate insuranceUntil, BigDecimal storedTareKg, String notes, Integer version) {
            this(regNo, kind, makeModel, capacityT, status, roadworthyUntil, insuranceUntil, storedTareKg, notes, version, null, null, null);
        }
    }

    public record DriverView(UUID id, String name, String phone, String licenceNo, String licenceClass, LocalDate licenceUntil,
                             boolean active, int version, OffsetDateTime updatedAt, String onTrip, String staffNo, String status,
                             String statusReason, LocalDate statusUntil, String userId, String userName, String nationalId, String address,
                             String emergencyName, String emergencyPhone, LocalDate hiredOn, LocalDate medicalUntil, UUID defaultVehicleId,
                             String defaultVehicleReg, String notes, OffsetDateTime nextBooking) {
    }

    /**
     * A driver's record. {@code status} (ACTIVE, ON_LEAVE, SUSPENDED, LEFT) takes over from {@code active}, which is still
     * read when no status is sent: false is LEFT. On leave and suspended need a reason.
     */
    public record DriverInput(String name, String phone, String licenceNo, String licenceClass, LocalDate licenceUntil, Boolean active,
                              Integer version, String status, String statusReason, LocalDate statusUntil, String staffNo, String nationalId,
                              String address, String emergencyName, String emergencyPhone, LocalDate hiredOn, LocalDate medicalUntil,
                              UUID defaultVehicleId, String notes) {

        public DriverInput(String name, String phone, String licenceNo, String licenceClass, LocalDate licenceUntil, Boolean active,
                           Integer version) {
            this(name, phone, licenceNo, licenceClass, licenceUntil, active, version, null, null, null, null, null, null, null, null, null, null,
                    null, null);
        }
    }

    public record EventInput(String kind, LocalDate happenedOn, String title, String detail, UUID appointmentId) {
    }

    public record DriverEvent(UUID id, String kind, LocalDate happenedOn, String title, String detail, UUID appointmentId, String apptNo,
                              String recordedName, OffsetDateTime createdAt) {
    }

    public record Expiring(String kind, UUID id, String label, String document, LocalDate expires) {
    }

    public record Summary(long available, long maintenance, long onTrip, long bookedToday, int warningDays, List<Expiring> expiring,
                          long brokenDown, long betweenLoads, long driversAway) {
    }
}
