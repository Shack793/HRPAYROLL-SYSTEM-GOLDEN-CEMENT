package com.pms.finance.receivables.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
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
    private final Rebates rebates;

    private final ReceiptFiles files;

    public ReceivablesController(ReceiptService receipts, CorrectionsService corrections, ReceivablesQueries queries,
                                 ReceivablesDocuments documents, FinanceClock clock, Rebates rebates, ReceiptFiles files) {
        this.files = files;
        this.rebates = rebates;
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
        Map<String, Object> out = new java.util.LinkedHashMap<>(queries.receiptDetail(id));
        out.put("files", files.list(id));
        return out;
    }

    /** The customer's withholding (or VAT) certificate for this receipt: optional, a PDF or photo up to 3 MB. */
    @PostMapping(value = "/receipts/{id}/files", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public Map<String, Object> attachReceiptFile(@PathVariable UUID id, @RequestParam(defaultValue = "WHT_CERTIFICATE") String kind,
                                                 @org.springframework.web.bind.annotation.RequestPart("file") org.springframework.web.multipart.MultipartFile file)
            throws java.io.IOException {
        return files.add(id, kind, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/receipts/{id}/files/{fileId}")
    public org.springframework.http.ResponseEntity<byte[]> receiptFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        Map<String, Object> f = files.file(id, fileId);
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType((String) f.get("content_type")))
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.inline().filename((String) f.get("file_name"), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff")
                .body((byte[]) f.get("content"));
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/receipts/{id}/files/{fileId}")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public void removeReceiptFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        files.remove(id, fileId);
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

    // Applying credit on account is the cash allocation desk's (allocation module): it keeps money held for loading trucks.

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
        if ("RETURN".equals(in.kind())) {
            return Map.of("id", corrections.requestReturn(in.invoiceId(), in.sku(), in.quantity(), in.reason()));
        }
        return Map.of("id", corrections.requestCreditNote(in.invoiceId(), in.kind(), in.amount(), in.reason()));
    }

    /* ---------------------------------------------------------------- volume rebates */

    @GetMapping("/rebate-agreements")
    public List<Map<String, Object>> rebateAgreements() {
        return rebates.agreements();
    }

    @PostMapping("/rebate-agreements")
    @PreAuthorize("hasAuthority('PERM_REBATES_MANAGE')")
    public Map<String, Object> createRebateAgreement(@RequestBody Rebates.AgreementInput in) {
        return rebates.create(in);
    }

    @PostMapping("/rebate-agreements/{id}/end")
    @PreAuthorize("hasAuthority('PERM_REBATES_MANAGE')")
    public Map<String, Object> endRebateAgreement(@PathVariable UUID id) {
        return rebates.end(id);
    }

    @GetMapping("/rebates")
    public List<Map<String, Object>> rebates(@RequestParam(required = false) String status) {
        return rebates.rebates(status);
    }

    @PostMapping("/rebates/work-out")
    @PreAuthorize("hasAuthority('PERM_REBATES_MANAGE') or hasAuthority('PERM_CREDIT_NOTE_REQUEST')")
    public Map<String, Object> workOutRebates(@RequestBody WorkOutInput in) {
        java.time.YearMonth month;
        try {
            month = java.time.YearMonth.parse(in == null || in.month() == null ? "" : in.month());
        } catch (java.time.format.DateTimeParseException e) {
            throw new com.pms.finance.platform.error.BusinessRuleException("BAD_MONTH", "Choose the month, like 2026-11.");
        }
        return Map.of("due", rebates.workOut(month));
    }

    @PostMapping("/rebates/{id}/raise")
    @PreAuthorize("hasAuthority('PERM_CREDIT_NOTE_REQUEST')")
    public Map<String, Object> raiseRebate(@PathVariable UUID id) {
        return Map.of("id", rebates.raise(id));
    }

    public record WorkOutInput(String month) {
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

    /** {@code kind}: PARTIAL (amount), FULL, VOID, or RETURN (sku and quantity of undamaged cement back in the store). */
    public record CreditNoteInput(UUID invoiceId, String kind, BigDecimal amount, String reason, String sku, BigDecimal quantity) {
    }

    public record WriteOffInput(UUID invoiceId, BigDecimal amount, String reason) {
    }

    public record RefundInput(UUID customerId, BigDecimal amount, String method, String payeeName, String payeeAccount,
                              String reason) {
    }
}
