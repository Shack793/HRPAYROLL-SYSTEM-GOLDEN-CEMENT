package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.payables.PayablesApi.GoodsReceived;
import com.pms.finance.payables.internal.PayablesService.BillInput;
import com.pms.finance.payables.internal.PayablesService.RunInput;
import com.pms.finance.payables.internal.PayablesService.SupplierInput;
import com.pms.finance.platform.FinanceClock;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Payables")
@RestController
@RequestMapping("/api/v1/payables")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class PayablesController {

    private final PayablesService service;
    private final FinanceClock clock;

    public PayablesController(PayablesService service, FinanceClock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/suppliers")
    public List<Map<String, Object>> suppliers(@RequestParam(required = false) String q) {
        return service.suppliers(q);
    }

    @GetMapping("/suppliers/{id}")
    public Map<String, Object> supplier(@PathVariable UUID id) {
        return service.supplier(id);
    }

    @PostMapping("/suppliers")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public Map<String, Object> createSupplier(@RequestBody SupplierInput in) {
        return service.saveSupplier(null, in);
    }

    @PatchMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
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

    @PostMapping("/bills/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_PAYABLES_EDIT')")
    public ApprovalsApi.Ticket submitBill(@PathVariable UUID id) {
        return service.submitBill(id);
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
