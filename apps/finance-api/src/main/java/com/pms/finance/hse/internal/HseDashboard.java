// The HSE dashboard: safety rates per million hours worked, what needs attention today (stopped work, actions to check), lessons and the sidebar count.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class HseDashboard {

    private static final BigDecimal MILLION = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Incidents incidents;
    private final Permits permits;

    HseDashboard(JdbcClient jdbc, OperationsAccess access, FinanceClock clock, Incidents incidents, Permits permits) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.incidents = incidents;
        this.permits = permits;
    }

    Map<String, Object> summary() {
        CurrentUser me = access.user();
        long newReports = me.has(Permission.HSE_MANAGE) ? count("SELECT count(*) FROM hse.incidents WHERE from_staff AND reviewed_at IS NULL") : 0;
        long awaiting = me.has(Permission.HSE_APPROVE) ? count("SELECT count(*) FROM hse.permits WHERE status = 'REQUESTED'") : 0;
        long toVerify = me.has(Permission.HSE_MANAGE) ? count("SELECT count(*) FROM hse.actions WHERE status = 'DONE'") : 0;
        long stopped = count("SELECT count(*) FROM hse.incidents WHERE work_stopped_at IS NOT NULL AND work_resumed_at IS NULL");
        long papers = me.has(Permission.HSE_MANAGE) ? papers().size() : 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("newReports", newReports);
        out.put("permitsAwaiting", awaiting);
        out.put("actionsToVerify", toVerify);
        out.put("workStopped", stopped);
        out.put("papersDue", papers);
        out.put("attention", newReports + awaiting + toVerify + stopped + papers);
        return out;
    }

    static final int PAPERS_WINDOW_DAYS = 30;

    record Paper(String holderType, UUID holderId, String holder, String paper, LocalDate until, int daysLeft) {
    }

    @Transactional(readOnly = true)
    List<Paper> papers() {
        return jdbc.sql("""
                SELECT p.holder_type, p.holder_id, p.holder, p.paper, p.until, (p.until - CAST(:today AS date))::int AS days_left FROM (
                    SELECT 'VEHICLE' AS holder_type, v.id AS holder_id, v.reg_no AS holder, 'ROADWORTHY' AS paper, v.roadworthy_until AS until
                    FROM fleet.vehicles v WHERE v.status <> 'RETIRED' AND v.roadworthy_until IS NOT NULL
                    UNION ALL
                    SELECT 'VEHICLE', v.id, v.reg_no, 'INSURANCE', v.insurance_until FROM fleet.vehicles v
                    WHERE v.status <> 'RETIRED' AND v.insurance_until IS NOT NULL
                    UNION ALL
                    SELECT 'DRIVER', d.id, d.name, 'LICENCE', d.licence_until FROM fleet.drivers d WHERE d.active AND d.licence_until IS NOT NULL
                ) p
                WHERE p.until <= CAST(:soon AS date)
                ORDER BY p.until, p.holder
                """).param("today", clock.today()).param("soon", clock.today().plusDays(PAPERS_WINDOW_DAYS)).query(Paper.class).list();
    }

    Map<String, Object> overview() {
        LocalDate today = clock.today();
        OffsetDateTime now = clock.now();
        Map<String, Object> out = new LinkedHashMap<>();

        OffsetDateTime lastLti = jdbc.sql("""
                SELECT max(occurred_at) FROM hse.incidents WHERE kind IN ('LOST_TIME','FATALITY') AND person_type IN ('EMPLOYEE','CONTRACTOR')
                """).query(OffsetDateTime.class).optional().orElse(null);
        OffsetDateTime firstRecord = jdbc.sql("SELECT min(occurred_at) FROM hse.incidents").query(OffsetDateTime.class).optional().orElse(null);
        out.put("lastLtiAt", lastLti);
        out.put("daysWithoutLti", lastLti != null ? ChronoUnit.DAYS.between(lastLti.atZoneSameInstant(clock.zone()).toLocalDate(), today) : null);
        out.put("recordsSince", firstRecord);

        LocalDate from = today.withDayOfMonth(1).minusMonths(11);
        BigDecimal hours = jdbc.sql("SELECT coalesce(sum(employee_hours + contractor_hours), 0) FROM hse.hours WHERE month >= :from")
                .param("from", from).query(BigDecimal.class).single();
        Map<String, Object> counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE kind = 'LOST_TIME') AS ltis,
                       count(*) FILTER (WHERE kind = 'FATALITY') AS fatalities,
                       count(*) FILTER (WHERE kind IN ('FATALITY','LOST_TIME','RESTRICTED_WORK','MEDICAL_TREATMENT')) AS recordables,
                       coalesce(sum(days_lost), 0) AS days_lost
                FROM hse.incidents
                WHERE occurred_at >= :from AND person_type IN ('EMPLOYEE','CONTRACTOR')
                """).param("from", from.atStartOfDay(clock.zone()).toOffsetDateTime()).query().singleRow();
        Map<String, Object> rates = new LinkedHashMap<>();
        rates.put("since", from);
        rates.put("hours", hours);
        rates.put("ltis", counts.get("ltis"));
        rates.put("fatalities", counts.get("fatalities"));
        rates.put("recordables", counts.get("recordables"));
        rates.put("daysLost", counts.get("days_lost"));
        rates.put("ltifr", rate(counts.get("ltis"), hours));
        rates.put("trifr", rate(counts.get("recordables"), hours));
        rates.put("severityRate", rate(counts.get("days_lost"), hours));
        rates.put("monthsWithHours", jdbc.sql("SELECT count(*) FROM hse.hours WHERE month >= :from").param("from", from).query(Long.class).single());
        out.put("rates", rates);

        out.put("incidents", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status <> 'CLOSED') AS open,
                       count(*) FILTER (WHERE from_staff AND reviewed_at IS NULL) AS new_reports,
                       count(*) FILTER (WHERE occurred_at >= :month AND kind = 'NEAR_MISS') AS near_misses_30,
                       count(*) FILTER (WHERE occurred_at >= :month AND kind = 'OBSERVATION') AS observations_30,
                       count(*) FILTER (WHERE occurred_at >= :month AND kind NOT IN ('NEAR_MISS','OBSERVATION')) AS incidents_30
                FROM hse.incidents
                """).param("month", now.minusDays(30)).query().singleRow());
        out.put("actions", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'OPEN') AS open, count(*) FILTER (WHERE status = 'OPEN' AND due_on < :today) AS overdue,
                       count(*) FILTER (WHERE status = 'DONE') AS to_verify,
                       count(*) FILTER (WHERE status = 'VERIFIED' AND verified_at >= :month) AS verified_30,
                       count(*) FILTER (WHERE status = 'OPEN' AND escalation > 0) AS escalated,
                       count(*) FILTER (WHERE status = 'OPEN' AND priority = 'HIGH') AS high_open
                FROM hse.actions
                """).param("today", today).param("month", now.minusDays(30)).query().singleRow());
        out.put("permits", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'REQUESTED') AS awaiting,
                       count(*) FILTER (WHERE status = 'APPROVED' AND :now BETWEEN valid_from AND valid_to) AS live,
                       count(*) FILTER (WHERE status = 'APPROVED' AND valid_to < :now) AS to_close
                FROM hse.permits
                """).param("now", now).query().singleRow());
        out.put("inspections", jdbc.sql("""
                SELECT count(*) AS this_month, coalesce(sum(failed), 0) AS failed_items, coalesce(sum(checked), 0) AS checked_items
                FROM hse.inspections WHERE inspected_on >= :month
                """).param("month", today.withDayOfMonth(1)).query().singleRow());
        out.put("risks", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'ACTIVE') AS active,
                       count(*) FILTER (WHERE status = 'ACTIVE' AND residual_score >= 10) AS high,
                       count(*) FILTER (WHERE status = 'ACTIVE' AND review_on <= :soon) AS reviews_due
                FROM hse.risks
                """).param("soon", today.plusDays(30)).query().singleRow());
        out.put("environment", jdbc.sql("""
                SELECT count(*) FILTER (WHERE exceeded) AS exceedances_30, count(*) AS readings_30
                FROM hse.env_readings WHERE measured_at >= :month
                """).param("month", now.minusDays(30)).query().singleRow());
        out.put("training", jdbc.sql("""
                SELECT count(*) FILTER (WHERE held_on >= :month) AS sessions_this_month,
                       coalesce(sum(attendees) FILTER (WHERE held_on >= :month), 0) AS people_this_month,
                       max(held_on) FILTER (WHERE kind IN ('FIRE_DRILL','EVACUATION_DRILL')) AS last_drill
                FROM hse.trainings
                """).param("month", today.withDayOfMonth(1)).query().singleRow());
        out.put("standards", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'NOT_COMPLIANT') AS not_compliant, count(*) FILTER (WHERE status = 'PARTLY') AS partly,
                       count(*) FILTER (WHERE status = 'NOT_ASSESSED') AS not_assessed,
                       count(*) FILTER (WHERE next_review_on IS NOT NULL AND next_review_on <= :soon) AS reviews_due
                FROM hse.standards WHERE removed_at IS NULL
                """).param("soon", today.plusDays(30)).query().singleRow());
        out.put("trend", jdbc.sql("""
                SELECT to_char(m, 'YYYY-MM') AS month,
                       (SELECT count(*) FROM hse.incidents i WHERE i.occurred_at >= m AND i.occurred_at < m + interval '1 month'
                          AND i.kind NOT IN ('NEAR_MISS','OBSERVATION')) AS incidents,
                       (SELECT count(*) FROM hse.incidents i WHERE i.occurred_at >= m AND i.occurred_at < m + interval '1 month'
                          AND i.kind IN ('NEAR_MISS','OBSERVATION')) AS near_misses
                FROM generate_series(CAST(:from AS timestamptz), CAST(:to AS timestamptz), interval '1 month') AS m
                ORDER BY m
                """).param("from", today.withDayOfMonth(1).minusMonths(5).atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("to", today.withDayOfMonth(1).atStartOfDay(clock.zone()).toOffsetDateTime()).query().listOfRows());

        out.put("workStopped", incidents.list("STOPPED", null, 3650).stream().limit(8).toList());
        out.put("actionsToVerify", incidents.actions("DONE").stream().limit(8).toList());
        out.put("lessons", incidents.lessons().stream().limit(5).toList());
        out.put("overdueActions", incidents.actions("OVERDUE").stream().limit(8).toList());
        out.put("permitsToDecide", permits.list("REQUESTED").stream().limit(8).toList());
        out.put("papers", papers());
        out.put("permitsToClose", permits.list("CURRENT").stream().filter(p -> p.state().equals("EXPIRED")).limit(8).toList());
        out.put("newReports", incidents.list("NEW", null, 90).stream().limit(8).toList());
        out.put("exceedances", jdbc.sql("""
                SELECT r.id, l.label, l.unit, r.point, r.measured_at, r.value, r.limit_value, r.limit_min FROM hse.env_readings r
                JOIN hse.env_limits l ON l.parameter = r.parameter WHERE r.exceeded AND r.measured_at >= :month ORDER BY r.measured_at DESC LIMIT 8
                """).param("month", now.minusDays(30)).query().listOfRows());
        return out;
    }

    private static BigDecimal rate(Object events, BigDecimal hours) {
        if (hours == null || hours.signum() == 0) {
            return null;
        }
        BigDecimal n = new BigDecimal(String.valueOf(events));
        return n.multiply(MILLION).divide(hours, 2, RoundingMode.HALF_UP);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
