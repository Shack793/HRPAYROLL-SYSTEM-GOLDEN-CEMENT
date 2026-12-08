package com.pms.finance.sales.internal;

import com.pms.finance.platform.Json;
import com.pms.finance.platform.error.BusinessRuleException;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Personal preferences and recorded operational facts, scoped to the current distributor. */
@Service
@Transactional
public class PortalExperience {
    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final Json json;
    public PortalExperience(JdbcClient jdbc, SalesAccess access, Json json) { this.jdbc = jdbc; this.access = access; this.json = json; }

    @Transactional(readOnly = true)
    public Map<String, Object> preferences() {
        UUID customer = access.portalCustomer();
        return jdbc.sql("SELECT preferences::text FROM sales.portal_preferences WHERE user_id = :u AND customer_id = :c")
                .param("u", access.user().id()).param("c", customer).query(String.class).optional().map(json::readMap).orElse(Map.of());
    }

    public Map<String, Object> preference(String key, Object value) {
        UUID customer = access.portalCustomer();
        if (!Set.of("readIds", "templates", "preferredSite", "preferredTrucks", "motion").contains(key)) {
            throw new BusinessRuleException("PREFERENCE", "That preference is not supported.");
        }
        if (value == null) throw new BusinessRuleException("PREFERENCE", "A value is required.");
        if (json.write(value).length() > 24000) throw new BusinessRuleException("PREFERENCE", "This preference is too large.");
        if (key.equals("templates")) {
            access.requirePortal(SalesAccess.ORDERING, "save order templates");
            if (!(value instanceof List<?> list) || list.size() > 12) throw new BusinessRuleException("PREFERENCE", "Save up to 12 order templates.");
            for (Object entry : (List<?>) value) {
                if (!(entry instanceof Map<?, ?> t) || !(t.get("name") instanceof String name) || name.isBlank() || name.length() > 80
                        || !(t.get("orderId") instanceof String orderId)) throw new BusinessRuleException("PREFERENCE", "Give each template a name and an order.");
                UUID id;
                try { id = UUID.fromString(orderId); } catch (IllegalArgumentException ex) { throw new BusinessRuleException("PREFERENCE", "Choose a valid order."); }
                if (jdbc.sql("SELECT count(*) FROM sales.orders WHERE id = :i AND customer_id = :c").param("i", id).param("c", customer).query(Long.class).single() == 0)
                    throw new BusinessRuleException("PREFERENCE", "Choose one of your distributor's orders.");
            }
        }
        if (key.equals("readIds") && (!(value instanceof List<?> list) || list.size() > 200 || list.stream().anyMatch(v -> !(v instanceof String s) || s.length() > 100)))
            throw new BusinessRuleException("PREFERENCE", "Choose valid notifications.");
        if (key.equals("motion") && !(value instanceof Boolean)) throw new BusinessRuleException("PREFERENCE", "Choose whether animations are enabled.");
        if (key.equals("preferredSite")) {
            access.requirePortal(SalesAccess.ORDERING, "save delivery preferences");
            UUID id = preferenceId(value);
            if (jdbc.sql("SELECT count(*) FROM sales.delivery_sites WHERE id = :i AND customer_id = :c AND active").param("i", id).param("c", customer).query(Long.class).single() == 0)
                throw new BusinessRuleException("PREFERENCE", "Choose one of your active delivery sites.");
        }
        if (key.equals("preferredTrucks")) {
            access.requirePortal(SalesAccess.ORDERING, "save truck preferences");
            if (!(value instanceof List<?> list) || list.size() > 12) throw new BusinessRuleException("PREFERENCE", "Save up to 12 preferred trucks.");
            for (Object truck : (List<?>) value) {
                UUID id = preferenceId(truck);
                if (jdbc.sql("SELECT count(*) FROM sales.trucks WHERE id = :i AND customer_id = :c AND active").param("i", id).param("c", customer).query(Long.class).single() == 0)
                    throw new BusinessRuleException("PREFERENCE", "Choose one of your active trucks.");
            }
        }
        jdbc.sql("""
            INSERT INTO sales.portal_preferences(user_id, customer_id, preferences) VALUES (:u, :c, jsonb_build_object(CAST(:k AS text), CAST(:v AS jsonb)))
            ON CONFLICT (user_id) DO UPDATE SET customer_id = EXCLUDED.customer_id,
              preferences = CASE WHEN sales.portal_preferences.customer_id = EXCLUDED.customer_id THEN sales.portal_preferences.preferences ELSE '{}'::jsonb END || EXCLUDED.preferences,
              updated_at = now()
            """).param("u", access.user().id()).param("c", customer).param("k", key).param("v", json.write(value)).update();
        return preferences();
    }

