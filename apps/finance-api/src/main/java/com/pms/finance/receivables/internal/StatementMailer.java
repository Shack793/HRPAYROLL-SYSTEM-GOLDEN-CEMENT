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

    public StatementMailer(JdbcClient jdbc, ReceivablesQueries queries, NotificationsApi notifications, SettingsService settings,
                           FinanceClock clock, FinanceProperties properties) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.notifications = notifications;
        this.settings = settings;
        this.clock = clock;
        this.properties = properties;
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
                notifications.queue(NotificationsApi.Message.email((String) c.get("email"),
                        "Statement of account, " + period(from, to), body(st, from, to, Boolean.TRUE.equals(c.get("portal"))),
                        "customer", id, "statement:" + id + ":" + from + ":" + to));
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
            b.append("Overdue now: GHS ").append(Amounts.moneyText(st.overdue())).append('\n');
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
