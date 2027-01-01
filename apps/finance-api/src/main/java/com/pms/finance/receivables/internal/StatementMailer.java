package com.pms.finance.receivables.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every cement truck is invoiced as it leaves, so a customer's Daily, Weekly or Monthly setting no longer decides when
 * they are invoiced: it decides how often they are sent their statement. Daily: each morning, for the day before.
 * Weekly: on Mondays, for the week before. Monthly: on the 1st, for the month before. A statement goes only to a
 * customer with an e-mail address who had activity in the period or still owes money; each is sent once.
 */
@Component
public class StatementMailer {

    private static final Logger log = LoggerFactory.getLogger(StatementMailer.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");

    private final JdbcClient jdbc;
    private final ReceivablesQueries queries;
    private final NotificationsApi notifications;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final ReceivablesDocuments documents;

    public StatementMailer(JdbcClient jdbc, ReceivablesQueries queries, NotificationsApi notifications, SettingsService settings,
                           FinanceClock clock, FinanceProperties properties, ReceivablesDocuments documents) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.notifications = notifications;
        this.settings = settings;
        this.clock = clock;
        this.properties = properties;
        this.documents = documents;
    }

    @Scheduled(cron = "0 15 7 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "receivables.statements")
    public void scheduled() {
        if (settings.flag(SettingKey.COLLECTIONS_STATEMENTS_ENABLED)) {
            try {
                send(clock.today());
            } catch (RuntimeException e) {
                log.warn("Customer statements were not sent: {}", e.getMessage());
            }
        }
    }

    /** Queues the statements due on {@code today}; returns how many. */
    public int send(LocalDate today) {
        int sent = 0;
        for (String policy : policiesDue(today)) {
            LocalDate to = today.minusDays(1);
            LocalDate from = switch (policy) {
                case "WEEKLY" -> today.minusWeeks(1);
                case "MONTHLY" -> today.minusMonths(1).withDayOfMonth(1);
                default -> to;
            };
            List<Map<String, Object>> customers = jdbc.sql("""
                    SELECT c.id, c.name, c.email,
                           EXISTS (SELECT 1 FROM sales.distributor_users u WHERE u.customer_id = c.id) AS portal
                    FROM customers.customers c
                    WHERE c.billing_policy = :p AND c.status = 'ACTIVE' AND coalesce(c.email, '') <> ''
                    ORDER BY c.name
                    """).param("p", policy).query().listOfRows();
            for (Map<String, Object> c : customers) {
                UUID id = (UUID) c.get("id");
                ReceivablesQueries.Statement st = queries.statement(id, from, to);
                if (st.lines().isEmpty() && st.closing().signum() == 0) {
                    continue;
                }
                boolean portal = Boolean.TRUE.equals(c.get("portal"));
                String subject = "Statement of account, " + period(from, to);
                String dedupe = "statement:" + id + ":" + from + ":" + to;
                String to1 = (String) c.get("email");
                try {
                    String file = "Statement " + st.customer().code() + " " + from + (from.equals(to) ? "" : " to " + to) + ".pdf";
                    notifications.queue(new NotificationsApi.Email(to1, subject, "statement", model(st, from, to, portal, file),
                            List.of(NotificationsApi.Attachment.pdf(file, documents.statementPdf(id, from, to))),
                            "customer", id, dedupe));
                } catch (RuntimeException e) {
                    // The statement PDF couldn't be made: the words alone still go, as before.
                    log.warn("Statement PDF for {} not made ({}); sending the e-mail without it", st.customer().name(), e.getMessage());
                    notifications.queue(NotificationsApi.Message.email(to1, subject, body(st, from, to, portal), "customer", id, dedupe));
                }
                sent++;
            }
        }
        return sent;
    }

    static List<String> policiesDue(LocalDate today) {
        List<String> due = new java.util.ArrayList<>(List.of("DAILY"));
        if (today.getDayOfWeek() == DayOfWeek.MONDAY) {
            due.add("WEEKLY");
        }
        if (today.getDayOfMonth() == 1) {
            due.add("MONTHLY");
        }
        return due;
    }

    /** What the designed statement e-mail shows: the four totals, how old the balance is, and the attached PDF. */
    private Map<String, Object> model(ReceivablesQueries.Statement st, LocalDate from, LocalDate to, boolean portal, String file) {
        BigDecimal invoiced = st.lines().stream().map(ReceivablesQueries.StatementLine::debit).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal received = st.lines().stream().map(ReceivablesQueries.StatementLine::credit).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String[][] buckets = {{"current", "Current", "#1e8e5a"}, {"d30", "1–30 days", "#c9a227"}, {"d60", "31–60 days", "#d9822b"},
                {"d90", "61–90 days", "#c8553d"}, {"over90", "Over 90 days", "#a61b1b"}};
        BigDecimal owed = BigDecimal.ZERO;
        for (String[] b : buckets) {
            BigDecimal v = st.ageing() == null ? null : st.ageing().get(b[0]);
            if (v != null && v.signum() > 0) {
                owed = owed.add(v);
            }
        }
        List<Map<String, Object>> ageing = new java.util.ArrayList<>();
        for (String[] b : buckets) {
            BigDecimal v = st.ageing() == null ? null : st.ageing().get(b[0]);
            if (v != null && v.signum() > 0 && owed.signum() > 0) {
                int pct = Math.max(3, v.multiply(BigDecimal.valueOf(100)).divide(owed, 0, java.math.RoundingMode.HALF_UP).intValue());
                Map<String, Object> row = new java.util.LinkedHashMap<>();
                row.put("label", b[1]);
                row.put("amount", v);
                row.put("percent", Math.min(100, pct));
                row.put("color", b[2]);
                ageing.add(row);
            }
        }
        boolean overdue = st.overdue() != null && st.overdue().signum() > 0;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("tone", overdue ? "warn" : "gold");
        m.put("pill", "Statement");
        m.put("account", st.customer().name());
        m.put("accountCode", st.customer().code());
        m.put("period", period(from, to));
        m.put("opening", st.opening());
        m.put("invoiced", invoiced);
        m.put("received", received);
        m.put("closing", st.closing());
        m.put("ageing", ageing);
        m.put("overdue", st.overdue());
        m.put("attachment", file);
        m.put("portal", portal);
        m.put("accountUrl", properties.publicBaseUrl() + "/portal/account");
        m.put("preheader", (st.closing().signum() > 0 ? "Balance GH₵ " + Amounts.moneyText(st.closing()) : "Nothing owed")
                + (overdue ? ", GH₵ " + Amounts.moneyText(st.overdue()) + " overdue" : "") + ". Statement attached.");
        m.put("text", body(st, from, to, portal));
        return m;
    }

    private String body(ReceivablesQueries.Statement st, LocalDate from, LocalDate to, boolean portal) {
        BigDecimal invoiced = st.lines().stream().map(ReceivablesQueries.StatementLine::debit).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal received = st.lines().stream().map(ReceivablesQueries.StatementLine::credit).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        StringBuilder b = new StringBuilder();
        b.append("Dear ").append(st.customer().name()).append(",\n\n")
                .append("Your statement with ").append(settings.text(SettingKey.COMPANY_NAME)).append(" for ").append(period(from, to)).append(":\n\n")
                .append("Opening balance: GHS ").append(Amounts.moneyText(st.opening())).append('\n')
                .append("Invoiced: GHS ").append(Amounts.moneyText(invoiced)).append('\n')
                .append("Payments and credits: GHS ").append(Amounts.moneyText(received)).append('\n')
                .append("Closing balance: GHS ").append(Amounts.moneyText(st.closing())).append('\n');
        if (st.overdue() != null && st.overdue().signum() > 0) {
            b.append("Overdue: GHS ").append(Amounts.moneyText(st.overdue())).append('\n');
        }
        b.append('\n');
        if (portal) {
            b.append("See every invoice and payment, and download the statement, at ").append(properties.publicBaseUrl()).append("/portal/account\n\n");
        } else {
            b.append("Reply to this e-mail for the full statement.\n\n");
        }
        String bank = settings.text(SettingKey.COMPANY_BANK_DETAILS);
        if (bank != null && !bank.isBlank()) {
            b.append("Pay to: ").append(bank).append("\n\n");
        }
        return b.append("Thank you.").toString();
    }

    private static String period(LocalDate from, LocalDate to) {
        return from.equals(to) ? DAY.format(from) : DAY.format(from) + " to " + DAY.format(to);
    }
}
