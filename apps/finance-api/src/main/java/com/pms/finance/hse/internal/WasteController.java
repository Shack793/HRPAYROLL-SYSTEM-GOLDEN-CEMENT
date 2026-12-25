// Waste weighing endpoints: logistics book waste trucks, the weighbridge weighs them in empty and out loaded, and HSE sees the loads and exports them.
package com.pms.finance.hse.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "HSE", description = "Health, safety and environment")
@RestController
@RequestMapping("/api/v1/hse/waste-loads")
@PreAuthorize("hasAnyAuthority('PERM_HSE_VIEW', 'PERM_APPOINTMENTS_MANAGE', 'PERM_WEIGHBRIDGE_RECORD')")
class WasteController {

    private final WasteLoads loads;

    WasteController(WasteLoads loads) {
        this.loads = loads;
    }

    record Reason(String reason) {
    }

    @Operation(summary = "Waste loads by date (30 days back to 60 days ahead unless dates are given), optionally one status or OPEN (still to weigh)")
    @GetMapping
    List<WasteLoads.LoadView> wasteLoads(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) String status) {
        return loads.list(from, to, status);
    }

    @Operation(summary = "Company trucks in service, to choose the one taking the waste")
    @GetMapping("/trucks")
    List<WasteLoads.TruckOption> wasteTrucks() {
        return loads.trucks();
    }

    @Operation(summary = "Waste loads for a period as an Excel file")
    @GetMapping("/export")
    ResponseEntity<byte[]> wasteLoadsExcel(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return loads.excel(from, to).response();
    }

    @Operation(summary = "Book a truck to take waste off site: industrial or office waste, a company truck or the waste contractor's")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    WasteLoads.LoadView wasteBook(@RequestBody WasteLoads.Booking in) {
        return loads.book(in);
    }

    @Operation(summary = "HSE records a waste load weighed elsewhere, with its net weight")
    @PostMapping("/recorded")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    WasteLoads.LoadView wasteRecord(@RequestBody WasteLoads.Recorded in) {
        return loads.record(in);
    }

    @Operation(summary = "The weighbridge weighs the booked truck in empty")
    @PostMapping("/{id}/weigh-in")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    WasteLoads.LoadView wasteWeighIn(@PathVariable UUID id, @RequestBody WasteLoads.Weight in) {
        return loads.weighIn(id, in);
    }

    @Operation(summary = "The weighbridge weighs the truck out loaded; the net weight is loaded less empty")
    @PostMapping("/{id}/weigh-out")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    WasteLoads.LoadView wasteWeighOut(@PathVariable UUID id, @RequestBody WasteLoads.Weight in) {
        return loads.weighOut(id, in);
    }

    @Operation(summary = "Cancel a booking that has not been weighed")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    WasteLoads.LoadView wasteCancel(@PathVariable UUID id, @RequestBody Reason in) {
        return loads.cancel(id, in == null ? null : in.reason());
    }
}
