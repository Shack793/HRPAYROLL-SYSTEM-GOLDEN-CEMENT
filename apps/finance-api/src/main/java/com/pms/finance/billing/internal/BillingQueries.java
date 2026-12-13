package com.pms.finance.billing.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read side of billing: unbilled items, invoice lists and the full invoice record. */
@Service
public class BillingQueries {

    private final JdbcClient jdbc;
    private final FinanceClock clock;

    public BillingQueries(JdbcClient jdbc, FinanceClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public PageResult<ItemView> items(String status, UUID customerId, LocalDate from, LocalDate to, String q,
                                      Boolean priceErrors, Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND b.status = :status");
            args.put("status", status);
        }
        if (customerId != null) {
            where.append(" AND b.customer_id = :c");
            args.put("c", customerId);
        }
        if (from != null) {
            where.append(" AND b.delivery_date >= :from");
            args.put("from", from);
        }
        if (to != null) {
            where.append(" AND b.delivery_date <= :to");
            args.put("to", to);
        }
        if (Boolean.TRUE.equals(priceErrors)) {
            where.append(" AND b.price_error IS NOT NULL");
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (b.source_ref ILIKE :q OR coalesce(b.order_ref,'') ILIKE :q OR c.name ILIKE :q OR b.sku ILIKE :q"
                    + " OR coalesce(b.vehicle,'') ILIKE :q OR coalesce(b.weighbridge_ticket,'') ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        String from_ = " FROM billing.billable_items b JOIN customers.customers c ON c.id = b.customer_id"
                + " LEFT JOIN pricing.products p ON p.sku = b.sku LEFT JOIN billing.invoices i ON i.id = b.invoice_id";
        long total = jdbc.sql("SELECT count(*)" + from_ + where).params(args).query(Long.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<ItemView> items = jdbc.sql("""
                SELECT b.id, b.source_module, b.source_type, b.source_ref, b.line_no, b.delivery_date, b.customer_id,
                       c.name AS customer_name, c.code AS customer_code, c.account_type, b.order_ref, b.sku,
                       p.name AS product_name, b.quantity, b.uom, b.tonnes, b.estimated_total, b.price_error, b.status,
                       b.invoice_id, i.invoice_no, b.vehicle, b.weighbridge_ticket, b.received_at
                """ + from_ + where + " ORDER BY b.received_at DESC, b.source_ref DESC, b.line_no, b.id DESC LIMIT :limit OFFSET :offset")
                .params(args).query(ItemView.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public Map<String, Object> itemSummary() {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'UNBILLED') AS unbilled,
                       coalesce(sum(estimated_total) FILTER (WHERE status = 'UNBILLED'), 0) AS unbilled_value,
                       count(*) FILTER (WHERE status = 'UNBILLED' AND price_error IS NOT NULL) AS price_errors,
                       count(*) FILTER (WHERE status = 'ON_DRAFT') AS on_draft,
                       count(DISTINCT customer_id) FILTER (WHERE status = 'UNBILLED') AS customers,
                       min(delivery_date) FILTER (WHERE status = 'UNBILLED') AS oldest,
                       coalesce(sum(tonnes) FILTER (WHERE status = 'UNBILLED'), 0) AS unbilled_tonnes
                FROM billing.billable_items
                """).query().singleRow();
    }

    public InvoiceList invoices(InvoiceFilter f, Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("today", clock.today());
        if (f.status() != null && !f.status().isBlank()) {
            if ("OPEN".equals(f.status())) {
                where.append(" AND i.status IN ('ISSUED','PART_PAID')");
            } else {
                where.append(" AND i.status = :status");
                args.put("status", f.status());
            }
        } else {
            where.append(" AND i.status <> 'DISCARDED'");
        }
        if (f.kind() != null && !f.kind().isBlank()) {
            where.append(" AND i.kind = :kind");
            args.put("kind", f.kind());
        }
        if (f.customerId() != null) {
            where.append(" AND i.customer_id = :c");
            args.put("c", f.customerId());
        }
        if (f.from() != null) {
            where.append(" AND coalesce(i.invoice_date, i.bill_date) >= :from");
            args.put("from", f.from());
        }
        if (f.to() != null) {
            where.append(" AND coalesce(i.invoice_date, i.bill_date) <= :to");
            args.put("to", f.to());
        }
        if (Boolean.TRUE.equals(f.overdue())) {
            where.append(" AND i.status IN ('ISSUED','PART_PAID') AND i.due_date < :today");
        }
        if (f.runId() != null) {
            where.append(" AND i.billing_run_id = :run");
            args.put("run", f.runId());
        }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" AND (coalesce(i.invoice_no,'') ILIKE :q OR c.name ILIKE :q OR c.code ILIKE :q OR coalesce(i.order_ref,'') ILIKE :q)");
            args.put("q", "%" + f.q().trim() + "%");
        }
        String base = " FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id";
        long total = jdbc.sql("SELECT count(*)" + base + where).params(args).query(Long.class).single();
        Map<String, Object> sums = jdbc.sql("""
                SELECT coalesce(sum(i.total), 0) AS total,
                       coalesce(sum(i.total - i.paid_total - i.credited_total - i.written_off_total)
                                FILTER (WHERE i.status IN ('ISSUED','PART_PAID')), 0) AS balance
                """ + base + where).params(args).query().singleRow();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        String order = switch (f.sort() == null ? "" : f.sort()) {
            case "due" -> " ORDER BY i.due_date NULLS LAST, i.invoice_no";
            case "amount" -> " ORDER BY i.total DESC";
            case "balance" -> " ORDER BY (i.total - i.paid_total - i.credited_total - i.written_off_total) DESC";
            default -> " ORDER BY coalesce(i.issued_at, i.created_at) DESC, i.id DESC";
        };
        List<InvoiceRow> items = jdbc.sql(ROW + base + where + order + " LIMIT :limit OFFSET :offset")
                .params(args).query(InvoiceRow.class).list();
        return new InvoiceList(items, page == null ? 0 : page, PageResult.limit(size), total,
                (BigDecimal) sums.get("total"), (BigDecimal) sums.get("balance"));
    }

    public Map<String, Object> invoiceStats() {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'DRAFT') AS drafts,
                       coalesce(sum(total) FILTER (WHERE status = 'DRAFT'), 0) AS drafts_value,
                       count(*) FILTER (WHERE status IN ('ISSUED','PART_PAID')) AS open,
                       coalesce(sum(total - paid_total - credited_total - written_off_total) FILTER (WHERE status IN ('ISSUED','PART_PAID')), 0) AS open_value,
                       count(*) FILTER (WHERE status IN ('ISSUED','PART_PAID') AND due_date < :today) AS overdue,
                       coalesce(sum(total - paid_total - credited_total - written_off_total) FILTER (WHERE status IN ('ISSUED','PART_PAID') AND due_date < :today), 0) AS overdue_value,
                       count(*) FILTER (WHERE status = 'PAID' AND issued_at >= date_trunc('month', now())) AS paid_this_month,
                       count(*) FILTER (WHERE evat_status = 'FAILED') AS evat_failed
                FROM billing.invoices
                """).param("today", clock.today()).query().singleRow();
    }

    public InvoiceDetail invoice(UUID id) {
        InvoiceRow row = jdbc.sql(ROW + " FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id WHERE i.id = :id")
                .param("today", clock.today()).param("id", id).query(InvoiceRow.class).optional()
                .orElseThrow(() -> NotFoundException.of("Invoice", id));
        Map<String, Object> extra = jdbc.sql("""
                SELECT i.subtotal, i.tax_total, i.notes, i.billing_policy, i.group_key, i.valid_until, i.verify_token,
                       i.evat_reference, i.evat_signature, i.evat_signed_at, i.evat_error, i.issued_name, i.issued_at,
                       i.created_name, i.created_at, i.related_invoice_id, r.invoice_no AS related_invoice_no,
                       i.billing_run_id, br.run_no AS billing_run_no, i.posted_entry_id, i.cogs_entry_id
                FROM billing.invoices i LEFT JOIN billing.invoices r ON r.id = i.related_invoice_id
                LEFT JOIN billing.billing_runs br ON br.id = i.billing_run_id WHERE i.id = :id
                """).param("id", id).query().singleRow();
        List<Map<String, Object>> lines = jdbc.sql("""
                SELECT l.line_no, l.sku, l.description, l.quantity, l.uom, l.tonnes, l.unit_price, l.net_amount, l.tax_code,
                       l.tax_amount, l.line_total, l.revenue_account, l.source_ref, l.order_ref, l.delivery_date,
                       l.billable_item_id, b.vehicle, b.weighbridge_ticket, b.net_kg, b.source_type = 'LOADING_SLIP' AS truck
                FROM billing.invoice_lines l LEFT JOIN billing.billable_items b ON b.id = l.billable_item_id
                WHERE l.invoice_id = :id ORDER BY l.line_no
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> taxes = jdbc.sql("""
                SELECT component, rate, base, amount FROM billing.invoice_taxes WHERE invoice_id = :id
                ORDER BY CASE component WHEN 'NHIL' THEN 1 WHEN 'GETFund' THEN 2 WHEN 'COVID-19' THEN 3 ELSE 4 END
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> allocations = jdbc.sql("""
                SELECT a.id, a.kind, a.amount, a.created_at, r.id AS receipt_id, r.receipt_no, r.method, r.received_at
                FROM receivables.allocations a LEFT JOIN receivables.receipts r ON r.id = a.receipt_id
                WHERE a.invoice_id = :id ORDER BY a.created_at DESC, a.id DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> credits = jdbc.sql("""
                SELECT id, cn_no, kind, total, reason, status, requested_name, requested_at, decided_name, decided_at
                FROM receivables.credit_notes WHERE invoice_id = :id ORDER BY requested_at DESC, id DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> writeOffs = jdbc.sql("""
                SELECT id, write_off_no, amount, reason, status, requested_name, created_at FROM receivables.write_offs
                WHERE invoice_id = :id ORDER BY created_at DESC, id DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> journals = jdbc.sql("""
                SELECT id, entry_no, entry_date, source_type, memo, total FROM ledger.journal_entries
                WHERE source_id = :id OR source_id IN (SELECT id FROM receivables.credit_notes WHERE invoice_id = :id)
                   OR source_id IN (SELECT id FROM receivables.write_offs WHERE invoice_id = :id)
                ORDER BY created_at DESC, id DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> docs = jdbc.sql("""
                SELECT id, doc_type, doc_no, version, sha256, created_at FROM documents.documents WHERE subject_id = :id ORDER BY version DESC
                """).param("id", id).query().listOfRows();
        List<Map<String, Object>> timeline = jdbc.sql("""
                SELECT at, actor_name, action, after_state::text AS detail FROM platform.audit_log
                WHERE entity_type = 'invoice' AND entity_id = :id ORDER BY id
                """).param("id", id.toString()).query().listOfRows();
        return new InvoiceDetail(row, extra, lines, taxes, allocations, credits, writeOffs, journals, docs, timeline);
    }

    static final String ROW = """
            SELECT i.id, i.invoice_no, i.kind, i.status, i.customer_id, c.code AS customer_code, c.name AS customer_name,
                   c.account_type, i.bill_date, i.invoice_date, i.due_date, i.total, i.paid_total, i.credited_total,
                   i.written_off_total, i.total - i.paid_total - i.credited_total - i.written_off_total AS balance,
                   CASE WHEN i.status IN ('ISSUED','PART_PAID') AND i.due_date < :today THEN :today - i.due_date ELSE 0 END AS days_overdue,
                   i.order_ref, i.evat_status, i.document_id,
                   (SELECT count(*) FROM billing.invoice_lines l WHERE l.invoice_id = i.id) AS line_count,
                   i.created_at, i.issued_at""";

    public record ItemView(UUID id, String sourceModule, String sourceType, String sourceRef, int lineNo,
                           LocalDate deliveryDate, UUID customerId, String customerName, String customerCode,
                           String accountType, String orderRef, String sku, String productName, BigDecimal quantity,
                           String uom, BigDecimal tonnes, BigDecimal estimatedTotal, String priceError, String status,
                           UUID invoiceId, String invoiceNo, String vehicle, String weighbridgeTicket,
                           OffsetDateTime receivedAt) {
    }

    public record InvoiceRow(UUID id, String invoiceNo, String kind, String status, UUID customerId, String customerCode,
                             String customerName, String accountType, LocalDate billDate, LocalDate invoiceDate,
                             LocalDate dueDate, BigDecimal total, BigDecimal paidTotal, BigDecimal creditedTotal,
                             BigDecimal writtenOffTotal, BigDecimal balance, int daysOverdue, String orderRef,
                             String evatStatus, UUID documentId, long lineCount, OffsetDateTime createdAt,
                             OffsetDateTime issuedAt) {
    }

    public record InvoiceFilter(String status, String kind, UUID customerId, LocalDate from, LocalDate to, Boolean overdue,
                                UUID runId, String q, String sort) {
    }

    public record InvoiceDetail(InvoiceRow invoice, Map<String, Object> details, List<Map<String, Object>> lines,
                                List<Map<String, Object>> taxes, List<Map<String, Object>> allocations,
                                List<Map<String, Object>> creditNotes, List<Map<String, Object>> writeOffs,
                                List<Map<String, Object>> journals, List<Map<String, Object>> documents,
                                List<Map<String, Object>> timeline) {
    }

    /** A page of invoices plus the total and open balance of everything the filter matches. */
    public record InvoiceList(List<InvoiceRow> items, int page, int size, long total, BigDecimal sumTotal,
                              BigDecimal sumBalance) {
    }
}
