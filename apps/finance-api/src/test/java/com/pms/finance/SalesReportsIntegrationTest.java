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
import com.pms.finance.costing.CostingApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.internal.CorrectionsService;
import com.pms.finance.reporting.internal.ReportsService;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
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
 * Sales controls, phase 4: cost of sales at the weighted average cost of the store, its variance against the standard
 * cost, profit per bag and per tonne for the people allowed to see it, the output VAT register, the sales register and
 * credit limit use on aged receivables.
 */
@SpringBootTest
@ActiveProfiles("test")
class SalesReportsIntegrationTest {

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

    static final CurrentUser FINANCE = person("t4-fin", "Test Finance Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser SUPERVISOR = person("t4-sup", "Test Supervisor", Roles.FINANCE_SUPERVISOR);
    static final CurrentUser FM = person("t4-fm", "Test Finance Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser SALES_MANAGER = person("t4-sm", "Test Sales Manager", Roles.SALES_MANAGER);
    static final CurrentUser SALES_OFFICER = person("t4-so", "Test Sales Officer", Roles.SALES_OFFICER);
    static final CurrentUser CASHIER = person("t4-cash", "Test Cashier", Roles.CASHIER);

    @Autowired JdbcClient jdbc;
    @Autowired com.pms.finance.reporting.internal.ReportPdfs reportPdfs;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired ApprovalService approvals;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired CorrectionsService corrections;
    @Autowired CostingApi costing;
    @Autowired com.pms.finance.costing.internal.CostingService costingService;
    @Autowired ReportsService reports;
    @Autowired LedgerApi ledger;
    @MockitoBean StaffApi staff;

    UUID priceList;
    final LocalDate today = LocalDate.now();
    final YearMonth thisMonth = YearMonth.from(today);

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-P4-50", "Phase 4 cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("CEM-P4-R", "Phase 4 register cement", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'P4-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'P4-STD', 'Phase 4 prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-P4-50', 'BAG', 0, 100.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-P4-R', 'BAG', 0, 100.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
        when(staff.withRole(anyString())).thenReturn(List.of());
    }

    /* ================================================================ 14 and 15. weighted average cost, variance, profit */

    @Test
    void costOfSalesTakesTheStoresWeightedAverageAndProfitIsShownPerBagAndPerTonne() {
        CustomerView c = distributor();
        // Last month: 100 t made for GHS 80,000, GHS 800 a tonne.
        as(SUPERVISOR, () -> costing.recordProduction(report(thisMonth.minusMonths(1), "100", "60000", "20000")));

        UUID first = invoice(c, "CEM-P4-50", 300, "DN-P4-A").invoiceId(); // 15 t
        Map<String, Object> a = cogsLine(first);
        assertThat(a.get("method")).isEqualTo("WEIGHTED_AVERAGE");
        assertThat((BigDecimal) a.get("cost_per_tonne")).isEqualByComparingTo("800");
        assertThat((BigDecimal) a.get("amount")).isEqualByComparingTo("12000.00");

        // This month: 50 t for GHS 55,000. On hand: 85 t at 800 (68,000) + 50 t (55,000) = 135 t for 123,000, 911.1111 a tonne.
        as(SUPERVISOR, () -> costing.recordProduction(report(thisMonth, "50", "40000", "15000")));
        UUID second = invoice(c, "CEM-P4-50", 300, "DN-P4-B").invoiceId();
        Map<String, Object> b = cogsLine(second);
        assertThat((BigDecimal) b.get("cost_per_tonne")).isEqualByComparingTo("911.1111");
        assertThat((BigDecimal) b.get("amount")).isEqualByComparingTo("13666.67");
        assertThat((BigDecimal) b.get("standard_cost_per_tonne")).as("this month's standard cost").isEqualByComparingTo("1100.00");
        BigDecimal posted = jdbc.sql("SELECT amount FROM costing.cogs_postings WHERE invoice_id = :i").param("i", second)
                .query(BigDecimal.class).single();
        assertThat(posted).as("the ledger entry carries the same cost").isEqualByComparingTo("13666.67");

        ReportsService.Report variance = as(FINANCE, () -> reports.run("cost-variance", thisMonth.atDay(1), today, null));
        Map<String, Object> v = variance.rows().stream().filter(r -> "Phase 4 cement 50 kg".equals(r.get("product"))).findFirst().orElseThrow();
        assertThat((BigDecimal) v.get("actual")).isEqualByComparingTo("25666.67");
        assertThat((BigDecimal) v.get("standard")).as("15 t at 800, then 15 t at 1,100").isEqualByComparingTo("28500.00");
        assertThat((BigDecimal) v.get("variance")).isEqualByComparingTo("-2833.33");
        assertThat((BigDecimal) v.get("actual_per_bag")).as("855.56 a tonne, 20 bags a tonne").isEqualByComparingTo("42.78");
        String pdf = pdfText(as(FINANCE, () -> reportPdfs.pdf(variance, thisMonth.atDay(1), today, null)));
        assertThat(pdf).as("the PDF carries the report, its rows and totals").contains("Cost of sales against standard cost").contains("Phase 4 cement 50 kg")
                .contains("25,666.67").contains("Total").contains("computer-generated report");
        assertThat(new String(reports.csv(variance), java.nio.charset.StandardCharsets.UTF_8)).contains("Phase 4 cement 50 kg");

        ReportsService.Report byProduct = as(SALES_MANAGER, () -> reports.run("profit-products", thisMonth.atDay(1), today, null));
        Map<String, Object> p = byProduct.rows().stream().filter(r -> "CEM-P4-50".equals(r.get("sku"))).findFirst().orElseThrow();
        assertThat((BigDecimal) p.get("bags")).isEqualByComparingTo("600");
        assertThat((BigDecimal) p.get("revenue")).isEqualByComparingTo("60000.00");
        assertThat((BigDecimal) p.get("margin")).isEqualByComparingTo("34333.33");
        assertThat((BigDecimal) p.get("profit_per_tonne")).isEqualByComparingTo("1144.44");
        assertThat((BigDecimal) p.get("profit_per_bag")).isEqualByComparingTo("57.22");

        ReportsService.Report byCustomer = as(FM, () -> reports.run("profit-customers", thisMonth.atDay(1), today, null));
        Map<String, Object> pc = byCustomer.rows().stream().filter(r -> c.id().equals(r.get("id"))).findFirst().orElseThrow();
        assertThat((BigDecimal) pc.get("margin_pct")).as("34,333.33 of 60,000").isEqualByComparingTo("57.2");

        // A voided invoice gives its cost back to the store.
        BigDecimal before = onHandValue();
        as(FINANCE, () -> {
            costingService.reverseCogs(second);
            return null;
        });
        assertThat(onHandValue()).isEqualByComparingTo(before.add(new BigDecimal("13666.67")));
    }

    @Test
    void profitIsShownOnlyToFinanceTheSalesManagerTheGeneralManagerAndTheExecutive() {
        Set<String> allowed = Set.of(Roles.FINANCE_OFFICER, Roles.FINANCE_SUPERVISOR, Roles.FINANCE_MANAGER, Roles.SALES_MANAGER,
                Roles.GENERAL_MANAGER, Roles.EXECUTIVE);
        for (String role : Roles.ALL) {
            assertThat(RoleGrants.permissionsFor(Set.of(role)).contains(Permission.MARGINS_VIEW)).as(role).isEqualTo(allowed.contains(role));
        }
        for (CurrentUser u : List.of(SALES_OFFICER, CASHIER)) {
            assertThat(as(u, () -> reports.catalog()).stream().map(ReportsService.Definition::key))
                    .doesNotContain("profit-products", "profit-customers");
            assertThatThrownBy(() -> as(u, () -> reports.run("profit-products", null, null, null)))
                    .isInstanceOf(BusinessRuleException.class);
        }
        assertThat(as(SALES_MANAGER, () -> reports.catalog()).stream().map(ReportsService.Definition::key)).contains("profit-products");
    }

    /* ================================================================ 16, 17 and 18. registers and ageing */

    @Test
    void theSalesRegisterOutputTaxRegisterAndAgeingTieToTheBooks() {
        CustomerView c = distributor();
        InvoiceService.Issued issued = invoice(c, "CEM-P4-R", 300, "DN-P4-REG");
        BigDecimal total = jdbc.sql("SELECT total FROM billing.invoices WHERE id = :i").param("i", issued.invoiceId()).query(BigDecimal.class).single();
        pay(c, new BigDecimal("10000.00"));
        UUID cn = as(FINANCE, () -> corrections.requestCreditNote(issued.invoiceId(), "PARTIAL", new BigDecimal("1150.00"), "Bags short on arrival"));
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        as(FM, () -> approvals.decide(request, true, "Approved"));

        ReportsService.Report register = as(FINANCE, () -> reports.run("sales-register", thisMonth.atDay(1), today, null));
        Map<String, Object> r = register.rows().stream().filter(x -> c.code().equals(x.get("code"))).findFirst().orElseThrow();
        assertThat((BigDecimal) r.get("opening")).isEqualByComparingTo("0");
        assertThat((BigDecimal) r.get("sales")).isEqualByComparingTo(total);
        assertThat((BigDecimal) r.get("credit_notes")).isEqualByComparingTo("1150.00");
        assertThat((BigDecimal) r.get("payments")).isEqualByComparingTo("10000.00");
        assertThat((BigDecimal) r.get("closing")).isEqualByComparingTo(total.subtract(new BigDecimal("11150.00")));
        assertThat((BigDecimal) r.get("closing")).as("the receivables account agrees")
                .isEqualByComparingTo(ledger.balance(AccountPurpose.RECEIVABLES, c.id(), null, null));

        ReportsService.Report tax = as(FINANCE, () -> reports.run("output-tax-register", thisMonth.atDay(1), today, null));
        List<Map<String, Object>> mine = tax.rows().stream().filter(x -> c.name().equals(x.get("customer"))).toList();
        assertThat(mine).hasSize(2);
        String tin = jdbc.sql("SELECT tin FROM customers.customers WHERE id = :c").param("c", c.id()).query(String.class).single();
        assertThat(mine).allSatisfy(x -> assertThat(x.get("tin")).isEqualTo(tin));
        BigDecimal vat = mine.stream().map(x -> (BigDecimal) x.get("vat")).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal invoiceVat = jdbc.sql("SELECT amount FROM billing.invoice_taxes WHERE invoice_id = :i AND component = 'VAT'")
                .param("i", issued.invoiceId()).query(BigDecimal.class).single();
        assertThat(vat).as("the credit note takes its VAT back").isLessThan(invoiceVat);
        assertThat(mine.stream().map(x -> (BigDecimal) x.get("total")).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(total.subtract(new BigDecimal("1150.00")));

        ReportsService.Report aged = as(FINANCE, () -> reports.run("aged-receivables", null, null, today));
        Map<String, Object> ag = aged.rows().stream().filter(x -> c.code().equals(x.get("code"))).findFirst().orElseThrow();
        assertThat((BigDecimal) ag.get("credit_limit")).isEqualByComparingTo("500000");
        BigDecimal owed = (BigDecimal) ag.get("total");
        assertThat((BigDecimal) ag.get("limit_used")).isEqualByComparingTo(owed.multiply(new BigDecimal("100"))
                .divide(new BigDecimal("500000"), 1, java.math.RoundingMode.HALF_UP));
    }

    /* ================================================================ sections 5 and 6: detailed ageing, the receivables tie-out, direct cost */

    @Test
    void detailedAgeingListsEachOpenInvoiceAndTheReceivablesTieOutStopsTheCloseWhenTheyDiffer() {
        CustomerView c = distributor();
        InvoiceService.Issued issued = invoice(c, "CEM-P4-R", 100, "DN-P4-AGE");
        BigDecimal total = jdbc.sql("SELECT total FROM billing.invoices WHERE id = :i").param("i", issued.invoiceId()).query(BigDecimal.class).single();

        ReportsService.Report detail = as(FINANCE, () -> reports.run("aged-receivables-detail", null, null, today));
        Map<String, Object> row = detail.rows().stream().filter(x -> issued.invoiceNo().equals(x.get("invoice_no"))).findFirst().orElseThrow();
        assertThat(row.get("code")).isEqualTo(c.code());
        assertThat((BigDecimal) row.get("balance")).isEqualByComparingTo(total);
        assertThat(((Number) row.get("days_overdue")).intValue()).isZero();
        assertThat((BigDecimal) row.get("credit_limit")).isEqualByComparingTo("500000");

        ReportsService.Report tie = as(FINANCE, () -> reports.run("receivables-tie-out", null, null, null));
        assertThat(tie.rows().getFirst()).satisfies(r -> {
            assertThat(r.get("area")).isEqualTo("All customers");
            assertThat(r.get("state")).isEqualTo("Agrees");
        });
        assertThat(closeIssues()).noneMatch(i -> "RECEIVABLES_TIE_OUT".equals(i.code()));

        // A balance changed outside the books: the tie-out names the customer and the close is blocked until it agrees.
        jdbc.sql("UPDATE billing.invoices SET paid_total = paid_total + 500 WHERE id = :i").param("i", issued.invoiceId()).update();
        try {
            ReportsService.Report off = as(FINANCE, () -> reports.run("receivables-tie-out", null, null, null));
            assertThat(off.rows()).anySatisfy(r -> {
                assertThat((String) r.get("area")).startsWith(c.code());
                assertThat((BigDecimal) r.get("difference")).isEqualByComparingTo("-500");
                assertThat(r.get("state")).isEqualTo("Investigate");
            });
            assertThat(closeIssues()).anySatisfy(i -> {
                assertThat(i.code()).isEqualTo("RECEIVABLES_TIE_OUT");
                assertThat(i.blocking()).isTrue();
            });
        } finally {
            jdbc.sql("UPDATE billing.invoices SET paid_total = paid_total - 500 WHERE id = :i").param("i", issued.invoiceId()).update();
        }
    }

    @Test
    void costOfSalesIsDirectCostOnlyAndOverheadsStayInTheMonthsExpenses() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-P4-OH", "Phase 4 overhead test cement", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        as(SUPERVISOR, () -> costing.recordProduction(new CostingApi.ProductionReport(thisMonth.toString(), "CEM-P4-OH", new BigDecimal("50"),
                "P4-OH-" + thisMonth, List.of(
                        new CostingApi.ProductionReport.Input("MATERIAL", "Clinker and gypsum", null, null, new BigDecimal("30000")),
                        new CostingApi.ProductionReport.Input("ENERGY", "Power", null, null, new BigDecimal("10000")),
                        new CostingApi.ProductionReport.Input("OVERHEAD", "Plant overheads", null, null, new BigDecimal("15000"))))));
        BigDecimal value = as(SUPERVISOR, () -> costingService.onHand()).stream().filter(r -> "CEM-P4-OH".equals(r.get("sku")))
                .map(r -> (BigDecimal) r.get("value")).findFirst().orElseThrow();
        assertThat(value).as("50 t at the direct cost of 40,000, without the 15,000 of overheads").isEqualByComparingTo("40000.00");
        assertThat(jdbc.sql("SELECT overhead_in_cost FROM costing.production_output WHERE sku = 'CEM-P4-OH'").query(Boolean.class).single()).isFalse();
    }

    /* ================================================================ helpers */

    @Autowired List<com.pms.finance.ledger.PeriodCloseCheck> closeChecks;

    private List<com.pms.finance.ledger.PeriodCloseCheck.Issue> closeIssues() {
        return as(FM, () -> closeChecks.stream().flatMap(k -> k.check(thisMonth.toString(), thisMonth.atDay(1), thisMonth.atEndOfMonth()).stream()).toList());
    }

    private BigDecimal onHandValue() {
        return as(SUPERVISOR, () -> costingService.onHand()).stream()
                .filter(r -> "CEM-P4-50".equals(r.get("sku"))).map(r -> (BigDecimal) r.get("value")).findFirst().orElse(BigDecimal.ZERO);
    }

    private static CostingApi.ProductionReport report(YearMonth period, String tonnes, String material, String energy) {
        return new CostingApi.ProductionReport(period.toString(), "CEM-P4-50", new BigDecimal(tonnes), "P4-" + period, List.of(
                new CostingApi.ProductionReport.Input("MATERIAL", "Clinker and gypsum", null, null, new BigDecimal(material)),
                new CostingApi.ProductionReport.Input("ENERGY", "Power", null, null, new BigDecimal(energy))));
    }

    private Map<String, Object> cogsLine(UUID invoiceId) {
        waitFor(() -> jdbc.sql("SELECT count(*) FROM costing.cogs_lines WHERE invoice_id = :i").param("i", invoiceId).query(Long.class).single() > 0);
        return jdbc.sql("SELECT method, cost_per_tonne, standard_cost_per_tonne, amount FROM costing.cogs_lines WHERE invoice_id = :i")
                .param("i", invoiceId).query().singleRow();
    }

    private CustomerView distributor() {
        CustomerView c = as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "P4 distributor " + Ids.newToken().substring(0, 6),
                tin(), "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("500000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
        return c;
    }

    private static String tin() {
        return "C00" + String.format("%08d", (long) (Math.random() * 100_000_000L));
    }

    private InvoiceService.Issued invoice(CustomerView c, String sku, int bags, String ref) {
        BillableEvent event = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()),
                OffsetDateTime.now(), c.id().toString(), null,
                List.of(new BillableEvent.DeliveryLine(sku, BigDecimal.valueOf(bags), "BAG", null, null)), null, Map.of());
        as(FINANCE, () -> billing.ingest(event));
        var run = as(FINANCE, () -> runs.run(new BillingRunService.RunScope(null, today.plusDays(1), List.of(c.id()), null)));
        return as(FINANCE, () -> invoices.issue(run.invoiceIds().getFirst()));
    }

    private void pay(CustomerView c, BigDecimal amount) {
        as(FINANCE, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER", amount, BigDecimal.ZERO,
                null, null, null, "TRF-" + Ids.newToken().substring(0, 8), null, OffsetDateTime.now(), null, null, null, null)));
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("timed out waiting");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static String pdfText(byte[] pdf) {
        assertThat(pdf).startsWith((byte) '%', (byte) 'P', (byte) 'D', (byte) 'F');
        try (var parsed = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(parsed);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
