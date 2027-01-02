// Scans of incoming letters, attachments, the general manager's annotated minute and staff reply files.
package com.pms.finance.correspondence.internal;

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
class LetterFiles {

    static final int MOST_PER_LETTER = 20;
    private static final List<String> KINDS = List.of("SCAN", "ATTACHMENT", "MINUTE", "RESPONSE");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Letters letters;

    LetterFiles(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, Letters letters) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.letters = letters;
    }

    record FileView(UUID id, UUID letterId, UUID routeId, String kind, String fileName, String contentType, int sizeBytes,
                    String uploadedName, OffsetDateTime uploadedAt) {
    }

    @Transactional(readOnly = true)
    List<FileView> files(UUID letterId) {
        return jdbc.sql("""
                SELECT id, letter_id, route_id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at
                FROM correspondence.letter_files WHERE letter_id = :id ORDER BY uploaded_at, id
                """).param("id", letterId).query(FileView.class).list();
    }

    FileView upload(UUID letterId, UUID routeIdIn, String kindIn, MultipartFile file) {
        CurrentUser me = access.user();
        Letters.LetterView l = letters.get(letterId);
        String kind = kindIn == null || kindIn.isBlank() ? "ATTACHMENT" : Values.oneOf(kindIn, KINDS, "Choose what the file is.");
        if ("CLOSED".equals(l.status())) {
            throw new BusinessRuleException("CLOSED", l.referenceNo() + " is closed.");
        }
        UUID routeId = null;
        if ("RESPONSE".equals(kind)) {
            if (!me.has(Permission.CORRESPONDENCE_ACT)) {
                throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to reply to letters.");
            }
            if (routeIdIn == null) {
                throw new BusinessRuleException("ROUTE_REQUIRED", "Choose the route this reply file belongs to.");
            }
            Letters.RouteView r = letters.route(routeIdIn);
            if (!r.letterId().equals(letterId)) {
                throw new BusinessRuleException("ROUTE_MISMATCH", "That route is not on this letter.");
            }
            if (!me.id().equals(r.staffId())) {
                throw new BusinessRuleException("NOT_YOURS", "Only the person the letter was routed to can add reply files.");
            }
            routeId = routeIdIn;
        } else {
            boolean allowed = me.has(Permission.CORRESPONDENCE_MANAGE)
                    || (me.has(Permission.CORRESPONDENCE_MINUTE) && "MINUTE".equals(kind));
            if (!allowed) {
                throw new BusinessRuleException("FORBIDDEN", "Only the secretary (or the general manager for minute scans) can attach this kind of file.");
            }
        }
        long count = jdbc.sql("SELECT count(*) FROM correspondence.letter_files WHERE letter_id = :id").param("id", letterId)
                .query(Long.class).single();
        if (count >= MOST_PER_LETTER) {
            throw new BusinessRuleException("TOO_MANY_FILES", "A letter can have up to " + MOST_PER_LETTER + " files.");
        }
        Uploads.Upload u = Uploads.check(file);
        UUID id = Ids.newId();
        OffsetDateTime now = clock.now();
        if (routeId == null) {
            jdbc.sql("""
                    INSERT INTO correspondence.letter_files (id, letter_id, route_id, kind, file_name, content_type, size_bytes, sha256,
                        data, uploaded_by, uploaded_name, uploaded_at)
                    VALUES (:id, :letter, NULL, :kind, :name, :type, :size, :sha, :data, :by, :byName, :now)
                    """).param("id", id).param("letter", letterId).param("kind", kind).param("name", u.name()).param("type", u.type())
                    .param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes()).param("by", me.id())
                    .param("byName", me.label()).param("now", now).update();
        } else {
            jdbc.sql("""
                    INSERT INTO correspondence.letter_files (id, letter_id, route_id, kind, file_name, content_type, size_bytes, sha256,
                        data, uploaded_by, uploaded_name, uploaded_at)
                    VALUES (:id, :letter, :route, :kind, :name, :type, :size, :sha, :data, :by, :byName, :now)
                    """).param("id", id).param("letter", letterId).param("route", routeId).param("kind", kind).param("name", u.name())
                    .param("type", u.type()).param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes())
                    .param("by", me.id()).param("byName", me.label()).param("now", now).update();
        }
        letters.event(letterId, "FILE_ATTACHED", u.name() + " (" + kind + ")", me);
        audit.record("correspondence.file_attached", "correspondence_file", id, null,
                Map.of("letterId", letterId.toString(), "file", u.name(), "sha256", u.sha256(), "kind", kind));
        return files(letterId).stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    ResponseEntity<byte[]> download(UUID fileId) {
        Map<String, Object> row = jdbc.sql("SELECT letter_id, file_name, content_type, data FROM correspondence.letter_files WHERE id = :id")
                .param("id", fileId).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("File", fileId));
        letters.requireRead((UUID) row.get("letter_id"));
        return Uploads.download((String) row.get("file_name"), (String) row.get("content_type"), (byte[]) row.get("data"));
    }
}
