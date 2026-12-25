package com.pms.finance.banking.internal;

import com.pms.finance.banking.internal.BankingService.BankAccountInput;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Banking")
@RestController
@RequestMapping("/api/v1/banking")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class BankingController {

    private final BankingService service;
    private final SupplierPaymentMatching outgoing;
    private final BankReconciliationReview review;

    public BankingController(BankingService service, SupplierPaymentMatching outgoing, BankReconciliationReview review) {
        this.service = service;
        this.outgoing = outgoing;
        this.review = review;
    }

    @GetMapping("/accounts")
    public List<Map<String, Object>> accounts() {
        return service.accounts();
    }

    @PostMapping("/accounts")
    @PreAuthorize("hasAuthority('PERM_LEDGER_ADMIN') or hasAuthority('PERM_SETTINGS_EDIT')")
    public Map<String, Object> saveAccount(@RequestBody BankAccountInput in) {
        return service.saveAccount(in);
    }

    @PostMapping(path = "/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public Map<String, Object> importStatement(@RequestParam UUID bankAccountId, @RequestPart("file") MultipartFile file,
                                               @RequestParam Map<String, String> params) throws IOException {
        Map<String, String> mapping = new java.util.HashMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith("map.") && v != null && !v.isBlank()) {
                mapping.put(k.substring(4), v);
            }
        });
        return service.importStatement(bankAccountId, file.getOriginalFilename(), file.getBytes(), mapping);
    }

    @GetMapping("/imports")
    public List<Map<String, Object>> imports(@RequestParam(required = false) UUID bankAccountId) {
        return service.imports(bankAccountId);
    }

    /** Sends a reconciled statement to the finance manager for review. */
    @PostMapping("/imports/{id}/review")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public Map<String, Object> sendForReview(@PathVariable UUID id) {
        return review.submit(id);
    }

    @GetMapping("/lines")
    public PageResult<Map<String, Object>> lines(@RequestParam(required = false) UUID importId,
                                                 @RequestParam(required = false) UUID bankAccountId,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String direction,
                                                 @RequestParam(required = false) String q,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        return service.lines(importId, bankAccountId, status, direction, q, page, size);
    }

    @GetMapping("/lines/{id}/outgoing-payments")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public List<com.pms.finance.payables.PayablesApi.PaidOut> outgoingPayments(@PathVariable UUID id) {
        return outgoing.candidates(id);
    }

    @GetMapping("/unpresented")
    public List<Map<String, Object>> unpresented(@RequestParam(required = false) UUID bankAccountId) {
        return outgoing.unpresented(bankAccountId);
    }

    public record MatchOutInput(List<SupplierPaymentMatching.PaymentRef> payments) { }

    @PostMapping("/lines/{id}/match-out")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public Map<String, Object> matchOut(@PathVariable UUID id, @RequestBody MatchOutInput input) {
        return outgoing.confirm(id, input.payments());
    }

    @PostMapping("/lines/{id}/confirm")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public Map<String, Object> confirm(@PathVariable UUID id, @RequestBody(required = false) ConfirmInput in) {
        return service.confirm(id, in == null ? null : in.customerId(), in == null ? null : in.invoiceId());
    }

    @PostMapping("/lines/confirm-suggested")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public Map<String, Object> confirmSuggested(@RequestBody Map<String, Object> body) {
        UUID importId = body.get("importId") == null ? null : UUID.fromString(String.valueOf(body.get("importId")));
        int min = body.get("minConfidence") == null ? 85 : Integer.parseInt(String.valueOf(body.get("minConfidence")));
        return service.confirmSuggested(importId, min);
    }

    @PostMapping("/lines/{id}/ignore")
    @PreAuthorize("hasAuthority('PERM_BANK_RECONCILE')")
    public void ignore(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        service.ignore(id, body.get("reason"));
    }

    public record ConfirmInput(UUID customerId, UUID invoiceId) {
    }
}
