// System administration of raw material suppliers: add, change, block and unblock; payment details stay with Finance.
package com.pms.finance.supply.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Suppliers", description = "Raw material suppliers, kept by the system administrator")
@RestController
@RequestMapping("/api/v1/suppliers")
@PreAuthorize("hasAuthority('PERM_SUPPLIERS_MANAGE')")
class SuppliersController {

    private final Suppliers suppliers;

    SuppliersController(Suppliers suppliers) {
        this.suppliers = suppliers;
    }

    record Status(String status) {
    }

    @Operation(summary = "Raw material suppliers, active first, with the discharges and deliveries of the last year")
    @GetMapping
    List<Suppliers.SupplierView> suppliersList() {
        return suppliers.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Suppliers.SupplierView suppliersAdd(@RequestBody Suppliers.SupplierProfileInput in) {
        return suppliers.add(in);
    }

    @PatchMapping("/{id}")
    Suppliers.SupplierView suppliersChange(@PathVariable UUID id, @RequestBody Suppliers.SupplierProfileInput in) {
        return suppliers.change(id, in);
    }

    @Operation(summary = "ACTIVE suppliers are offered in bookings, discharges and at the weighbridge; BLOCKED ones are not")
    @PostMapping("/{id}/status")
    Suppliers.SupplierView suppliersStatus(@PathVariable UUID id, @RequestBody Status in) {
        return suppliers.setStatus(id, in == null ? null : in.status());
    }
}
