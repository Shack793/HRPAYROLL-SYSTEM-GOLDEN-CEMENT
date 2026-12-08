package com.pms.finance.integration.internal;

import com.pms.finance.pricing.PricingApi;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/** Products from the Products module: finance keeps the reference it needs for pricing and tax. */
@Component
public class ProductSync {

    private final PricingApi pricing;

    public ProductSync(PricingApi pricing) {
        this.pricing = pricing;
    }

    public PricingApi.Product upsert(String sku, ProductMessage m) {
        return pricing.upsertProduct(new PricingApi.ProductUpsert(sku, m.name(), m.category(), m.baseUom(), m.kgPerUnit(),
                m.taxCode(), m.active(), "PRODUCTS"));
    }

    /**
     * @param category CEMENT_BAGGED, CEMENT_BULK, SERVICE or OTHER
     * @param baseUom  BAG, TONNE, KG, TRIP or EACH
     */
    public record ProductMessage(String name, String category, String baseUom, BigDecimal kgPerUnit, String taxCode,
                                 Boolean active) {
    }
}
