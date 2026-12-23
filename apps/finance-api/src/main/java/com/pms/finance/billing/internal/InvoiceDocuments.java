package com.pms.finance.billing.internal;

import com.pms.finance.billing.BillingApi.InvoiceSnapshot;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * After an invoice is issued (and committed): sign it with GRA E-VAT when that is switched on, then
 * render its PDF. Runs asynchronously from the event publication registry, so a failure is retried
 * and never undoes the issue. A job picks up anything left behind.
 */
@Component
public class InvoiceDocuments implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {

    private static final Logger log = LoggerFactory.getLogger(InvoiceDocuments.class);

    private final JdbcClient jdbc;
    private final InvoiceService invoices;
    private final CustomersApi customers;
    private final DocumentsApi documents;
    private final EvatService evat;
    private final SettingsService settings;
    private final FinanceProperties properties;
    private final com.pms.finance.pricing.PricingApi pricing;

    public InvoiceDocuments(JdbcClient jdbc, InvoiceService invoices, CustomersApi customers, DocumentsApi documents,
                            EvatService evat, SettingsService settings, FinanceProperties properties,
                            com.pms.finance.pricing.PricingApi pricing) {
        this.jdbc = jdbc;
        this.pricing = pricing;
        this.invoices = invoices;
        this.customers = customers;
        this.documents = documents;
        this.evat = evat;
        this.settings = settings;
        this.properties = properties;
    }

    @ApplicationModuleListener
    void onIssued(BillingEvents.InvoiceIssued event) {
        if (com.pms.finance.platform.SeedFlag.active()) {
            return;
        }
        process(event.invoiceId());
    }

    @ApplicationModuleListener
    void onProforma(BillingEvents.ProformaCreated event) {
        render(event.invoiceId());
    }

    /** Signs (when needed) and renders. Safe to call repeatedly. */
    @Transactional
    public void process(UUID invoiceId) {
        Map<String, Object> row = jdbc.sql("SELECT evat_status, document_id FROM billing.invoices WHERE id = :id FOR UPDATE")
                .param("id", invoiceId).query().singleRow();
        String status = (String) row.get("evat_status");
        if ("PENDING".equals(status) || "FAILED".equals(status)) {
            try {
                InvoiceSnapshot s = invoices.snapshot(invoiceId);
                CustomerView c = customers.get(s.header().customerId());
                Map<String, BigDecimal> levies = new LinkedHashMap<>();
                s.taxes().forEach(t -> levies.put(t.component(), t.amount()));
                EvatService.Result r = evat.sign(new EvatService.Invoice(settings.text(SettingKey.COMPANY_TIN),
                        s.header().invoiceNo(), s.header().invoiceDate(), c.tin(), c.name(), s.header().subtotal(), levies,
                        s.header().total(), s.lines().stream().map(l -> new EvatService.EvatLine(l.description(), l.quantity(),
                        l.uom(), l.unitPrice(), l.net())).toList()));
                jdbc.sql("""
                        UPDATE billing.invoices SET evat_status = 'SIGNED', evat_reference = :ref, evat_signature = :sig,
                          evat_qr = :qr, evat_signed_at = now(), evat_error = NULL WHERE id = :id
                        """).param("ref", r.reference()).param("sig", r.signature()).param("qr", r.qrText())
                        .param("id", invoiceId).update();
                status = "SIGNED";
            } catch (RuntimeException e) {
                log.warn("E-VAT signing failed for invoice {}: {}", invoiceId, e.getMessage());
                jdbc.sql("UPDATE billing.invoices SET evat_status = 'FAILED', evat_error = :e WHERE id = :id")
                        .param("e", e.getMessage()).param("id", invoiceId).update();
                return;
            }
        }
        if (row.get("document_id") == null) {
            render(invoiceId);
        }
    }

    /** Renders the invoice, debit note or pro-forma PDF and links it to the invoice. */
    @Transactional
    public DocumentsApi.StoredDocument render(UUID invoiceId) {
        return render(invoiceId, false);
    }

