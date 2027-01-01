package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.collections.internal.CollectionsService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.internal.StatementMailer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * A customer with an e-mail address gets each money document as a designed e-mail: the invoice as it's issued, the
 * receipt as the payment posts, the statement, and the payment reminder, each with its PDF.
 */
@SpringBootTest
@ActiveProfiles("test")
class CustomerEmailIntegrationTest {

    static final CurrentUser OFFICER = FinanceFlowIntegrationTest.person("t-officer", "Test Officer", Roles.FINANCE_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired StatementMailer statements;
    @Autowired CollectionsService collections;
    @Autowired FinanceClock clock;

    UUID priceList;

    @BeforeEach
    void setUp() {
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
    void invoicesReceiptsStatementsAndRemindersAreEmailedInTheDesign() {
        String tag = Ids.newToken().substring(0, 6).toLowerCase();
        String email = "accounts@mail-" + tag + ".example";
        CustomerView c = as(OFFICER, () -> customers.create(new CustomerService.CustomerInput(null, "Mail test " + tag, null, "DISTRIBUTOR",
                "ACCOUNT", 30, new BigDecimal("1000000"), "DAILY", priceList, true, false, false, email, null, null, null, null, null, null)));

        // Invoice: issued, then e-mailed with the stored invoice PDF attached.
        BillableEvent delivery = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", "DN-MAIL-" + tag), OffsetDateTime.now(),
                c.id().toString(), null, List.of(new BillableEvent.DeliveryLine("CEM-TEST-50", BigDecimal.valueOf(100), "BAG", null, null)), null, Map.of());
        as(OFFICER, () -> billing.ingest(delivery));
        var run = as(OFFICER, () -> runs.run(new BillingRunService.RunScope(null, LocalDate.now().plusDays(1), List.of(c.id()), null)));
        InvoiceService.Issued issued = as(OFFICER, () -> invoices.issue(run.invoiceIds().getFirst()));
        Map<String, Object> invoice = awaitRow("SELECT * FROM notifications.outbox WHERE template = 'invoice' AND related_id = :i", issued.invoiceId());
        assertThat(invoice.get("recipient")).isEqualTo(email);
        assertThat((String) invoice.get("subject")).contains(issued.invoiceNo());
        assertThat((String) invoice.get("html")).contains("cid:logo").contains("Stay safe.").contains("Mail test " + tag).contains("GH₵ 9,000.00");
        assertThat((String) invoice.get("body")).contains(issued.invoiceNo()).doesNotContain("<");
        assertThat(files((UUID) invoice.get("id"))).containsExactly("INVOICE " + issued.invoiceNo() + ".pdf");

        // Receipt: the payment posts, the receipt goes with its PDF and says what's still to pay.
        var receipt = as(OFFICER, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "MTN_MOMO", new BigDecimal("4000.00"),
                null, null, null, null, "MAIL-" + tag, null, OffsetDateTime.now(), null, null, null, null)));
        Map<String, Object> paid = awaitRow("SELECT * FROM notifications.outbox WHERE template = 'receipt' AND related_id = :i", receipt.receiptId());
        assertThat(paid.get("recipient")).isEqualTo(email);
        assertThat((String) paid.get("html")).contains("GH₵ 4,000.00").contains("MTN Mobile Money").contains("GH₵ 5,000.00 still to pay");
        assertThat(files((UUID) paid.get("id"))).containsExactly("RECEIPT " + receipt.receiptNo() + ".pdf");

        // Statement: today's activity, with the statement PDF made and attached there and then.
        LocalDate today = clock.today();
        statements.send(today.plusDays(1));
        Map<String, Object> statement = jdbc.sql("SELECT * FROM notifications.outbox WHERE dedupe_key = :k")
                .param("k", "statement:" + c.id() + ":" + today + ":" + today).query().singleRow();
        assertThat(statement.get("template")).isEqualTo("statement");
        assertThat((String) statement.get("html")).contains("You owe").contains("GH₵ 5,000.00");
        List<Map<String, Object>> pdf = jdbc.sql("SELECT filename, length(content) AS size FROM notifications.outbox_files WHERE outbox_id = :o")
                .param("o", statement.get("id")).query().listOfRows();
        assertThat(pdf).hasSize(1);
        assertThat((String) pdf.getFirst().get("filename")).startsWith("Statement ").endsWith(".pdf");
        assertThat(((Number) pdf.getFirst().get("size")).intValue()).isGreaterThan(1000);

        // Reminder: eight days overdue, with the invoice attached.
        jdbc.sql("UPDATE billing.invoices SET due_date = :d WHERE id = :i").param("d", today.minusDays(8)).param("i", issued.invoiceId()).update();
        collections.sendReminders();
        Map<String, Object> reminder = jdbc.sql("SELECT * FROM notifications.outbox WHERE template = 'reminder' AND related_id = :i")
                .param("i", issued.invoiceId()).query().singleRow();
        assertThat(reminder.get("recipient")).isEqualTo(email);
        assertThat((String) reminder.get("html")).contains("is overdue").contains("8 days overdue").contains("GH₵ 5,000.00");
        assertThat(files((UUID) reminder.get("id"))).containsExactly("INVOICE " + issued.invoiceNo() + ".pdf");
    }

    /** Each attachment as "DOC_TYPE filename" (or just the filename when its bytes are stored with it). */
    private List<String> files(UUID outboxId) {
        return jdbc.sql("SELECT coalesce(doc_type || ' ', '') || filename FROM notifications.outbox_files WHERE outbox_id = :o ORDER BY position")
                .param("o", outboxId).query(String.class).list();
    }

    /** A row written by a background listener, waited for up to 15 seconds. */
    private Map<String, Object> awaitRow(String sql, UUID id) {
        long until = System.currentTimeMillis() + 15_000;
        while (true) {
            List<Map<String, Object>> rows = jdbc.sql(sql).param("i", id).query().listOfRows();
            if (!rows.isEmpty()) {
                return rows.getFirst();
            }
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("no row within 15 s: " + sql);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private static <T> T as(CurrentUser user, java.util.function.Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }
}
