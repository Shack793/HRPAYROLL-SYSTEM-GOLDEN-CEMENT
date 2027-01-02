// The letter registers and their workflow: incoming letters from receipt to the general manager's minute, routing to staff
// and their responses or actions; outgoing letters from draft through approval to dispatch; closing, views, reminders and reports.
package com.pms.finance.correspondence.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.staff.StaffApi;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Letters {

    private static final Logger log = LoggerFactory.getLogger(Letters.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final List<String> PRIORITIES = List.of("NORMAL", "URGENT", "CONFIDENTIAL");
    private static final List<String> ACTION_REQUIRED = List.of("FOR_ACTION", "FOR_INFORMATION", "REVIEW", "FOLLOW_UP");
    private static final List<String> ROUTE_KINDS = List.of("PRIMARY", "CC");
    private static final List<String> FORWARDED = List.of("MINUTED", "FORWARDED_FOR_ACTION", "FORWARDED_FOR_INFORMATION",
            "UNDER_REVIEW", "RESPONSE_SUBMITTED", "ACTION_COMPLETED");
    private static final List<String> IN_CLOSABLE = List.of("MINUTED", "FORWARDED_FOR_ACTION", "FORWARDED_FOR_INFORMATION",
            "UNDER_REVIEW", "RESPONSE_SUBMITTED", "ACTION_COMPLETED");
    private static final int MOST_ROUTES = 40;

    private static final String LETTER_SELECT = """
            SELECT l.id, l.reference_no, l.direction, l.subject, l.category, l.priority, l.status, l.correspondent,
                   l.correspondent_ref, l.recipient_organisation, l.recipient_address, l.attention,
                   l.letter_date, l.received_on, l.due_on, l.signatory, l.body, l.notes,
                   l.created_by, l.created_name, l.created_at, l.updated_at, l.version,
                   l.submitted_to_gm_by, l.submitted_to_gm_name, l.submitted_to_gm_at,
                   l.minuted_by, l.minuted_name, l.minuted_at, l.minute_note,
                   l.returned_by, l.returned_name, l.returned_at, l.return_reason,
                   l.submitted_approval_by, l.submitted_approval_name, l.submitted_approval_at,
                   l.approved_by, l.approved_name, l.approved_at, l.approval_note,
                   l.dispatched_by, l.dispatched_name, l.dispatched_at, l.dispatch_note,
                   l.closed_by, l.closed_name, l.closed_at, l.close_note,
                   (SELECT count(*) FROM correspondence.letter_routes r WHERE r.letter_id = l.id)::int AS route_count,
                   (SELECT count(*) FROM correspondence.letter_routes r WHERE r.letter_id = l.id AND r.status <> 'ACTION_COMPLETED')::int AS open_route_count
            FROM correspondence.letters l
            """;

    private static final String ROUTE_SELECT = """
            SELECT r.id, r.letter_id, r.kind, r.staff_id, r.staff_name, r.action_required, r.instructions, r.due_on, r.status,
                   r.assigned_by, r.assigned_name, r.assigned_at, r.started_at, r.submitted_at,
                   r.completed_by, r.completed_name, r.completed_at, r.completion_note,
                   (r.due_on IS NOT NULL AND r.due_on < :today AND r.status <> 'ACTION_COMPLETED') AS overdue
            FROM correspondence.letter_routes r
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final NumberSeries numbers;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final SettingsService settings;
    private final StaffApi staff;
    private final NotificationsApi notifications;

    Letters(JdbcClient jdbc, AuditService audit, NumberSeries numbers, FinanceClock clock, OperationsAccess access,
            SettingsService settings, StaffApi staff, NotificationsApi notifications) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.numbers = numbers;
        this.clock = clock;
        this.access = access;
        this.settings = settings;
        this.staff = staff;
        this.notifications = notifications;
    }

    // ---------------------------------------------------------------- views and inputs

    record LetterView(UUID id, String referenceNo, String direction, String subject, String category, String priority,
                      String status, String correspondent, String correspondentRef, String recipientOrganisation,
                      String recipientAddress, String attention, LocalDate letterDate, LocalDate receivedOn,
                      LocalDate dueOn, String signatory, String body, String notes, String createdBy, String createdName,
                      OffsetDateTime createdAt, OffsetDateTime updatedAt, int version, String submittedToGmBy,
                      String submittedToGmByName, OffsetDateTime submittedToGmAt, String minutedBy, String minutedByName,
                      OffsetDateTime minutedAt, String minuteNote, String returnedBy, String returnedByName,
                      OffsetDateTime returnedAt, String returnReason, String submittedApprovalBy,
                      String submittedApprovalByName, OffsetDateTime submittedApprovalAt, String approvedBy,
                      String approvedByName, OffsetDateTime approvedAt, String approvalNote, String dispatchedBy,
                      String dispatchedByName, OffsetDateTime dispatchedAt, String dispatchNote, String closedBy,
                      String closedByName, OffsetDateTime closedAt, String closeNote, int routeCount, int openRouteCount) {
    }

    record RouteView(UUID id, UUID letterId, String kind, String staffId, String staffName, String actionRequired,
                     String instructions, LocalDate dueOn, String status, String assignedBy, String assignedName,
                     OffsetDateTime assignedAt, OffsetDateTime startedAt, OffsetDateTime submittedAt, String completedBy,
                     String completedName, OffsetDateTime completedAt, String completionNote, boolean overdue) {
    }

    record EntryView(UUID id, UUID routeId, String kind, String body, String actorId, String actorName, OffsetDateTime at) {
    }

    record EventView(UUID id, String step, String note, String actorId, String actorName, OffsetDateTime at) {
    }

    record InboxItem(RouteView route, LetterView letter) {
    }

    record Detail(LetterView letter, List<RouteView> routes, List<EntryView> entries, List<EventView> events,
                  boolean canManage, boolean canMinute, boolean canAct, List<UUID> myRouteIds) {
    }

    record LetterInput(String subject, String category, String priority, String correspondent, String correspondentRef,
                       LocalDate letterDate, LocalDate receivedOn, LocalDate dueOn, String signatory, String body, String notes,
                       String recipientOrganisation, String recipientAddress, String attention) {
    }

    record RouteInput(String staffId, String kind, String actionRequired, String instructions, LocalDate dueOn) {
    }

    record MinuteInput(String note, List<RouteInput> routes) {
    }

    record PersonView(String id, String name, String email) {
    }

    record Incoming(long total, long received, long pendingGmReview, long returnedToSecretary, long minuted,
                    long forwardedForAction, long forwardedForInformation, long underReview, long responseSubmitted,
                    long actionCompleted, long closed) {
    }

    record Outgoing(long total, long draft, long pendingApproval, long returned, long approved, long dispatched, long closed) {
    }

    record CategoryRow(String category, int incoming, int outgoing, int total) {
    }

    record StaffRow(String staffId, String staffName, int assigned, int pending, int underReview, int responseSubmitted,
                    int completed, int overdue) {
    }

    record Summary(LocalDate from, LocalDate to, Incoming incoming, Outgoing outgoing, long overdueLetters,
                   long overdueRoutes, Double avgMinuteDays, Double avgResponseDays, List<CategoryRow> byCategory,
                   List<StaffRow> byStaff) {
    }

    // ---------------------------------------------------------------- registers

    @Transactional(readOnly = true)
    PageResult<LetterView> list(String direction, String status, String priority, String category, String q,
                                LocalDate from, LocalDate to, Boolean overdue, Integer page, Integer size) {
        CurrentUser me = access.user();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (direction != null && !direction.isBlank()) {
            where.append(" AND l.direction = ?");
            args.add(Values.oneOf(direction, List.of("IN", "OUT"), "Choose incoming or outgoing."));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND l.status = ?");
            args.add(status.strip().toUpperCase(Locale.ROOT));
        }
        if (priority != null && !priority.isBlank()) {
            where.append(" AND l.priority = ?");
            args.add(Values.oneOf(priority, PRIORITIES, "Choose a priority."));
        }
        if (category != null && !category.isBlank()) {
            where.append(" AND l.category = ?");
            args.add(category.strip());
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (l.reference_no ILIKE ? OR l.subject ILIKE ? OR l.correspondent ILIKE ? OR coalesce(l.correspondent_ref, '') ILIKE ?)");
            String term = "%" + q.strip() + "%";
            args.add(term);
            args.add(term);
            args.add(term);
            args.add(term);
        }
        if (from != null) {
            where.append(" AND l.letter_date >= ?");
            args.add(from);
        }
        if (to != null) {
            where.append(" AND l.letter_date <= ?");
            args.add(to);
        }
        if (Boolean.TRUE.equals(overdue)) {
            where.append(" AND l.due_on IS NOT NULL AND l.due_on < ? AND l.status NOT IN ('CLOSED','RETURNED_TO_SECRETARY','RETURNED')");
            args.add(clock.today());
        }
        visibility(me, where, args);
        long total = jdbc.sql("SELECT count(*) FROM correspondence.letters l" + where).params(args).query(Long.class).single();
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PageResult.limit(size));
        pageArgs.add(PageResult.offset(page, size));
        List<LetterView> items = jdbc.sql(LETTER_SELECT + where + " ORDER BY l.created_at DESC, l.reference_no DESC LIMIT ? OFFSET ?")
                .params(pageArgs).query(LetterView.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    /** Who may see which letters in the registers: managers and the GM see all; staff see what is routed to them; report readers see all but confidential. */
    private void visibility(CurrentUser me, StringBuilder where, List<Object> args) {
        if (me.has(Permission.CORRESPONDENCE_MANAGE) || me.has(Permission.CORRESPONDENCE_MINUTE)) {
            return;
        }
        boolean report = me.has(Permission.CORRESPONDENCE_REPORT);
        where.append(" AND (EXISTS (SELECT 1 FROM correspondence.letter_routes mr WHERE mr.letter_id = l.id AND mr.staff_id = ?");
        args.add(me.id());
        where.append(" AND (mr.kind = 'PRIMARY' OR l.priority <> 'CONFIDENTIAL'))");
        if (report) {
            where.append(" OR l.priority <> 'CONFIDENTIAL'");
        }
        where.append(")");
    }

    @Transactional(readOnly = true)
    Optional<LetterView> view(UUID id) {
        return jdbc.sql(LETTER_SELECT + " WHERE l.id = :id").param("id", id).query(LetterView.class).optional();
    }

    LetterView get(UUID id) {
        return view(id).orElseThrow(() -> NotFoundException.of("Letter", id));
    }

    @Transactional(readOnly = true)
    List<RouteView> routes(UUID letterId) {
        return jdbc.sql(ROUTE_SELECT + " WHERE r.letter_id = :id ORDER BY r.kind, r.assigned_at, r.staff_name")
                .param("today", clock.today()).param("id", letterId).query(RouteView.class).list();
    }

    RouteView route(UUID routeId) {
        return jdbc.sql(ROUTE_SELECT + " WHERE r.id = :id").param("today", clock.today()).param("id", routeId)
                .query(RouteView.class).optional().orElseThrow(() -> NotFoundException.of("Route", routeId));
    }

    @Transactional(readOnly = true)
    List<EntryView> entries(UUID letterId) {
        return jdbc.sql("""
                SELECT id, route_id, kind, body, actor_id, actor_name, at FROM correspondence.letter_entries
                WHERE letter_id = :id ORDER BY at, id
                """).param("id", letterId).query(EntryView.class).list();
    }

    @Transactional(readOnly = true)
    List<EventView> events(UUID letterId) {
        return jdbc.sql("""
                SELECT id, step, note, actor_id, actor_name, at FROM correspondence.letter_events
                WHERE letter_id = :id ORDER BY at, id
                """).param("id", letterId).query(EventView.class).list();
    }

    Detail detail(UUID id) {
        CurrentUser me = access.user();
        LetterView letter = requireRead(id);
        if (!me.isSystem()) {
            int first = jdbc.sql("INSERT INTO correspondence.letter_views (letter_id, staff_id, first_viewed_at) VALUES (:letter, :me, :now) ON CONFLICT DO NOTHING")
                    .param("letter", id).param("me", me.id()).param("now", clock.now()).update();
            if (first > 0) {
                event(id, "VIEWED", "Viewed the letter", me);
            }
        }
        if ("IN".equals(letter.direction()) && !"CLOSED".equals(letter.status()) && me.has(Permission.CORRESPONDENCE_ACT) && !me.isSystem()) {
            for (RouteView r : routes(id)) {
                if (me.id().equals(r.staffId()) && "PRIMARY".equals(r.kind()) && "PENDING".equals(r.status())) {
                    jdbc.sql("""
                            UPDATE correspondence.letter_routes SET status = 'UNDER_REVIEW', started_at = coalesce(started_at, :now)
                            WHERE id = :id AND status = 'PENDING'
                            """).param("now", clock.now()).param("id", r.id()).update();
                    event(id, "REVIEW_STARTED", "Opened for review", me);
                    refreshIncoming(id);
                }
            }
            letter = get(id);
        }
        List<RouteView> routes = routes(id);
        List<UUID> myRoutes = routes.stream().filter(r -> me.id().equals(r.staffId())).map(RouteView::id).toList();
        return new Detail(letter, routes, entries(id), events(id), me.has(Permission.CORRESPONDENCE_MANAGE),
                me.has(Permission.CORRESPONDENCE_MINUTE), me.has(Permission.CORRESPONDENCE_ACT), myRoutes);
    }

    /** The caller may read this letter: managers and the GM all; staff what is routed to them (primary only if confidential); report readers all but confidential. */
    LetterView requireRead(UUID id) {
        LetterView l = get(id);
        CurrentUser u = access.user();
        if (u.isSystem() || u.has(Permission.CORRESPONDENCE_MANAGE) || u.has(Permission.CORRESPONDENCE_MINUTE)) {
            return l;
        }
        boolean confidential = "CONFIDENTIAL".equals(l.priority());
        long routed = jdbc.sql("SELECT count(*) FROM correspondence.letter_routes WHERE letter_id = :id AND staff_id = :me"
                        + (confidential ? " AND kind = 'PRIMARY'" : ""))
                .param("id", id).param("me", u.id()).query(Long.class).single();
        if (routed == 0 && !(u.has(Permission.CORRESPONDENCE_REPORT) && !confidential)) {
            throw NotFoundException.of("Letter", id);
        }
        return l;
    }

    boolean isRouted(UUID letterId, String staffId) {
        return jdbc.sql("SELECT count(*) FROM correspondence.letter_routes WHERE letter_id = :id AND staff_id = :me")
                .param("id", letterId).param("me", staffId).query(Long.class).single() > 0;
    }

    // ---------------------------------------------------------------- create and edit

    LetterView create(String direction, LetterInput in) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MANAGE, "record letters");
        String dir = Values.oneOf(direction, List.of("IN", "OUT"), "Choose incoming or outgoing.");
        Validated v = validate(dir, in, null);
        UUID id = Ids.newId();
        OffsetDateTime now = clock.now();
        String reference = numbers.next(dir, clock.today().getYear());
        String status = "IN".equals(dir) ? "RECEIVED" : "DRAFT";
        jdbc.sql("""
                INSERT INTO correspondence.letters (id, reference_no, direction, subject, category, priority, status, correspondent,
                    correspondent_ref, recipient_organisation, recipient_address, attention, letter_date, received_on, due_on,
                    signatory, body, notes, created_by, created_name, created_at, updated_at)
                VALUES (:id, :ref, :dir, :subject, :category, :priority, :status, :correspondent, :corrRef, :org, :address, :attention,
                    :letterDate, :receivedOn, :dueOn, :signatory, :body, :notes, :by, :byName, :now, :now)
                """).param("id", id).param("ref", reference).param("dir", dir).param("subject", v.subject).param("category", v.category)
                .param("priority", v.priority).param("status", status).param("correspondent", v.correspondent)
                .param("corrRef", v.correspondentRef).param("org", v.recipientOrganisation).param("address", v.recipientAddress)
                .param("attention", v.attention).param("letterDate", v.letterDate).param("receivedOn", v.receivedOn)
                .param("dueOn", v.dueOn).param("signatory", v.signatory).param("body", v.body).param("notes", v.notes)
                .param("by", me.id()).param("byName", me.label()).param("now", now).update();
        event(id, "CREATED", ("IN".equals(dir) ? "Received and recorded" : "Draft created") + " as " + reference, me);
        audit.record("correspondence.letter_created", "correspondence_letter", id, null,
                Map.of("referenceNo", reference, "direction", dir, "subject", v.subject, "priority", v.priority));
        return get(id);
    }

    LetterView update(UUID id, LetterInput in) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MANAGE, "change letters");
        LetterView before = get(id);
        boolean editable = "IN".equals(before.direction())
                ? List.of("RECEIVED", "RETURNED_TO_SECRETARY").contains(before.status())
                : List.of("DRAFT", "RETURNED").contains(before.status());
        if (!editable) {
            throw new BusinessRuleException("NOT_EDITABLE", before.referenceNo() + " can no longer be edited (" + before.status() + ").");
        }
        Validated v = validate(before.direction(), in, before);
        if ("CONFIDENTIAL".equals(v.priority) && jdbc.sql(
                "SELECT count(*) FROM correspondence.letter_routes WHERE letter_id = :id AND kind = 'CC'").param("id", id)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("CONFIDENTIAL_COPY", "Copies were made of this letter. A confidential letter is never copied to anyone.");
        }
        jdbc.sql("""
                UPDATE correspondence.letters SET subject = :subject, category = :category, priority = :priority,
                    correspondent = :correspondent, correspondent_ref = :corrRef, recipient_organisation = :org,
                    recipient_address = :address, attention = :attention, letter_date = :letterDate, received_on = :receivedOn,
                    due_on = :dueOn, signatory = :signatory, body = :body, notes = :notes, updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("subject", v.subject).param("category", v.category).param("priority", v.priority)
                .param("correspondent", v.correspondent).param("corrRef", v.correspondentRef).param("org", v.recipientOrganisation)
                .param("address", v.recipientAddress).param("attention", v.attention).param("letterDate", v.letterDate)
                .param("receivedOn", v.receivedOn).param("dueOn", v.dueOn).param("signatory", v.signatory).param("body", v.body)
                .param("notes", v.notes).param("now", clock.now()).param("id", id).update();
        event(id, "UPDATED", "Details changed", me);
        audit.record("correspondence.letter_updated", "correspondence_letter", id,
                Map.of("subject", before.subject(), "priority", before.priority(), "category", before.category()),
                Map.of("subject", v.subject, "priority", v.priority, "category", v.category));
        return get(id);
    }

    private record Validated(String subject, String category, String priority, String correspondent, String correspondentRef,
                             LocalDate letterDate, LocalDate receivedOn, LocalDate dueOn, String signatory, String body, String notes,
                             String recipientOrganisation, String recipientAddress, String attention) {
    }

    private Validated validate(String direction, LetterInput in, LetterView existing) {
        LetterInput d = in == null ? new LetterInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null) : in;
        LocalDate today = clock.today();
        String subject = OperationsAccess.requiredText(d.subject(), 300, "Enter the subject of the letter.");
        if (subject.length() < 3) {
            throw new BusinessRuleException("TOO_SHORT", "Enter at least 3 characters for the subject.");
        }
        String category = category(d.category());
        String priority = d.priority() == null || d.priority().isBlank() ? "NORMAL" : Values.oneOf(d.priority(), PRIORITIES,
                "Choose a priority: Normal, Urgent or Confidential.");
        String correspondent = OperationsAccess.requiredText(d.correspondent(), 200, "Enter who the letter is from or to.");
        String correspondentRef = OperationsAccess.text(d.correspondentRef(), 120, "Correspondent reference");
        LocalDate letterDate = Values.day(d.letterDate(), today.minusYears(2), today, "Enter the date on the letter (not in the future).");
        LocalDate receivedOn = null;
        LocalDate dueOn = null;
        if ("IN".equals(direction)) {
            receivedOn = d.receivedOn() != null ? Values.day(d.receivedOn(), today.minusYears(2), today, "Enter the date received (not in the future).")
                    : existing != null && existing.receivedOn() != null ? existing.receivedOn() : today;
            if (d.dueOn() != null) {
                dueOn = Values.day(d.dueOn(), today.minusYears(1), today.plusYears(2), "Enter a valid due date.");
            }
        }
        String signatory = OperationsAccess.text(d.signatory(), 160, "Signatory");
        String body = OperationsAccess.text(d.body(), 20000, "Letter body");
        if ("OUT".equals(direction)) {
            body = OperationsAccess.requiredText(d.body(), 20000, "Enter the body of the outgoing letter.");
            if (body.length() < 5) {
                throw new BusinessRuleException("TOO_SHORT", "Enter at least 5 characters for the letter body.");
            }
        }
        String notes = OperationsAccess.text(d.notes(), 4000, "Notes");
        String organisation = null;
        String address = null;
        String attention = null;
        if ("OUT".equals(direction)) {
            organisation = OperationsAccess.text(d.recipientOrganisation(), 200, "Recipient organisation");
            address = OperationsAccess.text(d.recipientAddress(), 500, "Recipient address");
            attention = OperationsAccess.text(d.attention(), 200, "Attention");
        }
        return new Validated(subject, category, priority, correspondent, correspondentRef, letterDate, receivedOn, dueOn, signatory, body, notes,
                organisation, address, attention);
    }

    List<String> categories() {
        List<String> out = Arrays.stream(settings.text(SettingKey.CORRESPONDENCE_CATEGORIES).split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        return out.isEmpty() ? List.of("General") : out;
    }

    private String category(String value) {
        List<String> allowed = categories();
        String v = value == null ? "" : value.strip();
        for (String c : allowed) {
            if (c.equalsIgnoreCase(v)) {
                return c;
            }
        }
        throw new BusinessRuleException("BAD_CHOICE", "Choose a letter category: " + String.join(", ", allowed) + ".");
    }

    // ---------------------------------------------------------------- incoming workflow

    LetterView submitToGm(UUID id) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MANAGE, "send letters to the general manager");
        LetterView l = get(id);
        if (!"IN".equals(l.direction())) {
            throw new BusinessRuleException("WRONG_DIRECTION", "Only incoming letters go to the general manager for a minute.");
        }
        if (!List.of("RECEIVED", "RETURNED_TO_SECRETARY").contains(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is " + l.status() + "; only a received or returned letter can be sent to the general manager.");
        }
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'PENDING_GM_REVIEW', submitted_to_gm_by = :by, submitted_to_gm_name = :byName,
                    submitted_to_gm_at = :now, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("id", id).update();
        event(id, "SUBMITTED_TO_GM", "Sent to the general manager for a minute", me);
        audit.record("correspondence.submitted_to_gm", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "PENDING_GM_REVIEW"));
        emailRole(Roles.GENERAL_MANAGER, l.referenceNo() + ": please minute this letter",
                "Hello,\n\n" + l.referenceNo() + " from " + l.correspondent() + " is waiting for your minute: " + l.subject()
                        + ".\n\nOpen the incoming register to minute it or return it to the secretary.\n\nGolden Cement Correspondence",
                id, "corr-min" + id);
        return get(id);
    }

    LetterView minute(UUID id, MinuteInput in) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MINUTE, "minute letters");
        LetterView l = get(id);
        if (!"IN".equals(l.direction())) {
            throw new BusinessRuleException("WRONG_DIRECTION", "Only incoming letters are minuted.");
        }
        if (!"PENDING_GM_REVIEW".equals(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is " + l.status() + "; only a letter waiting for the general manager can be minuted.");
        }
        MinuteInput d = in == null ? new MinuteInput(null, List.of()) : in;
        String note = OperationsAccess.requiredText(d.note(), 8000, "Write the general manager's minute.");
        List<RouteInput> inputs = d.routes() == null ? List.of() : d.routes();
        if (inputs.size() > MOST_ROUTES) {
            throw new BusinessRuleException("TOO_MANY_ROUTES", "Route the letter to at most " + MOST_ROUTES + " people.");
        }
        boolean confidential = "CONFIDENTIAL".equals(l.priority());
        Set<String> seen = new LinkedHashSet<>();
        List<NewRoute> created = new ArrayList<>();
        OffsetDateTime now = clock.now();
        LocalDate today = clock.today();
        for (RouteInput r : inputs) {
            if (r == null || r.staffId() == null || r.staffId().isBlank()) {
                throw new BusinessRuleException("RECIPIENT_REQUIRED", "Choose a member of staff for every route.");
            }
            StaffApi.Member member = staff.member(r.staffId()).filter(StaffApi.Member::enabled)
                    .orElseThrow(() -> new BusinessRuleException("RECIPIENT_REQUIRED", "Choose an active member of staff to route the letter to."));
            String kind = r.kind() == null || r.kind().isBlank() ? "PRIMARY" : Values.oneOf(r.kind(), ROUTE_KINDS, "Choose whether to route as primary recipient or a copy.");
            String action = r.actionRequired() == null || r.actionRequired().isBlank() ? "FOR_INFORMATION"
                    : Values.oneOf(r.actionRequired(), ACTION_REQUIRED, "Choose what is required of the recipient.");
            if (confidential && "CC".equals(kind)) {
                throw new BusinessRuleException("CONFIDENTIAL_COPY", "A confidential letter is never copied to anyone.");
            }
            if ("CC".equals(kind) && !"FOR_INFORMATION".equals(action)) {
                throw new BusinessRuleException("COPY_INFORMATION_ONLY", "A copy (CC) is for information only; it cannot carry an action.");
            }
            if (!seen.add(r.staffId() + ":" + kind)) {
                throw new BusinessRuleException("DUPLICATE_ROUTE", member.name() + " is already on the list.");
            }
            String instructions = OperationsAccess.text(r.instructions(), 2000, "Instructions");
            LocalDate dueOn = r.dueOn() == null ? null : Values.day(r.dueOn(), today, today.plusYears(1), "Enter a due date from today onward.");
            created.add(new NewRoute(Ids.newId(), kind, member, action, instructions, dueOn));
        }
        String status = created.stream().anyMatch(r -> !"FOR_INFORMATION".equals(r.actionRequired()))
                ? "FORWARDED_FOR_ACTION" : created.isEmpty() ? "MINUTED" : "FORWARDED_FOR_INFORMATION";
        for (NewRoute r : created) {
            jdbc.sql("""
                    INSERT INTO correspondence.letter_routes (id, letter_id, kind, staff_id, staff_name, action_required, instructions, due_on,
                        status, assigned_by, assigned_name, assigned_at)
                    VALUES (:id, :letter, :kind, :staffId, :staffName, :action, :instructions, :dueOn, 'PENDING', :by, :byName, :now)
                    """).param("id", r.id).param("letter", id).param("kind", r.kind).param("staffId", r.member.id())
                    .param("staffName", r.member.name()).param("action", r.actionRequired).param("instructions", r.instructions)
                    .param("dueOn", r.dueOn).param("by", me.id()).param("byName", me.label()).param("now", now).update();
        }
        jdbc.sql("""
                UPDATE correspondence.letters SET status = :status, minuted_by = :by, minuted_name = :byName, minuted_at = :now,
                    minute_note = :note, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("status", status).param("by", me.id()).param("byName", me.label()).param("now", now)
                .param("note", note).param("id", id).update();
        entry(id, null, "MINUTE", note, me);
        event(id, "MINUTED", created.isEmpty() ? "Minuted by the general manager"
                : "Minuted and forwarded to " + created.size() + " member" + (created.size() == 1 ? "" : "s") + " of staff", me);
        audit.record("correspondence.minuted", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", status, "routes", created.size()));
        for (NewRoute r : created) {
            newRouteCreated(r);
        }
        return get(id);
    }

    private record NewRoute(UUID id, String kind, StaffApi.Member member, String actionRequired, String instructions, LocalDate dueOn) {
    }

    private void newRouteCreated(NewRoute r) {
        // Looked up again for the email so the letter details are fresh; failures never undo the minute.
        lettersForRoute(r.id).ifPresent(l -> {
            String subject = prefix(l) + l.referenceNo() + ": " + l.subject();
            StringBuilder body = new StringBuilder("Hello ").append(r.member.name()).append(",\n\n");
            body.append(l.referenceNo()).append(" from ").append(l.correspondent()).append(" (").append(DAY.format(l.letterDate()))
                    .append(") has been routed to you by the general manager: ").append(l.subject()).append(".\n\n");
            body.append("Action: ").append(actionWords(r.actionRequired)).append(".\n");
            if (r.instructions != null) {
                body.append("Instructions: ").append(r.instructions).append("\n");
            }
            if (r.dueOn != null) {
                body.append("Due: ").append(DAY.format(r.dueOn)).append("\n");
            }
            if (l.dueOn() != null) {
                body.append("Please respond by: ").append(DAY.format(l.dueOn())).append("\n");
            }
            body.append("\nOpen the letter in Correspondence to read it and respond.\n\nGolden Cement Correspondence");
            emailPerson(r.member, subject, body.toString(), l.id(), "corr-route:" + r.id);
        });
    }

    private Optional<LetterView> lettersForRoute(UUID routeId) {
        return jdbc.sql("SELECT letter_id FROM correspondence.letter_routes WHERE id = :id").param("id", routeId)
                .query(UUID.class).optional().flatMap(this::view);
    }

    LetterView returnToSecretary(UUID id, String reason) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MINUTE, "return letters to the secretary");
        LetterView l = get(id);
        if (!"IN".equals(l.direction()) || !"PENDING_GM_REVIEW".equals(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is not waiting for the general manager.");
        }
        String why = OperationsAccess.requiredText(reason, 4000, "Say why you are returning the letter to the secretary.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'RETURNED_TO_SECRETARY', returned_by = :by, returned_name = :byName,
                    returned_at = :now, return_reason = :why, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("why", why).param("id", id).update();
        entry(id, null, "RETURN", why, me);
        event(id, "RETURNED_TO_SECRETARY", why, me);
        audit.record("correspondence.returned_to_secretary", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "RETURNED_TO_SECRETARY", "reason", why));
        emailRole(Roles.SECRETARY, l.referenceNo() + ": returned by the general manager",
                "Hello,\n\nThe general manager returned " + l.referenceNo() + " (" + l.subject() + "): " + why
                        + ".\n\nPlease correct it and send it again.\n\nGolden Cement Correspondence", id, "corr-return:" + id + ":" + now.toInstant());
        return get(id);
    }

    EntryView comment(UUID id, UUID routeId, String body) {
        CurrentUser me = access.user();
        LetterView l = requireRead(id);
        boolean allowed = me.has(Permission.CORRESPONDENCE_MANAGE) || me.has(Permission.CORRESPONDENCE_MINUTE) || isRouted(id, me.id());
        if (!allowed) {
            throw new BusinessRuleException("FORBIDDEN", "Only people on the route can comment on this letter.");
        }
        if ("CLOSED".equals(l.status())) {
            throw new BusinessRuleException("CLOSED", l.referenceNo() + " is closed.");
        }
        if (routeId != null) {
            RouteView r = route(routeId);
            if (!r.letterId().equals(id)) {
                throw new BusinessRuleException("ROUTE_MISMATCH", "That route is not on this letter.");
            }
        }
        String text = OperationsAccess.requiredText(body, 8000, "Write a comment first.");
        UUID entryId = entry(id, routeId, "COMMENT", text, me);
        event(id, "COMMENTED", shorten(text, 200), me);
        audit.record("correspondence.commented", "correspondence_letter", id, null, Map.of("entryId", entryId));
        return entries(id).stream().filter(e -> e.id().equals(entryId)).findFirst().orElseThrow();
    }

    RouteView respond(UUID routeId, String note) {
        CurrentUser me = need(Permission.CORRESPONDENCE_ACT, "respond to letters");
        RouteView r = route(routeId);
        if (!me.id().equals(r.staffId())) {
            throw new BusinessRuleException("NOT_YOURS", "Only the person the letter was routed to can respond.");
        }
        if ("CC".equals(r.kind())) {
            throw new BusinessRuleException("COPY_ONLY", "You were copied on this letter; only the primary recipient responds.");
        }
        LetterView l = get(r.letterId());
        if ("CLOSED".equals(l.status())) {
            throw new BusinessRuleException("CLOSED", l.referenceNo() + " is closed.");
        }
        if (!List.of("PENDING", "UNDER_REVIEW").contains(r.status())) {
            throw new BusinessRuleException("WRONG_STATUS", "You have already responded to this letter.");
        }
        String text = OperationsAccess.requiredText(note, 8000, "Write your response before submitting it.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letter_routes SET status = 'RESPONSE_SUBMITTED', started_at = coalesce(started_at, :now),
                    submitted_at = :now WHERE id = :id
                """).param("now", now).param("id", routeId).update();
        entry(r.letterId(), routeId, "RESPONSE", text, me);
        event(r.letterId(), "RESPONSE_SUBMITTED", me.label() + " responded", me);
        refreshIncoming(r.letterId());
        audit.record("correspondence.response_submitted", "correspondence_letter", r.letterId(), Map.of("routeStatus", r.status()),
                Map.of("routeStatus", "RESPONSE_SUBMITTED", "routeId", routeId));
        emailRole(Roles.SECRETARY, l.referenceNo() + ": response submitted by " + me.label(),
                "Hello,\n\n" + me.label() + " responded to " + l.referenceNo() + " (" + l.subject() + ").\n\n"
                        + shorten(text, 600) + "\n\nGolden Cement Correspondence", r.letterId(), "corr-response:" + routeId);
        emailRole(Roles.GENERAL_MANAGER, l.referenceNo() + ": response submitted by " + me.label(),
                "Hello,\n\n" + me.label() + " responded to " + l.referenceNo() + " (" + l.subject() + ").\n\n"
                        + shorten(text, 600) + "\n\nGolden Cement Correspondence", r.letterId(), "corr-response-gm:" + routeId);
        return route(routeId);
    }

    RouteView completeRoute(UUID routeId, String note) {
        CurrentUser me = need(Permission.CORRESPONDENCE_ACT, "complete actions on letters");
        RouteView r = route(routeId);
        if (!me.id().equals(r.staffId())) {
            throw new BusinessRuleException("NOT_YOURS", "Only the person the letter was routed to can complete it.");
        }
        LetterView l = get(r.letterId());
        if ("CLOSED".equals(l.status())) {
            throw new BusinessRuleException("CLOSED", l.referenceNo() + " is closed.");
        }
        if ("ACTION_COMPLETED".equals(r.status())) {
            throw new BusinessRuleException("WRONG_STATUS", "This action is already complete.");
        }
        if (!"FOR_INFORMATION".equals(r.actionRequired()) && !"RESPONSE_SUBMITTED".equals(r.status())) {
            throw new BusinessRuleException("RESPONSE_REQUIRED", "Submit your response before marking the action complete.");
        }
        String text = OperationsAccess.text(note, 4000, "Completion note");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letter_routes SET status = 'ACTION_COMPLETED', submitted_at = coalesce(submitted_at, :now),
                    completed_by = :by, completed_name = :byName, completed_at = :now, completion_note = :note WHERE id = :id
                """).param("now", now).param("by", me.id()).param("byName", me.label()).param("note", text).param("id", routeId).update();
        event(r.letterId(), "ACTION_COMPLETED", me.label() + " completed " + actionWords(r.actionRequired()).toLowerCase(Locale.ROOT)
                + (text != null && !text.isBlank() ? ": " + shorten(text, 200) : ""), me);
        refreshIncoming(r.letterId());
        audit.record("correspondence.route_completed", "correspondence_letter", r.letterId(), Map.of("routeStatus", r.status()),
                Map.of("routeStatus", "ACTION_COMPLETED", "routeId", routeId));
        emailRole(Roles.SECRETARY, l.referenceNo() + ": " + me.label() + " completed their action",
                "Hello,\n\n" + me.label() + " completed the action on " + l.referenceNo() + " (" + l.subject() + ")."
                        + (text != null && !text.isBlank() ? "\n\n" + text : "") + "\n\nGolden Cement Correspondence",
                r.letterId(), "corr-complete:" + routeId);
        return route(routeId);
    }

    /** After any route changes: any route under review → UNDER_REVIEW; any response → RESPONSE_SUBMITTED; every route complete → ACTION_COMPLETED. */
    private void refreshIncoming(UUID letterId) {
        LetterView l = get(letterId);
        if (!"IN".equals(l.direction()) || "CLOSED".equals(l.status()) || !FORWARDED.contains(l.status())) {
            return;
        }
        List<RouteView> routes = routes(letterId).stream().filter(r -> "PRIMARY".equals(r.kind())).toList();
        if (routes.isEmpty()) {
            return;
        }
        String next;
        if (routes.stream().anyMatch(r -> "UNDER_REVIEW".equals(r.status()))) {
            next = "UNDER_REVIEW";
        } else if (routes.stream().anyMatch(r -> "RESPONSE_SUBMITTED".equals(r.status()))) {
            next = "RESPONSE_SUBMITTED";
        } else if (routes.stream().allMatch(r -> "ACTION_COMPLETED".equals(r.status()))) {
            next = "ACTION_COMPLETED";
        } else {
            return;
        }
        if (!next.equals(l.status())) {
            jdbc.sql("UPDATE correspondence.letters SET status = :status, updated_at = :now, version = version + 1 WHERE id = :id")
                    .param("status", next).param("now", clock.now()).param("id", letterId).update();
        }
    }

    LetterView close(UUID id, String note) {
        CurrentUser me = access.user();
        if (!me.has(Permission.CORRESPONDENCE_MANAGE) && !me.has(Permission.CORRESPONDENCE_MINUTE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only the secretary or the general manager closes a letter.");
        }
        LetterView l = get(id);
        if ("CLOSED".equals(l.status())) {
            throw new BusinessRuleException("CLOSED", l.referenceNo() + " is already closed.");
        }
        boolean allowed = "IN".equals(l.direction()) ? IN_CLOSABLE.contains(l.status()) : "DISPATCHED".equals(l.status());
        if (!allowed) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is " + l.status() + " and cannot be closed yet.");
        }
        String why = OperationsAccess.requiredText(note, 4000, "Say why the letter is being closed.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'CLOSED', closed_by = :by, closed_name = :byName, closed_at = :now,
                    close_note = :why, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("why", why).param("id", id).update();
        entry(id, null, "CLOSE", why, me);
        event(id, "CLOSED", why, me);
        audit.record("correspondence.closed", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "CLOSED", "note", why));
        return get(id);
    }

    // ---------------------------------------------------------------- outgoing workflow

    LetterView submitApproval(UUID id, String note) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MANAGE, "send outgoing letters for approval");
        LetterView l = get(id);
        if (!"OUT".equals(l.direction())) {
            throw new BusinessRuleException("WRONG_DIRECTION", "Only outgoing letters are approved.");
        }
        if (!List.of("DRAFT", "RETURNED").contains(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is " + l.status() + " and cannot be sent for approval.");
        }
        String text = OperationsAccess.text(note, 4000, "Note");
        OffsetDateTime now = clock.now();
        boolean required = settings.flag(SettingKey.CORRESPONDENCE_OUTGOING_REQUIRES_APPROVAL);
        if (required) {
            jdbc.sql("""
                    UPDATE correspondence.letters SET status = 'PENDING_APPROVAL', submitted_approval_by = :by,
                        submitted_approval_name = :byName, submitted_approval_at = :now, updated_at = :now, version = version + 1
                    WHERE id = :id
                    """).param("by", me.id()).param("byName", me.label()).param("now", now).param("id", id).update();
            event(id, "SUBMITTED_FOR_APPROVAL", text == null ? "Sent to the general manager for approval" : text, me);
            audit.record("correspondence.submitted_for_approval", "correspondence_letter", id, Map.of("status", l.status()),
                    Map.of("status", "PENDING_APPROVAL"));
            emailRole(Roles.GENERAL_MANAGER, l.referenceNo() + ": please approve this outgoing letter",
                    "Hello,\n\n" + l.referenceNo() + " to " + l.correspondent() + " is waiting for your approval: " + l.subject()
                            + ".\n\nOpen the outgoing register to approve it or return it to the secretary.\n\nGolden Cement Correspondence",
                    id, "corr-approve:" + id);
        } else {
            String approvalNote = "Approval not required";
            jdbc.sql("""
                    UPDATE correspondence.letters SET status = 'APPROVED', submitted_approval_by = :by,
                        submitted_approval_name = :byName, submitted_approval_at = :now, approved_by = :by, approved_name = :byName,
                        approved_at = :now, approval_note = :note, updated_at = :now, version = version + 1 WHERE id = :id
                    """).param("by", me.id()).param("byName", me.label()).param("now", now).param("note", approvalNote).param("id", id).update();
            entry(id, null, "APPROVAL", approvalNote, me);
            event(id, "APPROVED", approvalNote, me);
            audit.record("correspondence.approved", "correspondence_letter", id, Map.of("status", l.status()),
                    Map.of("status", "APPROVED", "note", approvalNote));
        }
        return get(id);
    }

    LetterView approve(UUID id, String note) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MINUTE, "approve outgoing letters");
        LetterView l = get(id);
        if (!"OUT".equals(l.direction()) || !"PENDING_APPROVAL".equals(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is not waiting for approval.");
        }
        String text = OperationsAccess.text(note, 4000, "Approval note");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'APPROVED', approved_by = :by, approved_name = :byName, approved_at = :now,
                    approval_note = :note, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("note", text).param("id", id).update();
        entry(id, null, "APPROVAL", text == null || text.isBlank() ? "Approved." : text, me);
        event(id, "APPROVED", text == null ? "Approved by the general manager" : text, me);
        audit.record("correspondence.approved", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "APPROVED"));
        emailRole(Roles.SECRETARY, l.referenceNo() + ": approved for dispatch",
                "Hello,\n\nThe general manager approved " + l.referenceNo() + " (" + l.subject() + ") for dispatch.\n\nGolden Cement Correspondence",
                id, "corr-approved:" + id);
        return get(id);
    }

    LetterView returnOutgoing(UUID id, String reason) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MINUTE, "return outgoing letters");
        LetterView l = get(id);
        if (!"OUT".equals(l.direction()) || !"PENDING_APPROVAL".equals(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is not waiting for approval.");
        }
        String why = OperationsAccess.requiredText(reason, 4000, "Say why you are returning the letter to the secretary.");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'RETURNED', returned_by = :by, returned_name = :byName, returned_at = :now,
                    return_reason = :why, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("why", why).param("id", id).update();
        entry(id, null, "APPROVAL_RETURN", why, me);
        event(id, "RETURNED", why, me);
        audit.record("correspondence.returned", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "RETURNED", "reason", why));
        emailRole(Roles.SECRETARY, l.referenceNo() + ": returned by the general manager for changes",
                "Hello,\n\nThe general manager returned " + l.referenceNo() + " (" + l.subject() + "): " + why
                        + ".\n\nPlease correct it and submit it for approval again.\n\nGolden Cement Correspondence", id,
                "corr-return:" + id + ":" + now.toInstant());
        return get(id);
    }

    LetterView dispatch(UUID id, String note) {
        CurrentUser me = need(Permission.CORRESPONDENCE_MANAGE, "dispatch outgoing letters");
        LetterView l = get(id);
        if (!"OUT".equals(l.direction()) || !"APPROVED".equals(l.status())) {
            throw new BusinessRuleException("WRONG_STATUS", l.referenceNo() + " is " + l.status() + "; only an approved letter can be dispatched.");
        }
        String text = OperationsAccess.text(note, 4000, "Dispatch note");
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE correspondence.letters SET status = 'DISPATCHED', dispatched_by = :by, dispatched_name = :byName,
                    dispatched_at = :now, dispatch_note = :note, updated_at = :now, version = version + 1 WHERE id = :id
                """).param("by", me.id()).param("byName", me.label()).param("now", now).param("note", text).param("id", id).update();
        entry(id, null, "DISPATCH", text == null || text.isBlank() ? "Dispatched." : text, me);
        event(id, "DISPATCHED", text == null ? "Dispatched" : text, me);
        audit.record("correspondence.dispatched", "correspondence_letter", id, Map.of("status", l.status()),
                Map.of("status", "DISPATCHED"));
        return get(id);
    }

    // ---------------------------------------------------------------- inbox, counts, options, people

    @Transactional(readOnly = true)
    List<InboxItem> inbox(String status) {
        CurrentUser me = access.user();
        StringBuilder sql = new StringBuilder(ROUTE_SELECT + " WHERE r.staff_id = :me");
        if (status != null && !status.isBlank()) {
            sql.append(" AND r.status = :status");
        }
        sql.append(" ORDER BY r.assigned_at DESC");
        var spec = jdbc.sql(sql.toString()).param("today", clock.today()).param("me", me.id());
        if (status != null && !status.isBlank()) {
            spec = spec.param("status", Values.oneOf(status, List.of("PENDING", "UNDER_REVIEW", "RESPONSE_SUBMITTED", "ACTION_COMPLETED"),
                    "Choose a route status."));
        }
        List<InboxItem> out = new ArrayList<>();
        for (RouteView r : spec.query(RouteView.class).list()) {
            view(r.letterId()).ifPresent(l -> out.add(new InboxItem(r, l)));
        }
        return out;
    }

    @Transactional(readOnly = true)
    Map<String, Object> counts() {
        CurrentUser me = access.user();
        LocalDate today = clock.today();
        long inbox = jdbc.sql("""
                SELECT count(*) FROM correspondence.letter_routes r JOIN correspondence.letters l ON l.id = r.letter_id
                WHERE r.staff_id = :me AND r.status <> 'ACTION_COMPLETED' AND l.status <> 'CLOSED'
                """).param("me", me.id()).query(Long.class).single();
        long toSubmit = 0;
        long pendingReview = 0;
        long pendingApproval = 0;
        if (me.has(Permission.CORRESPONDENCE_MANAGE)) {
            toSubmit = jdbc.sql("""
                    SELECT count(*) FROM correspondence.letters WHERE direction = 'IN' AND status IN ('RECEIVED','RETURNED_TO_SECRETARY')
                    """).query(Long.class).single();
        }
        if (me.has(Permission.CORRESPONDENCE_MINUTE)) {
            pendingReview = jdbc.sql("SELECT count(*) FROM correspondence.letters WHERE direction = 'IN' AND status = 'PENDING_GM_REVIEW'")
                    .query(Long.class).single();
            pendingApproval = jdbc.sql("SELECT count(*) FROM correspondence.letters WHERE direction = 'OUT' AND status = 'PENDING_APPROVAL'")
                    .query(Long.class).single();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inbox", inbox);
        out.put("toSubmit", toSubmit);
        out.put("pendingReview", pendingReview);
        out.put("pendingApproval", pendingApproval);
        out.put("total", inbox + toSubmit + pendingReview + pendingApproval);
        out.put("today", today);
        return out;
    }

    @Transactional(readOnly = true)
    List<PersonView> recipients(String q) {
        String term = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        return staff.staff().stream()
                .filter(m -> term.isEmpty() || m.name().toLowerCase(Locale.ROOT).contains(term)
                        || m.username().toLowerCase(Locale.ROOT).contains(term)
                        || (m.email() != null && m.email().toLowerCase(Locale.ROOT).contains(term)))
                .limit(500).map(m -> new PersonView(m.id(), m.name(), m.email())).toList();
    }

    Map<String, Object> options() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("categories", categories());
        out.put("priorities", PRIORITIES);
        out.put("actionRequired", ACTION_REQUIRED);
        out.put("routeKinds", ROUTE_KINDS);
        out.put("outgoingRequiresApproval", settings.flag(SettingKey.CORRESPONDENCE_OUTGOING_REQUIRES_APPROVAL));
        return out;
    }

    // ---------------------------------------------------------------- reports

    @Transactional(readOnly = true)
    Summary summary(LocalDate from, LocalDate to) {
        LocalDate today = clock.today();
        LocalDate start = from != null ? from : today.minusMonths(11).withDayOfMonth(1);
        LocalDate end = to != null ? to : today;
        if (start.isAfter(end)) {
            throw new BusinessRuleException("BAD_DATE", "The start date must be on or before the end date.");
        }
        boolean all = access.user().has(Permission.CORRESPONDENCE_MANAGE) || access.user().has(Permission.CORRESPONDENCE_MINUTE);
        String hidden = all ? "" : " AND l.priority <> 'CONFIDENTIAL'";
        Incoming incoming = jdbc.sql("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE status = 'RECEIVED') AS received,
                       count(*) FILTER (WHERE status = 'PENDING_GM_REVIEW') AS pending_gm_review,
                       count(*) FILTER (WHERE status = 'RETURNED_TO_SECRETARY') AS returned_to_secretary,
                       count(*) FILTER (WHERE status = 'MINUTED') AS minuted,
                       count(*) FILTER (WHERE status = 'FORWARDED_FOR_ACTION') AS forwarded_for_action,
                       count(*) FILTER (WHERE status = 'FORWARDED_FOR_INFORMATION') AS forwarded_for_information,
                       count(*) FILTER (WHERE status = 'UNDER_REVIEW') AS under_review,
                       count(*) FILTER (WHERE status = 'RESPONSE_SUBMITTED') AS response_submitted,
                       count(*) FILTER (WHERE status = 'ACTION_COMPLETED') AS action_completed,
                       count(*) FILTER (WHERE status = 'CLOSED') AS closed
                FROM correspondence.letters l WHERE l.direction = 'IN' AND l.letter_date BETWEEN :from AND :to""" + hidden)
                .param("from", start).param("to", end).query(Incoming.class).single();
        Outgoing outgoing = jdbc.sql("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE status = 'DRAFT') AS draft,
                       count(*) FILTER (WHERE status = 'PENDING_APPROVAL') AS pending_approval,
                       count(*) FILTER (WHERE status = 'RETURNED') AS returned,
                       count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'DISPATCHED') AS dispatched,
                       count(*) FILTER (WHERE status = 'CLOSED') AS closed
                FROM correspondence.letters l WHERE l.direction = 'OUT' AND l.letter_date BETWEEN :from AND :to""" + hidden)
                .param("from", start).param("to", end).query(Outgoing.class).single();
        long overdueLetters = jdbc.sql("""
                SELECT count(*) FROM correspondence.letters l WHERE l.direction = 'IN' AND l.letter_date BETWEEN :from AND :to
                  AND l.due_on IS NOT NULL AND l.due_on < :today AND l.status NOT IN ('CLOSED','RETURNED_TO_SECRETARY')""" + hidden)
                .param("from", start).param("to", end).param("today", today).query(Long.class).single();
        long overdueRoutes = jdbc.sql("""
                SELECT count(*) FROM correspondence.letter_routes r JOIN correspondence.letters l ON l.id = r.letter_id
                WHERE l.letter_date BETWEEN :from AND :to AND r.due_on IS NOT NULL AND r.due_on < :today
                  AND r.status <> 'ACTION_COMPLETED' AND l.status <> 'CLOSED'""" + hidden)
                .param("from", start).param("to", end).param("today", today).query(Long.class).single();
        Double avgMinuteDays = jdbc.sql("""
                SELECT coalesce(round(avg((l.minuted_at AT TIME ZONE 'Africa/Accra')::date - l.received_on)::numeric, 1), 0)
                FROM correspondence.letters l WHERE l.direction = 'IN' AND l.minuted_at IS NOT NULL AND l.received_on IS NOT NULL
                  AND l.letter_date BETWEEN :from AND :to""" + hidden)
                .param("from", start).param("to", end).query(Double.class).single();
        Double avgResponseDays = jdbc.sql("""
                SELECT coalesce(round(avg(f.submitted_at::date - l.received_on)::numeric, 1), 0)
                FROM correspondence.letters l
                JOIN (SELECT letter_id, min(submitted_at) AS submitted_at FROM correspondence.letter_routes
                      WHERE submitted_at IS NOT NULL GROUP BY letter_id) f ON f.letter_id = l.id
                WHERE l.direction = 'IN' AND l.received_on IS NOT NULL AND l.letter_date BETWEEN :from AND :to""" + hidden)
                .param("from", start).param("to", end).query(Double.class).single();
        List<CategoryRow> byCategory = jdbc.sql("""
                SELECT l.category AS category,
                       count(*) FILTER (WHERE l.direction = 'IN')::int AS incoming,
                       count(*) FILTER (WHERE l.direction = 'OUT')::int AS outgoing,
                       count(*)::int AS total
                FROM correspondence.letters l WHERE l.letter_date BETWEEN :from AND :to""" + hidden + " GROUP BY l.category ORDER BY total DESC, l.category")
                .param("from", start).param("to", end).query(CategoryRow.class).list();
        List<StaffRow> byStaff = jdbc.sql("""
                SELECT r.staff_id AS staff_id, r.staff_name AS staff_name, count(*)::int AS assigned,
                       count(*) FILTER (WHERE r.status = 'PENDING')::int AS pending,
                       count(*) FILTER (WHERE r.status = 'UNDER_REVIEW')::int AS under_review,
                       count(*) FILTER (WHERE r.status = 'RESPONSE_SUBMITTED')::int AS response_submitted,
                       count(*) FILTER (WHERE r.status = 'ACTION_COMPLETED')::int AS completed,
                       count(*) FILTER (WHERE r.due_on IS NOT NULL AND r.due_on < :today AND r.status <> 'ACTION_COMPLETED')::int AS overdue
                FROM correspondence.letter_routes r JOIN correspondence.letters l ON l.id = r.letter_id
                WHERE l.letter_date BETWEEN :from AND :to""" + hidden + " GROUP BY r.staff_id, r.staff_name ORDER BY assigned DESC, r.staff_name")
                .param("from", start).param("to", end).param("today", today).query(StaffRow.class).list();
        return new Summary(start, end, incoming, outgoing, overdueLetters, overdueRoutes, avgMinuteDays, avgResponseDays,
                byCategory, byStaff);
    }

    @Transactional(readOnly = true)
    Excel.Download export(LocalDate from, LocalDate to) {
        Summary s = summary(from, to);
        boolean all = access.user().has(Permission.CORRESPONDENCE_MANAGE) || access.user().has(Permission.CORRESPONDENCE_MINUTE);
        String hidden = all ? "" : " AND l.priority <> 'CONFIDENTIAL'";
        List<LetterView> letters = jdbc.sql(LETTER_SELECT + " WHERE l.letter_date BETWEEN :from AND :to" + hidden
                        + " ORDER BY l.letter_date, l.reference_no LIMIT 20000")
                .param("from", s.from()).param("to", s.to()).query(LetterView.class).list();
        List<List<Object>> summaryRows = List.of(
                List.of("Incoming letters", s.incoming().total()),
                List.of("Incoming received", s.incoming().received()),
                List.of("Incoming waiting for GM minute", s.incoming().pendingGmReview()),
                List.of("Incoming returned to secretary", s.incoming().returnedToSecretary()),
                List.of("Incoming forwarded for action", s.incoming().forwardedForAction()),
                List.of("Incoming forwarded for information", s.incoming().forwardedForInformation()),
                List.of("Incoming under review", s.incoming().underReview()),
                List.of("Incoming response submitted", s.incoming().responseSubmitted()),
                List.of("Incoming action completed", s.incoming().actionCompleted()),
                List.of("Incoming closed", s.incoming().closed()),
                List.of("Outgoing letters", s.outgoing().total()),
                List.of("Outgoing drafts", s.outgoing().draft()),
                List.of("Outgoing waiting for approval", s.outgoing().pendingApproval()),
                List.of("Outgoing returned", s.outgoing().returned()),
                List.of("Outgoing approved", s.outgoing().approved()),
                List.of("Outgoing dispatched", s.outgoing().dispatched()),
                List.of("Outgoing closed", s.outgoing().closed()),
                List.of("Overdue incoming letters", s.overdueLetters()),
                List.of("Overdue routed actions", s.overdueRoutes()),
                List.of("Average days to minute", s.avgMinuteDays() == null ? "-" : s.avgMinuteDays()),
                List.of("Average days to first response", s.avgResponseDays() == null ? "-" : s.avgResponseDays()));
        List<List<Object>> letterRows = letters.stream().map(l -> List.<Object>of(
                l.referenceNo(), "IN".equals(l.direction()) ? "Incoming" : "Outgoing", l.letterDate(), l.receivedOn(),
                l.subject(), l.category(), l.priority(), l.correspondent(), l.status(), l.dueOn(),
                l.openRouteCount() + " of " + l.routeCount() + " open", l.createdName())).toList();
        List<List<Object>> categoryRows = s.byCategory().stream().map(c -> List.<Object>of(c.category(), c.incoming(), c.outgoing(), c.total())).toList();
        List<List<Object>> staffRows = s.byStaff().stream().map(r -> List.<Object>of(r.staffName(), r.assigned(), r.pending(), r.underReview(),
                r.responseSubmitted(), r.completed(), r.overdue())).toList();
        String title = "Correspondence " + DAY.format(s.from()) + " to " + DAY.format(s.to());
        return Excel.download("correspondence-" + s.from() + "-to-" + s.to(), List.of(
                new Excel.Sheet("Summary", title, List.of("Measure", "Value"), summaryRows),
                new Excel.Sheet("Letters", title + " - letters", List.of("Reference", "Direction", "Letter date", "Received", "Subject",
                        "Category", "Priority", "Correspondent", "Status", "Due", "Routes", "Recorded by"), letterRows),
                new Excel.Sheet("By category", title + " - by category", List.of("Category", "Incoming", "Outgoing", "Total"), categoryRows),
                new Excel.Sheet("By staff", title + " - by staff", List.of("Staff", "Assigned", "Pending", "Under review", "Response submitted",
                        "Completed", "Overdue"), staffRows)));
    }

    // ---------------------------------------------------------------- scheduled reminders

    int remindOverdue() {
        int days = settings.integer(SettingKey.CORRESPONDENCE_OVERDUE_DAYS);
        if (days < 0) {
            return 0;
        }
        LocalDate today = clock.today();
        LocalDate cutoff = today.minusDays(days);
        CurrentUser system = com.pms.finance.platform.security.CurrentUserProvider.current();
        List<LetterView> letters = jdbc.sql(LETTER_SELECT + """
                WHERE l.direction = 'IN' AND l.status IN ('FORWARDED_FOR_ACTION','FORWARDED_FOR_INFORMATION','UNDER_REVIEW',
                    'RESPONSE_SUBMITTED','ACTION_COMPLETED')
                  AND ((l.due_on IS NOT NULL AND l.due_on <= :cutoff)
                    OR EXISTS (SELECT 1 FROM correspondence.letter_routes r WHERE r.letter_id = l.id AND r.due_on IS NOT NULL
                        AND r.due_on <= :cutoff AND r.status <> 'ACTION_COMPLETED'))
                """).param("cutoff", cutoff).query(LetterView.class).list();
        String marker = "Overdue reminder sent " + today;
        int reminded = 0;
        for (LetterView l : letters) {
            long already = jdbc.sql("""
                    SELECT count(*) FROM correspondence.letter_events WHERE letter_id = :id AND step = 'OVERDUE_REMINDED' AND note = :note
                    """).param("id", l.id()).param("note", marker).query(Long.class).single();
            if (already > 0) {
                continue;
            }
            List<RouteView> overdueRoutes = routes(l.id()).stream()
                    .filter(r -> !"ACTION_COMPLETED".equals(r.status()) && r.dueOn() != null && !r.dueOn().isAfter(cutoff)).toList();
            for (RouteView r : overdueRoutes) {
                emailStaff(r.staffId(), "Overdue: " + l.referenceNo() + " " + l.subject(),
                        "Hello " + r.staffName() + ",\n\n" + l.referenceNo() + " from " + l.correspondent() + " (" + l.subject()
                                + ") was due on " + DAY.format(r.dueOn()) + " and is still " + r.status().replace('_', ' ').toLowerCase(Locale.ROOT)
                                + ".\n\nPlease respond or complete it in Correspondence.\n\nGolden Cement Correspondence",
                        l.id(), "corr-overdue-route:" + r.id() + ":" + today);
            }
            boolean letterOverdue = l.dueOn() != null && !l.dueOn().isAfter(cutoff);
            if (!overdueRoutes.isEmpty() || letterOverdue) {
                emailRole(Roles.SECRETARY, "Overdue letter: " + l.referenceNo() + " " + l.subject(),
                        "Hello,\n\n" + l.referenceNo() + " from " + l.correspondent() + " (" + l.subject() + ") is overdue"
                                + (l.dueOn() != null ? " (due " + DAY.format(l.dueOn()) + ")" : "") + "."
                                + (overdueRoutes.isEmpty() ? "" : " " + overdueRoutes.size() + " routed action(s) are outstanding.")
                                + "\n\nGolden Cement Correspondence", l.id(), "corr-overdue-letter:" + l.id() + ":" + today);
                event(l.id(), "OVERDUE_REMINDED", marker, system);
                audit.record("correspondence.overdue_reminded", "correspondence_letter", l.id(), null,
                        Map.of("reminded", overdueRoutes.size(), "letterDue", l.dueOn() == null ? "" : l.dueOn().toString()));
                reminded++;
            }
        }
        return reminded;
    }

    // ---------------------------------------------------------------- shared helpers

    private CurrentUser need(Permission permission, String doing) {
        CurrentUser u = access.user();
        if (!u.has(permission)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to " + doing + ".");
        }
        return u;
    }

    private UUID entry(UUID letterId, UUID routeId, String kind, String body, CurrentUser me) {
        UUID id = Ids.newId();
        String sql = routeId == null
                ? "INSERT INTO correspondence.letter_entries (id, letter_id, route_id, kind, body, actor_id, actor_name, at) VALUES (:id, :letter, NULL, :kind, :body, :actor, :actorName, :at)"
                : "INSERT INTO correspondence.letter_entries (id, letter_id, route_id, kind, body, actor_id, actor_name, at) VALUES (:id, :letter, :route, :kind, :body, :actor, :actorName, :at)";
        var spec = jdbc.sql(sql).param("id", id).param("letter", letterId).param("kind", kind).param("body", body)
                .param("actor", me.id()).param("actorName", me.label()).param("at", clock.now());
        if (routeId != null) {
            spec = spec.param("route", routeId);
        }
        spec.update();
        return id;
    }

    void event(UUID letterId, String step, String note, CurrentUser me) {
        jdbc.sql("""
                INSERT INTO correspondence.letter_events (id, letter_id, step, note, actor_id, actor_name, at)
                VALUES (:id, :letter, :step, :note, :actor, :actorName, :at)
                """).param("id", Ids.newId()).param("letter", letterId).param("step", step).param("note", note)
                .param("actor", me.id()).param("actorName", me.label()).param("at", clock.now()).update();
    }

    private void emailRole(String role, String subject, String body, UUID letterId, String dedupeBase) {
        try {
            for (StaffApi.Member m : staff.withRole(role)) {
                emailPerson(m, subject, body, letterId, dedupeBase + ":" + m.id());
            }
        } catch (RuntimeException e) {
            log.warn("Could not look up {} to tell about letter {}: {}", role, letterId, e.getMessage());
        }
    }

    private void emailPerson(StaffApi.Member m, String subject, String body, UUID letterId, String dedupe) {
        if (m.email() == null || m.email().isBlank()) {
            return;
        }
        notifications.queue(NotificationsApi.Message.email(m.email(), subject, body, "correspondence_letter", letterId, dedupe));
    }

    private void emailStaff(String staffId, String subject, String body, UUID letterId, String dedupe) {
        try {
            staff.member(staffId).filter(StaffApi.Member::enabled).ifPresent(m -> emailPerson(m, subject, body, letterId, dedupe));
        } catch (RuntimeException e) {
            log.warn("Could not look up staff {} to remind about letter {}: {}", staffId, letterId, e.getMessage());
        }
    }

    private static String prefix(LetterView l) {
        return switch (l.priority()) {
            case "URGENT" -> "[Urgent] ";
            case "CONFIDENTIAL" -> "[Confidential] ";
            default -> "";
        };
    }

    static String actionWords(String action) {
        return switch (action) {
            case "FOR_ACTION" -> "Action required";
            case "REVIEW" -> "Please review";
            case "FOLLOW_UP" -> "Please follow up";
            default -> "For your information";
        };
    }

    static String shorten(String text, int max) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        return t.length() <= max ? t : t.substring(0, max - 1) + "…";
    }

    static long daysBetween(LocalDate from, LocalDate to) {
        return from == null || to == null ? 0 : ChronoUnit.DAYS.between(from, to);
    }
}
