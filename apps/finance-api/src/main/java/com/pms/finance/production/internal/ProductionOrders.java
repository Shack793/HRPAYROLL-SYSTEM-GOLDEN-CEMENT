package com.pms.finance.production.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.production.internal.BillsOfQuantities.BoqView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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

/**
 * Production orders. Planned from confirmed sales orders (never more than is still unplanned on them);
 * the warehouse issues material; output puts bags or tonnes into finished goods and consumes the raw
 * materials at the BOQ rate, which can't exceed what was issued; unused material is returned; closing
 * needs nothing left in production, or a loss the operations supervisor approves.
 */
@Service
@Transactional
public class ProductionOrders {

    private static final BigDecimal MAX_TONNES = new BigDecimal("5000");

    private static final String SELECT = """
            SELECT o.id, o.prod_no, o.product_sku, i.name AS product_name, i.uom, i.kg_per_unit, o.item_id, o.boq_id, b.version AS boq_version,
                   o.planned_tonnes, o.planned_for, o.status, o.output_qty, o.output_tonnes, o.note, o.loss_note, o.loss_requested_by,
                   o.loss_decided_name, o.loss_decided_at, o.cancel_reason, o.created_name, o.created_at, o.completed_at, o.closed_at, o.version
            FROM production.orders o JOIN inventory.items i ON i.id = o.item_id JOIN production.boqs b ON b.id = o.boq_id
            """;

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final BillsOfQuantities boqs;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final Json json;

