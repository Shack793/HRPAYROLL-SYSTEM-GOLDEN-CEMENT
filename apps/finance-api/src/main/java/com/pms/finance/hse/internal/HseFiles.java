// Photos and scans attached to incidents, permits, inspections, legal register entries and the evidence of corrective actions.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Uploads;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.time.OffsetDateTime;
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
class HseFiles {

    private static final int MOST_PER_RECORD = 10;
    private static final Map<String, String> SUBJECTS = Map.of(
            "INCIDENT", "SELECT count(*) FROM hse.incidents WHERE id = :id",
            "PERMIT", "SELECT count(*) FROM hse.permits WHERE id = :id",
            "INSPECTION", "SELECT count(*) FROM hse.inspections WHERE id = :id",
            "STANDARD", "SELECT count(*) FROM hse.standards WHERE id = :id AND removed_at IS NULL",
            "ACTION", "SELECT count(*) FROM hse.actions WHERE id = :id",
            "DOCUMENT", "SELECT count(*) FROM hse.documents WHERE id = :id");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Incidents incidents;

    HseFiles(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, Incidents incidents) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.incidents = incidents;
    }

    record FileView(UUID id, String fileName, String contentType, int sizeBytes, String uploadedName, OffsetDateTime uploadedAt) {
    }

    FileView upload(String subjectType, UUID subjectId, MultipartFile file) {
        String type = Values.oneOf(subjectType, SUBJECTS.keySet(), "Choose what the file belongs to.");
        if (subjectId == null || jdbc.sql(SUBJECTS.get(type)).param("id", subjectId).query(Long.class).single() == 0) {
            throw new BusinessRuleException("NOT_FOUND", "That record was not found.");
        }
        if (jdbc.sql("SELECT count(*) FROM hse.files WHERE subject_id = :id").param("id", subjectId).query(Long.class).single() >= MOST_PER_RECORD) {
            throw new BusinessRuleException("TOO_MANY_FILES", "A record can have up to " + MOST_PER_RECORD + " files.");
        }
        Uploads.Upload u = Uploads.check(file);
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.files (id, subject_type, subject_id, file_name, content_type, size_bytes, sha256, data, uploaded_by, uploaded_name, uploaded_at)
                VALUES (:id, :type, :subject, :name, :contentType, :size, :sha, :data, :by, :byName, :now)
                """).param("id", id).param("type", type).param("subject", subjectId).param("name", u.name()).param("contentType", u.type())
                .param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes()).param("by", me.id()).param("byName", me.label())
                .param("now", clock.now()).update();
        audit.record("hse.file_attached", "hse_file", id, null, Map.of("subject", type, "subjectId", subjectId, "file", u.name(), "sha256", u.sha256()));
        return files(subjectId).stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    FileView uploadToOwnReport(UUID incidentId, MultipartFile file) {
        long mine = jdbc.sql("SELECT count(*) FROM hse.incidents WHERE id = :id AND reported_by = :me AND status <> 'CLOSED'")
                .param("id", incidentId).param("me", access.user().id()).query(Long.class).single();
        if (mine == 0) {
            throw new BusinessRuleException("NOT_YOURS", "You can add photos only to your own open reports.");
        }
        return upload("INCIDENT", incidentId, file);
    }

    FileView uploadActionEvidence(UUID actionId, MultipartFile file) {
        Incidents.ActionView action = incidents.action(actionId);
        if (!Incidents.canComplete(action, access.user())) {
            throw new BusinessRuleException("FORBIDDEN", "Only HSE staff or the manager of the department that owns it can add evidence to this action.");
        }
        if (!"OPEN".equals(action.status()) && !"DONE".equals(action.status())) {
            throw new BusinessRuleException("CLOSED", action.actionNo() + " is " + action.status().toLowerCase() + ".");
        }
        return upload("ACTION", actionId, file);
    }

    @Transactional(readOnly = true)
    List<FileView> files(UUID subjectId) {
        return jdbc.sql("""
                SELECT id, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM hse.files WHERE subject_id = :id ORDER BY uploaded_at
                """).param("id", subjectId).query(FileView.class).list();
    }

    @Transactional(readOnly = true)
    ResponseEntity<byte[]> download(UUID id) {
        Map<String, Object> row = jdbc.sql("SELECT file_name, content_type, data FROM hse.files WHERE id = :id").param("id", id).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> NotFoundException.of("File", id));
        return Uploads.download((String) row.get("file_name"), (String) row.get("content_type"), (byte[]) row.get("data"));
    }
}
