package com.pms.finance.fleet.internal;

import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.fleet.internal.FleetRegister.DriverEvent;
import com.pms.finance.fleet.internal.FleetRegister.DriverView;
import com.pms.finance.fleet.internal.FleetRegister.EventInput;
import com.pms.finance.fleet.internal.FuelRequests.DecideInput;
import com.pms.finance.fleet.internal.FuelRequests.Fill;
import com.pms.finance.fleet.internal.FuelRequests.FuelView;
import com.pms.finance.fleet.internal.FuelRequests.IssueInput;
import com.pms.finance.fleet.internal.FuelRequests.RequestInput;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceInput;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceView;
import com.pms.finance.fleet.internal.RouteLibrary.RouteInput;
import com.pms.finance.fleet.internal.RouteLibrary.RouteView;
import com.pms.finance.fleet.internal.TripRoutes.Options;
import com.pms.finance.fleet.internal.TripRoutes.ProposeInput;
import com.pms.finance.fleet.internal.TripRoutes.TripRouteView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Fleet: routes, tracking and fuel", description = "Places and routes on the map, trip routes and their approval, live tracking, fuel and drivers")
@RestController
@RequestMapping("/api/v1/operations")
@PreAuthorize("hasAnyAuthority('PERM_APPOINTMENTS_MANAGE', 'PERM_FLEET_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_FLEET_APPROVE', "
        + "'PERM_FLEET_TRACK', 'PERM_FUEL_REQUEST', 'PERM_FUEL_ISSUE')")
class FleetTripsController {

    private final RouteLibrary library;
    private final TripRoutes tripRoutes;
    private final Tracking tracking;
    private final FuelRequests fuel;
    private final FleetRegister register;
    private final GoogleMaps google;

    FleetTripsController(RouteLibrary library, TripRoutes tripRoutes, Tracking tracking, FuelRequests fuel, FleetRegister register, GoogleMaps google) {
        this.library = library;
        this.tripRoutes = tripRoutes;
        this.tracking = tracking;
        this.fuel = fuel;
        this.register = register;
        this.google = google;
    }

    /* ================================================================ places */

    @Operation(summary = "Places on the map: the plant first (all=true adds those no longer used)")
    @GetMapping("/fleet/places")
    List<PlaceView> places(@RequestParam(defaultValue = "false") boolean all) {
        return library.places(all);
    }

    @PostMapping("/fleet/places")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    PlaceView addPlace(@RequestBody PlaceInput in) {
        return library.savePlace(null, in);
    }

    @PatchMapping("/fleet/places/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    PlaceView updatePlace(@PathVariable UUID id, @RequestBody PlaceInput in) {
        return library.savePlace(id, in);
    }

    @Operation(summary = "Find a place by name: saved places, then the map's place search")
    @GetMapping("/fleet/places/search")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    List<RoutePlanner.Found> search(@RequestParam String q) {
        return library.search(q);
    }

    /* ================================================================ routes */

    @Operation(summary = "Saved routes (status ACTIVE, RETIRED or ALL; placeId: those starting or ending there)")
    @GetMapping("/fleet/routes")
    List<RouteView> routes(@RequestParam(required = false) String status, @RequestParam(required = false) UUID placeId) {
        return library.routes(status, placeId);
    }

    @GetMapping("/fleet/routes/{id}")
    RouteView route(@PathVariable UUID id) {
        return library.route(id);
    }

    @Operation(summary = "Ways to drive through the points (lat, lng), fastest first; straight lines when the road router is off")
    @PostMapping("/fleet/routes/plan")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    RoutePlanner.Planned plan(@RequestBody PlanInput in) {
        return library.plan(in == null ? null : in.points());
    }

    @PostMapping("/fleet/routes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    RouteView addRoute(@RequestBody RouteInput in) {
        return library.saveRoute(null, in);
    }

    @PatchMapping("/fleet/routes/{id}")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    RouteView updateRoute(@PathVariable UUID id, @RequestBody RouteInput in) {
        return library.saveRoute(id, in);
    }

    @PostMapping("/fleet/routes/{id}/retire")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    RouteView retire(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return library.retire(id, body == null ? null : body.get("reason"));
    }

    /* ================================================================ a trip's route */

    @Operation(summary = "A trip's route: the saved routes that fit, the route waiting or approved, and those chosen before")
    @GetMapping("/appointments/{id}/route")
    Options tripRoute(@PathVariable UUID id) {
        return tripRoutes.options(id);
    }

    @Operation(summary = "The points that keep Google Maps on the trip's route, approved or waiting (back=true: the way back to the plant)")
    @GetMapping("/appointments/{id}/route/google")
    GoogleMaps.Way google(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean back) {
        return google.way(id, back, false);
    }

    @Operation(summary = "Ways to drive from the plant to where the trip goes, through any points chosen")
    @PostMapping("/appointments/{id}/route/plan")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    RoutePlanner.Planned planTrip(@PathVariable UUID id, @RequestBody TripPlanInput in) {
        return tripRoutes.plan(id, in == null ? null : in.via(), in == null ? null : in.to());
    }

    @Operation(summary = "Choose the trip's route for the driver; it waits for someone else's approval")
    @PostMapping("/appointments/{id}/route")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    TripRouteView propose(@PathVariable UUID id, @RequestBody ProposeInput in) {
        return tripRoutes.propose(id, in);
    }

    @PostMapping("/fleet/trip-routes/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_FLEET_APPROVE')")
    TripRouteView approveRoute(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        return tripRoutes.approve(id, body == null ? null : body.get("note"));
    }

