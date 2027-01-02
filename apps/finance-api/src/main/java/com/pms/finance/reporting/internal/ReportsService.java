package com.pms.finance.reporting.internal;

import com.pms.finance.costing.CostingApi;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.platform.settings.SettingKey;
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
            new Definition("tax-reconciliation", "Tax reconciliation", "Tax", "Input/output tax and withholding schedules against the ledger.", List.of("from","to")),
            new Definition("outstanding-supplier-payments", "Outstanding supplier payments", "Payables", "Paid supplier bills and advances not yet matched to a bank statement.", List.of("asAt")),
            new Definition("aged-receivables", "Aged receivables", "Receivables", "What each customer owes, by how late it is.", List.of("asAt")),
            new Definition("aged-receivables-detail", "Aged receivables, detailed", "Receivables",
                    "Every open invoice by customer, with its due date, days overdue and age band.", List.of("asAt")),
            new Definition("receivables-tie-out", "Receivables tie-out", "Accounting",
                    "Open customer balances in the receivables records against Trade receivables in the general ledger, as they stand now.", List.of()),
            new Definition("customer-balances", "Customer balances", "Receivables", "Owed, credit held and net position per customer.", List.of("asAt")),
            new Definition("collections", "Collections", "Receivables", "Money received by day and payment method.", List.of("from", "to")),
            new Definition("credit-notes", "Credit notes and write-offs", "Receivables", "Every approved correction in the period.", List.of("from", "to")),
            new Definition("wht-certificates", "Withholding certificates", "Tax", "WHT and VAT-withholding certificates received from customers.", List.of("from", "to")),
            new Definition("vat-return", "VAT, NHIL and GETFund return", "Tax", "Output and input tax for the GRA return.", List.of("from", "to")),
            new Definition("output-tax-register", "Output VAT and levies register", "Tax",
                    "Every invoice, debit note and credit note with the customer's TIN, its VAT, NHIL and GETFund and its E-VAT status.", List.of("from", "to")),
            new Definition("wht-receivable", "Withholding tax deducted by customers", "Tax",
                    "Tax customers withheld from Golden Cement, by customer category: the credit claimed from GRA.", List.of("from", "to")),
            new Definition("wht-exempt-invoices", "Invoices under the withholding exemption", "Tax",
                    "Invoices to withholding agents while Golden Cement's exemption was valid, and the tax not withheld.", List.of("from", "to")),
            new Definition("revenue", "Revenue by product", "Sales", "Net revenue, tonnes and price per tonne by product.", List.of("from", "to")),
            new Definition("revenue-customers", "Revenue by customer", "Sales", "Net revenue and tonnes by customer.", List.of("from", "to")),
            new Definition("sales-register", "Sales register", "Sales", "Each customer's opening balance, sales, credits, payments and closing balance.",
                    List.of("from", "to")),
            new Definition("profit-products", "Profit by product", "Sales", "Gross profit per bag and per tonne for each cement product.", List.of("from", "to")),
            new Definition("profit-customers", "Gross margin by customer", "Sales", "Gross profit and margin per bag and per tonne for each customer.",
                    List.of("from", "to")),
            new Definition("tonnage", "Tonnage reconciliation", "Sales", "Tonnes dispatched against tonnes invoiced, by day.", List.of("from", "to")),
            new Definition("unbilled", "Unbilled deliveries", "Sales", "Deliveries received but not invoiced.", List.of("asAt")),
            new Definition("dispatch-invoicing", "Dispatch and invoicing reconciliation", "Sales",
                    "Every truck dispatched, with its gate pass, weighing and tax invoice; any truck without an invoice is flagged.", List.of("from", "to")),
            new Definition("trial-balance", "Trial balance", "Accounting", "Debit and credit balance of every account.", List.of("asAt")),
            new Definition("cost-variance", "Cost of sales against standard cost", "Accounting",
                    "Cost of sales at the weighted average against the standard cost, per tonne and per bag.", List.of("from", "to")),
            new Definition("income-statement", "Income statement", "Accounting", "Revenue, cost of sales and expenses for the period.", List.of("from", "to")),
            new Definition("balance-sheet", "Balance sheet", "Accounting", "Assets, liabilities and equity at a date.", List.of("asAt")),
            new Definition("payables-ageing", "Aged payables", "Payables", "What finance owes each supplier, by due date.", List.of("asAt")),
            new Definition("supplier-statement", "Supplier statement", "Payables", "Bills, payments, credit notes and advances with one supplier.",
                    List.of("from", "to", "supplier")),
            new Definition("grni-ageing", "Goods received not invoiced", "Payables", "Valued receipts still waiting for the supplier's bill, by age.",
                    List.of("asAt")),
            new Definition("bills-on-hold", "Bills on hold", "Payables", "Bills held for a match difference and how each was resolved.",
                    List.of("from", "to")),
            new Definition("ppv", "Purchase price variance", "Payables", "Bill price against the received cost, and exchange differences.",
                    List.of("from", "to")),
            new Definition("landed-cost", "Landed cost", "Payables", "Freight, clearing and haulage spread over the goods they brought in.",
                    List.of("from", "to")),
            new Definition("supplier-advances", "Supplier advances", "Payables", "Advances paid to suppliers, applied and still open.",
                    List.of("asAt")),
            new Definition("wht-withheld", "Withholding tax withheld", "Tax", "Withheld from supplier payments, for the GRA return.",
                    List.of("from", "to")),
            new Definition("wht-exemptions", "Withholding exemptions", "Tax", "Suppliers exempt from withholding tax, with expired certificates first.",
                    List.of("asAt")),
            new Definition("payables-tie-out", "Payables tie-out", "Accounting", "Payables records against the general ledger.", List.of("asAt")));

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final PayablesApi payables;
    private final TaxReconciliation taxReconciliation;
    private final SettingsService settings;
    private final CostingApi costing;

    public ReportsService(JdbcClient jdbc, FinanceClock clock, PayablesApi payables, TaxReconciliation taxReconciliation,
                          SettingsService settings, CostingApi costing) {
        this.jdbc = jdbc;
        this.costing = costing;
        this.settings = settings;
        this.clock = clock;
        this.payables = payables;
        this.taxReconciliation = taxReconciliation;
    }

    /** Profit reports are left out for anyone who may not see profit. */
    static final java.util.Set<String> MARGIN_REPORTS = java.util.Set.of("profit-products", "profit-customers");

    public List<Definition> catalog() {
        boolean margins = CurrentUserProvider.current().has(Permission.MARGINS_VIEW);
        return margins ? CATALOG : CATALOG.stream().filter(d -> !MARGIN_REPORTS.contains(d.key())).toList();
    }

    public Report run(String key, LocalDate from, LocalDate to, LocalDate asAt) {
        return run(key, from, to, asAt, null);
    }

    public Report run(String key, LocalDate from, LocalDate to, LocalDate asAt, UUID supplierId) {
        LocalDate t = to != null ? to : clock.today();
        LocalDate f = from != null ? from : t.withDayOfMonth(1);
        LocalDate at = asAt != null ? asAt : clock.today();
        String period = fmt(f) + " to " + fmt(t);
        return switch (key) {
            case "tax-reconciliation" -> new Report("tax-reconciliation", "Tax reconciliation", period + " · GHS · review differences over 1.00",
                    List.of(col("tax","Tax account"),col("account","Code"),col("basis","Compared"),money("schedule","Schedule"),money("ledger","Ledger"),money("difference","Difference"),col("status","Status")), opens(taxReconciliation.rows(f,t), x -> "check:tax:" + x.get("account")),Map.of());
            case "outstanding-supplier-payments" -> table("Outstanding supplier payments", "As at " + fmt(at),
                    List.of(date("paid_on","Paid"),col("supplier","Supplier"),col("kind","Kind"),col("reference","Run / advance"),col("payout_ref","Bank reference"),col("currency","Currency"),money("amount","Money out")), """
                    SELECT * FROM (
                      SELECT (i.paid_at AT TIME ZONE 'Africa/Accra')::date AS paid_on, s.name AS supplier, 'Payment' AS kind,
                        r.run_no AS reference,i.payout_ref,i.currency,i.net_amount AS amount,'payment:'||i.id AS _open
                      FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id=i.run_id JOIN payables.suppliers s ON s.id=i.supplier_id
                      WHERE i.status='PAID' AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date<=:at AND NOT EXISTS (
                        SELECT 1 FROM banking.payment_matches m JOIN banking.statement_lines l ON l.id=m.line_id
                        WHERE m.kind='PAYMENT' AND m.payment_id=i.id AND m.matched AND l.line_date<=:at)
                      UNION ALL
                      SELECT (a.paid_at AT TIME ZONE 'Africa/Accra')::date,s.name,'Advance',a.advance_no,a.paid_ref,a.currency,a.amount,'advance:'||a.id
                      FROM payables.advances a JOIN payables.suppliers s ON s.id=a.supplier_id
                      WHERE a.paid_at IS NOT NULL AND (a.paid_at AT TIME ZONE 'Africa/Accra')::date<=:at AND NOT EXISTS (
                        SELECT 1 FROM banking.payment_matches m JOIN banking.statement_lines l ON l.id=m.line_id
                        WHERE m.kind='ADVANCE' AND m.payment_id=a.id AND m.matched AND l.line_date<=:at)
                    ) x ORDER BY paid_on,supplier,reference
                    """, Map.of("at",at),List.of());
            case "aged-receivables" -> table("Aged receivables", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Customer"), col("contact", "Contact"), col("segment", "Segment"), money("current", "Current"),
                    money("d1_30", "1–30 days"), money("d31_60", "31–60 days"), money("d61_90", "61–90 days"),
                    money("d90_plus", "Over 90 days"), money("total", "Total"), money("credit_limit", "Credit limit"), percent("limit_used", "Limit used")), """
                    SELECT c.code, c.name, c.credit_limit, 'customer:' || c.id AS _open,
                           CASE WHEN c.credit_limit > 0 THEN round(a.total * 100 / c.credit_limit, 1) END AS limit_used,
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
            case "aged-receivables-detail" -> table("Aged receivables, detailed", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Customer"), col("invoice_no", "Invoice"), date("invoice_date", "Dated"), date("due_date", "Due"),
                    num("days_overdue", "Days overdue"), money("current", "Current"), money("d1_30", "1–30 days"), money("d31_60", "31–60 days"),
                    money("d61_90", "61–90 days"), money("d90_plus", "Over 90 days"), money("balance", "Balance"), money("credit_limit", "Credit limit"),
                    percent("limit_used", "Limit used")), """
                    SELECT c.code, c.name, x.invoice_no, x.invoice_date, x.due_date, greatest(x.d, 0) AS days_overdue, 'invoice:' || x.id AS _open,
                           CASE WHEN x.d <= 0 THEN x.b END AS current, CASE WHEN x.d BETWEEN 1 AND 30 THEN x.b END AS d1_30,
                           CASE WHEN x.d BETWEEN 31 AND 60 THEN x.b END AS d31_60, CASE WHEN x.d BETWEEN 61 AND 90 THEN x.b END AS d61_90,
                           CASE WHEN x.d > 90 THEN x.b END AS d90_plus, x.b AS balance, c.credit_limit,
                           CASE WHEN c.credit_limit > 0 THEN round(sum(x.b) OVER (PARTITION BY c.id) * 100 / c.credit_limit, 1) END AS limit_used
                    FROM (SELECT id, customer_id, invoice_no, invoice_date, due_date, total - paid_total - credited_total - written_off_total AS b,
                                 CAST(:at AS date) - due_date AS d
                          FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND invoice_date <= :at) x
                    JOIN customers.customers c ON c.id = x.customer_id
                    WHERE x.b <> 0
                    ORDER BY c.name, x.due_date, x.invoice_no
                    """, Map.of("at", at), List.of("current", "d1_30", "d31_60", "d61_90", "d90_plus", "balance"));
            case "receivables-tie-out" -> receivablesTieOut();
            case "customer-balances" -> table("Customer balances", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Customer"), col("account_type", "Type"), money("credit_limit", "Credit limit"),
                    money("owed", "Owed"), money("credit", "Credit held"), money("net", "Net position")), """
                    WITH ar AS (SELECT customer_id, sum(debit) - sum(credit) AS owed FROM ledger.journal_lines
                                WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables') AND entry_date <= :at
                                GROUP BY customer_id),
                         dep AS (SELECT customer_id, sum(credit) - sum(debit) AS credit FROM ledger.journal_lines
                                 WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits') AND entry_date <= :at
                                 GROUP BY customer_id)
                    SELECT c.code, c.name, c.account_type, c.credit_limit, coalesce(ar.owed, 0) AS owed, coalesce(dep.credit, 0) AS credit, 'customer:' || c.id AS _open,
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
                           sum(vat_withheld_amount) AS vat_withheld, count(*) AS receipts, sum(amount) AS total,
                           'collections-day:' || (received_at AT TIME ZONE 'Africa/Accra')::date AS _open
                    FROM receivables.receipts WHERE status = 'POSTED'
                      AND (received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    GROUP BY 1, 10 ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("cash", "bank", "momo", "card", "wht", "vat_withheld", "receipts", "total"));
            case "credit-notes" -> table("Credit notes and write-offs", period, List.of(
                    date("day", "Date"), col("doc_no", "Number"), col("kind", "Kind"), col("invoice_no", "Invoice"),
                    col("customer", "Customer"), col("reason", "Reason"), money("amount", "Amount"), col("approved_by", "Approved by")), """
                    SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date AS day, n.cn_no AS doc_no,
                           CASE n.kind WHEN 'REBATE' THEN 'Volume rebate' WHEN 'RETURN' THEN 'Credit note (goods returned)'
                                ELSE 'Credit note (' || lower(n.kind) || ')' END AS kind,
                           i.invoice_no, c.name AS customer, n.reason, n.total AS amount, n.decided_name AS approved_by, 'credit-note:' || n.id AS _open
                    FROM receivables.credit_notes n LEFT JOIN billing.invoices i ON i.id = n.invoice_id JOIN customers.customers c ON c.id = n.customer_id
                    WHERE n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    UNION ALL
                    SELECT (w.decided_at AT TIME ZONE 'Africa/Accra')::date, w.write_off_no, 'Write-off', i.invoice_no, c.name, w.reason, w.amount, w.decided_name, 'write-off:' || w.id
                    FROM receivables.write_offs w JOIN billing.invoices i ON i.id = w.invoice_id JOIN customers.customers c ON c.id = w.customer_id
                    WHERE w.status = 'APPROVED' AND (w.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("amount"));
            case "wht-certificates" -> table("Withholding certificates received", period, List.of(
                    date("day", "Date"), col("receipt_no", "Receipt"), col("customer", "Customer"), col("tin", "TIN"),
                    col("wht_certificate_no", "WHT certificate"), money("wht_amount", "WHT"),
                    col("vat_withholding_certificate_no", "VAT withholding certificate"), money("vat_withheld_amount", "VAT withheld")), """
                    SELECT (r.received_at AT TIME ZONE 'Africa/Accra')::date AS day, r.receipt_no, c.name AS customer, c.tin,
                           r.wht_certificate_no, r.wht_amount, r.vat_withholding_certificate_no, r.vat_withheld_amount, 'receipt:' || r.id AS _open
                    FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.status = 'POSTED' AND (r.wht_amount > 0 OR r.vat_withheld_amount > 0)
                      AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("wht_amount", "vat_withheld_amount"));
            case "vat-return" -> vatReturn(f, t);
            case "output-tax-register" -> table("Output VAT and levies register", period, List.of(
                    date("day", "Date"), col("document", "Document"), col("kind", "Kind"), col("customer", "Customer"), col("tin", "TIN"),
                    money("net", "Net"), money("vat", "VAT"), money("nhil", "NHIL"), money("getfund", "GETFund"), money("other", "Other levies"),
                    money("total", "Total"), col("evat", "E-VAT")), """
                    SELECT * FROM (
                      SELECT i.invoice_date AS day, i.invoice_no AS document,
                             CASE i.kind WHEN 'DEBIT_NOTE' THEN 'Debit note' ELSE 'Invoice' END || CASE WHEN i.status = 'VOID' THEN ' (void)' ELSE '' END AS kind,
                             c.name AS customer, c.tin, i.subtotal AS net,
                             coalesce(sum(t.amount) FILTER (WHERE t.component = 'VAT'), 0) AS vat,
                             coalesce(sum(t.amount) FILTER (WHERE t.component = 'NHIL'), 0) AS nhil,
                             coalesce(sum(t.amount) FILTER (WHERE t.component = 'GETFund'), 0) AS getfund,
                             coalesce(sum(t.amount) FILTER (WHERE t.component NOT IN ('VAT','NHIL','GETFund')), 0) AS other,
                             i.total, initcap(replace(i.evat_status, '_', ' ')) AS evat, 'invoice:' || i.id AS _open
                      FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                      LEFT JOIN billing.invoice_taxes t ON t.invoice_id = i.id
                      WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                      GROUP BY i.id, c.name, c.tin
                      UNION ALL
                      SELECT (n.decided_at AT TIME ZONE 'Africa/Accra')::date, n.cn_no,
                             CASE n.kind WHEN 'RETURN' THEN 'Credit note (return)' WHEN 'REBATE' THEN 'Credit note (rebate)' ELSE 'Credit note' END,
                             c.name, c.tin, -n.net_amount,
                             -coalesce(sum(CAST(s->>'amount' AS numeric)) FILTER (WHERE s->>'component' = 'VAT'), 0),
                             -coalesce(sum(CAST(s->>'amount' AS numeric)) FILTER (WHERE s->>'component' = 'NHIL'), 0),
                             -coalesce(sum(CAST(s->>'amount' AS numeric)) FILTER (WHERE s->>'component' = 'GETFund'), 0),
                             -coalesce(sum(CAST(s->>'amount' AS numeric)) FILTER (WHERE s->>'component' NOT IN ('VAT','NHIL','GETFund')), 0),
                             -n.total, NULL, 'credit-note:' || n.id
                      FROM receivables.credit_notes n JOIN customers.customers c ON c.id = n.customer_id
                      LEFT JOIN LATERAL jsonb_array_elements(n.tax_split) s ON true
                      WHERE n.status = 'APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                      GROUP BY n.id, c.name, c.tin
                    ) x ORDER BY day, document
                    """, Map.of("f", f, "t", t), List.of("net", "vat", "nhil", "getfund", "other", "total"));
            case "sales-register" -> table("Sales register", period, List.of(
                    col("code", "Code"), col("name", "Customer"), money("opening", "Opening balance"), money("sales", "Sales"),
                    money("credit_notes", "Credit notes"), money("payments", "Payments"), money("write_offs", "Write-offs"),
                    money("adjustments", "Other"), money("closing", "Closing balance")), """
                    WITH ar AS (
                      SELECT l.customer_id, e.source_type, l.entry_date, l.debit, l.credit FROM ledger.journal_lines l
                      JOIN ledger.journal_entries e ON e.id = l.entry_id
                      WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables') AND l.customer_id IS NOT NULL
                        AND l.entry_date <= :t),
                    r AS (
                      SELECT customer_id,
                             coalesce(sum(debit - credit) FILTER (WHERE entry_date < :f), 0) AS opening,
                             coalesce(sum(debit - credit) FILTER (WHERE entry_date >= :f AND source_type IN ('invoice','debit_note')), 0) AS sales,
                             coalesce(sum(credit - debit) FILTER (WHERE entry_date >= :f AND source_type = 'credit_note'), 0) AS credit_notes,
                             coalesce(sum(credit - debit) FILTER (WHERE entry_date >= :f AND source_type IN ('receipt','credit_application')), 0) AS payments,
                             coalesce(sum(credit - debit) FILTER (WHERE entry_date >= :f AND source_type = 'write_off'), 0) AS write_offs,
                             coalesce(sum(debit - credit) FILTER (WHERE entry_date >= :f AND source_type NOT IN
                                      ('invoice','debit_note','credit_note','receipt','credit_application','write_off')), 0) AS adjustments,
                             coalesce(sum(debit - credit), 0) AS closing
                      FROM ar GROUP BY customer_id)
                    SELECT c.code, c.name, r.opening, r.sales, r.credit_notes, r.payments, r.write_offs, r.adjustments, r.closing, 'customer:' || c.id AS _open
                    FROM r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.opening <> 0 OR r.closing <> 0 OR r.sales <> 0 OR r.credit_notes <> 0 OR r.payments <> 0
                    ORDER BY c.name
                    """, Map.of("f", f, "t", t), List.of("opening", "sales", "credit_notes", "payments", "write_offs", "adjustments", "closing"));
            case "cost-variance" -> table("Cost of sales against standard cost", period, List.of(
                    col("month", "Month"), col("product", "Product"), tonnes("tonnes", "Tonnes"), money("actual", "Cost of sales"),
                    money("standard", "At standard cost"), money("variance", "Variance"), money("actual_per_tonne", "Cost a tonne"),
                    money("standard_per_tonne", "Standard a tonne"), money("actual_per_bag", "Cost a bag"), money("standard_per_bag", "Standard a bag")), """
                    SELECT x.*, 'product:' || x.sku AS _open, x.actual - x.standard AS variance,
                           CASE WHEN x.tonnes > 0 THEN round(x.actual / x.tonnes, 2) END AS actual_per_tonne,
                           CASE WHEN x.tonnes > 0 THEN round(x.standard / x.tonnes, 2) END AS standard_per_tonne,
                           CASE WHEN x.tonnes > 0 AND x.bag_kg > 0 THEN round(x.actual / x.tonnes * x.bag_kg / 1000, 2) END AS actual_per_bag,
                           CASE WHEN x.tonnes > 0 AND x.bag_kg > 0 THEN round(x.standard / x.tonnes * x.bag_kg / 1000, 2) END AS standard_per_bag
                    FROM (
                      SELECT to_char(l.on_date, 'YYYY-MM') AS month, coalesce(p.name, l.sku) AS product, l.sku,
                             CASE WHEN p.base_uom = 'BAG' THEN p.kg_per_unit END AS bag_kg,
                             sum(CASE l.kind WHEN 'SALE' THEN l.tonnes ELSE -l.tonnes END) AS tonnes,
                             sum(CASE l.kind WHEN 'SALE' THEN l.amount ELSE -l.amount END) AS actual,
                             round(sum(CASE l.kind WHEN 'SALE' THEN 1 ELSE -1 END * l.tonnes * coalesce(l.standard_cost_per_tonne, l.cost_per_tonne)), 2) AS standard
                      FROM costing.cogs_lines l LEFT JOIN pricing.products p ON p.sku = l.sku
                      WHERE NOT l.reversed AND l.on_date BETWEEN :f AND :t
                      GROUP BY 1, 2, 3, 4) x
                    ORDER BY month DESC, product
                    """, Map.of("f", f, "t", t), List.of("tonnes", "actual", "standard", "variance"));
            case "profit-products" -> profit("profit-products", period, f, t, true);
            case "profit-customers" -> profit("profit-customers", period, f, t, false);
            case "wht-receivable" -> table("Withholding tax deducted by customers", period, List.of(
                    col("category", "Category"), date("day", "Date"), col("receipt_no", "Receipt"), col("customer", "Customer"),
                    col("tin", "TIN"), col("wht_certificate_no", "Certificate"), money("wht_amount", "Tax withheld")), """
                    SELECT CASE c.category WHEN 'NGO' THEN 'NGO' WHEN 'REAL_ESTATE' THEN 'Real estate'
                                ELSE initcap(replace(c.category, '_', ' ')) END AS category,
                           (r.received_at AT TIME ZONE 'Africa/Accra')::date AS day, r.receipt_no, c.name AS customer, c.tin,
                           r.wht_certificate_no, r.wht_amount, 'receipt:' || r.id AS _open
                    FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                    WHERE r.status = 'POSTED' AND r.wht_amount > 0
                      AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY c.category, r.received_at DESC
                    """, Map.of("f", f, "t", t), List.of("wht_amount"));
            case "wht-exempt-invoices" -> table("Invoices under the withholding exemption", period, List.of(
                    date("invoice_date", "Invoice date"), col("invoice_no", "Invoice"), col("customer", "Customer"),
                    col("category", "Category"), col("certificate_no", "Exemption certificate"), money("subtotal", "Net"),
                    money("total", "Invoice total"), money("not_withheld", "Tax not withheld")), """
                    SELECT i.invoice_date, i.invoice_no, c.name AS customer,
                           CASE c.category WHEN 'NGO' THEN 'NGO' WHEN 'REAL_ESTATE' THEN 'Real estate'
                                ELSE initcap(replace(c.category, '_', ' ')) END AS category,
                           x.certificate_no, i.subtotal, i.total, round(i.subtotal * :rate / 100, 2) AS not_withheld, 'invoice:' || i.id AS _open
                    FROM billing.invoices i
                    JOIN customers.customers c ON c.id = i.customer_id AND c.wht_agent
                    JOIN LATERAL (SELECT e.certificate_no FROM pricing.wht_exemptions e WHERE e.revoked_at IS NULL
                                  AND e.valid_from <= i.invoice_date AND e.valid_to >= i.invoice_date
                                  ORDER BY e.valid_to DESC LIMIT 1) x ON true
                    WHERE i.kind = 'INVOICE' AND i.invoice_no IS NOT NULL AND i.status NOT IN ('DRAFT','DISCARDED','VOID')
                      AND i.invoice_date BETWEEN :f AND :t
                    ORDER BY i.invoice_date DESC, i.invoice_no DESC
                    """, Map.of("f", f, "t", t, "rate", settings.decimal(SettingKey.TAX_WHT_GOODS_RATE)),
                    List.of("subtotal", "total", "not_withheld"));
            case "revenue" -> table("Revenue by product", period, List.of(
                    col("sku", "Product code"), col("name", "Product"), num("invoices", "Invoices"), tonnes("tonnes", "Tonnes"),
                    money("net", "Net revenue"), money("tax", "Tax"), money("per_tonne", "Per tonne")), """
                    SELECT l.sku, coalesce(p.name, l.description) AS name, count(DISTINCT i.id) AS invoices, sum(coalesce(l.tonnes, 0)) AS tonnes,
                           sum(l.net_amount) AS net, sum(l.tax_amount) AS tax,
                           CASE WHEN sum(l.tonnes) > 0 THEN round(sum(l.net_amount) / sum(l.tonnes), 2) END AS per_tonne,
                           CASE WHEN l.sku IS NOT NULL THEN 'product:' || l.sku END AS _open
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
                           sum(i.subtotal) AS net, sum(i.total) AS total, 'customer:' || c.id AS _open
                    FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                    WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                    GROUP BY c.id ORDER BY net DESC
                    """, Map.of("f", f, "t", t), List.of("invoices", "tonnes", "net", "total"));
            case "tonnage" -> table("Tonnage reconciliation", period, List.of(
                    date("day", "Date"), num("deliveries", "Deliveries"), tonnes("dispatched", "Tonnes dispatched"),
                    tonnes("invoiced", "Tonnes invoiced"), tonnes("difference", "Not yet invoiced")), """
                    SELECT b.delivery_date AS day, count(DISTINCT b.source_ref) AS deliveries, sum(b.tonnes) AS dispatched,
                           sum(b.tonnes) FILTER (WHERE b.status = 'INVOICED') AS invoiced,
                           sum(b.tonnes) FILTER (WHERE b.status <> 'INVOICED') AS difference, 'tonnage-day:' || b.delivery_date AS _open
                    FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku
                    WHERE p.category LIKE 'CEMENT%' AND b.status <> 'CANCELLED' AND b.delivery_date BETWEEN :f AND :t
                    GROUP BY 1 ORDER BY 1
                    """, Map.of("f", f, "t", t), List.of("deliveries", "dispatched", "invoiced", "difference"));
            case "unbilled" -> table("Unbilled deliveries", "As at " + fmt(at), List.of(
                    date("delivery_date", "Delivered"), col("source_ref", "Delivery"), col("order_ref", "Order"), col("customer", "Customer"),
                    col("sku", "Product"), num("quantity", "Quantity"), col("uom", "Unit"), money("estimated_total", "Estimated value"),
                    col("price_error", "Problem")), """
                    SELECT b.delivery_date, b.source_ref, b.order_ref, c.name AS customer, b.sku, b.quantity, b.uom, b.estimated_total, b.price_error,
                           'billable:' || b.id AS _open
                    FROM billing.billable_items b JOIN customers.customers c ON c.id = b.customer_id
                    WHERE b.status IN ('UNBILLED','ON_DRAFT') AND b.delivery_date <= :at ORDER BY b.received_at DESC, b.id DESC
                    """, Map.of("at", at), List.of("quantity", "estimated_total"));
            case "dispatch-invoicing" -> table("Dispatch and invoicing reconciliation", period, List.of(
                    date("day", "Dispatched"), col("time", "Time"), col("slip_no", "Loading slip"), col("order_no", "Order"), col("customer", "Customer"),
                    col("vehicle_reg", "Truck"), col("pass_no", "Gate pass"), col("ticket", "Weighing"), col("quantity", "Loaded"),
                    tonnes("tonnes", "Tonnes"), col("invoice_no", "Invoice"), money("invoice_total", "Invoice total"), col("evat", "E-VAT"),
                    col("left_at", "Left the plant"), col("weighing_review", "Weighing review"), col("check", "Check")), """
                    SELECT (s.dispatched_at AT TIME ZONE 'Africa/Accra')::date AS day, to_char(s.dispatched_at AT TIME ZONE 'Africa/Accra', 'HH24:MI') AS time,
                           s.slip_no, o.order_no, c.name AS customer, s.vehicle_reg, p.pass_no, s.weighbridge_ticket AS ticket,
                           CASE WHEN s.uom = 'BAG' THEN coalesce(s.bags_loaded, s.quantity)::bigint || ' bags' ELSE round(coalesce(s.net_kg / 1000, s.tonnes), 3) || ' t' END AS quantity,
                           round(coalesce(s.net_kg / 1000, s.tonnes), 3) AS tonnes, i.invoice_no, i.total AS invoice_total,
                           CASE WHEN i.id IS NULL THEN NULL ELSE initcap(replace(i.evat_status, '_', ' ')) END AS evat,
                           to_char(s.left_at AT TIME ZONE 'Africa/Accra', 'DD Mon HH24:MI') AS left_at,
                           CASE w.review_status WHEN 'PENDING' THEN 'Typed, to review' WHEN 'REJECTED' THEN 'Flagged: ' || coalesce(w.review_note, '')
                                WHEN 'APPROVED' THEN CASE WHEN w.reviewed_by IS NULL THEN 'Typed' ELSE 'Typed, confirmed' END
                                ELSE CASE WHEN w.id IS NULL THEN NULL ELSE 'From the scale' END END
                             || CASE WHEN w.gross_reason IS NULL THEN '' ELSE ' · ' || CASE WHEN w.gross_difference_kg > 0 THEN '+' ELSE '−' END
                                  || to_char(abs(w.gross_difference_kg), 'FM999,990') || ' kg, '
                                  || CASE w.gross_reason WHEN 'BAGS_SHORT' THEN 'bags short' WHEN 'EXTRA_BAGS' THEN 'extra bags'
                                       WHEN 'BAG_WEIGHT' THEN 'bag weight off' WHEN 'SCALE' THEN 'scale problem' ELSE 'other' END END AS weighing_review,
                           CASE WHEN i.id IS NULL AND s.company_truck AND s.delivery_confirmed_at IS NULL THEN 'Golden Cement truck: invoiced on delivery'
                                WHEN i.id IS NULL AND s.left_at IS NOT NULL THEN 'Left without an invoice'
                                WHEN i.id IS NULL THEN 'Weighed out: invoiced as it leaves the gate'
                                WHEN i.status IN ('VOID','DISCARDED') THEN 'Invoice voided'
                                WHEN round(coalesce(s.net_kg / 1000, s.tonnes), 3) <> round(coalesce((SELECT sum(l.tonnes) FROM billing.invoice_lines l
                                     WHERE l.invoice_id = i.id AND l.source_ref = s.slip_no AND l.tonnes IS NOT NULL), 0), 3) THEN 'Tonnes differ from the invoice'
                                WHEN s.left_at IS NULL THEN 'Invoiced, still inside'
                                ELSE 'Matched' END AS check, 'slip:' || s.id AS _open
                    FROM sales.loading_slips s
                    JOIN sales.orders o ON o.id = s.order_id
                    JOIN customers.customers c ON c.id = o.customer_id
                    LEFT JOIN billing.invoices i ON i.id = s.invoice_id
                    LEFT JOIN LATERAL (SELECT g.pass_no FROM weighbridge.gate_passes g WHERE g.slip_id = s.id AND g.broke_down_at IS NULL
                                       ORDER BY g.entered_at DESC LIMIT 1) p ON true
                    LEFT JOIN LATERAL (SELECT k.id, k.review_status, k.reviewed_by, k.review_note, k.gross_reason, k.gross_difference_kg FROM weighbridge.tickets k
                                       WHERE k.ticket_no = s.weighbridge_ticket AND k.voided_at IS NULL LIMIT 1) w ON true
                    WHERE s.status = 'DISPATCHED' AND (s.dispatched_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY s.dispatched_at DESC
                    """, Map.of("f", f, "t", t), List.of("tonnes", "invoice_total"));
            case "trial-balance" -> table("Trial balance", "As at " + fmt(at), List.of(
                    col("code", "Account"), col("name", "Name"), col("type", "Type"), money("debit", "Debit"), money("credit", "Credit")), """
                    SELECT a.code, a.name, a.type, 'account:' || a.code AS _open,
                           CASE WHEN sum(l.debit) - sum(l.credit) > 0 THEN sum(l.debit) - sum(l.credit) END AS debit,
                           CASE WHEN sum(l.credit) - sum(l.debit) > 0 THEN sum(l.credit) - sum(l.debit) END AS credit
                    FROM ledger.accounts a JOIN ledger.journal_lines l ON l.account_code = a.code AND l.entry_date <= :at
                    GROUP BY a.code ORDER BY a.code
                    """, Map.of("at", at), List.of("debit", "credit"));
            case "income-statement" -> incomeStatement(f, t);
            case "balance-sheet" -> balanceSheet(at);
            case "payables-ageing" -> table("Aged payables", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Supplier"), money("current", "Not yet due"), money("d1_30", "1–30 days"),
                    money("d31_60", "31–60 days"), money("d61_90", "61–90 days"), money("d90_plus", "Over 90 days"), money("total", "Total (GHS)")), """
                    SELECT s.code, s.name, 'supplier:' || s.id AS _open, sum(b) FILTER (WHERE d <= 0) AS current, sum(b) FILTER (WHERE d BETWEEN 1 AND 30) AS d1_30,
                           sum(b) FILTER (WHERE d BETWEEN 31 AND 60) AS d31_60,
                           sum(b) FILTER (WHERE d BETWEEN 61 AND 90) AS d61_90, sum(b) FILTER (WHERE d > 90) AS d90_plus, sum(b) AS total
                    FROM (SELECT supplier_id, round((total - paid_total - credited_total) * fx_rate, 2) AS b, CAST(:at AS date) - due_date AS d
                          FROM payables.bills WHERE status IN ('POSTED','PART_PAID')) x
                    JOIN payables.suppliers s ON s.id = x.supplier_id GROUP BY s.id, s.code, s.name ORDER BY total DESC
                    """, Map.of("at", at), List.of("current", "d1_30", "d31_60", "d61_90", "d90_plus", "total"));
            case "supplier-statement" -> supplierStatement(supplierId, f, t);
            case "grni-ageing" -> table("Goods received not invoiced", "As at " + fmt(at), List.of(
                    col("grn_no", "GRN"), col("supplier", "Supplier"), col("po_ref", "PO"), date("received_on", "Received"), num("age", "Days"),
                    money("d0_30", "0–30 days"), money("d31_60", "31–60 days"), money("d60_plus", "Over 60 days"), money("open", "Not invoiced")), """
                    SELECT x.grn_no, s.name AS supplier, x.po_ref, x.received_on, x.age, 'grn:' || x.id AS _open,
                           CASE WHEN x.age <= 30 THEN x.open END AS d0_30, CASE WHEN x.age BETWEEN 31 AND 60 THEN x.open END AS d31_60,
                           CASE WHEN x.age > 60 THEN x.open END AS d60_plus, x.open
                    FROM (SELECT g.id, g.grn_no, g.po_ref, g.supplier_id, g.received_on, CAST(:at AS date) - g.received_on AS age,
                                 g.base_total
                                 - coalesce((SELECT sum(r.base_amount) FROM payables.grn_returns r JOIN ledger.journal_entries e ON e.id = r.entry_id
                                             WHERE r.grn_id = g.id AND e.entry_date <= :at), 0)
                                 - coalesce((SELECT sum(l.grn_cost) FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                                             JOIN ledger.journal_entries e ON e.id = b.posted_entry_id WHERE l.grn_no = g.grn_no AND e.entry_date <= :at), 0) AS open
                          FROM payables.goods_received g
                          WHERE g.posted_entry_id IS NOT NULL AND g.received_on <= :at
                            AND (g.voided_at IS NULL OR (g.voided_at AT TIME ZONE 'Africa/Accra')::date > :at)) x
                    JOIN payables.suppliers s ON s.id = x.supplier_id
                    WHERE x.open <> 0 ORDER BY x.age DESC, x.grn_no
                    """, Map.of("at", at), List.of("d0_30", "d31_60", "d60_plus", "open"));
            case "bills-on-hold" -> table("Bills on hold", period + ", and every bill still on hold", List.of(
                    col("bill_no", "Bill"), col("supplier_invoice_no", "Their invoice"), col("supplier", "Supplier"), date("held_on", "Held"),
                    num("days", "Days held"), col("state", "Now"), col("hold_reason", "Difference"), col("resolution", "Resolved by"),
                    money("total", "Total (GHS)")), """
                    SELECT b.bill_no, b.supplier_invoice_no, s.name AS supplier, (b.held_at AT TIME ZONE 'Africa/Accra')::date AS held_on,
                           coalesce((b.released_at AT TIME ZONE 'Africa/Accra')::date, (b.voided_at AT TIME ZONE 'Africa/Accra')::date, CAST(:today AS date))
                             - (b.held_at AT TIME ZONE 'Africa/Accra')::date AS days,
                           CASE b.status WHEN 'ON_HOLD' THEN 'On hold' WHEN 'VOID' THEN 'Voided' ELSE 'Released' END AS state,
                           b.hold_reason,
                           CASE WHEN b.release_kind = 'CREDIT_NOTE' THEN 'Supplier credit note ' || b.release_ref
                                WHEN b.release_kind = 'PO_AMENDMENT' THEN 'PO amendment ' || b.release_ref || ', ' || b.released_name
                                WHEN b.status = 'VOID' THEN 'Voided: ' || b.void_reason END AS resolution,
                           round(b.total * b.fx_rate, 2) AS total, 'bill:' || b.id AS _open
                    FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id
                    WHERE b.held_at IS NOT NULL AND ((b.held_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t OR b.status = 'ON_HOLD')
                    ORDER BY b.held_at DESC
                    """, Map.of("f", f, "t", t, "today", clock.today()), List.of("total"));
            case "ppv" -> table("Purchase price variance", period, List.of(
                    date("day", "Posted"), col("bill_no", "Bill"), col("supplier", "Supplier"), col("grn_no", "GRN"), col("description", "Goods"),
                    num("quantity", "Quantity"), money("grn_cost", "Received cost"), money("fx_difference", "Exchange difference"),
                    money("ppv", "Price variance")), """
                    SELECT e.entry_date AS day, b.bill_no, s.name AS supplier, l.grn_no, l.description, l.quantity, l.grn_cost, l.fx_difference, l.ppv,
                           'bill:' || b.id AS _open
                    FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id JOIN payables.suppliers s ON s.id = b.supplier_id
                    JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                    WHERE l.grn_cost IS NOT NULL AND (l.ppv <> 0 OR l.fx_difference <> 0) AND e.entry_date BETWEEN :f AND :t
                    ORDER BY e.entry_date, b.bill_no, l.line_no
                    """, Map.of("f", f, "t", t), List.of("grn_cost", "fx_difference", "ppv"));
            case "landed-cost" -> table("Landed cost", period, List.of(
                    date("day", "Posted"), col("bill_no", "Bill"), col("cost_supplier", "Billed by"), col("description", "Cost"),
                    col("grn_no", "GRN"), col("goods_supplier", "Goods from"), col("method", "Spread by"), num("share_pct", "Share %"),
                    money("amount", "Total (GHS)"), money("to_stock", "To inventory"), money("to_cost_of_sales", "To cost of sales")), """
                    SELECT e.entry_date AS day, b.bill_no, cs.name AS cost_supplier, l.description, a.grn_no, gs.name AS goods_supplier,
                           initcap(a.method) AS method, round(a.share * 100, 2) AS share_pct, a.base_amount AS amount, coalesce(a.to_stock,a.base_amount) AS to_stock, coalesce(a.to_cost_of_sales,0) AS to_cost_of_sales,
                           'bill:' || b.id AS _open
                    FROM payables.landed_cost_allocations a JOIN payables.bills b ON b.id = a.bill_id
                    JOIN payables.bill_lines l ON l.bill_id = a.bill_id AND l.line_no = a.line_no
                    JOIN payables.suppliers cs ON cs.id = b.supplier_id
                    JOIN payables.goods_received g ON g.grn_no = a.grn_no JOIN payables.suppliers gs ON gs.id = g.supplier_id
                    JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                    WHERE e.entry_date BETWEEN :f AND :t ORDER BY e.entry_date, b.bill_no, a.line_no, a.grn_no
                    """, Map.of("f", f, "t", t), List.of("amount"));
            case "supplier-advances" -> table("Supplier advances", "As at " + fmt(at), List.of(
                    col("advance_no", "Advance"), col("supplier", "Supplier"), col("purpose", "For"), date("paid_on", "Paid"),
                    col("currency", "Currency"), money("amount", "Advanced"), money("applied", "Applied"), money("open", "Open"),
                    money("open_base", "Open (GHS)")), """
                    SELECT a.advance_no, s.name AS supplier, a.purpose, (a.paid_at AT TIME ZONE 'Africa/Accra')::date AS paid_on, a.currency, a.amount,
                           coalesce(x.applied, 0) AS applied, a.amount - coalesce(x.applied, 0) AS open,
                           round((a.amount - coalesce(x.applied, 0)) * a.fx_rate, 2) AS open_base, 'advance:' || a.id AS _open
                    FROM payables.advances a JOIN payables.suppliers s ON s.id = a.supplier_id
                    LEFT JOIN LATERAL (SELECT sum(ap.amount) AS applied FROM payables.advance_applications ap
                                       WHERE ap.advance_id = a.id AND (ap.applied_at AT TIME ZONE 'Africa/Accra')::date <= :at) x ON true
                    WHERE a.paid_at IS NOT NULL AND (a.paid_at AT TIME ZONE 'Africa/Accra')::date <= :at
                    ORDER BY a.paid_at
                    """, Map.of("at", at), List.of("open_base"));
            case "wht-withheld" -> table("Withholding tax withheld", period, List.of(
                    date("day", "Paid"), col("supplier", "Supplier"), col("tin", "TIN"), col("wht_type", "Type"), col("bill_no", "Bill"),
                    col("supplier_invoice_no", "Their invoice"), money("gross", "Paid (gross, GHS)"), num("rate", "Rate %"),
                    money("wht", "Withheld (GHS)")), """
                    SELECT (i.paid_at AT TIME ZONE 'Africa/Accra')::date AS day, s.name AS supplier, s.tin,
                           CASE WHEN NOT s.resident THEN 'Non-resident ' ELSE '' END || initcap(s.wht_type) AS wht_type,
                           b.bill_no, b.supplier_invoice_no, round(i.amount * b.fx_rate, 2) AS gross, b.wht_rate AS rate,
                           round(i.wht_amount * coalesce(i.payment_fx_rate, b.fx_rate), 2) AS wht, 'payment:' || i.id AS _open
                    FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id JOIN payables.suppliers s ON s.id = i.supplier_id
                    WHERE i.status = 'PAID' AND i.wht_amount > 0 AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                    ORDER BY i.paid_at, s.name
                    """, Map.of("f", f, "t", t), List.of("gross", "wht"));
            case "wht-exemptions" -> table("Withholding exemptions", "As at " + fmt(at), List.of(
                    col("code", "Code"), col("name", "Supplier"), col("tin", "TIN"), col("cert_no", "Certificate"), date("expires_on", "Expires"),
                    col("state", "Status"), num("bills_since", "Bills since expiry")), """
                    SELECT s.code, s.name, s.tin, s.wht_exempt_cert_no AS cert_no, s.wht_exempt_expires_on AS expires_on,
                           CASE WHEN s.wht_exempt_expires_on < :at THEN 'Expired: tax is withheld again'
                                WHEN s.wht_exempt_expires_on IS NULL THEN 'No expiry on file'
                                WHEN s.wht_exempt_expires_on < CAST(:at AS date) + 30 THEN 'Expires within 30 days'
                                ELSE 'Valid' END AS state,
                           (SELECT count(*) FROM payables.bills b WHERE b.supplier_id = s.id AND b.bill_date > s.wht_exempt_expires_on
                              AND b.status NOT IN ('REJECTED','VOID')) AS bills_since, 'supplier:' || s.id AS _open
                    FROM payables.suppliers s WHERE s.wht_exempt AND s.status = 'ACTIVE'
                    ORDER BY (s.wht_exempt_expires_on < :at) DESC NULLS LAST, s.wht_exempt_expires_on NULLS LAST, s.name
                    """, Map.of("at", at), List.of());
            case "payables-tie-out" -> tieOut(at);
            default -> throw new BusinessRuleException("UNKNOWN_REPORT", "There is no report called " + key + ".");
        };
    }

    /** Profit per bag and per tonne (item 15), by product or by customer: finance, the sales manager, the GM and the executive. */
    @SuppressWarnings("unchecked")
    private Report profit(String key, String period, LocalDate f, LocalDate t, boolean products) {
        requireMargins();
        Map<String, Object> m = costing.margins(f, t);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> x : (List<Map<String, Object>>) m.get(products ? "byProduct" : "byCustomer")) {
            Map<String, Object> row = new LinkedHashMap<>(x);
            row.put("_open", products ? "product:" + x.get("sku") : "customer:" + x.get("id"));
            rows.add(row);
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        for (String k : List.of("tonnes", "bags", "revenue", "cost", "margin")) {
            totals.put(k, rows.stream().map(r -> r.get(k) instanceof BigDecimal b ? b : BigDecimal.ZERO).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        BigDecimal rebates = (BigDecimal) m.get("rebates");
        String subtitle = period + " · cement only, after credit notes; haulage left out"
                + (rebates != null && rebates.signum() > 0 ? "; volume rebates of GHS " + Amounts.money(rebates).toPlainString() + " not included" : "");
        List<Column> cols = new ArrayList<>(products ? List.of(col("product_name", "Product")) : List.of(col("code", "Code"), col("name", "Customer")));
        cols.addAll(List.of(tonnes("tonnes", "Tonnes"), num("bags", "Bags"), money("revenue", "Sales"), money("cost", "Cost of sales"),
                money("margin", "Gross profit"), percent("margin_pct", "Margin"), money("profit_per_tonne", "Profit a tonne"),
                money("profit_per_bag", "Profit a bag")));
        return new Report(key, products ? "Profit by product" : "Gross margin by customer", subtitle, cols, rows, totals);
    }

    private static void requireMargins() {
        if (!CurrentUserProvider.current().has(Permission.MARGINS_VIEW)) {
            throw new BusinessRuleException("NOT_ALLOWED", "Profit is shown to finance, the sales manager, the general manager and the executive.");
        }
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
        // Input tax on supplier bills, less what the suppliers' credit notes took back (split over the bill's tax lines).
        Map<String, BigDecimal> in = taxByComponent("""
                SELECT x.component, sum(x.amount) AS amount FROM (
                  SELECT bt.component, round(bt.amount * b.fx_rate, 2) AS amount FROM payables.bill_taxes bt
                  JOIN payables.bills b ON b.id = bt.bill_id
                  WHERE b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT bt.component, -round(n.tax_amount * bt.amount / b.tax_total * n.fx_rate, 2) FROM payables.debit_notes n
                  JOIN payables.bills b ON b.id = n.bill_id JOIN payables.bill_taxes bt ON bt.bill_id = b.id
                  JOIN ledger.journal_entries e ON e.id = n.posted_entry_id
                  WHERE n.status = 'POSTED' AND n.tax_amount > 0 AND b.tax_total > 0 AND e.entry_date BETWEEN :f AND :t) x
                GROUP BY x.component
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
            r.put("_open", "check:vat:" + component);
            rows.add(r);
            netPayable = netPayable.add(o.subtract(i));
        }
        Map<String, Object> wh = new LinkedHashMap<>();
        wh.put("line", "Less VAT withheld by customers (certificates)");
        wh.put("output", null);
        wh.put("input", null);
        wh.put("net", withheld.negate());
        wh.put("_open", "check:vat:withheld");
        rows.add(wh);
        // Imports under a GRA relief licence carry no input tax; the return notes their value and licences for the record.
        Map<String, Object> relief = jdbc.sql("""
                SELECT coalesce(sum(round(l.net_amount * b.fx_rate, 2)), 0) AS value, count(DISTINCT b.id) AS bills,
                       string_agg(DISTINCT b.relief_licence_no, ', ') AS licences
                FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                WHERE l.tax_code = 'RELIEF' AND b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                """).param("f", f).param("t", t).query().singleRow();
        if (((Number) relief.get("bills")).longValue() > 0) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("line", "Memo: imports under GRA relief, GHS " + Amounts.money((BigDecimal) relief.get("value")).toPlainString() + " on "
                    + relief.get("bills") + " bill" + (((Number) relief.get("bills")).longValue() == 1 ? "" : "s") + " (licence " + relief.get("licences") + "): no input tax");
            r.put("output", null);
            r.put("input", null);
            r.put("net", null);
            rows.add(r);
        }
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
                rows.add(opened(line(a.get("code") + " " + a.get("name"), amt), a));
                revenue = revenue.add(amt);
            }
        }
        rows.add(subtotal("Net revenue", revenue));
        rows.add(heading("Cost of sales"));
        for (Map<String, Object> a : accounts) {
            if ("EXPENSE".equals(a.get("type")) && String.valueOf(a.get("code")).startsWith("5")) {
                rows.add(opened(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")), a));
                cos = cos.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Gross profit", revenue.subtract(cos)));
        rows.add(heading("Operating expenses"));
        for (Map<String, Object> a : accounts) {
            if ("EXPENSE".equals(a.get("type")) && !String.valueOf(a.get("code")).startsWith("5")) {
                rows.add(opened(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")), a));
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
                rows.add(opened(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")), a));
                assets = assets.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Total assets", assets));
        rows.add(heading("Liabilities"));
        for (Map<String, Object> a : accounts) {
            if ("LIABILITY".equals(a.get("type")) && ((BigDecimal) a.get("amount")).signum() != 0) {
                rows.add(opened(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")), a));
                liabilities = liabilities.add((BigDecimal) a.get("amount"));
            }
        }
        rows.add(subtotal("Total liabilities", liabilities));
        rows.add(heading("Equity"));
        for (Map<String, Object> a : accounts) {
            if ("EQUITY".equals(a.get("type")) && ((BigDecimal) a.get("amount")).signum() != 0) {
                rows.add(opened(line(a.get("code") + " " + a.get("name"), (BigDecimal) a.get("amount")), a));
                equity = equity.add((BigDecimal) a.get("amount"));
            }
        }
        Map<String, Object> earned = line("Earnings to date", earnings);
        earned.put("_open", "earnings:" + at);
        rows.add(earned);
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

    /** An account line of a statement opens that account. */
    private static Map<String, Object> opened(Map<String, Object> line, Map<String, Object> account) {
        line.put("_open", "account:" + account.get("code"));
        return line;
    }

    /** Rows built in Java get their reference added afterwards. */
    private static List<Map<String, Object>> opens(List<Map<String, Object>> rows, java.util.function.Function<Map<String, Object>, String> ref) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("_open", ref.apply(r));
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> subtotal(String text, BigDecimal amount) {
        Map<String, Object> m = line(text, amount);
        m.put("_style", "total");
        return m;
    }

    /** Bills, payments, credit notes and advances applied with one supplier, in the bill currency, with a running balance. */
    private Report supplierStatement(UUID supplierId, LocalDate f, LocalDate t) {
        if (supplierId == null) {
            throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose a supplier.");
        }
        String name = jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :s").param("s", supplierId).query(String.class).optional()
                .orElseThrow(() -> new BusinessRuleException("SUPPLIER_REQUIRED", "Choose a supplier."));
        String movements = """
                SELECT e.entry_date AS day, 1 AS ord, 'Bill' AS kind, b.bill_no AS ref, b.supplier_invoice_no AS their_ref, b.currency,
                       b.total AS billed, 0 AS settled, 0 AS wht, 'bill:' || b.id AS _open
                FROM payables.bills b JOIN ledger.journal_entries e ON e.id = b.posted_entry_id WHERE b.supplier_id = :s
                UNION ALL
                SELECT e.entry_date, 2, 'Payment', r.run_no, coalesce(i.payout_ref, b.bill_no), i.currency, 0, i.amount, i.wht_amount, 'payment:' || i.id
                FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id JOIN payables.payment_runs r ON r.id = i.run_id
                JOIN ledger.journal_entries e ON e.id = i.paid_entry_id WHERE i.status = 'PAID' AND i.supplier_id = :s
                UNION ALL
                SELECT e.entry_date, 3, 'Credit note', n.note_no, n.supplier_credit_ref, n.currency, 0, n.total, 0, 'bill:' || n.bill_id
                FROM payables.debit_notes n JOIN ledger.journal_entries e ON e.id = n.posted_entry_id WHERE n.status = 'POSTED' AND n.supplier_id = :s
                UNION ALL
                SELECT e.entry_date, 4, 'Advance applied', a.advance_no, b.bill_no, b.currency, 0, x.amount, 0, 'advance:' || a.id
                FROM payables.advance_applications x JOIN payables.advances a ON a.id = x.advance_id JOIN payables.bills b ON b.id = x.bill_id
                JOIN ledger.journal_entries e ON e.id = x.entry_id WHERE b.supplier_id = :s
                """;
        List<Map<String, Object>> opening = jdbc.sql("SELECT currency, sum(billed - settled) AS balance FROM (" + movements
                + ") m WHERE day < :f GROUP BY currency").param("s", supplierId).param("f", f).query().listOfRows();
        Map<String, BigDecimal> running = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> o : opening) {
            running.put((String) o.get("currency"), (BigDecimal) o.get("balance"));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("day", f);
            r.put("kind", "Brought forward");
            r.put("currency", o.get("currency"));
            r.put("balance", o.get("balance"));
            rows.add(r);
        }
        BigDecimal billed = BigDecimal.ZERO;
        BigDecimal settled = BigDecimal.ZERO;
        for (Map<String, Object> m : jdbc.sql("SELECT * FROM (" + movements + ") m WHERE day BETWEEN :f AND :t ORDER BY day, ord, ref")
                .param("s", supplierId).param("f", f).param("t", t).query().listOfRows()) {
            BigDecimal b = new BigDecimal(String.valueOf(m.get("billed")));
            BigDecimal st = new BigDecimal(String.valueOf(m.get("settled")));
            BigDecimal bal = running.getOrDefault((String) m.get("currency"), BigDecimal.ZERO).add(b).subtract(st);
            running.put((String) m.get("currency"), bal);
            Map<String, Object> r = new LinkedHashMap<>(m);
            r.remove("ord");
            r.put("billed", b.signum() == 0 ? null : b);
            r.put("settled", st.signum() == 0 ? null : st);
            r.put("wht", new BigDecimal(String.valueOf(m.get("wht"))).signum() == 0 ? null : m.get("wht"));
            r.put("balance", bal);
            rows.add(r);
            billed = billed.add(b);
            settled = settled.add(st);
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("billed", billed);
        totals.put("settled", settled);
        return new Report("supplier-statement", "Supplier statement", name + " · " + fmt(f) + " to " + fmt(t), List.of(
                date("day", "Date"), col("kind", "Entry"), col("ref", "Number"), col("their_ref", "Their reference"), col("currency", "Currency"),
                money("billed", "Billed"), money("settled", "Paid or credited"), money("wht", "Of which WHT"), money("balance", "Balance")),
                rows, totals);
    }

    /**
     * Sales controls, section 4: the open balances in the receivables records must equal Trade receivables in the ledger.
     * One line for the total, then every customer whose two figures differ.
     */
    private Report receivablesTieOut() {
        List<Map<String, Object>> rows = new ArrayList<>(jdbc.sql("""
                WITH sub AS (SELECT customer_id, sum(total - paid_total - credited_total - written_off_total) AS s FROM billing.invoices
                             WHERE status IN ('ISSUED','PART_PAID') GROUP BY customer_id),
                     gl AS (SELECT customer_id, sum(debit) - sum(credit) AS g FROM ledger.journal_lines
                            WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables') GROUP BY customer_id),
                     both_ AS (SELECT coalesce(sub.customer_id, gl.customer_id) AS customer_id, coalesce(sub.s, 0) AS s, coalesce(gl.g, 0) AS g
                               FROM sub FULL JOIN gl ON gl.customer_id = sub.customer_id)
                SELECT 'All customers' AS area, sum(s) AS sub_ledger, sum(g) AS ledger, sum(s) - sum(g) AS difference, 0 AS ord, 'check:ar:all' AS _open FROM both_
                UNION ALL
                SELECT coalesce(c.code || ' · ' || c.name, 'No customer'), b.s, b.g, b.s - b.g, 1, CASE WHEN b.customer_id IS NOT NULL THEN 'check:ar:' || b.customer_id END FROM both_ b
                LEFT JOIN customers.customers c ON c.id = b.customer_id WHERE abs(b.s - b.g) > 1
                ORDER BY ord, area
                """).query().listOfRows());
        BigDecimal diff = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            BigDecimal d = (BigDecimal) r.get("difference");
            r.remove("ord");
            r.put("state", d == null || d.abs().compareTo(new BigDecimal("1.00")) <= 0 ? "Agrees" : "Investigate");
            if ("All customers".equals(r.get("area")) && d != null) {
                diff = d;
            }
        }
        return new Report("receivables-tie-out", "Receivables tie-out", "Now, " + fmt(clock.today()) + " · open invoices against Trade receivables", List.of(
                col("area", "Customers"), money("sub_ledger", "Receivables records"), money("ledger", "General ledger"), money("difference", "Difference"),
                col("state", "")), rows, Map.of("difference", diff));
    }

    private Report tieOut(LocalDate at) {
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal diff = BigDecimal.ZERO;
        for (PayablesApi.SubLedgerTie t : payables.tieOut(at)) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("area", t.area());
            r.put("sub_ledger", t.subLedger());
            r.put("ledger", t.ledger());
            r.put("difference", t.difference());
            r.put("state", t.difference().abs().compareTo(new BigDecimal("1.00")) <= 0 ? "Agrees" : "Investigate");
            r.put("_open", "check:ap:" + t.area());
            rows.add(r);
            diff = diff.add(t.difference());
        }
        return new Report("payables-tie-out", "Payables tie-out", "As at " + fmt(at) + " · revaluation of foreign bills left out", List.of(
                col("area", "Account"), money("sub_ledger", "Payables records"), money("ledger", "General ledger"), money("difference", "Difference"),
                col("state", "")), rows, Map.of("difference", diff));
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

    private static Column percent(String k, String l) {
        return new Column(k, l, "percent");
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
                    SELECT 'SC', c.code, CASE WHEN n.kind = 'REBATE' THEN coalesce((SELECT pms_code FROM ledger.accounts WHERE purpose = 'volume_rebates'), '4910')
                                              ELSE coalesce((SELECT pms_code FROM ledger.accounts WHERE purpose = 'sales_returns'), '4900') END,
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
