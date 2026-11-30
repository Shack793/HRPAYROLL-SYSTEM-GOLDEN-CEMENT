package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.idempotency.IdempotencyService;
import com.pms.finance.weighbridge.internal.Tickets.GatewayWeighing;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * For the plant's site gateway, which reads the weighbridge indicator. Each weighing carries the gateway's
 * own id (clientRef) and an Idempotency-Key, so a weighing saved while offline and sent again later is
 * recorded once. The truck's open ticket decides whether a weight is the first or the second.
 */
@Tag(name = "Integration")
@RestController
class WeighbridgeIntegrationController {

    private final Tickets tickets;
    private final IdempotencyService idempotency;

    WeighbridgeIntegrationController(Tickets tickets, IdempotencyService idempotency) {
        this.tickets = tickets;
        this.idempotency = idempotency;
    }

    @Operation(summary = "A weight from the scale (raw-material trucks and company trips)",
            description = "Opens a ticket, or completes the truck's open one. Supplier trucks need supplierCode and itemCode on arrival; "
                    + "company trucks need a raw-material pickup booked (or appointmentNo).")
    @PostMapping("/api/v1/integration/weighbridge/weighings")
    @PreAuthorize("hasAuthority('SCOPE_finance.inventory.write')")
    ResponseEntity<TicketView> weighing(@RequestHeader("Idempotency-Key") String key, @RequestBody GatewayWeighing in) {
        IdempotencyService.Outcome<TicketView> o = idempotency.execute("weighbridge.weighing", key, in, TicketView.class, () -> tickets.weigh(in));
        return ResponseEntity.ok().header("Idempotent-Replayed", String.valueOf(o.replayed())).body(o.response());
    }

    @Operation(summary = "What the scale screen shows for a registration: company truck, pickup due, ticket in progress")
    @GetMapping("/api/v1/integration/weighbridge/vehicles/{reg}")
    @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('SCOPE_finance.inventory.write')")
    Map<String, Object> vehicle(@PathVariable String reg) {
        return tickets.lookup(reg);
    }
}
