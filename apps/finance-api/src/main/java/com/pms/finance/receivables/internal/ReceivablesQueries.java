package com.pms.finance.receivables.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.receivables.internal.ReceiptService.Receipt;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class ReceivablesQueries {

    private final JdbcClient jdbc;
    private final ReceiptService receipts;
    private final BillingApi billing;
    private final CustomersApi customers;
    private final FinanceClock clock;

    public ReceivablesQueries(JdbcClient jdbc, ReceiptService receipts, BillingApi billing, CustomersApi customers,
                              FinanceClock clock) {
        this.jdbc = jdbc;
        this.receipts = receipts;
        this.billing = billing;
        this.customers = customers;
        this.clock = clock;
    }

    public ReceiptList receipts(UUID customerId, String method, String status, LocalDate from, LocalDate to, String q,
                                Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (customerId != null) {
            where.append(" AND r.customer_id = :c");
            args.put("c", customerId);
        }
        if (method != null && !method.isBlank()) {
            where.append(" AND r.method = :m");
            args.put("m", method);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND r.status = :s");
            args.put("s", status);
        }
        if (from != null) {
            where.append(" AND r.received_at >= :from");
            args.put("from", from.atStartOfDay(clock.zone()).toOffsetDateTime());
        }
        if (to != null) {
            where.append(" AND r.received_at < :to");
            args.put("to", to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime());
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (r.receipt_no ILIKE :q OR coalesce(r.reference,'') ILIKE :q OR c.name ILIKE :q OR coalesce(r.payer_name,'') ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        String base = " FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id";
        long total = jdbc.sql("SELECT count(*)" + base + where).params(args).query(Long.class).single();
        BigDecimal sum = jdbc.sql("SELECT coalesce(sum(r.amount) FILTER (WHERE r.status = 'POSTED'), 0)" + base + where)
                .params(args).query(BigDecimal.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<Receipt> items = jdbc.sql(ReceiptService.RECEIPT_SELECT + where + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .params(args).query(Receipt.class).list();
        return new ReceiptList(items, page == null ? 0 : page, PageResult.limit(size), total, Amounts.money(sum));
    }

    /** The cashier's figures: received today and this month (by method), money left on account, and reversals. */
    public Map<String, Object> receiptSummary() {
        LocalDate today = clock.today();
        OffsetDateTime dayStart = today.atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime monthStart = today.withDayOfMonth(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime lastMonthStart = today.withDayOfMonth(1).minusMonths(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        // Last month up to the same day and time, so the comparison is like for like.
        OffsetDateTime lastMonthSameTime = clock.now().minusMonths(1);
        Map<String, Object> out = new LinkedHashMap<>(jdbc.sql("""
                SELECT coalesce(sum(settled_amount) FILTER (WHERE status = 'POSTED' AND received_at >= :day), 0) AS today_amount,
                       count(*) FILTER (WHERE status = 'POSTED' AND received_at >= :day) AS today_count,
                       coalesce(sum(settled_amount) FILTER (WHERE status = 'POSTED' AND received_at >= :month), 0) AS month_amount,
                       count(*) FILTER (WHERE status = 'POSTED' AND received_at >= :month) AS month_count,
                       coalesce(sum(settled_amount) FILTER (WHERE status = 'POSTED' AND received_at >= :lastMonth AND received_at < :lastMonthSameTime), 0) AS last_month_to_date,
                       coalesce(sum(settled_amount) FILTER (WHERE status = 'REVERSED' AND received_at >= :month), 0) AS reversed_amount,
                       count(*) FILTER (WHERE status = 'REVERSED' AND received_at >= :month) AS reversed_count
                FROM receivables.receipts WHERE received_at >= :lastMonth
                """).param("day", dayStart).param("month", monthStart).param("lastMonth", lastMonthStart)
                .param("lastMonthSameTime", lastMonthSameTime).query().singleRow());
        out.putAll(jdbc.sql("""
                SELECT coalesce(sum(left_over), 0) AS unapplied_amount, count(*) FILTER (WHERE left_over > 0.004) AS unapplied_count
                FROM (SELECT r.settled_amount - coalesce((SELECT sum(a.amount) FROM receivables.allocations a
                                                           WHERE a.receipt_id = r.id AND a.reversed_at IS NULL), 0) AS left_over
                      FROM receivables.receipts r WHERE r.status = 'POSTED') x
                """).query().singleRow());
        out.put("byMethod", jdbc.sql("""
                SELECT method, sum(settled_amount) AS amount, count(*) AS receipts FROM receivables.receipts
                WHERE status = 'POSTED' AND received_at >= :month GROUP BY method ORDER BY 2 DESC
                """).param("month", monthStart).query().listOfRows());
        return out;
    }

    public Map<String, Object> receiptDetail(UUID id) {
        Receipt r = receipts.receipt(id);
        List<Map<String, Object>> allocations = jdbc.sql("""
                SELECT a.id, a.invoice_id, i.invoice_no, i.invoice_date, i.order_ref, a.amount, a.kind, a.created_at, a.reversed_at,
                       (SELECT sum(l.tonnes) FROM billing.invoice_lines l WHERE l.invoice_id = i.id) AS tonnes
                FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.receipt_id = :id ORDER BY a.created_at DESC, a.id DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> entries = jdbc.sql("""
                SELECT id, entry_no, entry_date, source_type, memo, total FROM ledger.journal_entries WHERE source_id = :id ORDER BY created_at DESC, id DESC
                """).param("id", id).query().listOfRows();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("receipt", r);
        out.put("allocations", allocations);
        out.put("journals", entries);
        return out;
    }

    /** Everything the cash allocation workbench needs for one customer. */
    public Map<String, Object> openItems(UUID customerId) {
        CustomerView c = customers.get(customerId);
        LocalDate today = clock.today();
        List<Map<String, Object>> invoices = new ArrayList<>();
        for (BillingApi.InvoiceBalance b : billing.openInvoices(customerId, false)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id());
            m.put("invoiceNo", b.invoiceNo());
            m.put("kind", b.kind());
            m.put("invoiceDate", b.invoiceDate());
            m.put("dueDate", b.dueDate());
            m.put("total", b.total());
            m.put("balance", b.balance());
            m.put("status", b.status());
            m.put("daysOverdue", b.dueDate() != null && b.dueDate().isBefore(today) ? today.toEpochDay() - b.dueDate().toEpochDay() : 0);
            invoices.add(m);
        }
        BigDecimal openTotal = invoices.stream().map(m -> (BigDecimal) m.get("balance")).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", c);
        out.put("invoices", invoices);
        out.put("openTotal", Amounts.money(openTotal));
        out.put("credit", receipts.depositBalance(customerId));
        return out;
    }

    public Statement statement(UUID customerId, LocalDate from, LocalDate to) {
        CustomerView c = customers.get(customerId);
        String union = """
                SELECT invoice_date AS doc_date, kind AS doc_type, invoice_no AS doc_no,
                       CASE WHEN kind = 'DEBIT_NOTE' THEN 'Debit note' ELSE 'Invoice' END
                         || coalesce(' · order ' || order_ref, '')
                         || coalesce(' · ' || to_char(NULLIF((SELECT sum(l.tonnes) FROM billing.invoice_lines l WHERE l.invoice_id = invoices.id), 0),
                                                      'FM999,999,990.00') || ' t of cement', '') AS description,
                       total AS debit, 0::numeric AS credit, issued_at AS sort_at, 0 AS part
                FROM billing.invoices WHERE customer_id = :c AND kind IN ('INVOICE','DEBIT_NOTE') AND invoice_no IS NOT NULL
                  AND status NOT IN ('DRAFT','DISCARDED')
                UNION ALL
                -- A payment is shown as the money received, then any tax the customer withheld from it (each settles the invoice).
                SELECT (received_at AT TIME ZONE 'Africa/Accra')::date, 'RECEIPT', receipt_no,
                       'Payment · ' || replace(lower(method), '_', ' ') || coalesce(' ' || reference, ''),
                       0, amount, received_at, 1
                FROM receivables.receipts WHERE customer_id = :c AND amount > 0
                UNION ALL
                SELECT (received_at AT TIME ZONE 'Africa/Accra')::date, 'WHT', receipt_no,
                       'WHT deducted' || coalesce(' · certificate ' || NULLIF(wht_certificate_no, ''), ''),
                       0, wht_amount, received_at, 2
                FROM receivables.receipts WHERE customer_id = :c AND wht_amount > 0
                UNION ALL
                SELECT (received_at AT TIME ZONE 'Africa/Accra')::date, 'VAT_WITHHELD', receipt_no,
                       'VAT withheld' || coalesce(' · certificate ' || NULLIF(vat_withholding_certificate_no, ''), ''),
                       0, vat_withheld_amount, received_at, 3
                FROM receivables.receipts WHERE customer_id = :c AND vat_withheld_amount > 0
                UNION ALL
                SELECT (reversed_at AT TIME ZONE 'Africa/Accra')::date, 'REVERSAL', receipt_no,
                       'Payment reversed' || CASE WHEN wht_amount + vat_withheld_amount > 0 THEN ' with its withheld tax' ELSE '' END
                         || coalesce(' · ' || NULLIF(reversal_reason, ''), ''), settled_amount, 0, reversed_at, 4
                FROM receivables.receipts WHERE customer_id = :c AND status = 'REVERSED'
                UNION ALL
                -- The whole credit note: any part beyond what the invoice still owed is held on the customer's account.
                SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date, 'CREDIT_NOTE', n.cn_no,
                       'Credit note on ' || i.invoice_no || ' · ' || n.reason
                         || CASE WHEN n.to_account > 0 THEN ' · ' || to_char(n.to_account, 'FM999,999,990.00') || ' to your account' ELSE '' END,
                       0, n.total, n.decided_at, 0
                FROM receivables.credit_notes n JOIN billing.invoices i ON i.id = n.invoice_id
                WHERE n.customer_id = :c AND n.status = 'APPROVED' AND n.total > 0
                UNION ALL
                SELECT (w.decided_at AT TIME ZONE 'Africa/Accra')::date, 'WRITE_OFF', w.write_off_no,
                       'Written off on ' || i.invoice_no, 0, w.amount, w.decided_at, 0
                FROM receivables.write_offs w JOIN billing.invoices i ON i.id = w.invoice_id
                WHERE w.customer_id = :c AND w.status = 'APPROVED'
                UNION ALL
                SELECT (decided_at AT TIME ZONE 'Africa/Accra')::date, 'REFUND', refund_no, 'Refund of credit', amount, 0, decided_at, 0
                FROM receivables.refunds WHERE customer_id = :c AND status IN ('APPROVED','PAID')
                """;
        BigDecimal opening = jdbc.sql("SELECT coalesce(sum(debit - credit), 0) FROM (" + union + ") s WHERE doc_date < :from")
                .param("c", customerId).param("from", from).query(BigDecimal.class).single();
        List<StatementLine> lines = new ArrayList<>();
        BigDecimal[] running = {Amounts.money(opening)};
        jdbc.sql("SELECT * FROM (" + union + ") s WHERE doc_date BETWEEN :from AND :to ORDER BY doc_date, sort_at, doc_no, part")
                .param("c", customerId).param("from", from).param("to", to).query((rs, i) -> {
                    BigDecimal d = rs.getBigDecimal("debit");
                    BigDecimal cr = rs.getBigDecimal("credit");
                    running[0] = running[0].add(d).subtract(cr);
                    lines.add(new StatementLine(rs.getObject("doc_date", LocalDate.class), rs.getString("doc_type"),
                            rs.getString("doc_no"), rs.getString("description"), Amounts.money(d), Amounts.money(cr),
                            Amounts.money(running[0])));
                    return null;
                }).list();
        // Every figure is as at the statement's last day, so a past month's statement reads as it stood then.
        Map<String, BigDecimal> ageing = ageing(customerId, to);
        BigDecimal overdue = Amounts.money(ageing.get("d30").add(ageing.get("d60")).add(ageing.get("d90")).add(ageing.get("over90")));
        return new Statement(c, from, to, Amounts.money(opening), lines, Amounts.money(running[0]), overdue,
                receipts.depositBalance(customerId, to), ageing, PeriodTotals.of(lines));
    }

    /** What happened in the statement's period, by kind: charges, money received, tax withheld, and credit notes and write-offs. */
    public record PeriodTotals(BigDecimal charges, BigDecimal paid, BigDecimal wht, BigDecimal vatWithheld, BigDecimal credited) {
        static PeriodTotals of(List<StatementLine> lines) {
            java.util.function.Function<java.util.function.Predicate<StatementLine>, BigDecimal> credits = keep -> Amounts.money(lines.stream()
                    .filter(keep).map(StatementLine::credit).reduce(BigDecimal.ZERO, BigDecimal::add));
            return new PeriodTotals(Amounts.money(lines.stream().map(StatementLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add)),
                    credits.apply(l -> "RECEIPT".equals(l.type())), credits.apply(l -> "WHT".equals(l.type())),
                    credits.apply(l -> "VAT_WITHHELD".equals(l.type())),
                    credits.apply(l -> "CREDIT_NOTE".equals(l.type()) || "WRITE_OFF".equals(l.type())));
        }
    }

    /**
     * Amounts owed by age on {@code asAt}: current, 1-30, 31-60, 61-90, over 90 days past due. Each invoice counts what it
     * still owed that day: its total less the payments matched to it, credit notes and write-offs by then.
     */
    public Map<String, BigDecimal> ageing(UUID customerId, LocalDate asAt) {
        Map<String, Object> r = jdbc.sql("""
                SELECT coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d60,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 61 AND 90), 0) AS d90,
                       coalesce(sum(b) FILTER (WHERE d > 90), 0) AS over90
                FROM (SELECT i.total
                        - coalesce((SELECT sum(a.amount) FROM receivables.allocations a WHERE a.invoice_id = i.id
                              AND (a.created_at AT TIME ZONE 'Africa/Accra')::date <= :asAt
                              AND (a.reversed_at IS NULL OR (a.reversed_at AT TIME ZONE 'Africa/Accra')::date > :asAt)), 0)
                        - coalesce((SELECT sum(n.total - n.to_account) FROM receivables.credit_notes n WHERE n.invoice_id = i.id
                              AND n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date <= :asAt), 0)
                        - coalesce((SELECT sum(w.amount) FROM receivables.write_offs w WHERE w.invoice_id = i.id
                              AND w.status = 'APPROVED' AND (w.decided_at AT TIME ZONE 'Africa/Accra')::date <= :asAt), 0) AS b,
                        :asAt - i.due_date AS d
                      FROM billing.invoices i WHERE i.customer_id = :c AND i.kind IN ('INVOICE','DEBIT_NOTE')
                        AND i.invoice_no IS NOT NULL AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date <= :asAt) x
                WHERE b > 0
                """).param("c", customerId).param("asAt", asAt).query().singleRow();
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        r.forEach((k, v) -> out.put(k, Amounts.money((BigDecimal) v)));
        return out;
    }

    public PageResult<Map<String, Object>> creditNotes(String status, UUID customerId, Integer page, Integer size) {
        return list("""
                SELECT n.id, n.cn_no, n.kind, n.invoice_id, i.invoice_no, n.customer_id, c.name AS customer_name, n.net_amount,
                       n.tax_amount, n.total, n.reason, n.status, n.requested_name, n.requested_at, n.decided_name,
                       n.decided_at, n.decision_note, n.approval_request_id, n.document_id, n.to_account,
                       n.return_description, n.return_quantity, n.return_uom, n.return_status, n.return_received_quantity,
                       n.return_received_name, n.return_received_at, n.rebate_id
                FROM receivables.credit_notes n LEFT JOIN billing.invoices i ON i.id = n.invoice_id
                JOIN customers.customers c ON c.id = n.customer_id
                """, "n", "n.requested_at", status, customerId, page, size);
    }

    public PageResult<Map<String, Object>> writeOffs(String status, UUID customerId, Integer page, Integer size) {
        return list("""
                SELECT w.id, w.write_off_no, w.invoice_id, i.invoice_no, w.customer_id, c.name AS customer_name, w.amount,
                       w.reason, w.status, w.requested_name, w.created_at, w.decided_name, w.decided_at, w.approval_request_id
                FROM receivables.write_offs w JOIN billing.invoices i ON i.id = w.invoice_id
                JOIN customers.customers c ON c.id = w.customer_id
                """, "w", "w.created_at", status, customerId, page, size);
    }

    public PageResult<Map<String, Object>> refunds(String status, UUID customerId, Integer page, Integer size) {
        return list("""
                SELECT f.id, f.refund_no, f.customer_id, c.name AS customer_name, f.amount, f.method, f.payee_name,
                       f.payee_account, f.reason, f.status, f.requested_name, f.created_at, f.decided_name, f.decided_at,
                       f.payout_ref, f.paid_at, f.approval_request_id
                FROM receivables.refunds f JOIN customers.customers c ON c.id = f.customer_id
                """, "f", "f.created_at", status, customerId, page, size);
    }

    private PageResult<Map<String, Object>> list(String select, String alias, String order, String status, UUID customerId,
                                                 Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND ").append(alias).append(".status = :s");
            args.put("s", status);
        }
        if (customerId != null) {
            where.append(" AND ").append(alias).append(".customer_id = :c");
            args.put("c", customerId);
        }
        long total = jdbc.sql("SELECT count(*) FROM (" + select + where + ") x").params(args).query(Long.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<Map<String, Object>> items = jdbc.sql(select + where + " ORDER BY " + order + " DESC, " + alias + ".id DESC LIMIT :limit OFFSET :offset")
                .params(args).query().listOfRows();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public record ReceiptList(List<Receipt> items, int page, int size, long total, BigDecimal sumAmount) {
    }

    public record StatementLine(LocalDate date, String type, String docNo, String description, BigDecimal debit,
                                BigDecimal credit, BigDecimal balance) {
    }

    /** {@code credit}: money on the customer's account, paid or credited but not yet matched to an invoice. */
    public record Statement(CustomerView customer, LocalDate from, LocalDate to, BigDecimal opening,
                            List<StatementLine> lines, BigDecimal closing, BigDecimal overdue, BigDecimal credit,
                            Map<String, BigDecimal> ageing, PeriodTotals period) {
    }

    @SuppressWarnings("unused")
    private static OffsetDateTime unused() {
        return null;
    }
}
