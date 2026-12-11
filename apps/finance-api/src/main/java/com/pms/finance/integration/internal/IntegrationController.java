package com.pms.finance.integration.internal;

import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingApi.IntakeResult;
import com.pms.finance.costing.CostingApi;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.creditcontrol.CreditControlApi.CheckRequest;
import com.pms.finance.creditcontrol.CreditControlApi.CreditDecision;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.idempotency.IdempotencyService;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.receivables.ReceivablesApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The finance contract for other modules. Each module's Keycloak service account carries client
 * roles on finance-api (billable-events.write, credit-check, payments.write, inventory.write, weighbridge.write,
 * products.write, read), seen here as {@code SCOPE_finance.*} authorities.
 */
@Tag(name = "Integration")
@RestController
public class IntegrationController {

    private final IdempotencyService idempotency;
    private final BillingApi billing;
    private final CreditControlApi credit;
    private final ReceivablesApi receivables;
    private final PayablesApi payables;
    private final CostingApi costing;
    private final CustomersApi customers;
    private final PaymentIntake payments;
    private final ProductSync products;
    private final JdbcClient jdbc;

    public IntegrationController(IdempotencyService idempotency, BillingApi billing, CreditControlApi credit,
                                 ReceivablesApi receivables, PayablesApi payables, CostingApi costing,
                                 CustomersApi customers, PaymentIntake payments, ProductSync products, JdbcClient jdbc) {
        this.idempotency = idempotency;
        this.billing = billing;
        this.credit = credit;
        this.receivables = receivables;
        this.payables = payables;
        this.costing = costing;
        this.customers = customers;
        this.payments = payments;
        this.products = products;
        this.jdbc = jdbc;
    }

