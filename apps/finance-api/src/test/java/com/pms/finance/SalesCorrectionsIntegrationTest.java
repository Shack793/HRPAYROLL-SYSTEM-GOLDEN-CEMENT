package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.inventory.internal.SalesReturns;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.internal.CorrectionsService;
import com.pms.finance.receivables.internal.Rebates;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.sales.internal.SpecialPrices;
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
 * Sales controls, phase 3: special prices on orders, credit notes reviewed by the sales manager and approved by the
 * finance manager (credit beyond what's owed goes to the customer's account), undamaged cement back in the store, and
 * volume rebates.
 */
@SpringBootTest
@ActiveProfiles("test")
class SalesCorrectionsIntegrationTest {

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

    static final CurrentUser FINANCE = person("t-fin", "Test Finance Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-sup", "Test Supervisor", Roles.FINANCE_SUPERVISOR);
    static final CurrentUser FM = person("t-fm", "Test Finance Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser SALES_MANAGER = person("t-sm", "Test Sales Manager", Roles.SALES_MANAGER);
    static final CurrentUser SALES_OFFICER = person("t-so", "Test Sales Officer", Roles.SALES_OFFICER);
    static final CurrentUser WAREHOUSE = person("t-fg", "Test Warehouse", Roles.FINISHED_GOODS_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired SpecialPrices specialPrices;
    @Autowired ApprovalService approvals;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired CorrectionsService corrections;
    @Autowired SalesReturns salesReturns;
    @Autowired Rebates rebates;
    @Autowired LedgerApi ledger;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-P3-50", "Phase 3 cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'P3-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'P3-STD', 'Phase 3 prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-P3-50', 'BAG', 0, 100.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
        // 1.6 t of standard cost at GHS 900 a tonne, for cost of sales and returns.
        jdbc.sql("""
                INSERT INTO costing.standard_costs (id, period, sku, tonnes, total_cost, cost_per_tonne, components)
                VALUES (:id, '2025-01', 'CEM-P3-50', 100, 90000, 900.00, '[]') ON CONFLICT DO NOTHING
                """).param("id", Ids.newId()).update();
        when(staff.withRole(anyString())).thenReturn(List.of());
    }

    /* ================================================================ 10. special prices */

    @Test
    void aSpecialPriceIsReviewedBySalesAndApprovedByFinanceAndHoldsOnTheOrder() {
        CustomerView c = distributor();
        assign(c, SALES_OFFICER);
        Sales.OrderView o = as(SALES_OFFICER, () -> orders.create(order(c, 600, tomorrow, true)));
        assertThat(o.status()).isEqualTo("SUBMITTED");
        assertThat(o.net()).isEqualByComparingTo("60000.00");

        assertRule(() -> as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(100, "Big order"))), "NOT_A_DISCOUNT");
        assertRule(() -> as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(95, ""))), "REASON_REQUIRED");
        as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(95, "Matching a competitor's price")));
        assertRule(() -> as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(90, "Lower still"))), "ALREADY_ASKED");
        UUID request = approvalOf(o.id());
        assertThat(jdbc.sql("SELECT action_type FROM approvals.requests WHERE id = :id").param("id", request).query(String.class).single())
                .isEqualTo(ActionTypes.SPECIAL_PRICE);
        assertRule(() -> as(SALES_MANAGER, () -> orders.approve(o.id(), null)), "SPECIAL_PRICE_PENDING");

        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        assertThat(orders.get(o.id()).net()).as("not yet: the finance manager approves").isEqualByComparingTo("60000.00");
        as(FM, () -> approvals.decide(request, true, "Approved"));
        Sales.OrderView priced = orders.get(o.id());
        assertThat(priced.net()).isEqualByComparingTo("57000.00");
        Map<String, Object> line = jdbc.sql("SELECT unit_price, list_price FROM sales.order_lines WHERE order_id = :o AND kind = 'PRODUCT'")
                .param("o", o.id()).query().singleRow();
        assertThat((BigDecimal) line.get("unit_price")).isEqualByComparingTo("95.00");
        assertThat((BigDecimal) line.get("list_price")).isEqualByComparingTo("100.00");

        // A new date keeps the special price; new quantities drop it.
        as(SALES_OFFICER, () -> orders.update(o.id(), order(c, 600, tomorrow.plusDays(1), false)));
        assertThat(orders.get(o.id()).net()).isEqualByComparingTo("57000.00");
        as(SALES_OFFICER, () -> orders.update(o.id(), order(c, 700, tomorrow.plusDays(1), false)));
        assertThat(orders.get(o.id()).net()).isEqualByComparingTo("70000.00");
        assertThat(specialPrices.view(o.id()).get("approvedId")).isNull();

        // Asked again on the new quantities, and approved, it holds when the sales manager approves the order.
        as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(96, "Agreed again for 700 bags")));
        UUID again = approvalOf(o.id());
        as(FM, () -> approvals.decide(again, true, "ok"));
        as(SALES_MANAGER, () -> approvals.decide(again, true, "ok"));
        as(SALES_MANAGER, () -> orders.approve(o.id(), null));
        Sales.OrderView approved = orders.get(o.id());
        assertThat(approved.status()).isIn("APPROVED", "CONFIRMED", "CREDIT_HOLD");
        assertThat(approved.net()).isEqualByComparingTo("67200.00");
    }

    @Test
    void aSpecialPriceTheSalesManagerAsksForGoesStraightToTheFinanceManager() {
        CustomerView c = distributor();
        assign(c, SALES_OFFICER);
        Sales.OrderView o = as(SALES_OFFICER, () -> orders.create(order(c, 200, tomorrow, true)));
        as(SALES_MANAGER, () -> specialPrices.request(o.id(), ask(92, "Launch price for a new depot")));
        UUID request = approvalOf(o.id());
        Map<String, Object> r = jdbc.sql("SELECT action_type, approvals_required FROM approvals.requests WHERE id = :id")
                .param("id", request).query().singleRow();
        assertThat(r.get("action_type")).isEqualTo(ActionTypes.SPECIAL_PRICE_BY_MANAGER);
        assertThat(((Number) r.get("approvals_required")).intValue()).isEqualTo(1);
        assertThatThrownBy(() -> as(SALES_MANAGER, () -> approvals.decide(request, true, "mine"))).hasMessageContaining("own request");
        as(FM, () -> approvals.decide(request, true, "ok"));
        assertThat(orders.get(o.id()).net()).isEqualByComparingTo("18400.00");

        // Rejecting the order withdraws nothing left waiting and leaves the record.
        as(SALES_OFFICER, () -> specialPrices.request(o.id(), ask(90, "Lower for the launch week")));
        as(SALES_MANAGER, () -> orders.reject(o.id(), "Customer withdrew"));
        assertThat(jdbc.sql("SELECT status FROM sales.price_requests WHERE order_id = :o ORDER BY requested_at DESC LIMIT 1")
                .param("o", o.id()).query(String.class).single()).isEqualTo("CANCELLED");
    }

    /* ================================================================ 11 and 12. credit notes and returns */

    @Test
    void creditNotesNeedTheSalesManagerAndTheFinanceManagerAndPaidCreditGoesToTheAccount() {
        CustomerView c = distributor();
        InvoiceService.Issued issued = invoice(c, 10, "DN-P3-CN");
        BigDecimal total = billing.balance(issued.invoiceId()).total();
        pay(c, total.subtract(new BigDecimal("200.00")));
        assertThat(billing.balance(issued.invoiceId()).balance()).isEqualByComparingTo("200.00");

        UUID cn = as(FINANCE, () -> corrections.requestCreditNote(issued.invoiceId(), "PARTIAL", new BigDecimal("500.00"), "Price agreed after delivery"));
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        assertThatThrownBy(() -> as(SUPERVISOR, () -> approvals.decide(request, true, "ok"))).isInstanceOf(BusinessRuleException.class);
        BigDecimal depositsBefore = ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, c.id(), null, null);
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        as(FM, () -> approvals.decide(request, true, "Approved"));

        assertThat(billing.balance(issued.invoiceId()).balance()).as("the 200 still owed is cleared").isEqualByComparingTo("0");
        assertThat(ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, c.id(), null, null).subtract(depositsBefore))
                .as("the other 300 goes to the customer's account").isEqualByComparingTo("300.00");
        assertThat(jdbc.sql("SELECT to_account FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(BigDecimal.class).single())
                .isEqualByComparingTo("300.00");

        BigDecimal left = total.subtract(new BigDecimal("500.00"));
        assertRule(() -> as(FINANCE, () -> corrections.requestCreditNote(issued.invoiceId(), "PARTIAL", left.add(BigDecimal.ONE), "Too much")),
                "MORE_THAN_INVOICED");
    }

    @Test
    void undamagedCementComesBackToTheStoreAtTheCostItsInvoiceTook() {
        CustomerView c = distributor();
        InvoiceService.Issued issued = invoice(c, 10, "DN-P3-RET");
        waitFor(() -> jdbc.sql("SELECT count(*) FROM costing.cogs_postings WHERE invoice_id = :i AND entry_id IS NOT NULL")
                .param("i", issued.invoiceId()).query(Long.class).single() > 0);
        BigDecimal total = billing.balance(issued.invoiceId()).total();
        pay(c, total);

        UUID cn = as(FINANCE, () -> corrections.requestReturn(issued.invoiceId(), "CEM-P3-50", new BigDecimal("4"), "Four bags came back unopened"));
        assertRule(() -> as(FINANCE, () -> corrections.requestReturn(issued.invoiceId(), "CEM-P3-50", BigDecimal.ONE, "Another")),
                "ALREADY_REQUESTED");
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Seen the bags"));
        as(FM, () -> approvals.decide(request, true, "Approved"));

        Map<String, Object> n = jdbc.sql("SELECT total, to_account, return_status, return_tonnes FROM receivables.credit_notes WHERE id = :id")
                .param("id", cn).query().singleRow();
        assertThat((BigDecimal) n.get("total")).isEqualByComparingTo(total.multiply(new BigDecimal("0.4")).setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat((BigDecimal) n.get("to_account")).as("the invoice was paid: all of it to the account").isEqualByComparingTo((BigDecimal) n.get("total"));
        assertThat(n.get("return_status")).isEqualTo("AWAITING_STORE");
        assertThat((BigDecimal) n.get("return_tonnes")).isEqualByComparingTo("0.200");

        assertRule(() -> as(FINANCE, () -> corrections.requestReturn(issued.invoiceId(), "CEM-P3-50", new BigDecimal("7"), "More came back")), "MORE_THAN_SOLD");
        assertThat(as(WAREHOUSE, salesReturns::awaiting)).anySatisfy(r -> assertThat(r.creditNoteId()).isEqualTo(cn));

        BigDecimal cogsBefore = ledger.balance(AccountPurpose.COST_OF_SALES, null, null, null);
        Map<String, Object> received = as(WAREHOUSE, () -> salesReturns.receive(cn, new SalesReturns.ReceiveInput(null, null)));
        assertThat((BigDecimal) received.get("cost")).as("0.2 t at GHS 900").isEqualByComparingTo("180.00");
        assertThat(ledger.balance(AccountPurpose.COST_OF_SALES, null, null, null)).isEqualByComparingTo(cogsBefore.subtract(new BigDecimal("180.00")));
        assertThat(jdbc.sql("""
                SELECT quantity FROM inventory.movements WHERE source_type = 'CREDIT_NOTE' AND source_id = :id AND kind = 'SALES_RETURN'
                """).param("id", cn).query(BigDecimal.class).single()).isEqualByComparingTo("4");
        assertRule(() -> as(WAREHOUSE, () -> salesReturns.receive(cn, null)), "NOT_AWAITED");
    }

    /* ================================================================ 13. volume rebates */

    @Test
    void aVolumeRebateIsWorkedOutAtMonthEndAndCreditedToTheAccount() {
        CustomerView c = distributor();
        YearMonth last = YearMonth.from(LocalDate.now()).minusMonths(1);
        InvoiceService.Issued issued = invoice(c, 300, "DN-P3-REB"); // 15 t
        // The system never backdates an issued invoice; the test does, to put the sale in last month.
        jdbc.sql("ALTER TABLE billing.invoices DISABLE TRIGGER trg_invoices_locked").update();
        try {
            jdbc.sql("UPDATE billing.invoices SET invoice_date = :d WHERE id = :id").param("d", last.atDay(10)).param("id", issued.invoiceId()).update();
        } finally {
            jdbc.sql("ALTER TABLE billing.invoices ENABLE TRIGGER trg_invoices_locked").update();
        }

        assertRule(() -> as(SALES_MANAGER, () -> rebates.create(new Rebates.AgreementInput(c.id(), "MONTH", last.atDay(1), null,
                List.of(new Rebates.Tier(new BigDecimal("20"), new BigDecimal("8")), new Rebates.Tier(new BigDecimal("10"), new BigDecimal("5"))), null))),
                "BAD_TIER");
        as(SALES_MANAGER, () -> rebates.create(new Rebates.AgreementInput(c.id(), "MONTH", last.atDay(1), null,
                List.of(new Rebates.Tier(new BigDecimal("10"), new BigDecimal("5")), new Rebates.Tier(new BigDecimal("20"), new BigDecimal("8"))),
                "Depot growth deal")));
        assertRule(() -> as(SALES_MANAGER, () -> rebates.create(new Rebates.AgreementInput(c.id(), "QUARTER", last.atDay(1), null,
                List.of(new Rebates.Tier(new BigDecimal("1"), new BigDecimal("1"))), null))), "OVERLAP");
        assertRule(() -> as(FINANCE, () -> rebates.workOut(YearMonth.from(LocalDate.now()))), "PERIOD_NOT_OVER");

        assertThat(as(FINANCE, () -> rebates.workOut(last))).isGreaterThanOrEqualTo(1);
        assertThat(as(FINANCE, () -> rebates.workOut(last))).as("worked out once").isZero();
        Map<String, Object> due = as(FINANCE, () -> rebates.rebates("DUE")).stream()
                .filter(r -> c.id().equals(r.get("customer_id"))).findFirst().orElseThrow();
        assertThat((BigDecimal) due.get("tonnes")).isEqualByComparingTo("15.000");
        assertThat((BigDecimal) due.get("net")).as("15 t at GHS 5").isEqualByComparingTo("75.00");

        UUID cn = as(FINANCE, () -> rebates.raise((UUID) due.get("id")));
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        BigDecimal depositsBefore = ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, c.id(), null, null);
        BigDecimal rebatesBefore = ledger.balance(AccountPurpose.VOLUME_REBATES, null, null, null);
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        as(FM, () -> approvals.decide(request, true, "Approved"));

        Map<String, Object> n = jdbc.sql("SELECT kind, total, to_account, status FROM receivables.credit_notes WHERE id = :id")
                .param("id", cn).query().singleRow();
        assertThat(n.get("kind")).isEqualTo("REBATE");
        assertThat(n.get("status")).isEqualTo("APPROVED");
        assertThat(ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, c.id(), null, null).subtract(depositsBefore))
                .isEqualByComparingTo((BigDecimal) n.get("total"));
        assertThat(ledger.balance(AccountPurpose.VOLUME_REBATES, null, null, null).subtract(rebatesBefore).abs())
                .as("the rebate posts to its own account").isEqualByComparingTo("75.00");
        assertThat(jdbc.sql("SELECT status FROM receivables.rebates WHERE id = :id").param("id", due.get("id")).query(String.class).single())
                .isEqualTo("CREDITED");
    }

    /* ================================================================ helpers */

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "P3 distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("5000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private void assign(CustomerView c, CurrentUser officer) {
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", officer.id()).param("n", officer.displayName()).update();
    }

    private static Sales.OrderInput order(CustomerView c, int bags, LocalDate date, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-P3-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                date, null, null, submit);
    }

    private static SpecialPrices.RequestInput ask(int price, String reason) {
        return new SpecialPrices.RequestInput(List.of(new SpecialPrices.PriceLine("CEM-P3-50", BigDecimal.valueOf(price))), reason);
    }

    private UUID approvalOf(UUID orderId) {
        return jdbc.sql("SELECT approval_request_id FROM sales.price_requests WHERE order_id = :o AND status = 'PENDING'")
                .param("o", orderId).query(UUID.class).single();
    }

    private InvoiceService.Issued invoice(CustomerView c, int bags, String ref) {
        BillableEvent event = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()),
                OffsetDateTime.now(), c.id().toString(), null,
                List.of(new BillableEvent.DeliveryLine("CEM-P3-50", BigDecimal.valueOf(bags), "BAG", null, null)), null, Map.of());
        as(FINANCE, () -> billing.ingest(event));
        var run = as(FINANCE, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        return as(FINANCE, () -> invoices.issue(run.invoiceIds().getFirst()));
    }

    private void pay(CustomerView c, BigDecimal amount) {
        as(FINANCE, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER", amount, BigDecimal.ZERO,
                null, null, null, "TRF-" + Ids.newToken().substring(0, 8), null, OffsetDateTime.now(), null, null, null, null)));
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("condition not met within 15 s");
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
