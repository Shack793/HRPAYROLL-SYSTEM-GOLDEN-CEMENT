// The HSE document register: policies, procedures and plans with their review cycle, owner, version and next review; each review is kept, and the register downloads as Excel.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class DocumentRegister {

    static final Set<String> CATEGORIES = Set.of("POLICY", "PROCEDURE", "PLAN", "OTHER");
    static final Set<String> STATUSES = Set.of("NOT_REVIEWED", "OVERDUE", "DUE_SOON", "CURRENT");
    private static final int SOON_DAYS = 30;

    private static final String SELECT = """
            SELECT d.id, d.category, d.name, d.review_months, d.also_when_needed, d.responsible, d.version, d.last_reviewed_on, d.next_review_on,
                   d.last_change, d.active, d.updated_at,
                   CASE WHEN d.last_reviewed_on IS NULL THEN 'NOT_REVIEWED' WHEN d.next_review_on < :today THEN 'OVERDUE'
                        WHEN d.next_review_on <= :soon THEN 'DUE_SOON' ELSE 'CURRENT' END AS status,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_type = 'DOCUMENT' AND f.subject_id = d.id) AS files
            FROM hse.documents d
            """;

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final AuditService audit;
    private final FinanceClock clock;

    DocumentRegister(JdbcClient jdbc, OperationsAccess access, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<DocumentView> list(String category, String status, boolean all) {
        access.require(Permission.HSE_VIEW, "see the document register");
        String c = Values.optionalOneOf(category, CATEGORIES, "Choose policy, procedure, plan or other.");
        String s = "DUE".equalsIgnoreCase(status) ? "DUE" : Values.optionalOneOf(status, STATUSES, "Choose a status.");
        LocalDate today = clock.today();
        return jdbc.sql("SELECT * FROM (" + SELECT + """
                ) x WHERE (CAST(:c AS text) IS NULL OR x.category = :c) AND (:all OR x.active)
                  AND (CAST(:s AS text) IS NULL OR x.status = :s OR (:s = 'DUE' AND x.status IN ('NOT_REVIEWED','OVERDUE','DUE_SOON')))
                ORDER BY CASE x.category WHEN 'POLICY' THEN 0 WHEN 'PROCEDURE' THEN 1 WHEN 'PLAN' THEN 2 ELSE 3 END, lower(x.name)
                """).param("today", today).param("soon", today.plusDays(SOON_DAYS)).param("c", c).param("s", s).param("all", all)
                .query(DocumentView.class).list();
    }

    @Transactional(readOnly = true)
    public DocumentDetail detail(UUID id) {
        access.require(Permission.HSE_VIEW, "see the document register");
        List<ReviewView> reviews = jdbc.sql("""
                SELECT id, reviewed_on, version, change, approved_by, recorded_name, recorded_at FROM hse.document_reviews
                WHERE document_id = :id ORDER BY reviewed_on DESC, recorded_at DESC
                """).param("id", id).query(ReviewView.class).list();
        return new DocumentDetail(view(id), reviews);
    }

    public DocumentView save(UUID id, DocumentInput in) {
        access.require(Permission.HSE_MANAGE, "keep the document register");
        String category = Values.oneOf(in.category(), CATEGORIES, "Choose policy, procedure, plan or other.");
        String name = OperationsAccess.requiredText(in.name(), 200, "Enter the document's name.");
        if (name.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Enter the document's name.");
        }
        int months = Values.whole(in.reviewMonths() == null ? 12 : in.reviewMonths(), 1, 60, "Review it every 1 to 60 months.");
        String responsible = OperationsAccess.requiredText(in.responsible(), 120, "Say who is responsible for reviewing it.");
        if (responsible.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say who is responsible for reviewing it.");
        }
        boolean whenNeeded = Boolean.TRUE.equals(in.alsoWhenNeeded());
        boolean active = in.active() == null || in.active();
        jdbc.sql("SELECT name FROM hse.documents WHERE lower(name) = lower(:n) AND (CAST(:id AS uuid) IS NULL OR id <> :id)").param("n", name)
                .param("id", id).query(String.class).optional().ifPresent(n -> {
                    throw new BusinessRuleException("DUPLICATE", n + " is already in the register.");
                });
        CurrentUser u = access.user();
        if (id == null) {
            UUID created = Ids.newId();
            jdbc.sql("""
                    INSERT INTO hse.documents (id, category, name, review_months, also_when_needed, responsible, active, created_by, created_name)
                    VALUES (:id, :c, :n, :m, :w, :r, :a, :by, :name)
                    """).param("id", created).param("c", category).param("n", name).param("m", months).param("w", whenNeeded).param("r", responsible)
                    .param("a", active).param("by", u.id()).param("name", u.label()).update();
            DocumentView view = view(created);
            audit.record("hse.document_added", "hse_document", created, null, view);
            return view;
        }
        DocumentView before = view(id);
        jdbc.sql("""
                UPDATE hse.documents SET category = :c, name = :n, review_months = :m, also_when_needed = :w, responsible = :r, active = :a,
                    next_review_on = CASE WHEN last_reviewed_on IS NULL THEN NULL ELSE (last_reviewed_on + make_interval(months => :m))::date END,
                    updated_at = now()
                WHERE id = :id
                """).param("c", category).param("n", name).param("m", months).param("w", whenNeeded).param("r", responsible).param("a", active)
                .param("id", id).update();
        DocumentView after = view(id);
        audit.record("hse.document_updated", "hse_document", id, before, after);
        return after;
    }

    public DocumentDetail review(UUID id, ReviewInput in) {
        access.require(Permission.HSE_MANAGE, "record document reviews");
        jdbc.sql("SELECT id FROM hse.documents WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Document", id));
        DocumentView d = view(id);
        LocalDate today = clock.today();
        LocalDate earliest = d.lastReviewedOn() != null ? d.lastReviewedOn() : today.minusYears(5);
        LocalDate on = Values.day(in.reviewedOn() == null ? today : in.reviewedOn(), earliest, today,
                "Choose the review date, from the last review (or five years ago) up to today.");
        int version = Values.whole(in.version() == null ? d.version() : in.version(), d.version(), 999,
                "The version is " + d.version() + " or higher.");
        String change = OperationsAccess.requiredText(in.change(), 500, "Say what changed, or write Nil.");
        if (change.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say what changed, or write Nil.");
        }
        String approvedBy = OperationsAccess.text(in.approvedBy(), 120, "Approved by");
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO hse.document_reviews (id, document_id, reviewed_on, version, change, approved_by, recorded_by, recorded_name)
                VALUES (:rid, :id, :on, :v, :change, :approved, :by, :name)
                """).param("rid", Ids.newId()).param("id", id).param("on", on).param("v", version).param("change", change).param("approved", approvedBy)
                .param("by", u.id()).param("name", u.label()).update();
        jdbc.sql("""
                UPDATE hse.documents SET last_reviewed_on = :on, version = :v, last_change = :change,
                    next_review_on = (CAST(:on AS date) + make_interval(months => review_months))::date, updated_at = now()
                WHERE id = :id
                """).param("on", on).param("v", version).param("change", change).param("id", id).update();
        DocumentDetail after = detail(id);
        audit.record("hse.document_reviewed", "hse_document", id, d, Map.of("reviewedOn", on.toString(), "version", version, "change", change));
        return after;
    }

    @Transactional(readOnly = true)
    public Excel.Download excel() {
        List<DocumentView> rows = list(null, null, false);
        List<List<Object>> out = new ArrayList<>();
        int n = 0;
        for (DocumentView d : rows) {
            out.add(Arrays.asList(++n, category(d.category()), d.name(), frequency(d.reviewMonths(), d.alsoWhenNeeded()), d.responsible(), d.lastReviewedOn(),
                    d.version(), d.lastChange(), d.nextReviewOn(), status(d.status())));
        }
        LocalDate today = clock.today();
        return Excel.download("document-review-register-" + today, "Document review register, " + today.getYear(),
                List.of("SrNo", "Category", "Document Name", "Frequency", "Responsible", "Last Review Date", "Version #", "Description of change",
                        "Next Review Date", "Status"), out);
    }

    @Transactional(readOnly = true)
    public long dueCount() {
        LocalDate today = clock.today();
        return jdbc.sql("SELECT count(*) FROM hse.documents WHERE active AND (next_review_on IS NULL OR next_review_on <= :soon)")
                .param("soon", today.plusDays(SOON_DAYS)).query(Long.class).single();
    }

    private DocumentView view(UUID id) {
        LocalDate today = clock.today();
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("today", today).param("soon", today.plusDays(SOON_DAYS)).param("id", id)
                .query(DocumentView.class).optional().orElseThrow(() -> NotFoundException.of("Document", id));
    }

    static String frequency(int months, boolean whenNeeded) {
        String every = months == 12 ? "Annual" : months == 24 ? "Every two years" : months == 6 ? "Every six months" : "Every " + months + " months";
        return whenNeeded ? every + " or whenever necessary" : every;
    }

    private static String category(String c) {
        return switch (c) {
            case "POLICY" -> "Policies";
            case "PROCEDURE" -> "Procedures";
            case "PLAN" -> "Plans";
            default -> "Other";
        };
    }

    private static String status(String s) {
        return switch (s) {
            case "NOT_REVIEWED" -> "Not reviewed yet";
            case "OVERDUE" -> "Overdue";
            case "DUE_SOON" -> "Due within a month";
            default -> "Done";
        };
    }

    public record DocumentInput(String category, String name, Integer reviewMonths, Boolean alsoWhenNeeded, String responsible, Boolean active) {
    }

    public record ReviewInput(LocalDate reviewedOn, Integer version, String change, String approvedBy) {
    }

    public record DocumentView(UUID id, String category, String name, int reviewMonths, boolean alsoWhenNeeded, String responsible, int version,
                               LocalDate lastReviewedOn, LocalDate nextReviewOn, String lastChange, boolean active, OffsetDateTime updatedAt,
                               String status, long files) {
    }

    public record ReviewView(UUID id, LocalDate reviewedOn, int version, String change, String approvedBy, String recordedName,
                             OffsetDateTime recordedAt) {
    }

    public record DocumentDetail(DocumentView document, List<ReviewView> reviews) {
    }
}
