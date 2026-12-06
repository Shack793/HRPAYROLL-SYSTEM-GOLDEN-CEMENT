package com.pms.finance.portal.internal;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.StatementsApi;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Service
public class PortalService {

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final ReceivablesApi receivables;
    private final StatementsApi statements;
    private final DocumentsApi documents;
    private final AuditService audit;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final com.pms.finance.creditcontrol.CreditControlApi creditControl;

    public PortalService(JdbcClient jdbc, CustomersApi customers, ReceivablesApi receivables, StatementsApi statements,
                         DocumentsApi documents, AuditService audit, FinanceClock clock, FinanceProperties properties, com.pms.finance.creditcontrol.CreditControlApi creditControl) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.receivables = receivables;
        this.statements = statements;
        this.documents = documents;
        this.audit = audit;
        this.clock = clock;
        this.properties = properties;
        this.creditControl=creditControl;
    }

    public Object statement(UUID customerId, java.time.LocalDate from, java.time.LocalDate to) {
        return statements.statement(customerId, from, to);
    }

    public byte[] statementPdf(UUID customerId, java.time.LocalDate from, java.time.LocalDate to) {
        return statements.statementPdf(customerId, from, to);
    }

    /** A stored document of this customer's, or not found (never another customer's). */
    public NamedPdf documentFor(UUID customerId, UUID documentId) {
        Map<String, Object> d = jdbc.sql("SELECT customer_id, doc_no FROM documents.documents WHERE id = :id").param("id", documentId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Document", documentId));
        if (!customerId.equals(d.get("customer_id"))) {
            throw NotFoundException.of("Document", documentId);
        }
        return new NamedPdf(d.get("doc_no") + ".pdf", documents.content(documentId));
    }

    public record NamedPdf(String fileName, byte[] content) {
    }


    public Map<String, Object> summary(UUID customerId) {
        CustomersApi.CustomerView c = customers.get(customerId);
        LocalDate today = clock.today();
        Map<String, Object> bal = new LinkedHashMap<>(jdbc.sql("""
                SELECT coalesce(sum(b), 0) AS owed, coalesce(sum(b) FILTER (WHERE due_date < :today), 0) AS overdue,
                       count(*) AS open_invoices, min(due_date) FILTER (WHERE due_date >= :today) AS next_due
                FROM (SELECT total - paid_total - credited_total - written_off_total AS b, due_date FROM billing.invoices
                      WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID')) x
                """).param("c", customerId).param("today", today).query().singleRow());
        BigDecimal credit = receivables.depositBalance(customerId);
        bal.put("credit", credit);
        bal.put("creditLimit", c.creditLimit());
        var position=creditControl.position(customerId);
        bal.put("available",position.available());
        bal.put("reserved",position.reserved());
        bal.put("exposure",position.exposure());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", Map.of("id", c.id(), "code", c.code(), "name", c.name(), "accountType", c.accountType(),
                "termsDays", c.termsDays()));
        out.put("balances", bal);
        out.put("recentInvoices", invoices(customerId, null).stream().limit(6).toList());
        out.put("recentReceipts", receipts(customerId).stream().limit(6).toList());
        out.put("monthly", jdbc.sql("""
                SELECT to_char(invoice_date, 'YYYY-MM') AS month, sum(total) AS billed,
                       sum((SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l WHERE l.invoice_id = i.id)) AS tonnes
                FROM billing.invoices i WHERE customer_id = :c AND kind = 'INVOICE' AND status NOT IN ('DRAFT','DISCARDED','VOID')
                  AND invoice_date >= :since GROUP BY 1 ORDER BY 1
                """).param("c", customerId).param("since", today.minusMonths(5).withDayOfMonth(1)).query().listOfRows());
        return out;
    }

    /**
     * The distributor's own account at a glance: what they owe by age, twelve months of billing and payments,
     * how quickly they usually pay, and their latest invoices and payments. Internal notes and holds stay out.
     */
    public Map<String, Object> overview(UUID customerId) {
        LocalDate today = clock.today();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ageing", jdbc.sql("""
                SELECT coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current, coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d1_30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d31_60, coalesce(sum(b) FILTER (WHERE d > 60), 0) AS d61_plus,
                       coalesce(max(d), 0) AS oldest_days
                FROM (SELECT total - paid_total - credited_total - written_off_total AS b, CAST(:today AS date) - due_date AS d
                      FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID')) x
                """).param("c", customerId).param("today", today).query().singleRow());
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
                """).param("c", customerId).param("today", today).query().listOfRows());
        out.put("averageDaysToPay", jdbc.sql("""
                SELECT round(sum(a.amount * ((r.received_at AT TIME ZONE 'Africa/Accra')::date - i.invoice_date)) / nullif(sum(a.amount), 0), 1)
                FROM receivables.allocations a JOIN receivables.receipts r ON r.id = a.receipt_id JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.customer_id = :c AND a.kind = 'RECEIPT' AND a.reversed_at IS NULL AND r.received_at > now() - interval '365 days'
                """).param("c", customerId).query(BigDecimal.class).optional().orElse(null));
        out.put("timeline", jdbc.sql("""
                (SELECT 'INVOICE' AS type, issued_at AS at, invoice_no AS ref, total AS amount, status AS detail, id, document_id AS doc
                 FROM billing.invoices WHERE customer_id = :c AND issued_at IS NOT NULL AND invoice_no IS NOT NULL ORDER BY issued_at DESC LIMIT 15)
                UNION ALL
                (SELECT 'RECEIPT', received_at, receipt_no, settled_amount, CASE WHEN status = 'REVERSED' THEN 'reversed' ELSE replace(lower(method), '_', ' ') END, id, document_id
                 FROM receivables.receipts WHERE customer_id = :c AND status IN ('POSTED','REVERSED') ORDER BY created_at DESC, id DESC LIMIT 15)
                UNION ALL
                (SELECT 'APPLIED', created_at, batch_no, amount, CASE WHEN undone_at IS NULL THEN invoices || CASE WHEN invoices = 1 THEN ' invoice' ELSE ' invoices' END ELSE 'withdrawn' END, id, document_id
                 FROM receivables.allocation_batches WHERE customer_id = :c ORDER BY created_at DESC LIMIT 15)
                ORDER BY at DESC LIMIT 20
                """).param("c", customerId).query().listOfRows());
        return out;
    }

    public List<Map<String, Object>> invoices(UUID customerId, String status) {
        return jdbc.sql("""
                SELECT id, invoice_no, kind, invoice_date, due_date, valid_until, total, paid_total + credited_total + written_off_total AS settled,
                       total - paid_total - credited_total - written_off_total AS balance, status, order_ref, document_id,
                       (SELECT sum(l.tonnes) FROM billing.invoice_lines l WHERE l.invoice_id = i.id) AS tonnes,
                       (SELECT count(DISTINCT b.source_ref) FROM billing.invoice_lines l JOIN billing.billable_items b ON b.id = l.billable_item_id
                         WHERE l.invoice_id = i.id AND b.source_type = 'LOADING_SLIP') AS trucks,
                       (SELECT count(DISTINCT b.source_ref) FROM billing.invoice_lines l JOIN billing.billable_items b ON b.id = l.billable_item_id
                         WHERE l.invoice_id = i.id AND b.source_type = 'LOADING_SLIP' AND b.net_kg IS NOT NULL) AS weighed_trucks
                FROM billing.invoices i WHERE customer_id = :c AND invoice_no IS NOT NULL AND status NOT IN ('DRAFT','DISCARDED')
                  AND (CAST(:s AS text) IS NULL OR status = :s OR (:s = 'OPEN' AND status IN ('ISSUED','PART_PAID')))
                ORDER BY coalesce(issued_at,created_at) DESC, id DESC LIMIT 500
                """).param("c", customerId).param("s", status).query().listOfRows();
    }

    public Map<String, Object> invoice(UUID customerId, UUID invoiceId) {
        Map<String, Object> inv = jdbc.sql("""
                SELECT id, invoice_no, kind, invoice_date, due_date, subtotal, tax_total, total,
                       total - paid_total - credited_total - written_off_total AS balance, status, order_ref, document_id, evat_reference
                FROM billing.invoices WHERE id = :id AND customer_id = :c AND invoice_no IS NOT NULL
                """).param("id", invoiceId).param("c", customerId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Invoice", invoiceId));
        Map<String, Object> out = new LinkedHashMap<>(inv);
        out.put("lines", jdbc.sql("""
                SELECT l.description, l.quantity, l.uom, l.tonnes, l.unit_price, l.net_amount, l.tax_amount, l.line_total, l.source_ref,
                       l.delivery_date, b.vehicle, b.weighbridge_ticket, b.net_kg, b.source_type = 'LOADING_SLIP' AS truck
                FROM billing.invoice_lines l LEFT JOIN billing.billable_items b ON b.id = l.billable_item_id
                WHERE l.invoice_id = :id ORDER BY l.line_no
                """).param("id", invoiceId).query().listOfRows());
        out.put("taxes", jdbc.sql("SELECT component, rate, amount FROM billing.invoice_taxes WHERE invoice_id = :id").param("id", invoiceId)
                .query().listOfRows());
        out.put("payments", jdbc.sql("""
                SELECT r.receipt_no, r.received_at, r.method, a.amount FROM receivables.allocations a
                LEFT JOIN receivables.receipts r ON r.id = a.receipt_id WHERE a.invoice_id = :id AND a.reversed_at IS NULL ORDER BY a.created_at DESC, a.id DESC
                """).param("id", invoiceId).query().listOfRows());
        return out;
    }

    public List<Map<String, Object>> receipts(UUID customerId) {
        return jdbc.sql("""
                SELECT r.id, r.receipt_no, r.received_at, r.method, r.amount, r.wht_amount, r.vat_withheld_amount, r.settled_amount, r.reference,
                       r.status, r.document_id,
                       (SELECT string_agg(i.invoice_no, ', ' ORDER BY i.invoice_date, i.invoice_no) FROM receivables.allocations a
                          JOIN billing.invoices i ON i.id = a.invoice_id WHERE a.receipt_id = r.id AND a.reversed_at IS NULL) AS paid_for,
                       (SELECT sum(l.tonnes) FROM receivables.allocations a JOIN billing.invoice_lines l ON l.invoice_id = a.invoice_id
                          WHERE a.receipt_id = r.id AND a.reversed_at IS NULL) AS tonnes
                FROM receivables.receipts r WHERE r.customer_id = :c ORDER BY r.created_at DESC, r.id DESC LIMIT 500
                """).param("c", customerId).query().listOfRows();
    }

    /* ---------------------------------------------------------------- read-only links */

    @Transactional
    public Map<String, Object> createLink(UUID customerId, String sentTo, Integer days) {
        customers.get(customerId);
        String secret = Ids.newSecret();
        CurrentUser u = CurrentUserProvider.current();
        UUID id = Ids.newId();
        int valid = days == null || days <= 0 ? 30 : Math.min(days, 180);
        jdbc.sql("""
                INSERT INTO portal.access_links (id, customer_id, token_hash, token_prefix, sent_to, expires_at, created_by, created_name)
                VALUES (:id, :c, :hash, :prefix, :to, now() + make_interval(days => :d), :by, :name)
                """).param("id", id).param("c", customerId).param("hash", Ids.sha256Hex(secret)).param("prefix", secret.substring(0, 8))
                .param("to", sentTo).param("d", valid).param("by", u.id()).param("name", u.label()).update();
        audit.record("portal.link_created", "customer", customerId, null, Map.of("sentTo", String.valueOf(sentTo), "days", valid));
        return Map.of("id", id, "url", properties.publicBaseUrl() + "/account/" + secret, "expiresInDays", valid,
                "note", "This link is shown once. Anyone with it can read this distributor's account.");
    }

    public List<Map<String, Object>> links(UUID customerId) {
        return jdbc.sql("""
                SELECT id, token_prefix, sent_to, created_name, created_at, expires_at, revoked_at, last_opened_at, open_count
                FROM portal.access_links WHERE customer_id = :c ORDER BY created_at DESC
                """).param("c", customerId).query().listOfRows();
    }

    @Transactional
    public void revokeLink(UUID customerId, UUID linkId) {
        jdbc.sql("UPDATE portal.access_links SET revoked_at = now() WHERE id = :id AND customer_id = :c AND revoked_at IS NULL")
                .param("id", linkId).param("c", customerId).update();
        audit.record("portal.link_revoked", "customer", customerId, null, Map.of("link", linkId.toString()));
    }

    /** The customer a link opens, recording the visit. */
    @Transactional
    public UUID customerForLink(String token) {
        if (token == null || !token.matches("[a-f0-9]{64}")) {
            throw new NotFoundException("This link");
        }
        UUID customer = jdbc.sql("""
                UPDATE portal.access_links SET last_opened_at = now(), open_count = open_count + 1
                WHERE token_hash = :h AND revoked_at IS NULL AND expires_at > now() RETURNING customer_id
                """).param("h", Ids.sha256Hex(token)).query(UUID.class).optional()
                .orElseThrow(() -> new BusinessRuleException("LINK_EXPIRED", "This link has expired or was withdrawn. Ask finance for a new one."));
        return customer;
    }

    /* ---------------------------------------------------------------- endpoints */

    static UUID me() {
        UUID id = CurrentUserProvider.current().customerId();
        if (id == null) {
            throw new BusinessRuleException("NO_CUSTOMER", "Your sign-in is not linked to a distributor account. Contact the finance office.");
        }
        return id;
    }

    /** The account's money (invoices, receipts, statement): the distributor's owner only, never the retailers they add. */
    @Tag(name = "Distributor portal")
    @RestController
    @PreAuthorize("hasAuthority('PERM_PORTAL_ACCOUNT')")
    static class PortalController {

        private final PortalService s;
        private final FinanceClock clock;

        PortalController(PortalService s, FinanceClock clock) {
            this.s = s;
            this.clock = clock;
        }

        @GetMapping("/api/v1/portal/summary")
        public Map<String, Object> summary() {
            return s.summary(me());
        }

        @GetMapping("/api/v1/portal/overview")
        public Map<String, Object> overview() {
            return s.overview(me());
        }

        @GetMapping("/api/v1/portal/invoices")
        public List<Map<String, Object>> invoices(@RequestParam(required = false) String status) {
            return s.invoices(me(), status);
        }

        @GetMapping("/api/v1/portal/invoices/{id}")
        public Map<String, Object> invoice(@PathVariable UUID id) {
            return s.invoice(me(), id);
        }

        @GetMapping("/api/v1/portal/receipts")
        public List<Map<String, Object>> receipts() {
            return s.receipts(me());
        }

        @GetMapping("/api/v1/portal/statement")
        public Object statement(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            LocalDate t = to != null ? to : clock.today();
            return s.statement(me(), from != null ? from : t.minusMonths(3).withDayOfMonth(1), t);
        }

        @GetMapping("/api/v1/portal/statement.pdf")
        public ResponseEntity<byte[]> statementPdf(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            LocalDate t = to != null ? to : clock.today();
            return pdf("statement.pdf", s.statementPdf(me(), from != null ? from : t.minusMonths(3).withDayOfMonth(1), t));
        }

        @GetMapping("/api/v1/portal/documents/{documentId}")
        public ResponseEntity<byte[]> document(@PathVariable UUID documentId) {
            NamedPdf d = s.documentFor(me(), documentId);
            return pdf(d.fileName(), d.content());
        }
    }

    @Tag(name = "Distributor portal")
    @RestController
    static class AccessLinkController {

        private final PortalService s;
        private final FinanceClock clock;

        AccessLinkController(PortalService s, FinanceClock clock) {
            this.s = s;
            this.clock = clock;
        }

        @PostMapping("/api/v1/customers/{id}/portal-links")
        @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
        public Map<String, Object> create(@PathVariable UUID id, @RequestBody(required = false) Map<String, Object> body) {
            return s.createLink(id, body == null ? null : (String) body.get("sentTo"),
                    body == null || body.get("days") == null ? null : Integer.parseInt(String.valueOf(body.get("days"))));
        }

        @GetMapping("/api/v1/customers/{id}/portal-links")
        @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
        public List<Map<String, Object>> list(@PathVariable UUID id) {
            return s.links(id);
        }

        @PostMapping("/api/v1/customers/{id}/portal-links/{linkId}/revoke")
        @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
        public void revoke(@PathVariable UUID id, @PathVariable UUID linkId) {
            s.revokeLink(id, linkId);
        }

        @GetMapping("/api/v1/public/account/{token}/summary")
        public Map<String, Object> summary(@PathVariable String token) {
            return s.summary(s.customerForLink(token));
        }

        @GetMapping("/api/v1/public/account/{token}/invoices")
        public List<Map<String, Object>> invoices(@PathVariable String token) {
            return s.invoices(s.customerForLink(token), null);
        }

        @GetMapping("/api/v1/public/account/{token}/statement")
        public Object statement(@PathVariable String token) {
            LocalDate t = clock.today();
            return s.statement(s.customerForLink(token), t.minusMonths(3).withDayOfMonth(1), t);
        }

        @GetMapping("/api/v1/public/account/{token}/documents/{documentId}")
        public ResponseEntity<byte[]> document(@PathVariable String token, @PathVariable UUID documentId) {
            NamedPdf d = s.documentFor(s.customerForLink(token), documentId);
            return pdf(d.fileName(), d.content());
        }
    }

    static ResponseEntity<byte[]> pdf(String name, byte[] body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString()).body(body);
    }
}
