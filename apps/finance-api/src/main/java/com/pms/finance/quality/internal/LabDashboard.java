// The lab dashboard: today's work along the quality flow, what is due or out of specification, and the sidebar count.
package com.pms.finance.quality.internal;

import com.pms.finance.platform.FinanceClock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class LabDashboard {

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final Samples samples;
    private final Dispatch dispatch;

    LabDashboard(JdbcClient jdbc, FinanceClock clock, Samples samples, Dispatch dispatch) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.samples = samples;
        this.dispatch = dispatch;
    }

    Map<String, Object> summary() {
        List<Map<String, Object>> due = samples.due();
        long dueNow = due.stream().filter(d -> !((java.time.LocalDate) d.get("dueOn")).isAfter(clock.today())).count();
        long receipts = samples.receipts().size();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("testsDue", dueNow);
        out.put("receiptsAwaiting", receipts);
        out.put("attention", dueNow + receipts);
        return out;
    }

    Map<String, Object> overview() {
        OffsetDateTime today = clock.today().atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime now = clock.now();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flow", jdbc.sql("""
                SELECT (SELECT count(*) FROM quality.samples WHERE stage = 'RAW_MATERIAL' AND sampled_at >= :today AND status <> 'CANCELLED') AS raw_materials,
                       (SELECT count(*) FROM quality.samples WHERE stage = 'MILL' AND sampled_at >= :today AND status <> 'CANCELLED') AS mill,
                       (SELECT count(*) FROM quality.samples WHERE stage = 'SILO' AND sampled_at >= :today AND status <> 'CANCELLED') AS silo,
                       (SELECT count(*) FROM quality.bag_checks WHERE checked_at >= :today) AS bag_checks,
                       (SELECT count(*) FROM quality.samples WHERE stage = 'DISPATCH' AND dispatch_kind = 'BULK' AND sampled_at >= :today
                          AND status <> 'CANCELLED') AS bulk,
                       (SELECT count(*) FROM quality.samples WHERE stage = 'DISPATCH' AND sampled_at >= :today AND status <> 'CANCELLED') AS reference,
                       (SELECT count(*) FROM quality.results WHERE tested_at >= :today AND parameter IN ('SO3','LOI','IR','CHLORIDE','FREE_LIME','MGO',
                          'CACO3','MOISTURE')) AS chemical,
                       (SELECT count(*) FROM quality.results WHERE tested_at >= :today AND parameter IN ('STRENGTH_2D','STRENGTH_7D','STRENGTH_28D',
                          'INITIAL_SET','SOUNDNESS')) AS physical,
                       (SELECT count(*) FROM quality.feedback WHERE status = 'OPEN') AS feedback
                """).param("today", today).query().singleRow());
        out.put("counts", jdbc.sql("""
                SELECT (SELECT count(*) FROM quality.samples WHERE sampled_at >= :today AND status <> 'CANCELLED') AS samples_today,
                       (SELECT count(*) FROM quality.samples WHERE status = 'TESTING') AS testing,
                       (SELECT count(*) FROM quality.results WHERE in_spec = false AND tested_at >= :week) AS out_of_spec_7,
                       (SELECT count(*) FROM quality.results WHERE in_spec IS NOT NULL AND tested_at >= :month) AS checked_30,
                       (SELECT count(*) FROM quality.results WHERE in_spec AND tested_at >= :month) AS in_spec_30,
                       (SELECT count(*) FROM quality.bag_checks WHERE checked_at >= :today) AS bag_checks_today,
                       (SELECT count(*) FROM quality.bag_checks WHERE checked_at >= :today AND NOT passed) AS bag_checks_failed_today,
                       (SELECT count(*) FROM quality.samples WHERE stage = 'RAW_MATERIAL' AND decision = 'REJECTED' AND decided_at >= :month) AS rejected_30
                """).param("today", today).param("week", now.minusDays(7)).param("month", now.minusDays(30)).query().singleRow());
        out.put("due", samples.due());
        out.put("receipts", samples.receipts());
        out.put("feedback", dispatch.feedback("OPEN"));
        out.put("silos", dispatch.silos());
        out.put("outOfSpec", jdbc.sql("""
                SELECT r.id, r.sample_id, s.sample_no, s.stage, s.subject, s.point, r.parameter, r.value, r.min_value, r.max_value, r.tested_at
                FROM quality.results r JOIN quality.samples s ON s.id = r.sample_id
                WHERE r.in_spec = false AND r.tested_at >= :week ORDER BY r.tested_at DESC LIMIT 20
                """).param("week", now.minusDays(7)).query().listOfRows());
        out.put("bagChecks", dispatch.bags(1).stream().limit(10).toList());
        return out;
    }
}
