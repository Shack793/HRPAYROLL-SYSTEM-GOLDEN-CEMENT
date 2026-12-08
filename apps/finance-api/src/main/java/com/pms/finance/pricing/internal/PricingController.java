package com.pms.finance.pricing.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Product;
import com.pms.finance.pricing.PricingApi.Quote;
import com.pms.finance.pricing.PricingApi.TaxResult;
import com.pms.finance.pricing.internal.PricingService.PriceChange;
import com.pms.finance.pricing.internal.PricingService.PriceChangeInput;
import com.pms.finance.pricing.internal.PricingService.PriceList;
import com.pms.finance.pricing.internal.PricingService.PriceListDetail;
import com.pms.finance.pricing.internal.PricingService.PriceListInput;
import com.pms.finance.pricing.internal.PricingService.ProductInput;
import com.pms.finance.pricing.internal.PricingService.TaxCode;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Pricing & tax")
@RestController
@RequestMapping("/api/v1/pricing")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class PricingController {

    private final PricingService service;
    private final FinanceClock clock;

    public PricingController(PricingService service, FinanceClock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/products")
    public List<Product> products() {
        return service.products();
    }

    @PutMapping("/products/{sku}")
    @PreAuthorize("hasAuthority('PERM_PRICING_EDIT')")
    public Product saveProduct(@PathVariable String sku, @RequestBody ProductInput in) {
        return service.upsertProduct(new ProductInput(sku, in.name(), in.category(), in.baseUom(), in.kgPerUnit(),
                in.revenuePurpose(), in.taxCode(), in.active(), "LOCAL"));
    }

    @GetMapping("/tax-codes")
    public List<TaxCode> taxCodes() {
        return service.taxCodes();
    }

    @GetMapping("/tax-preview")
    public TaxResult taxPreview(@RequestParam String taxCode, @RequestParam BigDecimal net) {
        return service.tax(taxCode, net);
    }

    @GetMapping("/quote")
    public Quote quote(@RequestParam UUID customerId, @RequestParam String sku, @RequestParam String uom,
                       @RequestParam BigDecimal quantity,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.quote(customerId, sku, uom, quantity, date != null ? date : clock.today());
    }

    @GetMapping("/price-lists")
    public List<PriceList> priceLists() {
        return service.priceLists();
    }

    @GetMapping("/price-lists/{id}")
    public PriceListDetail priceList(@PathVariable UUID id) {
        return service.priceList(id);
    }

    @PostMapping("/price-lists")
    @PreAuthorize("hasAuthority('PERM_PRICING_EDIT')")
    public PriceList create(@RequestBody PriceListInput in) {
        return service.createPriceList(in);
    }

    @PostMapping("/price-lists/{id}/retire")
    @PreAuthorize("hasAuthority('PERM_PRICING_EDIT')")
    public PriceList retire(@PathVariable UUID id) {
        return service.retirePriceList(id);
    }

    @PostMapping("/price-lists/{id}/changes")
    @PreAuthorize("hasAuthority('PERM_PRICING_EDIT')")
    public PriceChange requestChange(@PathVariable UUID id, @RequestBody PriceChangeInput in) {
        return service.requestPriceChange(id, in);
    }

    /** Exposed so other modules can show what the price for a customer would be. */
    public PricingApi api() {
        return service;
    }
}
