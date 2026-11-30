package com.pms.finance.inventory.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.sales.SalesEvents;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Finished goods leave the store when sales dispatches a truck: the bags loaded, or for bulk the net
 * weight from the weighbridge. Posted once per loading slip. A dispatch from before a product's opening
 * stock count is already reflected in that count and is skipped. If the store shows less than went out,
 * the balance goes below zero and the overview asks for the missing production output.
 */
@Component
class DispatchListener {

    private static final Logger log = LoggerFactory.getLogger(DispatchListener.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Dispatch from the weighbridge");

    private final JdbcClient jdbc;
    private final StockLedger ledger;

    DispatchListener(JdbcClient jdbc, StockLedger ledger) {
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    @ApplicationModuleListener
    void on(SalesEvents.LoadingSlipChanged e) {
        if (!"DISPATCHED".equals(e.status()) || SeedFlag.active() || ledger.posted("LOADING_SLIP", e.slipId(), "DISPATCH")) {
            return;
        }
        Map<String, Object> slip = jdbc.sql("""
                SELECT l.slip_no, l.sku, l.uom, l.quantity, l.bags_loaded, l.net_kg, l.dispatched_at, o.order_no, c.name AS customer_name
                FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id JOIN customers.customers c ON c.id = o.customer_id
                WHERE l.id = :id AND l.status = 'DISPATCHED'
                """).param("id", e.slipId()).query().listOfRows().stream().findFirst().orElse(null);
        if (slip == null) {
            return;
        }
        InventoryApi.Item item = ledger.finishedGood((String) slip.get("sku")).orElseGet(() -> create((String) slip.get("sku"), (String) slip.get("uom")));
        if (item == null) {
            log.warn("Loading slip {} has product {}, which isn't a finished good: no stock posted", slip.get("slip_no"), slip.get("sku"));
            return;
        }
        OffsetDateTime at = slip.get("dispatched_at") instanceof java.sql.Timestamp t
                ? t.toInstant().atOffset(java.time.ZoneOffset.UTC) : e.occurredAt();
        OffsetDateTime opened = jdbc.sql("""
                SELECT min(occurred_at) FROM inventory.movements WHERE item_id = :i AND location = 'FINISHED_GOODS' AND kind = 'OPENING'
                """).param("i", item.id()).query(OffsetDateTime.class).optional().orElse(null);
        if (opened != null && at.isBefore(opened)) {
            return;
        }
        BigDecimal qty = "TONNE".equals(item.uom())
                ? StockLedger.tonnes((BigDecimal) Optional.ofNullable(slip.get("net_kg")).orElse(BigDecimal.ZERO))
                : (BigDecimal) Optional.ofNullable(slip.get("bags_loaded")).orElse(slip.get("quantity"));
        if (qty == null || qty.signum() <= 0) {
            return;
        }
        CurrentUserProvider.runAs(ACTOR, () -> ledger.post(new Posting("DISPATCH", "LOADING_SLIP", e.slipId(), (String) slip.get("slip_no"), at,
                "Order " + slip.get("order_no") + " to " + slip.get("customer_name"),
                List.of(new Posting.Line(item.id(), InventoryApi.FINISHED_GOODS, qty.negate())))));
    }

    /** A product sold before it was set up in the store: set it up from the price list so the dispatch is never lost. */
    private InventoryApi.Item create(String sku, String uom) {
        Map<String, Object> p = jdbc.sql("SELECT name, category, kg_per_unit FROM pricing.products WHERE sku = :s").param("s", sku)
                .query().listOfRows().stream().findFirst().orElse(null);
        if (p == null || !String.valueOf(p.get("category")).startsWith("CEMENT") || !sku.matches("^[A-Z0-9][A-Z0-9.-]{1,39}$")) {
            return null;
        }
        boolean bulk = "TONNE".equals(uom);
        jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit)
                VALUES (:id, :code, :name, 'FINISHED_GOOD', :uom, :sku, :kg) ON CONFLICT DO NOTHING
                """).param("id", Ids.newId()).param("code", sku).param("name", p.get("name")).param("uom", bulk ? "TONNE" : "BAG")
                .param("sku", sku).param("kg", bulk ? null : p.get("kg_per_unit")).update();
        return ledger.finishedGood(sku).orElse(null);
    }
}
