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
 *
 * <p>Production counts toward stock while it is in progress: what an in-progress production order still has to
 * make (planned less output so far) can cover an order collecting on or after the day it is planned for. Output
 * goes into the store as it is recorded, so it moves from "in production" to "in the store" without being counted
 * twice. Planned production that hasn't started is shown but never counted.
 */
public interface StockPosition {

    /** Plenty free. */
    String IN_STOCK = "IN_STOCK";
    /** Free stock is below the product's reorder level (30 t when none is set). */
    String LIMITED = "LIMITED";
    /** Nothing free: every unit on hand is held by approved orders, and nothing is in production. */
    String OUT = "OUT";
    /** Nothing free now, but production in progress is making more. */
    String IN_PRODUCTION = "IN_PRODUCTION";

    /** Every finished product the store tracks, by name. */
    List<Stock> all();

    /** One product; with {@code excludingOrder}, what that order itself holds counts as free for it. */
    Optional<Stock> forSku(String sku, UUID excludingOrder);

    /** The orders holding a product's stock, oldest scheduled first. */
    List<Hold> holds(String sku);

    /** Production still to come for a product: in progress first (counted toward stock), then planned, by date. */
    List<Run> production(String sku);

    /**
     * Quantities are in the store's unit for the product (bags or tonnes); the tonnes figures are the same
     * amounts in tonnes. {@code free} is below zero when orders hold more than the store has. {@code inProduction} is
     * what production in progress still has to make, the earliest of it planned for {@code nextDue}; {@code planned}
     * is production not started yet.
     */
    record Stock(String sku, String name, String uom, BigDecimal kgPerUnit, BigDecimal onHand, BigDecimal held, BigDecimal free,
                 BigDecimal onHandTonnes, BigDecimal heldTonnes, BigDecimal freeTonnes, BigDecimal reorderLevel, String level,
                 BigDecimal inProduction, BigDecimal inProductionTonnes, LocalDate nextDue, BigDecimal planned, BigDecimal plannedTonnes) {
    }

    /** A production order still to deliver: {@code remaining} is planned less output so far, in the store's unit. */
    record Run(UUID id, String prodNo, String status, LocalDate plannedFor, BigDecimal remaining, BigDecimal remainingTonnes) {

        /** In progress: counted toward stock for orders collecting on or after {@code plannedFor}. */
        public boolean counts() {
            return "IN_PROGRESS".equals(status);
        }
    }

    record Hold(UUID orderId, String orderNo, String customerName, String status, LocalDate scheduledDate, BigDecimal quantity,
                BigDecimal tonnes) {
    }
}
