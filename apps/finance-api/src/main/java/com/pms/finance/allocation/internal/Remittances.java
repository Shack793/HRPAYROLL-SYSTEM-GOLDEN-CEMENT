package com.pms.finance.allocation.internal;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.notifications.NotificationsApi.Message;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The remittance advice: a PDF for each credit application saying which invoices the distributor's money paid,
 * sent by e-mail and SMS and kept in their portal. Also the day's close-out sheet.
 */
@Component
public class Remittances implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {

    private static final Logger log = LoggerFactory.getLogger(Remittances.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);

    private final JdbcClient jdbc;
    private final DocumentsApi documents;
    private final NotificationsApi notifications;
    private final CustomersApi customers;
    private final ReceivablesApi receivables;
    private final SettingsService settings;
    private final FinanceProperties properties;
    private final FinanceClock clock;
    private final AllocationDesk desk;
    private final StaffApi staff;

    public Remittances(JdbcClient jdbc, DocumentsApi documents, NotificationsApi notifications, CustomersApi customers,
                       ReceivablesApi receivables, SettingsService settings, FinanceProperties properties,
                       FinanceClock clock, AllocationDesk desk, StaffApi staff) {
        this.jdbc = jdbc;
        this.staff = staff;
        this.documents = documents;
        this.notifications = notifications;
        this.customers = customers;
        this.receivables = receivables;
        this.settings = settings;
        this.properties = properties;
        this.clock = clock;
        this.desk = desk;
    }

    @ApplicationModuleListener
    void onApplied(ReceivablesEvents.CreditApplied e) {
        if (SeedFlag.active()) {
            return;
        }
        DocumentsApi.StoredDocument doc = render(e.batchId());
        if (settings.flag(SettingKey.ALLOCATION_NOTIFY_DISTRIBUTOR)) {
            notifyApplied(e, doc);
        }
    }

    @ApplicationModuleListener
    void onUndone(ReceivablesEvents.CreditApplicationUndone e) {
        if (SeedFlag.active() || !settings.flag(SettingKey.ALLOCATION_NOTIFY_DISTRIBUTOR)) {
            return;
        }
        CustomerView c = customers.get(e.customerId());
        String subject = "Correction: payment advice " + e.batchNo() + " withdrawn";
        String body = "Dear " + c.name() + ",\n\nThe payment advice " + e.batchNo() + " (GHS " + money(e.amount())
                + " of your credit applied to invoices) has been withdrawn: " + e.reason() + ".\n\n"
                + "The invoices it paid are open again and the GHS " + money(e.amount()) + " is back as credit on your account. "
                + "Your account is here: " + properties.publicBaseUrl() + "/portal/account" + sign();
        for (String to : emails(e.customerId())) {
            send(Message.email(to, subject, body, "allocation_batch", e.batchId(), "remittance-undone:" + e.batchId() + ":" + to));
        }
        if (c.phone() != null && !c.phone().isBlank()) {
            send(Message.sms(c.phone(), "Golden Cement: payment advice " + e.batchNo() + " (GHS " + money(e.amount())
                    + ") withdrawn. The amount is back as credit on your account.", "allocation_batch", e.batchId(),
                    "remittance-undone:" + e.batchId() + ":sms"));
        }
    }

    /** The remittance advice PDF, rendered once and kept (asking again returns the stored one). */
    @Transactional
    public DocumentsApi.StoredDocument render(UUID batchId) {
        return render(batchId, false);
    }

    @Transactional
    public DocumentsApi.StoredDocument render(UUID batchId, boolean fresh) {
        Map<String, Object> b = jdbc.sql("""
                SELECT id, batch_no, customer_id, amount, invoices, strategy, auto, verify_token, created_name, created_at, undone_at
                FROM receivables.allocation_batches WHERE id = :id
                """).param("id", batchId).query().singleRow();
        UUID customerId = (UUID) b.get("customer_id");
        CustomerView c = customers.get(customerId);
        LocalDate date = AllocationDesk.odt(b.get("created_at")).atZoneSameInstant(clock.zone()).toLocalDate();
        List<Map<String, Object>> lines = jdbc.sql("""
                SELECT i.invoice_no, to_char(i.invoice_date, 'FMDD Mon YYYY') AS invoice_date, to_char(i.due_date, 'FMDD Mon YYYY') AS due_date,
                       i.total, a.amount, i.total - i.paid_total - i.credited_total - i.written_off_total AS balance_now,
                       r.receipt_no AS source_receipt_no
                FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                LEFT JOIN receivables.receipts r ON r.id = a.source_receipt_id
                WHERE a.batch_id = :b ORDER BY i.due_date, i.invoice_date, i.invoice_no
                """).param("b", batchId).query().listOfRows();
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Payment advice");
        model.put("batch", b);
        model.put("batchNo", b.get("batch_no"));
        model.put("customer", c);
        model.put("lines", lines);
        model.put("amount", b.get("amount"));
        model.put("adviceDate", date);
        model.put("currency", properties.baseCurrency());
        model.put("creditLeft", receivables.depositBalance(customerId));
        model.put("by", Boolean.TRUE.equals(b.get("auto")) ? "Applied automatically overnight" : "Applied by " + b.get("created_name"));
        DocumentsApi.StoredDocument doc = documents.render(new DocumentsApi.RenderRequest("REMITTANCE", batchId,
                (String) b.get("batch_no"), "remittance", model, (String) b.get("verify_token"), customerId,
                new DocumentsApi.Verification("REMITTANCE", (String) b.get("batch_no"), date, c.name(), (BigDecimal) b.get("amount"),
                        properties.baseCurrency()), fresh));
        jdbc.sql("UPDATE receivables.allocation_batches SET document_id = :d WHERE id = :id" + (fresh ? "" : " AND document_id IS NULL"))
                .param("d", doc.id()).param("id", batchId).update();
        return doc;
    }

