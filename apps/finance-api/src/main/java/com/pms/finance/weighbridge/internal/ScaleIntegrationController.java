package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.idempotency.IdempotencyService;
import com.pms.finance.weighbridge.internal.Scales.Heartbeat;
import com.pms.finance.weighbridge.internal.Scales.ScaleHello;
import com.pms.finance.weighbridge.internal.Scales.Intake;
import com.pms.finance.weighbridge.internal.Scales.ScaleTicketPage;
import com.pms.finance.weighbridge.internal.Scales.ScaleTicketView;
import com.pms.finance.weighbridge.internal.Scales.ScaleView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * For the two scale PCs, entry and exit ({@code scaleId} {@code entry} or {@code exit}). Each sends its tickets under its
 * own numbers, SmartPort's way: POST a ticket when its weight is taken, PUT the same number again to add what was missing,
 * GET it back, and list them as {@code {data, count, page, size}}. Field names may be the plant's, snake_case or Databridge's
 * PascalCase; unknown fields are refused. A PC sends with its own service account, which the plant binds to its scale.
 */
@Tag(name = "Integration")
@RestController
@RequestMapping("/api/v1/integration/scales/{scaleId}")
@PreAuthorize("hasAnyAuthority('SCOPE_finance.weighbridge.write', 'SCOPE_finance.inventory.write')")
class ScaleIntegrationController {

    private final Scales scales;
    private final IdempotencyService idempotency;

    ScaleIntegrationController(Scales scales, IdempotencyService idempotency) {
        this.scales = scales;
        this.idempotency = idempotency;
    }

    @Operation(summary = "A scale PC checking in: the scale the plant takes it for, its connection state and the plant's clock")
    @GetMapping
    ScaleHello hello(@PathVariable String scaleId) {
        return scales.hello(scaleId);
    }

    @Operation(summary = "A scale PC's heartbeat: whether its scale software answers, and its own queue",
            description = "Send after each scan, and every 30 seconds when idle. Without one for 120 seconds the plant shows the scale offline. "
                    + "All fields are optional: sourceReachable defaults to true and the counts to 0.")
    @PostMapping("/heartbeat")
    ScaleView heartbeat(@PathVariable String scaleId, @RequestBody(required = false) Heartbeat in) {
        return scales.heartbeat(scaleId, in == null ? new Heartbeat(null, null, null, null, null) : in);
    }

