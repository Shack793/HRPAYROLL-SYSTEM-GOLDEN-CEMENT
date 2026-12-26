package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.SlipView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The sales manager's overview, an officer's day, the loading plan and the team's month. */
@Service
@Transactional(readOnly = true)
public class SalesDashboards {

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final OrderReads reads;
    private final SettingsService settings;
    private final FinanceClock clock;

    public SalesDashboards(JdbcClient jdbc, SalesAccess access, OrderReads reads, SettingsService settings, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.reads = reads;
        this.settings = settings;
        this.clock = clock;
    }

    /* ================================================================ the sales manager */

    /** Invoices that count as sales: issued, whatever has been paid or credited since. */
    static final List<String> INVOICED = List.of("ISSUED", "PART_PAID", "PAID", "CREDITED", "WRITTEN_OFF");

    public Map<String, Object> overview() {
        LocalDate today = clock.today();
        LocalDate month = today.withDayOfMonth(1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", today);
        out.put("kpis", jdbc.sql("""
                SELECT
                  (SELECT count(*) FROM sales.orders WHERE status = 'SUBMITTED') AS waiting,
                  (SELECT min(submitted_at) FROM sales.orders WHERE status = 'SUBMITTED') AS oldest_waiting,
                  (SELECT count(*) FROM sales.orders WHERE status = 'SUBMITTED' AND submitted_at < now() - make_interval(hours => :h)) AS late,
                  (SELECT count(*) FROM sales.orders WHERE decided_at >= CAST(:today AS date) AND status NOT IN ('RETURNED','REJECTED')) AS approved_today,
                  (SELECT count(*) FROM sales.orders WHERE status = 'CREDIT_HOLD') AS credit_holds,
                  (SELECT coalesce(sum(total), 0) FROM sales.orders WHERE status = 'CREDIT_HOLD') AS credit_hold_value,
                  (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id WHERE i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%' AND i.invoice_date >= :m) AS month_tonnes,
                  (SELECT coalesce(sum(total), 0) FROM billing.invoices WHERE kind = 'INVOICE' AND status IN (:invoiced) AND invoice_date >= :m) AS month_value,
                  (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id WHERE i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%' AND i.invoice_date >= :lm
                     AND i.invoice_date < :lmEnd) AS last_month_same_days_tonnes,
                  (SELECT coalesce(sum(tonnes), 0) FROM sales.targets WHERE month = :m) AS month_target,
                  (SELECT coalesce(sum(tonnes), 0) FROM sales.orders WHERE scheduled_date = :today AND status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED')) AS today_tonnes,
                  (SELECT coalesce(sum(trucks), 0) FROM sales.orders WHERE scheduled_date = :today AND status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED')) AS today_trucks,
                  (SELECT count(*) FROM sales.loading_slips WHERE status = 'HELD') AS held_trucks,
                  (SELECT count(*) FROM sales.claims WHERE status = 'OPEN') AS open_claims,
                  (SELECT count(*) FROM sales.applications WHERE status = 'SUBMITTED') AS applications_waiting,
                  (SELECT count(DISTINCT customer_id) FROM sales.orders WHERE status IN (:sold) AND coalesce(scheduled_date, requested_date) >= :m) AS active_distributors,
                  (SELECT count(*) FROM customers.customers WHERE status = 'ACTIVE') AS distributors,
                  (SELECT avg(extract(epoch FROM decided_at - submitted_at) / 60) FROM sales.orders
                     WHERE decided_at >= now() - interval '30 days' AND submitted_at IS NOT NULL AND decided_at > submitted_at) AS avg_decision_minutes
                """).param("h", settings.integer(SettingKey.SALES_APPROVAL_HOURS)).param("today", today).param("sold", Sales.SOLD).param("invoiced", INVOICED)
                .param("m", month).param("lm", month.minusMonths(1)).param("lmEnd", today.minusMonths(1).plusDays(1))
                .query().singleRow());
        out.put("daily", jdbc.sql("""
                SELECT d::date AS day,
                       coalesce((SELECT sum(l.tonnes) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id WHERE i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%' AND i.invoice_date = d::date), 0) AS tonnes,
                       coalesce((SELECT sum(i.total) FROM billing.invoices i WHERE i.kind = 'INVOICE' AND i.status IN (:invoiced) AND i.invoice_date = d::date), 0) AS value
                FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') d ORDER BY 1
                """).param("invoiced", INVOICED).param("from", today.minusDays(29)).param("to", today).query().listOfRows());
        out.put("pipeline", jdbc.sql("""
                SELECT status, count(*) AS orders, coalesce(sum(tonnes), 0) AS tonnes, coalesce(sum(total), 0) AS value
                FROM sales.orders WHERE status IN (:active) GROUP BY status
                """).param("active", Sales.ACTIVE).query().listOfRows());
        out.put("topDistributors", jdbc.sql("""
                SELECT c.id, c.name, c.code,
                       coalesce(sum((SELECT sum(l.tonnes) FROM billing.invoice_lines l WHERE l.invoice_id = i.id AND l.sku NOT LIKE 'SVC-%')), 0) AS tonnes,
                       sum(i.total) AS value, count(*) AS sales
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                WHERE i.kind = 'INVOICE' AND i.status IN (:invoiced) AND i.invoice_date >= :m
                GROUP BY c.id, c.name, c.code ORDER BY tonnes DESC LIMIT 8
                """).param("invoiced", INVOICED).param("m", month).query().listOfRows());
        out.put("capacity", week(today));
        out.put("team", team(month));
        out.put("quiet", quiet(null, 30));
        out.put("queue", reads.queue().stream().limit(5).toList());
        return out;
    }

    /** Trucks booked against capacity for the next seven days. */
    List<Map<String, Object>> week(LocalDate from) {
        int capacity = reads.capacity();
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            LocalDate d = from.plusDays(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d);
            m.put("booked", reads.trucksOn(d, null));
            m.put("capacity", capacity);
            m.put("waiting", jdbc.sql("SELECT coalesce(sum(trucks), 0) FROM sales.orders WHERE status = 'SUBMITTED' AND requested_date = :d")
                    .param("d", d).query(Integer.class).single());
            out.add(m);
        }
        return out;
    }

