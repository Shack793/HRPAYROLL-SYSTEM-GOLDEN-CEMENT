package com.pms.finance.allocation.internal;

import com.pms.finance.allocation.internal.AllocationService.CustomerPlan;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.receivables.ReceivablesApi.CreditLine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Cash allocation")
@RestController
@RequestMapping("/api/v1/allocation")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class AllocationController {

    private final AllocationDesk desk;
    private final AllocationService service;
    private final Remittances remittances;
    private final FinanceClock clock;

    public AllocationController(AllocationDesk desk, AllocationService service, Remittances remittances, FinanceClock clock) {
        this.desk = desk;
        this.service = service;
        this.remittances = remittances;
        this.clock = clock;
    }

    @Operation(summary = "Distributors with credit waiting, ranked by what applying it would do, and the cards above them")
    @GetMapping("/queue")
    public Map<String, Object> queue() {
        return desk.queue();
    }

    @Operation(summary = "Everything the workbench needs for one distributor: credit by receipt, open invoices, position")
    @GetMapping("/customers/{id}")
    public Map<String, Object> workbench(@PathVariable UUID id) {
        return desk.workbench(id);
    }

    @Operation(summary = "Apply credit to invoices. Money held for trucks being loaded is never used.")
    @PostMapping("/customers/{id}/apply")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> apply(@PathVariable UUID id, @RequestBody ApplyInput in) {
        return service.apply(id, in.lines(), in.strategy());
    }

    @PutMapping("/customers/{id}/auto-apply")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> autoApply(@PathVariable UUID id, @RequestBody AutoInput in) {
        return service.setAutoApply(id, in.enabled());
    }

    @Operation(summary = "The oldest-first plan for every distributor in the worklist (nothing is applied)")
    @GetMapping("/settle-all")
    public Map<String, Object> settleAllPlan() {
        return desk.settleAllPlan();
    }

    @Operation(summary = "Apply the reviewed plans, each distributor on its own")
    @PostMapping("/settle-all")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> settleAll(@RequestBody SettleAllInput in) {
        return service.settleAll(in.plans());
    }

    @GetMapping("/batches")
    public PageResult<Map<String, Object>> batches(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                   @RequestParam(required = false) UUID customerId,
                                                   @RequestParam(required = false) String q,
                                                   @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        return desk.batches(from, to, customerId, q, page, size);
    }

    @Operation(summary = "The remittance advice sent to the distributor")
    @GetMapping("/batches/{id}/pdf")
    public ResponseEntity<byte[]> advice(@PathVariable UUID id) {
        return pdf(remittances.pdf(id), "payment-advice-" + id + ".pdf");
    }

    @Operation(summary = "Undo: at once the same day, through Approvals for an earlier day")
    @PostMapping("/batches/{id}/undo")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> undo(@PathVariable UUID id, @RequestBody ReasonInput in) {
        return service.undo(id, in.reason());
    }

    @GetMapping("/close-out")
    public Map<String, Object> closeOut(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return desk.closeOut(date != null ? date : clock.today());
    }

    @GetMapping(value = "/close-out.csv", produces = "text/csv")
    public ResponseEntity<String> closeOutCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate d = date != null ? date : clock.today();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> batches = (List<Map<String, Object>>) desk.closeOut(d).get("batches");
        StringBuilder out = new StringBuilder("Advice,Time,Distributor code,Distributor,Invoice,Amount,Paid from receipt,Applied by,Overnight,Undone,Undone by,Reason\n");
        for (Map<String, Object> b : batches) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> lines = (List<Map<String, Object>>) b.get("lines");
            String time = AllocationDesk.odt(b.get("created_at")).atZoneSameInstant(clock.zone()).toLocalTime().withNano(0).toString();
            for (Map<String, Object> l : lines) {
                out.append(String.join(",", cell(b.get("batch_no")), cell(time), cell(b.get("customer_code")), cell(b.get("customer_name")),
                        cell(l.get("invoice_no")), cell(l.get("amount")), cell(l.get("source_receipt_no")),
                        cell(Boolean.TRUE.equals(b.get("auto")) ? "Nightly auto-apply" : b.get("created_name")),
                        Boolean.TRUE.equals(b.get("auto")) ? "yes" : "no", b.get("undone_at") != null ? "yes" : "no",
                        cell(b.get("undone_name")), cell(b.get("undo_reason")))).append('\n');
            }
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cash-allocation-" + d + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8")).body(out.toString());
    }

    @GetMapping("/close-out.pdf")
    public ResponseEntity<byte[]> closeOutPdf(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate d = date != null ? date : clock.today();
        return pdf(remittances.closeOutPdf(d), "cash-allocation-" + d + ".pdf");
    }

    @Operation(summary = "Money with no known owner yet: unmatched bank lines and payment notices not yet receipted")
    @GetMapping("/unclaimed")
    public Map<String, Object> unclaimed() {
        return desk.unclaimed();
    }

    @Operation(summary = "Run the nightly auto-apply now, for the distributors who have it")
    @PostMapping("/auto-apply/run")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> runAutoApply() {
        return service.runAutoApply();
    }

    private static ResponseEntity<byte[]> pdf(byte[] body, String name) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString())
                .body(body);
    }

    /** A CSV cell: quoted when needed, and never read as a formula by a spreadsheet. */
    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        String s = v instanceof BigDecimal n ? n.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() : v.toString();
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof BigDecimal)) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    public record ApplyInput(List<CreditLine> lines, String strategy) {
    }

    public record AutoInput(boolean enabled) {
    }

    public record SettleAllInput(List<CustomerPlan> plans) {
    }

    public record ReasonInput(String reason) {
    }
}
