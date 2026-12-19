// Stock planning: cement forecasts from dispatches and open orders, materials through the bills of quantities, reorder points, suggested orders, settings and forecast accuracy.
package com.pms.finance.inventory.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Forecasting {

    static final List<Integer> HORIZONS = List.of(7, 14, 30);
    static final int DEFAULT_HORIZON = 14;
    static final int DEFAULT_LEAD_TIME = 14;
    static final int DEFAULT_COVER = 7;
    static final int SNAPSHOT_DAYS = 7;
    static final int ACCURACY_DAYS = 56;
    static final int CHART_WEEKS = 8;
    static final int RECENT_USE_DAYS = 28;
    static final int RECENT_USE_MIN_DAYS = 7;
    static final int MOST_SPREAD_DAYS = 60;
    private static final long SUMMARY_SECONDS = 60;
    private static final String DISPATCHED_TONNES = """
            CASE WHEN l.uom = 'BAG' THEN coalesce(l.bags_loaded, l.quantity) * coalesce(i.kg_per_unit, 50) / 1000
                 ELSE coalesce(l.net_kg / 1000, l.quantity) END""";

    record PlanningSettingsView(BigDecimal serviceLevelPct, int historyDays, int reviewDays, String updatedName, OffsetDateTime updatedAt) {
    }

    record PlanningSettingsInput(BigDecimal serviceLevelPct, Integer historyDays, Integer reviewDays) {
    }

    record PlanningItemView(UUID itemId, String code, String name, String kind, String uom, Integer leadTimeDays, BigDecimal orderMultiple,
                            Integer coverDays, boolean configured, String updatedName, OffsetDateTime updatedAt) {
    }

    record PlanningItemInput(Integer leadTimeDays, BigDecimal orderMultiple, Integer coverDays) {
    }

    record ReorderLevelInput(BigDecimal level) {
    }

    record PlanMaterialNeed(UUID itemId, String code, String name, String uom, BigDecimal quantity) {
    }

    record PlanWeek(LocalDate start, int days, BigDecimal actual, BigDecimal forecast) {
    }

    record ForecastAccuracy(int forecasts, BigDecimal error, BigDecimal bias) {
    }

    record ProductPlanView(UUID itemId, String code, String name, String uom, BigDecimal kgPerUnit, String method, BigDecimal alpha, BigDecimal beta,
                       List<BigDecimal> weekday, int historyDays, String confidence, BigDecimal weekError, BigDecimal forecastTonnes,
                       BigDecimal lowTonnes, BigDecimal highTonnes, BigDecimal dailyTonnes, BigDecimal committedTonnes, int committedOrders,
                       BigDecimal likelyTonnes, BigDecimal demandTonnes, BigDecimal onHand, BigDecimal onHandTonnes, BigDecimal plannedTonnes,
                       BigDecimal coverDays, LocalDate runsOutOn, int coverTargetDays, BigDecimal suggestedTonnes, String state, boolean hasBoq,
                       List<PlanMaterialNeed> materials, List<PlanWeek> weeks, ForecastAccuracy accuracy) {
    }

    record PlanArrival(String source, String ref, BigDecimal quantity, LocalDate from, LocalDate to, boolean onHold) {
    }

    record MaterialPlanView(UUID itemId, String code, String name, String kind, String uom, BigDecimal inWarehouse, BigDecimal inProduction,
                        BigDecimal onHand, List<PlanArrival> arrivals, BigDecimal expected, BigDecimal dailyNeed, String needSource,
                        BigDecimal horizonNeed, BigDecimal recentUse, int recentUseDays, int leadTimeDays, boolean leadTimeSet,
                        BigDecimal orderMultiple, BigDecimal safetyStock, BigDecimal suggestedReorderPoint, BigDecimal reorderLevel,
                        BigDecimal reorderPoint, BigDecimal position, BigDecimal coverDays, LocalDate runsOutOn, LocalDate orderBy,
                        BigDecimal suggestedOrder, String status, List<String> usedBy) {
    }

    record PlanTotals(BigDecimal forecastTonnes, BigDecimal lowTonnes, BigDecimal highTonnes, BigDecimal committedTonnes, int orderNow, int orderSoon,
                  int shortages) {
    }

    record PlanView(LocalDate today, int days, PlanningSettingsView settings, List<ProductPlanView> products, List<MaterialPlanView> materials, PlanTotals totals,
                    ForecastAccuracy accuracy, List<String> notes) {
    }

    private record Item(UUID id, String code, String name, String kind, String uom, String sku, BigDecimal kgPerUnit, BigDecimal reorderLevel,
                        BigDecimal inWarehouse, BigDecimal inProduction, BigDecimal inStore, Integer leadTimeDays, BigDecimal orderMultiple,
                        Integer coverDays, boolean configured) {

        double tonnesPerUnit() {
            return "BAG".equals(uom) ? (kgPerUnit == null ? 50 : kgPerUnit.doubleValue()) / 1000 : 1;
        }
    }

    private record Cached(Instant at, Map<String, Object> summary) {
    }

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final AuditService audit;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    Forecasting(JdbcClient jdbc, FinanceClock clock, OperationsAccess access, AuditService audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.access = access;
        this.audit = audit;
    }

    PlanView plan(Integer days) {
        int horizon = days == null ? DEFAULT_HORIZON : days;
        if (!HORIZONS.contains(horizon)) {
            throw new BusinessRuleException("BAD_HORIZON", "Choose 7, 14 or 30 days.");
        }
        LocalDate today = clock.today();
        PlanningSettingsView settings = settings();
        List<Item> items = items();
        List<Item> goods = items.stream().filter(i -> "FINISHED_GOOD".equals(i.kind())).toList();
        List<Item> stock = items.stream().filter(i -> !"FINISHED_GOOD".equals(i.kind())).toList();
        int window = Math.max(settings.historyDays(), ACCURACY_DAYS + SNAPSHOT_DAYS + 7);
        Map<UUID, Map<LocalDate, Double>> sold = dispatched(today.minusDays(window), today);
        Map<UUID, LocalDate> firstSale = firstDispatch();
        Map<UUID, List<StockPlanner.Ratio>> ratios = ratios();
        Map<UUID, List<StockPlanner.Dated>> committed = new HashMap<>();
        Map<UUID, Integer> committedOrders = new HashMap<>();
        Map<UUID, Double> likely = new HashMap<>();
        openOrders(today, committed, committedOrders, likely);
        Map<UUID, List<StockPlanner.Dated>> production = plannedProduction(today);
        Map<UUID, List<PlanArrival>> arrivals = arrivals(today);
        Map<UUID, double[]> recentUse = recentUse(today);
        List<StockPlanner.Product> products = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (Item g : goods) {
            LocalDate from = today.minusDays(settings.historyDays());
            LocalDate first = firstSale.get(g.id());
            if (first != null && first.isAfter(from)) {
                from = first;
            }
            double[] history = series(sold.getOrDefault(g.id(), Map.of()), from, today);
            if (first == null) {
                history = new double[0];
            }
            List<StockPlanner.Ratio> r = ratios.getOrDefault(g.id(), List.of());
            if (r.isEmpty()) {
                notes.add(g.name() + " has no active bill of quantities, so the materials it needs are not counted.");
            }
            if (first != null && history.length < ForecastMath.EVALUATION_DAYS) {
                notes.add(g.name() + " has only " + history.length + " days of dispatches: treat its forecast as rough.");
            }
            products.add(new StockPlanner.Product(g.id(), g.code(), g.name(), g.uom(), g.kgPerUnit() == null ? null : g.kgPerUnit().doubleValue(),
                    g.inStore().doubleValue() * g.tonnesPerUnit(), history, from, committed.getOrDefault(g.id(), List.of()),
                    committedOrders.getOrDefault(g.id(), 0), likely.getOrDefault(g.id(), 0.0), production.getOrDefault(g.id(), List.of()),
                    g.coverDays() == null ? DEFAULT_COVER : g.coverDays(), r));
        }
        List<StockPlanner.Material> materials = new ArrayList<>();
        for (Item m : stock) {
            double[] use = recentUse.get(m.id());
            Double perDay = use != null && use[1] >= RECENT_USE_MIN_DAYS ? use[0] / RECENT_USE_DAYS : null;
            List<StockPlanner.Dated> dated = new ArrayList<>();
            for (PlanArrival a : arrivals.getOrDefault(m.id(), List.of())) {
                dated.addAll(spread(a));
            }
            materials.add(new StockPlanner.Material(m.id(), m.code(), m.name(), m.kind(), m.uom(), m.inWarehouse().doubleValue(),
                    m.inProduction().doubleValue(), dated, m.leadTimeDays() == null ? DEFAULT_LEAD_TIME : m.leadTimeDays(),
                    m.orderMultiple() == null ? null : m.orderMultiple().doubleValue(),
                    m.reorderLevel() == null ? null : m.reorderLevel().doubleValue(), perDay));
        }
        StockPlanner.Plan plan = StockPlanner.plan(new StockPlanner.Settings(today, horizon, settings.serviceLevelPct().doubleValue(),
                settings.reviewDays()), products, materials);
        Map<UUID, Item> byId = new HashMap<>();
        items.forEach(i -> byId.put(i.id(), i));
        Map<UUID, double[]> accuracy = accuracy(today, sold);
        List<ProductPlanView> productViews = plan.products().stream()
                .map(p -> productView(p, byId, sold.getOrDefault(p.product().id(), Map.of()), today, accuracy.get(p.product().id())))
                .toList();
        List<MaterialPlanView> materialViews = plan.materials().stream()
                .map(m -> materialView(m, byId.get(m.material().id()), arrivals.getOrDefault(m.material().id(), List.of()),
                        recentUse.get(m.material().id())))
                .toList();
        double forecast = plan.products().stream().mapToDouble(p -> p.forecast().total()).sum();
        double variance = plan.products().stream().mapToDouble(p -> p.forecast().sigma() * p.forecast().sigma() * horizon).sum();
        double spread = ForecastMath.RANGE_Z * Math.sqrt(variance);
        PlanTotals totals = new PlanTotals(q(forecast), q(Math.max(0, forecast - spread)), q(forecast + spread),
                q(plan.products().stream().mapToDouble(StockPlanner.ProductPlan::committedTonnes).sum()),
                (int) plan.materials().stream().filter(m -> "ORDER_NOW".equals(m.status()) || "SHORT".equals(m.status())).count(),
                (int) plan.materials().stream().filter(m -> "ORDER_SOON".equals(m.status())).count(),
                (int) plan.materials().stream().filter(m -> "SHORT".equals(m.status())).count());
        double[] overall = new double[4];
        accuracy.values().forEach(a -> {
            for (int i = 0; i < overall.length; i++) {
                overall[i] += a[i];
            }
        });
        return new PlanView(today, horizon, settings, productViews, materialViews, totals, accuracyView(overall), notes);
    }

    Map<String, Object> summary() {
        Cached c = cache.get();
        Instant now = clock.instant();
        if (c != null && c.at().plusSeconds(SUMMARY_SECONDS).isAfter(now)) {
            return c.summary();
        }
        PlanView p = plan(DEFAULT_HORIZON);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderNow", p.totals().orderNow());
        out.put("orderSoon", p.totals().orderSoon());
        out.put("shortages", p.totals().shortages());
        out.put("runsOut", p.products().stream().filter(x -> "RUNS_OUT".equals(x.state())).count());
        cache.set(new Cached(now, out));
        return out;
    }

    PlanningSettingsView settings() {
        return jdbc.sql("""
                SELECT service_level_pct, history_days, review_days, updated_name, updated_at FROM inventory.planning_settings WHERE id = 1
                """).query(PlanningSettingsView.class).single();
    }

    List<PlanningItemView> itemSettings() {
        return jdbc.sql("""
                SELECT i.id AS item_id, i.code, i.name, i.kind, i.uom, p.lead_time_days, p.order_multiple, p.cover_days,
                       p.item_id IS NOT NULL AS configured, p.updated_name, p.updated_at
                FROM inventory.items i LEFT JOIN inventory.planning_items p ON p.item_id = i.id
                WHERE i.active AND i.kind IN ('RAW_MATERIAL','PACKAGING','FINISHED_GOOD')
                ORDER BY CASE i.kind WHEN 'FINISHED_GOOD' THEN 0 WHEN 'RAW_MATERIAL' THEN 1 ELSE 2 END, i.name
                """).query(PlanningItemView.class).list();
    }

    @Transactional
    PlanningSettingsView saveSettings(PlanningSettingsInput in) {
        access.require(Permission.OPERATIONS_APPROVE, "change the planning settings");
        CurrentUser me = access.user();
        PlanningSettingsInput d = in == null ? new PlanningSettingsInput(null, null, null) : in;
        BigDecimal level = Values.decimal(d.serviceLevelPct(), new BigDecimal("50"), new BigDecimal("99.9"), 1,
                "Choose a service level from 50 to 99.9 %, with up to one decimal.");
        int history = Values.whole(d.historyDays(), 28, 365, "Use 28 to 365 days of history.");
        int review = Values.whole(d.reviewDays(), 1, 30, "Review stock every 1 to 30 days.");
        PlanningSettingsView before = settings();
        jdbc.sql("""
                UPDATE inventory.planning_settings SET service_level_pct = :level, history_days = :history, review_days = :review,
                    updated_by = :by, updated_name = :name, updated_at = :now WHERE id = 1
                """).param("level", level).param("history", history).param("review", review).param("by", me.id()).param("name", me.label())
                .param("now", clock.now()).update();
        PlanningSettingsView after = settings();
        audit.record("inventory.planning_settings_changed", "planning_settings", 1, before, after);
        cache.set(null);
        return after;
    }

    @Transactional
    PlanningItemView saveItem(UUID id, PlanningItemInput in) {
        access.require(Permission.OPERATIONS_APPROVE, "change planning values");
        CurrentUser me = access.user();
        PlanningItemView before = itemSettings().stream().filter(i -> i.itemId().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException("Item"));
        PlanningItemInput d = in == null ? new PlanningItemInput(null, null, null) : in;
        Integer lead = null;
        BigDecimal multiple = null;
        Integer cover = null;
        if ("FINISHED_GOOD".equals(before.kind())) {
            cover = Values.whole(d.coverDays(), 0, 60, "Keep 0 to 60 days of cement in store.");
        } else {
            lead = Values.whole(d.leadTimeDays(), 1, 365, "The lead time is 1 to 365 days.");
            multiple = d.orderMultiple() == null ? null : Values.decimal(d.orderMultiple(), new BigDecimal("0.001"), new BigDecimal("10000000"), 3,
                    "Order in multiples of more than 0, with up to three decimals.");
        }
        jdbc.sql("""
                INSERT INTO inventory.planning_items (item_id, lead_time_days, order_multiple, cover_days, updated_by, updated_name, updated_at)
                VALUES (:id, :lead, :multiple, :cover, :by, :name, :now)
                ON CONFLICT (item_id) DO UPDATE SET lead_time_days = EXCLUDED.lead_time_days, order_multiple = EXCLUDED.order_multiple,
                    cover_days = EXCLUDED.cover_days, updated_by = EXCLUDED.updated_by, updated_name = EXCLUDED.updated_name,
                    updated_at = EXCLUDED.updated_at
                """).param("id", id).param("lead", lead).param("multiple", multiple).param("cover", cover).param("by", me.id())
                .param("name", me.label()).param("now", clock.now()).update();
        PlanningItemView after = itemSettings().stream().filter(i -> i.itemId().equals(id)).findFirst().orElseThrow();
        audit.record("inventory.planning_item_changed", "inventory_item", id, before, after);
        cache.set(null);
        return after;
    }

    @Transactional
    Map<String, Object> setReorderLevel(UUID id, ReorderLevelInput in) {
        access.require(Permission.OPERATIONS_APPROVE, "set reorder levels");
        Map<String, Object> item = jdbc.sql("SELECT code, name, kind, reorder_level FROM inventory.items WHERE id = :id AND active")
                .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> new NotFoundException("Item"));
        if ("FINISHED_GOOD".equals(item.get("kind")) || "SPARE".equals(item.get("kind"))) {
            throw new BusinessRuleException("NOT_A_MATERIAL", "Reorder levels are for raw materials and packaging.");
        }
        BigDecimal level = Values.decimal(in == null ? null : in.level(), BigDecimal.ZERO, new BigDecimal("100000000"), 3,
                "Enter a reorder level of 0 or more, with up to three decimals.");
        jdbc.sql("UPDATE inventory.items SET reorder_level = :level, updated_at = :now WHERE id = :id")
                .param("level", level).param("now", clock.now()).param("id", id).update();
        audit.record("inventory.reorder_level_set", "inventory_item", id, Collections.singletonMap("reorderLevel", item.get("reorder_level")),
                Map.of("reorderLevel", level, "from", "stock planning"));
        cache.set(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("itemId", id);
        out.put("code", item.get("code"));
        out.put("reorderLevel", level);
        return out;
    }

    int snapshot() {
        LocalDate today = clock.today();
        int made = 0;
        for (ProductPlanView p : plan(SNAPSHOT_DAYS).products()) {
            if ("NONE".equals(p.method())) {
                continue;
            }
            made += jdbc.sql("""
                    INSERT INTO inventory.forecast_snapshots (made_on, item_id, days, tonnes, method)
                    VALUES (:on, :item, :days, :tonnes, :method) ON CONFLICT (made_on, item_id, days) DO NOTHING
                    """).param("on", today).param("item", p.itemId()).param("days", SNAPSHOT_DAYS).param("tonnes", p.forecastTonnes())
                    .param("method", p.method()).update();
        }
        return made;
    }

    private List<Item> items() {
        return jdbc.sql("""
                SELECT i.id, i.code, i.name, i.kind, i.uom, i.sku, i.kg_per_unit, i.reorder_level,
                       coalesce(sum(b.quantity) FILTER (WHERE b.location = 'RAW_MATERIALS'), 0) AS in_warehouse,
                       coalesce(sum(b.quantity) FILTER (WHERE b.location = 'PRODUCTION'), 0) AS in_production,
                       coalesce(sum(b.quantity) FILTER (WHERE b.location = 'FINISHED_GOODS'), 0) AS in_store,
                       p.lead_time_days, p.order_multiple, p.cover_days, p.item_id IS NOT NULL AS configured
                FROM inventory.items i
                LEFT JOIN inventory.balances b ON b.item_id = i.id
                LEFT JOIN inventory.planning_items p ON p.item_id = i.id
                WHERE i.active AND i.kind IN ('RAW_MATERIAL','PACKAGING','FINISHED_GOOD')
                GROUP BY i.id, p.item_id
                ORDER BY CASE i.kind WHEN 'FINISHED_GOOD' THEN 0 WHEN 'RAW_MATERIAL' THEN 1 ELSE 2 END, i.name
                """).query(Item.class).list();
    }

    private Map<UUID, Map<LocalDate, Double>> dispatched(LocalDate from, LocalDate to) {
        Map<UUID, Map<LocalDate, Double>> out = new HashMap<>();
        jdbc.sql("""
                SELECT i.id AS item_id, CAST(l.dispatched_at AT TIME ZONE :zone AS date) AS day, sum(%s) AS tonnes
                FROM sales.loading_slips l JOIN inventory.items i ON i.sku = l.sku AND i.kind = 'FINISHED_GOOD'
                WHERE l.status = 'DISPATCHED' AND l.dispatched_at >= :from AND l.dispatched_at < :to
                GROUP BY 1, 2
                """.formatted(DISPATCHED_TONNES))
                .param("zone", clock.zone().getId()).param("from", start(from)).param("to", start(to))
                .query(rs -> {
                    out.computeIfAbsent(rs.getObject("item_id", UUID.class), k -> new HashMap<>())
                            .put(rs.getObject("day", LocalDate.class), rs.getBigDecimal("tonnes").doubleValue());
                });
        return out;
    }

    private Map<UUID, LocalDate> firstDispatch() {
        Map<UUID, LocalDate> out = new HashMap<>();
        jdbc.sql("""
                SELECT i.id AS item_id, CAST(min(l.dispatched_at) AT TIME ZONE :zone AS date) AS day
                FROM sales.loading_slips l JOIN inventory.items i ON i.sku = l.sku AND i.kind = 'FINISHED_GOOD'
                WHERE l.status = 'DISPATCHED' AND l.dispatched_at IS NOT NULL GROUP BY 1
                """).param("zone", clock.zone().getId())
                .query(rs -> {
                    out.put(rs.getObject("item_id", UUID.class), rs.getObject("day", LocalDate.class));
                });
        return out;
    }

    private Map<UUID, List<StockPlanner.Ratio>> ratios() {
        Map<UUID, List<StockPlanner.Ratio>> out = new HashMap<>();
        jdbc.sql("""
                SELECT i.id AS product_id, l.item_id AS material_id, l.qty_per_tonne * (1 + l.allowance_pct / 100) AS per_tonne
                FROM (SELECT DISTINCT ON (product_sku) id, product_sku FROM production.boqs
                      WHERE status = 'ACTIVE' AND retired_at IS NULL ORDER BY product_sku, version DESC) b
                JOIN production.boq_lines l ON l.boq_id = b.id
                JOIN inventory.items i ON i.sku = b.product_sku AND i.kind = 'FINISHED_GOOD'
                """).query(rs -> {
                    out.computeIfAbsent(rs.getObject("product_id", UUID.class), k -> new ArrayList<>())
                            .add(new StockPlanner.Ratio(rs.getObject("material_id", UUID.class), rs.getBigDecimal("per_tonne").doubleValue()));
                });
        return out;
    }

    private void openOrders(LocalDate today, Map<UUID, List<StockPlanner.Dated>> committed, Map<UUID, Integer> orders, Map<UUID, Double> likely) {
        Map<String, Double> sent = new HashMap<>();
        jdbc.sql("""
                SELECT l.order_id, i.id AS item_id, sum(%s) AS tonnes
                FROM sales.loading_slips l JOIN inventory.items i ON i.sku = l.sku AND i.kind = 'FINISHED_GOOD'
                JOIN sales.orders o ON o.id = l.order_id
                WHERE l.status = 'DISPATCHED' AND o.status IN ('APPROVED','CREDIT_HOLD','CONFIRMED','LOADING')
                GROUP BY 1, 2
                """.formatted(DISPATCHED_TONNES))
                .query(rs -> {
                    sent.put(rs.getObject("order_id", UUID.class) + ":" + rs.getObject("item_id", UUID.class), rs.getBigDecimal("tonnes").doubleValue());
                });
        jdbc.sql("""
                SELECT o.id AS order_id, o.status, coalesce(o.scheduled_date, o.requested_date) AS due, i.id AS item_id,
                       sum(CASE WHEN ol.uom = 'BAG' THEN ol.quantity * coalesce(i.kg_per_unit, 50) / 1000 ELSE ol.quantity END) AS tonnes
                FROM sales.orders o
                JOIN sales.order_lines ol ON ol.order_id = o.id AND ol.kind = 'PRODUCT'
                JOIN inventory.items i ON i.sku = ol.sku AND i.kind = 'FINISHED_GOOD'
                WHERE o.status IN ('APPROVED','CREDIT_HOLD','CONFIRMED','LOADING')
                GROUP BY o.id, o.status, due, i.id
                """).query(rs -> {
                    UUID item = rs.getObject("item_id", UUID.class);
                    double left = Math.max(0, rs.getBigDecimal("tonnes").doubleValue()
                            - sent.getOrDefault(rs.getObject("order_id", UUID.class) + ":" + item, 0.0));
                    if (left <= 0) {
                        return;
                    }
                    String status = rs.getString("status");
                    if ("CONFIRMED".equals(status) || "LOADING".equals(status)) {
                        LocalDate due = rs.getObject("due", LocalDate.class);
                        committed.computeIfAbsent(item, k -> new ArrayList<>())
                                .add(new StockPlanner.Dated(due == null || due.isBefore(today) ? today : due, left));
                        orders.merge(item, 1, Integer::sum);
                    } else {
                        likely.merge(item, left, Double::sum);
                    }
                });
    }

    private Map<UUID, List<StockPlanner.Dated>> plannedProduction(LocalDate today) {
        Map<UUID, List<StockPlanner.Dated>> out = new HashMap<>();
        jdbc.sql("""
                SELECT i.id AS item_id, p.planned_for, greatest(p.planned_tonnes - coalesce(p.output_tonnes, 0), 0) AS remaining
                FROM production.orders p JOIN inventory.items i ON i.sku = p.product_sku AND i.kind = 'FINISHED_GOOD'
                WHERE p.status IN ('PLANNED','IN_PROGRESS')
                """).query(rs -> {
                    LocalDate due = rs.getObject("planned_for", LocalDate.class);
                    double left = rs.getBigDecimal("remaining").doubleValue();
                    if (left > 0) {
                        out.computeIfAbsent(rs.getObject("item_id", UUID.class), k -> new ArrayList<>())
                                .add(new StockPlanner.Dated(due == null || due.isBefore(today) ? today : due, left));
                    }
                });
        return out;
    }

    private Map<UUID, List<PlanArrival>> arrivals(LocalDate today) {
        Map<UUID, List<PlanArrival>> out = new HashMap<>();
        jdbc.sql("""
                SELECT d.item_id, d.discharge_no, d.status, coalesce(d.expected_tonnes, 0) AS expected_tonnes, d.starts_on, d.due_by,
                       coalesce((SELECT sum(coalesce(t.received_kg, t.net_kg)) / 1000 FROM supply.loads x
                                 JOIN weighbridge.tickets t ON t.id = x.ticket_id
                                 WHERE x.discharge_id = d.id AND t.voided_at IS NULL AND t.net_kg IS NOT NULL), 0) AS received
                FROM supply.discharges d WHERE d.status IN ('OPEN','ON_HOLD')
                """).query(rs -> {
                    double left = rs.getBigDecimal("expected_tonnes").doubleValue() - rs.getBigDecimal("received").doubleValue();
                    if (left > 0) {
                        LocalDate starts = rs.getObject("starts_on", LocalDate.class);
                        LocalDate from = starts == null || starts.isBefore(today) ? today : starts;
                        LocalDate due = rs.getObject("due_by", LocalDate.class);
                        LocalDate to = due == null || due.isBefore(from) ? from : due;
                        if (ChronoUnit.DAYS.between(from, to) >= MOST_SPREAD_DAYS) {
                            to = from.plusDays(MOST_SPREAD_DAYS - 1L);
                        }
                        out.computeIfAbsent(rs.getObject("item_id", UUID.class), k -> new ArrayList<>()).add(new PlanArrival("DISCHARGE",
                                rs.getString("discharge_no"), q(left), from, to, "ON_HOLD".equals(rs.getString("status"))));
                    }
                });
        jdbc.sql("""
                SELECT i.id AS item_id, a.appt_no,
                       a.expected_tonnes * greatest(coalesce(a.trips_planned, 1) - coalesce(a.trips_done, 0), 0) AS tonnes,
                       CAST(coalesce(a.return_by, a.depart_at) AT TIME ZONE :zone AS date) AS due
                FROM fleet.appointments a JOIN inventory.items i ON i.code = a.item_code
                WHERE a.purpose = 'RAW_MATERIAL_PICKUP' AND a.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS')
                  AND a.discharge_id IS NULL AND a.expected_tonnes IS NOT NULL
                """).param("zone", clock.zone().getId()).query(rs -> {
                    double tonnes = rs.getBigDecimal("tonnes").doubleValue();
                    if (tonnes > 0) {
                        LocalDate due = rs.getObject("due", LocalDate.class);
                        LocalDate on = due == null || due.isBefore(today) ? today : due;
                        out.computeIfAbsent(rs.getObject("item_id", UUID.class), k -> new ArrayList<>())
                                .add(new PlanArrival("PICKUP", rs.getString("appt_no"), q(tonnes), on, on, false));
                    }
                });
        return out;
    }

    private Map<UUID, double[]> recentUse(LocalDate today) {
        Map<UUID, double[]> out = new HashMap<>();
        jdbc.sql("""
                SELECT m.item_id, -sum(m.quantity) AS used, count(DISTINCT CAST(m.occurred_at AT TIME ZONE :zone AS date)) AS days
                FROM inventory.movements m
                WHERE m.kind = 'CONSUMPTION' AND m.occurred_at >= :from AND m.occurred_at < :to
                GROUP BY 1
                """).param("zone", clock.zone().getId()).param("from", start(today.minusDays(RECENT_USE_DAYS))).param("to", start(today))
                .query(rs -> {
                    out.put(rs.getObject("item_id", UUID.class), new double[] {rs.getBigDecimal("used").doubleValue(), rs.getLong("days")});
                });
        return out;
    }

    private Map<UUID, double[]> accuracy(LocalDate today, Map<UUID, Map<LocalDate, Double>> sold) {
        Map<UUID, double[]> out = new HashMap<>();
        LocalDate last = today.minusDays(SNAPSHOT_DAYS);
        jdbc.sql("""
                SELECT item_id, made_on, tonnes FROM inventory.forecast_snapshots
                WHERE days = :days AND made_on BETWEEN :from AND :last
                """).param("days", SNAPSHOT_DAYS).param("from", last.minusDays(ACCURACY_DAYS - 1L)).param("last", last)
                .query(rs -> {
                    UUID item = rs.getObject("item_id", UUID.class);
                    LocalDate made = rs.getObject("made_on", LocalDate.class);
                    double forecast = rs.getBigDecimal("tonnes").doubleValue();
                    Map<LocalDate, Double> days = sold.getOrDefault(item, Map.of());
                    double actual = 0;
                    for (int d = 0; d < SNAPSHOT_DAYS; d++) {
                        actual += days.getOrDefault(made.plusDays(d), 0.0);
                    }
                    double[] a = out.computeIfAbsent(item, k -> new double[4]);
                    a[0] += Math.abs(forecast - actual);
                    a[1] += forecast - actual;
                    a[2] += actual;
                    a[3] += 1;
                });
        return out;
    }

    private ProductPlanView productView(StockPlanner.ProductPlan p, Map<UUID, Item> items, Map<LocalDate, Double> sold, LocalDate today, double[] acc) {
        StockPlanner.Product g = p.product();
        ForecastMath.Result f = p.forecast();
        Item item = items.get(g.id());
        List<PlanMaterialNeed> needs = new ArrayList<>();
        for (StockPlanner.Ratio r : g.ratios()) {
            Item m = items.get(r.materialId());
            if (m != null) {
                needs.add(new PlanMaterialNeed(m.id(), m.code(), m.name(), m.uom(), q(p.suggestedTonnes() * r.perTonne())));
            }
        }
        List<PlanWeek> weeks = new ArrayList<>();
        for (int k = CHART_WEEKS; k >= 1; k--) {
            LocalDate start = today.minusDays(7L * k);
            double sum = 0;
            for (int d = 0; d < 7; d++) {
                sum += sold.getOrDefault(start.plusDays(d), 0.0);
            }
            boolean before = g.history().length == 0 || start.plusDays(6).isBefore(g.historyFirst());
            weeks.add(new PlanWeek(start, 7, before ? null : q(sum), null));
        }
        for (int start = 0; start < f.daily().length; start += 7) {
            int days = Math.min(7, f.daily().length - start);
            double sum = 0;
            for (int d = start; d < start + days; d++) {
                sum += f.daily()[d];
            }
            weeks.add(new PlanWeek(today.plusDays(start), days, null, q(sum)));
        }
        List<BigDecimal> weekday = Arrays.stream(f.weekday()).mapToObj(w -> BigDecimal.valueOf(w).setScale(2, RoundingMode.HALF_UP)).toList();
        return new ProductPlanView(g.id(), g.code(), g.name(), g.uom(), item.kgPerUnit(), f.method().name(), scaled(f.alpha(), 2), scaled(f.beta(), 2),
                weekday, f.historyDays(), confidence(f), scaled(f.weekError(), 3), q(f.total()), q(f.low()), q(f.high()), q(f.rate()),
                q(p.committedTonnes()), g.committedOrders(), q(g.likelyTonnes()), q(p.demandTonnes()), item.inStore(), q(g.onHandTonnes()),
                q(p.plannedTonnes()), scaled(p.coverDays(), 1), p.runsOutOn(), g.coverDays(), q(p.suggestedTonnes()), p.state(),
                !g.ratios().isEmpty(), needs, weeks, acc == null ? null : accuracyView(acc));
    }

    private MaterialPlanView materialView(StockPlanner.MaterialPlan p, Item item, List<PlanArrival> arrivals, double[] use) {
        StockPlanner.Material m = p.material();
        return new MaterialPlanView(m.id(), m.code(), m.name(), m.kind(), m.uom(), item.inWarehouse(), item.inProduction(),
                q(m.inWarehouse() + m.inProduction()), arrivals, q(p.expected()), q(p.dailyNeed()), p.needSource(), q(p.horizonNeed()),
                m.recentUse() == null ? null : q(m.recentUse()), use == null ? 0 : (int) use[1], m.leadTimeDays(), item.leadTimeDays() != null,
                item.orderMultiple(), q(p.safetyStock()), q(p.suggestedReorderPoint()), item.reorderLevel(), q(p.reorderPoint()), q(p.position()),
                scaled(p.coverDays(), 1), p.runsOutOn(), p.orderBy(), q(p.suggestedOrder()), p.status(), p.usedBy());
    }

    static String confidence(ForecastMath.Result f) {
        if (f.method() == ForecastMath.Method.NONE) {
            return "NONE";
        }
        if (f.historyDays() < ForecastMath.EVALUATION_DAYS || f.weekError() == null || f.weekError() > 0.5) {
            return "ROUGH";
        }
        if (f.historyDays() < 2 * ForecastMath.EVALUATION_DAYS || f.weekError() > 0.25) {
            return "FAIR";
        }
        return "GOOD";
    }

    private static ForecastAccuracy accuracyView(double[] a) {
        int forecasts = (int) a[3];
        if (forecasts == 0 || a[2] <= 0) {
            return forecasts == 0 ? null : new ForecastAccuracy(forecasts, null, null);
        }
        return new ForecastAccuracy(forecasts, scaled(a[0] / a[2], 3), scaled(a[1] / a[2], 3));
    }

    private static List<StockPlanner.Dated> spread(PlanArrival a) {
        long days = ChronoUnit.DAYS.between(a.from(), a.to()) + 1;
        List<StockPlanner.Dated> out = new ArrayList<>();
        double each = a.quantity().doubleValue() / days;
        for (long d = 0; d < days; d++) {
            out.add(new StockPlanner.Dated(a.from().plusDays(d), each));
        }
        return out;
    }

    private static double[] series(Map<LocalDate, Double> sold, LocalDate from, LocalDate to) {
        int n = (int) Math.max(0, ChronoUnit.DAYS.between(from, to));
        double[] out = new double[n];
        for (int t = 0; t < n; t++) {
            out[t] = sold.getOrDefault(from.plusDays(t), 0.0);
        }
        return out;
    }

    private OffsetDateTime start(LocalDate day) {
        return day.atStartOfDay(clock.zone()).toOffsetDateTime();
    }

    static BigDecimal q(double v) {
        return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaled(Double v, int scale) {
        return v == null ? null : BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }
}
