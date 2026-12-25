package com.pms.finance.production.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bills of quantities: what one tonne of a product takes. Drafted by the finished-goods officer,
 * approved by the operations supervisor; a submitted BOQ never changes, a new version replaces it.
 */
@Service
@Transactional
public class BillsOfQuantities {

    private static final BigDecimal RAW_MIN = new BigDecimal("0.90");
    private static final BigDecimal RAW_MAX = new BigDecimal("1.10");

    private static final String SELECT = """
            SELECT b.id, b.product_sku, coalesce(p.name, b.product_sku) AS product_name, b.version, b.status, b.note, b.created_by,
                   b.created_name, b.created_at, b.submitted_at, b.decided_name, b.decided_at, b.decision_note, b.retired_at
            FROM production.boqs b LEFT JOIN pricing.products p ON p.sku = b.product_sku
            """;

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final AuditService audit;
    private final OperationsAccess access;

    public BillsOfQuantities(JdbcClient jdbc, InventoryApi inventory, AuditService audit, OperationsAccess access) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.audit = audit;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public List<BoqView> list(String sku) {
        return jdbc.sql(SELECT + """
                 WHERE (CAST(:sku AS text) IS NULL OR b.product_sku = :sku)
                 ORDER BY b.product_sku, CASE b.status WHEN 'ACTIVE' THEN 0 WHEN 'SUBMITTED' THEN 1 WHEN 'DRAFT' THEN 2 ELSE 3 END, b.version DESC""")
                .param("sku", sku == null || sku.isBlank() ? null : sku.strip()).query(Head.class).list().stream().map(this::withLines).toList();
    }

    @Transactional(readOnly = true)
    public BoqView get(UUID id) {
        return withLines(jdbc.sql(SELECT + " WHERE b.id = :id").param("id", id).query(Head.class).optional()
                .orElseThrow(() -> NotFoundException.of("Bill of quantities", id)));
    }

    @Transactional(readOnly = true)
    public Optional<BoqView> active(String sku) {
        return jdbc.sql(SELECT + " WHERE b.product_sku = :sku AND b.status = 'ACTIVE'").param("sku", sku).query(Head.class).optional()
                .map(this::withLines);
    }

    public BoqView draft(BoqInput in) {
        InventoryApi.Item product = product(in.productSku());
        List<ValidLine> lines = validLines(product, in.lines());
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        int version = jdbc.sql("SELECT coalesce(max(version), 0) + 1 FROM production.boqs WHERE product_sku = :s").param("s", product.sku())
                .query(Integer.class).single();
        jdbc.sql("""
                INSERT INTO production.boqs (id, product_sku, version, status, note, created_by, created_name)
                VALUES (:id, :sku, :v, 'DRAFT', :note, :by, :name)
                """).param("id", id).param("sku", product.sku()).param("v", version).param("note", OperationsAccess.text(in.note(), 500, "The note"))
                .param("by", u.id()).param("name", u.label()).update();
        insertLines(id, lines);
        BoqView created = get(id);
        audit.record("production.boq_drafted", "boq", id, null, created);
        return created;
    }

