package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.Candidate;
import com.pms.finance.fleet.internal.Appointments.ReliefInput;
import com.pms.finance.fleet.internal.Appointments.ReplaceInput;
import com.pms.finance.fleet.internal.Breakdowns;
import com.pms.finance.fleet.internal.Breakdowns.BreakdownDetail;
import com.pms.finance.fleet.internal.Breakdowns.ReportInput;
import com.pms.finance.fleet.internal.Breakdowns.ResolveInput;
import com.pms.finance.fleet.internal.FleetRegister;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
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
 * Company trucks that break down, against a real PostgreSQL: the truck stops taking bookings, its bookings move to
 * another truck (whose new pass replaces the old one), a trip it was out on is taken over by a relief truck, and the
 * truck goes back into service with the repair in its service log.
 */
@SpringBootTest
@ActiveProfiles("test")
class FleetBreakdownIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser PACKING = person("t-packing", "Esi Mensah", Roles.FINISHED_GOODS_OFFICER);
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser OPERATOR = person("t-wb-operator", "Ama Owusu", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser APPOINTMENTS = person("t-appointments", "Nana Adjei", Roles.APPOINTMENT_OFFICER);
    static final CurrentUser SOFTWARE = new CurrentUser("svc-weighbridge-software", "service-account-weighbridge-service", "Weighbridge software", null,
            Set.of(), Set.of(), Set.of("finance.inventory.write"), null, "weighbridge-service", "1", true);

    @Autowired JdbcClient jdbc;
    @Autowired com.pms.finance.weighbridge.internal.Waybills waybills;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired LoadingService loading;
    @Autowired Tickets tickets;
    @Autowired Gate gate;
    @Autowired LoadingBay bay;
    @Autowired Appointments appointments;
    @Autowired Breakdowns breakdowns;
    @Autowired FleetRegister register;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate today = LocalDate.now();

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE", "TONNE",
                    null, null, "STD", true, "PRODUCTS"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-FLEET'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-FLEET', 'Test fleet prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from) VALUES
                        (:a, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01'),
                        (:b, :l, 'SVC-HAUL-ZONE-A', 'TONNE', 0, 50.00, '2025-01-01')
                    """).param("a", Ids.newId()).param("b", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void aTruckThatBreaksDownBeforeLeavingStopsTakingBookingsAndItsBookingMovesToAnotherTruck() {
        Material m = material();
        UUID broken = truck(reg("BK"), "TIPPER", 32);
        UUID spare = truck(reg("SP"), "TIPPER", 32);
        UUID tanker = truck(reg("TK"), "TANKER", 32);
        UUID driver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusHours(2);
        AppointmentView booking = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("RAW_MATERIAL_PICKUP", broken, driver,
                leave, leave.plusHours(6), m.supplierId(), m.itemCode(), new BigDecimal("28"), "Quarry", null, null, null, null)));
        String oldPass = token(booking.id());

        BreakdownDetail reported = as(APPOINTMENTS, () -> breakdowns.report(broken,
                new ReportInput(null, "Workshop yard", "Gearbox will not engage", 182_400)));
        assertThat(reported.breakdown().status()).isEqualTo("OPEN");
        assertThat(reported.breakdown().breakdownNo()).startsWith("BRK-");
        assertThat(reported.breakdown().appointmentId()).isNull();
        assertThat(reported.bookings()).extracting(AppointmentView::id).containsExactly(booking.id());
        assertThat(register.vehicle(broken).status()).isEqualTo("BROKEN_DOWN");
        assertThat(register.vehicle(broken).openBreakdown()).isEqualTo(reported.breakdown().breakdownNo());

        // Out of service: no new bookings, no second report, and editing the truck can't quietly put it back.
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("OTHER", broken, driver,
                leave.plusDays(2), leave.plusDays(2).plusHours(2), null, null, null, null, null, null, "Fuel run", null))), "TRUCK_UNAVAILABLE");
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.report(broken, new ReportInput(null, "Yard", "Again", null))), "ALREADY_REPORTED");
        FleetRegister.VehicleView v = register.vehicle(broken);
        assertRule(() -> as(APPOINTMENTS, () -> register.saveVehicle(broken, new FleetRegister.VehicleInput(v.regNo(), v.kind(), null,
                v.capacityT(), "AVAILABLE", v.roadworthyUntil(), v.insuranceUntil(), null, null, v.version()))), "OPEN_BREAKDOWN");
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.relieve(reported.breakdown().id(), new ReliefInput(spare, driver, null, null, null))),
                "NO_TRIP");

        // A tipper out now but back an hour before the booking leaves can still take it.
        UUID busy = truck(reg("BZ"), "TIPPER", 32);
        UUID busyDriver = driver();
        OffsetDateTime soon = OffsetDateTime.now().plusMinutes(5);
        AppointmentView errand = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("OTHER", busy, busyDriver, soon,
                soon.plusMinutes(50), null, null, null, null, null, "Tema", "Fuel and tyres", null)));
        approvedRoute(errand.id());
        as(APPOINTMENTS, () -> appointments.depart(errand.id()));

        // The spare tipper fits; the tanker can't carry raw materials; the broken truck isn't offered.
        Appointments.ReplacementOptions options = as(APPOINTMENTS, () -> appointments.replacementOptions(booking.id()));
        assertThat(options.mode()).isEqualTo("REPLACE");
        assertThat(options.trucks()).extracting(Candidate::id).doesNotContain(broken);
        assertThat(options.trucks()).filteredOn(c -> c.id().equals(busy)).singleElement().satisfies(c -> assertThat(c.fits()).isTrue());
        assertThat(options.trucks()).filteredOn(c -> c.id().equals(spare)).singleElement().satisfies(c -> assertThat(c.fits()).isTrue());
        assertThat(options.trucks()).filteredOn(c -> c.id().equals(tanker)).singleElement()
                .satisfies(c -> assertThat(c.fits()).isFalse());

        assertRule(() -> as(APPOINTMENTS, () -> appointments.replaceTruck(booking.id(), new ReplaceInput(spare, null, " "))), "REQUIRED");
        AppointmentView moved = as(APPOINTMENTS, () -> appointments.replaceTruck(booking.id(), new ReplaceInput(spare, null, "Gearbox failed")));
        assertThat(moved.vehicleId()).isEqualTo(spare);
        assertThat(moved.status()).isEqualTo("SCHEDULED");
        assertThat(token(booking.id())).isNotEqualTo(oldPass);

        // Repaired: back in service, the repair in its service log, the next service flagged when due.
        BreakdownDetail resolved = as(APPOINTMENTS, () -> breakdowns.resolve(reported.breakdown().id(),
                new ResolveInput("Gearbox rebuilt", "AVAILABLE", new BigDecimal("4850.00"), "Tema Motors", null, today.plusDays(3))));
        assertThat(resolved.breakdown().status()).isEqualTo("RESOLVED");
        assertThat(register.vehicle(broken).status()).isEqualTo("AVAILABLE");
        assertThat(register.vehicle(broken).serviceDue()).isEqualTo(today.plusDays(3));
        assertThat(rows(breakdowns.history(broken).get("services"))).hasSize(1);
        assertThat(register.summary().expiring()).anySatisfy(e -> {
            assertThat(e.id()).isEqualTo(broken);
            assertThat(e.document()).isEqualTo("Service");
        });
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.resolve(reported.breakdown().id(),
                new ResolveInput("Again", "AVAILABLE", null, null, null, null))), "NOT_OPEN");
    }

    @Test
    void aDeliveryTruckThatBreaksDownOnTheRoadIsRelievedAndTheOrderShowsIt() {
        CustomerView c = distributor();
        UUID site = Ids.newId();
        jdbc.sql("INSERT INTO sales.delivery_sites (id, customer_id, name, address, zone) VALUES (:id, :c, 'Kasoa depot', 'Kasoa Old Market Road', 'A')")
                .param("id", site).param("c", c.id()).update();
        Sales.OrderView o = as(OFFICER, () -> orders.create(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))), "DELIVERY", site, today, null, null, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String reg = reg("GD");
        UUID broken = truck(reg, "FLATBED", 32);
        UUID relief = truck(reg("RL"), "FLATBED", 32);
        UUID small = truck(reg("SM"), "FLATBED", 10);
        UUID tanker = truck(reg("TK"), "TANKER", 32);
        UUID driver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(30);
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("FINISHED_PRODUCT_DELIVERY",
                broken, driver, leave, leave.plusHours(6), null, null, null, null, o.id(), null, null, null)));
        as(MANAGER, () -> orders.sendForLoading(o.id(), null));
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.slipNo()));
        String no = scaleNo();
        scale(no, reg, null, "14000");
        as(PACKING, () -> bay.confirm(slip.id(), null));
        TicketView out = scale(no, reg, "44000", null);
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        as(GATE, () -> gate.exit(pass.id(), waybill(out.id())));
        assertThat(appointments.get(trip.id()).status()).isEqualTo("DEPARTED");

        BreakdownDetail reported = as(APPOINTMENTS, () -> breakdowns.report(broken, new ReportInput(null, "Kasoa toll booth", "Burst tyre and bent rim", null)));
        assertThat(reported.breakdown().appointmentId()).isEqualTo(trip.id());
        assertThat(reported.breakdown().tripStatus()).isEqualTo("DEPARTED");

        // 600 bags of 50 kg are on board: a 10 t truck is too small and a tanker can't take bags.
        Appointments.ReplacementOptions options = as(APPOINTMENTS, () -> appointments.replacementOptions(trip.id()));
        assertThat(options.mode()).isEqualTo("RELIEF");
        assertThat(options.loadTonnes()).isEqualByComparingTo("30");
        assertThat(options.trucks()).filteredOn(t -> t.id().equals(relief)).singleElement().satisfies(t -> assertThat(t.fits()).isTrue());
        assertThat(options.trucks()).filteredOn(t -> t.id().equals(small)).singleElement().satisfies(t -> assertThat(t.reason()).contains("10 t"));
        assertThat(options.trucks()).filteredOn(t -> t.id().equals(tanker)).singleElement().satisfies(t -> assertThat(t.fits()).isFalse());
        UUID breakdown = reported.breakdown().id();
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.relieve(breakdown, new ReliefInput(small, driver, null, null, null))), "TOO_SMALL");

        // The same driver moves to the relief truck, which takes the load on to the customer.
        BreakdownDetail relieved = as(APPOINTMENTS, () -> breakdowns.relieve(breakdown, new ReliefInput(relief, driver, null, null, "Transfer at the toll")));
        AppointmentView reliefTrip = appointments.get(relieved.breakdown().reliefAppointmentId());
        assertThat(reliefTrip.replacesId()).isEqualTo(trip.id());
        assertThat(reliefTrip.tripRef()).isEqualTo(slip.slipNo());
        assertThat(reliefTrip.orderId()).isEqualTo(o.id());
        assertThat(reliefTrip.note()).contains(trip.apptNo(), reported.breakdown().breakdownNo(), "Kasoa toll booth");
        assertThat(appointments.get(trip.id()).status()).isEqualTo("REPLACED");
        assertThat(appointments.get(trip.id()).relievedBy()).isEqualTo(reliefTrip.apptNo());
        assertThat(jdbc.sql("SELECT count(*) FROM sales.order_events WHERE order_id = :o AND kind = 'TRUCK_REPLACED'")
                .param("o", o.id()).query(Long.class).single()).isEqualTo(1);
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.relieve(breakdown, new ReliefInput(tanker, driver, null, null, null))), "ALREADY_RELIEVED");
        assertRule(() -> as(APPOINTMENTS, () -> appointments.change(reliefTrip.id(), new Appointments.BookingInput("FINISHED_PRODUCT_DELIVERY",
                relief, driver, leave, leave.plusHours(6), null, null, null, null, o.id(), null, null, null))), "RELIEF_TRIP");

        as(APPOINTMENTS, () -> appointments.depart(reliefTrip.id()));
        assertThat(as(APPOINTMENTS, () -> appointments.arrive(reliefTrip.id())).status()).isEqualTo("COMPLETED");

        // The broken truck went for repairs at the workshop.
        as(APPOINTMENTS, () -> breakdowns.resolve(breakdown, new ResolveInput("Towed to the workshop", "MAINTENANCE", null, null, null, null)));
        assertThat(register.vehicle(broken).status()).isEqualTo("MAINTENANCE");
    }

    @Test
    void aReliefNotNeededAfterAllIsCancelledAndTheTripCarriesOn() {
        Material m = material();
        UUID broken = truck(reg("BK"), "TIPPER", 32);
        UUID relief = truck(reg("RL"), "TIPPER", 32);
        UUID driver = driver();
        UUID reliefDriver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("RAW_MATERIAL_PICKUP", broken, driver,
                leave, leave.plusHours(6), m.supplierId(), m.itemCode(), new BigDecimal("28"), "Quarry", null, null, null, null)));
        approvedRoute(trip.id());
        as(GATE, () -> appointments.depart(trip.id()));
        BreakdownDetail reported = as(APPOINTMENTS, () -> breakdowns.report(broken, new ReportInput(null, "Nsawam road", "Overheating", null)));
        UUID breakdown = reported.breakdown().id();
        BreakdownDetail relieved = as(APPOINTMENTS, () -> breakdowns.relieve(breakdown, new ReliefInput(relief, reliefDriver, null, null, null)));
        UUID reliefTrip = relieved.breakdown().reliefAppointmentId();
        assertThat(appointments.get(reliefTrip).purpose()).isEqualTo("RAW_MATERIAL_PICKUP");
        assertThat(appointments.get(reliefTrip).expectedTonnes()).isEqualByComparingTo("28");

        // A mechanic fixed it at the roadside: the relief is called off and the trip is out on the road again.
        as(APPOINTMENTS, () -> appointments.cancel(reliefTrip, "Fixed at the roadside"));
        assertThat(appointments.get(trip.id()).status()).isEqualTo("DEPARTED");
        assertThat(breakdowns.get(breakdown).reliefAppointmentId()).isNull();
        // Still out on the trip, so it can only go back into service.
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.resolve(breakdown, new ResolveInput("Radiator hose", "MAINTENANCE", null, null, null, null))),
                "ON_TRIP");
        as(APPOINTMENTS, () -> breakdowns.resolve(breakdown, new ResolveInput("Radiator hose replaced at the roadside", null, null, null, null, null)));
        assertThat(register.vehicle(broken).status()).isEqualTo("AVAILABLE");
        assertThat(appointments.get(trip.id()).status()).isEqualTo("DEPARTED");
    }

    /* ================================================================ helpers */

    /** Trucks leave only on an approved route: chosen for the trip and approved by someone else before the gate lets it out. */
    private void approvedRoute(UUID trip) {
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, name, path, distance_km, duration_min, source, status, proposed_by,
                    proposed_name, decided_by, decided_name, decided_at)
                VALUES (:id, :a, 'Test route', CAST('[[5.784,0.098],[5.637,0.016]]' AS jsonb), 18.5, 35, 'DRAWN', 'APPROVED', 't-driver',
                    'Test driver', 't-opsupervisor', 'Test supervisor', now())
                """).param("id", Ids.newId()).param("a", trip).update();
    }

    private String token(UUID appointment) {
        return jdbc.sql("SELECT outbound_token FROM fleet.appointments WHERE id = :id").param("id", appointment).query(String.class).single();
    }


    /** The weighbridge prints the truck's waybill; the gate checks it (the address in its QR code) to let a cement truck out. */
    private String waybill(UUID ticketId) {
        as(OPERATOR, () -> waybills.pdf(ticketId));
        return "https://plant.example/verify/" + jdbc.sql("""
                SELECT verify_token FROM documents.documents WHERE doc_type = 'WAYBILL' AND subject_id = :id ORDER BY version DESC LIMIT 1
                """).param("id", ticketId).query(String.class).single();
    }

    private TicketView scale(String no, String reg, String gross, String tare) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "DISPATCH", gross == null ? null : new BigDecimal(gross),
                tare == null ? null : new BigDecimal(tare), gross != null ? "EXITED" : "PENDING", null, null, null, null, null, null, null, null,
                null, null, "Tsopoli", null)));
    }

    record Material(UUID supplierId, String itemCode) {
    }

    private Material material() {
        String token = Ids.newToken().replaceAll("[^A-Za-z0-9]", "").toUpperCase().substring(0, 6);
        UUID supplier = Ids.newId();
        jdbc.sql("INSERT INTO payables.suppliers (id, code, name, category) VALUES (:id, :code, :name, 'RAW_MATERIAL')")
                .param("id", supplier).param("code", "FQ" + token).param("name", "Fleet test quarry " + token).update();
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, :name, 'RAW_MATERIAL', 'TONNE')")
                .param("id", Ids.newId()).param("code", "FLIME-" + token).param("name", "Fleet test limestone " + token).update();
        return new Material(supplier, "FLIME-" + token);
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

    /** An account distributor the test sales officer looks after. */
    private CustomerView distributor() {
        CustomerView c = as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Fleet distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", OFFICER.id()).param("n", OFFICER.displayName()).update();
        return c;
    }

    private static String scaleNo() {
        return "TST" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
    }

    private static String reg(String prefix) {
        return prefix + " " + ThreadLocalRandom.current().nextInt(1000, 10000) + "-" + ThreadLocalRandom.current().nextInt(10, 27);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object o) {
        return (List<Map<String, Object>>) o;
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
