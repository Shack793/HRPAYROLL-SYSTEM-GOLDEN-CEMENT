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
 * Finished cement as sales sees it, read from the warehouse's stock records (nothing here moves stock): what is in the
 * store, what paid orders still have to collect ("set aside"), what is free for new orders, and what orders not yet paid
 * want. An order's cement is set aside only once the order is paid: paid in full, or approved on the distributor's credit
 * account, which is how an account order pays. Orders waiting for approval or for payment take nothing from the free
 * stock; whichever is paid first gets the cement. The store itself goes down only as trucks leave. Bags for bagged
 * cement, tonnes for bulk.
 */
@Component
public class StockPosition {

    /** Paid orders whose trucks haven't all left: their cement is set aside. */
    static final List<String> PAID = List.of("CONFIRMED", "LOADING");

    /** Approved orders still waiting for their money (APPROVED only for the moment before the payment check). */
    static final List<String> AWAITING_PAYMENT = List.of("APPROVED", "CREDIT_HOLD");

    /**
     * One product. {@code promised} is what paid orders still have to collect; {@code free} is the store less that;
     * {@code waiting} is what orders not yet paid want (waiting for approval plus waiting for payment), shown but not
     * taken off.
     */
    public record Line(String sku, String name, String uom, BigDecimal inStore, BigDecimal promised, BigDecimal free, BigDecimal waiting,
                BigDecimal awaitingApproval, BigDecimal awaitingPayment, BigDecimal reorderLevel, String level) {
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
     * By product, leaving one order out ({@code except}): the order being decided is measured against the rest. An order
     * counts what it hasn't collected yet: what it ordered less what its trucks have taken.
     */
    Map<String, Line> bySku(UUID except) {
        Map<String, Line> out = new LinkedHashMap<>();
        jdbc.sql("""
                WITH ordered AS (
                  SELECT o.id AS order_id, o.status, l.sku, sum(CASE WHEN i.uom = 'TONNE' THEN l.tonnes ELSE l.quantity END) AS qty
                  FROM sales.orders o
                  JOIN sales.order_lines l ON l.order_id = o.id AND l.kind = 'PRODUCT'
                  JOIN inventory.items i ON i.sku = l.sku
                  WHERE o.status IN ('SUBMITTED', :unpaid, :paid) AND (CAST(:except AS uuid) IS NULL OR o.id <> :except)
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
                       coalesce((SELECT sum(x.qty) FROM still x WHERE x.sku = i.sku AND x.status IN (:paid)), 0) AS paid,
                       coalesce((SELECT sum(x.qty) FROM still x WHERE x.sku = i.sku AND x.status = 'SUBMITTED'), 0) AS approval,
                       coalesce((SELECT sum(x.qty) FROM still x WHERE x.sku = i.sku AND x.status IN (:unpaid)), 0) AS payment
                FROM inventory.items i
                LEFT JOIN inventory.balances b ON b.item_id = i.id AND b.location = 'FINISHED_GOODS'
                WHERE i.kind = 'FINISHED_GOOD' AND i.active
                ORDER BY i.name
                """).param("paid", PAID).param("unpaid", AWAITING_PAYMENT).param("except", except).query().listOfRows().forEach(r -> {
            BigDecimal inStore = (BigDecimal) r.get("in_store");
            BigDecimal paid = (BigDecimal) r.get("paid");
            BigDecimal approval = (BigDecimal) r.get("approval");
            BigDecimal payment = (BigDecimal) r.get("payment");
            BigDecimal free = inStore.subtract(paid);
            BigDecimal reorder = (BigDecimal) r.get("reorder_level");
            String level = free.signum() <= 0 ? "OUT" : reorder != null && free.compareTo(reorder) < 0 ? "LOW" : "OK";
            out.put((String) r.get("sku"), new Line((String) r.get("sku"), (String) r.get("name"), (String) r.get("uom"), inStore, paid,
                    free, approval.add(payment), approval, payment, reorder, level));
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

    /** One check per product on an order: is there enough free cement for it once it is paid? */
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
                    + " are set aside for paid orders.";
            String others = s.waiting().signum() > 0 ? " Orders not paid yet want " + amount(s.waiting(), s.uom())
                    + ": cement is set aside only when an order is paid, so the first to pay gets it." : "";
            if (qty.compareTo(s.free()) <= 0) {
                out.add(new Check("stock-" + sku, "ok", who + "Enough stock. This order needs " + amount(qty, s.uom()) + " and "
                        + amount(s.free(), s.uom()) + " are free." + store + others));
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
