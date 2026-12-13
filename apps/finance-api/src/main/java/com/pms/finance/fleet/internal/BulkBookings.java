package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.BulkDischarges;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bulk bookings: several trucks booked at once for one bulk job. Raw material: a vessel's (or quarry's) discharge, chosen
 * or opened with the vessel's details; each truck goes back and forth for a number of loads. Finished products: a large
 * order of cement, one delivery per truck. Each truck gets its own booking, named after the bulk booking, so it leaves,
 * loads and weighs in as any other; if one truck can't be booked, none is.
 * <p>
 * The collective weight is what the bulk booking's own trucks brought over the weighbridge: receipts for a discharge,
 * dispatches of the order. For a discharge, the discharge's own total (every truck, the supplier's too) stands beside it.
 */
@Service
@Transactional
public class BulkBookings {

    static final Set<String> PURPOSES = Set.of("RAW_MATERIAL_PICKUP", "FINISHED_PRODUCT_DELIVERY");
    static final int MOST_TRUCKS = 30;

    /** The weighbridge tickets of a bulk booking's trucks (:b is its id). */
    private static final String TICKETS = """
            t.voided_at IS NULL AND t.net_kg IS NOT NULL AND (
              (b.purpose = 'RAW_MATERIAL_PICKUP' AND t.operation = 'RECEIPT'
                 AND t.appointment_id IN (SELECT x.id FROM fleet.appointments x WHERE x.bulk_id = b.id))
              OR (b.purpose = 'FINISHED_PRODUCT_DELIVERY' AND t.operation = 'DISPATCH' AND t.order_no = b.order_no
                 AND t.vehicle_id IN (SELECT x.vehicle_id FROM fleet.appointments x WHERE x.bulk_id = b.id)
                 AND t.weighed_at >= b.depart_at - interval '1 day'))
            """;

    private static final String SELECT = """
            SELECT b.id, b.bulk_no, b.purpose, b.discharge_id, b.discharge_no, d.status AS discharge_status, d.vessel_name, d.voyage_no,
                   d.bill_of_lading, d.port_berth, d.vessel_arrived_on, d.source, b.order_id, b.order_no, b.customer_name, b.supplier_id,
                   b.supplier_name, b.item_code, b.item_name, b.trucks, b.loads_per_truck, b.depart_at, b.return_by, b.note, b.created_name,
                   b.created_at,
                   coalesce(a.bookings, 0) AS bookings, coalesce(a.active, 0) AS active, coalesce(a.completed, 0) AS completed,
                   coalesce(a.cancelled, 0) AS cancelled, coalesce(a.loads_planned, 0) AS loads_planned, coalesce(a.loads_done, 0) AS loads_done,
                   coalesce(w.tonnes, 0) AS tonnes, coalesce(w.weighings, 0) AS weighings, w.last_at,
                   CASE WHEN b.discharge_id IS NOT NULL THEN d.expected_tonnes ELSE o.tonnes END AS expected_tonnes,
                   CASE WHEN b.discharge_id IS NOT NULL THEN coalesce((SELECT round(sum(coalesce(t.received_kg, t.net_kg)) / 1000, 3)
                          FROM supply.loads l JOIN weighbridge.tickets t ON t.id = l.ticket_id
                          WHERE l.discharge_id = b.discharge_id AND t.voided_at IS NULL), 0) END AS discharge_tonnes
            FROM fleet.bulk_bookings b
            LEFT JOIN supply.discharges d ON d.id = b.discharge_id
            LEFT JOIN sales.orders o ON o.id = b.order_id
            LEFT JOIN LATERAL (
              SELECT count(*) AS bookings,
                     count(*) FILTER (WHERE x.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS')) AS active,
                     count(*) FILTER (WHERE x.status = 'COMPLETED') AS completed,
                     count(*) FILTER (WHERE x.status IN ('CANCELLED','REPLACED')) AS cancelled,
                     sum(x.trips_planned) FILTER (WHERE x.status NOT IN ('CANCELLED','REPLACED')) AS loads_planned,
                     sum(CASE WHEN x.purpose = 'FINISHED_PRODUCT_DELIVERY'
                              THEN CASE WHEN x.status = 'COMPLETED' OR x.delivered_at IS NOT NULL THEN 1 ELSE 0 END
                              ELSE x.trips_done END) AS loads_done
              FROM fleet.appointments x WHERE x.bulk_id = b.id) a ON true
            LEFT JOIN LATERAL (
              SELECT round(sum(coalesce(t.received_kg, t.net_kg)) / 1000, 3) AS tonnes, count(*) AS weighings, max(t.weighed_at) AS last_at
              FROM weighbridge.tickets t WHERE\s""" + TICKETS + ") w ON true\n";

