package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.fleet.internal.Appointments.ReliefInput;
import com.pms.finance.fleet.internal.Appointments.ReplaceInput;
import com.pms.finance.fleet.internal.Appointments.ReplacementOptions;
import com.pms.finance.fleet.internal.Breakdowns.BreakdownDetail;
import com.pms.finance.fleet.internal.Breakdowns.BreakdownView;
import com.pms.finance.fleet.internal.Breakdowns.ReportInput;
import com.pms.finance.fleet.internal.Breakdowns.ResolveInput;
import com.pms.finance.fleet.internal.Breakdowns.ServiceInput;
import com.pms.finance.fleet.internal.Breakdowns.ServiceView;
import com.pms.finance.fleet.internal.FleetRegister.DriverInput;
import com.pms.finance.fleet.internal.FleetRegister.DriverView;
import com.pms.finance.fleet.internal.FleetRegister.Summary;
import com.pms.finance.fleet.internal.FleetRegister.VehicleInput;
import com.pms.finance.fleet.internal.FleetRegister.VehicleView;
import com.pms.finance.platform.error.NotFoundException;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Fleet and appointments", description = "Company trucks, drivers and trips out")
@RestController
@RequestMapping("/api/v1/operations")
@PreAuthorize("hasAnyAuthority('PERM_APPOINTMENTS_MANAGE', 'PERM_FLEET_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class FleetController {

    /**
     * Seeing the bookings: also the gate, which lets the trucks out and in, and the weighbridge, which weighs them. Booking,
     * changing and moving a booking along stay with the appointments desk (each such endpoint says so itself).
     */
    static final String SEE_BOOKINGS = "hasAnyAuthority('PERM_APPOINTMENTS_MANAGE', 'PERM_FLEET_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', "
            + "'PERM_GATE_RECORD', 'PERM_WEIGHBRIDGE_RECORD')";

    private final FleetRegister register;
    private final Appointments appointments;
    private final Breakdowns breakdowns;
    private final RouteLibrary library;
    private final TripLog log;

    FleetController(FleetRegister register, Appointments appointments, Breakdowns breakdowns, RouteLibrary library, TripLog log) {
        this.register = register;
        this.appointments = appointments;
        this.breakdowns = breakdowns;
        this.library = library;
        this.log = log;
    }

    @Operation(summary = "Trucks available, in maintenance and out; papers and licences running out")
    @GetMapping("/fleet/summary")
    Summary summary() {
        return register.summary();
    }

    @GetMapping("/fleet/vehicles")
    List<VehicleView> vehicles() {
        return register.vehicles();
    }

    @GetMapping("/fleet/vehicles/{id}")
    VehicleView vehicle(@PathVariable UUID id) {
        return register.vehicle(id);
    }

    @PostMapping("/fleet/vehicles")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    VehicleView addVehicle(@RequestBody VehicleInput in) {
        return register.saveVehicle(null, in);
    }

    @PatchMapping("/fleet/vehicles/{id}")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    VehicleView updateVehicle(@PathVariable UUID id, @RequestBody VehicleInput in) {
        return register.saveVehicle(id, in);
    }

    @GetMapping("/fleet/drivers")
    List<DriverView> drivers() {
        return register.drivers();
    }

    @PostMapping("/fleet/drivers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    DriverView addDriver(@RequestBody DriverInput in) {
        return register.saveDriver(null, in);
    }

    @PatchMapping("/fleet/drivers/{id}")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    DriverView updateDriver(@PathVariable UUID id, @RequestBody DriverInput in) {
        return register.saveDriver(id, in);
    }

    @Operation(summary = "Appointments by departure date (default: the last week and the next month); with all=true and no dates, every booking")
    @GetMapping("/appointments")
    @PreAuthorize(SEE_BOOKINGS)
    List<AppointmentView> appointments(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) String status,
                                       @RequestParam(required = false) String purpose,
                                       @RequestParam(defaultValue = "false") boolean all) {
        return appointments.list(from, to, status, purpose, all);
    }

    @Operation(summary = "Truck bookings leaving between two days as an Excel sheet")
    @GetMapping("/appointments/export")
    @PreAuthorize(SEE_BOOKINGS)
    ResponseEntity<byte[]> appointmentsExcel(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) String purpose) {
        return appointments.excel(from, to, status, purpose).response();
    }

    @GetMapping("/appointments/{id}")
    @PreAuthorize(SEE_BOOKINGS)
    AppointmentView appointment(@PathVariable UUID id) {
        return appointments.get(id);
    }

    @Operation(summary = "What a booking can point at: suppliers, raw materials, confirmed delivery orders, places on the map and open discharges")
    @GetMapping("/appointments/options")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    Map<String, Object> options() {
        return appointments.options(library.places(false));
    }

    @PostMapping("/appointments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView book(@RequestBody BookingInput in) {
        return appointments.book(in);
    }

    @PatchMapping("/appointments/{id}")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView change(@PathVariable UUID id, @RequestBody BookingInput in) {
        return appointments.change(id, in);
    }

    @PostMapping("/appointments/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView cancel(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return appointments.cancel(id, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "The gate lets a delivery or errand out (raw-material pickups leave through the weighbridge)")
    @PostMapping("/appointments/{id}/depart")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView depart(@PathVariable UUID id) {
        return appointments.depart(id);
    }

    @Operation(summary = "The gate records the truck back")
    @PostMapping("/appointments/{id}/arrive")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView arrive(@PathVariable UUID id) {
        return appointments.arrive(id);
    }

    @Operation(summary = "A pickup's loads: out, loaded at the supplier, in over the weighbridge")
    @GetMapping("/appointments/{id}/loads")
    @PreAuthorize(SEE_BOOKINGS)
    List<Appointments.TripLoad> loads(@PathVariable UUID id) {
        return appointments.loads(id);
    }

    @Operation(summary = "The trip's timeline: route chosen and approved, out, loaded, delivered, off route, back")
    @GetMapping("/appointments/{id}/timeline")
    @PreAuthorize(SEE_BOOKINGS)
    List<TripLog.TripEvent> timeline(@PathVariable UUID id) {
        appointments.get(id);
        return log.list(id);
    }

    @Operation(summary = "End a booking for several loads early, between loads")
    @PostMapping("/appointments/{id}/finish")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView finish(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return appointments.finish(id, body == null ? null : body.get("reason"));
    }

    @Operation(summary = "More loads, or more time, for a pickup that has started")
    @PostMapping("/appointments/{id}/extend")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView extend(@PathVariable UUID id, @RequestBody Appointments.ExtendInput in) {
        return appointments.extend(id, in);
    }

    @Operation(summary = "Confirm a delivery for the driver (who received the cement)")
    @PostMapping("/appointments/{id}/delivered")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView delivered(@PathVariable UUID id, @RequestBody Appointments.DeliveredInput in) {
        return appointments.delivered(id, in);
    }

    @Operation(summary = "The photo of the signed waybill taken at the customer's site")
    @GetMapping("/appointments/{id}/delivery-photo")
    @PreAuthorize(SEE_BOOKINGS)
    ResponseEntity<byte[]> deliveryPhoto(@PathVariable UUID id) {
        Appointments.Photo photo = appointments.deliveryPhoto(id).orElseThrow(() -> NotFoundException.of("Delivery photo", id));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + photo.fileName() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(photo.bytes());
    }

    /* ================================================================ breakdowns and replacements */

    @Operation(summary = "Trucks and drivers that could take over a booking not yet left, or a trip out on the road")
    @GetMapping("/appointments/{id}/replacements")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    ReplacementOptions replacements(@PathVariable UUID id) {
        return appointments.replacementOptions(id);
    }

    @Operation(summary = "Another truck (and driver) takes a booking that hasn't left; its old pass stops working")
    @PostMapping("/appointments/{id}/replace-truck")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    AppointmentView replaceTruck(@PathVariable UUID id, @RequestBody ReplaceInput in) {
        return appointments.replaceTruck(id, in);
    }

    @Operation(summary = "Truck incidents, open first (status OPEN, RESOLVED or ALL), between two days when given")
    @GetMapping("/fleet/breakdowns")
    List<BreakdownView> breakdowns(@RequestParam(required = false) String status,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return from == null && to == null ? breakdowns.list(status) : breakdowns.list(status, from, to, 1000);
    }

    @Operation(summary = "Truck incidents between two days as an Excel sheet")
    @GetMapping("/fleet/breakdowns/export")
    ResponseEntity<byte[]> breakdownsExcel(@RequestParam(required = false) String status,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return breakdowns.excel(status, from, to).response();
    }

    @Operation(summary = "One of the photos sent with an incident")
    @GetMapping("/fleet/breakdowns/{id}/photos/{seq}")
    ResponseEntity<byte[]> incidentPhoto(@PathVariable UUID id, @PathVariable int seq) {
        Appointments.Photo p = breakdowns.photo(id, seq).orElseThrow(() -> NotFoundException.of("Photo", id + "/" + seq));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType())).header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .header("X-Content-Type-Options", "nosniff").body(p.bytes());
    }

    @Operation(summary = "Put a truck on hold, saying why: it takes no bookings and can't leave until it is back in service")
    @PostMapping("/fleet/vehicles/{id}/hold")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    VehicleView hold(@PathVariable UUID id, @RequestBody HoldInput in) {
        return register.hold(id, in == null ? null : in.reason());
    }

    @Operation(summary = "A truck on hold goes back in service")
    @PostMapping("/fleet/vehicles/{id}/release")
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    VehicleView release(@PathVariable UUID id) {
        return register.release(id);
    }

    record HoldInput(String reason) {
    }

    @Operation(summary = "Every truck change on a booking: from which truck and driver to which, why and who changed it")
    @GetMapping("/appointments/{id}/truck-changes")
    List<Appointments.TruckChange> truckChanges(@PathVariable UUID id) {
        return appointments.truckChanges(id);
    }

    @GetMapping("/fleet/breakdowns/{id}")
    BreakdownDetail breakdown(@PathVariable UUID id) {
        return breakdowns.detail(id);
    }

    @Operation(summary = "Report a truck broken down: it stops taking bookings and can't leave")
    @PostMapping("/fleet/vehicles/{id}/breakdowns")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_FLEET_MANAGE', 'PERM_APPOINTMENTS_MANAGE')")
    BreakdownDetail reportBreakdown(@PathVariable UUID id, @RequestBody ReportInput in) {
        return breakdowns.report(id, in);
    }

    @Operation(summary = "Send a relief truck to take over the trip the broken-down truck was out on")
    @PostMapping("/fleet/breakdowns/{id}/relief")
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    BreakdownDetail relieve(@PathVariable UUID id, @RequestBody ReliefInput in) {
        return breakdowns.relieve(id, in);
    }

    @Operation(summary = "Close a breakdown: the truck goes back in service, to maintenance or retires")
    @PostMapping("/fleet/breakdowns/{id}/resolve")
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    BreakdownDetail resolve(@PathVariable UUID id, @RequestBody ResolveInput in) {
        return breakdowns.resolve(id, in);
    }

    @Operation(summary = "A truck's breakdowns and service log")
    @GetMapping("/fleet/vehicles/{id}/history")
    Map<String, Object> history(@PathVariable UUID id) {
        return breakdowns.history(id);
    }

    @Operation(summary = "Record a service, repair, tyres or inspection on a truck")
    @PostMapping("/fleet/vehicles/{id}/services")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_FLEET_MANAGE')")
    ServiceView addService(@PathVariable UUID id, @RequestBody ServiceInput in) {
        return breakdowns.addService(id, in);
    }
}
