package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Product;
import java.math.BigDecimal;
import java.math.RoundingMode;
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

/**
 * Golden Cement's own stock as the sales manager sees it: all the finished cement in the plant's store, what paid
 * orders have set aside, what is free to sell, what orders not yet paid want (shown, never taken off), how fast it
 * leaves and how fast the plant makes it, and every bag in and out. Read only: the warehouse keeps the record.
 */
@Service
@Transactional(readOnly = true)
public class CompanyStock {

    private static final int HISTORY_DAYS = 30;
    private static final int SPARK_DAYS = 14;
    private static final BigDecimal THOUSAND = new BigDecimal("1000");

    private final JdbcClient jdbc;
    private final StockPosition stock;
    private final PricingApi pricing;
    private final SettingsService settings;
    private final FinanceClock clock;

    CompanyStock(JdbcClient jdbc, StockPosition stock, PricingApi pricing, SettingsService settings, FinanceClock clock) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.pricing = pricing;
        this.settings = settings;
        this.clock = clock;
    }

    /** The stock page: totals, each product, and the orders the stock is set aside for or wanted by. */
    public Map<String, Object> overview() {
        LocalDate today = clock.today();
        OffsetDateTime since = today.minusDays(HISTORY_DAYS - 1L).atStartOfDay(clock.zone()).toOffsetDateTime();
        Map<String, StockPosition.Line> lines = stock.bySku(null);
        Map<String, Product> products = new HashMap<>();
        pricing.products().forEach(p -> products.put(p.sku(), p));
        Map<String, BigDecimal> kg = new HashMap<>();
        jdbc.sql("SELECT sku, kg_per_unit FROM inventory.items WHERE kind = 'FINISHED_GOOD' AND sku IS NOT NULL").query((rs, i) -> {
            kg.put(rs.getString(1), rs.getBigDecimal(2));
            return null;
        }).list();

        // What left on trucks and what the plant made, each day of the last 30.
        Map<String, Map<LocalDate, BigDecimal>> out = new HashMap<>();
        Map<String, Map<LocalDate, BigDecimal>> made = new HashMap<>();
        jdbc.sql("""
                SELECT i.sku, m.kind, (m.occurred_at AT TIME ZONE 'Africa/Accra')::date AS day, sum(m.quantity) AS qty
                FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id
                WHERE m.location = 'FINISHED_GOODS' AND i.kind = 'FINISHED_GOOD' AND m.kind IN ('DISPATCH', 'OUTPUT') AND m.occurred_at >= :since
                GROUP BY 1, 2, 3
                """).param("since", since).query((rs, i) -> {
                    var into = "DISPATCH".equals(rs.getString(2)) ? out : made;
                    into.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getObject(3, LocalDate.class), rs.getBigDecimal(4).abs());
                    return null;
                }).list();
        Map<String, OffsetDateTime> lastMove = new HashMap<>();
        jdbc.sql("""
                SELECT i.sku, max(m.occurred_at) FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id
                WHERE m.location = 'FINISHED_GOODS' AND i.kind = 'FINISHED_GOOD' GROUP BY 1
                """).query((rs, i) -> {
                    lastMove.put(rs.getString(1), rs.getObject(2, OffsetDateTime.class));
                    return null;
                }).list();
        Map<String, BigDecimal> prices = prices(today);
        List<Map<String, Object>> paid = orders(true);
        List<Map<String, Object>> unpaid = orders(false);
        Map<String, int[]> orderCounts = new HashMap<>();
        for (int k = 0; k < 2; k++) {
            for (Map<String, Object> o : k == 0 ? paid : unpaid) {
                for (Object l : (List<?>) o.get("lines")) {
                    orderCounts.computeIfAbsent((String) ((Map<?, ?>) l).get("sku"), x -> new int[2])[k]++;
                }
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        BigDecimal tonnes = BigDecimal.ZERO, free = BigDecimal.ZERO, aside = BigDecimal.ZERO, wanted = BigDecimal.ZERO, value = BigDecimal.ZERO,
                madeToday = BigDecimal.ZERO, leftToday = BigDecimal.ZERO, madeWeek = BigDecimal.ZERO;
        int low = 0;
        for (StockPosition.Line l : lines.values()) {
            Product p = products.get(l.sku());
            BigDecimal perKg = kg.getOrDefault(l.sku(), p == null ? null : p.kgPerUnit());
            boolean bulk = "TONNE".equals(l.uom());
            Map<LocalDate, BigDecimal> outDays = out.getOrDefault(l.sku(), Map.of());
            Map<LocalDate, BigDecimal> madeDays = made.getOrDefault(l.sku(), Map.of());
            BigDecimal gone = outDays.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal perDay = gone.divide(BigDecimal.valueOf(HISTORY_DAYS), 3, RoundingMode.HALF_UP);
            BigDecimal madePerDay = madeDays.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(HISTORY_DAYS), 3, RoundingMode.HALF_UP);
            List<BigDecimal> daily = new ArrayList<>(), dailyMade = new ArrayList<>();
            BigDecimal week = BigDecimal.ZERO;
            for (int i = SPARK_DAYS - 1; i >= 0; i--) {
                daily.add(outDays.getOrDefault(today.minusDays(i), BigDecimal.ZERO));
                dailyMade.add(madeDays.getOrDefault(today.minusDays(i), BigDecimal.ZERO));
                if (i < 7) {
                    week = week.add(madeDays.getOrDefault(today.minusDays(i), BigDecimal.ZERO));
                }
            }
            BigDecimal shownFree = l.free().max(BigDecimal.ZERO);
            Integer daysLeft = perDay.signum() > 0 ? shownFree.divide(perDay, 0, RoundingMode.FLOOR).intValue() : null;
            int[] counts = orderCounts.getOrDefault(l.sku(), new int[2]);
            BigDecimal price = prices.get(l.sku());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sku", l.sku());
            m.put("name", l.name());
            m.put("category", p != null ? p.category() : bulk ? "CEMENT_BULK" : "CEMENT_BAGGED");
            m.put("uom", l.uom());
            m.put("kgPerUnit", perKg);
            m.put("inStore", l.inStore());
            m.put("setAside", l.promised());
            m.put("free", shownFree);
            m.put("short", l.free().negate().max(BigDecimal.ZERO));
            m.put("awaitingApproval", l.awaitingApproval());
            m.put("awaitingPayment", l.awaitingPayment());
            m.put("unpaid", l.waiting());
            m.put("reorderLevel", l.reorderLevel());
            m.put("level", l.level());
            m.put("perDay", perDay);
            m.put("madePerDay", madePerDay);
            m.put("madeWeek", week);
            m.put("daysLeft", daysLeft);
            m.put("runsOutOn", daysLeft == null ? null : today.plusDays(daysLeft));
            m.put("daily", daily);
            m.put("dailyMade", dailyMade);
            m.put("price", price);
            m.put("perTruck", bulk ? settings.decimal(SettingKey.SALES_BULK_TANKER_TONNES) : new BigDecimal(settings.integer(SettingKey.SALES_BAGS_PER_TRUCK)));
            m.put("paidOrders", counts[0]);
            m.put("unpaidOrders", counts[1]);
            m.put("lastMoveAt", lastMove.get(l.sku()));
            items.add(m);
            tonnes = tonnes.add(tonnes(l.inStore(), l.uom(), perKg));
            free = free.add(tonnes(shownFree, l.uom(), perKg));
            aside = aside.add(tonnes(l.promised(), l.uom(), perKg));
            wanted = wanted.add(tonnes(l.waiting(), l.uom(), perKg));
            madeToday = madeToday.add(tonnes(madeDays.getOrDefault(today, BigDecimal.ZERO), l.uom(), perKg));
            leftToday = leftToday.add(tonnes(outDays.getOrDefault(today, BigDecimal.ZERO), l.uom(), perKg));
            madeWeek = madeWeek.add(tonnes(week, l.uom(), perKg));
            if (price != null) {
                value = value.add(price.multiply(l.inStore().max(BigDecimal.ZERO)));
            }
            if (!"OK".equals(l.level())) {
                low++;
            }
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("tonnes", tonnes);
        totals.put("free", free);
        totals.put("setAside", aside);
        totals.put("unpaid", wanted);
        totals.put("value", value.setScale(2, RoundingMode.HALF_UP));
        totals.put("low", low);
        totals.put("madeToday", madeToday);
        totals.put("leftToday", leftToday);
        totals.put("madeWeek", madeWeek);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("products", items);
        result.put("totals", totals);
        result.put("paid", paid);
        result.put("unpaid", unpaid);
        result.put("lastMove", lastMove.values().stream().max(OffsetDateTime::compareTo).orElse(null));
        return result;
    }

    /**
     * Orders against the stock. Paid ones (their cement is set aside), with what they still have to collect, the next to
     * load first; or orders not paid yet (they want cement but take none), newest first.
     */
    private List<Map<String, Object>> orders(boolean paid) {
        List<String> statuses = paid ? StockPosition.PAID
                : List.of("SUBMITTED", StockPosition.AWAITING_PAYMENT.get(0), StockPosition.AWAITING_PAYMENT.get(1));
        Map<UUID, Map<String, Object>> byId = new LinkedHashMap<>();
        jdbc.sql("""
                WITH ordered AS (
                  SELECT l.order_id, l.sku, sum(CASE WHEN i.uom = 'TONNE' THEN l.tonnes ELSE l.quantity END) AS qty,
                         sum(l.tonnes) AS tonnes, max(i.name) AS name, max(i.uom) AS uom
                  FROM sales.order_lines l JOIN inventory.items i ON i.sku = l.sku AND i.kind = 'FINISHED_GOOD'
                  JOIN sales.orders o ON o.id = l.order_id
                  WHERE l.kind = 'PRODUCT' AND o.status IN (:st)
                  GROUP BY l.order_id, l.sku
                ), taken AS (
                  SELECT s.order_id, s.sku,
                         sum(CASE WHEN s.uom = 'TONNE' THEN coalesce(s.net_kg / 1000, s.quantity) ELSE coalesce(s.bags_loaded, s.quantity) END) AS qty
                  FROM sales.loading_slips s WHERE s.status = 'DISPATCHED' GROUP BY s.order_id, s.sku
                )
                SELECT o.id, o.order_no, o.status, o.payment_method, o.scheduled_date, o.requested_date, o.submitted_at, o.fully_paid_at,
                       o.pickup_deadline, c.name AS customer_name, c.code AS customer_code,
                       (SELECT count(*) FROM sales.loading_slips s WHERE s.order_id = o.id AND s.status NOT IN ('DISPATCHED', 'CANCELLED')) AS trucks_left,
                       d.sku, d.name, d.uom, greatest(d.qty - coalesce(t.qty, 0), 0) AS left_qty,
                       CASE WHEN d.qty > 0 THEN d.tonnes * greatest(d.qty - coalesce(t.qty, 0), 0) / d.qty ELSE 0 END AS left_tonnes
                FROM ordered d JOIN sales.orders o ON o.id = d.order_id JOIN customers.customers c ON c.id = o.customer_id
                LEFT JOIN taken t ON t.order_id = d.order_id AND t.sku = d.sku
                WHERE d.qty - coalesce(t.qty, 0) > 0
                ORDER BY
                """ + (paid ? "coalesce(o.scheduled_date, o.requested_date), o.order_no" : "coalesce(o.submitted_at, o.created_at) DESC, o.order_no DESC")
                + ", d.sku").param("st", statuses).query().listOfRows().forEach(r -> {
                    Map<String, Object> o = byId.computeIfAbsent((UUID) r.get("id"), id -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        for (String k : List.of("id", "order_no", "status", "payment_method", "scheduled_date", "requested_date", "submitted_at",
                                "fully_paid_at", "pickup_deadline", "customer_name", "customer_code", "trucks_left")) {
                            m.put(k, r.get(k));
                        }
                        m.put("tonnes", BigDecimal.ZERO);
                        m.put("lines", new ArrayList<Map<String, Object>>());
                        return m;
                    });
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("sku", r.get("sku"));
                    line.put("name", r.get("name"));
                    line.put("uom", r.get("uom"));
                    line.put("quantity", r.get("left_qty"));
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> ls = (List<Map<String, Object>>) o.get("lines");
                    ls.add(line);
                    o.put("tonnes", ((BigDecimal) o.get("tonnes")).add(((BigDecimal) r.get("left_tonnes")).setScale(3, RoundingMode.HALF_UP)));
                });
        return new ArrayList<>(byId.values());
    }

    /**
     * Every bag in and out of the plant's store, newest first: made, loaded onto trucks, counted, adjusted. {@code kind}
     * is IN, OUT or one kind of movement.
     */
    public PageResult<Map<String, Object>> moves(String sku, String kind, int page, int size) {
        String where = """
                 WHERE m.location = 'FINISHED_GOODS' AND i.kind = 'FINISHED_GOOD' AND (CAST(:sku AS text) IS NULL OR i.sku = :sku)
                   AND (CAST(:kind AS text) IS NULL OR (CASE WHEN :kind = 'IN' THEN m.quantity > 0 WHEN :kind = 'OUT' THEN m.quantity < 0
                        ELSE m.kind = :kind END))""";
        Map<String, Object> p = new HashMap<>();
        p.put("sku", sku == null || sku.isBlank() ? null : sku);
        p.put("kind", kind == null || kind.isBlank() || "ALL".equals(kind) ? null : kind);
        long total = jdbc.sql("SELECT count(*) FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id " + where)
                .params(p).query(Long.class).single();
        int limit = PageResult.limit(size);
        int index = Math.max(0, page);
        p.put("limit", limit);
        p.put("offset", (long) index * limit);
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT m.id::text AS id, i.sku, m.kind, m.quantity, m.balance_after AS balance, m.note, m.source_ref AS ref, m.source_type,
                       m.occurred_at AS created_at, m.actor_name AS created_name, s.order_id, o.order_no, c.name AS customer_name
                FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id
                LEFT JOIN sales.loading_slips s ON m.source_type = 'LOADING_SLIP' AND s.id = m.source_id
                LEFT JOIN sales.orders o ON o.id = s.order_id
                LEFT JOIN customers.customers c ON c.id = o.customer_id""" + " " + where
                + " ORDER BY m.occurred_at DESC, m.id DESC LIMIT :limit OFFSET :offset").params(p).query().listOfRows();
        return new PageResult<>(items, index, limit, total);
    }

    /**
     * What a unit is worth before VAT: the distributors' price list, or the general list where it has no price. The
     * first tier (from zero), as listed today.
     */
    private Map<String, BigDecimal> prices(LocalDate today) {
        Map<String, BigDecimal> out = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (i.sku) i.sku, i.unit_price
                FROM pricing.price_list_items i JOIN pricing.price_lists l ON l.id = i.price_list_id
                JOIN inventory.items x ON x.sku = i.sku AND x.kind = 'FINISHED_GOOD' AND x.uom = i.uom
                WHERE l.status = 'ACTIVE' AND l.customer_id IS NULL AND (l.segment = 'DISTRIBUTOR' OR l.segment IS NULL)
                  AND i.min_qty = 0 AND i.valid_from <= :d AND (i.valid_to IS NULL OR i.valid_to >= :d)
                ORDER BY i.sku, CASE WHEN l.segment = 'DISTRIBUTOR' THEN 0 ELSE 1 END, l.priority DESC, i.valid_from DESC
                """).param("d", today).query((rs, i) -> {
                    out.put(rs.getString(1), rs.getBigDecimal(2));
                    return null;
                }).list();
        return out;
    }

    private static BigDecimal tonnes(BigDecimal qty, String uom, BigDecimal kgPerUnit) {
        if ("TONNE".equals(uom) || kgPerUnit == null) {
            return qty;
        }
        return qty.multiply(kgPerUnit).divide(THOUSAND, 3, RoundingMode.HALF_UP);
    }
}
