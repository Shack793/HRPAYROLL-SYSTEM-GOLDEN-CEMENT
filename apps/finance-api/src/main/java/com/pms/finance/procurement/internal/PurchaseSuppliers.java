// Suppliers as procurement sees them: the payables record plus a profile, documents that expire, open orders and a score.
package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.SupplierCreateInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierContactInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierStatusInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseFileView;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderRef;
import com.pms.finance.procurement.ProcurementViews.SupplierRecordView;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class PurchaseSuppliers {

    static final int EXPIRY_WARNING_DAYS = 30;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final String OPEN_ORDERS = "('AWAITING_APPROVAL','APPROVED','ISSUED','PART_RECEIVED')";
    private static final String SELECT = """
            SELECT s.id, s.code, s.name, s.category, s.tin, s.phone, s.email, s.address, s.status, s.vat_registered, s.terms_days, p.contact_person, p.notes,
                   (SELECT count(*) FROM procurement.orders o WHERE o.supplier_id = s.id AND o.status IN %s) AS open_orders,
                   (SELECT count(*) FROM procurement.files f WHERE f.subject_id = s.id AND f.subject_type = 'SUPPLIER' AND f.expires_on IS NOT NULL
                       AND f.expires_on <= :soon) AS expiring
            FROM payables.suppliers s LEFT JOIN procurement.supplier_profiles p ON p.supplier_id = s.id
            """.formatted(OPEN_ORDERS);

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final PayablesApi payables;
    private final SupplierScores scores;
    private final PurchaseFiles files;

    PurchaseSuppliers(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, PayablesApi payables, SupplierScores scores,
                      PurchaseFiles files) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.payables = payables;
        this.scores = scores;
        this.files = files;
    }

    @Transactional(readOnly = true)
    List<SupplierRecordView> list(String q, String status, Integer limit) {
        access.require(Permission.PROCUREMENT_VIEW, "see suppliers");
        String st = Values.optionalOneOf(status, List.of("ACTIVE", "BLOCKED", "CLOSED"), "Choose active, blocked or closed.");
        String text = OperationsAccess.text(q, 60, "The search");
        String where = (st == null ? "true" : "s.status = :status") + (text == null ? "" : " AND (s.name ILIKE :q OR s.code ILIKE :q OR s.tin ILIKE :q)");
        var query = jdbc.sql(SELECT + " WHERE " + where + " ORDER BY s.name LIMIT :limit").param("soon", clock.today().plusDays(EXPIRY_WARNING_DAYS))
                .param("limit", Math.min(Requisitions.cap(limit), 200));
        if (st != null) {
            query = query.param("status", st);
        }
        if (text != null) {
            query = query.param("q", "%" + text.replace("%", "").replace("_", "") + "%");
        }
        return query.query().listOfRows().stream().map(r -> view(r, false)).toList();
    }

    @Transactional(readOnly = true)
    SupplierRecordView get(UUID id) {
        access.require(Permission.PROCUREMENT_VIEW, "see suppliers");
        return view(row(id), true);
    }

    SupplierRecordView create(SupplierCreateInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "add suppliers");
        PayablesApi.SupplierProfile p = profile(in, null);
        UUID id = payables.addOperationsSupplier(p);
        audit.record("procurement.supplier_added", "payables_supplier", id, null, Map.of("name", p.name(), "category", p.category()));
        return get(id);
    }

    SupplierRecordView update(UUID id, SupplierCreateInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "change suppliers");
        Map<String, Object> before = row(id);
        PayablesApi.SupplierProfile p = profile(in, before);
        payables.updateSupplierProfile(id, p);
        audit.record("procurement.supplier_changed", "payables_supplier", id, Map.of("name", before.get("name")), Map.of("name", p.name(), "category", p.category()));
        return get(id);
    }

    SupplierRecordView setStatus(UUID id, SupplierStatusInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "block or unblock suppliers");
        Map<String, Object> before = row(id);
        String status = Values.oneOf(in == null ? null : in.status(), List.of("ACTIVE", "BLOCKED"), "Choose active or blocked.");
        if ("BLOCKED".equals(status)) {
            long open = ((Number) before.get("open_orders")).longValue();
            if (open > 0) {
                throw new BusinessRuleException("OPEN_ORDERS", before.get("name") + " has " + open + " open order" + (open == 1 ? "" : "s")
                        + ". Finish or cancel them before blocking the supplier.");
            }
        }
        payables.setSupplierStatus(id, status);
        audit.record("procurement.supplier_status", "payables_supplier", id, Map.of("status", before.get("status")), Map.of("status", status));
        return get(id);
    }

    SupplierRecordView saveProfile(UUID id, SupplierContactInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "change supplier profiles");
        row(id);
        String contact = OperationsAccess.text(in == null ? null : in.contactPerson(), 120, "The contact person");
        String notes = OperationsAccess.text(in == null ? null : in.notes(), 1000, "The notes");
        CurrentUser me = access.user();
        jdbc.sql("""
                INSERT INTO procurement.supplier_profiles (supplier_id, contact_person, notes, updated_by, updated_name, updated_at)
                VALUES (:id, :c, :n, :by, :name, :now)
                ON CONFLICT (supplier_id) DO UPDATE SET contact_person = :c, notes = :n, updated_by = :by, updated_name = :name, updated_at = :now
                """).param("id", id).param("c", contact).param("n", notes).param("by", me.id()).param("name", me.label()).param("now", clock.now()).update();
        audit.record("procurement.supplier_profile", "payables_supplier", id, null, Map.of("contact", String.valueOf(contact)));
        return get(id);
    }

    private PayablesApi.SupplierProfile profile(SupplierCreateInput in, Map<String, Object> before) {
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the supplier's details.");
        }
        String name = in.name() != null || before == null ? PurchaseRules.text(in.name(), 2, 120, "Enter the supplier's name (2 to 120 characters).")
                : (String) before.get("name");
        String category = in.category() != null || before == null ? Values.oneOf(in.category(), PayablesApi.SUPPLIER_CATEGORIES, "Choose the supplier's category.")
                : (String) before.get("category");
        String tin = in.tin() != null || before == null ? OperationsAccess.text(in.tin(), 30, "The TIN") : (String) before.get("tin");
        String phone = in.phone() != null || before == null ? OperationsAccess.text(in.phone(), 30, "The phone number") : (String) before.get("phone");
        String email = in.email() != null || before == null ? OperationsAccess.text(in.email(), 120, "The email") : (String) before.get("email");
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("BAD_EMAIL", "Enter a valid email address.");
        }
        String address = in.address() != null || before == null ? OperationsAccess.text(in.address(), 200, "The address") : (String) before.get("address");
        return new PayablesApi.SupplierProfile(name, category, tin, phone, email, address);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.sql(SELECT + " WHERE s.id = :id").param("soon", clock.today().plusDays(EXPIRY_WARNING_DAYS)).param("id", id).query().listOfRows().stream()
                .findFirst().orElseThrow(() -> NotFoundException.of("Supplier", id));
    }

    private SupplierRecordView view(Map<String, Object> r, boolean detail) {
        UUID id = (UUID) r.get("id");
        List<PurchaseFileView> documents = detail ? files.list(id, true) : List.of();
        List<PurchaseOrderRef> recent = detail ? jdbc.sql("SELECT id, po_no, status FROM procurement.orders WHERE supplier_id = :id ORDER BY created_at DESC LIMIT 10")
                .param("id", id).query((rs, n) -> new PurchaseOrderRef(rs.getObject("id", UUID.class), rs.getString("po_no"), rs.getString("status"),
                        PurchaseRules.words(PurchaseRules.ORDER_WORDS, rs.getString("status")))).list() : List.of();
        return new SupplierRecordView(id, (String) r.get("code"), (String) r.get("name"), (String) r.get("category"), (String) r.get("tin"), (String) r.get("phone"),
                (String) r.get("email"), (String) r.get("address"), (String) r.get("status"), Boolean.TRUE.equals(r.get("vat_registered")),
                ((Number) r.get("terms_days")).intValue(), (String) r.get("contact_person"), (String) r.get("notes"), ((Number) r.get("open_orders")).intValue(),
                ((Number) r.get("expiring")).intValue(), scores.score(id), documents, recent);
    }
}
