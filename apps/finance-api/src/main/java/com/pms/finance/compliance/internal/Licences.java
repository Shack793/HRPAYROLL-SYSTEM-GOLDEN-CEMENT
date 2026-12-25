// The register of licences, permits and insurance by department: expiry and renewal window, the evidence and legal documents, past terms and why each one matters.
package com.pms.finance.compliance.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Uploads;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@Transactional
class Licences {

    static final List<String> DEPARTMENTS = List.of("HSE", "QUALITY", "PRODUCTION", "LOGISTICS", "HR", "FINANCE", "IT", "CORPORATE", "INSURANCE");
    static final List<String> FILE_KINDS = List.of("EVIDENCE", "LEGAL");
    static final List<String> VIEWS = List.of("IN_FORCE", "EXPIRED", "ACTIVE", "RETIRED", "ALL");
    static final int MOST_FILES = 10;

    private static final String SELECT = """
            SELECT l.id, l.name, l.authority, l.law, l.reference_no, l.issued_on, l.expires_on, l.renew_days_before, l.owner_name, l.note, l.active,
                   CASE WHEN l.expires_on IS NULL THEN 'NO_DATE'
                        WHEN l.expires_on < CAST(:today AS date) THEN 'EXPIRED'
                        WHEN l.expires_on - l.renew_days_before <= CAST(:today AS date) THEN 'DUE'
                        ELSE 'VALID' END AS state,
                   (l.expires_on - CAST(:today AS date))::int AS days_left,
                   r.id AS open_request_id, r.request_no AS open_request_no, l.updated_name, l.updated_at,
                   (SELECT count(*) FROM compliance.licence_files f WHERE f.licence_id = l.id AND f.kind = 'EVIDENCE'
                      AND f.uploaded_at >= coalesce(lt.last_renewal, '-infinity'::timestamptz))::int AS files,
                   (SELECT count(*) FROM compliance.licence_files f WHERE f.licence_id = l.id AND f.kind = 'LEGAL')::int AS legal,
                   lt.renewals::int AS renewals, l.department, l.type_id, coalesce(l.about, t.purpose) AS about, t.supporting
            FROM compliance.licences l
            LEFT JOIN compliance.licence_types t ON t.id = l.type_id
            CROSS JOIN LATERAL (SELECT max(x.renewed_at) AS last_renewal, count(*) AS renewals FROM compliance.licence_terms x WHERE x.licence_id = l.id) lt
            LEFT JOIN LATERAL (SELECT q.id, q.request_no FROM compliance.requests q WHERE q.licence_id = l.id
                               AND q.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') ORDER BY q.created_at DESC LIMIT 1) r ON true
            """;

    private static final String FILES = "SELECT f.id, f.kind, f.file_name, f.content_type, f.size_bytes, f.uploaded_name, f.uploaded_at FROM compliance.licence_files f";

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Licences(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record LicenceInput(String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, Integer renewDaysBefore,
                        String ownerName, String note, String department, UUID typeId, String about) {
    }

    record LicenceView(UUID id, String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn,
                       int renewDaysBefore, String ownerName, String note, boolean active, String state, Integer daysLeft, UUID openRequestId,
                       String openRequestNo, String updatedName, OffsetDateTime updatedAt, int files, int legal, int renewals, String department,
                       UUID typeId, String about, String supporting) {
    }

    record LicenceFile(UUID id, String kind, String fileName, String contentType, int sizeBytes, String uploadedName, OffsetDateTime uploadedAt) {
    }

    record LicenceType(UUID id, String department, String name, String authority, String purpose, String supporting, String law) {
    }

    record RenewInput(String referenceNo, LocalDate issuedOn, LocalDate expiresOn, String note) {
    }

    record TermView(UUID id, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, OffsetDateTime renewedAt, String renewedName, String note,
                    List<LicenceFile> files) {
    }

    record HistoryRow(UUID licenceId, String name, String department, String authority, String referenceNo, LocalDate issuedOn, LocalDate expiresOn,
                      String kind, OffsetDateTime at, String byName, String note) {
    }

    record TermRow(UUID id, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, OffsetDateTime renewedAt, String renewedName, String note) {
    }

    @Transactional(readOnly = true)
    List<LicenceType> types() {
        return jdbc.sql("""
                SELECT id, department, name, authority, purpose, supporting, law FROM compliance.licence_types WHERE active
                ORDER BY array_position(CAST(:order AS text[]), department), position
                """).param("order", DEPARTMENTS.toArray(new String[0])).query(LicenceType.class).list();
    }

    @Transactional(readOnly = true)
    List<LicenceFile> files(UUID licenceId) {
        return jdbc.sql(FILES + """
                 WHERE f.licence_id = :id AND (f.kind = 'LEGAL' OR f.uploaded_at >= coalesce(
                   (SELECT max(x.renewed_at) FROM compliance.licence_terms x WHERE x.licence_id = :id), '-infinity'::timestamptz))
                ORDER BY f.uploaded_at, f.id
                """).param("id", licenceId).query(LicenceFile.class).list();
    }

    @Transactional(readOnly = true)
    List<TermView> terms(UUID licenceId) {
        List<TermRow> rows = jdbc.sql("""
                SELECT id, reference_no, issued_on, expires_on, renewed_at, renewed_name, note FROM compliance.licence_terms
                WHERE licence_id = :id ORDER BY renewed_at DESC
                """).param("id", licenceId).query(TermRow.class).list();
        List<LicenceFile> evidence = jdbc.sql(FILES + " WHERE f.licence_id = :id AND f.kind = 'EVIDENCE' ORDER BY f.uploaded_at, f.id").param("id", licenceId)
                .query(LicenceFile.class).list();
        List<TermView> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            TermRow t = rows.get(i);
            OffsetDateTime from = i + 1 < rows.size() ? rows.get(i + 1).renewedAt() : null;
            List<LicenceFile> mine = evidence.stream()
                    .filter(f -> f.uploadedAt().isBefore(t.renewedAt()) && (from == null || !f.uploadedAt().isBefore(from))).toList();
            out.add(new TermView(t.id(), t.referenceNo(), t.issuedOn(), t.expiresOn(), t.renewedAt(), t.renewedName(), t.note(), mine));
        }
        return out;
    }