    @Operation(summary = "Report a delivery, weighbridge ticket or service to bill",
            description = "Idempotent: send an Idempotency-Key header. The same source (module, type, ref) is recorded once.")
    @PostMapping("/api/v1/billable-events")
    @PreAuthorize("hasAuthority('SCOPE_finance.billable-events.write') or hasAuthority('PERM_BILLING_RUN')")
    public ResponseEntity<IntakeResult> billableEvent(@RequestHeader("Idempotency-Key") String key,
                                                      @Valid @RequestBody BillableEvent event) {
        IdempotencyService.Outcome<IntakeResult> o = idempotency.execute(scope("billable-events"), key, event,
                IntakeResult.class, () -> billing.ingest(event));
        return ResponseEntity.status(o.replayed() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .header("Idempotent-Replayed", String.valueOf(o.replayed())).body(o.response());
    }

    @Operation(summary = "Ask whether a load may be released, optionally reserving the amount")
    @PostMapping("/api/v1/credit-checks")
    @PreAuthorize("hasAuthority('SCOPE_finance.credit-check') or hasAuthority('PERM_CREDIT_CONTROL')")
    public CreditDecision creditCheck(@Valid @RequestBody CheckRequest request) {
        return credit.check(request);
    }

    @Operation(summary = "A payment the Payments module confirmed (cash till, MoMo, bank, card)")
    @PostMapping("/api/v1/integration/payments/confirmed")
    @PreAuthorize("hasAuthority('SCOPE_finance.payments.write')")
    public ReceivablesApi.ReceiptResult paymentConfirmed(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                         @Valid @RequestBody PaymentIntake.PaymentConfirmed in) {
        return payments.handle(in);
    }

    @Operation(summary = "The Payments module paid out a refund or a supplier payment")
    @PostMapping("/api/v1/integration/payouts/confirmed")
    @PreAuthorize("hasAuthority('SCOPE_finance.payments.write')")
    @Transactional
    public Map<String, Object> payoutConfirmed(@RequestBody PayoutConfirmed in) {
        if (!"PAID".equalsIgnoreCase(in.status())) {
            return Map.of("recorded", false, "reason", "Only PAID payouts are recorded");
        }
        switch (in.type()) {
            case "REFUND" -> receivables.confirmRefundPayout(in.id(), in.payoutRef(), in.method(), in.paidAt());
            case "SUPPLIER" -> payables.confirmPayout(in.id(), in.payoutRef(), in.paidAt());
            default -> throw new BusinessRuleException("BAD_TYPE", "type is REFUND or SUPPLIER");
        }
        return Map.of("recorded", true);
    }

    @Operation(summary = "Create or update a product (from the Products module)")
    @PutMapping("/api/v1/integration/products/{sku}")
    @PreAuthorize("hasAuthority('SCOPE_finance.products.write')")
    public PricingApi.Product product(@PathVariable String sku, @RequestBody ProductSync.ProductMessage in) {
        return products.upsert(sku, in);
    }

    @Operation(summary = "Goods received at the plant (from Inventory)")
    @PostMapping("/api/v1/integration/goods-received")
    @PreAuthorize("hasAuthority('SCOPE_finance.inventory.write')")
    public Map<String, Object> goodsReceived(@RequestBody PayablesApi.GoodsReceived in) {
        return Map.of("id", payables.receiveGoods(in));
    }

    @Operation(summary = "A month's production and its costs (from Inventory / Production)")
    @PostMapping("/api/v1/integration/production-costs")
    @PreAuthorize("hasAuthority('SCOPE_finance.inventory.write')")
    public Map<String, Object> productionCosts(@RequestBody CostingApi.ProductionReport in) {
        return Map.of("id", costing.recordProduction(in));
    }

    @Operation(summary = "A delivery was reversed or returned before or after billing")
    @PostMapping("/api/v1/integration/deliveries/reversed")
    @PreAuthorize("hasAuthority('SCOPE_finance.billable-events.write')")
    @Transactional
    public Map<String, Object> deliveryReversed(@RequestBody DeliveryReversed in) {
        int cancelled = jdbc.sql("""
                UPDATE billing.billable_items SET status = 'CANCELLED'
                WHERE source_module = :m AND source_type = :t AND source_ref = :r AND status = 'UNBILLED'
                """).param("m", in.module()).param("t", in.type()).param("r", in.ref()).update();
        List<Map<String, Object>> invoiced = jdbc.sql("""
                SELECT DISTINCT i.id, i.invoice_no, i.status FROM billing.billable_items b JOIN billing.invoices i ON i.id = b.invoice_id
                WHERE b.source_module = :m AND b.source_type = :t AND b.source_ref = :r AND b.status IN ('INVOICED','ON_DRAFT')
                """).param("m", in.module()).param("t", in.type()).param("r", in.ref()).query().listOfRows();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cancelledUnbilledLines", cancelled);
        out.put("invoices", invoiced);
        out.put("next", invoiced.isEmpty() ? "Nothing further to do." :
                "Finance will raise a credit note on the invoice(s) listed; the reversal is recorded for them.");
        return out;
    }

    @Operation(summary = "A customer's billing account, by finance id, code, TIN or the Sales module's id")
    @GetMapping("/api/v1/integration/customers/{ref}")
    @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_FINANCE_VIEW')")
    public CustomersApi.CustomerView customer(@PathVariable String ref) {
        return customers.findByReference(ref).orElseThrow(() -> new NotFoundException("Customer " + ref));
    }

    @Operation(summary = "What a customer owes, invoice by invoice (for the Payments module's pay screens)")
    @GetMapping("/api/v1/integration/customers/{ref}/open-items")
    @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_FINANCE_VIEW')")
    public Map<String, Object> openItems(@PathVariable String ref) {
        CustomersApi.CustomerView c = customers.findByReference(ref).orElseThrow(() -> new NotFoundException("Customer " + ref));
        return Map.of("customer", c, "credit", receivables.depositBalance(c.id()),
                "invoices", billing.openInvoices(c.id(), false));
    }

    private static String scope(String what) {
        return CurrentUserProvider.current().clientId() + ":" + what;
    }

    public record PayoutConfirmed(String type, UUID id, String payoutRef, String method, String status, OffsetDateTime paidAt,
                                  BigDecimal amount) {
    }

    public record DeliveryReversed(String module, String type, String ref, String reason) {
    }
}
