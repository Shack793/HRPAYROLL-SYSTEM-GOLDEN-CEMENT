package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The distributor order flow against a real PostgreSQL: a portal order through the sales manager's
 * approval, credit, loading slips and the weighbridge to billing; officer orders and returns; a
 * prepaid order waiting for money; and the rules that keep it honest.
 */
@SpringBootTest
@ActiveProfiles("test")
class SalesFlowIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER, null);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER, null);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER, null);
    static final CurrentUser OTHER_OFFICER = person("t-salesofficer2", "Yaw Boateng", Roles.SALES_OFFICER, null);
    static final CurrentUser WEIGHBRIDGE = new CurrentUser("svc-weighbridge", "service-account-weighbridge", "Weighbridge", null,
            Set.of(), Set.of(), Set.of("finance.billable-events.write"), null, "weighbridge", "0", true);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired com.pms.finance.sales.internal.WeighbridgeTickets weighbridgeTickets;
    @Autowired com.pms.finance.sales.internal.SalesIntelligence intelligence;
    @Autowired com.pms.finance.sales.internal.PortalExperience experience;
    @Autowired com.pms.finance.sales.internal.DistributorService distributors;
    @Autowired LoadingService loading;
    @Autowired CreditControlApi credit;
    @Autowired ReceivablesApi receivables;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-SALES'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-SALES', 'Test sales prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void importedWeighbridgeTicketsAreDurableIdempotentAndLinkedExplicitly() {
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        Sales.OrderView order=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(order.id(),null));
        Sales.SlipView slip=loading.forOrder(order.id()).getFirst();
        String source="test-"+Ids.newToken().substring(0,8);
        String vehicle="WB"+Ids.newToken().substring(0,10);
        var empty=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("WEIGHED_IN",null,Map.of("movement_type","CEMENT_DISPATCH","TicketNo","WB-TEST-1","GhTruckNo",vehicle,"Tare","15000"));
        var receipt=as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,empty));
        assertThat(receipt.status()).isEqualTo("RECEIVED");
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-TEST-1")).status()).isEqualTo("UNMATCHED");
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,empty)).duplicate()).isTrue();
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
        as(MANAGER,()->weighbridgeTickets.link(source,"WB-TEST-1",slip.slipNo()));
        assertThat(as(MANAGER,()->weighbridgeTickets.processTicket(source,"WB-TEST-1")).status()).isEqualTo("WEIGHED_IN");
        var full=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("COMPLETED",null,Map.of("movement_type","CEMENT_DISPATCH","ticket_no","WB-TEST-1","gh_truck_no",vehicle,"tare","15000","gross","45000","net","30000"));
        as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,full));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-TEST-1")).status()).isEqualTo("AWAITING_LOADING");
        loading.loaded(slip.slipNo(),new LoadingService.Loaded(new BigDecimal("600"),1,null));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-TEST-1")).status()).isEqualTo("DISPATCHED");
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,full)).duplicate()).isTrue();
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-TEST-1")).status()).isEqualTo("DISPATCHED");
        assertRule(()->as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,empty)),"PHASE_REGRESSION");
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE order_ref=:o").param("o",order.orderNo()).query(Long.class).single()).isEqualTo(1);
        var gate=weighbridgeTickets.gateExit(source,"WB-TEST-1","WAYBILL-1");
        assertThat(weighbridgeTickets.gateExit(source,"WB-TEST-1","WAYBILL-1")).containsEntry("document_ref","WAYBILL-1");
        var correction=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("COMPLETED",slip.slipNo(),Map.of("movement_type","CEMENT_DISPATCH","ticket_no","WB-TEST-1","gh_truck_no",vehicle,"tare","15000","gross","46000","net","31000"));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,correction)).status()).isEqualTo("CORRECTION_REQUIRED");
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,correction)).duplicate()).isTrue();
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.get(source,"WB-TEST-1",true)).latestTicket()).containsEntry("gross","46000");
        var invalid=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("COMPLETED",null,Map.of("movement_type","CEMENT_DISPATCH","ticket_no","WB-BAD","gh_truck_no","GR 0000-26","tare","15000","gross","45000","net","40000"));
        as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,invalid));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-BAD")).status()).isEqualTo("INVALID");
        var manual=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("COMPLETED",null,Map.of("movement_type","CEMENT_DISPATCH","ticket_no","WB-MANUAL","gh_truck_no","GR 0000-26","tare","15000","gross","45000","is_manual",true,"review_status","Pending"));
        as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,manual));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-MANUAL")).status()).isEqualTo("REVIEW_REQUIRED");
        Sales.OrderView second=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(second.id(),null));
        Sales.SlipView secondSlip=loading.forOrder(second.id()).getFirst();
        loading.weighedIn(secondSlip.slipNo(),new LoadingService.WeighIn("OTHER"+vehicle,new BigDecimal("15000"),null,null));
        loading.loaded(secondSlip.slipNo(),new LoadingService.Loaded(new BigDecimal("600"),2,null));
        var held=new com.pms.finance.sales.internal.WeighbridgeTickets.Intake("COMPLETED",secondSlip.slipNo(),Map.of("movement_type","CEMENT_DISPATCH","ticket_no","WB-HELD","gh_truck_no","OTHER"+vehicle,"tare","15000","gross","45500","net","30500"));
        as(WEIGHBRIDGE,()->weighbridgeTickets.intake(source,held));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.processTicket(source,"WB-HELD")).status()).isEqualTo("HELD");
        assertRule(()->weighbridgeTickets.gateExit(source,"WB-HELD","EXIT"),"GATE_HOLD");
        as(MANAGER,()->loading.release(secondSlip.id(),"Packing verified the measured load"));
        assertThat(as(WEIGHBRIDGE,()->weighbridgeTickets.get(source,"WB-HELD",true)).currentSlipStatus()).isEqualTo("DISPATCHED");
        CurrentUser other=new CurrentUser("other","other","Other source",null,Set.of(),Set.of(),WEIGHBRIDGE.scopes(),null,"other-client","0",true);
        assertRule(()->as(other,()->weighbridgeTickets.intake(source,empty)),"SOURCE_OWNER");
    }

    @Test
    void salesIntelligenceScopesPortfoliosAndPersistsProspectsAndPrivateActions() {
        CustomerView mine=distributor("ACCOUNT"),other=distributor("ACCOUNT");
        assign(mine,OFFICER);assign(other,OTHER_OFFICER);
        as(OFFICER,()->orders.create(order(mine,600,true)));
        as(OTHER_OFFICER,()->orders.create(order(other,600,true)));
        Map<String,Object> officerHub=as(OFFICER,intelligence::hub);
        assertThat((List<Map<String,Object>>)officerHub.get("health")).anyMatch(r->mine.id().equals(r.get("id"))).noneMatch(r->other.id().equals(r.get("id")));
        assertThat((List<Map<String,Object>>)officerHub.get("actions")).anyMatch(r->mine.id().equals(r.get("customer_id"))).noneMatch(r->other.id().equals(r.get("customer_id")));
        assertThat((List<?>)as(MANAGER,intelligence::hub).get("health")).hasSizeGreaterThanOrEqualTo(2);
        var p=new com.pms.finance.sales.internal.SalesIntelligence.Prospect(null,"Prospect test","0240000000","QUALIFIED",new BigDecimal("120"),"Call buyer",tomorrow,null,mine.id());
        UUID prospect=as(OFFICER,()->intelligence.prospect(p));
        assertThat((List<Map<String,Object>>)as(OFFICER,intelligence::hub).get("prospects")).anyMatch(r->prospect.equals(r.get("id")));
        assertThat((List<Map<String,Object>>)as(OTHER_OFFICER,intelligence::hub).get("prospects")).noneMatch(r->prospect.equals(r.get("id")));
        assertRule(()->as(OTHER_OFFICER,()->intelligence.prospect(new com.pms.finance.sales.internal.SalesIntelligence.Prospect(prospect,"No access",null,"LOST",BigDecimal.ZERO,null,null,"Lost",null))),"PROSPECT");
        UUID coaching=as(MANAGER,()->intelligence.coach(new com.pms.finance.sales.internal.SalesIntelligence.Coaching(OFFICER.id(),"Review repeat purchases","Call top account",tomorrow)));
        assertThat((List<Map<String,Object>>)as(OFFICER,intelligence::hub).get("coaching")).anyMatch(r->coaching.equals(r.get("id")));
        assertThat((List<Map<String,Object>>)as(OTHER_OFFICER,intelligence::hub).get("coaching")).noneMatch(r->coaching.equals(r.get("id")));
        assertRule(()->as(OTHER_OFFICER,()->{intelligence.complete(coaching);return null;}),"COACHING");
        as(OFFICER,()->{intelligence.complete(coaching);intelligence.snapshot();return null;});
        assertThat((List<?>)as(OFFICER,intelligence::hub).get("history")).isNotEmpty();
        as(OFFICER,()->intelligence.preferences(Map.of("readIds",List.of("test-alert"))));
        assertThat((Map<String,Object>)as(OTHER_OFFICER,()->intelligence.preferences())).doesNotContainValue(List.of("test-alert"));
        assertRule(()->as(OFFICER,()->intelligence.preferences(Map.of("views",Map.of()))),"PREFERENCES");
        as(OFFICER,()->{try{return intelligence.field(mine.id(),"Visit agreed next load",tomorrow,5.6,-.1,null);}catch(java.io.IOException ex){throw new RuntimeException(ex);}});
        assertThat(as(OFFICER,()->intelligence.timeline(mine.id()))).anyMatch(row->"VISIT".equals(row.get("kind")));
        assertRule(()->as(OTHER_OFFICER,()->intelligence.timeline(mine.id())),"NOT_YOUR_DISTRIBUTOR");
    }

    @Test
    void portalExperiencePersistsPersonalPreferencesAndScopesRecordedFacts() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        CustomerView other = distributor("ACCOUNT");
        CurrentUser otherPortal = portalUser(other);
        Sales.OrderView mine = as(portal, () -> orders.create(order(c, 600, true)));
        Sales.OrderView theirs = as(otherPortal, () -> orders.create(order(other, 600, true)));
        as(MANAGER, () -> orders.approve(mine.id(), null));
        as(MANAGER, () -> orders.approve(theirs.id(), null));

        as(portal, () -> experience.preference("motion", false));
        as(portal, () -> experience.preference("templates", List.of(Map.of("name", "Weekly order", "orderId", mine.id().toString()))));
        Map<String,Object> saved = as(portal, experience::preferences);
        assertThat(saved).containsEntry("motion", false);
        assertThat((List<?>) saved.get("templates")).hasSize(1);
        assertThat(as(otherPortal, experience::preferences)).isEmpty();
        assertRule(() -> as(portal, () -> experience.preference("templates", List.of(Map.of("name", "Other account", "orderId", theirs.id().toString())))), "PREFERENCE");
        assertRule(() -> as(portal, () -> experience.preference("motion", "yes")), "PREFERENCE");
        assertRule(() -> as(portal, () -> experience.preference("preferredSite", Ids.newId().toString())), "PREFERENCE");
        assertThat(as(portal, experience::activity)).allMatch(e -> mine.id().equals(e.get("order_id")));
        assertThat(as(portal, experience::trucks)).hasSize(1).allMatch(t -> t.orderId().equals(mine.id()));
        assertThat(as(portal, () -> experience.productOrders("CEM-SALES-50"))).extracting(Sales.OrderView::id).containsExactly(mine.id());
        assertThat((List<?>) as(portal, experience::insights).get("products")).hasSize(1);
        assertThat(as(portal, () -> reads.list("SOLD", null, null, null, null, null, 0, 50)).items()).extracting(Sales.OrderView::id).containsExactly(mine.id());

        CurrentUser viewer = portalUser(c);
        jdbc.sql("INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access) VALUES (:u, :c, 'Viewer', 'experience@test.gh', 'VIEWER')")
                .param("u", viewer.id()).param("c", c.id()).update();
        assertRule(() -> as(viewer, () -> experience.preference("templates", List.of(Map.of("name", "No", "orderId", mine.id().toString())))), "PORTAL_ACCESS");
        as(viewer, () -> experience.preference("readIds", List.of("event-1")));
        assertThat(as(viewer, experience::preferences)).containsKey("readIds");
        assertThat(as(portal, experience::preferences)).doesNotContainKey("readIds");
    }

    @Test
    void portalHomeReadsOrdersAndKeepsDistributorAccountsSeparate() {
        CustomerView first = distributor("ACCOUNT");
        CustomerView second = distributor("ACCOUNT");
        CurrentUser portal = portalUser(first);
        Sales.OrderView mine = as(portal, () -> orders.create(order(first, 600, true)));
        as(portalUser(second), () -> orders.create(order(second, 600, true)));

        Map<String, Object> home = as(portal, reads::portalHome);
        assertThat(home).containsKeys("position", "access", "counts", "needsYou", "upcoming", "recent", "monthly");
        assertThat((List<Sales.OrderView>) home.get("upcoming")).extracting(Sales.OrderView::id).containsExactly(mine.id());
        assertThat((List<Sales.OrderView>) home.get("recent")).extracting(Sales.OrderView::id).containsExactly(mine.id());
        assertThat((List<?>) home.get("needsYou")).isEmpty();
    }

    @Test
    void portalOrderGoesFromApprovalThroughTheWeighbridgeToBilling() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);

        assertRule(() -> as(portal, () -> orders.create(order(c, 700, true))), "WHOLE_TRUCKLOADS");
        Sales.OrderView o = as(portal, () -> orders.create(order(c, 1200, true)));
        assertThat(o.status()).isEqualTo("SUBMITTED");
        assertThat(o.channel()).isEqualTo("PORTAL");
        assertThat(o.trucks()).isEqualTo(2);
        // 1,200 bags x 75.00 = 90,000.00 + 20% (NHIL, GETFund, VAT) = 108,000.00
        assertThat(o.total()).isEqualByComparingTo("108000.00");
        assertThat(o.priceValidUntil()).isEqualTo(LocalDate.now().plusDays(7));

        assertRule(() -> as(OFFICER, () -> orders.approve(o.id(), null)), "NOT_APPROVER");
        assertThat(as(MANAGER, () -> reads.queue()).stream().map(q -> q.order().id())).contains(o.id());

        OrderService.Decision d = as(MANAGER, () -> orders.approve(o.id(), new Sales.DecisionInput("Fine", null, 2)));
        assertThat(d.order().status()).isEqualTo("CONFIRMED");
        assertThat(d.order().reservationId()).isNotNull();
        assertThat(d.order().loadingPoint()).isEqualTo(2);
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("108000.00");

        List<Sales.SlipView> slips = loading.forOrder(o.id());
        assertThat(slips).hasSize(2).allMatch(s -> "ISSUED".equals(s.status()) && s.quantity().compareTo(new BigDecimal("600")) == 0);
        Sales.SlipView first = slips.get(0);
        Sales.SlipView second = slips.get(1);

        as(portal, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(first.id(), null, "gr 4521-22", "Kofi Asante", "+233244000111"))));
        assertRule(() -> as(WEIGHBRIDGE, () -> loading.weighedIn(first.slipNo(), new LoadingService.WeighIn("AS 1111-20", new BigDecimal("15000"), "WB-1", null))),
                "VEHICLE_MISMATCH");

        as(WEIGHBRIDGE, () -> loading.weighedIn(first.token(), new LoadingService.WeighIn("GR 4521-22", new BigDecimal("15000"), "WB-1", null)));
        assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");
        LoadingService.WeighOutResult out1 = as(WEIGHBRIDGE, () -> loading.weighedOut(first.slipNo(),
                new LoadingService.WeighOut(new BigDecimal("45000"), null, "WB-1", null)));
        assertThat(out1.held()).isFalse();
        assertThat(out1.slip().status()).isEqualTo("DISPATCHED");
        assertThat(as(WEIGHBRIDGE, () -> loading.weighedOut(first.slipNo(), new LoadingService.WeighOut(new BigDecimal("45000"), null, "WB-1", null))).held())
                .as("a repeated weigh-out answers with where the slip is").isFalse();

        // The second truck is 500 kg over: 1.7% against a 0.5% tolerance, so it is held for the sales manager.
        as(WEIGHBRIDGE, () -> loading.weighedIn(second.slipNo(), new LoadingService.WeighIn("GN 2020-19", new BigDecimal("15000"), "WB-2", null)));
        LoadingService.WeighOutResult out2 = as(WEIGHBRIDGE, () -> loading.weighedOut(second.slipNo(),
                new LoadingService.WeighOut(new BigDecimal("45500"), null, "WB-2", null)));
        assertThat(out2.held()).isTrue();
        assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");
        assertRule(() -> as(OFFICER, () -> loading.release(second.id(), "ok")), "NOT_APPROVER");
        as(MANAGER, () -> loading.release(second.id(), "Packing confirmed 600 bags; bags were wet"));

        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE order_ref = :o AND source_module = 'sales'")
                .param("o", o.orderNo()).query(Long.class).single()).isEqualTo(2);

        assertRule(() -> as(OFFICER, () -> orders.confirmReceipt(o.id())), "NOT_FOUND", true);
        as(portal, () -> orders.confirmReceipt(o.id()));
        assertThat(orders.get(o.id()).status()).isEqualTo("DELIVERED");
        Sales.ClaimView claim = as(portal, () -> distributors.raiseClaim(o.id(), new com.pms.finance.sales.internal.DistributorService.ClaimInput(first.id(), "BROKEN", BigDecimal.ONE, "One bag arrived broken")));
        byte[] evidence = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=");
        as(portal, () -> distributors.addClaimPhoto(claim.id(), "evidence.png", "image/png", evidence));
        assertThat(as(portal, () -> distributors.claimPhotos(claim.id()))).hasSize(1);
        assertThat(as(portal, () -> distributors.claims(null))).anyMatch(k -> k.id().equals(claim.id()) && k.status().equals("OPEN"));
        assertThat(as(portal, () -> reads.detail(o.id())).events()).extracting(Sales.EventView::kind)
                .contains("CREATED", "SUBMITTED", "APPROVED", "CONFIRMED", "LOADING", "TRUCK_HELD", "TRUCK_RELEASED", "DISPATCHED", "DELIVERED");
    }

    @Test
    void officersOrderOnlyForTheirDistributorsAndNobodyApprovesTheirOwnOrder() {
        CustomerView c = distributor("ACCOUNT");
        assign(c, OFFICER);

        assertRule(() -> as(OTHER_OFFICER, () -> orders.create(order(c, 600, true))), "NOT_YOUR_DISTRIBUTOR");
        Sales.OrderView o = as(OFFICER, () -> orders.create(order(c, 600, true)));
        assertThat(o.channel()).isEqualTo("OFFICER");
        assertThat(o.officerName()).isEqualTo("Efua Owusu");

        assertRule(() -> as(MANAGER, () -> orders.returnOrder(o.id(), "")), "NOTE_REQUIRED");
        Sales.OrderView back = as(MANAGER, () -> orders.returnOrder(o.id(), "Make it two trucks: they always take two"));
        assertThat(back.status()).isEqualTo("RETURNED");
        Sales.OrderView again = as(OFFICER, () -> orders.update(o.id(), order(c, 1200, true)));
        assertThat(again.status()).isEqualTo("SUBMITTED");
        assertThat(again.trucks()).isEqualTo(2);

        Sales.OrderView own = as(MANAGER, () -> orders.create(order(c, 600, true)));
        assertRule(() -> as(MANAGER, () -> orders.approve(own.id(), null)), "OWN_ORDER");

        Sales.OrderView rejected = as(MANAGER, () -> orders.reject(again.id(), "Duplicate of an order taken by phone"));
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertRule(() -> as(MANAGER, () -> orders.approve(again.id(), null)), "NOT_WAITING");
    }

    @Test
    void aPrepaidOrderWaitsForMoneyAndIsConfirmedWhenItArrives() {
        CustomerView c = distributor("PREPAID");
        CurrentUser portal = portalUser(c);
        assertRule(() -> as(portal, () -> orders.create(withPayment(order(c, 600, true), "CREDIT"))), "PAYMENT_METHOD");

        Sales.OrderView o = as(portal, () -> orders.create(order(c, 600, true)));
        assertThat(o.paymentMethod()).isEqualTo("WALLET");
        OrderService.Decision d = as(MANAGER, () -> orders.approve(o.id(), null));
        assertThat(d.order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(d.order().creditReasons()).contains("PAYMENT_REQUIRED");
        assertThat(loading.forOrder(o.id())).isEmpty();

        // 600 bags x 75.00 + 20% = 54,000.00. The money arrives; the order is confirmed without anyone pressing a button.
        as(FINANCE, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "MTN_MOMO", new BigDecimal("60000.00"), null,
                null, null, null, "MP-S-" + Ids.newToken().substring(0, 6), null, OffsetDateTime.now(), null, List.of(), null, null)));
        waitFor(() -> "CONFIRMED".equals(orders.get(o.id()).status()));
        assertThat(loading.forOrder(o.id())).hasSize(1);

        Sales.OrderView cancelled = as(portal, () -> orders.cancel(o.id(), "Plans changed"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
        assertThat(loading.forOrder(o.id())).allMatch(s -> "CANCELLED".equals(s.status()));
    }

    @Test
    void ordersStayInsideTheRules() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        assertRule(() -> as(portal, () -> orders.create(new Sales.OrderInput(null, List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))),
                "PICKUP", null, LocalDate.now().minusDays(1), null, null, true))), "DATE_OUT_OF_RANGE");
        assertRule(() -> as(portal, () -> orders.create(new Sales.OrderInput(null, List.of(new Sales.LineInput("NO-SUCH", new BigDecimal("600"))),
                "PICKUP", null, tomorrow, null, null, true))), "UNKNOWN_PRODUCT");
        assertRule(() -> as(portal, () -> orders.create(new Sales.OrderInput(null, List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))),
                "DELIVERY", null, tomorrow, null, null, true))), "SITE_REQUIRED");

        // A viewer at the distributor sees orders but can't place them.
        CurrentUser viewer = portalUser(c);
        jdbc.sql("INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access) VALUES (:u, :c, 'Viewer', 'v@test.gh', 'VIEWER')")
                .param("u", viewer.id()).param("c", c.id()).update();
        assertRule(() -> as(viewer, () -> orders.create(order(c, 600, true))), "PORTAL_ACCESS");

        // Another distributor's order is invisible.
        CustomerView other = distributor("ACCOUNT");
        Sales.OrderView theirs = as(portalUser(other), () -> orders.create(order(other, 600, false)));
        assertRule(() -> as(portal, () -> reads.detail(theirs.id())), "NOT_FOUND", true);
        assertThat(as(portal, () -> reads.list(null, null, null, null, null, null, 0, 50)).items())
                .noneMatch(x -> x.id().equals(theirs.id()));
    }

    /* ------------------------------------------------------------ helpers */

    private CustomerView distributor(String type) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Test distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, "ACCOUNT".equals(type) ? 30 : 0, "ACCOUNT".equals(type) ? new BigDecimal("1000000") : BigDecimal.ZERO,
                "PER_DELIVERY", priceList, true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    private void assign(CustomerView c, CurrentUser officer) {
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", officer.id()).param("n", officer.displayName()).update();
    }

    private Sales.OrderInput order(CustomerView c, int bags, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                tomorrow, null, null, submit);
    }

    private static Sales.OrderInput withPayment(Sales.OrderInput in, String method) {
        return new Sales.OrderInput(in.customerId(), in.lines(), in.collection(), in.siteId(), in.requestedDate(), method, in.notes(), in.submit());
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-portal-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(),
                "finance-web", "1", false);
    }

    static CurrentUser person(String id, String name, String role, UUID customerId) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), customerId, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertRule(r, code, false);
    }

    /** {@code notFound}: the call must fail as "not found" (someone else's record is invisible, not forbidden). */
    private static void assertRule(Runnable r, String code, boolean notFound) {
        if (notFound) {
            assertThatThrownBy(r::run).isInstanceOf(com.pms.finance.platform.error.NotFoundException.class);
            return;
        }
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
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
