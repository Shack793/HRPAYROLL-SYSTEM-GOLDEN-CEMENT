package com.pms.finance.costing;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface CostingApi {

    /** A month's production for one product. Replaces an earlier report with the same source reference. */
    UUID recordProduction(ProductionReport report);

    record ProductionReport(String period, String sku, BigDecimal tonnesProduced, String sourceRef, List<Input> inputs) {

        /** {@code type}: MATERIAL, ENERGY, PACKAGING, LABOUR or OVERHEAD. Amount in cedis. */
        public record Input(String type, String description, BigDecimal quantity, String uom, BigDecimal amount) {
        }
    }
}
