package com.pms.finance.weighbridge.internal;

import com.pms.finance.weighbridge.internal.Gate.OtherEntry;
import com.pms.finance.weighbridge.internal.Gate.PassView;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The gate screen: trucks in on their loading slip (or with their purpose) and out once dispatched and checked. */
@Tag(name = "Gate", description = "Trucks in and out of the plant")
@RestController
@RequestMapping("/api/v1/operations/gate")
@PreAuthorize("hasAnyAuthority('PERM_GATE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
class GateController {

    private final Gate gate;

    GateController(Gate gate) {
        this.gate = gate;
    }

    @Operation(summary = "Trucks on site now")
    @GetMapping("/on-site")
    List<PassView> onSite() {
        return gate.onSite();
    }

    @Operation(summary = "Trucks weighed coming in that the gate has no record of: the gate records their entry late")
    @GetMapping("/unrecorded")
    List<Map<String, Object>> unrecorded() {
        return gate.unrecorded();
    }

    @Operation(summary = "Vehicles that arrived or departed on a day")
    @GetMapping("/passes")
    List<PassView> passes(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return gate.day(date);
    }

    @Operation(summary = "On scanning a loading slip: may this truck come in, and is it already in?")
    @GetMapping("/check")
    Map<String, Object> check(@RequestParam String ref) {
        return gate.check(ref);
    }

    @Operation(summary = "Arrival clearance by vehicle number: the truck's pass if it is inside, else the loading slip it is here for and whether it may come in, "
            + "its other open slips and its last trip. slip: one of its open slips, to come in on that one instead")
    @GetMapping("/vehicle")
    Map<String, Object> arrival(@RequestParam String reg, @RequestParam(required = false) String slip) {
        return gate.vehicle(reg, slip);
    }

    @Operation(summary = "Let a cement truck in on its loading slip")
    @PostMapping("/cement")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_GATE_RECORD')")
    PassView cement(@RequestBody SlipRef in) {
        return gate.admitCement(in.ref());
    }

    @Operation(summary = "Let another truck in: a supplier delivery, or a visitor, fuel or repairs")
    @PostMapping("/other")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_GATE_RECORD')")
    PassView other(@RequestBody OtherEntry in) {
        return gate.admitOther(in);
    }

    @Operation(summary = "Arrival clearance's loading-slip search: whether each truck may come in now, or its pass if it is already in")
    @GetMapping("/slips")
    List<Gate.SlipMatch> slips(@RequestParam(required = false) String q) {
        return gate.searchSlips(q);
    }

    @Operation(summary = "May this vehicle leave now? The same rule the exit applies, with the invoice or waybills a dispatched truck must show")
    @GetMapping("/passes/{id}/exit-check")
    Gate.ExitCheck exitCheck(@PathVariable UUID id) {
        return gate.exitCheck(id);
    }

    @Operation(summary = "Let a truck out (a cement truck once dispatched, with its document checked)")
    @PostMapping("/passes/{id}/exit")
    @PreAuthorize("hasAuthority('PERM_GATE_RECORD')")
    PassView exit(@PathVariable UUID id, @RequestBody(required = false) Exit in) {
        return gate.exit(id, in == null ? null : in.reference());
    }

    @Operation(summary = "A cement truck broke down inside the plant before it was loaded: its empty weight is set aside and its loading slip goes back "
            + "to the distributor to name another truck. The truck stays on site until it is towed or repaired and let out")
    @PostMapping("/passes/{id}/breakdown")
    @PreAuthorize("hasAuthority('PERM_GATE_RECORD')")
    PassView breakdown(@PathVariable UUID id, @RequestBody Breakdown in) {
        return gate.brokeDown(id, in == null ? null : in.reason());
    }

    record Breakdown(String reason) {
    }

    record SlipRef(String ref) {
    }

    record Exit(String reference) {
    }
}
