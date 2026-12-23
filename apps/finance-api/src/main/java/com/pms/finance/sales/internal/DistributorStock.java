package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Product;
import com.pms.finance.sales.internal.Sales.OrderView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A distributor's own stock: the cement they bought from Golden Cement and hold in their store, which their retailers
 * order from. Golden Cement never sees a retailer's order.
 * <ul>
 *   <li>cement comes in when the distributor confirms receipt of a Golden Cement order (what the weighbridge loaded),
 *       less any short or broken bags they claim;</li>
 *   <li>it goes out when the distributor hands a retailer's order over, or records damage or a sale outside the app;</li>
 *   <li>a count sets the store to what is really there.</li>
 * </ul>
 * Every movement is a line in the stock record with the balance after it; lines are never changed or removed.
 * A retailer's order sets its bags aside only once it is paid: approved and its invoice paid in full, or approved on the
 * retailer's credit terms. Orders waiting for approval or for payment take nothing; the first to pay gets the bags. Free
 * stock is what is in the store, less what paid orders have set aside, less what the distributor keeps back.
 */
@Service
@Transactional
public class DistributorStock {

    static final Set<String> OPEN = Set.of("WAITING", "APPROVED");
    private static final Set<String> REASONS = Set.of("DAMAGED", "SOLD_OUTSIDE", "ADJUSTED");
    private static final int HISTORY_DAYS = 30;
    private static final int COVER_DAYS = 14;

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final PricingApi pricing;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceClock clock;
    private final TruckLoads truckLoads;

