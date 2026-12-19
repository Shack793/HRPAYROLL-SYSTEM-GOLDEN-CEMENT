package com.pms.finance.reporting.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The report library. Every report returns the same shape: title, columns (with a type the web app
 * formats: money, number, tonnes, date, text, percent), rows and totals, so the screen, CSV and Excel
 * export are one code path.
 */
@Service
public class ReportsService {

    public record Column(String key, String label, String type) {
    }

    public record Report(String key, String title, String subtitle, List<Column> columns, List<Map<String, Object>> rows,
                         Map<String, Object> totals) {
    }

    public record Definition(String key, String title, String group, String description, List<String> params) {
    }

    static final List<Definition> CATALOG = List.of(
            new Definition("aged-receivables", "Aged receivables", "Receivables", "What each customer owes, by how late it is.", List.of("asAt")),
            new Definition("customer-balances", "Customer balances", "Receivables", "Owed, credit held and net position per customer.", List.of("asAt")),
            new Definition("collections", "Collections", "Receivables", "Money received by day and payment method.", List.of("from", "to")),
            new Definition("credit-notes", "Credit notes and write-offs", "Receivables", "Every approved correction in the period.", List.of("from", "to")),
            new Definition("wht-certificates", "Withholding certificates", "Tax", "WHT and VAT-withholding certificates received from customers.", List.of("from", "to")),
            new Definition("vat-return", "VAT, NHIL and GETFund return", "Tax", "Output and input tax for the GRA return.", List.of("from", "to")),
            new Definition("revenue", "Revenue by product", "Sales", "Net revenue, tonnes and price per tonne by product.", List.of("from", "to")),
            new Definition("revenue-customers", "Revenue by customer", "Sales", "Net revenue and tonnes by customer.", List.of("from", "to")),
            new Definition("tonnage", "Tonnage reconciliation", "Sales", "Tonnes dispatched against tonnes invoiced, by day.", List.of("from", "to")),
            new Definition("unbilled", "Unbilled deliveries", "Sales", "Deliveries received but not invoiced.", List.of("asAt")),
            new Definition("trial-balance", "Trial balance", "Accounting", "Debit and credit balance of every account.", List.of("asAt")),
            new Definition("income-statement", "Income statement", "Accounting", "Revenue, cost of sales and expenses for the period.", List.of("from", "to")),
            new Definition("balance-sheet", "Balance sheet", "Accounting", "Assets, liabilities and equity at a date.", List.of("asAt")),
            new Definition("payables-ageing", "Aged payables", "Payables", "What finance owes each supplier, by due date.", List.of("asAt")));

    private final JdbcClient jdbc;
    private final FinanceClock clock;

