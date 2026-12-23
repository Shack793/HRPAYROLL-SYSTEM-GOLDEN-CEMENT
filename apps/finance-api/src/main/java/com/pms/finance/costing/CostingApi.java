package com.pms.finance.costing;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface CostingApi {

    /** A month's production for one product. Replaces an earlier report with the same source reference. */
    UUID recordProduction(ProductionReport report);

    /** Profit per bag and per tonne for cement, by product ("byProduct") and by customer ("byCustomer"), with "rebates" left out. */
    java.util.Map<String, Object> margins(java.time.LocalDate from, java.time.LocalDate to);

    record ProductionReport(String period, String sku, BigDecimal tonnesProduced, String sourceRef, List<Input> inputs) {

        /** {@code type}: MATERIAL, ENERGY, PACKAGING, LABOUR or OVERHEAD. Amount in cedis. */
        public record Input(String type, String description, BigDecimal quantity, String uom, BigDecimal amount) {
        }
    }

    /**
     * Undamaged cement back in the store from a customer, against an approved credit note: Dr finished goods, Cr cost of
     * sales, at the cost per tonne its invoice took off (the current standard cost if the invoice had none).
     */
    ReturnCost returnToStock(ReturnToStock r);

    record ReturnToStock(UUID creditNoteId, String creditNoteNo, UUID invoiceId, String invoiceNo, UUID customerId, String sku,
                         BigDecimal tonnes) {
    }

    /** {@code entryId} is null when nothing was posted (no cost known for the product). */
    record ReturnCost(BigDecimal costPerTonne, BigDecimal amount, UUID entryId) {
    }
}
