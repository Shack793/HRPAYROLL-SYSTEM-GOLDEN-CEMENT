package com.pms.finance.weighbridge.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Offloading at the raw materials warehouse: deliveries weighed loaded, confirmed into a bay or refused before they are weighed empty. */
@Tag(name = "Warehouse offloading", description = "The warehouse confirms each delivery offloaded into a bay, or refuses the load")
@RestController
@RequestMapping("/api/v1/operations/warehouse/offloads")
@PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_WEIGHBRIDGE_RECORD')")
class OffloadController {

    private final Offloads offloads;

    OffloadController(Offloads offloads) {
        this.offloads = offloads;
    }

    @Operation(summary = "Trucks weighed loaded and waiting to offload, and what the warehouse confirmed or refused today")
    @GetMapping
    Map<String, Object> board() {
        return offloads.board();
    }

    record OffloadInput(String bay, String note) {
    }

    record RefuseInput(String reason) {
    }

    @Operation(summary = "Mark a delivery offloaded into a bay: the exit bridge may then weigh the truck empty")
    @PostMapping("/{ticketId}")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Tickets.TicketView offload(@PathVariable UUID ticketId, @RequestBody OffloadInput in) {
        return offloads.offload(ticketId, in.bay(), in.note());
    }

    @Operation(summary = "Refuse a delivery's load: the truck leaves with it and nothing is received")
    @PostMapping("/{ticketId}/refuse")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Tickets.TicketView refuse(@PathVariable UUID ticketId, @RequestBody RefuseInput in) {
        return offloads.refuse(ticketId, in.reason());
    }

    @Operation(summary = "Undo an offload or a refusal, while the truck is still here and not weighed empty")
    @PostMapping("/{ticketId}/undo")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    Tickets.TicketView undo(@PathVariable UUID ticketId) {
        return offloads.undo(ticketId);
    }
}
