package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.fleet.internal.AppointmentPasses;
import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.fleet.internal.DriverApp;
import com.pms.finance.fleet.internal.FleetRegister;
import com.pms.finance.fleet.internal.FleetRegister.DriverInput;
import com.pms.finance.fleet.internal.FleetRegister.DriverView;
import com.pms.finance.fleet.internal.FuelRequests;
import com.pms.finance.fleet.internal.FuelRequests.FuelView;
import com.pms.finance.fleet.internal.FuelRequests.RequestInput;
import com.pms.finance.fleet.internal.RouteLibrary;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceInput;
import com.pms.finance.fleet.internal.RouteLibrary.PlaceView;
import com.pms.finance.fleet.internal.RouteLibrary.RouteInput;
import com.pms.finance.fleet.internal.RouteLibrary.RouteView;
import com.pms.finance.fleet.internal.RoutePlanner;
import com.pms.finance.fleet.internal.Tracking;
import com.pms.finance.fleet.internal.Tracking.PointInput;
import com.pms.finance.fleet.internal.TripRoutes;
import com.pms.finance.fleet.internal.TripRoutes.ProposeInput;
import com.pms.finance.fleet.internal.TripRoutes.TripRouteView;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.inventory.internal.WarehouseLoading;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.weighbridge.internal.LoadingBay;
import com.pms.finance.weighbridge.internal.Tickets;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The fleet end to end, against a real PostgreSQL: places and routes on the map, the driver choosing a trip's route and
 * someone else approving it before the truck may leave, the truck's position from the driver's phone checked against the
 * route, a pickup going back and forth for several loads on one booking, fuel asked for, approved and issued, a delivery
 * confirmed at the customer's site, and the driver's own record.
 */
