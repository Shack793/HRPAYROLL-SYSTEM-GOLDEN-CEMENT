package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Retailers: the shops a distributor supplies. They buy from the distributor's own stock (see {@link RetailerOrders});
 * Golden Cement never sees their orders.
 * <ul>
 *   <li>the distributor follows what their retailers order;</li>
 *   <li>a retailer has their own home: what their distributor has, their orders, and their monthly limit.</li>
 * </ul>
 */
@Service
@Transactional
public class Retailers {

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final RetailerOrders orders;
    private final RetailerRules rules;
    private final AuditService audit;
    private final FinanceClock clock;

    Retailers(JdbcClient jdbc, SalesAccess access, RetailerOrders orders, RetailerRules rules, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.orders = orders;
        this.rules = rules;
        this.audit = audit;
        this.clock = clock;
    }

    /* ================================================================ the distributor */

    @Transactional(readOnly = true)
    public Map<String, Object> settings() {
        access.requireOwner("change how retailers order");
        return Map.of("showPrices", access.showsPrices(access.portalCustomer()));
    }

    /** Whether retailers see Golden Cement's prices on the orders they placed before they bought from your stock. */
    public Map<String, Object> saveSettings(Boolean showPrices) {
        access.requireOwner("change how retailers order");
        if (showPrices == null) {
            throw new BusinessRuleException("SHOW_PRICES", "Choose whether retailers see prices.");
        }
        UUID c = access.portalCustomer();
        boolean before = access.showsPrices(c);
        jdbc.sql("""
                INSERT INTO sales.distributor_settings (customer_id, show_prices_to_retailers, updated_at, updated_by)
                VALUES (:c, :show, now(), :by)
                ON CONFLICT (customer_id) DO UPDATE SET show_prices_to_retailers = EXCLUDED.show_prices_to_retailers,
                    updated_at = now(), updated_by = EXCLUDED.updated_by
                """).param("c", c).param("show", showPrices).param("by", access.user().id()).update();
        if (before != showPrices) {
            audit.record("sales.retailer_prices", "customer", c, Map.of("showPrices", before), Map.of("showPrices", showPrices));
        }
        return Map.of("showPrices", showPrices);
    }

