// Corporate affairs requests: logged with an owner and a deadline, signed by the pillar approver or returned, carried out, then closed with evidence.
package com.pms.finance.compliance.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Uploads;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@Transactional
class Requests {

    static final List<String> TRIGGERS = List.of("ALERT", "PLAN", "REQUEST", "ISSUE");
    static final List<String> EVIDENCE_KINDS = List.of("MINUTES", "PHOTO", "RECEIPT", "LETTER", "REPORT", "OTHER");
    private static final List<String> OPEN = List.of("AWAITING_APPROVAL", "RETURNED", "IN_PROGRESS", "EVIDENCE_NEEDED");
    private static final int MOST_EVIDENCE = 10;

    static final String SELECT = """
            SELECT r.id, r.request_no, r.pillar, p.label AS pillar_label, r.trigger, r.title, r.details, r.owner_id, r.owner_name, r.approver_id, r.approver_name, r.due_on,
                   r.status, (r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') AND r.due_on < :today) AS overdue,
                   r.licence_id, l.name AS licence_name, r.return_reason, r.approved_at, r.approval_note, r.action_note, r.action_at, r.completed_at,
                   r.completed_name, r.cancel_reason, r.created_by, r.created_name, r.created_at,
                   (SELECT count(*) FROM compliance.evidence e WHERE e.request_id = r.id)::int AS evidence, r.done_on
            FROM compliance.requests r JOIN compliance.pillars p ON p.pillar = r.pillar LEFT JOIN compliance.licences l ON l.id = r.licence_id
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final StaffApi staff;

    Requests(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock, StaffApi staff) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.staff = staff;
    }

    record ComplianceRequestInput(String pillar, String trigger, String title, String details, String ownerId, String approverId, LocalDate dueOn, UUID licenceId,
                                  LocalDate doneOn) {
    }

    record ComplianceRequestView(UUID id, String requestNo, String pillar, String pillarLabel, String trigger, String title, String details, String ownerId, String ownerName,
                       String approverId, String approverName, LocalDate dueOn, String status, boolean overdue, UUID licenceId, String licenceName,
                       String returnReason, OffsetDateTime approvedAt, String approvalNote, String actionNote, OffsetDateTime actionAt,
                       OffsetDateTime completedAt, String completedName, String cancelReason, String createdBy, String createdName,
                       OffsetDateTime createdAt, int evidence, LocalDate doneOn) {
    }

    record RequestEventView(String step, String note, String actorName, OffsetDateTime at) {
    }

    record EvidenceView(UUID id, String kind, String fileName, String contentType, int sizeBytes, String uploadedName, OffsetDateTime uploadedAt) {
    }

    record StaffChoice(String id, String name) {
    }

    @Transactional(readOnly = true)
    List<StaffChoice> owners() {
        return people(Roles.CORPORATE_AFFAIRS_OFFICER, Roles.CORPORATE_AFFAIRS_HEAD);
    }

    @Transactional(readOnly = true)
    List<StaffChoice> approvers() {
        return people(Roles.CORPORATE_AFFAIRS_HEAD, Roles.EXECUTIVE);
    }

    ComplianceRequestView create(ComplianceRequestInput in) {
        CurrentUser me = access.user();
        Fields f = fields(in, me);
        UUID id = Ids.newId();
        if (f.doneOn() != null) {
            return logDone(id, f, me);
        }
        jdbc.sql("""
                INSERT INTO compliance.requests (id, request_no, pillar, trigger, title, details, owner_id, owner_name, approver_id, approver_name, due_on,
                    licence_id, created_by, created_name)
                VALUES (:id, :no, :pillar, :trigger, :title, :details, :owner, :ownerName, :approver, :approverName, :due, :licence, :by, :name)
                """).param("id", id).param("no", numbers.next("CAC", clock.today().getYear())).param("pillar", f.pillar()).param("trigger", f.trigger())
                .param("title", f.title()).param("details", f.details()).param("owner", f.owner().id()).param("ownerName", f.owner().name())
                .param("approver", f.approver().id()).param("approverName", f.approver().name()).param("due", f.dueOn()).param("licence", f.licenceId())
                .param("by", me.id()).param("name", me.label()).update();
        event(id, "SUBMITTED", null, me);
        ComplianceRequestView created = get(id);
        audit.record("compliance.request_submitted", "compliance_request", id, null, Map.of("no", created.requestNo(), "pillar", f.pillar(),
                "title", f.title(), "approver", f.approver().name()));
        return created;
    }

    private ComplianceRequestView logDone(UUID id, Fields f, CurrentUser me) {
        String note = "Done on " + f.doneOn().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        jdbc.sql("""
                INSERT INTO compliance.requests (id, request_no, pillar, trigger, title, details, owner_id, owner_name, due_on, licence_id, done_on, status,
                    action_note, action_at, created_by, created_name)
                VALUES (:id, :no, :pillar, :trigger, :title, :details, :owner, :ownerName, :due, :licence, :done, 'EVIDENCE_NEEDED', :note, :at, :by, :name)
                """).param("id", id).param("no", numbers.next("CAC", clock.today().getYear())).param("pillar", f.pillar()).param("trigger", f.trigger())
                .param("title", f.title()).param("details", f.details()).param("owner", f.owner().id()).param("ownerName", f.owner().name())
                .param("due", f.dueOn()).param("licence", f.licenceId()).param("done", f.doneOn()).param("note", note)
                .param("at", f.doneOn().atStartOfDay(clock.zone()).toOffsetDateTime()).param("by", me.id()).param("name", me.label()).update();
        event(id, "SUBMITTED", "Logged as already done", me);
        event(id, "ACTION_DONE", note, me);
        ComplianceRequestView created = get(id);
        audit.record("compliance.request_logged_done", "compliance_request", id, null, Map.of("no", created.requestNo(), "pillar", f.pillar(),
                "title", f.title(), "doneOn", f.doneOn().toString()));
        return created;
    }

    @Transactional(readOnly = true)
    List<ComplianceRequestView> dashboardItems(LocalDate from, LocalDate to) {
        return jdbc.sql(SELECT + """
                 WHERE r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')
                    OR (r.status = 'COMPLETED' AND r.completed_at >= :from AND r.completed_at < :to)
                ORDER BY r.status = 'COMPLETED', r.due_on, r.created_at LIMIT 500
                """).param("today", clock.today()).param("from", from.atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("to", to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime()).query(ComplianceRequestView.class).list();
    }

    ComplianceRequestView change(UUID id, ComplianceRequestInput in) {
        ComplianceRequestView before = get(id);
        CurrentUser me = access.user();
        requireAuthorOrOwner(before, me);
        if (!before.status().equals("AWAITING_APPROVAL") && !before.status().equals("RETURNED")) {
            throw new BusinessRuleException("NOT_EDITABLE", before.requestNo() + " is " + label(before.status()) + " and can no longer be changed.");
        }
        if (in != null && in.doneOn() != null) {
            throw new BusinessRuleException("NOT_EDITABLE", "Log something already done as a new item.");
        }
        Fields f = fields(in, me);
        if (f.approver().id().equals(before.createdBy())) {
            throw new BusinessRuleException("OWN_REQUEST", "The approver cannot be the person who logged the request.");
        }
        jdbc.sql("""
                UPDATE compliance.requests SET pillar = :pillar, trigger = :trigger, title = :title, details = :details, owner_id = :owner,
                    owner_name = :ownerName, approver_id = :approver, approver_name = :approverName, due_on = :due, licence_id = :licence,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status IN ('AWAITING_APPROVAL','RETURNED')
                """).param("pillar", f.pillar()).param("trigger", f.trigger()).param("title", f.title()).param("details", f.details())
                .param("owner", f.owner().id()).param("ownerName", f.owner().name()).param("approver", f.approver().id())
                .param("approverName", f.approver().name()).param("due", f.dueOn()).param("licence", f.licenceId()).param("now", clock.now())
                .param("id", id).update();
        event(id, "CHANGED", null, me);
        ComplianceRequestView after = get(id);
        audit.record("compliance.request_changed", "compliance_request", id, before, after);
        return after;
    }

    ComplianceRequestView resubmit(UUID id) {
        ComplianceRequestView before = get(id);
        CurrentUser me = access.user();
        requireAuthorOrOwner(before, me);
        move(before, "RETURNED", "AWAITING_APPROVAL");
        event(id, "RESUBMITTED", null, me);
        audit.record("compliance.request_resubmitted", "compliance_request", id, Map.of("status", before.status()), Map.of("status", "AWAITING_APPROVAL"));
        return get(id);
    }

    ComplianceRequestView approve(UUID id, String note) {
        ComplianceRequestView before = get(id);
        CurrentUser me = assignedApprover(before);
        String n = OperationsAccess.text(note, 500, "The note");
        int changed = jdbc.sql("""
                UPDATE compliance.requests SET status = 'IN_PROGRESS', approved_at = :now, approval_note = :note, approver_id = :me, approver_name = :name,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'AWAITING_APPROVAL'
                """).param("now", clock.now()).param("note", n).param("me", me.id()).param("name", me.label()).param("id", id).update();
        changed(changed, before);
        event(id, "APPROVED", n, me);
        audit.record("compliance.request_approved", "compliance_request", id, Map.of("status", before.status()), Map.of("status", "IN_PROGRESS",
                "approver", me.label()));
        return get(id);
    }

    ComplianceRequestView returnToOwner(UUID id, String reason) {
        ComplianceRequestView before = get(id);
        CurrentUser me = assignedApprover(before);
        String r = OperationsAccess.requiredText(reason, 500, "Say what has to change before you sign.");
        int changed = jdbc.sql("""
                UPDATE compliance.requests SET status = 'RETURNED', return_reason = :reason, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'AWAITING_APPROVAL'
                """).param("reason", r).param("now", clock.now()).param("id", id).update();
        changed(changed, before);
        event(id, "RETURNED", r, me);
        audit.record("compliance.request_returned", "compliance_request", id, Map.of("status", before.status()), Map.of("status", "RETURNED", "reason", r));
        return get(id);
    }

    ComplianceRequestView actionDone(UUID id, String note) {
        ComplianceRequestView before = get(id);
        CurrentUser me = access.user();
        requireOwnerOrTeam(before, me);
        String n = OperationsAccess.requiredText(note, 1000, "Say what was done.");
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE compliance.requests SET status = 'EVIDENCE_NEEDED', action_note = :note, action_at = :now, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'IN_PROGRESS'
                """).param("note", n).param("now", now).param("id", id).update();
        changed(changed, before);
        event(id, "ACTION_DONE", n, me);
        audit.record("compliance.action_done", "compliance_request", id, Map.of("status", before.status()), Map.of("status", "EVIDENCE_NEEDED", "note", n));
        long sinceApproval = jdbc.sql("""
                SELECT count(*) FROM compliance.evidence e JOIN compliance.requests r ON r.id = e.request_id
                WHERE e.request_id = :id AND e.uploaded_at >= r.approved_at
                """).param("id", id).query(Long.class).single();
        if (sinceApproval > 0) {
            complete(id, me);
        }
        return get(id);
    }

    EvidenceView addEvidence(UUID id, String kind, MultipartFile file) {
        ComplianceRequestView before = get(id);
        CurrentUser me = access.user();
        requireOwnerOrTeam(before, me);
        if (before.status().equals("CANCELLED")) {
            throw new BusinessRuleException("NOT_OPEN", "Evidence can't be filed on a cancelled request.");
        }
        if (before.evidence() >= MOST_EVIDENCE) {
            throw new BusinessRuleException("TOO_MANY_FILES", "A request can have up to " + MOST_EVIDENCE + " evidence files.");
        }
        String k = Values.oneOf(kind == null || kind.isBlank() ? "OTHER" : kind, EVIDENCE_KINDS, "Choose what the file is.");
        Uploads.Upload u = Uploads.check(file);
        UUID evidenceId = Ids.newId();
        jdbc.sql("""
                INSERT INTO compliance.evidence (id, request_id, kind, file_name, content_type, size_bytes, sha256, data, uploaded_by, uploaded_name, uploaded_at)
                VALUES (:id, :request, :kind, :name, :type, :size, :sha, :data, :by, :byName, :now)
                """).param("id", evidenceId).param("request", id).param("kind", k).param("name", u.name()).param("type", u.type())
                .param("size", u.bytes().length).param("sha", u.sha256()).param("data", u.bytes()).param("by", me.id()).param("byName", me.label())
                .param("now", clock.now()).update();
        event(id, "EVIDENCE_FILED", u.name(), me);
        audit.record("compliance.evidence_filed", "compliance_request", id, null, Map.of("file", u.name(), "kind", k, "sha256", u.sha256()));
        if (before.status().equals("EVIDENCE_NEEDED")) {
            complete(id, me);
        }
        return evidence(id).stream().filter(e -> e.id().equals(evidenceId)).findFirst().orElseThrow();
    }

    ComplianceRequestView cancel(UUID id, String reason) {
        ComplianceRequestView before = get(id);
        CurrentUser me = access.user();
        boolean mine = me.id().equals(before.createdBy()) || me.id().equals(before.ownerId());
        if (!mine && !(me.has(Permission.COMPLIANCE_APPROVE) && me.has(Permission.COMPLIANCE_MANAGE))) {
            throw new BusinessRuleException("FORBIDDEN", "Only the person who logged it, its owner or the head of corporate affairs cancels a request.");
        }
        if (!OPEN.contains(before.status())) {
            throw new BusinessRuleException("NOT_OPEN", before.requestNo() + " is " + label(before.status()) + ".");
        }
        String r = OperationsAccess.requiredText(reason, 500, "Say why the request is cancelled.");
        int changed = jdbc.sql("""
                UPDATE compliance.requests SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :by, cancelled_name = :name, cancelled_at = :now,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')
                """).param("reason", r).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        changed(changed, before);
        event(id, "CANCELLED", r, me);
        audit.record("compliance.request_cancelled", "compliance_request", id, Map.of("status", before.status()), Map.of("status", "CANCELLED", "reason", r));
        return get(id);
    }

    @Transactional(readOnly = true)
    ComplianceRequestView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).param("today", clock.today()).query(ComplianceRequestView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Request", id));
    }

    @Transactional(readOnly = true)
    Map<String, Object> detail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("request", get(id));
        out.put("events", jdbc.sql("SELECT step, note, actor_name, at FROM compliance.events WHERE request_id = :id ORDER BY at, id")
                .param("id", id).query(RequestEventView.class).list());
        out.put("evidence", evidence(id));
        return out;
    }

    @Transactional(readOnly = true)
    List<String> pillarCodes(boolean activeOnly) {
        return jdbc.sql("SELECT pillar FROM compliance.pillars" + (activeOnly ? " WHERE active" : "") + " ORDER BY position").query(String.class).list();
    }

    @Transactional(readOnly = true)
    List<ComplianceRequestView> list(String filter, String pillar) {
        CurrentUser me = access.user();
        String f = filter == null || filter.isBlank() ? "OPEN" : Values.oneOf(filter,
                List.of("OPEN", "MINE", "APPROVALS", "OVERDUE", "COMPLETED", "CANCELLED", "ALL"), "Choose which requests to show.");
        String where = switch (f) {
            case "OPEN" -> " WHERE r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')";
            case "MINE" -> " WHERE r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') AND (r.owner_id = :me OR r.created_by = :me)";
            case "APPROVALS" -> " WHERE r.status = 'AWAITING_APPROVAL' AND (r.approver_id = :me OR (CAST(:head AS boolean) AND r.created_by <> :me))";
            case "OVERDUE" -> " WHERE r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') AND r.due_on < :today";
            case "COMPLETED" -> " WHERE r.status = 'COMPLETED' AND r.completed_at >= :from";
            case "CANCELLED" -> " WHERE r.status = 'CANCELLED' AND r.cancelled_at >= :from";
            default -> " WHERE r.created_at >= :from";
        };
        String p = pillar == null || pillar.isBlank() ? null : Values.oneOf(pillar, pillarCodes(false), "Choose a pillar.");
        if (p != null) {
            where += " AND r.pillar = :pillar";
        }
        return jdbc.sql(SELECT + where + " ORDER BY r.due_on, r.created_at LIMIT 500").param("me", me.id()).param("head", head(me)).param("today", clock.today())
                .param("from", clock.now().minusDays(400)).param("pillar", p).query(ComplianceRequestView.class).list();
    }

    @Transactional(readOnly = true)
    List<EvidenceView> evidence(UUID requestId) {
        return jdbc.sql("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM compliance.evidence
                WHERE request_id = :id ORDER BY uploaded_at
                """).param("id", requestId).query(EvidenceView.class).list();
    }

    @Transactional(readOnly = true)
    ResponseEntity<byte[]> download(UUID evidenceId) {
        Map<String, Object> row = jdbc.sql("SELECT file_name, content_type, data FROM compliance.evidence WHERE id = :id").param("id", evidenceId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Evidence", evidenceId));
        return Uploads.download((String) row.get("file_name"), (String) row.get("content_type"), (byte[]) row.get("data"));
    }

    static String label(String status) {
        return switch (status) {
            case "AWAITING_APPROVAL" -> "awaiting approval";
            case "RETURNED" -> "returned";
            case "IN_PROGRESS" -> "in progress";
            case "EVIDENCE_NEEDED" -> "waiting for evidence";
            case "COMPLETED" -> "completed";
            default -> "cancelled";
        };
    }

    private void complete(UUID id, CurrentUser me) {
        int changed = jdbc.sql("""
                UPDATE compliance.requests SET status = 'COMPLETED', completed_at = :now, completed_by = :by, completed_name = :name, version = version + 1,
                    updated_at = :now
                WHERE id = :id AND status = 'EVIDENCE_NEEDED'
                """).param("now", clock.now()).param("by", me.id()).param("name", me.label()).param("id", id).update();
        if (changed > 0) {
            event(id, "COMPLETED", null, me);
            audit.record("compliance.request_completed", "compliance_request", id, Map.of("status", "EVIDENCE_NEEDED"), Map.of("status", "COMPLETED"));
        }
    }

    private CurrentUser assignedApprover(ComplianceRequestView r) {
        CurrentUser me = access.decider(Permission.COMPLIANCE_APPROVE, r.createdBy(), "pillar approver");
        if (!r.status().equals("AWAITING_APPROVAL")) {
            throw new BusinessRuleException("WRONG_STATUS", r.requestNo() + " is " + label(r.status()) + ".");
        }
        if (!me.id().equals(r.approverId()) && !head(me)) {
            throw new BusinessRuleException("NOT_YOUR_APPROVAL", r.requestNo() + " waits for " + r.approverName() + "'s signature.");
        }
        return me;
    }

    static boolean head(CurrentUser me) {
        return me.has(Permission.COMPLIANCE_APPROVE) && me.has(Permission.COMPLIANCE_MANAGE);
    }

    private static void requireAuthorOrOwner(ComplianceRequestView r, CurrentUser me) {
        if (!me.id().equals(r.createdBy()) && !me.id().equals(r.ownerId())) {
            throw new BusinessRuleException("FORBIDDEN", "Only the person who logged " + r.requestNo() + " or its owner changes it.");
        }
    }

    private static void requireOwnerOrTeam(ComplianceRequestView r, CurrentUser me) {
        if (!me.id().equals(r.ownerId()) && !me.has(Permission.COMPLIANCE_MANAGE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only the owner or the corporate affairs team carries out " + r.requestNo() + ".");
        }
    }

    private void move(ComplianceRequestView before, String from, String to) {
        int changed = jdbc.sql("UPDATE compliance.requests SET status = :to, version = version + 1, updated_at = :now WHERE id = :id AND status = :from")
                .param("to", to).param("now", clock.now()).param("id", before.id()).param("from", from).update();
        if (changed == 0) {
            throw new BusinessRuleException("WRONG_STATUS", before.requestNo() + " is " + label(before.status()) + ".");
        }
    }

    private static void changed(int rows, ComplianceRequestView before) {
        if (rows == 0) {
            throw new BusinessRuleException("WRONG_STATUS", before.requestNo() + " is " + label(before.status()) + ".");
        }
    }

    private void event(UUID requestId, String step, String note, CurrentUser me) {
        jdbc.sql("INSERT INTO compliance.events (id, request_id, step, note, actor_id, actor_name, at) VALUES (:id, :request, :step, :note, :by, :name, :now)")
                .param("id", Ids.newId()).param("request", requestId).param("step", step).param("note", note).param("by", me.id()).param("name", me.label())
                .param("now", clock.now()).update();
    }

    private record Fields(String pillar, String trigger, String title, String details, StaffChoice owner, StaffChoice approver, LocalDate dueOn, UUID licenceId,
                          LocalDate doneOn) {
    }

    private Fields fields(ComplianceRequestInput in, CurrentUser me) {
        ComplianceRequestInput d = in == null ? new ComplianceRequestInput(null, null, null, null, null, null, null, null, null) : in;
        String pillar = Values.oneOf(d.pillar(), pillarCodes(true), "Choose a pillar in use.");
        String trigger = d.trigger() == null || d.trigger().isBlank() ? "REQUEST"
                : Values.oneOf(d.trigger(), TRIGGERS, "Say what triggered it: an alert, a plan, a request or an issue.");
        String title = OperationsAccess.requiredText(d.title(), 200, "Give the request a short title.");
        String details = OperationsAccess.requiredText(d.details(), 4000, "Describe what is needed.");
        if (title.length() < 3 || details.length() < 5) {
            throw new BusinessRuleException("REQUIRED", "Give a title and describe what is needed.");
        }
        String ownerId = d.ownerId() == null || d.ownerId().isBlank() ? me.id() : d.ownerId().strip();
        StaffChoice owner = ownerId.equals(me.id()) && me.has(Permission.COMPLIANCE_MANAGE) ? new StaffChoice(me.id(), me.label())
                : owners().stream().filter(p -> p.id().equals(ownerId)).findFirst()
                        .orElseThrow(() -> new BusinessRuleException("BAD_OWNER", "Choose an owner from the corporate affairs team."));
        LocalDate today = clock.today();
        UUID licence = d.licenceId();
        if (licence != null && jdbc.sql("SELECT count(*) FROM compliance.licences WHERE id = :id AND active").param("id", licence).query(Long.class).single() == 0) {
            throw new BusinessRuleException("NOT_FOUND", "That licence was not found.");
        }
        if (d.doneOn() != null) {
            LocalDate done = Values.day(d.doneOn(), today.minusYears(1), today, "It was done in the last 12 months.");
            return new Fields(pillar, trigger, title, details, owner, null, today, licence, done);
        }
        String approverId = d.approverId() == null || d.approverId().isBlank()
                ? jdbc.sql("SELECT approver_id FROM compliance.pillars WHERE pillar = :p").param("p", pillar).query(String.class).optional().orElse(null)
                : d.approverId().strip();
        if (approverId == null) {
            throw new BusinessRuleException("NO_APPROVER", "Choose who signs the request (the pillar has no approver set).");
        }
        if (approverId.equals(me.id()) || approverId.equals(owner.id())) {
            throw new BusinessRuleException("OWN_REQUEST", "Someone other than you and the owner signs the request.");
        }
        StaffChoice approver = approvers().stream().filter(p -> p.id().equals(approverId)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("BAD_APPROVER", "Choose an approver: the head of corporate affairs or an executive."));
        LocalDate due = Values.day(d.dueOn(), today, today.plusYears(2), "Choose a deadline from today to two years ahead.");
        return new Fields(pillar, trigger, title, details, owner, approver, due, licence, null);
    }

    private record Cached(java.time.Instant at, List<StaffChoice> people) {
    }

    private final Map<String, Cached> cache = new java.util.concurrent.ConcurrentHashMap<>();

    private List<StaffChoice> people(String... roles) {
        String key = String.join(",", roles);
        java.time.Instant now = clock.instant();
        Cached hit = cache.get(key);
        if (hit != null && hit.at().plusSeconds(60).isAfter(now)) {
            return hit.people();
        }
        try {
            List<StaffChoice> found = Stream.of(roles).flatMap(r -> staff.withRole(r).stream()).filter(StaffApi.Member::enabled)
                    .map(m -> new StaffChoice(m.id(), m.name() == null || m.name().isBlank() ? m.username() : m.name()))
                    .collect(java.util.stream.Collectors.toMap(StaffChoice::id, p -> p, (a, b) -> a, LinkedHashMap::new)).values().stream()
                    .sorted(Comparator.comparing(StaffChoice::name, String.CASE_INSENSITIVE_ORDER)).toList();
            cache.put(key, new Cached(now, found));
            return found;
        } catch (RuntimeException e) {
            throw new BusinessRuleException("STAFF_UNAVAILABLE", "The staff list could not be reached. Try again in a moment.");
        }
    }
}
