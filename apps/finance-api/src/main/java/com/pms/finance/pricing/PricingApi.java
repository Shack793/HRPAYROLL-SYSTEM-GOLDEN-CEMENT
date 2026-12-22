package com.pms.finance.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Prices, tax and product facts for billing and the other modules. */
public interface PricingApi {

    /** The price in force for this customer on {@code date}. Throws NO_PRICE when there is none. */
    Quote quote(UUID customerId, String sku, String uom, BigDecimal quantity, LocalDate date);

    Optional<Quote> tryQuote(UUID customerId, String sku, String uom, BigDecimal quantity, LocalDate date);

    /** Tax on a net amount under a tax code (components rounded half-up). */
    TaxResult tax(String taxCode, BigDecimal net);

    Optional<Product> product(String sku);

    List<Product> products();

    /**
     * Golden Cement's own withholding-tax exemption certificate in force on a day, if any. While one is valid, customers
     * don't withhold tax from Golden Cement.
     */
    Optional<WhtExemption> whtExemption(LocalDate on);

    record WhtExemption(UUID id, String certificateNo, LocalDate validFrom, LocalDate validTo) {
    }

    /** Tonnes in a quantity: 600 BAG of a 50 kg product is 30.000 t. */
    BigDecimal tonnes(String sku, BigDecimal quantity, String uom);

    /** Creates or updates a product reference (from the Products module or finance itself). */
    Product upsertProduct(ProductUpsert product);

    record ProductUpsert(String sku, String name, String category, String baseUom, BigDecimal kgPerUnit, String taxCode,
                         Boolean active, String source) {
    }

    record Quote(String sku, String uom, BigDecimal quantity, BigDecimal unitPrice, BigDecimal net, String taxCode,
                 UUID priceListId, String priceListCode, String revenueAccount, String description) {
    }

    record Product(String sku, String name, String category, String baseUom, BigDecimal kgPerUnit,
                   String revenuePurpose, String taxCode, boolean active, String source) {
    }

    record TaxLine(String component, BigDecimal rate, BigDecimal base, BigDecimal amount, String outputAccount,
                   String inputAccount) {
    }

    record TaxResult(String taxCode, BigDecimal net, List<TaxLine> lines, BigDecimal totalTax) {

        public BigDecimal gross() {
            return net.add(totalTax);
        }
    }
}
