package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.FleetApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
 * Appointments for company trucks going out. Trucks leave at the gate; a raw-material pickup comes back
 * over the weighbridge, whose receipt ticket closes the trip; a delivery leaves on its loading slip.
 */
@Service
@Transactional
public class Appointments implements FleetApi {

    static final Set<String> PURPOSES = Set.of("RAW_MATERIAL_PICKUP", "FINISHED_PRODUCT_DELIVERY", "OTHER");
    private static final Duration LONGEST_TRIP = Duration.ofDays(7);

    static final String SELECT = """
            SELECT a.id, a.appt_no, a.purpose, a.status, a.vehicle_id, v.reg_no AS vehicle_reg, v.fleet_no, v.kind AS vehicle_kind,
                   v.capacity_t, a.driver_id, d.name AS driver_name, d.phone AS driver_phone, a.depart_at, a.return_by,
                   a.supplier_id, a.supplier_name, a.item_code, a.expected_tonnes, a.pickup_location, a.order_id, a.order_no,
                   a.customer_name, a.destination, a.note, a.trip_ref, a.departed_at, a.returned_at, a.completed_at,
                   a.cancelled_at, a.cancel_reason, a.created_name, a.created_at, a.version, a.replaces_id,
                   (SELECT r.appt_no FROM fleet.appointments r WHERE r.id = a.replaces_id) AS replaces_no, a.replaced_at,
                   (SELECT x.appt_no FROM fleet.appointments x WHERE x.replaces_id = a.id AND x.status <> 'CANCELLED' LIMIT 1) AS relieved_by
            FROM fleet.appointments a
            JOIN fleet.vehicles v ON v.id = a.vehicle_id
            JOIN fleet.drivers d ON d.id = a.driver_id
            """;

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;

    private final com.pms.finance.sales.LoadingApi loading;

    public Appointments(JdbcClient jdbc, InventoryApi inventory, NumberSeries numbers, AuditService audit, FinanceClock clock,
                        OperationsAccess access, com.pms.finance.sales.LoadingApi loading) {
        this.loading = loading;
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<AppointmentView> list(LocalDate from, LocalDate to, String status, String purpose) {
        LocalDate f = from != null ? from : clock.today().minusDays(7);
        LocalDate t = to != null ? to : clock.today().plusDays(30);
        if (t.isBefore(f) || f.plusDays(370).isBefore(t)) {
            throw new BusinessRuleException("BAD_RANGE", "Choose a date range of up to a year.");
        }
        return jdbc.sql(SELECT + """
                 WHERE a.depart_at >= :from AND a.depart_at < :to
                   AND (CAST(:status AS text) IS NULL OR a.status = :status)
                   AND (CAST(:purpose AS text) IS NULL OR a.purpose = :purpose)
                 ORDER BY a.depart_at, a.appt_no LIMIT 1000""")
                .param("from", f.atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("to", t.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("status", blankUpper(status)).param("purpose", blankUpper(purpose)).query(AppointmentView.class).list();
    }

    @Transactional(readOnly = true)
    public AppointmentView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE a.id = :id").param("id", id).query(AppointmentView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Appointment", id));
    }

    /** Confirmed delivery orders a company truck can be booked for. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> deliverableOrders() {
        return jdbc.sql("""
                SELECT o.id, o.order_no, o.status, o.scheduled_date, o.tonnes, o.trucks, c.name AS customer_name,
                       s.name AS site_name, s.address AS site_address,
                       bool_or(l.uom = 'TONNE') AS bulk,
                       (SELECT count(*) FROM fleet.appointments a WHERE a.order_id = o.id AND a.status <> 'CANCELLED') AS booked
                FROM sales.orders o
                JOIN customers.customers c ON c.id = o.customer_id
                LEFT JOIN sales.delivery_sites s ON s.id = o.site_id
                LEFT JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
                WHERE o.status IN ('CONFIRMED','LOADING') AND o.collection = 'DELIVERY'
                GROUP BY o.id, c.name, s.name, s.address
                ORDER BY o.scheduled_date NULLS LAST, o.order_no LIMIT 300
                """).query().listOfRows();
    }

    /** Suppliers a raw-material pickup can be booked from. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> suppliers() {
        return jdbc.sql("""
                SELECT id, code, name, category FROM payables.suppliers
                WHERE status = 'ACTIVE' AND category IN ('RAW_MATERIAL','PACKAGING','LOGISTICS') ORDER BY name
                """).query().listOfRows();
    }

    /** Raw materials a pickup can collect: code and name only, no stock figures. */
    public List<Map<String, Object>> materials() {
        return inventory.rawMaterials().stream().map(i -> Map.<String, Object>of("code", i.code(), "name", i.name())).toList();
    }

    /* ================================================================ booking */

