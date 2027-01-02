package com.pms.finance.weighbridge.internal;

import com.pms.finance.weighbridge.internal.Tickets.ManualEntry;
import com.pms.finance.weighbridge.internal.Tickets.Match;
import com.pms.finance.weighbridge.internal.Tickets.Review;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The weighbridge screens: the live feed of tickets from the weighbridge software and Manual Entry, Manual Records
 * with the supervisor's review, and the day's register. The software itself sends tickets through the integration API.
 */
@Tag(name = "Weighbridge", description = "Weighbridge tickets: from the weighbridge software and by Manual Entry")
@RestController
@RequestMapping("/api/v1/operations/weighbridge")
@PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class WeighbridgeController {

    private final Waybills waybills;
    private final Tickets tickets;
    private final Register register;
    private final GatewayMonitor monitor;
    private final Bridges bridges;
    private final Scales scales;
    private final TicketDocuments ticketDocuments;

    WeighbridgeController(Tickets tickets, Register register, GatewayMonitor monitor, Waybills waybills, Bridges bridges, Scales scales,
                          TicketDocuments ticketDocuments) {
        this.ticketDocuments = ticketDocuments;
        this.bridges = bridges;
        this.scales = scales;
        this.waybills = waybills;
        this.tickets = tickets;
        this.register = register;
        this.monitor = monitor;
    }

    @Operation(summary = "Is the weighbridge software connected: each scale PC and gateway's heartbeat, and the latest tickets sent")
    @GetMapping("/connection")
    Map<String, Object> connection() {
        Map<String, Object> out = new java.util.LinkedHashMap<>(monitor.status());
        out.put("scales", scales.list());
        return out;
    }

    @Operation(summary = "The scale PCs, entry and exit: their connection and the service account each sends with")
    @GetMapping("/scales")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_SETTINGS_EDIT')")
    java.util.List<Scales.ScaleView> scales() {
        return scales.list();
    }

    @Operation(summary = "Name a scale PC, bind it to its service account, or switch it off (a switched-off scale's tickets are refused)")
    @org.springframework.web.bind.annotation.PatchMapping("/scales/{scaleId}")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    Scales.ScaleView scale(@PathVariable String scaleId, @RequestBody Scales.Settings in) {
        return scales.update(scaleId, in);
    }

    @Operation(summary = "The entry and exit weighbridges: trucks each is waiting for, and what each weighed in the last 12 hours")
    @GetMapping("/bridges")
    Map<String, Object> bridges() {
        return bridges.board();
    }

    @Operation(summary = "Live figures: today against the same time yesterday, hour by hour, and what is waiting")
    @GetMapping("/summary")
    Map<String, Object> summary() {
        return tickets.summary();
    }

    @Operation(summary = "Tickets by weighing date. outcome ATTENTION lists tickets that couldn't do their job yet")
    @GetMapping("/tickets")
    List<TicketView> list(@RequestParam(required = false) String q, @RequestParam(required = false) String operation,
                          @RequestParam(required = false) String source, @RequestParam(required = false) String outcome,
                          @RequestParam(required = false) String review,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(required = false) Boolean voided) {
        return tickets.list(new Tickets.Filter(q, operation, source, outcome, review, from, to, voided));
    }

    @Operation(summary = "A ticket with its history, any ticket it corrects or was corrected by, and where its ticket document stands")
    @GetMapping("/tickets/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(tickets.detail(id));
        out.put("document", ticketDocuments.state((TicketView) out.get("ticket")));
        return out;
    }

    @Operation(summary = "The weighbridge ticket as a PDF: issued once the weighing is complete, drawn as it stands before then")
    @GetMapping("/tickets/{id}/ticket.pdf")
    ResponseEntity<byte[]> ticketDocument(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean download) {
        byte[] pdf = ticketDocuments.pdf(id);
        String name = TicketDocuments.fileName(tickets.get(id));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? "attachment" : "inline") + "; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(pdf);
    }

    @Operation(summary = "The weighbridge ticket's page as a PNG, for showing it in the app")
    @GetMapping("/tickets/{id}/ticket.png")
    ResponseEntity<byte[]> ticketImage(@PathVariable UUID id, @RequestParam(defaultValue = "144") int dpi) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(ticketDocuments.image(id, dpi));
    }

    @Operation(summary = "Whether the truck's waybill can be printed, and the seals and licence it carries")
    @GetMapping("/tickets/{id}/waybill")
    Waybills.WaybillState waybillState(@PathVariable UUID id) {
        return waybills.state(id);
    }

    @Operation(summary = "Record the seals and the driver's licence before the waybill is first printed")
    @PutMapping("/tickets/{id}/waybill")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_RAW_MATERIALS_MANAGE')")
    Waybills.WaybillState waybillDetails(@PathVariable UUID id, @RequestBody Waybills.WaybillDetails in) {
        return waybills.details(id, in);
    }

    @GetMapping("/tickets/{id}/waybill.pdf")
    ResponseEntity<byte[]> waybill(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"waybill.pdf\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(waybills.pdf(id));
    }

    @Operation(summary = "A manual entry's evidence photo")
    @GetMapping("/tickets/{id}/photo")
    ResponseEntity<byte[]> photo(@PathVariable UUID id) {
        return tickets.photo(id).map(p -> ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + p.fileName().replace("\"", "") + "\"")
                        .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600").body(p.bytes()))
                .orElse(ResponseEntity.notFound().build());
    }

    @Operation(summary = "Manual Entry on typing a registration: the truck's last weights, a released slip, a possible duplicate")
    @GetMapping("/truck")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
    Map<String, Object> truck(@RequestParam String reg) {
        return tickets.truck(reg);
    }

    @Operation(summary = "Manual Entry's loading-slip search: slips still to leave first, then those already dispatched")
    @GetMapping("/slips")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
    List<Tickets.SlipMatch> slips(@RequestParam(required = false) String q) {
        return tickets.searchSlips(q);
    }

    @Operation(summary = "On scanning a loading slip: the slip, whether its truck may be dispatched, and its tickets")
    @GetMapping("/slip")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
    Map<String, Object> slip(@RequestParam String ref) {
        return tickets.lookupSlip(ref);
    }

    @Operation(summary = "Raw-material suppliers a receipt can name")
    @GetMapping("/suppliers")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
    List<Map<String, Object>> suppliers() {
        return register.suppliers();
    }

    @Operation(summary = "How far a typed loaded weight may be from the expected one before it needs a reason")
    @GetMapping("/manual/gross-tolerance")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_VIEW', 'PERM_WEIGHBRIDGE_RECORD')")
    Map<String, Object> grossTolerance() {
        return tickets.grossTolerance();
    }

    @Operation(summary = "Set the loaded-weight tolerance (plant manager, weighbridge supervisor)")
    @PutMapping("/manual/gross-tolerance")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    Map<String, Object> grossTolerance(@RequestBody Map<String, java.math.BigDecimal> body) {
        return tickets.grossTolerance(body.get("toleranceKg"));
    }

    @Operation(summary = "Log a ticket by hand (scale down, camera failure, the weighbridge software offline)")
    @PostMapping("/manual")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    TicketView manual(@RequestBody ManualEntry in) {
        return tickets.manual(in);
    }

    @Operation(summary = "Manual records: headline figures for a period")
    @GetMapping("/manual/stats")
    Map<String, Object> manualStats(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return tickets.manualStats(from, to);
    }

    @Operation(summary = "Manual entries that look like another ticket for the same truck, ranked for a person to resolve")
    @GetMapping("/manual/duplicates")
    List<Map<String, Object>> duplicates(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) Integer windowMinutes) {
        return tickets.duplicates(from, to, windowMinutes);
    }

    @Operation(summary = "The supervisor approves or rejects manual entries, one or many")
    @PostMapping("/manual/review")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    Map<String, Object> review(@RequestBody Review in) {
        List<Map<String, Object>> results = tickets.review(in);
        return Map.of("results", results, "ok", results.stream().filter(r -> Boolean.TRUE.equals(r.get("ok"))).count(),
                "failed", results.stream().filter(r -> !Boolean.TRUE.equals(r.get("ok"))).count());
    }

    @Operation(summary = "Void a manual entry, with the reason (its operator while it awaits review, otherwise the supervisor)")
    @PostMapping("/tickets/{id}/void")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_APPROVE')")
    TicketView voidTicket(@PathVariable UUID id, @RequestBody VoidInput in) {
        return tickets.voidTicket(id, in.reason());
    }

    @Operation(summary = "Name a ticket's loading slip or supplier and material, or retry one sales hadn't cleared")
    @PostMapping("/tickets/{id}/match")
    @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_RECORD')")
    TicketView match(@PathVariable UUID id, @RequestBody(required = false) Match in) {
        return tickets.match(id, in);
    }

    @Operation(summary = "The day's weighbridge register: every ticket, cement out, material in, time on site, dispatches against billing")
    @GetMapping("/register")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_REPORTS_VIEW')")
    Map<String, Object> register(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return register.day(date);
    }

    @Operation(summary = "The day's tickets as a CSV file")
    @GetMapping(value = "/register.csv", produces = "text/csv")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_REPORTS_VIEW')")
    ResponseEntity<String> registerCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate d = date != null ? date : register.today();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"weighbridge-register-" + d + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8")).body(register.csv(d));
    }

    @GetMapping(value = "/register.pdf", produces = "application/pdf")
    @PreAuthorize("hasAnyAuthority('PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_REPORTS_VIEW')")
    ResponseEntity<byte[]> registerPdf(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate d = date != null ? date : register.today();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"weighbridge-register-" + d + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF).body(register.pdf(d));
    }

    record VoidInput(String reason) {
    }
}
