package com.pms.finance.reporting.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.reporting.internal.ReportsService.Definition;
import com.pms.finance.reporting.internal.ReportsService.Report;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Reporting")
@RestController
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class ReportingController {

    private final ReportsService reports;
    private final CommandCentre commandCentre;
    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final ReportPdfs pdfs;

    public ReportingController(ReportsService reports, CommandCentre commandCentre, JdbcClient jdbc, FinanceClock clock, ReportPdfs pdfs) {
        this.reports = reports;
        this.commandCentre = commandCentre;
        this.jdbc = jdbc;
        this.clock = clock;
        this.pdfs = pdfs;
    }

    @GetMapping("/api/v1/command-centre")
    @PreAuthorize("hasAuthority('PERM_COMMAND_CENTRE') or hasAuthority('PERM_REPORTS_VIEW')")
    public Map<String, Object> commandCentre() {
        return commandCentre.snapshot();
    }

    @GetMapping("/api/v1/command-centre/activity")
    public List<Map<String, Object>> activity(@RequestParam(defaultValue = "30") int limit) {
        return commandCentre.recentActivity(Math.min(limit, 200));
    }

    @GetMapping("/api/v1/reports")
    @PreAuthorize("hasAuthority('PERM_REPORTS_VIEW')")
    public List<Definition> catalog() {
        return reports.catalog();
    }

    @GetMapping("/api/v1/reports/{key}")
    @PreAuthorize("hasAuthority('PERM_REPORTS_VIEW')")
    public Report run(@PathVariable String key,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asAt,
                      @RequestParam(required = false) UUID supplierId) {
        return reports.run(key, from, to, asAt, supplierId);
    }

    @GetMapping("/api/v1/reports/{key}/export")
    @PreAuthorize("hasAuthority('PERM_EXPORTS')")
    public ResponseEntity<byte[]> export(@PathVariable String key, @RequestParam(defaultValue = "xlsx") String format,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asAt,
                                         @RequestParam(required = false) UUID supplierId) {
        Report r = reports.run(key, from, to, asAt, supplierId);
        String f = format == null ? "xlsx" : format.toLowerCase(java.util.Locale.ROOT);
        String name = key + "-" + clock.today();
        return switch (f) {
            case "pdf" -> ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name + ".pdf").build().toString())
                    .body(pdfs.pdf(r, from, to, asAt));
            case "csv" -> ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name + ".csv").build().toString())
                    .body(reports.csv(r));
            default -> ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name + ".xlsx").build().toString())
                    .body(reports.xlsx(r));
        };
    }

    @GetMapping("/api/v1/exports/pms")
    @PreAuthorize("hasAuthority('PERM_EXPORTS')")
    public ResponseEntity<byte[]> pmsExport(@RequestParam(defaultValue = "transactions") String layout,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("pms-" + layout + "-" + from + "-" + to + ".csv").build().toString())
                .body(reports.pmsExport(layout, from, to));
    }

    /** Everything about one customer on one screen. */
    @GetMapping("/api/v1/customers/{id}/overview")
    public Map<String, Object> overview(@PathVariable UUID id) {
        LocalDate today = clock.today();
        Map<String, Object> c = jdbc.sql("SELECT * FROM customers.customers WHERE id = :id").param("id", id).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> NotFoundException.of("Customer", id));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", c);
        Map<String, Object> bal = new LinkedHashMap<>(jdbc.sql("""
                SELECT coalesce(sum(b), 0) AS owed, coalesce(sum(b) FILTER (WHERE d > 0), 0) AS overdue,
                       coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current, coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d1_30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d31_60, coalesce(sum(b) FILTER (WHERE d BETWEEN 61 AND 90), 0) AS d61_90,
                       coalesce(sum(b) FILTER (WHERE d > 90), 0) AS d90_plus, count(*) AS open_invoices, coalesce(max(d), 0) AS oldest_days
                FROM (SELECT total - paid_total - credited_total - written_off_total AS b, CAST(:today AS date) - due_date AS d
                      FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID')) x
                """).param("c", id).param("today", today).query().singleRow());
        BigDecimal credit = jdbc.sql("""
                SELECT coalesce(sum(credit) - sum(debit), 0) FROM ledger.journal_lines
                WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits') AND customer_id = :c
                """).param("c", id).query(BigDecimal.class).single();
        BigDecimal unbilled = jdbc.sql("SELECT coalesce(sum(estimated_total), 0) FROM billing.billable_items WHERE customer_id = :c AND status IN ('UNBILLED','ON_DRAFT')")
                .param("c", id).query(BigDecimal.class).single();
        BigDecimal reserved = jdbc.sql("""
                SELECT coalesce(sum(remaining), 0) FROM creditcontrol.reservations WHERE customer_id = :c AND status = 'ACTIVE' AND expires_at > now()
                  AND funding = CASE WHEN CAST(:t AS text) IN ('PREPAID','CASH') THEN 'DEPOSIT' ELSE 'CREDIT' END
                """)
                .param("c", id).param("t", c.get("account_type")).query(BigDecimal.class).single();
        BigDecimal limit = (BigDecimal) c.get("credit_limit");
        BigDecimal owed = (BigDecimal) bal.get("owed");
        BigDecimal exposure = owed.add(unbilled).add(reserved);
        bal.put("credit", credit);
        bal.put("net", owed.subtract(credit));
        bal.put("unbilled", unbilled);
        bal.put("reserved", reserved);
        bal.put("exposure", exposure);
        bal.put("available", "ACCOUNT".equals(c.get("account_type")) ? limit.subtract(exposure) : credit.subtract(reserved));
        bal.put("utilisation", limit.signum() > 0 ? exposure.multiply(BigDecimal.valueOf(100)).divide(limit, 1, RoundingMode.HALF_UP) : null);
        out.put("balances", bal);
        out.put("holds", jdbc.sql("SELECT id, reason, note, placed_name, placed_at FROM creditcontrol.holds WHERE customer_id = :c AND active")
                .param("c", id).query().listOfRows());
        out.put("monthly", jdbc.sql("""
                WITH m AS (SELECT to_char(d, 'YYYY-MM') AS month FROM generate_series(date_trunc('month', CAST(:today AS date)) - interval '11 months',
                                  date_trunc('month', CAST(:today AS date)), interval '1 month') d),
                     b AS (SELECT to_char(invoice_date, 'YYYY-MM') AS month, sum(total) AS billed, sum(
                              (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l WHERE l.invoice_id = i.id)) AS tonnes
                           FROM billing.invoices i WHERE customer_id = :c AND kind = 'INVOICE' AND status NOT IN ('DRAFT','DISCARDED','VOID') GROUP BY 1),
                     p AS (SELECT to_char((received_at AT TIME ZONE 'Africa/Accra')::date, 'YYYY-MM') AS month, sum(settled_amount) AS paid
                           FROM receivables.receipts WHERE customer_id = :c AND status = 'POSTED' GROUP BY 1)
                SELECT m.month, coalesce(b.billed, 0) AS billed, coalesce(p.paid, 0) AS paid, coalesce(b.tonnes, 0) AS tonnes
                FROM m LEFT JOIN b ON b.month = m.month LEFT JOIN p ON p.month = m.month ORDER BY m.month
                """).param("c", id).param("today", today).query().listOfRows());
        out.put("averageDaysToPay", jdbc.sql("""
                SELECT round(sum(a.amount * ((r.received_at AT TIME ZONE 'Africa/Accra')::date - i.invoice_date)) / nullif(sum(a.amount), 0), 1)
                FROM receivables.allocations a JOIN receivables.receipts r ON r.id = a.receipt_id JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.customer_id = :c AND a.kind = 'RECEIPT' AND a.reversed_at IS NULL AND r.received_at > now() - interval '365 days'
                """).param("c", id).query(BigDecimal.class).optional().orElse(null));
        out.put("openInvoices", jdbc.sql("""
                SELECT id, invoice_no, invoice_date, due_date, total, total - paid_total - credited_total - written_off_total AS balance, status,
                       CASE WHEN due_date < :today THEN CAST(:today AS date) - due_date ELSE 0 END AS days_overdue
                FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') ORDER BY coalesce(issued_at,created_at) DESC, id DESC
                """).param("c", id).param("today", today).query().listOfRows());
        out.put("timeline", jdbc.sql("""
                (SELECT 'INVOICE' AS type, issued_at AS at, invoice_no AS ref, total AS amount, status AS detail, id
                 FROM billing.invoices WHERE customer_id = :c AND issued_at IS NOT NULL ORDER BY issued_at DESC LIMIT 15)
                UNION ALL
                (SELECT 'RECEIPT', received_at, receipt_no, settled_amount, replace(lower(method), '_', ' '), id
                 FROM receivables.receipts WHERE customer_id = :c ORDER BY created_at DESC, id DESC LIMIT 15)
                UNION ALL
                (SELECT 'CREDIT_NOTE', coalesce(decided_at, requested_at), coalesce(cn_no, 'requested'), total, status, id
                 FROM receivables.credit_notes WHERE customer_id = :c ORDER BY requested_at DESC LIMIT 10)
                UNION ALL
                (SELECT 'NOTE', created_at, kind, NULL, body, id FROM collections.notes WHERE customer_id = :c ORDER BY created_at DESC LIMIT 10)
                UNION ALL
                (SELECT 'HOLD', placed_at, reason, NULL, coalesce(note, ''), id FROM creditcontrol.holds WHERE customer_id = :c ORDER BY placed_at DESC LIMIT 10)
                ORDER BY at DESC LIMIT 40
                """).param("c", id).query().listOfRows());
        return out;
    }
}
