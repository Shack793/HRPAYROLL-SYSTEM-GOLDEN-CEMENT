package com.pms.finance.inventory.internal;

import com.pms.finance.costing.CostingApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.receivables.ReturnsApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cement a customer brought back undamaged, against an approved credit note (sales module review, item 12). The
 * warehouse confirms it has the bags: they go back into finished goods, and their cost comes off cost of sales at what
 * the invoice took.
 */
@Service
public class SalesReturns {

    private final ReturnsApi returns;
    private final InventoryApi stock;
    private final CostingApi costing;
    private final FinanceClock clock;

    public SalesReturns(ReturnsApi returns, InventoryApi stock, CostingApi costing, FinanceClock clock) {
        this.returns = returns;
        this.stock = stock;
        this.costing = costing;
        this.clock = clock;
    }

    public List<ReturnsApi.AwaitingReturn> awaiting() {
        return returns.returnsAwaitingStore();
    }

    public record ReceiveInput(BigDecimal quantity, String note) {
    }

    @Transactional
    public Map<String, Object> receive(UUID creditNoteId, ReceiveInput in) {
        ReturnsApi.ReturnReceived r = returns.receiveReturn(creditNoteId, in == null ? null : in.quantity());
        InventoryApi.Item item = stock.finishedGood(r.sku()).or(() -> stock.finishedGoodFor(r.sku(), r.uom()))
                .orElseThrow(() -> new BusinessRuleException("NOT_IN_STORE", r.sku() + " isn't kept in the finished goods store."));
        BigDecimal qty = "TONNE".equals(item.uom()) ? r.tonnes() : r.quantity();
        String note = in == null || in.note() == null || in.note().isBlank()
                ? "Returned by the customer · " + r.cnNo() + " on " + r.invoiceNo()
                : in.note().trim();
        stock.post(new Posting("SALES_RETURN", "CREDIT_NOTE", r.creditNoteId(), r.cnNo(), clock.now(), note,
                List.of(new Posting.Line(item.id(), InventoryApi.FINISHED_GOODS, qty))));
        CostingApi.ReturnCost cost = costing.returnToStock(new CostingApi.ReturnToStock(r.creditNoteId(), r.cnNo(), r.invoiceId(),
                r.invoiceNo(), r.customerId(), r.sku(), r.tonnes()));
        returns.recordReturnCost(r.creditNoteId(), cost.amount(), cost.entryId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("creditNoteId", r.creditNoteId());
        out.put("cnNo", r.cnNo());
        out.put("quantity", r.quantity());
        out.put("uom", r.uom());
        out.put("tonnes", r.tonnes());
        out.put("cost", cost.amount());
        return out;
    }

    @Tag(name = "Warehouse returns", description = "Cement customers brought back undamaged, waiting to go back into the store")
    @RestController
    @RequestMapping("/api/v1/operations/inventory/returns")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
    static class Controller {
        private final SalesReturns returns;

        Controller(SalesReturns returns) {
            this.returns = returns;
        }

        @Operation(summary = "Approved returns waiting for the warehouse, oldest first")
        @GetMapping
        public List<ReturnsApi.AwaitingReturn> awaiting() {
            return returns.awaiting();
        }

        @Operation(summary = "Take a return into the store: all of it, or the bags that actually came back")
        @PostMapping("/{id}/receive")
        @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
        public Map<String, Object> receive(@PathVariable UUID id, @RequestBody(required = false) ReceiveInput in) {
            return returns.receive(id, in);
        }
    }
}
