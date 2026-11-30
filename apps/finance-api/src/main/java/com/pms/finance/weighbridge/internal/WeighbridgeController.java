package com.pms.finance.weighbridge.internal;

import com.pms.finance.operations.PlantDecision;
import com.pms.finance.weighbridge.internal.Tickets.CorrectionView;
import com.pms.finance.weighbridge.internal.Tickets.FirstWeighing;
import com.pms.finance.weighbridge.internal.Tickets.SecondWeighing;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The weighbridge screen. Weights typed here are recorded as typed and wait for the supervisor; the scale reports through the gateway API. */
@Tag(name = "Weighbridge", description = "Raw-material tickets: weighing, offload, holds and corrections")
@RestController
@RequestMapping("/api/v1/operations/weighbridge")
@PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class WeighbridgeController {

    private final Tickets tickets;

    WeighbridgeController(Tickets tickets) {
        this.tickets = tickets;
    }

    @GetMapping("/summary")
    Map<String, Object> summary() {
        return tickets.summary();
    }

    @Operation(summary = "Tickets by first weighing date; status IN_PROGRESS lists every ticket not yet finished")
    @GetMapping("/tickets")
    List<TicketView> list(@RequestParam(required = false) String status, @RequestParam(required = false) String kind,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(required = false) String q) {
        return tickets.list(status, kind, from, to, q);
    }

    @GetMapping("/tickets/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return tickets.detail(id);
    }

    @Operation(summary = "On typing a registration: a company truck? a pickup due? a ticket in progress?")
    @GetMapping("/vehicle")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    Map<String, Object> lookup(@RequestParam String reg) {
        return tickets.lookup(reg);
    }

    @Operation(summary = "Raw-material suppliers a delivery can be weighed in from")
    @GetMapping("/suppliers")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    List<Map<String, Object>> suppliers() {
        return tickets.suppliers();
    }

    @Operation(summary = "First weighing (typed): opens a ticket")
    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    TicketView open(@RequestBody FirstWeighing in) {
        return tickets.open(in, Tickets.MANUAL);
    }

    @Operation(summary = "Second weighing (typed)")
    @PostMapping("/tickets/{id}/second")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    TicketView second(@PathVariable UUID id, @RequestBody Weight in) {
        return tickets.second(id, new SecondWeighing(in.weightKg(), null, null), Tickets.MANUAL);
    }

    @Operation(summary = "The warehouse confirms the material is offloaded (not by whoever weighed the truck)")
    @PostMapping("/tickets/{id}/offload")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    TicketView offload(@PathVariable UUID id, @RequestBody(required = false) Note in) {
        return tickets.confirmOffload(id, in == null ? null : in.note());
    }

    @PostMapping("/tickets/{id}/flag/close")
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE') or hasAuthority('PERM_OPERATIONS_APPROVE')")
    TicketView closeFlag(@PathVariable UUID id, @RequestBody Note in) {
        return tickets.closeFlag(id, in.note());
    }

    @PostMapping("/tickets/{id}/corrections")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_RAW_MATERIALS_MANAGE')")
    CorrectionView requestCorrection(@PathVariable UUID id, @RequestBody CorrectionInput in) {
        return tickets.requestCorrection(id, in.toKg(), in.reason());
    }

    @Operation(summary = "The supervisor accepts a held ticket (typed weight or stored empty weight)")
    @PostMapping("/tickets/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    TicketView approve(@PathVariable UUID id, @RequestBody(required = false) Note in) {
        return tickets.approve(id, in == null ? null : in.note());
    }

    @PostMapping("/tickets/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    TicketView cancel(@PathVariable UUID id, @RequestBody Note in) {
        return tickets.cancel(id, in.note());
    }

    @GetMapping("/corrections")
    List<Map<String, Object>> pendingCorrections() {
        return tickets.pendingCorrections();
    }

    @PostMapping("/corrections/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    CorrectionView decide(@PathVariable UUID id, @RequestBody PlantDecision in) {
        return tickets.decideCorrection(id, in.approve(), in.note());
    }

    record Weight(BigDecimal weightKg) {
    }

    record Note(String note) {
    }

    record CorrectionInput(BigDecimal toKg, String reason) {
    }

}
