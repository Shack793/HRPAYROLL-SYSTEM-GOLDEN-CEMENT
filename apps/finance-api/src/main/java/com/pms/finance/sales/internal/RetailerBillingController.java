package com.pms.finance.sales.internal;

import com.pms.finance.documents.DocumentsApi;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Tag(name="Retailer accounts and payments")
@RestController
@RequestMapping("/api/v1/portal/retailer-billing")
@PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
public class RetailerBillingController {
    private final RetailerBilling billing;
    private final RetailerBillingDocuments pdf;
    private final DocumentsApi documents;
    RetailerBillingController(RetailerBilling billing,RetailerBillingDocuments pdf,DocumentsApi documents) {
        this.billing=billing;this.pdf=pdf;this.documents=documents;
    }
    public record Decision(boolean approve,String note) {}
    public record Allocations(List<RetailerBilling.Allocation> allocations) {}
    @GetMapping public Map<String,Object> overview(@RequestParam(required=false) String retailer) { return billing.overview(retailer); }
    @GetMapping("/settings") public Map<String,Object> settings() { return billing.settings(); }
    @PutMapping("/settings") public Map<String,Object> settings(@RequestBody RetailerBilling.SettingsInput in) { return billing.saveSettings(in); }
    @PutMapping("/accounts/{retailer}/terms") public Map<String,Object> terms(@PathVariable String retailer,@RequestBody RetailerBilling.TermsInput in) { return billing.saveTerms(retailer,in); }
    @GetMapping("/invoices/{id}") public Map<String,Object> invoice(@PathVariable UUID id) { return billing.invoiceDetail(id); }
    @PostMapping("/orders/{id}/invoice") public Map<String,Object> issue(@PathVariable UUID id) { return billing.publicInvoice(billing.issueOrder(id)); }
    @PostMapping("/payments") public Map<String,Object> payment(@RequestBody RetailerBilling.PaymentInput in) { return billing.report(in); }
    @PostMapping("/payments/{id}/decision") public Map<String,Object> paymentDecision(@PathVariable UUID id,@RequestBody Decision in) { return billing.decidePayment(id,in.approve(),in.note()); }
    @PostMapping("/payments/{id}/allocations") public Map<String,Object> allocate(@PathVariable UUID id,@RequestBody Allocations in) { return billing.allocate(id,in.allocations()); }
    @PostMapping("/requests") public Map<String,Object> request(@RequestBody RetailerBilling.RequestInput in) { return billing.request(in); }
    @PostMapping("/requests/{id}/decision") public Map<String,Object> decide(@PathVariable UUID id,@RequestBody Decision in) { return billing.decideRequest(id,in.approve(),in.note()); }
    @PostMapping("/requests/{id}/settle") public Map<String,Object> settle(@PathVariable UUID id,@RequestBody RetailerBilling.SettlementInput in) { return billing.settleRefund(id,in); }
    @GetMapping("/statement") public List<Map<String,Object>> statement(@RequestParam(required=false) String retailer) { return billing.statement(retailer); }
    @GetMapping("/statement.pdf") public ResponseEntity<byte[]> statementPdf(@RequestParam(required=false) String retailer) { return file(pdf.statement(retailer),"Retailer-statement.pdf"); }
    @GetMapping("/card.pdf") public ResponseEntity<byte[]> card(@RequestParam(required=false) String retailer) { return stored(pdf.card(retailer)); }
    @GetMapping("/invoices/{id}/pdf") public ResponseEntity<byte[]> invoicePdf(@PathVariable UUID id) { return stored(pdf.invoice(id)); }
    @GetMapping("/payments/{id}/receipt.pdf") public ResponseEntity<byte[]> receiptPdf(@PathVariable UUID id) { return stored(pdf.receipt(id)); }
    @GetMapping("/requests/{id}/pdf") public ResponseEntity<byte[]> requestPdf(@PathVariable UUID id) { return stored(pdf.correction(id)); }
    @PostMapping(value="/payments/{id}/files",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> upload(@PathVariable UUID id,@RequestPart("file") MultipartFile file) throws IOException {
        return billing.addFile(id,file.getOriginalFilename(),file.getContentType(),file.getBytes());
    }
    @GetMapping("/payments/{id}/files") public List<Map<String,Object>> files(@PathVariable UUID id) { return billing.files(id); }
    @GetMapping("/payments/{id}/files/{fileId}") public ResponseEntity<byte[]> evidence(@PathVariable UUID id,@PathVariable UUID fileId) {
        Map<String,Object> f=billing.file(id,fileId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String)f.get("content_type")))
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename((String)f.get("filename")).build().toString())
            .header("Cache-Control","private, no-store").header("X-Content-Type-Options","nosniff").body((byte[])f.get("content"));
    }
    private ResponseEntity<byte[]> stored(DocumentsApi.StoredDocument d) { return file(documents.content(d.id()),d.docNo()+".pdf"); }
    private ResponseEntity<byte[]> file(byte[] bytes,String name) { return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
        .header("Cache-Control","private, no-store").header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.inline().filename(name).build().toString()).body(bytes); }
}
