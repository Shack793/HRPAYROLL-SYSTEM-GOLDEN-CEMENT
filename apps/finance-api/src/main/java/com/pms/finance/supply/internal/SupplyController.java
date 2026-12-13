package com.pms.finance.supply.internal;

import com.pms.finance.supply.internal.Discharges.DischargeInput;
import com.pms.finance.supply.internal.Discharges.DischargeView;
import com.pms.finance.supply.internal.Discharges.Unmatched;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

@Tag(name = "Supply", description = "Bulk discharges of raw material, their loads and the comparison with the tonnes expected")
@RestController
@RequestMapping("/api/v1/supply")
@PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_OPERATIONS_APPROVE', 'PERM_APPOINTMENTS_MANAGE')")
class SupplyController {

    private final Discharges discharges;

    SupplyController(Discharges discharges) {
        this.discharges = discharges;
    }

    @Operation(summary = "Open discharges, those waiting for a sign-off, loads today and receipts on no discharge")
    @GetMapping("/summary")
    Map<String, Object> summary() {
        return discharges.summary();
    }

    @Operation(summary = "What a discharge can be for: raw materials and their suppliers")
    @GetMapping("/options")
    Map<String, Object> options() {
        return discharges.options();
    }

    @Operation(summary = "Discharges (status OPEN, AWAITING_SIGN_OFF, FINISHED, CANCELLED or ALL), open first")
    @GetMapping("/discharges")
    List<DischargeView> list(@RequestParam(required = false) String status) {
        return discharges.list(status);
    }

    @Operation(summary = "A discharge with its loads, tonnes day by day and the company trucks booked for it")
    @GetMapping("/discharges/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return discharges.detail(id);
    }

    @PostMapping("/discharges")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_SUPPLY_MANAGE')")
    DischargeView open(@RequestBody DischargeInput in) {
        return discharges.open(in);
    }

    @PatchMapping("/discharges/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    DischargeView change(@PathVariable UUID id, @RequestBody DischargeInput in) {
        return discharges.change(id, in);
    }

    @Operation(summary = "Add received loads (weighbridge tickets) to the discharge")
    @PostMapping("/discharges/{id}/loads")
    @PreAuthorize("hasAuthority('PERM_SUPPLY_MANAGE')")
    DischargeView assign(@PathVariable UUID id, @RequestBody LoadsInput in) {
        return discharges.assign(id, in == null ? null : in.ticketIds());
    }

    @PostMapping("/discharges/{id}/loads/{ticketId}/remove")
    @PreAuthorize("hasAuthority('PERM_SUPPLY_MANAGE')")
    DischargeView remove(@PathVariable UUID id, @PathVariable UUID ticketId, @RequestBody Map<String, String> body) {
        return discharges.remove(id, ticketId, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "Complete: compare what arrived with what was expected (beyond the tolerance it waits for a sign-off); its bookings end")
    @PostMapping("/discharges/{id}/finish")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    DischargeView finish(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        return discharges.finish(id, body == null ? null : body.get("note"));
    }

    @Operation(summary = "Put discharging on hold: trucks don't go out for it until it resumes")
    @PostMapping("/discharges/{id}/hold")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_APPOINTMENTS_MANAGE', 'PERM_OPERATIONS_APPROVE')")
    DischargeView hold(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return discharges.hold(id, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "Discharging goes on: in progress again")
    @PostMapping("/discharges/{id}/resume")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_APPOINTMENTS_MANAGE', 'PERM_OPERATIONS_APPROVE')")
    DischargeView resume(@PathVariable UUID id) {
        return discharges.resume(id);
    }

    @PostMapping("/discharges/{id}/sign-off")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    DischargeView signOff(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return discharges.signOff(id, body == null ? null : body.get("note"));
    }

    @PostMapping("/discharges/{id}/reopen")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_OPERATIONS_APPROVE')")
    DischargeView reopen(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return discharges.reopen(id, body == null ? null : body.get("reason"));
    }

    @PostMapping("/discharges/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('PERM_SUPPLY_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    DischargeView cancel(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return discharges.cancel(id, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "Raw material received lately that is on no discharge, with the open discharges for its material")
    @GetMapping("/unmatched")
    List<Unmatched> unmatched(@RequestParam(required = false) Integer days) {
        return discharges.unmatched(days);
    }

    record LoadsInput(List<UUID> ticketIds) {
    }
}