    /** Distributors who used to order but have gone quiet: the officers' call list. */
    List<Map<String, Object>> quiet(String officerId, int days) {
        return jdbc.sql("""
                SELECT c.id, c.name, c.code, c.phone, a.officer_name, max(o.created_at) AS last_order_at,
                       (current_date - max(o.created_at)::date) AS days_quiet
                FROM customers.customers c
                JOIN sales.orders o ON o.customer_id = c.id AND o.status IN (:sold)
                LEFT JOIN sales.assignments a ON a.customer_id = c.id
                WHERE c.status = 'ACTIVE' AND (CAST(:off AS text) IS NULL OR a.officer_id = :off)
                GROUP BY c.id, c.name, c.code, c.phone, a.officer_name
                HAVING max(o.created_at) < now() - make_interval(days => :d)
                ORDER BY max(o.created_at) LIMIT 12
                """).param("sold", Sales.SOLD).param("off", officerId).param("d", days).query().listOfRows();
    }

    /* ================================================================ a sales officer */

    public Map<String, Object> myDay() {
        String me = access.user().id();
        LocalDate today = clock.today();
        LocalDate month = today.withDayOfMonth(1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", today);
        out.put("name", access.user().label());
        out.put("kpis", jdbc.sql("""
                SELECT
                  (SELECT count(*) FROM sales.assignments WHERE officer_id = :me) AS distributors,
                  (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                       JOIN sales.assignments a ON a.customer_id = i.customer_id
                     WHERE a.officer_id = :me AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%' AND i.invoice_date >= :m) AS month_tonnes,
                  (SELECT coalesce(sum(i.total), 0) FROM billing.invoices i JOIN sales.assignments a ON a.customer_id = i.customer_id
                     WHERE a.officer_id = :me AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND i.invoice_date >= :m) AS month_value,
                  (SELECT tonnes FROM sales.targets WHERE officer_id = :me AND month = :m) AS month_target,
                  (SELECT count(*) FROM sales.orders o JOIN sales.assignments a ON a.customer_id = o.customer_id
                     WHERE a.officer_id = :me AND o.status = 'SUBMITTED') AS waiting,
                  (SELECT count(*) FROM sales.orders o JOIN sales.assignments a ON a.customer_id = o.customer_id
                     WHERE a.officer_id = :me AND o.status = 'CREDIT_HOLD') AS credit_holds,
                  (SELECT count(*) FROM sales.orders o JOIN sales.assignments a ON a.customer_id = o.customer_id
                     WHERE a.officer_id = :me AND o.status IN ('CONFIRMED','LOADING') AND EXISTS (SELECT 1 FROM sales.loading_slips l
                       WHERE l.order_id = o.id AND l.status = 'ISSUED' AND l.vehicle_reg IS NULL)) AS waiting_trucks,
                  (SELECT count(*) FROM sales.orders o JOIN sales.assignments a ON a.customer_id = o.customer_id
                     WHERE a.officer_id = :me AND o.status = 'LOADING') AS loading,
                  (SELECT count(*) FROM sales.activities WHERE officer_id = :me AND NOT done AND due_on <= :today) AS follow_ups
                """).param("me", me).param("invoiced", INVOICED).param("m", month).param("today", today).query().singleRow());
        // Paid and approved orders go to the plant by themselves. What still needs the officer: trucks the distributor hasn't named.
        out.put("needsYou", jdbc.sql(OrderService.SELECT + """
                 WHERE a.officer_id = :me AND (o.status IN ('CREDIT_HOLD','RETURNED')
                   OR (o.status = 'DRAFT' AND o.created_by = :me)
                   OR (o.status IN ('CONFIRMED','LOADING') AND o.scheduled_date <= :ahead AND EXISTS (SELECT 1 FROM sales.loading_slips l
                       WHERE l.order_id = o.id AND l.status = 'ISSUED' AND l.vehicle_reg IS NULL)))
                 ORDER BY o.updated_at DESC LIMIT 12""").param("me", me).param("ahead", today.plusDays(2))
                .query(OrderView.class).list());
        out.put("loadingToday", jdbc.sql(LoadingService.SLIP_SELECT + """
                 JOIN sales.assignments a ON a.customer_id = o.customer_id
                 WHERE a.officer_id = :me AND coalesce(l.collect_on, o.scheduled_date) = :today AND l.status <> 'CANCELLED' ORDER BY c.name, l.truck_seq""")
                .param("me", me).param("today", today).query(SlipView.class).list());
        out.put("followUps", jdbc.sql("""
                SELECT t.id, t.customer_id, c.name AS customer_name, t.kind, t.note, t.due_on FROM sales.activities t
                JOIN customers.customers c ON c.id = t.customer_id
                WHERE t.officer_id = :me AND NOT t.done ORDER BY t.due_on NULLS LAST LIMIT 12
                """).param("me", me).query().listOfRows());
        out.put("callList", quiet(me, 21));
        out.put("recent", jdbc.sql(OrderService.SELECT + " WHERE a.officer_id = :me AND o.status <> 'DRAFT' ORDER BY o.created_at DESC LIMIT 10")
                .param("me", me).query(OrderView.class).list());
        out.put("daily", jdbc.sql("""
                SELECT d::date AS day,
                       coalesce((SELECT sum(l.tonnes) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                                   JOIN sales.assignments a ON a.customer_id = i.customer_id
                                 WHERE a.officer_id = :me AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                                   AND i.invoice_date = d::date), 0) AS tonnes
                FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') d ORDER BY 1
                """).param("me", me).param("invoiced", INVOICED).param("from", month).param("to", today).query().listOfRows());
        return out;
    }

    /* ================================================================ the loading plan */

    public Map<String, Object> plan(LocalDate date) {
        LocalDate d = date == null ? clock.today() : date;
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        int perPoint = settings.integer(SettingKey.SALES_TRUCKS_PER_POINT);
        boolean mine = !access.canDecide() && access.isOfficer();
        List<SlipView> slips = jdbc.sql(LoadingService.SLIP_SELECT + """
                 LEFT JOIN sales.assignments a ON a.customer_id = o.customer_id
                 WHERE coalesce(l.collect_on, o.scheduled_date) = :d AND l.status <> 'CANCELLED' AND (NOT :mine OR a.officer_id = :me)
                 ORDER BY l.loading_point NULLS LAST, o.order_no, l.truck_seq""")
                .param("d", d).param("mine", mine).param("me", access.user().id()).query(SlipView.class).list();
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (int p = 1; p <= points; p++) {
            final int point = p;
            List<SlipView> here = slips.stream().filter(s -> s.loadingPoint() != null && s.loadingPoint() == point).toList();
            Map<String, Object> lane = new LinkedHashMap<>();
            lane.put("point", point);
            lane.put("capacity", perPoint);
            lane.put("slips", here);
            lanes.add(lane);
        }
        Map<String, Object> bulk = new LinkedHashMap<>();
        bulk.put("point", null);
        bulk.put("label", "Bulk (silo spouts)");
        bulk.put("slips", slips.stream().filter(s -> s.loadingPoint() == null).toList());
        lanes.add(bulk);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String s : List.of("ISSUED", "WEIGHED_IN", "LOADED", "HELD", "DISPATCHED")) {
            counts.put(s, slips.stream().filter(x -> s.equals(x.status())).count());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d);
        out.put("lanes", lanes);
        out.put("counts", counts);
        out.put("tonnes", slips.stream().map(SlipView::tonnes).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));
        out.put("capacity", points * perPoint);
        out.put("held", jdbc.sql(LoadingService.SLIP_SELECT + " WHERE l.status = 'HELD' ORDER BY l.weighed_in_at").query(SlipView.class).list());
        out.put("week", week(d));
        return out;
    }

    /* ================================================================ the team */

    public List<Map<String, Object>> team(LocalDate month) {
        LocalDate m = (month == null ? clock.today() : month).withDayOfMonth(1);
        return jdbc.sql("""
                WITH officers AS (
                    SELECT officer_id, max(officer_name) AS officer_name FROM sales.assignments GROUP BY officer_id
                    UNION SELECT officer_id, officer_name FROM sales.targets WHERE month = :m)
                SELECT f.officer_id, max(f.officer_name) AS officer_name,
                       (SELECT tonnes FROM sales.targets t WHERE t.officer_id = f.officer_id AND t.month = :m) AS target,
                       coalesce((SELECT sum(l.tonnes) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                           JOIN sales.assignments a ON a.customer_id = i.customer_id
                         WHERE a.officer_id = f.officer_id AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                           AND i.invoice_date >= :m AND i.invoice_date < :next), 0) AS tonnes,
                       coalesce((SELECT sum(i.total) FROM billing.invoices i JOIN sales.assignments a ON a.customer_id = i.customer_id
                         WHERE a.officer_id = f.officer_id AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                           AND i.invoice_date >= :m AND i.invoice_date < :next), 0) AS value,
                       (SELECT count(DISTINCT i.order_ref) FROM billing.invoices i JOIN sales.assignments a ON a.customer_id = i.customer_id
                         WHERE a.officer_id = f.officer_id AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                           AND i.invoice_date >= :m AND i.invoice_date < :next) AS orders,
                       (SELECT count(*) FROM sales.assignments a WHERE a.officer_id = f.officer_id) AS distributors,
                       (SELECT count(DISTINCT i.customer_id) FROM billing.invoices i JOIN sales.assignments a ON a.customer_id = i.customer_id
                         WHERE a.officer_id = f.officer_id AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                           AND i.invoice_date >= :m AND i.invoice_date < :next) AS active,
                       (SELECT count(*) FROM sales.activities v WHERE v.officer_id = f.officer_id AND v.created_at >= :m AND v.created_at < :next) AS activities
                FROM officers f GROUP BY f.officer_id ORDER BY tonnes DESC
                """).param("m", m).param("next", m.plusMonths(1)).param("invoiced", INVOICED).query().listOfRows();
    }
}
