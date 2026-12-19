package com.pms.finance.inventory.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Item;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrections to stock outside the normal flow: adjustments (spillage, moisture, damage, found, opening
 * stock) and physical counts. The raw-material officer raises them for the warehouse and production, the
 * finished-goods officer for the finished goods; the operations supervisor decides, never on their own.
 */
@Service
@Transactional
public class StockControl {

    private static final Set<String> REASONS = Set.of("OPENING", "SPILLAGE", "MOISTURE", "DAMAGE", "FOUND", "OTHER");
    private static final BigDecimal MAX_QTY = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;

    public StockControl(JdbcClient jdbc, StockLedger ledger, NumberSeries numbers, AuditService audit, FinanceClock clock, OperationsAccess access) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
    }

    /* ================================================================ adjustments */

    @Transactional(readOnly = true)
    public List<AdjustmentView> adjustments(String status) {
        return jdbc.sql(ADJ_SELECT + " WHERE (CAST(:s AS text) IS NULL OR a.status = :s) ORDER BY (a.status = 'PENDING') DESC, a.requested_at DESC LIMIT 300")
                .param("s", status(status)).query(AdjustmentView.class).list();
    }

    public AdjustmentView requestAdjustment(AdjustmentInput in) {
        String location = location(in.location());
        Item item = ledger.item(in.itemId()).filter(Item::active).orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "Choose the material."));
        mayHandle(location);
        if ("SPARE".equals(item.kind())) {
            throw new BusinessRuleException("WRONG_PLACE", item.name() + " is a spare part kept in the stores: use a stores count or issue.");
        }
        String reason = in.reason() == null ? "" : in.reason().strip().toUpperCase(Locale.ROOT);
        if (!REASONS.contains(reason)) {
            throw new BusinessRuleException("BAD_REASON", "Choose why: opening stock, spillage, moisture, damage, found or other.");
        }
        BigDecimal qty = in.quantity();
        if (qty == null || qty.signum() == 0 || qty.abs().compareTo(MAX_QTY) > 0) {
            throw new BusinessRuleException("BAD_QUANTITY", "Enter the quantity to add (positive) or take off (negative).");
        }
        if (qty.stripTrailingZeros().scale() > (StockLedger.whole(item) ? 0 : 3)) {
            throw new BusinessRuleException("BAD_QUANTITY", item.name() + " is counted in whole " + StockLedger.unit(item) + ".");
        }
        if (qty.signum() < 0 && ledger.balance(item.id(), location).add(qty).signum() < 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "There is only " + Amounts.quantityText(ledger.balance(item.id(), location))
                    + " " + StockLedger.unit(item) + " of " + item.name() + " there.");
        }
        String note = OperationsAccess.requiredText(in.note(), 500, "Explain the adjustment.");
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO inventory.adjustments (id, adj_no, item_id, location, quantity, reason, note, requested_by, requested_name)
                VALUES (:id, :no, :item, :loc, :qty, :reason, :note, :by, :byName)
                """).param("id", id).param("no", numbers.next("ADJ", clock.today().getYear())).param("item", item.id()).param("loc", location)
                .param("qty", qty).param("reason", reason).param("note", note).param("by", u.id()).param("byName", u.label()).update();
        AdjustmentView created = adjustment(id);
        audit.record("inventory.adjustment_requested", "stock_adjustment", id, null, created);
        return created;
    }

    public AdjustmentView decideAdjustment(UUID id, boolean approve, String note) {
        AdjustmentView a = lockAdjustment(id);
        if (!"PENDING".equals(a.status())) {
            throw new BusinessRuleException("DECIDED", a.adjNo() + " was already " + a.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.approver(a.requestedBy());
        String why = OperationsAccess.text(note, 500, "The note");
        if (!approve && why == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the adjustment is declined.");
        }
        if (approve) {
            ledger.post(new Posting("OPENING".equals(a.reason()) ? "OPENING" : "ADJUSTMENT", "ADJUSTMENT", id, a.adjNo(), clock.now(),
                    a.reason().toLowerCase(Locale.ROOT) + ": " + a.note(), List.of(new Posting.Line(a.itemId(), a.location(), a.quantity()))));
        }
        jdbc.sql("""
                UPDATE inventory.adjustments SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note
                WHERE id = :id
                """).param("st", approve ? "APPROVED" : "REJECTED").param("by", u.id()).param("name", u.label()).param("note", why).param("id", id)
                .update();
        AdjustmentView after = adjustment(id);
        audit.record(approve ? "inventory.adjustment_approved" : "inventory.adjustment_rejected", "stock_adjustment", id, a, after);
        return after;
    }

    private AdjustmentView adjustment(UUID id) {
        return jdbc.sql(ADJ_SELECT + " WHERE a.id = :id").param("id", id).query(AdjustmentView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Adjustment", id));
    }

    private AdjustmentView lockAdjustment(UUID id) {
        jdbc.sql("SELECT id FROM inventory.adjustments WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Adjustment", id));
        return adjustment(id);
    }

    private static final String ADJ_SELECT = """
            SELECT a.id, a.adj_no, a.item_id, i.code AS item_code, i.name AS item_name, i.uom, a.location, a.quantity, a.reason, a.note,
                   a.status, a.requested_by, a.requested_name, a.requested_at, a.decided_name, a.decided_at, a.decision_note
            FROM inventory.adjustments a JOIN inventory.items i ON i.id = a.item_id
            """;

    /* ================================================================ counts */

    @Transactional(readOnly = true)
    public List<CountView> counts(String status) {
        return jdbc.sql(COUNT_SELECT + " WHERE (CAST(:s AS text) IS NULL OR c.status = :s) ORDER BY (c.status = 'SUBMITTED') DESC, c.counted_at DESC LIMIT 200")
                .param("s", status(status)).query(CountHead.class).list().stream().map(this::withLines).toList();
    }

    @Transactional(readOnly = true)
    public CountView count(UUID id) {
        return withLines(jdbc.sql(COUNT_SELECT + " WHERE c.id = :id").param("id", id).query(CountHead.class).optional()
                .orElseThrow(() -> NotFoundException.of("Stock count", id)));
    }

    /** A physical count of one place. What the system held is fixed at this moment; the variance is posted when approved. */
    public CountView submitCount(CountInput in) {
        String location = location(in.location());
        mayHandle(location);
        if (in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("NOTHING_COUNTED", "Enter what was counted.");
        }
        Set<UUID> seen = new HashSet<>();
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO inventory.counts (id, count_no, location, note, counted_by, counted_name)
                VALUES (:id, :no, :loc, :note, :by, :byName)
                """).param("id", id).param("no", numbers.next("CNT", clock.today().getYear())).param("loc", location)
                .param("note", OperationsAccess.text(in.note(), 500, "The note")).param("by", u.id()).param("byName", u.label()).update();
        for (CountInput.CountLine line : in.lines()) {
            Item item = ledger.item(line.itemId()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "One of the materials is unknown."));
            if (!seen.add(item.id())) {
                throw new BusinessRuleException("DUPLICATE_LINE", item.name() + " is on the count twice.");
            }
            if ("SPARE".equals(item.kind()) || ("FINISHED_GOOD".equals(item.kind())) != InventoryApi.FINISHED_GOODS.equals(location)) {
                throw new BusinessRuleException("WRONG_PLACE", item.name() + " is not kept there.");
            }
            BigDecimal counted = line.countedQty();
            if (counted == null || counted.signum() < 0 || counted.compareTo(MAX_QTY) > 0
                    || counted.stripTrailingZeros().scale() > (StockLedger.whole(item) ? 0 : 3)) {
                throw new BusinessRuleException("BAD_QUANTITY", "Enter the quantity counted for " + item.name() + " in " + StockLedger.unit(item) + ".");
            }
            jdbc.sql("INSERT INTO inventory.count_lines (count_id, item_id, system_qty, counted_qty) VALUES (:c, :i, :s, :q)")
                    .param("c", id).param("i", item.id()).param("s", ledger.balance(item.id(), location)).param("q", counted).update();
        }
        CountView created = count(id);
        audit.record("inventory.count_submitted", "stock_count", id, null, created);
        return created;
    }

    public CountView decideCount(UUID id, boolean approve, String note) {
        jdbc.sql("SELECT id FROM inventory.counts WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Stock count", id));
        CountView c = count(id);
        if (!"SUBMITTED".equals(c.status())) {
            throw new BusinessRuleException("DECIDED", c.countNo() + " was already " + c.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.approver(c.countedBy());
        String why = OperationsAccess.text(note, 500, "The note");
        if (!approve && why == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the count is declined.");
        }
        if (approve) {
            List<Posting.Line> lines = c.lines().stream().filter(l -> l.variance().signum() != 0)
                    .map(l -> new Posting.Line(l.itemId(), c.location(), l.variance())).toList();
            ledger.post(new Posting("COUNT", "COUNT", id, c.countNo(), clock.now(), "Stock count " + c.countNo(), lines));
        }
        jdbc.sql("""
                UPDATE inventory.counts SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note
                WHERE id = :id
                """).param("st", approve ? "APPROVED" : "REJECTED").param("by", u.id()).param("name", u.label()).param("note", why).param("id", id)
                .update();
        CountView after = count(id);
        audit.record(approve ? "inventory.count_approved" : "inventory.count_rejected", "stock_count", id, Map.of("status", "SUBMITTED"),
                Map.of("status", after.status()));
        return after;
    }

    private CountView withLines(CountHead h) {
        List<CountLineView> lines = jdbc.sql("""
                SELECT l.item_id, i.code AS item_code, i.name AS item_name, i.uom, l.system_qty, l.counted_qty, l.counted_qty - l.system_qty AS variance
                FROM inventory.count_lines l JOIN inventory.items i ON i.id = l.item_id WHERE l.count_id = :c ORDER BY i.name
                """).param("c", h.id()).query(CountLineView.class).list();
        return new CountView(h.id(), h.countNo(), h.location(), h.status(), h.note(), h.countedBy(), h.countedName(), h.countedAt(),
                h.decidedName(), h.decidedAt(), h.decisionNote(), lines);
    }

    private static final String COUNT_SELECT = """
            SELECT c.id, c.count_no, c.location, c.status, c.note, c.counted_by, c.counted_name, c.counted_at, c.decided_name, c.decided_at,
                   c.decision_note
            FROM inventory.counts c
            """;

    @Transactional(readOnly = true)
    public List<SpareView> stores() {
        return jdbc.sql("""
                SELECT i.id AS item_id, i.code, i.name, i.uom, i.critical, i.reorder_level, coalesce(b.quantity, 0) AS quantity,
                       i.reorder_level IS NOT NULL AND coalesce(b.quantity, 0) < i.reorder_level AS below_reorder
                FROM inventory.items i LEFT JOIN inventory.balances b ON b.item_id = i.id AND b.location = 'STORES'
                WHERE i.kind = 'SPARE' AND i.active ORDER BY i.critical DESC, i.name
                """).query(SpareView.class).list();
    }

    public SpareIssued issue(SpareIssueInput in) {
        CurrentUser u = access.user();
        if (!u.has(Permission.RAW_MATERIALS_MANAGE) && !u.has(Permission.WAREHOUSE_RECEIVE)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to issue spare parts.");
        }
        Item item = ledger.item(in.itemId()).filter(Item::active).orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "Choose the spare part."));
        if (!"SPARE".equals(item.kind())) {
            throw new BusinessRuleException("NOT_A_SPARE", item.name() + " is not a spare part.");
        }
        BigDecimal qty = OperationsAccess.positive(in.quantity(), MAX_QTY, "Enter how many " + StockLedger.unit(item) + " to issue.");
        if (qty.stripTrailingZeros().scale() > (StockLedger.whole(item) ? 0 : 3)) {
            throw new BusinessRuleException("BAD_QUANTITY", item.name() + " is counted in whole " + StockLedger.unit(item) + ".");
        }
        String department = OperationsAccess.requiredText(in.department(), 60, "Enter the department it is issued to.");
        String note = OperationsAccess.text(in.note(), 500, "The note");
        BigDecimal held = ledger.balance(item.id(), InventoryApi.STORES);
        if (held.compareTo(qty) < 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "There is only " + Amounts.quantityText(held) + " " + StockLedger.unit(item)
                    + " of " + item.name() + " in the stores.");
        }
        UUID id = Ids.newId();
        ledger.post(new Posting("ISSUE", "STORES_ISSUE", id, department, clock.now(), "Issued to " + department + (note == null ? "" : ". " + note),
                List.of(new Posting.Line(item.id(), InventoryApi.STORES, qty.negate()))));
        SpareIssued out = new SpareIssued(id, item.id(), item.code(), item.name(), qty, department, ledger.balance(item.id(), InventoryApi.STORES));
        audit.record("inventory.spare_issued", "item", item.id(), null, out);
        return out;
    }

    /* ================================================================ rules */

    /** The warehouse and production belong to the raw-material officer, finished goods to the finished-goods officer. */
    private void mayHandle(String location) {
        if (InventoryApi.FINISHED_GOODS.equals(location)) {
            access.require(Permission.FINISHED_GOODS_MANAGE, "correct finished-goods stock");
        } else {
            access.require(Permission.RAW_MATERIALS_MANAGE, "correct raw-material stock");
        }
    }

    private static String location(String location) {
        String l = location == null ? "" : location.strip().toUpperCase(Locale.ROOT);
        if (!StockLedger.LOCATIONS.contains(l) || InventoryApi.STORES.equals(l)) {
            throw new BusinessRuleException("BAD_LOCATION", "Choose the warehouse, production or finished goods.");
        }
        return l;
    }

    private static String status(String s) {
        return s == null || s.isBlank() || "ALL".equalsIgnoreCase(s) ? null : s.strip().toUpperCase(Locale.ROOT);
    }

    /* ================================================================ shapes */

    public record SpareIssueInput(UUID itemId, BigDecimal quantity, String department, String note) {
    }

    public record SpareView(UUID itemId, String code, String name, String uom, boolean critical, BigDecimal reorderLevel, BigDecimal quantity,
                            boolean belowReorder) {
    }

    public record SpareIssued(UUID id, UUID itemId, String code, String name, BigDecimal quantity, String department, BigDecimal remaining) {
    }

    public record AdjustmentInput(UUID itemId, String location, BigDecimal quantity, String reason, String note) {
    }

    public record AdjustmentView(UUID id, String adjNo, UUID itemId, String itemCode, String itemName, String uom, String location,
                                 BigDecimal quantity, String reason, String note, String status, String requestedBy, String requestedName,
                                 OffsetDateTime requestedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote) {
    }

    public record CountInput(String location, String note, List<CountLine> lines) {

        public record CountLine(UUID itemId, BigDecimal countedQty) {
        }
    }

    record CountHead(UUID id, String countNo, String location, String status, String note, String countedBy, String countedName,
                     OffsetDateTime countedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote) {
    }

    public record CountLineView(UUID itemId, String itemCode, String itemName, String uom, BigDecimal systemQty, BigDecimal countedQty,
                                BigDecimal variance) {
    }

    public record CountView(UUID id, String countNo, String location, String status, String note, String countedBy, String countedName,
                            OffsetDateTime countedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote,
                            List<CountLineView> lines) {
    }
}
