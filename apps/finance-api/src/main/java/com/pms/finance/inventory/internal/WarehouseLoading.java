package com.pms.finance.inventory.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.LoadingApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loading, as the warehouse sees it. Cement: the day's trucks on their sales loading slips, each with where the cement
 * goes (the distributor, the order, the site) and its weighbridge weighing; packing confirms the bags put on at the loading
 * bay. Raw material: trucks loaded for the store, company trucks at the source (the supplier's waybill, taken by the
 * driver) and suppliers' own trucks at the gate, with the weighbridge's net against the waybill once weighed.
 * <p>
 * Each officer sees their own store, oversight both. Reading only: loading is confirmed through the loading bay, and the
 * stock moves when the weighbridge weighs the truck out (cement) or in (raw material).
 */
@Service
@Transactional(readOnly = true)
public class WarehouseLoading {

    static final String SLIP_DOCUMENT = "LOADING_SLIP";
    private static final BigDecimal THOUSAND = new BigDecimal("1000");

    private final JdbcClient jdbc;
    private final LoadingApi loading;
    private final DocumentsApi documents;
    private final SettingsService settings;
    private final OperationsAccess access;
    private final FinanceClock clock;

    WarehouseLoading(JdbcClient jdbc, LoadingApi loading, DocumentsApi documents, SettingsService settings, OperationsAccess access,
                     FinanceClock clock) {
        this.jdbc = jdbc;
        this.loading = loading;
        this.documents = documents;
        this.settings = settings;
        this.access = access;
        this.clock = clock;
    }

