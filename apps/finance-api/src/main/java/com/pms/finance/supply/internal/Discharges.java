package com.pms.finance.supply.internal;

import com.pms.finance.fleet.DischargeTrips;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bulk discharges. A discharge is opened with its material, supplier, where it comes from, its reference (bill of lading,
 * delivery order or purchase order) and the tonnes expected. Loads join it as they are weighed in: automatically for a
 * company truck booked for it, a correction of one of its loads, or the only open discharge for the supplier and material;
 * by hand otherwise. Finishing compares the net weight that arrived with the tonnes expected. Within the tolerance the
 * discharge is finished; beyond it, the difference is explained and the operations supervisor signs it off (never whoever
 * finished it), or sends it back.
 */
@Service
@Transactional
public class Discharges {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MOST_TONNES = new BigDecimal("1000000");
    private static final BigDecimal MOST_TOLERANCE = new BigDecimal("20");
    static final String AUTO_ID = "system";

    private static final String SELECT = """
            SELECT d.id, d.discharge_no, d.item_id, i.code AS item_code, i.name AS item_name, d.supplier_id, d.supplier_name, d.source,
                   d.reference, d.expected_tonnes, d.tolerance_pct, d.starts_on, d.due_by, d.status, d.note, d.created_name, d.created_at,
                   d.finished_by, d.finished_name, d.finished_at, d.finish_note, d.received_tonnes AS final_tonnes, d.loads AS final_loads,
                   d.variance_tonnes, d.variance_pct, d.within_tolerance, d.signed_name, d.signed_at, d.sign_note, d.cancelled_name,
                   d.cancelled_at, d.cancel_reason, d.version, d.vessel_name, d.voyage_no, d.bill_of_lading, d.port_berth, d.vessel_arrived_on,
                   d.hold_reason, d.held_name, d.held_at,
                   coalesce(l.tonnes, 0) AS received_tonnes, coalesce(l.loads, 0) AS loads, l.last_at, coalesce(l.today_tonnes, 0) AS today_tonnes,
                   coalesce(l.today_loads, 0) AS today_loads, coalesce(l.trucks, 0) AS trucks,
                   (SELECT count(*) FROM fleet.appointments a WHERE a.discharge_id = d.id
                      AND a.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS')) AS bookings
            FROM supply.discharges d
            JOIN inventory.items i ON i.id = d.item_id
            LEFT JOIN LATERAL (
              SELECT round(sum(coalesce(t.received_kg, t.net_kg)) / 1000, 3) AS tonnes, count(*) AS loads, max(t.weighed_at) AS last_at,
                     round(coalesce(sum(coalesce(t.received_kg, t.net_kg)) FILTER (WHERE t.weighed_at >= :today), 0) / 1000, 3) AS today_tonnes,
                     count(*) FILTER (WHERE t.weighed_at >= :today) AS today_loads,
                     count(DISTINCT t.vehicle_key) AS trucks
              FROM supply.loads x JOIN weighbridge.tickets t ON t.id = x.ticket_id
              WHERE x.discharge_id = d.id AND t.voided_at IS NULL AND t.net_kg IS NOT NULL) l ON true
            """;

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final FinanceProperties.Security security;
    private final ObjectProvider<DischargeTrips> trips;
    private final RowMapper<DischargeView> rows = this::map;

