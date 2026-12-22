package com.pms.finance.receivables.internal;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.receivables.internal.ReceiptService.Receipt;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Receipt and credit-note PDFs, rendered after the posting commits; statements rendered on demand. */
@Component
public class ReceivablesDocuments implements DocumentsApi.StatusSource, DocumentsApi.Reprinter, com.pms.finance.receivables.StatementsApi {

    private final JdbcClient jdbc;
    private final ReceiptService receipts;
    private final ReceivablesQueries queries;
    private final CustomersApi customers;
    private final DocumentsApi documents;
    private final FinanceProperties properties;
    private final com.pms.finance.platform.Json json;

    public ReceivablesDocuments(JdbcClient jdbc, ReceiptService receipts, ReceivablesQueries queries,
                                CustomersApi customers, DocumentsApi documents, FinanceProperties properties,
                                com.pms.finance.platform.Json json) {
        this.jdbc = jdbc;
        this.receipts = receipts;
        this.queries = queries;
        this.customers = customers;
        this.documents = documents;
        this.properties = properties;
        this.json = json;
    }

    private LocalDate toDate(Object ts) {
        java.time.ZoneId zone = java.time.ZoneId.of(properties.timeZone());
        if (ts instanceof java.sql.Timestamp t) {
            return t.toInstant().atZone(zone).toLocalDate();
        }
        if (ts instanceof java.time.OffsetDateTime o) {
            return o.atZoneSameInstant(zone).toLocalDate();
        }
        return LocalDate.now(zone);
    }

    @ApplicationModuleListener
    void onReceipt(ReceivablesEvents.ReceiptPosted e) {
        if (com.pms.finance.platform.SeedFlag.active()) {
            return;
        }
        renderReceipt(e.receiptId());
    }

    @ApplicationModuleListener
    void onCreditNote(ReceivablesEvents.CreditNoteApproved e) {
        if (com.pms.finance.platform.SeedFlag.active()) {
            return;
        }
        renderCreditNote(e.creditNoteId());
    }

    @Transactional
    public DocumentsApi.StoredDocument renderReceipt(UUID receiptId) {
        return renderReceipt(receiptId, false);
    }

    /** The receipt PDF; {@code fresh} prints it again as a new version (a new design) and points the receipt at it. */
    @Transactional
    public DocumentsApi.StoredDocument renderReceipt(UUID receiptId, boolean fresh) {
        Receipt r = receipts.receipt(receiptId);
        CustomerView c = customers.get(r.customerId());
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Official receipt");
        model.put("receipt", r);
        model.put("customer", c);
        model.put("currency", properties.baseCurrency());
        model.put("allocations", jdbc.sql("""
                SELECT i.invoice_no, i.invoice_date, i.order_ref, a.amount,
                       (SELECT sum(l.tonnes) FROM billing.invoice_lines l WHERE l.invoice_id = i.id) AS tonnes
                FROM receivables.allocations a
                JOIN billing.invoices i ON i.id = a.invoice_id WHERE a.receipt_id = :id ORDER BY i.invoice_date
                """).param("id", receiptId).query().listOfRows());
        model.put("unapplied", r.settledAmount().subtract(r.applied()));
        LocalDate date = r.receivedAt().atZoneSameInstant(java.time.ZoneId.of(properties.timeZone())).toLocalDate();
        model.put("receiptDate", date);
        DocumentsApi.StoredDocument doc = documents.render(new DocumentsApi.RenderRequest("RECEIPT", receiptId, r.receiptNo(),
                "receipt", model, r.verifyToken(), c.id(),
                new DocumentsApi.Verification("RECEIPT", r.receiptNo(), date, c.name(), r.settledAmount(), properties.baseCurrency()),
                fresh));
        jdbc.sql("UPDATE receivables.receipts SET document_id = :d WHERE id = :id" + (fresh ? "" : " AND document_id IS NULL"))
                .param("d", doc.id()).param("id", receiptId).update();
        return doc;
    }

    @Transactional
    public DocumentsApi.StoredDocument renderCreditNote(UUID creditNoteId) {
        return renderCreditNote(creditNoteId, false);
    }

