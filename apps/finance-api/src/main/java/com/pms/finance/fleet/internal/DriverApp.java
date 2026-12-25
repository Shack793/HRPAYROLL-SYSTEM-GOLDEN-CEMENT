package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.FleetRegister.DriverView;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A driver's own work, from their phone: their trips (today's first), the route for each, sharing the truck's location on
 * the road, the load collected or the cement handed over, a breakdown, and fuel. A driver only ever sees their own trips:
 * anyone else's is "not found".
 */
@Service
@Transactional
public class DriverApp {

    private static final Set<String> OUT = Set.of("DEPARTED", "BETWEEN_TRIPS");

    private final JdbcClient jdbc;
    private final FleetRegister register;
    private final Appointments appointments;
    private final TripRoutes routes;
    private final Tracking tracking;
    private final FuelRequests fuel;
    private final Breakdowns breakdowns;
    private final TripLog log;
    private final FleetAccess access;
    private final FinanceClock clock;
    private final GoogleMaps google;

    DriverApp(JdbcClient jdbc, FleetRegister register, Appointments appointments, TripRoutes routes, Tracking tracking, FuelRequests fuel,
              Breakdowns breakdowns, TripLog log, FleetAccess access, FinanceClock clock, GoogleMaps google) {
        this.jdbc = jdbc;
        this.register = register;
        this.appointments = appointments;
        this.routes = routes;
        this.tracking = tracking;
        this.fuel = fuel;
        this.breakdowns = breakdowns;
        this.log = log;
        this.access = access;
        this.clock = clock;
        this.google = google;
    }

    /** The driver signed in, or why there is none: the sign-in must be linked to a driver in the fleet register. */
    @Transactional(readOnly = true)
    public DriverView me() {
        return register.driverForUser(access.user().id()).orElseThrow(() -> new BusinessRuleException("NOT_LINKED",
                "Your sign-in isn't linked to a driver yet. Ask the appointments office to link it in the fleet register."));
    }

    /** The driver's day: trips out or coming up (the next two weeks), the last few finished, open fuel requests, their usual truck. */
    @Transactional(readOnly = true)
    public Map<String, Object> home() {
        DriverView d = me();
        OffsetDateTime now = clock.now();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("driver", d);
        out.put("trips", jdbc.sql(Appointments.SELECT + """
                 WHERE a.driver_id = :d AND (
                       (a.status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS','RETURNED') AND a.depart_at < :ahead)
                    OR (a.status IN ('COMPLETED','REPLACED') AND coalesce(a.completed_at, a.replaced_at, a.departed_at, a.depart_at) >= :back))
                 ORDER BY CASE a.status WHEN 'DEPARTED' THEN 0 WHEN 'BETWEEN_TRIPS' THEN 1 WHEN 'RETURNED' THEN 2 WHEN 'SCHEDULED' THEN 3 ELSE 4 END,
                          CASE WHEN a.status IN ('COMPLETED','REPLACED') THEN NULL ELSE a.depart_at END, a.depart_at DESC""")
                .param("d", d.id()).param("ahead", now.plusDays(14)).param("back", now.minusDays(3))
                .query(AppointmentView.class).list());
        out.put("fuel", fuel.list(null, null, d.id(), clock.today().minusDays(30), clock.today()));
        out.put("now", now);
        return out;
    }