    public ProductionOrders(JdbcClient jdbc, InventoryApi inventory, BillsOfQuantities boqs, NumberSeries numbers, AuditService audit,
                            FinanceClock clock, OperationsAccess access, Json json) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.boqs = boqs;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.json = json;
    }

    /* ================================================================ reading */

    /** Confirmed sales orders with tonnes not yet planned for production, by product. */
    @Transactional(readOnly = true)
    public List<DemandView> demand() {
        return jdbc.sql(DEMAND + " WHERE d.remaining > 0 ORDER BY d.scheduled_date NULLS LAST, d.order_no").query(DemandView.class).list();
    }

    private static final String DEMAND = """
            SELECT * FROM (
              SELECT o.id AS sales_order_id, o.order_no, o.status, o.scheduled_date, c.name AS customer_name, l.sku,
                     min(l.description) AS description, sum(l.tonnes) AS tonnes,
                     coalesce((SELECT sum(x.tonnes) FROM production.order_demands x JOIN production.orders p ON p.id = x.order_id
                               WHERE x.sales_order_id = o.id AND p.product_sku = l.sku AND p.status <> 'CANCELLED'), 0) AS planned,
                     sum(l.tonnes) - coalesce((SELECT sum(x.tonnes) FROM production.order_demands x JOIN production.orders p ON p.id = x.order_id
                               WHERE x.sales_order_id = o.id AND p.product_sku = l.sku AND p.status <> 'CANCELLED'), 0) AS remaining
              FROM sales.orders o
              JOIN customers.customers c ON c.id = o.customer_id
              JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
              WHERE o.status IN ('CONFIRMED','LOADING')
              GROUP BY o.id, c.name, l.sku
            ) d""";

    @Transactional(readOnly = true)
    public List<ProductionOrderView> list(String status) {
        String st = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.strip().toUpperCase(Locale.ROOT);
        boolean open = "OPEN".equals(st);
        return jdbc.sql(SELECT + """
                 WHERE (CAST(:st AS text) IS NULL OR :open OR o.status = :st)
                   AND (NOT :open OR o.status IN ('PLANNED','IN_PROGRESS','COMPLETED','CLOSING'))
                 ORDER BY o.status IN ('CLOSED','CANCELLED'), o.planned_for DESC, o.prod_no DESC LIMIT 300""")
                .param("st", open ? null : st).param("open", open).query(ProductionOrderView.class).list();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        ProductionOrderView o = get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", o);
        out.put("materials", materials(id, o.plannedTonnes()));
        out.put("demands", jdbc.sql("""
                SELECT sales_order_id, sales_order_no, customer_name, tonnes FROM production.order_demands WHERE order_id = :o ORDER BY sales_order_no
                """).param("o", id).query().listOfRows());
        out.put("transactions", jdbc.sql("""
                SELECT id, kind, occurred_at, quantity, tonnes, lines::text AS lines, note, actor_name FROM production.transactions
                WHERE order_id = :o ORDER BY recorded_at
                """).param("o", id).query().listOfRows().stream().map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>(r);
                    m.put("lines", json.readList((String) r.get("lines")));
                    return m;
                }).toList());
        return out;
    }

    @Transactional(readOnly = true)
    public ProductionOrderView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = :id").param("id", id).query(ProductionOrderView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Production order", id));
    }

    List<MaterialView> materials(UUID orderId, BigDecimal plannedTonnes) {
        return jdbc.sql("""
                SELECT m.item_id, i.code AS item_code, i.name AS item_name, i.uom, m.qty_per_tonne, m.allowance_pct,
                       m.issued, m.consumed, m.returned, m.lost, m.issued - m.consumed - m.returned - m.lost AS remaining
                FROM production.order_materials m JOIN inventory.items i ON i.id = m.item_id WHERE m.order_id = :o
                ORDER BY CASE i.kind WHEN 'RAW_MATERIAL' THEN 0 ELSE 1 END, i.name
                """).param("o", orderId).query(MaterialRow.class).list().stream()
                .map(r -> new MaterialView(r.itemId(), r.itemCode(), r.itemName(), r.uom(), r.qtyPerTonne(), r.allowancePct(),
                        required(r.uom(), plannedTonnes, r.qtyPerTonne(), r.allowancePct()), r.issued(), r.consumed(), r.returned(), r.lost(),
                        r.remaining()))
                .toList();
    }

    /* ================================================================ planning */

    public ProductionOrderView plan(PlanInput in) {
        String sku = in.productSku() == null ? "" : in.productSku().strip();
        InventoryApi.Item product = inventory.finishedGood(sku).filter(InventoryApi.Item::active)
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT", "Set up " + (sku.isEmpty() ? "the product" : sku) + " as a finished good first."));
        BoqView boq = boqs.active(sku).orElseThrow(() -> new BusinessRuleException("NO_BOQ",
                "No approved bill of quantities for " + product.name() + ". The operations supervisor approves one first."));
        BigDecimal tonnes = OperationsAccess.positive(in.plannedTonnes(), MAX_TONNES, "Enter the tonnes to make (up to 5,000).");
        LocalDate day = in.plannedFor() != null ? in.plannedFor() : clock.today();
        if (day.isBefore(clock.today().minusDays(7)) || day.isAfter(clock.today().plusDays(90))) {
            throw new BusinessRuleException("BAD_DATE", "Plan production for a day from a week ago to three months ahead.");
        }
        List<PlanInput.Demand> demands = in.demands() == null ? List.of() : in.demands();
        Set<UUID> seen = new HashSet<>();
        BigDecimal allocated = BigDecimal.ZERO;
        List<DemandView> chosen = new ArrayList<>();
        for (PlanInput.Demand d : demands) {
            if (d.salesOrderId() == null || !seen.add(d.salesOrderId())) {
                throw new BusinessRuleException("BAD_DEMAND", "Each confirmed order can be listed once.");
            }
            BigDecimal want = OperationsAccess.positive(d.tonnes(), MAX_TONNES, "Enter the tonnes for each order.");
            // One planner at a time per sales order, so two plans can't both take the same unplanned tonnes.
            jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('production-demand:' || :id))) x")
                    .param("id", d.salesOrderId().toString()).query(Integer.class).single();
            DemandView open = jdbc.sql(DEMAND + " WHERE d.sales_order_id = :o AND d.sku = :s").param("o", d.salesOrderId()).param("s", sku)
                    .query(DemandView.class).optional()
                    .orElseThrow(() -> new BusinessRuleException("NOT_CONFIRMED", "That order is not a confirmed order for " + product.name() + "."));
            if (want.compareTo(open.remaining()) > 0) {
                throw new BusinessRuleException("OVER_PLANNED", "Order " + open.orderNo() + " has " + Amounts.quantityText(open.remaining())
                        + " t of " + product.name() + " still to plan.");
            }
            allocated = allocated.add(want);
            chosen.add(new DemandView(open.salesOrderId(), open.orderNo(), open.status(), open.scheduledDate(), open.customerName(), sku,
                    open.description(), open.tonnes(), open.planned(), want));
        }
        if (allocated.compareTo(tonnes) > 0) {
            throw new BusinessRuleException("PLAN_TOO_SMALL", "The orders need " + Amounts.quantityText(allocated)
                    + " t: plan at least that much.");
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO production.orders (id, prod_no, product_sku, item_id, boq_id, planned_tonnes, planned_for, note, created_by, created_name)
                VALUES (:id, :no, :sku, :item, :boq, :t, :day, :note, :by, :name)
                """).param("id", id).param("no", numbers.next("PRD", day.getYear())).param("sku", sku).param("item", product.id())
                .param("boq", boq.id()).param("t", tonnes).param("day", day).param("note", OperationsAccess.text(in.note(), 500, "The note"))
                .param("by", u.id()).param("name", u.label()).update();
        for (BillsOfQuantities.BoqLineView l : boq.lines()) {
            jdbc.sql("""
                    INSERT INTO production.order_materials (order_id, item_id, qty_per_tonne, allowance_pct) VALUES (:o, :i, :q, :a)
                    """).param("o", id).param("i", l.itemId()).param("q", l.qtyPerTonne()).param("a", l.allowancePct()).update();
        }
        for (DemandView d : chosen) {
            jdbc.sql("""
                    INSERT INTO production.order_demands (order_id, sales_order_id, sales_order_no, customer_name, tonnes)
                    VALUES (:o, :so, :no, :c, :t)
                    """).param("o", id).param("so", d.salesOrderId()).param("no", d.orderNo()).param("c", d.customerName())
                    .param("t", d.remaining()).update();
        }
        ProductionOrderView created = get(id);
        audit.record("production.order_planned", "production_order", id, null, Map.of("prodNo", created.prodNo(), "product", sku,
                "tonnes", tonnes, "orders", chosen.stream().map(DemandView::orderNo).toList()));
        return created;
    }

    /* ================================================================ the warehouse issues and takes back */

    public Map<String, Object> issue(UUID id, MaterialsInput in) {
        ProductionOrderView o = lock(id);
        if (!Set.of("PLANNED", "IN_PROGRESS").contains(o.status())) {
            throw new BusinessRuleException("NOT_RUNNING", o.prodNo() + " is " + label(o.status()) + ": nothing more is issued to it.");
        }
        Map<UUID, MaterialView> materials = byItem(id, o.plannedTonnes());
        List<Posting.Line> legs = new ArrayList<>();
        List<Map<String, Object>> lines = new ArrayList<>();
        for (MaterialsInput.MaterialLine l : lines(in)) {
            MaterialView m = material(materials, l.itemId(), o.prodNo());
            BigDecimal qty = quantity(l.quantity(), m, "issue");
            legs.add(new Posting.Line(m.itemId(), InventoryApi.RAW_MATERIALS, qty.negate()));
            legs.add(new Posting.Line(m.itemId(), InventoryApi.PRODUCTION, qty));
            jdbc.sql("UPDATE production.order_materials SET issued = issued + :q WHERE order_id = :o AND item_id = :i")
                    .param("q", qty).param("o", id).param("i", m.itemId()).update();
            lines.add(Map.of("item", m.itemCode(), "name", m.itemName(), "quantity", qty, "uom", m.uom()));
        }
        UUID tx = transaction(id, "ISSUE", null, null, lines, in.note());
        inventory.post(new Posting("ISSUE", "PRODUCTION", tx, o.prodNo(), clock.now(), "Issued to " + o.prodNo(), legs));
        if ("PLANNED".equals(o.status())) {
            move(o, "IN_PROGRESS");
        }
        audit.record("production.material_issued", "production_order", id, null, Map.of("lines", lines));
        return detail(id);
    }

    /** Material issued but not used goes back to the warehouse. */
    public Map<String, Object> returnUnused(UUID id, MaterialsInput in) {
        ProductionOrderView o = lock(id);
        if (!Set.of("IN_PROGRESS", "COMPLETED").contains(o.status())) {
            throw new BusinessRuleException("NOT_RUNNING", "Nothing can be returned on " + o.prodNo() + " now: it is " + label(o.status()) + ".");
        }
        Map<UUID, MaterialView> materials = byItem(id, o.plannedTonnes());
        List<Posting.Line> legs = new ArrayList<>();
        List<Map<String, Object>> lines = new ArrayList<>();
        for (MaterialsInput.MaterialLine l : lines(in)) {
            MaterialView m = material(materials, l.itemId(), o.prodNo());
            BigDecimal qty = quantity(l.quantity(), m, "return");
            if (qty.compareTo(m.remaining()) > 0) {
                throw new BusinessRuleException("MORE_THAN_LEFT", "Only " + plain(m.remaining()) + " " + unit(m.uom()) + " of " + m.itemName()
                        + " is left unused on " + o.prodNo() + ".");
            }
            legs.add(new Posting.Line(m.itemId(), InventoryApi.PRODUCTION, qty.negate()));
            legs.add(new Posting.Line(m.itemId(), InventoryApi.RAW_MATERIALS, qty));
            jdbc.sql("UPDATE production.order_materials SET returned = returned + :q WHERE order_id = :o AND item_id = :i")
                    .param("q", qty).param("o", id).param("i", m.itemId()).update();
            lines.add(Map.of("item", m.itemCode(), "name", m.itemName(), "quantity", qty, "uom", m.uom()));
        }
        UUID tx = transaction(id, "RETURN", null, null, lines, in.note());
        inventory.post(new Posting("RETURN", "PRODUCTION", tx, o.prodNo(), clock.now(), "Unused, back from " + o.prodNo(), legs));
        audit.record("production.material_returned", "production_order", id, null, Map.of("lines", lines));
        return detail(id);
    }

    /* ================================================================ output */

    /** Bags (or bulk tonnes) made: into finished goods, and the raw materials they took come off what was issued. */
    public Map<String, Object> output(UUID id, OutputInput in) {
        ProductionOrderView o = lock(id);
        if (!"IN_PROGRESS".equals(o.status())) {
            throw new BusinessRuleException("NOT_RUNNING", "Output is recorded while production is in progress; " + o.prodNo() + " is "
                    + label(o.status()) + ".");
        }
        boolean bags = "BAG".equals(o.uom());
        BigDecimal qty = in.quantity();
        if (qty == null || qty.signum() <= 0 || qty.compareTo(bags ? new BigDecimal("200000") : MAX_TONNES) > 0
                || qty.stripTrailingZeros().scale() > (bags ? 0 : 3)) {
            throw new BusinessRuleException("BAD_QUANTITY", bags ? "Enter the number of bags made." : "Enter the tonnes made, to three decimals.");
        }
        BigDecimal tonnes = bags ? qty.multiply(o.kgPerUnit()).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP) : qty;
        List<Posting.Line> used = new ArrayList<>();
        List<Map<String, Object>> lines = new ArrayList<>();
        for (MaterialView m : materials(id, o.plannedTonnes())) {
            BigDecimal c = consumption(m.uom(), tonnes, m.qtyPerTonne());
            if (c.signum() == 0) {
                continue;
            }
            if (c.compareTo(m.remaining()) > 0) {
                throw new BusinessRuleException("ISSUE_MORE", "Issue more " + m.itemName() + " first: this output takes " + plain(c) + " "
                        + unit(m.uom()) + ", and " + plain(m.remaining()) + " is left of what was issued to " + o.prodNo() + ".");
            }
            used.add(new Posting.Line(m.itemId(), InventoryApi.PRODUCTION, c.negate()));
            jdbc.sql("UPDATE production.order_materials SET consumed = consumed + :q WHERE order_id = :o AND item_id = :i")
                    .param("q", c).param("o", id).param("i", m.itemId()).update();
            lines.add(Map.of("item", m.itemCode(), "name", m.itemName(), "quantity", c, "uom", m.uom()));
        }
        UUID tx = transaction(id, "OUTPUT", qty, tonnes, lines, in.note());
        OffsetDateTime now = clock.now();
        inventory.post(new Posting("OUTPUT", "PRODUCTION", tx, o.prodNo(), now, "Made on " + o.prodNo(),
                List.of(new Posting.Line(o.itemId(), InventoryApi.FINISHED_GOODS, qty))));
        inventory.post(new Posting("CONSUMPTION", "PRODUCTION", tx, o.prodNo(), now, "Used for " + plain(tonnes) + " t on " + o.prodNo(), used));
        jdbc.sql("""
                UPDATE production.orders SET output_qty = output_qty + :q, output_tonnes = output_tonnes + :t, version = version + 1,
                    updated_at = now() WHERE id = :id
                """).param("q", qty).param("t", tonnes).param("id", id).update();
        audit.record("production.output_recorded", "production_order", id, null, Map.of("quantity", qty, "tonnes", tonnes, "consumed", lines));
        return detail(id);
    }

    public ProductionOrderView complete(UUID id) {
        ProductionOrderView o = lock(id);
        if (!"IN_PROGRESS".equals(o.status())) {
            throw new BusinessRuleException("NOT_RUNNING", o.prodNo() + " is " + label(o.status()) + ".");
        }
        if (o.outputQty().signum() == 0) {
            throw new BusinessRuleException("NO_OUTPUT", "Record what was made before finishing " + o.prodNo() + ", or cancel it.");
        }
        jdbc.sql("UPDATE production.orders SET status = 'COMPLETED', completed_at = now(), version = version + 1, updated_at = now() WHERE id = :id")
                .param("id", id).update();
        audit.record("production.order_completed", "production_order", id, Map.of("status", "IN_PROGRESS"), Map.of("status", "COMPLETED"));
        return get(id);
    }

    /* ================================================================ closing */

    /**
     * Closes a finished order. With nothing left in production it closes at once; whatever is left and not
     * returned is a loss, which needs a note and the operations supervisor's approval.
     */
    public ProductionOrderView close(UUID id, String lossNote) {
        ProductionOrderView o = lock(id);
        if (!"COMPLETED".equals(o.status())) {
            throw new BusinessRuleException("NOT_COMPLETED", "Finish production on " + o.prodNo() + " before closing it.");
        }
        List<MaterialView> left = materials(id, o.plannedTonnes()).stream().filter(m -> m.remaining().signum() > 0).toList();
        if (left.isEmpty()) {
            jdbc.sql("UPDATE production.orders SET status = 'CLOSED', closed_at = now(), version = version + 1, updated_at = now() WHERE id = :id")
                    .param("id", id).update();
            audit.record("production.order_closed", "production_order", id, Map.of("status", "COMPLETED"), Map.of("status", "CLOSED"));
            return get(id);
        }
        String note = OperationsAccess.text(lossNote, 500, "The note");
        if (note == null || note.length() < 3) {
            throw new BusinessRuleException("RETURN_OR_EXPLAIN", "Still in production: " + left.stream().map(m -> plain(m.remaining()) + " "
                    + unit(m.uom()) + " of " + m.itemName()).reduce((a, b) -> a + ", " + b).orElse("")
                    + ". Return it to the warehouse, or explain the loss for the supervisor.");
        }
        jdbc.sql("""
                UPDATE production.orders SET status = 'CLOSING', loss_note = :n, loss_requested_by = :by, version = version + 1, updated_at = now()
                WHERE id = :id
                """).param("n", note).param("by", access.user().id()).param("id", id).update();
        audit.record("production.loss_requested", "production_order", id, null, Map.of("note", note, "left",
                left.stream().map(m -> Map.of("item", m.itemCode(), "quantity", m.remaining())).toList()));
        return get(id);
    }

    public ProductionOrderView decideLoss(UUID id, boolean approve, String note) {
        ProductionOrderView o = lock(id);
        if (!"CLOSING".equals(o.status())) {
            throw new BusinessRuleException("NOT_CLOSING", o.prodNo() + " has no loss waiting for a decision.");
        }
        CurrentUser u = access.approver(o.lossRequestedBy());
        String why = OperationsAccess.text(note, 500, "The note");
        if (!approve) {
            if (why == null) {
                throw new BusinessRuleException("NOTE_REQUIRED", "Say why the loss is declined.");
            }
            jdbc.sql("""
                    UPDATE production.orders SET status = 'COMPLETED', loss_note = NULL, loss_requested_by = NULL, version = version + 1,
                        updated_at = now() WHERE id = :id
                    """).param("id", id).update();
            audit.record("production.loss_rejected", "production_order", id, Map.of("loss", o.lossNote()), Map.of("note", why));
            return get(id);
        }
        List<MaterialView> left = materials(id, o.plannedTonnes()).stream().filter(m -> m.remaining().signum() > 0).toList();
        List<Map<String, Object>> lines = left.stream().map(m -> Map.<String, Object>of("item", m.itemCode(), "name", m.itemName(),
                "quantity", m.remaining(), "uom", m.uom())).toList();
        UUID tx = transaction(id, "LOSS", null, null, lines, o.lossNote());
        inventory.post(new Posting("LOSS", "PRODUCTION", tx, o.prodNo(), clock.now(), "Loss on " + o.prodNo() + ": " + o.lossNote(),
                left.stream().map(m -> new Posting.Line(m.itemId(), InventoryApi.PRODUCTION, m.remaining().negate())).toList()));
        for (MaterialView m : left) {
            jdbc.sql("UPDATE production.order_materials SET lost = lost + :q WHERE order_id = :o AND item_id = :i")
                    .param("q", m.remaining()).param("o", id).param("i", m.itemId()).update();
        }
        jdbc.sql("""
                UPDATE production.orders SET status = 'CLOSED', closed_at = now(), loss_decided_by = :by, loss_decided_name = :name,
                    loss_decided_at = now(), version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("id", id).update();
        audit.record("production.loss_approved", "production_order", id, null, Map.of("lines", lines, "note", String.valueOf(why)));
        return get(id);
    }

    public ProductionOrderView cancel(UUID id, String reason) {
        ProductionOrderView o = lock(id);
        if (!Set.of("PLANNED", "IN_PROGRESS").contains(o.status())) {
            throw new BusinessRuleException("NOT_CANCELLABLE", o.prodNo() + " is " + label(o.status()) + " and can't be cancelled.");
        }
        if (o.outputQty().signum() > 0) {
            throw new BusinessRuleException("HAS_OUTPUT", "Output was recorded on " + o.prodNo() + ": finish and close it instead.");
        }
        boolean holding = materials(id, o.plannedTonnes()).stream().anyMatch(m -> m.remaining().signum() > 0);
        if (holding) {
            throw new BusinessRuleException("RETURN_FIRST", "Return the material issued to " + o.prodNo() + " first.");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why production is cancelled.");
        jdbc.sql("""
                UPDATE production.orders SET status = 'CANCELLED', cancel_reason = :r, version = version + 1, updated_at = now() WHERE id = :id
                """).param("r", why).param("id", id).update();
        audit.record("production.order_cancelled", "production_order", id, Map.of("status", o.status()), Map.of("status", "CANCELLED", "reason", why));
        return get(id);
    }

    /* ================================================================ summary */

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String status : List.of("planned", "in_progress", "completed", "closing")) {
            out.put(status, 0L); // every status is in the answer, even with no orders
        }
        jdbc.sql("SELECT status, count(*) AS n FROM production.orders WHERE status IN ('PLANNED','IN_PROGRESS','COMPLETED','CLOSING') GROUP BY status")
                .query().listOfRows().forEach(r -> out.put(((String) r.get("status")).toLowerCase(Locale.ROOT), r.get("n")));
        out.put("pendingBoqs", jdbc.sql("SELECT count(*) FROM production.boqs WHERE status = 'SUBMITTED'").query(Long.class).single());
        out.put("toPlanTonnes", jdbc.sql("SELECT coalesce(sum(remaining), 0) FROM (" + DEMAND + ") x WHERE remaining > 0")
                .query(BigDecimal.class).single());
        out.put("madeToday", jdbc.sql("""
                SELECT o.product_sku, i.name, i.uom, sum(t.quantity) AS quantity, sum(t.tonnes) AS tonnes
                FROM production.transactions t JOIN production.orders o ON o.id = t.order_id JOIN inventory.items i ON i.id = o.item_id
                WHERE t.kind = 'OUTPUT' AND t.occurred_at >= :from GROUP BY o.product_sku, i.name, i.uom ORDER BY i.name
                """).param("from", clock.today().atStartOfDay(clock.zone()).toOffsetDateTime()).query().listOfRows());
        return out;
    }

    /* ================================================================ helpers */

    private UUID transaction(UUID orderId, String kind, BigDecimal quantity, BigDecimal tonnes, List<Map<String, Object>> lines, String note) {
        CurrentUser u = access.user();
        UUID tx = Ids.newId();
        jdbc.sql("""
                INSERT INTO production.transactions (id, order_id, kind, occurred_at, quantity, tonnes, lines, note, actor_id, actor_name)
                VALUES (:id, :o, :k, :at, :q, :t, CAST(:lines AS jsonb), :note, :by, :name)
                """).param("id", tx).param("o", orderId).param("k", kind).param("at", clock.now()).param("q", quantity).param("t", tonnes)
                .param("lines", json.write(lines)).param("note", OperationsAccess.text(note, 500, "The note")).param("by", u.id())
                .param("name", u.label()).update();
        return tx;
    }

    private void move(ProductionOrderView o, String to) {
        jdbc.sql("UPDATE production.orders SET status = :to, version = version + 1, updated_at = now() WHERE id = :id")
                .param("to", to).param("id", o.id()).update();
    }

    private Map<UUID, MaterialView> byItem(UUID orderId, BigDecimal plannedTonnes) {
        Map<UUID, MaterialView> out = new LinkedHashMap<>();
        materials(orderId, plannedTonnes).forEach(m -> out.put(m.itemId(), m));
        return out;
    }

    private static List<MaterialsInput.MaterialLine> lines(MaterialsInput in) {
        if (in == null || in.lines() == null || in.lines().stream().noneMatch(l -> l.quantity() != null && l.quantity().signum() > 0)) {
            throw new BusinessRuleException("NOTHING_ENTERED", "Enter at least one quantity.");
        }
        Set<UUID> seen = new HashSet<>();
        for (MaterialsInput.MaterialLine l : in.lines()) {
            if (l.itemId() == null || !seen.add(l.itemId())) {
                throw new BusinessRuleException("DUPLICATE_LINE", "Each material can be listed once.");
            }
        }
        return in.lines().stream().filter(l -> l.quantity() != null && l.quantity().signum() > 0).toList();
    }

    private static MaterialView material(Map<UUID, MaterialView> materials, UUID itemId, String prodNo) {
        MaterialView m = materials.get(itemId);
        if (m == null) {
            throw new BusinessRuleException("NOT_ON_BOQ", "That material is not on the bill of quantities for " + prodNo + ".");
        }
        return m;
    }

    private static BigDecimal quantity(BigDecimal qty, MaterialView m, String doing) {
        boolean whole = !"TONNE".equals(m.uom());
        if (qty.compareTo(new BigDecimal("1000000")) > 0 || qty.stripTrailingZeros().scale() > (whole ? 0 : 3)) {
            throw new BusinessRuleException("BAD_QUANTITY", "Enter the " + m.itemName() + " to " + doing + " in "
                    + (whole ? "whole " + unit(m.uom()) : "tonnes, to three decimals") + ".");
        }
        return qty;
    }

    /** What the BOQ takes for {@code tonnes}: tonnes to three decimals, paper bags in whole pieces. */
    static BigDecimal consumption(String uom, BigDecimal tonnes, BigDecimal perTonne) {
        return tonnes.multiply(perTonne).setScale("TONNE".equals(uom) ? 3 : 0, RoundingMode.HALF_UP);
    }

    /** What to issue for the plan: the BOQ rate plus its handling allowance. */
    static BigDecimal required(String uom, BigDecimal plannedTonnes, BigDecimal perTonne, BigDecimal allowancePct) {
        BigDecimal base = plannedTonnes.multiply(perTonne).multiply(BigDecimal.ONE.add(allowancePct.movePointLeft(2)));
        return base.setScale("TONNE".equals(uom) ? 3 : 0, RoundingMode.CEILING);
    }

    private ProductionOrderView lock(UUID id) {
        jdbc.sql("SELECT id FROM production.orders WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Production order", id));
        return get(id);
    }

    private static String plain(BigDecimal v) {
        return Amounts.quantityText(v);
    }

    private static String unit(String uom) {
        return switch (uom) {
            case "TONNE" -> "t";
            case "BAG" -> "bags";
            default -> "pieces";
        };
    }

    static String label(String status) {
        return status == null ? "" : status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /* ================================================================ shapes */

    public record PlanInput(String productSku, BigDecimal plannedTonnes, LocalDate plannedFor, String note, List<Demand> demands) {

        public record Demand(UUID salesOrderId, BigDecimal tonnes) {
        }
    }

    public record MaterialsInput(String note, List<MaterialLine> lines) {

        public record MaterialLine(UUID itemId, BigDecimal quantity) {
        }
    }

    public record OutputInput(BigDecimal quantity, String note) {
    }

    public record DemandView(UUID salesOrderId, String orderNo, String status, LocalDate scheduledDate, String customerName, String sku,
                             String description, BigDecimal tonnes, BigDecimal planned, BigDecimal remaining) {
    }

    public record ProductionOrderView(UUID id, String prodNo, String productSku, String productName, String uom, BigDecimal kgPerUnit, UUID itemId,
                            UUID boqId, int boqVersion, BigDecimal plannedTonnes, LocalDate plannedFor, String status, BigDecimal outputQty,
                            BigDecimal outputTonnes, String note, String lossNote, String lossRequestedBy, String lossDecidedName,
                            OffsetDateTime lossDecidedAt, String cancelReason, String createdName, OffsetDateTime createdAt,
                            OffsetDateTime completedAt, OffsetDateTime closedAt, int version) {
    }

    record MaterialRow(UUID itemId, String itemCode, String itemName, String uom, BigDecimal qtyPerTonne, BigDecimal allowancePct,
                       BigDecimal issued, BigDecimal consumed, BigDecimal returned, BigDecimal lost, BigDecimal remaining) {
    }

    public record MaterialView(UUID itemId, String itemCode, String itemName, String uom, BigDecimal qtyPerTonne, BigDecimal allowancePct,
                               BigDecimal required, BigDecimal issued, BigDecimal consumed, BigDecimal returned, BigDecimal lost,
                               BigDecimal remaining) {
    }

}
