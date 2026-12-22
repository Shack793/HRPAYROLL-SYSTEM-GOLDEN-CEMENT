package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.payables.PayablesApi.GoodsReceived;
import com.pms.finance.payables.internal.PayablesService.BillInput;
import com.pms.finance.payables.internal.PayablesService.RunInput;
import com.pms.finance.payables.internal.PayablesService.SupplierInput;
import com.pms.finance.payables.PayablesApi.SubLedgerTie;
import com.pms.finance.payables.internal.PayablesAccruals.PpvCloseInput;
import com.pms.finance.payables.internal.PayablesAccruals.ReturnInput;
import com.pms.finance.payables.internal.PayablesService.ReleaseInput;
import com.pms.finance.payables.internal.SupplierCredits.AdvanceInput;
import com.pms.finance.payables.internal.SupplierCredits.CreditInput;
import com.pms.finance.platform.FinanceClock;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Payables")
@RestController
@RequestMapping("/api/v1/payables")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class PayablesController {

    private final PayablesService service;
    private final SupplierCredits credits;
    private final PayablesAccruals accruals;
    private final FinanceClock clock;

    public PayablesController(PayablesService service, SupplierCredits credits, PayablesAccruals accruals, FinanceClock clock) {
        this.service = service;
        this.credits = credits;
        this.accruals = accruals;
        this.clock = clock;
    }

    @GetMapping("/suppliers")
    public List<Map<String, Object>> suppliers(@RequestParam(required = false) String q) {
        return service.suppliers(q);
    }

    @GetMapping("/suppliers/{id}")
    public Map<String, Object> supplier(@PathVariable UUID id) {
        return service.supplierProfile(id);
    }

    /** The withholding exemption certificate: a PDF or photo up to 3 MB. Finance manager only. */
    @PostMapping(value = "/suppliers/{id}/wht-certificate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_PAYABLES_MANAGE')")
    public Map<String, Object> addWhtCertificate(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        return service.addWhtCertificate(id, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/suppliers/{id}/wht-certificate/{fileId}")
    public ResponseEntity<byte[]> whtCertificate(@PathVariable UUID id, @PathVariable UUID fileId) {
        Map<String, Object> f = service.whtCertificate(id, fileId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) f.get("content_type")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename((String) f.get("file_name")).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff")
                .body((byte[]) f.get("content"));
    }

    @PostMapping("/suppliers")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT') or hasAuthority('PERM_PAYABLES_MANAGE')")
    public Map<String, Object> createSupplier(@RequestBody SupplierInput in) {
        return service.saveSupplier(null, in);
    }

    @PatchMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT') or hasAuthority('PERM_PAYABLES_MANAGE')")
    public Map<String, Object> updateSupplier(@PathVariable UUID id, @RequestBody SupplierInput in) {
        return service.saveSupplier(id, in);
    }

    @GetMapping("/goods-received")
    public List<Map<String, Object>> goodsReceived(@RequestParam(required = false) UUID supplierId) {
        return service.goodsReceived(supplierId);
    }

    @PostMapping("/goods-received")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> receive(@RequestBody GoodsReceived in) {
        return Map.of("id", service.receiveGoods(in));
    }

    @GetMapping("/bills")
    public List<Map<String, Object>> bills(@RequestParam(required = false) String status,
                                           @RequestParam(required = false) UUID supplierId,
                                           @RequestParam(required = false) Boolean due) {
        return service.bills(status, supplierId, due);
    }

    @GetMapping("/bills/{id}")
    public Map<String, Object> bill(@PathVariable UUID id) {
        return service.bill(id);
    }

    @PostMapping("/bills")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> createBill(@RequestBody BillInput in) {
        return service.bill(service.createBill(in));
    }

    @PostMapping(value = "/bills/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> attachBillFile(@PathVariable UUID id, @RequestParam(defaultValue = "INVOICE") String kind,
                                              @RequestPart("file") MultipartFile file) throws IOException {
        return service.addBillFile(id, kind, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/bills/{id}/files/{fileId}")
    public ResponseEntity<byte[]> billFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        Map<String, Object> f = service.billFile(id, fileId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) f.get("content_type")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename((String) f.get("file_name")).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff")
                .body((byte[]) f.get("content"));
    }

    @DeleteMapping("/bills/{id}/files/{fileId}")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public void removeBillFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        service.removeBillFile(id, fileId);
    }

    @PostMapping("/bills/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public ApprovalsApi.Ticket submitBill(@PathVariable UUID id) {
        return service.submitBill(id);
    }

    /** A held or draft bill the supplier replaces with a corrected invoice. */
    @PostMapping("/bills/{id}/void")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> voidBill(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return service.voidBill(id, body.get("reason"));
    }

    /** A held bill released by the supplier's credit note for the difference, which posts with the bill. */
    @PostMapping("/bills/{id}/release-credit-note")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> releaseWithCreditNote(@PathVariable UUID id, @RequestBody CreditInput in) {
        return service.releaseWithCreditNote(id, in);
    }

    /** The finance manager accepts a held bill's difference against a PO amendment. */
    @PostMapping("/bills/{id}/release")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_MANAGE')")
    public Map<String, Object> releaseHold(@PathVariable UUID id, @RequestBody ReleaseInput in) {
        return service.releaseHold(id, in);
    }

    /** A supplier's credit note against a posted bill, for the finance manager to approve. */
    @PostMapping("/bills/{id}/debit-notes")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> createDebitNote(@PathVariable UUID id, @RequestBody CreditInput in) {
        return credits.createDebitNote(id, in);
    }

    public record ApplyAdvanceInput(UUID advanceId, BigDecimal amount) {
    }

    @PostMapping("/bills/{id}/apply-advance")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> applyAdvance(@PathVariable UUID id, @RequestBody ApplyAdvanceInput in) {
        credits.applyAdvance(id, in.advanceId(), in.amount());
        return service.bill(id);
    }

    @GetMapping("/debit-notes")
    public List<Map<String, Object>> debitNotes(@RequestParam(required = false) UUID supplierId, @RequestParam(required = false) String status) {
        return credits.notes(supplierId, status);
    }

    @GetMapping("/debit-notes/{id}")
    public Map<String, Object> debitNote(@PathVariable UUID id) {
        return credits.note(id);
    }

    @GetMapping("/advances")
    public List<Map<String, Object>> advances(@RequestParam(required = false) UUID supplierId, @RequestParam(required = false) String status) {
        return credits.advances(supplierId, status);
    }

    @GetMapping("/advances/{id}")
    public Map<String, Object> advance(@PathVariable UUID id) {
        return credits.advance(id);
    }

    @PostMapping("/advances")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> createAdvance(@RequestBody AdvanceInput in) {
        return credits.createAdvance(in);
    }

    @PostMapping("/advances/{id}/mark-paid")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_RUN')")
    public Map<String, Object> markAdvancePaid(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return credits.markAdvancePaid(id, body.get("reference"));
    }

    @PostMapping("/goods-received/{grnNo}/return")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> returnGoods(@PathVariable String grnNo, @RequestBody ReturnInput in) {
        return accruals.returnGoods(grnNo, in);
    }

    @GetMapping("/goods-returned")
    public List<Map<String, Object>> returns(@RequestParam(required = false) String grnNo) {
        return accruals.returns(grnNo);
    }

    @GetMapping("/ppv")
    public Map<String, Object> ppv(@RequestParam(required = false) String period) {
        return accruals.ppv(period);
    }

    @PostMapping("/ppv/close")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_MANAGE')")
    public Map<String, Object> closePpv(@RequestBody PpvCloseInput in) {
        return accruals.closePpv(in);
    }

    @GetMapping("/tie-out")
    public List<SubLedgerTie> tieOut(@RequestParam(required = false) LocalDate asAt) {
        return accruals.tieOut(asAt);
    }

    @GetMapping("/runs")
    public List<Map<String, Object>> runs() {
        return service.runs();
    }

    @GetMapping("/runs/{id}")
    public Map<String, Object> run(@PathVariable UUID id) {
        return service.run(id);
    }

    @PostMapping("/runs")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_RUN')")
    public Map<String, Object> createRun(@RequestBody RunInput in) {
        return service.run(service.createRun(in));
    }

    @PostMapping("/runs/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_RUN')")
    public Map<String, Object> cancelRun(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return service.cancelDraftRun(id, body.get("reason"));
    }

    @PostMapping("/runs/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_RUN')")
    public ApprovalsApi.Ticket submitRun(@PathVariable UUID id) {
        return service.submitRun(id);
    }

    /** When the Payments module is not connected: record that the transfer was made. */
    @PostMapping("/runs/items/{itemId}/mark-paid")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_RUN')")
    public void markPaid(@PathVariable UUID itemId, @RequestBody Map<String, String> body) {
        service.confirmPayout(itemId, body.get("reference"), clock.now());
    }

    @PostMapping("/revaluation")
    @PreAuthorize("hasAuthority('PERM_LEDGER_ADMIN') or hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> revalue(@RequestBody(required = false) Map<String, String> body) {
        LocalDate asAt = body != null && body.get("asAt") != null ? LocalDate.parse(body.get("asAt")) : clock.today();
        return service.revalue(asAt);
    }
}