    @PostMapping("/fleet/trip-routes/{id}/reject")
    @PreAuthorize("hasAuthority('PERM_FLEET_APPROVE')")
    TripRouteView rejectRoute(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return tripRoutes.reject(id, body == null ? null : body.get("note"));
    }

    /* ================================================================ approvals */

    @Operation(summary = "Routes and fuel requests waiting for a decision")
    @GetMapping("/fleet/approvals")
    @PreAuthorize("hasAuthority('PERM_FLEET_APPROVE')")
    Map<String, Object> approvals() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("routes", tripRoutes.waiting());
        out.put("fuel", fuel.list("PENDING", null, null, null, null));
        return out;
    }

    @Operation(summary = "How many routes and fuel requests wait, and how many trucks out need attention")
    @GetMapping("/fleet/approvals/counts")
    Map<String, Object> counts() {
        long routes = tripRoutes.waitingCount();
        long fuelWaiting = fuel.waitingCount();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("routes", routes);
        out.put("fuel", fuelWaiting);
        out.put("total", routes + fuelWaiting);
        out.put("attention", tracking.attention());
        return out;
    }

    /* ================================================================ tracking */

    @Operation(summary = "Trucks out now and between loads, and today's departures, with where they are")
    @GetMapping("/fleet/live")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_TRACK', 'PERM_OPERATIONS_OVERSIGHT')")
    List<Tracking.LiveTrip> live() {
        return tracking.live();
    }

    @Operation(summary = "One trip: where the truck is, its route, its trail and its timeline")
    @GetMapping("/fleet/live/{appointmentId}")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_TRACK', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_APPOINTMENTS_MANAGE')")
    Tracking.TripDetail liveTrip(@PathVariable UUID appointmentId) {
        return tracking.trip(appointmentId);
    }

    /* ================================================================ fuel */

    @Operation(summary = "Fuel requests (status PENDING, APPROVED, OPEN, ISSUED, REJECTED, CANCELLED or ALL)")
    @GetMapping("/fleet/fuel")
    List<FuelView> fuel(@RequestParam(required = false) String status, @RequestParam(required = false) UUID vehicleId,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return fuel.list(status, vehicleId, null, from, to);
    }

    @GetMapping("/fleet/fuel/summary")
    Map<String, Object> fuelSummary() {
        return fuel.summary();
    }

    @Operation(summary = "The photo of the odometer sent with a fuel request")
    @GetMapping("/fleet/fuel/{id}/odometer-photo")
    ResponseEntity<byte[]> odometerPhoto(@PathVariable UUID id) {
        Appointments.Photo p = fuel.odometerPhoto(id).orElseThrow(() -> NotFoundException.of("Odometer photo", id));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + p.fileName() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(p.bytes());
    }

    @GetMapping("/fleet/fuel/{id}")
    FuelView fuelRequest(@PathVariable UUID id) {
        return fuel.get(id);
    }

    @PostMapping("/fleet/fuel")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FUEL_REQUEST')")
    FuelView requestFuel(@RequestBody RequestInput in) {
        return fuel.request(in, null);
    }

    @PostMapping("/fleet/fuel/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_FLEET_APPROVE')")
    FuelView approveFuel(@PathVariable UUID id, @RequestBody(required = false) DecideInput in) {
        return fuel.approve(id, in);
    }

    @PostMapping("/fleet/fuel/{id}/reject")
    @PreAuthorize("hasAuthority('PERM_FLEET_APPROVE')")
    FuelView rejectFuel(@PathVariable UUID id, @RequestBody DecideInput in) {
        return fuel.reject(id, in);
    }

    @PostMapping("/fleet/fuel/{id}/issue")
    @PreAuthorize("hasAuthority('PERM_FUEL_ISSUE')")
    FuelView issueFuel(@PathVariable UUID id, @RequestBody IssueInput in) {
        return fuel.issue(id, in);
    }

    @PostMapping("/fleet/fuel/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('PERM_FUEL_REQUEST', 'PERM_FUEL_ISSUE')")
    FuelView cancelFuel(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return fuel.cancel(id, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "A truck's fuel log: each fill with the kilometres since the last and what that makes per litre")
    @GetMapping("/fleet/vehicles/{id}/fuel")
    List<Fill> fills(@PathVariable UUID id) {
        return fuel.fills(id);
    }

    /* ================================================================ drivers */

    @Operation(summary = "A driver's record, log, recent trips, fuel and breakdowns, and the last 90 days in numbers")
    @GetMapping("/fleet/drivers/{id}/profile")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
    Map<String, Object> profile(@PathVariable UUID id) {
        return register.profile(id);
    }

    @PostMapping("/fleet/drivers/{id}/events")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    DriverEvent addEvent(@PathVariable UUID id, @RequestBody EventInput in) {
        return register.addEvent(id, in);
    }

    @Operation(summary = "Link the driver to a sign-in with the driver role (userId null unlinks)")
    @PutMapping("/fleet/drivers/{id}/sign-in")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    DriverView linkSignIn(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return register.linkSignIn(id, body == null ? null : body.get("userId"));
    }

    @Operation(summary = "Sign-ins with the driver role, and the driver each is linked to")
    @GetMapping("/fleet/driver-sign-ins")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    List<Map<String, Object>> signIns() {
        return register.driverSignIns();
    }

    record PlanInput(List<double[]> points) {
    }

    record TripPlanInput(List<double[]> via, double[] to) {
    }
}