    public BoqView update(UUID id, BoqInput in) {
        BoqView before = lock(id);
        if (!"DRAFT".equals(before.status())) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft can change. Start a new version instead.");
        }
        List<ValidLine> lines = validLines(product(before.productSku()), in.lines());
        jdbc.sql("DELETE FROM production.boq_lines WHERE boq_id = :id").param("id", id).update();
        insertLines(id, lines);
        jdbc.sql("UPDATE production.boqs SET note = :note WHERE id = :id").param("note", OperationsAccess.text(in.note(), 500, "The note"))
                .param("id", id).update();
        BoqView after = get(id);
        audit.record("production.boq_changed", "boq", id, before, after);
        return after;
    }

    public BoqView submit(UUID id) {
        BoqView b = lock(id);
        if (!"DRAFT".equals(b.status())) {
            throw new BusinessRuleException("NOT_DRAFT", "Version " + b.version() + " was already submitted.");
        }
        jdbc.sql("UPDATE production.boqs SET status = 'SUBMITTED', submitted_at = now() WHERE id = :id").param("id", id).update();
        audit.record("production.boq_submitted", "boq", id, Map.of("status", "DRAFT"), Map.of("status", "SUBMITTED"));
        return get(id);
    }

    /** Approving makes it the one in use for the product; the version it replaces is retired. */
    public BoqView decide(UUID id, boolean approve, String note) {
        BoqView b = lock(id);
        if (!"SUBMITTED".equals(b.status())) {
            throw new BusinessRuleException("NOT_SUBMITTED", "This bill of quantities isn't waiting for a decision.");
        }
        String createdBy = jdbc.sql("SELECT created_by FROM production.boqs WHERE id = :id").param("id", id).query(String.class).single();
        CurrentUser u = access.approver(createdBy);
        String why = OperationsAccess.text(note, 500, "The note");
        if (!approve && why == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why it is declined.");
        }
        if (approve) {
            jdbc.sql("UPDATE production.boqs SET status = 'RETIRED', retired_at = now() WHERE product_sku = :s AND status = 'ACTIVE'")
                    .param("s", b.productSku()).update();
        }
        jdbc.sql("""
                UPDATE production.boqs SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note
                WHERE id = :id
                """).param("st", approve ? "ACTIVE" : "REJECTED").param("by", u.id()).param("name", u.label()).param("note", why)
                .param("id", id).update();
        BoqView after = get(id);
        audit.record(approve ? "production.boq_approved" : "production.boq_rejected", "boq", id, Map.of("status", "SUBMITTED"),
                Map.of("status", after.status()));
        return after;
    }

    public void discard(UUID id) {
        BoqView b = lock(id);
        if (!"DRAFT".equals(b.status())) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft can be discarded.");
        }
        jdbc.sql("DELETE FROM production.boq_lines WHERE boq_id = :id").param("id", id).update();
        jdbc.sql("DELETE FROM production.boqs WHERE id = :id").param("id", id).update();
        audit.record("production.boq_discarded", "boq", id, b, null);
    }

    /* ================================================================ rules */

    private InventoryApi.Item product(String sku) {
        String s = sku == null ? "" : sku.strip();
        return inventory.finishedGood(s).filter(InventoryApi.Item::active)
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT", "Set up " + (s.isEmpty() ? "the product" : s)
                        + " as a finished good in the warehouse first."));
    }

    private List<ValidLine> validLines(InventoryApi.Item product, List<BoqInput.BoqLine> in) {
        if (in == null || in.isEmpty()) {
            throw new BusinessRuleException("LINES_REQUIRED", "List the materials one tonne of " + product.name() + " takes.");
        }
        Set<UUID> seen = new HashSet<>();
        BigDecimal raw = BigDecimal.ZERO;
        BigDecimal sacks = BigDecimal.ZERO;
        List<ValidLine> out = new java.util.ArrayList<>();
        for (BoqInput.BoqLine l : in) {
            InventoryApi.Item item = l.itemId() == null ? null : inventory.item(l.itemId()).orElse(null);
            if (item == null || !item.active() || "FINISHED_GOOD".equals(item.kind())) {
                throw new BusinessRuleException("BAD_MATERIAL", "Each line must be an active raw material or packaging.");
            }
            if (!seen.add(item.id())) {
                throw new BusinessRuleException("DUPLICATE_LINE", item.name() + " is listed twice.");
            }
            BigDecimal qty = l.qtyPerTonne();
            if (qty == null || qty.signum() <= 0 || qty.compareTo(new BigDecimal("100")) > 0 || qty.stripTrailingZeros().scale() > 6) {
                throw new BusinessRuleException("BAD_QUANTITY", "Enter how much " + item.name() + " one tonne takes ("
                        + ("TONNE".equals(item.uom()) ? "in tonnes, for example 0.735" : "in pieces, for example 20") + ").");
            }
            BigDecimal allowance = l.allowancePct() == null ? BigDecimal.ZERO : l.allowancePct();
            if (allowance.signum() < 0 || allowance.compareTo(new BigDecimal("20")) > 0 || allowance.stripTrailingZeros().scale() > 2) {
                throw new BusinessRuleException("BAD_ALLOWANCE", "The handling allowance is a percentage from 0 to 20.");
            }
            if ("RAW_MATERIAL".equals(item.kind())) {
                raw = raw.add(qty);
            } else {
                sacks = sacks.add(qty);
            }
            out.add(new ValidLine(item.id(), qty, allowance));
        }
        if (raw.compareTo(RAW_MIN) < 0 || raw.compareTo(RAW_MAX) > 0) {
            throw new BusinessRuleException("MASS_BALANCE", "The raw materials add up to " + raw.stripTrailingZeros().toPlainString()
                    + " t per tonne. A tonne of cement takes about 1 t (between 0.90 and 1.10): check for a typing error.");
        }
        if ("BAG".equals(product.uom())) {
            BigDecimal bagsPerTonne = new BigDecimal("1000").divide(product.kgPerUnit(), 3, RoundingMode.CEILING);
            if (sacks.compareTo(bagsPerTonne) < 0) {
                throw new BusinessRuleException("SACKS", "One tonne of " + product.name() + " fills " + Amounts.quantityText(bagsPerTonne)
                        + " bags: list at least that many paper bags per tonne.");
            }
        }
        return out;
    }

    private void insertLines(UUID boqId, List<ValidLine> lines) {
        for (ValidLine l : lines) {
            jdbc.sql("INSERT INTO production.boq_lines (boq_id, item_id, qty_per_tonne, allowance_pct) VALUES (:b, :i, :q, :a)")
                    .param("b", boqId).param("i", l.itemId()).param("q", l.qtyPerTonne()).param("a", l.allowancePct()).update();
        }
    }

    private BoqView withLines(Head h) {
        List<BoqLineView> lines = jdbc.sql("""
                SELECT l.item_id, i.code AS item_code, i.name AS item_name, i.kind AS item_kind, i.uom, l.qty_per_tonne, l.allowance_pct
                FROM production.boq_lines l JOIN inventory.items i ON i.id = l.item_id WHERE l.boq_id = :b
                ORDER BY CASE i.kind WHEN 'RAW_MATERIAL' THEN 0 ELSE 1 END, l.qty_per_tonne DESC
                """).param("b", h.id()).query(BoqLineView.class).list();
        return new BoqView(h.id(), h.productSku(), h.productName(), h.version(), h.status(), h.note(), h.createdBy(), h.createdName(),
                h.createdAt(), h.submittedAt(), h.decidedName(), h.decidedAt(), h.decisionNote(), h.retiredAt(), lines);
    }

    private BoqView lock(UUID id) {
        jdbc.sql("SELECT id FROM production.boqs WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Bill of quantities", id));
        return get(id);
    }

    /* ================================================================ shapes */

    private record ValidLine(UUID itemId, BigDecimal qtyPerTonne, BigDecimal allowancePct) {
    }

    record Head(UUID id, String productSku, String productName, int version, String status, String note, String createdBy, String createdName,
                OffsetDateTime createdAt, OffsetDateTime submittedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote,
                OffsetDateTime retiredAt) {
    }

    public record BoqLineView(UUID itemId, String itemCode, String itemName, String itemKind, String uom, BigDecimal qtyPerTonne,
                           BigDecimal allowancePct) {
    }

    public record BoqView(UUID id, String productSku, String productName, int version, String status, String note, String createdBy,
                          String createdName, OffsetDateTime createdAt, OffsetDateTime submittedAt, String decidedName,
                          OffsetDateTime decidedAt, String decisionNote, OffsetDateTime retiredAt, List<BoqLineView> lines) {
    }

    public record BoqInput(String productSku, String note, List<BoqLine> lines) {

        public record BoqLine(UUID itemId, BigDecimal qtyPerTonne, BigDecimal allowancePct) {
        }
    }
}
