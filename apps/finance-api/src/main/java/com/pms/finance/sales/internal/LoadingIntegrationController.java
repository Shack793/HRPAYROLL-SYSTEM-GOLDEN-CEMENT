package com.pms.finance.sales.internal;

import com.pms.finance.platform.idempotency.IdempotencyService;
import com.pms.finance.sales.internal.LoadingService.GateCheck;
import com.pms.finance.sales.internal.LoadingService.Loaded;
import com.pms.finance.sales.internal.LoadingService.WeighIn;
import com.pms.finance.sales.internal.LoadingService.WeighOut;
import com.pms.finance.sales.internal.LoadingService.WeighOutResult;
import com.pms.finance.sales.internal.Sales.SlipView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * For the weighbridge, gate and packing systems. A loading slip is named by its number
 * (LS-2026-000123) or by the token in its QR code. Weighbridge calls are safe to repeat: send an
 * Idempotency-Key, and a slip already past a step answers with where it is now.
 */
@Tag(name = "Integration")
@RestController
public class LoadingIntegrationController {

    private static final String WRITE = "hasAuthority('SCOPE_finance.billable-events.write') or hasAuthority('PERM_BILLING_RUN')";

    private final LoadingService loading;
    private final IdempotencyService idempotency;
    private final JdbcClient jdbc;

    public LoadingIntegrationController(LoadingService loading, IdempotencyService idempotency, JdbcClient jdbc) {
        this.loading = loading;
        this.idempotency = idempotency;
        this.jdbc = jdbc;
    }

    @Operation(summary = "Trucks expected on a day (for the gate and weighbridge screens)")
    @GetMapping("/api/v1/integration/loading-slips")
    @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_SALES_VIEW')")
    public List<SlipView> expected(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                   @RequestParam(required = false) String status) {
        return jdbc.sql(LoadingService.SLIP_SELECT + """
                 WHERE coalesce(l.collect_on, o.scheduled_date) = coalesce(CAST(:d AS date), current_date) AND l.status <> 'CANCELLED'
                   AND (CAST(:s AS text) IS NULL OR l.status = :s)
                 ORDER BY l.loading_point NULLS LAST, o.order_no, l.truck_seq""")
                .param("d", date).param("s", status == null || status.isBlank() ? null : status.toUpperCase()).query(SlipView.class).list();
    }

    @Operation(summary = "Look up a loading slip at the gate: may this truck come in?")
    @GetMapping("/api/v1/integration/loading-slips/{ref}")
    @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_SALES_VIEW')")
    public GateCheck gate(@PathVariable String ref) {
        return loading.gate(ref);
    }

    @Operation(summary = "The truck was weighed empty (tare)",
            description = "Moves the order to loading. Rejected if the slip is cancelled, the order isn't confirmed, or the truck isn't the one on the slip.")
    @PostMapping("/api/v1/integration/loading-slips/{ref}/weighed-in")
    @PreAuthorize(WRITE)
    public ResponseEntity<SlipView> weighedIn(@PathVariable String ref, @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                              @RequestBody WeighIn in) {
        return once("weighed-in", ref, key, in, SlipView.class, () -> loading.weighedIn(ref, in));
    }

    @Operation(summary = "Packing put the bags on the truck (optional; bulk tankers skip it)")
    @PostMapping("/api/v1/integration/loading-slips/{ref}/loaded")
    @PreAuthorize(WRITE)
    public ResponseEntity<SlipView> loaded(@PathVariable String ref, @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                           @RequestBody Loaded in) {
        return once("loaded", ref, key, in, SlipView.class, () -> loading.loaded(ref, in));
    }

    @Operation(summary = "The truck was weighed full (gross)",
            description = "Within tolerance of the slip the load is billed and the truck may leave (held=false). Outside it the truck "
                    + "is held for the sales manager (held=true, with the reason): don't let it leave.")
    @PostMapping("/api/v1/integration/loading-slips/{ref}/weighed-out")
    @PreAuthorize(WRITE)
    public ResponseEntity<WeighOutResult> weighedOut(@PathVariable String ref, @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                     @RequestBody WeighOut in) {
        return once("weighed-out", ref, key, in, WeighOutResult.class, () -> loading.weighedOut(ref, in));
    }

    private <T> ResponseEntity<T> once(String step, String ref, String key, Object in, Class<T> type, java.util.function.Supplier<T> work) {
        if (key == null || key.isBlank()) {
            return ResponseEntity.ok(work.get());
        }
        IdempotencyService.Outcome<T> o = idempotency.execute("loading-slip." + step, key, Map.of("ref", ref, "body", in), type, work);
        return ResponseEntity.ok().header("Idempotent-Replayed", String.valueOf(o.replayed())).body(o.response());
    }
}
