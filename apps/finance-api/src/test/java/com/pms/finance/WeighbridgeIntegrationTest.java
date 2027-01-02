package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.internal.WarehouseLoading;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.weighbridge.internal.LoadingBay;
import com.pms.finance.weighbridge.internal.Register;
import com.pms.finance.weighbridge.internal.Tickets;
import com.pms.finance.weighbridge.internal.Tickets.ManualEntry;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import com.pms.finance.weighbridge.internal.Waybills;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The weighbridge, SmartPort's way, against a real PostgreSQL. Every weighing is one ticket from the weighbridge
 * software (its own number; the second weight comes on the same ticket) or from Manual Entry (our number, a reason,
 * the supervisor's review). Cement tickets move their loading slip through dispatch and billing; receipts put material
 * in the store and close company pickups. Weights never change: wrong manual entries are voided or corrected.
 */
@SpringBootTest
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@ActiveProfiles("test")
class WeighbridgeIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser OPERATOR = person("t-wb-operator", "Ama Owusu", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser OTHER_OPERATOR = person("t-wb-operator2", "Kwesi Appiah", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser SUPERVISOR = person("t-ops-supervisor", "Akosua Darko", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser PACKING = person("t-packing", "Esi Mensah", Roles.FINISHED_GOODS_OFFICER);
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser APPOINTMENTS = person("t-appointments", "Nana Adjei", Roles.APPOINTMENT_OFFICER);
    static final CurrentUser RAW = person("t-raw", "Akosua Boateng", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SOFTWARE = new CurrentUser("svc-weighbridge-software", "service-account-weighbridge-service", "Weighbridge software", null,
            Set.of(), Set.of(), Set.of("finance.inventory.write"), null, "weighbridge-service", "1", true);
    static final CurrentUser ENTRY_PC = new CurrentUser("svc-weighbridge-entry", "service-account-weighbridge-entry", "Entry weighbridge PC", null,
            Set.of(), Set.of(), Set.of("finance.weighbridge.write"), null, "weighbridge-entry", "1", true);
    static final CurrentUser EXIT_PC = new CurrentUser("svc-weighbridge-exit", "service-account-weighbridge-exit", "Exit weighbridge PC", null,
            Set.of(), Set.of(), Set.of("finance.weighbridge.write"), null, "weighbridge-exit", "1", true);
    static final String PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=";

    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired LoadingService loading;
    @Autowired Tickets tickets;
    @Autowired com.pms.finance.weighbridge.internal.Offloads offloads;
    @Autowired com.pms.finance.weighbridge.internal.Waybills waybills;
    @Autowired com.pms.finance.weighbridge.internal.TicketDocuments ticketDocuments;
    @Autowired com.pms.finance.documents.internal.DocumentService documentService;
    @Autowired com.pms.finance.fleet.internal.AppointmentPasses appointmentPasses;
    @Autowired Gate gate;
    @Autowired com.pms.finance.weighbridge.internal.Bridges bridges;
    @Autowired LoadingBay bay;
    @Autowired WarehouseLoading warehouse;
    @Autowired Register register;
    @Autowired Appointments appointments;
    @Autowired InventoryApi inventory;
    @Autowired com.pms.finance.payables.internal.PayablesService payables;
    @Autowired PlatformTransactionManager txm;
    @Autowired com.pms.finance.platform.settings.SettingsService settings;
    @Autowired com.pms.finance.weighbridge.internal.Scales scales;
    @MockitoBean StaffApi staff;

    @org.junit.jupiter.api.AfterEach
    void restoreSupplierAppointmentPolicy() {
        as(CurrentUser.system("Test cleanup"), () -> settings.update(com.pms.finance.platform.settings.SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(), "true"));
    }

    UUID priceList;
    LocalDate today = LocalDate.now();
    @Autowired
    com.pms.finance.billing.internal.InvoiceService invoiceService;
    @Autowired
    com.pms.finance.reporting.internal.ReportsService reports;
    @Autowired
    com.pms.finance.ledger.LedgerApi ledgerApi;

    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Legacy integration test"), () -> settings.update(com.pms.finance.platform.settings.SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED.key(), "false"));
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE", "TONNE",
                    null, null, "STD", true, "PRODUCTS"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-WB'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-WB', 'Test weighbridge prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from) VALUES
                        (:a, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01'),
                        (:b, :l, 'SVC-HAUL-ZONE-A', 'TONNE', 0, 50.00, '2025-01-01')
                    """).param("a", Ids.newId()).param("b", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    /* ================================================================ the weighbridge software */

    @Test
    void theScaleSoftwareWeighsACementTruckInAndOutOnOneTicketThatDispatchesAndBillsIt() {
        CustomerView c = distributor();
        String reg = reg("GT");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        String no = scaleNo();

        // Manual Entry's slip search finds it as the operator types: part of its number, or the truck without spaces.
        assertThat(tickets.searchSlips(slip.slipNo().substring(slip.slipNo().length() - 6))).anySatisfy(m -> {
            assertThat(m.slip().slipNo()).isEqualTo(slip.slipNo());
            assertThat(m.ready()).isTrue();
            assertThat(m.cleared()).isTrue();
        });
        assertThat(tickets.searchSlips(reg.replaceAll("[\\s-]", "").toLowerCase())).first().satisfies(m -> assertThat(m.slip().slipNo()).isEqualTo(slip.slipNo()));
        assertThat(tickets.searchSlips(null)).isNotNull();

        // The first pass names no slip: the registration on a released slip links it.
        TicketView in = scale(no, reg, "DISPATCH", null, "15000", null);
        assertThat(in.source()).isEqualTo("SCALE");
        assertThat(in.slipNo()).isEqualTo(slip.slipNo());
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        assertRule(()->as(OPERATOR,()->waybills.pdf(in.id())),"WAYBILL_NOT_READY");
        assertThat(waybills.state(in.id()).ready()).isFalse();
        assertRule(()->as(OPERATOR,()->waybills.details(in.id(),new Waybills.WaybillDetails("S1",null))),"WAYBILL_NOT_READY");
        assertThat(in.customerName()).isEqualTo(c.name());
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");
        assertThat(scale(no, reg, "DISPATCH", null, "15000", null).version()).as("the same post again changes nothing").isEqualTo(in.version());
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), "INV-1")), "NOT_DISPATCHED");
        assertRule(()->as(owner(o),()->orders.assignTrucks(o.id(),List.of(new Sales.TruckAssignment(slip.id(),null,"CHANGED-PLATE","Driver",null)))),"SLIP_IN_USE");

        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        TicketView out = scale(no, reg, "DISPATCH", "45000", null, null);
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.netKg()).isEqualByComparingTo("30000");
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(out.dispatchedAt()).isNotNull();
        // Seals and the driver's licence go on the waybill before it is first printed; then it never changes.
        assertThat(waybills.state(out.id())).satisfies(w -> {
            assertThat(w.ready()).isTrue();
            assertThat(w.printed()).isFalse();
            assertThat(w.bulk()).as("a bagged load").isFalse();
        });
        assertThat(as(OPERATOR,()->waybills.details(out.id(),new Waybills.WaybillDetails(" gc-7781; gc-7782 gc-7781 "," g 0123  4567 "))))
                .satisfies(w -> {
                    assertThat(w.sealNos()).isEqualTo("GC-7781, GC-7782");
                    assertThat(w.driverLicence()).isEqualTo("G 0123 4567");
                });
        assertThat(tickets.get(out.id()).driverLicence()).isEqualTo("G 0123 4567");
        byte[] waybill=as(OPERATOR,()->waybills.pdf(out.id()));
        assertThat(new String(waybill,0,4,java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        try (var pdf=org.apache.pdfbox.Loader.loadPDF(waybill)) {
            assertThat(pdf.getNumberOfPages()).as("customer, driver, gate and office copies").isEqualTo(4);
            String text=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertThat(text).contains("Delivery waybill",reg,"30,000","600 bags"," GMT","G 0123 4567","GC-7781, GC-7782")
                    .doesNotContainPattern("\\d{4}-\\d{2}-\\d{2}T");
            // Labels and copy names print in spaced capitals, so they are matched without the spacing.
            assertThat(text.replaceAll("\\s+", "").toUpperCase()).contains("RECEIPTOFGOODS","CUSTOMERCOPY·1OF4","DRIVERCOPY·2OF4","GATECOPY·3OF4","OFFICECOPY·4OF4");
            // Built around the weighing, as a weighbridge ticket is: both weights, the net spelled digit by digit, and the net against the slip.
            assertThat(text).contains("15,000","45,000","Kofi Asante");
            assertThat(text.replaceAll("\\s+", "").toUpperCase()).contains("WEIGHBRIDGERECORD","NETINWORDS","THREEZEROZEROZEROZEROKILOGRAMS","MATCHESTHESLIP");
        } catch(java.io.IOException ex) {throw new RuntimeException(ex);}
        assertThat(as(OPERATOR,()->waybills.pdf(out.id()))).isEqualTo(waybill);
        assertThat(waybills.state(out.id()).printed()).isTrue();
        assertThat(as(OPERATOR,()->waybills.details(out.id(),new Waybills.WaybillDetails("GC-7781, GC-7782","G 0123 4567"))).printed()).isTrue();
        assertRule(()->as(OPERATOR,()->waybills.details(out.id(),new Waybills.WaybillDetails("GC-9999",null))),"WAYBILL_PRINTED");
        assertThat(loading.get(slip.id()).status()).isEqualTo("DISPATCHED");
        // Weighed out is not sold: nothing is billed until the gate lets the truck out.
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module = 'sales' AND source_ref = :s")
                .param("s", slip.slipNo()).query(Long.class).single()).isZero();
        // Once gone, the search still finds it, as dispatched on this ticket.
        assertThat(tickets.searchSlips(slip.slipNo())).first().satisfies(m -> {
            assertThat(m.slip().status()).isEqualTo("DISPATCHED");
            assertThat(m.slip().weighbridgeTicket()).isEqualTo(no);
            assertThat(m.slip().dispatchedAt()).isNotNull();
            assertThat(m.ready()).isFalse();
        });

        // A recorded weight never changes.
        assertThatThrownBy(() -> scale(no, reg, "DISPATCH", "45200", null, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE weighbridge.tickets SET gross_kg = 1000 WHERE id = :id").param("id", in.id()).update())
                .hasMessageContaining("never change");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM weighbridge.tickets WHERE id = :id").param("id", in.id()).update())
                .hasMessageContaining("never deleted");
        assertRule(() -> as(SUPERVISOR, () -> tickets.voidTicket(in.id(), "Wrong truck")), "SCALE_TICKET");

        // The gate gives the driver the waybill of the weighing that dispatched it; a reference sent anyway must match.
        assertThat(as(GATE, () -> gate.exitCheck(pass.id())).waybillTicket()).isEqualTo(out.id());
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), "INV-WRONG-TRUCK")), "DOCUMENT_MISMATCH");
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        String waybillToken=jdbc.sql("SELECT verify_token FROM documents.documents WHERE doc_type='WAYBILL' AND subject_id=:id ORDER BY version DESC LIMIT 1").param("id",out.id()).query(String.class).single();
        Gate.PassView departed=as(GATE,()->gate.exit(pass.id(),"https://plant.example/verify/"+waybillToken));
        assertThat(departed.status()).isEqualTo("LEFT");
        assertThat(departed.exitRef()).isEqualTo("WB-"+no);
        // Let out is sold: its tax invoice was issued as it left.
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module = 'sales' AND source_ref = :s")
                .param("s", slip.slipNo()).query(Long.class).single()).isEqualTo(1);
        assertThat(loading.get(slip.id()).invoiceNo()).isNotNull();
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), "WB-" + no)), "ALREADY_LEFT");

        Map<String, Object> day = as(SUPERVISOR, () -> register.day(today));
        assertThat(rows(day.get("reconciliation"))).filteredOn(r -> slip.slipNo().equals(r.get("slip_no"))).singleElement().satisfies(r -> {
            assertThat((BigDecimal) r.get("loaded_quantity")).isEqualByComparingTo("600");
            assertThat(r.get("check")).isIn("OK", "AWAITING_INVOICE");
        });
        assertThat(as(SUPERVISOR, () -> register.csv(today))).contains(no).contains(slip.slipNo());
        try (var parsed = org.apache.pdfbox.Loader.loadPDF(as(SUPERVISOR, () -> register.pdf(today)))) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(parsed)).contains("Weighbridge register").contains(no);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        assertThat((List<?>) as(SUPERVISOR, () -> tickets.detail(in.id())).get("history")).hasSizeGreaterThanOrEqualTo(3);
        Map<String, Object> summary = tickets.summary();
        assertThat(((Number) ((Map<?, ?>) summary.get("today")).get("dispatched_trucks")).longValue()).isPositive();
        assertThat((List<?>) summary.get("hours")).hasSize(24);
    }

    @Test
    void theDistributorWhoseTruckItIsHasItsTicketOnThePortalAndNoOtherDistributorDoes() throws Exception {
        CustomerView c = distributor();
        CustomerView other = distributor();
        String reg = reg("GP");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String path = "/api/v1/portal/slips/" + slip.id() + "/weighing";

        // Not weighed yet: no ticket.
        mvc.perform(get(path).with(portalUser(c))).andExpect(status().isOk()).andExpect(jsonPath("$.ticket").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(path + "/ticket.pdf").with(portalUser(c))).andExpect(status().isNotFound());

        // Weighed in empty: the provisional copy, as the weighbridge has it.
        as(GATE, () -> gate.admitCement(slip.token()));
        String no = scaleNo();
        TicketView in = bridge("ENTRY", no, reg, "DISPATCH", null, "15000", "Entry WB");
        mvc.perform(get(path).with(portalUser(c))).andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket.id").value(in.id().toString())).andExpect(jsonPath("$.ticket.ticketNo").value(no))
                .andExpect(jsonPath("$.ticket.document.standing").value("PROVISIONAL"))
                .andExpect(jsonPath("$.ticket.document.note").value("Waiting for the second weight"));

        // Weighed out: final, and the distributor's copy is the very file the weighbridge issued.
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        bridge("EXIT", scaleNo(), reg, "DISPATCH", "45000", null, "Exit WB");
        mvc.perform(get(path).with(portalUser(c))).andExpect(jsonPath("$.ticket.document.standing").value("FINAL"))
                .andExpect(jsonPath("$.ticket.document.fileName").value("Weighbridge ticket " + no + ".pdf"));
        byte[] pdf = mvc.perform(get(path + "/ticket.pdf").param("download", "true").with(portalUser(c))).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"Weighbridge ticket " + no + ".pdf\""))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse().getContentAsByteArray();
        // The name's random ending can hold "ff" or "fi", which the PDF sets as one joined letter that text extraction drops.
        assertThat(pdfText(pdf)).contains(no, reg, "Weighbridge distributor", slip.slipNo(), "30,000", "Check this ticket");
        assertThat(pdf).isEqualTo(as(OPERATOR, () -> ticketDocuments.pdf(in.id())));
        assertThat(issuedTickets(in.id())).isEqualTo(1);
        byte[] page = mvc.perform(get(path + "/ticket.png").param("dpi", "60").with(portalUser(c))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(java.util.Arrays.copyOf(page, 4)).isEqualTo(new byte[] {(byte) 0x89, 'P', 'N', 'G'});

        // Another distributor: not found, as if the truck weren't there.
        mvc.perform(get(path).with(portalUser(other))).andExpect(status().isNotFound());
        mvc.perform(get(path + "/ticket.pdf").with(portalUser(other))).andExpect(status().isNotFound());
        mvc.perform(get(path + "/ticket.png").with(portalUser(other))).andExpect(status().isNotFound());
    }

    @Test
    void theWeighbridgeTicketIsIssuedOnceTheWeighingIsCompleteAndSaysWhatItIsUntilThen() throws Exception {
        CustomerView c = distributor();
        String reg = reg("GW");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(GATE, () -> gate.admitCement(slip.token()));
        String no = scaleNo();
        String exitNo = scaleNo();

        // Weighed in empty: a provisional copy, drawn as the weighing stands and never stored.
        TicketView in = bridge("ENTRY", no, reg, "DISPATCH", null, "15000", "Entry WB");
        assertThat(ticketDocuments.state(in)).satisfies(s -> {
            assertThat(s.standing()).isEqualTo("PROVISIONAL");
            assertThat(s.note()).isEqualTo("Waiting for the second weight");
            assertThat(s.issuedAt()).isNull();
            assertThat(s.fileName()).isEqualTo("Weighbridge ticket " + no + ".pdf");
        });
        byte[] provisional = kept("provisional", as(OPERATOR, () -> ticketDocuments.pdf(in.id())));
        assertThat(pdfText(provisional)).contains("Weighbridge ticket", no, reg, "15,000", "To come", "Waiting for the second weight", "To come at the exit weighbridge");
        assertThat(squeezed(pdfText(provisional))).contains("PROVISIONALCOPY");
        assertThat(issuedTickets(in.id())).isZero();

        // Weighed out loaded and dispatched: issued once, with its check code, and every copy after is the same file.
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        TicketView out = bridge("EXIT", exitNo, reg, "DISPATCH", "45000", null, "Exit WB");
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(ticketDocuments.state(out).standing()).isEqualTo("FINAL");
        byte[] ticket = kept("dispatched", as(OPERATOR, () -> ticketDocuments.pdf(out.id())));
        String text = pdfText(ticket);
        assertThat(text).contains(no, reg, c.name(), slip.slipNo(), "15,000", "45,000", "30,000", "600 bags", "Entry weighbridge", "Exit weighbridge",
                "Its number " + exitNo, "Yaw", "Kofi Asante", " GMT", "Check this ticket").doesNotContain("Provisional");
        assertThat(squeezed(text)).contains("WEIGHBRIDGEPASSES", "THREEZEROZEROZEROZEROKILOGRAMS", "MATCHESTHESLIP", "DISPATCHED");
        assertThat(as(OPERATOR, () -> ticketDocuments.pdf(out.id()))).isEqualTo(ticket);
        assertThat(issuedTickets(out.id())).isEqualTo(1);
        assertThat(ticketDocuments.state(tickets.get(out.id())).issuedAt()).isNotNull();
        String token = jdbc.sql("SELECT verify_token FROM documents.documents WHERE doc_type = 'WEIGHBRIDGE_TICKET' AND subject_id = :id")
                .param("id", out.id()).query(String.class).single();
        assertThat(documentService.verify(token)).containsEntry("docType", "WEIGHBRIDGE_TICKET").containsEntry("docNo", no)
                .containsEntry("partyName", c.name()).containsEntry("status", "DISPATCHED");
        byte[] page = as(OPERATOR, () -> ticketDocuments.image(out.id(), 72));
        assertThat(java.util.Arrays.copyOf(page, 4)).isEqualTo(new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        assertThat(as(SUPERVISOR, () -> tickets.detail(out.id()))).containsKey("ticket");

        // Logged by hand and received: issued, saying so. Voided after: the issued file stays as it was, the ticket is drawn void.
        Material m = material();
        TicketView received = receivedByHand(reg("GV"), m, "40000", "15000");
        byte[] issuedReceipt = kept("received", as(OPERATOR, () -> ticketDocuments.pdf(received.id())));
        assertThat(pdfText(issuedReceipt)).contains(m.supplierName(), "25,000", "By hand", "entered by hand by Ama Owusu", "WB-1 · 25,000 kg");
        as(OPERATOR, () -> tickets.voidTicket(received.id(), "Logged the wrong truck"));
        assertThat(ticketDocuments.state(tickets.get(received.id()))).satisfies(s -> {
            assertThat(s.standing()).isEqualTo("VOID");
            assertThat(s.note()).isEqualTo("Voided: Logged the wrong truck");
        });
        byte[] voided = kept("void", as(OPERATOR, () -> ticketDocuments.pdf(received.id())));
        assertThat(pdfText(voided)).contains("Voided: Logged the wrong truck").doesNotContain("Into the store");
        assertThat(squeezed(pdfText(voided))).contains("THISWEIGHINGNOLONGERSTANDS");
        assertThat(issuedTickets(received.id())).isEqualTo(1);
        String receiptToken = jdbc.sql("SELECT verify_token FROM documents.documents WHERE doc_type = 'WEIGHBRIDGE_TICKET' AND subject_id = :id")
                .param("id", received.id()).query(String.class).single();
        assertThat(documentService.verify(receiptToken)).containsEntry("status", "VOID");
    }

    /** Each ticket also lands in target/document-gallery for a look. */
    private static byte[] kept(String name, byte[] pdf) {
        try {
            java.nio.file.Path gallery = java.nio.file.Path.of("target/document-gallery");
            java.nio.file.Files.createDirectories(gallery);
            java.nio.file.Files.write(gallery.resolve("weighbridge-ticket-" + name + ".pdf"), pdf);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return pdf;
    }

    private long issuedTickets(UUID ticket) {
        return jdbc.sql("SELECT count(*) FROM documents.documents WHERE doc_type = 'WEIGHBRIDGE_TICKET' AND subject_id = :id")
                .param("id", ticket).query(Long.class).single();
    }

    /** The ticket's text; a weighbridge ticket is always one page. */
    private static String pdfText(byte[] pdf) {
        try (var d = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertThat(d.getNumberOfPages()).as("one page").isEqualTo(1);
            return new org.apache.pdfbox.text.PDFTextStripper().getText(d);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Labels print in spaced capitals, so they are matched without spacing. */
    private static String squeezed(String text) {
        return text.replaceAll("\\s+", "").toUpperCase();
    }

    @Test
    void aScaleTicketForATruckNotYetClearedIsRecordedAndDispatchesOnceCleared() {
        CustomerView c = distributor();
        String reg = reg("GN");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);

        // Paid and approved, but the distributor hasn't named the truck on this slip: it is recorded, not loaded.
        jdbc.sql("UPDATE sales.loading_slips SET vehicle_reg = NULL, driver_name = NULL WHERE id = :id").param("id", slip.id()).update();
        TicketView t = scale(scaleNo(), reg, "DISPATCH", null, "15000", slip.slipNo());
        assertThat(t.outcome()).isEqualTo("NOT_CLEARED");
        assertThat(t.outcomeNote()).contains("No truck is named");
        assertThat(loading.get(slip.id()).status()).isEqualTo("ISSUED");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");

        // Once the distributor names it, nobody else has to do anything: the weigh-in starts the order's loading.
        as(owner(o), () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(slip.id(), null, reg, "Kwesi Appiah", null))));
        assertThat(as(OPERATOR, () -> tickets.match(t.id(), null)).outcome()).isEqualTo("WEIGHED_IN");
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");
        assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");

        // A ticket the scale couldn't place waits for the operator to match it.
        TicketView lost = scale(scaleNo(), reg("GX"), "DISPATCH", null, "14800", null);
        assertThat(lost.outcome()).isEqualTo("UNMATCHED");
        // The queue's "not matched or not cleared" pill lists it.
        assertThat(as(OPERATOR, () -> tickets.list(new Tickets.Filter(null, null, null, "UNRESOLVED", null, null, null, null))))
                .extracting(TicketView::id).contains(lost.id()).doesNotContain(t.id());
    }

    @Test
    void aTruckOffTheSlipWeightWaitsForTheSalesManagerAndComesBackOnANewTicketAfterReloading() {
        CustomerView c = distributor();
        String first = reg("GS");
        String second = reg("GS");
        Sales.OrderView o = as(OFFICER, () -> orders.create(order(c, 1200)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        List<Sales.SlipView> slips = loading.forOrder(o.id());
        as(owner(o), () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(slips.get(0).id(), null, first, "Kojo Annan", null),
                new Sales.TruckAssignment(slips.get(1).id(), null, second, "Fiifi Quaye", null))));

        String a = scaleNo();
        scale(a, first, "DISPATCH", null, "15000", slips.get(0).slipNo());
        as(PACKING, () -> bay.confirm(slips.get(0).id(), null));
        TicketView held = scale(a, first, "DISPATCH", "45500", null, null);
        assertThat(held.outcome()).isEqualTo("SALES_HOLD");
        assertThat(loading.get(slips.get(0).id()).status()).isEqualTo("HELD");

        // Sent back to reload: the held ticket closes as reloaded; the truck is weighed again on a new ticket.
        as(MANAGER, () -> loading.reweigh(slips.get(0).id(), "Two bags too many; take them off"));
        waitFor(() -> "RELOADED".equals(tickets.get(held.id()).outcome()));
        String again = scaleNo();
        scale(again, first, "DISPATCH", null, "15000", slips.get(0).slipNo());
        assertThat(scale(again, first, "DISPATCH", "45020", null, null).outcome()).isEqualTo("DISPATCHED");

        // Released as it is: the held ticket follows the sales manager's decision.
        String b = scaleNo();
        scale(b, second, "DISPATCH", null, "15000", slips.get(1).slipNo());
        as(PACKING, () -> bay.confirm(slips.get(1).id(), null));
        TicketView heldB = scale(b, second, "DISPATCH", "45500", null, null);
        as(MANAGER, () -> loading.release(slips.get(1).id(), "Packing counted 600 bags; the bags were wet"));
        waitFor(() -> "DISPATCHED".equals(tickets.get(heldB.id()).outcome()));
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
    }

    @Test
    void aLateNoticeOfTheWeighInDoesNotCloseATruckHeldForSales() {
        CustomerView c = distributor();
        String reg = reg("GH");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String no = scaleNo();
        UUID id = new TransactionTemplate(txm).execute(s -> {
            TicketView t = scale(no, reg, "DISPATCH", null, "15000", slip.slipNo());
            as(PACKING, () -> bay.confirm(slip.id(), null));
            scale(no, reg, "DISPATCH", "45500", null, null);
            return t.id();
        });
        waitFor(() -> jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND listener_id LIKE '%SalesFollowUp%'")
                .query(Long.class).single() == 0);
        assertThat(tickets.get(id).outcome()).isEqualTo("SALES_HOLD");
    }

    /* ================================================================ manual entry */

    @Test
    void manualEntryRecordsAWeighingWithoutTheScaleForTheSupervisorToReview() {
        CustomerView c = distributor();
        String reg = reg("GM");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);

        // Like the scale, Manual Entry won't weigh in a truck that isn't cleared: here, one the distributor hasn't named yet.
        jdbc.sql("UPDATE sales.loading_slips SET vehicle_reg = NULL WHERE id = :id").param("id", slip.id()).update();
        assertRule(() -> as(OPERATOR, () -> tickets.manual(dispatch(reg, slip.slipNo(), "Weighbridge software offline", null, null))), "NOT_CLEARED");
        jdbc.sql("UPDATE sales.loading_slips SET vehicle_reg = :r WHERE id = :id").param("r", reg).param("id", slip.id()).update();
        // No reason, supervisor or photo is asked for; a reason an older form still sends must be a real one.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(dispatch(reg, slip.slipNo(), "Other", null, null))), "REASON_DETAIL");
        assertRule(() -> as(SUPERVISOR, () -> tickets.manual(dispatch(reg, slip.slipNo(), null, null, null))), "FORBIDDEN");
        // One weighing at a time: both weights together only correct a ticket, and the loaded weight waits for the empty one.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(bothWeights(reg, slip.slipNo()))), "ONE_WEIGHING");
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45000", null, null))), "NO_EMPTY_WEIGHT");

        // The empty weight at the entry bridge: the slip comes from the truck number.
        ManualEntry entry = dispatch(reg, null, null, null, PNG);
        TicketView in = as(OPERATOR, () -> tickets.manual(entry));
        assertThat(in.ticketNo()).startsWith("WBM-");
        assertThat(in.source()).isEqualTo("MANUAL");
        assertThat(in.slipNo()).isEqualTo(slip.slipNo());
        assertThat(in.tareBridge()).isEqualTo("ENTRY");
        assertThat(in.grossKg()).isNull();
        // Typed weighings go on the supervisor's review list; the truck carries on meanwhile.
        assertThat(in.reviewStatus()).isEqualTo("PENDING");
        assertThat(in.reviewedName()).isNull();
        assertThat(in.reason()).isNull();
        assertThat(in.hasPhoto()).isTrue();
        assertThat(tickets.photo(in.id())).hasValueSatisfying(p -> assertThat(p.contentType()).isEqualTo("image/png"));
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");
        assertThat(as(OPERATOR, () -> tickets.manual(entry)).id()).as("queued offline and sent twice: logged once").isEqualTo(in.id());
        assertThat(as(OPERATOR, () -> tickets.truck(reg)).get("duplicate")).isNotNull();
        assertRule(() -> as(OPERATOR, () -> tickets.manual(dispatch(reg, null, null, null, null))), "ALREADY_WEIGHED");

        // The loaded weight at the exit bridge, once the loading bay has loaded it. It takes effect at once: dispatched and billed.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45000", null, null))), "NOT_LOADED");
        as(PACKING, () -> bay.confirm(slip.id(), null));
        TicketView t = as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45000", null, null)));
        assertThat(t.id()).isEqualTo(in.id());
        assertThat(t.grossBridge()).isEqualTo("EXIT");
        assertThat(t.outcome()).isEqualTo("DISPATCHED");
        assertThat(loading.get(slip.id()).status()).isEqualTo("DISPATCHED");

        // Another operator can't withdraw it; once the truck has left on it, nobody voids it (it is corrected instead).
        assertRule(() -> as(OTHER_OPERATOR, () -> tickets.voidTicket(t.id(), "Not mine")), "NOT_APPROVER");
        assertRule(() -> as(OPERATOR, () -> tickets.voidTicket(t.id(), "Changed my mind")), "DISPATCHED");
        assertRule(() -> as(SUPERVISOR, () -> tickets.voidTicket(t.id(), "Wrong weights")), "DISPATCHED");

        Map<String, Object> stats = as(SUPERVISOR, () -> tickets.manualStats(today, today));
        assertThat(((Number) stats.get("total")).longValue()).isPositive();
        assertThat((List<?>) stats.get("reasons")).noneMatch(r -> ((Map<?, ?>) r).get("label") == null);
    }

    @Test
    void theLoadedWeightFollowsFromTheEmptyWeightAndTheBagsAndTheExitBridgeLogsExactlyThat() {
        CustomerView c = distributor();
        String reg = reg("GB");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        TicketView in = as(OPERATOR, () -> tickets.manual(dispatch(reg, null, null, null, null)));

        // Once the empty weight is known, the loaded weight follows: 15,000 kg plus 600 bags of 50 kg.
        assertThat((BigDecimal) as(OPERATOR, () -> tickets.truck(reg)).get("loadedGrossKg")).isEqualByComparingTo("45000");

        // Only the warehouse marks it loaded: not sales, not the weighbridge. Two bags short, it weighs 100 kg less.
        assertRule(() -> as(OFFICER, () -> bay.confirm(slip.id(), null)), "FORBIDDEN");
        assertRule(() -> as(OPERATOR, () -> bay.confirm(slip.id(), null)), "FORBIDDEN");
        assertThat(as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("598"))).status()).isEqualTo("LOADED");
        assertRule(() -> as(OPERATOR, () -> bay.undo(slip.id(), null)), "FORBIDDEN");
        Map<String, Object> truck = as(OPERATOR, () -> tickets.truck(reg));
        assertThat((BigDecimal) truck.get("loadedGrossKg")).isEqualByComparingTo("44900");
        assertThat(((TicketView) truck.get("openTicket")).grossKg()).as("only a note until the exit bridge logs it").isNull();
        assertThat(rows(bay.board(null).get("lanes")).stream().flatMap(l -> rows(l.get("trucks")).stream())
                .filter(t -> t.get("ticket") != null && in.ticketNo().equals(((Map<?, ?>) t.get("ticket")).get("ticket_no"))).findFirst())
                .hasValueSatisfying(t -> assertThat((BigDecimal) ((Map<?, ?>) t.get("ticket")).get("bay_gross_kg")).isEqualByComparingTo("44900"));

        // The exit bridge types the loaded weight, prefilled with that. Past the tolerance (100 kg) it needs a reason, "other" a note.
        assertThat((BigDecimal) truck.get("grossToleranceKg")).isEqualByComparingTo("100");
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45300", null, null))), "GROSS_REASON");
        assertRule(() -> as(OPERATOR, () -> tickets.manual(grossOff(byHand("EXIT", reg, "DISPATCH", "45300", null, null), "SHRUG", null))), "GROSS_REASON");
        assertRule(() -> as(OPERATOR, () -> tickets.manual(grossOff(byHand("EXIT", reg, "DISPATCH", "45300", null, null), "OTHER", " "))), "GROSS_NOTE");
        // With one, the truck still goes: net is the typed weight less the empty one, and the supervisor reviews it afterwards.
        TicketView out = as(OPERATOR, () -> tickets.manual(grossOff(byHand("EXIT", reg, "DISPATCH", "45300", null, null), "EXTRA_BAGS", null)));
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.netKg()).isEqualByComparingTo("30300");
        assertThat(out.expectedGrossKg()).isEqualByComparingTo("44900");
        assertThat(out.grossDifferenceKg()).isEqualByComparingTo("400");
        assertThat(out.grossReason()).isEqualTo("EXTRA_BAGS");
        assertThat(out.reviewStatus()).isEqualTo("PENDING");
        assertThat(out.outcome()).as("never held for the weight: the invoice bills the bags").isEqualTo("DISPATCHED");
        assertThat(loading.get(slip.id()).status()).isEqualTo("DISPATCHED");
        assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), null)), "NOT_ON_BAY");
    }

    @Test
    void manualEntryWeighsATruckOnTheSlipItIsHereForAndClosesWhatItLeftUnfinished() {
        CustomerView c = distributor();
        String reg = reg("GV");
        // Three days ago the truck was weighed in on an older booking and never weighed out.
        Sales.OrderView earlier = confirmedOrder(c, reg);
        Sales.SlipView oldSlip = loading.forOrder(earlier.id()).get(0);
        OffsetDateTime then = OffsetDateTime.now().minusDays(3);
        TicketView stale = as(OPERATOR, () -> tickets.manual(new ManualEntry(reg, "DISPATCH", null, new BigDecimal("15000"), null, null, null, null, null,
                "Kofi Asante", null, null, null, null, null, null, null, null, "t-" + Ids.newId(), then, "ENTRY")));
        assertThat(stale.slipNo()).isEqualTo(oldSlip.slipNo());
        assertThat(loading.get(oldSlip.id()).status()).isEqualTo("WEIGHED_IN");
        jdbc.sql("UPDATE sales.orders SET scheduled_date = :d WHERE id = :id").param("d", today.minusDays(3)).param("id", earlier.id()).update();
        jdbc.sql("UPDATE sales.loading_slips SET collect_on = :d WHERE order_id = :id").param("d", today.minusDays(3)).param("id", earlier.id()).update();

        // Today's booking is the slip it is here for; the older one waits behind it.
        Sales.OrderView booked = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(booked.id()).get(0);
        Map<String, Object> truck = as(OPERATOR, () -> tickets.truck(reg));
        assertThat(((com.pms.finance.sales.LoadingApi.Slip) truck.get("cementSlip")).slipNo()).isEqualTo(slip.slipNo());
        assertThat(truck.get("moreSlips")).isEqualTo(1);
        assertThat(rows(truck.get("supersedes"))).singleElement().satisfies(r -> assertThat(r.get("ticket_no")).isEqualTo(stale.ticketNo()));
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15100", oldSlip.slipNo()))), "NOT_CURRENT");

        // Its empty weight starts today's slip and closes the unfinished ticket; the older slip is open again.
        TicketView in = as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15100", null)));
        assertThat(in.slipNo()).isEqualTo(slip.slipNo());
        TicketView closed = tickets.get(stale.id());
        assertThat(closed.voidedAt()).isNotNull();
        assertThat(closed.voidReason()).startsWith("Superseded").contains(slip.slipNo()).contains(in.ticketNo());
        assertThat(loading.get(oldSlip.id()).status()).isEqualTo("ISSUED");
        assertThat(loading.get(oldSlip.id()).tareKg()).isNull();
        assertThat(as(OPERATOR, () -> tickets.truck(reg))).doesNotContainKey("supersedes");

        as(PACKING, () -> bay.confirm(slip.id(), null));
        TicketView out = as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45100", null, null)));
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.outcome()).isEqualTo("DISPATCHED");

        // A used slip is never valid again; the truck's next slip comes up.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15000", slip.slipNo()))), "USED_SLIP");
        assertThat(((com.pms.finance.sales.LoadingApi.Slip) as(OPERATOR, () -> tickets.truck(reg)).get("cementSlip")).slipNo()).isEqualTo(oldSlip.slipNo());
    }

    @Test
    void theWeighbridgeWeighsATruckOnTheSlipTheGateLetItInOn() {
        CustomerView c = distributor();
        String reg = reg("GQ");
        // One truck, two bookings: yesterday's, which the driver brings to the gate, and today's.
        Sales.OrderView earlier = confirmedOrder(c, reg);
        jdbc.sql("UPDATE sales.orders SET scheduled_date = :d WHERE id = :id").param("d", today.minusDays(1)).param("id", earlier.id()).update();
        jdbc.sql("UPDATE sales.loading_slips SET collect_on = :d WHERE order_id = :id").param("d", today.minusDays(1)).param("id", earlier.id()).update();
        Sales.OrderView todays = confirmedOrder(c, reg);
        Sales.SlipView came = loading.forOrder(earlier.id()).get(0);
        Sales.SlipView other = loading.forOrder(todays.id()).get(0);
        assertThat(cementSlip(reg)).as("before the gate: today's booking first").isEqualTo(other.slipNo());

        Gate.PassView pass = as(GATE, () -> gate.admitCement(came.token()));
        assertThat(cementSlip(reg)).isEqualTo(came.slipNo());
        TicketView in = as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15000", null)));
        assertThat(in.slipNo()).isEqualTo(came.slipNo());
        assertThat(in.gatePassId()).isEqualTo(pass.id());
        assertThat(gate.get(pass.id())).satisfies(p -> {
            assertThat(p.slipNo()).isEqualTo(came.slipNo());
            assertThat(p.slipStatus()).isEqualTo("WEIGHED_IN");
            assertThat(p.exitCode()).isEqualTo("NOT_DISPATCHED");
        });
        assertThat(loading.get(other.id()).status()).isEqualTo("ISSUED");
    }

    @Test
    void aTruckWeighedOnAnotherOfItsSlipsTakesItsGatePassAlongAndLeavesOnThatSlipsPapers() {
        CustomerView c = distributor();
        String reg = reg("GZ");
        Sales.OrderView earlier = confirmedOrder(c, reg);
        jdbc.sql("UPDATE sales.orders SET scheduled_date = :d WHERE id = :id").param("d", today.minusDays(1)).param("id", earlier.id()).update();
        jdbc.sql("UPDATE sales.loading_slips SET collect_on = :d WHERE order_id = :id").param("d", today.minusDays(1)).param("id", earlier.id()).update();
        Sales.OrderView todays = confirmedOrder(c, reg);
        Sales.SlipView came = loading.forOrder(earlier.id()).get(0);
        Sales.SlipView other = loading.forOrder(todays.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(came.token()));

        // The scale names today's slip: the load goes on it, and the gate pass follows the load.
        TicketView t = scale(scaleNo(), reg, "DISPATCH", "45000", "15000", other.slipNo());
        assertThat(t.slipNo()).isEqualTo(other.slipNo());
        assertThat(t.outcome()).isEqualTo("DISPATCHED");
        assertThat(gate.get(pass.id())).satisfies(p -> {
            assertThat(p.slipNo()).isEqualTo(other.slipNo());
            assertThat(p.orderNo()).isEqualTo(todays.orderNo());
            assertThat(p.slipStatus()).isEqualTo("DISPATCHED");
            assertThat(p.note()).isEqualTo("Came in on " + came.slipNo() + "; weighed on " + other.slipNo() + ".");
        });
        assertThat(loading.get(came.id()).status()).as("waits for the truck's next trip").isEqualTo("ISSUED");
        assertThat(((List<?>) tickets.detail(t.id()).get("history")).toString()).contains("moved to slip " + other.slipNo());

        // Its papers are the slip it left on: the gate lets it out on them.
        as(OPERATOR, () -> waybills.pdf(t.id()));
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        assertThat(as(GATE, () -> gate.exit(pass.id(), "WB-" + t.ticketNo())).status()).isEqualTo("LEFT");
    }

    @Test
    void theGateClearsATruckByItsPlateAndATruckBackOnANewSlipComesInOnThatOne() {
        CustomerView c = distributor();
        String reg = reg("GV");
        Sales.OrderView first = confirmedOrder(c, reg);
        Sales.SlipView one = loading.forOrder(first.id()).get(0);

        // Typed as the guard reads the plate: spaces, dashes and case don't matter.
        String typed = reg.replaceAll("[\\s-]", "").toLowerCase(java.util.Locale.ROOT);
        Map<String, Object> arriving = as(GATE, () -> gate.vehicle(typed, null));
        assertThat(arriving.get("vehicleReg")).isEqualTo(reg);
        assertThat(slipOf(arriving)).isEqualTo(one.slipNo());
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck) arriving.get("gate")).mayEnter()).isTrue();
        assertThat(arriving).doesNotContainKeys("inside", "lastTrip", "pass");
        Gate.PassView pass = as(GATE, () -> gate.admitCement(one.slipNo()));

        // Inside: its plate finds its pass.
        assertThat(((Gate.PassView) as(GATE, () -> gate.vehicle(reg, null)).get("inside")).id()).isEqualTo(pass.id());
        TicketView t = scale(scaleNo(), reg, "DISPATCH", "45000", "15000", one.slipNo());
        as(OPERATOR, () -> waybills.pdf(t.id()));
        as(GATE, () -> gate.exit(pass.id(), "WB-" + t.ticketNo()));

        // Gone with no new slip: nothing to come in on, and when it last left.
        Map<String, Object> gone = as(GATE, () -> gate.vehicle(reg, null));
        assertThat(gone).doesNotContainKeys("slip", "inside");
        assertThat(((Gate.PassView) gone.get("lastTrip")).slipNo()).isEqualTo(one.slipNo());
        assertThat((List<?>) gone.get("others")).isEmpty();

        // Back soon after on a new slip: the new slip comes up, never the used one, and it comes in on a pass of its own.
        Sales.OrderView second = confirmedOrder(c, reg);
        Sales.SlipView two = loading.forOrder(second.id()).get(0);
        Map<String, Object> back = as(GATE, () -> gate.vehicle(reg, null));
        assertThat(slipOf(back)).isEqualTo(two.slipNo());
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck) back.get("gate")).mayEnter()).isTrue();
        assertThat(((Gate.PassView) back.get("lastTrip")).slipNo()).isEqualTo(one.slipNo());
        Gate.PassView again = as(GATE, () -> gate.admitCement(two.slipNo()));
        assertThat(again.id()).isNotEqualTo(pass.id());
        assertThat(again.slipNo()).isEqualTo(two.slipNo());
        assertRule(() -> as(GATE, () -> gate.admitCement(one.slipNo())), "ALREADY_IN");
        // Weighed on this visit, the truck's new slip carries the load, not the old one.
        TicketView in = as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15000", null)));
        assertThat(in.slipNo()).isEqualTo(two.slipNo());
        assertThat(in.gatePassId()).isEqualTo(again.id());
    }

    @Test
    void aTruckWithTwoSlipsComesInOnTheFirstUnlessTheGuardTakesTheOtherTheDriverHandsOver() {
        CustomerView c = distributor();
        String reg = reg("GU");
        Sales.OrderView a = confirmedOrder(c, reg);
        Sales.OrderView b = confirmedOrder(c, reg);
        Sales.SlipView first = loading.forOrder(a.id()).get(0);
        Sales.SlipView second = loading.forOrder(b.id()).get(0);

        Map<String, Object> check = as(GATE, () -> gate.vehicle(reg, null));
        assertThat(slipOf(check)).isEqualTo(first.slipNo());
        assertThat((List<?>) check.get("others")).extracting(s -> ((com.pms.finance.sales.LoadingApi.Slip) s).slipNo()).containsExactly(second.slipNo());

        // The driver hands over the other slip: named, it comes up instead, and the first waits.
        Map<String, Object> other = as(GATE, () -> gate.vehicle(reg, second.slipNo()));
        assertThat(slipOf(other)).isEqualTo(second.slipNo());
        assertThat((List<?>) other.get("others")).extracting(s -> ((com.pms.finance.sales.LoadingApi.Slip) s).slipNo()).containsExactly(first.slipNo());
        // A scanner sending the slip's QR does the same.
        assertThat(slipOf(as(GATE, () -> gate.vehicle("https://plant.example/verify/" + second.token(), null)))).isEqualTo(second.slipNo());
        // A slip of another truck is never taken for this one.
        String elsewhere = reg("GW");
        Sales.OrderView x = confirmedOrder(c, elsewhere);
        assertThat(slipOf(as(GATE, () -> gate.vehicle(reg, loading.forOrder(x.id()).get(0).slipNo())))).isEqualTo(first.slipNo());

        assertThat(as(GATE, () -> gate.admitCement(second.slipNo())).slipNo()).isEqualTo(second.slipNo());
        assertThat(slipOf(as(GATE, () -> gate.vehicle(reg, null)))).as("inside on the slip it came in on").isEqualTo(second.slipNo());
        assertRule(() -> as(GATE, () -> gate.vehicle(" ", null)), "REG_REQUIRED");
        assertRule(() -> as(GATE, () -> gate.vehicle("G-", null)), "BAD_REG");
    }

    private static String slipOf(Map<String, Object> check) {
        Object slip = check.get("slip");
        return slip == null ? null : ((com.pms.finance.sales.LoadingApi.Slip) slip).slipNo();
    }

    private String cementSlip(String reg) {
        return ((com.pms.finance.sales.LoadingApi.Slip) as(OPERATOR, () -> tickets.truck(reg)).get("cementSlip")).slipNo();
    }

    @Test
    void aFinishedTripTheGateNeverRecordedIsNotOfferedForLateEntryOnceTheTruckHasBeenBack() {
        CustomerView c = distributor();
        String reg = reg("GK");
        Sales.OrderView first = confirmedOrder(c, reg);
        Sales.SlipView gone = loading.forOrder(first.id()).get(0);
        // Weighed in and out this morning with no gate record: the gate may still record it, while the truck could be inside.
        TicketView old = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(scaleNo(), java.time.OffsetDateTime.now().minusHours(3), reg, "DISPATCH",
                new BigDecimal("45000"), new BigDecimal("15000"), "EXITED", gone.slipNo(), null, null, null, null, null, null, null, null, null,
                "Tsopoli", null)));
        assertThat(old.gateNote()).contains("No gate entry");
        assertThat(as(GATE, () -> gate.check(gone.slipNo()))).containsKey("late");

        // The truck comes back on its next order, through the gate, and leaves: the first trip is over.
        Sales.OrderView next = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(next.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        TicketView t = scale(scaleNo(), reg, "DISPATCH", "45000", "15000", slip.slipNo());
        as(OPERATOR, () -> waybills.pdf(t.id()));
        as(GATE, () -> gate.exit(pass.id(), "WB-" + t.ticketNo()));

        assertThat(gate.unrecorded()).noneMatch(r -> old.id().equals(r.get("id")));
        assertThat(as(GATE, () -> gate.check(gone.slipNo()))).doesNotContainKey("late");
        assertThat(as(GATE, () -> gate.searchSlips(gone.slipNo()))).noneMatch(Gate.SlipMatch::late);
        assertRule(() -> as(GATE, () -> gate.admitCement(gone.token())), "SLIP_IN_USE");
    }

    @Test
    void theDistributorHearsATruckLeftWhenTheGateLetsItOutNotWhenItIsWeighedOut() {
        CustomerView c = distributor();
        jdbc.sql("UPDATE customers.customers SET phone = '+233244000999', email = :e WHERE id = :id")
                .param("e", "orders-" + c.id() + "@example.com").param("id", c.id()).update();
        String reg = reg("GD");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        bridge("ENTRY", scaleNo(), reg, "DISPATCH", null, "15000", "Entry");
        as(PACKING, () -> bay.confirm(slip.id(), null));
        TicketView out = bridge("EXIT", scaleNo(), reg, "DISPATCH", "45000", null, "Exit");
        assertThat(out.outcome()).isEqualTo("DISPATCHED");

        // Dispatched when it was weighed out loaded, not when its ticket began with the empty weight.
        assertThat(loading.get(slip.id()).dispatchedAt().toInstant()).isEqualTo(out.grossAt().toInstant());
        assertThat(out.grossAt()).isAfter(out.tareAt());
        // Weighed out and billed, but still inside: nobody is told it has left.
        assertThat(loading.get(slip.id()).leftAt()).isNull();
        assertThat(sent(o, "sms:truck-left:" + slip.slipNo())).isZero();
        assertThat(sent(o, "dispatched:")).isZero();

        as(OPERATOR, () -> waybills.pdf(out.id()));
        as(GATE, () -> gate.exit(pass.id(), "WB-" + out.ticketNo()));
        assertThat(loading.get(slip.id()).leftAt()).isNotNull();
        assertThat(sent(o, "sms:truck-left:" + slip.slipNo())).isEqualTo(1);
        assertThat(sent(o, "dispatched:")).as("the order's last truck is out").isEqualTo(1);
    }

    @Test
    void withoutTheWeighbridgeTheBayLoadsATruckTheGateLetInAndTheGateBillsItAsItLeaves() {
        CustomerView c = distributor();
        jdbc.sql("UPDATE customers.customers SET phone = '+233244000998', email = :e WHERE id = :id")
                .param("e", "orders-" + c.id() + "@example.com").param("id", c.id()).update();
        String reg = reg("GQ");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "false"));
        try {
            // Not in through the gate yet: nothing to load.
            assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), null)), "NOT_IN_YET");
            assertThat(bayTruck(slip.id())).satisfies(t -> {
                assertThat(t.get("loadable")).isEqualTo(false);
                assertThat((String) t.get("blocked")).contains("gate");
            });
            // Paid and approved is enough: nobody sends it for loading. The truck in at the gate starts the order's loading.
            assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
            Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
            assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");
            assertThat(bayTruck(slip.id())).satisfies(t -> {
                assertThat(t.get("loadable")).isEqualTo(true);
                assertThat(t.get("onBaySince")).isNotNull();
                assertThat(((Map<?, ?>) t.get("pass")).get("pass_no")).isEqualTo(pass.passNo());
            });
            // In, but not loaded: the gate can't let it out yet.
            assertThat(as(GATE, () -> gate.exitCheck(pass.id())).reason()).contains("loading bay");
            assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "NOT_DISPATCHED");

            // The bay marks it loaded, never the sales officer; ten bags short, then counted again.
            assertRule(() -> as(OFFICER, () -> bay.confirm(slip.id(), null)), "FORBIDDEN");
            assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("601"))), "BAD_BAGS");
            LoadingApi.Slip loaded = as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("590")));
            assertThat(loaded.status()).isEqualTo("LOADED");
            assertThat(loaded.loadedBy()).isEqualTo(PACKING.label());
            assertThat(as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("598"))).bagsLoaded()).isEqualByComparingTo("598");

            // Marked by mistake: undone, it waits to be loaded again; then loaded once more.
            LoadingApi.Slip undone = as(PACKING, () -> bay.undo(slip.id(), null));
            assertThat(undone.status()).isEqualTo("ISSUED");
            assertThat(undone.bagsLoaded()).isNull();
            assertThat(undone.loadedBy()).isNull();
            as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("598")));

            // Nothing is billed while it is inside: the gate bills it for what the bay put on it as it lets it out.
            Gate.ExitCheck check = as(GATE, () -> gate.exitCheck(pass.id()));
            assertThat(check.mayExit()).isTrue();
            assertThat(check.documentRequired()).isFalse();
            assertThat(billed(o)).isZero();
            assertThat(sent(o, "sms:truck-left:" + slip.slipNo())).isZero();
            assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");

            Sales.SlipView gone = loading.get(slip.id());
            assertThat(gone.status()).isEqualTo("DISPATCHED");
            assertThat(gone.leftAt()).isNotNull();
            assertThat(gone.bagsLoaded()).isEqualByComparingTo("598");
            assertThat(gone.netKg()).isEqualByComparingTo("29900");
            assertThat(billed(o)).isEqualTo(1);
            assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
            assertThat(sent(o, "sms:truck-left:" + slip.slipNo())).isEqualTo(1);
            assertRule(() -> as(PACKING, () -> bay.undo(slip.id(), null)), "TOO_LATE");
            assertThat(jdbc.sql("SELECT kind FROM sales.order_events WHERE order_id = :o ORDER BY id").param("o", o.id()).query(String.class).list())
                    .containsSubsequence("LOADING_STARTED", "LOADED", "LOAD_RECOUNTED", "LOAD_UNDONE", "LOADED", "DISPATCHED", "TRUCK_LEFT");
        } finally {
            as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "true"));
        }
    }

    @Test
    void aTruckIsSoldAndInvoicedAsTheGateLetsItOutAndOneWhoseInvoiceFailsStaysInside() {
        // A monthly account customer: before, its trucks waited for the month-end billing run.
        CustomerView c = distributor();
        jdbc.sql("UPDATE customers.customers SET billing_policy = 'MONTHLY' WHERE id = :id").param("id", c.id()).update();
        String reg = reg("GC");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        String no = scaleNo();
        scale(no, reg, "DISPATCH", null, "15000", null);
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));

        // Weighed out is not sold: the cement is on the truck, but nothing is invoiced until the gate lets it out.
        TicketView out = scale(no, reg, "DISPATCH", "45000", null, null);
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(loading.get(slip.id()).invoiceNo()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module = 'sales' AND source_ref = :s")
                .param("s", slip.slipNo()).query(Long.class).single()).isZero();
        Gate.ExitCheck ready = as(GATE, () -> gate.exitCheck(pass.id()));
        assertThat(ready.mayExit()).isTrue();
        assertThat(ready.reason()).contains("its invoice is issued as you let it out");
        // With no invoice yet, its loading slip is on record and its waybill is ready for the driver; nothing has to be typed.
        assertThat(ready.documentRequired()).isTrue();
        assertThat(ready.slipNo()).isEqualTo(slip.slipNo());
        assertThat(ready.waybillTicket()).isEqualTo(out.id());
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), "LS-1999-000001")), "DOCUMENT_MISMATCH");
        assertThat(reconciliation(o)).containsEntry("check", "Weighed out: invoiced as it leaves the gate");

        // The invoice can't be issued as it leaves (E-VAT unreachable, say): nothing happens, and the truck stays inside.
        refuseInvoices(c);
        try {
            assertRule(() -> as(GATE, () -> gate.exit(pass.id(), slip.slipNo())), "NOT_INVOICED");
        } finally {
            allowInvoices();
        }
        assertThat(gate.get(pass.id()).status()).isEqualTo("ON_SITE");
        assertThat(loading.get(slip.id()).leftAt()).isNull();
        assertThat(loading.get(slip.id()).invoiceNo()).isNull();

        // Once it can be issued, letting the truck out sells it: one invoice, for what it carried.
        Gate.PassView left = as(GATE, () -> gate.exit(pass.id(), null));
        assertThat(left.status()).isEqualTo("LEFT");
        String invoiceNo = loading.get(slip.id()).invoiceNo();
        assertThat(invoiceNo).isNotNull();
        assertThat(left.exitRef()).as("the pass records the invoice it was just issued").isEqualTo(invoiceNo);
        assertThat(jdbc.sql("SELECT status FROM billing.invoices WHERE invoice_no = :n").param("n", invoiceNo).query(String.class).single()).isEqualTo("ISSUED");
        assertThat(reconciliation(o)).containsEntry("check", "Matched").containsEntry("invoice_no", invoiceNo);
        // The weighing that dispatched it carries the invoice number too.
        waitFor(() -> invoiceNo.equals(tickets.get(out.id()).invoiceNo()));
    }

    @Test
    void withoutTheWeighbridgeAGateExitWhoseInvoiceFailsKeepsTheTruckInsideLoaded() {
        CustomerView c = distributor();
        String reg = reg("GV");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "false"));
        try {
            Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
            as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
            refuseInvoices(c);
            try {
                assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "NOT_INVOICED");
            } finally {
                allowInvoices();
            }
            // Nothing happened: still loaded, still inside, nothing billed.
            assertThat(loading.get(slip.id()).status()).isEqualTo("LOADED");
            assertThat(as(GATE, () -> gate.exitCheck(pass.id())).mayExit()).isTrue();
            assertThat(billed(o)).isZero();
            assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");
            assertThat(loading.get(slip.id()).invoiceNo()).isNotNull();
        } finally {
            as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "true"));
        }
    }

    @Test
    void aWeighingCanNotBeDatedIntoAClosedMonth() {
        LocalDate lastMonth = today.minusMonths(1).withDayOfMonth(10);
        String period = lastMonth.toString().substring(0, 7);
        ledgerApi.periodStatus(lastMonth); // makes sure the month exists
        String before = jdbc.sql("SELECT status FROM ledger.fiscal_periods WHERE period = :p").param("p", period).query(String.class).single();
        jdbc.sql("UPDATE ledger.fiscal_periods SET status = 'CLOSED' WHERE period = :p").param("p", period).update();
        try {
            OffsetDateTime then = lastMonth.atTime(10, 0).atZone(java.time.ZoneId.of("Africa/Accra")).toOffsetDateTime();
            if (then.isAfter(OffsetDateTime.now().minusDays(7))) {
                assertRule(() -> as(OPERATOR, () -> tickets.manual(new Tickets.ManualEntry(reg("GX"), "RECEIPT", new BigDecimal("40000"), null, null,
                        null, null, null, null, null, null, null, "Scale down", "Supervisor", null, null, null, null, null, then))), "PERIOD_CLOSED");
            }
            if (then.isAfter(OffsetDateTime.now().minusDays(30))) {
                assertRule(() -> scaleAt(scaleNo(), reg("GX"), then), "PERIOD_CLOSED");
            }
        } finally {
            jdbc.sql("UPDATE ledger.fiscal_periods SET status = :s WHERE period = :p").param("s", before).param("p", period).update();
        }
    }

    /** Makes issuing this customer's invoices fail, as an unreachable E-VAT service would. */
    private void refuseInvoices(CustomerView c) {
        jdbc.sql("""
                CREATE OR REPLACE FUNCTION billing.test_refuse_issue() RETURNS trigger LANGUAGE plpgsql AS $f$
                BEGIN
                  IF NEW.status = 'ISSUED' AND NEW.customer_id = '%s' THEN RAISE EXCEPTION 'E-VAT unreachable (test)'; END IF;
                  RETURN NEW;
                END $f$
                """.formatted(c.id())).update();
        jdbc.sql("DROP TRIGGER IF EXISTS test_refuse_issue ON billing.invoices").update();
        jdbc.sql("CREATE TRIGGER test_refuse_issue BEFORE UPDATE ON billing.invoices FOR EACH ROW EXECUTE FUNCTION billing.test_refuse_issue()").update();
    }

    private void allowInvoices() {
        jdbc.sql("DROP TRIGGER IF EXISTS test_refuse_issue ON billing.invoices").update();
        jdbc.sql("DROP FUNCTION IF EXISTS billing.test_refuse_issue()").update();
    }

    private Map<String, Object> reconciliation(Sales.OrderView o) {
        var report = as(FINANCE, () -> reports.run("dispatch-invoicing", today.minusDays(1), today.plusDays(1), null));
        return report.rows().stream().filter(r -> o.orderNo().equals(r.get("order_no"))).findFirst().orElseThrow();
    }

    @Test
    void aTruckThatBreaksDownAtThePlantBeforeLoadingHandsItsSlipBackForAnotherTruck() {
        CustomerView c = distributor();
        jdbc.sql("UPDATE customers.customers SET phone = '+233244000997' WHERE id = :id").param("id", c.id()).update();
        String reg = reg("GB");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        jdbc.sql("UPDATE sales.orders SET pickup_deadline = now() + interval '2 hours' WHERE id = :id").param("id", o.id()).update();
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        TicketView in = scale(scaleNo(), reg, "DISPATCH", null, "15000", null);
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");

        assertRule(() -> as(OFFICER, () -> gate.brokeDown(pass.id(), "Gearbox")), "FORBIDDEN");
        assertRule(() -> as(GATE, () -> gate.brokeDown(pass.id(), "  ")), "REQUIRED");
        Gate.PassView broke = as(GATE, () -> gate.brokeDown(pass.id(), "Gearbox failed on the bay"));
        assertThat(broke.brokeDownAt()).isNotNull();
        assertThat(broke.breakdownReason()).isEqualTo("Gearbox failed on the bay");
        assertThat(broke.status()).as("still inside until it is towed").isEqualTo("ON_SITE");
        assertThat(broke.mayExit()).isTrue();
        assertThat(broke.exitReason()).contains("towed");
        assertThat(as(GATE, () -> gate.brokeDown(pass.id(), "Again")).brokeDownAt()).as("said again, nothing changes").isEqualTo(broke.brokeDownAt());
        assertThatThrownBy(() -> jdbc.sql("UPDATE weighbridge.gate_passes SET breakdown_reason = 'Other' WHERE id = :id").param("id", pass.id()).update())
                .hasMessageContaining("stays as written");

        // Its empty weight is set aside, though the scale recorded it; the slip is back with the distributor, without a truck.
        assertThat(tickets.get(in.id()).voidedAt()).isNotNull();
        Sales.SlipView back = loading.get(slip.id());
        assertThat(back.status()).isEqualTo("ISSUED");
        assertThat(back.vehicleReg()).isNull();
        assertThat(back.tareKg()).isNull();
        assertThat(back.enteredAt()).isNull();
        assertThat(back.token()).isNotEqualTo(slip.token());
        assertThat(back.brokeDownReg()).isEqualTo(reg);
        assertThat(back.breakdownReason()).isEqualTo("Gearbox failed on the bay");
        // 24 more hours to collect, and the distributor and their sales officer hear of it.
        assertThat(jdbc.sql("SELECT pickup_deadline > now() + interval '25 hours' FROM sales.orders WHERE id = :id").param("id", o.id())
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT kind FROM sales.order_events WHERE order_id = :o ORDER BY id").param("o", o.id()).query(String.class).list())
                .containsSubsequence("TRUCK_BROKE_DOWN", "PICKUP_DEADLINE_EXTENDED");
        assertThat(sent(o, "sms:breakdown:" + slip.slipNo())).isEqualTo(1);

        // The distributor names another truck for the same slip, and it comes in, loads and leaves on it.
        String other = reg("GB");
        as(owner(o), () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(slip.id(), null, other, "Yaw Mensah", "+233244000112"))));
        Sales.SlipView named = loading.get(slip.id());
        Gate.PassView replacement = as(GATE, () -> gate.admitCement(named.token()));
        assertThat(replacement.vehicleReg()).isEqualTo(other);
        assertRule(() -> as(GATE, () -> gate.admitCement(named.token())), "ALREADY_IN");
        String no = scaleNo();
        scale(no, other, "DISPATCH", null, "14000", null);
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        assertThat(scale(no, other, "DISPATCH", "44000", null, null).outcome()).isEqualTo("DISPATCHED");
        assertThat(billed(o)).as("weighed out, not yet let out").isZero();

        // The broken-down truck leaves when it is towed out: nothing is billed for it.
        Gate.PassView towed = as(GATE, () -> gate.exit(pass.id(), null));
        assertThat(towed.status()).isEqualTo("LEFT");
        assertThat(towed.exitRef()).isEqualTo("Broke down");
        assertThat(billed(o)).isZero();
        assertThat(loading.get(slip.id()).vehicleReg()).isEqualTo(other);
        // The replacement carries the load out: it is sold, and billed, as the gate lets it out.
        assertThat(as(GATE, () -> gate.exit(replacement.id(), named.slipNo())).status()).isEqualTo("LEFT");
        assertThat(billed(o)).isEqualTo(1);
    }

    @Test
    void aLoadedTruckIsUnloadedAtTheWarehouseBeforeItsBreakdownIsRecorded() {
        CustomerView c = distributor();
        String reg = reg("GL");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "false"));
        try {
            Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
            as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
            assertRule(() -> as(GATE, () -> gate.brokeDown(pass.id(), "Engine fire")), "LOADED_FIRST");
            as(PACKING, () -> bay.undo(slip.id(), "Truck broke down"));
            assertThat(as(GATE, () -> gate.brokeDown(pass.id(), "Engine fire")).brokeDownAt()).isNotNull();
            assertThat(loading.get(slip.id())).satisfies(s -> {
                assertThat(s.status()).isEqualTo("ISSUED");
                assertThat(s.bagsLoaded()).isNull();
                assertThat(s.vehicleReg()).isNull();
            });
            // The bay no longer counts the slip as inside: its truck is gone from it.
            assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), null)), "NOT_IN_YET");

            // A visitor's truck has no slip to hand back: it is simply let out when towed.
            Gate.PassView visitor = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("OTHER", reg("GV"), "Visitor", "Driver", "Fuel")));
            assertRule(() -> as(GATE, () -> gate.brokeDown(visitor.id(), "Flat tyre")), "NOT_A_CEMENT_TRUCK");
        } finally {
            as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "true"));
        }
    }

    @Test
    void theDistributorReportsATruckThatBrokeDownOnTheRoadAndTheLoadItMovedTo() {
        CustomerView c = distributor();
        CustomerView stranger = distributor();
        String reg = reg("GR");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "false"));
        try {
            Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
            assertRule(() -> as(owner(o), () -> loading.roadBreakdown(slip.id(), "Tyre burst", null)), "NOT_ON_THE_ROAD");
            assertRule(() -> as(GATE, () -> gate.brokeDown(pass.id(), "x")), "REASON_REQUIRED");
            as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
            as(GATE, () -> gate.exit(pass.id(), null));
            assertThat(billed(o)).isEqualTo(1);
            assertRule(() -> as(GATE, () -> gate.brokeDown(pass.id(), "Tyre burst")), "ALREADY_LEFT");

            assertRule(() -> as(OFFICER, () -> loading.roadBreakdown(slip.id(), "Tyre burst", null)), "DISTRIBUTOR_TRUCKS");
            assertThatThrownBy(() -> as(portalOwner(stranger), () -> loading.roadBreakdown(slip.id(), "Tyre burst", null)))
                    .isInstanceOf(com.pms.finance.platform.error.NotFoundException.class);
            assertRule(() -> as(owner(o), () -> loading.roadBreakdown(slip.id(), "Tyre burst", reg)), "SAME_TRUCK");
            assertRule(() -> as(owner(o), () -> loading.roadBreakdown(slip.id(), "", null)), "NOTE_REQUIRED");
            Sales.SlipView reported = as(owner(o), () -> loading.roadBreakdown(slip.id(), " Tyre burst  at Ashaiman ", "gr 7777-22"));
            assertThat(reported.roadBreakdownAt()).isNotNull();
            assertThat(reported.roadBreakdownNote()).isEqualTo("Tyre burst at Ashaiman");
            assertThat(reported.roadBreakdownReg()).isEqualTo("GR 7777-22");
            assertThat(reported.status()).as("billed and theirs: nothing changes").isEqualTo("DISPATCHED");
            assertThat(billed(o)).isEqualTo(1);
            assertThat(jdbc.sql("SELECT note FROM sales.order_events WHERE order_id = :o AND kind = 'ROAD_BREAKDOWN'").param("o", o.id())
                    .query(String.class).single()).contains(reg, "GR 7777-22", "Tyre burst at Ashaiman");
        } finally {
            as(FINANCE, () -> settings.update("sales.weighbridge.dispatch", "true"));
        }
    }

    /** Another distributor's owner on the portal. */
    private static CurrentUser portalOwner(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-owner-" + c.id();
        return new CurrentUser(id, id, "Owner of " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    /** A truck as the loading bay shows it. */
    private Map<String, Object> bayTruck(UUID slipId) {
        return as(PACKING, () -> rows(bay.board(null).get("lanes")).stream().flatMap(l -> rows(l.get("trucks")).stream())
                .filter(t -> slipId.equals(((LoadingApi.Slip) t.get("slip")).id())).findFirst().orElseThrow());
    }

    private long billed(Sales.OrderView o) {
        return jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE order_ref = :o AND source_module = 'sales'")
                .param("o", o.orderNo()).query(Long.class).single();
    }

    private long sent(Sales.OrderView o, String step) {
        return jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE dedupe_key LIKE :k")
                .param("k", "order:" + o.id() + ":" + step + "%").query(Long.class).single();
    }

    @Test
    void aWrongManualReceiptIsVoidedOrCorrectedAndTheStoreFollows() {
        Material m = material();
        String reg = reg("GL");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        // A delivery is weighed loaded at the entry bridge first; only a company truck may start empty at the exit.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, "15000"))), "NO_LOADED_WEIGHT");
        TicketView t = receivedByHand(reg, m, "40000", "15000");
        assertThat(t.outcome()).isEqualTo("RECEIVED");
        assertThat(t.receivedKg()).isEqualByComparingTo("25000");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));

        // Its operator can withdraw their own entry; another operator can't.
        assertRule(() -> as(OTHER_OPERATOR, () -> tickets.voidTicket(t.id(), "Not mine")), "NOT_APPROVER");
        String grn = "GRN-" + t.ticketNo();
        waitFor(() -> jdbc.sql("SELECT count(*) FROM payables.goods_received WHERE grn_no = :g").param("g", grn).query(Long.class).single() == 1);
        TicketView voided = as(OPERATOR, () -> tickets.voidTicket(t.id(), "Logged the wrong truck"));
        assertThat(voided.voidedAt()).isNotNull();
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before);
        waitFor(() -> jdbc.sql("SELECT voided_at IS NOT NULL FROM payables.goods_received WHERE grn_no = :g").param("g", grn).query(Boolean.class).single());
        assertRule(() -> as(OPERATOR, () -> tickets.voidTicket(t.id(), "Again")), "ALREADY_VOIDED");

        // A correction replaces an entry in one step: the original is voided and linked, the store takes the right weight.
        TicketView wrong = receivedByHand(reg, m, "40000", "16000");
        TicketView right = as(OPERATOR, () -> tickets.manual(receipt(reg, m, "40000", "15000", wrong.ticketNo())));
        assertThat(right.correctsTicketNo()).isEqualTo(wrong.ticketNo());
        assertThat(tickets.get(wrong.id()).voidedAt()).isNotNull();
        assertThat(tickets.get(wrong.id()).correctedBy()).isEqualTo(right.ticketNo());
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));
        assertThat(as(SUPERVISOR, () -> tickets.detail(right.id()))).containsKey("corrects");
    }

    @Test
    void reconciliationFindsAManualEntryTheScaleSoftwareSentAgainAfterAnOutage() {
        Material m = material();
        String reg = reg("GR");
        TicketView manual = receivedByHand(reg, m, "40000", "15000");
        String no = scaleNo();
        as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, OffsetDateTime.now().minusMinutes(2), reg, "RECEIPT", new BigDecimal("40020"), null,
                "PENDING", null, m.supplierCode(), m.itemCode(), null, null, null, null, null, null, null, "Tsopoli", null)));
        List<Map<String, Object>> pairs = as(SUPERVISOR, () -> tickets.duplicates(today, today, null));
        assertThat(pairs).anySatisfy(p -> {
            assertThat(p.get("manual_ticket_no")).isEqualTo(manual.ticketNo());
            assertThat(p.get("other_ticket_no")).isEqualTo(no);
            assertThat(p.get("confidence")).isEqualTo("high");
        });
    }

    /* ================================================================ receipts and company trucks */

    @Test
    void aSupplierDeliveryFromTheScaleIsReceivedOnceBothWeightsAreIn() {
        Material m = material();
        String reg = reg("GQ");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, m.supplierName(), "Kweku", null)));
        String no = scaleNo();
        TicketView in = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal("40000"), null, "PENDING", null,
                m.supplierCode(), m.itemCode(), null, "WB-77", new BigDecimal("25000"), null, "Kweku", null, null, "Tsopoli", null)));
        assertThat(in.outcome()).isEqualTo("RECORDED");
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "HALF_WEIGHED");
        offloaded(in);
        TicketView out = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal("15000"), "EXITED",
                null, null, null, null, null, null, null, null, null, null, "Tsopoli", null)));
        assertThat(out.outcome()).isEqualTo("RECEIVED");
        assertThat(out.supplierName()).isEqualTo(m.supplierName());
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));
        assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");

        // Finance has it as goods received from the supplier: the weighed tonnes, valued later by the supplier's bill.
        String grn = "GRN-" + out.ticketNo();
        waitFor(() -> jdbc.sql("SELECT count(*) FROM payables.goods_received WHERE grn_no = :g").param("g", grn).query(Long.class).single() == 1);
        Map<String, Object> note = jdbc.sql("""
                SELECT supplier_id, ticket_no, posted_entry_id, lines -> 0 ->> 'sku' AS sku, (lines -> 0 ->> 'quantity')::numeric AS tonnes
                FROM payables.goods_received WHERE grn_no = :g
                """).param("g", grn).query().singleRow();
        assertThat(note).containsEntry("supplier_id", m.supplierId()).containsEntry("ticket_no", out.ticketNo()).containsEntry("sku", m.itemCode());
        assertThat(note.get("posted_entry_id")).isNull();
        assertThat((BigDecimal) note.get("tonnes")).isEqualByComparingTo("25");

        // The supplier's bill is matched against what was weighed: more tonnes than weighed is a variance; the right tonnes
        // match and go into stock at the bill's price.
        UUID over = as(FINANCE, () -> payables.createBill(bill(m, "A-" + no, grn, "26")));
        assertThat(jdbc.sql("SELECT match_status || ': ' || coalesce(match_notes, '') FROM payables.bills WHERE id = :b").param("b", over)
                .query(String.class).single()).isEqualTo("VARIANCE: " + grn + ": billed 26 but received 25");
        // the over-billed invoice is held; it counts against the tonnes until it is voided for the corrected one
        assertThat(jdbc.sql("SELECT status FROM payables.bills WHERE id = :b").param("b", over).query(String.class).single()).isEqualTo("ON_HOLD");
        as(FINANCE, () -> payables.voidBill(over, "Corrected invoice for 25 t"));
        UUID right = as(FINANCE, () -> payables.createBill(bill(m, "B-" + no, grn, "25")));
        assertThat(jdbc.sql("SELECT match_status FROM payables.bills WHERE id = :b").param("b", right).query(String.class).single()).isEqualTo("MATCHED");
        assertThat(jdbc.sql("SELECT account_code FROM payables.bill_lines WHERE bill_id = :b").param("b", right).query(String.class).single())
                .isEqualTo(com.pms.finance.ledger.AccountPurpose.INVENTORY_RAW);
    }

    @Test
    void aCompanyPickupLeavesAtTheGateAndIsClosedByItsReceiptTicket() throws Exception {
        Material m = material();
        String reg = reg("GC");
        UUID truck = truck(reg, "TIPPER");
        UUID driver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(5);
        Appointments.AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("RAW_MATERIAL_PICKUP", truck, driver,
                leave, leave.plusHours(6), m.supplierId(), m.itemCode(), new BigDecimal("28"), "Quarry", null, null, null, null)));
        var codes=jdbc.sql("SELECT outbound_token,inbound_token FROM fleet.appointments WHERE id=:id").param("id",trip.id()).query().singleRow();
        String outCode=(String)codes.get("outbound_token"),inCode=(String)codes.get("inbound_token");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("gate","",java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("PERM_GATE_RECORD"))));
        try {
            byte[] pass=as(GATE,()->appointmentPasses.pass(trip.id()).getBody());
            assertThat(new String(pass,0,4,java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
            try (var doc=org.apache.pdfbox.Loader.loadPDF(pass)) {
                String text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
                assertThat(text).contains(" GMT").doesNotContainPattern("\\d{4}-\\d{2}-\\d{2}T");
                // The purpose (a label) and the status (a pill) print in spaced capitals.
                assertThat(text.replaceAll("\\s+", "").toUpperCase()).contains("RAWMATERIALPICKUP","SCHEDULED");
            }
            assertThat(appointmentPasses.check(outCode).get("valid")).isEqualTo(true);
            assertThat(appointmentPasses.check(inCode).get("valid")).isEqualTo(false);
            as(GATE,()->appointmentPasses.use(Map.of("code",outCode)));
            assertRule(()->as(GATE,()->appointmentPasses.use(Map.of("code",outCode))),"PASS_USED");
            approvedRoute(trip.id());
            as(GATE, () -> appointments.depart(trip.id()));
            assertThat(appointmentPasses.check(outCode).get("valid")).isEqualTo(false);
            assertThat(appointmentPasses.check(inCode).get("valid")).isEqualTo(true);
        } finally {org.springframework.security.core.context.SecurityContextHolder.clearContext();}
        String no = scaleNo();
        offloaded(scaleReceipt(no, reg, "42000", null));
        TicketView done = scaleReceipt(no, reg, null, "14000");
        assertThat(done.appointmentId()).isEqualTo(trip.id());
        assertThat(done.outcome()).isEqualTo("RECEIVED");
        assertThat(appointments.get(trip.id()).status()).isEqualTo("COMPLETED");
        assertThat(jdbc.sql("SELECT outbound_used_at IS NOT NULL AND inbound_used_at IS NOT NULL FROM fleet.appointments WHERE id=:id")
                .param("id",trip.id()).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT stored_tare_kg FROM fleet.vehicles WHERE id = :id").param("id", truck).query(BigDecimal.class).single())
                .isEqualByComparingTo("14000");
    }

    @Test
    void aCompanyDeliveryTruckIsNamedOnTheSlipByItsAppointmentAndLeavesThroughTheGate() {
        CustomerView c = distributor();
        UUID site = Ids.newId();
        jdbc.sql("INSERT INTO sales.delivery_sites (id, customer_id, name, address, zone) VALUES (:id, :c, 'Kasoa depot', 'Kasoa Old Market Road', 'A')")
                .param("id", site).param("c", c.id()).update();
        Sales.OrderView o = as(OFFICER, () -> orders.create(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))), "DELIVERY", site, today, null, null, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String reg = reg("GD");
        UUID truck = truck(reg, "FLATBED");
        UUID driver = driver();
        OffsetDateTime leave = OffsetDateTime.now().plusMinutes(30);
        Appointments.AppointmentView appt = as(APPOINTMENTS, () -> appointments.book(new Appointments.BookingInput("FINISHED_PRODUCT_DELIVERY",
                truck, driver, leave, leave.plusHours(6), null, null, null, null, o.id(), null, null, null)));
        assertThat(appt.tripRef()).isEqualTo(slip.slipNo());
        assertThat(loading.get(slip.id()).vehicleReg()).isEqualTo(reg);

        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.slipNo()));
        String no = scaleNo();
        assertThat(scale(no, reg, "DISPATCH", null, "14000", null).vehicleId()).isEqualTo(truck);
        as(PACKING, () -> bay.confirm(slip.id(), null));
        assertThat(scale(no, reg, "DISPATCH", "44000", null, null).outcome()).isEqualTo("DISPATCHED");
        // A Golden Cement truck leaves unbilled: its invoice is made when the distributor confirms the delivery.
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module = 'sales' AND source_ref = :s")
                .param("s", slip.slipNo()).query(Long.class).single()).isZero();
        assertThat(loading.get(slip.id()).companyTruck()).isTrue();
        assertThat(loading.get(slip.id()).invoiceId()).isNull();
        as(OPERATOR, () -> waybills.pdf(tickets.byNumber(no).orElseThrow().id()));
        as(GATE, () -> gate.exit(pass.id(), "WB-" + no));
        assertThat(appointments.get(appt.id()).status()).isEqualTo("DEPARTED");
    }

    /* ================================================================ entry and exit weighbridges */

    @Test
    void theExitBridgesOwnTicketCompletesTheVisitsTicketAndTheGateSeesEveryStep() {
        CustomerView c = distributor();
        String reg = reg("GE");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        String entryNo = scaleNo(), exitNo = scaleNo();

        // The entry bridge's software calls its only weight "gross": the bridge says it is the empty weight.
        TicketView in = bridge("ENTRY", entryNo, reg, "DISPATCH", "15000", null, "Gate scale 1");
        assertThat(in.tareKg()).isEqualByComparingTo("15000");
        assertThat(in.grossKg()).isNull();
        assertThat(in.tareBridge()).isEqualTo("ENTRY");
        assertThat(in.tareAt()).isNotNull();
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        assertThat(in.gatePassId()).isEqualTo(pass.id());
        assertThat(in.gateNote()).isNull();
        assertThat(gate.get(pass.id())).satisfies(p -> {
            assertThat(p.ticketNo()).isEqualTo(entryNo);
            assertThat(p.tareKg()).isEqualByComparingTo("15000");
            assertThat(p.tareBridge()).isEqualTo("ENTRY");
            assertThat(p.mayExit()).isFalse();
        });
        assertThat(rows(bridges.board().get("toWeighOut"))).filteredOn(r -> ((TicketView) r.get("ticket")).id().equals(in.id())).singleElement()
                .satisfies(r -> {
                    assertThat(r.get("stage")).isEqualTo("LOADING");
                    assertThat(r.get("bridge")).isEqualTo("EXIT");
                });
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        assertThat(rows(bridges.board().get("toWeighOut"))).filteredOn(r -> ((TicketView) r.get("ticket")).id().equals(in.id())).singleElement()
                .satisfies(r -> assertThat(r.get("stage")).isEqualTo("READY"));

        // The exit bridge prints its own number; named only by its scale, it is joined to the visit's ticket.
        TicketView out = bridge(null, exitNo, reg, "DISPATCH", "45000", null, "Exit weighbridge");
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.ticketNo()).isEqualTo(entryNo);
        assertThat(out.secondTicketNo()).isEqualTo(exitNo);
        assertThat(out.netKg()).isEqualByComparingTo("30000");
        assertThat(out.grossBridge()).isEqualTo("EXIT");
        assertThat(out.grossAt()).isNotNull();
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(tickets.byNumber(exitNo)).as("no second ticket").isEmpty();
        assertThat(loading.get(slip.id()).netKg()).isEqualByComparingTo("30000");
        assertThat(bridge(null, exitNo, reg, "DISPATCH", "45000", null, "Exit weighbridge").version()).as("sent again").isEqualTo(out.version());
        assertThatThrownBy(() -> bridge(null, exitNo, reg, "DISPATCH", "45200", null, "Exit weighbridge")).isInstanceOf(ConflictException.class);
        assertThat(rows(bridges.board().get("toWeighOut"))).noneMatch(r -> ((TicketView) r.get("ticket")).id().equals(in.id()));
        assertThat(rows(bridges.board().get("recent"))).filteredOn(r -> in.id().equals(r.get("id"))).extracting(r -> r.get("bridge"))
                .containsExactlyInAnyOrder("ENTRY", "EXIT");
        assertThat(((List<?>) tickets.detail(in.id()).get("history")).toString()).contains("exit bridge", exitNo);

        // Weighed once each way: the gate lets it out on its waybill.
        assertThat(gate.get(pass.id())).satisfies(p -> {
            assertThat(p.netKg()).isEqualByComparingTo("30000");
            assertThat(p.grossBridge()).isEqualTo("EXIT");
        });
        as(OPERATOR, () -> waybills.pdf(in.id()));
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        assertThat(as(GATE, () -> gate.exit(pass.id(), "WB-" + entryNo)).status()).isEqualTo("LEFT");
    }

    @Test
    void aDeliveryWeighsInLoadedAtTheEntryBridgeAndOutEmptyAtTheExit() {
        Material m = material();
        String reg = reg("GR");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, m.supplierName(), "Kweku", null)));
        String entryNo = scaleNo();
        TicketView in = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(entryNo, null, reg, "RECEIPT", new BigDecimal("40000"), null, "PENDING", null,
                m.supplierCode(), m.itemCode(), null, "WB-88", new BigDecimal("25000"), null, "Kweku", null, null, "Bridge A", null, "ENTRY")));
        assertThat(in.grossBridge()).isEqualTo("ENTRY");
        assertThat(in.gatePassId()).isEqualTo(pass.id());
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "HALF_WEIGHED");
        offloaded(in);
        TicketView out = bridge("EXIT", scaleNo(), reg, "RECEIPT", null, "15000", "Bridge B");
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.tareBridge()).isEqualTo("EXIT");
        assertThat(out.outcome()).isEqualTo("RECEIVED");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));
        // The receipt waybill names each bridge in the order the truck met them, and weighs the net against the supplier's own waybill.
        byte[] waybill = as(OPERATOR, () -> waybills.pdf(out.id()));
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(waybill)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertThat(text).contains("Material receipt waybill", "WB-88", "25,000", "40,000", "15,000");
            assertThat(text.indexOf("Entry weighbridge")).as("weighed loaded at the entry first").isLessThan(text.indexOf("Exit weighbridge")).isNotNegative();
            assertThat(text.replaceAll("\\s+", "").toUpperCase()).contains("TWOFIVEZEROZEROZEROKILOGRAMS", "MATCHESTHESUPPLIER'SWAYBILL");
        } catch (java.io.IOException ex) {throw new RuntimeException(ex);}
        assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");
    }

    @Test
    void aDeliveryIsOffloadedAtTheWarehouseIntoABayBeforeTheExitBridgeWeighsItEmpty() {
        Material m = material();
        String reg = reg("GW");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, m.supplierName(), "Kweku", null)));
        TicketView in = as(OPERATOR, () -> tickets.manual(receiptAt("ENTRY", reg, m, "40000", null)));
        assertThat(in.outcome()).isEqualTo("RECORDED");
        assertThat(in.outcomeNote()).contains("waiting for the warehouse");
        // On the warehouse's list, with the bay its material usually goes into.
        @SuppressWarnings("unchecked") List<Map<String, Object>> waiting = (List<Map<String, Object>>) as(RAW, () -> offloads.board()).get("toOffload");
        assertThat(waiting).anySatisfy(w -> {
            assertThat(((TicketView) w.get("ticket")).id()).isEqualTo(in.id());
            assertThat(w.get("suggestedBay")).isEqualTo("LIMESTONE");
        });
        assertThat(stage(in.id())).isEqualTo("OFFLOADING");
        // The exit bridge waits for the warehouse; only the warehouse confirms, and into a bay.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, "15000"))), "NOT_OFFLOADED");
        assertRule(() -> as(OPERATOR, () -> offloads.offload(in.id(), "LIMESTONE", null)), "FORBIDDEN");
        assertRule(() -> as(RAW, () -> offloads.offload(in.id(), null, null)), "BAY_REQUIRED");
        assertRule(() -> as(RAW, () -> offloads.offload(in.id(), "SILO", null)), "BAY_REQUIRED");
        TicketView done = as(RAW, () -> offloads.offload(in.id(), "limestone", "Dry, as on the waybill"));
        assertThat(done.offloadBay()).isEqualTo("LIMESTONE");
        assertThat(done.offloadedName()).isEqualTo("Akosua Boateng");
        assertThat(done.offloadNote()).isEqualTo("Dry, as on the waybill");
        assertThat(done.outcomeNote()).contains("limestone bay", "weigh it empty");
        assertThat(stage(in.id())).isEqualTo("OFFLOADED");
        assertThat(as(RAW, () -> offloads.offload(in.id(), "LIMESTONE", null)).offloadedAt()).as("sent again").isEqualTo(done.offloadedAt());
        assertRule(() -> as(RAW, () -> offloads.offload(in.id(), "GYPSUM", null)), "ALREADY_OFFLOADED");
        // A mistake is undone while the truck is still loaded on the ticket's books.
        assertThat(as(RAW, () -> offloads.undo(in.id())).offloadedAt()).isNull();
        assertRule(() -> as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, "15000"))), "NOT_OFFLOADED");
        as(RAW, () -> offloads.offload(in.id(), "LIMESTONE", null));
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).as("not stock until weighed empty").isEqualByComparingTo(before);
        TicketView out = as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, "15000")));
        assertThat(out.outcome()).isEqualTo("RECEIVED");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));
        assertRule(() -> as(RAW, () -> offloads.undo(in.id())), "ALREADY_EMPTY");
        assertThat(as(RAW, () -> offloads.board()).get("today")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .anySatisfy(t -> assertThat(((TicketView) t).id()).isEqualTo(in.id()));
        assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");
        assertRule(() -> as(RAW, () -> offloads.refuse(in.id(), "Too late")), "TRUCK_LEFT");
    }

    @Test
    void aRefusedLoadLeavesTheGateLoadedWithNothingReceived() {
        Material m = material();
        String reg = reg("GZ");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, m.supplierName(), "Kweku", null)));
        TicketView in = as(OPERATOR, () -> tickets.manual(receiptAt("ENTRY", reg, m, "40000", null)));
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "HALF_WEIGHED");
        assertRule(() -> as(RAW, () -> offloads.refuse(in.id(), "  ")), "REQUIRED");
        assertRule(() -> as(OPERATOR, () -> offloads.refuse(in.id(), "Wet")), "FORBIDDEN");
        TicketView refused = as(RAW, () -> offloads.refuse(in.id(), "Wet and lumpy, not as ordered"));
        assertThat(refused.outcome()).isEqualTo("REFUSED");
        assertThat(refused.refusalReason()).isEqualTo("Wet and lumpy, not as ordered");
        assertThat(refused.refusedName()).isEqualTo("Akosua Boateng");
        assertThat(stage(in.id())).isEqualTo("REFUSED");
        // No empty weight and no offload once refused; the gate lets it out with its load.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, "15000"))), "LOAD_REFUSED");
        assertRule(() -> as(RAW, () -> offloads.offload(in.id(), "LIMESTONE", null)), "LOAD_REFUSED");
        // Undone and refused again: a mistake is put right while the truck is still here.
        assertThat(as(RAW, () -> offloads.undo(in.id())).outcome()).isEqualTo("RECORDED");
        as(RAW, () -> offloads.refuse(in.id(), "Wet and lumpy, not as ordered"));
        Gate.PassView view = gate.get(pass.id());
        assertThat(view.mayExit()).isTrue();
        assertThat(view.exitReason()).contains("refused");
        assertThat(view.ticketStatus()).isEqualTo("REFUSED");
        assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before);
        assertThat(jdbc.sql("SELECT count(*) FROM payables.goods_received WHERE ticket_no = :t").param("t", in.ticketNo()).query(Long.class).single()).isZero();
        assertRule(() -> as(RAW, () -> offloads.undo(in.id())), "TRUCK_LEFT");
    }

    @Test
    void aScaleWeighingEmptyBeforeTheWarehouseConfirmsWaitsForItBeforeTheLoadIsStock() {
        Material m = material();
        String reg = reg("GY");
        BigDecimal before = inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS);
        Gate.PassView pass = as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, m.supplierName(), "Kweku", null)));
        String no = scaleNo();
        TicketView in = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", new BigDecimal("40000"), null, "PENDING", null,
                m.supplierCode(), m.itemCode(), null, "WB-66", new BigDecimal("25000"), null, "Kweku", null, null, "Tsopoli", null)));
        // The scale weighs what is on it: the weight is kept, but the load isn't stock until the warehouse says it is in a bay.
        TicketView early = as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", null, new BigDecimal("15000"), "EXITED",
                null, null, null, null, null, null, null, null, null, null, "Tsopoli", null)));
        assertThat(early.tareKg()).isEqualByComparingTo("15000");
        assertThat(early.outcome()).isEqualTo("RECORDED");
        assertThat(early.outcomeNote()).contains("before the warehouse confirmed");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before);
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "TICKET_NOT_CLEARED");
        assertRule(() -> as(RAW, () -> offloads.refuse(in.id(), "Wrong stone")), "ALREADY_EMPTY");
        assertThat(as(RAW, () -> offloads.offload(in.id(), "OTHER", null)).outcome()).isEqualTo("RECEIVED");
        assertThat(inventory.balance(m.itemId(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo(before.add(new BigDecimal("25")));
        assertThat(as(GATE, () -> gate.exit(pass.id(), null)).status()).isEqualTo("LEFT");
    }

    /** Where the bridges board says a truck weighed once is now. */
    @SuppressWarnings("unchecked")
    private String stage(UUID ticketId) {
        return ((List<Map<String, Object>>) as(OPERATOR, () -> bridges.board()).get("toWeighOut")).stream()
                .filter(w -> ((TicketView) w.get("ticket")).id().equals(ticketId)).map(w -> (String) w.get("stage")).findFirst().orElse(null);
    }

    @Test
    void oneWeighingByHandCompletesTheVisitsTicketAndBringsItToReview() {
        // The entry bridge is down: its empty weight by hand; the exit bridge's scale completes that ticket.
        CustomerView c = distributor();
        String reg = reg("GM");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(GATE, () -> gate.admitCement(slip.token()));
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg, "DISPATCH", "45000", null, slip.slipNo()))), "NO_EMPTY_WEIGHT");
        ManualEntry empty = byHand("ENTRY", reg, "DISPATCH", null, "15000", slip.slipNo());
        TicketView in = as(OPERATOR, () -> tickets.manual(empty));
        assertThat(in.source()).isEqualTo("MANUAL");
        assertThat(in.tareSource()).isEqualTo("MANUAL");
        assertThat(in.tareBridge()).isEqualTo("ENTRY");
        assertThat(in.grossKg()).isNull();
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        assertThat(as(OPERATOR, () -> tickets.manual(empty)).id()).as("queued offline and sent again").isEqualTo(in.id());
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("ENTRY", reg, "DISPATCH", null, "15100", slip.slipNo()))), "ALREADY_WEIGHED");
        assertRule(() -> as(OPERATOR, () -> tickets.manual(bothWeights(reg, slip.slipNo()))), "ONE_WEIGHING");
        as(PACKING, () -> bay.confirm(slip.id(), null));
        TicketView out = bridge("EXIT", scaleNo(), reg, "DISPATCH", "45000", null, "Exit");
        assertThat(out.id()).isEqualTo(in.id());
        assertThat(out.grossSource()).isEqualTo("SCALE");
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        assertThat(out.reviewStatus()).isEqualTo("PENDING"); // the weighing by hand waits for the supervisor, without holding the truck

        // The exit bridge is down: the software's empty weight, then the loaded weight by hand on the same ticket.
        String reg2 = reg("GN");
        Sales.OrderView o2 = confirmedOrder(c, reg2);
        Sales.SlipView slip2 = loading.forOrder(o2.id()).get(0);
        as(GATE, () -> gate.admitCement(slip2.token()));
        TicketView scaleIn = bridge("ENTRY", scaleNo(), reg2, "DISPATCH", null, "15000", "Entry");
        assertThat(scaleIn.reviewStatus()).isNull();
        as(PACKING, () -> bay.confirm(slip2.id(), null));
        // A loaded weight by hand is never below the empty one; within the tolerance of the expected it needs no reason.
        assertRule(() -> as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg2, "DISPATCH", "14000", null, slip2.slipNo()))), "GROSS_NOT_ABOVE_TARE");
        TicketView byHand = as(OPERATOR, () -> tickets.manual(byHand("EXIT", reg2, "DISPATCH", "45080", null, slip2.slipNo())));
        assertThat(byHand.expectedGrossKg()).isEqualByComparingTo("45000");
        assertThat(byHand.grossDifferenceKg()).isEqualByComparingTo("80");
        assertThat(byHand.grossReason()).isNull();
        assertThat(byHand.netKg()).isEqualByComparingTo("30080");
        assertThat(byHand.id()).isEqualTo(scaleIn.id());
        assertThat(byHand.source()).isEqualTo("SCALE");
        assertThat(byHand.grossSource()).isEqualTo("MANUAL");
        assertThat(byHand.grossBridge()).isEqualTo("EXIT");
        assertThat(byHand.operatorName()).as("who logged the weight by hand, for the review").isNotEqualTo(scaleIn.operatorName()).isNotNull();
        assertThat(byHand.grossBy()).isEqualTo(byHand.operatorName());
        assertThat(byHand.tareBy()).isEqualTo(scaleIn.tareBy());
        assertThat(byHand.reason()).isEqualTo("Scale down");
        // The truck leaves; the typed weight waits on the supervisor's review list.
        assertThat(byHand.reviewStatus()).isEqualTo("PENDING");
        assertThat(byHand.reviewedName()).isNull();
        assertThat(byHand.outcome()).isEqualTo("DISPATCHED");
        assertThat(as(SUPERVISOR, () -> tickets.list(new Tickets.Filter(null, null, "MANUAL", null, "PENDING", null, null, null))))
                .anyMatch(t -> t.id().equals(scaleIn.id()));
        as(SUPERVISOR, () -> tickets.review(new Tickets.Review(List.of(scaleIn.id()), "APPROVED", null)));
        assertThat(tickets.get(scaleIn.id())).satisfies(t -> {
            assertThat(t.reviewStatus()).isEqualTo("APPROVED");
            assertThat(t.reviewedName()).isNotNull().isNotEqualTo("Approved automatically");
        });
        assertThat(as(SUPERVISOR, () -> tickets.list(new Tickets.Filter(null, null, "MANUAL", null, "PENDING", null, null, null))))
                .noneMatch(t -> t.id().equals(scaleIn.id()));
    }

    @Test
    void anEmptyWeightFarFromTheTrucksUsualOneIsNotedNeverBlocked() {
        CustomerView c = distributor();
        String reg = reg("GU");
        scaleReceipt(scaleNo(), reg, "40000", "14000");
        scaleReceipt(scaleNo(), reg, "40000", "14100");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        TicketView in = bridge("ENTRY", scaleNo(), reg, "DISPATCH", null, "15600", "Entry");
        assertThat(in.usualTareKg()).isEqualByComparingTo("14050");
        assertThat(in.tareNote()).contains("1,550 kg heavier than usual").contains("check nothing extra is on board");
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        assertThat(gate.get(pass.id()).tareNote()).isEqualTo(in.tareNote());
        assertThat((Object) tickets.truck(reg).get("usualTare")).isNotNull();
    }

    @Test
    void aTruckWeighedInWithoutAGateEntryIsFlaggedAndTheGateRecordsItLate() {
        CustomerView c = distributor();
        String reg = reg("GL");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String no = scaleNo();
        TicketView in = bridge("ENTRY", no, reg, "DISPATCH", null, "15000", "Entry");
        assertThat(in.gatePassId()).isNull();
        assertThat(in.gateNote()).contains("No gate entry").contains(reg);
        assertThat(gate.unrecorded()).anyMatch(r -> in.id().equals(r.get("id")));
        Map<String, Object> check = as(GATE, () -> gate.check(slip.token()));
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck) check.get("gate")).mayEnter()).isTrue();
        assertThat(((Gate.LateEntry) check.get("late")).ticketNo()).isEqualTo(no);
        // By its plate too: the slip it was weighed in on comes up, for the gate to record late.
        Map<String, Object> byPlate = as(GATE, () -> gate.vehicle(reg, null));
        assertThat(((com.pms.finance.sales.LoadingApi.Slip) byPlate.get("slip")).slipNo()).isEqualTo(slip.slipNo());
        assertThat(((Gate.LateEntry) byPlate.get("late")).ticketNo()).isEqualTo(no);
        assertThat(as(GATE, () -> gate.searchSlips(slip.slipNo()))).first().satisfies(m -> {
            assertThat(m.late()).isTrue();
            assertThat(m.ready()).isTrue();
        });
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        assertThat(pass.note()).contains("Recorded late");
        assertThat(pass.ticketNo()).isEqualTo(no);
        assertThat(tickets.get(in.id())).satisfies(t -> {
            assertThat(t.gatePassId()).isEqualTo(pass.id());
            assertThat(t.gateNote()).isNull();
        });
        assertThat(gate.unrecorded()).noneMatch(r -> in.id().equals(r.get("id")));
        assertRule(() -> as(GATE, () -> gate.admitCement(slip.token())), "ALREADY_IN");
        as(PACKING, () -> bay.confirm(slip.id(), null));
        assertThat(bridge("EXIT", scaleNo(), reg, "DISPATCH", "45000", null, "Exit").outcome()).isEqualTo("DISPATCHED");
        as(OPERATOR, () -> waybills.pdf(in.id()));
        assertThat(as(GATE, () -> gate.exit(pass.id(), "WB-" + no)).status()).isEqualTo("LEFT");
    }

    @Test
    void anExitWeightNotAboveTheEmptyOneIsKeptApartAndTheTruckStays() {
        CustomerView c = distributor();
        String reg = reg("GX");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        Gate.PassView pass = as(GATE, () -> gate.admitCement(slip.token()));
        TicketView in = bridge("ENTRY", scaleNo(), reg, "DISPATCH", null, "15000", "Entry");
        TicketView odd = bridge("EXIT", scaleNo(), reg, "DISPATCH", "14000", null, "Exit");
        assertThat(odd.id()).isNotEqualTo(in.id());
        assertThat(odd.outcome()).isEqualTo("RECORDED");
        assertThat(odd.outcomeNote()).contains("Not joined to " + in.ticketNo());
        assertThat(tickets.get(in.id()).grossKg()).isNull();
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");
        assertRule(() -> as(GATE, () -> gate.exit(pass.id(), null)), "NOT_DISPATCHED");
    }

    /* ================================================================ gate audit regressions */

    @Test
    void gateAcceptsThePrintedQrAndSerializesDuplicateVehicleEntries() {
        CustomerView c=distributor(); String reg=reg("QA");
        Sales.OrderView order=confirmedOrder(c,reg);
        Sales.SlipView slip=loading.forOrder(order.id()).getFirst();
        String qr="https://plant.example/verify/"+slip.token()+"?source=driver";
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck)as(GATE,()->gate.check(qr)).get("gate")).mayEnter()).isTrue();
        // Arrival clearance's dropdown: the scanned QR puts its slip first, and part of the number finds it, ready to come in.
        assertThat(as(GATE,()->gate.searchSlips(qr))).first().satisfies(m->{
            assertThat(m.slip().slipNo()).isEqualTo(slip.slipNo()); assertThat(m.ready()).isTrue(); assertThat(m.cleared()).isTrue(); assertThat(m.pass()).isNull();
        });
        assertThat(as(GATE,()->gate.searchSlips(slip.slipNo().substring(slip.slipNo().length()-6)))).anySatisfy(m->assertThat(m.slip().id()).isEqualTo(slip.id()));
        Gate.PassView pass=as(GATE,()->gate.admitCement(qr));
        assertThat(pass.vehicleReg()).isEqualTo(reg); assertThat(pass.mayExit()).isFalse();
        // Once in, the dropdown shows the truck inside on its pass instead of offering it again.
        assertThat(as(GATE,()->gate.searchSlips(slip.slipNo()))).first().satisfies(m->{
            assertThat(m.ready()).isFalse(); assertThat(m.pass()).isNotNull(); assertThat(m.pass().passNo()).isEqualTo(pass.passNo());
            assertThat(m.pass().status()).isEqualTo("ON_SITE"); assertThat(m.pass().exitReason()).isNotBlank();
        });
        assertRule(()->as(GATE,()->gate.admitCement(slip.slipNo().toLowerCase())),"ALREADY_IN");
        assertRule(()->as(GATE,()->gate.admitOther(new Gate.OtherEntry("OTHER",reg,"Visitor","Driver","Repairs"))),"CEMENT_TRUCK");
        assertRule(()->as(SUPERVISOR,()->gate.admitOther(new Gate.OtherEntry("OTHER",reg("QB"),null,null,"Visitor"))),"FORBIDDEN");
    }

    @Test
    void completedButUnmatchedSupplierTicketsNeverClearTheGate() {
        Material m=material(); String reg=reg("QC");
        Gate.PassView pass=as(GATE,()->gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY",reg,m.supplierName(),"Driver",null)));
        assertRule(()->as(GATE,()->gate.exit(pass.id(),null)),"WEIGHING_REQUIRED");
        TicketView unmatched=scaleReceipt(scaleNo(),reg,"40000","15000");
        assertThat(unmatched.outcome()).isEqualTo("UNMATCHED");
        assertThat(gate.get(pass.id()).mayExit()).isFalse();
        assertRule(()->as(GATE,()->gate.exit(pass.id(),null)),"TICKET_NOT_CLEARED");
        as(OPERATOR,()->tickets.match(unmatched.id(),new Tickets.Match(null,m.supplierId(),m.itemCode())));
        assertThat(gate.get(pass.id()).mayExit()).as("matched, but the warehouse hasn't confirmed the offload").isFalse();
        offloaded(unmatched);
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        assertThat(as(GATE,()->gate.exit(pass.id(),null)).status()).isEqualTo("LEFT");
    }

    @Test
    void anotherVisitsReceiptCannotBeReusedWhenTheTruckReturnsQuickly() {
        Material m=material(); String reg=reg("QD"); OffsetDateTime now=OffsetDateTime.now();
        UUID old=historicPass(reg,"SUPPLIER_DELIVERY",now.minusMinutes(5),now.minusMinutes(1));
        as(SOFTWARE,()->tickets.ingest(new ScaleTicket(scaleNo(),now.minusMinutes(2),reg,"RECEIPT",new BigDecimal("40000"),new BigDecimal("15000"),"EXITED",null,
            m.supplierCode(),m.itemCode(),null,"OLD-WB",null,null,"Driver",null,null,"Tsopoli",null)));
        Gate.PassView fresh=as(GATE,()->gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY",reg,m.supplierName(),"Driver",null)));
        assertThat(fresh.ticketNo()).isNull(); assertThat(fresh.mayExit()).isFalse();
        assertRule(()->as(GATE,()->gate.exit(fresh.id(),null)),"WEIGHING_REQUIRED");
        assertThat(gate.get(old).status()).isEqualTo("LEFT");
    }

    @Test
    void aSupervisorRejectedReceiptCannotClearAVisit() {
        Material m=material();String reg=reg("QE");
        Gate.PassView pass=as(GATE,()->gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY",reg,m.supplierName(),"Driver",null)));
        TicketView receipt=receivedByHand(reg,m,"40000","15000");
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        as(SUPERVISOR,()->tickets.review(new Tickets.Review(List.of(receipt.id()),"REJECTED","Wrong material")));
        assertThat(gate.exitCheck(pass.id()).mayExit()).isFalse();
        assertRule(()->as(GATE,()->gate.exit(pass.id(),null)),"TICKET_REJECTED");
    }

    @Test
    void aCancelledUnloadedTruckCanLeaveEmptyAndItsPassCannotBeReused() {
        CustomerView c=distributor();String reg=reg("QF");
        Sales.OrderView order=confirmedOrder(c,reg);
        Sales.SlipView slip=loading.forOrder(order.id()).getFirst();
        Gate.PassView pass=as(GATE,()->gate.admitCement(slip.slipNo()));
        as(MANAGER,()->orders.cancel(order.id(),"Customer cancelled before weighing"));
        assertThat(gate.get(pass.id()).mayExit()).isTrue();
        assertThat(as(GATE,()->gate.exit(pass.id(),null)).status()).isEqualTo("LEFT");
        assertRule(()->as(GATE,()->gate.exit(pass.id(),null)),"ALREADY_LEFT");
        assertRule(()->as(GATE,()->gate.admitCement(slip.slipNo())),"ALREADY_IN");
    }

    @Test
    void aTruckAlreadyBeingWeighedCannotAcquireANewEntryOnThatSlip() {
        CustomerView c=distributor();String reg=reg("QG");Sales.OrderView order=confirmedOrder(c,reg);
        Sales.SlipView slip=loading.forOrder(order.id()).getFirst();
        // Weighed while inside on another gate pass, so not flagged as missing a gate entry: the slip is in use and admits nobody.
        historicPass(reg,"OTHER",OffsetDateTime.now().minusMinutes(5),null);
        String no=scaleNo();scale(no,reg,"DISPATCH",null,"15000",null);
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck)gate.check(slip.slipNo()).get("gate")).mayEnter()).isFalse();
        assertThat(gate.check(slip.slipNo())).doesNotContainKey("late");
        assertRule(()->as(GATE,()->gate.admitCement(slip.slipNo())),"SLIP_IN_USE");
        as(PACKING,()->bay.confirm(slip.id(),new BigDecimal("600")));
        scale(no,reg,"DISPATCH","55000",null,null);
        assertThat(loading.get(slip.id()).status()).isEqualTo("HELD");
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck)gate.check(slip.slipNo()).get("gate")).mayEnter()).isFalse();

        // Weighed coming in with no gate entry: the gate may record that same truck once, late, and never again.
        CustomerView c2=distributor();String reg2=reg("QH");Sales.OrderView order2=confirmedOrder(c2,reg2);
        Sales.SlipView slip2=loading.forOrder(order2.id()).getFirst();
        scale(scaleNo(),reg2,"DISPATCH",null,"15000",null);
        assertThat(gate.check(slip2.slipNo())).containsKey("late");
        Gate.PassView late=as(GATE,()->gate.admitCement(slip2.slipNo()));
        assertThat(late.vehicleReg()).isEqualTo(reg2);
        assertThat(((com.pms.finance.sales.LoadingApi.GateCheck)gate.check(slip2.slipNo()).get("gate")).mayEnter()).isFalse();
        assertRule(()->as(GATE,()->gate.admitCement(slip2.slipNo())),"ALREADY_IN");
    }

    @Test
    void gateHistoryIncludesAnOvernightDepartureOnTheDayItActuallyLeft() {
        String reg=reg("QH"); OffsetDateTime yesterday=today.minusDays(1).atTime(23,50).atOffset(java.time.ZoneOffset.UTC);
        UUID pass=historicPass(reg,"OTHER",yesterday,null);
        as(GATE,()->gate.exit(pass,"Visitor signed out"));
        assertThat(gate.day(today)).extracting(Gate.PassView::id).contains(pass);
        assertThat(gate.day(today.minusDays(1))).extracting(Gate.PassView::id).contains(pass);
        assertThat(gate.onSite()).extracting(Gate.PassView::id).doesNotContain(pass);
    }

    @Test
    void simultaneousEntriesForEquivalentPlatesProduceOnePassAndAClearRefusal() throws Exception {
        String reg=reg("QI");
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> enter=()->{
                try { as(GATE,()->gate.admitOther(new Gate.OtherEntry("OTHER",reg,null,"Driver","Visitor"))); return "ADMITTED"; }
                catch(BusinessRuleException e) {return e.code();}
            };
            var one=pool.submit(enter);var two=pool.submit(enter);
            assertThat(List.of(one.get(),two.get())).containsExactlyInAnyOrder("ADMITTED","ALREADY_ON_SITE");
        }
        assertThat(gate.onSite().stream().filter(p->p.vehicleReg().equals(reg))).hasSize(1);
    }

    @Test
    void aNewWeighingCannotRacePastTheGateExitDecision() throws Exception {
        String reg=reg("QJ");Gate.PassView pass=as(GATE,()->gate.admitOther(new Gate.OtherEntry("OTHER",reg,null,"Driver","Site visit")));
        var recorded=new java.util.concurrent.CountDownLatch(1);var commit=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var weighing=pool.submit(()->new TransactionTemplate(txm).execute(tx->{
                TicketView t=scale(scaleNo(),reg,"DISPATCH","45000","15000",null);
                recorded.countDown();
                try { if(!commit.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("Gate test did not release weighing"); }
                catch(InterruptedException e) {Thread.currentThread().interrupt();throw new RuntimeException(e);}
                return t;
            }));
            assertThat(recorded.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var exit=pool.submit(()->{
                try {as(GATE,()->gate.exit(pass.id(),null));return "LEFT";}
                catch(BusinessRuleException e) {return e.code();}
            });
            try {assertThatThrownBy(()->exit.get(200,java.util.concurrent.TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);}
            finally {commit.countDown();}
            assertThat(weighing.get().outcome()).isEqualTo("UNMATCHED");
            assertThat(exit.get()).isEqualTo("TICKET_NOT_CLEARED");
        } finally {commit.countDown();}
        assertThat(gate.get(pass.id()).status()).isEqualTo("ON_SITE");
    }

    /* ================================================================ two scale PCs */

    @Test
    void theEntryAndExitPcsNumberTheirOwnTicketsAndTheirWeighingsMeetOnOneVisit() {
        CustomerView c = distributor();
        String reg = reg("GT");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(GATE, () -> gate.admitCement(slip.token()));
        String no = scaleNo();

        // The entry PC sends the empty truck in Databridge's own field names; its bridge says the reading is the tare.
        com.pms.finance.weighbridge.internal.Scales.Intake in = as(ENTRY_PC, () -> scales.submit("entry", null,
                Map.of("TicketNo", no, "GhTruckNo", reg, "Operation", "CEMENT_DISPATCH", "Weight", 15000)));
        assertThat(in.created()).isTrue();
        assertThat(in.ticket().plantTicketNo()).isEqualTo("ENTRY-" + no);
        assertThat(in.ticket().ticket().tareKg()).isEqualByComparingTo("15000");
        assertThat(in.ticket().ticket().tareBridge()).isEqualTo("ENTRY");
        assertThat(in.ticket().ticket().slipNo()).isEqualTo(slip.slipNo());

        // The exit PC counts its own tickets: the same number is its own ticket, and its weighing completes the visit.
        as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600")));
        Map<String, Object> exit = Map.of("ticketNo", no, "vehicleReg", reg, "operation", "DISPATCH", "weight", 45000, "status", "Exited");
        com.pms.finance.weighbridge.internal.Scales.Intake out = as(EXIT_PC, () -> scales.submit("exit", null, exit));
        assertThat(out.created()).isTrue();
        assertThat(out.ticket().plantTicketNo()).isEqualTo("EXIT-" + no);
        TicketView visit = out.ticket().ticket();
        assertThat(visit.id()).isEqualTo(in.ticket().ticket().id());
        assertThat(visit.ticketNo()).isEqualTo("ENTRY-" + no);
        assertThat(visit.secondTicketNo()).isEqualTo("EXIT-" + no);
        assertThat(visit.grossBridge()).isEqualTo("EXIT");
        assertThat(visit.netKg()).isEqualByComparingTo("30000");
        assertThat(visit.outcome()).isEqualTo("DISPATCHED");
        assertThat(visit.status()).as("the exit PC said the truck exited").isEqualTo("EXITED");

        // Sent again, nothing changes; a different weight under the same number is refused.
        com.pms.finance.weighbridge.internal.Scales.Intake again = as(EXIT_PC, () -> scales.submit("exit", null, exit));
        assertThat(again.created()).isFalse();
        assertThat(again.ticket().ticket().version()).isEqualTo(visit.version());
        Map<String, Object> heavier = new java.util.HashMap<>(exit);
        heavier.put("weight", 45100);
        assertThatThrownBy(() -> as(EXIT_PC, () -> scales.submit("exit", null, heavier))).isInstanceOf(ConflictException.class);

        // Each PC reads its own back, and lists it for reconciliation.
        assertThat(as(EXIT_PC, () -> scales.ticket("exit", no)).ticket().id()).isEqualTo(visit.id());
        assertThat(as(ENTRY_PC, () -> scales.tickets("entry", 1, 10, null, null, no, "oldest")).count()).isEqualTo(1);
        assertThat(as(EXIT_PC, () -> scales.tickets("exit", 1, 10, null, null, reg, null)).data())
                .singleElement().satisfies(t -> assertThat(t.plantTicketNo()).isEqualTo("EXIT-" + no));
        assertThatThrownBy(() -> as(OPERATOR, () -> scales.ticket("exit", no)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        // Neither PC can send as the other.
        assertThatThrownBy(() -> as(ENTRY_PC, () -> scales.submit("exit", null, exit)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    private UUID historicPass(String reg,String purpose,OffsetDateTime entered,OffsetDateTime exited) {
        UUID id=Ids.newId();
        jdbc.sql("""
            INSERT INTO weighbridge.gate_passes(id,pass_no,purpose,vehicle_reg,status,entered_at,entered_by,entered_name,exited_at,exited_by,exited_name)
            VALUES(:id,:no,:purpose,:reg,:status,:entered,'test-gate','Test gate',:exited,:by,:name)
            """).param("id",id).param("no","GP-AUDIT-"+Ids.newToken()).param("purpose",purpose).param("reg",reg)
            .param("status",exited==null?"ON_SITE":"LEFT").param("entered",entered).param("exited",exited)
            .param("by",exited==null?null:"test-gate").param("name",exited==null?null:"Test gate").update();
        return id;
    }

    /* ================================================================ helpers */

    @Test
    void theWarehouseMarksATruckLoadedWithAPhotoOfTheLoadedTruck() throws Exception {
        CustomerView c = distributor();
        String reg = reg("GP");
        Sales.OrderView o = confirmedOrder(c, reg);
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(GATE, () -> gate.admitCement(slip.token()));
        scale(scaleNo(), reg, "DISPATCH", null, "15000", null);
        String loaded = "/api/v1/operations/loading-bay/slips/" + slip.id() + "/loaded";
        String photoPath = "/api/v1/operations/inventory/loading/slips/" + slip.id() + "/photo";

        mvc.perform(post(loaded).with(packing()).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"bags\":600}"))
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("PHOTO_REQUIRED"));
        assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600"), "data:image/jpeg;base64,"
                + java.util.Base64.getEncoder().encodeToString("%PDF-1.4 not a photo".getBytes()))), "FILE_TYPE");
        assertRule(() -> as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("600"), "https://example.com/truck.jpg")), "BAD_PHOTO");
        assertThat(loading.get(slip.id()).status()).isEqualTo("WEIGHED_IN");
        mvc.perform(get(photoPath).with(packing())).andExpect(status().isNotFound());

        byte[] jpeg = jpeg();
        String photo = "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg);
        mvc.perform(post(loaded).with(packing()).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"bags\":600,\"photo\":\"" + photo + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOADED"));
        byte[] shown = mvc.perform(get(photoPath).with(packing())).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"loaded-" + slip.slipNo() + ".jpg\""))
                .andExpect(header().string("Cache-Control", "private, no-store")).andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(shown).isEqualTo(jpeg);
        mvc.perform(get(photoPath).with(portalUser(c))).andExpect(status().isForbidden());
        assertThat(as(PACKING, () -> warehouse.board(today)).cement()).filteredOn(l -> l.slip().id().equals(slip.id())).singleElement()
                .satisfies(l -> {
                    assertThat(l.photoBy()).isEqualTo("Esi Mensah");
                    assertThat(l.photoAt()).isNotNull();
                });

        assertThat(as(PACKING, () -> bay.confirm(slip.id(), new BigDecimal("599"), null)).bagsLoaded()).isEqualByComparingTo("599");
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.loading_photos WHERE slip_id = :s").param("s", slip.id()).query(Long.class).single())
                .isEqualTo(1);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM inventory.loading_photos WHERE slip_id = :s").param("s", slip.id()).update())
                .hasMessageContaining("never changed or deleted");
    }

    private static byte[] jpeg() {
        try (java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(8, 6, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor packing() {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(j -> j.subject("t-packing").claim("preferred_username", "t-packing").claim("name", "Esi Mensah")
                        .claim("realm_access", Map.of("roles", List.of(Roles.FINISHED_GOODS_OFFICER))))
                .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("PERM_FINISHED_GOODS_MANAGE"));
    }

    private TicketView scale(String no, String reg, String operation, String gross, String tare, String slipRef) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, operation, gross == null ? null : new BigDecimal(gross),
                tare == null ? null : new BigDecimal(tare), gross != null ? "EXITED" : "PENDING", slipRef, null, null, null, null, null, null, null,
                null, null, "Tsopoli", null)));
    }

    private TicketView scaleAt(String no, String reg, OffsetDateTime at) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, at, reg, "RECEIPT", new BigDecimal("40000"), null, "PENDING", null, null, null,
                null, null, null, null, null, null, null, "Tsopoli", null)));
    }

    private TicketView bridge(String bridge, String no, String reg, String operation, String gross, String tare, String scaleName) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, operation, gross == null ? null : new BigDecimal(gross),
                tare == null ? null : new BigDecimal(tare), "PENDING", null, null, null, null, null, null, null, null, null, null, scaleName, "Yaw", bridge)));
    }

    /** The same weighing with why its loaded weight is off the expected one. */
    private static ManualEntry grossOff(ManualEntry e, String reason, String note) {
        return new ManualEntry(e.vehicleReg(), e.operation(), e.grossKg(), e.tareKg(), e.loadingSlipRef(), e.supplierId(), e.itemCode(), e.waybillNo(),
                e.waybillKg(), e.driverName(), e.driverPhone(), e.trailerNo(), e.reason(), e.supervisor(), e.photoBase64(), e.photoName(),
                e.correctsTicketNo(), e.duplicateAck(), e.clientRef(), e.capturedAt(), e.bridge(), reason, note);
    }

    /** One weighing logged by hand at a bridge while its scale is down. */
    private static ManualEntry byHand(String bridge, String reg, String operation, String gross, String tare, String slipRef) {
        return new ManualEntry(reg, operation, gross == null ? null : new BigDecimal(gross), tare == null ? null : new BigDecimal(tare), slipRef, null, null,
                null, null, "Kofi Asante", null, null, "Scale down", "Akosua Darko", null, null, null, null, "t-" + Ids.newId(), null, bridge);
    }

    private TicketView scaleReceipt(String no, String reg, String gross, String tare) {
        return as(SOFTWARE, () -> tickets.ingest(new ScaleTicket(no, null, reg, "RECEIPT", gross == null ? null : new BigDecimal(gross),
                tare == null ? null : new BigDecimal(tare), "PENDING", null, null, null, null, null, null, null, null, null, null, "Tsopoli", null)));
    }

    /** A cement truck's empty weight by hand at the entry bridge. */
    private static ManualEntry dispatch(String reg, String slipRef, String reason, String supervisor, String photo) {
        return new ManualEntry(reg, "DISPATCH", null, new BigDecimal("15000"), slipRef, null, null, null, null, "Kofi Asante", null,
                null, reason, supervisor, photo, photo == null ? null : "camera.png", null, null, "t-" + Ids.newId(), null, "ENTRY");
    }

    /** Both weights in one entry, as older forms sent them: only a correction may. */
    private static ManualEntry bothWeights(String reg, String slipRef) {
        return new ManualEntry(reg, "DISPATCH", new BigDecimal("45000"), new BigDecimal("15000"), slipRef, null, null, null, null, "Kofi Asante", null,
                null, null, null, null, null, null, null, "t-" + Ids.newId(), null);
    }

    /** One weighing of a delivery by hand at a bridge. */
    private static ManualEntry receiptAt(String bridge, String reg, Material m, String gross, String tare) {
        return new ManualEntry(reg, "RECEIPT", gross == null ? null : new BigDecimal(gross), tare == null ? null : new BigDecimal(tare), null, m.supplierId(),
                m.itemCode(), "WB-1", new BigDecimal("25000"), "Kweku", null, null, null, null, null, null, null, null, "t-" + Ids.newId(), null, bridge);
    }

    /** A delivery logged by hand: loaded at the entry bridge, then empty at the exit once offloaded. */
    private TicketView receivedByHand(String reg, Material m, String gross, String tare) {
        TicketView loaded = as(OPERATOR, () -> tickets.manual(receiptAt("ENTRY", reg, m, gross, null)));
        offloaded(loaded);
        return as(OPERATOR, () -> tickets.manual(receiptAt("EXIT", reg, m, null, tare)));
    }

    /** The raw materials officer confirms the load is in its bay: the exit bridge may then weigh the truck empty. */
    private TicketView offloaded(TicketView t) {
        return as(RAW, () -> offloads.offload(t.id(), "CLINKER", null));
    }

    private static ManualEntry receipt(String reg, Material m, String gross, String tare, String corrects) {
        return new ManualEntry(reg, "RECEIPT", new BigDecimal(gross), new BigDecimal(tare), null, m.supplierId(), m.itemCode(), "WB-1",
                new BigDecimal("25000"), "Kweku", null, null, "Weighbridge software offline", null, null, null, corrects, null, "t-" + Ids.newId(), null);
    }

    record Material(UUID supplierId, String supplierCode, String supplierName, UUID itemId, String itemCode) {
    }

    private com.pms.finance.payables.internal.PayablesService.BillInput bill(Material m, String invoice, String grn, String tonnes) {
        return new com.pms.finance.payables.internal.PayablesService.BillInput(m.supplierId(), "INV-" + invoice, today, today.plusDays(30), null, null,
                null, null, List.of(new com.pms.finance.payables.internal.PayablesService.BillLine("Limestone", null, grn, m.itemCode(),
                new BigDecimal(tonnes), new BigDecimal("120"), "EXEMPT")));
    }

    private Material material() {
        String token = Ids.newToken().replaceAll("[^A-Za-z0-9]", "").toUpperCase().substring(0, 6);
        UUID supplier = Ids.newId();
        String name = "Test Quarry " + token;
        jdbc.sql("INSERT INTO payables.suppliers (id, code, name, category) VALUES (:id, :code, :name, 'RAW_MATERIAL')")
                .param("id", supplier).param("code", "TQ" + token).param("name", name).update();
        UUID item = Ids.newId();
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, :name, 'RAW_MATERIAL', 'TONNE')")
                .param("id", item).param("code", "TLIME-" + token).param("name", "Test limestone " + token).update();
        return new Material(supplier, "TQ" + token, name, item, "TLIME-" + token);
    }

    private UUID truck(String reg, String kind) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, roadworthy_until, insurance_until)
                VALUES (:id, :no, :reg, :kind, 32, :until, :until)
                """).param("id", id).param("no", "T-" + Ids.newToken().substring(0, 8)).param("reg", reg).param("kind", kind)
                .param("until", today.plusYears(1)).update();
        return id;
    }

    private UUID driver() {
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_until) VALUES (:id, 'Kwabena Osei', '+233244555666', :lic, :until)")
                .param("id", id).param("lic", "DL-" + Ids.newToken().substring(0, 8)).param("until", today.plusYears(2)).update();
        return id;
    }

    /** A one-truck order approved for today, its truck named. */
    private Sales.OrderView confirmedOrder(CustomerView c, String reg) {
        Sales.OrderView o = as(OFFICER, () -> orders.create(order(c, 600)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        as(owner(o), () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(slip.id(), null, reg, "Kofi Asante", "+233244000111"))));
        return orders.get(o.id());
    }

    private Sales.OrderInput order(CustomerView c, int bags) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(bags))), "PICKUP", null, today, null, null, true);
    }

    /** An account distributor the test sales officer looks after. */
    private CustomerView distributor() {
        CustomerView c = as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Weighbridge distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", OFFICER.id()).param("n", OFFICER.displayName()).update();
        return c;
    }

    private static String scaleNo() {
        return "TST" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
    }

    /** A registration no other test truck has: two letters, four digits, the year. */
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

    /** The order's distributor, on the portal: distributors name their own trucks. */
    private static CurrentUser owner(Sales.OrderView o) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-owner-" + o.customerId();
        return new CurrentUser(id, id, "Owner of " + o.customerName(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), o.customerId(),
                "finance-web", "1", false);
    }

    /** A distributor's owner signed in to the portal, through the real web layer. */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor portalUser(CustomerView c) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(j -> j.subject("portal-" + c.code()).claim("preferred_username", "portal-" + c.code())
                        .claim("customer_id", c.id().toString()).claim("realm_access", Map.of("roles", List.of(Roles.DISTRIBUTOR))))
                .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("PERM_PORTAL_SELF"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + Roles.DISTRIBUTOR));
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }

    /** Trucks leave only on an approved route: chosen for the trip and approved by someone else before the gate lets it out. */
    private void approvedRoute(UUID trip) {
        jdbc.sql("""
                INSERT INTO fleet.trip_routes (id, appointment_id, name, path, distance_km, duration_min, source, status, proposed_by,
                    proposed_name, decided_by, decided_name, decided_at)
                VALUES (:id, :a, 'Test route', CAST('[[5.784,0.098],[5.637,0.016]]' AS jsonb), 18.5, 35, 'DRAWN', 'APPROVED', 't-driver',
                    'Test driver', 't-opsupervisor', 'Test supervisor', now())
                """).param("id", Ids.newId()).param("a", trip).update();
    }

    private static void waitFor(BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("condition not met within 15 s");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
