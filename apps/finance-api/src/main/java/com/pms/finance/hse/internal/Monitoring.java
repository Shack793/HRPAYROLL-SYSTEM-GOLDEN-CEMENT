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
    static final List<String> STANDARD_STATUSES = List.of("COMPLIANT", "PARTLY", "NOT_COMPLIANT", "NOT_ASSESSED", "WATCH");
    private static final BigDecimal MOST_READING = new BigDecimal("999999.999");
    private static final BigDecimal MOST_LIMIT = new BigDecimal("9999999.999");
    private static final BigDecimal MOST_HOURS = new BigDecimal("99999999.9");

    private static final String STANDARDS = """
            SELECT s.id, s.reference, s.title, s.authority, s.requirement, s.how_we_comply, s.status, s.reviewed_on, s.next_review_on,
                   (s.next_review_on IS NOT NULL AND s.next_review_on <= :soon) AS review_due, s.owner_name, s.updated_name, s.updated_at,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_id = s.id)::int AS files
            FROM hse.standards s
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Monitoring(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record LimitView(String parameter, String label, String unit, BigDecimal limitValue, String basis, String updatedName, OffsetDateTime updatedAt) {
    }

    record EnvLimitInput(BigDecimal limitValue, String basis) {
    }

    record ReadingInput(String parameter, String point, OffsetDateTime measuredAt, BigDecimal value, String note) {
    }

    record ReadingView(UUID id, String parameter, String label, String unit, String point, OffsetDateTime measuredAt, BigDecimal value,
                       BigDecimal limitValue, boolean exceeded, String note, String recordedName, OffsetDateTime recordedAt) {
    }

    record TrainingInput(String kind, String topic, LocalDate heldOn, String facilitator, Integer attendees, String note) {
    }

    record TrainingView(UUID id, String kind, String topic, LocalDate heldOn, String facilitator, int attendees, String note, String recordedName,
                        OffsetDateTime recordedAt) {
    }

    record StandardInput(String reference, String title, String authority, String requirement, String howWeComply, String status,
                         LocalDate reviewedOn, LocalDate nextReviewOn, String ownerName) {
    }

    record StandardView(UUID id, String reference, String title, String authority, String requirement, String howWeComply, String status,
                        LocalDate reviewedOn, LocalDate nextReviewOn, boolean reviewDue, String ownerName, String updatedName, OffsetDateTime updatedAt,
                        int files) {
    }

    record HoursInput(LocalDate month, BigDecimal employeeHours, BigDecimal contractorHours) {
    }

    record HoursView(LocalDate month, BigDecimal employeeHours, BigDecimal contractorHours, String updatedName, OffsetDateTime updatedAt) {
    }

    @Transactional(readOnly = true)
    List<LimitView> limits() {
        return jdbc.sql("SELECT parameter, label, unit, limit_value, basis, updated_name, updated_at FROM hse.env_limits ORDER BY position")
                .query(LimitView.class).list();
    }

    LimitView setLimit(String parameter, EnvLimitInput in) {
        access.require(Permission.HSE_APPROVE, "set environmental limits; the HSE manager sets them");
        LimitView before = limits().stream().filter(l -> l.parameter().equals(parameter)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Limit", parameter));
        BigDecimal value = in == null || in.limitValue() == null ? null
                : Values.decimal(in.limitValue(), new BigDecimal("0.001"), MOST_LIMIT, 3, "Enter a limit above zero.");
        String basis = OperationsAccess.requiredText(in == null ? null : in.basis(), 300, "Say where the limit comes from (the standard or the permit).");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.env_limits SET limit_value = :value, basis = :basis, updated_by = :by, updated_name = :name, updated_at = :now
                WHERE parameter = :parameter
                """).param("value", value).param("basis", basis).param("by", me.id()).param("name", me.label()).param("now", clock.now())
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
                INSERT INTO hse.env_readings (id, parameter, point, measured_at, value, limit_value, note, recorded_by, recorded_name)
                VALUES (:id, :parameter, :point, :at, :value, :limit, :note, :by, :name)
                """).param("id", id).param("parameter", parameter).param("point", point).param("at", at).param("value", value)
                .param("limit", limit.limitValue()).param("note", note).param("by", me.id()).param("name", me.label()).update();
        ReadingView created = reading(id);
        audit.record("hse.reading_recorded", "hse_reading", id, null, Map.of("parameter", parameter, "point", point, "value", value,
                "exceeded", created.exceeded()));
        return created;
    }

    @Transactional(readOnly = true)
    List<ReadingView> readings(String parameter, Integer days) {
        int window = days == null ? 90 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        String where = parameter == null || parameter.isBlank() ? "" : " AND r.parameter = :parameter";
        return jdbc.sql(READINGS + " WHERE r.measured_at >= :from" + where + " ORDER BY r.measured_at DESC LIMIT 1000")
                .param("from", clock.now().minusDays(window)).param("parameter", parameter == null ? null : parameter.strip().toUpperCase())
                .query(ReadingView.class).list();
    }

    private static final String READINGS = """
            SELECT r.id, r.parameter, l.label, l.unit, r.point, r.measured_at, r.value, r.limit_value, r.exceeded, r.note, r.recorded_name, r.recorded_at
            FROM hse.env_readings r JOIN hse.env_limits l ON l.parameter = r.parameter
            """;

    private ReadingView reading(UUID id) {
        return jdbc.sql(READINGS + " WHERE r.id = :id").param("id", id).query(ReadingView.class).single();
    }

    TrainingView addTraining(TrainingInput in) {
        TrainingInput d = in == null ? new TrainingInput(null, null, null, null, null, null) : in;
        String kind = Values.oneOf(d.kind(), TRAINING_KINDS, "Choose the kind of training or drill.");
        String topic = OperationsAccess.requiredText(d.topic(), 200, "Say what it covered.");
        LocalDate today = clock.today();
        LocalDate on = Values.day(d.heldOn(), today.minusDays(90), today, "It was held in the last 90 days.");
        String facilitator = OperationsAccess.requiredText(d.facilitator(), 120, "Name who led it.");
        int attendees = Values.whole(d.attendees(), 1, 2000, "Enter how many people took part (1 to 2,000).");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.trainings (id, kind, topic, held_on, facilitator, attendees, note, recorded_by, recorded_name)
                VALUES (:id, :kind, :topic, :on, :facilitator, :attendees, :note, :by, :name)
                """).param("id", id).param("kind", kind).param("topic", topic).param("on", on).param("facilitator", facilitator)
                .param("attendees", attendees).param("note", note).param("by", me.id()).param("name", me.label()).update();
        audit.record("hse.training_recorded", "hse_training", id, null, Map.of("kind", kind, "topic", topic, "attendees", attendees));
        return trainings(3650).stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    List<TrainingView> trainings(Integer days) {
        int window = days == null ? 365 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        return jdbc.sql("""
                SELECT id, kind, topic, held_on, facilitator, attendees, note, recorded_name, recorded_at FROM hse.trainings
                WHERE held_on >= :from ORDER BY held_on DESC, recorded_at DESC LIMIT 1000
                """).param("from", clock.today().minusDays(window)).query(TrainingView.class).list();
    }

    @Transactional(readOnly = true)
    List<StandardView> standards() {
        return jdbc.sql(STANDARDS + " WHERE s.removed_at IS NULL ORDER BY s.status = 'NOT_COMPLIANT' DESC, s.status = 'PARTLY' DESC, s.reference")
                .param("soon", clock.today().plusDays(30)).query(StandardView.class).list();
    }

    StandardView addStandard(StandardInput in) {
        StandardInput d = in == null ? new StandardInput(null, null, null, null, null, null, null, null, null) : in;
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
                INSERT INTO hse.standards (id, reference, title, authority, requirement, updated_by, updated_name)
                VALUES (:id, :reference, :title, :authority, :requirement, :by, :name)
                """).param("id", id).param("reference", reference).param("title", title).param("authority", authority)
                .param("requirement", requirement).param("by", me.id()).param("name", me.label()).update();
        audit.record("hse.standard_added", "hse_standard", id, null, Map.of("reference", reference, "title", title));
        return assess(id, d);
    }

    StandardView assess(UUID id, StandardInput in) {
        StandardView before = standard(id);
        StandardInput d = in == null ? new StandardInput(null, null, null, null, null, null, null, null, null) : in;
        String status = Values.oneOf(d.status() == null ? before.status() : d.status(), STANDARD_STATUSES, "Choose how far the company complies.");
        String how = OperationsAccess.text(d.howWeComply(), 1000, "How the company complies");
        LocalDate today = clock.today();
        LocalDate reviewed = d.reviewedOn() == null ? null : Values.day(d.reviewedOn(), today.minusYears(5), today, "The review date is not in the future.");
        LocalDate next = d.nextReviewOn() == null ? null
                : Values.day(d.nextReviewOn(), reviewed == null ? today : reviewed, today.plusYears(5), "The next review comes after the last one.");
        String owner = OperationsAccess.text(d.ownerName(), 120, "The owner");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.standards SET status = :status, how_we_comply = :how, reviewed_on = :reviewed, next_review_on = :next, owner_name = :owner,
                    updated_by = :by, updated_name = :name, updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("status", status).param("how", how).param("reviewed", reviewed).param("next", next).param("owner", owner)
                .param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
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
