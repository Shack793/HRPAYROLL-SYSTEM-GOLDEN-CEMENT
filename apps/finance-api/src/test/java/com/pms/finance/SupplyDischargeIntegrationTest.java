package com.pms.finance;

import com.pms.finance.fleet.internal.BulkBookings.TruckInput;
import com.pms.finance.fleet.internal.BulkBookings.BulkView;
import com.pms.finance.fleet.internal.BulkBookings.BulkInput;
import com.pms.finance.fleet.internal.BulkBookings;
import com.pms.finance.inventory.internal.WarehouseLoading;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.fleet.BulkDischarges;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.supply.internal.Discharges;
import com.pms.finance.supply.internal.Discharges.DischargeInput;
import com.pms.finance.supply.internal.Discharges.DischargeView;
import com.pms.finance.weighbridge.internal.Tickets;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Bulk discharges against a real PostgreSQL: loads weighed in join their discharge on their own (the supplier's trucks,
 * and company trucks booked for it, several loads on one booking), what arrived is compared with what was expected, and a
 * difference beyond the tolerance waits for the supervisor's sign-off. Loads that fit no single discharge are matched by hand.
 */
@SpringBootTest
@ActiveProfiles("test")
class SupplyDischargeIntegrationTest {

    static final CurrentUser RAW = person("t-raw", "Akosua Boateng", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-opsupervisor", "Adwoa Frimpong", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser APPOINTMENTS = person("t-appointments", "Nana Adjei", Roles.APPOINTMENT_OFFICER);
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser SOFTWARE = new CurrentUser("svc-weighbridge-software", "service-account-weighbridge-service", "Weighbridge software", null,
            Set.of(), Set.of(), Set.of("finance.inventory.write"), null, "weighbridge-service", "1", true);

    @Autowired com.pms.finance.platform.settings.SettingsService supplierPolicy;
    @org.junit.jupiter.api.BeforeEach void legacyReceiptMode() {
        as(CurrentUser.system("Legacy integration test"), () -> supplierPolicy.update(com.pms.finance.platform.settings.SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(),"false"));
    }
    @org.junit.jupiter.api.AfterEach void restoreSupplierAppointmentPolicy() {
        as(CurrentUser.system("Test cleanup"), () -> supplierPolicy.update(com.pms.finance.platform.settings.SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(),"true"));
    }
    @Autowired JdbcClient jdbc;
    @Autowired Discharges discharges;
    @Autowired Appointments appointments;
    @Autowired BulkBookings bulk;
    @Autowired WarehouseLoading warehouse;
    @Autowired Gate gate;
    @Autowired Tickets tickets;
    @Autowired com.pms.finance.weighbridge.internal.Offloads offloads;
    @MockitoBean StaffApi staff;

    LocalDate today = LocalDate.now();

    @Test
    void theSuppliersLoadsJoinTheDischargeAndItIsFinishedWithinTheTolerance() {
        Material m = material();
        assertRule(() -> as(RAW, () -> discharges.open(input(m, "60", null))), "REQUIRED");
        DischargeView d = as(RAW, () -> discharges.open(input(m, "60", "MV Test Star, Tema Port")));
        assertThat(d.dischargeNo()).startsWith("DSC-");
        assertThat(d.tolerancePct()).isEqualByComparingTo("0.50");
        assertRule(() -> as(RAW, () -> discharges.open(new DischargeInput(m.itemCode(), m.supplierId(), "Again", d.reference(), new BigDecimal("5"),
                null, null, null, null, null))), "DUPLICATE_REFERENCE");

        // The supplier's hauliers bring two loads: each joins the only open discharge for its supplier and material.
        supplierLoad(m, "44000", "14100");
        supplierLoad(m, "43900", "13900");
        waitFor(() -> discharges.get(d.id()).loads() == 2);
        DischargeView two = discharges.get(d.id());
        assertThat(two.receivedTonnes()).isEqualByComparingTo("59.900");
        assertThat(two.remainingTonnes()).isEqualByComparingTo("0.100");
        assertThat(two.nowWithin()).isTrue();
        assertThat(two.comparison()).contains("short of", "within");
        assertThat(rows(discharges.detail(d.id()).get("loads"))).hasSize(2);

        DischargeView finished = as(RAW, () -> discharges.finish(d.id(), null));
        assertThat(finished.status()).isEqualTo("FINISHED");
        assertThat(finished.finalTonnes()).isEqualByComparingTo("59.900");
        assertThat(finished.varianceTonnes()).isEqualByComparingTo("-0.100");
        assertThat(finished.withinTolerance()).isTrue();
        // Finished stays finished, and later loads no longer join it.
        assertRule(() -> as(SUPERVISOR, () -> discharges.reopen(d.id(), "More came")), "NOT_WAITING");
        TicketView late = supplierLoad(m, "44000", "14000");
        settled();
        assertThat(discharges.get(d.id()).loads()).isEqualTo(2);
        assertThat(discharges.unmatched(7)).anyMatch(u -> u.load().ticketId().equals(late.id()));
    }

    @Test
    void companyTrucksBookedForTheDischargeBringTheirLoadsAndABigDifferenceWaitsForTheSupervisor() {
        Material m = material();
        DischargeView d = as(RAW, () -> discharges.open(input(m, "100", "Quarry contract, Shai Hills")));
        String reg = reg("SD");
        UUID truck = truck(reg);
        UUID driver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        // Booked for the discharge: its supplier and material come with it.
        AppointmentView booking = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", truck, driver, leave, leave.plusHours(8),
                null, null, new BigDecimal("30"), "Shai Hills", null, null, null, null, 3, null, d.id())));
        // A second truck booked for it, which never leaves.
        UUID spare = truck(reg("SD"));
        UUID spareDriver = driver();
        AppointmentView idle = as(APPOINTMENTS, () -> appointments.book(new BookingInput("RAW_MATERIAL_PICKUP", spare, spareDriver, leave,
                leave.plusHours(8), null, null, new BigDecimal("30"), "Shai Hills", null, null, null, null, 1, null, d.id())));
        assertThat(booking.dischargeNo()).isEqualTo(d.dischargeNo());
        assertThat(booking.supplierId()).isEqualTo(m.supplierId());
        assertThat(appointments.openDischarges()).anyMatch(x -> x.id().equals(d.id()));
        approvedRoute(booking.id());

        as(GATE, () -> appointments.depart(booking.id()));
        companyLoad(reg, "44100", "14200");
        waitFor(() -> discharges.get(d.id()).loads() == 1);
        assertThat(rows(discharges.detail(d.id()).get("loads"))).singleElement()
                .satisfies(l -> assertThat(((Discharges.LoadView) l).how()).isEqualTo("BOOKING"));
        assertThat(appointments.get(booking.id()).status()).isEqualTo("BETWEEN_TRIPS");

        // On hold: still taking loads, but no truck goes out for it until it resumes.
        assertRule(() -> as(RAW, () -> discharges.hold(d.id(), " ")), "REQUIRED");
        DischargeView held = as(APPOINTMENTS, () -> discharges.hold(d.id(), "The vessel waits for a berth"));
        assertThat(held.status()).isEqualTo("ON_HOLD");
        assertThat(held.holdReason()).isEqualTo("The vessel waits for a berth");
        assertThat(appointments.openDischarges()).anyMatch(x -> x.id().equals(d.id()));
        assertRule(() -> as(GATE, () -> appointments.depart(booking.id())), "DISCHARGE_ON_HOLD");
        assertRule(() -> as(RAW, () -> discharges.hold(d.id(), "Again")), "NOT_IN_PROGRESS");
        assertThat(as(RAW, () -> discharges.resume(d.id())).status()).isEqualTo("OPEN");
        as(GATE, () -> appointments.depart(booking.id()));

        // A truck out on a load weighs in before the discharge is completed, so its load counts.
        assertRule(() -> as(RAW, () -> discharges.finish(d.id(), "Short shipment")), "TRUCKS_ON_THE_ROAD");
        companyLoad(reg, "44100", "14200");
        waitFor(() -> discharges.get(d.id()).loads() == 2);
        assertThat(appointments.get(booking.id()).status()).isEqualTo("BETWEEN_TRIPS");

        // 59.8 t of 100 t: far beyond the tolerance, so it must be explained and signed off by someone else.
        assertRule(() -> as(RAW, () -> discharges.finish(d.id(), null)), "EXPLAIN_DIFFERENCE");
        DischargeView waiting = as(RAW, () -> discharges.finish(d.id(), "The quarry ran out of crushed stone"));
        assertThat(waiting.status()).isEqualTo("AWAITING_SIGN_OFF");
        assertThat(waiting.withinTolerance()).isFalse();
        assertThat(waiting.variancePct()).isEqualByComparingTo("-40.20");
        // Completed, its bookings are done: the truck between loads finishes with its two loads, the one never out is cancelled.
        AppointmentView ended = appointments.get(booking.id());
        assertThat(ended.status()).isEqualTo("COMPLETED");
        assertThat(ended.tripsDone()).isEqualTo(2);
        assertThat(appointments.get(idle.id()).status()).isEqualTo("CANCELLED");
        assertRule(() -> as(RAW, () -> discharges.signOff(d.id(), "Fine")), "NOT_APPROVER");
        assertRule(() -> as(SUPERVISOR, () -> discharges.signOff(d.id(), " ")), "REQUIRED");
        // Sent back once, finished again, then signed off.
        assertThat(as(SUPERVISOR, () -> discharges.reopen(d.id(), "Check the Friday loads")).status()).isEqualTo("OPEN");
        as(RAW, () -> discharges.finish(d.id(), "Checked: the quarry ran out of crushed stone"));
        DischargeView signed = as(SUPERVISOR, () -> discharges.signOff(d.id(), "Agreed with the supplier: the balance is cancelled"));
        assertThat(signed.status()).isEqualTo("FINISHED");
        assertThat(signed.signedName()).isEqualTo("Adwoa Frimpong");
    }

    @Test
    void loadsThatFitNoSingleDischargeAreMatchedByHand() {
        Material m = material();
        DischargeView first = as(RAW, () -> discharges.open(input(m, "500", "Vessel one")));
        DischargeView second = as(RAW, () -> discharges.open(input(m, "500", "Vessel two")));
        // Two open discharges for the same supplier and material: which one is not clear.
        TicketView load = supplierLoad(m, "44000", "14000");
        settled();
        assertThat(discharges.get(first.id()).loads()).isZero();
        Discharges.Unmatched waiting = discharges.unmatched(7).stream().filter(u -> u.load().ticketId().equals(load.id())).findFirst().orElseThrow();
        assertThat(waiting.discharges()).extracting(Discharges.Choice::id).contains(first.id(), second.id());

        assertThat(as(RAW, () -> discharges.assign(first.id(), List.of(load.id()))).loads()).isEqualTo(1);
        assertRule(() -> as(RAW, () -> discharges.assign(second.id(), List.of(load.id()))), "ALREADY_ON");
        Material other = material();
        DischargeView wrong = as(RAW, () -> discharges.open(input(other, "100", "Other vessel")));
        TicketView stray = supplierLoad(m, "30000", "14000");
        settled();
        assertRule(() -> as(RAW, () -> discharges.assign(wrong.id(), List.of(stray.id()))), "WRONG_MATERIAL");

        // Taken off with a reason, and a discharge with loads can't be cancelled.
        assertRule(() -> as(RAW, () -> discharges.remove(first.id(), load.id(), " ")), "REQUIRED");
        assertThat(as(RAW, () -> discharges.remove(first.id(), load.id(), "It was for vessel two")).loads()).isZero();
        as(RAW, () -> discharges.assign(second.id(), List.of(load.id())));
        assertRule(() -> as(RAW, () -> discharges.cancel(second.id(), "Mistake")), "HAS_LOADS");
        assertThat(as(RAW, () -> discharges.cancel(first.id(), "Opened twice by mistake")).status()).isEqualTo("CANCELLED");
        assertRule(() -> as(RAW, () -> discharges.finish(wrong.id(), null)), "NO_LOADS");
    }

    @Test
    void theComparisonSaysHowFarOffTheDischargeIs() {
        assertThat(compare("2985", "3000", "0.50").within()).isTrue();
        assertThat(compare("2984", "3000", "0.50").within()).isFalse();
        assertThat(compare("2985", "3000", "0.50").words()).isEqualTo("15.000 t short of the 3,000.000 t expected (0.50%), within the 0.50% tolerance.");
        assertThat(compare("3000", "3000", "0").words()).isEqualTo("exactly the 3,000.000 t expected.");
        assertThat(compare("3020.5", "3000", "0.50").words()).startsWith("20.500 t more than");
    }

    /* ================================================================ helpers */

    private static Discharges.Comparison compare(String received, String expected, String tolerance) {
        return Discharges.compare(new BigDecimal(received), new BigDecimal(expected), new BigDecimal(tolerance));
    }

    @Test
    void aBulkBookingOpensTheVesselsDischargeBooksEveryTruckAndAddsUpTheirWeight() {
        Material m = material();
        String firstReg = reg("BK");
        UUID first = truck(firstReg);
        UUID second = truck(reg("BK"));
        UUID firstDriver = driver();
        UUID secondDriver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        String vessel = "MV Test Star " + token();
        BulkDischarges.NewDischarge ship = new BulkDischarges.NewDischarge(m.itemCode(), m.supplierId(), vessel, "V-12", "BL-" + token(),
                "Tema Port, berth 4", today, new BigDecimal("500"), null);

        // Each truck needs its own driver.
        assertRule(() -> as(APPOINTMENTS, () -> bulk.book(new BulkInput("RAW_MATERIAL_PICKUP", null, ship, null, leave, leave.plusHours(10), 3, null, null,
                null, null, List.of(new TruckInput(first, firstDriver), new TruckInput(second, firstDriver))))), "SAME_DRIVER");
        BulkView b = as(APPOINTMENTS, () -> bulk.book(new BulkInput("RAW_MATERIAL_PICKUP", null, ship, null, leave, leave.plusHours(10), 3, null, null,
                null, "Shuttle for the vessel", List.of(new TruckInput(first, firstDriver), new TruckInput(second, secondDriver)))));
        assertThat(b.bulkNo()).startsWith("BLK-");
        assertThat(b.trucks()).isEqualTo(2);
        assertThat(b.bookings()).isEqualTo(2);
        assertThat(b.loadsPlanned()).isEqualTo(6);
        assertThat(b.status()).isEqualTo("IN_PROGRESS");
        assertThat(b.vesselName()).isEqualTo(vessel);
        assertThat(b.expectedTonnes()).isEqualByComparingTo("500");
        assertThat(b.supplierId()).isEqualTo(m.supplierId());

        // The vessel's discharge is opened with its details, and every truck is booked for it, each with the truck's load.
        DischargeView d = discharges.get(b.dischargeId());
        assertThat(d.vesselName()).isEqualTo(vessel);
        assertThat(d.portBerth()).isEqualTo("Tema Port, berth 4");
        assertThat(d.source()).isEqualTo(vessel + ", Tema Port, berth 4");
        List<AppointmentView> bookings = rows(bulk.detail(b.id()).get("bookings")).stream().map(AppointmentView.class::cast).toList();
        assertThat(bookings).hasSize(2).allSatisfy(a -> {
            assertThat(a.bulkNo()).isEqualTo(b.bulkNo());
            assertThat(a.dischargeId()).isEqualTo(d.id());
            assertThat(a.tripsPlanned()).isEqualTo(3);
            assertThat(a.expectedTonnes()).isEqualByComparingTo("32");
        });

        // If one truck can't be booked, none is: the same trucks are taken at that time.
        long before = jdbc.sql("SELECT count(*) FROM fleet.bulk_bookings").query(Long.class).single();
        assertThatThrownBy(() -> as(APPOINTMENTS, () -> bulk.book(new BulkInput("RAW_MATERIAL_PICKUP", d.id(), null, null, leave, leave.plusHours(10), 1,
                null, null, null, null, List.of(new TruckInput(first, firstDriver))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith(firstReg + ": ");
        assertThat(jdbc.sql("SELECT count(*) FROM fleet.bulk_bookings").query(Long.class).single()).isEqualTo(before);

        // The first truck's load: the bulk booking's collective weight, and the discharge's.
        AppointmentView trip = bookings.stream().filter(a -> a.vehicleId().equals(first)).findFirst().orElseThrow();
        approvedRoute(trip.id());
        as(GATE, () -> appointments.depart(trip.id()));
        companyLoad(firstReg, "40000", "12000");
        waitFor(() -> discharges.get(d.id()).loads() == 1);
        BulkView loaded = bulk.get(b.id());
        assertThat(loaded.tonnes()).isEqualByComparingTo("28");
        assertThat(loaded.weighings()).isEqualTo(1);
        assertThat(loaded.dischargeTonnes()).isEqualByComparingTo("28");
        assertThat(loaded.loadsDone()).isEqualTo(1);
        assertThat(bulk.list("ACTIVE")).anyMatch(x -> x.id().equals(b.id()));
        assertThat(rows(bulk.detail(b.id()).get("weighings"))).singleElement()
                .satisfies(w -> assertThat(((BulkBookings.Weighing) w).vehicleReg()).isEqualTo(firstReg));

        // On hold with its discharge; completed once the discharge is: its bookings end with it.
        as(RAW, () -> discharges.hold(d.id(), "Rain at the port"));
        assertThat(bulk.get(b.id()).status()).isEqualTo("ON_HOLD");
        as(RAW, () -> discharges.finish(d.id(), "The vessel sailed: the balance comes on its next call"));
        BulkView done = bulk.get(b.id());
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.active()).isZero();
        assertThat(bulk.list("DONE")).anyMatch(x -> x.id().equals(b.id()));
    }

    private DischargeInput input(Material m, String tonnes, String source) {
        return new DischargeInput(m.itemCode(), m.supplierId(), source, "BL-" + token(), new BigDecimal(tonnes), null, today, today.plusDays(7),
                null, null);
    }

    @Test
    void aSupplierTruckInAtTheGateIsOnTheWarehouseLoadingDeskWithItsWaybillUntilItLeavesEmpty() {
        Material m = material();
        String reg = reg("SG");
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, "Supply test quarry", "Kweku", null)));
        WarehouseLoading.RawLoad atGate = supplierTruck(pass.passNo());
        assertThat(atGate.kind()).isEqualTo("SUPPLIER_TRUCK");
        assertThat(atGate.status()).isEqualTo("AT_THE_PLANT");
        assertThat(atGate.driverName()).isEqualTo("Kweku");
        assertThat(atGate.ticketNo()).isNull();
        String no = scaleNo();
        as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal("40000"), null, "PENDING", null, m.supplierCode(),
                m.itemCode(), null, "WB-77", new BigDecimal("25000"), null, "Kweku", null, null, "Tsopoli", null)));
        // Weighed in loaded: its loading slip is the supplier's waybill, against what the bridge weighs.
        WarehouseLoading.RawLoad weighed = supplierTruck(pass.passNo());
        assertThat(weighed.waybillNo()).isEqualTo("WB-77");
        assertThat(weighed.waybillTonnes()).isEqualByComparingTo("25");
        assertThat(weighed.grossTonnes()).isEqualByComparingTo("40");
        assertThat(weighed.material()).startsWith("Supply test clinker");
        assertThat(weighed.status()).isEqualTo("AT_THE_PLANT");
        offloaded(tickets.byNumber(no).orElseThrow().id());
        as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal("15000"), "EXITED", null, null, null, null,
                null, null, null, null, null, null, "Tsopoli", null)));
        as(GATE, () -> gate.exit(pass.id(), null));
        WarehouseLoading.RawLoad received = supplierTruck(pass.passNo());
        assertThat(received.status()).isEqualTo("RECEIVED");
        assertThat(received.receivedTonnes()).isEqualByComparingTo("25");
        assertThat(received.leftAt()).isNotNull();
        // The finished goods officer has no raw material loads; the raw materials officer no cement.
        assertThat(as(RAW, () -> warehouse.board(null)).cement()).isNull();
    }

    /** The raw materials officer confirms the load is in its bay: the exit bridge may then weigh the truck empty. */
    private void offloaded(UUID ticketId) {
        as(RAW, () -> offloads.offload(ticketId, "CLINKER", null));
    }

    private WarehouseLoading.RawLoad supplierTruck(String passNo) {
        return as(RAW, () -> warehouse.board(null)).raw().stream().filter(l -> passNo.equals(l.passNo())).findFirst().orElseThrow();
    }

    /** The supplier's own truck through the weighbridge software: loaded in, empty out. */
    private TicketView supplierLoad(Material m, String gross, String tare) {
        String no = scaleNo();
        String reg = reg("HL");
        offloaded(as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal(gross), null, "PENDING", null, m.supplierCode(),
                m.itemCode(), null, "WB-" + token(), new BigDecimal("30000"), null, "Haulier", null, null, "Tsopoli", null))).id());
        TicketView t = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal(tare), "EXITED", null, null,
                null, null, null, null, null, null, null, null, "Tsopoli", null)));
        assertThat(t.outcome()).isEqualTo("RECEIVED");
        return t;
    }

    private TicketView companyLoad(String reg, String gross, String tare) {
        String no = scaleNo();
        offloaded(as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal(gross), null, "PENDING", null, null, null, null,
                null, null, null, null, null, null, "Tsopoli", null))).id());
        TicketView t = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal(tare), "EXITED", null, null,
                null, null, null, null, null, null, null, null, "Tsopoli", null)));
        assertThat(t.outcome()).isEqualTo("RECEIVED");
        return t;
    }

    private void approvedRoute(UUID trip) {
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, name, path, distance_km, duration_min, source, status, proposed_by,
                    proposed_name, decided_by, decided_name, decided_at)
                VALUES (:id, :a, 'Test route', CAST('[[5.784,0.098],[5.637,0.016]]' AS jsonb), 18.5, 35, 'DRAWN', 'APPROVED', 't-driver',
                    'Test driver', 't-opsupervisor', 'Test supervisor', now())
                """).param("id", Ids.newId()).param("a", trip).update();
    }

    record Material(UUID supplierId, String supplierCode, String itemCode) {
    }

    private Material material() {
        String token = token();
        UUID supplier = Ids.newId();
        jdbc.sql("INSERT INTO payables.suppliers (id, code, name, category) VALUES (:id, :code, :name, 'RAW_MATERIAL')")
                .param("id", supplier).param("code", "SQ" + token).param("name", "Supply test quarry " + token).update();
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, :name, 'RAW_MATERIAL', 'TONNE')")
                .param("id", Ids.newId()).param("code", "SCLK-" + token).param("name", "Supply test clinker " + token).update();
        return new Material(supplier, "SQ" + token, "SCLK-" + token);
    }

    private UUID truck(String reg) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, roadworthy_until, insurance_until)
                VALUES (:id, :no, :reg, 'TIPPER', 32, :until, :until)
                """).param("id", id).param("no", "S-" + Ids.newToken().substring(0, 8)).param("reg", reg).param("until", today.plusYears(1)).update();
        return id;
    }

    private UUID driver() {
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_until) VALUES (:id, :name, '+233244555666', :lic, :until)")
                .param("id", id).param("name", "Driver " + Ids.newToken().substring(0, 5)).param("lic", "DL-" + Ids.newToken().substring(0, 8))
                .param("until", today.plusYears(2)).update();
        return id;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> rows(Object o) {
        return (List<Object>) o;
    }

    private static void waitFor(BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("condition not met within 15 s");
            }
            sleep(100);
        }
    }

    /** The receipt matcher has handled every receipt so far (it runs after each ticket's transaction). */
    private void settled() {
        waitFor(() -> jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND listener_id LIKE '%ReceiptMatcher%'")
                .query(Long.class).single() == 0);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String token() {
        return Ids.newToken().replaceAll("[^A-Za-z0-9]", "").toUpperCase().substring(0, 6);
    }

    private static String scaleNo() {
        return "TSU" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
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
