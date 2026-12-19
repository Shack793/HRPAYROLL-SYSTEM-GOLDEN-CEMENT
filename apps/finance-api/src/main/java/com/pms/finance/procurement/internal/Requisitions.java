// Requisitions: anyone on staff asks for something, the general manager approves, returns or rejects it, with the department budget alongside.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
import com.pms.finance.procurement.ProcurementInputs.RequisitionInput;
import com.pms.finance.procurement.ProcurementInputs.RequisitionLineInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderRef;
import com.pms.finance.procurement.ProcurementViews.RequisitionBudgetView;
import com.pms.finance.procurement.ProcurementViews.RequisitionLineView;
import com.pms.finance.procurement.ProcurementViews.RequisitionView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Requisitions {

    record Row(UUID id, String reqNo, String department, String category, String title, String reason, LocalDate neededBy, String urgency,
               String sourceType, String sourceRef, BigDecimal estimatedTotal, String status, String requesterId, String requesterName,
               String requesterEmail, OffsetDateTime createdAt, String decidedName, OffsetDateTime decidedAt, String decisionNote, String cancelReason) {
    }

    private static final String COLUMNS = """
            id, req_no, department, category, title, reason, needed_by, urgency, source_type, source_ref, estimated_total, status, requester_id,
            requester_name, requester_email, created_at, decided_name, decided_at, decision_note, cancel_reason
            """;
    private static final int LIST_MAX = 500;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final NumberSeries numbers;
    private final InventoryApi inventory;
    private final PurchaseSettings settings;
    private final PurchaseMail mail;

    Requisitions(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, NumberSeries numbers, InventoryApi inventory,
                 PurchaseSettings settings, PurchaseMail mail) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.numbers = numbers;
        this.inventory = inventory;
        this.settings = settings;
        this.mail = mail;
    }

    private CurrentUser staff() {
        CurrentUser me = access.user();
        if (!PurchaseRules.isStaff(me)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to raise or see requisitions.");
        }
        return me;
    }

    RequisitionView create(RequisitionInput in) {
        CurrentUser me = staff();
        Checked c = check(in);
        UUID id = Ids.newId();
        String no = numbers.next("REQ", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO procurement.requisitions (id, req_no, department, category, title, reason, needed_by, urgency, source_type, source_ref,
                    estimated_total, status, requester_id, requester_name, requester_email)
                VALUES (:id, :no, :dep, :cat, :title, :reason, :needed, :urgency, :st, :sr, :total, 'SUBMITTED', :by, :name, :email)
                """).param("id", id).param("no", no).param("dep", c.department).param("cat", c.category).param("title", c.title).param("reason", c.reason)
                .param("needed", c.neededBy).param("urgency", c.urgency).param("st", c.sourceType).param("sr", c.sourceRef).param("total", c.total)
                .param("by", me.id()).param("name", me.label()).param("email", me.email()).update();
        insertLines(id, c.lines);
        audit.record("procurement.requisition_raised", "procurement_requisition", id, null,
                Map.of("no", no, "department", c.department, "category", c.category, "total", c.total, "urgency", c.urgency));
        if ("URGENT".equals(c.urgency)) {
            tellManagersUrgent(id, no, c.title, me.label(), c.total, c.neededBy);
        }
        return get(id);
    }

    RequisitionView update(UUID id, RequisitionInput in) {
        CurrentUser me = staff();
        Row r = lock(id);
        if (!r.requesterId().equals(me.id())) {
            throw new BusinessRuleException("NOT_YOURS", "Only the person who raised " + r.reqNo() + " can change it.");
        }
        if (!"RETURNED".equals(r.status())) {
            throw new BusinessRuleException("WRONG_STATUS", r.reqNo() + " can be changed only after the general manager returns it.");
        }
        Checked c = check(in);
        jdbc.sql("DELETE FROM procurement.requisition_lines WHERE requisition_id = :id").param("id", id).update();
        changed(jdbc.sql("""
                UPDATE procurement.requisitions SET department = :dep, category = :cat, title = :title, reason = :reason, needed_by = :needed,
                    urgency = :urgency, source_type = :st, source_ref = :sr, estimated_total = :total, status = 'SUBMITTED', version = version + 1,
                    updated_at = :now WHERE id = :id AND status = 'RETURNED'
                """).param("dep", c.department).param("cat", c.category).param("title", c.title).param("reason", c.reason).param("needed", c.neededBy)
                .param("urgency", c.urgency).param("st", c.sourceType).param("sr", c.sourceRef).param("total", c.total).param("now", clock.now())
                .param("id", id).update(), r);
        insertLines(id, c.lines);
        audit.record("procurement.requisition_resubmitted", "procurement_requisition", id, Map.of("total", r.estimatedTotal()),
                Map.of("total", c.total, "department", c.department, "category", c.category));
        if ("URGENT".equals(c.urgency)) {
            tellManagersUrgent(id, r.reqNo(), c.title, me.label(), c.total, c.neededBy);
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    List<RequisitionView> list(String view, Integer limit) {
        CurrentUser me = staff();
        String v = Values.oneOf(view == null ? "MINE" : view, List.of("MINE", "TO_APPROVE", "TO_BUY", "ALL"), "Choose mine, to approve, to buy or all.");
        String where;
        switch (v) {
            case "TO_APPROVE" -> {
                access.require(Permission.PROCUREMENT_APPROVE, "see the requisitions waiting for approval");
                where = "status = 'SUBMITTED'";
            }
            case "TO_BUY" -> {
                access.require(Permission.PROCUREMENT_VIEW, "see the requisitions to buy");
                where = "status = 'APPROVED'";
            }
            case "ALL" -> {
                access.require(Permission.PROCUREMENT_VIEW, "see every requisition");
                where = "true";
            }
            default -> where = "requester_id = :me";
        }
        var q = jdbc.sql("SELECT " + COLUMNS + " FROM procurement.requisitions WHERE " + where + " ORDER BY created_at DESC LIMIT :limit")
                .param("limit", cap(limit));
        if ("MINE".equals(v)) {
            q = q.param("me", me.id());
        }
        return q.query(Row.class).list().stream().map(r -> render(r, me, false)).toList();
    }

    @Transactional(readOnly = true)
    RequisitionView get(UUID id) {
        CurrentUser me = staff();
        Row r = row(id);
        if (!r.requesterId().equals(me.id()) && !me.has(Permission.PROCUREMENT_VIEW)) {
            throw new BusinessRuleException("FORBIDDEN", "You can see only your own requisitions.");
        }
        return render(r, me, true);
    }

    RequisitionView approve(UUID id, PurchaseNote in) {
        Row r = lock(id);
        CurrentUser gm = access.decider(Permission.PROCUREMENT_APPROVE, r.requesterId(), PurchaseRules.GM);
        requireStatus(r, "SUBMITTED");
        String note = OperationsAccess.text(in == null ? null : in.note(), 1000, "The note");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:key))").param("key", "procurement.budget." + r.department()).query().listOfRows();
        RequisitionBudgetView b = budget(r);
        if (b.overBudget() && note == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "This takes " + b.departmentName() + " over its " + b.year() + " budget (budget "
                    + Amounts.moneyText(b.budget()) + ", committed " + Amounts.moneyText(b.committed()) + ", this request "
                    + Amounts.moneyText(b.thisRequest()) + ", all before VAT). Add a note saying why it is still needed.");
        }
        decide(r, "APPROVED", gm, note);
        audit.record("procurement.requisition_approved", "procurement_requisition", id, Map.of("status", r.status()),
                Map.of("status", "APPROVED", "overBudget", b.overBudget()));
        tellRequester(r, "approved", "Your requisition " + r.reqNo() + " (" + r.title() + ") was approved. Procurement will now buy it."
                + (note == null ? "" : "\n\nNote from " + gm.label() + ": " + note));
        return get(id);
    }

    RequisitionView giveBack(UUID id, PurchaseNote in) {
        Row r = lock(id);
        CurrentUser gm = access.decider(Permission.PROCUREMENT_APPROVE, r.requesterId(), PurchaseRules.GM);
        requireStatus(r, "SUBMITTED");
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say what must change (3 to 500 characters).");
        decide(r, "RETURNED", gm, reason);
        audit.record("procurement.requisition_returned", "procurement_requisition", id, Map.of("status", r.status()), Map.of("status", "RETURNED", "reason", reason));
        tellRequester(r, "returned for changes", "Your requisition " + r.reqNo() + " (" + r.title() + ") was returned for changes.\n\n" + gm.label() + ": "
                + reason + "\n\nPlease change it and send it again.");
        return get(id);
    }

    RequisitionView reject(UUID id, PurchaseNote in) {
        Row r = lock(id);
        CurrentUser gm = access.decider(Permission.PROCUREMENT_APPROVE, r.requesterId(), PurchaseRules.GM);
        requireStatus(r, "SUBMITTED");
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is rejected (3 to 500 characters).");
        decide(r, "REJECTED", gm, reason);
        audit.record("procurement.requisition_rejected", "procurement_requisition", id, Map.of("status", r.status()), Map.of("status", "REJECTED", "reason", reason));
        tellRequester(r, "rejected", "Your requisition " + r.reqNo() + " (" + r.title() + ") was rejected.\n\n" + gm.label() + ": " + reason);
        return get(id);
    }

    RequisitionView cancel(UUID id, PurchaseNote in) {
        CurrentUser me = staff();
        Row r = lock(id);
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is cancelled (3 to 500 characters).");
        boolean requester = r.requesterId().equals(me.id());
        boolean procurement = me.has(Permission.PROCUREMENT_MANAGE);
        if (!requester && !procurement) {
            throw new BusinessRuleException("FORBIDDEN", "Only the person who raised " + r.reqNo() + " can cancel it before it is bought, or procurement once it is approved.");
        }
        if (hasOpenWork(id)) {
            throw new BusinessRuleException("OPEN_WORK", r.reqNo() + " has a quote request or an order open. Cancel that first.");
        }
        if (!(requester && List.of("SUBMITTED", "RETURNED", "APPROVED").contains(r.status()) || procurement && "APPROVED".equals(r.status()))) {
            throw new BusinessRuleException("WRONG_STATUS", r.reqNo() + " is \"" + PurchaseRules.words(PurchaseRules.REQUISITION_WORDS, r.status()).toLowerCase()
                    + "\" and cannot be cancelled now.");
        }
        changed(jdbc.sql("""
                UPDATE procurement.requisitions SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :by, cancelled_name = :name,
                    cancelled_at = :now, version = version + 1, updated_at = :now WHERE id = :id AND status = :old
                """).param("reason", reason).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).param("old", r.status())
                .update(), r);
        audit.record("procurement.requisition_cancelled", "procurement_requisition", id, Map.of("status", r.status()), Map.of("status", "CANCELLED", "reason", reason));
        return get(id);
    }

    Row lock(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM procurement.requisitions WHERE id = :id FOR UPDATE").param("id", id).query(Row.class).optional()
                .orElseThrow(() -> NotFoundException.of("Requisition", id));
    }

    @Transactional(readOnly = true)
    Row row(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM procurement.requisitions WHERE id = :id").param("id", id).query(Row.class).optional()
                .orElseThrow(() -> NotFoundException.of("Requisition", id));
    }

    @Transactional(readOnly = true)
    boolean hasOpenWork(UUID id) {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM procurement.quote_requests WHERE requisition_id = :id AND status = 'OPEN')
                     + (SELECT count(*) FROM procurement.orders WHERE requisition_id = :id AND status NOT IN ('REJECTED','CANCELLED')) > 0
                """).param("id", id).query(Boolean.class).single();
    }

    @Transactional(readOnly = true)
    RequisitionBudgetView budget(Row r) {
        int year = clock.today().getYear();
        String name = PurchaseRules.DEPARTMENTS.get(r.department());
        BigDecimal budget = settings.budget(r.department(), year);
        BigDecimal committed = settings.committed(r.department(), year, r.id());
        BigDecimal remaining = budget.subtract(committed).subtract(r.estimatedTotal());
        boolean over = budget.signum() > 0 && remaining.signum() < 0;
        return new RequisitionBudgetView(r.department(), name, year, budget, committed, r.estimatedTotal(), remaining, over);
    }

    @Transactional(readOnly = true)
    List<RequisitionLineView> lines(UUID id) {
        return jdbc.sql("""
                SELECT l.id, l.line_no, l.description, l.quantity, l.unit, l.est_unit_price, l.item_id, i.code AS item_code
                FROM procurement.requisition_lines l LEFT JOIN inventory.items i ON i.id = l.item_id
                WHERE l.requisition_id = :id ORDER BY l.line_no
                """).param("id", id).query((rs, n) -> new RequisitionLineView(rs.getObject("id", UUID.class), rs.getInt("line_no"), rs.getString("description"),
                rs.getBigDecimal("quantity"), rs.getString("unit"), rs.getBigDecimal("est_unit_price"),
                Amounts.extend(rs.getBigDecimal("quantity"), rs.getBigDecimal("est_unit_price")), rs.getObject("item_id", UUID.class), rs.getString("item_code")))
                .list();
    }

    private RequisitionView render(Row r, CurrentUser me, boolean detail) {
        boolean mine = r.requesterId().equals(me.id());
        List<RequisitionLineView> lines = detail ? lines(r.id()) : List.of();
        RequisitionBudgetView budget = detail && me.has(Permission.PROCUREMENT_VIEW) ? budget(r) : null;
        UUID quoteRequest = null;
        List<PurchaseOrderRef> orders = List.of();
        if (detail) {
            quoteRequest = jdbc.sql("SELECT id FROM procurement.quote_requests WHERE requisition_id = :id ORDER BY created_at DESC LIMIT 1").param("id", r.id())
                    .query(UUID.class).optional().orElse(null);
            orders = jdbc.sql("SELECT id, po_no, status FROM procurement.orders WHERE requisition_id = :id ORDER BY created_at").param("id", r.id())
                    .query((rs, n) -> new PurchaseOrderRef(rs.getObject("id", UUID.class), rs.getString("po_no"), rs.getString("status"),
                            PurchaseRules.words(PurchaseRules.ORDER_WORDS, rs.getString("status")))).list();
        }
        return new RequisitionView(r.id(), r.reqNo(), r.department(), PurchaseRules.DEPARTMENTS.get(r.department()), r.category(),
                PurchaseRules.category(r.category()).label(), r.title(), r.reason(), r.neededBy(), r.urgency(), r.sourceType(), r.sourceRef(),
                r.estimatedTotal(), r.status(), PurchaseRules.words(PurchaseRules.REQUISITION_WORDS, r.status()), r.requesterId(), r.requesterName(),
                r.createdAt(), r.decidedName(), r.decidedAt(), r.decisionNote(), r.cancelReason(), mine, lines, budget, quoteRequest, orders);
    }

    private void requireStatus(Row r, String status) {
        if (!status.equals(r.status())) {
            throw new BusinessRuleException("WRONG_STATUS", r.reqNo() + " is \"" + PurchaseRules.words(PurchaseRules.REQUISITION_WORDS, r.status()).toLowerCase()
                    + "\", so it cannot be decided now.");
        }
    }

    private void decide(Row r, String status, CurrentUser gm, String note) {
        changed(jdbc.sql("""
                UPDATE procurement.requisitions SET status = :status, decided_by = :by, decided_name = :name, decided_at = :now, decision_note = :note,
                    version = version + 1, updated_at = :now WHERE id = :id AND status = 'SUBMITTED'
                """).param("status", status).param("by", gm.id()).param("name", gm.label()).param("now", clock.now()).param("note", note).param("id", r.id())
                .update(), r);
    }

    private void changed(int rows, Row r) {
        if (rows != 1) {
            throw new BusinessRuleException("WRONG_STATUS", r.reqNo() + " was just changed by someone else. Open it again.");
        }
    }

    private void tellRequester(Row r, String what, String body) {
        mail.to(r.requesterEmail(), r.reqNo() + " " + what, "Hello " + r.requesterName() + ",\n\n" + body + "\n\nGolden Cement procurement", "procurement_requisition",
                r.id(), "req-decision:" + r.id() + ":" + what + ":" + clock.now().toEpochSecond());
    }

    private void tellManagersUrgent(UUID id, String no, String title, String by, BigDecimal total, LocalDate neededBy) {
        mail.toGeneralManagers("Urgent requisition " + no + ": " + title, "Hello,\n\n" + by + " raised an urgent requisition, " + no + ": " + title
                + ".\nEstimated cost GHS " + Amounts.moneyText(total) + ", needed by " + neededBy + ".\n\nPlease open it on the Requisitions page to decide.\n\nGolden Cement procurement",
                "procurement_requisition", id, "req-urgent:" + id + ":" + clock.now().toEpochSecond());
    }

    private void insertLines(UUID id, List<Line> lines) {
        int n = 1;
        for (Line l : lines) {
            jdbc.sql("""
                    INSERT INTO procurement.requisition_lines (id, requisition_id, line_no, description, quantity, unit, est_unit_price, item_id)
                    VALUES (:id, :req, :n, :d, :q, :u, :p, :item)
                    """).param("id", Ids.newId()).param("req", id).param("n", n++).param("d", l.description).param("q", l.quantity).param("u", l.unit)
                    .param("p", l.price).param("item", l.itemId).update();
        }
    }

    record Line(String description, BigDecimal quantity, String unit, BigDecimal price, UUID itemId) {
    }

    record Checked(String title, String department, String category, String reason, LocalDate neededBy, String urgency, String sourceType,
                   String sourceRef, BigDecimal total, List<Line> lines) {
    }

    private Checked check(RequisitionInput in) {
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Fill in the requisition.");
        }
        LocalDate today = clock.today();
        String title = PurchaseRules.text(in.title(), 3, 200, "Give the requisition a title of 3 to 200 characters.");
        String department = Values.oneOf(in.department(), PurchaseRules.DEPARTMENTS.keySet(), "Choose the department.");
        String category = Values.oneOf(in.category(), PurchaseRules.CATEGORIES.stream().map(PurchaseRules.Category::code).toList(), "Choose the category.");
        String reason = PurchaseRules.text(in.reason(), 5, 1000, "Say why it is needed (5 to 1000 characters).");
        LocalDate neededBy = Values.day(in.neededBy(), today, today.plusYears(1), "Needed by must be today or a day within the next year.");
        String urgency = Values.oneOf(in.urgency(), PurchaseRules.URGENCIES, "Choose normal or urgent.");
        String sourceType = in.sourceType() == null || in.sourceType().isBlank() ? "OTHER"
                : Values.oneOf(in.sourceType(), PurchaseRules.SOURCES, "Choose where the need came from.");
        String sourceRef = OperationsAccess.text(in.sourceRef(), 60, "The reference");
        if (in.lines() == null || in.lines().isEmpty() || in.lines().size() > 30) {
            throw new BusinessRuleException("BAD_LINES", "Add between 1 and 30 items.");
        }
        List<Line> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (RequisitionLineInput l : in.lines()) {
            if (l == null) {
                throw new BusinessRuleException("BAD_LINES", "Fill in every item.");
            }
            String description = PurchaseRules.text(l.description(), 2, 200, "Describe each item in 2 to 200 characters.");
            BigDecimal quantity = Values.decimal(l.quantity(), new BigDecimal("0.001"), PurchaseRules.MAX_QUANTITY, 3, "Enter a quantity above zero (up to 3 decimals).");
            String unit = Values.oneOf(l.unit(), PurchaseRules.UNITS, "Choose the unit of each item.");
            BigDecimal price = Values.decimal(l.estUnitPrice(), new BigDecimal("0.01"), PurchaseRules.MAX_PRICE, 2, "Enter the estimated price in cedis above zero.");
            if (l.itemId() != null) {
                InventoryApi.Item item = inventory.item(l.itemId()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "That stock item was not found."));
                if (!item.active() || !List.of("RAW_MATERIAL", "PACKAGING", "SPARE").contains(item.kind())) {
                    throw new BusinessRuleException("BAD_ITEM", item.name() + " cannot be requisitioned. Choose an active raw material, packaging or spare part.");
                }
            }
            lines.add(new Line(description, quantity, unit, price, l.itemId()));
            total = total.add(Amounts.extend(quantity, price));
        }
        return new Checked(title, department, category, reason, neededBy, urgency, sourceType, sourceRef, Amounts.money(total), lines);
    }

    static int cap(Integer limit) {
        return limit == null ? 200 : Math.max(1, Math.min(LIST_MAX, limit));
    }
}
