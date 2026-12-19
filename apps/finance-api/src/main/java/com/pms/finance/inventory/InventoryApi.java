package com.pms.finance.inventory;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Stock for the other plant modules. Every posting runs in the caller's transaction and is idempotent per source. */
public interface InventoryApi {

    String RAW_MATERIALS = "RAW_MATERIALS";
    String PRODUCTION = "PRODUCTION";
    String FINISHED_GOODS = "FINISHED_GOODS";
    String STORES = "STORES";

    Optional<Item> item(UUID id);

    Optional<Item> item(String code);

    /** The finished good sold as {@code sku}. */
    Optional<Item> finishedGood(String sku);
    /**
     * The finished good sold as {@code sku}, set up from the price list the first time a truck carries it
     * (bags for bagged cement, tonnes for bulk). Empty when the product isn't cement.
     */
    Optional<Item> finishedGoodFor(String sku, String uom);

    /** The active raw materials, by name: what a company truck can be booked to collect. */
    List<Item> rawMaterials();

    List<Item> purchasable();

    List<Shortage> belowReorder(int limit);

    List<StockLine> purchasableStock();

    BigDecimal balance(UUID itemId, String location);

    /** Raw material received through a completed weighbridge ticket, into the warehouse. */
    void receive(UUID ticketId, String ticketNo, UUID itemId, BigDecimal tonnes, OffsetDateTime at, String note);

    /** An approved correction to such a receipt: the difference in tonnes, up or down. */
    void correctReceipt(UUID correctionId, String ticketNo, UUID itemId, BigDecimal tonnesDifference, String note);

    /**
     * Production postings (ISSUE, RETURN, CONSUMPTION, LOSS, OUTPUT), all lines in one go. {@code sourceId}
     * identifies the production transaction, so the same posting is never made twice.
     */
    void post(Posting posting);

    record Item(UUID id, String code, String name, String kind, String uom, String sku, BigDecimal kgPerUnit, boolean active) {
    }

    record StockLine(UUID id, String code, String name, String kind, String uom, boolean critical, BigDecimal onHand, BigDecimal inProduction,
                     BigDecimal reorderLevel, boolean belowReorder) {
    }

    record Shortage(UUID id, String code, String name, String kind, String uom, BigDecimal onHand, BigDecimal reorderLevel) {
    }

    record Posting(String kind, String sourceType, UUID sourceId, String sourceRef, OffsetDateTime at, String note, List<Line> lines) {

        public record Line(UUID itemId, String location, BigDecimal quantity) {
        }
    }
}
