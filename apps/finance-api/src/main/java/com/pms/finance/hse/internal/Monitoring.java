// Environmental limits and readings, training and drills, the legal register and the hours worked behind the safety rates.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Monitoring {

    static final List<String> TRAINING_KINDS = List.of("INDUCTION", "TOOLBOX_TALK", "FIRE_DRILL", "EVACUATION_DRILL", "FIRST_AID", "PPE",
            "CONFINED_SPACE", "WORK_AT_HEIGHT", "OTHER");
    static final List<String> TRAINING_METHODS = List.of("CLASSROOM", "PRACTICAL", "ON_THE_JOB", "BRIEFING", "ONLINE");
    static final int MOST_ATTENDEES = 300;
    static final int MOST_TASKS = 20;
    static final List<String> STANDARD_STATUSES = List.of("COMPLIANT", "PARTLY", "NOT_COMPLIANT", "NOT_ASSESSED", "WATCH");
    private static final BigDecimal MOST_READING = new BigDecimal("999999.999");
    private static final BigDecimal MOST_LIMIT = new BigDecimal("9999999.999");
    private static final BigDecimal MOST_HOURS = new BigDecimal("99999999.9");

    private static final String STANDARDS = """
            SELECT s.id, s.reference, s.title, s.authority, s.requirement, s.how_we_comply, s.status, s.reviewed_on, s.next_review_on,
                   (s.next_review_on IS NOT NULL AND s.next_review_on <= :soon) AS review_due, s.owner_name, s.updated_name, s.updated_at,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_id = s.id)::int AS files, array_to_string(s.departments, ',') AS departments
            FROM hse.standards s
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final HrDirectory directory;

    Monitoring(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, HrDirectory directory) {
        this.directory = directory;
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record LimitView(String parameter, String label, String unit, String medium, BigDecimal limitValue, BigDecimal limitMin, String basis,
                     String updatedName, OffsetDateTime updatedAt) {
    }

    record EnvLimitInput(BigDecimal limitValue, BigDecimal limitMin, String basis) {
    }

    record ReadingInput(String parameter, String point, OffsetDateTime measuredAt, BigDecimal value, String note) {
    }

    record ReadingView(UUID id, String parameter, String label, String unit, String medium, String point, OffsetDateTime measuredAt, BigDecimal value,
                       BigDecimal limitValue, BigDecimal limitMin, boolean exceeded, String note, String recordedName, OffsetDateTime recordedAt) {
    }

    record TrainingInput(String kind, String topic, LocalDate heldOn, String facilitator, Integer attendees, String note, List<String> departments,
                         String method, List<Attendee> people, List<ToolboxTask> tasks) {
    }

    record Attendee(String ref, String name, String department) {
    }

    record ToolboxTask(String task, String hazards, String controls) {
    }

    record TrainingView(UUID id, String kind, String topic, LocalDate heldOn, String facilitator, int attendees, String note, String recordedName,
                        OffsetDateTime recordedAt, List<String> departments, String method, int named, int tasks) {
    }

    record TrainingRecord(UUID trainingId, String name, String department, LocalDate heldOn, String kind, String topic, String method,
                          String facilitator) {
    }

    record StandardInput(String reference, String title, String authority, String requirement, String howWeComply, String status,
                         LocalDate reviewedOn, LocalDate nextReviewOn, String ownerName, List<String> departments) {
    }

    record StandardView(UUID id, String reference, String title, String authority, String requirement, String howWeComply, String status,
                        LocalDate reviewedOn, LocalDate nextReviewOn, boolean reviewDue, String ownerName, String updatedName, OffsetDateTime updatedAt,
                        int files, List<String> departments) {
    }

    static List<String> departments(List<String> sent) {
        if (sent == null) {
            return List.of();
        }
        java.util.Set<String> chosen = new java.util.HashSet<>();
        for (String d : sent) {
            chosen.add(Values.oneOf(d, HseEscalation.DEPARTMENTS, "Choose departments from the list."));
        }
        return chosen.size() == HseEscalation.DEPARTMENTS.size() ? List.of() : HseEscalation.DEPARTMENTS.stream().filter(chosen::contains).toList();
    }

    private static String departmentFilter(String department) {
        return department == null || department.isBlank() ? null : Values.oneOf(department, HseEscalation.DEPARTMENTS, "Choose a department.");
    }

    record HoursInput(LocalDate month, BigDecimal employeeHours, BigDecimal contractorHours) {
    }

    record HoursView(LocalDate month, BigDecimal employeeHours, BigDecimal contractorHours, String updatedName, OffsetDateTime updatedAt) {
    }

    @Transactional(readOnly = true)
    List<LimitView> limits() {
        return jdbc.sql("SELECT parameter, label, unit, medium, limit_value, limit_min, basis, updated_name, updated_at FROM hse.env_limits ORDER BY position")
                .query(LimitView.class).list();
    }

    LimitView setLimit(String parameter, EnvLimitInput in) {
        access.require(Permission.HSE_APPROVE, "set environmental limits; the HSE manager sets them");
        LimitView before = limits().stream().filter(l -> l.parameter().equals(parameter)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Limit", parameter));
        BigDecimal value = in == null || in.limitValue() == null ? null
                : Values.decimal(in.limitValue(), new BigDecimal("0.001"), MOST_LIMIT, 3, "Enter a limit above zero.");
        BigDecimal min = in == null || in.limitMin() == null ? null
                : Values.decimal(in.limitMin(), new BigDecimal("0.001"), MOST_LIMIT, 3, "Enter a lowest value above zero.");
        if (min != null && value != null && min.compareTo(value) >= 0) {
            throw new BusinessRuleException("BAD_RANGE", "The lowest allowed value has to be under the limit.");
        }
        String basis = OperationsAccess.requiredText(in == null ? null : in.basis(), 300, "Say where the limit comes from (the standard or the permit).");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.env_limits SET limit_value = :value, limit_min = :min, basis = :basis, updated_by = :by, updated_name = :name, updated_at = :now
                WHERE parameter = :parameter
                """).param("value", value).param("min", min).param("basis", basis).param("by", me.id()).param("name", me.label()).param("now", clock.now())
                .param("parameter", parameter).update();
        LimitView after = limits().stream().filter(l -> l.parameter().equals(parameter)).findFirst().orElseThrow();
        audit.record("hse.limit_set", "hse_limit", parameter, before, after);
        return after;
    }

    ReadingView addReading(ReadingInput in) {
        ReadingInput d = in == null ? new ReadingInput(null, null, null, null, null) : in;
        List<LimitView> limits = limits();
        String parameter = Values.oneOf(d.parameter(), limits.stream().map(LimitView::parameter).toList(), "Choose what was measured.");
        LimitView limit = limits.stream().filter(l -> l.parameter().equals(parameter)).findFirst().orElseThrow();
        String point = OperationsAccess.requiredText(d.point(), 120, "Say where it was measured.");
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(d.measuredAt(), now.minusDays(90), now.plusMinutes(10), "The reading was taken in the last 90 days.");
        BigDecimal value = Values.decimal(d.value(), BigDecimal.ZERO, MOST_READING, 3, "Enter the reading.");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.env_readings (id, parameter, point, measured_at, value, limit_value, limit_min, note, recorded_by, recorded_name)
                VALUES (:id, :parameter, :point, :at, :value, :limit, :min, :note, :by, :name)
                """).param("id", id).param("parameter", parameter).param("point", point).param("at", at).param("value", value)
                .param("limit", limit.limitValue()).param("min", limit.limitMin()).param("note", note).param("by", me.id()).param("name", me.label()).update();
        ReadingView created = reading(id);
        audit.record("hse.reading_recorded", "hse_reading", id, null, Map.of("parameter", parameter, "point", point, "value", value,
                "exceeded", created.exceeded()));
        return created;
    }

    @Transactional(readOnly = true)
    List<ReadingView> readings(String parameter, Boolean groundwater, Integer days) {
        int window = days == null ? 90 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        String where = (parameter == null || parameter.isBlank() ? "" : " AND r.parameter = :parameter")
                + (groundwater == null ? "" : " AND (l.medium = 'GROUNDWATER') = :groundwater");
        return jdbc.sql(READINGS + " WHERE r.measured_at >= :from" + where + " ORDER BY r.measured_at DESC LIMIT 1000")
                .param("from", clock.now().minusDays(window)).param("parameter", parameter == null ? null : parameter.strip().toUpperCase())
                .param("groundwater", groundwater).query(ReadingView.class).list();
    }

    static final String READINGS = """
            SELECT r.id, r.parameter, l.label, l.unit, l.medium, r.point, r.measured_at, r.value, r.limit_value, r.limit_min, r.exceeded, r.note,
                   r.recorded_name, r.recorded_at
            FROM hse.env_readings r JOIN hse.env_limits l ON l.parameter = r.parameter
            """;

    private ReadingView reading(UUID id) {
        return jdbc.sql(READINGS + " WHERE r.id = :id").param("id", id).query(ReadingView.class).single();
    }

    TrainingView addTraining(TrainingInput in) {
        TrainingInput d = in == null ? new TrainingInput(null, null, null, null, null, null, null, null, null, null) : in;
        String kind = Values.oneOf(d.kind(), TRAINING_KINDS, "Choose the kind of training or drill.");
        String topic = OperationsAccess.requiredText(d.topic(), 200, "Say what it covered.");
        LocalDate today = clock.today();
        LocalDate on = Values.day(d.heldOn(), today.minusDays(90), today, "It was held in the last 90 days.");
        String facilitator = OperationsAccess.requiredText(d.facilitator(), 120, "Name who led it.");
        List<Attendee> people = attendees(d.people());
        int attendees = people.isEmpty() ? Values.whole(d.attendees(), 1, 2000, "Enter how many people took part (1 to 2,000).") : people.size();
        String note = OperationsAccess.text(d.note(), 500, "The note");
        List<String> departments = departments(d.departments());
        String method = Values.optionalOneOf(d.method(), TRAINING_METHODS, "Choose how it was given.");
        List<ToolboxTask> tasks = kind.equals("TOOLBOX_TALK") ? tasks(d.tasks()) : List.of();
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.trainings (id, kind, topic, held_on, facilitator, attendees, note, recorded_by, recorded_name, departments, method)
                VALUES (:id, :kind, :topic, :on, :facilitator, :attendees, :note, :by, :name, :departments, :method)
                """).param("id", id).param("kind", kind).param("topic", topic).param("on", on).param("facilitator", facilitator)
                .param("attendees", attendees).param("note", note).param("by", me.id()).param("name", me.label())
                .param("departments", departments.toArray(String[]::new)).param("method", method).update();
        for (Attendee a : people) {
            jdbc.sql("INSERT INTO hse.training_attendees (id, training_id, person_ref, name, department) VALUES (:aid, :id, :ref, :name, :dept)")
                    .param("aid", Ids.newId()).param("id", id).param("ref", a.ref()).param("name", a.name()).param("dept", a.department()).update();
        }
        for (int i = 0; i < tasks.size(); i++) {
            ToolboxTask t = tasks.get(i);
            jdbc.sql("INSERT INTO hse.toolbox_tasks (id, training_id, seq, task, hazards, controls) VALUES (:tid, :id, :seq, :task, :hazards, :controls)")
                    .param("tid", Ids.newId()).param("id", id).param("seq", i + 1).param("task", t.task()).param("hazards", t.hazards())
                    .param("controls", t.controls()).update();
        }
        audit.record("hse.training_recorded", "hse_training", id, null, Map.of("kind", kind, "topic", topic, "attendees", attendees));
        return trainings(3650, null).stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    List<TrainingView> trainings(Integer days, String department) {
        int window = days == null ? 365 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        String dept = departmentFilter(department);
        return jdbc.sql("""
                SELECT t.id, t.kind, t.topic, t.held_on, t.facilitator, t.attendees, t.note, t.recorded_name, t.recorded_at,
                       array_to_string(t.departments, ',') AS departments, t.method,
                       (SELECT count(*) FROM hse.training_attendees a WHERE a.training_id = t.id)::int AS named,
                       (SELECT count(*) FROM hse.toolbox_tasks k WHERE k.training_id = t.id)::int AS tasks
                FROM hse.trainings t
                WHERE t.held_on >= :from AND (CAST(:dept AS text) IS NULL OR cardinality(t.departments) = 0 OR CAST(:dept AS text) = ANY (t.departments))
                ORDER BY t.held_on DESC, t.recorded_at DESC LIMIT 1000
                """).param("from", clock.today().minusDays(window)).param("dept", dept).query(TrainingView.class).list();
    }

    @Transactional(readOnly = true)
    Map<String, Object> training(UUID id) {
        TrainingView t = trainings(3650, null).stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow(() -> NotFoundException.of("Training", id));
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("training", t);
        out.put("people", jdbc.sql("SELECT person_ref AS ref, name, department FROM hse.training_attendees WHERE training_id = :id ORDER BY name")
                .param("id", id).query(Attendee.class).list());
        out.put("tasks", jdbc.sql("SELECT task, hazards, controls FROM hse.toolbox_tasks WHERE training_id = :id ORDER BY seq")
                .param("id", id).query(ToolboxTask.class).list());
        return out;
    }

    @Transactional(readOnly = true)
    List<TrainingRecord> records(String q, Integer days) {
        int window = days == null ? 1825 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        String term = q == null || q.isBlank() ? null : "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                SELECT t.id AS training_id, a.name, a.department, t.held_on, t.kind, t.topic, t.method, t.facilitator
                FROM hse.training_attendees a JOIN hse.trainings t ON t.id = a.training_id
                WHERE t.held_on >= :from AND (CAST(:q AS text) IS NULL OR a.name ILIKE CAST(:q AS text) OR a.department ILIKE CAST(:q AS text))
                ORDER BY a.name, t.held_on DESC LIMIT 2000
                """).param("from", clock.today().minusDays(window)).param("q", term).query(TrainingRecord.class).list();
    }

    private List<Attendee> attendees(List<Attendee> sent) {
        if (sent == null || sent.isEmpty()) {
            return List.of();
        }
        if (sent.size() > MOST_ATTENDEES) {
            throw new BusinessRuleException("TOO_MANY_PEOPLE", "A session lists up to " + MOST_ATTENDEES + " people.");
        }
        java.util.Map<String, Attendee> out = new java.util.LinkedHashMap<>();
        for (Attendee a : sent) {
            if (a == null) {
                continue;
            }
            String ref = a.ref() == null || a.ref().isBlank() ? null : a.ref().strip();
            Attendee resolved;
            if (ref != null) {
                HrDirectory.Person p = directory.person("EMPLOYEE", ref)
                        .orElseThrow(() -> new BusinessRuleException("BAD_PERSON", "A person in the list was not found in HR. Search again or type the name."));
                resolved = new Attendee(ref, p.name(), p.department());
            } else {
                String name = OperationsAccess.requiredText(a.name(), 120, "Give each person's name.");
                if (name.length() < 2) {
                    throw new BusinessRuleException("REQUIRED", "Give each person's name.");
                }
                resolved = new Attendee(null, name, OperationsAccess.text(a.department(), 120, "The department"));
            }
            out.putIfAbsent(resolved.name().toLowerCase(java.util.Locale.ROOT), resolved);
        }
        return List.copyOf(out.values());
    }

    private static List<ToolboxTask> tasks(List<ToolboxTask> sent) {
        List<ToolboxTask> given = sent == null ? List.of() : sent.stream().filter(t -> t != null && t.task() != null && !t.task().isBlank()).toList();
        if (given.isEmpty()) {
            throw new BusinessRuleException("TASKS_REQUIRED", "List the tasks discussed at the toolbox talk, each with its hazards and controls.");
        }
        if (given.size() > MOST_TASKS) {
            throw new BusinessRuleException("TOO_MANY_TASKS", "A toolbox talk covers up to " + MOST_TASKS + " tasks.");
        }
        return given.stream().map(t -> {
            String task = OperationsAccess.requiredText(t.task(), 200, "Each task");
            String hazards = OperationsAccess.requiredText(t.hazards(), 500, "Give the hazards of " + task + ".");
            String controls = OperationsAccess.requiredText(t.controls(), 500, "Give the controls for " + task + ".");
            if (hazards.length() < 2 || controls.length() < 2) {
                throw new BusinessRuleException("REQUIRED", "Give the hazards and the controls of each task.");
            }
            return new ToolboxTask(task, hazards, controls);
        }).toList();
    }

    @Transactional(readOnly = true)
    List<StandardView> standards(String department) {
        String dept = departmentFilter(department);
        return jdbc.sql(STANDARDS + """
                 WHERE s.removed_at IS NULL AND (CAST(:dept AS text) IS NULL OR cardinality(s.departments) = 0 OR CAST(:dept AS text) = ANY (s.departments))
                 ORDER BY s.status = 'NOT_COMPLIANT' DESC, s.status = 'PARTLY' DESC, s.reference
                """).param("soon", clock.today().plusDays(30)).param("dept", dept).query(StandardView.class).list();
    }

    StandardView addStandard(StandardInput in) {
        StandardInput d = in == null ? new StandardInput(null, null, null, null, null, null, null, null, null, null) : in;
        String reference = OperationsAccess.requiredText(d.reference(), 80, "Give the reference (for example Act 651).");
        if (jdbc.sql("SELECT count(*) FROM hse.standards WHERE lower(reference) = lower(:r) AND removed_at IS NULL").param("r", reference).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", reference + " is already in the register.");
        }
        String title = OperationsAccess.requiredText(d.title(), 300, "Give the title of the law or standard.");
        String authority = OperationsAccess.requiredText(d.authority(), 160, "Name the authority that enforces it.");
        String requirement = OperationsAccess.requiredText(d.requirement(), 1000, "Say what it requires of the company.");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.standards (id, reference, title, authority, requirement, updated_by, updated_name, departments)
                VALUES (:id, :reference, :title, :authority, :requirement, :by, :name, :departments)
                """).param("id", id).param("reference", reference).param("title", title).param("authority", authority)
                .param("requirement", requirement).param("by", me.id()).param("name", me.label())
                .param("departments", departments(d.departments()).toArray(String[]::new)).update();
        audit.record("hse.standard_added", "hse_standard", id, null, Map.of("reference", reference, "title", title));
        return assess(id, d);
    }

    StandardView assess(UUID id, StandardInput in) {
        StandardView before = standard(id);
        StandardInput d = in == null ? new StandardInput(null, null, null, null, null, null, null, null, null, null) : in;
        String status = Values.oneOf(d.status() == null ? before.status() : d.status(), STANDARD_STATUSES, "Choose how far the company complies.");
        String how = OperationsAccess.text(d.howWeComply(), 1000, "How the company complies");
        LocalDate today = clock.today();
        LocalDate reviewed = d.reviewedOn() == null ? null : Values.day(d.reviewedOn(), today.minusYears(5), today, "The review date is not in the future.");
        LocalDate next = d.nextReviewOn() == null ? null
                : Values.day(d.nextReviewOn(), reviewed == null ? today : reviewed, today.plusYears(5), "The next review comes after the last one.");
        String owner = OperationsAccess.text(d.ownerName(), 120, "The owner");
        List<String> departments = d.departments() == null ? before.departments() : departments(d.departments());
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.standards SET status = :status, how_we_comply = :how, reviewed_on = :reviewed, next_review_on = :next, owner_name = :owner,
                    departments = :departments, updated_by = :by, updated_name = :name, updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("status", status).param("how", how).param("reviewed", reviewed).param("next", next).param("owner", owner)
                .param("departments", departments.toArray(String[]::new)).param("by", me.id()).param("name", me.label()).param("now", clock.now())
                .param("id", id).update();
        StandardView after = standard(id);
        audit.record("hse.standard_assessed", "hse_standard", id, before, after);
        return after;
    }

    void removeStandard(UUID id, String reason) {
        StandardView before = standard(id);
        String why = OperationsAccess.requiredText(reason, 500, "Say why it is deleted from the register.");
        if (why.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Say why it is deleted from the register.");
        }
        CurrentUser me = access.user();
        int changed = jdbc.sql("""
                UPDATE hse.standards SET removed_at = :now, removed_by = :by, removed_name = :name, remove_reason = :reason, version = version + 1
                WHERE id = :id AND removed_at IS NULL
                """).param("now", clock.now()).param("by", me.id()).param("name", me.label()).param("reason", why).param("id", id).update();
        if (changed == 0) {
            throw NotFoundException.of("Standard", id);
        }
        audit.record("hse.standard_removed", "hse_standard", id, before, Map.of("reason", why));
    }

    @Transactional(readOnly = true)
    StandardView standard(UUID id) {
        return jdbc.sql(STANDARDS + " WHERE s.id = :id AND s.removed_at IS NULL").param("id", id).param("soon", clock.today().plusDays(30)).query(StandardView.class)
                .optional().orElseThrow(() -> NotFoundException.of("Standard", id));
    }

    HoursView setHours(HoursInput in) {
        HoursInput d = in == null ? new HoursInput(null, null, null) : in;
        LocalDate thisMonth = clock.today().withDayOfMonth(1);
        LocalDate month = Values.day(d.month() == null ? null : d.month().withDayOfMonth(1), thisMonth.minusMonths(24), thisMonth,
                "Choose a month in the last two years.");
        BigDecimal employees = Values.decimal(d.employeeHours(), BigDecimal.ZERO, MOST_HOURS, 1, "Enter the hours worked by employees.");
        BigDecimal contractors = Values.decimal(d.contractorHours() == null ? BigDecimal.ZERO : d.contractorHours(), BigDecimal.ZERO, MOST_HOURS, 1,
                "Enter the hours worked by contractors.");
        HoursView before = hours().stream().filter(h -> h.month().equals(month)).findFirst().orElse(null);
        CurrentUser me = access.user();
        jdbc.sql("""
                INSERT INTO hse.hours (month, employee_hours, contractor_hours, updated_by, updated_name, updated_at)
                VALUES (:month, :employees, :contractors, :by, :name, :now)
                ON CONFLICT (month) DO UPDATE SET employee_hours = EXCLUDED.employee_hours, contractor_hours = EXCLUDED.contractor_hours,
                    updated_by = EXCLUDED.updated_by, updated_name = EXCLUDED.updated_name, updated_at = EXCLUDED.updated_at
                """).param("month", month).param("employees", employees).param("contractors", contractors).param("by", me.id())
                .param("name", me.label()).param("now", clock.now()).update();
        HoursView after = hours().stream().filter(h -> h.month().equals(month)).findFirst().orElseThrow();
        audit.record("hse.hours_set", "hse_hours", month, before, after);
        return after;
    }

    @Transactional(readOnly = true)
    List<HoursView> hours() {
        return jdbc.sql("""
                SELECT month, employee_hours, contractor_hours, updated_name, updated_at FROM hse.hours
                WHERE month >= :from ORDER BY month DESC
                """).param("from", clock.today().withDayOfMonth(1).minusMonths(24)).query(HoursView.class).list();
    }
}