    /** The day's loading: cement for the finished goods store, raw material for the raw materials store; null where not one's own. */
    public Board board(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        boolean all = access.user().has(Permission.OPERATIONS_OVERSIGHT);
        boolean cement = all || access.user().has(Permission.FINISHED_GOODS_MANAGE);
        boolean raw = all || access.user().has(Permission.RAW_MATERIALS_MANAGE);
        List<CementLoad> loads = cement ? cement(d) : null;
        return new Board(d, settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH), loads, cement ? products(loads) : null, raw ? raw(d) : null);
    }

    /** The loading slip as printed for the driver (the stored copy the QR code checks), when it has been printed. */
    public Slip slip(UUID slipId) {
        LoadingApi.Slip s = loading.slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        DocumentsApi.StoredDocument doc = documents.latest(SLIP_DOCUMENT, slipId)
                .orElseThrow(() -> new NotFoundException("The printed loading slip " + s.slipNo() + " (not printed yet)"));
        return new Slip(s.slipNo() + ".pdf", documents.content(doc.id()));
    }

    /* ================================================================ cement */

    private List<CementLoad> cement(LocalDate day) {
        List<LoadingApi.Slip> slips = loading.expected(day);
        if (slips.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = slips.stream().map(s -> s.id()).toList();
        List<UUID> orders = slips.stream().map(s -> s.orderId()).distinct().toList();
        Map<UUID, Distribution> where = new HashMap<>();
        jdbc.sql("""
                SELECT o.id, o.order_no, o.status, o.collection, o.channel, o.requested_date, o.scheduled_date, o.pickup_deadline, o.tonnes,
                       o.trucks, o.notes, c.code, c.name, c.segment, c.phone, c.email, c.region, c.address, s.name AS site_name,
                       s.address AS site_address, s.digital_address, s.zone, s.contact_phone
                FROM sales.orders o
                JOIN customers.customers c ON c.id = o.customer_id
                LEFT JOIN sales.delivery_sites s ON s.id = o.site_id
                WHERE o.id IN (:orders)
                """).param("orders", orders).query((rs, i) -> distribution(rs)).list().forEach(x -> where.put(x.orderId(), x));
        // A delivery order's trucks can each go to their own site: the slip's site, where it has one.
        Map<UUID, String[]> sites = new HashMap<>();
        jdbc.sql("""
                SELECT l.id, s.name, s.address, s.digital_address, s.zone, s.contact_phone FROM sales.loading_slips l
                JOIN sales.delivery_sites s ON s.id = l.site_id WHERE l.id IN (:ids)
                """).param("ids", ids).query((rs, i) -> sites.put(rs.getObject("id", UUID.class), new String[] {rs.getString("name"),
                        rs.getString("address"), rs.getString("digital_address"), rs.getString("zone"), rs.getString("contact_phone")})).list();
        Map<UUID, Weighing> weighed = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (slip_id) slip_id, ticket_no, outcome, outcome_note, tare_kg, gross_kg, net_kg, tare_at, gross_at
                FROM weighbridge.tickets WHERE slip_id IN (:ids) AND voided_at IS NULL ORDER BY slip_id, weighed_at DESC
                """).param("ids", ids).query((rs, i) -> {
                    weighed.put(rs.getObject("slip_id", UUID.class), new Weighing(rs.getString("ticket_no"), rs.getString("outcome"),
                            rs.getString("outcome_note"), rs.getBigDecimal("tare_kg"), rs.getBigDecimal("gross_kg"), rs.getBigDecimal("net_kg"),
                            rs.getObject("tare_at", OffsetDateTime.class), rs.getObject("gross_at", OffsetDateTime.class)));
                    return null;
                }).list();
        // A company truck booked to deliver the order: its booking, for the trip and the driver's phone.
        Map<String, Object[]> trips = new HashMap<>();
        jdbc.sql("""
                SELECT a.order_id, upper(v.reg_no) AS reg, a.id, a.appt_no FROM fleet.appointments a JOIN fleet.vehicles v ON v.id = a.vehicle_id
                WHERE a.order_id IN (:orders) AND a.status NOT IN ('CANCELLED','REPLACED')
                """).param("orders", orders).query((rs, i) -> trips.put(rs.getObject("order_id", UUID.class) + "|" + rs.getString("reg"),
                        new Object[] {rs.getObject("id", UUID.class), rs.getString("appt_no")})).list();
        java.util.Set<UUID> printed = new java.util.HashSet<>(jdbc.sql("""
                SELECT DISTINCT subject_id FROM documents.documents WHERE doc_type = :t AND subject_id IN (:ids)
                """).param("t", SLIP_DOCUMENT).param("ids", ids).query(UUID.class).list());
        Map<UUID, Object[]> photos = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (slip_id) slip_id, taken_at, taken_name FROM inventory.loading_photos
                WHERE slip_id IN (:ids) ORDER BY slip_id, taken_at DESC, id DESC
                """).param("ids", ids).query((rs, i) -> photos.put(rs.getObject("slip_id", UUID.class),
                        new Object[] {rs.getObject("taken_at", OffsetDateTime.class), rs.getString("taken_name")})).list();
        List<CementLoad> out = new ArrayList<>();
        for (LoadingApi.Slip s : slips) {
            Object[] trip = s.vehicleReg() == null ? null : trips.get(s.orderId() + "|" + s.vehicleReg().toUpperCase(java.util.Locale.ROOT));
            Distribution to = where.get(s.orderId());
            String[] site = sites.get(s.id());
            if (to != null && site != null) to = to.toSite(site[0], site[1], site[2], site[3], site[4]);
            Object[] photo = photos.get(s.id());
            out.add(new CementLoad(s, to, weighed.get(s.id()), trip == null ? null : (UUID) trip[0],
                    trip == null ? null : (String) trip[1], printed.contains(s.id()), photo == null ? null : (OffsetDateTime) photo[0],
                    photo == null ? null : (String) photo[1]));
        }
        out.sort(Comparator.comparingInt((CementLoad c) -> CEMENT_ORDER.getOrDefault(c.slip().status(), 9))
                .thenComparing(c -> c.slip().loadingPoint() == null ? Integer.MAX_VALUE : c.slip().loadingPoint())
                .thenComparing(c -> c.slip().slipNo()));
        return out;
    }

    /** What needs the warehouse first: trucks on the bay, loaded ones, held ones, those still to come, then the ones gone. */
    private static final Map<String, Integer> CEMENT_ORDER = Map.of("WEIGHED_IN", 0, "LOADED", 1, "HELD", 2, "ISSUED", 3, "DISPATCHED", 4,
            "CANCELLED", 5);

    /** Each product the day's trucks take: what is still to load, what is loaded or gone, and what the finished goods store holds. */
    private List<ProductLoad> products(List<CementLoad> loads) {
        Map<String, BigDecimal[]> by = new LinkedHashMap<>();
        Map<String, String[]> names = new HashMap<>();
        for (CementLoad c : loads) {
            LoadingApi.Slip s = c.slip();
            if ("CANCELLED".equals(s.status())) {
                continue;
            }
            BigDecimal[] t = by.computeIfAbsent(s.sku(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            names.putIfAbsent(s.sku(), new String[] {s.product(), s.uom()});
            boolean done = "LOADED".equals(s.status()) || "DISPATCHED".equals(s.status());
            BigDecimal qty = done && s.bagsLoaded() != null ? s.bagsLoaded() : s.quantity();
            BigDecimal tonnes = s.tonnes() == null ? BigDecimal.ZERO : s.tonnes();
            if (done) {
                t[2] = t[2].add(qty);
                t[3] = t[3].add(tonnes);
            } else {
                t[0] = t[0].add(qty);
                t[1] = t[1].add(tonnes);
            }
        }
        if (by.isEmpty()) {
            return List.of();
        }
        Map<String, BigDecimal> store = new HashMap<>();
        jdbc.sql("""
                SELECT i.sku, coalesce(b.quantity, 0) AS quantity FROM inventory.items i
                LEFT JOIN inventory.balances b ON b.item_id = i.id AND b.location = 'FINISHED_GOODS'
                WHERE i.kind = 'FINISHED_GOOD' AND i.sku IN (:skus)
                """).param("skus", new ArrayList<>(by.keySet())).query((rs, i) -> store.put(rs.getString("sku"), rs.getBigDecimal("quantity"))).list();
        List<ProductLoad> out = new ArrayList<>();
        by.forEach((sku, t) -> {
            BigDecimal inStore = store.get(sku);
            out.add(new ProductLoad(sku, names.get(sku)[0], names.get(sku)[1], t[0], t[1].setScale(3, RoundingMode.HALF_UP), t[2],
                    t[3].setScale(3, RoundingMode.HALF_UP), inStore, inStore != null && inStore.compareTo(t[0]) < 0));
        });
        return out;
    }

    private static Distribution distribution(ResultSet rs) throws SQLException {
        return new Distribution(rs.getObject("id", UUID.class), rs.getString("order_no"), rs.getString("status"), rs.getString("collection"),
                rs.getString("channel"), rs.getObject("requested_date", LocalDate.class), rs.getObject("scheduled_date", LocalDate.class),
                rs.getObject("pickup_deadline", OffsetDateTime.class), rs.getBigDecimal("tonnes"), rs.getInt("trucks"), rs.getString("notes"),
                rs.getString("code"), rs.getString("name"), rs.getString("segment"), rs.getString("phone"), rs.getString("email"),
                rs.getString("region"), rs.getString("address"), rs.getString("site_name"), rs.getString("site_address"),
                rs.getString("digital_address"), rs.getString("zone"), rs.getString("contact_phone"));
    }

    /* ================================================================ raw material */

    /**
     * Trucks loaded for the raw materials store: company trucks on pickups that went for a load that day, are loaded and on
     * the way, or came back that day; and suppliers' own trucks that came in at the gate that day.
     */
    private List<RawLoad> raw(LocalDate day) {
        OffsetDateTime from = day.atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime to = day.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        List<RawLoad> out = new ArrayList<>(jdbc.sql("""
                SELECT t.status AS trip_status, t.trip_no, t.departed_at, t.loaded_at, t.waybill_no, t.waybill_tonnes, t.returned_at, t.ticket_no,
                       t.note, a.id AS appointment_id, a.appt_no, a.trips_planned, a.bulk_id, a.bulk_no, a.supplier_name, a.pickup_location,
                       coalesce(i.name, a.item_code) AS material, v.reg_no, d.name AS driver_name, d.phone AS driver_phone, p.name AS place_name,
                       ds.id AS discharge_id, ds.discharge_no, ds.vessel_name, ds.bill_of_lading,
                       w.net_kg, w.received_kg, w.weighed_at, w.gross_kg, w.tare_kg
                FROM fleet.appointment_trips t
                JOIN fleet.appointments a ON a.id = t.appointment_id AND a.purpose = 'RAW_MATERIAL_PICKUP'
                JOIN fleet.vehicles v ON v.id = a.vehicle_id
                JOIN fleet.drivers d ON d.id = a.driver_id
                LEFT JOIN inventory.items i ON i.code = a.item_code
                LEFT JOIN fleet.places p ON p.id = a.place_id
                LEFT JOIN supply.discharges ds ON ds.id = a.discharge_id
                LEFT JOIN LATERAL (
                  SELECT x.net_kg, x.received_kg, x.weighed_at, x.gross_kg, x.tare_kg FROM weighbridge.tickets x
                  WHERE x.appointment_id = a.id AND x.ticket_no = t.ticket_no AND x.voided_at IS NULL LIMIT 1) w ON true
                WHERE (t.status = 'OUT' AND t.departed_at >= :from AND t.departed_at < :to)
                   OR (t.status = 'LOADED' AND t.departed_at < :to)
                   OR (t.status = 'IN' AND t.returned_at >= :from AND t.returned_at < :to)
                """).param("from", from).param("to", to).query(this::pickup).list());
        out.addAll(jdbc.sql("""
                SELECT g.id, g.pass_no, g.vehicle_reg, g.party, g.driver_name, g.note, g.entered_at, g.exited_at,
                       w.ticket_no, w.supplier_name, w.material, w.waybill_no, w.waybill_kg, w.gross_kg, w.tare_kg, w.net_kg, w.received_kg,
                       w.weighed_at, w.driver_phone
                FROM weighbridge.gate_passes g
                LEFT JOIN LATERAL (
                  SELECT x.ticket_no, x.supplier_name, coalesce(i.name, x.material) AS material, x.waybill_no, x.waybill_kg, x.gross_kg, x.tare_kg,
                         x.net_kg, x.received_kg, x.weighed_at, x.driver_phone
                  FROM weighbridge.tickets x LEFT JOIN inventory.items i ON i.id = x.item_id
                  WHERE x.operation = 'RECEIPT' AND x.voided_at IS NULL
                    AND (x.gate_pass_id = g.id OR (x.gate_pass_id IS NULL AND x.vehicle_key = g.vehicle_key AND x.weighed_at >= g.entered_at
                         AND (g.exited_at IS NULL OR x.weighed_at <= g.exited_at)))
                  ORDER BY x.weighed_at DESC LIMIT 1) w ON true
                WHERE g.purpose = 'SUPPLIER_DELIVERY' AND g.entered_at >= :from AND g.entered_at < :to
                """).param("from", from).param("to", to).query(this::supplierTruck).list());
        out.sort(Comparator.comparingInt((RawLoad r) -> RAW_ORDER.getOrDefault(r.status(), 9))
                .thenComparing(r -> r.loadedAt() != null ? r.loadedAt() : r.arrivedAt() != null ? r.arrivedAt() : r.departedAt(),
                        Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    /** At the plant first (being weighed and offloaded), then loaded and on the way, going for a load, and received. */
    private static final Map<String, Integer> RAW_ORDER = Map.of("AT_THE_PLANT", 0, "ON_THE_WAY", 1, "GOING_TO_LOAD", 2, "RECEIVED", 3,
            "ABANDONED", 4);

    private RawLoad pickup(ResultSet rs, int row) throws SQLException {
        String trip = rs.getString("trip_status");
        String status = switch (trip) {
            case "OUT" -> "GOING_TO_LOAD";
            case "LOADED" -> "ON_THE_WAY";
            default -> "RECEIVED";
        };
        BigDecimal net = tonnes(rs.getBigDecimal("received_kg") != null ? rs.getBigDecimal("received_kg") : rs.getBigDecimal("net_kg"));
        return new RawLoad("COMPANY_TRUCK", status, rs.getObject("appointment_id", UUID.class), rs.getString("appt_no"), rs.getInt("trip_no"),
                rs.getInt("trips_planned"), rs.getObject("bulk_id", UUID.class), rs.getString("bulk_no"), null, rs.getString("reg_no"),
                rs.getString("driver_name"), rs.getString("driver_phone"), rs.getString("supplier_name"), rs.getString("material"),
                rs.getObject("discharge_id", UUID.class), rs.getString("discharge_no"), rs.getString("vessel_name"), rs.getString("bill_of_lading"),
                rs.getString("place_name") != null ? rs.getString("place_name") : rs.getString("pickup_location"),
                rs.getObject("departed_at", OffsetDateTime.class), rs.getObject("loaded_at", OffsetDateTime.class), rs.getString("waybill_no"),
                rs.getBigDecimal("waybill_tonnes"), rs.getObject("returned_at", OffsetDateTime.class), rs.getString("ticket_no"),
                tonnes(rs.getBigDecimal("gross_kg")), tonnes(rs.getBigDecimal("tare_kg")), net, rs.getObject("weighed_at", OffsetDateTime.class),
                null, rs.getString("note"));
    }

    private RawLoad supplierTruck(ResultSet rs, int row) throws SQLException {
        BigDecimal net = tonnes(rs.getBigDecimal("received_kg") != null ? rs.getBigDecimal("received_kg") : rs.getBigDecimal("net_kg"));
        // At the plant from the gate until it leaves empty: then it is received.
        String status = rs.getObject("exited_at") != null ? "RECEIVED" : "AT_THE_PLANT";
        String supplier = rs.getString("supplier_name") != null ? rs.getString("supplier_name") : rs.getString("party");
        return new RawLoad("SUPPLIER_TRUCK", status, null, null, 1, 1, null, null, rs.getString("pass_no"), rs.getString("vehicle_reg"),
                rs.getString("driver_name"), rs.getString("driver_phone"), supplier, rs.getString("material"), null, null, null, null, null, null, null,
                rs.getString("waybill_no"), tonnes(rs.getBigDecimal("waybill_kg")), rs.getObject("entered_at", OffsetDateTime.class),
                rs.getString("ticket_no"), tonnes(rs.getBigDecimal("gross_kg")), tonnes(rs.getBigDecimal("tare_kg")), net,
                rs.getObject("weighed_at", OffsetDateTime.class), rs.getObject("exited_at", OffsetDateTime.class), rs.getString("note"));
    }

    private static BigDecimal tonnes(BigDecimal kg) {
        return kg == null ? null : kg.divide(THOUSAND, 3, RoundingMode.HALF_UP);
    }

    /* ================================================================ shapes */

    /** {@code cement}: null when it isn't one's store; {@code products}: each product's loading against the store, likewise. */
    public record Board(LocalDate date, boolean weighbridgeDispatch, List<CementLoad> cement, List<ProductLoad> products, List<RawLoad> raw) {
    }

    /**
     * One cement truck on its loading slip: where the cement goes ({@code distribution}), its weighbridge weighing, the company
     * truck's booking when it is one, and whether the slip has been printed (the driver's copy, checked by its QR code).
     */
    public record CementLoad(LoadingApi.Slip slip, Distribution distribution, Weighing weighing, UUID appointmentId, String apptNo,
                             boolean slipPrinted, OffsetDateTime photoAt, String photoBy) {
    }

    /** The order the truck loads for and where it goes: the distributor and its contacts, pickup or delivery, the site. */
    public record Distribution(UUID orderId, String orderNo, String orderStatus, String collection, String channel, LocalDate requestedDate,
                               LocalDate scheduledDate, OffsetDateTime pickupDeadline, BigDecimal orderTonnes, int orderTrucks, String orderNotes,
                               String customerCode, String customerName, String segment, String phone, String email, String region,
                               String address, String siteName, String siteAddress, String digitalAddress, String zone, String sitePhone) {
        /** The same order, going to one truck's own site. */
        Distribution toSite(String name, String siteAddress, String digital, String zone, String phone) {
            return new Distribution(orderId, orderNo, orderStatus, collection, channel, requestedDate, scheduledDate, pickupDeadline, orderTonnes,
                    orderTrucks, orderNotes, customerCode, customerName, segment, this.phone, email, region, address, name, siteAddress, digital, zone, phone);
        }
    }

    public record Weighing(String ticketNo, String outcome, String outcomeNote, BigDecimal tareKg, BigDecimal grossKg, BigDecimal netKg,
                           OffsetDateTime tareAt, OffsetDateTime grossAt) {
    }

    /** A product the day's trucks take, in its unit and tonnes: {@code short} when the store holds less than is still to load. */
    public record ProductLoad(String sku, String product, String uom, BigDecimal toLoad, BigDecimal toLoadTonnes, BigDecimal loaded,
                              BigDecimal loadedTonnes, BigDecimal inStore, boolean isShort) {
    }

    /**
     * A truck loaded for the raw materials store. Its loading slip is the supplier's waybill: taken by the company truck's driver
     * at the source, or from the supplier's driver at the weighbridge. {@code status}: GOING_TO_LOAD, ON_THE_WAY, AT_THE_PLANT
     * (in at the gate, being weighed and offloaded) or RECEIVED. Tonnes from the weighbridge: received is the net, or the
     * figure the receipt settled on.
     */
    public record RawLoad(String kind, String status, UUID appointmentId, String apptNo, int tripNo, int tripsPlanned, UUID bulkId, String bulkNo,
                          String passNo, String vehicleReg, String driverName, String driverPhone, String supplierName, String material,
                          UUID dischargeId, String dischargeNo, String vesselName, String billOfLading, String loadingPlace, OffsetDateTime departedAt,
                          OffsetDateTime loadedAt, String waybillNo, BigDecimal waybillTonnes, OffsetDateTime arrivedAt, String ticketNo,
                          BigDecimal grossTonnes, BigDecimal tareTonnes, BigDecimal receivedTonnes, OffsetDateTime weighedAt, OffsetDateTime leftAt,
                          String note) {
    }

    public record Slip(String filename, byte[] pdf) {
    }
}
