package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.internal.CorrectionsService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * End-to-end finance rules against a real PostgreSQL (the local cluster, or CI's service container):
 * billing to cash, the database-enforced ledger controls, segregation of duties, no double billing
 * under concurrency, and the prepaid wallet.
 */
@SpringBootTest
@ActiveProfiles("test")
class FinanceFlowIntegrationTest {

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
    static final CurrentUser SUPERVISOR = person("t-supervisor", "Test Supervisor", Roles.FINANCE_SUPERVISOR);
    static final CurrentUser MANAGER = person("t-manager", "Test Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser SALES_MANAGER = person("t-sales-manager", "Test Sales Manager", Roles.SALES_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired com.pms.finance.receivables.internal.ReceivablesQueries transactionLists;
    @Autowired com.pms.finance.receivables.StatementsApi statements;
    @Autowired com.pms.finance.portal.internal.PortalService portalAccounts;
    @Autowired CorrectionsService corrections;
    @Autowired ApprovalService approvals;
    @Autowired CreditControlApi credit;
    @Autowired LedgerApi ledger;
    @Autowired AuditService audit;
    @Autowired com.pms.finance.wallets.internal.WalletService wallets;
    @Autowired PlatformTransactionManager transactions;

    TransactionTemplate tx;
    UUID priceList;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactions);
        as(OFFICER, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-TEST-50", "Test cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-STD', 'Test prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-TEST-50', 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void billToCash() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        BillableEvent event = delivery(c, "DN-T-1", 100);
        BillingApi.IntakeResult first = as(OFFICER, () -> billing.ingest(event));
        assertThat(first.status()).isEqualTo("QUEUED_FOR_BILLING");
        assertThat(as(OFFICER, () -> billing.ingest(event)).status()).as("the same delivery is recorded once").isEqualTo("DUPLICATE");

        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        assertThat(run.drafts()).isEqualTo(1);
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        // 100 bags x 75.00 = 7,500.00 + 20% (NHIL 2.5 + GETFund 2.5 + VAT 15) = 9,000.00
        assertThat(issued.total()).isEqualByComparingTo("9000.00");
        assertThat(ledger.balance(AccountPurpose.RECEIVABLES, c.id(), null, null)).isEqualByComparingTo("9000.00");
        assertThat(ledger.balance(AccountPurpose.VAT_OUTPUT, null, null, null)).isGreaterThanOrEqualTo(new BigDecimal("1125.00"));

        var receipt = as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER",
                new BigDecimal("4000.00"), null, null, null, null, "FT-T-1", null, OffsetDateTime.now(), null, null, null, null)));
        assertThat(receipt.applied()).isEqualByComparingTo("4000.00");
        assertThat(billing.balance(issued.invoiceId()).status()).isEqualTo("PART_PAID");
        var summary = transactionLists.receiptSummary();
        assertThat((BigDecimal) summary.get("today_amount")).isGreaterThanOrEqualTo(new BigDecimal("4000.00"));
        assertThat(((Number) summary.get("today_count")).intValue()).isPositive();
        assertThat((java.util.List<?>) summary.get("byMethod")).isNotEmpty();

        UUID cn = as(OFFICER, () -> corrections.requestCreditNote(issued.invoiceId(), "PARTIAL", new BigDecimal("600.00"), "Damaged bags"));
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        assertThatThrownBy(() -> as(OFFICER, () -> approvals.decide(request, true, null)))
                .as("nobody approves their own request").isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> as(SUPERVISOR, () -> approvals.decide(request, true, "ok")))
                .as("a finance supervisor no longer approves credit notes").isInstanceOf(BusinessRuleException.class);
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        assertThat(billing.balance(issued.invoiceId()).balance()).as("not credited until the finance manager approves").isEqualByComparingTo("5000.00");
        as(MANAGER, () -> approvals.decide(request, true, "ok"));
        BillingApi.InvoiceBalance after = billing.balance(issued.invoiceId());
        assertThat(after.balance()).isEqualByComparingTo("4400.00");
        assertThat(ledger.balance(AccountPurpose.RECEIVABLES, c.id(), null, null)).isEqualByComparingTo("4400.00");
        assertThat(audit.verify()).containsEntry("intact", true);
        assertTrialBalanceAgrees();
    }

    @Test
    void aStatementShowsTheMoneyReceivedAndTheWithheldTaxApartAndTiesToTheLedger() throws Exception {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        jdbc.sql("UPDATE customers.customers SET category = 'CONSTRUCTION', wht_agent = true, vat_withholding_agent = true WHERE id = :id").param("id", c.id()).update();
        as(OFFICER, () -> billing.ingest(delivery(c, "DN-ST-1", 100)));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        assertThat(issued.total()).isEqualByComparingTo("9000.00");
        // 7,500.00 before tax: 3% WHT (225.00) and 7% VAT withheld (525.00) come off what the customer transfers.
        String ref = "FT-ST-" + Ids.newToken().substring(0, 6);
        as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER", new BigDecimal("8250.00"),
                new BigDecimal("225.00"), "WHT-ST-1", new BigDecimal("525.00"), "VWH-ST-1", ref, null, OffsetDateTime.now(), null, null, null, null)));
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Africa/Accra"));
        var st = transactionLists.statement(c.id(), today.minusDays(1), today);
        assertThat(st.lines()).extracting(l -> l.type()).containsExactly("INVOICE", "RECEIPT", "WHT", "VAT_WITHHELD");
        assertThat(st.lines().get(1).credit()).as("the money actually received").isEqualByComparingTo("8250.00");
        assertThat(st.lines().get(1).description()).contains(ref).doesNotContain("WHT");
        assertThat(st.lines().get(2).credit()).isEqualByComparingTo("225.00");
        assertThat(st.lines().get(2).description()).isEqualTo("WHT deducted · certificate WHT-ST-1");
        assertThat(st.lines().get(3).credit()).isEqualByComparingTo("525.00");
        assertThat(st.closing()).isEqualByComparingTo("0.00");
        assertThat(st.period().charges()).isEqualByComparingTo("9000.00");
        assertThat(st.period().paid()).isEqualByComparingTo("8250.00");
        assertThat(st.period().wht()).isEqualByComparingTo("225.00");
        assertThat(st.period().vatWithheld()).isEqualByComparingTo("525.00");

        // A credit note on a paid invoice goes to the customer's account: the statement shows it, and owes them that much.
        UUID cn = as(OFFICER, () -> corrections.requestCreditNote(issued.invoiceId(), "PARTIAL", new BigDecimal("600.00"), "Damaged bags"));
        UUID request = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
        as(SALES_MANAGER, () -> approvals.decide(request, true, "Reviewed"));
        as(MANAGER, () -> approvals.decide(request, true, "ok"));
        var after = transactionLists.statement(c.id(), today.minusDays(1), today);
        assertThat(after.lines().getLast().type()).isEqualTo("CREDIT_NOTE");
        assertThat(after.lines().getLast().credit()).isEqualByComparingTo("600.00");
        assertThat(after.lines().getLast().description()).contains("600.00 to your account");
        assertThat(after.closing()).as("in credit by the credit note").isEqualByComparingTo("-600.00");
        assertThat(after.credit()).as("money on account").isEqualByComparingTo("600.00");
        assertThat(after.closing()).as("closing = what invoices still owe less money on account")
                .isEqualByComparingTo(after.ageing().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).subtract(after.credit()));
        assertThat(after.period().credited()).isEqualByComparingTo("600.00");

        // A statement for yesterday reads as it stood then: nothing invoiced, nothing owed.
        var before = transactionLists.statement(c.id(), today.minusDays(2), today.minusDays(1));
        assertThat(before.lines()).isEmpty();
        assertThat(before.ageing().values()).allSatisfy(v -> assertThat(v).isEqualByComparingTo("0"));
        assertThat(before.overdue()).isEqualByComparingTo("0");

        byte[] pdf = as(OFFICER, () -> statements.statementPdf(c.id(), today.minusDays(1), today));
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            // Labels are drawn letter-spaced ("C U S T O M E R"), so compare without spaces.
            String squeezed = text.replaceAll("\\s+", "").toLowerCase();
            assertThat(squeezed).contains("customer", "moneyonaccount", "thisperiod", "debit", "paymentsreceived", "whtdeducted", "vatwithheld")
                    .doesNotContain("distributor", "unusedcredit");
            assertThat(text).contains("8,250.00", "225.00", "525.00");
        }
    }

    @Test
    void theDatabaseRefusesAnUnbalancedEntry() {
        UUID id = Ids.newId();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            String period = LocalDate.now().toString().substring(0, 7);
            jdbc.sql("INSERT INTO ledger.fiscal_periods (period, fiscal_year, starts_on, ends_on) VALUES (:p, 2026, current_date, current_date) ON CONFLICT DO NOTHING")
                    .param("p", period).update();
            jdbc.sql("INSERT INTO ledger.journal_entries (id, entry_no, entry_date, period, source_type, total) VALUES (:id, :no, current_date, :p, 'test', 100)")
                    .param("id", id).param("no", "JE-TEST-" + id).param("p", period).update();
            jdbc.sql("INSERT INTO ledger.journal_lines (entry_id, line_no, entry_date, account_code, debit) VALUES (:id, 1, current_date, '1000', 100)")
                    .param("id", id).update();
            jdbc.sql("INSERT INTO ledger.journal_lines (entry_id, line_no, entry_date, account_code, credit) VALUES (:id, 2, current_date, '4000', 90)")
                    .param("id", id).update();
        })).rootCause().hasMessageContaining("does not balance");
    }

    @Test
    void postedLinesAndTheAuditTrailCannotBeChanged() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "CASH", new BigDecimal("50.00"), null, null,
                null, null, null, null, OffsetDateTime.now(), null, null, null, null)));
        assertThatThrownBy(() -> jdbc.sql("UPDATE ledger.journal_lines SET debit = debit + 1").update())
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM platform.audit_log").update()).hasMessageContaining("cannot be changed");
    }

    @Test
    void overlappingBillingRunsBillEachDeliveryOnce() throws Exception {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        for (int i = 0; i < 12; i++) {
            BillableEvent e = delivery(c, "DN-C-" + i, 40);
            as(OFFICER, () -> billing.ingest(e));
        }
        var scope = new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null);
        CompletableFuture<Integer> a = CompletableFuture.supplyAsync(() -> as(OFFICER, () -> safeRun(scope)));
        CompletableFuture<Integer> b = CompletableFuture.supplyAsync(() -> as(OFFICER, () -> safeRun(scope)));
        int billed = a.get() + b.get();
        assertThat(billed).isEqualTo(12);
        long lines = jdbc.sql("""
                SELECT count(*) FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id
                WHERE i.customer_id = :c AND l.active_item_id IS NOT NULL
                """).param("c", c.id()).query(Long.class).single();
        assertThat(lines).isEqualTo(12);
    }

    private int safeRun(BillingRunService.RunScope scope) {
        try {
            return runs.run(scope).items();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    @Test
    void prepaidCustomersLoadOnlyWhatTheirWalletCovers() {
        CustomerView c = customer("PREPAID", "PER_DELIVERY");
        CreditControlApi.CreditDecision refused = as(OFFICER, () -> credit.check(
                new CreditControlApi.CheckRequest(c.id().toString(), new BigDecimal("9000.00"), null, true, null)));
        assertThat(refused.decision()).isEqualTo("HOLD");
        assertThat(refused.reasons()).contains("PAYMENT_REQUIRED");

        as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "MTN_MOMO", new BigDecimal("10000.00"), null,
                null, null, null, "MP-T-" + Ids.newToken().substring(0, 6), null, OffsetDateTime.now(), null, List.of(), null, null)));
        CreditControlApi.CreditDecision ok = as(OFFICER, () -> credit.check(
                new CreditControlApi.CheckRequest(c.id().toString(), new BigDecimal("9000.00"), null, true, null)));
        assertThat(ok.decision()).isEqualTo("APPROVED");
        assertThat(ok.reservationId()).isNotNull();

        BillingApi.IntakeResult r = as(OFFICER, () -> billing.ingest(delivery(c, "DN-P-1", 100)));
        assertThat(r.status()).isEqualTo("INVOICED");
        waitFor(() -> "PAID".equals(billing.balance(r.invoiceId()).status()));
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("1000.00");
        assertTrialBalanceAgrees();
    }

    @Test
    void manualWalletSettlementAppliesCreditAndDoesNotApplyItTwice() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        as(OFFICER, () -> billing.ingest(delivery(c, "DN-WALLET-MANUAL", 100)));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        var issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER",
                new BigDecimal("10000.00"), null, null, null, null, "WALLET-MANUAL-" + Ids.newToken(), null,
                OffsetDateTime.now(), null, List.of(), null, null)));

        assertThat(as(OFFICER, () -> wallets.settleOpenInvoices(c.id()))).isEqualByComparingTo(issued.total());
        assertThat(billing.balance(issued.invoiceId()).status()).isEqualTo("PAID");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("1000.00");
        assertThat(as(OFFICER, () -> wallets.settleOpenInvoices(c.id()))).isEqualByComparingTo("0.00");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("1000.00");
        assertTrialBalanceAgrees();
    }

    @Test
    void aPaymentIdCannotMoveMoneyBetweenCustomersAndReferenceCaseCannotPostTwice(){
        CustomerView c=customer("PREPAID","PER_DELIVERY"),other=customer("PREPAID","PER_DELIVERY");
        String ref="CaseRef-"+Ids.newToken(),payment="payment-"+Ids.newToken();
        var command=new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("10000"),null,null,null,null,ref,null,OffsetDateTime.now(),payment,List.of(),null,null);
        var first=as(OFFICER,()->receivables.recordReceipt(command));
        assertThat(as(OFFICER,()->receivables.recordReceipt(command)).receiptId()).isEqualTo(first.receiptId());
        assertThatThrownBy(()->as(OFFICER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(other.id(),"BANK_TRANSFER",new BigDecimal("10000"),null,null,null,null,ref,null,OffsetDateTime.now(),payment,List.of(),null,null))))
            .isInstanceOf(BusinessRuleException.class).hasMessageContaining("payment ID");
        assertThatThrownBy(()->as(OFFICER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("10000"),null,null,null,null,ref.toUpperCase(java.util.Locale.ROOT),null,OffsetDateTime.now(),null,List.of(),null,null))))
            .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already been receipted");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("10000");
        assertThat(receivables.depositBalance(other.id())).isEqualByComparingTo("0");
        assertTrialBalanceAgrees();
    }

    @Test
    void newBackdatedReceiptsAppearFirstAndEqualTimestampsHaveStablePages(){
        CustomerView c=customer("PREPAID","PER_DELIVERY");
        var old=as(OFFICER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("100"),null,null,null,null,"OLD-"+Ids.newToken(),null,OffsetDateTime.now(),null,List.of(),null,null)));
        var latest=as(OFFICER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("200"),null,null,null,null,"NEW-"+Ids.newToken(),null,OffsetDateTime.now().minusDays(1),null,List.of(),null,null)));
        var first=transactionLists.receipts(c.id(),null,null,null,null,null,0,1);
        var second=transactionLists.receipts(c.id(),null,null,null,null,null,1,1);
        assertThat(first.items()).extracting(r->r.id()).containsExactly(latest.receiptId());
        assertThat(second.items()).extracting(r->r.id()).containsExactly(old.receiptId());
        assertThat(portalAccounts.receipts(c.id()).getFirst().get("id")).isEqualTo(latest.receiptId());
        jdbc.sql("UPDATE receivables.receipts SET created_at=date_trunc('second',now()) WHERE customer_id=:c").param("c",c.id()).update();
        var pageOne=transactionLists.receipts(c.id(),null,null,null,null,null,0,1).items().getFirst().id();
        var pageTwo=transactionLists.receipts(c.id(),null,null,null,null,null,1,1).items().getFirst().id();
        assertThat(pageOne).isNotEqualTo(pageTwo);
        assertThat(transactionLists.receipts(c.id(),null,null,null,null,null,0,1).items().getFirst().id()).isEqualTo(pageOne);
        assertThat(transactionLists.receipts(c.id(),null,null,null,null,null,1,1).items().getFirst().id()).isEqualTo(pageTwo);
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("300");
    }

    /* ---------------------------------------------------------------- helpers */

    private void assertTrialBalanceAgrees() {
        Map<String, Object> tb = jdbc.sql("SELECT sum(debit) AS d, sum(credit) AS c FROM ledger.journal_lines").query().singleRow();
        assertThat((BigDecimal) tb.get("d")).isEqualByComparingTo((BigDecimal) tb.get("c"));
    }

    @Autowired com.pms.finance.documents.internal.DocumentReprints reprints;
    @Autowired com.pms.finance.documents.DocumentsApi documents;

    @Test
    void issuedDocumentsPrintAgainInTheNewDesignAsNewVersionsAndTheOldFileStaysAsIssued() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        as(OFFICER, () -> billing.ingest(delivery(c, "DN-T-REPRINT", 40)));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        var invoiceDoc = printed("INVOICE", issued.invoiceId());
        var receipt = as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER",
                new BigDecimal("1000.00"), null, null, null, null, "FT-T-REPRINT", null, OffsetDateTime.now(), null, null, null, null)));
        var receiptDoc = printed("RECEIPT", receipt.receiptId());
        byte[] issuedBytes = documents.content(receiptDoc.id());
        // As if printed before the eagle letterhead. Stored document rows never change (a trigger refuses it), so the test
        // lifts that guard for this one setup step only; the reprint itself only ever adds versions.
        tx.executeWithoutResult(t -> {
            jdbc.sql("ALTER TABLE documents.documents DISABLE TRIGGER USER").update();
            jdbc.sql("UPDATE documents.documents SET layout = 1 WHERE id IN (:a, :b)").param("a", invoiceDoc.id()).param("b", receiptDoc.id()).update();
            jdbc.sql("ALTER TABLE documents.documents ENABLE TRIGGER USER").update();
        });

        var first = as(OFFICER, () -> reprints.run(1000));
        assertThat(first.byType()).containsEntry("INVOICE", 1).containsEntry("RECEIPT", 1);
        var invoiceNow = documents.latest("INVOICE", issued.invoiceId()).orElseThrow();
        var receiptNow = documents.latest("RECEIPT", receipt.receiptId()).orElseThrow();
        assertThat(invoiceNow.version()).isEqualTo(2);
        assertThat(receiptNow.version()).isEqualTo(2);
        assertThat(receiptNow.verifyToken()).as("the code printed on the first copy still checks out").isEqualTo(receiptDoc.verifyToken());
        assertThat(jdbc.sql("SELECT document_id FROM billing.invoices WHERE id = :id").param("id", issued.invoiceId()).query(UUID.class).single())
                .isEqualTo(invoiceNow.id());
        assertThat(jdbc.sql("SELECT document_id FROM receivables.receipts WHERE id = :id").param("id", receipt.receiptId()).query(UUID.class).single())
                .isEqualTo(receiptNow.id());
        assertThat(documents.content(receiptDoc.id())).as("the issued file is untouched").isEqualTo(issuedBytes);
        assertThat(jdbc.sql("SELECT layout FROM documents.documents WHERE id = :id").param("id", receiptNow.id()).query(Integer.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT layout FROM documents.documents WHERE id = :id").param("id", invoiceNow.id()).query(Integer.class).single()).isEqualTo(3);

        var again = as(OFFICER, () -> reprints.run(1000));
        assertThat(again.byType()).as("already in the new design: left alone").doesNotContainKeys("INVOICE", "RECEIPT");
        assertThat(documents.latest("RECEIPT", receipt.receiptId()).orElseThrow().version()).isEqualTo(2);
    }

    @Autowired com.pms.finance.banking.internal.BankingService banking;

    @Test
    void receiptsAndInvoicesPrintedBeforeTheGcglDesignPrintAgainWithTheirGcglNumbers() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        as(OFFICER, () -> billing.ingest(delivery(c, "DN-T-GCGL", 40)));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        assertThat(issued.invoiceNo()).matches("GCGL-INV-\\d{4}-\\d{6}");
        var invoiceDoc = printed("INVOICE", issued.invoiceId());
        var receipt = as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER",
                new BigDecimal("500.00"), null, null, null, null, "FT-T-GCGL", null, OffsetDateTime.now(), null, null, null, null)));
        var receiptDoc = printed("RECEIPT", receipt.receiptId());
        for (var doc : List.of(invoiceDoc, receiptDoc)) {
            assertThat(jdbc.sql("SELECT layout FROM documents.documents WHERE id = :id").param("id", doc.id()).query(Integer.class).single())
                    .as("printed in the GCGL design from the start").isEqualTo(3);
        }
        // As if printed in the eagle design, before the GCGL number, "Issued by" and the computer-generated note.
        tx.executeWithoutResult(t -> {
            jdbc.sql("ALTER TABLE documents.documents DISABLE TRIGGER USER").update();
            jdbc.sql("UPDATE documents.documents SET layout = 2 WHERE id IN (:a, :b)").param("a", invoiceDoc.id()).param("b", receiptDoc.id()).update();
            jdbc.sql("ALTER TABLE documents.documents ENABLE TRIGGER USER").update();
        });

        var result = as(OFFICER, () -> reprints.run(1000));
        assertThat(result.byType()).containsEntry("RECEIPT", 1).containsEntry("INVOICE", 1);
        var receiptNow = documents.latest("RECEIPT", receipt.receiptId()).orElseThrow();
        var invoiceNow = documents.latest("INVOICE", issued.invoiceId()).orElseThrow();
        assertThat(receiptNow.version()).isEqualTo(2);
        assertThat(invoiceNow.version()).isEqualTo(2);
        assertThat(receiptNow.docNo()).startsWith("GCGL-RCT-");
        assertThat(invoiceNow.docNo()).isEqualTo(issued.invoiceNo());
        assertThat(as(OFFICER, () -> reprints.run(1000)).byType()).as("in the GCGL design now: left alone").doesNotContainKeys("INVOICE", "RECEIPT");

        assertThatThrownBy(() -> jdbc.sql("UPDATE receivables.receipts SET receipt_no = 'X-1' WHERE id = :id").param("id", receipt.receiptId()).update())
                .as("the receipt number lock is back on after the prefix was added to earlier receipts").hasMessageContaining("cannot be edited");
        assertThatThrownBy(() -> jdbc.sql("UPDATE billing.invoices SET invoice_no = 'X-1' WHERE id = :id").param("id", issued.invoiceId()).update())
                .as("the invoice number lock is back on too").hasMessageContaining("cannot be edited");
    }

    @Test
    void aBankLineQuotingTheInvoiceNumberWithoutGcglStillFindsTheInvoice() {
        CustomerView c = customer("ACCOUNT", "PER_DELIVERY");
        as(OFFICER, () -> billing.ingest(delivery(c, "DN-T-BANKNO", 40)));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        String bare = issued.invoiceNo().substring("GCGL-".length());
        UUID account = jdbc.sql("SELECT id FROM banking.bank_accounts WHERE ledger_account=(SELECT code FROM ledger.accounts WHERE purpose='bank') LIMIT 1")
                .query(UUID.class).single();
        String csv = "date,description,reference,amount\n" + LocalDate.now() + ",TRF FROM CUSTOMER " + bare + ",FT-GCGL-" + Ids.newToken().substring(0, 8)
                + "," + issued.total().toPlainString() + "\n";
        Map<String, Object> imp = as(OFFICER, () -> banking.importStatement(account, "in-" + Ids.newToken().substring(0, 6) + ".csv",
                csv.getBytes(java.nio.charset.StandardCharsets.UTF_8), Map.of()));
        Map<String, Object> line = jdbc.sql("SELECT suggested_invoice_id, match_reason FROM banking.statement_lines WHERE import_id = :i")
                .param("i", imp.get("importId")).query().singleRow();
        assertThat(line.get("suggested_invoice_id")).isEqualTo(issued.invoiceId());
        assertThat((String) line.get("match_reason")).contains(issued.invoiceNo());
    }

    /** The document the issuing module prints in the background once the invoice or receipt is committed. */
    private com.pms.finance.documents.DocumentsApi.StoredDocument printed(String type, UUID subject) {
        for (int i = 0; i < 100; i++) {
            var doc = documents.latest(type, subject);
            if (doc.isPresent()) {
                return doc.get();
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError(type + " was not printed");
    }

    private CustomerView customer(String type, String policy) {
        return as(OFFICER, () -> customers.create(new CustomerService.CustomerInput(null, "Test customer " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, 30, new BigDecimal("1000000"), policy, priceList, true, false, false, null, null, null, null,
                null, null, null)));
    }

    private static BillableEvent delivery(CustomerView c, String ref, int bags) {
        return new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()), OffsetDateTime.now(),
                c.id().toString(), null, List.of(new BillableEvent.DeliveryLine("CEM-TEST-50", BigDecimal.valueOf(bags), "BAG", null, null)), null, Map.of());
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
