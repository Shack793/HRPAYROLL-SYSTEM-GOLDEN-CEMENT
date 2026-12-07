package com.pms.finance.sales.internal;

import com.pms.finance.sales.internal.Sales.Check;
import com.pms.finance.sales.internal.Sales.LineView;
import com.pms.finance.sales.internal.Sales.OrderView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finished cement as sales sees it, read from the warehouse's stock records (nothing here moves stock):
 * what is in the store, what approved orders still have to collect ("promised"), what orders waiting for
 * approval need ("waiting"), and what is free for new orders. An order takes its cement out of the free
 * stock the moment it is placed; the store itself goes down only as trucks leave. Bags for bagged
 * cement, tonnes for bulk.
 */
@Component
public class StockPosition {

    /** Orders that have been approved and haven't left yet: their cement is spoken for. */
    static final List<String> PROMISED = List.of("APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING");

    public record Line(String sku, String name, String uom, BigDecimal inStore, BigDecimal promised, BigDecimal free, BigDecimal waiting,
                BigDecimal reorderLevel, String level) {
    }

    private final JdbcClient jdbc;

    StockPosition(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Every finished cement product. */
    List<Line> all() {
        return new ArrayList<>(bySku(null).values());
    }

    /**
     * By product. For the order being decided ({@code except}) the figures leave it out, and count only the
     * waiting orders sent before it: first come, first served. An order counts what it hasn't collected yet:
     * what it ordered less what its trucks have taken.
     */
    Map<String, Line> bySku(UUID except) {
        Map<String, Line> out = new LinkedHashMap<>();
        jdbc.sql("""
                WITH ordered AS (
                  SELECT o.id AS order_id, o.status, l.sku, sum(CASE WHEN i.uom = 'TONNE' THEN l.tonnes ELSE l.quantity END) AS qty
                  FROM sales.orders o
                  JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
                  JOIN inventory.items i ON i.sku = l.sku
                  WHERE o.status IN ('SUBMITTED', :promised) AND (CAST(:except AS uuid) IS NULL OR o.id <> :except)
                    -- for the order being decided, only the waiting orders ahead of it in the queue
                    AND (CAST(:except AS uuid) IS NULL OR o.status <> 'SUBMITTED' OR o.submitted_at <
                         coalesce((SELECT e.submitted_at FROM sales.orders e WHERE e.id = :except), 'infinity'))
                  GROUP BY o.id, o.status, l.sku
                ), taken AS (
                  SELECT s.order_id, s.sku,
                         sum(CASE WHEN s.uom = 'TONNE' THEN coalesce(s.net_kg / 1000, s.quantity) ELSE coalesce(s.bags_loaded, s.quantity) END) AS qty
                  FROM sales.loading_slips s WHERE s.status = 'DISPATCHED' GROUP BY s.order_id, s.sku
                ), still AS (
                  SELECT d.sku, d.status, greatest(d.qty - coalesce(t.qty, 0), 0) AS qty
                  FROM ordered d LEFT JOIN taken t ON t.order_id = d.order_id AND t.sku = d.sku
                )
                SELECT i.sku, i.name, i.uom, i.reorder_level, coalesce(b.quantity, 0) AS in_store,
                       coalesce((SELECT sum(x.qty) FROM still x WHERE x.sku = i.sku AND x.status <> 'SUBMITTED'), 0) AS promised,
                       coalesce((SELECT sum(x.qty) FROM still x WHERE x.sku = i.sku AND x.status = 'SUBMITTED'), 0) AS waiting
                FROM inventory.items i
                LEFT JOIN inventory.balances b ON b.item_id = i.id AND b.location = 'FINISHED_GOODS'
                WHERE i.kind = 'FINISHED_GOOD' AND i.active
                ORDER BY i.name
                """).param("promised", PROMISED).param("except", except).query().listOfRows().forEach(r -> {
            BigDecimal inStore = (BigDecimal) r.get("in_store");
            BigDecimal promised = (BigDecimal) r.get("promised");
            BigDecimal waiting = (BigDecimal) r.get("waiting");
            BigDecimal free = inStore.subtract(promised).subtract(waiting);
            BigDecimal reorder = (BigDecimal) r.get("reorder_level");
            String level = free.signum() <= 0 ? "OUT" : reorder != null && free.compareTo(reorder) < 0 ? "LOW" : "OK";
            out.put((String) r.get("sku"), new Line((String) r.get("sku"), (String) r.get("name"), (String) r.get("uom"), inStore, promised,
                    free, waiting, reorder, level));
        });
        return out;
    }

    /**
     * What a distributor sees for a product: in stock, limited, or made to order. Never the quantities.
     * Empty when the product isn't kept in the store.
     */
    Map<String, String> availability() {
        Map<String, String> out = new LinkedHashMap<>();
        bySku(null).forEach((sku, l) -> out.put(sku, switch (l.level()) {
            case "OUT" -> "MADE_TO_ORDER";
            case "LOW" -> "LIMITED";
            default -> "AVAILABLE";
        }));
        return out;
    }

    /** One check per product on an order waiting for approval: is there enough free cement for it? */
    List<Check> checks(OrderView o, List<LineView> lines) {
        Map<String, BigDecimal> need = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Line> stock = bySku(o.id());
        for (LineView l : lines) {
            Line s = stock.get(l.sku());
            if (!"PRODUCT".equals(l.kind()) || s == null) {
                continue;
            }
            need.merge(l.sku(), "TONNE".equals(s.uom()) ? l.tonnes() : l.quantity(), BigDecimal::add);
            names.put(l.sku(), l.description());
        }
        List<Check> out = new ArrayList<>();
        boolean several = need.size() > 1;
        need.forEach((sku, qty) -> {
            Line s = stock.get(sku);
            String who = several ? names.get(sku) + ": " : "";
            String store = " The store has " + amount(s.inStore(), s.uom()) + ", of which " + amount(s.promised(), s.uom())
                    + " are set aside for approved orders"
                    + (s.waiting().signum() > 0 ? " and " + amount(s.waiting(), s.uom()) + " for orders sent before this one" : "") + ".";
            if (qty.compareTo(s.free()) <= 0) {
                out.add(new Check("stock-" + sku, "ok", who + "Enough stock. This order needs " + amount(qty, s.uom()) + " and "
                        + amount(s.free(), s.uom()) + " are free." + store));
            } else {
                String free = s.free().signum() > 0 ? "only " + amount(s.free(), s.uom()) + " are free." : "no stock is free.";
                out.add(new Check("stock-" + sku, "warn", who + "Not enough stock. This order needs " + amount(qty, s.uom()) + " but " + free + store
                        + " The plant must make " + amount(qty.subtract(s.free().max(BigDecimal.ZERO)), s.uom()) + " more before this order can load."));
            }
        });
        return out;
    }

    static String amount(BigDecimal qty, String uom) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.UK);
        boolean tonnes = "TONNE".equals(uom);
        f.setMaximumFractionDigits(tonnes ? 1 : 0);
        String n = f.format(qty.setScale(tonnes ? 1 : 0, RoundingMode.HALF_UP));
        return tonnes ? n + " t" : n + (qty.compareTo(BigDecimal.ONE) == 0 ? " bag" : " bags");
    }
}