    public AppointmentView book(BookingInput in) {
        Booking b = validate(null, in);
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO fleet.appointments (id, appt_no, purpose, vehicle_id, driver_id, depart_at, return_by, supplier_id,
                    supplier_name, item_code, expected_tonnes, pickup_location, order_id, order_no, customer_name, destination, note,
                    created_by, created_name)
                VALUES (:id, :no, :purpose, :vehicle, :driver, :depart, :ret, :supplier, :supplierName, :item, :tonnes, :pickup,
                    :order, :orderNo, :customer, :destination, :note, :by, :byName)
                """).param("id", id).param("no", numbers.next("APT", clock.today().getYear())).param("purpose", b.purpose())
                .param("vehicle", b.vehicleId()).param("driver", b.driverId()).param("depart", b.departAt()).param("ret", b.returnBy())
                .param("supplier", b.supplierId()).param("supplierName", b.supplierName()).param("item", b.itemCode())
                .param("tonnes", b.expectedTonnes()).param("pickup", b.pickupLocation()).param("order", b.orderId())
                .param("orderNo", b.orderNo()).param("customer", b.customerName()).param("destination", b.destination())
                .param("note", b.note()).param("by", u.id()).param("byName", u.label()).update();
        nameOnSlip(id);
        AppointmentView created = get(id);
        audit.record("fleet.appointment_booked", "appointment", id, null, created);
        return created;
    }

    public AppointmentView change(UUID id, BookingInput in) {
        AppointmentView before = lock(id);
        if (!"SCHEDULED".equals(before.status())) {
            throw new BusinessRuleException("NOT_SCHEDULED", before.apptNo() + " is " + label(before.status()) + " and can no longer be changed.");
        }
        if (before.relief()) {
            throw new BusinessRuleException("RELIEF_TRIP", before.apptNo() + " is a relief trip for " + before.replacesNo()
                    + ": use Replace truck to change its truck or driver.");
        }
        Booking b = validate(id, in);
        int n = jdbc.sql("""
                UPDATE fleet.appointments SET purpose = :purpose, vehicle_id = :vehicle, driver_id = :driver, depart_at = :depart,
                    return_by = :ret, supplier_id = :supplier, supplier_name = :supplierName, item_code = :item, expected_tonnes = :tonnes,
                    pickup_location = :pickup, order_id = :order, order_no = :orderNo, customer_name = :customer,
                    destination = :destination, note = :note, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("purpose", b.purpose()).param("vehicle", b.vehicleId()).param("driver", b.driverId())
                .param("depart", b.departAt()).param("ret", b.returnBy()).param("supplier", b.supplierId())
                .param("supplierName", b.supplierName()).param("item", b.itemCode()).param("tonnes", b.expectedTonnes())
                .param("pickup", b.pickupLocation()).param("order", b.orderId()).param("orderNo", b.orderNo())
                .param("customer", b.customerName()).param("destination", b.destination()).param("note", b.note()).param("id", id)
                .param("v", in.version() == null ? before.version() : in.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this appointment at the same time. Open it again.");
        }
        if (!before.vehicleId().equals(b.vehicleId()) || !before.driverId().equals(b.driverId())) {
            newPasses(id);
        }
        takeOffSlip(before);
        nameOnSlip(id);
        AppointmentView after = get(id);
        audit.record("fleet.appointment_changed", "appointment", id, before, after);
        return after;
    }

    /**
     * Another truck (and, if chosen, another driver) takes a booking that hasn't left yet, typically because its truck
     * broke down. A departure time already past moves to now, keeping the trip's length. The old pass stops working.
     */
    public AppointmentView replaceTruck(UUID id, ReplaceInput in) {
        String why = OperationsAccess.requiredText(in == null ? null : in.reason(), 300, "Say why the truck is replaced.");
        AppointmentView a = lock(id);
        if (!"SCHEDULED".equals(a.status())) {
            throw new BusinessRuleException("NOT_SCHEDULED", a.apptNo() + " is " + label(a.status())
                    + (Set.of("DEPARTED", "RETURNED").contains(a.status()) ? ": send a relief truck from its breakdown instead." : "."));
        }
        if (in.vehicleId() == null) {
            throw new BusinessRuleException("TRUCK_AND_DRIVER", "Choose the truck that takes over.");
        }
        UUID driver = in.driverId() != null ? in.driverId() : a.driverId();
        if (in.vehicleId().equals(a.vehicleId()) && driver.equals(a.driverId())) {
            throw new BusinessRuleException("SAME_TRUCK", "Choose a different truck or driver.");
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime depart = a.departAt().isBefore(now) ? now : a.departAt();
        OffsetDateTime ret = depart.plus(Duration.between(a.departAt(), a.returnBy()));
        AppointmentView after;
        if (a.relief()) {
            // A relief trip carries a load already out on the road: only the truck, driver and times change.
            Map<String, Object> v = reliefTruck(a, in.vehicleId(), driver, depart, ret);
            jdbc.sql("""
                    UPDATE fleet.appointments SET vehicle_id = :v, driver_id = :d, depart_at = :depart, return_by = :ret,
                        version = version + 1, updated_at = now() WHERE id = :id
                    """).param("v", in.vehicleId()).param("d", driver).param("depart", depart).param("ret", ret).param("id", id).update();
            newPasses(id);
            after = get(id);
            if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && a.tripRef() != null) {
                loading.loadTransferred(a.tripRef(), a.vehicleReg(), (String) v.get("reg_no"), why);
            }
        } else {
            after = change(id, new BookingInput(a.purpose(), in.vehicleId(), driver, depart, ret, a.supplierId(), a.itemCode(),
                    a.expectedTonnes(), a.pickupLocation(), a.orderId(), a.destination(), a.note(), a.version()));
        }
        audit.record("fleet.truck_replaced", "appointment", id,
                Map.of("truck", a.vehicleReg(), "driver", a.driverName()),
                Map.of("truck", after.vehicleReg(), "driver", after.driverName(), "reason", why));
        return after;
    }

