// The purchase order as a stored PDF with a check code: printed once when issued, the same file every time after, reprinted on a design change.
package com.pms.finance.procurement.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class PurchaseDocuments implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {

    static final String TYPE = "PURCHASE_ORDER";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK);

    private final JdbcClient jdbc;
    private final DocumentsApi documents;

    PurchaseDocuments(JdbcClient jdbc, DocumentsApi documents) {
        this.jdbc = jdbc;
        this.documents = documents;
    }

    @Transactional(readOnly = true)
    Optional<DocumentsApi.StoredDocument> latest(UUID orderId) {
        return documents.latest(TYPE, orderId);
    }

    @Transactional(readOnly = true)
    byte[] pdf(UUID orderId) {
        return documents.content(latest(orderId).orElseThrow(() -> new BusinessRuleException("NOT_ISSUED", "This order has not been issued yet.")).id());
    }

    @Transactional
    DocumentsApi.StoredDocument print(UUID orderId) {
        return render(orderId, false);
    }

    @Override
    public boolean supports(String docType) {
        return TYPE.equals(docType);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> status(String docType, UUID subjectId) {
        return jdbc.sql("SELECT status FROM procurement.orders WHERE id = :id").param("id", subjectId).query(String.class).optional()
                .map(s -> PurchaseRules.words(PurchaseRules.ORDER_WORDS, s));
    }

    @Override
    public boolean reprints(String docType) {
        return supports(docType);
    }

    @Override
    @Transactional
    public void reprint(String docType, UUID subjectId) {
        render(subjectId, true);
    }

    private DocumentsApi.StoredDocument render(UUID orderId, boolean reprint) {
        Map<String, Object> o = jdbc.sql("""
                SELECT o.po_no, o.currency, o.subtotal, o.vat_rate, o.vat_amount, o.total, o.delivery_site, o.deliver_by, o.incoterm, o.payment_terms_days,
                       o.advance_pct, o.terms, o.created_at::date AS order_date, s.name, s.tin, s.address, s.email, r.req_no
                FROM procurement.orders o JOIN payables.suppliers s ON s.id = o.supplier_id JOIN procurement.requisitions r ON r.id = o.requisition_id
                WHERE o.id = :id
                """).param("id", orderId).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Purchase order", orderId));
        List<Map<String, Object>> lines = new ArrayList<>();
        jdbc.sql("SELECT line_no, description, quantity, unit, unit_price, net FROM procurement.order_lines WHERE order_id = :id ORDER BY line_no")
                .param("id", orderId).query().listOfRows().forEach(l -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("lineNo", l.get("line_no"));
                    m.put("description", l.get("description"));
                    m.put("quantity", Amounts.quantityText((BigDecimal) l.get("quantity")));
                    m.put("unit", l.get("unit"));
                    m.put("unitPrice", Amounts.moneyText((BigDecimal) l.get("unit_price")));
                    m.put("net", Amounts.moneyText((BigDecimal) l.get("net")));
                    lines.add(m);
                });
        String poNo = (String) o.get("po_no");
        Map<String, Object> supplier = new HashMap<>();
        supplier.put("name", o.get("name"));
        supplier.put("tin", o.get("tin"));
        supplier.put("address", o.get("address"));
        supplier.put("email", o.get("email"));
        BigDecimal vatRate = (BigDecimal) o.get("vat_rate");
        BigDecimal advance = (BigDecimal) o.get("advance_pct");
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Purchase order");
        model.put("poNo", poNo);
        model.put("supplier", supplier);
        model.put("orderDate", DAY.format(((java.sql.Date) o.get("order_date")).toLocalDate()));
        model.put("deliverBy", DAY.format(((java.sql.Date) o.get("deliver_by")).toLocalDate()));
        model.put("deliverySite", o.get("delivery_site"));
        model.put("incoterm", o.get("incoterm"));
        model.put("paymentTerms", o.get("payment_terms_days") + " days");
        model.put("requisitionNo", o.get("req_no"));
        model.put("lines", lines);
        model.put("terms", o.get("terms"));
        model.put("advance", advance.signum() > 0 ? Amounts.quantityText(advance) + "% advance, as agreed. Advances are not paid through the system yet." : null);
        model.put("subtotal", Amounts.moneyText((BigDecimal) o.get("subtotal")));
        model.put("vatRate", vatRate.signum() > 0 ? "VAT and levies " + Amounts.quantityText(vatRate) + "%" : null);
        model.put("vat", Amounts.moneyText((BigDecimal) o.get("vat_amount")));
        model.put("total", Amounts.moneyText((BigDecimal) o.get("total")));
        model.put("currency", o.get("currency"));
        Optional<DocumentsApi.StoredDocument> previous = documents.latest(TYPE, orderId);
        String token = previous.map(DocumentsApi.StoredDocument::verifyToken).orElseGet(Ids::newToken);
        LocalDate date = ((java.sql.Date) o.get("order_date")).toLocalDate();
        return documents.render(new DocumentsApi.RenderRequest(TYPE, orderId, poNo, "purchase-order", model, token, null,
                new DocumentsApi.Verification(TYPE, poNo, date, (String) o.get("name"), (BigDecimal) o.get("total"), (String) o.get("currency")),
                reprint && previous.isPresent()));
    }
}
