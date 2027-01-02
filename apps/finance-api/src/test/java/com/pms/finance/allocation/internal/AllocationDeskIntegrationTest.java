package com.pms.finance.allocation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesApi.CreditLine;
import com.pms.finance.receivables.ReceivablesApi.CreditSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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

/**
 * The cash allocation desk against a real PostgreSQL: money held for trucks being loaded is never spent, each
 * application records which receipt paid which invoice, undo is direct the same day and through Approvals later,
 * settle-all, the nightly auto-apply, a withholding certificate on its own, and the payment advice PDF.
 */
@SpringBootTest
@ActiveProfiles("test")
class AllocationDeskIntegrationTest {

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

    static final CurrentUser OFFICER = person("a-officer", "Desk Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser SUPERVISOR = person("a-supervisor", "Desk Supervisor", Roles.FINANCE_SUPERVISOR);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired ApprovalService approvals;
    @Autowired AllocationDesk desk;
    @Autowired AllocationService service;
    @Autowired Remittances remittances;

    UUID priceList;

    @BeforeEach
    void setUp() {
        as(OFFICER, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-ALLOC-50", "Allocation cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'ALLOC-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'ALLOC-STD', 'Allocation prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-ALLOC-50', 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void heldMoneyIsNeverSpentAndEachLineSaysWhichReceiptPaidIt() {
        CustomerView c = customer(false);
        UUID first = invoice(c, "DN-AL-1", 100);   // 9,000.00
        UUID second = invoice(c, "DN-AL-2", 50);   // 4,500.00
        UUID r1 = deposit(c, "6000.00");
        UUID r2 = deposit(c, "2000.00");
        hold(c, "1500.00");

        Map<String, Object> wb = desk.workbench(c.id());
        assertThat((BigDecimal) wb.get("credit")).isEqualByComparingTo("8000.00");
        assertThat((BigDecimal) wb.get("held")).isEqualByComparingTo("1500.00");
        assertThat((BigDecimal) wb.get("available")).isEqualByComparingTo("6500.00");

        assertThatThrownBy(() -> as(OFFICER, () -> service.apply(c.id(), List.of(new CreditLine(first, new BigDecimal("7000.00"), null)), "MANUAL")))
                .as("the 1,500 held for loading trucks cannot be spent").isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("held for trucks");
        assertThatThrownBy(() -> as(OFFICER, () -> service.apply(c.id(), List.of(new CreditLine(first, new BigDecimal("2500.00"), r2)), "MANUAL")))
                .as("a receipt cannot pay more than it has left").isInstanceOf(BusinessRuleException.class);

        Map<String, Object> done = as(OFFICER, () -> service.apply(c.id(), List.of(
                new CreditLine(first, new BigDecimal("5000.00"), r1),
                new CreditLine(second, new BigDecimal("1500.00"), r2)), "MANUAL"));
        assertThat((BigDecimal) done.get("applied")).isEqualByComparingTo("6500.00");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("1500.00");
        assertThat(billing.balance(first).balance()).isEqualByComparingTo("4000.00");
        assertThat(billing.balance(second).balance()).isEqualByComparingTo("3000.00");

        UUID batch = (UUID) done.get("batchId");
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.allocations WHERE batch_id = :b AND source_receipt_id = :r")
                .param("b", batch).param("r", r1).query(Long.class).single()).isEqualTo(1L);
        List<CreditSource> sources = receivables.creditSources(c.id());
        assertThat(sources).extracting(CreditSource::receiptId).containsExactly(r1, r2);
        assertThat(sources).extracting(CreditSource::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1000.00"), new BigDecimal("500.00"));

        waitFor(() -> jdbc.sql("SELECT document_id IS NOT NULL FROM receivables.allocation_batches WHERE id = :b")
                .param("b", batch).query(Boolean.class).single());
        assertThat(remittances.pdf(batch)).as("the payment advice renders").startsWith("%PDF".getBytes());
        assertThat(jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE related_id = :b").param("b", batch).query(Long.class).single())
                .as("the distributor is told").isPositive();
        assertTrialBalanceAgrees();
    }

    @Test
    void undoIsDirectTheSameDayAndThroughApprovalsAfter() {
        CustomerView c = customer(false);
        UUID inv = invoice(c, "DN-AL-U", 100);
        deposit(c, "3000.00");

        Map<String, Object> a = as(OFFICER, () -> service.apply(c.id(), List.of(new CreditLine(inv, new BigDecimal("3000.00"), null)), "OLDEST"));
        UUID batch = (UUID) a.get("batchId");
        assertThatThrownBy(() -> as(OFFICER, () -> service.undo(batch, ""))).isInstanceOf(BusinessRuleException.class);
        assertThat(as(OFFICER, () -> service.undo(batch, "Wrong distributor"))).containsEntry("status", "UNDONE");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("3000.00");
        assertThat(billing.balance(inv).balance()).isEqualByComparingTo("9000.00");
        assertThatThrownBy(() -> as(OFFICER, () -> service.undo(batch, "Again"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already");

        Map<String, Object> b = as(OFFICER, () -> service.apply(c.id(), List.of(new CreditLine(inv, new BigDecimal("2000.00"), null)), "MANUAL"));
        UUID older = (UUID) b.get("batchId");
        jdbc.sql("UPDATE receivables.allocation_batches SET created_at = now() - interval '2 days' WHERE id = :b").param("b", older).update();
        Map<String, Object> requested = as(OFFICER, () -> service.undo(older, "Applied to the wrong invoice"));
        assertThat(requested).containsEntry("status", "REQUESTED");
        assertThat(receivables.depositBalance(c.id())).as("nothing changes until approved").isEqualByComparingTo("1000.00");
        assertThatThrownBy(() -> as(OFFICER, () -> service.undo(older, "Once more"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("waiting for approval");

        UUID request = jdbc.sql("SELECT id FROM approvals.requests WHERE subject_id = :b AND status = 'PENDING'").param("b", older)
                .query(UUID.class).single();
        as(SUPERVISOR, () -> approvals.decide(request, true, "ok"));
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("3000.00");
        assertThat(jdbc.sql("SELECT undone_at IS NOT NULL FROM receivables.allocation_batches WHERE id = :b").param("b", older)
                .query(Boolean.class).single()).isTrue();
        assertTrialBalanceAgrees();
    }

    @Test
    void settleAllAndTheNightlyAutoApplyPayTheOldestFirst() {
        CustomerView c = customer(false);
        UUID old = invoice(c, "DN-AL-S1", 20);    // 1,800.00
        UUID newer = invoice(c, "DN-AL-S2", 20);  // 1,800.00
        deposit(c, "2500.00");

        Map<String, Object> plan = desk.settleAllPlan();
        @SuppressWarnings("unchecked")
        Map<String, Object> mine = ((List<Map<String, Object>>) plan.get("customers")).stream()
                .filter(m -> c.id().equals(m.get("customerId"))).findFirst().orElseThrow();
        assertThat((BigDecimal) mine.get("applying")).isEqualByComparingTo("2500.00");
        @SuppressWarnings("unchecked")
        List<AllocationDesk.PlanLine> lines = (List<AllocationDesk.PlanLine>) mine.get("lines");
        assertThat(lines.getFirst().invoiceId()).isEqualTo(old);
        assertThat(lines.getFirst().closes()).isTrue();

        Map<String, Object> result = as(OFFICER, () -> service.settleAll(List.of(new AllocationService.CustomerPlan(c.id(),
                lines.stream().map(l -> new CreditLine(l.invoiceId(), l.amount(), null)).toList()))));
        assertThat(result).containsEntry("settled", 1);
        assertThat(billing.balance(old).status()).isEqualTo("PAID");
        assertThat(billing.balance(newer).balance()).isEqualByComparingTo("1100.00");

        deposit(c, "1100.00");
        as(OFFICER, () -> service.setAutoApply(c.id(), true));
        Map<String, Object> night = service.runAutoApply();
        assertThat((Integer) night.get("settled")).isGreaterThanOrEqualTo(1);
        assertThat(billing.balance(newer).status()).isEqualTo("PAID");
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.allocation_batches WHERE customer_id = :c AND auto AND created_name = 'Nightly auto-apply'")
                .param("c", c.id()).query(Long.class).single()).isEqualTo(1L);
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0.00");

        assertThat(remittances.closeOutPdf(LocalDate.now(java.time.ZoneId.of("Africa/Accra")))).startsWith("%PDF".getBytes());
        assertTrialBalanceAgrees();
    }

    @Test
    void aWithholdingCertificateOnItsOwnSettlesOnlyWhatWasWithheld() {
        CustomerView c = customer(true);
        UUID inv = invoice(c, "DN-AL-W", 100);
        assertThatThrownBy(() -> as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "WITHHOLDING",
                new BigDecimal("50.00"), new BigDecimal("100.00"), "WHT-1", null, null, "WHT-1", null, OffsetDateTime.now(), null,
                List.of(new ReceivablesApi.Allocation(inv, new BigDecimal("150.00"))), null, null))))
                .isInstanceOf(BusinessRuleException.class);
        var r = as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "WITHHOLDING",
                BigDecimal.ZERO, new BigDecimal("100.00"), "WHT-CERT-" + Ids.newToken().substring(0, 6), null, null,
                "WHT-" + Ids.newToken().substring(0, 6), null, OffsetDateTime.now(), null,
                List.of(new ReceivablesApi.Allocation(inv, new BigDecimal("100.00"))), null, null)));
        assertThat(r.applied()).isEqualByComparingTo("100.00");
        assertThat(billing.balance(inv).balance()).isEqualByComparingTo("8900.00");
        assertTrialBalanceAgrees();
    }

    @Test
    void theWorklistRanksDistributorsWithFreeCredit() {
        CustomerView c = customer(false);
        invoice(c, "DN-AL-Q", 10);
        deposit(c, "400.00");
        Map<String, Object> q = desk.queue();
        @SuppressWarnings("unchecked")
        Map<String, Object> row = ((List<Map<String, Object>>) q.get("rows")).stream().filter(m -> c.id().equals(m.get("id")))
                .findFirst().orElseThrow();
        assertThat((BigDecimal) row.get("available")).isEqualByComparingTo("400.00");
        assertThat((List<?>) row.get("reasons")).isNotEmpty();
        // The row carries its oldest-first split, so the worklist can apply it in one click.
        @SuppressWarnings("unchecked")
        List<AllocationDesk.PlanLine> lines = (List<AllocationDesk.PlanLine>) row.get("lines");
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst().amount()).isEqualByComparingTo("400.00");
        assertThat(lines.getFirst().closes()).isFalse();
        assertThat((BigDecimal) row.get("applies")).isEqualByComparingTo("400.00");
        assertThat(desk.unclaimed()).containsKey("noticeRows");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) q.get("summary");
        assertThat((BigDecimal) summary.get("waiting")).isGreaterThanOrEqualTo(new BigDecimal("400.00"));
    }

