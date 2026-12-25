// The HSE plan's objectives and KPI tracker: each month of a year counted from the records already kept (incidents, inspections, actions, training and hours).
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class HseKpis {

    private static final String RECORDABLE = "'MEDICAL_TREATMENT','RESTRICTED_WORK','LOST_TIME','FATALITY'";

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final FinanceClock clock;

    HseKpis(JdbcClient jdbc, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    public KpiYear year(Integer year) {
        access.require(Permission.HSE_VIEW, "see the HSE figures");
        int y = year == null ? clock.today().getYear() : year;
        if (y < 2000 || y > clock.today().getYear()) {
            throw new com.pms.finance.platform.error.BusinessRuleException("BAD_YEAR", "Choose a year up to this one.");
        }
        String zone = clock.zone().getId();
        List<KpiRow> rows = new ArrayList<>();
        rows.add(count("Fatalities", incidents("kind = 'FATALITY'"), y, zone));
        rows.add(count("Lost time injuries", incidents("kind = 'LOST_TIME'"), y, zone));
        rows.add(count("Recordable injuries", incidents("kind IN (" + RECORDABLE + ")"), y, zone));
        rows.add(count("Near misses reported", incidents("kind = 'NEAR_MISS'"), y, zone));
        rows.add(count("Inspections done", "SELECT extract(month FROM inspected_on)::int AS m, count(*)::numeric AS v FROM hse.inspections "
                + "WHERE extract(year FROM inspected_on) = :y GROUP BY 1", y, zone));
        rows.add(onTime(y, zone));
        rows.add(count("Toolbox talks", trainings("count(*)", "kind = 'TOOLBOX_TALK'"), y, zone));
        rows.add(count("Workers inducted", trainings("coalesce(sum(attendees), 0)", "kind = 'INDUCTION'"), y, zone));
        rows.add(count("Emergency drills", trainings("count(*)", "kind IN ('FIRE_DRILL','EVACUATION_DRILL')"), y, zone));
        rows.add(count("Hours worked", "SELECT extract(month FROM month)::int AS m, (coalesce(employee_hours, 0) + coalesce(contractor_hours, 0))::numeric AS v "
                + "FROM hse.hours WHERE extract(year FROM month) = :y", y, zone));
        return new KpiYear(y, rows);
    }

    public Excel.Download excel(Integer year) {
        KpiYear k = year(year);
        List<String> headings = new ArrayList<>(List.of("KPI"));
        headings.addAll(List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec", "Total"));
        List<List<Object>> out = new ArrayList<>();
        for (KpiRow r : k.rows()) {
            List<Object> row = new ArrayList<>();
            row.add(r.kpi() + (r.percent() ? " (%)" : ""));
            row.addAll(Arrays.asList((Object[]) r.months().toArray(new BigDecimal[0])));
            row.add(r.total());
            out.add(row);
        }
        return Excel.download("hse-kpi-tracker-" + k.year(), "HSE objectives and KPI tracker, " + k.year(), headings, out);
    }

    private static String incidents(String where) {
        return "SELECT extract(month FROM occurred_at AT TIME ZONE :zone)::int AS m, count(*)::numeric AS v FROM hse.incidents "
                + "WHERE extract(year FROM occurred_at AT TIME ZONE :zone) = :y AND " + where + " GROUP BY 1";
    }

    private static String trainings(String value, String where) {
        return "SELECT extract(month FROM held_on)::int AS m, " + value + "::numeric AS v FROM hse.trainings "
                + "WHERE extract(year FROM held_on) = :y AND " + where + " GROUP BY 1";
    }

    private KpiRow count(String kpi, String sql, int year, String zone) {
        BigDecimal[] months = new BigDecimal[12];
        Arrays.fill(months, BigDecimal.ZERO);
        for (Map<String, Object> r : jdbc.sql(sql).param("y", year).param("zone", zone).query().listOfRows()) {
            int m = ((Number) r.get("m")).intValue();
            months[m - 1] = months[m - 1].add((BigDecimal) r.get("v"));
        }
        BigDecimal total = Arrays.stream(months).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new KpiRow(kpi, Arrays.asList(months), total, false);
    }

    private KpiRow onTime(int year, String zone) {
        BigDecimal[] months = new BigDecimal[12];
        long done = 0;
        long kept = 0;
        for (Map<String, Object> r : jdbc.sql("""
                SELECT extract(month FROM done_at AT TIME ZONE :zone)::int AS m, count(*) AS done,
                       count(*) FILTER (WHERE (done_at AT TIME ZONE :zone)::date <= due_on) AS kept
                FROM hse.actions WHERE done_at IS NOT NULL AND status <> 'CANCELLED' AND extract(year FROM done_at AT TIME ZONE :zone) = :y GROUP BY 1
                """).param("y", year).param("zone", zone).query().listOfRows()) {
            int m = ((Number) r.get("m")).intValue();
            long d = ((Number) r.get("done")).longValue();
            long k = ((Number) r.get("kept")).longValue();
            months[m - 1] = percent(k, d);
            done += d;
            kept += k;
        }
        return new KpiRow("Corrective actions closed on time", Arrays.asList(months), percent(kept, done), true);
    }

    private static BigDecimal percent(long part, long whole) {
        return whole == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 0, RoundingMode.HALF_UP);
    }

    public record KpiRow(String kpi, List<BigDecimal> months, BigDecimal total, boolean percent) {
    }

    public record KpiYear(int year, List<KpiRow> rows) {
    }
}
