package com.pms.finance.inventory.internal;

import com.pms.finance.sales.StockPosition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Free finished cement for sales: on hand in the store less what approved orders hold.
 *
 * <p>An order holds stock from approval (APPROVED, CREDIT_HOLD, CONFIRMED, LOADING) until its trucks leave. Once
 * loading slips exist, the order holds what its slips still have to take: a slip being loaded or waiting, and a
 * dispatched slip until its stock movement is posted (posting follows the dispatch within moments; a dispatch the
 * store skips, from before a product's opening count, stops holding after a quarter of an hour). Before any slip
 * exists, the order's lines hold. Holds are counted in tonnes, so bagged and bulk lines compare with the store's
 * unit for the product.
 *
 * <p>A product counts as tracked once the store has recorded it: an opening count, production output, a count or an
 * adjustment. One the store has only seen leave (set up by a dispatch, never counted) has no position: its balance is
 * just the dispatches and says nothing about what is really there.
 *
 * <p>Production still to come is what open production orders have yet to make: planned tonnes less the output already
 * recorded, which is in the store by then. In-progress orders count toward stock (sales decides by date which orders
 * they cover); planned ones that haven't started are reported apart and never counted.
 */
@Service
@Transactional(readOnly = true)
class SalesStockPosition implements StockPosition {

    private static final BigDecimal THOUSAND = new BigDecimal("1000");
    /** When a product has no reorder level, less than this many tonnes free counts as limited. */
    private static final BigDecimal LIMITED_TONNES = new BigDecimal("30");

    /** One row per order and product still holding stock. */
    static final String HOLDS = """
            WITH lines AS (
              SELECT order_id, sku, sum(tonnes) AS tonnes FROM sales.order_lines WHERE kind = 'PRODUCT' GROUP BY order_id, sku
            ),
            slips AS (
              SELECT l.order_id, l.sku,
                     coalesce(sum(l.tonnes) FILTER (WHERE l.status IN ('ISSUED','WEIGHED_IN','LOADED','HELD')
                        OR (l.status = 'DISPATCHED' AND l.dispatched_at > now() - interval '15 minutes'
                            AND NOT EXISTS (SELECT 1 FROM inventory.movements m
                                            WHERE m.source_type = 'LOADING_SLIP' AND m.source_id = l.id AND m.kind = 'DISPATCH'))), 0) AS open_tonnes
              FROM sales.loading_slips l WHERE l.status <> 'CANCELLED' GROUP BY l.order_id, l.sku
            ),
            holds AS (
              SELECT o.id AS order_id, o.order_no, c.name AS customer_name, o.status, coalesce(o.scheduled_date, o.requested_date) AS day,
                     li.sku,
                     CASE WHEN s.order_id IS NOT NULL THEN s.open_tonnes WHEN o.status = 'DISPATCHED' THEN 0 ELSE li.tonnes END AS tonnes
              FROM sales.orders o
              JOIN customers.customers c ON c.id = o.customer_id
              JOIN lines li ON li.order_id = o.id
              LEFT JOIN slips s ON s.order_id = o.id AND s.sku = li.sku
              WHERE o.status IN ('APPROVED','CREDIT_HOLD','CONFIRMED','LOADING','DISPATCHED')
            )
            """;

    /** What open production orders still have to make, per finished good: in progress, planned and the earliest due day. */
    static final String PRODUCTION = """
            SELECT p.item_id,
                   sum(p.planned_tonnes - p.output_tonnes) FILTER (WHERE p.status = 'IN_PROGRESS') AS in_production_tonnes,
                   min(p.planned_for) FILTER (WHERE p.status = 'IN_PROGRESS') AS next_due,
                   sum(p.planned_tonnes - p.output_tonnes) FILTER (WHERE p.status = 'PLANNED') AS planned_tonnes
            FROM production.orders p
            WHERE p.status IN ('PLANNED','IN_PROGRESS') AND p.planned_tonnes > p.output_tonnes
            GROUP BY p.item_id
            """;

    private final JdbcClient jdbc;

    SalesStockPosition(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Stock> all() {
        return stock(null, null);
    }

    @Override
    public Optional<Stock> forSku(String sku, UUID excludingOrder) {
        if (sku == null || sku.isBlank()) {
            return Optional.empty();
        }
        return stock(sku.strip(), excludingOrder).stream().findFirst();
    }

    @Override
    public List<Hold> holds(String sku) {
        return jdbc.sql(HOLDS + """
                SELECT h.order_id, h.order_no, h.customer_name, h.status, h.day, h.tonnes, i.uom, i.kg_per_unit
                FROM holds h JOIN inventory.items i ON i.sku = h.sku AND i.kind = 'FINISHED_GOOD'
                WHERE h.sku = :sku AND h.tonnes > 0
                ORDER BY h.day NULLS LAST, h.order_no
                """).param("sku", sku).query().listOfRows().stream()
                .map(r -> {
                    BigDecimal tonnes = (BigDecimal) r.get("tonnes");
                    return new Hold((UUID) r.get("order_id"), (String) r.get("order_no"), (String) r.get("customer_name"),
                            (String) r.get("status"), day(r.get("day")), units(tonnes, (String) r.get("uom"), (BigDecimal) r.get("kg_per_unit")), tonnes);
                }).toList();
    }

    @Override
    public List<Run> production(String sku) {
        return jdbc.sql("""
                SELECT p.id, p.prod_no, p.status, p.planned_for, p.planned_tonnes - p.output_tonnes AS remaining_tonnes, i.uom, i.kg_per_unit
                FROM production.orders p JOIN inventory.items i ON i.id = p.item_id
                WHERE i.sku = :sku AND i.kind = 'FINISHED_GOOD' AND p.status IN ('PLANNED','IN_PROGRESS')
                  AND p.planned_tonnes > p.output_tonnes
                ORDER BY p.status = 'PLANNED', p.planned_for, p.prod_no
                """).param("sku", sku).query().listOfRows().stream()
                .map(r -> {
                    BigDecimal tonnes = ((BigDecimal) r.get("remaining_tonnes")).setScale(3, RoundingMode.HALF_UP);
                    return new Run((UUID) r.get("id"), (String) r.get("prod_no"), (String) r.get("status"), day(r.get("planned_for")),
                            plain(units(tonnes, (String) r.get("uom"), (BigDecimal) r.get("kg_per_unit"))), plain(tonnes));
                }).toList();
    }

    private List<Stock> stock(String sku, UUID excludingOrder) {
        List<Map<String, Object>> rows = jdbc.sql(HOLDS + """
                SELECT i.sku, i.name, i.uom, i.kg_per_unit, i.reorder_level, coalesce(b.quantity, 0) AS on_hand,
                       coalesce((SELECT sum(h.tonnes) FROM holds h
                                 WHERE h.sku = i.sku AND (CAST(:ex AS uuid) IS NULL OR h.order_id <> :ex)), 0) AS held_tonnes,
                       coalesce(pr.in_production_tonnes, 0) AS in_production_tonnes, pr.next_due,
                       coalesce(pr.planned_tonnes, 0) AS planned_tonnes
                FROM inventory.items i
                LEFT JOIN inventory.balances b ON b.item_id = i.id AND b.location = 'FINISHED_GOODS'
                LEFT JOIN (""" + PRODUCTION + """
                ) pr ON pr.item_id = i.id
                WHERE i.kind = 'FINISHED_GOOD' AND i.active AND (CAST(:sku AS text) IS NULL OR i.sku = :sku)
                  AND EXISTS (SELECT 1 FROM inventory.movements m
                              WHERE m.item_id = i.id AND m.location = 'FINISHED_GOODS' AND m.kind <> 'DISPATCH')
                ORDER BY i.name
                """).param("ex", excludingOrder).param("sku", sku).query().listOfRows();
        return rows.stream().map(SalesStockPosition::position).toList();
    }

    private static Stock position(Map<String, Object> r) {
        String uom = (String) r.get("uom");
        BigDecimal kg = (BigDecimal) r.get("kg_per_unit");
        BigDecimal onHand = (BigDecimal) r.get("on_hand");
        BigDecimal heldTonnes = ((BigDecimal) r.get("held_tonnes")).setScale(3, RoundingMode.HALF_UP);
        BigDecimal onHandTonnes = tonnes(onHand, uom, kg);
        BigDecimal held = units(heldTonnes, uom, kg);
        BigDecimal free = onHand.subtract(held);
        BigDecimal freeTonnes = onHandTonnes.subtract(heldTonnes);
        BigDecimal reorder = (BigDecimal) r.get("reorder_level");
        BigDecimal limit = reorder != null && reorder.signum() > 0 ? reorder : units(LIMITED_TONNES, uom, kg);
        BigDecimal producingTonnes = ((BigDecimal) r.get("in_production_tonnes")).setScale(3, RoundingMode.HALF_UP);
        BigDecimal producing = units(producingTonnes, uom, kg);
        BigDecimal plannedTonnes = ((BigDecimal) r.get("planned_tonnes")).setScale(3, RoundingMode.HALF_UP);
        String level = free.signum() <= 0 ? (producing.signum() > 0 ? IN_PRODUCTION : OUT) : free.compareTo(limit) < 0 ? LIMITED : IN_STOCK;
        return new Stock((String) r.get("sku"), (String) r.get("name"), uom, kg, plain(onHand), plain(held), plain(free),
                plain(onHandTonnes), plain(heldTonnes), plain(freeTonnes), reorder == null ? null : plain(reorder), level,
                plain(producing), plain(producingTonnes), day(r.get("next_due")), plain(units(plannedTonnes, uom, kg)), plain(plannedTonnes));
    }

    /** Tonnes from the store's unit: bags carry their weight; a tonne product is already in tonnes. */
    static BigDecimal tonnes(BigDecimal quantity, String uom, BigDecimal kgPerUnit) {
        if ("TONNE".equals(uom) || kgPerUnit == null) {
            return quantity.setScale(3, RoundingMode.HALF_UP);
        }
        return quantity.multiply(kgPerUnit).divide(THOUSAND, 3, RoundingMode.HALF_UP);
    }

    /** The store's unit from tonnes: whole bags for a bagged product. */
    static BigDecimal units(BigDecimal tonnes, String uom, BigDecimal kgPerUnit) {
        if ("TONNE".equals(uom) || kgPerUnit == null) {
            return tonnes.setScale(3, RoundingMode.HALF_UP);
        }
        return tonnes.multiply(THOUSAND).divide(kgPerUnit, 0, RoundingMode.HALF_UP);
    }

    private static BigDecimal plain(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static LocalDate day(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) v;
    }
}