    public ReportsService(JdbcClient jdbc, FinanceClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public List<Definition> catalog() {
        return CATALOG;
    }

    public Report run(String key, LocalDate from, LocalDate to, LocalDate asAt) {
        LocalDate t = to != null ? to : clock.today();
        LocalDate f = from != null ? from : t.withDayOfMonth(1);
        LocalDate at = asAt != null ? asAt : clock.today();
        String period = fmt(f) + " to " + fmt(t);
        return switch (key) {
            case "aged-receivables" -> table("Aged receivables", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Customer"), col("contact", "Contact"), col("segment", "Segment"), money("current", "Current"),
                    money("d1_30", "1–30 days"), money("d31_60", "31–60 days"), money("d61_90", "61–90 days"),
                    money("d90_plus", "Over 90 days"), money("total", "Total")), """
                    SELECT c.code, c.name,
                           nullif(concat_ws(' · ', ct.name, coalesce(nullif(ct.phone, ''), nullif(c.phone, ''), nullif(ct.email, ''), nullif(c.email, ''))), '') AS contact,
                           c.segment, a.current, a.d1_30, a.d31_60, a.d61_90, a.d90_plus, a.total
                    FROM (SELECT customer_id,
                                 sum(b) FILTER (WHERE d <= 0) AS current, sum(b) FILTER (WHERE d BETWEEN 1 AND 30) AS d1_30,
                                 sum(b) FILTER (WHERE d BETWEEN 31 AND 60) AS d31_60, sum(b) FILTER (WHERE d BETWEEN 61 AND 90) AS d61_90,
                                 sum(b) FILTER (WHERE d > 90) AS d90_plus, sum(b) AS total
                          FROM (SELECT customer_id, total - paid_total - credited_total - written_off_total AS b, CAST(:at AS date) - due_date AS d
                                FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND invoice_date <= :at) x
                          GROUP BY customer_id) a
                    JOIN customers.customers c ON c.id = a.customer_id
                    -- The person who takes statements first, else the first contact; their phone, else the account's.
                    LEFT JOIN LATERAL (SELECT k.name, k.phone, k.email FROM customers.contacts k WHERE k.customer_id = c.id
                                       ORDER BY k.receives_statements DESC, k.created_at LIMIT 1) ct ON true
                    ORDER BY a.total DESC
                    """, Map.of("at", at), List.of("current", "d1_30", "d31_60", "d61_90", "d90_plus", "total"));
            case "customer-balances" -> table("Customer balances", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Customer"), col("account_type", "Type"), money("credit_limit", "Credit limit"),
                    money("owed", "Owed"), money("credit", "Credit held"), money("net", "Net position")), """
                    WITH ar AS (SELECT customer_id, sum(debit) - sum(credit) AS owed FROM ledger.journal_lines
                                WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables') AND entry_date <= :at
                                GROUP BY customer_id),
                         dep AS (SELECT customer_id, sum(credit) - sum(debit) AS credit FROM ledger.journal_lines
                                 WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits') AND entry_date <= :at
                                 GROUP BY customer_id)
                    SELECT c.code, c.name, c.account_type, c.credit_limit, coalesce(ar.owed, 0) AS owed, coalesce(dep.credit, 0) AS credit,
                           coalesce(ar.owed, 0) - coalesce(dep.credit, 0) AS net
                    FROM customers.customers c LEFT JOIN ar ON ar.customer_id = c.id LEFT JOIN dep ON dep.customer_id = c.id
                    WHERE coalesce(ar.owed, 0) <> 0 OR coalesce(dep.credit, 0) <> 0 ORDER BY net DESC
                    """, Map.of("at", at), List.of("owed", "credit", "net"));
            case "collections" -> table("Collections", period, List.of(
                    date("day", "Date"), money("cash", "Cash"), money("bank", "Bank and cheque"), money("momo", "Mobile money"),
                    money("card", "Card"), money("wht", "WHT certificates"), money("vat_withheld", "VAT withheld"),
                    num("receipts", "Receipts"), money("total", "Received")), """
                    SELECT (received_at AT TIME ZONE 'Africa/Accra')::date AS day,
                           sum(amount) FILTER (WHERE method = 'CASH') AS cash,
                           sum(amount) FILTER (WHERE method IN ('BANK_TRANSFER','CHEQUE')) AS bank,
                           sum(amount) FILTER (WHERE method IN ('MTN_MOMO','TELECEL_CASH','AT_MONEY')) AS momo,
                           sum(amount) FILTER (WHERE method = 'CARD') AS card, sum(wht_amount) AS wht,
                           sum(vat_withheld_amount) AS vat_withheld, count(*) AS receipts, sum(amount) AS total
                    FROM receivables.receipts WHERE status = 'POSTED'
                      AND (received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    GROUP BY 1 ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("cash", "bank", "momo", "card", "wht", "vat_withheld", "receipts", "total"));
            case "credit-notes" -> table("Credit notes and write-offs", period, List.of(
                    date("day", "Date"), col("doc_no", "Number"), col("kind", "Kind"), col("invoice_no", "Invoice"),
                    col("customer", "Customer"), col("reason", "Reason"), money("amount", "Amount"), col("approved_by", "Approved by")), """
                    SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date AS day, n.cn_no AS doc_no, 'Credit note (' || lower(n.kind) || ')' AS kind,
                           i.invoice_no, c.name AS customer, n.reason, n.total AS amount, n.decided_name AS approved_by
                    FROM receivables.credit_notes n JOIN billing.invoices i ON i.id = n.invoice_id JOIN customers.customers c ON c.id = n.customer_id
                    WHERE n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    UNION ALL
                    SELECT (w.decided_at AT TIME ZONE 'Africa/Accra')::date, w.write_off_no, 'Write-off', i.invoice_no, c.name, w.reason, w.amount, w.decided_name
                    FROM receivables.write_offs w JOIN billing.invoices i ON i.id = w.invoice_id JOIN customers.customers c ON c.id = w.customer_id
                    WHERE w.status = 'APPROVED' AND (w.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("amount"));
            case "wht-certificates" -> table("Withholding certificates received", period, List.of(
                    date("day", "Date"), col("receipt_no", "Receipt"), col("customer", "Customer"), col("tin", "TIN"),
                    col("wht_certificate_no", "WHT certificate"), money("wht_amount", "WHT"),
                    col("vat_withholding_certificate_no", "VAT withholding certificate"), money("vat_withheld_amount", "VAT withheld")), """
                    SELECT (r.received_at AT TIME ZONE 'Africa/Accra')::date AS day, r.receipt_no, c.name AS customer, c.tin,
                           r.wht_certificate_no, r.wht_amount, r.vat_withholding_certificate_no, r.vat_withheld_amount
                    FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.status = 'POSTED' AND (r.wht_amount > 0 OR r.vat_withheld_amount > 0)
                      AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("wht_amount", "vat_withheld_amount"));
            case "vat-return" -> vatReturn(f, t);
            case "revenue" -> table("Revenue by product", period, List.of(
                    col("sku", "Product code"), col("name", "Product"), num("invoices", "Invoices"), tonnes("tonnes", "Tonnes"),
                    money("net", "Net revenue"), money("tax", "Tax"), money("per_tonne", "Per tonne")), """
                    SELECT l.sku, coalesce(p.name, l.description) AS name, count(DISTINCT i.id) AS invoices, sum(coalesce(l.tonnes, 0)) AS tonnes,
                           sum(l.net_amount) AS net, sum(l.tax_amount) AS tax,
                           CASE WHEN sum(l.tonnes) > 0 THEN round(sum(l.net_amount) / sum(l.tonnes), 2) END AS per_tonne
                    FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id LEFT JOIN pricing.products p ON p.sku = l.sku
                    WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                    GROUP BY l.sku, coalesce(p.name, l.description) ORDER BY net DESC
                    """, Map.of("f", f, "t", t), List.of("invoices", "tonnes", "net", "tax"));
            case "revenue-customers" -> table("Revenue by customer", period, List.of(
                    col("code", "Code"), col("name", "Customer"), col("segment", "Segment"), num("invoices", "Invoices"),
                    tonnes("tonnes", "Tonnes"), money("net", "Net revenue"), money("total", "With tax")), """
                    SELECT c.code, c.name, c.segment, count(DISTINCT i.id) AS invoices,
                           (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l JOIN billing.invoices i2 ON i2.id = l.invoice_id
                            WHERE i2.customer_id = c.id AND i2.kind = 'INVOICE' AND i2.status NOT IN ('DRAFT','DISCARDED','VOID')
                              AND i2.invoice_date BETWEEN :f AND :t) AS tonnes,
                           sum(i.subtotal) AS net, sum(i.total) AS total
                    FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                    WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                    GROUP BY c.id ORDER BY net DESC
                    """, Map.of("f", f, "t", t), List.of("invoices", "tonnes", "net", "total"));
            case "tonnage" -> table("Tonnage reconciliation", period, List.of(
                    date("day", "Date"), num("deliveries", "Deliveries"), tonnes("dispatched", "Tonnes dispatched"),
                    tonnes("invoiced", "Tonnes invoiced"), tonnes("difference", "Not yet invoiced")), """
                    SELECT b.delivery_date AS day, count(DISTINCT b.source_ref) AS deliveries, sum(b.tonnes) AS dispatched,
                           sum(b.tonnes) FILTER (WHERE b.status = 'INVOICED') AS invoiced,
                           sum(b.tonnes) FILTER (WHERE b.status <> 'INVOICED') AS difference
                    FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku
                    WHERE p.category LIKE 'CEMENT%' AND b.status <> 'CANCELLED' AND b.delivery_date BETWEEN :f AND :t
                    GROUP BY 1 ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("deliveries", "dispatched", "invoiced", "difference"));
            case "unbilled" -> table("Unbilled deliveries", "As at " + fmt(at), List.of(
                    date("delivery_date", "Delivered"), col("source_ref", "Delivery"), col("order_ref", "Order"), col("customer", "Customer"),
                    col("sku", "Product"), num("quantity", "Quantity"), col("uom", "Unit"), money("estimated_total", "Estimated value"),
                    col("price_error", "Problem")), """
                    SELECT b.delivery_date, b.source_ref, b.order_ref, c.name AS customer, b.sku, b.quantity, b.uom, b.estimated_total, b.price_error
                    FROM billing.billable_items b JOIN customers.customers c ON c.id = b.customer_id
                    WHERE b.status IN ('UNBILLED','ON_DRAFT') AND b.delivery_date <= :at ORDER BY b.received_at DESC, b.id DESC
                    """, Map.of("at", at), List.of("quantity", "estimated_total"));
            case "trial-balance" -> table("Trial balance", "As at " + fmt(at), List.of(
                    col("code", "Account"), col("name", "Name"), col("type", "Type"), money("debit", "Debit"), money("credit", "Credit")), """
                    SELECT a.code, a.name, a.type,
                           CASE WHEN sum(l.debit) - sum(l.credit) > 0 THEN sum(l.debit) - sum(l.credit) END AS debit,
                           CASE WHEN sum(l.credit) - sum(l.debit) > 0 THEN sum(l.credit) - sum(l.debit) END AS credit
                    FROM ledger.accounts a JOIN ledger.journal_lines l ON l.account_code = a.code AND l.entry_date <= :at
                    GROUP BY a.code ORDER BY a.code
                    """, Map.of("at", at), List.of("debit", "credit"));
            case "income-statement" -> incomeStatement(f, t);
            case "balance-sheet" -> balanceSheet(at);
            case "payables-ageing" -> table("Aged payables", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Supplier"), money("current", "Not yet due"), money("d1_30", "1–30 days"),
                    money("d31_60", "31–60 days"), money("d60_plus", "Over 60 days"), money("total", "Total (GHS)")), """
                    SELECT s.code, s.name, sum(b) FILTER (WHERE d <= 0) AS current, sum(b) FILTER (WHERE d BETWEEN 1 AND 30) AS d1_30,
                           sum(b) FILTER (WHERE d BETWEEN 31 AND 60) AS d31_60, sum(b) FILTER (WHERE d > 60) AS d60_plus, sum(b) AS total
                    FROM (SELECT supplier_id, round((total - paid_total) * fx_rate, 2) AS b, CAST(:at AS date) - due_date AS d
                          FROM payables.bills WHERE status IN ('POSTED','PART_PAID')) x
                    JOIN payables.suppliers s ON s.id = x.supplier_id GROUP BY s.code, s.name ORDER BY total DESC
                    """, Map.of("at", at), List.of("current", "d1_30", "d31_60", "d60_plus", "total"));
            default -> throw new BusinessRuleException("UNKNOWN_REPORT", "There is no report called " + key + ".");
        };
    }

    private Report vatReturn(LocalDate f, LocalDate t) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, BigDecimal> out = taxByComponent("""
                SELECT x.component, sum(x.amount) AS amount FROM (
                  SELECT it.component, it.amount FROM billing.invoice_taxes it JOIN billing.invoices i ON i.id = it.invoice_id
                  WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT s->>'component', -CAST(s->>'amount' AS numeric) FROM receivables.credit_notes n, jsonb_array_elements(n.tax_split) s
                  WHERE n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t) x
                GROUP BY x.component
                """, f, t);
        Map<String, BigDecimal> in = taxByComponent("""
                SELECT bt.component, sum(round(bt.amount * b.fx_rate, 2)) AS amount FROM payables.bill_taxes bt
                JOIN payables.bills b ON b.id = bt.bill_id
                WHERE b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t GROUP BY bt.component
                """, f, t);
        BigDecimal sales = jdbc.sql("""
                SELECT coalesce(sum(subtotal), 0) FROM billing.invoices WHERE kind IN ('INVOICE','DEBIT_NOTE')
                  AND status NOT IN ('DRAFT','DISCARDED') AND invoice_date BETWEEN :f AND :t
                """).param("f", f).param("t", t).query(BigDecimal.class).single();
        BigDecimal withheld = jdbc.sql("""
                SELECT coalesce(sum(vat_withheld_amount), 0) FROM receivables.receipts WHERE status = 'POSTED'
                  AND (received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                """).param("f", f).param("t", t).query(BigDecimal.class).single();
        BigDecimal netPayable = Amounts.ZERO;
        for (String component : List.of("NHIL", "GETFund", "COVID-19", "VAT")) {
            BigDecimal o = out.getOrDefault(component, Amounts.ZERO);
            BigDecimal i = in.getOrDefault(component, Amounts.ZERO);
            if (o.signum() == 0 && i.signum() == 0) {
                continue;
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("line", component);
            r.put("output", o);
            r.put("input", i);
            r.put("net", o.subtract(i));
            rows.add(r);
            netPayable = netPayable.add(o.subtract(i));
        }
        Map<String, Object> wh = new LinkedHashMap<>();
        wh.put("line", "Less VAT withheld by customers (certificates)");
        wh.put("output", null);
        wh.put("input", null);
        wh.put("net", withheld.negate());
        rows.add(wh);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("net", Amounts.money(netPayable.subtract(withheld)));
        return new Report("vat-return", "VAT, NHIL and GETFund return", fmt(f) + " to " + fmt(t) + " · taxable sales GHS "
                + Amounts.money(sales).toPlainString(),
                List.of(col("line", "Tax"), money("output", "Output (sales)"), money("input", "Input (purchases)"), money("net", "Payable")),
                rows, totals);
    }

    private Map<String, BigDecimal> taxByComponent(String sql, LocalDate f, LocalDate t) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        jdbc.sql(sql).param("f", f).param("t", t).query((rs, i) -> m.put(rs.getString(1), Amounts.money(rs.getBigDecimal(2)))).list();
        return m;
    }

    private Report incomeStatement(LocalDate f, LocalDate t) {
        List<Map<String, Object>> accounts = jdbc.sql("""
                SELECT a.code, a.name, a.type, a.normal_side,
                       CASE WHEN a.normal_side = 'CREDIT' THEN sum(l.credit) - sum(l.debit) ELSE sum(l.debit) - sum(l.credit) END AS amount
                FROM ledger.accounts a JOIN ledger.journal_lines l ON l.account_code = a.code
                WHERE a.type IN ('REVENUE','EXPENSE') AND l.entry_date BETWEEN :f AND :t
                GROUP BY a.code ORDER BY a.code
                """).param("f", f).param("t", t).query().listOfRows();
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal revenue = Amounts.ZERO;
        BigDecimal cos = Amounts.ZERO;
        BigDecimal expenses = Amounts.ZERO;
        rows.add(heading("Revenue"));
        for (Map<String, Object> a : accounts) {
            if ("REVENUE".equals(a.get("type"))) {
                BigDecimal amt = "DEBIT".equals(a.get("normal_side")) ? ((BigDecimal) a.get("amount")).negate() : (BigDecimal) a.get("amount");
                rows.add(line(a.get("code") + " " + a.get("name"), amt));
                revenue = revenue.add(amt);
            }
        }
        rows.add(subtotal("Net revenue", revenue));
        rows.add(heading("Cost of sales"));
        for (Map<String, Object> a : accounts) {
            if ("EXPENSE".equals(a.get("type")) && String.valueOf(a.get("code")).startsWith("5")) {
                rows.add(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")));
                cos = cos.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Gross profit", revenue.subtract(cos)));
        rows.add(heading("Operating expenses"));
        for (Map<String, Object> a : accounts) {
            if ("EXPENSE".equals(a.get("type")) && !String.valueOf(a.get("code")).startsWith("5")) {
                rows.add(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")));
                expenses = expenses.add((BigDecimal) a.get("amount"));
            }
        }
        BigDecimal profit = revenue.subtract(cos).subtract(expenses);
        rows.add(subtotal("Profit for the period", profit));
        return new Report("income-statement", "Income statement", fmt(f) + " to " + fmt(t),
                List.of(col("line", ""), money("amount", "GHS")), rows, Map.of("amount", Amounts.money(profit)));
    }

    private Report balanceSheet(LocalDate at) {
        List<Map<String, Object>> accounts = jdbc.sql("""
                SELECT a.code, a.name, a.type, a.normal_side,
                       CASE WHEN a.normal_side = 'DEBIT' THEN sum(l.debit) - sum(l.credit) ELSE sum(l.credit) - sum(l.debit) END AS amount
                FROM ledger.accounts a JOIN ledger.journal_lines l ON l.account_code = a.code AND l.entry_date <= :at
                GROUP BY a.code ORDER BY a.code
                """).param("at", at).query().listOfRows();
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal assets = Amounts.ZERO;
        BigDecimal liabilities = Amounts.ZERO;
        BigDecimal equity = Amounts.ZERO;
        BigDecimal earnings = Amounts.ZERO;
        for (Map<String, Object> a : accounts) {
            BigDecimal amt = (BigDecimal) a.get("amount");
            switch ((String) a.get("type")) {
                case "REVENUE" -> earnings = earnings.add("CREDIT".equals(a.get("normal_side")) ? amt : amt.negate());
                case "EXPENSE" -> earnings = earnings.subtract(amt);
                default -> {
                }
            }
        }
        rows.add(heading("Assets"));
        for (Map<String, Object> a : accounts) {
            if ("ASSET".equals(a.get("type")) && ((BigDecimal) a.get("amount")).signum() != 0) {
                rows.add(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")));
                assets = assets.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Total assets", assets));
        rows.add(heading("Liabilities"));
        for (Map<String, Object> a : accounts) {
            if ("LIABILITY".equals(a.get("type")) && ((BigDecimal) a.get("amount")).signum() != 0) {
                rows.add(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")));
                liabilities = liabilities.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Total liabilities", liabilities));
        rows.add(heading("Equity"));
        for (Map<String, Object> a : accounts) {
            if ("EQUITY".equals(a.get("type")) && ((BigDecimal) a.get("amount")).signum() != 0) {
                rows.add(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")));
                equity = equity.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(line("Earnings to date", earnings));
        rows.add(subtotal("Total equity", equity.add(earnings)));
        rows.add(subtotal("Liabilities and equity", liabilities.add(equity).add(earnings)));
        return new Report("balance-sheet", "Balance sheet", "As at " + fmt(at), List.of(col("line", ""), money("amount", "GHS")), rows,
                Map.of("balanced", assets.compareTo(liabilities.add(equity).add(earnings)) == 0));
    }

    private static Map<String, Object> heading(String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("line", text);
        m.put("amount", null);
        m.put("_style", "heading");
        return m;
    }

    private static Map<String, Object> line(String text, BigDecimal amount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("line", text);
        m.put("amount", Amounts.money(amount));
        return m;
    }

    private static Map<String, Object> subtotal(String text, BigDecimal amount) {
        Map<String, Object> m = line(text, amount);
        m.put("_style", "total");
        return m;
    }

    private Report table(String title, String subtitle, List<Column> cols, String sql, Map<String, Object> params, List<String> sumKeys) {
        List<Map<String, Object>> rows = jdbc.sql(sql).params(params).query().listOfRows();
        Map<String, Object> totals = new LinkedHashMap<>();
        for (String k : sumKeys) {
            BigDecimal s = BigDecimal.ZERO;
            for (Map<String, Object> r : rows) {
                Object v = r.get(k);
                if (v instanceof BigDecimal b) {
                    s = s.add(b);
                } else if (v instanceof Number n) {
                    s = s.add(BigDecimal.valueOf(n.longValue()));
                }
            }
            totals.put(k, s);
        }
        String key = CATALOG.stream().filter(d -> d.title().equals(title)).map(Definition::key).findFirst().orElse(title);
        return new Report(key, title, subtitle, cols, rows, totals);
    }

    private static Column col(String k, String l) {
        return new Column(k, l, "text");
    }

    private static Column money(String k, String l) {
        return new Column(k, l, "money");
    }

    private static Column num(String k, String l) {
        return new Column(k, l, "number");
    }

    private static Column tonnes(String k, String l) {
        return new Column(k, l, "tonnes");
    }

    private static Column date(String k, String l) {
        return new Column(k, l, "date");
    }

    private static String fmt(LocalDate d) {
        return d.format(DateTimeFormatter.ofPattern("d MMM yyyy"));
    }

    /* ---------------------------------------------------------------- exports */

    public byte[] csv(Report r) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.join(",", r.columns().stream().map(c -> quote(c.label())).toList())).append("\r\n");
        for (Map<String, Object> row : r.rows()) {
            List<String> cells = new ArrayList<>();
            for (Column c : r.columns()) {
                Object v = row.get(c.key());
                cells.add(v == null ? "" : v instanceof BigDecimal b ? b.toPlainString() : v instanceof Number n ? String.valueOf(n) : quote(String.valueOf(v)));
            }
            sb.append(String.join(",", cells)).append("\r\n");
        }
        if (!r.totals().isEmpty()) {
            List<String> cells = new ArrayList<>();
            boolean first = true;
            for (Column c : r.columns()) {
                Object v = r.totals().get(c.key());
                cells.add(v instanceof BigDecimal b ? b.toPlainString() : v != null ? quote(String.valueOf(v)) : first ? "Total" : "");
                first = false;
            }
            sb.append(String.join(",", cells)).append("\r\n");
        }
        return ("﻿" + sb).getBytes(StandardCharsets.UTF_8);
    }

    public byte[] xlsx(Report r) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(r.title().length() > 31 ? r.title().substring(0, 31) : r.title());
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle totalMoney = wb.createCellStyle();
            totalMoney.cloneStyleFrom(money);
            totalMoney.setFont(bold);
            Row title = sheet.createRow(0);
            title.createCell(0).setCellValue(r.title() + (r.subtitle() != null ? " · " + r.subtitle() : ""));
            title.getCell(0).setCellStyle(head);
            Row h = sheet.createRow(2);
            for (int i = 0; i < r.columns().size(); i++) {
                Cell cell = h.createCell(i);
                cell.setCellValue(r.columns().get(i).label());
                cell.setCellStyle(head);
            }
            int rowNo = 3;
            for (Map<String, Object> row : r.rows()) {
                Row x = sheet.createRow(rowNo++);
                for (int i = 0; i < r.columns().size(); i++) {
                    Column c = r.columns().get(i);
                    Object v = row.get(c.key());
                    Cell cell = x.createCell(i);
                    if (v instanceof BigDecimal b) {
                        cell.setCellValue(b.doubleValue());
                        if ("money".equals(c.type())) {
                            cell.setCellStyle(money);
                        }
                    } else if (v instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else if (v != null) {
                        cell.setCellValue(String.valueOf(v));
                    }
                }
            }
            if (!r.totals().isEmpty()) {
                Row x = sheet.createRow(rowNo);
                for (int i = 0; i < r.columns().size(); i++) {
                    Object v = r.totals().get(r.columns().get(i).key());
                    Cell cell = x.createCell(i);
                    if (v instanceof BigDecimal b) {
                        cell.setCellValue(b.doubleValue());
                        cell.setCellStyle(totalMoney);
                    } else if (i == 0) {
                        cell.setCellValue("Total");
                        cell.setCellStyle(head);
                    }
                }
            }
            for (int i = 0; i < r.columns().size(); i++) {
                sheet.setColumnWidth(i, 18 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * PMS ledger exports. {@code transactions}: one row per document (Type, Account Reference,
     * Nominal A/C Ref, Department, Date, Reference, Details, Net Amount, Tax Code, Tax Amount): SI/SC/SA
     * for customers, PI/PP for suppliers. {@code journal}: a balanced nominal journal (JD/JC).
     */
    public byte[] pmsExport(String layout, LocalDate from, LocalDate to) {
        DateTimeFormatter d = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        StringBuilder sb = new StringBuilder();
        if ("journal".equals(layout)) {
            sb.append("Type,Nominal A/C Ref,Date,Reference,Details,Debit,Credit,Account Reference\r\n");
            jdbc.sql("""
                    SELECT e.entry_no, e.source_no, l.entry_date, coalesce(a.pms_code, a.code) AS nominal, coalesce(l.memo, e.memo) AS memo,
                           l.debit, l.credit, coalesce(c.code, s.code, '') AS party
                    FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id JOIN ledger.accounts a ON a.code = l.account_code
                    LEFT JOIN customers.customers c ON c.id = l.customer_id LEFT JOIN payables.suppliers s ON s.id = l.supplier_id
                    WHERE l.entry_date BETWEEN :f AND :t ORDER BY l.entry_date, e.entry_no, l.line_no
                    """).param("f", from).param("t", to).query((rs, i) -> {
                boolean dr = rs.getBigDecimal("debit").signum() > 0;
                sb.append(String.join(",", dr ? "JD" : "JC", quote(rs.getString("nominal")),
                        rs.getObject("entry_date", LocalDate.class).format(d),
                        quote(rs.getString("entry_no") + (rs.getString("source_no") != null ? " " + rs.getString("source_no") : "")),
                        quote(rs.getString("memo")), rs.getBigDecimal("debit").toPlainString(), rs.getBigDecimal("credit").toPlainString(),
                        quote(rs.getString("party")))).append("\r\n");
                return null;
            }).list();
        } else {
            sb.append("Type,Account Reference,Nominal A/C Ref,Department,Date,Reference,Details,Net Amount,Tax Code,Tax Amount\r\n");
            jdbc.sql("""
                    SELECT CASE i.kind WHEN 'DEBIT_NOTE' THEN 'SI' ELSE 'SI' END AS type, c.code AS party,
                           coalesce((SELECT a.pms_code FROM ledger.accounts a WHERE a.purpose = (SELECT revenue_account FROM billing.invoice_lines
                              WHERE invoice_id = i.id ORDER BY line_no LIMIT 1)), '4000') AS nominal,
                           i.invoice_date AS day, i.invoice_no AS ref, 'Cement sales' AS details, i.subtotal AS net,
                           CASE WHEN i.tax_total > 0 THEN 'T1' ELSE 'T0' END AS tax_code, i.tax_total AS tax
                    FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                    WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                    UNION ALL
                    SELECT 'SC', c.code, coalesce((SELECT pms_code FROM ledger.accounts WHERE purpose = 'sales_returns'), '4900'),
                           (n.decided_at AT TIME ZONE 'Africa/Accra')::date, n.cn_no, 'Credit note', n.net_amount,
                           CASE WHEN n.tax_amount > 0 THEN 'T1' ELSE 'T0' END, n.tax_amount
                    FROM receivables.credit_notes n JOIN customers.customers c ON c.id = n.customer_id
                    WHERE n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    UNION ALL
                    SELECT 'SA', c.code, coalesce((SELECT pms_code FROM ledger.accounts WHERE code = coalesce(r.ledger_account,
                              (SELECT code FROM ledger.accounts WHERE purpose = CASE r.method WHEN 'CASH' THEN 'cash' WHEN 'MTN_MOMO' THEN 'momo_mtn'
                               WHEN 'TELECEL_CASH' THEN 'momo_telecel' WHEN 'AT_MONEY' THEN 'momo_at' WHEN 'CARD' THEN 'card_clearing' ELSE 'bank' END))), '1200'),
                           (r.received_at AT TIME ZONE 'Africa/Accra')::date, r.receipt_no, 'Receipt ' || replace(lower(r.method), '_', ' '),
                           r.settled_amount, 'T9', 0
                    FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.status = 'POSTED' AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    UNION ALL
                    SELECT 'PI', s.code, coalesce((SELECT a.pms_code FROM ledger.accounts a WHERE a.code = (SELECT account_code FROM payables.bill_lines
                              WHERE bill_id = b.id ORDER BY line_no LIMIT 1)), '5000'),
                           b.bill_date, b.supplier_invoice_no, 'Supplier bill ' || b.bill_no, round(b.subtotal * b.fx_rate, 2),
                           CASE WHEN b.tax_total > 0 THEN 'T1' ELSE 'T0' END, round(b.tax_total * b.fx_rate, 2)
                    FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id
                    WHERE b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                    UNION ALL
                    SELECT 'PP', s.code, '1200', (i.paid_at AT TIME ZONE 'Africa/Accra')::date, coalesce(i.payout_ref, b.bill_no),
                           'Payment ' || b.bill_no, i.amount, 'T9', 0
                    FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id JOIN payables.suppliers s ON s.id = i.supplier_id
                    WHERE i.status = 'PAID' AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY 4, 5
                    """).param("f", from).param("t", to).query((rs, i) -> {
                sb.append(String.join(",", rs.getString("type"), quote(rs.getString("party")), quote(rs.getString("nominal")), "0",
                        rs.getObject("day", LocalDate.class).format(d), quote(rs.getString("ref")), quote(rs.getString("details")),
                        rs.getBigDecimal("net").toPlainString(), rs.getString("tax_code"), rs.getBigDecimal("tax").toPlainString())).append("\r\n");
                return null;
            }).list();
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String quote(String s) {
        if (s == null) {
            return "";
        }
        String clean = s.replace("\"", "\"\"");
        if (!clean.isEmpty() && "=+-@".indexOf(clean.charAt(0)) >= 0) {
            clean = "'" + clean;
        }
        return "\"" + clean + "\"";
    }

    @SuppressWarnings("unused")
    private static UUID none() {
        return null;
    }
}
