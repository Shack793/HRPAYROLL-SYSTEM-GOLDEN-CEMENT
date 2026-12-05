package com.pms.finance.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Finished cement as sales sees it: what the store has, what approved orders already hold, and what is
 * free to promise. Implemented by the inventory module, which keeps the stock; sales only reads it, so
 * sales never depends on inventory.
 *
 * <p>An order holds its cement from the manager's approval until its trucks leave: loading slips that
 * haven't been dispatched yet, or the order's lines before any slip exists. Products the store doesn't
 * track (never counted in or produced, only seen leaving) have no position.
 */
public interface StockPosition {

    /** Plenty free. */
    String IN_STOCK = "IN_STOCK";
    /** Free stock is below the product's reorder level (30 t when none is set). */
    String LIMITED = "LIMITED";
    /** Nothing free: every unit on hand is held by approved orders. */
    String OUT = "OUT";

    /** Every finished product the store tracks, by name. */
    List<Stock> all();

    /** One product; with {@code excludingOrder}, what that order itself holds counts as free for it. */
    Optional<Stock> forSku(String sku, UUID excludingOrder);

    /** The orders holding a product's stock, oldest scheduled first. */
    List<Hold> holds(String sku);

    /**
     * Quantities are in the store's unit for the product (bags or tonnes); the tonnes figures are the same
     * amounts in tonnes. {@code free} is below zero when orders hold more than the store has.
     */
    record Stock(String sku, String name, String uom, BigDecimal kgPerUnit, BigDecimal onHand, BigDecimal held, BigDecimal free,
                 BigDecimal onHandTonnes, BigDecimal heldTonnes, BigDecimal freeTonnes, BigDecimal reorderLevel, String level) {
    }

    record Hold(UUID orderId, String orderNo, String customerName, String status, LocalDate scheduledDate, BigDecimal quantity,
                BigDecimal tonnes) {
    }
}