    /* ---------------------------------------------------------------- helpers */

    private CustomerView customer(boolean whtAgent) {
        return as(OFFICER, () -> customers.create(new CustomerService.CustomerInput(null, "Desk customer " + Ids.newToken().substring(0, 6),
                null, whtAgent ? "CONTRACTOR" : "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, whtAgent, false,
                "desk-" + Ids.newToken().substring(0, 6) + "@example.com", "0240000000", null, null, null, null, null)));
    }

    /** An issued invoice: bags x 75.00 + 20% levies and VAT. */
    private UUID invoice(CustomerView c, String ref, int bags) {
        as(OFFICER, () -> billing.ingest(new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()),
                OffsetDateTime.now(), c.id().toString(), null,
                List.of(new BillableEvent.DeliveryLine("CEM-ALLOC-50", BigDecimal.valueOf(bags), "BAG", null, null)), null, Map.of())));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        return as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst())).invoiceId();
    }

    /** Money paid in and kept on account (no allocations). */
    private UUID deposit(CustomerView c, String amount) {
        return as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER", new BigDecimal(amount),
                null, null, null, null, "FT-AL-" + Ids.newToken(), null, OffsetDateTime.now(), null, List.of(), null, null))).receiptId();
    }

    /** Money kept for a truck being loaded (a deposit-funded reservation). */
    private void hold(CustomerView c, String amount) {
        jdbc.sql("""
                INSERT INTO creditcontrol.reservations (id, customer_id, order_ref, amount, remaining, status, expires_at, created_by, funding)
                VALUES (:id, :c, 'SO-HELD', :a, :a, 'ACTIVE', now() + interval '1 day', 'test', 'DEPOSIT')
                """).param("id", Ids.newId()).param("c", c.id()).param("a", new BigDecimal(amount)).update();
    }

    private void assertTrialBalanceAgrees() {
        Map<String, Object> tb = jdbc.sql("SELECT sum(debit) AS d, sum(credit) AS c FROM ledger.journal_lines").query().singleRow();
        assertThat((BigDecimal) tb.get("d")).isEqualByComparingTo((BigDecimal) tb.get("c"));
    }

    private static void waitFor(BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("condition not met within 15 s");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static <T> T as(CurrentUser user, java.util.function.Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
