package com.pms.finance.reporting.internal;

import static com.pms.finance.reporting.internal.Detail.blocks;
import static com.pms.finance.reporting.internal.Detail.totals;
import static com.pms.finance.reporting.internal.Detail.band;
import static com.pms.finance.reporting.internal.Detail.bands;
import static com.pms.finance.reporting.internal.Detail.bar;
import static com.pms.finance.reporting.internal.Detail.bars;
import static com.pms.finance.reporting.internal.Detail.compare;
import static com.pms.finance.reporting.internal.Detail.date;
import static com.pms.finance.reporting.internal.Detail.f;
import static com.pms.finance.reporting.internal.Detail.fields;
import static com.pms.finance.reporting.internal.Detail.money;
import static com.pms.finance.reporting.internal.Detail.note;
import static com.pms.finance.reporting.internal.Detail.table;
import static com.pms.finance.reporting.internal.Detail.text;
import static com.pms.finance.reporting.internal.SalesWindows.fmt;
import static com.pms.finance.reporting.internal.SalesWindows.monthLabel;
import static com.pms.finance.reporting.internal.SalesWindows.sourceLabel;
import static com.pms.finance.reporting.internal.WindowReads.dec;
import static com.pms.finance.reporting.internal.WindowReads.nz;
import static com.pms.finance.reporting.internal.WindowReads.str;

import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Report windows for the general ledger: accounts, journal entries, and the checks that compare records with the ledger. */
@Component
class LedgerWindows {

    private static final BigDecimal TOLERANCE = BigDecimal.ONE;

    private final WindowReads r;
    private final TaxReconciliation tax;
    private final PayablesApi payables;

    LedgerWindows(WindowReads r, TaxReconciliation tax, PayablesApi payables) {
        this.r = r;
        this.tax = tax;
        this.payables = payables;
    }

    /* ================================================================ K0 · earnings to date */