    public byte[] pdf(UUID batchId) {
        Optional<DocumentsApi.StoredDocument> doc = documents.latest("REMITTANCE", batchId);
        return documents.content((doc.isPresent() ? doc.get() : render(batchId)).id());
    }

    /** The day's close-out sheet: what was applied, by whom, what was undone, what still waits. */
    public byte[] closeOutPdf(LocalDate date) {
        Map<String, Object> model = new HashMap<>(desk.closeOut(date));
        model.put("title", "Cash allocation close-out");
        model.put("dateLabel", DAY.format(date));
        model.put("currency", properties.baseCurrency());
        model.put("printedAt", clock.now().atZoneSameInstant(clock.zone()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)));
        return documents.preview("allocation-closeout", model, null);
    }

    private void notifyApplied(ReceivablesEvents.CreditApplied e, DocumentsApi.StoredDocument doc) {
        CustomerView c = customers.get(e.customerId());
        List<Map<String, Object>> lines = jdbc.sql("""
                SELECT i.invoice_no, a.amount FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.batch_id = :b ORDER BY i.due_date, i.invoice_no
                """).param("b", e.batchId()).query().listOfRows();
        StringBuilder list = new StringBuilder();
        for (Map<String, Object> l : lines) {
            list.append("  ").append(l.get("invoice_no")).append("   GHS ").append(money((BigDecimal) l.get("amount"))).append('\n');
        }
        BigDecimal left = receivables.depositBalance(e.customerId());
        String subject = "Payment advice " + e.batchNo() + ": GHS " + money(e.amount()) + " applied to your invoices";
        String body = "Dear " + c.name() + ",\n\nWe have used GHS " + money(e.amount()) + " of the credit on your account to pay "
                + (lines.size() == 1 ? "this invoice" : "these invoices") + ":\n\n" + list
                + "\nCredit still on your account: GHS " + money(left) + ".\n\n"
                + "The payment advice (PDF) is in your portal: " + properties.publicBaseUrl() + "/portal/account"
                + "\nCheck it at " + properties.publicBaseUrl() + "/verify/" + doc.verifyToken() + sign();
        for (String to : emails(e.customerId())) {
            send(Message.email(to, subject, body, "allocation_batch", e.batchId(), "remittance:" + e.batchId() + ":" + to));
        }
        if (c.phone() != null && !c.phone().isBlank()) {
            String first = lines.isEmpty() ? "" : String.valueOf(lines.get(0).get("invoice_no"));
            String which = lines.size() == 1 ? first : first + " and " + (lines.size() - 1) + " more";
            send(Message.sms(c.phone(), "Golden Cement: GHS " + money(e.amount()) + " of your credit paid " + which
                    + ". Credit left GHS " + money(left) + ". Advice " + e.batchNo() + " is in your portal.",
                    "allocation_batch", e.batchId(), "remittance:" + e.batchId() + ":sms"));
        }
    }

    /** The account's e-mail plus the profile e-mails of the people the owner added who handle buying or payments. */
    private Set<String> emails(UUID customerId) {
        Set<String> out = new LinkedHashSet<>();
        CustomerView c = customers.get(customerId);
        if (c.email() != null && !c.email().isBlank()) {
            out.add(c.email().trim().toLowerCase(Locale.ROOT));
        }
        jdbc.sql("""
                SELECT user_id, email FROM sales.distributor_users
                WHERE customer_id = :c AND active AND deleted_at IS NULL AND access IN ('OWNER','BUYER','ACCOUNTS')
                """).param("c", customerId).query().listOfRows().stream()
                .map(r -> profileEmail((String) r.get("user_id"), (String) r.get("email")))
                .filter(x -> x != null && !x.isBlank())
                .forEach(x -> out.add(x.trim().toLowerCase(Locale.ROOT)));
        return out;
    }

    /** The e-mail on the person's profile (they can change it); the copy taken at sign-up only if the profile can't be read. */
    private String profileEmail(String userId, String stored) {
        try {
            return staff.member(userId).map(StaffApi.Member::email).filter(e -> e != null && !e.isBlank()).orElse(stored);
        } catch (RuntimeException e) {
            return stored;
        }
    }

    private void send(Message m) {
        if (m.recipient() == null || m.recipient().isBlank()) {
            return;
        }
        try {
            notifications.queue(m);
        } catch (RuntimeException ex) {
            log.warn("Could not queue the remittance notice to {}: {}", m.channel(), ex.getMessage());
        }
    }

    private String sign() {
        return "\n\n" + settings.text(SettingKey.COMPANY_NAME) + " · Accounts receivable";
    }

    static String money(BigDecimal v) {
        return new DecimalFormat("#,##0.00").format(v == null ? BigDecimal.ZERO : v);
    }

    @Override
    public boolean supports(String docType) {
        return "REMITTANCE".equals(docType);
    }

    @Override
    public boolean reprints(String docType) {
        return supports(docType);
    }

    @Override
    @Transactional
    public void reprint(String docType, UUID subjectId) {
        render(subjectId, true);
    }

    @Override
    public Optional<String> status(String docType, UUID subjectId) {
        return jdbc.sql("SELECT CASE WHEN undone_at IS NULL THEN 'APPLIED' ELSE 'UNDONE' END FROM receivables.allocation_batches WHERE id = :id")
                .param("id", subjectId).query(String.class).optional();
    }
}