    /** The owner's home: what their retailers ordered from their stock this month, who orders most, and what waits. */
    @Transactional(readOnly = true)
    public Map<String, Object> activity() {
        access.requireOwner("follow your retailers");
        UUID c = access.portalCustomer();
        OffsetDateTime month = monthStart();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("retailers", jdbc.sql("""
                SELECT count(*) FILTER (WHERE active) AS active, count(*) AS total FROM sales.distributor_users
                WHERE customer_id = :c AND deleted_at IS NULL AND access <> 'OWNER'
                """).param("c", c).query().singleRow());
        out.putAll(jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'WAITING') AS pending, count(*) FILTER (WHERE status = 'APPROVED') AS to_hand_over
                FROM sales.retailer_orders WHERE customer_id = :c
                """).param("c", c).query().singleRow());
        out.put("month", jdbc.sql("""
                SELECT count(*) AS orders, coalesce(sum(tonnes), 0) AS tonnes, coalesce(sum(total), 0) AS value
                FROM sales.retailer_orders WHERE customer_id = :c AND created_at >= :m AND status IN ('WAITING', 'APPROVED', 'DELIVERED')
                """).param("c", c).param("m", month).query().singleRow());
        out.put("top", jdbc.sql("""
                SELECT r.retailer_id AS user_id, max(r.retailer_name) AS name, count(*) AS orders, coalesce(sum(r.tonnes), 0) AS tonnes,
                       coalesce(sum(r.total), 0) AS value
                FROM sales.retailer_orders r
                WHERE r.customer_id = :c AND r.created_at >= :m AND r.status IN ('WAITING', 'APPROVED', 'DELIVERED')
                GROUP BY r.retailer_id ORDER BY sum(r.tonnes) DESC NULLS LAST, max(r.retailer_name) LIMIT 5
                """).param("c", c).param("m", month).query().listOfRows());
        out.put("priced", jdbc.sql("SELECT count(*) FROM sales.distributor_stock WHERE customer_id = :c AND price IS NOT NULL")
                .param("c", c).query(Long.class).single() > 0);
        return out;
    }

    /* ================================================================ the retailer */

    /** A retailer's home: what their distributor has, their own orders and their monthly limit. */
    @Transactional(readOnly = true)
    public Map<String, Object> home() {
        access.requirePortal(SalesAccess.ORDERING, "order cement"); // suspended or deleted: nothing
        if (!access.isRetailer()) {
            throw new BusinessRuleException("NOT_A_RETAILER", "This page is for retailers. Your home is the distributor portal.");
        }
        UUID c = access.portalCustomer();
        String me = access.user().id();
        OffsetDateTime month = monthStart();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", access.user().label());
        out.put("distributor", jdbc.sql("SELECT name, code, phone, email FROM customers.customers WHERE id = :c").param("c", c).query().singleRow());
        out.put("owner", jdbc.sql("""
                SELECT name, email FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL
                """).param("c", c).query().listOfRows().stream().findFirst().orElse(null));
        out.put("standing", rules.standing(me, c, true));
        out.put("products", orders.products(c));
        out.put("counts", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'WAITING') AS waiting,
                       count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'DELIVERED' AND delivered_at >= :m) AS delivered_month,
                       count(*) FILTER (WHERE status = 'DECLINED' AND decided_at >= now() - interval '7 days') AS declined_recent
                FROM sales.retailer_orders WHERE customer_id = :c AND retailer_id = :u
                """).param("c", c).param("u", me).param("m", month).query().singleRow());
        out.put("open", own(c, me, " AND r.status IN ('WAITING', 'APPROVED') ORDER BY r.wanted_on, r.created_at LIMIT 8"));
        out.put("declined", own(c, me, " AND r.status = 'DECLINED' AND r.decided_at >= now() - interval '7 days' ORDER BY r.decided_at DESC LIMIT 4"));
        out.put("recent", own(c, me, " ORDER BY r.created_at DESC, r.id DESC LIMIT 6"));
        LocalDate first = clock.today().withDayOfMonth(1);
        out.put("monthly", jdbc.sql("""
                SELECT to_char(date_trunc('month', created_at AT TIME ZONE 'Africa/Accra'), 'YYYY-MM') AS month,
                       sum(tonnes) AS tonnes, count(*) AS orders
                FROM sales.retailer_orders WHERE customer_id = :c AND retailer_id = :u AND status IN ('WAITING', 'APPROVED', 'DELIVERED')
                  AND created_at >= :since GROUP BY 1 ORDER BY 1
                """).param("c", c).param("u", me).param("since", first.minusMonths(5).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query().listOfRows());
        out.put("lastOrder", jdbc.sql("""
                SELECT id, order_no FROM sales.retailer_orders WHERE customer_id = :c AND retailer_id = :u AND status <> 'CANCELLED'
                ORDER BY created_at DESC, id DESC LIMIT 1
                """).param("c", c).param("u", me).query().listOfRows().stream().findFirst().orElse(null));
        // Orders placed through Golden Cement before retailers bought from the distributor's stock.
        out.put("earlier", jdbc.sql("SELECT count(*) FROM sales.orders WHERE customer_id = :c AND created_by = :u")
                .param("c", c).param("u", me).query(Long.class).single());
        return out;
    }

    private List<Map<String, Object>> own(UUID c, String me, String tail) {
        List<Map<String, Object>> own = jdbc.sql(RetailerOrders.SELECT + " WHERE r.customer_id = :c AND r.retailer_id = :u " + tail)
                .param("c", c).param("u", me).query().listOfRows();
        orders.withLines(own);
        return own;
    }

    private OffsetDateTime monthStart() {
        return clock.today().withDayOfMonth(1).atStartOfDay(clock.zone()).toOffsetDateTime();
    }

    /* ================================================================ the API */

    @Tag(name = "Distributor portal")
    @RestController
    @RequestMapping("/api/v1/portal")
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public static class Controller {

        private final Retailers retailers;

        public Controller(Retailers retailers) {
            this.retailers = retailers;
        }

        @GetMapping("/retailers/settings")
        public Map<String, Object> settings() {
            return retailers.settings();
        }

        @Operation(summary = "Choose whether retailers see Golden Cement's prices on the orders they placed before buying from your stock")
        @PutMapping("/retailers/settings")
        public Map<String, Object> saveSettings(@RequestBody Settings in) {
            return retailers.saveSettings(in == null ? null : in.showPrices());
        }

        @Operation(summary = "What your retailers ordered from your stock this month, and what waits for you")
        @GetMapping("/retailers/activity")
        public Map<String, Object> activity() {
            return retailers.activity();
        }

        @Operation(summary = "A retailer's home: what their distributor has, their own orders and their monthly limit")
        @GetMapping("/retailer/home")
        public Map<String, Object> home() {
            return retailers.home();
        }

        public record Settings(Boolean showPrices) {
        }
    }
}
