// Scans and photos attached to requisitions, quotes, orders, receipts, invoices and suppliers, kept for good and checked by content.
package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Uploads;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementViews.PurchaseFileView;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@Transactional
class PurchaseFiles {

    private static final int MOST_PER_RECORD = 10;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    PurchaseFiles(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    PurchaseFileView upload(String subjectType, UUID subjectId, String kind, LocalDate expiresOn, MultipartFile file) {
        String type = Values.oneOf(subjectType, PurchaseRules.FILE_SUBJECTS, "Choose what the file belongs to.");
        if (subjectId == null) {
            throw new BusinessRuleException("NOT_FOUND", "That record was not found.");
        }
        requireAdd(type, subjectId);
        String fileKind = "SUPPLIER".equals(type) ? (kind == null || kind.isBlank() ? "OTHER" : Values.oneOf(kind, PurchaseRules.FILE_KINDS, "Choose the kind of document."))
                : "OTHER";
        LocalDate expires = null;
        if (expiresOn != null) {
            if (!"SUPPLIER".equals(type)) {
                throw new BusinessRuleException("BAD_EXPIRY", "Only supplier documents have an expiry date.");
            }
            expires = Values.day(expiresOn, clock.today().minusYears(10), clock.today().plusYears(30), "Choose a sensible expiry date.");
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.files WHERE subject_id = :id").param("id", subjectId).query(Long.class).single() >= MOST_PER_RECORD) {
            throw new BusinessRuleException("TOO_MANY_FILES", "A record can have up to " + MOST_PER_RECORD + " files.");
        }
        Uploads.Upload u = Uploads.check(file);
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO procurement.files (id, subject_type, subject_id, kind, file_name, content_type, size_bytes, sha256, data, expires_on, uploaded_by,
                    uploaded_name, uploaded_at)
                VALUES (:id, :type, :subject, :kind, :name, :ct, :size, :sha, :data, :exp, :by, :byName, :now)
                """).param("id", id).param("type", type).param("subject", subjectId).param("kind", fileKind).param("name", u.name()).param("ct", u.type())
                .param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes()).param("exp", expires).param("by", me.id())
                .param("byName", me.label()).param("now", clock.now()).update();
        audit.record("procurement.file_attached", "procurement_file", id, null, Map.of("subject", type, "subjectId", subjectId, "file", u.name(), "sha256", u.sha256()));
        return list(subjectId, true).stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    List<PurchaseFileView> list(UUID subjectId, boolean trusted) {
        if (!trusted) {
            String type = jdbc.sql("SELECT subject_type FROM procurement.files WHERE subject_id = :id LIMIT 1").param("id", subjectId).query(String.class).optional()
                    .orElse(null);
            if (type != null) {
                requireSee(type, subjectId);
            } else {
                for (String t : PurchaseRules.FILE_SUBJECTS) {
                    if (exists(t, subjectId)) {
                        requireSee(t, subjectId);
                        break;
                    }
                }
            }
        }
        LocalDate soon = clock.today().plusDays(PurchaseSuppliers.EXPIRY_WARNING_DAYS);
        return jdbc.sql("""
                SELECT id, subject_type, subject_id, kind, file_name, content_type, size_bytes, expires_on, uploaded_name, uploaded_at
                FROM procurement.files WHERE subject_id = :id ORDER BY uploaded_at LIMIT 50
                """).param("id", subjectId).query((rs, n) -> new PurchaseFileView(rs.getObject("id", UUID.class), rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class), rs.getString("kind"), rs.getString("file_name"), rs.getString("content_type"), rs.getInt("size_bytes"),
                rs.getObject("expires_on", LocalDate.class), rs.getObject("expires_on", LocalDate.class) != null && !rs.getObject("expires_on", LocalDate.class).isAfter(soon),
                rs.getString("uploaded_name"), rs.getObject("uploaded_at", java.time.OffsetDateTime.class))).list();
    }

    @Transactional(readOnly = true)
    ResponseEntity<byte[]> download(UUID id) {
        Map<String, Object> row = jdbc.sql("SELECT subject_type, subject_id, file_name, content_type, data FROM procurement.files WHERE id = :id").param("id", id).query()
                .listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("File", id));
        requireSee((String) row.get("subject_type"), (UUID) row.get("subject_id"));
        return Uploads.download((String) row.get("file_name"), (String) row.get("content_type"), (byte[]) row.get("data"));
    }

    private boolean exists(String type, UUID id) {
        return jdbc.sql("SELECT count(*) FROM " + table(type) + " WHERE id = :id").param("id", id).query(Long.class).single() > 0;
    }

    private static String table(String type) {
        return switch (type) {
            case "REQUISITION" -> "procurement.requisitions";
            case "QUOTE" -> "procurement.quotes";
            case "ORDER" -> "procurement.orders";
            case "RECEIPT" -> "procurement.receipts";
            case "INVOICE" -> "procurement.invoices";
            default -> "payables.suppliers";
        };
    }

    private String requesterOf(String type, UUID id) {
        String sql = switch (type) {
            case "REQUISITION" -> "SELECT requester_id FROM procurement.requisitions WHERE id = :id";
            case "ORDER" -> "SELECT r.requester_id FROM procurement.orders o JOIN procurement.requisitions r ON r.id = o.requisition_id WHERE o.id = :id";
            case "RECEIPT" -> "SELECT r.requester_id FROM procurement.receipts x JOIN procurement.orders o ON o.id = x.order_id "
                    + "JOIN procurement.requisitions r ON r.id = o.requisition_id WHERE x.id = :id";
            default -> null;
        };
        return sql == null ? null : jdbc.sql(sql).param("id", id).query(String.class).optional().orElse(null);
    }

    private void requireAdd(String type, UUID id) {
        if (!exists(type, id)) {
            throw new BusinessRuleException("NOT_FOUND", "That record was not found.");
        }
        CurrentUser me = access.user();
        String requester = requesterOf(type, id);
        boolean mine = requester != null && requester.equals(me.id());
        boolean ok = switch (type) {
            case "REQUISITION" -> me.has(Permission.PROCUREMENT_MANAGE) || mine && jdbc.sql("SELECT status IN ('SUBMITTED','RETURNED') FROM procurement.requisitions WHERE id = :id")
                    .param("id", id).query(Boolean.class).single();
            case "RECEIPT" -> me.has(Permission.PROCUREMENT_MANAGE) || PurchaseRules.canReceiveInStore(me) || mine;
            case "INVOICE" -> me.has(Permission.PAYABLES_EDIT);
            default -> me.has(Permission.PROCUREMENT_MANAGE);
        };
        if (!ok) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to attach files here.");
        }
    }

    private void requireSee(String type, UUID id) {
        CurrentUser me = access.user();
        String requester = requesterOf(type, id);
        boolean mine = requester != null && requester.equals(me.id());
        boolean store = ("ORDER".equals(type) || "RECEIPT".equals(type)) && PurchaseRules.canReceiveInStore(me);
        boolean billing = me.has(Permission.PAYABLES_EDIT) && ("ORDER".equals(type) || "INVOICE".equals(type));
        if (!(me.has(Permission.PROCUREMENT_VIEW) || mine || store || billing)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to open these files.");
        }
    }
}
