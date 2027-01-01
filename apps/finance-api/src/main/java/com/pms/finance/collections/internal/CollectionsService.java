package com.pms.finance.collections.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Service
public class CollectionsService {

    private final JdbcClient jdbc;
    private final NotificationsApi notifications;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceProperties properties;
    private final FinanceClock clock;

    public CollectionsService(JdbcClient jdbc, NotificationsApi notifications, SettingsService settings, AuditService audit,
                              FinanceClock clock, FinanceProperties properties) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    /* ---------------------------------------------------------------- reminders */

    @Scheduled(cron = "0 30 7 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "collections.reminders")
    public void scheduledReminders() {
        if (settings.flag(SettingKey.COLLECTIONS_REMINDERS_ENABLED)) {
            sendReminders();
        }
    }

    /** Queues the reminders due today: one per invoice per schedule step. Returns how many were queued. */
    @Transactional
    public int sendReminders() {
        LocalDate today = clock.today();
        String company = settings.text(SettingKey.COMPANY_NAME);
        String bank = settings.text(SettingKey.COMPANY_BANK_DETAILS);
        List<Map<String, Object>> due = jdbc.sql("""
                SELECT p.id AS policy_id, p.channel, p.message, p.days_after_due, i.id AS invoice_id, i.invoice_no, i.due_date, i.kind,
                       i.total - i.paid_total - i.credited_total - i.written_off_total AS balance,
                       c.id AS customer_id, c.name, c.email, c.phone
                FROM collections.reminder_policies p
                JOIN billing.invoices i ON i.status IN ('ISSUED','PART_PAID') AND i.kind IN ('INVOICE','DEBIT_NOTE')
                     AND i.due_date + p.days_after_due <= :today
                JOIN customers.customers c ON c.id = i.customer_id AND c.account_type = 'ACCOUNT'
                WHERE p.active
                  AND NOT EXISTS (SELECT 1 FROM collections.reminders r WHERE r.invoice_id = i.id AND r.policy_id = p.id)
                  AND NOT EXISTS (SELECT 1 FROM collections.reminders r JOIN collections.reminder_policies p2 ON p2.id = r.policy_id
                                  WHERE r.invoice_id = i.id AND p2.days_after_due > p.days_after_due)
                  AND NOT EXISTS (SELECT 1 FROM collections.reminder_policies p3 WHERE p3.active
                                  AND p3.days_after_due > p.days_after_due AND i.due_date + p3.days_after_due <= :today)
                ORDER BY i.due_date
                """).param("today", today).query().listOfRows();
        int n = 0;
        for (Map<String, Object> r : due) {
            String text = ((String) r.get("message"))
                    .replace("{company}", company).replace("{customer}", (String) r.get("name"))
                    .replace("{invoice}", (String) r.get("invoice_no"))
                    .replace("{amount}", "GHS " + Amounts.moneyText((BigDecimal) r.get("balance")))
                    .replace("{due}", String.valueOf(r.get("due_date"))).replace("{bank}", bank == null ? "" : bank);
            String channel = (String) r.get("channel");
            UUID invoiceId = (UUID) r.get("invoice_id");
            UUID policyId = (UUID) r.get("policy_id");
            if (!"SMS".equals(channel) && r.get("email") != null) {
                String no = (String) r.get("invoice_no");
                LocalDate dueDate = r.get("due_date") instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) r.get("due_date");
                // Negative before the due date: the first reminder goes a few days early.
                long days = java.time.temporal.ChronoUnit.DAYS.between(dueDate, today);
                Map<String, Object> model = new java.util.LinkedHashMap<>();
                model.put("tone", days > 0 ? "warn" : "gold");
                model.put("pill", "Reminder");
                model.put("account", r.get("name"));
                model.put("invoiceNo", no);
                model.put("paragraphs", java.util.Arrays.stream(text.split("\\n\\s*\\n")).map(String::strip)
                        .filter(x -> !x.isEmpty()).toList());
                model.put("balance", r.get("balance"));
                model.put("dueDate", dueDate);
                model.put("daysOverdue", days);
                model.put("attachment", no + ".pdf");
                model.put("accountUrl", properties.publicBaseUrl() + "/portal/account");
                model.put("preheader", "GH₵ " + Amounts.moneyText((BigDecimal) r.get("balance")) + " on " + no + " is "
                        + (days > 1 ? days + " days overdue." : days == 1 ? "1 day overdue." : days == 0 ? "due today." : "due on " + dueDate + "."));
                model.put("text", text);
                String docType = "DEBIT_NOTE".equals(r.get("kind")) ? "DEBIT_NOTE" : "INVOICE";
                notifications.queue(new NotificationsApi.Email((String) r.get("email"), "Payment reminder: " + no, "reminder", model,
                        List.of(NotificationsApi.Attachment.document(docType, invoiceId, no + ".pdf")),
                        "invoice", invoiceId, "reminder:email:" + invoiceId + ":" + policyId));
            }
            if (!"EMAIL".equals(channel) && r.get("phone") != null) {
                notifications.queue(NotificationsApi.Message.sms((String) r.get("phone"), text, "invoice", invoiceId,
                        "reminder:sms:" + invoiceId + ":" + policyId));
            }
            jdbc.sql("INSERT INTO collections.reminders (invoice_id, policy_id, customer_id, channel) VALUES (:i, :p, :c, :ch) ON CONFLICT DO NOTHING")
                    .param("i", invoiceId).param("p", policyId).param("c", r.get("customer_id")).param("ch", channel).update();
            n++;
        }
        return n;
    }

