package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.idempotency.IdempotencyService;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * For the weighbridge software (SmartPort's "Databridge" role): it posts each ticket under its own number,
 * once when the first weight is taken and again with the second, or once complete. Posting a ticket again is
 * safe; a recorded weight that comes back different is refused (409), because weights never change. The site
 * gateway also reports a heartbeat, so the screens can tell a quiet scale from a broken connection.
 */
@Tag(name = "Integration")
@RestController
class WeighbridgeIntegrationController {

    private static final Set<String> SCALE_PC_CLIENTS = Set.of("weighbridge-entry", "weighbridge-exit");

    private final Tickets tickets;
    private final IdempotencyService idempotency;
    private final GatewayMonitor monitor;

    WeighbridgeIntegrationController(Tickets tickets, IdempotencyService idempotency, GatewayMonitor monitor) {
        this.tickets = tickets;
        this.idempotency = idempotency;
        this.monitor = monitor;
    }

    @Operation(summary = "A ticket from the weighbridge software (cement dispatch or material receipt)",
            description = "ticketNo is the software's own number. operation is DISPATCH (cement out; send loadingSlipRef, the slip number or "
                    + "QR token, or the registration on a released slip is used) or RECEIPT (material in; send supplierCode and itemCode, or "
                    + "the company truck's booked pickup is used). Send gross and tare in kg as they are taken; date is the software's "
                    + "weighing time. A ticket that can't do its job yet is still recorded and says why (outcome).")
    @PostMapping("/api/v1/integration/weighbridge/tickets")
    @PreAuthorize("hasAnyAuthority('SCOPE_finance.weighbridge.write', 'SCOPE_finance.inventory.write')")
    ResponseEntity<TicketView> ticket(@RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody ScaleTicket in) {
        if (SCALE_PC_CLIENTS.contains(CurrentUserProvider.current().clientId())) {
            throw new AccessDeniedException("Scale PCs send through their own scale endpoints.");
        }
        if (key == null || key.isBlank()) {
            return ResponseEntity.ok(tickets.ingest(in));
        }
        IdempotencyService.Outcome<TicketView> o = idempotency.execute("weighbridge.ticket", key, in, TicketView.class, () -> tickets.ingest(in));
        return ResponseEntity.ok().header("Idempotent-Replayed", String.valueOf(o.replayed())).body(o.response());
    }

    @Operation(summary = "A ticket as recorded, by the weighbridge software's number")
    @GetMapping("/api/v1/integration/weighbridge/tickets/{ticketNo}")
    @PreAuthorize("hasAnyAuthority('SCOPE_finance.read', 'SCOPE_finance.weighbridge.write', 'SCOPE_finance.inventory.write')")
    TicketView get(@PathVariable String ticketNo) {
        return tickets.byNumber(ticketNo).orElseThrow(() -> new NotFoundException("Weighbridge ticket " + ticketNo));
    }

    @Operation(summary = "Gateway heartbeat: source connectivity and durable queue health")
    @PostMapping("/api/v1/integration/weighbridge/heartbeat")
    @PreAuthorize("hasAnyAuthority('SCOPE_finance.weighbridge.write', 'SCOPE_finance.inventory.write')")
    ResponseEntity<Void> heartbeat(@RequestBody GatewayMonitor.Heartbeat in) {
        monitor.heartbeat(in);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "What the plant knows about a registration: last weights, a company truck, a released loading slip")
    @GetMapping("/api/v1/integration/weighbridge/vehicles/{reg}")
    @PreAuthorize("hasAnyAuthority('SCOPE_finance.read', 'SCOPE_finance.weighbridge.write', 'SCOPE_finance.inventory.write')")
    Map<String, Object> vehicle(@PathVariable String reg) {
        return tickets.truck(reg);
    }
}
