package com.pms.finance.reporting.internal;

import com.pms.finance.approvals.ApprovalEvents;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.wallets.WalletEvents;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The command centre: one snapshot of today's billing, collections, dispatch, receivables and
 * what needs attention. Postings push an {@code activity} event at once and a fresh {@code metrics}
 * snapshot shortly after (coalesced, so a burst of postings sends one snapshot).
 */
@Component
public class CommandCentre {

    private static final Logger log = LoggerFactory.getLogger(CommandCentre.class);

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final LiveHub live;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private final AtomicBoolean pending = new AtomicBoolean();

    public CommandCentre(JdbcClient jdbc, FinanceClock clock, LiveHub live) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.live = live;
    }

    public Map<String, Object> snapshot() {
        LocalDate today = clock.today();
        OffsetDateTime now = clock.now();
        OffsetDateTime dayStart = today.atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime yStart = dayStart.minusDays(1);
        OffsetDateTime yNow = now.minusDays(1);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate prevMonthStart = monthStart.minusMonths(1);
        LocalDate prevMonthSameDay = prevMonthStart.plusDays(Math.min(today.getDayOfMonth(), prevMonthStart.lengthOfMonth()) - 1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asAt", now);
        out.put("currency", "GHS");

        Map<String, Object> billed = row("""
                SELECT count(*) FILTER (WHERE issued_at >= :d0) AS count,
                       coalesce(sum(total) FILTER (WHERE issued_at >= :d0), 0) AS amount,
                       coalesce(sum(total) FILTER (WHERE issued_at >= :y0 AND issued_at <= :yn), 0) AS yesterday,
                       coalesce(sum(total) FILTER (WHERE invoice_date >= :m0), 0) AS mtd,
                       coalesce(sum(total) FILTER (WHERE invoice_date >= :pm0 AND invoice_date <= :pmd), 0) AS prev_mtd
                FROM billing.invoices WHERE kind IN ('INVOICE','DEBIT_NOTE') AND status NOT IN ('DRAFT','DISCARDED')
                """, Map.of("d0", dayStart, "y0", yStart, "yn", yNow, "m0", monthStart, "pm0", prevMonthStart, "pmd", prevMonthSameDay));
        out.put("billed", billed);

        Map<String, Object> collected = row("""
                SELECT count(*) FILTER (WHERE received_at >= :d0) AS count,
                       coalesce(sum(amount) FILTER (WHERE received_at >= :d0), 0) AS amount,
                       coalesce(sum(amount) FILTER (WHERE received_at >= :y0 AND received_at <= :yn), 0) AS yesterday,
                       coalesce(sum(settled_amount) FILTER (WHERE received_at >= :m0), 0) AS mtd,
                       coalesce(sum(settled_amount) FILTER (WHERE received_at >= :pm0 AND received_at < :pmd), 0) AS prev_mtd
                FROM receivables.receipts WHERE status = 'POSTED'
                """, Map.of("d0", dayStart, "y0", yStart, "yn", yNow, "m0", monthStart.atStartOfDay(clock.zone()).toOffsetDateTime(),
                "pm0", prevMonthStart.atStartOfDay(clock.zone()).toOffsetDateTime(),
                "pmd", prevMonthSameDay.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime()));
        collected.put("byMethod", jdbc.sql("""
                SELECT method, count(*) AS count, sum(amount) AS amount FROM receivables.receipts
                WHERE status = 'POSTED' AND received_at >= :d0 GROUP BY method ORDER BY amount DESC
                """).param("d0", dayStart).query().listOfRows());
        out.put("collected", collected);
        BigDecimal billedMtd = (BigDecimal) billed.get("mtd");
        BigDecimal collectedMtd = (BigDecimal) collected.get("mtd");
        out.put("collectionRate", billedMtd.signum() > 0
                ? collectedMtd.multiply(BigDecimal.valueOf(100)).divide(billedMtd, 1, RoundingMode.HALF_UP) : null);

        Map<String, Object> dispatched = row("""
                SELECT coalesce(sum(b.tonnes) FILTER (WHERE b.delivery_date = :today), 0) AS tonnes,
                       coalesce(sum(b.quantity) FILTER (WHERE b.delivery_date = :today AND b.uom = 'BAG'), 0) AS bags,
                       coalesce(sum(b.tonnes) FILTER (WHERE b.delivery_date = :today AND p.category = 'CEMENT_BULK'), 0) AS bulk_tonnes,
                       count(DISTINCT b.source_ref) FILTER (WHERE b.delivery_date = :today) AS deliveries,
                       coalesce(sum(b.tonnes) FILTER (WHERE b.received_at >= :y0 AND b.received_at <= :yn), 0) AS yesterday,
                       coalesce(sum(b.tonnes) FILTER (WHERE b.delivery_date >= :m0), 0) AS mtd
                FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku
                WHERE p.category LIKE 'CEMENT%' AND b.status <> 'CANCELLED'
                """, Map.of("today", today, "y0", yStart, "yn", yNow, "m0", monthStart));
        out.put("dispatched", dispatched);

        Map<String, Object> receivables = row("""
                SELECT coalesce(sum(b), 0) AS total,
                       coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d1_30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d31_60,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 61 AND 90), 0) AS d61_90,
                       coalesce(sum(b) FILTER (WHERE d > 90), 0) AS d90_plus,
                       count(DISTINCT customer_id) FILTER (WHERE d > 0) AS overdue_customers
                FROM (SELECT customer_id, total - paid_total - credited_total - written_off_total AS b, :today - due_date AS d
                      FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')) x
                """, Map.of("today", today));
        BigDecimal lastWeek = jdbc.sql("""
                SELECT coalesce(sum(debit) - sum(credit), 0) FROM ledger.journal_lines
                WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables') AND entry_date <= :d
                """).param("d", today.minusDays(7)).query(BigDecimal.class).single();
        receivables.put("lastWeek", Amounts.money(lastWeek));
        receivables.put("overdue", ((BigDecimal) receivables.get("total")).subtract((BigDecimal) receivables.get("current")));
        out.put("receivables", receivables);

        out.put("series", series(dayStart, now));
        out.put("daily", daily(today.minusDays(29), today));
        out.put("attention", row("""
                SELECT (SELECT count(*) FROM approvals.requests WHERE status = 'PENDING') AS approvals,
                       (SELECT count(DISTINCT customer_id) FROM creditcontrol.holds WHERE active) AS holds,
                       (SELECT count(*) FROM billing.billable_items WHERE status = 'UNBILLED') AS unbilled,
                       (SELECT coalesce(sum(estimated_total), 0) FROM billing.billable_items WHERE status = 'UNBILLED') AS unbilled_value,
                       (SELECT count(*) FROM billing.billable_items WHERE status = 'UNBILLED' AND price_error IS NOT NULL) AS price_errors,
                       (SELECT count(*) FROM billing.invoices WHERE status = 'DRAFT') AS drafts,
                       (SELECT count(*) FROM billing.invoices WHERE evat_status = 'FAILED') AS evat_failed,
                       (SELECT count(*) FROM banking.statement_lines WHERE status IN ('UNMATCHED','SUGGESTED') AND direction = 'IN') AS bank_lines,
                       (SELECT count(*) FROM wallets.alerts WHERE alert_date = :today) AS low_wallets,
                       (SELECT count(*) FROM creditcontrol.checks WHERE decision = 'HOLD' AND created_at >= :d0) AS loads_held_today
                """, Map.of("today", today, "d0", dayStart)));
        out.put("topDebtors", jdbc.sql("""
                SELECT c.id, c.code, c.name, sum(i.total - i.paid_total - i.credited_total - i.written_off_total) AS balance,
                       sum(i.total - i.paid_total - i.credited_total - i.written_off_total) FILTER (WHERE i.due_date < :today) AS overdue,
                       c.credit_limit
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                WHERE i.status IN ('ISSUED','PART_PAID') GROUP BY c.id ORDER BY balance DESC LIMIT 8
                """).param("today", today).query().listOfRows());
        out.put("activity", recentActivity(14));
        return out;
    }

    private Map<String, Object> row(String sql, Map<String, Object> params) {
        return new LinkedHashMap<>(jdbc.sql(sql).params(params).query().singleRow());
    }

    /** Today's cumulative billing, collections and tonnage by hour, from 06:00 (or earlier activity) to now. */
    private Map<String, Object> series(OffsetDateTime dayStart, OffsetDateTime now) {
        List<Map<String, Object>> hours = jdbc.sql("""
                WITH h AS (SELECT generate_series(0, 23) AS hr),
                     inv AS (SELECT extract(hour FROM issued_at AT TIME ZONE 'Africa/Accra')::int AS hr, sum(total) AS v
                             FROM billing.invoices WHERE issued_at >= :d0 AND kind IN ('INVOICE','DEBIT_NOTE')
                               AND status NOT IN ('DRAFT','DISCARDED') GROUP BY 1),
                     rct AS (SELECT extract(hour FROM received_at AT TIME ZONE 'Africa/Accra')::int AS hr, sum(amount) AS v
                             FROM receivables.receipts WHERE received_at >= :d0 AND status = 'POSTED' GROUP BY 1),
                     ton AS (SELECT extract(hour FROM b.occurred_at AT TIME ZONE 'Africa/Accra')::int AS hr, sum(b.tonnes) AS v
                             FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku
                             WHERE b.occurred_at >= :d0 AND p.category LIKE 'CEMENT%' GROUP BY 1)
                SELECT h.hr, coalesce(inv.v, 0) AS billed, coalesce(rct.v, 0) AS collected, coalesce(ton.v, 0) AS tonnes
                FROM h LEFT JOIN inv ON inv.hr = h.hr LEFT JOIN rct ON rct.hr = h.hr LEFT JOIN ton ON ton.hr = h.hr ORDER BY h.hr
                """).param("d0", dayStart).query().listOfRows();
        int currentHour = now.atZoneSameInstant(clock.zone()).getHour();
        int firstHour = Math.min(6, hours.stream().filter(h -> ((BigDecimal) h.get("billed")).signum() > 0
                || ((BigDecimal) h.get("collected")).signum() > 0).mapToInt(h -> (Integer) h.get("hr")).min().orElse(6));
        List<String> labels = new ArrayList<>();
        List<BigDecimal> billed = new ArrayList<>();
        List<BigDecimal> collected = new ArrayList<>();
        List<BigDecimal> tonnes = new ArrayList<>();
        BigDecimal b = BigDecimal.ZERO;
        BigDecimal c = BigDecimal.ZERO;
        BigDecimal t = BigDecimal.ZERO;
        for (Map<String, Object> h : hours) {
            int hr = (Integer) h.get("hr");
            b = b.add((BigDecimal) h.get("billed"));
            c = c.add((BigDecimal) h.get("collected"));
            t = t.add((BigDecimal) h.get("tonnes"));
            if (hr >= firstHour && hr <= currentHour) {
                labels.add("%02d:00".formatted(hr));
                billed.add(Amounts.money(b));
                collected.add(Amounts.money(c));
                tonnes.add(t.setScale(1, RoundingMode.HALF_UP));
            }
        }
        if (!labels.isEmpty()) {
            labels.set(labels.size() - 1, "Now");
        }
        return Map.of("labels", labels, "billed", billed, "collected", collected, "tonnes", tonnes);
    }

    private List<Map<String, Object>> daily(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                WITH d AS (SELECT generate_series(CAST(:f AS date), CAST(:t AS date), interval '1 day')::date AS day),
                     inv AS (SELECT invoice_date AS day, sum(total) AS v FROM billing.invoices
                             WHERE invoice_date BETWEEN :f AND :t AND kind IN ('INVOICE','DEBIT_NOTE') AND status NOT IN ('DRAFT','DISCARDED') GROUP BY 1),
                     rct AS (SELECT (received_at AT TIME ZONE 'Africa/Accra')::date AS day, sum(amount) AS v FROM receivables.receipts
                             WHERE status = 'POSTED' AND received_at >= :f GROUP BY 1),
                     ton AS (SELECT b.delivery_date AS day, sum(b.tonnes) AS v FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku
                             WHERE b.delivery_date BETWEEN :f AND :t AND p.category LIKE 'CEMENT%' GROUP BY 1)
                SELECT d.day, coalesce(inv.v, 0) AS billed, coalesce(rct.v, 0) AS collected, coalesce(ton.v, 0) AS tonnes
                FROM d LEFT JOIN inv ON inv.day = d.day LEFT JOIN rct ON rct.day = d.day LEFT JOIN ton ON ton.day = d.day ORDER BY d.day
                """).param("f", from).param("t", to).query().listOfRows();
    }

    public List<Map<String, Object>> recentActivity(int limit) {
        return jdbc.sql("""
                (SELECT 'INVOICE' AS type, i.issued_at AS at, i.invoice_no AS ref, c.name AS party, i.total AS amount, i.id AS id,
                        (SELECT string_agg(DISTINCT trim(to_char(l.quantity, 'FM999999990')) || ' ' || lower(l.uom), ', ')
                         FROM billing.invoice_lines l WHERE l.invoice_id = i.id) AS detail
                 FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                 WHERE i.issued_at IS NOT NULL AND i.kind IN ('INVOICE','DEBIT_NOTE') ORDER BY i.issued_at DESC LIMIT :n)
                UNION ALL
                (SELECT 'RECEIPT', r.received_at, r.receipt_no, c.name, r.amount, r.id, replace(lower(r.method), '_', ' ')
                 FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id ORDER BY r.received_at DESC LIMIT :n)
                UNION ALL
                (SELECT 'HOLD', k.created_at, k.order_ref, c.name, k.amount, k.id, replace(lower(k.reasons), '_', ' ')
                 FROM creditcontrol.checks k JOIN customers.customers c ON c.id = k.customer_id WHERE k.decision = 'HOLD'
                 ORDER BY k.created_at DESC LIMIT :n)
                UNION ALL
                (SELECT 'CREDIT_NOTE', n.decided_at, n.cn_no, c.name, n.total, n.id, lower(n.kind)
                 FROM receivables.credit_notes n JOIN customers.customers c ON c.id = n.customer_id WHERE n.status = 'APPROVED'
                 ORDER BY n.decided_at DESC LIMIT :n)
                ORDER BY at DESC LIMIT :n
                """).param("n", limit).query().listOfRows();
    }

    /* ---------------------------------------------------------------- live */

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void invoiceIssued(BillingEvents.InvoiceIssued e) {
        activity("INVOICE", e.invoiceNo(), customerName(e.customerId()), e.total(), e.invoiceId().toString());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void receipt(ReceivablesEvents.ReceiptPosted e) {
        activity("RECEIPT", e.receiptNo(), customerName(e.customerId()), e.amount(), e.receiptId().toString());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void creditNote(ReceivablesEvents.CreditNoteApproved e) {
        activity("CREDIT_NOTE", e.creditNoteNo(), customerName(e.customerId()), e.total(), e.creditNoteId().toString());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void held(CreditControlApi.LoadHeld e) {
        activity("HOLD", e.orderRef(), e.customerName(), e.amount(), e.customerId().toString());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void deliveries(BillingEvents.ItemsReceived e) {
        refreshSoon();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void approval(ApprovalEvents.Requested e) {
        live.publish("approval", Map.of("requestNo", e.requestNo(), "actionType", e.actionType(), "subject", String.valueOf(e.subjectRef()),
                "amount", e.amount(), "requiredRole", e.requiredRole(), "requestedBy", e.requestedBy()));
        refreshSoon();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void decided(ApprovalEvents.Decided e) {
        refreshSoon();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void walletLow(WalletEvents.BalanceLow e) {
        activity("WALLET_LOW", e.customerName(), e.customerId().toString(), e.balance(), e.customerId().toString());
    }

    private String customerName(java.util.UUID id) {
        return jdbc.sql("SELECT name FROM customers.customers WHERE id = :id").param("id", id).query(String.class).optional().orElse("");
    }

    private void activity(String type, String ref, String party, BigDecimal amount, String id) {
        if (live.subscribers() == 0) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("ref", ref);
        m.put("party", party);
        m.put("amount", amount);
        m.put("id", id);
        m.put("at", OffsetDateTime.now(ZoneOffset.UTC));
        live.publish("activity", m);
        refreshSoon();
    }

    /** Coalesces bursts: at most one metrics snapshot every 750 ms. */
    private void refreshSoon() {
        if (live.subscribers() == 0 || !pending.compareAndSet(false, true)) {
            return;
        }
        scheduler.schedule(() -> {
            pending.set(false);
            try {
                live.publish("metrics", snapshot());
            } catch (RuntimeException ex) {
                log.warn("Could not refresh live metrics: {}", ex.getMessage());
            }
        }, 750, TimeUnit.MILLISECONDS);
    }
}
