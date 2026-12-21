package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The weighbridge ticket of a distributor's truck, on their portal: the same document the weighbridge operator sees, to
 * view, download and print. Only for a truck on one of the signed-in user's own orders (a retailer, only the orders they
 * placed); anyone else's is "not found".
 */
@Tag(name = "Portal: weighbridge tickets", description = "A distributor's own trucks' weighbridge tickets")
@RestController
@RequestMapping("/api/v1/portal/slips/{slipId}/weighing")
@PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
class PortalTicketController {

    private final LoadingApi loading;
    private final Tickets tickets;
    private final TicketDocuments documents;

    PortalTicketController(LoadingApi loading, Tickets tickets, TicketDocuments documents) {
        this.loading = loading;
        this.tickets = tickets;
        this.documents = documents;
    }

    @Operation(summary = "The truck's weighing ticket and where its document stands; ticket is null before the truck is weighed")
    @GetMapping
    Map<String, Object> weighing(@PathVariable UUID slipId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", visible(slipId).map(t -> {
            TicketDocuments.State state = documents.state(t);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.id());
            m.put("ticketNo", t.ticketNo());
            m.put("key", t.version() + "-" + t.outcome() + "-" + state.standing());
            m.put("document", state);
            return m;
        }).orElse(null));
        return out;
    }

    @Operation(summary = "The truck's weighbridge ticket as a PDF")
    @GetMapping("/ticket.pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID slipId, @RequestParam(defaultValue = "false") boolean download) {
        TicketView t = ticket(slipId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? "attachment" : "inline") + "; filename=\"" + TicketDocuments.fileName(t) + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(documents.pdf(t.id()));
    }

    @Operation(summary = "The truck's weighbridge ticket's page as a PNG, for showing it on the portal")
    @GetMapping("/ticket.png")
    ResponseEntity<byte[]> image(@PathVariable UUID slipId, @RequestParam(defaultValue = "144") int dpi) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(documents.image(ticket(slipId).id(), dpi));
    }

    private java.util.Optional<TicketView> visible(UUID slipId) {
        loading.portalSlip(slipId);
        return tickets.forSlip(slipId);
    }

    private TicketView ticket(UUID slipId) {
        return visible(slipId).orElseThrow(() -> NotFoundException.of("Weighbridge ticket", slipId));
    }
}