@SpringBootTest
@ActiveProfiles("test")
class FleetTripsIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser PACKING = person("t-packing", "Esi Mensah", Roles.FINISHED_GOODS_OFFICER);
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser RAW = person("t-raw", "Akosua Boateng", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser OPERATOR = person("t-wb-operator", "Ama Owusu", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser APPOINTMENTS = person("t-appointments", "Nana Adjei", Roles.APPOINTMENT_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-opsupervisor", "Adwoa Frimpong", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser SOFTWARE = new CurrentUser("svc-weighbridge-software", "service-account-weighbridge-service", "Weighbridge software", null,
            Set.of(), Set.of(), Set.of("finance.inventory.write"), null, "weighbridge-service", "1", true);

    @Autowired JdbcClient jdbc;
    @Autowired WarehouseLoading warehouse;
    @Autowired com.pms.finance.weighbridge.internal.Waybills waybills;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired LoadingService loading;
    @Autowired Tickets tickets;
    @Autowired com.pms.finance.weighbridge.internal.Offloads offloads;
    @Autowired Gate gate;
    @Autowired LoadingBay bay;
    @Autowired Appointments appointments;
    @Autowired AppointmentPasses passes;
    @Autowired FleetRegister register;
    @Autowired RouteLibrary library;
    @Autowired TripRoutes tripRoutes;
    @Autowired Tracking tracking;
    @Autowired FuelRequests fuel;
    @Autowired DriverApp driverApp;
    @MockitoBean StaffApi staff;

    LocalDate today = LocalDate.now();
    UUID priceList;

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE", "TONNE",
                    null, null, "STD", true, "PRODUCTS"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-TRIPS'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-TRIPS', 'Test trip prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from) VALUES
                        (:a, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01'),
                        (:b, :l, 'SVC-HAUL-ZONE-A', 'TONNE', 0, 50.00, '2025-01-01')
                    """).param("a", Ids.newId()).param("b", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    /* ================================================================ routes and their approval */

    @Test
    void aDriverChoosesTheRouteAndTheTruckLeavesOnlyOnceSomeoneElseApprovesIt() {
        PlaceView plant = plant();
        PlaceView quarry = place("Quarry", plant, -0.084, -0.048);
        // With the map services off, a route is drawn straight between the points, and says so.
        RoutePlanner.Planned planned = as(APPOINTMENTS, () -> library.plan(List.of(point(plant), point(quarry))));
        assertThat(planned.roads()).isFalse();
        assertThat(planned.message()).contains("straight");
        assertThat(planned.routes().getFirst().source()).isEqualTo("DRAWN");
        assertRule(() -> as(APPOINTMENTS, () -> library.saveRoute(null, new RouteInput("Wrong end " + token(), plant.id(), quarry.id(), List.of(),
                List.of(point(plant), new double[] {5.60, 0.20}), "DRAWN", null, null, null))), "WRONG_END");
        RouteView route = as(APPOINTMENTS, () -> library.saveRoute(null, new RouteInput("Plant to quarry " + token(), plant.id(), quarry.id(), List.of(),
                List.of(point(plant), near(plant, -0.042, -0.024), point(quarry)), "DRAWN", 30, "Gravel after the junction", null)));
        assertThat(route.distanceKm()).isBetween(10.0, 14.0);
        assertThat(route.routeNo()).startsWith("RTE-");

        Material m = material();
        UUID truck = truck(reg("RT"), "TIPPER", 32);
        UUID driver = driver();
        CurrentUser driverUser = signIn(driver);
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck, driver, leave, leave.plusHours(5),
                m.supplierId(), m.itemCode(), new BigDecimal("28"), "Quarry gate", null, null, null, null, 1, quarry.id(), null)));
        assertThat(trip.placeName()).isEqualTo(quarry.name());

        // Not without a route.
        assertRule(() -> as(GATE, () -> appointments.depart(trip.id())), "ROUTE_NOT_APPROVED");

        // The driver sees the trip on their phone, with the routes that fit first, and chooses one.
        Map<String, Object> mine = as(driverUser, () -> driverApp.trip(trip.id()));
        TripRoutes.Options options = (TripRoutes.Options) mine.get("route");
        assertThat(options.suggested()).extracting(RouteView::id).contains(route.id());
        assertThat(options.editable()).isTrue();
        TripRouteView chosen = as(driverUser, () -> driverApp.propose(trip.id(), new ProposeInput(route.id(), null, null, null, null, "The usual way")));
        assertThat(chosen.status()).isEqualTo("PROPOSED");
        assertThat(chosen.source()).isEqualTo("LIBRARY");
        assertRule(() -> as(GATE, () -> appointments.depart(trip.id())), "ROUTE_NOT_APPROVED");
        assertThat(tripRoutes.waiting()).extracting(w -> w.route().id()).contains(chosen.id());

        // A driver can't approve; the appointments office can.
        assertRule(() -> as(driverUser, () -> tripRoutes.approve(chosen.id(), null)), "NOT_APPROVER");
        TripRouteView approved = as(APPOINTMENTS, () -> tripRoutes.approve(chosen.id(), "Fine"));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decidedName()).isEqualTo("Nana Adjei");
        assertThat(as(GATE, () -> appointments.depart(trip.id())).status()).isEqualTo("DEPARTED");

        // Once out, the route is fixed; and no other driver sees this trip.
        assertRule(() -> as(driverUser, () -> driverApp.propose(trip.id(), new ProposeInput(route.id(), null, null, null, null, null))), "ROUTE_FIXED");
        CurrentUser other = signIn(driver());
        assertThatThrownBy(() -> as(other, () -> driverApp.trip(trip.id()))).isInstanceOf(NotFoundException.class);
        assertThat(appointments.get(trip.id()).routeStatus()).isEqualTo("APPROVED");

        // The office chooses for another driver, can't approve its own choice; the supervisor sends it back with a reason.
        UUID truck2 = truck(reg("RT"), "TIPPER", 32);
        UUID driver2 = driver();
        CurrentUser driver2User = signIn(driver2);
        AppointmentView second = as(APPOINTMENTS, () -> appointments.book(new BookingInput("OTHER", truck2, driver2, leave.plusHours(1),
                leave.plusHours(3), null, null, null, null, null, "Tyre shop, Dawhenya", "New tyres", null)));
        TripRouteView forDriver = as(APPOINTMENTS, () -> tripRoutes.propose(second.id(), new ProposeInput(route.id(), null, null, null, null, null)));
        assertRule(() -> as(APPOINTMENTS, () -> tripRoutes.approve(forDriver.id(), null)), "OWN_REQUEST");
        assertRule(() -> as(SUPERVISOR, () -> tripRoutes.reject(forDriver.id(), " ")), "REQUIRED");
        assertThat(as(SUPERVISOR, () -> tripRoutes.reject(forDriver.id(), "Use the tarred road")).status()).isEqualTo("REJECTED");
        // The driver draws their own line instead; choosing again withdraws nothing approved, and the supervisor approves it.
        TripRouteView drawn = as(driver2User, () -> driverApp.propose(second.id(), new ProposeInput(null, "Tarred road", List.of(point(plant),
                near(plant, -0.014, -0.038), near(plant, -0.024, -0.051)), 25, "DRAWN", null)));
        assertThat(drawn.distanceKm()).isGreaterThan(0);
        assertThat(as(SUPERVISOR, () -> tripRoutes.approve(drawn.id(), null)).status()).isEqualTo("APPROVED");
        assertThat(eventKinds(second.id())).containsSubsequence("ROUTE_PROPOSED", "ROUTE_REJECTED", "ROUTE_PROPOSED", "ROUTE_APPROVED");
        assertThat(as(APPOINTMENTS, () -> appointments.depart(second.id())).status()).isEqualTo("DEPARTED");

        // A retired route is no longer offered, and trips that took it keep their own line.
        as(APPOINTMENTS, () -> library.retire(route.id(), "Bridge closed"));
        assertThat(library.routes("ACTIVE", null)).extracting(RouteView::id).doesNotContain(route.id());
        assertThat(tripRoutes.approved(trip.id()).orElseThrow().path()).hasSize(3);
    }

    /* ================================================================ tracking */

    @Test
    void aTruckOutSharesItsPositionAndStrayingFromItsRouteIsFlagged() {
        PlaceView plant = plant();
        PlaceView quarry = place("Pit", plant, -0.084, -0.048);
        Material m = material();
        UUID truck = truck(reg("TR"), "TIPPER", 32);
        UUID driver = driver();
        CurrentUser driverUser = signIn(driver);
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(2);
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck, driver, leave, leave.plusHours(4),
                m.supplierId(), m.itemCode(), new BigDecimal("28"), null, null, null, null, null, 1, quarry.id(), null)));
        TripRouteView chosen = as(driverUser, () -> driverApp.propose(trip.id(), new ProposeInput(null, null, List.of(point(plant), point(quarry)), 30,
                "DRAWN", null)));
        as(SUPERVISOR, () -> tripRoutes.approve(chosen.id(), null));
        // Far before its departure the phone can't share yet.
        UUID later = truck(reg("TR"), "TIPPER", 32);
        UUID laterDriver = driver();
        CurrentUser laterUser = signIn(laterDriver);
        AppointmentView tomorrow = as(APPOINTMENTS, () -> appointments.book(new BookingInput("OTHER", later, laterDriver, leave.plusDays(1),
                leave.plusDays(1).plusHours(2), null, null, null, null, null, "Workshop", "Service", null)));
        assertRule(() -> as(laterUser, () -> driverApp.positions(tomorrow.id(), new Tracking.PositionsInput(List.of(fix(plant, -0.004, -0.008, 0)), null))),
                "NOT_TRACKING");
        as(GATE, () -> appointments.depart(trip.id()));

        // Along the route: kept, on route, and the office sees it with how far it has to go.
        List<PointInput> along = new ArrayList<>();
        for (int k = 0; k <= 4; k++) {
            double f = k / 10.0;
            along.add(fix(plant.lat() + (quarry.lat() - plant.lat()) * f, plant.lng() + (quarry.lng() - plant.lng()) * f, 300 - k * 60));
        }
        Tracking.Accepted first = as(driverUser, () -> driverApp.positions(trip.id(), new Tracking.PositionsInput(along, "Test phone")));
        assertThat(first.accepted()).isEqualTo(5);
        assertThat(first.offRoute()).isFalse();
        assertThat(first.hasRoute()).isTrue();
        Tracking.Accepted again = as(driverUser, () -> driverApp.positions(trip.id(), new Tracking.PositionsInput(along, "Test phone")));
        assertThat(again.accepted()).isZero();
        assertThat(again.ignored()).isEqualTo(5);
        Tracking.LiveTrip live = tracking.live().stream().filter(t -> t.appointmentId().equals(trip.id())).findFirst().orElseThrow();
        assertThat(live.signal()).isEqualTo("LIVE");
        assertThat(live.leftKm()).isNotNull().isGreaterThan(live.doneKm());
        assertThat(live.etaMin()).isNotNull().isPositive();
        assertThat(live.alerts()).isEmpty();
        assertThat(live.drivenKm()).isGreaterThan(0);

        // Five kilometres off the road: flagged, on the timeline and for the office; back on it, cleared.
        Tracking.Accepted off = as(driverUser, () -> driverApp.positions(trip.id(), new Tracking.PositionsInput(List.of(fix(plant, 0.006, -0.088, 30)), null)));
        assertThat(off.offRoute()).isTrue();
        assertThat(off.offRouteM()).isGreaterThan(800);
        assertThat(tracking.live().stream().filter(t -> t.appointmentId().equals(trip.id())).findFirst().orElseThrow().alerts())
                .anyMatch(a -> a.contains("off the approved route"));
        as(driverUser, () -> driverApp.positions(trip.id(), new Tracking.PositionsInput(List.of(fix(plant, -0.039, -0.023, 10)), null)));
        assertThat(eventKinds(trip.id())).containsSubsequence("TRACKING_STARTED", "OFF_ROUTE", "BACK_ON_ROUTE");
        assertThat(tracking.trip(trip.id()).trail()).hasSize(7);

        // Only the trip's own driver sends its position.
        CurrentUser stranger = signIn(driver());
        assertThatThrownBy(() -> as(stranger, () -> driverApp.positions(trip.id(), new Tracking.PositionsInput(List.of(fix(plant, -0.034, -0.028, 5)), null))))
                .isInstanceOf(NotFoundException.class);
    }

    /* ================================================================ several loads on one booking */

    @Test
    void aPickupForSeveralLoadsGoesBackAndForthOnOneBookingUntilItsLoadsAreIn() {
        Material m = material();
        String reg = reg("ML");
        UUID truck = truck(reg, "TIPPER", 32);
        UUID driver = driver();
        CurrentUser driverUser = signIn(driver);
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(new BookingInput("OTHER", truck, driver, leave, leave.plusHours(3), null, null, null,
                null, null, "Tema", "Errand", null, 2, null, null))), "ONE_TRIP");
        AppointmentView booking = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck, driver, leave,
                leave.plusHours(10), m.supplierId(), m.itemCode(), new BigDecimal("28"), "Quarry", null, null, null, null, 3, null, null)));
        assertThat(booking.tripsPlanned()).isEqualTo(3);
        // The appointments list shows the load: no bags for bulk material, its tonnes for every load booked.
        assertThat(booking.loadBags()).isNull();
        assertThat(booking.loadTonnes()).isEqualByComparingTo("84");
        approvedRoute(booking.id());
        String outPass = jdbc.sql("SELECT outbound_token FROM fleet.appointments WHERE id = :id").param("id", booking.id()).query(String.class).single();

        // Load 1: out, collected (the driver confirms the waybill), in over the weighbridge.
        as(GATE, () -> appointments.depart(booking.id()));
        assertThat(passValid(outPass)).isFalse();
        as(driverUser, () -> driverApp.loaded(booking.id(), new Appointments.LoadedInput("WB-881", new BigDecimal("28.1"), null, 5.70, 0.05)));
        // The raw materials store sees the load on its way, with the supplier's waybill the driver took at the quarry.
        WarehouseLoading.RawLoad onTheWay = rawLoad(booking.id(), 1);
        assertThat(onTheWay.status()).isEqualTo("ON_THE_WAY");
        assertThat(onTheWay.kind()).isEqualTo("COMPANY_TRUCK");
        assertThat(onTheWay.waybillNo()).isEqualTo("WB-881");
        assertThat(onTheWay.waybillTonnes()).isEqualByComparingTo("28.1");
        assertThat(onTheWay.vehicleReg()).isEqualToIgnoringCase(reg);
        assertThat(onTheWay.loadedAt()).isNotNull();
        assertThat(as(PACKING, () -> warehouse.board(null)).raw()).isNull();
        receipt(reg, "42500", "14400");
        WarehouseLoading.RawLoad received = rawLoad(booking.id(), 1);
        assertThat(received.status()).isEqualTo("RECEIVED");
        assertThat(received.receivedTonnes()).isEqualByComparingTo("28.1");
        assertThat(received.ticketNo()).isNotNull();
        AppointmentView between = appointments.get(booking.id());
        assertThat(between.status()).isEqualTo("BETWEEN_TRIPS");
        assertThat(between.tripsDone()).isEqualTo(1);
        // Between loads: the truck stays booked, the same pass works again, and the booking can't be cancelled or changed.
        assertThat(passValid(outPass)).isTrue();
        assertRule(() -> as(APPOINTMENTS, () -> appointments.cancel(booking.id(), "No")), "NOT_SCHEDULED");
        UUID other = truck(reg("ML"), "TIPPER", 32);
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(new BookingInput("OTHER", other, driver, leave.plusHours(2), leave.plusHours(3), null,
                null, null, null, null, "Tema", "Errand", null))), "DOUBLE_BOOKED");

        // Load 2, then one more load is added; it can't go below what is in.
        as(GATE, () -> appointments.depart(booking.id()));
        assertThat(rawLoad(booking.id(), 2).status()).isEqualTo("GOING_TO_LOAD");
        receipt(reg, "43010", "14400");
        assertThat(appointments.get(booking.id()).tripsDone()).isEqualTo(2);
        assertRule(() -> as(APPOINTMENTS, () -> appointments.extend(booking.id(), new Appointments.ExtendInput(1, null))), "BAD_TRIPS");
        assertThat(as(APPOINTMENTS, () -> appointments.extend(booking.id(), new Appointments.ExtendInput(4, null))).tripsPlanned()).isEqualTo(4);

        // Load 3, then the booking is finished early: the discharge needed no more.
        as(GATE, () -> appointments.depart(booking.id()));
        assertRule(() -> as(APPOINTMENTS, () -> appointments.finish(booking.id(), "Enough")), "TRUCK_OUT");
        receipt(reg, "42870", "14400");
        assertRule(() -> as(APPOINTMENTS, () -> appointments.finish(booking.id(), " ")), "REQUIRED");
        AppointmentView done = as(APPOINTMENTS, () -> appointments.finish(booking.id(), "The discharge needed no more"));
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.tripsDone()).isEqualTo(3);
        List<Appointments.TripLoad> loads = appointments.loads(booking.id());
        assertThat(loads).extracting(Appointments.TripLoad::status).containsExactly("IN", "IN", "IN");
        assertThat(loads.getFirst().waybillNo()).isEqualTo("WB-881");
        assertThat(loads).allSatisfy(l -> assertThat(l.netTonnes()).isNotNull());
        assertThat(eventKinds(booking.id())).contains("TRIP_OUT", "LOADED", "TRIP_IN", "FINISHED");

        // The last load completes a booking on its own; the same ticket twice counts once.
        UUID truck2 = truck(reg("ML"), "TIPPER", 32);
        AppointmentView two = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck2, driver(), leave.plusHours(11),
                leave.plusHours(20), m.supplierId(), m.itemCode(), new BigDecimal("28"), null, null, null, null, null, 2, null, null)));
        appointments.pickupReceived(two.id(), "TK-A", OffsetDateTime.now());
        appointments.pickupReceived(two.id(), "TK-A", OffsetDateTime.now());
        assertThat(appointments.get(two.id()).tripsDone()).isEqualTo(1);
        appointments.pickupReceived(two.id(), "TK-B", OffsetDateTime.now());
        assertThat(appointments.get(two.id()).status()).isEqualTo("COMPLETED");
    }

    /* ================================================================ fuel */

    /** The smallest picture that passes for a JPEG: what a phone sends as the odometer's photo. */
    static final String ODOMETER = "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

    @Test
    void fuelIsAskedForApprovedBySomeoneElseAndIssuedWithinWhatWasApproved() {
        UUID truck = truck(reg("FU"), "TIPPER", 32);
        jdbc.sql("UPDATE fleet.vehicles SET tank_litres = 300, odometer_km = 100000 WHERE id = :id").param("id", truck).update();
        UUID driver = driver();
        jdbc.sql("UPDATE fleet.drivers SET default_vehicle_id = :v WHERE id = :d").param("v", truck).param("d", driver).update();
        CurrentUser driverUser = signIn(driver);

        // From the phone, the photo of the odometer goes with the request; it must be a real picture.
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("200"), 100_150, "Port runs", null))),
                "PHOTO_REQUIRED");
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("200"), 100_150, "Port runs", null,
                "data:image/jpeg;base64,aGVsbG8gd29ybGQ="))), "BAD_PHOTO");
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("350"), 100_150, "Port runs", null,
                ODOMETER))), "MORE_THAN_TANK");
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("200"), 99_000, "Port runs", null,
                ODOMETER))), "ODOMETER_BACKWARDS");
        UUID notMine = truck(reg("FU"), "TIPPER", 32);
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(notMine, null, new BigDecimal("50"), 1, "Port runs", null,
                ODOMETER))), "NOT_YOUR_TRUCK");
        FuelView asked = as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("200"), 100_150, "Port runs", "Dawhenya",
                ODOMETER)));
        assertThat(asked.status()).isEqualTo("PENDING");
        assertThat(asked.driverId()).isEqualTo(driver);
        assertThat(asked.odometerPhoto()).isTrue();
        assertThat(fuel.odometerPhoto(asked.id())).hasValueSatisfying(p -> {
            assertThat(p.contentType()).isEqualTo("image/jpeg");
            assertThat(p.fileName()).isEqualTo(asked.requestNo() + "-odometer.jpg");
        });
        assertThat(as(driverUser, () -> driverApp.odometerPhoto(asked.id())).bytes()).isNotEmpty();
        assertRule(() -> as(driverUser, () -> driverApp.requestFuel(new RequestInput(truck, null, new BigDecimal("20"), 100_160, "More", null,
                ODOMETER))), "ALREADY_OPEN");

        // Not by the driver; the office approves less than asked, and can't issue more than approved.
        assertRule(() -> as(driverUser, () -> fuel.approve(asked.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(APPOINTMENTS, () -> fuel.approve(asked.id(), new FuelRequests.DecideInput(new BigDecimal("250"), null))), "MORE_THAN_ASKED");
        FuelView approved = as(APPOINTMENTS, () -> fuel.approve(asked.id(), new FuelRequests.DecideInput(new BigDecimal("180"), "Enough for three runs")));
        assertThat(approved.approvedLitres()).isEqualByComparingTo("180");
        assertRule(() -> as(APPOINTMENTS, () -> fuel.issue(asked.id(), new FuelRequests.IssueInput(new BigDecimal("190"), new BigDecimal("15.20"), null,
                "R-1", null, null, null))), "MORE_THAN_APPROVED");
        FuelView issued = as(APPOINTMENTS, () -> fuel.issue(asked.id(), new FuelRequests.IssueInput(new BigDecimal("180"), new BigDecimal("15.20"), null,
                "R-1", 100_155, null, null)));
        assertThat(issued.status()).isEqualTo("ISSUED");
        assertThat(issued.amount()).isEqualByComparingTo("2736.00");
        assertThat(register.vehicle(truck).odometerKm()).isEqualTo(100_155);

        // The office asks too, but someone else approves; the next fill shows the kilometres per litre.
        FuelView second = as(APPOINTMENTS, () -> fuel.request(new RequestInput(truck, null, new BigDecimal("200"), 100_605, "Week's runs", null), null));
        assertRule(() -> as(APPOINTMENTS, () -> fuel.approve(second.id(), null)), "OWN_REQUEST");
        as(SUPERVISOR, () -> fuel.approve(second.id(), null));
        as(APPOINTMENTS, () -> fuel.issue(second.id(), new FuelRequests.IssueInput(new BigDecimal("180"), null, new BigDecimal("2754.00"), "R-2",
                100_605, null, null)));
        List<FuelRequests.Fill> fills = fuel.fills(truck);
        assertThat(fills).hasSize(2);
        assertThat(fills.getFirst().kmSince()).isEqualTo(450);
        assertThat(fills.getFirst().kmPerLitre()).isEqualByComparingTo("2.50");
        assertThat(fills.getFirst().pricePerLitre()).isEqualByComparingTo("15.300");
    }

    /* ================================================================ deliveries */

    @Test
    void aDriverConfirmsTheDeliveryAndTheOrderIsDeliveredOnceItsTrucksAreReceived() {
        CustomerView c = distributor();
        UUID site = Ids.newId();
        jdbc.sql("INSERT INTO sales.delivery_sites (id, customer_id, name, address, zone) VALUES (:id, :c, 'Kasoa depot', 'Kasoa Old Market Road', 'A')")
                .param("id", site).param("c", c.id()).update();
        Sales.OrderView o = as(OFFICER, () -> orders.create(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))), "DELIVERY", site, today, null, null, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String reg = reg("DL");
        UUID truck = truck(reg, "FLATBED", 32);
        UUID driver = driver();
        CurrentUser driverUser = signIn(driver);
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(30);
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new BookingInput("FINISHED_PRODUCT_DELIVERY", truck, driver, leave,
                leave.plusHours(6), null, null, null, null, o.id(), null, null, null)));
        // The appointments list shows the slip's load: its bags and tonnes.
        AppointmentView booked = as(APPOINTMENTS, () -> appointments.get(trip.id()));
        assertThat(booked.loadBags()).isEqualTo(slip.quantity().intValue());
        assertThat(booked.loadTonnes()).isEqualByComparingTo(slip.tonnes());
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.slipNo()));
        String no = scaleNo();
        dispatch(no, reg, null, "14000");
        // The warehouse sees the truck on the bay and where its cement goes: the order, the distributor, the site.
        WarehouseLoading.CementLoad onBay = cementLoad(slip.id());
        assertThat(onBay.slip().status()).isEqualTo("WEIGHED_IN");
        assertThat(onBay.distribution()).satisfies(d -> {
            assertThat(d.orderNo()).isEqualTo(o.orderNo());
            assertThat(d.collection()).isEqualTo("DELIVERY");
            assertThat(d.customerName()).isEqualTo(c.name());
            assertThat(d.siteName()).isEqualTo("Kasoa depot");
            assertThat(d.siteAddress()).isEqualTo("Kasoa Old Market Road");
        });
        assertThat(onBay.weighing().tareKg()).isEqualByComparingTo("14000");
        assertThat(onBay.apptNo()).isEqualTo(trip.apptNo());
        assertThat(as(RAW, () -> warehouse.board(null)).cement()).isNull();
        // The driver's printed slip, as sales issued it: the copy its QR code checks.
        assertThat(new String(as(PACKING, () -> warehouse.slip(slip.id())).pdf(), 0, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        assertThat(cementLoad(slip.id()).slipPrinted()).isTrue();
        as(PACKING, () -> bay.confirm(slip.id(), null));
        assertThat(cementLoad(slip.id()).slip().status()).isEqualTo("LOADED");
        TicketView out = dispatch(no, reg, "44000", null);
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(cementLoad(slip.id())).satisfies(l -> {
            assertThat(l.slip().status()).isEqualTo("DISPATCHED");
            assertThat(l.weighing().netKg()).isEqualByComparingTo("30000");
        });
        assertThat(as(PACKING, () -> warehouse.board(null)).products()).anySatisfy(p -> {
            assertThat(p.sku()).isEqualTo("CEM-SALES-50");
            assertThat(p.loaded()).isGreaterThanOrEqualTo(new BigDecimal("600"));
        });
        as(GATE, () -> gate.exit(pass.id(), waybill(out.id())));
        // The gate lets a loaded truck out on its slip; without an approved route that is flagged, not blocked.
        assertThat(appointments.get(trip.id()).status()).isEqualTo("DEPARTED");
        assertThat(eventKinds(trip.id())).contains("TRIP_OUT", "LEFT_WITHOUT_ROUTE");
        assertThat(tracking.live().stream().filter(t -> t.appointmentId().equals(trip.id())).findFirst().orElseThrow().alerts())
                .contains("Left without an approved route");

        assertRule(() -> as(driverUser, () -> driverApp.delivered(trip.id(), new Appointments.DeliveredInput(" ", null, null, null, null, null))),
                "REQUIRED");
        assertRule(() -> as(driverUser, () -> driverApp.delivered(trip.id(), new Appointments.DeliveredInput("Ama Mensah", null, null, null, null,
                "data:image/png;base64,QUJD"))), "BAD_PHOTO");
        AppointmentView delivered = as(driverUser, () -> driverApp.delivered(trip.id(), new Appointments.DeliveredInput("Ama Mensah", "024 555 1234",
                "Offloaded at bay 2", 5.534, -0.425, "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF,
                        (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16}))));
        assertThat(delivered.deliveredAt()).isNotNull();
        assertThat(delivered.receivedBy()).isEqualTo("Ama Mensah");
        assertThat(delivered.deliveryPhoto()).isTrue();
        assertThat(appointments.deliveryPhoto(trip.id())).isPresent();
        assertThat(jdbc.sql("SELECT count(*) FROM sales.order_events WHERE order_id = :o AND kind = 'DELIVERED_TO_SITE'").param("o", o.id())
                .query(Long.class).single()).isEqualTo(1);
        // A Golden Cement delivery waits for the distributor to confirm it: it is invoiced (and the order delivered) then.
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
        assertThat(loading.get(slip.id())).satisfies(s -> {
            assertThat(s.companyTruck()).isTrue();
            assertThat(s.driverReceivedBy()).isEqualTo("Ama Mensah");
            assertThat(s.invoiceId()).isNull();
        });
        assertRule(() -> as(driverUser, () -> driverApp.delivered(trip.id(), new Appointments.DeliveredInput("Ama Mensah", null, null, null, null, null))),
                "ALREADY_DELIVERED");

        // Back at the plant: the trip is complete.
        assertThat(as(APPOINTMENTS, () -> appointments.arrive(trip.id())).status()).isEqualTo("COMPLETED");
    }

    /* ================================================================ drivers */

    @Test
    void driversHaveAStatusALogAndASignInOfTheirOwn() {
        DriverView driver = as(APPOINTMENTS, () -> register.saveDriver(null, new DriverInput("Yaw Owusu " + token(), "024 410 2020", "DL-" + token(), "E",
                today.plusYears(2), null, null, "ACTIVE", null, null, "GC-" + token(), null, "Prampram", "Esi Owusu", "020 111 2222", today.minusYears(3),
                today.plusDays(10), null, null)));
        assertThat(driver.status()).isEqualTo("ACTIVE");
        // The medical certificate running out shows with the papers due.
        assertThat(register.summary().expiring()).anySatisfy(e -> {
            assertThat(e.id()).isEqualTo(driver.id());
            assertThat(e.document()).isEqualTo("Medical certificate");
        });
        assertRule(() -> as(APPOINTMENTS, () -> register.saveDriver(driver.id(), input(driver, "SUSPENDED", null))), "REASON_REQUIRED");
        DriverView suspended = as(APPOINTMENTS, () -> register.saveDriver(driver.id(), input(driver, "SUSPENDED", "Speeding on the motorway")));
        assertThat(suspended.active()).isFalse();
        UUID truck = truck(reg("DR"), "TIPPER", 32);
        OffsetDateTime leave = OffsetDateTime.now().plusHours(1);
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(new BookingInput("OTHER", truck, driver.id(), leave, leave.plusHours(2), null, null,
                null, null, null, "Tema", "Errand", null))), "DRIVER_INACTIVE");
        as(APPOINTMENTS, () -> register.addEvent(driver.id(), new FleetRegister.EventInput("TRAINING", today, "Defensive driving course", null, null)));
        Map<String, Object> profile = register.profile(driver.id());
        assertThat(rows(profile.get("events"))).hasSize(2);

        // A sign-in with the driver role is linked to one driver only.
        String user = "t-user-" + token();
        when(staff.withRole(Roles.DRIVER)).thenReturn(List.of(new StaffApi.Member(user, "yaw", "Yaw Owusu", "yaw@pms.local", true)));
        assertThat(as(APPOINTMENTS, () -> register.linkSignIn(driver.id(), user)).userId()).isEqualTo(user);
        UUID other = driver();
        assertRule(() -> as(APPOINTMENTS, () -> register.linkSignIn(other, user)), "SIGN_IN_TAKEN");
        assertRule(() -> as(APPOINTMENTS, () -> register.linkSignIn(other, "someone-else")), "NOT_A_DRIVER_SIGN_IN");
        assertThat(register.driverForUser(user)).map(DriverView::id).contains(driver.id());
        // A sign-in without a driver gets a clear answer on the phone.
        assertRule(() -> as(person("t-unlinked", "Nobody", Roles.DRIVER), () -> driverApp.home()), "NOT_LINKED");
    }

    /* ================================================================ helpers */

    private static DriverInput input(DriverView d, String status, String reason) {
        return new DriverInput(d.name(), d.phone(), d.licenceNo(), d.licenceClass(), d.licenceUntil(), null, d.version(), status, reason, null,
                d.staffNo(), d.nationalId(), d.address(), d.emergencyName(), d.emergencyPhone(), d.hiredOn(), d.medicalUntil(), d.defaultVehicleId(),
                d.notes());
    }

    private PlaceView plant() {
        return library.plant().orElseGet(() -> as(APPOINTMENTS, () -> library.savePlace(null, new PlaceInput("Test plant", "PLANT", 5.784, 0.098,
                null, true, null))));
    }

    private PlaceView place(String name, double lat, double lng) {
        return as(APPOINTMENTS, () -> library.savePlace(null, new PlaceInput(name + " " + token(), "QUARRY", lat, lng, null, true, null)));
    }

    /** A place a fixed distance from the plant, so the trips measure the same wherever the plant is (the demo plant is at Tsopoli). */
    private PlaceView place(String name, PlaceView plant, double dLat, double dLng) {
        return place(name, plant.lat() + dLat, plant.lng() + dLng);
    }

    private static double[] point(PlaceView p) {
        return new double[] {p.lat(), p.lng()};
    }

    private static double[] near(PlaceView plant, double dLat, double dLng) {
        return new double[] {plant.lat() + dLat, plant.lng() + dLng};
    }

    private static PointInput fix(PlaceView plant, double dLat, double dLng, int secondsAgo) {
        return fix(plant.lat() + dLat, plant.lng() + dLng, secondsAgo);
    }

    private static PointInput fix(double lat, double lng, int secondsAgo) {
        return new PointInput(lat, lng, 15.0, 40.0, 180.0, OffsetDateTime.now().minusSeconds(secondsAgo));
    }

    /** What the gate's scanner says about the pass, as the gate officer. */
    private boolean passValid(String code) {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("gate", "",
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("PERM_GATE_RECORD"))));
        try {
            return Boolean.TRUE.equals(as(GATE, () -> passes.check(code)).get("valid"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private List<String> eventKinds(UUID trip) {
        return jdbc.sql("SELECT kind FROM fleet.trip_events WHERE appointment_id = :a ORDER BY at, created_at").param("a", trip).query(String.class).list();
    }

    /** A sign-in with the driver role, linked to the driver. */
    private CurrentUser signIn(UUID driver) {
        String id = "t-drv-" + token();
        jdbc.sql("UPDATE fleet.drivers SET user_id = :u, user_name = 'Test sign-in' WHERE id = :d").param("u", id).param("d", driver).update();
        return person(id, "Driver " + id, Roles.DRIVER);
    }

    private void approvedRoute(UUID trip) {
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, name, path, distance_km, duration_min, source, status, proposed_by,
                    proposed_name, decided_by, decided_name, decided_at)
                VALUES (:id, :a, 'Test route', CAST('[[5.784,0.098],[5.637,0.016]]' AS jsonb), 18.5, 35, 'DRAWN', 'APPROVED', 't-driver',
                    'Test driver', 't-opsupervisor', 'Test supervisor', now())
                """).param("id", Ids.newId()).param("a", trip).update();
    }

    /** A company truck back loaded, then empty, over the weighbridge software: its receipt ticket brings in the load. */
    private TicketView receipt(String reg, String gross, String tare) {
        String no = scaleNo();
        TicketView loaded = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal(gross), null, "PENDING", null, null, null, null,
                null, null, null, null, null, null, "Tsopoli", null)));
        as(RAW, () -> offloads.offload(loaded.id(), "CLINKER", null)); // the raw materials officer confirms it in its bay
        TicketView t = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal(tare), "EXITED", null, null,
                null, null, null, null, null, null, null, null, "Tsopoli", null)));
        assertThat(t.outcome()).isEqualTo("RECEIVED");
        return t;
    }


    /** The weighbridge prints the truck's waybill; the gate checks it (the address in its QR code) to let a cement truck out. */
    private String waybill(UUID ticketId) {
        as(OPERATOR, () -> waybills.pdf(ticketId));
        return "https://plant.example/verify/" + jdbc.sql("""
                SELECT verify_token FROM documents.documents WHERE doc_type = 'WAYBILL' AND subject_id = :id ORDER BY version DESC LIMIT 1
                """).param("id", ticketId).query(String.class).single();
    }

    private WarehouseLoading.CementLoad cementLoad(UUID slipId) {
        return as(PACKING, () -> warehouse.board(null)).cement().stream().filter(l -> l.slip().id().equals(slipId)).findFirst().orElseThrow();
    }

    private WarehouseLoading.RawLoad rawLoad(UUID appointmentId, int tripNo) {
        return as(RAW, () -> warehouse.board(null)).raw().stream().filter(l -> appointmentId.equals(l.appointmentId()) && l.tripNo() == tripNo)
                .findFirst().orElseThrow();
    }

    private TicketView dispatch(String no, String reg, String gross, String tare) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "DISPATCH", gross == null ? null : new BigDecimal(gross),
                tare == null ? null : new BigDecimal(tare), gross != null ? "EXITED" : "PENDING", null, null, null, null, null, null, null, null,
                null, null, "Tsopoli", null)));
    }

    record Material(UUID supplierId, String itemCode) {
    }

    private Material material() {
        String token = token();
        UUID supplier = Ids.newId();
        jdbc.sql("INSERT INTO payables.suppliers (id, code, name, category) VALUES (:id, :code, :name, 'RAW_MATERIAL')")
                .param("id", supplier).param("code", "TT" + token).param("name", "Trips test quarry " + token).update();
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, :name, 'RAW_MATERIAL', 'TONNE')")
                .param("id", Ids.newId()).param("code", "TLIME-" + token).param("name", "Trips test limestone " + token).update();
        return new Material(supplier, "TLIME-" + token);
    }

    private UUID truck(String reg, String kind, int capacity) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, roadworthy_until, insurance_until)
                VALUES (:id, :no, :reg, :kind, :cap, :until, :until)
                """).param("id", id).param("no", "T-" + Ids.newToken().substring(0, 8)).param("reg", reg).param("kind", kind)
                .param("cap", capacity).param("until", today.plusYears(1)).update();
        return id;
    }

    private UUID driver() {
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_until) VALUES (:id, :name, '+233244555666', :lic, :until)")
                .param("id", id).param("name", "Driver " + Ids.newToken().substring(0, 5)).param("lic", "DL-" + Ids.newToken().substring(0, 8))
                .param("until", today.plusYears(2)).update();
        return id;
    }

    private CustomerView distributor() {
        CustomerView c = as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Trips distributor " + token(),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", OFFICER.id()).param("n", OFFICER.displayName()).update();
        return c;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> rows(Object o) {
        return (List<Object>) o;
    }

    private static String token() {
        return Ids.newToken().replaceAll("[^A-Za-z0-9]", "").toUpperCase().substring(0, 6);
    }

    private static String scaleNo() {
        return "TST" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
    }

    private static String reg(String prefix) {
        return prefix + " " + ThreadLocalRandom.current().nextInt(1000, 10000) + "-" + ThreadLocalRandom.current().nextInt(10, 27);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
