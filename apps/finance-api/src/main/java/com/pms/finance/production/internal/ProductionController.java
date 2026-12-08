package com.pms.finance.production.internal;

import com.pms.finance.operations.PlantDecision;
import com.pms.finance.production.internal.BillsOfQuantities.BoqInput;
import com.pms.finance.production.internal.BillsOfQuantities.BoqView;
import com.pms.finance.production.internal.ProductionOrders.DemandView;
import com.pms.finance.production.internal.ProductionOrders.MaterialsInput;
import com.pms.finance.production.internal.ProductionOrders.ProductionOrderView;
import com.pms.finance.production.internal.ProductionOrders.OutputInput;
import com.pms.finance.production.internal.ProductionOrders.PlanInput;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Production", description = "Bills of quantities and production orders from confirmed sales orders")
@RestController
@RequestMapping("/api/v1/operations/production")
@PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class ProductionController {

    private final BillsOfQuantities boqs;
    private final ProductionOrders orders;

    ProductionController(BillsOfQuantities boqs, ProductionOrders orders) {
        this.boqs = boqs;
        this.orders = orders;
    }

    @GetMapping("/summary")
    Map<String, Object> summary() {
        return orders.summary();
    }

    /* ---------------------------------------------------------------- bills of quantities */

    @GetMapping("/boqs")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_BOQ_EDIT', 'PERM_OPERATIONS_OVERSIGHT')")
    List<BoqView> boqs(@RequestParam(required = false) String sku) {
        return boqs.list(sku);
    }

    @GetMapping("/boqs/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_BOQ_EDIT', 'PERM_OPERATIONS_OVERSIGHT')")
    BoqView boq(@PathVariable UUID id) {
        return boqs.get(id);
    }

    @PostMapping("/boqs")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_BOQ_EDIT')")
    BoqView draft(@RequestBody BoqInput in) {
        return boqs.draft(in);
    }

    @PutMapping("/boqs/{id}")
    @PreAuthorize("hasAuthority('PERM_BOQ_EDIT')")
    BoqView update(@PathVariable UUID id, @RequestBody BoqInput in) {
        return boqs.update(id, in);
    }

    @PostMapping("/boqs/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_BOQ_EDIT')")
    BoqView submit(@PathVariable UUID id) {
        return boqs.submit(id);
    }

    @DeleteMapping("/boqs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_BOQ_EDIT')")
    void discard(@PathVariable UUID id) {
        boqs.discard(id);
    }

    @PostMapping("/boqs/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    BoqView decide(@PathVariable UUID id, @RequestBody PlantDecision in) {
        return boqs.decide(id, in.approve(), in.note());
    }

    /* ---------------------------------------------------------------- production orders */

    @Operation(summary = "Confirmed sales orders with tonnes still to plan for production")
    @GetMapping("/demand")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
    List<DemandView> demand() {
        return orders.demand();
    }

    @Operation(summary = "Production orders; status OPEN lists every one not yet closed or cancelled")
    @GetMapping("/orders")
    List<ProductionOrderView> list(@RequestParam(required = false) String status) {
        return orders.list(status);
    }

    @GetMapping("/orders/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return orders.detail(id);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    ProductionOrderView plan(@RequestBody PlanInput in) {
        return orders.plan(in);
    }

    @Operation(summary = "The warehouse issues material to the order")
    @PostMapping("/orders/{id}/issue")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Map<String, Object> issue(@PathVariable UUID id, @RequestBody MaterialsInput in) {
        return orders.issue(id, in);
    }

    @Operation(summary = "Bags or tonnes made: into finished goods; the raw materials used come off what was issued")
    @PostMapping("/orders/{id}/output")
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    Map<String, Object> output(@PathVariable UUID id, @RequestBody OutputInput in) {
        return orders.output(id, in);
    }

    @PostMapping("/orders/{id}/complete")
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    ProductionOrderView complete(@PathVariable UUID id) {
        return orders.complete(id);
    }

    @Operation(summary = "Unused material goes back to the warehouse")
    @PostMapping("/orders/{id}/return")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Map<String, Object> returnUnused(@PathVariable UUID id, @RequestBody MaterialsInput in) {
        return orders.returnUnused(id, in);
    }

    @Operation(summary = "Close a finished order; anything left and not returned needs a note and the supervisor's approval")
    @PostMapping("/orders/{id}/close")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    ProductionOrderView close(@PathVariable UUID id, @RequestBody(required = false) Note in) {
        return orders.close(id, in == null ? null : in.note());
    }

    @PostMapping("/orders/{id}/loss/decide")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    ProductionOrderView decideLoss(@PathVariable UUID id, @RequestBody PlantDecision in) {
        return orders.decideLoss(id, in.approve(), in.note());
    }

    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    ProductionOrderView cancel(@PathVariable UUID id, @RequestBody Note in) {
        return orders.cancel(id, in.note());
    }


    record Note(String note) {
    }
}