    Discharges(JdbcClient jdbc, InventoryApi inventory, NumberSeries numbers, AuditService audit, OperationsAccess access, SettingsService settings,
               FinanceClock clock, FinanceProperties properties, ObjectProvider<DischargeTrips> trips) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.settings = settings;
        this.clock = clock;
        this.security = properties.security();
        this.trips = trips;
    }

    /* ================================================================ reading */

    /** Discharges: in progress, on hold and waiting for a sign-off first (status OPEN, ON_HOLD, AWAITING_SIGN_OFF, FINISHED, CANCELLED or ALL). */
    @Transactional(readOnly = true)
    public List<DischargeView> list(String status) {
        String s = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.strip().toUpperCase(Locale.ROOT);
        return jdbc.sql(SELECT + """
                 WHERE CAST(:s AS text) IS NULL OR d.status = :s
                 ORDER BY CASE d.status WHEN 'OPEN' THEN 0 WHEN 'ON_HOLD' THEN 1 WHEN 'AWAITING_SIGN_OFF' THEN 2 ELSE 3 END, d.starts_on DESC, d.discharge_no DESC
                 LIMIT 300""").param("s", s).param("today", startOfToday()).query(rows).list();
    }

    @Transactional(readOnly = true)
    public DischargeView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("id", id).param("today", startOfToday()).query(rows).optional()
                .orElseThrow(() -> NotFoundException.of("Discharge", id));
    }

    /** The discharge with its loads, its tonnes day by day, and the company trucks booked for it. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        DischargeView d = get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("discharge", d);
        out.put("loads", jdbc.sql(LOADS + " WHERE x.discharge_id = :d ORDER BY t.weighed_at DESC").param("d", id).query(this::load).list());
        out.put("days", jdbc.sql("""
                SELECT CAST(t.weighed_at AT TIME ZONE :tz AS date) AS day, count(*) AS loads,
                       round(sum(coalesce(t.received_kg, t.net_kg)) / 1000, 3) AS tonnes
                FROM supply.loads x JOIN weighbridge.tickets t ON t.id = x.ticket_id
                WHERE x.discharge_id = :d AND t.voided_at IS NULL AND t.net_kg IS NOT NULL GROUP BY 1 ORDER BY 1
                """).param("tz", clock.zone().getId()).param("d", id).query(Day.class).list());
        out.put("bookings", jdbc.sql("""
                SELECT a.id, a.appt_no, a.status, v.reg_no AS vehicle_reg, dr.name AS driver_name, a.trips_planned, a.trips_done,
                       a.expected_tonnes, a.depart_at, a.return_by
                FROM fleet.appointments a JOIN fleet.vehicles v ON v.id = a.vehicle_id JOIN fleet.drivers dr ON dr.id = a.driver_id
                WHERE a.discharge_id = :d ORDER BY a.depart_at DESC
                """).param("d", id).query(Booking.class).list());
        return out;
    }

    /**
     * Raw material received over the weighbridge in the last {@code days} days that is on no discharge, newest first, with
     * the open discharges for its material.
     */
    @Transactional(readOnly = true)
    public List<Unmatched> unmatched(Integer days) {
        int d = days == null ? 30 : Math.max(1, Math.min(days, 366));
        List<LoadView> loads = jdbc.sql(LOADS.replace("FROM supply.loads x JOIN weighbridge.tickets t ON t.id = x.ticket_id",
                        "FROM weighbridge.tickets t LEFT JOIN supply.loads x ON x.ticket_id = t.id") + """
                 WHERE x.ticket_id IS NULL AND t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL AND t.item_id IS NOT NULL
                   AND t.weighed_at >= :from
                 ORDER BY t.weighed_at DESC LIMIT 500""")
                .param("from", clock.now().minusDays(d)).query(this::load).list();
        Map<UUID, List<Choice>> open = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT d.id, d.discharge_no, d.item_id, d.supplier_id, d.supplier_name, d.source, d.reference, d.starts_on
                FROM supply.discharges d WHERE d.status IN ('OPEN','ON_HOLD') ORDER BY d.starts_on DESC
                """).query((rs, n) -> new Object[] {rs.getObject("item_id", UUID.class), new Choice(rs.getObject("id", UUID.class),
                rs.getString("discharge_no"), rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"), rs.getString("source"),
                rs.getString("reference"), rs.getObject("starts_on", LocalDate.class))}).list()
                .forEach(r -> open.computeIfAbsent((UUID) r[0], k -> new java.util.ArrayList<>()).add((Choice) r[1]));
        return loads.stream().map(l -> new Unmatched(l, open.getOrDefault(l.itemId(), List.of()))).toList();
    }

    /** What a discharge can be for: the active raw materials and raw-material suppliers. */
    @Transactional(readOnly = true)
    public Map<String, Object> options() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("materials", inventory.rawMaterials().stream().map(i -> Map.of("code", i.code(), "name", i.name())).toList());
        out.put("suppliers", jdbc.sql("SELECT id, code, name, category FROM payables.suppliers WHERE status = 'ACTIVE' AND category = 'RAW_MATERIAL' ORDER BY name")
                .query().listOfRows());
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("open", jdbc.sql("SELECT count(*) FROM supply.discharges WHERE status = 'OPEN'").query(Long.class).single());
        out.put("onHold", jdbc.sql("SELECT count(*) FROM supply.discharges WHERE status = 'ON_HOLD'").query(Long.class).single());
        out.put("awaitingSignOff", jdbc.sql("SELECT count(*) FROM supply.discharges WHERE status = 'AWAITING_SIGN_OFF'").query(Long.class).single());
        out.put("unmatched", jdbc.sql("""
                SELECT count(*) FROM weighbridge.tickets t WHERE t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL
                  AND t.item_id IS NOT NULL AND t.weighed_at >= :from AND NOT EXISTS (SELECT 1 FROM supply.loads x WHERE x.ticket_id = t.id)
                """).param("from", clock.now().minusDays(30)).query(Long.class).single());
        Map<String, Object> today = jdbc.sql("""
                SELECT count(*) AS loads, round(coalesce(sum(coalesce(t.received_kg, t.net_kg)), 0) / 1000, 3) AS tonnes
                FROM supply.loads x JOIN weighbridge.tickets t ON t.id = x.ticket_id
                WHERE t.voided_at IS NULL AND t.weighed_at >= :today
                """).param("today", startOfToday()).query().singleRow();
        out.put("loadsToday", today.get("loads"));
        out.put("tonnesToday", today.get("tonnes"));
        return out;
    }

    /* ================================================================ opening and changing */

    public DischargeView open(DischargeInput in) {
        DischargeInput d = in == null ? new DischargeInput(null, null, null, null, null, null, null, null, null, null) : in;
        InventoryApi.Item item = material(d.itemCode());
        Map<String, Object> supplier = supplier(d.supplierId());
        Vessel vessel = vessel(d);
        String said = d.source() == null || d.source().isBlank() ? vessel.source() : d.source();
        String source = OperationsAccess.requiredText(said, 200, "Say where the material comes from (the vessel at the port, the quarry, ...).");
        if (source.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say where the material comes from.");
        }
        String reference = OperationsAccess.text(d.reference() == null || d.reference().isBlank() ? vessel.billOfLading() : d.reference(), 80,
                "The reference");
        BigDecimal expected = OperationsAccess.positive(d.expectedTonnes(), MOST_TONNES, "Enter the tonnes expected (on the bill of lading or the order).");
        BigDecimal tolerance = tolerance(d.tolerancePct());
        LocalDate today = clock.today();
        LocalDate starts = d.startsOn() != null ? d.startsOn() : today;
        if (starts.isBefore(today.minusDays(60)) || starts.isAfter(today.plusDays(366))) {
            throw new BusinessRuleException("BAD_DATE", "The discharge starts within the last 60 days or the coming year.");
        }
        if (d.dueBy() != null && d.dueBy().isBefore(starts)) {
            throw new BusinessRuleException("BAD_DATE", "The discharge is due on or after it starts.");
        }
        if (reference != null) {
            jdbc.sql("""
                    SELECT discharge_no FROM supply.discharges WHERE supplier_id = :s AND lower(reference) = lower(:r) AND status <> 'CANCELLED'
                    """).param("s", d.supplierId()).param("r", reference).query(String.class).optional().ifPresent(no -> {
                        throw new BusinessRuleException("DUPLICATE_REFERENCE", reference + " from " + supplier.get("name") + " is already " + no + ".");
                    });
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO supply.discharges (id, discharge_no, item_id, supplier_id, supplier_name, source, reference, expected_tonnes,
                    tolerance_pct, starts_on, due_by, note, created_by, created_name, vessel_name, voyage_no, bill_of_lading, port_berth,
                    vessel_arrived_on)
                VALUES (:id, :no, :item, :supplier, :supplierName, :source, :ref, :expected, :tol, :starts, :due, :note, :by, :byName, :vessel,
                    :voyage, :bl, :port, :arrived)
                """).param("id", id).param("no", numbers.next("DSC", today.getYear())).param("item", item.id()).param("supplier", d.supplierId())
                .param("supplierName", supplier.get("name")).param("source", source).param("ref", reference).param("expected", expected)
                .param("tol", tolerance).param("starts", starts).param("due", d.dueBy()).param("note", OperationsAccess.text(d.note(), 1000, "The note"))
                .param("by", u.id()).param("byName", u.label()).param("vessel", vessel.name()).param("voyage", vessel.voyageNo())
                .param("bl", vessel.billOfLading()).param("port", vessel.portBerth()).param("arrived", vessel.arrivedOn()).update();
        DischargeView created = get(id);
        audit.record("supply.discharge_opened", "discharge", id, null, Map.of("no", created.dischargeNo(), "material", item.name(),
                "supplier", supplier.get("name"), "expected", expected));
        // Loads already weighed in for it (the discharge was opened after the first trucks came) join now.
        matchWaiting(created);
        return get(id);
    }

    /**
     * The expected tonnes, tolerance, source, reference, vessel and dates can change while it is in progress or on hold; the
     * material and supplier while it has no loads.
     */
    public DischargeView change(UUID id, DischargeInput in) {
        DischargeView before = lock(id);
        takingLoads(before);
        DischargeInput d = in == null ? new DischargeInput(null, null, null, null, null, null, null, null, null, null) : in;
        InventoryApi.Item item = d.itemCode() == null ? inventory.item(before.itemId()).orElseThrow() : material(d.itemCode());
        UUID supplierId = d.supplierId() == null ? before.supplierId() : d.supplierId();
        Map<String, Object> supplier = supplier(supplierId);
        if (before.loads() > 0 && (!item.id().equals(before.itemId()) || !supplierId.equals(before.supplierId()))) {
            throw new BusinessRuleException("HAS_LOADS", before.dischargeNo() + " has " + before.loads() + " loads: the material and supplier stay.");
        }
        String source = d.source() == null ? before.source() : OperationsAccess.requiredText(d.source(), 200, "Say where the material comes from.");
        String reference = d.reference() == null ? before.reference() : OperationsAccess.text(d.reference(), 80, "The reference");
        BigDecimal expected = d.expectedTonnes() == null ? before.expectedTonnes()
                : OperationsAccess.positive(d.expectedTonnes(), MOST_TONNES, "Enter the tonnes expected.");
        BigDecimal tolerance = d.tolerancePct() == null ? before.tolerancePct() : tolerance(d.tolerancePct());
        LocalDate starts = d.startsOn() == null ? before.startsOn() : d.startsOn();
        LocalDate due = d.dueBy() == null ? before.dueBy() : d.dueBy();
        if (due != null && due.isBefore(starts)) {
            throw new BusinessRuleException("BAD_DATE", "The discharge is due on or after it starts.");
        }
        Vessel vessel = vessel(new DischargeInput(null, null, null, null, null, null, null, null, null, null,
                d.vesselName() == null ? before.vesselName() : d.vesselName(), d.voyageNo() == null ? before.voyageNo() : d.voyageNo(),
                d.billOfLading() == null ? before.billOfLading() : d.billOfLading(), d.portBerth() == null ? before.portBerth() : d.portBerth(),
                d.vesselArrivedOn() == null ? before.vesselArrivedOn() : d.vesselArrivedOn()));
        int n = jdbc.sql("""
                UPDATE supply.discharges SET item_id = :item, supplier_id = :supplier, supplier_name = :supplierName, source = :source,
                    reference = :ref, expected_tonnes = :expected, tolerance_pct = :tol, starts_on = :starts, due_by = :due,
                    note = coalesce(:note, note), vessel_name = :vessel, voyage_no = :voyage, bill_of_lading = :bl, port_berth = :port,
                    vessel_arrived_on = :arrived, version = version + 1, updated_at = now()
                WHERE id = :id AND version = :v
                """).param("vessel", vessel.name()).param("voyage", vessel.voyageNo()).param("bl", vessel.billOfLading())
                .param("port", vessel.portBerth()).param("arrived", vessel.arrivedOn())
                .param("item", item.id()).param("supplier", supplierId).param("supplierName", supplier.get("name")).param("source", source)
                .param("ref", reference).param("expected", expected).param("tol", tolerance).param("starts", starts).param("due", due)
                .param("note", OperationsAccess.text(d.note(), 1000, "The note")).param("id", id)
                .param("v", d.version() == null ? before.version() : d.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this discharge at the same time. Open it again.");
        }
        DischargeView after = get(id);
        audit.record("supply.discharge_changed", "discharge", id, before, after);
        return after;
    }

    /* ================================================================ loads */

    /** Loads matched by hand: receipts of the discharge's material that are on no other discharge. */
    public DischargeView assign(UUID id, List<UUID> ticketIds) {
        DischargeView d = lock(id);
        openForLoads(d);
        if (ticketIds == null || ticketIds.isEmpty()) {
            throw new BusinessRuleException("NO_LOADS", "Choose the loads to add.");
        }
        CurrentUser u = access.user();
        for (UUID ticket : ticketIds) {
            Map<String, Object> t = jdbc.sql("""
                    SELECT t.ticket_no, t.operation, t.outcome, t.item_id, t.voided_at IS NOT NULL AS voided, x.discharge_id, o.discharge_no AS on_no
                    FROM weighbridge.tickets t LEFT JOIN supply.loads x ON x.ticket_id = t.id LEFT JOIN supply.discharges o ON o.id = x.discharge_id
                    WHERE t.id = :t
                    """).param("t", ticket).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_TICKET", "That weighbridge ticket doesn't exist."));
            String no = (String) t.get("ticket_no");
            if (!"RECEIPT".equals(t.get("operation")) || !"RECEIVED".equals(t.get("outcome")) || Boolean.TRUE.equals(t.get("voided"))) {
                throw new BusinessRuleException("NOT_RECEIVED", "Ticket " + no + " is not raw material received into the store.");
            }
            if (!d.itemId().equals(t.get("item_id"))) {
                throw new BusinessRuleException("WRONG_MATERIAL", "Ticket " + no + " is another material, not " + d.itemName() + ".");
            }
            if (t.get("discharge_id") != null) {
                throw new BusinessRuleException("ALREADY_ON", "Ticket " + no + " is already on " + t.get("on_no") + ".");
            }
            jdbc.sql("""
                    INSERT INTO supply.loads (ticket_id, discharge_id, ticket_no, how, assigned_by, assigned_name) VALUES (:t, :d, :no, 'MANUAL', :by, :byName)
                    """).param("t", ticket).param("d", id).param("no", no).param("by", u.id()).param("byName", u.label()).update();
        }
        audit.record("supply.loads_added", "discharge", id, null, Map.of("tickets", ticketIds.size()));
        return get(id);
    }

    /** A load taken off the discharge (it was for another one, or not part of it), with the reason. */
    public DischargeView remove(UUID id, UUID ticketId, String reason) {
        DischargeView d = lock(id);
        openForLoads(d);
        String why = OperationsAccess.requiredText(reason, 300, "Say why the load comes off the discharge.");
        String no = jdbc.sql("SELECT ticket_no FROM supply.loads WHERE ticket_id = :t AND discharge_id = :d").param("t", ticketId).param("d", id)
                .query(String.class).optional().orElseThrow(() -> new BusinessRuleException("NOT_ON", "That load isn't on " + d.dischargeNo() + "."));
        jdbc.sql("DELETE FROM supply.loads WHERE ticket_id = :t").param("t", ticketId).update();
        audit.record("supply.load_removed", "discharge", id, Map.of("ticket", no), Map.of("reason", why));
        return get(id);
    }

    /**
     * A receipt went into the store: it joins the discharge it belongs to, if that is clear. A company truck booked for an
     * open discharge brings its loads to it; a corrected ticket goes where the ticket it corrects went; otherwise the only
     * open discharge for the supplier and material takes it. Anything less clear waits to be matched by hand.
     */
    public Optional<String> match(UUID ticketId) {
        Map<String, Object> t = jdbc.sql("""
                SELECT t.id, t.ticket_no, t.operation, t.outcome, t.item_id, t.supplier_id, t.appointment_id, t.corrects_ticket_no,
                       CAST(t.weighed_at AT TIME ZONE :tz AS date) AS weighed_on, t.voided_at IS NOT NULL AS voided,
                       EXISTS (SELECT 1 FROM supply.loads x WHERE x.ticket_id = t.id) AS matched
                FROM weighbridge.tickets t WHERE t.id = :id
                """).param("tz", clock.zone().getId()).param("id", ticketId).query().listOfRows().stream().findFirst().orElse(null);
        if (t == null || !"RECEIPT".equals(t.get("operation")) || Boolean.TRUE.equals(t.get("voided")) || Boolean.TRUE.equals(t.get("matched"))
                || t.get("item_id") == null) {
            return Optional.empty();
        }
        UUID item = (UUID) t.get("item_id");
        LocalDate on = t.get("weighed_on") instanceof java.sql.Date sd ? sd.toLocalDate() : (LocalDate) t.get("weighed_on");
        UUID discharge = null;
        String how = null;
        if (t.get("appointment_id") != null) {
            discharge = jdbc.sql("""
                    SELECT d.id FROM fleet.appointments a JOIN supply.discharges d ON d.id = a.discharge_id
                    WHERE a.id = :a AND d.status IN ('OPEN','ON_HOLD') AND d.item_id = :i
                    """).param("a", t.get("appointment_id")).param("i", item).query(UUID.class).optional().orElse(null);
            how = "BOOKING";
        }
        if (discharge == null && t.get("corrects_ticket_no") != null) {
            discharge = jdbc.sql("""
                    SELECT d.id FROM supply.loads x JOIN weighbridge.tickets o ON o.id = x.ticket_id JOIN supply.discharges d ON d.id = x.discharge_id
                    WHERE o.ticket_no = :no AND d.status IN ('OPEN','ON_HOLD') AND d.item_id = :i
                    """).param("no", t.get("corrects_ticket_no")).param("i", item).query(UUID.class).optional().orElse(null);
            how = "CORRECTION";
        }
        if (discharge == null && t.get("supplier_id") != null) {
            List<UUID> candidates = jdbc.sql("""
                    SELECT id FROM supply.discharges WHERE status IN ('OPEN','ON_HOLD') AND item_id = :i AND supplier_id = :s AND starts_on <= :on
                    """).param("i", item).param("s", t.get("supplier_id")).param("on", on).query(UUID.class).list();
            if (candidates.size() == 1) {
                discharge = candidates.getFirst();
                how = "SUPPLIER";
            }
        }
        if (discharge == null) {
            return Optional.empty();
        }
        jdbc.sql("""
                INSERT INTO supply.loads (ticket_id, discharge_id, ticket_no, how, assigned_by, assigned_name)
                VALUES (:t, :d, :no, :how, :by, 'Matched on receipt') ON CONFLICT DO NOTHING
                """).param("t", ticketId).param("d", discharge).param("no", t.get("ticket_no")).param("how", how).param("by", AUTO_ID).update();
        return Optional.of(how);
    }

    /** Receipts weighed since the discharge starts, on no discharge yet, of its material and supplier: they join it when it is the only fit. */
    private void matchWaiting(DischargeView d) {
        jdbc.sql("""
                SELECT t.id FROM weighbridge.tickets t
                WHERE t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL AND t.item_id = :i AND t.supplier_id = :s
                  AND t.weighed_at >= :from AND NOT EXISTS (SELECT 1 FROM supply.loads x WHERE x.ticket_id = t.id)
                ORDER BY t.weighed_at
                """).param("i", d.itemId()).param("s", d.supplierId()).param("from", d.startsOn().atStartOfDay(clock.zone()).toOffsetDateTime())
                .query(UUID.class).list().forEach(this::match);
    }

    /* ================================================================ finishing */

    /**
     * The discharge is done (completed): what arrived is compared with what was expected. Within the tolerance it is finished;
     * beyond it, the note explains the difference and the operations supervisor signs it off. Trucks out on a load weigh in
     * first, so no load is left out; then the trucks booked for it are done too: a truck between loads finishes its booking,
     * a booking not started is cancelled.
     */
    public DischargeView finish(UUID id, String note) {
        DischargeView d = lock(id);
        takingLoads(d);
        if (d.loads() == 0) {
            throw new BusinessRuleException("NO_LOADS", d.dischargeNo() + " has no loads yet: cancel it instead.");
        }
        waitForTheRoad(d, "complete");
        Comparison c = compare(d.receivedTonnes(), d.expectedTonnes(), d.tolerancePct());
        String n = OperationsAccess.text(note, 1000, "The note");
        if (!c.within() && (n == null || n.length() < 5)) {
            throw new BusinessRuleException("EXPLAIN_DIFFERENCE", d.dischargeNo() + " is " + c.words() + " Say what happened: the supervisor signs off the difference.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE supply.discharges SET status = :status, finished_by = :by, finished_name = :byName, finished_at = now(), finish_note = :note,
                    received_tonnes = :received, loads = :loads, variance_tonnes = :variance, variance_pct = :pct, within_tolerance = :within,
                    version = version + 1, updated_at = now()
                WHERE id = :id
                """).param("status", c.within() ? "FINISHED" : "AWAITING_SIGN_OFF").param("by", u.id()).param("byName", u.label()).param("note", n)
                .param("received", d.receivedTonnes()).param("loads", d.loads()).param("variance", c.varianceTonnes()).param("pct", c.variancePct())
                .param("within", c.within()).param("id", id).update();
        List<String> closed = closeBookings(d, false);
        audit.record("supply.discharge_finished", "discharge", id, Map.of("status", d.status()), Map.of("status", c.within() ? "FINISHED" : "AWAITING_SIGN_OFF",
                "received", d.receivedTonnes(), "expected", d.expectedTonnes(), "variance", c.varianceTonnes(), "bookings", closed));
        return get(id);
    }

    /** Discharging stops for a while (the vessel waits, the berth is busy, rain): trucks don't go out for it until it resumes. */
    public DischargeView hold(UUID id, String reason) {
        DischargeView d = lock(id);
        if (!"OPEN".equals(d.status())) {
            throw new BusinessRuleException("NOT_IN_PROGRESS", d.dischargeNo() + " is " + label(d.status()) + ".");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why discharging stops (the vessel waits, the berth is busy, ...).");
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE supply.discharges SET status = 'ON_HOLD', hold_reason = :r, held_by = :by, held_name = :byName, held_at = now(),
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("r", why).param("by", u.id()).param("byName", u.label()).param("id", id).update();
        audit.record("supply.discharge_held", "discharge", id, Map.of("status", "OPEN"), Map.of("status", "ON_HOLD", "reason", why));
        return get(id);
    }

    /** Discharging goes on: in progress again, and its trucks go out. */
    public DischargeView resume(UUID id) {
        DischargeView d = lock(id);
        if (!"ON_HOLD".equals(d.status())) {
            throw new BusinessRuleException("NOT_ON_HOLD", d.dischargeNo() + " is " + label(d.status()) + ".");
        }
        jdbc.sql("""
                UPDATE supply.discharges SET status = 'OPEN', hold_reason = NULL, held_by = NULL, held_name = NULL, held_at = NULL,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("id", id).update();
        audit.record("supply.discharge_resumed", "discharge", id, Map.of("status", "ON_HOLD", "reason", String.valueOf(d.holdReason())),
                Map.of("status", "OPEN"));
        return get(id);
    }

    /** The operations supervisor accepts the difference; never whoever finished the discharge. */
    public DischargeView signOff(UUID id, String note) {
        DischargeView d = lock(id);
        if (!"AWAITING_SIGN_OFF".equals(d.status())) {
            throw new BusinessRuleException("NOT_WAITING", d.dischargeNo() + " is " + label(d.status()) + ".");
        }
        CurrentUser u = approver(d.finishedBy());
        String n = OperationsAccess.requiredText(note, 1000, "Say why the difference is accepted.");
        jdbc.sql("""
                UPDATE supply.discharges SET status = 'FINISHED', signed_by = :by, signed_name = :byName, signed_at = now(), sign_note = :note,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("byName", u.label()).param("note", n).param("id", id).update();
        audit.record("supply.discharge_signed_off", "discharge", id, Map.of("status", "AWAITING_SIGN_OFF"),
                Map.of("status", "FINISHED", "note", n));
        return get(id);
    }

    /** Back to open: more loads are coming, or loads were matched wrongly. */
    public DischargeView reopen(UUID id, String reason) {
        DischargeView d = lock(id);
        if (!"AWAITING_SIGN_OFF".equals(d.status())) {
            throw new BusinessRuleException("NOT_WAITING", "FINISHED".equals(d.status())
                    ? d.dischargeNo() + " is finished and stays that way." : d.dischargeNo() + " is " + label(d.status()) + ".");
        }
        CurrentUser u = access.user();
        if (!u.has(Permission.SUPPLY_MANAGE) && !u.has(Permission.OPERATIONS_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only the raw material officer or the operations supervisor reopens a discharge.");
        }
        String why = OperationsAccess.requiredText(reason, 500, "Say why the discharge is reopened.");
        jdbc.sql("""
                UPDATE supply.discharges SET status = 'OPEN', finished_by = NULL, finished_name = NULL, finished_at = NULL, finish_note = NULL,
                    received_tonnes = NULL, loads = NULL, variance_tonnes = NULL, variance_pct = NULL, within_tolerance = NULL,
                    version = version + 1, updated_at = now() WHERE id = :id
                """).param("id", id).update();
        audit.record("supply.discharge_reopened", "discharge", id, Map.of("status", d.status()), Map.of("status", "OPEN", "reason", why));
        return get(id);
    }

    /** Opened by mistake or called off: only while it has no loads. The bookings for it that haven't started are cancelled with it. */
    public DischargeView cancel(UUID id, String reason) {
        DischargeView d = lock(id);
        takingLoads(d);
        if (d.loads() > 0) {
            throw new BusinessRuleException("HAS_LOADS", d.dischargeNo() + " has " + d.loads() + " loads: complete it instead.");
        }
        waitForTheRoad(d, "cancel");
        String why = OperationsAccess.requiredText(reason, 300, "Say why the discharge is cancelled.");
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE supply.discharges SET status = 'CANCELLED', cancelled_by = :by, cancelled_name = :byName, cancelled_at = now(),
                    cancel_reason = :r, version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("byName", u.label()).param("r", why).param("id", id).update();
        List<String> closed = closeBookings(d, true);
        audit.record("supply.discharge_cancelled", "discharge", id, Map.of("status", d.status()), Map.of("status", "CANCELLED", "reason", why,
                "bookings", closed));
        return get(id);
    }

    /* ================================================================ rules */

    /** What arrived against what was expected: the difference in tonnes and per cent, and whether it is within the tolerance. */
    public static Comparison compare(BigDecimal received, BigDecimal expected, BigDecimal tolerancePct) {
        BigDecimal variance = received.subtract(expected).setScale(3, RoundingMode.HALF_UP);
        BigDecimal pct = variance.multiply(HUNDRED).divide(expected, 2, RoundingMode.HALF_UP);
        boolean within = pct.abs().compareTo(tolerancePct) <= 0;
        String words = variance.signum() == 0 ? "exactly the " + tonnes(expected) + " expected."
                : tonnes(variance.abs()) + (variance.signum() < 0 ? " short of" : " more than") + " the " + tonnes(expected) + " expected ("
                + pct.abs().setScale(2, RoundingMode.HALF_UP).toPlainString() + "%), " + (within ? "within" : "beyond") + " the "
                + tolerancePct.setScale(2, RoundingMode.HALF_UP).toPlainString() + "% tolerance.";
        return new Comparison(variance, pct, within, words);
    }

    private static String tonnes(BigDecimal t) {
        return String.format(Locale.UK, "%,.3f t", t);
    }

    private CurrentUser approver(String finishedBy) {
        CurrentUser u = access.user();
        if (!u.has(Permission.OPERATIONS_APPROVE)) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the operations supervisor signs off a discharge's difference.");
        }
        if (finishedBy != null && finishedBy.equals(u.id())) {
            throw new BusinessRuleException("OWN_REQUEST", "You finished this discharge: someone else signs off its difference.");
        }
        if (security.requireStepUp() && !u.isSystem() && u.acr().compareTo(security.stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before signing off.");
        }
        return u;
    }

    private void openForLoads(DischargeView d) {
        if (!"OPEN".equals(d.status()) && !"ON_HOLD".equals(d.status())) {
            throw new BusinessRuleException("NOT_OPEN", d.dischargeNo() + " is " + label(d.status()) + ": reopen it to change its loads.");
        }
    }

    /** In progress or on hold: still taking loads. */
    private static void takingLoads(DischargeView d) {
        if (!"OPEN".equals(d.status()) && !"ON_HOLD".equals(d.status())) {
            throw new BusinessRuleException("NOT_OPEN", d.dischargeNo() + " is " + label(d.status()) + ".");
        }
    }

    /** A truck out on a load for the discharge comes back over the weighbridge before the discharge ends, so its load counts. */
    private void waitForTheRoad(DischargeView d, String what) {
        DischargeTrips t = trips.getIfAvailable();
        List<String> out = t == null ? List.of() : t.onTheRoad(d.id());
        if (!out.isEmpty()) {
            throw new BusinessRuleException("TRUCKS_ON_THE_ROAD", String.join(", ", out) + (out.size() > 1 ? " are" : " is") + " out on a load for "
                    + d.dischargeNo() + ". Wait until " + (out.size() > 1 ? "they are" : "it is") + " weighed in, then " + what + " it"
                    + ("complete".equals(what) ? " (put it on hold meanwhile, so no truck goes out again)." : "."));
        }
    }

    private List<String> closeBookings(DischargeView d, boolean cancelled) {
        DischargeTrips t = trips.getIfAvailable();
        return t == null ? List.of() : t.close(d.id(), d.dischargeNo(), cancelled);
    }

    /** The vessel's details, each optional; where the material comes from, said in a few words, when the vessel is named. */
    private static Vessel vessel(DischargeInput d) {
        String name = OperationsAccess.text(d.vesselName(), 120, "The vessel's name");
        String port = OperationsAccess.text(d.portBerth(), 120, "The port and berth");
        return new Vessel(name, OperationsAccess.text(d.voyageNo(), 40, "The voyage number"), OperationsAccess.text(d.billOfLading(), 60, "The bill of lading"),
                port, d.vesselArrivedOn(), name == null ? null : name + (port == null ? "" : ", " + port));
    }

    private record Vessel(String name, String voyageNo, String billOfLading, String portBerth, LocalDate arrivedOn, String source) {
    }

    private InventoryApi.Item material(String code) {
        return inventory.item(code == null ? "" : code.strip().toUpperCase(Locale.ROOT)).filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_MATERIAL", "Choose the raw material discharged."));
    }

    private Map<String, Object> supplier(UUID id) {
        if (id == null) {
            throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier.");
        }
        return jdbc.sql("SELECT name, status FROM payables.suppliers WHERE id = :id").param("id", id).query().listOfRows().stream().findFirst()
                .filter(s -> "ACTIVE".equals(s.get("status")))
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER", "That supplier is not active."));
    }

    private BigDecimal tolerance(BigDecimal given) {
        BigDecimal t = given != null ? given : settings.decimal(SettingKey.SUPPLY_TOLERANCE);
        if (t.signum() < 0 || t.compareTo(MOST_TOLERANCE) > 0 || t.stripTrailingZeros().scale() > 2) {
            throw new BusinessRuleException("BAD_TOLERANCE", "Enter the tolerance as a percentage, from 0 to 20.");
        }
        return t;
    }

    private DischargeView lock(UUID id) {
        jdbc.sql("SELECT id FROM supply.discharges WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Discharge", id));
        return get(id);
    }

    private OffsetDateTime startOfToday() {
        return clock.today().atStartOfDay(clock.zone()).toOffsetDateTime();
    }

    static String label(String status) {
        return switch (status) {
            case "OPEN" -> "in progress";
            case "ON_HOLD" -> "on hold";
            case "AWAITING_SIGN_OFF" -> "waiting for the supervisor's sign-off";
            case "FINISHED" -> "completed";
            default -> status.toLowerCase(Locale.ROOT);
        };
    }

    private static final String LOADS = """
            SELECT t.id AS ticket_id, t.ticket_no, t.weighed_at, t.vehicle_reg, t.vehicle_id IS NOT NULL AS company_truck, t.driver_name,
                   t.item_id, coalesce(i.name, t.material) AS material, t.supplier_name, t.waybill_no, t.waybill_kg, t.gross_kg, t.tare_kg,
                   coalesce(t.received_kg, t.net_kg) AS net_kg, t.source, t.voided_at, a.appt_no, x.how, x.assigned_name, x.assigned_at
            FROM supply.loads x JOIN weighbridge.tickets t ON t.id = x.ticket_id
            LEFT JOIN inventory.items i ON i.id = t.item_id
            LEFT JOIN fleet.appointments a ON a.id = t.appointment_id
            """;

    private LoadView load(ResultSet rs, int row) throws SQLException {
        return new LoadView(rs.getObject("ticket_id", UUID.class), rs.getString("ticket_no"), rs.getObject("weighed_at", OffsetDateTime.class),
                rs.getString("vehicle_reg"), rs.getBoolean("company_truck"), rs.getString("driver_name"), rs.getObject("item_id", UUID.class),
                rs.getString("material"), rs.getString("supplier_name"), rs.getString("waybill_no"), rs.getBigDecimal("waybill_kg"),
                rs.getBigDecimal("gross_kg"), rs.getBigDecimal("tare_kg"), rs.getBigDecimal("net_kg"), rs.getString("source"),
                rs.getObject("voided_at", OffsetDateTime.class), rs.getString("appt_no"), rs.getString("how"), rs.getString("assigned_name"),
                rs.getObject("assigned_at", OffsetDateTime.class));
    }

    private DischargeView map(ResultSet rs, int row) throws SQLException {
        BigDecimal expected = rs.getBigDecimal("expected_tonnes");
        BigDecimal received = rs.getBigDecimal("received_tonnes");
        BigDecimal tolerance = rs.getBigDecimal("tolerance_pct");
        long loads = rs.getLong("loads");
        Comparison now = compare(received, expected, tolerance);
        BigDecimal remaining = expected.subtract(received).max(BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
        BigDecimal progress = received.multiply(HUNDRED).divide(expected, 1, RoundingMode.HALF_UP);
        BigDecimal average = loads == 0 ? null : received.divide(BigDecimal.valueOf(loads), 3, RoundingMode.HALF_UP);
        return new DischargeView(rs.getObject("id", UUID.class), rs.getString("discharge_no"), rs.getObject("item_id", UUID.class),
                rs.getString("item_code"), rs.getString("item_name"), rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                rs.getString("source"), rs.getString("reference"), expected, tolerance, rs.getObject("starts_on", LocalDate.class),
                rs.getObject("due_by", LocalDate.class), rs.getString("status"), rs.getString("note"), rs.getString("created_name"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("finished_by"), rs.getString("finished_name"),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getString("finish_note"), rs.getBigDecimal("final_tonnes"),
                rs.getObject("final_loads") == null ? null : rs.getInt("final_loads"), rs.getBigDecimal("variance_tonnes"),
                rs.getBigDecimal("variance_pct"), rs.getObject("within_tolerance") == null ? null : rs.getBoolean("within_tolerance"),
                rs.getString("signed_name"), rs.getObject("signed_at", OffsetDateTime.class), rs.getString("sign_note"), rs.getString("cancelled_name"),
                rs.getObject("cancelled_at", OffsetDateTime.class), rs.getString("cancel_reason"), rs.getInt("version"), received, loads,
                rs.getObject("last_at", OffsetDateTime.class), rs.getBigDecimal("today_tonnes"), rs.getLong("today_loads"), rs.getLong("trucks"),
                rs.getLong("bookings"), remaining, progress, average, now.varianceTonnes(), now.variancePct(), now.within(), now.words(),
                rs.getString("vessel_name"), rs.getString("voyage_no"), rs.getString("bill_of_lading"), rs.getString("port_berth"),
                rs.getObject("vessel_arrived_on", LocalDate.class), rs.getString("hold_reason"), rs.getString("held_name"),
                rs.getObject("held_at", OffsetDateTime.class));
    }

    /* ================================================================ shapes */

    /**
     * A discharge. The {@code final*}, {@code variance*} and {@code withinTolerance} fields are fixed when it is finished;
     * {@code receivedTonnes}, {@code loads} and the {@code now*} comparison are live (voided tickets drop out).
     */
    public record DischargeView(UUID id, String dischargeNo, UUID itemId, String itemCode, String itemName, UUID supplierId, String supplierName,
                                String source, String reference, BigDecimal expectedTonnes, BigDecimal tolerancePct, LocalDate startsOn,
                                LocalDate dueBy, String status, String note, String createdName, OffsetDateTime createdAt, String finishedBy,
                                String finishedName, OffsetDateTime finishedAt, String finishNote, BigDecimal finalTonnes, Integer finalLoads,
                                BigDecimal varianceTonnes, BigDecimal variancePct, Boolean withinTolerance, String signedName,
                                OffsetDateTime signedAt, String signNote, String cancelledName, OffsetDateTime cancelledAt, String cancelReason,
                                int version, BigDecimal receivedTonnes, long loads, OffsetDateTime lastLoadAt, BigDecimal todayTonnes,
                                long todayLoads, long trucks, long bookings, BigDecimal remainingTonnes, BigDecimal progressPct,
                                BigDecimal averageLoadTonnes, BigDecimal nowVarianceTonnes, BigDecimal nowVariancePct, boolean nowWithin,
                                String comparison, String vesselName, String voyageNo, String billOfLading, String portBerth,
                                LocalDate vesselArrivedOn, String holdReason, String heldName, OffsetDateTime heldAt) {
    }

    /** The vessel's details are optional; a named vessel says where the material comes from when {@code source} doesn't. */
    public record DischargeInput(String itemCode, UUID supplierId, String source, String reference, BigDecimal expectedTonnes,
                                 BigDecimal tolerancePct, LocalDate startsOn, LocalDate dueBy, String note, Integer version, String vesselName,
                                 String voyageNo, String billOfLading, String portBerth, LocalDate vesselArrivedOn) {

        public DischargeInput(String itemCode, UUID supplierId, String source, String reference, BigDecimal expectedTonnes,
                              BigDecimal tolerancePct, LocalDate startsOn, LocalDate dueBy, String note, Integer version) {
            this(itemCode, supplierId, source, reference, expectedTonnes, tolerancePct, startsOn, dueBy, note, version, null, null, null, null, null);
        }
    }

    public record LoadView(UUID ticketId, String ticketNo, OffsetDateTime weighedAt, String vehicleReg, boolean companyTruck, String driverName,
                           UUID itemId, String material, String supplierName, String waybillNo, BigDecimal waybillKg, BigDecimal grossKg,
                           BigDecimal tareKg, BigDecimal netKg, String source, OffsetDateTime voidedAt, String apptNo, String how,
                           String assignedName, OffsetDateTime assignedAt) {
    }

    public record Day(LocalDate day, long loads, BigDecimal tonnes) {
    }

    public record Booking(UUID id, String apptNo, String status, String vehicleReg, String driverName, int tripsPlanned, int tripsDone,
                          BigDecimal expectedTonnes, OffsetDateTime departAt, OffsetDateTime returnBy) {
    }

    public record Choice(UUID id, String dischargeNo, UUID supplierId, String supplierName, String source, String reference, LocalDate startsOn) {
    }

    public record Unmatched(LoadView load, List<Choice> discharges) {
    }

    /** {@code words}: the comparison in a sentence, e.g. "12.400 t short of the 3,000.000 t expected (0.41%), within the 0.50% tolerance." */
    public record Comparison(BigDecimal varianceTonnes, BigDecimal variancePct, boolean within, String words) {
    }
}
