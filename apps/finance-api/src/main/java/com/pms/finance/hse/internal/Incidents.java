// Incidents, near misses and staff safety reports with escalation, stop work, investigation, statutory notice and lessons, and the corrective actions HSE verifies.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Incidents {

    static final List<String> KINDS = List.of("OBSERVATION", "NEAR_MISS", "FIRST_AID", "MEDICAL_TREATMENT", "RESTRICTED_WORK", "LOST_TIME",
            "FATALITY", "PROPERTY_DAMAGE", "FIRE", "ENVIRONMENTAL", "VEHICLE", "CHEMICAL_EXPOSURE", "UNSAFE_EQUIPMENT", "NON_COMPLIANCE");
    static final List<String> STAFF_KINDS = List.of("OBSERVATION", "NEAR_MISS", "FIRST_AID", "FATALITY", "PROPERTY_DAMAGE", "FIRE", "ENVIRONMENTAL",
            "VEHICLE", "CHEMICAL_EXPOSURE", "UNSAFE_EQUIPMENT", "NON_COMPLIANCE");
    static final List<String> INJURIES = List.of("FIRST_AID", "MEDICAL_TREATMENT", "RESTRICTED_WORK", "LOST_TIME", "FATALITY");
    static final List<String> SERIOUS = List.of("MEDICAL_TREATMENT", "RESTRICTED_WORK", "LOST_TIME", "FATALITY", "PROPERTY_DAMAGE", "FIRE",
            "ENVIRONMENTAL", "VEHICLE", "CHEMICAL_EXPOSURE");
    static final List<String> REPORTABLE = List.of("LOST_TIME", "FATALITY");
    static final List<String> POTENTIALS = List.of("LOW", "MEDIUM", "HIGH", "MAJOR");
    static final List<String> PEOPLE = List.of("EMPLOYEE", "CONTRACTOR", "VISITOR", "THIRD_PARTY");
    static final List<String> SOURCES = List.of("INCIDENT", "INSPECTION", "RISK", "OTHER");
    static final List<String> PRIORITIES = List.of("HIGH", "MEDIUM", "LOW");
    private static final int MOST_STAFF_REPORTS_A_DAY = 20;

    private static final String SELECT = """
            SELECT i.id, i.incident_no, i.kind, i.occurred_at, i.area, i.description, i.immediate_action, i.person_name, i.person_type,
                   i.days_lost, i.root_cause, i.status, i.from_staff, i.reported_by, i.reported_name, i.reported_at, i.reviewed_name,
                   i.reviewed_at, i.closed_name, i.closed_at, i.close_note, i.department, i.danger_now, i.potential, i.escalated_at,
                   i.work_stopped_at, i.work_stopped_name, i.work_stop_note, i.work_resumed_at, i.work_resumed_name, i.work_resume_note,
                   i.authority, i.authority_notified_on, i.authority_ref, i.lessons,
                   (SELECT count(*) FROM hse.actions a WHERE a.source_id = i.id AND a.status = 'OPEN')::int AS open_actions,
                   (SELECT count(*) FROM hse.actions a WHERE a.source_id = i.id AND a.status = 'DONE')::int AS unverified_actions,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_id = i.id)::int AS files
            FROM hse.incidents i
            """;

    private static final String ACTIONS = """
            SELECT a.id, a.action_no, a.source, a.source_id, a.source_no, a.title, a.owner_name, a.due_on, a.status, a.priority, a.department,
                   (a.status = 'OPEN' AND a.due_on < :today) AS overdue, a.done_note, a.done_by, a.done_name, a.done_at, a.verified_name,
                   a.verified_at, a.verify_note, a.reworks, a.rework_note, a.escalation, a.escalated_at, a.cancel_reason, a.created_name,
                   a.created_at, (SELECT count(*) FROM hse.files f WHERE f.subject_type = 'ACTION' AND f.subject_id = a.id)::int AS evidence
            FROM hse.actions a
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final HseEscalation escalation;

    Incidents(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock, HseEscalation escalation) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.escalation = escalation;
    }

    record IncidentInput(String kind, OffsetDateTime occurredAt, String area, String description, String immediateAction, String personName,
                         String personType, Integer daysLost, String rootCause, String department, Boolean dangerNow, String potential,
                         Boolean workStopped) {
    }

    record CloseInput(String note, String rootCause, String lessons) {
    }

    record AuthorityInput(String authority, LocalDate notifiedOn, String reference) {
    }

    record VerifyInput(Boolean effective, String note, LocalDate dueOn) {
    }

    record IncidentView(UUID id, String incidentNo, String kind, OffsetDateTime occurredAt, String area, String description, String immediateAction,
                        String personName, String personType, int daysLost, String rootCause, String status, boolean fromStaff, String reportedBy,
                        String reportedName, OffsetDateTime reportedAt, String reviewedName, OffsetDateTime reviewedAt, String closedName,
                        OffsetDateTime closedAt, String closeNote, String department, boolean dangerNow, String potential, OffsetDateTime escalatedAt,
                        OffsetDateTime workStoppedAt, String workStoppedName, String workStopNote, OffsetDateTime workResumedAt,
                        String workResumedName, String workResumeNote, String authority, LocalDate authorityNotifiedOn, String authorityRef,
                        String lessons, int openActions, int unverifiedActions, int files) {
    }

    record ActionInput(String source, UUID sourceId, String title, String ownerName, LocalDate dueOn, String priority, String department) {
    }

    record ActionView(UUID id, String actionNo, String source, UUID sourceId, String sourceNo, String title, String ownerName, LocalDate dueOn,
                      String status, String priority, String department, boolean overdue, String doneNote, String doneBy, String doneName,
                      OffsetDateTime doneAt, String verifiedName, OffsetDateTime verifiedAt, String verifyNote, int reworks, String reworkNote,
                      int escalation, OffsetDateTime escalatedAt, String cancelReason, String createdName, OffsetDateTime createdAt, int evidence) {
    }

    record Lesson(String incidentNo, String kind, String area, String department, String lessons, OffsetDateTime closedAt) {
    }

    IncidentView report(IncidentInput in) {
        CurrentUser me = access.user();
        IncidentInput d = in == null ? empty() : in;
        String kind = Values.oneOf(d.kind(), STAFF_KINDS, "Choose what happened.");
        long today = jdbc.sql("SELECT count(*) FROM hse.incidents WHERE reported_by = :me AND reported_at >= :from")
                .param("me", me.id()).param("from", clock.today().atStartOfDay(clock.zone()).toOffsetDateTime()).query(Long.class).single();
        if (today >= MOST_STAFF_REPORTS_A_DAY) {
            throw new BusinessRuleException("TOO_MANY_REPORTS", "You have sent " + MOST_STAFF_REPORTS_A_DAY + " reports today. Speak to the HSE office directly.");
        }
        return insert(kind, d, 30, me, !me.has(Permission.HSE_MANAGE));
    }

    IncidentView record(IncidentInput in) {
        CurrentUser me = access.user();
        IncidentInput d = in == null ? empty() : in;
        String kind = Values.oneOf(d.kind(), KINDS, "Choose the kind of incident.");
        return insert(kind, d, 365, me, false);
    }

    private IncidentView insert(String kind, IncidentInput d, int mostDaysAgo, CurrentUser me, boolean fromStaff) {
        Fields f = fields(kind, d, mostDaysAgo, !fromStaff);
        UUID id = Ids.newId();
        OffsetDateTime now = clock.now();
        boolean stopped = Boolean.TRUE.equals(d.workStopped());
        jdbc.sql("""
                INSERT INTO hse.incidents (id, incident_no, kind, occurred_at, area, description, immediate_action, person_name, person_type,
                    days_lost, root_cause, from_staff, reported_by, reported_name, reported_at, reviewed_by, reviewed_name, reviewed_at,
                    department, danger_now, potential, work_stopped_at, work_stopped_by, work_stopped_name, work_stop_note)
                VALUES (:id, :no, :kind, :at, :area, :description, :action, :person, :personType, :days, :cause, :fromStaff, :by, :name, :now,
                    :reviewedBy, :reviewedName, :reviewedAt, :department, :danger, :potential, :stoppedAt, :stoppedBy, :stoppedName, :stopNote)
                """).param("id", id).param("no", numbers.next("INC", clock.today().getYear())).param("kind", kind).param("at", f.occurredAt())
                .param("area", f.area()).param("description", f.description()).param("action", f.immediateAction()).param("person", f.personName())
                .param("personType", f.personType()).param("days", f.daysLost()).param("cause", f.rootCause()).param("fromStaff", fromStaff)
                .param("by", me.id()).param("name", me.label()).param("now", now).param("reviewedBy", fromStaff ? null : me.id())
                .param("reviewedName", fromStaff ? null : me.label()).param("reviewedAt", fromStaff ? null : now).param("department", f.department())
                .param("danger", f.dangerNow() || stopped).param("potential", f.potential()).param("stoppedAt", stopped ? now : null)
                .param("stoppedBy", stopped ? me.id() : null).param("stoppedName", stopped ? me.label() : null)
                .param("stopNote", stopped ? "Stopped when it was reported" : null).update();
        IncidentView created = get(id);
        audit.record(fromStaff ? "hse.concern_reported" : "hse.incident_recorded", "hse_incident", id, null,
                Map.of("no", created.incidentNo(), "kind", kind, "area", f.area(), "dangerNow", created.dangerNow(), "workStopped", stopped));
        escalation.incident(created);
        return get(id);
    }

    IncidentView change(UUID id, IncidentInput in) {
        IncidentView before = get(id);
        if ("CLOSED".equals(before.status())) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is closed.");
        }
        IncidentInput d = in == null ? empty() : in;
        String kind = Values.oneOf(d.kind(), KINDS, "Choose the kind of incident.");
        Fields f = fields(kind, d, 365, true);
        CurrentUser me = access.user();
        int changed = jdbc.sql("""
                UPDATE hse.incidents SET kind = :kind, occurred_at = :at, area = :area, description = :description, immediate_action = :action,
                    person_name = :person, person_type = :personType, days_lost = :days, root_cause = :cause, department = :department,
                    danger_now = :danger, potential = :potential,
                    reviewed_by = coalesce(reviewed_by, :me), reviewed_name = coalesce(reviewed_name, :meName), reviewed_at = coalesce(reviewed_at, :now),
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status <> 'CLOSED'
                """).param("kind", kind).param("at", f.occurredAt()).param("area", f.area()).param("description", f.description())
                .param("action", f.immediateAction()).param("person", f.personName()).param("personType", f.personType()).param("days", f.daysLost())
                .param("cause", f.rootCause()).param("department", f.department()).param("danger", f.dangerNow()).param("potential", f.potential())
                .param("me", me.id()).param("meName", me.label()).param("now", clock.now()).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is closed.");
        }
        IncidentView after = get(id);
        audit.record("hse.incident_changed", "hse_incident", id, before, after);
        escalation.incident(after);
        return get(id);
    }

    IncidentView investigate(UUID id) {
        IncidentView before = get(id);
        CurrentUser me = access.user();
        int changed = jdbc.sql("""
                UPDATE hse.incidents SET status = 'INVESTIGATING', reviewed_by = coalesce(reviewed_by, :me), reviewed_name = coalesce(reviewed_name, :meName),
                    reviewed_at = coalesce(reviewed_at, :now), version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'REPORTED'
                """).param("me", me.id()).param("meName", me.label()).param("now", clock.now()).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("NOT_REPORTED", before.incidentNo() + " is already " + before.status().toLowerCase() + ".");
        }
        audit.record("hse.investigation_started", "hse_incident", id, Map.of("status", before.status()), Map.of("status", "INVESTIGATING"));
        return get(id);
    }

    IncidentView stopWork(UUID id, String note) {
        CurrentUser me = access.user();
        if (!me.has(Permission.HSE_MANAGE) && !me.has(Permission.OPERATIONS_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only HSE staff or the operations supervisor can stop work on an incident.");
        }
        IncidentView before = get(id);
        if ("CLOSED".equals(before.status())) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is closed.");
        }
        if (stopped(before)) {
            throw new BusinessRuleException("ALREADY_STOPPED", "Work is already stopped for " + before.incidentNo() + ".");
        }
        String n = OperationsAccess.requiredText(note, 500, "Say which work is stopped and where.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE hse.incidents SET work_stopped_at = :now, work_stopped_by = :me, work_stopped_name = :meName, work_stop_note = :note,
                    work_resumed_at = NULL, work_resumed_by = NULL, work_resumed_name = NULL, work_resume_note = NULL, danger_now = true,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status <> 'CLOSED'
                """).param("now", now).param("me", me.id()).param("meName", me.label()).param("note", n).param("id", id).update();
        audit.record("hse.work_stopped", "hse_incident", id, null, Map.of("no", before.incidentNo(), "note", n));
        escalation.incident(get(id));
        return get(id);
    }

    IncidentView resumeWork(UUID id, String note) {
        access.require(Permission.HSE_APPROVE, "let work restart; the HSE manager does that once the controls are in place");
        IncidentView before = get(id);
        if (!stopped(before)) {
            throw new BusinessRuleException("NOT_STOPPED", "Work is not stopped for " + before.incidentNo() + ".");
        }
        String n = OperationsAccess.requiredText(note, 1000, "Say which controls are now in place.");
        CurrentUser me = access.user();
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE hse.incidents SET work_resumed_at = :now, work_resumed_by = :me, work_resumed_name = :meName, work_resume_note = :note,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND work_stopped_at IS NOT NULL AND work_resumed_at IS NULL
                """).param("now", now).param("me", me.id()).param("meName", me.label()).param("note", n).param("id", id).update();
        audit.record("hse.work_resumed", "hse_incident", id, null, Map.of("no", before.incidentNo(), "controls", n));
        return get(id);
    }

    IncidentView notifyAuthority(UUID id, AuthorityInput in) {
        IncidentView before = get(id);
        if ("CLOSED".equals(before.status())) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is closed.");
        }
        AuthorityInput d = in == null ? new AuthorityInput(null, null, null) : in;
        String authority = OperationsAccess.requiredText(d.authority(), 120, "Name the authority that was told, for example the Factories Inspectorate.");
        if (authority.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Name the authority that was told.");
        }
        LocalDate happened = before.occurredAt().atZoneSameInstant(clock.zone()).toLocalDate();
        LocalDate on = Values.day(d.notifiedOn(), happened, clock.today(), "Choose the day it was reported, from the day it happened to today.");
        String reference = OperationsAccess.text(d.reference(), 80, "The reference");
        jdbc.sql("""
                UPDATE hse.incidents SET authority = :authority, authority_notified_on = :on, authority_ref = :ref, version = version + 1, updated_at = :now
                WHERE id = :id AND status <> 'CLOSED'
                """).param("authority", authority).param("on", on).param("ref", reference).param("now", clock.now()).param("id", id).update();
        audit.record("hse.authority_notified", "hse_incident", id, null, Map.of("no", before.incidentNo(), "authority", authority, "on", on));
        return get(id);
    }

    IncidentView close(UUID id, CloseInput in) {
        IncidentView before = get(id);
        if ("CLOSED".equals(before.status())) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is already closed.");
        }
        boolean significant = significant(before);
        if (significant) {
            access.require(Permission.HSE_APPROVE, "close an incident with consequences or high potential; the HSE manager closes it");
        }
        CloseInput d = in == null ? new CloseInput(null, null, null) : in;
        String note = OperationsAccess.requiredText(d.note(), 1000, "Say how it was dealt with before closing it.");
        String cause = OperationsAccess.text(d.rootCause(), 2000, "The root cause");
        String rootCause = cause != null ? cause : before.rootCause();
        if (significant && rootCause == null) {
            throw new BusinessRuleException("ROOT_CAUSE_REQUIRED", "Record the root cause found in the investigation before closing it.");
        }
        String lessons = OperationsAccess.text(d.lessons(), 2000, "The lessons");
        if (significant && lessons == null) {
            throw new BusinessRuleException("LESSONS_REQUIRED", "Say what others should learn from it, so the lesson can be shared.");
        }
        if (before.openActions() > 0) {
            throw new BusinessRuleException("OPEN_ACTIONS", before.incidentNo() + " still has " + before.openActions()
                    + (before.openActions() == 1 ? " open action" : " open actions") + ". Finish or cancel them first.");
        }
        if (before.unverifiedActions() > 0) {
            throw new BusinessRuleException("UNVERIFIED_ACTIONS", before.incidentNo() + " has " + before.unverifiedActions()
                    + (before.unverifiedActions() == 1 ? " action" : " actions") + " done but not yet checked by HSE. Check that they worked first.");
        }
        if (stopped(before)) {
            throw new BusinessRuleException("WORK_STOPPED", "Work is still stopped. The HSE manager lets it restart before the incident is closed.");
        }
        if (REPORTABLE.contains(before.kind()) && before.authority() == null) {
            throw new BusinessRuleException("AUTHORITY_REQUIRED", "Record when the authority was told (the statutory notice) before closing it.");
        }
        CurrentUser me = access.user();
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE hse.incidents SET status = 'CLOSED', root_cause = :cause, closed_by = :me, closed_name = :meName, closed_at = :now, close_note = :note,
                    lessons = :lessons, reviewed_by = coalesce(reviewed_by, :me), reviewed_name = coalesce(reviewed_name, :meName),
                    reviewed_at = coalesce(reviewed_at, :now), version = version + 1, updated_at = :now
                WHERE id = :id AND status <> 'CLOSED'
                """).param("cause", rootCause).param("me", me.id()).param("meName", me.label()).param("now", now).param("note", note)
                .param("lessons", lessons).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("CLOSED", before.incidentNo() + " is already closed.");
        }
        Map<String, Object> after = new HashMap<>(Map.of("status", "CLOSED", "note", note));
        if (lessons != null) {
            after.put("lessons", lessons);
        }
        audit.record("hse.incident_closed", "hse_incident", id, Map.of("status", before.status()), after);
        return get(id);
    }

    @Transactional(readOnly = true)
    IncidentView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE i.id = :id").param("id", id).query(IncidentView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Incident", id));
    }

    @Transactional(readOnly = true)
    Map<String, Object> detail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("incident", get(id));
        out.put("actions", actionsFor(id));
        return out;
    }

    @Transactional(readOnly = true)
    List<IncidentView> list(String status, String kind, Integer days) {
        StringBuilder where = new StringBuilder(" WHERE i.occurred_at >= :from");
        String s = status == null || status.isBlank() ? "OPEN" : status.strip().toUpperCase();
        switch (s) {
            case "OPEN" -> where.append(" AND i.status <> 'CLOSED'");
            case "NEW" -> where.append(" AND i.from_staff AND i.reviewed_at IS NULL");
            case "STOPPED" -> where.append(" AND i.work_stopped_at IS NOT NULL AND i.work_resumed_at IS NULL");
            case "REPORTED", "INVESTIGATING", "CLOSED" -> where.append(" AND i.status = :status");
            case "ALL" -> { }
            default -> throw new BusinessRuleException("BAD_CHOICE", "Choose open, new, work stopped, reported, investigating, closed or all.");
        }
        String k = kind == null || kind.isBlank() ? null : Values.oneOf(kind, KINDS, "Choose a kind of incident.");
        if (k != null) {
            where.append(" AND i.kind = :kind");
        }
        int window = days == null ? 365 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        var q = jdbc.sql(SELECT + where + " ORDER BY i.occurred_at DESC LIMIT 500")
                .param("from", clock.now().minusDays(window));
        if (s.equals("REPORTED") || s.equals("INVESTIGATING") || s.equals("CLOSED")) {
            q = q.param("status", s);
        }
        if (k != null) {
            q = q.param("kind", k);
        }
        return q.query(IncidentView.class).list();
    }

    @Transactional(readOnly = true)
    List<IncidentView> mine() {
        return jdbc.sql(SELECT + " WHERE i.reported_by = :me AND i.reported_at >= :from ORDER BY i.reported_at DESC LIMIT 100")
                .param("me", access.user().id()).param("from", clock.now().minusDays(180)).query(IncidentView.class).list();
    }

    @Transactional(readOnly = true)
    List<Lesson> lessons() {
        return jdbc.sql("""
                SELECT incident_no, kind, area, department, lessons, closed_at FROM hse.incidents
                WHERE status = 'CLOSED' AND lessons IS NOT NULL AND closed_at >= :from ORDER BY closed_at DESC LIMIT 20
                """).param("from", clock.now().minusDays(365)).query(Lesson.class).list();
    }

    ActionView addAction(ActionInput in) {
        ActionInput d = in == null ? new ActionInput(null, null, null, null, null, null, null) : in;
        String source = Values.oneOf(d.source() == null ? "OTHER" : d.source(), SOURCES, "Choose what the action comes from.");
        String sourceNo = source.equals("OTHER") ? null : sourceNo(source, d.sourceId());
        String title = OperationsAccess.requiredText(d.title(), 300, "Say what has to be done.");
        String owner = OperationsAccess.requiredText(d.ownerName(), 120, "Name the person who will do it.");
        if (title.length() < 3 || owner.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say what has to be done and who will do it.");
        }
        String priority = Values.oneOf(d.priority() == null || d.priority().isBlank() ? "MEDIUM" : d.priority(), PRIORITIES,
                "Choose high, medium or low priority.");
        String department = Values.optionalOneOf(d.department(), HseEscalation.DEPARTMENTS, "Choose the department that does it.");
        if (department == null && source.equals("INCIDENT")) {
            department = jdbc.sql("SELECT department FROM hse.incidents WHERE id = :id").param("id", d.sourceId()).query(String.class).optional()
                    .orElse(null);
        }
        LocalDate today = clock.today();
        LocalDate due = Values.day(d.dueOn(), today, today.plusYears(1), "Choose a due date from today to a year ahead.");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.actions (id, action_no, source, source_id, source_no, title, owner_name, due_on, priority, department, created_by, created_name)
                VALUES (:id, :no, :source, :sourceId, :sourceNo, :title, :owner, :due, :priority, :department, :by, :name)
                """).param("id", id).param("no", numbers.next("HSA", today.getYear())).param("source", source)
                .param("sourceId", source.equals("OTHER") ? null : d.sourceId()).param("sourceNo", sourceNo).param("title", title).param("owner", owner)
                .param("due", due).param("priority", priority).param("department", department).param("by", me.id()).param("name", me.label()).update();
        ActionView created = action(id);
        Map<String, Object> details = new HashMap<>(Map.of("no", created.actionNo(), "title", title, "owner", owner, "due", due, "priority", priority));
        if (department != null) {
            details.put("department", department);
        }
        audit.record("hse.action_raised", "hse_action", id, null, details);
        return created;
    }

    ActionView completeAction(UUID id, String note) {
        ActionView before = action(id);
        CurrentUser me = access.user();
        if (!canComplete(before, me)) {
            throw new BusinessRuleException("FORBIDDEN", "Only HSE staff or the manager of the department that owns it can mark this action done.");
        }
        String n = OperationsAccess.requiredText(note, 1000, "Say what was done.");
        int changed = jdbc.sql("""
                UPDATE hse.actions SET status = 'DONE', done_note = :note, done_by = :me, done_name = :meName, done_at = :now,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'OPEN'
                """).param("note", n).param("me", me.id()).param("meName", me.label()).param("now", clock.now()).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("NOT_OPEN", before.actionNo() + " is " + before.status().toLowerCase() + ".");
        }
        audit.record("hse.action_done", "hse_action", id, Map.of("status", before.status()), Map.of("status", "DONE", "note", n));
        return action(id);
    }

    ActionView verifyAction(UUID id, VerifyInput in) {
        access.require(Permission.HSE_MANAGE, "check whether an action worked");
        ActionView before = action(id);
        CurrentUser me = access.user();
        if (!"DONE".equals(before.status())) {
            throw new BusinessRuleException("NOT_DONE", before.actionNo() + " is " + before.status().toLowerCase() + ": only a done action is checked.");
        }
        if (me.id().equals(before.doneBy())) {
            throw new BusinessRuleException("OWN_ACTION", "Someone other than the person who did it checks that it worked.");
        }
        VerifyInput d = in == null ? new VerifyInput(null, null, null) : in;
        if (d.effective() == null) {
            throw new BusinessRuleException("REQUIRED", "Say whether the action worked.");
        }
        OffsetDateTime now = clock.now();
        int changed;
        if (d.effective()) {
            String n = OperationsAccess.text(d.note(), 1000, "The note");
            changed = jdbc.sql("""
                    UPDATE hse.actions SET status = 'VERIFIED', verified_by = :me, verified_name = :meName, verified_at = :now, verify_note = :note,
                        version = version + 1, updated_at = :now
                    WHERE id = :id AND status = 'DONE' AND done_by IS DISTINCT FROM :me
                    """).param("me", me.id()).param("meName", me.label()).param("now", now).param("note", n).param("id", id).update();
            if (changed > 0) {
                audit.record("hse.action_verified", "hse_action", id, Map.of("status", "DONE"), Map.of("status", "VERIFIED"));
            }
        } else {
            String n = OperationsAccess.requiredText(d.note(), 1000, "Say why it did not work and what must be done again.");
            LocalDate today = clock.today();
            LocalDate due = Values.day(d.dueOn(), today, today.plusYears(1), "Choose a new due date from today to a year ahead.");
            changed = jdbc.sql("""
                    UPDATE hse.actions SET status = 'OPEN', reworks = reworks + 1, rework_note = :note, due_on = :due, done_note = NULL, done_by = NULL,
                        done_name = NULL, done_at = NULL, escalation = 0, escalated_at = NULL, version = version + 1, updated_at = :now
                    WHERE id = :id AND status = 'DONE' AND done_by IS DISTINCT FROM :me
                    """).param("note", n).param("due", due).param("me", me.id()).param("now", now).param("id", id).update();
            if (changed > 0) {
                audit.record("hse.action_reworked", "hse_action", id, Map.of("status", "DONE"), Map.of("status", "OPEN", "reason", n, "due", due));
            }
        }
        if (changed == 0) {
            throw new BusinessRuleException("NOT_DONE", before.actionNo() + " was changed by someone else. Refresh and try again.");
        }
        return action(id);
    }

    ActionView cancelAction(UUID id, String reason) {
        ActionView before = action(id);
        String r = OperationsAccess.requiredText(reason, 500, "Say why the action is cancelled.");
        CurrentUser me = access.user();
        int changed = jdbc.sql("""
                UPDATE hse.actions SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :me, cancelled_name = :meName,
                    cancelled_at = :now, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'OPEN'
                """).param("reason", r).param("me", me.id()).param("meName", me.label()).param("now", clock.now()).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("NOT_OPEN", before.actionNo() + " is " + before.status().toLowerCase() + ".");
        }
        audit.record("hse.action_cancelled", "hse_action", id, Map.of("status", before.status()), Map.of("status", "CANCELLED", "reason", r));
        return action(id);
    }

    @Transactional(readOnly = true)
    List<ActionView> actions(String status) {
        String s = status == null || status.isBlank() ? "OPEN" : status.strip().toUpperCase();
        String where = switch (s) {
            case "OPEN" -> " WHERE a.status = 'OPEN'";
            case "OVERDUE" -> " WHERE a.status = 'OPEN' AND a.due_on < :today";
            case "DONE" -> " WHERE a.status = 'DONE'";
            case "VERIFIED", "CANCELLED" -> " WHERE a.status = :status AND a.updated_at >= :from";
            case "ALL" -> " WHERE a.created_at >= :from";
            default -> throw new BusinessRuleException("BAD_CHOICE", "Choose open, overdue, done, verified, cancelled or all.");
        };
        return jdbc.sql(ACTIONS + where + " ORDER BY a.status = 'OPEN' DESC, a.priority = 'HIGH' DESC, a.due_on, a.created_at DESC LIMIT 500")
                .param("today", clock.today()).param("from", clock.now().minusDays(365)).param("status", s).query(ActionView.class).list();
    }

    @Transactional(readOnly = true)
    List<ActionView> departmentActions() {
        CurrentUser me = access.user();
        List<String> departments = new ArrayList<>();
        if (me.has(Permission.QUALITY_RECORD)) {
            departments.add("LABORATORY");
        }
        if (me.has(Permission.OPERATIONS_APPROVE)) {
            departments.addAll(HseEscalation.PLANT_DEPARTMENTS);
        }
        if (departments.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(ACTIONS + """
                 WHERE a.department IN (:departments) AND (a.status IN ('OPEN','DONE') OR (a.status = 'VERIFIED' AND a.verified_at >= :from))
                 ORDER BY a.status = 'OPEN' DESC, a.priority = 'HIGH' DESC, a.due_on LIMIT 200
                """).param("departments", departments).param("today", clock.today()).param("from", clock.now().minusDays(30))
                .query(ActionView.class).list();
    }

    @Transactional(readOnly = true)
    List<ActionView> actionsFor(UUID sourceId) {
        return jdbc.sql(ACTIONS + " WHERE a.source_id = :id ORDER BY a.created_at").param("id", sourceId).param("today", clock.today())
                .query(ActionView.class).list();
    }

    @Transactional(readOnly = true)
    ActionView action(UUID id) {
        return jdbc.sql(ACTIONS + " WHERE a.id = :id").param("id", id).param("today", clock.today()).query(ActionView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Action", id));
    }

    static boolean canComplete(ActionView a, CurrentUser me) {
        return me.has(Permission.HSE_MANAGE)
                || "LABORATORY".equals(a.department()) && me.has(Permission.QUALITY_RECORD)
                || a.department() != null && HseEscalation.PLANT_DEPARTMENTS.contains(a.department()) && me.has(Permission.OPERATIONS_APPROVE);
    }

    static boolean significant(IncidentView i) {
        return SERIOUS.contains(i.kind()) || i.potential() != null && HseEscalation.HIGH_POTENTIAL.contains(i.potential()) || i.dangerNow();
    }

    private static boolean stopped(IncidentView i) {
        return i.workStoppedAt() != null && i.workResumedAt() == null;
    }

    private static IncidentInput empty() {
        return new IncidentInput(null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private String sourceNo(String source, UUID sourceId) {
        if (sourceId == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the record the action comes from.");
        }
        String sql = switch (source) {
            case "INCIDENT" -> "SELECT incident_no FROM hse.incidents WHERE id = :id AND status <> 'CLOSED'";
            case "INSPECTION" -> "SELECT inspection_no FROM hse.inspections WHERE id = :id";
            default -> "SELECT risk_no FROM hse.risks WHERE id = :id AND status = 'ACTIVE'";
        };
        return jdbc.sql(sql).param("id", sourceId).query(String.class).optional()
                .orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "That record is not open for new actions."));
    }

    private record Fields(OffsetDateTime occurredAt, String area, String description, String immediateAction, String personName, String personType,
                          int daysLost, String rootCause, String department, boolean dangerNow, String potential) {
    }

    private Fields fields(String kind, IncidentInput d, int mostDaysAgo, boolean hse) {
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(d.occurredAt(), now.minusDays(mostDaysAgo), now.plusMinutes(10),
                "Say when it happened (within the last " + mostDaysAgo + " days).");
        String area = OperationsAccess.requiredText(d.area(), 120, "Say where it happened.");
        String description = OperationsAccess.requiredText(d.description(), 2000, "Describe what happened.");
        if (area.length() < 2 || description.length() < 5) {
            throw new BusinessRuleException("REQUIRED", "Say where it happened and describe what happened.");
        }
        String action = OperationsAccess.text(d.immediateAction(), 1000, "What was done straight away");
        boolean someone = INJURIES.contains(kind) || kind.equals("CHEMICAL_EXPOSURE");
        String person = someone ? OperationsAccess.requiredText(d.personName(), 120, "Name the person who was hurt or exposed.")
                : OperationsAccess.text(d.personName(), 120, "The name");
        String personType = someone || d.personType() != null && !d.personType().isBlank()
                ? Values.oneOf(d.personType(), PEOPLE, "Say whether the person is an employee, a contractor, a visitor or someone else.") : null;
        int days = kind.equals("LOST_TIME") || kind.equals("FATALITY")
                ? Values.whole(d.daysLost() == null ? 0 : d.daysLost(), 0, 1000, "Days lost run from 0 to 1,000.") : 0;
        String cause = OperationsAccess.text(d.rootCause(), 2000, "The root cause");
        String department = Values.optionalOneOf(d.department(), HseEscalation.DEPARTMENTS, "Choose the department or part of the plant.");
        String potential = hse ? Values.optionalOneOf(d.potential(), POTENTIALS, "Choose how bad it could have been: low, medium, high or major.") : null;
        return new Fields(at, area, description, action, person, personType, days, cause, department, Boolean.TRUE.equals(d.dangerNow()), potential);
    }
}
