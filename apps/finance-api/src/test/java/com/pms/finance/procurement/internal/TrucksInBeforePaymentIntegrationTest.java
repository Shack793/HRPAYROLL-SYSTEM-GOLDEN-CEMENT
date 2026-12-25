// Every truck in before Finance acts on payment, and other goods counted at the gate: against a real PostgreSQL.
package com.pms.finance.procurement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.inventory.internal.StockLedger;
import com.pms.finance.inventory.internal.StockLedger.ItemInput;
import com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival;
import com.pms.finance.payables.internal.PayablesService;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.procurement.ProcurementInputs.*;
import com.pms.finance.procurement.ProcurementViews.*;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.weighbridge.internal.Gate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class TrucksInBeforePaymentIntegrationTest {

    static final CurrentUser GATE = person("t-ti-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser STAFF = person("t-ti-staff", "Yaw Darko", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser BUYER = person("t-ti-buyer", "Akosua Mensah", Roles.PROCUREMENT_OFFICER);
    static final CurrentUser GM = person("t-ti-gm", "Nana Owusu", Roles.GENERAL_MANAGER);
    static final CurrentUser FINANCE = person("t-ti-fin", "Efua Sarpong", Roles.FINANCE_OFFICER);
    static final CurrentUser FINANCE_MANAGER = person("t-ti-finmgr", "Abena Quaye", Roles.FINANCE_MANAGER);
    static final CurrentUser SUPERVISOR = person("t-ti-sup", "Ama Serwaa", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser SYSTEM = CurrentUser.system("Procurement");

    @Autowired Requisitions requisitions;
    @Autowired Orders orders;
    @Autowired Receiving receiving;
    @Autowired Invoices invoices;
    @Autowired DeliveryAppointments deliveryAppointments;
    @Autowired PurchaseSuppliers suppliers;
    @Autowired PurchaseFiles files;
    @Autowired PurchaseSettings settings;
    @Autowired Gate gate;
    @Autowired PayablesService payables;
    @Autowired ApprovalService approvals;
    @Autowired SettingsService businessSettings;
    @Autowired StockLedger ledger;
    @Autowired FinanceClock clock;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    String tag;
    UUID supplier;

    @BeforeEach
    void setUp() {
        as(SYSTEM, () -> businessSettings.update(SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(), "false"));
        tag = String.valueOf(System.nanoTime() % 1_000_000_000L);
        when(staff.withRole(Roles.GENERAL_MANAGER)).thenReturn(List.of(new StaffApi.Member("t-ti-gm", "gm", "Nana Owusu", "gm@example.test", true)));
        as(GM, () -> settings.update(new PurchaseSettingsInput(new BigDecimal("5000"), 3, new BigDecimal("10"), new BigDecimal("2"))));
        as(GM, () -> settings.setBudget(new PurchaseBudgetInput("MAINTENANCE", clock.today().getYear(), BigDecimal.ZERO)));
        supplier = as(BUYER, () -> suppliers.create(new SupplierCreateInput("Trucks In " + tag, "SPARES", null, null, null, null))).id();
        jdbc.sql("UPDATE payables.suppliers SET tin = 'C00112233' WHERE id = :id").param("id", supplier).update();
    }

    @AfterEach
    void restoreAppointmentPolicy() {
        as(SYSTEM, () -> businessSettings.update(SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(), "true"));
    }

    @Test
    void otherGoodsAreCountedAtTheGateAndTheBillWaitsUntilEveryTruckIsIn() {
        PurchaseOrderView po = issuedOrder("10");
        SupplierDeliveryArrival first = book(po, "GA", "6");
        SupplierDeliveryArrival second = book(po, "GB", "4");

        // The gate counts other goods before they come in: a count is needed, and no more than booked comes in.
        assertRule(() -> as(GATE, () -> gate.admitOther(entry(first, null))), "GATE_COUNT_REQUIRED");
        assertRule(() -> as(GATE, () -> gate.admitOther(entry(first, "7"))), "MORE_THAN_BOOKED");
        Gate.PassView passA = as(GATE, () -> gate.admitOther(entry(first, "6")));
        assertThat(passA.note()).contains("Counted 6 of 6 piece").doesNotContain("short");
        assertThat(as(BUYER, () -> deliveryAppointments.get(first.id())).gateCountedQuantity()).isEqualByComparingTo("6");
        as(BUYER, () -> receiving.receive(po.id(), received(po, first, "6")));
        as(GATE, () -> gate.exit(passA.id(), null));

        // The first truck's invoice is recorded, but the bill waits: the order still has a truck to come.
        PurchaseInvoiceView inv = as(FINANCE, () -> invoices.record(po.id(), invoice("INV-TI-" + tag, "600.00", receiptLines(po))));
        assertThat(inv.billNo()).startsWith("SB-");
        assertThat(inv.billStatus()).isEqualTo("DRAFT");
        assertThat(waiting(inv.billId())).contains(po.poNo(), "isn't fully delivered", "1 of 2 trucks in");
        assertThat(jdbc.sql("SELECT approval_request_id IS NULL AND waiting_since IS NOT NULL FROM payables.bills WHERE id = :id")
                .param("id", inv.billId()).query(Boolean.class).single()).as("not sent to the finance manager").isTrue();
        assertRule(() -> as(FINANCE, () -> payables.submitBill(inv.billId())), "WAITING_FOR_TRUCKS");

        // The second truck comes in short; while it is at the plant the bill still waits, naming it.
        assertRule(() -> as(GATE, () -> gate.admitOther(entry(second, "5"))), "MORE_THAN_BOOKED");
        Gate.PassView passB = as(GATE, () -> gate.admitOther(entry(second, "3")));
        assertThat(passB.note()).contains("Counted 3 of 4 piece", "1 short");
        assertThat(as(SYSTEM, () -> payables.recheckTrucks(inv.billId()))).isFalse();
        assertThat(waiting(inv.billId())).contains(second.vehicleReg(), "still at the plant");

        // Nothing beyond the gate's count can be received.
        assertRule(() -> as(BUYER, () -> receiving.receive(po.id(), received(po, second, "4"))), "MORE_THAN_GATE_COUNT");
        as(BUYER, () -> receiving.receive(po.id(), received(po, second, "3")));
        as(GATE, () -> gate.exit(passB.id(), null));
        assertThat(as(SYSTEM, () -> payables.recheckTrucks(inv.billId()))).isFalse();
        assertThat(waiting(inv.billId())).contains("isn't fully delivered", "2 of 2 trucks in", "close the rest of the order short");

        // Procurement closes the missing piece short: the bill goes to the finance manager by itself, who approves it.
        as(BUYER, () -> orders.close(po.id(), new PurchaseNote("Supplier is out of stock of the last piece")));
        assertThat(as(SYSTEM, () -> payables.recheckTrucks(inv.billId()))).isTrue();
        assertThat(billStatus(inv.billId())).isEqualTo("PENDING_APPROVAL");
        assertThat(waiting(inv.billId())).isNull();
        approveBill(inv.billId());
        assertThat(billStatus(inv.billId())).isEqualTo("POSTED");
    }

    @Test
    void noApprovalOrPaymentRunWhileATruckIsOut() {
        PurchaseOrderView po = issuedOrder("4");
        SupplierDeliveryArrival truck = book(po, "GC", "4");
        Gate.PassView pass = as(GATE, () -> gate.admitOther(entry(truck, "4")));
        as(BUYER, () -> receiving.receive(po.id(), received(po, truck, "4")));
        as(GATE, () -> gate.exit(pass.id(), null));
        // A one-truck order that is fully delivered goes straight to the finance manager.
        PurchaseInvoiceView inv = as(FINANCE, () -> invoices.record(po.id(), invoice("INV-TJ-" + tag, "400.00", receiptLines(po))));
        assertThat(inv.billStatus()).isEqualTo("PENDING_APPROVAL");

        // As if the order were still delivering when the bill was approved (bills approved before this rule).
        jdbc.sql("UPDATE procurement.orders SET status = 'PART_RECEIVED' WHERE id = :id").param("id", po.id()).update();
        UUID request = jdbc.sql("SELECT approval_request_id FROM payables.bills WHERE id = :b").param("b", inv.billId()).query(UUID.class).single();
        assertRule(() -> as(FINANCE_MANAGER, () -> approvals.decide(request, true, "Matched")), "WAITING_FOR_TRUCKS");
        assertThat(billStatus(inv.billId())).isEqualTo("PENDING_APPROVAL");

        jdbc.sql("UPDATE procurement.orders SET status = 'RECEIVED' WHERE id = :id").param("id", po.id()).update();
        approveBill(inv.billId());
        jdbc.sql("UPDATE procurement.orders SET status = 'PART_RECEIVED' WHERE id = :id").param("id", po.id()).update();
        assertRule(() -> as(FINANCE, () -> payables.createRun(new PayablesService.RunInput(clock.today(), null, List.of(inv.billId())))), "WAITING_FOR_TRUCKS");
        as(SYSTEM, () -> payables.recheckTrucks(inv.billId()));
        assertThat(waiting(inv.billId())).contains(po.poNo(), "isn't fully delivered");

        jdbc.sql("UPDATE procurement.orders SET status = 'RECEIVED' WHERE id = :id").param("id", po.id()).update();
        as(SYSTEM, () -> payables.recheckTrucks(inv.billId()));
        assertThat(waiting(inv.billId())).isNull();
        UUID run = as(FINANCE, () -> payables.createRun(new PayablesService.RunInput(clock.today(), null, List.of(inv.billId()))));
        assertThat(run).isNotNull();
    }

    private PurchaseOrderView issuedOrder(String qty) {
        StockLedger.StockItemView spare = as(SUPERVISOR, () -> ledger.saveItem(null,
                new ItemInput("TI" + tag + qty, "Test spare TI" + tag + qty, "SPARE", "PIECE", null, null, null, true, false)));
        RequisitionView draft = as(STAFF, () -> requisitions.create(new RequisitionInput("Test purchase " + tag, "MAINTENANCE", "SPARES",
                "Needed for the plant", clock.today().plusDays(10), "NORMAL", null, null,
                List.of(new RequisitionLineInput("Test spares " + tag, new BigDecimal(qty), "PIECE", new BigDecimal("100.00"), spare.id())))));
        RequisitionView req = as(GM, () -> requisitions.approve(draft.id(), new PurchaseNote("Go ahead")));
        List<PurchaseLineInput> lines = as(GM, () -> requisitions.get(req.id())).lines().stream()
                .map(l -> new PurchaseLineInput(l.id(), null, new BigDecimal("100.00"), null)).toList();
        PurchaseOrderView po = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(supplier, null,
                new PurchaseTermsInput("GHS", null, null, clock.today().plusDays(14), "DAP", null, null, "Delivery to maintenance", lines))));
        return as(BUYER, () -> orders.issue(po.id()));
    }

    private SupplierDeliveryArrival book(PurchaseOrderView po, String prefix, String qty) {
        return as(BUYER, () -> deliveryAppointments.create(new DeliveryAppointments.SupplierDeliveryBooking(po.id(), po.lines().get(0).id(),
                prefix + " " + (tag.length() > 4 ? tag.substring(tag.length() - 4) : tag) + "-26", "Driver", "0244001122", new BigDecimal(qty),
                clock.now().minusMinutes(10), clock.now().plusHours(2), null)));
    }

    private Gate.OtherEntry entry(SupplierDeliveryArrival booking, String counted) {
        return new Gate.OtherEntry("SUPPLIER_DELIVERY", booking.vehicleReg(), null, null, null, booking.id(), counted == null ? null : new BigDecimal(counted));
    }

    private PurchaseReceiptInput received(PurchaseOrderView po, SupplierDeliveryArrival booking, String qty) {
        return new PurchaseReceiptInput("DN-" + booking.appointmentNo(), clock.today(), null,
                List.of(new PurchaseReceiptLineInput(po.lines().get(0).id(), new BigDecimal(qty), BigDecimal.ZERO, null)), booking.id());
    }

    private UUID[] receiptLines(PurchaseOrderView po) {
        return as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord().stream().filter(o -> o.orderId().equals(po.id()))
                .flatMap(o -> o.lines().stream()).map(l -> l.receiptLineId()).toArray(UUID[]::new);
    }

    private PurchaseInvoiceInput invoice(String no, String printed, UUID... receiptLines) {
        UUID id = Ids.newId();
        files.upload("INVOICE", id, null, null, new MockMultipartFile("file", "invoice.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes()));
        return new PurchaseInvoiceInput(no, clock.today(), new BigDecimal(printed), List.of(receiptLines), null, id);
    }

    private void approveBill(UUID billId) {
        UUID request = jdbc.sql("SELECT approval_request_id FROM payables.bills WHERE id = :b").param("b", billId).query(UUID.class).single();
        as(FINANCE_MANAGER, () -> approvals.decide(request, true, "Every truck is in"));
    }

    @Test
    void theGateSendsItsCountInTheRequestBody() throws Exception {
        var entry = new tools.jackson.databind.ObjectMapper().readValue(
                "{\"purpose\":\"SUPPLIER_DELIVERY\",\"vehicleReg\":\"GA 1-24\",\"deliveryAppointmentId\":\"" + UUID.randomUUID() + "\",\"countedQuantity\":5.5}",
                Gate.OtherEntry.class);
        assertThat(entry.countedQuantity()).isEqualByComparingTo("5.5");
        assertThat(new tools.jackson.databind.ObjectMapper().readValue("{\"purpose\":\"OTHER\",\"vehicleReg\":\"GA 1-24\"}", Gate.OtherEntry.class).countedQuantity()).isNull();
    }

    private String waiting(UUID billId) {
        return jdbc.sql("SELECT waiting_for_trucks FROM payables.bills WHERE id = :id").param("id", billId).query((rs, i) -> rs.getString(1)).list().get(0);
    }

    private String billStatus(UUID billId) {
        return jdbc.sql("SELECT status FROM payables.bills WHERE id = :id").param("id", billId).query(String.class).single();
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class).satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
