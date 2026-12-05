package com.pms.finance.receivables.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.receivables.ReceivablesApi.Allocation;
import com.pms.finance.receivables.ReceivablesApi.ReceiptResult;
import com.pms.finance.receivables.ReceivablesApi.RecordReceipt;
import com.pms.finance.receivables.internal.ReceivablesQueries.ReceiptList;
import com.pms.finance.receivables.internal.ReceivablesQueries.Statement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Receivables")
@RestController
@RequestMapping("/api/v1/receivables")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class ReceivablesController {

    private final ReceiptService receipts;
    private final CorrectionsService corrections;
    private final ReceivablesQueries queries;
    private final ReceivablesDocuments documents;
    private final FinanceClock clock;

    public ReceivablesController(ReceiptService receipts, CorrectionsService corrections, ReceivablesQueries queries,
                                 ReceivablesDocuments documents, FinanceClock clock) {
        this.receipts = receipts;
        this.corrections = corrections;
        this.queries = queries;
        this.documents = documents;
        this.clock = clock;
    }

    /* ---------------------------------------------------------------- receipts */

    @GetMapping("/receipts")
    public ReceiptList receipts(@RequestParam(required = false) UUID customerId,
                                @RequestParam(required = false) String method,
                                @RequestParam(required = false) String status,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                @RequestParam(required = false) String q,
                                @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size) {
        return queries.receipts(customerId, method, status, from, to, q, page, size);
    }

    @GetMapping("/receipts/summary")
    public Map<String, Object> receiptSummary() {
        return queries.receiptSummary();
    }

    @GetMapping("/receipts/{id}")
    public Map<String, Object> receipt(@PathVariable UUID id) {
        return queries.receiptDetail(id);
    }

    @PostMapping("/receipts")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public ReceiptResult record(@RequestBody RecordReceipt in) {
        return receipts.recordReceipt(in);
    }

    @PostMapping("/receipts/{id}/reverse")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD') or hasAuthority('PERM_RECEIPTS_REVERSE')")
    public ApprovalsApi.Ticket reverse(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return receipts.requestReversal(id, body.get("reason"));
    }

    @PostMapping("/receipts/{id}/render")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public Map<String, Object> renderReceipt(@PathVariable UUID id) {
        return Map.of("documentId", documents.renderReceipt(id).id());
    }

    /* ---------------------------------------------------------------- customer credit and statements */

    @GetMapping("/customers/{customerId}/open-items")
    public Map<String, Object> openItems(@PathVariable UUID customerId) {
        return queries.openItems(customerId);
    }

    @PostMapping("/customers/{customerId}/apply-credit")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> applyCredit(@PathVariable UUID customerId, @RequestBody(required = false) ApplyInput in) {
        BigDecimal applied = receipts.applyDeposits(customerId, in == null ? null : in.allocations());
        return Map.of("applied", applied, "credit", receipts.depositBalance(customerId));
    }

    @GetMapping("/customers/{customerId}/statement")
    public Statement statement(@PathVariable UUID customerId,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate t = to != null ? to : clock.today();
        return queries.statement(customerId, from != null ? from : t.minusMonths(3).withDayOfMonth(1), t);
    }

    @GetMapping("/customers/{customerId}/statement.pdf")
    public ResponseEntity<byte[]> statementPdf(@PathVariable UUID customerId,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate t = to != null ? to : clock.today();
        LocalDate f = from != null ? from : t.minusMonths(3).withDayOfMonth(1);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("statement-" + f + "-" + t + ".pdf").build().toString())
                .body(documents.statementPdf(customerId, f, t));
    }

    @GetMapping("/customers/{customerId}/ageing")
    public Map<String, BigDecimal> ageing(@PathVariable UUID customerId) {
        return queries.ageing(customerId, clock.today());
    }

    /* ---------------------------------------------------------------- corrections */

    @GetMapping("/credit-notes")
    public PageResult<Map<String, Object>> creditNotes(@RequestParam(required = false) String status,
                                                       @RequestParam(required = false) UUID customerId,
                                                       @RequestParam(required = false) Integer page,
                                                       @RequestParam(required = false) Integer size) {
        return queries.creditNotes(status, customerId, page, size);
    }

    @PostMapping("/credit-notes")
    @PreAuthorize("hasAuthority('PERM_CREDIT_NOTE_REQUEST')")
    public Map<String, Object> requestCreditNote(@RequestBody CreditNoteInput in) {
        return Map.of("id", corrections.requestCreditNote(in.invoiceId(), in.kind(), in.amount(), in.reason()));
    }

    @GetMapping("/write-offs")
    public PageResult<Map<String, Object>> writeOffs(@RequestParam(required = false) String status,
                                                     @RequestParam(required = false) UUID customerId,
                                                     @RequestParam(required = false) Integer page,
                                                     @RequestParam(required = false) Integer size) {
        return queries.writeOffs(status, customerId, page, size);
    }

    @PostMapping("/write-offs")
    @PreAuthorize("hasAuthority('PERM_WRITE_OFF_REQUEST')")
    public Map<String, Object> requestWriteOff(@RequestBody WriteOffInput in) {
        return Map.of("id", corrections.requestWriteOff(in.invoiceId(), in.amount(), in.reason()));
    }

    @GetMapping("/refunds")
    public PageResult<Map<String, Object>> refunds(@RequestParam(required = false) String status,
                                                   @RequestParam(required = false) UUID customerId,
                                                   @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        return queries.refunds(status, customerId, page, size);
    }

    @PostMapping("/refunds")
    @PreAuthorize("hasAuthority('PERM_REFUND_REQUEST')")
    public Map<String, Object> requestRefund(@RequestBody RefundInput in) {
        return Map.of("id", corrections.requestRefund(in.customerId(), in.amount(), in.method(), in.payeeName(),
                in.payeeAccount(), in.reason()));
    }

    /** For use when the Payments module is not connected: record that finance paid the refund itself. */
    @PostMapping("/refunds/{id}/mark-paid")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public void markRefundPaid(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        receipts.confirmRefundPayout(id, body.get("payoutRef"), body.get("method"), OffsetDateTime.now(clock.zone()));
    }

    public record ApplyInput(List<Allocation> allocations) {
    }

    public record CreditNoteInput(UUID invoiceId, String kind, BigDecimal amount, String reason) {
    }

    public record WriteOffInput(UUID invoiceId, BigDecimal amount, String reason) {
    }

    public record RefundInput(UUID customerId, BigDecimal amount, String method, String payeeName, String payeeAccount,
                              String reason) {
    }
}
