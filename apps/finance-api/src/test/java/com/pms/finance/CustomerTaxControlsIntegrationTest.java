package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.customers.internal.CustomerService.CustomerInput;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.pricing.internal.WhtExemptions;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.reporting.internal.ReportsService;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Sales controls, phase 2: customer categories and who withholds tax, approval of new customers, the customer's tax
 * class on invoices, and Golden Cement's own withholding exemption.
 */
@SpringBootTest
@ActiveProfiles("test")
class CustomerTaxControlsIntegrationTest {

    @TestConfiguration
    static class CleanDatabase {
        @Bean
        FlywayMigrationStrategy cleanThenMigrate() {
            return (Flyway flyway) -> {
                flyway.clean();
                flyway.migrate();
            };
        }
    }

    static final CurrentUser OFFICER = person("t-officer", "Test Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser SALES_MANAGER = person("t-sales-manager", "Test Sales Manager", Roles.SALES_MANAGER);
    static final CurrentUser MANAGER = person("t-manager", "Test Finance Manager", Roles.FINANCE_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ApprovalService approvals;
    @Autowired ReceivablesApi receivables;
    @Autowired WhtExemptions exemptions;
    @Autowired ReportsService reports;
    @MockitoBean StaffApi staff;

    UUID priceList;

    @BeforeEach
    void setUp() {
        as(OFFICER, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-TAX-50", "Tax test cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TAX-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TAX-STD', 'Tax test prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-TAX-50', 'BAG', 0, 100.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
        when(staff.withRole(anyString())).thenReturn(List.of(
                new StaffApi.Member("t-manager", "manager", "Test Finance Manager", "fm@example.test", true)));
    }

    @Test
    void aCustomerOpenedInFinanceWaitsForTheSalesManagerAndTheFinanceManager() {
        CustomerView c = as(OFFICER, () -> customers.register(input("Ridge Builders", "CONSTRUCTION", true, "STANDARD", "ga-123-4567")));
        assertThat(c.status()).isEqualTo("PENDING");
        assertThat(c.segment()).as("price lists still match on the segment").isEqualTo("CONTRACTOR");
        assertThat(c.gpsAddress()).isEqualTo("GA-123-4567");
        assertThat(c.approvalRequestId()).isNotNull();
        UUID request = c.approvalRequestId();

        assertThatThrownBy(() -> as(OFFICER, () -> customers.update(c.id(), status("ACTIVE"))))
                .hasMessageContaining("waiting for approval");
        assertThatThrownBy(() -> as(OFFICER, () -> invoices.createProforma(new InvoiceService.ProformaInput(c.id(), null, null,
                List.of(new InvoiceService.ProformaLine("CEM-TAX-50", BigDecimal.TEN, "BAG", null))))))
                .hasMessageContaining("waiting for approval");
        assertThatThrownBy(() -> as(OFFICER, () -> approvals.decide(request, true, "mine")))
                .hasMessageContaining("own request");

        as(MANAGER, () -> approvals.decide(request, true, "Tax set-up checked"));
        assertThat(customers.get(c.id()).status()).as("still needs the sales manager's review").isEqualTo("PENDING");
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Known contractor"));
        assertThat(customers.get(c.id()).status()).isEqualTo("ACTIVE");
    }

    @Test
    void aRejectedCustomerStaysPendingAndCanBeSentAgain() {
        CustomerView c = as(OFFICER, () -> customers.register(input("Tamale Blocks", "FACTORY", false, "STANDARD", null)));
        as(MANAGER, () -> approvals.decide(c.approvalRequestId(), false, "Wrong TIN"));
        CustomerView rejected = customers.get(c.id());
        assertThat(rejected.status()).isEqualTo("PENDING");
        assertThat(rejected.approvalRequestId()).isNull();
        CustomerView again = as(OFFICER, () -> customers.resubmit(c.id()));
        assertThat(again.approvalRequestId()).isNotNull().isNotEqualTo(c.approvalRequestId());
        assertThatThrownBy(() -> as(OFFICER, () -> customers.resubmit(c.id()))).hasMessageContaining("already waiting");
    }

    @Test
    void onlyConstructionRealEstateFactoriesNgosAndGovernmentWithholdTax() {
        assertThatThrownBy(() -> as(OFFICER, () -> customers.register(input("Kumasi Depot", "DISTRIBUTOR", true, "STANDARD", null))))
                .hasMessageContaining("doesn't withhold tax");
        assertThatThrownBy(() -> as(OFFICER, () -> customers.register(input("Bad GPS Ltd", "NGO", false, "STANDARD", "Accra"))))
                .hasMessageContaining("GA-123-4567");

        CustomerView c = as(OFFICER, () -> customers.create(active(input("Coast Homes", "REAL_ESTATE", true, "STANDARD", null))));
        assertThat(c.whtAgent()).isTrue();
        assertThatThrownBy(() -> as(OFFICER, () -> customers.update(c.id(), wht(false))))
                .hasMessageContaining("Only the finance manager");
        CustomerView moved = as(MANAGER, () -> customers.update(c.id(), category("WHOLESALER")));
        assertThat(moved.whtAgent()).as("a wholesaler doesn't withhold tax: the flag goes off").isFalse();
        assertThat(moved.segment()).isEqualTo("DISTRIBUTOR");
    }

    @Test
    void anExemptCustomerIsInvoicedWithoutVat() {
        CustomerView c = as(OFFICER, () -> customers.create(active(input("Embassy Works", "GOVERNMENT", false, "EXEMPT", null))));
        InvoiceService.Issued issued = invoiceOneDelivery(c, "DN-EXEMPT");
        Map<String, Object> inv = jdbc.sql("SELECT subtotal, tax_total FROM billing.invoices WHERE id = :id")
                .param("id", issued.invoiceId()).query().singleRow();
        assertThat((BigDecimal) inv.get("subtotal")).isEqualByComparingTo("1000.00");
        assertThat((BigDecimal) inv.get("tax_total")).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT tax_code FROM billing.invoice_lines WHERE invoice_id = :id").param("id", issued.invoiceId())
                .query(String.class).single()).isEqualTo("EXEMPT");
    }

    @Test
    void whileGoldenCementIsExemptCustomersDoNotWithholdTax() {
        LocalDate today = LocalDate.now();
        byte[] pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> as(OFFICER, () -> exemptions.record("WHTX-1", today, today.plusDays(20), null, "c.pdf", pdf)))
                .hasMessageContaining("Only the finance manager");
        Map<String, Object> cert = as(MANAGER, () -> exemptions.record("WHTX-2026-001", today.minusDays(10), today.plusDays(20),
                null, "certificate.pdf", pdf));
        UUID certId = (UUID) cert.get("id");
        try {
            assertThat(cert.get("state")).isEqualTo("VALID");
            assertThatThrownBy(() -> as(MANAGER, () -> exemptions.record("WHTX-OVERLAP", today, today.plusDays(5), null, "c.pdf", pdf)))
                    .hasMessageContaining("already covers");
            PricingApi.WhtExemption x = pricing.whtExemption(today).orElseThrow();
            assertThat(pricing.whtExemption(x.validTo())).as("valid on its last day").isPresent();
            assertThat(pricing.whtExemption(x.validTo().plusDays(1))).as("normal rules the day after").isEmpty();

            CustomerView c = as(OFFICER, () -> customers.create(active(input("Accra Roads Ltd", "CONSTRUCTION", true, "STANDARD", null))));
            InvoiceService.Issued issued = invoiceOneDelivery(c, "DN-EXEMPTION");
            assertThatThrownBy(() -> as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER",
                    new BigDecimal("1170.00"), new BigDecimal("30.00"), "WC-1", null, null, "TRF-1", null, OffsetDateTime.now(), null,
                    null, null, null)))).hasMessageContaining("exempt from withholding tax");

