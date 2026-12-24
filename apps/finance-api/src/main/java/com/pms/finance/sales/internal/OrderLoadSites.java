package com.pms.finance.sales.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where each truck on a delivery order goes: all to one site, or each to its own site on the distributor's account. Before the
 * loading slips exist the plan lives here; each slip then carries its own site.
 */
@Service
@Transactional
public class OrderLoadSites {
    @io.swagger.v3.oas.annotations.media.Schema(name = "OrderLoadSite")
    public record LoadSite(String sku, int loadIndex, UUID siteId, String siteName) {
        public LoadSite(String sku, int loadIndex, UUID siteId) {
            this(sku, loadIndex, siteId, null);
        }
    }

    private final JdbcClient db;

    public OrderLoadSites(JdbcClient db) {
        this.db = db;
    }

    @Transactional(readOnly = true)
    public List<LoadSite> get(UUID order) {
        return db.sql("""
                SELECT d.sku, d.load_index, d.site_id, s.name AS site_name FROM sales.order_load_sites d
                JOIN sales.delivery_sites s ON s.id = d.site_id WHERE d.order_id = :o ORDER BY d.sku, d.load_index
                """)
                .param("o", order).query(LoadSite.class).list();
    }

    /** The sites chosen for particular trucks, keyed "sku:loadIndex"; each belongs to a truck on the order, once. */
    static Map<String, UUID> chosen(List<LoadSite> requested, Map<String, Integer> counts) {
        Map<String, UUID> out = new HashMap<>();
        for (LoadSite s : requested == null ? List.<LoadSite>of() : requested) {
            if (s == null || s.sku() == null || s.siteId() == null) {
                throw new BusinessRuleException("SITE_REQUIRED", "Choose where each truck delivers.");
            }
            Integer n = counts.get(s.sku());
            if (n == null || s.loadIndex() < 1 || s.loadIndex() > n) {
                throw new BusinessRuleException("TRUCK_LOAD", "Each site must belong to a truck on this order.");
            }
            if (out.put(s.sku() + ":" + s.loadIndex(), s.siteId()) != null) {
                throw new BusinessRuleException("DUPLICATE_LOAD", "Choose one site per truck.");
            }
        }
        return out;
    }

    /** Every truckload with its site: the ones chosen, and the rest at the order's site. */
    static List<LoadSite> resolve(List<LoadSite> requested, Map<String, Integer> counts, UUID fallback) {
        Map<String, UUID> chosen = chosen(requested, counts);
        List<LoadSite> out = new ArrayList<>();
        counts.forEach((sku, n) -> {
            for (int i = 1; i <= n; i++) {
                UUID site = chosen.getOrDefault(sku + ":" + i, fallback);
                if (site == null) throw new BusinessRuleException("SITE_REQUIRED", "Choose where each truck delivers.");
                out.add(new LoadSite(sku, i, site));
            }
        });
        return out;
    }

    /** The first truck's site, when only per-truck sites were sent. */
    static UUID first(List<LoadSite> sites) {
        return sites == null ? null : sites.stream().filter(s -> s != null && s.siteId() != null && s.loadIndex() == 1)
                .map(LoadSite::siteId).findFirst()
                .orElse(sites.stream().filter(s -> s != null && s.siteId() != null).map(LoadSite::siteId).findFirst().orElse(null));
    }

    /** Kept for a delivery order; a pickup order has none. */
    void save(UUID order, String collection, List<LoadSite> sites) {
        db.sql("DELETE FROM sales.order_load_sites WHERE order_id = :o").param("o", order).update();
        if (!"DELIVERY".equals(collection)) return;
        for (LoadSite s : sites) {
            db.sql("INSERT INTO sales.order_load_sites (order_id, sku, load_index, site_id) VALUES (:o, :sku, :n, :s)")
                    .param("o", order).param("sku", s.sku()).param("n", s.loadIndex()).param("s", s.siteId()).update();
        }
    }

    /** The site planned for one truckload, or the order's. */
    UUID siteFor(UUID order, String sku, int loadIndex, UUID fallback) {
        return db.sql("SELECT site_id FROM sales.order_load_sites WHERE order_id = :o AND sku = :sku AND load_index = :n")
                .param("o", order).param("sku", sku).param("n", loadIndex).query(UUID.class).optional().orElse(fallback);
    }
}