    @Operation(summary = "A ticket from the scale PC, under its own number",
            description = "201 when the number is new, 200 when it was already received (sending the same again changes nothing). "
                    + "A recorded weight that comes back different is refused with 409. The entry PC's weighing opens the visit's "
                    + "ticket; the exit PC's completes it, and its answer is that visit. An Idempotency-Key is optional.")
    @PostMapping("/tickets")
    ResponseEntity<ScaleTicketView> submit(@PathVariable String scaleId,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                           @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                                                   content = @Content(schema = @Schema(implementation = ScaleWeighing.class)))
                                           @RequestBody Map<String, Object> in) {
        return answer(scaleId, key, in, () -> scales.submit(scaleId, null, in));
    }

    @Operation(summary = "The same ticket again, with the weight or status the PC has added",
            description = "As POST, with the ticket number in the address; a ticketNo in the body must agree with it.")
    @PutMapping("/tickets/{ticketNo}")
    ResponseEntity<ScaleTicketView> update(@PathVariable String scaleId, @PathVariable String ticketNo,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                           @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                                                   content = @Content(schema = @Schema(implementation = ScaleWeighing.class)))
                                           @RequestBody Map<String, Object> in) {
        return answer(scaleId, key, in, () -> scales.submit(scaleId, ticketNo, in));
    }

    @Operation(summary = "A ticket as the plant recorded it, by the scale PC's own number")
    @GetMapping("/tickets/{ticketNo}")
    ScaleTicketView ticket(@PathVariable String scaleId, @PathVariable String ticketNo) {
        return scales.ticket(scaleId, ticketNo);
    }

    @Operation(summary = "The scale PC's tickets as the plant has them, to reconcile",
            description = "Newest change first (sort=oldest to work through them in order). from and to (ISO 8601, to exclusive) bound when "
                    + "the plant received or last updated them; q finds a ticket number or truck. size is up to 200.")
    @GetMapping("/tickets")
    ScaleTicketPage tickets(@PathVariable String scaleId, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                 @RequestParam(required = false) String q, @RequestParam(required = false) String sort) {
        return scales.tickets(scaleId, page, size, from, to, q, sort);
    }

    @Operation(summary = "What the plant knows about a truck: last weights, a company truck, a released loading slip")
    @GetMapping("/vehicles/{reg}")
    Map<String, Object> vehicle(@PathVariable String scaleId, @PathVariable String reg) {
        return scales.vehicle(scaleId, reg);
    }

    private ResponseEntity<ScaleTicketView> answer(String scaleId, String key, Map<String, Object> in, java.util.function.Supplier<Intake> work) {
        if (key == null || key.isBlank()) {
            Intake i = work.get();
            return ResponseEntity.status(i.created() ? HttpStatus.CREATED : HttpStatus.OK).body(i.ticket());
        }
        IdempotencyService.Outcome<Intake> o = idempotency.execute("weighbridge.scale." + scaleId.strip().toLowerCase(java.util.Locale.ROOT),
                key, in, Intake.class, work);
        return ResponseEntity.status(o.response().created() && !o.replayed() ? HttpStatus.CREATED : HttpStatus.OK)
                .header("Idempotent-Replayed", String.valueOf(o.replayed())).body(o.response().ticket());
    }

    /** The fields a scale PC sends (documentation only; the body is read field by field, aliases included). */
    @Schema(name = "ScaleWeighing", description = "A weighing from a scale PC. Aliases accepted: ticket_no/TicketNo, gh_truck_no/GhTruckNo, "
            + "Date, Gross, Tare, Net, Weight, Operation/movement_type, Status, loading_slip_ref, supplier_code, item_code, Material, "
            + "waybill_no, waybill_kg, appointment_no, Driver, driver_phone, trailer_no, Operator, scale_name, Bridge.")
    record ScaleWeighing(
            @Schema(description = "The PC's own ticket number: letters, digits, dots, dashes or slashes, up to 48", example = "104502") String ticketNo,
            @Schema(description = "When the scale took the weight. Without a time zone it is Ghana time; without it, when it arrives",
                    example = "2026-12-11T09:12:00Z") String date,
            @Schema(description = "The registration as on the plate", example = "GR 4521-22") String vehicleReg,
            @Schema(description = "DISPATCH (cement out) or RECEIPT (material in); CEMENT_DISPATCH, SUPPLIER_RECEIPT and COMPANY_COLLECTION also",
                    example = "DISPATCH") String operation,
            @Schema(description = "Loaded weight in kg, 500 to 150,000, to 0.1 kg; 0 or empty when not taken yet") BigDecimal gross,
            @Schema(description = "Empty weight in kg; 0 or empty when not taken yet", example = "14880") BigDecimal tare,
            @Schema(description = "The single reading this scale took, when the software doesn't say gross or tare: the scale's bridge decides") BigDecimal weight,
            @Schema(description = "Optional; with both weights it must be gross less tare") BigDecimal net,
            @Schema(description = "The software's state: Pending, Exited or Flagged", example = "Pending") String status,
            @Schema(description = "A cement truck's loading slip number or QR token", example = "LS-2026-000144") String loadingSlipRef,
            @Schema(description = "A delivery's supplier code") String supplierCode,
            @Schema(description = "A delivery's material code") String itemCode,
            @Schema(description = "A delivery's material name, when there is no code") String material,
            @Schema(description = "The supplier's waybill number") String waybillNo,
            @Schema(description = "The weight on the supplier's waybill, kg") BigDecimal waybillKg,
            @Schema(description = "A company truck's pickup appointment number") String appointmentNo,
            String driver, String driverPhone, String trailerNo,
            @Schema(description = "Who weighed the truck") String operator,
            @Schema(description = "The scale's own name; the plant's name for the scale when not sent") String scaleName,
            @Schema(description = "Optional: ENTRY or EXIT, and it must be this scale's") String bridge,
            @Schema(description = "Must be false or absent: a typed weight goes to Manual entry") Boolean manual) {
    }
}