    /**
     * A relief truck takes over a trip that is out on the road and whose truck broke down: the trip becomes REPLACED,
     * which frees its truck and driver, and a relief trip with the same load and destination starts. Called from a
     * breakdown, whose number and place go on the relief trip.
     */
    public AppointmentView relieve(UUID tripId, ReliefInput in, String breakdownNo, String place) {
        AppointmentView trip = lock(tripId);
        if (!"DEPARTED".equals(trip.status())) {
            throw new BusinessRuleException("NOT_OUT", trip.apptNo() + " is " + label(trip.status())
                    + ("RETURNED".equals(trip.status()) ? ": the truck is already back at the plant." : ", not out on the road."));
        }
        if (trip.relievedBy() != null) {
            throw new BusinessRuleException("ALREADY_RELIEVED", trip.apptNo() + " is already taken over by " + trip.relievedBy() + ".");
        }
        if (in == null || in.vehicleId() == null || in.driverId() == null) {
            throw new BusinessRuleException("TRUCK_AND_DRIVER", "Choose the relief truck and its driver.");
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime depart = in.departAt() != null ? in.departAt() : now;
        if (depart.isBefore(now.minusHours(1))) {
            throw new BusinessRuleException("IN_THE_PAST", "The relief truck leaves from now on.");
        }
        OffsetDateTime ret = in.returnBy() != null ? in.returnBy() : defaultReturn(trip, depart);
        if (!ret.isAfter(depart)) {
            throw new BusinessRuleException("BAD_TIMES", "The relief truck must be due back after it leaves.");
        }
        if (Duration.between(depart, ret).compareTo(LONGEST_TRIP) > 0) {
            throw new BusinessRuleException("TRIP_TOO_LONG", "A trip can be booked for up to 7 days.");
        }
        // The broken-down trip ends first, so its driver may go on the relief truck.
        jdbc.sql("UPDATE fleet.appointments SET status = 'REPLACED', replaced_at = :at, version = version + 1, updated_at = now() WHERE id = :id")
                .param("at", now).param("id", tripId).update();
        Map<String, Object> v = reliefTruck(trip, in.vehicleId(), in.driverId(), depart, ret);
        String extra = OperationsAccess.text(in.note(), 300, "The note");
        String note = "Relief for " + trip.apptNo() + ": " + trip.vehicleReg() + " broke down (" + breakdownNo + ") at " + place + "."
                + (extra != null ? " " + extra : "");
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO fleet.appointments (id, appt_no, purpose, vehicle_id, driver_id, depart_at, return_by, supplier_id,
                    supplier_name, item_code, expected_tonnes, pickup_location, order_id, order_no, customer_name, destination, note,
                    trip_ref, replaces_id, created_by, created_name)
                VALUES (:id, :no, :purpose, :vehicle, :driver, :depart, :ret, :supplier, :supplierName, :item, :tonnes, :pickup,
                    :order, :orderNo, :customer, :destination, :note, :ref, :replaces, :by, :byName)
                """).param("id", id).param("no", numbers.next("APT", clock.today().getYear())).param("purpose", trip.purpose())
                .param("vehicle", in.vehicleId()).param("driver", in.driverId()).param("depart", depart).param("ret", ret)
                .param("supplier", trip.supplierId()).param("supplierName", trip.supplierName()).param("item", trip.itemCode())
                .param("tonnes", trip.expectedTonnes()).param("pickup", trip.pickupLocation()).param("order", trip.orderId())
                .param("orderNo", trip.orderNo()).param("customer", trip.customerName())
                .param("destination", trip.destination()).param("note", note)
                .param("ref", "FINISHED_PRODUCT_DELIVERY".equals(trip.purpose()) ? trip.tripRef() : null)
                .param("replaces", tripId).param("by", u.id()).param("byName", u.label()).update();
        if ("FINISHED_PRODUCT_DELIVERY".equals(trip.purpose()) && trip.tripRef() != null) {
            loading.loadTransferred(trip.tripRef(), trip.vehicleReg(), (String) v.get("reg_no"), "broke down at " + place + " (" + breakdownNo + ")");
        }
        AppointmentView relief = get(id);
        audit.record("fleet.relief_sent", "appointment", id, Map.of("trip", trip.apptNo(), "truck", trip.vehicleReg()),
                Map.of("relief", relief.apptNo(), "truck", relief.vehicleReg(), "driver", relief.driverName(), "breakdown", breakdownNo));
        return relief;
    }

    /** Trucks and drivers that could take over a booking (not yet left) or a trip out on the road, fitting ones first. */
    @Transactional(readOnly = true)
    public ReplacementOptions replacementOptions(UUID id) {
        AppointmentView a = get(id);
        OffsetDateTime now = clock.now();
        OffsetDateTime depart;
        OffsetDateTime ret;
        String mode;
        if ("SCHEDULED".equals(a.status())) {
            mode = "REPLACE";
            depart = a.departAt().isBefore(now) ? now : a.departAt();
            ret = depart.plus(Duration.between(a.departAt(), a.returnBy()));
        } else if ("DEPARTED".equals(a.status()) && a.relievedBy() == null) {
            mode = "RELIEF";
            depart = now;
            ret = defaultReturn(a, now);
        } else {
            return new ReplacementOptions("NONE", null, null, null, null, List.of(), List.of());
        }
        LocalDate lastDay = ret.atZoneSameInstant(clock.zone()).toLocalDate();
        String kindNeeded = kindNeeded(a);
        BigDecimal load = loadTonnes(a);
        List<Candidate> trucks = jdbc.sql("""
                SELECT v.id, v.fleet_no, v.reg_no, v.kind, v.capacity_t, v.status, v.roadworthy_until, v.insurance_until,
                       (SELECT x.appt_no FROM fleet.appointments x WHERE x.vehicle_id = v.id AND x.id <> :self
                          AND x.status IN ('SCHEDULED','DEPARTED') AND tstzrange(x.depart_at, x.return_by) && tstzrange(:d, :r) LIMIT 1) AS clash,
                       (SELECT x.appt_no FROM fleet.appointments x WHERE x.vehicle_id = v.id AND x.id <> :self
                          AND x.status IN ('DEPARTED','RETURNED') LIMIT 1) AS out_on
                FROM fleet.vehicles v WHERE v.id <> :vehicle AND v.status <> 'RETIRED'
                """).param("self", id).param("vehicle", a.vehicleId()).param("d", depart).param("r", ret).query().listOfRows().stream()
                .map(r -> {
                    String kind = (String) r.get("kind");
                    BigDecimal cap = (BigDecimal) r.get("capacity_t");
                    LocalDate rw = (LocalDate) date(r.get("roadworthy_until"));
                    LocalDate ins = (LocalDate) date(r.get("insurance_until"));
                    String why = !"AVAILABLE".equals(r.get("status")) ? capital(label((String) r.get("status")))
                            : !kindFits(kindNeeded, kind) ? kindLabel(kindNeeded)
                            : load != null && cap.compareTo(load) < 0 ? "Carries " + plain(cap) + " t; the load is " + plain(load) + " t"
                            : rw == null || ins == null ? "Papers not recorded"
                            : rw.isBefore(lastDay) ? "Roadworthy runs out " + rw
                            : ins.isBefore(lastDay) ? "Insurance runs out " + ins
                            // A truck out now can still take a later booking if it is back in time (the clash says if not);
                            // a relief leaves now, so it must be at the plant.
                            : "RELIEF".equals(mode) && r.get("out_on") != null ? "Out on " + r.get("out_on")
                            : r.get("clash") != null ? "Booked on " + r.get("clash") : null;
                    return new Candidate((UUID) r.get("id"), (String) r.get("reg_no"), r.get("fleet_no") + " · " + capital(label(kind)),
                            kind, cap, why == null, why);
                })
                .sorted(java.util.Comparator.comparing((Candidate c) -> !c.fits())
                        .thenComparing(c -> load == null ? BigDecimal.ZERO : c.capacityT().subtract(load).abs())
                        .thenComparing(Candidate::label))
                .toList();
        List<Candidate> drivers = jdbc.sql("""
                SELECT d.id, d.name, d.phone, d.licence_until, d.active,
                       (SELECT x.appt_no FROM fleet.appointments x WHERE x.driver_id = d.id AND x.id <> :self
                          AND x.status IN ('SCHEDULED','DEPARTED') AND tstzrange(x.depart_at, x.return_by) && tstzrange(:d, :r) LIMIT 1) AS clash
                FROM fleet.drivers d WHERE d.active ORDER BY d.name
                """).param("self", id).param("d", depart).param("r", ret).query().listOfRows().stream()
                .map(r -> {
                    LocalDate licence = (LocalDate) date(r.get("licence_until"));
                    String why = licence.isBefore(lastDay) ? "Licence runs out " + licence
                            : r.get("clash") != null ? "Booked on " + r.get("clash") : null;
                    boolean current = r.get("id").equals(a.driverId());
                    return new Candidate((UUID) r.get("id"), (String) r.get("name"),
                            (current ? "Driver on " + a.apptNo() : Optional.ofNullable((String) r.get("phone")).orElse("")), null, null,
                            why == null, why);
                })
                .sorted(java.util.Comparator.comparing((Candidate c) -> !c.fits()).thenComparing(Candidate::label))
                .toList();
        return new ReplacementOptions(mode, depart, ret, load, kindNeeded, trucks, drivers);
    }

    /** The relief truck must be free, fit and in date, of a kind that carries the load, and big enough for it. */
    private Map<String, Object> reliefTruck(AppointmentView trip, UUID vehicleId, UUID driverId, OffsetDateTime depart, OffsetDateTime ret) {
        LocalDate lastDay = ret.atZoneSameInstant(clock.zone()).toLocalDate();
        Map<String, Object> v = truck(vehicleId, lastDay);
        String reg = (String) v.get("reg_no");
        String need = kindNeeded(trip);
        if (!kindFits(need, (String) v.get("kind"))) {
            throw new BusinessRuleException("WRONG_TRUCK", reg + " can't take this load: " + kindLabel(need).toLowerCase(Locale.ROOT) + ".");
        }
        BigDecimal load = loadTonnes(trip);
        BigDecimal cap = (BigDecimal) v.get("capacity_t");
        if (load != null && cap.compareTo(load) < 0) {
            throw new BusinessRuleException("TOO_SMALL", reg + " carries " + plain(cap) + " t; the load is " + plain(load) + " t.");
        }
        Map<String, Object> d = driver(driverId, lastDay);
        overlap("vehicle_id", vehicleId, trip.id(), depart, ret, reg + " is already booked");
        overlap("driver_id", driverId, trip.id(), depart, ret, d.get("name") + " is already booked");
        Long out = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED') AND id <> :id")
                .param("v", vehicleId).param("id", trip.id()).query(Long.class).single();
        if (out > 0) {
            throw new BusinessRuleException("TRUCK_OUT", reg + " is out on another trip.");
        }
        return v;
    }

    /** TANKER for bulk cement, NOT_TANKER for bagged cement and raw materials, ANY for errands. */
    private String kindNeeded(AppointmentView a) {
        return switch (a.purpose()) {
            case "RAW_MATERIAL_PICKUP" -> "NOT_TANKER";
            case "FINISHED_PRODUCT_DELIVERY" -> {
                Optional<com.pms.finance.sales.LoadingApi.Slip> slip = a.tripRef() == null ? Optional.empty() : loading.find(a.tripRef());
                if (slip.isPresent()) {
                    yield slip.get().bagged() ? "NOT_TANKER" : "TANKER";
                }
                yield "TANKER".equals(a.vehicleKind()) ? "TANKER" : "NOT_TANKER";
            }
            default -> "ANY";
        };
    }

    /** What the truck carries or is to collect, in tonnes; null for an errand. */
    private BigDecimal loadTonnes(AppointmentView a) {
        if ("RAW_MATERIAL_PICKUP".equals(a.purpose())) {
            return a.expectedTonnes();
        }
        if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && a.tripRef() != null) {
            return loading.find(a.tripRef())
                    .map(s -> s.netKg() != null ? s.netKg().divide(new BigDecimal("1000"), 3, java.math.RoundingMode.HALF_UP) : s.tonnes())
                    .orElse(null);
        }
        return null;
    }

    private static boolean kindFits(String need, String kind) {
        return switch (need) {
            case "TANKER" -> "TANKER".equals(kind);
            case "NOT_TANKER" -> !"TANKER".equals(kind);
            default -> true;
        };
    }

    private static String kindLabel(String need) {
        return switch (need) {
            case "TANKER" -> "Bulk cement needs a tanker";
            case "NOT_TANKER" -> "A tanker can't carry this load";
            default -> "Any truck";
        };
    }

    /** A relief trip is due back when the broken-down trip was, or after as long a trip from now. */
    private OffsetDateTime defaultReturn(AppointmentView trip, OffsetDateTime from) {
        Duration length = Duration.between(trip.departAt(), trip.returnBy());
        OffsetDateTime ret = trip.returnBy().isAfter(from.plusHours(1)) ? trip.returnBy() : from.plus(length.compareTo(Duration.ofHours(2)) < 0
                ? Duration.ofHours(2) : length);
        return ret.isAfter(from.plus(LONGEST_TRIP)) ? from.plus(LONGEST_TRIP) : ret;
    }

    /** New pass codes: a pass printed for the old truck or driver no longer lets anyone through. */
    private void newPasses(UUID id) {
        jdbc.sql("""
                UPDATE fleet.appointments SET outbound_token = encode(gen_random_bytes(16), 'hex'),
                    inbound_token = encode(gen_random_bytes(16), 'hex') WHERE id = :id AND status = 'SCHEDULED'
                """).param("id", id).update();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String capital(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public AppointmentView cancel(UUID id, String reason) {
        String why = OperationsAccess.requiredText(reason, 300, "Say why the appointment is cancelled.");
        AppointmentView a = lock(id);
        if (!"SCHEDULED".equals(a.status())) {
            throw new BusinessRuleException("NOT_SCHEDULED", "Only a scheduled appointment can be cancelled; " + a.apptNo() + " is "
                    + label(a.status()) + (a.tripRef() != null ? " (trip ticket " + a.tripRef() + ")" : "") + ".");
        }
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = :r, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("r", why).param("id", id).update();
        if (a.relief()) {
            // No relief after all (the broken-down truck was fixed on the spot): its trip is out on the road again.
            AppointmentView trip = get(a.replacesId());
            overlap("driver_id", trip.driverId(), trip.id(), trip.departAt(), trip.returnBy(),
                    trip.driverName() + " has since been booked; replace the relief truck instead of cancelling it");
            overlap("vehicle_id", trip.vehicleId(), trip.id(), trip.departAt(), trip.returnBy(),
                    trip.vehicleReg() + " has since been booked; replace the relief truck instead of cancelling it");
            Long out = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED') AND id <> :id")
                    .param("v", trip.vehicleId()).param("id", trip.id()).query(Long.class).single();
            if (out > 0) {
                throw new BusinessRuleException("TRUCK_OUT", trip.vehicleReg() + " is out on another trip now; replace the relief truck instead.");
            }
            jdbc.sql("""
                    UPDATE fleet.appointments SET status = 'DEPARTED', replaced_at = NULL, inbound_used_at = NULL, version = version + 1,
                        updated_at = now() WHERE id = :id AND status = 'REPLACED'
                    """).param("id", trip.id()).update();
            jdbc.sql("UPDATE fleet.breakdowns SET relief_appointment_id = NULL, version = version + 1, updated_at = now() WHERE relief_appointment_id = :id")
                    .param("id", id).update();
            audit.record("fleet.relief_cancelled", "appointment", trip.id(), Map.of("status", "REPLACED", "relief", a.apptNo()),
                    Map.of("status", "DEPARTED", "reason", why));
            return get(id);
        }
        takeOffSlip(a);
        audit.record("fleet.appointment_cancelled", "appointment", id, Map.of("status", a.status()), Map.of("status", "CANCELLED", "reason", why));
        return get(id);
    }

    /**
     * The gate lets a truck out on its trip: a raw-material pickup or an errand. A raw-material pickup comes back over the
     * weighbridge, whose receipt ticket closes the trip; a delivery truck leaves on its loading slip.
     */
    public AppointmentView depart(UUID id) {
        AppointmentView a = lock(id);
        // A relief truck for a delivery leaves empty to meet the broken-down truck, so the gate records it here.
        if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && !a.relief()) {
            throw new BusinessRuleException("WEIGHBRIDGE_TRIP", "A delivery truck is weighed loaded and let out at the gate"
                    + (a.tripRef() != null ? " on slip " + a.tripRef() : "") + ": its departure is recorded there.");
        }
        if (!"SCHEDULED".equals(a.status())) {
            throw new BusinessRuleException("NOT_SCHEDULED", a.apptNo() + " is " + label(a.status()) + ".");
        }
        OffsetDateTime now = clock.now();
        readyToLeave(a, now.toLocalDate());
        jdbc.sql("UPDATE fleet.appointments SET status = 'DEPARTED', departed_at = :at, version = version + 1, updated_at = now() WHERE id = :id")
                .param("at", now).param("id", id).update();
        audit.record("fleet.trip_departed", "appointment", id, Map.of("status", "SCHEDULED"), Map.of("status", "DEPARTED", "at", now.toString()));
        return get(id);
    }

    /** The gate records the truck back: the delivery or errand is done. */
    public AppointmentView arrive(UUID id) {
        AppointmentView a = lock(id);
        if ("RAW_MATERIAL_PICKUP".equals(a.purpose())) {
            throw new BusinessRuleException("WEIGHBRIDGE_TRIP", "A raw-material pickup comes back through the weighbridge: weigh the truck loaded there.");
        }
        if (!"DEPARTED".equals(a.status())) {
            throw new BusinessRuleException("NOT_OUT", a.apptNo() + " is " + label(a.status()) + ", not out.");
        }
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'COMPLETED', returned_at = :at, completed_at = :at, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("at", now).param("id", id).update();
        audit.record("fleet.trip_completed", "appointment", id, Map.of("status", "DEPARTED"), Map.of("status", "COMPLETED", "at", now.toString()));
        return get(id);
    }

    /** A delivery booking puts its truck and driver on the order's next loading slip without a truck. */
    private void nameOnSlip(UUID id) {
        AppointmentView a = get(id);
        if (!"FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) || a.orderId() == null) {
            jdbc.sql("UPDATE fleet.appointments SET trip_ref = NULL WHERE id = :id AND purpose <> 'RAW_MATERIAL_PICKUP'").param("id", id).update();
            return;
        }
        com.pms.finance.sales.LoadingApi.Slip slip = loading.assignCompanyTruck(a.orderId(), a.vehicleReg(), a.driverName(), a.driverPhone());
        loading.schedulePickup(slip.id(), a.departAt());
        jdbc.sql("UPDATE fleet.appointments SET trip_ref = :slip WHERE id = :id").param("slip", slip.slipNo()).param("id", id).update();
    }

    /** The booking changed or was cancelled: the truck comes off the slip it was named on, if that slip hasn't been used. */
    private void takeOffSlip(AppointmentView before) {
        if ("FINISHED_PRODUCT_DELIVERY".equals(before.purpose()) && before.tripRef() != null) {
            loading.find(before.tripRef()).ifPresent(slip -> loading.releaseCompanyTruck(slip.id(), before.vehicleReg()));
        }
    }

    @Override
    public void deliveryLeft(String slipNo, String vehicleReg, OffsetDateTime at) {
        jdbc.sql("""
                SELECT id, appt_no FROM fleet.appointments WHERE purpose = 'FINISHED_PRODUCT_DELIVERY' AND trip_ref = :slip AND status = 'SCHEDULED'
                  AND replaces_id IS NULL
                FOR UPDATE
                """).param("slip", slipNo).query().listOfRows().forEach(r -> {
            jdbc.sql("UPDATE fleet.appointments SET status = 'DEPARTED', departed_at = :at, version = version + 1, updated_at = now() WHERE id = :id")
                    .param("at", at).param("id", r.get("id")).update();
            audit.record("fleet.trip_departed", "appointment", r.get("id"), Map.of("status", "SCHEDULED"),
                    Map.of("status", "DEPARTED", "at", at.toString(), "slip", slipNo, "truck", String.valueOf(vehicleReg)));
        });
    }

    /* ================================================================ for the weighbridge */

    @Override
    @Transactional(readOnly = true)
    public Optional<Vehicle> vehicleByReg(String reg) {
        String key = OperationsAccess.regKey(reg);
        if (key == null || key.isEmpty()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT id, fleet_no, reg_no, kind, capacity_t, status, stored_tare_kg, stored_tare_at, roadworthy_until, insurance_until
                FROM fleet.vehicles WHERE reg_key = :k
                """).param("k", key).query(Vehicle.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Appointment> appointment(UUID id) {
        return jdbc.sql(API_SELECT + " WHERE a.id = :id").param("id", id).query(Appointment.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Appointment> duePickup(UUID vehicleId, OffsetDateTime at) {
        return jdbc.sql(API_SELECT + """
                 WHERE a.vehicle_id = :v AND a.purpose = 'RAW_MATERIAL_PICKUP' AND a.status = 'SCHEDULED'
                   AND a.depart_at <= :latest AND a.return_by >= :at
                 ORDER BY a.depart_at LIMIT 1""")
                .param("v", vehicleId).param("latest", at.plusHours(6)).param("at", at).query(Appointment.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Appointment> pickupOut(UUID vehicleId) {
        return jdbc.sql(API_SELECT + " WHERE a.vehicle_id = :v AND a.purpose = 'RAW_MATERIAL_PICKUP' AND a.status = 'DEPARTED' ORDER BY a.departed_at DESC LIMIT 1")
                .param("v", vehicleId).query(Appointment.class).optional();
    }

    @Override
    public void pickupReceived(UUID appointmentId, String ticketNo, OffsetDateTime at) {
        AppointmentView a = lock(appointmentId);
        if (!"RAW_MATERIAL_PICKUP".equals(a.purpose()) || !Set.of("SCHEDULED", "DEPARTED", "RETURNED").contains(a.status())) {
            return;
        }
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'COMPLETED', departed_at = coalesce(departed_at, :at), returned_at = coalesce(returned_at, :at),
                    completed_at = :at, trip_ref = coalesce(trip_ref, :t), version = version + 1, updated_at = now() WHERE id = :id
                """).param("at", at).param("t", ticketNo).param("id", appointmentId).update();
        audit.record("fleet.trip_completed", "appointment", appointmentId, Map.of("status", a.status()), Map.of("status", "COMPLETED", "ticket", ticketNo));
    }

    @Override
    public void tripDeparted(UUID appointmentId, String ticketNo, OffsetDateTime at) {
        AppointmentView a = lock(appointmentId);
        if (!"RAW_MATERIAL_PICKUP".equals(a.purpose()) || !"SCHEDULED".equals(a.status())) {
            throw new BusinessRuleException("NOT_A_PICKUP", a.apptNo() + " is not a scheduled raw-material pickup.");
        }
        readyToLeave(a, at.atZoneSameInstant(clock.zone()).toLocalDate());
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'DEPARTED', departed_at = :at, trip_ref = :t, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("at", at).param("t", ticketNo).param("id", appointmentId).update();
        audit.record("fleet.trip_departed", "appointment", appointmentId, Map.of("status", "SCHEDULED"),
                Map.of("status", "DEPARTED", "ticket", ticketNo));
    }

    @Override
    public void tripReturned(UUID appointmentId, OffsetDateTime at) {
        move(appointmentId, "DEPARTED", "RETURNED", "returned_at", at);
    }

    @Override
    public void tripCompleted(UUID appointmentId, OffsetDateTime at) {
        move(appointmentId, "RETURNED", "COMPLETED", "completed_at", at);
    }

    @Override
    public void tripAbandoned(UUID appointmentId, String reason) {
        AppointmentView a = lock(appointmentId);
        if (!Set.of("DEPARTED", "RETURNED").contains(a.status())) {
            return;
        }
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'SCHEDULED', departed_at = NULL, returned_at = NULL, trip_ref = NULL,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("id", appointmentId).update();
        audit.record("fleet.trip_reopened", "appointment", appointmentId, Map.of("status", a.status(), "ticket", String.valueOf(a.tripRef())),
                Map.of("status", "SCHEDULED", "reason", reason));
    }

    @Override
    public void recordTare(UUID vehicleId, BigDecimal kg, OffsetDateTime at) {
        jdbc.sql("UPDATE fleet.vehicles SET stored_tare_kg = :kg, stored_tare_at = :at, updated_at = now() WHERE id = :id")
                .param("kg", kg).param("at", at).param("id", vehicleId).update();
    }

    private void move(UUID id, String from, String to, String column, OffsetDateTime at) {
        AppointmentView a = lock(id);
        if (!from.equals(a.status())) {
            throw new BusinessRuleException("BAD_STEP", a.apptNo() + " is " + label(a.status()) + ", not " + label(from) + ".");
        }
        jdbc.sql("UPDATE fleet.appointments SET status = :to, " + column + " = :at, version = version + 1, updated_at = now() WHERE id = :id")
                .param("to", to).param("at", at).param("id", id).update();
        audit.record("fleet.trip_" + to.toLowerCase(Locale.ROOT), "appointment", id, Map.of("status", from), Map.of("status", to));
    }

    private static final String API_SELECT = """
            SELECT a.id, a.appt_no, a.purpose, a.status, a.vehicle_id, v.reg_no AS vehicle_reg, a.driver_id, d.name AS driver_name,
                   d.phone AS driver_phone, a.supplier_id, a.supplier_name, a.item_code, a.expected_tonnes, a.depart_at, a.return_by,
                   a.trip_ref
            FROM fleet.appointments a JOIN fleet.vehicles v ON v.id = a.vehicle_id JOIN fleet.drivers d ON d.id = a.driver_id
            """;

    /* ================================================================ rules */

    private Booking validate(UUID id, BookingInput in) {
        String purpose = blankUpper(in.purpose());
        if (purpose == null || !PURPOSES.contains(purpose)) {
            throw new BusinessRuleException("BAD_PURPOSE", "Say whether the truck goes for raw materials, to deliver finished product, or another errand.");
        }
        if (in.departAt() == null || in.returnBy() == null) {
            throw new BusinessRuleException("TIMES_REQUIRED", "Enter when the truck leaves and when it is due back.");
        }
        OffsetDateTime depart = in.departAt();
        OffsetDateTime ret = in.returnBy();
        if (!ret.isAfter(depart)) {
            throw new BusinessRuleException("BAD_TIMES", "The truck must be due back after it leaves.");
        }
        if (Duration.between(depart, ret).compareTo(LONGEST_TRIP) > 0) {
            throw new BusinessRuleException("TRIP_TOO_LONG", "A trip can be booked for up to 7 days.");
        }
        if (depart.isBefore(clock.now().minusHours(1))) {
            throw new BusinessRuleException("IN_THE_PAST", "The departure time has passed. Book from now on.");
        }
        if (in.vehicleId() == null || in.driverId() == null) {
            throw new BusinessRuleException("TRUCK_AND_DRIVER", "Choose the truck and the driver.");
        }
        LocalDate lastDay = ret.atZoneSameInstant(clock.zone()).toLocalDate();
        Map<String, Object> v = truck(in.vehicleId(), lastDay);
        String reg = (String) v.get("reg_no");
        Map<String, Object> d = driver(in.driverId(), lastDay);
        overlap("vehicle_id", in.vehicleId(), id, depart, ret, reg + " is already booked");
        overlap("driver_id", in.driverId(), id, depart, ret, d.get("name") + " is already booked");
        String kind = (String) v.get("kind");
        String note = OperationsAccess.text(in.note(), 500, "The note");
        return switch (purpose) {
            case "RAW_MATERIAL_PICKUP" -> {
                if ("TANKER".equals(kind)) {
                    throw new BusinessRuleException("WRONG_TRUCK", reg + " is a cement tanker; book a tipper or flatbed for raw materials.");
                }
                if (in.supplierId() == null) {
                    throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier the material is collected from.");
                }
                String supplier = jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :id AND status = 'ACTIVE'").param("id", in.supplierId())
                        .query(String.class).optional()
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER", "That supplier is not active."));
                InventoryApi.Item item = inventory.item(Optional.ofNullable(in.itemCode()).orElse("").strip().toUpperCase(Locale.ROOT))
                        .filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_MATERIAL", "Choose the raw material to collect."));
                BigDecimal tonnes = OperationsAccess.positive(in.expectedTonnes(), (BigDecimal) v.get("capacity_t"),
                        "Enter the tonnes expected, up to " + reg + "'s capacity of " + ((BigDecimal) v.get("capacity_t")).stripTrailingZeros().toPlainString() + " t.");
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, in.supplierId(), supplier, item.code(), tonnes,
                        OperationsAccess.text(in.pickupLocation(), 200, "The pickup place"), null, null, null, null, note);
            }
            case "FINISHED_PRODUCT_DELIVERY" -> {
                if (in.orderId() == null) {
                    throw new BusinessRuleException("ORDER_REQUIRED", "Choose the confirmed order this truck delivers.");
                }
                Map<String, Object> o = jdbc.sql("""
                        SELECT o.order_no, o.status, o.collection, c.name AS customer_name, s.address AS site_address,
                               bool_or(l.uom = 'TONNE') AS bulk, bool_or(l.uom <> 'TONNE') AS bagged
                        FROM sales.orders o JOIN customers.customers c ON c.id = o.customer_id
                        LEFT JOIN sales.delivery_sites s ON s.id = o.site_id
                        LEFT JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
                        WHERE o.id = :id GROUP BY o.id, c.name, s.address
                        """).param("id", in.orderId()).query().listOfRows().stream().findFirst()
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_ORDER", "That order does not exist."));
                if (!Set.of("CONFIRMED", "LOADING").contains(o.get("status"))) {
                    throw new BusinessRuleException("ORDER_NOT_CONFIRMED", "Order " + o.get("order_no") + " is not confirmed.");
                }
                if (!"DELIVERY".equals(o.get("collection"))) {
                    throw new BusinessRuleException("PICKUP_ORDER", "Order " + o.get("order_no") + " is collected by the distributor, not delivered.");
                }
                boolean bulk = Boolean.TRUE.equals(o.get("bulk"));
                boolean bagged = Boolean.TRUE.equals(o.get("bagged"));
                if (bulk && !"TANKER".equals(kind)) {
                    throw new BusinessRuleException("WRONG_TRUCK", "Order " + o.get("order_no") + " is bulk cement: book a tanker.");
                }
                if (bagged && "TANKER".equals(kind)) {
                    throw new BusinessRuleException("WRONG_TRUCK", "Order " + o.get("order_no") + " is bagged cement: a tanker can't carry it.");
                }
                String destination = OperationsAccess.text(in.destination(), 300, "The destination");
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, null, null, null, null, null, in.orderId(),
                        (String) o.get("order_no"), (String) o.get("customer_name"),
                        destination != null ? destination : (String) o.get("site_address"), note);
            }
            default -> {
                if (note == null || note.length() < 3) {
                    throw new BusinessRuleException("NOTE_REQUIRED", "Say what the trip is for (fuel, repairs, ...). It never touches stock.");
                }
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, null, null, null, null, null, null, null, null,
                        OperationsAccess.text(in.destination(), 300, "The destination"), note);
            }
        };
    }

    /** A truck that can be booked: in the register, available, papers in date until the trip's last day. */
    private Map<String, Object> truck(UUID vehicleId, LocalDate lastDay) {
        Map<String, Object> v = jdbc.sql("SELECT reg_no, kind, capacity_t, status, roadworthy_until, insurance_until FROM fleet.vehicles WHERE id = :id")
                .param("id", vehicleId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRUCK", "That truck is not in the fleet register."));
        String reg = (String) v.get("reg_no");
        if (!"AVAILABLE".equals(v.get("status"))) {
            throw new BusinessRuleException("TRUCK_UNAVAILABLE", reg + " is " + label((String) v.get("status")) + ".");
        }
        papers(reg, (LocalDate) date(v.get("roadworthy_until")), (LocalDate) date(v.get("insurance_until")), lastDay);
        return v;
    }

    /** A driver who can be booked: registered, active, licence in date until the trip's last day. */
    private Map<String, Object> driver(UUID driverId, LocalDate lastDay) {
        Map<String, Object> d = jdbc.sql("SELECT name, active, licence_until FROM fleet.drivers WHERE id = :id").param("id", driverId)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_DRIVER", "That driver is not registered."));
        if (!Boolean.TRUE.equals(d.get("active"))) {
            throw new BusinessRuleException("DRIVER_INACTIVE", d.get("name") + " is not an active driver.");
        }
        LocalDate licence = (LocalDate) date(d.get("licence_until"));
        if (licence.isBefore(lastDay)) {
            throw new BusinessRuleException("LICENCE_LAPSES", d.get("name") + "'s driving licence " + (licence.isBefore(clock.today()) ? "expired" : "expires")
                    + " on " + licence + ", before this trip ends.");
        }
        return d;
    }

    /** Papers and licence must still be valid on the day the truck actually leaves. */
    private void readyToLeave(AppointmentView a, LocalDate day) {
        Map<String, Object> v = jdbc.sql("""
                SELECT v.status, v.roadworthy_until, v.insurance_until, d.active, d.licence_until, d.name
                FROM fleet.vehicles v, fleet.drivers d WHERE v.id = :v AND d.id = :d
                """).param("v", a.vehicleId()).param("d", a.driverId()).query().listOfRows().getFirst();
        if (!"AVAILABLE".equals(v.get("status"))) {
            throw new BusinessRuleException("TRUCK_UNAVAILABLE", a.vehicleReg() + " is " + label((String) v.get("status")) + ".");
        }
        papers(a.vehicleReg(), (LocalDate) date(v.get("roadworthy_until")), (LocalDate) date(v.get("insurance_until")), day);
        if (!Boolean.TRUE.equals(v.get("active")) || ((LocalDate) date(v.get("licence_until"))).isBefore(day)) {
            throw new BusinessRuleException("DRIVER_NOT_FIT", v.get("name") + " can't drive this trip: inactive or licence expired.");
        }
        Long out = jdbc.sql("SELECT count(*) FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED') AND id <> :id")
                .param("v", a.vehicleId()).param("id", a.id()).query(Long.class).single();
        if (out > 0) {
            throw new BusinessRuleException("TRUCK_OUT", a.vehicleReg() + " is still out on another trip.");
        }
    }

    private void papers(String reg, LocalDate roadworthy, LocalDate insurance, LocalDate day) {
        if (roadworthy == null || insurance == null) {
            throw new BusinessRuleException("PAPERS_MISSING", "Record " + reg + "'s roadworthy and insurance dates in the fleet register first.");
        }
        if (roadworthy.isBefore(day)) {
            throw new BusinessRuleException("ROADWORTHY_LAPSED", reg + "'s roadworthy certificate runs out on " + roadworthy + ".");
        }
        if (insurance.isBefore(day)) {
            throw new BusinessRuleException("INSURANCE_LAPSED", reg + "'s insurance runs out on " + insurance + ".");
        }
    }

    private void overlap(String column, UUID who, UUID self, OffsetDateTime depart, OffsetDateTime ret, String message) {
        // column is one of two fixed names chosen by this class, never input
        jdbc.sql("""
                SELECT appt_no, to_char(depart_at AT TIME ZONE :tz, 'DD Mon YYYY HH24:MI') AS depart_at,
                       to_char(return_by AT TIME ZONE :tz, 'DD Mon YYYY HH24:MI') AS return_by
                FROM fleet.appointments WHERE %s = :who AND status IN ('SCHEDULED','DEPARTED')
                  AND (CAST(:self AS uuid) IS NULL OR id <> :self) AND tstzrange(depart_at, return_by) && tstzrange(:d, :r) LIMIT 1
                """.formatted(column))
                .param("tz", clock.zone().getId()).param("who", who).param("self", self).param("d", depart).param("r", ret)
                .query().listOfRows().stream().findFirst()
                .ifPresent(r -> {
                    throw new BusinessRuleException("DOUBLE_BOOKED", message + " on " + r.get("appt_no") + " from " + r.get("depart_at")
                            + " to " + r.get("return_by") + ".");
                });
    }

    private AppointmentView lock(UUID id) {
        jdbc.sql("SELECT id FROM fleet.appointments WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Appointment", id));
        return get(id);
    }

    private static Object date(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : v;
    }

    static String label(String status) {
        return status == null ? "" : status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String blankUpper(String s) {
        return s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.strip()) ? null : s.strip().toUpperCase(Locale.ROOT);
    }

    /* ================================================================ shapes */

    private record Booking(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId,
                           String supplierName, String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId,
                           String orderNo, String customerName, String destination, String note) {
    }

    public record BookingInput(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy,
                               UUID supplierId, String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId,
                               String destination, String note, Integer version) {
    }

    public record AppointmentView(UUID id, String apptNo, String purpose, String status, UUID vehicleId, String vehicleReg, String fleetNo,
                                  String vehicleKind, BigDecimal capacityT, UUID driverId, String driverName, String driverPhone,
                                  OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId, String supplierName, String itemCode,
                                  BigDecimal expectedTonnes, String pickupLocation, UUID orderId, String orderNo, String customerName,
                                  String destination, String note, String tripRef, OffsetDateTime departedAt, OffsetDateTime returnedAt,
                                  OffsetDateTime completedAt, OffsetDateTime cancelledAt, String cancelReason, String createdName,
                                  OffsetDateTime createdAt, int version, UUID replacesId, String replacesNo, OffsetDateTime replacedAt,
                                  String relievedBy) {

        /** A relief trip: it took over a trip whose truck broke down. */
        public boolean relief() {
            return replacesId != null;
        }
    }

    /** Another truck (and, if chosen, driver) for a booking whose truck can't go. */
    public record ReplaceInput(UUID vehicleId, UUID driverId, String reason) {
    }

    /** The truck and driver sent to take over a trip in progress; times default to now and the trip's own return. */
    public record ReliefInput(UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, String note) {
    }

    /** A truck or driver that could take over a booking, and why not when it can't. */
    public record Candidate(UUID id, String label, String detail, String kind, BigDecimal capacityT, boolean fits, String reason) {
    }

    public record ReplacementOptions(String mode, OffsetDateTime departAt, OffsetDateTime returnBy, BigDecimal loadTonnes, String kindNeeded,
                                     List<Candidate> trucks, List<Candidate> drivers) {
    }
}