    private final JdbcClient jdbc;
    private final Appointments appointments;
    private final ObjectProvider<BulkDischarges> discharges;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FleetAccess access;
    private final FinanceClock clock;

    BulkBookings(JdbcClient jdbc, Appointments appointments, ObjectProvider<BulkDischarges> discharges, NumberSeries numbers, AuditService audit,
                 FleetAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.appointments = appointments;
        this.discharges = discharges;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    /* ================================================================ booking */

    public BulkView book(BulkInput in) {
        BulkInput b = in == null ? new BulkInput(null, null, null, null, null, null, null, null, null, null, null, null) : in;
        String purpose = b.purpose() == null ? "" : b.purpose().strip().toUpperCase(Locale.ROOT);
        if (!PURPOSES.contains(purpose)) {
            throw new BusinessRuleException("BAD_PURPOSE", "A bulk booking collects raw material, or delivers a large order of cement.");
        }
        boolean raw = "RAW_MATERIAL_PICKUP".equals(purpose);
        List<TruckInput> trucks = b.trucks() == null ? List.of() : b.trucks();
        if (trucks.isEmpty()) {
            throw new BusinessRuleException("TRUCKS_REQUIRED", "Choose the trucks for the bulk booking.");
        }
        if (trucks.size() > MOST_TRUCKS) {
            throw new BusinessRuleException("TOO_MANY_TRUCKS", "Book at most " + MOST_TRUCKS + " trucks at once.");
        }
        Set<UUID> vehicles = new HashSet<>();
        Set<UUID> drivers = new HashSet<>();
        for (TruckInput t : trucks) {
            if (t == null || t.vehicleId() == null) {
                throw new BusinessRuleException("TRUCK_REQUIRED", "Choose each truck.");
            }
            if (t.driverId() == null) {
                throw new BusinessRuleException("DRIVER_REQUIRED", "Choose a driver for each truck.");
            }
            if (!vehicles.add(t.vehicleId())) {
                throw new BusinessRuleException("SAME_TRUCK", "A truck is chosen twice.");
            }
            if (!drivers.add(t.driverId())) {
                throw new BusinessRuleException("SAME_DRIVER", "A driver is chosen for two trucks: each truck needs its own driver.");
            }
        }
        if (b.departAt() == null || b.returnBy() == null || !b.returnBy().isAfter(b.departAt())) {
            throw new BusinessRuleException("BAD_TIMES", "Enter when the trucks leave, and when they are due back after that.");
        }
        String note = OperationsAccess.text(b.note(), 500, "The note");
        int loads = 1;
        Job job;
        if (raw) {
            loads = b.loadsPerTruck() == null ? 1 : b.loadsPerTruck();
            if (loads < 1 || loads > 60) {
                throw new BusinessRuleException("BAD_TRIPS", "Each truck makes from 1 to 60 loads.");
            }
            BulkDischarges lookup = discharges.getIfAvailable();
            if (lookup == null) {
                throw new BusinessRuleException("NO_SUPPLY", "Bulk discharges aren't available.");
            }
            BulkDischarges.Discharge d;
            if (b.dischargeId() != null) {
                d = lookup.openDischarge(b.dischargeId())
                        .orElseThrow(() -> new BusinessRuleException("DISCHARGE_CLOSED", "That discharge is no longer taking loads."));
            } else if (b.discharge() != null) {
                d = lookup.create(b.discharge());
            } else {
                throw new BusinessRuleException("DISCHARGE_REQUIRED", "Choose the vessel's discharge, or give the vessel's details to open one.");
            }
            job = new Job(d.id(), d.dischargeNo(), d.supplierId(), d.supplierName(), d.itemCode(), d.itemName(), d.source(), null, null, null);
        } else {
            if (b.orderId() == null) {
                throw new BusinessRuleException("ORDER_REQUIRED", "Choose the confirmed order the trucks deliver.");
            }
            Map<String, Object> o = jdbc.sql("""
                    SELECT o.order_no, c.name AS customer_name,
                           (SELECT string_agg(DISTINCT coalesce(l.description, l.sku), ', ') FROM sales.order_lines l
                            WHERE l.order_id = o.id AND l.kind = 'PRODUCT') AS product
                    FROM sales.orders o JOIN customers.customers c ON c.id = o.customer_id WHERE o.id = :id
                    """).param("id", b.orderId()).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_ORDER", "That order does not exist."));
            job = new Job(null, null, null, null, null, (String) o.get("product"), null, b.orderId(), (String) o.get("order_no"),
                    (String) o.get("customer_name"));
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        String bulkNo = numbers.next("BLK", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO fleet.bulk_bookings (id, bulk_no, purpose, discharge_id, discharge_no, order_id, order_no, customer_name, supplier_id,
                    supplier_name, item_code, item_name, trucks, loads_per_truck, depart_at, return_by, note, created_by, created_name)
                VALUES (:id, :no, :purpose, :discharge, :dischargeNo, :order, :orderNo, :customer, :supplier, :supplierName, :item, :itemName,
                    :trucks, :loads, :depart, :ret, :note, :by, :byName)
                """).param("id", id).param("no", bulkNo).param("purpose", purpose).param("discharge", job.dischargeId())
                .param("dischargeNo", job.dischargeNo()).param("order", job.orderId()).param("orderNo", job.orderNo()).param("customer", job.customerName())
                .param("supplier", job.supplierId()).param("supplierName", job.supplierName()).param("item", job.itemCode()).param("itemName", job.itemName())
                .param("trucks", trucks.size()).param("loads", loads).param("depart", b.departAt()).param("ret", b.returnBy()).param("note", note)
                .param("by", u.id()).param("byName", u.label()).update();
        for (TruckInput t : trucks) {
            Map<String, Object> v = jdbc.sql("SELECT reg_no, capacity_t FROM fleet.vehicles WHERE id = :id").param("id", t.vehicleId()).query()
                    .listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TRUCK", "A truck chosen is not in the fleet register."));
            String reg = (String) v.get("reg_no");
            BookingInput booking = raw
                    ? new BookingInput(purpose, t.vehicleId(), t.driverId(), b.departAt(), b.returnBy(), job.supplierId(), job.itemCode(),
                            b.tonnesPerLoad() != null ? b.tonnesPerLoad() : (BigDecimal) v.get("capacity_t"), job.source(), null, null, note,
                            null, loads, b.placeId(), job.dischargeId())
                    : new BookingInput(purpose, t.vehicleId(), t.driverId(), b.departAt(), b.returnBy(), null, null, null, null, b.orderId(),
                            b.destination(), note, null, 1, b.placeId(), null);
            AppointmentView booked;
            try {
                booked = appointments.book(booking);
            } catch (BusinessRuleException e) {
                // Which truck couldn't be booked; nothing of the bulk booking stays.
                throw new BusinessRuleException(e.code(), reg + ": " + e.getMessage());
            }
            jdbc.sql("UPDATE fleet.appointments SET bulk_id = :b, bulk_no = :no WHERE id = :id").param("b", id).param("no", bulkNo)
                    .param("id", booked.id()).update();
        }
        BulkView created = get(id);
        audit.record("fleet.bulk_booked", "bulk_booking", id, null, Map.of("no", bulkNo, "purpose", purpose, "trucks", trucks.size(),
                "loads", loads, "for", raw ? job.dischargeNo() : job.orderNo()));
        return created;
    }

    /* ================================================================ reading */

    /** Bulk bookings, newest first; {@code state}: ACTIVE (in progress or on hold), DONE (completed or cancelled) or ALL. */
    @Transactional(readOnly = true)
    public List<BulkView> list(String state) {
        String s = state == null || state.isBlank() ? "ALL" : state.strip().toUpperCase(Locale.ROOT);
        List<BulkView> all = jdbc.sql(SELECT + " ORDER BY b.created_at DESC LIMIT 500").query(this::map).list();
        return switch (s) {
            case "ACTIVE" -> all.stream().filter(v -> "IN_PROGRESS".equals(v.status()) || "ON_HOLD".equals(v.status())).toList();
            case "DONE" -> all.stream().filter(v -> "COMPLETED".equals(v.status()) || "CANCELLED".equals(v.status())).toList();
            default -> all;
        };
    }

    @Transactional(readOnly = true)
    public BulkView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE b.id = :id").param("id", id).query(this::map).optional()
                .orElseThrow(() -> NotFoundException.of("Bulk booking", id));
    }

    /** The bulk booking, each truck's booking and every weighing of its trucks. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        BulkView bulk = get(id);
        List<AppointmentView> bookings = jdbc.sql("SELECT id FROM fleet.appointments WHERE bulk_id = :b ORDER BY appt_no").param("b", id)
                .query(UUID.class).list().stream().map(appointments::get).toList();
        List<Weighing> weighings = jdbc.sql("""
                SELECT t.id, t.ticket_no, t.operation, t.weighed_at, t.vehicle_reg, t.driver_name, coalesce(i.name, t.material, t.product) AS material,
                       round(coalesce(t.received_kg, t.net_kg) / 1000, 3) AS tonnes,
                       coalesce(a.appt_no, (SELECT x.appt_no FROM fleet.appointments x WHERE x.bulk_id = b.id AND x.vehicle_id = t.vehicle_id
                                            ORDER BY x.depart_at LIMIT 1)) AS appt_no
                FROM fleet.bulk_bookings b
                JOIN weighbridge.tickets t ON\s""" + TICKETS + """
                LEFT JOIN inventory.items i ON i.id = t.item_id
                LEFT JOIN fleet.appointments a ON a.id = t.appointment_id
                WHERE b.id = :b ORDER BY t.weighed_at DESC
                """).param("b", id).query(Weighing.class).list();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bulk", bulk);
        out.put("bookings", bookings);
        out.put("weighings", weighings);
        return out;
    }

    private BulkView map(ResultSet rs, int row) throws SQLException {
        String purpose = rs.getString("purpose");
        String dischargeStatus = rs.getString("discharge_status");
        long active = rs.getLong("active");
        long completed = rs.getLong("completed");
        // In progress while a truck is booked; on hold with its discharge; then completed, or cancelled if no truck did anything.
        String status = active > 0 ? ("ON_HOLD".equals(dischargeStatus) ? "ON_HOLD" : "IN_PROGRESS") : completed > 0 ? "COMPLETED" : "CANCELLED";
        return new BulkView(rs.getObject("id", UUID.class), rs.getString("bulk_no"), purpose, rs.getObject("discharge_id", UUID.class),
                rs.getString("discharge_no"), dischargeStatus, rs.getString("vessel_name"), rs.getString("voyage_no"), rs.getString("bill_of_lading"),
                rs.getString("port_berth"), rs.getObject("vessel_arrived_on", LocalDate.class), rs.getString("source"),
                rs.getObject("order_id", UUID.class), rs.getString("order_no"), rs.getString("customer_name"), rs.getObject("supplier_id", UUID.class),
                rs.getString("supplier_name"), rs.getString("item_code"), rs.getString("item_name"), rs.getInt("trucks"), rs.getInt("loads_per_truck"),
                rs.getObject("depart_at", OffsetDateTime.class), rs.getObject("return_by", OffsetDateTime.class), rs.getString("note"),
                rs.getString("created_name"), rs.getObject("created_at", OffsetDateTime.class), rs.getLong("bookings"), active, completed,
                rs.getLong("cancelled"), rs.getLong("loads_planned"), rs.getLong("loads_done"), rs.getBigDecimal("tonnes"), rs.getLong("weighings"),
                rs.getObject("last_at", OffsetDateTime.class), rs.getBigDecimal("expected_tonnes"), rs.getBigDecimal("discharge_tonnes"), status);
    }

    /* ================================================================ shapes */

    /** What the bulk job is: a discharge (its supplier, material and source) or an order (its customer). */
    private record Job(UUID dischargeId, String dischargeNo, UUID supplierId, String supplierName, String itemCode, String itemName, String source,
                       UUID orderId, String orderNo, String customerName) {
    }

    /**
     * A bulk booking. For raw material, either {@code dischargeId} (a discharge already open) or {@code discharge} (the vessel's
     * details: a discharge is opened for it). For cement, {@code orderId}. Each truck with its driver; raw-material trucks make
     * {@code loadsPerTruck} loads of {@code tonnesPerLoad} (each truck's capacity when not given).
     */
    public record BulkInput(String purpose, UUID dischargeId, BulkDischarges.NewDischarge discharge, UUID orderId, OffsetDateTime departAt,
                            OffsetDateTime returnBy, Integer loadsPerTruck, BigDecimal tonnesPerLoad, UUID placeId, String destination, String note,
                            List<TruckInput> trucks) {
    }

    public record TruckInput(UUID vehicleId, UUID driverId) {
    }

    /**
     * {@code tonnes}: what the bulk booking's own trucks have brought over the weighbridge (the collective weight);
     * {@code dischargeTonnes}: everything received for its discharge, every truck's; {@code expectedTonnes}: the discharge's
     * or the order's. {@code status}: IN_PROGRESS, ON_HOLD, COMPLETED or CANCELLED.
     */
    public record BulkView(UUID id, String bulkNo, String purpose, UUID dischargeId, String dischargeNo, String dischargeStatus, String vesselName,
                           String voyageNo, String billOfLading, String portBerth, LocalDate vesselArrivedOn, String source, UUID orderId, String orderNo,
                           String customerName, UUID supplierId, String supplierName, String itemCode, String itemName, int trucks, int loadsPerTruck,
                           OffsetDateTime departAt, OffsetDateTime returnBy, String note, String createdName, OffsetDateTime createdAt, long bookings,
                           long active, long completed, long cancelled, long loadsPlanned, long loadsDone, BigDecimal tonnes, long weighings,
                           OffsetDateTime lastWeighedAt, BigDecimal expectedTonnes, BigDecimal dischargeTonnes, String status) {
    }

    public record Weighing(UUID id, String ticketNo, String operation, OffsetDateTime weighedAt, String vehicleReg, String driverName, String material,
                           BigDecimal tonnes, String apptNo) {
    }
}
