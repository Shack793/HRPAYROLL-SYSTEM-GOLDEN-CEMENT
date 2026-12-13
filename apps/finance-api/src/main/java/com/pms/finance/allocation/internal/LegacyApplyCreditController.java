package com.pms.finance.allocation.internal;

import com.pms.finance.allocation.internal.AllocationDesk.Plan;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesApi.CreditLine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The address teammates already call to apply a customer's credit. It now goes through the desk, so money held for
 * trucks being loaded is never used. With no allocations it pays the oldest invoices first, skipping any under a claim.
 */
@Tag(name = "Receivables")
@RestController
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class LegacyApplyCreditController {

    private final AllocationService service;
    private final AllocationDesk desk;
    private final ReceivablesApi receivables;

    public LegacyApplyCreditController(AllocationService service, AllocationDesk desk, ReceivablesApi receivables) {
        this.service = service;
        this.desk = desk;
        this.receivables = receivables;
    }

    @Operation(summary = "Apply credit on account to invoices (oldest first when no allocations are given)")
    @PostMapping("/api/v1/receivables/customers/{customerId}/apply-credit")
    @PreAuthorize("hasAuthority('PERM_ALLOCATE')")
    public Map<String, Object> applyCredit(@PathVariable UUID customerId, @RequestBody(required = false) Input in) {
        List<CreditLine> lines;
        String strategy;
        if (in == null || in.allocations() == null || in.allocations().isEmpty()) {
            Plan plan = desk.oldestFirst(desk.openInvoices(List.of(customerId)).getOrDefault(customerId, List.of()), service.free(customerId));
            lines = plan.lines().stream().map(l -> new CreditLine(l.invoiceId(), l.amount(), null)).toList();
            strategy = "OLDEST";
        } else {
            lines = in.allocations().stream().map(a -> new CreditLine(a.invoiceId(), a.amount(), null)).toList();
            strategy = "MANUAL";
        }
        Map<String, Object> r = service.apply(customerId, lines, strategy);
        return Map.of("applied", r.get("applied"), "credit", receivables.depositBalance(customerId), "batchNo", r.get("batchNo"));
    }

    public record Input(List<Line> allocations) {
    }

    public record Line(UUID invoiceId, BigDecimal amount) {
    }
}