    /** Promises past their date: kept when the invoice is settled, otherwise broken. */
    @Scheduled(cron = "0 0 8 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "collections.promises")
    @Transactional
    public void reviewPromises() {
        jdbc.sql("""
                UPDATE collections.promises p SET status = CASE
                    WHEN p.invoice_id IS NOT NULL AND EXISTS (SELECT 1 FROM billing.invoices i WHERE i.id = p.invoice_id
                         AND i.status IN ('PAID','CREDITED','WRITTEN_OFF')) THEN 'KEPT' ELSE 'BROKEN' END,
                  resolved_at = now()
                WHERE p.status = 'OPEN' AND p.promised_date < :today
                """).param("today", clock.today()).update();
    }

    /* ---------------------------------------------------------------- worklist */

    public List<Map<String, Object>> worklist(boolean mine) {
        CurrentUser u = CurrentUserProvider.current();
        return jdbc.sql("""
                WITH od AS (
                  SELECT customer_id,
                         sum(total - paid_total - credited_total - written_off_total) AS overdue,
                         max(:today - due_date) AS oldest_days, count(*) AS invoices
                  FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND due_date < :today AND kind IN ('INVOICE','DEBIT_NOTE')
                  GROUP BY customer_id)
                SELECT c.id, c.code, c.name, c.phone, c.email, c.segment, od.overdue, od.oldest_days, od.invoices,
                       a.collector_name, a.collector_id,
                       (SELECT body FROM collections.notes n WHERE n.customer_id = c.id ORDER BY created_at DESC LIMIT 1) AS last_note,
                       (SELECT created_at FROM collections.notes n WHERE n.customer_id = c.id ORDER BY created_at DESC LIMIT 1) AS last_contact,
                       (SELECT min(follow_up_on) FROM collections.notes n WHERE n.customer_id = c.id AND follow_up_on >= :today) AS next_follow_up,
                       (SELECT json_build_object('amount', amount, 'date', promised_date) FROM collections.promises p
                         WHERE p.customer_id = c.id AND p.status = 'OPEN' ORDER BY promised_date LIMIT 1)::text AS open_promise,
                       round(od.overdue * ln(od.oldest_days + 1)) AS priority
                FROM od JOIN customers.customers c ON c.id = od.customer_id
                LEFT JOIN collections.assignments a ON a.customer_id = c.id
                WHERE (NOT :mine OR a.collector_id = :me)
                ORDER BY priority DESC
                """).param("today", clock.today()).param("mine", mine).param("me", u.id()).query().listOfRows();
    }

    public List<Map<String, Object>> notes(UUID customerId) {
        return jdbc.sql("""
                SELECT id, customer_id, kind, body, follow_up_on, created_name, created_at FROM collections.notes
                WHERE customer_id = :c ORDER BY created_at DESC
                """).param("c", customerId).query().listOfRows();
    }

    @Transactional
    public void addNote(UUID customerId, NoteInput in) {
        if (in.body() == null || in.body().isBlank()) {
            throw new BusinessRuleException("BODY_REQUIRED", "Write what happened.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO collections.notes (id, customer_id, kind, body, follow_up_on, created_by, created_name)
                VALUES (:id, :c, :k, :b, :f, :by, :name)
                """).param("id", Ids.newId()).param("c", customerId).param("k", in.kind() == null ? "NOTE" : in.kind())
                .param("b", in.body().trim()).param("f", in.followUpOn()).param("by", u.id()).param("name", u.label()).update();
    }

    public List<Map<String, Object>> promises(String status) {
        return jdbc.sql("""
                SELECT p.id, p.customer_id, c.name AS customer_name, p.invoice_id, i.invoice_no, p.amount, p.promised_date, p.status,
                       p.note, p.created_name, p.created_at, p.resolved_at
                FROM collections.promises p JOIN customers.customers c ON c.id = p.customer_id
                LEFT JOIN billing.invoices i ON i.id = p.invoice_id
                WHERE (CAST(:s AS text) IS NULL OR p.status = :s) ORDER BY p.created_at DESC, p.id DESC
                """).param("s", status).query().listOfRows();
    }

    @Transactional
    public void addPromise(UUID customerId, PromiseInput in) {
        if (in.amount() == null || in.amount().signum() <= 0 || in.promisedDate() == null) {
            throw new BusinessRuleException("FIELDS_REQUIRED", "Enter the amount and the date promised.");
        }
        if (in.promisedDate().isBefore(clock.today())) {
            throw new BusinessRuleException("PAST_DATE", "A promise is for today or later.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO collections.promises (id, customer_id, invoice_id, amount, promised_date, status, note, created_by, created_name)
                VALUES (:id, :c, :i, :a, :d, 'OPEN', :n, :by, :name)
                """).param("id", Ids.newId()).param("c", customerId).param("i", in.invoiceId()).param("a", Amounts.money(in.amount()))
                .param("d", in.promisedDate()).param("n", in.note()).param("by", u.id()).param("name", u.label()).update();
        audit.record("collections.promise", "customer", customerId, null,
                Map.of("amount", in.amount().toPlainString(), "date", in.promisedDate().toString()));
    }

    @Transactional
    public void assign(UUID customerId, String collectorId, String collectorName) {
        jdbc.sql("""
                INSERT INTO collections.assignments (customer_id, collector_id, collector_name) VALUES (:c, :id, :name)
                ON CONFLICT (customer_id) DO UPDATE SET collector_id = EXCLUDED.collector_id,
                  collector_name = EXCLUDED.collector_name, assigned_at = now()
                """).param("c", customerId).param("id", collectorId).param("name", collectorName).update();
    }

    public List<Map<String, Object>> policies() {
        return jdbc.sql("SELECT id, name, days_after_due, channel, message, active FROM collections.reminder_policies ORDER BY days_after_due")
                .query().listOfRows();
    }

    @Transactional
    public void savePolicy(UUID id, PolicyInput in) {
        jdbc.sql("""
                INSERT INTO collections.reminder_policies (id, name, days_after_due, channel, message, active)
                VALUES (:id, :n, :d, :c, :m, :a)
                ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, days_after_due = EXCLUDED.days_after_due,
                  channel = EXCLUDED.channel, message = EXCLUDED.message, active = EXCLUDED.active
                """).param("id", id != null ? id : Ids.newId()).param("n", in.name()).param("d", in.daysAfterDue())
                .param("c", in.channel()).param("m", in.message()).param("a", in.active()).update();
        audit.record("collections.policy_saved", "reminder_policy", id, null, in);
    }

    public record NoteInput(String kind, String body, LocalDate followUpOn) {
    }

    public record PromiseInput(UUID invoiceId, BigDecimal amount, LocalDate promisedDate, String note) {
    }

    public record PolicyInput(String name, int daysAfterDue, String channel, String message, boolean active) {
    }

    @Tag(name = "Collections")
    @RestController
    @RequestMapping("/api/v1/collections")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    static class CollectionsController {

        private final CollectionsService s;

        CollectionsController(CollectionsService s) {
            this.s = s;
        }

        @GetMapping("/worklist")
        public List<Map<String, Object>> worklist(@RequestParam(defaultValue = "false") boolean mine) {
            return s.worklist(mine);
        }

        @GetMapping("/customers/{id}/notes")
        public List<Map<String, Object>> notes(@PathVariable UUID id) {
            return s.notes(id);
        }

        @PostMapping("/customers/{id}/notes")
        @PreAuthorize("hasAuthority('PERM_COLLECTIONS_WORK')")
        public void addNote(@PathVariable UUID id, @RequestBody NoteInput in) {
            s.addNote(id, in);
        }

        @PostMapping("/customers/{id}/promises")
        @PreAuthorize("hasAuthority('PERM_COLLECTIONS_WORK')")
        public void addPromise(@PathVariable UUID id, @RequestBody PromiseInput in) {
            s.addPromise(id, in);
        }

        @PutMapping("/customers/{id}/collector")
        @PreAuthorize("hasAuthority('PERM_COLLECTIONS_WORK')")
        public void assign(@PathVariable UUID id, @RequestBody Map<String, String> body) {
            s.assign(id, body.get("collectorId"), body.get("collectorName"));
        }

        @GetMapping("/promises")
        public List<Map<String, Object>> promises(@RequestParam(required = false) String status) {
            return s.promises(status);
        }

        @GetMapping("/policies")
        public List<Map<String, Object>> policies() {
            return s.policies();
        }

        @PutMapping("/policies/{id}")
        @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
        public void savePolicy(@PathVariable UUID id, @RequestBody PolicyInput in) {
            s.savePolicy(id, in);
        }

        @PostMapping("/reminders/run")
        @PreAuthorize("hasAuthority('PERM_COLLECTIONS_WORK')")
        public Map<String, Object> run() {
            return Map.of("queued", s.sendReminders());
        }
    }
}
