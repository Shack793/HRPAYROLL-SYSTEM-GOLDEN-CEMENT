// Stock corrections outside the normal flow (adjustments and counts, which finance and the general manager both sign), and spare parts issued from the stores.
package com.pms.finance.inventory.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final ApprovalsApi approvals;

    public StockControl(JdbcClient jdbc, StockLedger ledger, NumberSeries numbers, AuditService audit, FinanceClock clock, OperationsAccess access,
                        ApprovalsApi approvals) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.approvals = approvals;
    }

    /* ================================================================ adjustments */

    @Transactional(readOnly = true)
    public List<AdjustmentView> adjustments(String status) {
        return jdbc.sql(ADJ_SELECT + " WHERE (CAST(:s AS text) IS NULL OR a.status = :s) ORDER BY (a.status = 'PENDING') DESC, a.requested_at DESC LIMIT 300")
                .param("s", status(status)).param("me", access.user().id()).query(AdjustmentView.class).list();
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
        return sendAdjustment(created);
    }

    AdjustmentView sendAdjustment(AdjustmentView created) {
        UUID id = created.id();
        Item item = ledger.item(created.itemId()).orElseThrow();
        String location = created.location();
        BigDecimal qty = created.quantity();
        String reason = created.reason();
        String note = created.note();
        BigDecimal onHand = ledger.balance(item.id(), location);
        String what = item.name() + " in " + place(location);
        String unit = " " + StockLedger.unit(item);
        ApprovalsApi.Ticket ticket = approvals.submit(new ApprovalsApi.Submission(ActionTypes.STOCK_ADJUSTMENT, "stock_adjustment", id, created.adjNo(),
                null, created.adjNo() + ": " + (qty.signum() > 0 ? "add " : "take off ") + Amounts.quantityText(qty.abs()) + unit + " of " + what
                        + " (" + reason.toLowerCase(Locale.ROOT) + "). " + note,
                Map.of("itemId", item.id().toString(), "location", location, "quantity", qty.toPlainString(), "reason", reason),
                Map.of(what, Amounts.quantityText(onHand) + unit), Map.of(what, Amounts.quantityText(onHand.add(qty)) + unit)));
        jdbc.sql("UPDATE inventory.adjustments SET approval_id = :a WHERE id = :id").param("a", ticket.id()).param("id", id).update();
        return adjustment(id);
    }

    public AdjustmentView decideAdjustment(UUID id, boolean approve, String note) {
        access.require(Permission.STOCK_APPROVE, "sign stock adjustments");
        AdjustmentView a = adjustment(id);
        if (!"PENDING".equals(a.status())) {
            throw new BusinessRuleException("DECIDED", a.adjNo() + " was already " + a.status().toLowerCase(Locale.ROOT) + ".");
        }
        if (a.approvalId() == null) {
            throw new BusinessRuleException("NOT_SENT", a.adjNo() + " hasn't reached finance and the general manager yet. Try again in a minute.");
        }
        approvals.sign(a.approvalId(), approve, note);
        return adjustment(id);
    }

    void adjustmentApproved(ApprovalHandler.Decision d) {
        AdjustmentView a = lockAdjustment(d.subjectId());
        if (!"PENDING".equals(a.status())) {
            throw new BusinessRuleException("DECIDED", a.adjNo() + " was already " + a.status().toLowerCase(Locale.ROOT) + ".");
        }
        BigDecimal onHand = ledger.balance(a.itemId(), a.location());
        if (a.quantity().signum() < 0 && onHand.add(a.quantity()).signum() < 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "Only " + Amounts.quantityText(onHand) + " of " + a.itemName() + " is there now, less than "
                    + a.adjNo() + " takes off. Reject it and ask for a new adjustment.");
        }
        ledger.post(new Posting("OPENING".equals(a.reason()) ? "OPENING" : "ADJUSTMENT", "ADJUSTMENT", a.id(), a.adjNo(), clock.now(),
                a.reason().toLowerCase(Locale.ROOT) + ": " + a.note(), List.of(new Posting.Line(a.itemId(), a.location(), a.quantity()))));
        decided("inventory.adjustments", a.id(), "APPROVED", d, a.requestedBy());
        audit.record("inventory.adjustment_approved", "stock_adjustment", a.id(), a, adjustment(a.id()));
    }

    void adjustmentClosed(ApprovalHandler.Decision d) {
        AdjustmentView a = lockAdjustment(d.subjectId());
        if (!"PENDING".equals(a.status())) {
            return;
        }
        decided("inventory.adjustments", a.id(), "REJECTED", d, a.requestedBy());
        audit.record("inventory.adjustment_rejected", "stock_adjustment", a.id(), a, adjustment(a.id()));
    }

    private void decided(String table, UUID id, String status, ApprovalHandler.Decision d, String requestedBy) {
        String by = d.decidedBy().id().equals(requestedBy) ? "system" : d.decidedBy().id();
        String note = d.note() != null && !d.note().isBlank() ? d.note() : "CANCELLED".equals(d.outcome()) ? "Withdrawn" : null;
        jdbc.sql("UPDATE " + table + " SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note WHERE id = :id")
                .param("st", status).param("by", by).param("name", d.decidedBy().label()).param("note", note).param("id", id).update();
    }

    static String place(String location) {
        return switch (location) {
            case InventoryApi.FINISHED_GOODS -> "the finished goods store";
            case InventoryApi.PRODUCTION -> "production";
            default -> "the raw materials store";
        };
    }

    AdjustmentView adjustment(UUID id) {
        return jdbc.sql(ADJ_SELECT + " WHERE a.id = :id").param("id", id).param("me", access.user().id()).query(AdjustmentView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Adjustment", id));
    }

    private AdjustmentView lockAdjustment(UUID id) {
        jdbc.sql("SELECT id FROM inventory.adjustments WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Adjustment", id));
        return adjustment(id);
    }

    private static final String ADJ_SELECT = """
            SELECT a.id, a.adj_no, a.item_id, i.code AS item_code, i.name AS item_name, i.uom, a.location, a.quantity, a.reason, a.note,
                   a.status, a.requested_by, a.requested_name, a.requested_at, a.decided_name, a.decided_at, a.decision_note, a.approval_id,
                   (SELECT string_agg(s.signer_name, ', ' ORDER BY s.signed_at) FROM approvals.signatures s WHERE s.request_id = a.approval_id) AS signed_by,
                   EXISTS (SELECT 1 FROM approvals.signatures s WHERE s.request_id = a.approval_id AND s.signer_id = :me) AS signed_by_me
            FROM inventory.adjustments a JOIN inventory.items i ON i.id = a.item_id
            """;

    /* ================================================================ counts */

    @Transactional(readOnly = true)
    public List<CountView> counts(String status) {
        return jdbc.sql(COUNT_SELECT + " WHERE (CAST(:s AS text) IS NULL OR c.status = :s) ORDER BY (c.status = 'SUBMITTED') DESC, c.counted_at DESC LIMIT 200")
                .param("s", status(status)).param("me", access.user().id()).query(CountHead.class).list().stream().map(this::withLines).toList();
    }

    @Transactional(readOnly = true)
    public CountView count(UUID id) {
        return withLines(jdbc.sql(COUNT_SELECT + " WHERE c.id = :id").param("id", id).param("me", access.user().id()).query(CountHead.class).optional()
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
        return sendCount(created);
    }

    CountView sendCount(CountView created) {
        UUID id = created.id();
        String location = created.location();
        List<CountLineView> off = created.lines().stream().filter(l -> l.variance().signum() != 0).toList();
        if (off.isEmpty()) {
            jdbc.sql("UPDATE inventory.counts SET status = 'APPROVED', decided_by = 'system', decided_name = 'No differences', decided_at = now(), "
                    + "decision_note = 'Everything counted matches the ledger: nothing to adjust.' WHERE id = :id").param("id", id).update();
            return count(id);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        for (CountLineView l : off) {
            String unit = " " + StockLedger.unit(ledger.item(l.itemId()).orElseThrow());
            before.put(l.itemName(), Amounts.quantityText(l.systemQty()) + unit);
            after.put(l.itemName(), Amounts.quantityText(l.countedQty()) + unit);
        }
        ApprovalsApi.Ticket ticket = approvals.submit(new ApprovalsApi.Submission(ActionTypes.STOCK_COUNT, "stock_count", id, created.countNo(), null,
                created.countNo() + ": " + off.size() + (off.size() == 1 ? " material differs" : " materials differ") + " from the ledger in "
                        + place(location) + (created.note() != null ? ". " + created.note() : ""),
                Map.of("location", location, "differences", off.size()), before, after));
        jdbc.sql("UPDATE inventory.counts SET approval_id = :a WHERE id = :id").param("a", ticket.id()).param("id", id).update();
        return count(id);
    }

    public CountView decideCount(UUID id, boolean approve, String note) {
        access.require(Permission.STOCK_APPROVE, "sign stock counts");
        CountView c = count(id);
        if (!"SUBMITTED".equals(c.status())) {
            throw new BusinessRuleException("DECIDED", c.countNo() + " was already " + c.status().toLowerCase(Locale.ROOT) + ".");
        }
        if (c.approvalId() == null) {
            throw new BusinessRuleException("NOT_SENT", c.countNo() + " hasn't reached finance and the general manager yet. Try again in a minute.");
        }
        approvals.sign(c.approvalId(), approve, note);
        return count(id);
    }

    void countApproved(ApprovalHandler.Decision d) {
        CountView c = lockCount(d.subjectId());
        if (!"SUBMITTED".equals(c.status())) {
            throw new BusinessRuleException("DECIDED", c.countNo() + " was already " + c.status().toLowerCase(Locale.ROOT) + ".");
        }
        List<Posting.Line> lines = c.lines().stream().filter(l -> l.variance().signum() != 0)
                .map(l -> new Posting.Line(l.itemId(), c.location(), l.variance())).toList();
        ledger.post(new Posting("COUNT", "COUNT", c.id(), c.countNo(), clock.now(), "Stock count " + c.countNo(), lines));
        decided("inventory.counts", c.id(), "APPROVED", d, c.countedBy());
        audit.record("inventory.count_approved", "stock_count", c.id(), Map.of("status", "SUBMITTED"), Map.of("status", "APPROVED"));
    }

    void countClosed(ApprovalHandler.Decision d) {
        CountView c = lockCount(d.subjectId());
        if (!"SUBMITTED".equals(c.status())) {
            return;
        }
        decided("inventory.counts", c.id(), "REJECTED", d, c.countedBy());
        audit.record("inventory.count_rejected", "stock_count", c.id(), Map.of("status", "SUBMITTED"), Map.of("status", "REJECTED"));
    }

    private CountView lockCount(UUID id) {
        jdbc.sql("SELECT id FROM inventory.counts WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Stock count", id));
        return count(id);
    }

    private CountView withLines(CountHead h) {
        List<CountLineView> lines = jdbc.sql("""
                SELECT l.item_id, i.code AS item_code, i.name AS item_name, i.uom, l.system_qty, l.counted_qty, l.counted_qty - l.system_qty AS variance
                FROM inventory.count_lines l JOIN inventory.items i ON i.id = l.item_id WHERE l.count_id = :c ORDER BY i.name
                """).param("c", h.id()).query(CountLineView.class).list();
        return new CountView(h.id(), h.countNo(), h.location(), h.status(), h.note(), h.countedBy(), h.countedName(), h.countedAt(),
                h.decidedName(), h.decidedAt(), h.decisionNote(), lines, h.approvalId(), h.signedBy(), h.signedByMe());
    }

    private static final String COUNT_SELECT = """
            SELECT c.id, c.count_no, c.location, c.status, c.note, c.counted_by, c.counted_name, c.counted_at, c.decided_name, c.decided_at,
                   c.decision_note, c.approval_id,
                   (SELECT string_agg(s.signer_name, ', ' ORDER BY s.signed_at) FROM approvals.signatures s WHERE s.request_id = c.approval_id) AS signed_by,
                   EXISTS (SELECT 1 FROM approvals.signatures s WHERE s.request_id = c.approval_id AND s.signer_id = :me) AS signed_by_me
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
                                 OffsetDateTime requestedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote, UUID approvalId,
                                 String signedBy, boolean signedByMe) {
    }

    public record CountInput(String location, String note, List<CountLine> lines) {

        public record CountLine(UUID itemId, BigDecimal countedQty) {
        }
    }

    record CountHead(UUID id, String countNo, String location, String status, String note, String countedBy, String countedName,
                     OffsetDateTime countedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote, UUID approvalId, String signedBy,
                     boolean signedByMe) {
    }

    public record CountLineView(UUID itemId, String itemCode, String itemName, String uom, BigDecimal systemQty, BigDecimal countedQty,
                                BigDecimal variance) {
    }

    public record CountView(UUID id, String countNo, String location, String status, String note, String countedBy, String countedName,
                            OffsetDateTime countedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote,
                            List<CountLineView> lines, UUID approvalId, String signedBy, boolean signedByMe) {
    }
}