    @Transactional
    public DocumentsApi.StoredDocument renderCreditNote(UUID creditNoteId, boolean fresh) {
        Map<String, Object> cn = jdbc.sql("""
                SELECT n.id, n.cn_no, n.kind, n.net_amount, n.tax_amount, n.total, n.tax_split::text AS tax_split, n.reason,
                       n.decided_at, n.decided_name, n.verify_token, n.customer_id, i.invoice_no, i.invoice_date, n.to_account,
                       n.return_description, n.return_quantity, n.return_uom, r.period_start, r.period_end, r.tonnes AS rebate_tonnes,
                       r.rate AS rebate_rate
                FROM receivables.credit_notes n LEFT JOIN billing.invoices i ON i.id = n.invoice_id
                LEFT JOIN receivables.rebates r ON r.id = n.rebate_id WHERE n.id = :id
                """).param("id", creditNoteId).query().singleRow();
        CustomerView c = customers.get((UUID) cn.get("customer_id"));
        Map<String, Object> model = new HashMap<>();
        model.put("title", switch (String.valueOf(cn.get("kind"))) {
            case "VOID" -> "Credit note (void)";
            case "RETURN" -> "Credit note (goods returned)";
            case "REBATE" -> "Credit note (volume rebate)";
            default -> "Credit note";
        });
        BigDecimal toAccount = (BigDecimal) cn.get("to_account");
        if (toAccount != null && toAccount.signum() > 0) {
            model.put("toAccount", toAccount);
            model.put("fromInvoice", ((BigDecimal) cn.get("total")).subtract(toAccount));
        }
        if (cn.get("return_quantity") != null) {
            BigDecimal q = (BigDecimal) cn.get("return_quantity");
            model.put("returned", com.pms.finance.platform.Amounts.quantityText(q) + ("BAG".equals(cn.get("return_uom")) ? " bags of " : " t of ")
                    + cn.get("return_description"));
        }
        if (cn.get("period_start") != null) {
            model.put("rebatePeriod", Rebates.periodLabel(Rebates.day(cn.get("period_start")), Rebates.day(cn.get("period_end"))));
            model.put("rebateBasis", com.pms.finance.platform.Amounts.quantityText((BigDecimal) cn.get("rebate_tonnes")) + " t at GHS "
                    + com.pms.finance.platform.Amounts.moneyText((BigDecimal) cn.get("rebate_rate")) + " a tonne");
        }
        model.put("cn", cn);
        model.put("customer", c);
        model.put("currency", properties.baseCurrency());
        model.put("taxes", json.readList((String) cn.get("tax_split")));
        LocalDate date = toDate(cn.get("decided_at"));
        model.put("cnDate", date);
        DocumentsApi.StoredDocument doc = documents.render(new DocumentsApi.RenderRequest("CREDIT_NOTE", creditNoteId,
                (String) cn.get("cn_no"), "credit-note", model, (String) cn.get("verify_token"), c.id(),
                new DocumentsApi.Verification("CREDIT_NOTE", (String) cn.get("cn_no"), date, c.name(), (BigDecimal) cn.get("total"),
                        properties.baseCurrency()), fresh));
        jdbc.sql("UPDATE receivables.credit_notes SET document_id = :d WHERE id = :id" + (fresh ? "" : " AND document_id IS NULL"))
                .param("d", doc.id()).param("id", creditNoteId).update();
        return doc;
    }

    @Override
    public Object statement(UUID customerId, LocalDate from, LocalDate to) {
        return queries.statement(customerId, from, to);
    }

    @Override
    public byte[] statementPdf(UUID customerId, LocalDate from, LocalDate to) {
        ReceivablesQueries.Statement s = queries.statement(customerId, from, to);
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Statement of account");
        model.put("s", s);
        model.put("currency", properties.baseCurrency());
        return documents.preview("statement", model, null);
    }

    @Override
    public boolean supports(String docType) {
        return List.of("RECEIPT", "CREDIT_NOTE").contains(docType);
    }

    @Override
    public boolean reprints(String docType) {
        return supports(docType);
    }

    @Override
    @Transactional
    public void reprint(String docType, UUID subjectId) {
        if ("RECEIPT".equals(docType)) {
            renderReceipt(subjectId, true);
        } else {
            renderCreditNote(subjectId, true);
        }
    }

    @Override
    public Optional<String> status(String docType, UUID subjectId) {
        String table = "RECEIPT".equals(docType) ? "receivables.receipts" : "receivables.credit_notes";
        return jdbc.sql("SELECT status FROM " + table + " WHERE id = :id").param("id", subjectId).query(String.class).optional();
    }
}