    /**
     * The balance sheet's "Earnings to date": every income and expense account up to the day, since no year has been
     * closed into retained earnings. Each account opens its own window.
     */
    Detail earnings(WindowReads.Period p) {
        LocalDate at = p.end() != null ? p.end() : LocalDate.now(java.time.ZoneId.of("Africa/Accra"));
        List<Map<String, Object>> rows = r.list("""
                SELECT a.code || ' ' || a.name AS account, a.type,
                       CASE WHEN a.type = 'REVENUE' THEN sum(l.credit) - sum(l.debit) ELSE sum(l.debit) - sum(l.credit) END AS amount,
                       'account:' || a.code AS _open
                FROM ledger.accounts a JOIN ledger.journal_lines l ON l.account_code = a.code AND l.entry_date <= :at
                WHERE a.type IN ('REVENUE', 'EXPENSE')
                GROUP BY a.code, a.name, a.type HAVING sum(l.debit) <> sum(l.credit) ORDER BY a.code
                """, Map.of("at", at));
        List<Map<String, Object>> income = rows.stream().filter(x -> "REVENUE".equals(x.get("type"))).toList();
        List<Map<String, Object>> costs = rows.stream().filter(x -> "EXPENSE".equals(x.get("type"))).toList();
        BigDecimal in = income.stream().map(x -> dec(x.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal out = costs.stream().map(x -> dec(x.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal earned = in.subtract(out);
        return new Detail.Builder("earnings", at.toString())
                .head("Earnings to date", fmt(at), earned.signum() >= 0 ? "Profit" : "Loss", earned.signum() >= 0 ? "good" : "bad")
                .subtitle("Income less expenses up to " + fmt(at) + ", not yet closed into retained earnings")
                .figure("Income", in, "money")
                .figure("Expenses", out, "money")
                .figure("Earnings", earned, "money", earned.signum() >= 0 ? "good" : "bad", null, null)
                .tab("income", "Income", income.size(), blocks(
                        income.isEmpty() ? note("neutral", "No income posted up to this day.")
                                : table(null, List.of(text("account", "Account"), money("amount", "Amount")), income, totals("amount", in))))
                .tab("expenses", "Expenses", costs.size(), blocks(
                        costs.isEmpty() ? note("neutral", "No expenses posted up to this day.")
                                : table(null, List.of(text("account", "Account"), money("amount", "Amount")), costs, totals("amount", out))))
                .page("Open the income statement", "/finance/reports/income-statement?from=" + at.withDayOfYear(1) + "&to=" + at)
                .build();
    }

    /* ================================================================ K · ledger account */

    Detail account(String code, WindowReads.Period p) {
        Map<String, Object> a = r.one("Ledger account", code, """
                SELECT a.*, (SELECT name FROM ledger.accounts x WHERE x.code = a.parent_code) AS parent_name FROM ledger.accounts a WHERE a.code = :c
                """, Map.of("c", code));
        LocalDate to = p.end();
        // Opened from an as-at report (trial balance, balance sheet): the year's movements up to that day.
        LocalDate from = p.from() != null ? p.from() : p.asAt() != null ? to.withDayOfYear(1) : to.withDayOfMonth(1);
        boolean pl = List.of("REVENUE", "EXPENSE").contains(a.get("type"));
        boolean credit = "CREDIT".equals(a.get("normal_side"));
        Map<String, Object> s = r.one("Ledger account", code, """
                SELECT coalesce(sum(debit - credit) FILTER (WHERE entry_date < :f), 0) AS opening,
                       coalesce(sum(debit) FILTER (WHERE entry_date >= :f), 0) AS debits,
                       coalesce(sum(credit) FILTER (WHERE entry_date >= :f), 0) AS credits,
                       count(*) FILTER (WHERE entry_date >= :f) AS lines
                FROM ledger.journal_lines WHERE account_code = :c AND entry_date <= :t
                """, Map.of("c", code, "f", from, "t", to));
        // Income and expense accounts show the period only; balance-sheet accounts carry their balance forward.
        BigDecimal opening = pl ? BigDecimal.ZERO : side(dec(s.get("opening")), credit);
        BigDecimal movement = side(dec(s.get("debits")).subtract(dec(s.get("credits"))), credit);
        BigDecimal closing = opening.add(movement);
        Detail.Builder d = new Detail.Builder("account", code)
                .head("Ledger account", code, words(str(a.get("type"))) + (Boolean.TRUE.equals(a.get("is_control")) ? " · control" : ""),
                        Boolean.FALSE.equals(a.get("is_active")) ? "neutral" : "info")
                .subtitle(str(a.get("name")) + " · " + fmt(from) + " to " + fmt(to))
                .figure(pl ? "Start of period" : "Opening balance", opening, "money")
                .figure("Debits", s.get("debits"), "money")
                .figure("Credits", s.get("credits"), "money")
                .figure(pl ? "For the period" : "Closing balance", closing, "money", closing.signum() < 0 ? "warn" : null,
                        closing.signum() < 0 ? "against its normal side" : null, null)
                .page("Open in the ledger", "/finance/ledger/accounts?open=" + code);
        List<Map<String, Object>> monthly = r.list("""
                WITH m AS (SELECT to_char(d, 'YYYY-MM') AS month FROM generate_series(date_trunc('month', CAST(:t AS date)) - interval '11 months',
                                  date_trunc('month', CAST(:t AS date)), interval '1 month') d)
                SELECT m.month, coalesce(sum(l.debit), 0) AS debit, coalesce(sum(l.credit), 0) AS credit
                FROM m LEFT JOIN ledger.journal_lines l ON l.account_code = :c AND to_char(l.entry_date, 'YYYY-MM') = m.month
                GROUP BY m.month ORDER BY m.month
                """, Map.of("c", code, "t", to));
        List<Map<String, Object>> barItems = new ArrayList<>();
        monthly.forEach(m -> barItems.add(bar(monthLabel(str(m.get("month"))), m.get("debit"), m.get("credit"))));
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(f("Name", a.get("name")), f("Type", words(str(a.get("type")))), f("Normal side", words(str(a.get("normal_side")))),
                        f("Used for", a.get("purpose") == null ? null : words(str(a.get("purpose")))),
                        f("Under", a.get("parent_code") == null ? null : a.get("parent_code") + " " + a.get("parent_name"), "text",
                                a.get("parent_code") == null ? null : "account:" + a.get("parent_code")),
                        f("Currency", a.get("currency")), f("PMS export code", a.get("pms_code")), f("Description", a.get("description")))),
                bars("Debits and credits, last 12 months", "money", List.of("Debits", "Credits"), barItems)));
        List<Map<String, Object>> lines = r.list("""
                SELECT l.entry_date, e.entry_no, e.id AS entry_id, e.source_type, e.source_id, e.source_no, coalesce(l.memo, e.memo) AS memo,
                       coalesce(c.name, s.name) AS party, l.debit, l.credit
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                LEFT JOIN customers.customers c ON c.id = l.customer_id LEFT JOIN payables.suppliers s ON s.id = l.supplier_id
                WHERE l.account_code = :c AND l.entry_date BETWEEN :f AND :t ORDER BY l.entry_date, e.entry_no, l.line_no LIMIT 501
                """, Map.of("c", code, "f", from, "t", to));
        boolean cut = lines.size() > 500;
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal run = opening;
        if (!pl) {
            Map<String, Object> bf = new LinkedHashMap<>();
            bf.put("entry_date", from);
            bf.put("what", "Brought forward");
            bf.put("balance", opening);
            bf.put("_tone", "muted");
            rows.add(bf);
        }
        for (Map<String, Object> l : lines.subList(0, Math.min(500, lines.size()))) {
            run = run.add(side(dec(l.get("debit")).subtract(dec(l.get("credit"))), credit));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("entry_date", l.get("entry_date"));
            row.put("entry_no", l.get("entry_no"));
            row.put("what", sourceLabel(str(l.get("source_type"))) + (l.get("source_no") != null ? " " + l.get("source_no") : ""));
            row.put("party", l.get("party"));
            row.put("memo", l.get("memo"));
            row.put("debit", nz(dec(l.get("debit"))));
            row.put("credit", nz(dec(l.get("credit"))));
            row.put("balance", run);
            row.put("_open", WindowRefs.source(str(l.get("source_type")), l.get("source_id"), l.get("entry_id")));
            rows.add(row);
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("debit", s.get("debits"));
        totals.put("credit", s.get("credits"));
        totals.put("balance", closing);
        d.tab("lines", "Postings", ((Number) s.get("lines")).intValue(), blocks(
                cut ? note("info", "The first 500 postings of " + s.get("lines") + " are shown. Narrow the report's dates to see the rest.") : null,
                table(null, List.of(date("entry_date", "Date"), text("entry_no", "Entry"), text("what", "From"), text("party", "Customer or supplier"),
                        text("memo", "Memo"), money("debit", "Debit"), money("credit", "Credit"), money("balance", "Balance")), rows, totals)));
        List<Map<String, Object>> bySource = r.list("""
                SELECT e.source_type, count(*) AS lines, coalesce(sum(l.debit), 0) AS debit, coalesce(sum(l.credit), 0) AS credit
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = :c AND l.entry_date BETWEEN :f AND :t GROUP BY 1 ORDER BY 3 + 4 DESC
                """, Map.of("c", code, "f", from, "t", to));
        bySource.forEach(x -> x.put("source", sourceLabel(str(x.get("source_type")))));
        d.tab("sources", "By source", null, blocks(table("Where the postings came from", List.of(text("source", "From"),
                Detail.num("lines", "Postings"), money("debit", "Debits"), money("credit", "Credits")), bySource)));
        return d.build();
    }

    private static BigDecimal side(BigDecimal debitLessCredit, boolean credit) {
        return credit ? debitLessCredit.negate() : debitLessCredit;
    }

    /* ================================================================ L · journal entry */

    Detail journal(UUID id) {
        Map<String, Object> e = r.one("Journal entry", id, """
                SELECT e.*, (SELECT x.entry_no FROM ledger.journal_entries x WHERE x.id = e.reversal_of) AS reverses_no,
                       (SELECT x.id FROM ledger.journal_entries x WHERE x.reversal_of = e.id LIMIT 1) AS reversed_by,
                       (SELECT x.entry_no FROM ledger.journal_entries x WHERE x.reversal_of = e.id LIMIT 1) AS reversed_by_no
                FROM ledger.journal_entries e WHERE e.id = :id
                """, Map.of("id", id));
        String source = WindowRefs.source(str(e.get("source_type")), e.get("source_id"), null);
        boolean reversed = e.get("reversed_by") != null;
        Detail.Builder d = new Detail.Builder("journal", id.toString())
                .head("Journal entry", str(e.get("entry_no")), reversed ? "Reversed" : e.get("reversal_of") != null ? "Reversal" : "Posted",
                        reversed ? "bad" : e.get("reversal_of") != null ? "warn" : "good")
                .subtitle(str(e.get("memo")))
                .figure("Date", e.get("entry_date"), "date")
                .figure("Total", e.get("total"), "money")
                .figure("From", sourceLabel(str(e.get("source_type"))), "text", null, str(e.get("source_no")), source)
                .figure("Period", e.get("period"), "text")
                .page("Open in the ledger", "/finance/ledger/journals?open=" + id);
        if (reversed) {
            d.notice("bad", "Reversed by " + e.get("reversed_by_no") + ".");
        }
        d.tab("overview", "Overview", null, blocks(fields(null, List.of(
                f("Entry date", e.get("entry_date"), "date"), f("Period", e.get("period")),
                f("From", sourceLabel(str(e.get("source_type"))) + (e.get("source_no") != null ? " " + e.get("source_no") : ""), "text", source),
                f("Memo", e.get("memo")), f("Posted by", e.get("created_name")), f("Posted", e.get("created_at"), "datetime"),
                f("Currency", e.get("currency")),
                f("Reverses", e.get("reverses_no"), "text", e.get("reversal_of") != null ? "journal:" + e.get("reversal_of") : null),
                f("Reversed by", e.get("reversed_by_no"), "text", reversed ? "journal:" + e.get("reversed_by") : null)))));
        List<Map<String, Object>> lines = r.list("""
                SELECT l.line_no, l.account_code, a.name AS account_name, coalesce(c.name, s.name) AS party, l.sku, l.cost_centre,
                       coalesce(l.memo, '') AS memo, l.debit, l.credit, l.txn_currency, l.txn_amount, l.fx_rate
                FROM ledger.journal_lines l LEFT JOIN ledger.accounts a ON a.code = l.account_code
                LEFT JOIN customers.customers c ON c.id = l.customer_id LEFT JOIN payables.suppliers s ON s.id = l.supplier_id
                WHERE l.entry_id = :id ORDER BY l.line_no
                """, Map.of("id", id));
        BigDecimal dr = BigDecimal.ZERO;
        BigDecimal cr = BigDecimal.ZERO;
        for (Map<String, Object> l : lines) {
            dr = dr.add(dec(l.get("debit")));
            cr = cr.add(dec(l.get("credit")));
            l.put("account", l.get("account_code") + " " + (l.get("account_name") == null ? "" : l.get("account_name")));
            l.put("debit", nz(dec(l.get("debit"))));
            l.put("credit", nz(dec(l.get("credit"))));
            if (l.get("txn_currency") != null && !"GHS".equals(str(l.get("txn_currency")).trim())) {
                l.put("foreign", str(l.get("txn_currency")).trim() + " " + dec(l.get("txn_amount")).toPlainString() + " @ " + dec(l.get("fx_rate")).stripTrailingZeros().toPlainString());
            }
            l.put("_open", "account:" + l.get("account_code"));
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("debit", dr);
        totals.put("credit", cr);
        d.tab("lines", "Lines", lines.size(), blocks(
                table(null, List.of(text("account", "Account"), text("party", "Customer or supplier"), text("sku", "Product"), text("memo", "Memo"),
                        text("foreign", "Foreign amount"), money("debit", "Debit"), money("credit", "Credit")), lines, totals),
                dr.compareTo(cr) == 0 ? note("good", "Debits equal credits.") : note("bad", "Debits and credits differ by " + dr.subtract(cr).toPlainString() + ".")));
        d.tab("history", "History", null, blocks(r.history(List.of("journal_entry", "manual_journal"), id)));
        return d.build();
    }

    /* ================================================================ O · checks */

    Detail check(String what, WindowReads.Period p) {
        int colon = what.indexOf(':');
        String kind = colon < 0 ? what : what.substring(0, colon);
        String key = colon < 0 ? "" : what.substring(colon + 1);
        return switch (kind) {
            case "tax" -> taxCheck(key, p);
            case "vat" -> vatCheck(key, p);
            case "ar" -> receivablesCheck(key);
            case "ap" -> payablesCheck(key, p);
            default -> throw new BusinessRuleException("NO_WINDOW", "There's no check called " + what + ".");
        };
    }

    /** A tax control account: what the invoices and bills say against what the ledger holds, and where the difference sits. */
    private Detail taxCheck(String code, WindowReads.Period p) {
        LocalDate to = p.end();
        LocalDate from = p.start() != null ? p.start() : to.withDayOfMonth(1);
        Map<String, Object> row = tax.rows(from, to).stream().filter(x -> code.equals(x.get("account"))).findFirst()
                .orElseThrow(() -> NotFoundException.of("Tax account", code));
        Map<String, Object> a = r.one("Ledger account", code, "SELECT code, name, purpose FROM ledger.accounts WHERE code = :c", Map.of("c", code));
        String purpose = str(a.get("purpose"));
        BigDecimal diff = dec(row.get("difference"));
        boolean agrees = diff.abs().compareTo(TOLERANCE) <= 0;
        Detail.Builder d = new Detail.Builder("check", "tax:" + code)
                .head("Tax check", code + " " + a.get("name"), agrees ? "Agrees" : "Review", agrees ? "good" : "bad")
                .subtitle(fmt(from) + " to " + fmt(to) + " · " + row.get("basis"))
                .figure("Schedule", row.get("schedule"), "money")
                .figure("Ledger", row.get("ledger"), "money", null, null, "account:" + code)
                .figure("Difference", diff, "money", agrees ? "good" : "bad", null, null)
                .page("Open the account", "/finance/ledger/accounts?open=" + code);
        List<Map<String, Object>> docs = new ArrayList<>();
        if (purpose.endsWith("_output") || purpose.equals("covid_output")) {
            docs = r.list("""
                    SELECT * FROM (
                      SELECT i.invoice_date AS day, i.invoice_no AS document, 'invoice:' || i.id AS _open, c.name AS party, it.component, it.amount
                      FROM billing.invoice_taxes it JOIN billing.invoices i ON i.id = it.invoice_id JOIN customers.customers c ON c.id = i.customer_id
                      WHERE it.output_account = :c AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                      UNION ALL
                      SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date, n.cn_no, 'credit-note:' || n.id, c.name, x->>'component', -CAST(x->>'amount' AS numeric)
                      FROM receivables.credit_notes n JOIN customers.customers c ON c.id = n.customer_id, jsonb_array_elements(n.tax_split) x
                      WHERE x->>'account' = :c AND n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ) y ORDER BY day DESC, document DESC LIMIT 300
                    """, Map.of("c", code, "f", from, "t", to));
        } else if (purpose.endsWith("_input")) {
            docs = r.list("""
                    SELECT b.bill_date AS day, b.bill_no AS document, 'bill:' || b.id AS _open, s.name AS party, bt.component, round(bt.amount * b.fx_rate, 2) AS amount
                    FROM payables.bill_taxes bt JOIN payables.bills b ON b.id = bt.bill_id JOIN payables.suppliers s ON s.id = b.supplier_id
                    WHERE bt.input_account = :c AND b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                    ORDER BY b.bill_date DESC, b.bill_no DESC LIMIT 300
                    """, Map.of("c", code, "f", from, "t", to));
        } else if ("wht_payable".equals(purpose)) {
            docs = r.list("""
                    SELECT (i.paid_at AT TIME ZONE 'Africa/Accra')::date AS day, b.bill_no AS document, 'payment:' || i.id AS _open, s.name AS party,
                           'WHT' AS component, round(i.wht_amount * coalesce(i.payment_fx_rate, b.fx_rate), 2) AS amount
                    FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id JOIN payables.suppliers s ON s.id = i.supplier_id
                    WHERE i.status = 'PAID' AND i.wht_amount > 0 AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY i.paid_at DESC LIMIT 300
                    """, Map.of("f", from, "t", to));
        }
        // Ledger postings that no document in the schedule accounts for: usually where a difference comes from.
        List<Map<String, Object>> orphans = r.list("""
                SELECT l.entry_date, e.entry_no, e.id AS entry_id, e.source_type, e.source_id, e.source_no, coalesce(l.memo, e.memo) AS memo, l.debit, l.credit
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = :c AND l.entry_date BETWEEN :f AND :t
                  AND e.source_type NOT IN ('invoice','debit_note','credit_note','bill','supplier_payment','debit_note')
                ORDER BY l.entry_date DESC LIMIT 200
                """, Map.of("c", code, "f", from, "t", to));
        orphans.forEach(o -> {
            o.put("what", sourceLabel(str(o.get("source_type"))) + (o.get("source_no") != null ? " " + o.get("source_no") : ""));
            o.put("debit", nz(dec(o.get("debit"))));
            o.put("credit", nz(dec(o.get("credit"))));
            o.put("_open", WindowRefs.source(str(o.get("source_type")), o.get("source_id"), o.get("entry_id")));
        });
        d.tab("overview", "Overview", null, blocks(
                compare(null, "Schedule (documents)", row.get("schedule"), "General ledger", row.get("ledger"), diff, agrees ? "good" : "bad",
                        agrees ? "The documents and the ledger agree." : "They differ by more than GHS 1.00: look at the postings below that no document explains."),
                table("Postings not from an invoice, bill or payment", List.of(date("entry_date", "Date"), text("entry_no", "Entry"), text("what", "From"),
                        text("memo", "Memo"), money("debit", "Debit"), money("credit", "Credit")), orphans)));
        d.tab("documents", "Schedule", docs.size(), blocks(table(docs.size() >= 300 ? "The latest 300" : null,
                List.of(date("day", "Date"), text("document", "Document"), text("party", "Customer or supplier"), text("component", "Tax"),
                        money("amount", "Amount")), docs)));
        return d.build();
    }

    /** A line of the VAT return: output on sales against input on purchases, with the documents behind each. */
    private Detail vatCheck(String component, WindowReads.Period p) {
        LocalDate to = p.end();
        LocalDate from = p.start() != null ? p.start() : to.withDayOfMonth(1);
        if ("withheld".equalsIgnoreCase(component)) {
            List<Map<String, Object>> receipts = r.list("""
                    SELECT r.id, (r.received_at AT TIME ZONE 'Africa/Accra')::date AS day, r.receipt_no, c.name AS customer, r.vat_withholding_certificate_no,
                           r.vat_withheld_amount FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.status = 'POSTED' AND r.vat_withheld_amount > 0 AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY r.received_at DESC
                    """, Map.of("f", from, "t", to));
            receipts.forEach(x -> x.put("_open", "receipt:" + x.get("id")));
            BigDecimal total = receipts.stream().map(x -> dec(x.get("vat_withheld_amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            Detail.Builder d = new Detail.Builder("check", "vat:withheld")
                    .head("VAT return line", "VAT withheld by customers", receipts.size() + " certificate" + (receipts.size() == 1 ? "" : "s"), "info")
                    .subtitle(fmt(from) + " to " + fmt(to))
                    .figure("Withheld", total, "money")
                    .figure("Receipts", receipts.size(), "number");
            d.tab("receipts", "Certificates", receipts.size(), blocks(table(null, List.of(date("day", "Date"), text("receipt_no", "Receipt"),
                    text("customer", "Customer"), text("vat_withholding_certificate_no", "Certificate"), money("vat_withheld_amount", "VAT withheld")),
                    receipts, Map.of("vat_withheld_amount", total))));
            return d.build();
        }
        List<Map<String, Object>> out = r.list("""
                SELECT * FROM (
                  SELECT i.invoice_date AS day, i.invoice_no AS document, 'invoice:' || i.id AS _open, c.name AS party, it.base, it.amount
                  FROM billing.invoice_taxes it JOIN billing.invoices i ON i.id = it.invoice_id JOIN customers.customers c ON c.id = i.customer_id
                  WHERE it.component = :k AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date, n.cn_no, 'credit-note:' || n.id, c.name, NULL, -CAST(x->>'amount' AS numeric)
                  FROM receivables.credit_notes n JOIN customers.customers c ON c.id = n.customer_id, jsonb_array_elements(n.tax_split) x
                  WHERE x->>'component' = :k AND n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                ) y ORDER BY day DESC, document DESC
                """, Map.of("k", component, "f", from, "t", to));
        List<Map<String, Object>> in = r.list("""
                SELECT b.bill_date AS day, b.bill_no AS document, 'bill:' || b.id AS _open, s.name AS party, round(bt.amount * b.fx_rate, 2) AS amount
                FROM payables.bill_taxes bt JOIN payables.bills b ON b.id = bt.bill_id JOIN payables.suppliers s ON s.id = b.supplier_id
                WHERE bt.component = :k AND b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                UNION ALL
                SELECT e.entry_date, n.note_no, 'bill:' || b.id, s.name, -round(n.tax_amount * bt.amount / b.tax_total * n.fx_rate, 2)
                FROM payables.debit_notes n JOIN payables.bills b ON b.id = n.bill_id JOIN payables.bill_taxes bt ON bt.bill_id = b.id
                JOIN payables.suppliers s ON s.id = b.supplier_id JOIN ledger.journal_entries e ON e.id = n.posted_entry_id
                WHERE bt.component = :k AND n.status = 'POSTED' AND n.tax_amount > 0 AND b.tax_total > 0 AND e.entry_date BETWEEN :f AND :t
                ORDER BY 1 DESC, 2 DESC
                """, Map.of("k", component, "f", from, "t", to));
        BigDecimal o = out.stream().map(x -> dec(x.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal i = in.stream().map(x -> dec(x.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        Detail.Builder d = new Detail.Builder("check", "vat:" + component)
                .head("VAT return line", component, o.subtract(i).signum() >= 0 ? "Payable" : "Refund due", o.subtract(i).signum() >= 0 ? "warn" : "good")
                .subtitle(fmt(from) + " to " + fmt(to))
                .figure("Output (sales)", o, "money")
                .figure("Input (purchases)", i, "money")
                .figure(o.subtract(i).signum() >= 0 ? "To pay GRA" : "To claim back", o.subtract(i).abs(), "money", o.subtract(i).signum() >= 0 ? "warn" : "good", null, null);
        d.tab("overview", "Overview", null, blocks(bands(null, "money", List.of(band("Output on sales", o, "warn"), band("Input on purchases", i, "good"))),
                fields(null, List.of(f("Sales documents", out.size(), "number"), f("Purchase documents", in.size(), "number")))));
        d.tab("output", "Sales", out.size(), blocks(table(null, List.of(date("day", "Date"), text("document", "Document"), text("party", "Customer"),
                money("base", "Taxable"), money("amount", component)), out, Map.of("amount", o))));
        d.tab("input", "Purchases", in.size(), blocks(table(null, List.of(date("day", "Date"), text("document", "Document"), text("party", "Supplier"),
                money("amount", component)), in, Map.of("amount", i))));
        return d.build();
    }

    /** Receivables tie-out for one customer (or all): open invoices against Trade receivables, and where they part. */
    private Detail receivablesCheck(String key) {
        UUID customer = "all".equals(key) || key.isBlank() ? null : UUID.fromString(key);
        String ar = "(SELECT code FROM ledger.accounts WHERE purpose = 'receivables')";
        String only = customer == null ? "" : " AND customer_id = :c";
        Map<String, Object> t = r.one("Customer", key, """
                SELECT coalesce((SELECT sum(total - paid_total - credited_total - written_off_total) FROM billing.invoices
                                 WHERE status IN ('ISSUED','PART_PAID')""" + only + "), 0) AS sub,"
                + " coalesce((SELECT sum(debit) - sum(credit) FROM ledger.journal_lines WHERE account_code = " + ar + only + "), 0) AS gl",
                customer == null ? Map.of() : Map.of("c", customer));
        BigDecimal sub = dec(t.get("sub"));
        BigDecimal gl = dec(t.get("gl"));
        BigDecimal diff = sub.subtract(gl);
        boolean agrees = diff.abs().compareTo(TOLERANCE) <= 0;
        String name = customer == null ? "All customers" : str(r.one("Customer", customer, "SELECT code || ' · ' || name AS n FROM customers.customers WHERE id = :id",
                Map.of("id", customer)).get("n"));
        Detail.Builder d = new Detail.Builder("check", "ar:" + key)
                .head("Receivables tie-out", name, agrees ? "Agrees" : "Investigate", agrees ? "good" : "bad")
                .subtitle("Now, " + fmt(r.clock.today()) + " · open invoices against Trade receivables")
                .figure("Receivables records", sub, "money")
                .figure("General ledger", gl, "money")
                .figure("Difference", diff, "money", agrees ? "good" : "bad", null, null);
        if (customer != null) {
            d.page("Open the customer", "/finance/customers/" + customer);
        }
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(compare(null, "Receivables records", sub, "General ledger", gl, diff, agrees ? "good" : "bad",
                agrees ? "The open invoices and the ledger agree." : "They differ: the lists below show what to look at first."));
        if (customer == null) {
            List<Map<String, Object>> off = r.list("""
                    WITH sub AS (SELECT customer_id, sum(total - paid_total - credited_total - written_off_total) AS s FROM billing.invoices
                                 WHERE status IN ('ISSUED','PART_PAID') GROUP BY customer_id),
                         gl AS (SELECT customer_id, sum(debit) - sum(credit) AS g FROM ledger.journal_lines WHERE account_code = """ + ar + """
                                GROUP BY customer_id)
                    SELECT coalesce(sub.customer_id, gl.customer_id) AS id, c.code, c.name, coalesce(sub.s, 0) AS sub, coalesce(gl.g, 0) AS gl,
                           coalesce(sub.s, 0) - coalesce(gl.g, 0) AS difference
                    FROM sub FULL JOIN gl ON gl.customer_id = sub.customer_id LEFT JOIN customers.customers c ON c.id = coalesce(sub.customer_id, gl.customer_id)
                    WHERE abs(coalesce(sub.s, 0) - coalesce(gl.g, 0)) > 1 ORDER BY abs(coalesce(sub.s, 0) - coalesce(gl.g, 0)) DESC LIMIT 100
                    """, Map.of());
            off.forEach(o -> o.put("_open", o.get("id") == null ? null : "check:ar:" + o.get("id")));
            blocks.add(table("Customers whose two figures differ", List.of(text("code", "Code"), text("name", "Customer"), money("sub", "Records"),
                    money("gl", "Ledger"), money("difference", "Difference")), off));
        } else {
            // Invoices whose open balance doesn't match what the ledger holds against them.
            List<Map<String, Object>> inv = r.list("""
                    SELECT i.id, i.invoice_no, i.invoice_date, i.status, i.total - i.paid_total - i.credited_total - i.written_off_total AS open,
                           coalesce((SELECT sum(l.debit - l.credit) FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                                     WHERE l.account_code = """ + ar + """
                                       AND l.customer_id = i.customer_id AND e.source_type IN ('invoice','debit_note') AND e.source_id = i.id), 0) AS posted
                    FROM billing.invoices i WHERE i.customer_id = :c AND i.status IN ('ISSUED','PART_PAID') ORDER BY i.invoice_date DESC LIMIT 200
                    """, Map.of("c", customer));
            inv.forEach(x -> x.put("_open", "invoice:" + x.get("id")));
            List<Map<String, Object>> loose = r.list("""
                    SELECT l.entry_date, e.entry_no, e.id AS entry_id, e.source_type, e.source_id, e.source_no, coalesce(l.memo, e.memo) AS memo, l.debit, l.credit
                    FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                    WHERE l.account_code = """ + ar + """
                      AND l.customer_id = :c AND e.source_type NOT IN ('invoice','debit_note','receipt','credit_application','credit_note','write_off')
                    ORDER BY l.entry_date DESC LIMIT 100
                    """, Map.of("c", customer));
            loose.forEach(o -> {
                o.put("what", sourceLabel(str(o.get("source_type"))) + (o.get("source_no") != null ? " " + o.get("source_no") : ""));
                o.put("debit", nz(dec(o.get("debit"))));
                o.put("credit", nz(dec(o.get("credit"))));
                o.put("_open", WindowRefs.source(str(o.get("source_type")), o.get("source_id"), o.get("entry_id")));
            });
            blocks.add(table("Other postings to Trade receivables", List.of(date("entry_date", "Date"), text("entry_no", "Entry"), text("what", "From"),
                    text("memo", "Memo"), money("debit", "Debit"), money("credit", "Credit")), loose));
            d.tab("invoices", "Open invoices", inv.size(), blocks(table(null, List.of(text("invoice_no", "Invoice"), date("invoice_date", "Dated"),
                    Detail.status("status", "Status"), money("open", "Open balance"), money("posted", "Posted when issued")), inv)));
        }
        d.tab("overview", "Overview", null, blocks);
        return d.build();
    }

    /** One area of the payables tie-out: the records against the control account, and the postings that explain it. */
    private Detail payablesCheck(String area, WindowReads.Period p) {
        LocalDate at = p.end();
        PayablesApi.SubLedgerTie t = payables.tieOut(at).stream().filter(x -> x.area().equalsIgnoreCase(area)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Tie-out area", area));
        String purpose = switch (t.area()) {
            case "Trade payables" -> "payables";
            case "Advances to suppliers" -> "supplier_advances";
            default -> "grni";
        };
        Map<String, Object> a = r.one("Ledger account", purpose, "SELECT code, name FROM ledger.accounts WHERE purpose = :p", Map.of("p", purpose));
        boolean agrees = t.difference().abs().compareTo(TOLERANCE) <= 0;
        Detail.Builder d = new Detail.Builder("check", "ap:" + area)
                .head("Payables tie-out", t.area(), agrees ? "Agrees" : "Investigate", agrees ? "good" : "bad")
                .subtitle("As at " + fmt(at) + " · account " + a.get("code") + " " + a.get("name"))
                .figure("Payables records", t.subLedger(), "money")
                .figure("General ledger", t.ledger(), "money", null, null, "account:" + a.get("code"))
                .figure("Difference", t.difference(), "money", agrees ? "good" : "bad", null, null)
                .page("Open the account", "/finance/ledger/accounts?open=" + a.get("code"));
        List<Map<String, Object>> loose = r.list("""
                SELECT l.entry_date, e.entry_no, e.id AS entry_id, e.source_type, e.source_id, e.source_no, coalesce(l.memo, e.memo) AS memo, l.debit, l.credit
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = :c AND l.entry_date <= :at
                  AND e.source_type NOT IN ('bill','supplier_payment','debit_note','advance_applied','supplier_advance','goods_received','goods_returned','fx_revaluation')
                ORDER BY l.entry_date DESC LIMIT 100
                """, Map.of("c", a.get("code"), "at", at));
        loose.forEach(o -> {
            o.put("what", sourceLabel(str(o.get("source_type"))) + (o.get("source_no") != null ? " " + o.get("source_no") : ""));
            o.put("debit", nz(dec(o.get("debit"))));
            o.put("credit", nz(dec(o.get("credit"))));
            o.put("_open", WindowRefs.source(str(o.get("source_type")), o.get("source_id"), o.get("entry_id")));
        });
        List<Map<String, Object>> parts = switch (purpose) {
            case "payables" -> r.list("""
                    SELECT b.id, b.bill_no AS ref, s.name AS party, b.status, round((b.total - b.paid_total - b.credited_total) * b.fx_rate, 2) AS amount
                    FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                    WHERE e.entry_date <= :at AND b.status IN ('POSTED','PART_PAID') ORDER BY 5 DESC LIMIT 200
                    """, Map.of("at", at));
            case "supplier_advances" -> r.list("""
                    SELECT a.id, a.advance_no AS ref, s.name AS party, a.status,
                           round((a.amount - coalesce((SELECT sum(x.amount) FROM payables.advance_applications x WHERE x.advance_id = a.id), 0)) * a.fx_rate, 2) AS amount
                    FROM payables.advances a JOIN payables.suppliers s ON s.id = a.supplier_id WHERE a.paid_at IS NOT NULL ORDER BY 5 DESC LIMIT 200
                    """, Map.of());
            default -> r.list("""
                    SELECT g.id, g.grn_no AS ref, s.name AS party, CASE WHEN g.voided_at IS NULL THEN 'RECEIVED' ELSE 'VOID' END AS status,
                           g.base_total - coalesce((SELECT sum(l.grn_cost) FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                             WHERE l.grn_no = g.grn_no AND b.posted_entry_id IS NOT NULL), 0)
                             - coalesce((SELECT sum(r.base_amount) FROM payables.grn_returns r WHERE r.grn_id = g.id), 0) AS amount
                    FROM payables.goods_received g JOIN payables.suppliers s ON s.id = g.supplier_id WHERE g.posted_entry_id IS NOT NULL AND g.received_on <= :at
                    ORDER BY 5 DESC LIMIT 200
                    """, Map.of("at", at));
        };
        String type = switch (purpose) {
            case "payables" -> "bill:";
            case "supplier_advances" -> "advance:";
            default -> "grn:";
        };
        parts.removeIf(x -> dec(x.get("amount")).signum() == 0);
        parts.forEach(x -> x.put("_open", type + x.get("id")));
        d.tab("overview", "Overview", null, blocks(
                compare(null, "Payables records", t.subLedger(), "General ledger", t.ledger(), t.difference(), agrees ? "good" : "bad",
                        agrees ? "The records and the ledger agree." : "They differ: postings made outside the payables records are the usual cause."),
                table("Postings not made by the payables records", List.of(date("entry_date", "Date"), text("entry_no", "Entry"), text("what", "From"),
                        text("memo", "Memo"), money("debit", "Debit"), money("credit", "Credit")), loose)));
        d.tab("records", "What's open", parts.size(), blocks(table(null, List.of(text("ref", "Number"), text("party", "Supplier"),
                Detail.status("status", "Status"), money("amount", "Open (GHS)")), parts)));
        return d.build();
    }

    private static String words(String s) {
        if (s == null) {
            return null;
        }
        String t = s.toLowerCase().replace('_', ' ');
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