    private UUID preferenceId(Object value) {
        try { return UUID.fromString(String.valueOf(value)); }
        catch (IllegalArgumentException ex) { throw new BusinessRuleException("PREFERENCE", "Choose a valid saved item."); }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> activity() {
        return jdbc.sql("""
            SELECT 'event-' || e.id AS id, e.order_id, o.order_no, e.kind, e.at, e.note, e.actor_name
            FROM sales.order_events e JOIN sales.orders o ON o.id = e.order_id
            WHERE o.customer_id = :c AND e.kind <> 'CHANGED'
              AND (o.created_by = :u OR (:owner AND (o.status <> 'DRAFT' OR o.review_status IS NOT NULL)))
            ORDER BY e.at DESC, e.id DESC LIMIT 60
            """).param("c", access.portalCustomer()).param("u", access.user().id()).param("owner", !access.isRetailer())
                .query().listOfRows();
    }

    @Transactional(readOnly = true)
    public List<Sales.SlipView> trucks() {
        return jdbc.sql(LoadingService.SLIP_SELECT + """
            WHERE o.customer_id = :c AND l.status <> 'CANCELLED' AND (NOT :retailer OR o.created_by = :u)
              AND (o.status IN ('CONFIRMED','LOADING','DISPATCHED') OR o.delivered_at >= now() - interval '3 days')
            ORDER BY coalesce(l.dispatched_at, l.weighed_in_at, l.created_at) DESC LIMIT 40
            """).param("c", access.portalCustomer()).param("retailer", access.isRetailer()).param("u", access.user().id())
                .query(Sales.SlipView.class).list();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> insights() {
        access.requireOwner("see the account's insights");
        UUID c = access.portalCustomer();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("products", jdbc.sql("""
            SELECT l.sku, max(l.description) AS name, sum(l.tonnes) AS tonnes, sum(l.net) AS value, count(DISTINCT o.id) AS orders
            FROM sales.order_lines l JOIN sales.orders o ON o.id = l.order_id
            WHERE o.customer_id = :c AND o.status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED') AND l.kind = 'PRODUCT'
              AND coalesce(o.scheduled_date, o.requested_date) >= date_trunc('month', CURRENT_DATE) - interval '5 months'
              AND coalesce(o.scheduled_date, o.requested_date) < date_trunc('month', CURRENT_DATE) + interval '1 month'
            GROUP BY l.sku ORDER BY sum(l.net) DESC
            """).param("c", c).query().listOfRows());
        return result;
    }

    @Transactional(readOnly = true)
    public List<Sales.OrderView> productOrders(String sku) {
        access.requireOwner("see the account's insights");
        return jdbc.sql(OrderService.SELECT + """
            WHERE o.customer_id = :c AND o.status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED')
              AND coalesce(o.scheduled_date, o.requested_date) >= date_trunc('month', CURRENT_DATE) - interval '5 months'
              AND coalesce(o.scheduled_date, o.requested_date) < date_trunc('month', CURRENT_DATE) + interval '1 month'
              AND EXISTS (SELECT 1 FROM sales.order_lines l WHERE l.order_id = o.id AND l.sku = :sku AND l.kind = 'PRODUCT')
            ORDER BY o.created_at DESC LIMIT 50
            """).param("c", access.portalCustomer()).param("sku", sku).query(Sales.OrderView.class).list();
    }

    @RestController
    @RequestMapping("/api/v1/portal")
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public static class Controller {
        private final PortalExperience service;
        public Controller(PortalExperience service) { this.service = service; }
        @GetMapping("/preferences") public Map<String,Object> preferences() { return service.preferences(); }
        @PutMapping("/preferences/{key}") public Map<String,Object> preference(@PathVariable String key, @RequestBody Map<String,Object> body) {
            if (!body.containsKey("value")) throw new BusinessRuleException("PREFERENCE", "A value is required.");
            return service.preference(key, body.get("value"));
        }
        @GetMapping("/activity") public List<Map<String,Object>> activity() { return service.activity(); }
        @GetMapping("/tracking") public List<Sales.SlipView> trucks() { return service.trucks(); }
        @GetMapping("/insights/product") public List<Sales.OrderView> productOrders(@RequestParam String sku) { return service.productOrders(sku); }
        @GetMapping("/insights") public Map<String,Object> insights() { return service.insights(); }
    }
}