            var report = as(OFFICER, () -> reports.run("wht-exempt-invoices", today.minusDays(1), today.plusDays(1), null));
            Map<String, Object> row = report.rows().stream().filter(r -> issued.invoiceNo().equals(r.get("invoice_no"))).findFirst().orElseThrow();
            assertThat(row.get("certificate_no")).isEqualTo("WHTX-2026-001");
            assertThat((BigDecimal) row.get("not_withheld")).isEqualByComparingTo("30.00");

            assertThat(exemptions.alertExpiring(today)).as("20 days left: the finance manager is told").isEqualTo(1);
            assertThat(exemptions.alertExpiring(today)).as("once").isZero();
        } finally {
            as(MANAGER, () -> {
                exemptions.revoke(certId, "Test finished");
                return null;
            });
        }
        assertThat(pricing.whtExemption(today)).isEmpty();
    }

    /* ---------------------------------------------------------------- helpers */

    private InvoiceService.Issued invoiceOneDelivery(CustomerView c, String ref) {
        BillableEvent event = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()),
                OffsetDateTime.now(), c.id().toString(), null,
                List.of(new BillableEvent.DeliveryLine("CEM-TAX-50", BigDecimal.TEN, "BAG", null, null)), null, Map.of());
        as(OFFICER, () -> billing.ingest(event));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        return as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
    }

    private CustomerInput input(String name, String category, boolean wht, String taxClass, String gps) {
        return new CustomerInput(null, name + " " + Ids.newToken().substring(0, 5), "C00" + (1000000 + (int) (Math.random() * 8999999)),
                null, "ACCOUNT", 30, new BigDecimal("500000"), "PER_DELIVERY", priceList, true, wht, false, null, null, null, null,
                null, null, null, category, null, gps, taxClass);
    }

    private static CustomerInput active(CustomerInput in) {
        return in; // create() opens it ACTIVE: the seeder's and other modules' path
    }

    private static CustomerInput status(String status) {
        return new CustomerInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, status);
    }

    private static CustomerInput wht(boolean on) {
        return new CustomerInput(null, null, null, null, null, null, null, null, null, null, on, null, null, null, null, null,
                null, null, null);
    }

    private static CustomerInput category(String category) {
        return new CustomerInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, category, null, null, null);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
