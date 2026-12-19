package com.pms.finance.inventory.internal;

import com.pms.finance.operations.PlantDecision;
import com.pms.finance.inventory.internal.StockControl.AdjustmentInput;
import com.pms.finance.inventory.internal.StockControl.AdjustmentView;
import com.pms.finance.inventory.internal.StockControl.CountInput;
import com.pms.finance.inventory.internal.StockControl.CountView;
import com.pms.finance.inventory.internal.StockControl.SpareIssueInput;
import com.pms.finance.inventory.internal.StockControl.SpareIssued;
import com.pms.finance.inventory.internal.StockControl.SpareView;
import com.pms.finance.inventory.internal.StockLedger.ItemInput;
import com.pms.finance.inventory.internal.StockLedger.StockItemView;
import com.pms.finance.inventory.internal.StockLedger.MovementView;
import com.pms.finance.inventory.internal.StockLedger.PackagingReceipt;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Warehouse and stock", description = "Raw materials, packaging and finished cement")
@RestController
@RequestMapping("/api/v1/operations/inventory")
@PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class InventoryController {

    private final StockLedger ledger;
    private final StockControl control;

    InventoryController(StockLedger ledger, StockControl control) {
        this.ledger = ledger;
        this.control = control;
    }

    @Operation(summary = "Stock by material and place, today's receipts and dispatches, and what needs attention")
    @GetMapping("/summary")
    Map<String, Object> summary() {
        return ledger.summary();
    }

    @GetMapping("/items")
    @PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_FINISHED_GOODS_MANAGE', 'PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
    List<StockItemView> items() {
        return ledger.items();
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    StockItemView addItem(@RequestBody ItemInput in) {
        return ledger.saveItem(null, in);
    }

    @PatchMapping("/items/{id}")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    StockItemView updateItem(@PathVariable UUID id, @RequestBody ItemInput in) {
        return ledger.saveItem(id, in);
    }

    @Operation(summary = "The stock ledger, newest first")
    @GetMapping("/movements")
    PageResult<MovementView> movements(@RequestParam(required = false) UUID itemId, @RequestParam(required = false) String location,
                                       @RequestParam(required = false) String kind,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ledger.movements(itemId, location, kind, from, to, page, size);
    }

    @Operation(summary = "Sacks or other packaging counted in (raw materials come in through the weighbridge only)")
    @PostMapping("/packaging-receipts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Map<String, Object> receivePackaging(@RequestBody PackagingReceipt in) {
        return ledger.receivePackaging(in);
    }

    @Operation(summary = "Spare parts in the stores with their reorder level, whether critical, and whether they are low")
    @GetMapping("/stores")
    @PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_WAREHOUSE_RECEIVE', 'PERM_OPERATIONS_OVERSIGHT')")
    List<SpareView> stores() {
        return control.stores();
    }

    @Operation(summary = "Issue a spare part from the stores to a department")
    @PostMapping("/stores/issues")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_WAREHOUSE_RECEIVE')")
    SpareIssued issue(@RequestBody SpareIssueInput in) {
        return control.issue(in);
    }

    @GetMapping("/adjustments")
    List<AdjustmentView> adjustments(@RequestParam(required = false) String status) {
        return control.adjustments(status);
    }

    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE') or hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    AdjustmentView requestAdjustment(@RequestBody AdjustmentInput in) {
        return control.requestAdjustment(in);
    }

    @PostMapping("/adjustments/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    AdjustmentView decideAdjustment(@PathVariable UUID id, @RequestBody PlantDecision in) {
        return control.decideAdjustment(id, in.approve(), in.note());
    }

    @GetMapping("/counts")
    List<CountView> counts(@RequestParam(required = false) String status) {
        return control.counts(status);
    }

    @GetMapping("/counts/{id}")
    CountView count(@PathVariable UUID id) {
        return control.count(id);
    }

    @PostMapping("/counts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE') or hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    CountView submitCount(@RequestBody CountInput in) {
        return control.submitCount(in);
    }

    @PostMapping("/counts/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    CountView decideCount(@PathVariable UUID id, @RequestBody PlantDecision in) {
        return control.decideCount(id, in.approve(), in.note());
    }

}
