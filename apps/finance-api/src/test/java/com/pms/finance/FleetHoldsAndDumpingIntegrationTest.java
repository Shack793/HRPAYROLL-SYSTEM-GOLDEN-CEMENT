// Trucks on hold take no bookings, an incident with photos holds the truck until it is resolved, every truck change on a booking is kept, and a dumping trip takes the material off stock as it leaves.
package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Breakdowns;
import com.pms.finance.fleet.internal.FleetRegister;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.internal.Disposals;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FleetHoldsAndDumpingIntegrationTest {

    static final CurrentUser APPOINTMENTS = person("t-fh-appointments", "Nana Adjei", Roles.APPOINTMENT_OFFICER);
    static final CurrentUser GATE = person("t-fh-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser STORE = person("t-fh-store", "Kojo Store", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser GM = person("t-fh-gm", "Nana Manager", Roles.GENERAL_MANAGER);
    static final CurrentUser FINANCE = person("t-fh-fin", "Efua Finance", Roles.FINANCE_SUPERVISOR);
    static final String JPEG = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16,
            'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0, (byte) 0xFF, (byte) 0xD9});

    @Autowired JdbcClient jdbc;
    @Autowired Appointments appointments;
    @Autowired Breakdowns breakdowns;
    @Autowired FleetRegister register;
    @Autowired Disposals disposals;
    @Autowired InventoryApi inventory;
    @Autowired ApprovalsApi approvals;
    @Autowired FinanceClock clock;

    LocalDate today;

    @BeforeEach
    void day() {
        today = clock.today();
    }

    @Test
    void aTruckOnHoldTakesNoBookingsUntilItIsBackInService() {
        UUID truck = truck("GT " + reg() + "-24", "TIPPER", 30);
        UUID driver = driver();
        FleetRegister.VehicleView held = as(APPOINTMENTS, () -> register.hold(truck, "Waiting for the police report on a scrape at the gate"));
        assertThat(held.status()).isEqualTo("ON_HOLD");
        assertThat(held.holdReason()).isEqualTo("Waiting for the police report on a scrape at the gate");
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(errand(truck, driver))), "TRUCK_UNAVAILABLE");
        assertRule(() -> as(APPOINTMENTS, () -> register.hold(truck, "Again")), "NOT_AVAILABLE");
        FleetRegister.VehicleView back = as(APPOINTMENTS, () -> register.release(truck));
        assertThat(back.status()).isEqualTo("AVAILABLE");
        assertThat(back.holdReason()).isNull();
        assertThat(as(APPOINTMENTS, () -> appointments.book(errand(truck, driver))).status()).isEqualTo("SCHEDULED");
    }

    @Test
    void anIncidentWithPhotosHoldsTheTruckUntilItIsResolved() {
        UUID truck = truck("GT " + reg() + "-24", "FLATBED", 20);
        Breakdowns.BreakdownDetail d = as(APPOINTMENTS, () -> breakdowns.report(truck, new Breakdowns.ReportInput(null, "Tema motorway",
                "Side mirror broken by a passing truck", 120_000, null, null, "ACCIDENT", List.of(JPEG))));
        assertThat(d.breakdown().breakdownNo()).startsWith("INC-");
        assertThat(d.breakdown().kind()).isEqualTo("ACCIDENT");
        assertThat(d.breakdown().photos()).isEqualTo(1);
        assertThat(breakdowns.photo(d.breakdown().id(), 1)).hasValueSatisfying(p -> assertThat(p.contentType()).isEqualTo("image/jpeg"));
        FleetRegister.VehicleView v = register.vehicle(truck);
        assertThat(v.status()).isEqualTo("ON_HOLD");
        assertThat(v.holdReason()).startsWith("Accident " + d.breakdown().breakdownNo());
        assertRule(() -> as(APPOINTMENTS, () -> register.release(truck)), "INCIDENT_OPEN");
        UUID other = truck("GT " + reg() + "-24", "FLATBED", 20);
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.report(other, new Breakdowns.ReportInput(null, "Yard", "A dent on the tailgate", null, null, null,
                "OTHER", List.of(JPEG, JPEG, JPEG, JPEG)))), "TOO_MANY_PHOTOS");
        assertRule(() -> as(APPOINTMENTS, () -> breakdowns.report(other, new Breakdowns.ReportInput(null, "Yard", "A dent on the tailgate", null, null, null,
                "FIRE", List.of()))), "BAD_KIND");
        as(APPOINTMENTS, () -> breakdowns.resolve(d.breakdown().id(), new Breakdowns.ResolveInput("Mirror replaced", "AVAILABLE", new BigDecimal("450"),
                "Tema workshop", null, null)));
        assertThat(register.vehicle(truck).status()).isEqualTo("AVAILABLE");
        assertThat(breakdowns.list("ALL", today, today, 50)).extracting(Breakdowns.BreakdownView::id).contains(d.breakdown().id());
    }

    @Test
    void everyTruckChangeOnABookingIsKept() {
        UUID first = truck("GT " + reg() + "-24", "TIPPER", 30);
        UUID second = truck("GT " + reg() + "-24", "TIPPER", 30);
        UUID driver = driver();
        AppointmentView booking = as(APPOINTMENTS, () -> appointments.book(errand(first, driver)));
        as(APPOINTMENTS, () -> appointments.replaceTruck(booking.id(), new Appointments.ReplaceInput(second, null, "Gearbox noise on the first truck")));
        AppointmentView after = appointments.get(booking.id());
        assertThat(after.vehicleId()).isEqualTo(second);
        assertThat(after.truckChanges()).isEqualTo(1);
        List<Appointments.TruckChange> changes = appointments.truckChanges(booking.id());
        assertThat(changes).hasSize(1);
        assertThat(changes.getFirst().reason()).isEqualTo("Gearbox noise on the first truck");
        assertThat(changes.getFirst().changedName()).isEqualTo("Nana Adjei");
    }

    @Test
    void aDumpingTripTakesTheSignedTonnesOffStockAsItLeaves() {
        UUID clay = Ids.newId();
        String code = "TDCLAY" + System.nanoTime() % 1_000_000_000L;
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, 'Test dumping clay', 'RAW_MATERIAL', 'TONNE')")
                .param("id", clay).param("code", code).update();
        as(STORE, () -> {
            inventory.post(new InventoryApi.Posting("OPENING", "TEST", UUID.randomUUID(), "T-OPEN-" + code, clock.now(), "Opening count",
                    List.of(new InventoryApi.Posting.Line(clay, InventoryApi.RAW_MATERIALS, new BigDecimal("40")))));
            return null;
        });
        Disposals.DisposalView d = as(STORE, () -> disposals.request(new Disposals.DisposalInput(clay, new BigDecimal("8"), "CONTAMINATED",
                "Mixed with scrap metal", "Ningo dump site", null)));
        UUID truck = truck("GT " + reg() + "-24", "TIPPER", 30);
        UUID tanker = truck("GT " + reg() + "-24", "TANKER", 30);
        UUID driver = driver();
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(dumping(truck, driver, d.id()))), "DUMPING_REQUIRED");
        as(GM, () -> disposals.decide(d.id(), true, null));
        as(FINANCE, () -> approvals.sign(d.approvalId(), true, null));
        assertRule(() -> as(APPOINTMENTS, () -> appointments.book(dumping(tanker, driver, d.id()))), "WRONG_TRUCK");
        AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(dumping(truck, driver, d.id())));
        assertThat(trip.purpose()).isEqualTo("RAW_MATERIAL_DUMPING");
        assertThat(trip.destination()).isEqualTo("Ningo dump site");
        assertThat(trip.expectedTonnes()).isEqualByComparingTo("8");
        assertThat(disposals.job(d.id()).orElseThrow().status()).isEqualTo("BOOKED");
        as(APPOINTMENTS, () -> appointments.cancel(trip.id(), "Truck needed for a delivery"));
        assertThat(disposals.job(d.id()).orElseThrow().status()).isEqualTo("APPROVED");
        AppointmentView again = as(APPOINTMENTS, () -> appointments.book(dumping(truck, driver, d.id())));
        approvedRoute(again.id());
        as(GATE, () -> appointments.depart(again.id()));
        assertThat(disposals.job(d.id()).orElseThrow().status()).isEqualTo("DUMPED");
        assertThat(inventory.balance(clay, InventoryApi.RAW_MATERIALS)).isEqualByComparingTo("32");
        assertThat(jdbc.sql("SELECT kind FROM inventory.movements WHERE item_id = :i ORDER BY id DESC LIMIT 1").param("i", clay).query(String.class).single())
                .isEqualTo("DISPOSAL");
    }

    private void approvedRoute(UUID appointment) {
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, name, path, distance_km, duration_min, source, status, proposed_by, proposed_name,
                    decided_by, decided_name, decided_at)
                VALUES (:id, :a, 'Plant to Ningo dump site', CAST('[[5.8347, 0.2182], [5.80, 0.20]]' AS jsonb), 6, 15, 'ROAD', 'APPROVED', 't-fh-driver',
                    'Driver', 't-fh-appointments', 'Nana Adjei', now())
                """).param("id", Ids.newId()).param("a", appointment).update();
    }

    private Appointments.BookingInput errand(UUID truck, UUID driver) {
        OffsetDateTime depart = clock.now().plusHours(2);
        return new Appointments.BookingInput("OTHER", truck, driver, depart, depart.plusHours(3), null, null, null, null, null, "Tema port", "Collect spare parts",
                null);
    }

    private Appointments.BookingInput dumping(UUID truck, UUID driver, UUID disposal) {
        OffsetDateTime depart = clock.now().plusMinutes(30);
        return new Appointments.BookingInput("RAW_MATERIAL_DUMPING", truck, driver, depart, depart.plusHours(3), null, null, null, null, null, null, null,
                null, null, null, null, disposal);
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

    private static String reg() {
        return String.valueOf(1000 + (System.nanoTime() / 1000) % 9000);
    }

    private static CurrentUser person(String id, String name, String role) {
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