    @Transactional(readOnly = true)
    Map<String, Object> detail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("licence", get(id));
        out.put("files", files(id));
        out.put("terms", terms(id));
        return out;
    }

    @Transactional(readOnly = true)
    List<HistoryRow> history(String department) {
        String dept = department(department);
        return jdbc.sql("""
                SELECT * FROM (
                  SELECT l.id AS licence_id, l.name, l.department, l.authority, t.reference_no, t.issued_on, t.expires_on, 'RENEWED' AS kind,
                         t.renewed_at AS at, t.renewed_name AS by_name, t.note
                  FROM compliance.licence_terms t JOIN compliance.licences l ON l.id = t.licence_id
                  UNION ALL
                  SELECT l.id, l.name, l.department, l.authority, l.reference_no, l.issued_on, l.expires_on, 'RETIRED', l.updated_at, l.updated_name, NULL
                  FROM compliance.licences l WHERE NOT l.active
                ) h WHERE CAST(:dept AS text) IS NULL OR h.department = :dept
                ORDER BY h.at DESC LIMIT 500
                """).param("dept", dept).query(HistoryRow.class).list();
    }

    LicenceFile addFile(UUID licenceId, MultipartFile file, String kind) {
        String k = Values.oneOf(kind == null || kind.isBlank() ? "EVIDENCE" : kind, FILE_KINDS, "Say whether the file is evidence or a legal document.");
        LicenceView licence = get(licenceId);
        if ((k.equals("EVIDENCE") ? licence.files() : licence.legal()) >= MOST_FILES) {
            throw new BusinessRuleException("TOO_MANY_FILES", k.equals("EVIDENCE")
                    ? "A licence can have up to " + MOST_FILES + " evidence files for each term."
                    : "A licence can have up to " + MOST_FILES + " legal documents.");
        }
        Uploads.Upload u = Uploads.check(file);
        CurrentUser me = access.user();
        UUID fileId = Ids.newId();
        jdbc.sql("""
                INSERT INTO compliance.licence_files (id, licence_id, kind, file_name, content_type, size_bytes, sha256, data, uploaded_by, uploaded_name,
                    uploaded_at)
                VALUES (:id, :licence, :kind, :name, :type, :size, :sha, :data, :by, :byName, :now)
                """).param("id", fileId).param("licence", licenceId).param("kind", k).param("name", u.name()).param("type", u.type())
                .param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes()).param("by", me.id()).param("byName", me.label())
                .param("now", clock.now()).update();
        audit.record(k.equals("EVIDENCE") ? "compliance.licence_file_added" : "compliance.licence_legal_added", "compliance_licence", licenceId, null,
                Map.of("file", u.name(), "kind", k, "sha256", u.sha256()));
        return jdbc.sql(FILES + " WHERE f.id = :id").param("id", fileId).query(LicenceFile.class).single();
    }

    @Transactional(readOnly = true)
    ResponseEntity<byte[]> file(UUID fileId) {
        Map<String, Object> row = jdbc.sql("SELECT file_name, content_type, data FROM compliance.licence_files WHERE id = :id").param("id", fileId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Licence file", fileId));
        String name = (String) row.get("file_name");
        String type = (String) row.get("content_type");
        byte[] data = (byte[]) row.get("data");
        if (!type.startsWith("image/")) {
            return Uploads.download(name, type, data);
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "sandbox; default-src 'none'")
                .cacheControl(CacheControl.noStore()).body(data);
    }

    @Transactional(readOnly = true)
    List<LicenceView> list(String department, String view) {
        String dept = department(department);
        String v = view == null || view.isBlank() ? "ACTIVE" : Values.oneOf(view, VIEWS, "Choose which licences to show.");
        String where = switch (v) {
            case "IN_FORCE" -> " WHERE l.active AND (l.expires_on IS NULL OR l.expires_on >= CAST(:today AS date))";
            case "EXPIRED" -> " WHERE l.active AND l.expires_on < CAST(:today AS date)";
            case "ACTIVE" -> " WHERE l.active";
            case "RETIRED" -> " WHERE NOT l.active";
            default -> " WHERE true";
        };
        return jdbc.sql(SELECT + where + " AND (CAST(:dept AS text) IS NULL OR l.department = :dept)"
                        + " ORDER BY l.active DESC, array_position(CAST(:order AS text[]), l.department) NULLS LAST, l.expires_on NULLS LAST, l.name")
                .param("today", clock.today()).param("dept", dept).param("order", DEPARTMENTS.toArray(new String[0])).query(LicenceView.class).list();
    }

    @Transactional(readOnly = true)
    LicenceView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE l.id = :id").param("id", id).param("today", clock.today()).query(LicenceView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Licence", id));
    }

    LicenceView add(LicenceInput in) {
        Fields f = fields(in);
        if (jdbc.sql("SELECT count(*) FROM compliance.licences WHERE lower(name) = lower(:n)").param("n", f.name()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", f.name() + " is already in the register.");
        }
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO compliance.licences (id, name, authority, law, reference_no, issued_on, expires_on, renew_days_before, owner_name, note,
                    department, type_id, about, updated_by, updated_name)
                VALUES (:id, :name, :authority, :law, :ref, :issued, :expires, :renew, :owner, :note, :department, :type, :about, :by, :byName)
                """).param("id", id).param("name", f.name()).param("authority", f.authority()).param("law", f.law()).param("ref", f.referenceNo())
                .param("issued", f.issuedOn()).param("expires", f.expiresOn()).param("renew", f.renewDaysBefore()).param("owner", f.ownerName())
                .param("note", f.note()).param("department", f.department()).param("type", f.typeId()).param("about", f.about())
                .param("by", me.id()).param("byName", me.label()).update();
        LicenceView created = get(id);
        audit.record("compliance.licence_added", "compliance_licence", id, null, created);
        return created;
    }

    LicenceView change(UUID id, LicenceInput in) {
        LicenceView before = get(id);
        Fields f = fields(in);
        if (jdbc.sql("SELECT count(*) FROM compliance.licences WHERE lower(name) = lower(:n) AND id <> :id").param("n", f.name()).param("id", id)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", f.name() + " is already in the register.");
        }
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE compliance.licences SET name = :name, authority = :authority, law = :law, reference_no = :ref, issued_on = :issued, expires_on = :expires,
                    renew_days_before = :renew, owner_name = :owner, note = :note, department = :department, type_id = :type, about = :about,
                    updated_by = :by, updated_name = :byName, updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("name", f.name()).param("authority", f.authority()).param("law", f.law()).param("ref", f.referenceNo())
                .param("issued", f.issuedOn()).param("expires", f.expiresOn()).param("renew", f.renewDaysBefore()).param("owner", f.ownerName())
                .param("note", f.note()).param("department", f.department()).param("type", f.typeId()).param("about", f.about())
                .param("by", me.id()).param("byName", me.label()).param("now", clock.now()).param("id", id).update();
        LicenceView after = get(id);
        audit.record("compliance.licence_changed", "compliance_licence", id, before, after);
        return after;
    }

    LicenceView renew(UUID id, RenewInput in) {
        LicenceView before = get(id);
        if (!before.active()) {
            throw new BusinessRuleException("RETIRED", "Restore " + before.name() + " before renewing it.");
        }
        RenewInput d = in == null ? new RenewInput(null, null, null, null) : in;
        LocalDate today = clock.today();
        String ref = OperationsAccess.text(d.referenceNo(), 80, "The reference number");
        LocalDate issued = d.issuedOn() == null ? null : Values.day(d.issuedOn(), today.minusYears(2), today, "The new issue date is in the last two years.");
        LocalDate expires = Values.day(d.expiresOn(), today, today.plusYears(30), "The new expiry date is today or later.");
        if (issued != null && expires.isBefore(issued)) {
            throw new BusinessRuleException("BAD_DATE", "The new expiry date comes after the issue date.");
        }
        String note = OperationsAccess.text(d.note(), 500, "The note");
        CurrentUser me = access.user();
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                INSERT INTO compliance.licence_terms (id, licence_id, reference_no, issued_on, expires_on, renewed_at, renewed_by, renewed_name, note)
                VALUES (:id, :licence, :ref, :issued, :expires, :now, :by, :name, :note)
                """).param("id", Ids.newId()).param("licence", id).param("ref", before.referenceNo()).param("issued", before.issuedOn())
                .param("expires", before.expiresOn()).param("now", now).param("by", me.id()).param("name", me.label()).param("note", note).update();
        jdbc.sql("""
                UPDATE compliance.licences SET reference_no = :ref, issued_on = :issued, expires_on = :expires, updated_by = :by, updated_name = :name,
                    updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("ref", ref).param("issued", issued).param("expires", expires).param("by", me.id()).param("name", me.label())
                .param("now", now).param("id", id).update();
        LicenceView after = get(id);
        audit.record("compliance.licence_renewed", "compliance_licence", id, Map.of("expiresOn", String.valueOf(before.expiresOn())),
                Map.of("expiresOn", String.valueOf(after.expiresOn()), "referenceNo", String.valueOf(after.referenceNo())));
        return after;
    }

    LicenceView setActive(UUID id, boolean active) {
        LicenceView before = get(id);
        CurrentUser me = access.user();
        jdbc.sql("UPDATE compliance.licences SET active = :active, updated_by = :by, updated_name = :name, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("active", active).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        audit.record(active ? "compliance.licence_restored" : "compliance.licence_retired", "compliance_licence", id, Map.of("active", before.active()),
                Map.of("active", active));
        return get(id);
    }

    private static String department(String department) {
        return department == null || department.isBlank() ? null : Values.oneOf(department, DEPARTMENTS, "Choose a department from the list.");
    }

    private record Fields(String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, int renewDaysBefore,
                          String ownerName, String note, String department, UUID typeId, String about) {
    }

    private Fields fields(LicenceInput in) {
        LicenceInput d = in == null ? new LicenceInput(null, null, null, null, null, null, null, null, null, null, null, null) : in;
        String department = Values.oneOf(d.department(), DEPARTMENTS, "Choose the department it belongs to.");
        UUID typeId = d.typeId();
        if (typeId != null) {
            String typeDepartment = jdbc.sql("SELECT department FROM compliance.licence_types WHERE id = :id AND active").param("id", typeId)
                    .query(String.class).optional().orElse(null);
            if (!department.equals(typeDepartment)) {
                throw new BusinessRuleException("BAD_CHOICE", "Choose a licence from the department's list, or Other.");
            }
        }
        String name = OperationsAccess.requiredText(d.name(), 160, "Name the licence, permit or policy.");
        String authority = OperationsAccess.requiredText(d.authority(), 160, "Name the authority or insurer that issues it.");
        String law = OperationsAccess.text(d.law(), 200, "The law");
        String ref = OperationsAccess.text(d.referenceNo(), 80, "The reference number");
        LocalDate today = clock.today();
        LocalDate issued = d.issuedOn() == null ? null : Values.day(d.issuedOn(), today.minusYears(30), today, "The issue date is not in the future.");
        LocalDate expires = d.expiresOn() == null ? null
                : Values.day(d.expiresOn(), issued == null ? today.minusYears(30) : issued, today.plusYears(30), "The expiry date comes after the issue date.");
        int renew = Values.whole(d.renewDaysBefore() == null ? 60 : d.renewDaysBefore(), 0, 365, "Start the renewal 0 to 365 days before expiry.");
        String owner = OperationsAccess.text(d.ownerName(), 120, "The owner");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        String about = OperationsAccess.text(d.about(), 1000, "Why it matters");
        return new Fields(name, authority, law, ref, issued, expires, renew, owner, note, department, typeId, about);
    }
}