    /** {@code fresh} prints it again as a new version (a new design); E-VAT is never signed again here. */
    @Transactional
    public DocumentsApi.StoredDocument render(UUID invoiceId, boolean fresh) {
        InvoiceSnapshot s = invoices.snapshot(invoiceId);
        Map<String, Object> extra = jdbc.sql("""
                SELECT verify_token, valid_until, evat_status, evat_reference, evat_signature, evat_qr, issued_name, bill_date
                FROM billing.invoices WHERE id = :id
                """).param("id", invoiceId).query().singleRow();
        CustomerView c = customers.get(s.header().customerId());
        String kind = s.header().kind();
        String docType = switch (kind) {
            case "DEBIT_NOTE" -> "DEBIT_NOTE";
            case "PROFORMA" -> "PROFORMA";
            default -> "INVOICE";
        };
        Map<String, Object> model = new HashMap<>();
        model.put("title", switch (kind) {
            case "DEBIT_NOTE" -> "Debit note";
            case "PROFORMA" -> "Pro-forma invoice";
            default -> "Tax invoice";
        });
        model.put("invoice", s.header());
        model.put("orderRef", s.orderRef());
        model.put("notes", s.notes());
        model.put("lines", s.lines());
        model.put("taxes", s.taxes());
        model.put("customer", c);
        model.put("validUntil", extra.get("valid_until") instanceof java.sql.Date d ? d.toLocalDate() : null);
        model.put("issuedBy", issuedBy((String) extra.get("issued_name")));
        model.put("currency", properties.baseCurrency());
        model.put("tonnes", s.lines().stream().map(l -> l.tonnes() == null ? BigDecimal.ZERO : l.tonnes())
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        model.put("weighbridge", weighbridge(invoiceId));
        // While Golden Cement's withholding exemption is valid, a customer who withholds tax is told not to.
        LocalDate exemptOn = s.header().invoiceDate() != null ? s.header().invoiceDate() : LocalDate.now();
        if (c.whtAgent() && !"PROFORMA".equals(kind)) {
            pricing.whtExemption(exemptOn).ifPresent(x -> model.put("whtExemption",
                    "Golden Cement Ghana Ltd is exempt from withholding tax (certificate " + x.certificateNo() + ", valid until "
                            + x.validTo().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))
                            + "). Please pay the full amount, with no tax withheld."));
        }
        if ("SIGNED".equals(extra.get("evat_status"))) {
            model.put("evatReference", extra.get("evat_reference"));
            model.put("evatSignature", extra.get("evat_signature"));
            model.put("sandbox", String.valueOf(extra.get("evat_reference")).startsWith("SANDBOX"));
        }
        String token = (String) extra.get("verify_token");
        LocalDate docDate = s.header().invoiceDate();
        DocumentsApi.StoredDocument doc = documents.render(new DocumentsApi.RenderRequest(docType, invoiceId,
                s.header().invoiceNo(), "invoice", model, token, c.id(),
                new DocumentsApi.Verification(docType, s.header().invoiceNo(), docDate, c.name(), s.header().total(),
                        properties.baseCurrency()), fresh));
        jdbc.sql("UPDATE billing.invoices SET document_id = :d WHERE id = :id").param("d", doc.id()).param("id", invoiceId).update();
        return doc;
    }

    /** Who issued it, as printed: a person by name; the plant's own software as issued at dispatch. */
    static String issuedBy(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return name.matches("(?i).*(-service|software)") ? "Plant system, at dispatch" : name;
    }

    /** Anything issued more than two minutes ago without a document or with a failed signature. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 60_000)
    @SchedulerLock(name = "billing.documents.catch-up")
    public void catchUp() {
        if (com.pms.finance.platform.SeedFlag.active()) {
            return;
        }
        List<UUID> pending = jdbc.sql("""
                SELECT id FROM billing.invoices
                WHERE status NOT IN ('DRAFT','DISCARDED') AND invoice_no IS NOT NULL AND issued_at < now() - interval '2 minutes'
                  AND issued_at > now() - interval '3 days'
                  AND (document_id IS NULL OR evat_status IN ('PENDING','FAILED'))
                ORDER BY issued_at LIMIT 50
                """).query(UUID.class).list();
        for (UUID id : pending) {
            try {
                process(id);
            } catch (RuntimeException e) {
                log.warn("Could not finish documents for invoice {}: {}", id, e.getMessage());
            }
        }
    }

    @Override
    public boolean supports(String docType) {
        return List.of("INVOICE", "DEBIT_NOTE", "PROFORMA").contains(docType);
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

    @Override
    public Optional<String> status(String docType, UUID subjectId) {
        return jdbc.sql("SELECT status FROM billing.invoices WHERE id = :id").param("id", subjectId).query(String.class).optional();
    }

    /**
     * What the weighbridge recorded for each truck billed on the invoice, by its loading slip: "Truck GT 8812-21 · ticket
     * WB-123 · cement 35,000 kg net", or "not weighed" for a truck that left at its planned weight.
     */
    private Map<String, String> weighbridge(UUID invoiceId) {
        java.text.NumberFormat f = java.text.NumberFormat.getIntegerInstance(java.util.Locale.UK);
        Map<String, String> out = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (b.source_ref) b.source_ref, b.vehicle, b.weighbridge_ticket, b.net_kg
                FROM billing.invoice_lines l JOIN billing.billable_items b ON b.id = l.billable_item_id
                WHERE l.invoice_id = :id AND b.source_type = 'LOADING_SLIP' AND l.tonnes IS NOT NULL
                ORDER BY b.source_ref, l.line_no
                """).param("id", invoiceId).query().listOfRows().forEach(r -> {
            StringBuilder t = new StringBuilder();
            if (r.get("vehicle") != null) t.append("Truck ").append(r.get("vehicle")).append(" · ");
            if (r.get("net_kg") instanceof BigDecimal net) {
                if (r.get("weighbridge_ticket") != null) t.append("weighbridge ticket ").append(r.get("weighbridge_ticket")).append(" · ");
                t.append("cement ").append(f.format(net)).append(" kg net");
            } else {
                t.append("not weighed");
            }
            out.put((String) r.get("source_ref"), t.toString());
        });
        return out;
    }
}