    /** One of the driver's trips with its loads, its timeline and the routes it can take. */
    @Transactional(readOnly = true)
    public Map<String, Object> trip(UUID id) {
        AppointmentView a = mine(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("trip", a);
        out.put("loads", appointments.loads(id));
        out.put("events", log.list(id));
        out.put("route", routes.options(id));
        return out;
    }

    public RoutePlanner.Planned plan(UUID id, List<double[]> via, double[] to) {
        mine(id);
        return routes.plan(id, via, to);
    }

    /** The points that keep Google Maps on the trip's approved route, there or back to the plant. */
    @Transactional(readOnly = true)
    public GoogleMaps.Way google(UUID id, boolean back) {
        mine(id);
        return google.way(id, back, true);
    }

    public TripRoutes.TripRouteView propose(UUID id, TripRoutes.ProposeInput in) {
        mine(id);
        return routes.propose(id, in);
    }

    public Tracking.Accepted positions(UUID id, Tracking.PositionsInput in) {
        return tracking.record(mine(id), in);
    }

    public AppointmentView loaded(UUID id, Appointments.LoadedInput in) {
        mine(id);
        return appointments.loaded(id, in);
    }

    public AppointmentView delivered(UUID id, Appointments.DeliveredInput in) {
        mine(id);
        return appointments.delivered(id, in);
    }

    public AppointmentView errandDone(UUID id, String note, Double lat, Double lng) {
        mine(id);
        return appointments.errandDone(id, note, lat, lng);
    }

    /** Something happened to the truck of the driver's trip (a breakdown, an accident, a tyre or other), with photos and where the phone is. */
    public Breakdowns.BreakdownDetail breakdown(UUID id, Breakdowns.ReportInput in) {
        AppointmentView a = mine(id);
        if (!OUT.contains(a.status()) && !"SCHEDULED".equals(a.status())) {
            throw new BusinessRuleException("NOT_OUT", a.apptNo() + " is " + Appointments.label(a.status()) + ": tell the appointments office what happened.");
        }
        return breakdowns.report(a.vehicleId(), in);
    }

    /* ================================================================ fuel */

    /**
     * Fuel for the truck the driver drives: the truck of a trip of theirs that is coming up or under way, or their usual truck.
     */
    public FuelRequests.FuelView requestFuel(FuelRequests.RequestInput in) {
        DriverView d = me();
        if (in == null || in.vehicleId() == null) {
            throw new BusinessRuleException("TRUCK_REQUIRED", "Choose the truck.");
        }
        boolean theirs = in.vehicleId().equals(d.defaultVehicleId()) || jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM fleet.appointments WHERE driver_id = :d AND vehicle_id = :v
                               AND status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS','RETURNED'))
                """).param("d", d.id()).param("v", in.vehicleId()).query(Boolean.class).single();
        if (!theirs) {
            throw new BusinessRuleException("NOT_YOUR_TRUCK", "Ask for fuel for the truck you drive: your usual truck or one of your trips'.");
        }
        if (in.appointmentId() != null) {
            mine(in.appointmentId());
        }
        return fuel.request(in, d.id());
    }

    public FuelRequests.FuelView cancelFuel(UUID requestId, String reason) {
        DriverView d = me();
        FuelRequests.FuelView f = fuel.get(requestId);
        if (!d.id().equals(f.driverId())) {
            throw NotFoundException.of("Fuel request", requestId);
        }
        return fuel.cancel(requestId, reason);
    }

    /** The photo of the odometer the driver sent with one of their fuel requests. */
    @Transactional(readOnly = true)
    public Appointments.Photo odometerPhoto(UUID requestId) {
        DriverView d = me();
        FuelRequests.FuelView f = fuel.get(requestId);
        if (!d.id().equals(f.driverId())) {
            throw NotFoundException.of("Fuel request", requestId);
        }
        return fuel.odometerPhoto(requestId).orElseThrow(() -> NotFoundException.of("Odometer photo", requestId));
    }

    /** The trucks the driver may ask fuel for. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> trucks() {
        DriverView d = me();
        return jdbc.sql("""
                SELECT DISTINCT v.id, v.reg_no, v.fleet_no, v.fuel_type, v.tank_litres, v.odometer_km
                FROM fleet.vehicles v
                WHERE v.status <> 'RETIRED' AND (v.id = :usual OR v.id IN (SELECT vehicle_id FROM fleet.appointments WHERE driver_id = :d
                                                                         AND status IN ('SCHEDULED','DEPARTED','BETWEEN_TRIPS','RETURNED')))
                ORDER BY v.reg_no
                """).param("usual", d.defaultVehicleId()).param("d", d.id()).query().listOfRows();
    }

    /** The trip, if it is this driver's; anyone else's is not found. */
    private AppointmentView mine(UUID id) {
        DriverView d = me();
        AppointmentView a = appointments.get(id);
        if (!a.driverId().equals(d.id())) {
            throw NotFoundException.of("Trip", id);
        }
        return a;
    }
}
