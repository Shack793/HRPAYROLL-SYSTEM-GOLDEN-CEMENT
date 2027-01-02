package com.pms.finance.reporting.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.payables.VouchersApi;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.receivables.StatementsApi;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.weighbridge.WeighbridgeDocuments;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The files a report window shows that aren't stored documents: uploads kept with a record (a supplier's invoice
 * scan, a proof of payment, a certificate) and documents drawn when they're opened (a weighbridge ticket, a
 * statement, a payment voucher). Each comes back with its name and type, ready to show or download.
 */
@Service
class RecordFiles {

    record File(String name, String contentType, byte[] bytes) {
    }

    private final JdbcClient jdbc;
    private final WeighbridgeDocuments tickets;
    private final LoadingApi loading;
    private final DocumentsApi documents;
    private final StatementsApi statements;
    private final VouchersApi vouchers;
    private final ReportsService reports;
    private final ReportPdfs pdfs;
    private final org.springframework.beans.factory.ObjectProvider<DocumentsApi.Reprinter> reprinters;

    RecordFiles(JdbcClient jdbc, WeighbridgeDocuments tickets, LoadingApi loading, DocumentsApi documents, StatementsApi statements,
                VouchersApi vouchers, ReportsService reports, ReportPdfs pdfs,
                org.springframework.beans.factory.ObjectProvider<DocumentsApi.Reprinter> reprinters) {
        this.reprinters = reprinters;
        this.jdbc = jdbc;
        this.tickets = tickets;
        this.loading = loading;
        this.documents = documents;
        this.statements = statements;
        this.vouchers = vouchers;
        this.reports = reports;
        this.pdfs = pdfs;
    }

    File open(String source, String id, LocalDate from, LocalDate to) {
        try {
            return switch (source) {
                case "ticket" -> {
                    UUID t = UUID.fromString(id);
                    String no = jdbc.sql("SELECT ticket_no FROM weighbridge.tickets WHERE id = :id").param("id", t).query(String.class).optional()
                            .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
                    yield new File("Weighbridge ticket " + no + ".pdf", "application/pdf", tickets.ticketPdf(t));
                }
                case "doc" -> {
                    // A document that was never printed (older invoices, receipts and credit notes): drawn now, kept, then shown.
                    int tilde = id.indexOf('~');
                    if (tilde < 0) {
                        throw new BusinessRuleException("BAD_REFERENCE", "That isn't a document reference.");
                    }
                    String type = id.substring(0, tilde);
                    UUID subject = UUID.fromString(id.substring(tilde + 1));
                    java.util.Optional<DocumentsApi.StoredDocument> doc = documents.latest(type, subject);
                    if (doc.isEmpty()) {
                        reprinters.orderedStream().filter(r -> r.reprints(type)).findFirst().ifPresent(r -> r.reprint(type, subject));
                        doc = documents.latest(type, subject);
                    }
                    DocumentsApi.StoredDocument d = doc.orElseThrow(() -> NotFoundException.of("Document", id));
                    yield new File(d.docNo() + ".pdf", "application/pdf", documents.content(d.id()));
                }
                case "slip" -> {
                    UUID doc = loading.slipDocument(UUID.fromString(id));
                    yield new File(docName(doc, "Loading slip") + ".pdf", "application/pdf", documents.content(doc));
                }
                case "statement" -> {
                    UUID c = UUID.fromString(id);
                    String code = jdbc.sql("SELECT code FROM customers.customers WHERE id = :id").param("id", c).query(String.class).optional()
                            .orElseThrow(() -> NotFoundException.of("Customer", id));
                    yield new File("Statement " + code + ".pdf", "application/pdf", statements.statementPdf(c, from, to));
                }
                case "supplier-statement" -> {
                    UUID s = UUID.fromString(id);
                    ReportsService.Report r = reports.run("supplier-statement", from, to, null, s);
                    yield new File("Supplier statement.pdf", "application/pdf", pdfs.pdf(r, from, to, null));
                }
                case "voucher", "voucher-pack" -> {
                    int tilde = id.indexOf('~');
                    if (tilde < 0) {
                        throw new BusinessRuleException("BAD_REFERENCE", "That isn't a voucher reference.");
                    }
                    VouchersApi.Voucher v = vouchers.forRun(UUID.fromString(id.substring(0, tilde)), UUID.fromString(id.substring(tilde + 1)));
                    yield "voucher".equals(source) ? new File(v.voucherNo() + ".pdf", "application/pdf", vouchers.pdf(v))
                            : new File(v.voucherNo() + " pack.pdf", "application/pdf", vouchers.pack(v));
                }
                case "advance-voucher" -> {
                    VouchersApi.Voucher v = vouchers.forAdvance(UUID.fromString(id));
                    yield new File(v.voucherNo() + ".pdf", "application/pdf", vouchers.pdf(v));
                }
                case "bill-file" -> upload("SELECT file_name AS name, content_type AS type, content AS bytes FROM payables.bill_files WHERE id = :id", id);
                case "supplier-file" -> upload("SELECT file_name AS name, content_type AS type, content AS bytes FROM payables.supplier_files WHERE id = :id", id);
                case "procurement-file" -> upload("SELECT file_name AS name, content_type AS type, data AS bytes FROM procurement.files WHERE id = :id", id);
                case "notice-file" -> upload("SELECT filename AS name, content_type AS type, bytes FROM sales.payment_notice_files WHERE id = :id", id);
                case "receipt-file" -> upload("SELECT file_name AS name, content_type AS type, content AS bytes FROM receivables.receipt_files WHERE id = :id", id);
                case "exemption" -> upload("SELECT file_name AS name, content_type AS type, content AS bytes FROM pricing.wht_exemptions WHERE id = :id", id);
                case "ticket-photo" -> upload("SELECT file_name AS name, content_type AS type, bytes FROM weighbridge.ticket_photos WHERE ticket_id = :id ORDER BY created_at LIMIT 1", id);
                default -> throw new BusinessRuleException("BAD_REFERENCE", "There's no file source called " + source + ".");
            };
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("BAD_REFERENCE", "That isn't a file reference.");
        }
    }

    private File upload(String sql, String id) {
        Map<String, Object> f = jdbc.sql(sql).param("id", UUID.fromString(id)).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("File", id));
        byte[] bytes = (byte[]) f.get("bytes");
        if (bytes == null) {
            throw NotFoundException.of("File", id);
        }
        String type = f.get("type") == null ? "application/octet-stream" : String.valueOf(f.get("type"));
        return new File(String.valueOf(f.get("name")), type, bytes);
    }

    private String docName(UUID doc, String fallback) {
        return jdbc.sql("SELECT doc_no FROM documents.documents WHERE id = :id").param("id", doc).query(String.class).optional()
                .map(n -> fallback + " " + n).orElse(fallback);
    }
}