    DistributorStock(JdbcClient jdbc, SalesAccess access, PricingApi pricing, SettingsService settings, AuditService audit, FinanceClock clock,
                     TruckLoads truckLoads) {
        this.jdbc = jdbc;
        this.truckLoads = truckLoads;
        this.access = access;
        this.pricing = pricing;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    /** What the distributor set for one product. */
    record Setting(BigDecimal price, BigDecimal keepBack, BigDecimal alertBelow, OffsetDateTime countedAt) {
        static final Setting NONE = new Setting(null, BigDecimal.ZERO, null, null);
    }

    /**
     * A retailer order whose money is in: approved, and its invoice paid in full (confirmed payments and approved credit
     * notes) or on the retailer's credit terms. Only these set bags aside. {@code r} is the retailer order.
     */
    static final String PAID = """
            r.status = 'APPROVED' AND EXISTS (SELECT 1 FROM sales.retailer_invoices i WHERE i.order_id = r.id AND i.status <> 'VOID'
              AND (i.terms = 'CREDIT' OR i.total <=
                coalesce((SELECT sum(x.amount) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id = x.payment_id
                          WHERE x.invoice_id = i.id AND p.status = 'CONFIRMED'), 0)
                + coalesce((SELECT sum(q.amount) FROM sales.retailer_billing_requests q
                          WHERE q.invoice_id = i.id AND q.kind = 'CREDIT_NOTE' AND q.status = 'APPROVED'), 0)))
            """;

    /**
     * One product's position: in the store; what retailers' orders want that isn't paid yet (waiting for approval, or
     * approved and waiting for payment), shown but not taken off; what paid orders have set aside; kept back; free.
     */
    record Position(BigDecimal inStock, BigDecimal waiting, BigDecimal approved, BigDecimal paid, BigDecimal keepBack) {
        /** Bags paid orders are owed. */
        BigDecimal setAside() {
            return paid;
        }

        /** Bags retailers have ordered but not paid for: they take nothing yet. */
        BigDecimal unpaid() {
            return waiting.add(approved);
        }

        /** What retailers can still order. */
        BigDecimal free() {
            return inStock.subtract(setAside()).subtract(keepBack).max(BigDecimal.ZERO);
        }

        /** What isn't set aside for a paid order (keep-back included). */
        BigDecimal unpromised() {
            return inStock.subtract(setAside()).max(BigDecimal.ZERO);
        }
    }

    /* ================================================================ reading */

    /** The products a distributor can stock: Golden Cement's cement, bagged and bulk. */
    Map<String, Product> products() {
        Map<String, Product> out = new LinkedHashMap<>();
        pricing.products().stream().filter(p -> p.active() && OrderService.orderable(p)).forEach(p -> out.put(p.sku(), p));
        return out;
    }

    Product product(String sku) {
        Product p = sku == null ? null : products().get(sku);
        if (p == null) {
            throw new BusinessRuleException("UNKNOWN_PRODUCT", "Choose a Golden Cement product.");
        }
        return p;
    }

    static BigDecimal tonnes(Product p, BigDecimal quantity) {
        if ("TONNE".equals(p.baseUom()) || p.kgPerUnit() == null) {
            return quantity.setScale(3, RoundingMode.HALF_UP);
        }
        return quantity.multiply(p.kgPerUnit()).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
    }

    Map<String, Setting> settingsOf(UUID c) {
        Map<String, Setting> out = new HashMap<>();
        jdbc.sql("SELECT sku, price, keep_back, alert_below, counted_at FROM sales.distributor_stock WHERE customer_id = :c")
                .param("c", c).query((rs, i) -> {
                    out.put(rs.getString(1), new Setting(rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                            rs.getObject(5, OffsetDateTime.class)));
                    return null;
                }).list();
        return out;
    }

    Map<String, BigDecimal> inStock(UUID c) {
        return sums("SELECT sku, sum(quantity) FROM sales.stock_moves WHERE customer_id = :c GROUP BY sku", c, null);
    }

    BigDecimal inStock(UUID c, String sku) {
        return jdbc.sql("SELECT coalesce(sum(quantity), 0) FROM sales.stock_moves WHERE customer_id = :c AND sku = :s")
                .param("c", c).param("s", sku).query(BigDecimal.class).single();
    }

    /** Bags set aside by paid retailer orders, per product (leaving one order out). */
    Map<String, BigDecimal> paid(UUID c, UUID except) {
        return sums("""
                SELECT l.sku, sum(l.quantity) FROM sales.retailer_order_lines l JOIN sales.retailer_orders r ON r.id = l.order_id
                WHERE r.customer_id = :c AND r.id <> :except AND """ + " " + PAID + " GROUP BY l.sku", c,
                Map.of("except", except == null ? UUID.randomUUID() : except));
    }

    /** Bags retailers' orders want but haven't paid for, per product: waiting for approval, or approved and not paid. */
    private Map<String, BigDecimal> unpaid(UUID c, boolean approved) {
        return sums("""
                SELECT l.sku, sum(l.quantity) FROM sales.retailer_order_lines l JOIN sales.retailer_orders r ON r.id = l.order_id
                WHERE r.customer_id = :c AND """ + (approved ? " r.status = 'APPROVED' AND NOT (" + PAID + ")" : " r.status = 'WAITING'")
                + " GROUP BY l.sku", c, null);
    }

    Map<String, Position> positions(UUID c) {
        Map<String, BigDecimal> stock = inStock(c);
        Map<String, BigDecimal> waiting = unpaid(c, false);
        Map<String, BigDecimal> approved = unpaid(c, true);
        Map<String, BigDecimal> paid = paid(c, null);
        Map<String, Setting> set = settingsOf(c);
        Map<String, Position> out = new HashMap<>();
        for (String sku : products().keySet()) {
            out.put(sku, new Position(stock.getOrDefault(sku, BigDecimal.ZERO), waiting.getOrDefault(sku, BigDecimal.ZERO),
                    approved.getOrDefault(sku, BigDecimal.ZERO), paid.getOrDefault(sku, BigDecimal.ZERO),
                    set.getOrDefault(sku, Setting.NONE).keepBack()));
        }
        return out;
    }

    private Map<String, BigDecimal> sums(String sql, UUID c, Map<String, ?> more) {
        Map<String, BigDecimal> out = new HashMap<>();
        var spec = jdbc.sql(sql).param("c", c);
        if (more != null) {
            for (var e : more.entrySet()) {
                spec = spec.param(e.getKey(), e.getValue());
            }
        }
        spec.query((rs, i) -> {
            out.put(rs.getString(1), rs.getBigDecimal(2));
            return null;
        }).list();
        return out;
    }

    /** One stock change at a time per distributor: two retailers can't take the same bags. */
    void lock(UUID c) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:k, 0))").param("k", "distributor-stock:" + c).query((rs, i) -> 1).list();
    }

    /** The most a truck carries: bags, or the largest bulk tanker's tonnes. */
    BigDecimal perTruck(Product p) {
        return truckLoads.perTruck("CEMENT_BULK".equals(p.category()));
    }

    /* ================================================================ the stock page */

    /**
     * The owner's stock page: each product with what is in the store, set aside for paid orders, wanted by unpaid ones,
     * kept back and free; how fast it goes and when it would run out; what is on the way from Golden Cement; and a
     * suggested reorder.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> overview() {
        access.requireOwner("see your stock");
        UUID c = access.portalCustomer();
        Map<String, Product> products = products();
        Map<String, Position> pos = positions(c);
        Map<String, Setting> set = settingsOf(c);
        Map<String, BigDecimal> onTheWay = onTheWayBySku(c);
        LocalDate today = clock.today();
        OffsetDateTime since = today.minusDays(HISTORY_DAYS - 1L).atStartOfDay(clock.zone()).toOffsetDateTime();
        // What left the store each day (handed to retailers, sold outside, damaged), for the pace and the sparkline.
        Map<String, Map<LocalDate, BigDecimal>> out = new HashMap<>();
        jdbc.sql("""
                SELECT sku, (created_at AT TIME ZONE 'Africa/Accra')::date AS day, -sum(quantity) AS qty
                FROM sales.stock_moves WHERE customer_id = :c AND quantity < 0 AND kind IN ('DELIVERED', 'SOLD_OUTSIDE')
                  AND created_at >= :since GROUP BY 1, 2
                """).param("c", c).param("since", since).query((rs, i) -> {
                    out.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getObject(2, LocalDate.class), rs.getBigDecimal(3));
                    return null;
                }).list();
        Set<String> touched = jdbc.sql("SELECT DISTINCT sku FROM sales.stock_moves WHERE customer_id = :c").param("c", c)
                .query(String.class).set();
        List<Map<String, Object>> items = new ArrayList<>();
        BigDecimal totalTonnes = BigDecimal.ZERO, value = BigDecimal.ZERO, freeTonnes = BigDecimal.ZERO, asideTonnes = BigDecimal.ZERO,
                wayTonnes = BigDecimal.ZERO, unpaidTonnes = BigDecimal.ZERO;
        int low = 0;
        for (Product p : products.values()) {
            Position x = pos.get(p.sku());
            Setting s = set.getOrDefault(p.sku(), Setting.NONE);
            BigDecimal way = onTheWay.getOrDefault(p.sku(), BigDecimal.ZERO);
            Map<LocalDate, BigDecimal> days = out.getOrDefault(p.sku(), Map.of());
            BigDecimal gone = days.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal perDay = gone.divide(BigDecimal.valueOf(HISTORY_DAYS), 3, RoundingMode.HALF_UP);
            List<BigDecimal> spark = new ArrayList<>();
            for (int i = 13; i >= 0; i--) {
                spark.add(days.getOrDefault(today.minusDays(i), BigDecimal.ZERO));
            }
            boolean isLow = s.alertBelow() != null && x.unpromised().compareTo(s.alertBelow()) < 0;
            Integer daysLeft = perDay.signum() > 0 ? x.unpromised().divide(perDay, 0, RoundingMode.FLOOR).intValue() : null;
            BigDecimal truck = perTruck(p);
            // Enough to cover the next two weeks at the current pace and every order (paid or not), less what is in or on the way.
            BigDecimal need = perDay.multiply(BigDecimal.valueOf(COVER_DAYS)).add(x.setAside()).add(x.unpaid()).add(x.keepBack())
                    .add(isLow ? s.alertBelow() : BigDecimal.ZERO).subtract(x.inStock()).subtract(way);
            boolean bulk = "CEMENT_BULK".equals(p.category());
            BigDecimal order = need.signum() > 0 ? truckLoads.atLeast(bulk, need) : BigDecimal.ZERO;
            int trucks = 0;
            if (order.signum() > 0) {
                try {
                    trucks = truckLoads.plan(bulk, p.name(), order, null).size();
                } catch (com.pms.finance.platform.error.BusinessRuleException e) {
                    trucks = order.divide(truck, 0, RoundingMode.CEILING).intValue();
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sku", p.sku());
            m.put("name", p.name());
            m.put("category", p.category());
            m.put("uom", p.baseUom());
            m.put("kgPerUnit", p.kgPerUnit());
            m.put("stocked", touched.contains(p.sku()) || set.containsKey(p.sku()) || x.setAside().signum() > 0 || x.unpaid().signum() > 0);
            m.put("inStock", x.inStock());
            m.put("waiting", x.waiting());
            m.put("approved", x.approved());
            m.put("unpaid", x.unpaid());
            m.put("setAside", x.setAside());
            m.put("keepBack", x.keepBack());
            m.put("free", x.free());
            m.put("short", x.setAside().subtract(x.inStock()).max(BigDecimal.ZERO));
            m.put("onTheWay", way);
            m.put("price", s.price());
            m.put("alertBelow", s.alertBelow());
            m.put("countedAt", s.countedAt());
            m.put("low", isLow);
            m.put("perDay", perDay);
            m.put("daysLeft", daysLeft);
            m.put("runsOutOn", daysLeft == null ? null : today.plusDays(daysLeft));
            m.put("daily", spark);
            m.put("perTruck", truck);
            m.put("leastPerTruck", truckLoads.leastPerTruck(bulk));
            m.put("reorder", trucks == 0 ? null : Map.of("trucks", trucks, "quantity", order));
            items.add(m);
            BigDecimal t = tonnes(p, x.inStock());
            totalTonnes = totalTonnes.add(t);
            freeTonnes = freeTonnes.add(tonnes(p, x.free()));
            asideTonnes = asideTonnes.add(tonnes(p, x.setAside()));
            wayTonnes = wayTonnes.add(tonnes(p, way));
            unpaidTonnes = unpaidTonnes.add(tonnes(p, x.unpaid()));
            if (s.price() != null) {
                value = value.add(s.price().multiply(x.inStock()));
            }
            if (isLow) {
                low++;
            }
        }
        items.sort(Comparator.comparing((Map<String, Object> m) -> !(Boolean) m.get("stocked")).thenComparing(m -> (String) m.get("name")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("started", !touched.isEmpty());
        result.put("products", items);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("tonnes", totalTonnes);
        totals.put("free", freeTonnes);
        totals.put("setAside", asideTonnes);
        totals.put("onTheWay", wayTonnes);
        totals.put("unpaid", unpaidTonnes);
        totals.put("value", value);
        totals.put("low", low);
        result.put("totals", totals);
        result.put("arriving", arriving(c));
        result.put("orders", jdbc.sql("SELECT count(*) FILTER (WHERE r.status = 'WAITING') AS waiting, "
                + "count(*) FILTER (WHERE r.status = 'APPROVED') AS approved, count(*) FILTER (WHERE " + PAID + ") AS paid "
                + "FROM sales.retailer_orders r WHERE r.customer_id = :c").param("c", c).query().singleRow());
        result.put("lastCount", jdbc.sql("SELECT max(counted_at) FROM sales.distributor_stock WHERE customer_id = :c").param("c", c)
                .query(OffsetDateTime.class).list().stream().filter(Objects::nonNull).findFirst().orElse(null));
        return result;
    }

    /** The stock record, newest first: every bag in and out with the balance after it. */
    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> moves(String sku, String kind, int page, int size) {
        access.requireOwner("see your stock");
        UUID c = access.portalCustomer();
        String where = " WHERE m.customer_id = :c AND (CAST(:sku AS text) IS NULL OR m.sku = :sku) AND (CAST(:kind AS text) IS NULL OR "
                + "(CASE WHEN :kind = 'IN' THEN m.quantity > 0 WHEN :kind = 'OUT' THEN m.quantity < 0 ELSE m.kind = :kind END))";
        Map<String, Object> p = new HashMap<>();
        p.put("c", c);
        p.put("sku", sku == null || sku.isBlank() ? null : sku);
        p.put("kind", kind == null || kind.isBlank() || "ALL".equals(kind) ? null : kind);
        long total = jdbc.sql("SELECT count(*) FROM sales.stock_moves m" + where).params(p).query(Long.class).single();
        int limit = PageResult.limit(size);
        int index = Math.max(0, page);
        p.put("limit", limit);
        p.put("offset", (long) index * limit);
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT m.id, m.seq, m.sku, m.kind, m.quantity, m.balance, m.note, m.ref, m.order_id, m.retailer_order_id,
                       m.created_at, m.created_name, r.retailer_name
                FROM sales.stock_moves m LEFT JOIN sales.retailer_orders r ON r.id = m.retailer_order_id""" + where
                + " ORDER BY m.seq DESC LIMIT :limit OFFSET :offset").params(p).query().listOfRows();
        return new PageResult<>(items, index, limit, total);
    }

    /** Golden Cement orders on their way to the distributor: trucks gone, not yet received. */
    List<Map<String, Object>> arriving(UUID c) {
        List<Map<String, Object>> orders = jdbc.sql("""
                SELECT o.id, o.order_no, o.status, o.collection, max(l.dispatched_at) AS dispatched_at,
                       count(*) FILTER (WHERE l.status = 'DISPATCHED') AS gone, count(*) FILTER (WHERE l.status <> 'CANCELLED') AS trucks
                FROM sales.orders o JOIN sales.loading_slips l ON l.order_id = o.id
                WHERE o.customer_id = :c AND o.status IN ('LOADING', 'DISPATCHED') AND o.review_status IS DISTINCT FROM 'APPROVED'
                GROUP BY o.id, o.order_no, o.status, o.collection
                HAVING count(*) FILTER (WHERE l.status = 'DISPATCHED') > 0
                ORDER BY max(l.dispatched_at) DESC LIMIT 12
                """).param("c", c).query().listOfRows();
        for (Map<String, Object> o : orders) {
            o.put("lines", jdbc.sql("""
                    SELECT l.sku, max(p.name) AS name, max(l.uom) AS uom,
                           sum(CASE WHEN l.uom = 'BAG' AND l.bags_loaded IS NOT NULL THEN l.bags_loaded ELSE l.quantity END) AS quantity
                    FROM sales.loading_slips l LEFT JOIN pricing.products p ON p.sku = l.sku
                    WHERE l.order_id = :o AND l.status = 'DISPATCHED' GROUP BY l.sku ORDER BY l.sku
                    """).param("o", o.get("id")).query().listOfRows());
        }
        return orders;
    }

    private Map<String, BigDecimal> onTheWayBySku(UUID c) {
        return sums("""
                SELECT l.sku, sum(CASE WHEN l.uom = 'BAG' AND l.bags_loaded IS NOT NULL THEN l.bags_loaded ELSE l.quantity END)
                FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                WHERE o.customer_id = :c AND o.status IN ('LOADING', 'DISPATCHED') AND l.status = 'DISPATCHED'
                  AND o.review_status IS DISTINCT FROM 'APPROVED'
                GROUP BY l.sku
                """, c, null);
    }

    /* ================================================================ changing it */

    public record SettingInput(BigDecimal price, BigDecimal keepBack, BigDecimal alertBelow) {
    }

    public record CountLine(String sku, BigDecimal counted) {
    }

    public record CountInput(List<CountLine> lines, String note) {
    }

    public record AdjustInput(String sku, String reason, String direction, BigDecimal quantity, String note) {
    }

    /** The owner's price to retailers, how much they keep back from retailers, and when to warn them. */
    public Map<String, Object> save(String sku, SettingInput in) {
        access.requireOwner("change your stock");
        UUID c = access.portalCustomer();
        Product p = product(sku);
        if (in == null) {
            throw new BusinessRuleException("NOTHING_TO_SAVE", "Nothing to save.");
        }
        BigDecimal price = positiveOrNull(in.price(), "Your price must be more than zero, or left empty.");
        BigDecimal keep = in.keepBack() == null ? BigDecimal.ZERO : in.keepBack();
        BigDecimal alert = in.alertBelow();
        if (keep.signum() < 0 || (alert != null && alert.signum() < 0)) {
            throw new BusinessRuleException("NEGATIVE", "Use zero or more.");
        }
        whole(p, keep);
        if (alert != null) {
            whole(p, alert);
        }
        Setting before = settingsOf(c).getOrDefault(sku, Setting.NONE);
        jdbc.sql("""
                INSERT INTO sales.distributor_stock (customer_id, sku, price, keep_back, alert_below, updated_at, updated_by)
                VALUES (:c, :s, :price, :keep, :alert, now(), :by)
                ON CONFLICT (customer_id, sku) DO UPDATE SET price = EXCLUDED.price, keep_back = EXCLUDED.keep_back,
                    alert_below = EXCLUDED.alert_below, updated_at = now(), updated_by = EXCLUDED.updated_by
                """).param("c", c).param("s", sku).param("price", price).param("keep", keep).param("alert", alert)
                .param("by", access.user().id()).update();
        Map<String, Object> was = new HashMap<>();
        was.put("price", before.price());
        was.put("keepBack", before.keepBack());
        was.put("alertBelow", before.alertBelow());
        Map<String, Object> now = new HashMap<>();
        now.put("sku", sku);
        now.put("price", price);
        now.put("keepBack", keep);
        now.put("alertBelow", alert);
        audit.record("sales.stock_settings", "customer", c, was, now);
        return now;
    }

    /** A stock count: the store is set to what was counted, product by product; each difference is a line in the record. */
    public Map<String, Object> count(CountInput in) {
        access.requireOwner("count your stock");
        UUID c = access.portalCustomer();
        if (in == null || in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("NOTHING_COUNTED", "Enter what you counted for at least one product.");
        }
        lock(c);
        boolean first = jdbc.sql("SELECT count(*) FROM sales.stock_moves WHERE customer_id = :c").param("c", c).query(Long.class).single() == 0;
        String note = trim(in.note());
        int changed = 0;
        Set<String> seen = new java.util.HashSet<>();
        for (CountLine l : in.lines()) {
            Product p = product(l.sku());
            if (!seen.add(p.sku())) {
                throw new BusinessRuleException("TWICE", p.name() + " is in the count twice.");
            }
            if (l.counted() == null || l.counted().signum() < 0) {
                throw new BusinessRuleException("COUNT_REQUIRED", "Enter what you counted for " + p.name() + ": zero or more.");
            }
            whole(p, l.counted());
            BigDecimal diff = l.counted().subtract(inStock(c, p.sku()));
            if (diff.signum() != 0) {
                record(c, p.sku(), "COUNTED", diff, note != null ? note : first ? "Opening count" : "Stock count", null, null, null);
                changed++;
            }
            jdbc.sql("""
                    INSERT INTO sales.distributor_stock (customer_id, sku, counted_at, updated_at, updated_by) VALUES (:c, :s, now(), now(), :by)
                    ON CONFLICT (customer_id, sku) DO UPDATE SET counted_at = now(), updated_at = now(), updated_by = EXCLUDED.updated_by
                    """).param("c", c).param("s", p.sku()).param("by", access.user().id()).update();
        }
        audit.record("sales.stock_counted", "customer", c, null, Map.of("products", in.lines().size(), "changed", changed));
        return Map.of("changed", changed, "counted", in.lines().size());
    }

    /** Stock out for a reason (damaged, sold outside the app) or a correction in or out. */
    public Map<String, Object> adjust(AdjustInput in) {
        access.requireOwner("change your stock");
        UUID c = access.portalCustomer();
        Product p = product(in == null ? null : in.sku());
        String reason = Objects.toString(in.reason(), "").toUpperCase(java.util.Locale.ROOT);
        if (!REASONS.contains(reason)) {
            throw new BusinessRuleException("REASON_REQUIRED", "Choose why: damaged, sold outside the app, or a correction.");
        }
        if (in.quantity() == null || in.quantity().signum() <= 0) {
            throw new BusinessRuleException("QUANTITY_REQUIRED", "Enter how much, more than zero.");
        }
        whole(p, in.quantity());
        boolean adding = "ADJUSTED".equals(reason) && "IN".equalsIgnoreCase(in.direction());
        String note = trim(in.note());
        if ("ADJUSTED".equals(reason) && (note == null || note.length() < 3)) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say what the correction is for.");
        }
        lock(c);
        BigDecimal qty = adding ? in.quantity() : in.quantity().negate();
        BigDecimal balance = record(c, p.sku(), reason, qty, note, null, null, null);
        audit.record("sales.stock_adjusted", "customer", c, null, Map.of("sku", p.sku(), "reason", reason, "quantity", qty));
        return Map.of("sku", p.sku(), "quantity", qty, "balance", balance);
    }

    /* ================================================================ what other steps do to it */

    /**
     * A Golden Cement order the distributor received: what the trucks carried goes into their store (bags the
     * weighbridge loaded, or the slip's quantity). Orders a retailer placed under the old flow went straight to the
     * retailer, so they add nothing. Safe to call twice.
     */
    void received(OrderView o) {
        if ("APPROVED".equals(o.reviewStatus())) {
            return;
        }
        UUID c = o.customerId();
        lock(c);
        List<Map<String, Object>> lines = jdbc.sql("""
                SELECT l.sku, sum(CASE WHEN l.uom = 'BAG' AND l.bags_loaded IS NOT NULL THEN l.bags_loaded ELSE l.quantity END) AS qty
                FROM sales.loading_slips l WHERE l.order_id = :o AND l.status = 'DISPATCHED' GROUP BY l.sku ORDER BY l.sku
                """).param("o", o.id()).query().listOfRows();
        for (Map<String, Object> l : lines) {
            String sku = (String) l.get("sku");
            BigDecimal qty = (BigDecimal) l.get("qty");
            boolean done = jdbc.sql("SELECT count(*) FROM sales.stock_moves WHERE order_id = :o AND sku = :s AND kind = 'RECEIVED'")
                    .param("o", o.id()).param("s", sku).query(Long.class).single() > 0;
            if (!done && qty != null && qty.signum() > 0) {
                record(c, sku, "RECEIVED", qty, "Received from Golden Cement", o.orderNo(), o.id(), null);
            }
        }
        settleClaims(o.id());
    }

    /**
     * Short or broken bags claimed on a Golden Cement order come off the store once the order is in it (at receipt,
     * or when the claim is raised afterwards). Never below zero.
     */
    void settleClaims(UUID orderId) {
        List<Map<String, Object>> received = jdbc.sql("""
                SELECT customer_id, sku FROM sales.stock_moves WHERE order_id = :o AND kind = 'RECEIVED' ORDER BY seq
                """).param("o", orderId).query().listOfRows();
        if (received.isEmpty()) {
            return;
        }
        UUID c = (UUID) received.get(0).get("customer_id");
        lock(c);
        List<Map<String, Object>> claims = jdbc.sql("""
                SELECT k.claim_no, k.kind, k.quantity, coalesce(l.sku, :first) AS sku, o.order_no
                FROM sales.claims k JOIN sales.orders o ON o.id = k.order_id LEFT JOIN sales.loading_slips l ON l.id = k.slip_id
                WHERE k.order_id = :o AND k.kind IN ('SHORT', 'BROKEN') AND k.quantity > 0
                  AND NOT EXISTS (SELECT 1 FROM sales.stock_moves m WHERE m.kind = 'CLAIM' AND m.ref = k.claim_no)
                ORDER BY k.claim_no
                """).param("o", orderId).param("first", received.get(0).get("sku")).query().listOfRows();
        for (Map<String, Object> k : claims) {
            String sku = (String) k.get("sku");
            BigDecimal qty = ((BigDecimal) k.get("quantity")).min(inStock(c, sku));
            if (qty.signum() > 0) {
                record(c, sku, "CLAIM", qty.negate(), ("SHORT".equals(k.get("kind")) ? "Short on delivery" : "Broken bags") + " · " + k.get("order_no"),
                        (String) k.get("claim_no"), orderId, null);
            }
        }
    }

    /**
     * One line in the stock record. The caller holds the distributor's lock. Refuses to take the store below zero.
     * Returns the balance after it.
     */
    BigDecimal record(UUID c, String sku, String kind, BigDecimal qty, String note, String ref, UUID orderId, UUID retailerOrderId) {
        BigDecimal before = inStock(c, sku);
        BigDecimal after = before.add(qty);
        if (after.signum() < 0) {
            Product p = products().get(sku);
            throw new BusinessRuleException("NOT_ENOUGH_STOCK", "Your store has only " + plain(before) + " " + unit(p, before) + " of "
                    + (p == null ? sku : p.name()) + ". Count your stock if that's wrong.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO sales.stock_moves (id, customer_id, sku, kind, quantity, balance, note, ref, order_id, retailer_order_id,
                    created_by, created_name)
                VALUES (:id, :c, :s, :k, :q, :b, :note, :ref, :o, :r, :by, :name)
                """).param("id", Ids.newId()).param("c", c).param("s", sku).param("k", kind).param("q", qty).param("b", after)
                .param("note", note).param("ref", ref).param("o", orderId).param("r", retailerOrderId)
                .param("by", u == null ? null : u.id()).param("name", u == null || u.isSystem() ? "Automatic" : u.label()).update();
        return after;
    }

    static String plain(BigDecimal v) {
        return Amounts.quantityText(v.setScale(3, RoundingMode.HALF_UP));
    }

    static String unit(Product p, BigDecimal qty) {
        if (p != null && "TONNE".equals(p.baseUom())) {
            return "t";
        }
        return qty.compareTo(BigDecimal.ONE) == 0 ? "bag" : "bags";
    }

    private static void whole(Product p, BigDecimal qty) {
        if ("BAG".equals(p.baseUom()) && qty.stripTrailingZeros().scale() > 0) {
            throw new BusinessRuleException("WHOLE_BAGS", "Use whole bags for " + p.name() + ".");
        }
    }

    private static BigDecimal positiveOrNull(BigDecimal v, String message) {
        if (v == null) {
            return null;
        }
        if (v.signum() <= 0) {
            throw new BusinessRuleException("BAD_PRICE", message);
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Products as the low-stock badge counts them, for the portal shell. */
    @Transactional(readOnly = true)
    public long lowCount(UUID c) {
        Map<String, Setting> set = settingsOf(c);
        if (set.values().stream().allMatch(s -> s.alertBelow() == null)) {
            return 0;
        }
        Map<String, Position> pos = positions(c);
        return set.entrySet().stream().filter(e -> e.getValue().alertBelow() != null && pos.containsKey(e.getKey())
                && pos.get(e.getKey()).unpromised().compareTo(e.getValue().alertBelow()) < 0).count();
    }

    static Map<String, List<Map<String, Object>>> group(List<Map<String, Object>> rows, String key) {
        return rows.stream().collect(Collectors.groupingBy(r -> String.valueOf(r.get(key)), LinkedHashMap::new, Collectors.toList()));
    }

    /* ================================================================ the API */

    @Tag(name = "Distributor portal")
    @RestController
    @RequestMapping("/api/v1/portal/stock")
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public static class Controller {

        private final DistributorStock stock;

        public Controller(DistributorStock stock) {
            this.stock = stock;
        }

        @Operation(summary = "Your stock: each product in the store, set aside for paid retailer orders, kept back and free; its pace and what is on the way")
        @GetMapping
        public Map<String, Object> overview() {
            return stock.overview();
        }

        @Operation(summary = "The stock record: every bag in and out with the balance after it (kind: IN, OUT or one kind)")
        @GetMapping("/moves")
        public PageResult<Map<String, Object>> moves(@RequestParam(required = false) String sku, @RequestParam(required = false) String kind,
                                                     @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) Integer size) {
            return stock.moves(sku, kind, page, size == null ? 25 : size);
        }

        @Operation(summary = "Your price to retailers, what you keep back from them, and when to warn you that stock is low")
        @PutMapping("/{sku}")
        public Map<String, Object> save(@PathVariable String sku, @RequestBody SettingInput in) {
            return stock.save(sku, in);
        }

        @Operation(summary = "Count your stock: the store is set to what you counted")
        @PostMapping("/count")
        public Map<String, Object> count(@RequestBody CountInput in) {
            return stock.count(in);
        }

        @Operation(summary = "Take stock out (damaged, sold outside the app) or correct it in or out")
        @PostMapping("/adjust")
        public Map<String, Object> adjust(@RequestBody AdjustInput in) {
            return stock.adjust(in);
        }
    }
}
