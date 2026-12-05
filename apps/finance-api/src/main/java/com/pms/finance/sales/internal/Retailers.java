package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.sales.internal.Sales.OrderView;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Retailers: the shops a distributor supplies, ordering through the distributor's account.
 * <ul>
 *   <li>the distributor approves or declines their orders (unless it turned approval off for that retailer),
 *       chooses whether retailers see prices, and follows what they order;</li>
 *   <li>a retailer has their own home: their orders, what waits for the distributor, their trucks and their monthly limit.</li>
 * </ul>
 */
@Service
@Transactional
public class Retailers {

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final OrderService orders;
    private final RetailerRules rules;
    private final AuditService audit;
    private final FinanceClock clock;

    Retailers(JdbcClient jdbc, SalesAccess access, OrderService orders, RetailerRules rules, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.orders = orders;
        this.rules = rules;
        this.audit = audit;
        this.clock = clock;
    }

    /* ================================================================ the distributor */

    /** Retailers' orders waiting for the owner, each with what that retailer has ordered this month; and the last decisions. */
    @Transactional(readOnly = true)
    public Map<String, Object> approvals() {
        access.requireOwner("approve your retailers' orders");
        UUID c = access.portalCustomer();
        List<Map<String, Object>> pending = jdbc.sql(OrderService.SELECT + """
                 WHERE o.customer_id = :c AND o.review_status = 'PENDING' AND o.status IN ('DRAFT', 'RETURNED')
                 ORDER BY o.review_requested_at, o.id""").param("c", c).query(OrderView.class).list().stream().map(o -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("order", o);
            m.put("lines", orders.lines(o.id()).stream().filter(l -> "PRODUCT".equals(l.kind())).map(l -> {
                Map<String, Object> line = new LinkedHashMap<>();
                line.put("sku", l.sku());
                line.put("description", l.description());
                line.put("quantity", l.quantity());
                line.put("uom", l.uom());
                line.put("tonnes", l.tonnes());
                line.put("net", l.net());
                return line;
            }).toList());
            m.put("standing", rules.standing(o.createdBy(), c, true));
            m.put("datePassed", o.requestedDate() != null && o.requestedDate().isBefore(clock.today()));
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", pending);
        out.put("decided", jdbc.sql(OrderService.SELECT + """
                 WHERE o.customer_id = :c AND o.review_status IN ('APPROVED', 'DECLINED') AND o.reviewed_at >= now() - interval '30 days'
                 ORDER BY o.reviewed_at DESC, o.id DESC LIMIT 10""").param("c", c).query(OrderView.class).list());
        return out;
    }

    public OrderView approve(UUID orderId) {
        access.requireOwner("approve your retailers' orders");
        return orders.approveReview(orderId);
    }

    public OrderView decline(UUID orderId, String note) {
        access.requireOwner("decline your retailers' orders");
        return orders.declineReview(orderId, note);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> settings() {
        access.requireOwner("change how retailers order");
        return Map.of("showPrices", access.showsPrices(access.portalCustomer()));
    }

    /** Whether retailers see prices and order values. Off unless the owner turns it on. */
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

    /** The owner's home: what their retailers ordered this month, who orders most, and what waits for them. */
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
        out.put("pending", jdbc.sql("""
                SELECT count(*) FROM sales.orders WHERE customer_id = :c AND review_status = 'PENDING' AND status IN ('DRAFT', 'RETURNED')
                """).param("c", c).query(Long.class).single());
        out.put("month", jdbc.sql("""
                SELECT count(*) AS orders, coalesce(sum(o.tonnes), 0) AS tonnes, coalesce(sum(o.total), 0) AS value
                FROM sales.orders o JOIN sales.distributor_users u ON u.user_id = o.created_by AND u.customer_id = o.customer_id
                WHERE o.customer_id = :c AND u.access <> 'OWNER' AND o.created_at >= :m
                  AND o.status NOT IN ('CANCELLED', 'REJECTED') AND (o.status <> 'DRAFT' OR o.review_status IN ('PENDING', 'APPROVED'))
                """).param("c", c).param("m", month).query().singleRow());
        out.put("top", jdbc.sql("""
                SELECT u.user_id, u.name, count(o.id) AS orders, coalesce(sum(o.tonnes), 0) AS tonnes, coalesce(sum(o.total), 0) AS value
                FROM sales.distributor_users u
                JOIN sales.orders o ON o.created_by = u.user_id AND o.customer_id = u.customer_id AND o.created_at >= :m
                     AND o.status NOT IN ('CANCELLED', 'REJECTED') AND (o.status <> 'DRAFT' OR o.review_status IN ('PENDING', 'APPROVED'))
                WHERE u.customer_id = :c AND u.access <> 'OWNER' AND u.deleted_at IS NULL
                GROUP BY u.user_id, u.name ORDER BY sum(o.tonnes) DESC NULLS LAST, u.name LIMIT 5
                """).param("c", c).param("m", month).query().listOfRows());
        out.put("recent", jdbc.sql(OrderService.SELECT + """
                 JOIN sales.distributor_users u ON u.user_id = o.created_by AND u.customer_id = o.customer_id
                 WHERE o.customer_id = :c AND u.access <> 'OWNER' AND (o.status <> 'DRAFT' OR o.review_status IS NOT NULL)
                 ORDER BY o.updated_at DESC, o.id DESC LIMIT 6""").param("c", c).query(OrderView.class).list());
        out.put("showPrices", access.showsPrices(c));
        return out;
    }

    /* ================================================================ the retailer */

    /** A retailer's home: their own orders only, what waits for the distributor, their trucks and their monthly limit. */
    @Transactional(readOnly = true)
    public Map<String, Object> home() {
        access.requirePortal(SalesAccess.ORDERING, "order cement"); // suspended or deleted: nothing
        if (!access.isRetailer()) {
            throw new BusinessRuleException("NOT_A_RETAILER", "This page is for retailers. Your home is the distributor portal.");
        }
        UUID c = access.portalCustomer();
        String me = access.user().id();
        boolean prices = access.seesPrices();
        OffsetDateTime month = monthStart();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", access.user().label());
        out.put("distributor", jdbc.sql("SELECT name, code, phone, email FROM customers.customers WHERE id = :c").param("c", c).query().singleRow());
        out.put("owner", jdbc.sql("""
                SELECT name, email FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL
                """).param("c", c).query().listOfRows().stream().findFirst().orElse(null));
        out.put("pricesVisible", prices);
        out.put("standing", rules.standing(me, c, prices));
        out.put("counts", jdbc.sql("""
                SELECT count(*) FILTER (WHERE review_status = 'PENDING' AND status IN ('DRAFT', 'RETURNED')) AS waiting,
                       count(*) FILTER (WHERE review_status = 'DECLINED' AND status = 'DRAFT') AS declined,
                       count(*) FILTER (WHERE status = 'DRAFT' AND review_status IS NULL) AS drafts,
                       count(*) FILTER (WHERE status = 'RETURNED' AND coalesce(review_status, '') <> 'PENDING') AS returned,
                       count(*) FILTER (WHERE status IN ('SUBMITTED', 'APPROVED', 'CREDIT_HOLD', 'CONFIRMED', 'LOADING')) AS in_progress,
                       count(*) FILTER (WHERE status = 'DISPATCHED') AS on_the_way,
                       count(*) FILTER (WHERE status IN ('DELIVERED', 'CLOSED') AND coalesce(delivered_at, updated_at) >= :m) AS delivered_month
                FROM sales.orders WHERE customer_id = :c AND created_by = :u
                """).param("c", c).param("u", me).param("m", month).query().singleRow());
        out.put("needsYou", own(c, me, """
                 AND ((o.status = 'DRAFT' AND o.review_status = 'DECLINED')
                   OR (o.status = 'RETURNED' AND coalesce(o.review_status, '') <> 'PENDING')
                   OR o.status = 'DISPATCHED'
                   OR (o.status IN ('CONFIRMED', 'LOADING') AND o.collection <> 'DELIVERY' AND EXISTS (SELECT 1 FROM sales.loading_slips l
                        WHERE l.order_id = o.id AND l.status = 'ISSUED' AND l.vehicle_reg IS NULL)))
                 ORDER BY o.updated_at DESC, o.id DESC LIMIT 8"""));
        out.put("waiting", own(c, me, " AND o.review_status = 'PENDING' AND o.status IN ('DRAFT', 'RETURNED') ORDER BY o.review_requested_at, o.id LIMIT 8"));
        out.put("active", own(c, me, """
                 AND o.status IN ('SUBMITTED', 'APPROVED', 'CREDIT_HOLD', 'CONFIRMED', 'LOADING', 'DISPATCHED')
                 ORDER BY coalesce(o.scheduled_date, o.requested_date), o.id LIMIT 8"""));
        out.put("recent", own(c, me, " AND o.status <> 'DRAFT' ORDER BY o.created_at DESC, o.id DESC LIMIT 6"));
        out.put("drafts", own(c, me, " AND o.status = 'DRAFT' AND o.review_status IS NULL ORDER BY o.updated_at DESC, o.id DESC LIMIT 4"));
        out.put("trucks", jdbc.sql(LoadingService.SLIP_SELECT + """
                WHERE o.customer_id = :c AND o.created_by = :u AND l.status <> 'CANCELLED'
                  AND (o.status IN ('CONFIRMED', 'LOADING', 'DISPATCHED') OR o.delivered_at >= now() - interval '3 days')
                ORDER BY coalesce(l.dispatched_at, l.weighed_in_at, l.created_at) DESC LIMIT 12
                """).param("c", c).param("u", me).query(Sales.SlipView.class).list());
        LocalDate first = clock.today().withDayOfMonth(1);
        out.put("monthly", jdbc.sql("""
                SELECT to_char(date_trunc('month', coalesce(scheduled_date, requested_date)), 'YYYY-MM') AS month,
                       sum(tonnes) AS tonnes, count(*) AS orders
                FROM sales.orders WHERE customer_id = :c AND created_by = :u AND status IN (:sold)
                  AND coalesce(scheduled_date, requested_date) >= :since AND coalesce(scheduled_date, requested_date) < :end
                GROUP BY 1 ORDER BY 1
                """).param("c", c).param("u", me).param("sold", Sales.SOLD).param("since", first.minusMonths(5))
                .param("end", first.plusMonths(1)).query().listOfRows());
        out.put("lastOrder", jdbc.sql("""
                SELECT o.id, o.order_no, o.collection, o.site_id FROM sales.orders o
                WHERE o.customer_id = :c AND o.created_by = :u AND o.status IN (:sold) ORDER BY o.created_at DESC, o.id DESC LIMIT 1
                """).param("c", c).param("u", me).param("sold", Sales.SOLD).query().listOfRows().stream().findFirst().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("lines", jdbc.sql("SELECT sku, description, quantity, uom FROM sales.order_lines WHERE order_id = :o AND kind = 'PRODUCT' ORDER BY line_no")
                    .param("o", r.get("id")).query().listOfRows());
            return m;
        }).orElse(null));
        return out;
    }

    private List<OrderView> own(UUID c, String me, String tail) {
        return jdbc.sql(OrderService.SELECT + " WHERE o.customer_id = :c AND o.created_by = :u " + tail)
                .param("c", c).param("u", me).query(OrderView.class).list();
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

        @Operation(summary = "Your retailers' orders waiting for your approval, and your last decisions")
        @GetMapping("/retailers/approvals")
        public Map<String, Object> approvals() {
            return retailers.approvals();
        }

        @Operation(summary = "Approve a retailer's order: it goes to Golden Cement as your order")
        @PostMapping("/retailers/approvals/{orderId}/approve")
        public OrderView approve(@PathVariable UUID orderId) {
            return retailers.approve(orderId);
        }

        @Operation(summary = "Decline a retailer's order, saying why; it goes back to them to change or cancel")
        @PostMapping("/retailers/approvals/{orderId}/decline")
        public OrderView decline(@PathVariable UUID orderId, @RequestBody SalesController.Note in) {
            return retailers.decline(orderId, in == null ? null : in.note());
        }

        @GetMapping("/retailers/settings")
        public Map<String, Object> settings() {
            return retailers.settings();
        }

        @Operation(summary = "Choose whether your retailers see prices and order values")
        @PutMapping("/retailers/settings")
        public Map<String, Object> saveSettings(@RequestBody Settings in) {
            return retailers.saveSettings(in == null ? null : in.showPrices());
        }

        @Operation(summary = "What your retailers ordered this month, and what waits for you")
        @GetMapping("/retailers/activity")
        public Map<String, Object> activity() {
            return retailers.activity();
        }

        @Operation(summary = "A retailer's home: their own orders, approvals, trucks and monthly limit")
        @GetMapping("/retailer/home")
        public Map<String, Object> home() {
            return retailers.home();
        }

        public record Settings(Boolean showPrices) {
        }
    }
}
