package com.pms.finance.fleet.internal;

import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.DeliveredInput;
import com.pms.finance.fleet.internal.Appointments.LoadedInput;
import com.pms.finance.fleet.internal.FuelRequests.FuelView;
import com.pms.finance.fleet.internal.FuelRequests.RequestInput;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

@Tag(name = "Driver", description = "A company driver's own trips, from their phone")
@RestController
@RequestMapping("/api/v1/driver")
@PreAuthorize("hasAuthority('PERM_DRIVER_APP')")
class DriverController {

    private final DriverApp app;

    DriverController(DriverApp app) {
        this.app = app;
    }

    @Operation(summary = "The driver's trips (out, coming up, lately finished) and fuel requests")
    @GetMapping("/me")
    Map<String, Object> home() {
        return app.home();
    }

    @GetMapping("/trips/{id}")
    Map<String, Object> trip(@PathVariable UUID id) {
        return app.trip(id);
    }

    @Operation(summary = "Ways to drive from the plant to where the trip goes, through any points tapped on the map")
    @PostMapping("/trips/{id}/route/plan")
    RoutePlanner.Planned plan(@PathVariable UUID id, @RequestBody FleetTripsController.TripPlanInput in) {
        return app.plan(id, in == null ? null : in.via(), in == null ? null : in.to());
    }

    @Operation(summary = "The points that keep Google Maps on the trip's approved route (back=true: the way back to the plant)")
    @GetMapping("/trips/{id}/route/google")
    GoogleMaps.Way google(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean back) {
        return app.google(id, back);
    }

    @Operation(summary = "Choose the trip's route; a supervisor or the appointments office approves it")
    @PostMapping("/trips/{id}/route")
    TripRoutes.TripRouteView propose(@PathVariable UUID id, @RequestBody TripRoutes.ProposeInput in) {
        return app.propose(id, in);
    }

    @Operation(summary = "The truck's positions from the phone while the trip is out")
    @PostMapping("/trips/{id}/positions")
    Tracking.Accepted positions(@PathVariable UUID id, @RequestBody Tracking.PositionsInput in) {
        return app.positions(id, in);
    }

    @PostMapping("/trips/{id}/loaded")
    AppointmentView loaded(@PathVariable UUID id, @RequestBody LoadedInput in) {
        return app.loaded(id, in);
    }

    @Operation(summary = "The cement was handed over: who received it, where, and a photo of the signed waybill")
    @PostMapping("/trips/{id}/delivered")
    AppointmentView delivered(@PathVariable UUID id, @RequestBody DeliveredInput in) {
        return app.delivered(id, in);
    }

    @PostMapping("/trips/{id}/errand-done")
    AppointmentView errandDone(@PathVariable UUID id, @RequestBody ErrandInput in) {
        return app.errandDone(id, in == null ? null : in.note(), in == null ? null : in.lat(), in == null ? null : in.lng());
    }

    @Operation(summary = "Report an incident with this trip's truck (breakdown, accident, tyre or other) with up to 3 photos")
    @PostMapping("/trips/{id}/breakdown")
    @ResponseStatus(HttpStatus.CREATED)
    Breakdowns.BreakdownDetail breakdown(@PathVariable UUID id, @RequestBody Breakdowns.ReportInput in) {
        return app.breakdown(id, in);
    }

    @Operation(summary = "The trucks the driver may ask fuel for")
    @GetMapping("/trucks")
    List<Map<String, Object>> trucks() {
        return app.trucks();
    }

    @PostMapping("/fuel")
    @ResponseStatus(HttpStatus.CREATED)
    FuelView requestFuel(@RequestBody RequestInput in) {
        return app.requestFuel(in);
    }

    @Operation(summary = "The photo of the odometer sent with one of the driver's fuel requests")
    @GetMapping("/fuel/{id}/odometer-photo")
    ResponseEntity<byte[]> odometerPhoto(@PathVariable UUID id) {
        Appointments.Photo p = app.odometerPhoto(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + p.fileName() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(p.bytes());
    }

    @PostMapping("/fuel/{id}/cancel")
    FuelView cancelFuel(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return app.cancelFuel(id, body == null ? null : body.get("reason"));
    }

    record ErrandInput(String note, Double lat, Double lng) {
    }
}
