package com.pms.finance.billing.internal;

import com.pms.finance.billing.internal.BillingQueries.InvoiceDetail;
import com.pms.finance.billing.internal.BillingQueries.InvoiceFilter;
import com.pms.finance.billing.internal.BillingQueries.InvoiceList;
import com.pms.finance.billing.internal.BillingQueries.ItemView;
import com.pms.finance.billing.internal.BillingRunService.RunPreview;
import com.pms.finance.billing.internal.BillingRunService.RunResult;
import com.pms.finance.billing.internal.BillingRunService.RunScope;
import com.pms.finance.billing.internal.BillingRunService.RunSummary;
import com.pms.finance.billing.internal.InvoiceService.DebitNoteInput;
import com.pms.finance.billing.internal.InvoiceService.IssueOutcome;
import com.pms.finance.billing.internal.InvoiceService.Issued;
import com.pms.finance.billing.internal.InvoiceService.ProformaInput;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Billing")
@RestController
@RequestMapping("/api/v1/billing")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class BillingController {

    private final BillingQueries queries;
    private final BillingRunService runs;
    private final InvoiceService invoices;
    private final InvoiceDocuments documents;
    private final TransactionTemplate tx;

    public BillingController(BillingQueries queries, BillingRunService runs, InvoiceService invoices,
                             InvoiceDocuments documents, PlatformTransactionManager transactions) {
        this.queries = queries;
        this.runs = runs;
        this.invoices = invoices;
        this.documents = documents;
        this.tx = new TransactionTemplate(transactions);
    }

    /* ---------------------------------------------------------------- unbilled items */

    @GetMapping("/items")
    public PageResult<ItemView> items(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) UUID customerId,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                      @RequestParam(required = false) String q,
                                      @RequestParam(required = false) Boolean priceErrors,
                                      @RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer size) {
        return queries.items(status, customerId, from, to, q, priceErrors, page, size);
    }

    @GetMapping("/items/summary")
    public Map<String, Object> itemSummary() {
        return queries.itemSummary();
    }

    /* ---------------------------------------------------------------- billing runs */

    @PostMapping("/runs/preview")
    @PreAuthorize("hasAuthority('PERM_BILLING_RUN')")
    public RunPreview preview(@RequestBody RunScope scope) {
        return runs.preview(scope);
    }

    @PostMapping("/runs")
    @PreAuthorize("hasAuthority('PERM_BILLING_RUN')")
    public RunResult run(@RequestBody RunScope scope) {
        return runs.run(scope);
    }

    @GetMapping("/runs")
    public List<RunSummary> runList() {
        return runs.runs();
    }

    @GetMapping("/runs/{id}")
    public Map<String, Object> runDetail(@PathVariable UUID id) {
        return runs.runDetail(id);
    }

    /* ---------------------------------------------------------------- invoices */

    @GetMapping("/invoices")
    public InvoiceList invoices(@RequestParam(required = false) String status,
                                @RequestParam(required = false) String kind,
                                @RequestParam(required = false) UUID customerId,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                @RequestParam(required = false) Boolean overdue,
                                @RequestParam(required = false) UUID runId,
                                @RequestParam(required = false) String q,
                                @RequestParam(required = false) String sort,
                                @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size) {
        return queries.invoices(new InvoiceFilter(status, kind, customerId, from, to, overdue, runId, q, sort), page, size);
    }

    @GetMapping("/invoices/stats")
    public Map<String, Object> stats() {
        return queries.invoiceStats();
    }

    @GetMapping("/invoices/{id}")
    public InvoiceDetail invoice(@PathVariable UUID id) {
        return queries.invoice(id);
    }

    @PostMapping("/invoices/{id}/issue")
    @PreAuthorize("hasAuthority('PERM_INVOICE_ISSUE')")
    public Issued issue(@PathVariable UUID id) {
        return invoices.issue(id);
    }

    /** Invoices a dispatched truck whose invoice failed when it was weighed out; the gate holds it until then. */
    @PostMapping("/deliveries/{slipNo}/invoice")
    @PreAuthorize("hasAuthority('PERM_INVOICE_ISSUE')")
    public com.pms.finance.billing.BillingApi.IntakeResult invoiceDispatch(@PathVariable String slipNo) {
        return invoices.invoiceDispatch(slipNo);
    }

    @PostMapping("/invoices/issue")
    @PreAuthorize("hasAuthority('PERM_INVOICE_ISSUE')")
    public List<IssueOutcome> issueMany(@RequestBody Map<String, List<UUID>> body) {
        return invoices.issueMany(body.getOrDefault("invoiceIds", List.of()), tx);
    }

    @PostMapping("/invoices/{id}/discard")
    @PreAuthorize("hasAuthority('PERM_BILLING_RUN')")
    public void discard(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        invoices.discard(id, body.get("reason"));
    }

    @PostMapping("/invoices/{id}/render")
    @PreAuthorize("hasAuthority('PERM_INVOICE_ISSUE')")
    public Map<String, Object> render(@PathVariable UUID id) {
        documents.process(id);
        return Map.of("documentId", String.valueOf(queries.invoice(id).invoice().documentId()));
    }

    /* ---------------------------------------------------------------- debit notes, pro-formas */

    @PostMapping("/debit-notes")
    @PreAuthorize("hasAuthority('PERM_DEBIT_NOTE_CREATE')")
    public InvoiceDetail debitNote(@RequestBody DebitNoteInput in) {
        return queries.invoice(invoices.createDebitNote(in));
    }

    @PostMapping("/proformas")
    @PreAuthorize("hasAuthority('PERM_PROFORMA_CREATE')")
    public InvoiceDetail proforma(@RequestBody ProformaInput in) {
        return queries.invoice(invoices.createProforma(in));
    }

    @PostMapping("/proformas/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_PROFORMA_CREATE')")
    public void cancelProforma(@PathVariable UUID id) {
        invoices.cancelProforma(id);
    }
}
