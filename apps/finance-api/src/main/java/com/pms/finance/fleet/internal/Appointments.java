package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.BulkDischarges;
import com.pms.finance.fleet.FleetApi;
import com.pms.finance.inventory.DumpingApi;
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
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appointments for company trucks going out. Trucks leave at the gate; a raw-material pickup comes back over the
 * weighbridge, whose receipt ticket closes the trip; a delivery leaves on its loading slip.
 *
 * <p>A raw-material pickup can be booked for several loads: the truck goes back and forth within the booking's hours, each
 * receipt ticket counts one load, and the booking ends when its loads are in (or is finished early). Between loads the
 * truck and driver stay booked and the printed pass works again for the next load.
 *
 * <p>Every trip follows a route the driver chose and a supervisor (or the appointments office) approved; with the setting
 * on, a pickup or errand can't be let out without one.
 */
@Service
@Transactional
public class Appointments implements FleetApi {

    static final Set<String> PURPOSES = Set.of("RAW_MATERIAL_PICKUP", "FINISHED_PRODUCT_DELIVERY", "RAW_MATERIAL_DUMPING", "OTHER");
    private static final Duration LONGEST_TRIP = Duration.ofDays(7);
    private static final int MOST_LOADS = 60;
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{9,16}$");
    private static final Pattern DATA_URL = Pattern.compile("^data:(image/(?:jpeg|png|webp));base64,([A-Za-z0-9+/=\\s]+)$");
    private static final int MOST_PHOTO_BYTES = 1_500_000;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.UK);

    static final String SELECT = """
            SELECT a.id, a.appt_no, a.purpose, a.status, a.vehicle_id, v.reg_no AS vehicle_reg, v.fleet_no, v.kind AS vehicle_kind,
                   v.capacity_t, a.driver_id, d.name AS driver_name, d.phone AS driver_phone, a.depart_at, a.return_by,
                   a.supplier_id, a.supplier_name, a.item_code, a.expected_tonnes, a.pickup_location, a.order_id, a.order_no,
                   a.customer_name, a.destination, a.note, a.trip_ref, a.departed_at, a.returned_at, a.completed_at,
                   a.cancelled_at, a.cancel_reason, a.created_name, a.created_at, a.version, a.replaces_id,
                   (SELECT r.appt_no FROM fleet.appointments r WHERE r.id = a.replaces_id) AS replaces_no, a.replaced_at,
                   (SELECT x.appt_no FROM fleet.appointments x WHERE x.replaces_id = a.id AND x.status <> 'CANCELLED' LIMIT 1) AS relieved_by,
                   a.trips_planned, a.trips_done, a.place_id, p.name AS place_name, p.lat AS place_lat, p.lng AS place_lng,
                   a.discharge_id, a.discharge_no, a.finished_note, a.delivered_at, a.received_by, a.receiver_phone, a.delivery_note,
                   a.delivered_lat, a.delivered_lng,
                   EXISTS (SELECT 1 FROM fleet.delivery_photos ph WHERE ph.appointment_id = a.id) AS delivery_photo,
                   tr.id AS route_id, tr.status AS route_status, tr.name AS route_name, tt.last_seen_at AS tracked_at, a.bulk_id, a.bulk_no,
                   a.disposal_id, a.disposal_no, v.status AS vehicle_status, v.hold_reason,
                   (SELECT count(*) FROM fleet.truck_changes c WHERE c.appointment_id = a.id) AS truck_changes,
                   -- The load: the delivery's slip (weighed if it has been), or one truck's share of the order for a booking
                   -- not yet on a slip; a pickup's tonnes for every load booked. Bags only for bagged cement.
                   CASE WHEN ls.id IS NOT NULL THEN CASE WHEN ls.uom = 'BAG' THEN coalesce(ls.bags_loaded, ls.quantity)::int END
                        WHEN a.purpose = 'FINISHED_PRODUCT_DELIVERY' THEN (SELECT round(sum(l.quantity) / greatest(max(o.trucks), 1))::int
                             FROM sales.order_lines l JOIN sales.orders o ON o.id = l.order_id
                             WHERE l.order_id = a.order_id AND l.kind = 'PRODUCT' AND l.uom = 'BAG') END AS load_bags,
                   CASE a.purpose WHEN 'FINISHED_PRODUCT_DELIVERY' THEN coalesce(round(ls.net_kg / 1000, 3), ls.tonnes,
                             (SELECT round(o.tonnes / greatest(o.trucks, 1), 3) FROM sales.orders o WHERE o.id = a.order_id))
                                  WHEN 'RAW_MATERIAL_PICKUP' THEN a.expected_tonnes * greatest(a.trips_planned, 1)
                                  WHEN 'RAW_MATERIAL_DUMPING' THEN a.expected_tonnes END AS load_tonnes
            FROM fleet.appointments a
            JOIN fleet.vehicles v ON v.id = a.vehicle_id
            JOIN fleet.drivers d ON d.id = a.driver_id
            LEFT JOIN fleet.places p ON p.id = a.place_id
            LEFT JOIN fleet.trip_routes tr ON tr.appointment_id = a.id AND tr.status IN ('PROPOSED','APPROVED')
            LEFT JOIN fleet.trip_tracking tt ON tt.appointment_id = a.id
            LEFT JOIN sales.loading_slips ls ON ls.slip_no = a.trip_ref AND a.purpose = 'FINISHED_PRODUCT_DELIVERY'
            """;

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final com.pms.finance.sales.LoadingApi loading;
    private final SettingsService settings;
    private final TripLog log;
    private final ObjectProvider<BulkDischarges> discharges;
    private final DumpingApi dumping;

    public Appointments(JdbcClient jdbc, InventoryApi inventory, NumberSeries numbers, AuditService audit, FinanceClock clock,
                        OperationsAccess access, com.pms.finance.sales.LoadingApi loading, SettingsService settings, TripLog log,
                        ObjectProvider<BulkDischarges> discharges, DumpingApi dumping) {
        this.loading = loading;
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.settings = settings;
        this.log = log;
        this.discharges = discharges;
        this.dumping = dumping;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<AppointmentView> list(LocalDate from, LocalDate to, String status, String purpose) {
        return list(from, to, status, purpose, false);
    }

    @Transactional(readOnly = true)
    public com.pms.finance.platform.Excel.Download excel(LocalDate from, LocalDate to, String status, String purpose) {
        LocalDate f = from != null ? from : clock.today().minusDays(7);
        LocalDate t = to != null ? to : clock.today().plusDays(30);
        List<List<Object>> rows = new java.util.ArrayList<>();
        for (AppointmentView a : list(f, t, status, purpose)) {
            rows.add(java.util.Arrays.asList(a.apptNo(), purposeLabel(a.purpose()), capital(label(a.status())), a.departAt(), a.returnBy(), a.vehicleReg(),
                    a.driverName(), a.goingTo(), a.itemCode(), a.loadTonnes(), a.orderNo(), a.tripRef(), a.truckChanges(), a.departedAt(),
                    a.returnedAt(), a.note()));
        }
        return com.pms.finance.platform.Excel.download("truck-appointments-" + f + "-to-" + t, "Truck appointments, " + f + " to " + t,
                List.of("Booking", "Purpose", "Status", "Leaves", "Back by", "Truck", "Driver", "Going to", "Material", "Tonnes", "Order", "Trip ticket",
                        "Truck changes", "Left", "Back", "Note"), rows);
    }

    static String purposeLabel(String purpose) {
        return switch (purpose) {
            case "RAW_MATERIAL_PICKUP" -> "Raw material pickup";
            case "FINISHED_PRODUCT_DELIVERY" -> "Cement delivery";
            case "RAW_MATERIAL_DUMPING" -> "Raw material dumping";
            default -> "Errand";
        };
    }

    /**
     * With {@code all} and no dates: every truck with a booking, whatever its date, as the weighbridge and the gate need
     * them. Open bookings come first, then the rest, newest first.
     */
    public List<AppointmentView> list(LocalDate from, LocalDate to, String status, String purpose, boolean all) {
        if (all && from == null && to == null) {
            return jdbc.sql(SELECT + """
                     WHERE (CAST(:status AS text) IS NULL OR a.status = :status)
                       AND (CAST(:purpose AS text) IS NULL OR a.purpose = :purpose)
                     ORDER BY a.status IN ('SCHEDULED', 'DEPARTED', 'BETWEEN_TRIPS', 'RETURNED') DESC, a.depart_at DESC, a.appt_no DESC LIMIT 1000""")
                    .param("status", blankUpper(status)).param("purpose", blankUpper(purpose)).query(AppointmentView.class).list();
        }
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

    /** A pickup's loads, in order: out, loaded at the supplier, in over the weighbridge (with the net weight on its ticket). */
    @Transactional(readOnly = true)
    public List<TripLoad> loads(UUID id) {
        get(id);
        return jdbc.sql("""
                SELECT t.id, t.trip_no, t.status, t.departed_at, t.loaded_at, t.waybill_no, t.waybill_tonnes, t.returned_at, t.ticket_no,
                       round(w.net_kg / 1000, 3) AS net_tonnes, t.note
                FROM fleet.appointment_trips t
                LEFT JOIN weighbridge.tickets w ON w.ticket_no = t.ticket_no AND w.voided_at IS NULL
                WHERE t.appointment_id = :a ORDER BY t.trip_no
                """).param("a", id).query(TripLoad.class).list();
    }

    /** The photo the driver took at the customer's site, if any. */
    @Transactional(readOnly = true)
    public Optional<Photo> deliveryPhoto(UUID id) {
        return jdbc.sql("SELECT file_name, content_type, bytes FROM fleet.delivery_photos WHERE appointment_id = :a").param("a", id)
                .query((rs, n) -> new Photo(rs.getString("file_name"), rs.getString("content_type"), rs.getBytes("bytes"))).optional();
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

    /** Bulk discharges still taking loads: a pickup booked for one collects its material from its supplier. */
    public List<BulkDischarges.Discharge> openDischarges() {
        BulkDischarges d = discharges.getIfAvailable();
        return d == null ? List.of() : d.open();
    }

    /* ================================================================ booking */

    public AppointmentView book(BookingInput in) {
        Booking b = validate(null, in);
        UUID id = Ids.newId();
        String apptNo = numbers.next("APT", clock.today().getYear());
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO fleet.appointments (id, appt_no, purpose, vehicle_id, driver_id, depart_at, return_by, supplier_id,
                    supplier_name, item_code, expected_tonnes, pickup_location, order_id, order_no, customer_name, destination, note,
                    trips_planned, place_id, discharge_id, discharge_no, disposal_id, disposal_no, created_by, created_name)
                VALUES (:id, :no, :purpose, :vehicle, :driver, :depart, :ret, :supplier, :supplierName, :item, :tonnes, :pickup,
                    :order, :orderNo, :customer, :destination, :note, :trips, :place, :discharge, :dischargeNo, :disposal, :disposalNo, :by, :byName)
                """).param("id", id).param("no", apptNo).param("purpose", b.purpose())
                .param("vehicle", b.vehicleId()).param("driver", b.driverId()).param("depart", b.departAt()).param("ret", b.returnBy())
                .param("supplier", b.supplierId()).param("supplierName", b.supplierName()).param("item", b.itemCode())
                .param("tonnes", b.expectedTonnes()).param("pickup", b.pickupLocation()).param("order", b.orderId())
                .param("orderNo", b.orderNo()).param("customer", b.customerName()).param("destination", b.destination())
                .param("note", b.note()).param("trips", b.tripsPlanned()).param("place", b.placeId()).param("discharge", b.dischargeId())
                .param("dischargeNo", b.dischargeNo()).param("disposal", b.disposalId()).param("disposalNo", b.disposalNo())
                .param("by", u.id()).param("byName", u.label()).update();
        if (b.disposalId() != null) {
            dumping.booked(b.disposalId(), id, apptNo);
        }
        nameOnSlip(id);
        AppointmentView created = get(id);
        audit.record("fleet.appointment_booked", "appointment", id, null, created);
        return created;
    }

    public AppointmentView change(UUID id, BookingInput in) {
        AppointmentView before = lock(id);
        if (!"SCHEDULED".equals(before.status())) {
            throw new BusinessRuleException("NOT_SCHEDULED", before.apptNo() + " is " + label(before.status()) + " and can no longer be changed"
                    + ("BETWEEN_TRIPS".equals(before.status()) ? ": add loads or more time instead." : "."));
        }
        if (before.relief()) {
            throw new BusinessRuleException("RELIEF_TRIP", before.apptNo() + " is a relief trip for " + before.replacesNo()
                    + ": use Replace truck to change its truck or driver.");
        }
        Booking b = validate(id, in);
        if (!java.util.Objects.equals(before.disposalId(), b.disposalId())) {
            throw new BusinessRuleException("DUMPING_FIXED", before.disposalId() != null
                    ? before.apptNo() + " takes " + before.disposalNo() + " out: cancel it to free the dumping, then book again."
                    : "Book a new trip for a dumping; an existing booking can't become one.");
        }
        int n = jdbc.sql("""
                UPDATE fleet.appointments SET purpose = :purpose, vehicle_id = :vehicle, driver_id = :driver, depart_at = :depart,
                    return_by = :ret, supplier_id = :supplier, supplier_name = :supplierName, item_code = :item, expected_tonnes = :tonnes,
                    pickup_location = :pickup, order_id = :order, order_no = :orderNo, customer_name = :customer,
                    destination = :destination, note = :note, trips_planned = :trips, place_id = :place, discharge_id = :discharge,
                    discharge_no = :dischargeNo, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("purpose", b.purpose()).param("vehicle", b.vehicleId()).param("driver", b.driverId())
                .param("depart", b.departAt()).param("ret", b.returnBy()).param("supplier", b.supplierId())
                .param("supplierName", b.supplierName()).param("item", b.itemCode()).param("tonnes", b.expectedTonnes())
                .param("pickup", b.pickupLocation()).param("order", b.orderId()).param("orderNo", b.orderNo())
                .param("customer", b.customerName()).param("destination", b.destination()).param("note", b.note())
                .param("trips", b.tripsPlanned()).param("place", b.placeId()).param("discharge", b.dischargeId())
                .param("dischargeNo", b.dischargeNo()).param("id", id)
                .param("v", in.version() == null ? before.version() : in.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this appointment at the same time. Open it again.");
        }
        if (!before.vehicleId().equals(b.vehicleId()) || !before.driverId().equals(b.driverId())) {
            newPasses(id);
        }
        if (before.routeStatus() != null && !java.util.Objects.equals(before.placeId(), b.placeId())) {
            // A route to the old destination is no route to the new one.
            jdbc.sql("UPDATE fleet.trip_routes SET status = 'WITHDRAWN' WHERE appointment_id = :a AND status IN ('PROPOSED','APPROVED')")
                    .param("a", id).update();
            log.add(id, "ROUTE_WITHDRAWN", clock.now(), null, null, "The destination changed: choose the route again.");
        }
        takeOffSlip(before);
        nameOnSlip(id);
        AppointmentView after = get(id);
        audit.record("fleet.appointment_changed", "appointment", id, before, after);
        return after;
    }

    /**
     * Another truck (and, if chosen, another driver) takes a booking that hasn't left yet, typically because its truck
     * broke down. A departure time already past moves to now, keeping the trip's length. Between loads, the remaining loads
     * move to the other truck within the booking's hours. The old pass stops working.
     */
    public AppointmentView replaceTruck(UUID id, ReplaceInput in) {
        String why = OperationsAccess.requiredText(in == null ? null : in.reason(), 300, "Say why the truck is replaced.");
        AppointmentView a = lock(id);
        boolean between = "BETWEEN_TRIPS".equals(a.status());
        if (!"SCHEDULED".equals(a.status()) && !between) {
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
        if (a.relief() || between) {
            if (between && !a.returnBy().isAfter(now)) {
                throw new BusinessRuleException("BOOKING_ENDED", a.apptNo() + "'s hours ended at " + when(a.returnBy())
                        + ": finish it, or add more time first.");
            }
            // A relief trip carries a load already out on the road, and a booking between loads keeps its hours:
            // only the truck and driver change (and a relief trip's times).
            OffsetDateTime from = between ? a.departAt() : depart;
            OffsetDateTime to = between ? a.returnBy() : ret;
            Map<String, Object> v = reliefTruck(a, in.vehicleId(), driver, from, to);
            jdbc.sql("""
                    UPDATE fleet.appointments SET vehicle_id = :v, driver_id = :d, depart_at = :depart, return_by = :ret,
                        version = version + 1, updated_at = now() WHERE id = :id
                    """).param("v", in.vehicleId()).param("d", driver).param("depart", from).param("ret", to).param("id", id).update();
            newPasses(id);
            after = get(id);
            if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && a.tripRef() != null) {
                loading.loadTransferred(a.tripRef(), a.vehicleReg(), (String) v.get("reg_no"), why);
            }
        } else {
            after = change(id, new BookingInput(a.purpose(), in.vehicleId(), driver, depart, ret, a.supplierId(), a.itemCode(),
                    a.expectedTonnes(), a.pickupLocation(), a.orderId(), a.destination(), a.note(), a.version(), a.tripsPlanned(),
                    a.placeId(), a.dischargeId(), a.disposalId()));
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO fleet.truck_changes (id, appointment_id, from_vehicle_id, to_vehicle_id, from_reg, to_reg, from_driver, to_driver, reason,
                    changed_by, changed_name)
                VALUES (:id, :a, :fromV, :toV, :fromReg, :toReg, :fromDriver, :toDriver, :why, :by, :name)
                """).param("id", Ids.newId()).param("a", id).param("fromV", a.vehicleId()).param("toV", after.vehicleId())
                .param("fromReg", a.vehicleReg()).param("toReg", after.vehicleReg()).param("fromDriver", a.driverName())
                .param("toDriver", after.driverName()).param("why", why).param("by", u.id()).param("name", u.label()).update();
        log.add(id, "TRUCK_CHANGED", clock.now(), null, null, "Truck changed from " + a.vehicleReg() + " (" + a.driverName() + ") to "
                + after.vehicleReg() + " (" + after.driverName() + "): " + why);
        audit.record("fleet.truck_replaced", "appointment", id,
                Map.of("truck", a.vehicleReg(), "driver", a.driverName()),
                Map.of("truck", after.vehicleReg(), "driver", after.driverName(), "reason", why));
        return get(id);
    }

    /**
     * A relief truck takes over a trip that is out on the road and whose truck broke down: the trip becomes REPLACED,
     * which frees its truck and driver, and a relief trip with the same load and destination starts. A booking for several
     * loads passes the load on the road and the loads still to come to the relief truck. Called from a breakdown, whose
     * number and place go on the relief trip.
     */
    public AppointmentView relieve(UUID tripId, ReliefInput in, String breakdownNo, String place) {
        AppointmentView trip = lock(tripId);
        if (!"DEPARTED".equals(trip.status())) {
            throw new BusinessRuleException("NOT_OUT", trip.apptNo() + " is " + label(trip.status())
                    + ("RETURNED".equals(trip.status()) || "BETWEEN_TRIPS".equals(trip.status())
                    ? ": the truck is already back at the plant." : ", not out on the road."));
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
        int loadsLeft = Math.max(1, trip.tripsPlanned() - trip.tripsDone());
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        String reliefNo = numbers.next("APT", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO fleet.appointments (id, appt_no, purpose, vehicle_id, driver_id, depart_at, return_by, supplier_id,
                    supplier_name, item_code, expected_tonnes, pickup_location, order_id, order_no, customer_name, destination, note,
                    trip_ref, replaces_id, trips_planned, place_id, discharge_id, discharge_no, created_by, created_name)
                VALUES (:id, :no, :purpose, :vehicle, :driver, :depart, :ret, :supplier, :supplierName, :item, :tonnes, :pickup,
                    :order, :orderNo, :customer, :destination, :note, :ref, :replaces, :trips, :place, :discharge, :dischargeNo, :by, :byName)
                """).param("id", id).param("no", reliefNo).param("purpose", trip.purpose())
                .param("vehicle", in.vehicleId()).param("driver", in.driverId()).param("depart", depart).param("ret", ret)
                .param("supplier", trip.supplierId()).param("supplierName", trip.supplierName()).param("item", trip.itemCode())
                .param("tonnes", trip.expectedTonnes()).param("pickup", trip.pickupLocation()).param("order", trip.orderId())
                .param("orderNo", trip.orderNo()).param("customer", trip.customerName())
                .param("destination", trip.destination()).param("note", note)
                .param("ref", "FINISHED_PRODUCT_DELIVERY".equals(trip.purpose()) ? trip.tripRef() : null)
                .param("replaces", tripId).param("trips", "RAW_MATERIAL_PICKUP".equals(trip.purpose()) ? loadsLeft : 1)
                .param("place", trip.placeId()).param("discharge", trip.dischargeId()).param("dischargeNo", trip.dischargeNo())
                .param("by", u.id()).param("byName", u.label()).update();
        jdbc.sql("""
                UPDATE fleet.appointment_trips SET status = 'ABANDONED', note = :note WHERE appointment_id = :a AND status IN ('OUT','LOADED')
                """).param("note", "Taken over by " + reliefNo + " after the breakdown").param("a", tripId).update();
        if ("FINISHED_PRODUCT_DELIVERY".equals(trip.purpose()) && trip.tripRef() != null) {
            loading.loadTransferred(trip.tripRef(), trip.vehicleReg(), (String) v.get("reg_no"), "broke down at " + place + " (" + breakdownNo + ")");
        }
        log.add(tripId, "NOTE", now, null, null, "Taken over by relief trip " + reliefNo + " (" + v.get("reg_no") + ") after breakdown "
                + breakdownNo);
        AppointmentView relief = get(id);
        audit.record("fleet.relief_sent", "appointment", id, Map.of("trip", trip.apptNo(), "truck", trip.vehicleReg()),
                Map.of("relief", relief.apptNo(), "truck", relief.vehicleReg(), "driver", relief.driverName(), "breakdown", breakdownNo));
        return relief;
    }

    /** Trucks and drivers that could take over a booking (not yet left, or between loads) or a trip out on the road, fitting ones first. */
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
        } else if ("BETWEEN_TRIPS".equals(a.status()) && a.returnBy().isAfter(now)) {
            mode = "REPLACE";
            depart = a.departAt();
            ret = a.returnBy();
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
                          AND x.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS') AND tstzrange(x.depart_at, x.return_by) && tstzrange(:d, :r) LIMIT 1) AS clash,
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
                          AND x.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS') AND tstzrange(x.depart_at, x.return_by) && tstzrange(:d, :r) LIMIT 1) AS clash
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
            case "RAW_MATERIAL_PICKUP", "RAW_MATERIAL_DUMPING" -> "NOT_TANKER";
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
        if ("RAW_MATERIAL_PICKUP".equals(a.purpose()) || "RAW_MATERIAL_DUMPING".equals(a.purpose())) {
            return a.expectedTonnes();
        }
        if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && a.tripRef() != null) {
            return loading.find(a.tripRef())
                    .map(s -> s.netKg() != null ? s.netKg().divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP) : s.tonnes())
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
                    inbound_token = encode(gen_random_bytes(16), 'hex') WHERE id = :id AND status IN ('SCHEDULED','BETWEEN_TRIPS')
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
                    + label(a.status()) + (a.tripRef() != null ? " (trip ticket " + a.tripRef() + ")" : "")
                    + ("BETWEEN_TRIPS".equals(a.status()) ? ": finish it instead." : "."));
        }
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = :r, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("r", why).param("id", id).update();
        jdbc.sql("UPDATE fleet.trip_routes SET status = 'WITHDRAWN' WHERE appointment_id = :a AND status IN ('PROPOSED','APPROVED')")
                .param("a", id).update();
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
            // The load on the road is the broken-down truck's again.
            jdbc.sql("""
                    UPDATE fleet.appointment_trips SET status = 'OUT', note = NULL
                    WHERE id = (SELECT id FROM fleet.appointment_trips WHERE appointment_id = :a AND status = 'ABANDONED' ORDER BY trip_no DESC LIMIT 1)
                    """).param("a", trip.id()).update();
            jdbc.sql("UPDATE fleet.breakdowns SET relief_appointment_id = NULL, version = version + 1, updated_at = now() WHERE relief_appointment_id = :id")
                    .param("id", id).update();
            audit.record("fleet.relief_cancelled", "appointment", trip.id(), Map.of("status", "REPLACED", "relief", a.apptNo()),
                    Map.of("status", "DEPARTED", "reason", why));
            return get(id);
        }
        takeOffSlip(a);
        if (a.disposalId() != null) {
            dumping.unbooked(id);
        }
        audit.record("fleet.appointment_cancelled", "appointment", id, Map.of("status", a.status()), Map.of("status", "CANCELLED", "reason", why));
        return get(id);
    }

    /**
     * The gate lets a truck out on its trip: a raw-material pickup (again, for its next load) or an errand. A raw-material
     * pickup comes back over the weighbridge, whose receipt ticket closes the load; a delivery truck leaves on its loading slip.
     * With the setting on, the route must be approved first (a relief truck's first run is urgent and goes at once).
     */
    public AppointmentView depart(UUID id) {
        AppointmentView a = lock(id);
        // A relief truck for a delivery leaves empty to meet the broken-down truck, so the gate records it here.
        if ("FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && !a.relief()) {
            throw new BusinessRuleException("WEIGHBRIDGE_TRIP", "A delivery truck is weighed loaded and let out at the gate"
                    + (a.tripRef() != null ? " on slip " + a.tripRef() : "") + ": its departure is recorded there.");
        }
        boolean next = "BETWEEN_TRIPS".equals(a.status());
        if (!"SCHEDULED".equals(a.status()) && !next) {
            throw new BusinessRuleException("NOT_SCHEDULED", a.apptNo() + " is " + label(a.status()) + ".");
        }
        OffsetDateTime now = clock.now();
        if (next && !a.returnBy().isAfter(now)) {
            throw new BusinessRuleException("BOOKING_ENDED", a.apptNo() + "'s hours ended at " + when(a.returnBy())
                    + ": add more time for another load, or finish the booking.");
        }
        readyToLeave(a, now.toLocalDate());
        if (a.dischargeId() != null) {
            // A discharge on hold sends no truck out; one completed or cancelled takes no more loads.
            BulkDischarges lookup = discharges.getIfAvailable();
            String state = lookup == null ? null : lookup.status(a.dischargeId()).orElse(null);
            if ("ON_HOLD".equals(state)) {
                throw new BusinessRuleException("DISCHARGE_ON_HOLD", a.dischargeNo() + " is on hold: no truck goes out for it until discharging resumes.");
            }
            if (state != null && !"OPEN".equals(state)) {
                throw new BusinessRuleException("DISCHARGE_CLOSED", a.dischargeNo() + " takes no more loads.");
            }
        }
        if (!(a.relief() && a.tripsDone() == 0) && settings.flag(SettingKey.FLEET_ROUTE_APPROVAL) && !routeApproved(id)) {
            throw new BusinessRuleException("ROUTE_NOT_APPROVED", "PROPOSED".equals(a.routeStatus())
                    ? a.apptNo() + "'s route (" + a.routeName() + ") is waiting for approval: a supervisor or the appointments office approves it first."
                    : a.driverName() + " hasn't chosen a route for " + a.apptNo() + " yet. The driver picks it on their phone (or the appointments "
                    + "office does, on their behalf) and a supervisor approves it before the truck leaves.");
        }
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'DEPARTED', departed_at = coalesce(departed_at, :at), version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("at", now).param("id", id).update();
        String what = "Left the plant";
        if ("RAW_MATERIAL_DUMPING".equals(a.purpose())) {
            dumping.takenOut(id, now);
            what = "Left the plant with " + a.disposalNo() + " to dump at " + a.destination();
        }
        if ("RAW_MATERIAL_PICKUP".equals(a.purpose())) {
            int load = a.tripsDone() + 1;
            jdbc.sql("""
                    INSERT INTO fleet.appointment_trips (id, appointment_id, trip_no, status, departed_at) VALUES (:id, :a, :n, 'OUT', :at)
                    """).param("id", Ids.newId()).param("a", id).param("n", load).param("at", now).update();
            if (a.tripsPlanned() > 1) {
                what = "Load " + load + " of " + a.tripsPlanned() + ": left the plant";
            }
        }
        log.add(id, "TRIP_OUT", now, null, null, what);
        audit.record("fleet.trip_departed", "appointment", id, Map.of("status", a.status()), Map.of("status", "DEPARTED", "at", now.toString()));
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
        log.add(id, "TRIP_IN", now, null, null, "FINISHED_PRODUCT_DELIVERY".equals(a.purpose()) && a.deliveredAt() == null
                ? "Back at the plant without a delivery confirmation from the driver" : "Back at the plant");
        audit.record("fleet.trip_completed", "appointment", id, Map.of("status", "DEPARTED"), Map.of("status", "COMPLETED", "at", now.toString()));
        return get(id);
    }

    /** A booking for several loads ends early: the truck is back between loads and no more are needed. */
    public AppointmentView finish(UUID id, String reason) {
        AppointmentView a = lock(id);
        if ("DEPARTED".equals(a.status())) {
            throw new BusinessRuleException("TRUCK_OUT", a.vehicleReg() + " is out on load " + (a.tripsDone() + 1)
                    + ": finish the booking once it is weighed in.");
        }
        if (!"BETWEEN_TRIPS".equals(a.status())) {
            throw new BusinessRuleException("NOT_BETWEEN_LOADS", "SCHEDULED".equals(a.status())
                    ? a.apptNo() + " hasn't started: cancel it instead." : a.apptNo() + " is " + label(a.status()) + ".");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why the booking ends early (the discharge is finished, the truck is needed elsewhere, ...).");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE fleet.appointments SET status = 'COMPLETED', completed_at = :at, finished_note = :why, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("at", now).param("why", why).param("id", id).update();
        log.add(id, "FINISHED", now, null, null, "Finished after " + a.tripsDone() + " of " + a.tripsPlanned() + " loads: " + why);
        audit.record("fleet.booking_finished", "appointment", id, Map.of("status", a.status(), "loads", a.tripsDone()),
                Map.of("status", "COMPLETED", "reason", why));
        return get(id);
    }

    /** More loads, or more time, for a pickup that has started. Before it starts, change the booking instead. */
    public AppointmentView extend(UUID id, ExtendInput in) {
        AppointmentView a = lock(id);
        if (!"RAW_MATERIAL_PICKUP".equals(a.purpose())) {
            throw new BusinessRuleException("NOT_A_PICKUP", "Only a raw-material pickup takes several loads.");
        }
        if (!Set.of("DEPARTED", "BETWEEN_TRIPS").contains(a.status())) {
            throw new BusinessRuleException("NOT_STARTED", "SCHEDULED".equals(a.status())
                    ? a.apptNo() + " hasn't started: change the booking instead." : a.apptNo() + " is " + label(a.status()) + ".");
        }
        ExtendInput e = in == null ? new ExtendInput(null, null) : in;
        int trips = e.tripsPlanned() == null ? a.tripsPlanned() : e.tripsPlanned();
        int least = a.tripsDone() + ("DEPARTED".equals(a.status()) ? 1 : 0);
        if (trips < least || trips > MOST_LOADS) {
            throw new BusinessRuleException("BAD_TRIPS", "Book " + least + " to " + MOST_LOADS + " loads: " + a.tripsDone() + " are in"
                    + ("DEPARTED".equals(a.status()) ? " and one is on the road." : "."));
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime ret = e.returnBy() == null ? a.returnBy() : e.returnBy();
        if (!ret.isAfter(now)) {
            throw new BusinessRuleException("BAD_TIMES", "The booking must run past now.");
        }
        if (Duration.between(a.departAt(), ret).compareTo(LONGEST_TRIP) > 0) {
            throw new BusinessRuleException("TRIP_TOO_LONG", "A booking runs for up to 7 days from its first departure.");
        }
        if (trips == a.tripsPlanned() && ret.equals(a.returnBy())) {
            throw new BusinessRuleException("NO_CHANGE", "Add loads or time.");
        }
        if (ret.isAfter(a.returnBy())) {
            LocalDate lastDay = ret.atZoneSameInstant(clock.zone()).toLocalDate();
            truckPapers(a.vehicleId(), lastDay);
            driver(a.driverId(), lastDay);
            overlap("vehicle_id", a.vehicleId(), id, a.departAt(), ret, a.vehicleReg() + " is already booked");
            overlap("driver_id", a.driverId(), id, a.departAt(), ret, a.driverName() + " is already booked");
        }
        jdbc.sql("UPDATE fleet.appointments SET trips_planned = :t, return_by = :r, version = version + 1, updated_at = now() WHERE id = :id")
                .param("t", trips).param("r", ret).param("id", id).update();
        audit.record("fleet.booking_extended", "appointment", id, Map.of("loads", a.tripsPlanned(), "returnBy", a.returnBy().toString()),
                Map.of("loads", trips, "returnBy", ret.toString()));
        return get(id);
    }

    /** The driver collected the load at the supplier: the waybill, for the weighbridge to compare. */
    public AppointmentView loaded(UUID id, LoadedInput in) {
        AppointmentView a = lock(id);
        if (!"RAW_MATERIAL_PICKUP".equals(a.purpose())) {
            throw new BusinessRuleException("NOT_A_PICKUP", a.apptNo() + " doesn't collect material.");
        }
        if (!"DEPARTED".equals(a.status())) {
            throw new BusinessRuleException("NOT_OUT", a.apptNo() + " is " + label(a.status()) + ": a load is confirmed while the truck is out.");
        }
        LoadedInput l = in == null ? new LoadedInput(null, null, null, null, null) : in;
        String waybill = OperationsAccess.text(l.waybillNo(), 60, "The waybill number");
        BigDecimal tonnes = l.waybillTonnes() == null ? null
                : OperationsAccess.positive(l.waybillTonnes(), new BigDecimal("100"), "Enter the tonnes on the waybill, up to 100.");
        String note = OperationsAccess.text(l.note(), 500, "The note");
        double[] at = where(l.lat(), l.lng());
        OffsetDateTime now = clock.now();
        int n = jdbc.sql("""
                UPDATE fleet.appointment_trips SET status = 'LOADED', loaded_at = :at, waybill_no = :w, waybill_tonnes = :t, note = coalesce(:note, note)
                WHERE appointment_id = :a AND status IN ('OUT','LOADED')
                """).param("at", now).param("w", waybill).param("t", tonnes).param("note", note).param("a", id).update();
        if (n == 0) {
            throw new BusinessRuleException("NO_LOAD_OUT", a.apptNo() + " has no load on the road.");
        }
        log.add(id, "LOADED", now, at == null ? null : at[0], at == null ? null : at[1], "Loaded at " + a.supplierName()
                + (waybill != null ? ", waybill " + waybill : "") + (tonnes != null ? " (" + plain(tonnes) + " t)" : "")
                + (note != null ? ". " + note : ""));
        return get(id);
    }

    /**
     * The driver handed over the cement at the customer's site: who received it, where the truck was and, if taken, a photo
     * of the signed waybill. The order's timeline shows it, and the order is delivered once all its trucks are received.
     */
    public AppointmentView delivered(UUID id, DeliveredInput in) {
        AppointmentView a = lock(id);
        if (!"FINISHED_PRODUCT_DELIVERY".equals(a.purpose())) {
            throw new BusinessRuleException("NOT_A_DELIVERY", a.apptNo() + " doesn't deliver cement" + ("OTHER".equals(a.purpose())
                    ? ": mark the errand done instead." : "."));
        }
        if (!"DEPARTED".equals(a.status())) {
            throw new BusinessRuleException("NOT_OUT", a.apptNo() + " is " + label(a.status()) + ": the delivery is confirmed while the truck is out.");
        }
        if (a.deliveredAt() != null) {
            throw new BusinessRuleException("ALREADY_DELIVERED", a.apptNo() + " was delivered " + when(a.deliveredAt()) + ", received by " + a.receivedBy() + ".");
        }
        DeliveredInput d = in == null ? new DeliveredInput(null, null, null, null, null, null) : in;
        String receivedBy = OperationsAccess.requiredText(d.receivedBy(), 120, "Say who received the cement.");
        if (receivedBy.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say who received the cement.");
        }
        String phone = OperationsAccess.text(d.receiverPhone(), 20, "The phone number");
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the phone number in digits, for example 024 412 3456.");
        }
        String note = OperationsAccess.text(d.note(), 500, "The note");
        double[] at = where(d.lat(), d.lng());
        Photo photo = photo(d.photo());
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE fleet.appointments SET delivered_at = :at, received_by = :by, receiver_phone = :phone, delivery_note = :note,
                    delivered_lat = :lat, delivered_lng = :lng, version = version + 1, updated_at = now() WHERE id = :id
                """).param("at", now).param("by", receivedBy).param("phone", phone).param("note", note)
                .param("lat", at == null ? null : at[0]).param("lng", at == null ? null : at[1]).param("id", id).update();
        if (photo != null) {
            jdbc.sql("""
                    INSERT INTO fleet.delivery_photos (appointment_id, file_name, content_type, bytes) VALUES (:a, :f, :t, :b)
                    """).param("a", id).param("f", a.apptNo() + photoExtension(photo.contentType())).param("t", photo.contentType())
                    .param("b", photo.bytes()).update();
        }
        log.add(id, "DELIVERED", now, at == null ? null : at[0], at == null ? null : at[1], "Received by " + receivedBy
                + (phone != null ? " (" + phone + ")" : "") + (note != null ? ". " + note : "") + (photo != null ? " Photo of the waybill kept." : ""));
        if (a.tripRef() != null) {
            loading.deliveredToSite(a.tripRef(), receivedBy, now, note);
        }
        audit.record("fleet.trip_delivered", "appointment", id, null, Map.of("receivedBy", receivedBy, "slip", String.valueOf(a.tripRef())));
        return get(id);
    }

    /** The driver did the errand (fuel, repairs, ...): noted on the trip; the gate records the truck back. */
    public AppointmentView errandDone(UUID id, String note, Double lat, Double lng) {
        AppointmentView a = lock(id);
        if (!"OTHER".equals(a.purpose())) {
            throw new BusinessRuleException("NOT_AN_ERRAND", a.apptNo() + " is not an errand.");
        }
        if (!"DEPARTED".equals(a.status())) {
            throw new BusinessRuleException("NOT_OUT", a.apptNo() + " is " + label(a.status()) + ".");
        }
        String n = OperationsAccess.text(note, 500, "The note");
        double[] at = where(lat, lng);
        log.add(id, "ERRAND_DONE", clock.now(), at == null ? null : at[0], at == null ? null : at[1], "Errand done" + (n != null ? ": " + n : ""));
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
        boolean required = settings.flag(SettingKey.FLEET_ROUTE_APPROVAL);
        jdbc.sql("""
                SELECT id, appt_no FROM fleet.appointments WHERE purpose = 'FINISHED_PRODUCT_DELIVERY' AND trip_ref = :slip AND status = 'SCHEDULED'
                  AND replaces_id IS NULL
                FOR UPDATE
                """).param("slip", slipNo).query().listOfRows().forEach(r -> {
            UUID id = (UUID) r.get("id");
            jdbc.sql("UPDATE fleet.appointments SET status = 'DEPARTED', departed_at = :at, version = version + 1, updated_at = now() WHERE id = :id")
                    .param("at", at).param("id", id).update();
            log.add(id, "TRIP_OUT", at, null, null, "Left on slip " + slipNo);
            if (required && !routeApproved(id)) {
                // The gate lets a loaded truck out on its slip; the missing approval is flagged for the supervisor instead.
                log.add(id, "LEFT_WITHOUT_ROUTE", at, null, null, "Left on slip " + slipNo + " without an approved route");
            }
            audit.record("fleet.trip_departed", "appointment", id, Map.of("status", "SCHEDULED"),
                    Map.of("status", "DEPARTED", "at", at.toString(), "slip", slipNo, "truck", String.valueOf(vehicleReg)));
        });
    }

    /* ================================================================ for the weighbridge */

    @Override
    @Transactional(readOnly = true)
    public List<DeliveryVehicle> availableDeliveryVehicles() {
        return jdbc.sql("""
                SELECT reg_no, kind, capacity_t FROM fleet.vehicles v
                WHERE status = 'AVAILABLE' AND kind IN ('FLATBED', 'TANKER')
                  AND (roadworthy_until IS NULL OR roadworthy_until >= CURRENT_DATE)
                  AND (insurance_until IS NULL OR insurance_until >= CURRENT_DATE)
                  AND NOT EXISTS (SELECT 1 FROM fleet.appointments a WHERE a.vehicle_id = v.id AND a.status IN ('SCHEDULED', 'DEPARTED', 'BETWEEN_TRIPS'))
                ORDER BY reg_no
                """).query(DeliveryVehicle.class).list();
    }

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
                 WHERE a.vehicle_id = :v AND a.purpose = 'RAW_MATERIAL_PICKUP' AND a.status IN ('SCHEDULED','BETWEEN_TRIPS')
                   AND a.depart_at <= :latest AND a.return_by >= :at
                 ORDER BY a.status = 'SCHEDULED', a.depart_at LIMIT 1""")
                .param("v", vehicleId).param("latest", at.plusHours(6)).param("at", at).query(Appointment.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Appointment> pickupOut(UUID vehicleId) {
        return jdbc.sql(API_SELECT + " WHERE a.vehicle_id = :v AND a.purpose = 'RAW_MATERIAL_PICKUP' AND a.status = 'DEPARTED' ORDER BY a.departed_at DESC LIMIT 1")
                .param("v", vehicleId).query(Appointment.class).optional();
    }

    /**
     * A load is in, on this receipt ticket (whether or not the gate recorded the truck leaving). The booking ends with its
     * last load; until then the truck is between loads, booked for the next one. The same ticket twice counts once.
     */
    @Override
    public void pickupReceived(UUID appointmentId, String ticketNo, OffsetDateTime at) {
        AppointmentView a = lock(appointmentId);
        if (!"RAW_MATERIAL_PICKUP".equals(a.purpose()) || !Set.of("SCHEDULED", "DEPARTED", "RETURNED", "BETWEEN_TRIPS").contains(a.status())) {
            return;
        }
        boolean seen = jdbc.sql("SELECT EXISTS (SELECT 1 FROM fleet.appointment_trips WHERE appointment_id = :a AND ticket_no = :t)")
                .param("a", appointmentId).param("t", ticketNo).query(Boolean.class).single();
        if (seen) {
            return;
        }
        int load = jdbc.sql("""
                UPDATE fleet.appointment_trips SET status = 'IN', returned_at = :at, ticket_no = :t
                WHERE appointment_id = :a AND status IN ('OUT','LOADED') RETURNING trip_no
                """).param("at", at).param("t", ticketNo).param("a", appointmentId).query(Integer.class).optional().orElseGet(() -> {
                    int n = a.tripsDone() + 1;
                    jdbc.sql("""
                            INSERT INTO fleet.appointment_trips (id, appointment_id, trip_no, status, returned_at, ticket_no, note)
                            VALUES (:id, :a, :n, 'IN', :at, :t, 'Left without the gate recording it')
                            """).param("id", Ids.newId()).param("a", appointmentId).param("n", n).param("at", at).param("t", ticketNo).update();
                    return n;
                });
        int done = a.tripsDone() + 1;
        boolean last = done >= a.tripsPlanned();
        jdbc.sql("""
                UPDATE fleet.appointments SET status = :status, trips_done = :done, departed_at = coalesce(departed_at, :at), returned_at = :at,
                    completed_at = CASE WHEN :last THEN :at ELSE completed_at END, trip_ref = coalesce(trip_ref, :t), version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("status", last ? "COMPLETED" : "BETWEEN_TRIPS").param("done", done).param("at", at).param("last", last)
                .param("t", ticketNo).param("id", appointmentId).update();
        log.add(appointmentId, "TRIP_IN", at, null, null, (a.tripsPlanned() > 1 ? "Load " + load + " of " + a.tripsPlanned() : "Load")
                + " in on ticket " + ticketNo);
        if (last && a.tripsPlanned() > 1) {
            log.add(appointmentId, "FINISHED", at, null, null, "All " + a.tripsPlanned() + " loads in");
        }
        audit.record(last ? "fleet.trip_completed" : "fleet.load_received", "appointment", appointmentId, Map.of("status", a.status()),
                Map.of("status", last ? "COMPLETED" : "BETWEEN_TRIPS", "ticket", ticketNo, "load", load));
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
        int trips = in.tripsPlanned() == null ? 1 : in.tripsPlanned();
        if (trips < 1 || trips > MOST_LOADS) {
            throw new BusinessRuleException("BAD_TRIPS", "Book 1 to " + MOST_LOADS + " loads.");
        }
        if (trips > 1 && !"RAW_MATERIAL_PICKUP".equals(purpose)) {
            throw new BusinessRuleException("ONE_TRIP", "Only a raw-material pickup makes several loads on one booking.");
        }
        UUID placeId = in.placeId();
        if (placeId != null) {
            Boolean active = jdbc.sql("SELECT active FROM fleet.places WHERE id = :id").param("id", placeId).query(Boolean.class).optional()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_PLACE", "That place is not on the map."));
            if (!active) {
                throw new BusinessRuleException("PLACE_INACTIVE", "That place is no longer used.");
            }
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
                UUID supplierId = in.supplierId();
                String itemCode = in.itemCode();
                BulkDischarges.Discharge discharge = null;
                if (in.dischargeId() != null) {
                    BulkDischarges lookup = discharges.getIfAvailable();
                    discharge = (lookup == null ? Optional.<BulkDischarges.Discharge>empty() : lookup.openDischarge(in.dischargeId()))
                            .orElseThrow(() -> new BusinessRuleException("DISCHARGE_CLOSED", "That discharge is no longer taking loads."));
                    if (supplierId != null && !supplierId.equals(discharge.supplierId())) {
                        throw new BusinessRuleException("WRONG_SUPPLIER", discharge.dischargeNo() + " is from " + discharge.supplierName() + ".");
                    }
                    if (itemCode != null && !itemCode.isBlank() && !itemCode.strip().equalsIgnoreCase(discharge.itemCode())) {
                        throw new BusinessRuleException("WRONG_MATERIAL", discharge.dischargeNo() + " is " + discharge.itemName() + ".");
                    }
                    supplierId = discharge.supplierId();
                    itemCode = discharge.itemCode();
                }
                if (supplierId == null) {
                    throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier the material is collected from.");
                }
                UUID supplierKey = supplierId;
                String supplier = jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :id AND status = 'ACTIVE'").param("id", supplierKey)
                        .query(String.class).optional()
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER", "That supplier is not active."));
                InventoryApi.Item item = inventory.item(Optional.ofNullable(itemCode).orElse("").strip().toUpperCase(Locale.ROOT))
                        .filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_MATERIAL", "Choose the raw material to collect."));
                BigDecimal tonnes = OperationsAccess.positive(in.expectedTonnes(), (BigDecimal) v.get("capacity_t"),
                        "Enter the tonnes expected" + (trips > 1 ? " on each load" : "") + ", up to " + reg + "'s capacity of "
                                + ((BigDecimal) v.get("capacity_t")).stripTrailingZeros().toPlainString() + " t.");
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, supplierKey, supplier, item.code(), tonnes,
                        OperationsAccess.text(in.pickupLocation(), 200, "The pickup place"), null, null, null, null, note, trips, placeId,
                        discharge == null ? null : discharge.id(), discharge == null ? null : discharge.dischargeNo(), null, null);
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
                        destination != null ? destination : (String) o.get("site_address"), note, 1, placeId, null, null, null, null);
            }
            case "RAW_MATERIAL_DUMPING" -> {
                if ("TANKER".equals(kind)) {
                    throw new BusinessRuleException("WRONG_TRUCK", reg + " is a cement tanker; book a tipper or flatbed to take dumped material out.");
                }
                DumpingApi.DumpingJob job = (in.disposalId() == null ? Optional.<DumpingApi.DumpingJob>empty() : dumping.job(in.disposalId()))
                        .filter(j -> "APPROVED".equals(j.status()) || (id != null && id.equals(j.appointmentId())))
                        .orElseThrow(() -> new BusinessRuleException("DUMPING_REQUIRED", "Choose a signed dumping that is waiting for a truck."));
                if (job.quantity().compareTo((BigDecimal) v.get("capacity_t")) > 0) {
                    throw new BusinessRuleException("TOO_HEAVY", job.disposalNo() + " is " + job.quantity().stripTrailingZeros().toPlainString() + " t, more than "
                            + reg + " carries (" + ((BigDecimal) v.get("capacity_t")).stripTrailingZeros().toPlainString() + " t). Book a bigger truck.");
                }
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, null, null, job.itemCode(), job.quantity(), null, null, null, null,
                        job.dumpSite(), note, 1, placeId, null, null, job.id(), job.disposalNo());
            }
            default -> {
                if (note == null || note.length() < 3) {
                    throw new BusinessRuleException("NOTE_REQUIRED", "Say what the trip is for (fuel, repairs, ...). It never touches stock.");
                }
                yield new Booking(purpose, in.vehicleId(), in.driverId(), depart, ret, null, null, null, null, null, null, null, null,
                        OperationsAccess.text(in.destination(), 300, "The destination"), note, 1, placeId, null, null, null, null);
            }
        };
    }

    /** A truck that can be booked: in the register, available, papers in date until the trip's last day. */
    private Map<String, Object> truck(UUID vehicleId, LocalDate lastDay) {
        Map<String, Object> v = truckPapers(vehicleId, lastDay);
        String reg = (String) v.get("reg_no");
        if (!"AVAILABLE".equals(v.get("status"))) {
            throw new BusinessRuleException("TRUCK_UNAVAILABLE", reg + " is " + label((String) v.get("status")) + ".");
        }
        return v;
    }

    private Map<String, Object> truckPapers(UUID vehicleId, LocalDate lastDay) {
        Map<String, Object> v = jdbc.sql("SELECT reg_no, kind, capacity_t, status, roadworthy_until, insurance_until FROM fleet.vehicles WHERE id = :id")
                .param("id", vehicleId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRUCK", "That truck is not in the fleet register."));
        papers((String) v.get("reg_no"), (LocalDate) date(v.get("roadworthy_until")), (LocalDate) date(v.get("insurance_until")), lastDay);
        return v;
    }

    /** A driver who can be booked: registered, active, licence in date until the trip's last day. */
    private Map<String, Object> driver(UUID driverId, LocalDate lastDay) {
        Map<String, Object> d = jdbc.sql("SELECT name, active, status, licence_until FROM fleet.drivers WHERE id = :id").param("id", driverId)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_DRIVER", "That driver is not registered."));
        if (!Boolean.TRUE.equals(d.get("active"))) {
            String state = switch (String.valueOf(d.get("status"))) {
                case "ON_LEAVE" -> "on leave";
                case "SUSPENDED" -> "suspended";
                default -> "no longer a company driver";
            };
            throw new BusinessRuleException("DRIVER_INACTIVE", d.get("name") + " is " + state + ": choose another driver.");
        }
        LocalDate licence = (LocalDate) date(d.get("licence_until"));
        if (licence.isBefore(lastDay)) {
            throw new BusinessRuleException("LICENCE_LAPSES", d.get("name") + "'s driving licence " + (licence.isBefore(clock.today()) ? "expired" : "expires")
                    + " on " + licence + ", before this trip ends.");
        }
        return d;
    }

    /** Papers and licence must still be valid on the day the truck actually leaves, and the truck must be at the plant. */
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
        jdbc.sql("""
                SELECT appt_no, status FROM fleet.appointments WHERE vehicle_id = :v AND status IN ('DEPARTED','RETURNED','BETWEEN_TRIPS')
                  AND id <> :id LIMIT 1
                """).param("v", a.vehicleId()).param("id", a.id()).query().listOfRows().stream().findFirst().ifPresent(r -> {
                    throw "BETWEEN_TRIPS".equals(r.get("status"))
                            ? new BusinessRuleException("TRUCK_BOOKED", a.vehicleReg() + " is still booked between loads on " + r.get("appt_no")
                            + ": finish that booking first.")
                            : new BusinessRuleException("TRUCK_OUT", a.vehicleReg() + " is still out on another trip.");
                });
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
                FROM fleet.appointments WHERE %s = :who AND status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS')
                  AND (CAST(:self AS uuid) IS NULL OR id <> :self) AND tstzrange(depart_at, return_by) && tstzrange(:d, :r) LIMIT 1
                """.formatted(column))
                .param("tz", clock.zone().getId()).param("who", who).param("self", self).param("d", depart).param("r", ret)
                .query().listOfRows().stream().findFirst()
                .ifPresent(r -> {
                    throw new BusinessRuleException("DOUBLE_BOOKED", message + " on " + r.get("appt_no") + " from " + r.get("depart_at")
                            + " to " + r.get("return_by") + ".");
                });
    }

    private boolean routeApproved(UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM fleet.trip_routes WHERE appointment_id = :a AND status = 'APPROVED')").param("a", id)
                .query(Boolean.class).single();
    }

    AppointmentView lock(UUID id) {
        jdbc.sql("SELECT id FROM fleet.appointments WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Appointment", id));
        return get(id);
    }

    /** A place the driver reported from: both coordinates or neither. */
    private static double[] where(Double lat, Double lng) {
        if (lat == null && lng == null) {
            return null;
        }
        if (lat == null || lng == null || !Geo.valid(lat, lng)) {
            throw new BusinessRuleException("BAD_POINT", "The location isn't on the map.");
        }
        return new double[] {Geo.round6(lat), Geo.round6(lng)};
    }

    /** A photo sent as a data address (data:image/jpeg;base64,...), up to 1.5 MB. */
    static Photo photo(String dataUrl) {
        return photo(dataUrl, MOST_PHOTO_BYTES);
    }

    static Photo photo(String dataUrl, int most) {
        if (dataUrl == null || dataUrl.isBlank()) {
            return null;
        }
        Matcher m = DATA_URL.matcher(dataUrl.strip());
        if (!m.matches()) {
            throw new BusinessRuleException("BAD_PHOTO", "Send the photo as a JPEG, PNG or WebP picture.");
        }
        byte[] bytes;
        try {
            bytes = Base64.getMimeDecoder().decode(m.group(2));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("BAD_PHOTO", "The photo could not be read.");
        }
        if (bytes.length == 0 || bytes.length > most) {
            throw new BusinessRuleException("PHOTO_TOO_BIG", "The photo must be under " + (most >= 1_000_000 ? new BigDecimal(most).divide(new BigDecimal("1000000"))
                    .stripTrailingZeros().toPlainString() + " MB" : most / 1000 + " KB") + ".");
        }
        String type = m.group(1);
        boolean looksRight = switch (type) {
            case "image/jpeg" -> bytes.length > 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8;
            case "image/png" -> bytes.length > 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
            default -> bytes.length > 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F' && bytes[8] == 'W'
                    && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        };
        if (!looksRight) {
            throw new BusinessRuleException("BAD_PHOTO", "The photo is not the picture it says it is.");
        }
        com.pms.finance.platform.files.FileGuard.check(null, bytes, java.util.Set.of("image/jpeg", "image/png", "image/webp"), most);
        return new Photo(null, type, bytes);
    }

    static String photoExtension(String type) {
        return switch (type) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
    }

    private String when(OffsetDateTime t) {
        return t.atZoneSameInstant(clock.zone()).format(WHEN);
    }

    private static Object date(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : v;
    }

    static String label(String status) {
        return status == null ? "" : "BETWEEN_TRIPS".equals(status) ? "between loads" : status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String blankUpper(String s) {
        return s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.strip()) ? null : s.strip().toUpperCase(Locale.ROOT);
    }

    /** What the screens need to book a truck: suppliers, materials, orders to deliver, places on the map and open discharges. */
    @Transactional(readOnly = true)
    public Map<String, Object> options(List<RouteLibrary.PlaceView> places) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("suppliers", suppliers());
        out.put("materials", materials());
        out.put("orders", deliverableOrders());
        out.put("places", places);
        out.put("discharges", openDischarges());
        out.put("dumpings", dumping.toBook());
        return out;
    }

    /* ================================================================ shapes */

    private record Booking(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId,
                           String supplierName, String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId,
                           String orderNo, String customerName, String destination, String note, int tripsPlanned, UUID placeId,
                           UUID dischargeId, String dischargeNo, UUID disposalId, String disposalNo) {
    }

    /**
     * A booking. {@code tripsPlanned} (raw-material pickups only, default 1): loads on one booking. {@code placeId}: where the
     * truck goes on the map, which narrows the routes offered. {@code dischargeId}: the bulk discharge the loads count against.
     */
    public record BookingInput(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy,
                               UUID supplierId, String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId,
                               String destination, String note, Integer version, Integer tripsPlanned, UUID placeId, UUID dischargeId,
                               UUID disposalId) {

        public BookingInput(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId,
                            String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId, String destination, String note,
                            Integer version, Integer tripsPlanned, UUID placeId, UUID dischargeId) {
            this(purpose, vehicleId, driverId, departAt, returnBy, supplierId, itemCode, expectedTonnes, pickupLocation, orderId, destination,
                    note, version, tripsPlanned, placeId, dischargeId, null);
        }

        public BookingInput(String purpose, UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId,
                            String itemCode, BigDecimal expectedTonnes, String pickupLocation, UUID orderId, String destination, String note,
                            Integer version) {
            this(purpose, vehicleId, driverId, departAt, returnBy, supplierId, itemCode, expectedTonnes, pickupLocation, orderId, destination,
                    note, version, null, null, null, null);
        }
    }

    public record AppointmentView(UUID id, String apptNo, String purpose, String status, UUID vehicleId, String vehicleReg, String fleetNo,
                                  String vehicleKind, BigDecimal capacityT, UUID driverId, String driverName, String driverPhone,
                                  OffsetDateTime departAt, OffsetDateTime returnBy, UUID supplierId, String supplierName, String itemCode,
                                  BigDecimal expectedTonnes, String pickupLocation, UUID orderId, String orderNo, String customerName,
                                  String destination, String note, String tripRef, OffsetDateTime departedAt, OffsetDateTime returnedAt,
                                  OffsetDateTime completedAt, OffsetDateTime cancelledAt, String cancelReason, String createdName,
                                  OffsetDateTime createdAt, int version, UUID replacesId, String replacesNo, OffsetDateTime replacedAt,
                                  String relievedBy, int tripsPlanned, int tripsDone, UUID placeId, String placeName, Double placeLat,
                                  Double placeLng, UUID dischargeId, String dischargeNo, String finishedNote, OffsetDateTime deliveredAt,
                                  String receivedBy, String receiverPhone, String deliveryNote, Double deliveredLat, Double deliveredLng,
                                  boolean deliveryPhoto, UUID routeId, String routeStatus, String routeName, OffsetDateTime trackedAt,
                                  UUID bulkId, String bulkNo, Integer loadBags, BigDecimal loadTonnes, UUID disposalId, String disposalNo,
                                  String vehicleStatus, String holdReason, long truckChanges) {

        /** A relief trip: it took over a trip whose truck broke down. */
        public boolean relief() {
            return replacesId != null;
        }

        /** Where the trip goes, in words: the supplier, the customer or the errand's destination. */
        public String goingTo() {
            return switch (purpose) {
                case "RAW_MATERIAL_PICKUP" -> supplierName + (pickupLocation != null ? ", " + pickupLocation : "");
                case "FINISHED_PRODUCT_DELIVERY" -> customerName + (destination != null ? ", " + destination : "");
                case "RAW_MATERIAL_DUMPING" -> "Dumping " + disposalNo + (destination != null ? " at " + destination : "");
                default -> destination != null ? destination : note;
            };
        }
    }

    @Transactional(readOnly = true)
    public List<TruckChange> truckChanges(UUID id) {
        get(id);
        return jdbc.sql("""
                SELECT id, from_reg, to_reg, from_driver, to_driver, reason, changed_name, changed_at FROM fleet.truck_changes
                WHERE appointment_id = :a ORDER BY changed_at
                """).param("a", id).query(TruckChange.class).list();
    }

    public record TruckChange(UUID id, String fromReg, String toReg, String fromDriver, String toDriver, String reason, String changedName,
                              OffsetDateTime changedAt) {
    }

    /** One load of a pickup. */
    public record TripLoad(UUID id, int tripNo, String status, OffsetDateTime departedAt, OffsetDateTime loadedAt, String waybillNo,
                           BigDecimal waybillTonnes, OffsetDateTime returnedAt, String ticketNo, BigDecimal netTonnes, String note) {
    }

    /** Another truck (and, if chosen, driver) for a booking whose truck can't go. */
    public record ReplaceInput(UUID vehicleId, UUID driverId, String reason) {
    }

    /** The truck and driver sent to take over a trip in progress; times default to now and the trip's own return. */
    public record ReliefInput(UUID vehicleId, UUID driverId, OffsetDateTime departAt, OffsetDateTime returnBy, String note) {
    }

    /** More loads, or a later end, for a pickup that has started. */
    public record ExtendInput(Integer tripsPlanned, OffsetDateTime returnBy) {
    }

    public record LoadedInput(String waybillNo, BigDecimal waybillTonnes, String note, Double lat, Double lng) {
    }

    /** {@code photo}: a picture of the signed waybill as a data address (data:image/jpeg;base64,...), optional. */
    public record DeliveredInput(String receivedBy, String receiverPhone, String note, Double lat, Double lng, String photo) {
    }

    public record Photo(String fileName, String contentType, byte[] bytes) {
    }

    /** A truck or driver that could take over a booking, and why not when it can't. */
    public record Candidate(UUID id, String label, String detail, String kind, BigDecimal capacityT, boolean fits, String reason) {
    }

    public record ReplacementOptions(String mode, OffsetDateTime departAt, OffsetDateTime returnBy, BigDecimal loadTonnes, String kindNeeded,
                                     List<Candidate> trucks, List<Candidate> drivers) {
    }
}
