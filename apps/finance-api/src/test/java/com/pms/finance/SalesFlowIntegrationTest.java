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
import com.pms.finance.sales.internal.OrderChanges;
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
    @Autowired com.pms.finance.sales.internal.PortalSalesController portalController;
    @Autowired com.pms.finance.sales.internal.SalesIntelligence intelligence;
    @Autowired com.pms.finance.sales.internal.PortalExperience experience;
    @Autowired com.pms.finance.sales.internal.DistributorService distributors;
    @Autowired com.pms.finance.sales.internal.Complaints complaints;
    @Autowired LoadingService loading;
    @Autowired CreditControlApi credit;
    @Autowired com.pms.finance.billing.BillingApi billing;
    @Autowired ReceivablesApi receivables;
    @Autowired com.pms.finance.platform.settings.SettingsService settings;
    @Autowired com.pms.finance.sales.LoadingApi loadingApi;
    @Autowired com.pms.finance.sales.internal.SalesDashboards dashboards;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

    @org.junit.jupiter.api.AfterEach void restoreAutoApproval() {
        as(CurrentUser.system("Test cleanup"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
    }

    @Autowired com.pms.finance.platform.settings.SettingsService autoApproval;
    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Manager approval test"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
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

    @Autowired com.pms.finance.sales.internal.TeamOrders teamOrders;
    @Autowired com.pms.finance.sales.internal.DistributorWallet wallet;

    @Test
    @org.springframework.security.test.context.support.WithMockUser(authorities="PERM_PORTAL_SELF")
    void retailersNeverPlaceGoldenCementOrdersAndOwnersStillSeeTheirEarlierOnes() {
        CustomerView c=distributor("ACCOUNT"), other=distributor("ACCOUNT");
        CurrentUser owner=portalUser(c), buyer=portalUser(c), outsider=portalUser(other), viewer=portalUser(c);
        for(var person:List.of(buyer,viewer)) jdbc.sql("INSERT INTO sales.distributor_users(user_id,customer_id,name,email,access,invited_by) VALUES(:u,:c,:name,:email,:a,:by)")
                .param("u",person.id()).param("c",c.id()).param("name",person.displayName()).param("email",person.id()+"@test.invalid")
                .param("a",person.id().equals(buyer.id())?"BUYER":"VIEWER").param("by",owner.id()).update();
        // Retailers buy from the distributor's stock: placing a Golden Cement order is never theirs to do.
        assertRule(()->as(buyer,()->orders.create(order(c,600,false))),"RETAILERS_ORDER_FROM_STOCK");
        // One they placed before that still shows in the team's orders.
        var before=as(owner,()->orders.create(order(c,600,false)));
        jdbc.sql("UPDATE sales.orders SET created_by=:u, created_name=:n WHERE id=:id").param("u",buyer.id()).param("n",buyer.displayName())
                .param("id",before.id()).update();
        var draft=orders.get(before.id());
        assertThat(draft.customerId()).isEqualTo(c.id());
        assertThat(draft.createdBy()).isEqualTo(buyer.id());
        assertThat(((Number)((Map<?,?>)as(buyer,teamOrders::dashboard).get("mine")).get("total")).intValue()).isEqualTo(1);
        assertThat(((Number)((Map<?,?>)as(owner,teamOrders::dashboard).get("mine")).get("total")).intValue()).isEqualTo(0);
        assertThat(as(buyer,reads::portalHome).get("teamMember")).isEqualTo(true);
        assertThat(as(owner,reads::portalHome).get("teamMember")).isEqualTo(false);
        assertThat(as(owner,()->teamOrders.orders("ALL",null,null,0,12)).items()).extracting(Sales.OrderView::id).contains(draft.id());
        assertThat(as(viewer,()->teamOrders.orders("ALL",null,null,0,12)).items()).extracting(Sales.OrderView::id).doesNotContain(draft.id());
        assertThat(as(outsider,()->teamOrders.orders("ALL",buyer.id(),null,0,12)).items()).isEmpty();
        as(owner,()->orders.submit(draft.id()));
        // retailers see only their own orders, sent or not
        assertThat(as(viewer,()->teamOrders.orders("ALL",null,null,0,12)).items()).extracting(Sales.OrderView::id).doesNotContain(draft.id());
        assertRule(()->as(viewer,()->orders.create(order(c,600,true))),"PORTAL_ACCESS");
        as(owner,()->orders.cancel(draft.id(),"Owner cancelled team order"));
        assertThat(orders.get(draft.id()).status()).isEqualTo("CANCELLED");
        assertThat(as(MANAGER,()->distributors.distributor(c.id()))).containsKey("lastMonthToDateTonnes");
        assertThat((List<?>)as(MANAGER,()->distributors.distributor(c.id())).get("stages")).singleElement()
                .satisfies(s->{assertThat(((Map<?,?>)s).get("status")).isEqualTo("CANCELLED");assertThat(((Number)((Map<?,?>)s).get("orders")).intValue()).isEqualTo(1);});
        assertThat(((Number)as(owner,teamOrders::overview).get("total")).intValue()).isEqualTo(1);
        assertThat((List<?>)as(MANAGER,()->reads.statusSummary("ALL")).get("byStatus")).anySatisfy(r->assertThat(((Map<?,?>)r).get("status")).isEqualTo("CANCELLED"));
        assertThat(as(MANAGER,()->distributors.distributors(c.code(),"ALL"))).singleElement()
                .satisfies(r->assertThat(r).containsKeys("month_tonnes","last_month_tonnes","last_month_to_date_tonnes"));
        assertThat(as(owner,()->teamOrders.orders("ALL","ME",null,0,12)).items()).isEmpty();
    }

    @Test
    void fullPaymentStartsOneFortyEightHourWindowAndExpiryKeepsMoneyAvailable() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(o.id(),null));
        verifyPaid(tellPaid(portal,o,"54000","HALF-"+Ids.newToken()),"27000");
        assertThat(orders.get(o.id()).pickupDeadline()).isNull();
        verifyPaid(tellPaid(portal,o,"27000","REST-"+Ids.newToken()),"27000");
        var paid=orders.get(o.id());
        // The truck has 48 hours from its collection day, or from full payment if that came later.
        OffsetDateTime dayStart=tomorrow.atStartOfDay(java.time.ZoneId.of("Africa/Accra")).toOffsetDateTime();
        OffsetDateTime from=paid.fullyPaidAt().isAfter(dayStart)?paid.fullyPaidAt():dayStart;
        assertThat(paid.pickupDeadline()).isCloseTo(from.plusHours(48),org.assertj.core.api.Assertions.within(1,java.time.temporal.ChronoUnit.SECONDS));
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("54000");
        jdbc.sql("UPDATE sales.orders SET pickup_deadline=now()-interval '1 second' WHERE id=:id").param("id",o.id()).update();
        as(MANAGER,()->orders.expirePickup(o.id()));
        assertThat(orders.get(o.id()).status()).isEqualTo("CANCELLED");
        assertThat(orders.get(o.id()).pickupExpiredAt()).isNotNull();
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("54000");
        var replacement=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(replacement.id(),null));
        // The freed money pays a new bank transfer order once the distributor chooses Pay from wallet.
        assertThat(orders.get(replacement.id()).status()).isEqualTo("CREDIT_HOLD");
        assertThat(as(portal,()->orders.payFromWallet(replacement.id())).status()).isEqualTo("CONFIRMED");
    }

    @Test
    void aDeliveryThatNamesNoOrderLeavesTheWalletMoneyHeldForAnOrderAlone() throws InterruptedException {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(o.id(),null));
        verifyPaid(tellPaid(portal,o,"54000","WALLET-"+Ids.newToken()),"54000");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("54000");
        // Something else is billed to the distributor with no order named: it doesn't take the order's money.
        String ref="DN-NO-ORDER-"+Ids.newToken();
        as(OFFICER,()->billing.ingest(new com.pms.finance.billing.BillableEvent(new com.pms.finance.billing.BillableEvent.Source("inventory","DELIVERY_NOTE",ref),
                java.time.OffsetDateTime.now(),c.id().toString(),null,List.of(new com.pms.finance.billing.BillableEvent.DeliveryLine("CEM-SALES-50",BigDecimal.valueOf(100),"BAG",null,null)),null,Map.of())));
        // Wait for credit control and for the wallet, which pays a prepaid invoice the moment it is issued: checking before the
        // wallet had run let this pass by luck while the wallet still spent the order's money.
        long until=System.currentTimeMillis()+15_000;
        while(jdbc.sql("SELECT count(*) FROM event_publication WHERE listener_id LIKE '%onDeliveries%' AND serialized_event LIKE :r AND completion_date IS NOT NULL")
                .param("r","%"+ref+"%").query(Long.class).single()==0
                || jdbc.sql("SELECT count(*) FROM event_publication WHERE listener_id LIKE '%WalletService.onInvoiceIssued%' AND serialized_event LIKE :c AND completion_date IS NOT NULL")
                .param("c","%"+c.id()+"%").query(Long.class).single()==0
                || jdbc.sql("SELECT count(*) FROM event_publication WHERE serialized_event LIKE :c AND completion_date IS NULL")
                .param("c","%"+c.id()+"%").query(Long.class).single()>0){
            assertThat(System.currentTimeMillis()).as("the delivery reached credit control and the wallet").isLessThan(until);
            Thread.sleep(100);
        }
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("54000");
        assertThat(receivables.depositBalance(c.id())).as("the order's money is still in the wallet").isEqualByComparingTo("54000");
        assertThat(loading.gate(loading.forOrder(o.id()).getFirst().slipNo()).payment().cleared()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void theWalletPaysAWaitingOrderWithMoneyBackFromAnExpiredOne() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        var first=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(first.id(),null));
        verifyPaid(tellPaid(portal,first,"54000","WALLET-"+Ids.newToken()),"54000");
        assertThat(orders.get(first.id()).status()).isEqualTo("CONFIRMED");
        // A second order while the money is held for the first: it waits, and the wallet has nothing free.
        var second=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(second.id(),null));
        assertThat(orders.get(second.id()).status()).isEqualTo("CREDIT_HOLD");
        assertThat(as(portal,()->reads.detail(second.id())).can().payFromWallet()).isFalse();
        assertRule(()->as(portal,()->orders.payFromWallet(second.id())),"WALLET_EMPTY");

        // The first order's collection time runs out: its money is free in the wallet again, and the history says so.
        jdbc.sql("UPDATE sales.orders SET pickup_deadline=now()-interval '1 second' WHERE id=:id").param("id",first.id()).update();
        as(MANAGER,()->orders.expirePickup(first.id()));
        Map<String,Object> before=as(portal,()->wallet.wallet());
        assertThat((BigDecimal)before.get("balance")).isEqualByComparingTo("54000");
        assertThat((BigDecimal)before.get("available")).isEqualByComparingTo("54000");
        assertThat((List<Map<String,Object>>)before.get("history"))
                .anySatisfy(h->{assertThat(h.get("kind")).isEqualTo("FREED");assertThat(h.get("orderNo")).isEqualTo(first.orderNo());})
                .anySatisfy(h->{assertThat(h.get("kind")).isEqualTo("PAID_IN");assertThat((BigDecimal)h.get("amount")).isEqualByComparingTo("54000");});
        assertThat((List<Map<String,Object>>)before.get("waiting"))
                .singleElement().satisfies(w->assertThat(w.get("walletCovers")).isEqualTo(true));
        assertThat(as(portal,()->reads.detail(second.id())).can().payFromWallet()).isTrue();
        // Another distributor doesn't even see the order.
        assertRule(()->as(portalUser(distributor("PREPAID")),()->orders.payFromWallet(second.id())),"NOT_FOUND",true);

        var paid=as(portal,()->orders.payFromWallet(second.id()));
        assertThat(paid.status()).isEqualTo("CONFIRMED");
        assertThat(paid.paymentMethod()).isEqualTo("WALLET");
        assertThat(paid.pickupDeadline()).isNotNull();
        assertThat(as(portal,()->reads.detail(second.id())).can().payNotice()).as("nothing left to pay").isFalse();
        Map<String,Object> after=as(portal,()->wallet.summary());
        assertThat((BigDecimal)after.get("held")).isEqualByComparingTo("54000");
        assertThat((BigDecimal)after.get("available")).isEqualByComparingTo("0");
        assertThat(as(portal,()->reads.detail(second.id())).events()).extracting(Sales.EventView::kind).contains("WALLET_PAYMENT");
        assertRule(()->as(portal,()->orders.payFromWallet(second.id())),"NOT_WAITING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTopUpLandsInTheWalletOnceTheCashierFindsIt() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        byte[] proof="%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var in=new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("25000"),"MOMO","TOPUP-"+Ids.newToken(),LocalDate.now());
        assertRule(()->as(OFFICER,()->wallet.topUp(in,"proof.pdf","application/pdf",proof)),"PORTAL_ONLY");
        assertRule(()->as(portal,()->wallet.topUp(in,"proof.pdf","application/pdf",new byte[0])),"PAYMENT_PROOF_REQUIRED");
        UUID id=(UUID)as(portal,()->wallet.topUp(in,"proof.pdf","application/pdf",proof)).get("id");
        // Sending the same top-up twice is harmless; the same reference for different money is refused.
        assertThat(as(portal,()->wallet.topUp(in,"proof.pdf","application/pdf",proof)).get("id")).isEqualTo(id);
        assertRule(()->as(portal,()->wallet.topUp(new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("1"),"MOMO",in.reference(),LocalDate.now()),
                "proof.pdf","application/pdf",proof)),"PAYMENT_REFERENCE_IN_USE");

        Map<String,Object> checking=as(portal,()->wallet.wallet());
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0");
        assertThat((BigDecimal)checking.get("checking")).isEqualByComparingTo("25000");
        assertThat((List<Map<String,Object>>)checking.get("topUps")).singleElement().satisfies(t->assertThat(t.get("status")).isEqualTo("NEW"));
        assertThat(as(CASHIER,()->distributors.paymentNotices("NEW")))
                .anySatisfy(n->{assertThat(n.get("id")).isEqualTo(id);assertThat(n.get("top_up")).isEqualTo(true);assertThat(n.get("order_no")).isNull();});

        // The cashier finds it: a receipt lands in the wallet, ready for the next order.
        as(CASHIER,()->paymentVerification.decide(id,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal("25000"),"MTN_MOMO",null,"Found on the MTN statement")));
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("25000");
        Map<String,Object> after=as(portal,()->wallet.wallet());
        assertThat((BigDecimal)after.get("available")).isEqualByComparingTo("25000");
        assertThat((BigDecimal)after.get("checking")).isEqualByComparingTo("0");
        assertThat((List<Map<String,Object>>)after.get("topUps")).singleElement()
                .satisfies(t->{assertThat(t.get("status")).isEqualTo("CONFIRMED");assertThat(t.get("receiptNo")).isNotNull();});
        assertThat((List<Map<String,Object>>)after.get("history"))
                .anySatisfy(h->{assertThat(h.get("kind")).isEqualTo("PAID_IN");assertThat(h.get("title")).isEqualTo("Wallet top-up");});

        // One the cashier can't find stays out of the wallet, with the reason.
        UUID missing=(UUID)as(portal,()->wallet.topUp(new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("500"),"BANK_TRANSFER","GONE-"+Ids.newToken(),LocalDate.now()),
                "proof.pdf","application/pdf",proof)).get("id");
        as(CASHIER,()->paymentVerification.decide(missing,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("NOT_FOUND",null,null,null,"No such transfer on the statement")));
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("25000");
        assertThat((List<Map<String,Object>>)as(portal,()->wallet.wallet()).get("topUps"))
                .anySatisfy(t->{assertThat(t.get("id")).isEqualTo(missing);assertThat(t.get("status")).isEqualTo("NOT_FOUND");assertThat(t.get("checkNote")).isEqualTo("No such transfer on the statement");});
    }

    @Test
    void aComplaintArrivesWithNothingThatSaysWhoSentIt() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        String secret="The loader at point 3 asked my driver for money "+Ids.newToken();
        assertRule(()->as(MANAGER,()->complaints.send(new com.pms.finance.sales.internal.Complaints.ComplaintInput("STAFF",secret))),"PORTAL_ONLY");
        assertRule(()->as(portal,()->complaints.send(new com.pms.finance.sales.internal.Complaints.ComplaintInput("STAFF","short"))),"MESSAGE_REQUIRED");
        var sent=as(portal,()->complaints.send(new com.pms.finance.sales.internal.Complaints.ComplaintInput("staff",secret)));
        assertThat(sent.reference()).matches("C-[A-Z0-9]{4}-[A-Z0-9]{4}");

        // The row holds the words and the day, and nothing about the account or the person.
        Map<String,Object> row=jdbc.sql("SELECT * FROM sales.complaints WHERE reference=:r").param("r",sent.reference()).query().singleRow();
        assertThat(row.keySet()).doesNotContain("customer_id","raised_by","raised_name","created_by","created_at");
        assertThat(row.values().stream().map(String::valueOf)).noneMatch(v->v.contains(c.id().toString())||v.contains(c.name())||v.contains(portal.id()));

        // Management reads it and replies; the sender reads the reply with the reference only.
        var seen=as(MANAGER,()->complaints.list("NEW"));
        assertThat(seen).anySatisfy(v->{assertThat(v.reference()).isEqualTo(sent.reference());assertThat(v.message()).isEqualTo(secret);});
        UUID id=seen.stream().filter(v->v.reference().equals(sent.reference())).findFirst().orElseThrow().id();
        as(MANAGER,()->complaints.handle(id,new com.pms.finance.sales.internal.Complaints.ReplyInput("CLOSED","The loader has been spoken to.")));
        var reply=as(portalUser(distributor("PREPAID")),()->complaints.followup(sent.reference().toLowerCase()));
        assertThat(reply.status()).isEqualTo("CLOSED");
        assertThat(reply.reply()).isEqualTo("The loader has been spoken to.");
    }

    @Test
    void aRepeatedPaymentReferenceKeepsBothOrdersInThePool() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        var first=as(portal,()->orders.create(order(c,600,true)));
        var second=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(first.id(),null));
        as(MANAGER,()->orders.approve(second.id(),null));
        byte[] pdf="%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var proof=List.of(new com.pms.finance.sales.internal.DistributorService.NamedFile("proof.pdf","application/pdf",pdf));
        var in=new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("54000"),"BANK_TRANSFER","SAME-"+Ids.newToken(),LocalDate.now());
        UUID id=(UUID)as(portal,()->distributors.paymentNotice(first.id(),in,proof)).get("id");

        // The same reference on the second order is refused and names the order that has it.
        assertThatThrownBy(()->as(portal,()->distributors.paymentNotice(second.id(),in,proof)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining(first.orderNo());
        // Neither order leaves the pool: the first waits for the cashier, the second can still be paid.
        assertThat(as(CASHIER,()->distributors.paymentNotices("NEW"))).anySatisfy(n->assertThat(n.get("id")).isEqualTo(id));
        assertThat(as(portal,()->reads.detail(second.id())).can().payNotice()).isTrue();
        assertThat(as(portal,()->reads.detail(first.id())).can().payNotice()).as("its payment is with the cashier").isFalse();
        // Sending the first one again is harmless.
        assertThat(as(portal,()->distributors.paymentNotice(first.id(),in,proof)).get("id")).isEqualTo(id);
        // Another distributor using it is told only that it's taken.
        CustomerView other=distributor("PREPAID"); CurrentUser otherPortal=portalUser(other);
        var theirs=as(otherPortal,()->orders.create(order(other,600,true)));
        as(MANAGER,()->orders.approve(theirs.id(),null));
        assertThatThrownBy(()->as(otherPortal,()->distributors.paymentNotice(theirs.id(),in,proof)))
                .hasMessageContaining("another payment").hasMessageNotContaining(first.orderNo());
    }

    @Test
    void aPaymentIsProvedWithSeveralPhotosOrPdfs() {
        CustomerView c=distributor("PREPAID"); CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(o.id(),null));
        byte[] pdf="%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var in=new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("54000"),"BANK_TRANSFER","MULTI-"+Ids.newToken(),LocalDate.now());
        List<com.pms.finance.sales.internal.DistributorService.NamedFile> six=java.util.stream.IntStream.range(0,6)
                .mapToObj(i->new com.pms.finance.sales.internal.DistributorService.NamedFile("p"+i+".pdf","application/pdf",pdf)).toList();
        assertRule(()->as(portal,()->distributors.paymentNotice(o.id(),in,six)),"TOO_MANY_FILES");
        assertRule(()->as(portal,()->distributors.paymentNotice(o.id(),in,List.of())),"PAYMENT_PROOF_REQUIRED");

        UUID id=(UUID)as(portal,()->distributors.paymentNotice(o.id(),in,List.of(
                new com.pms.finance.sales.internal.DistributorService.NamedFile("front.png","image/png",png()),
                new com.pms.finance.sales.internal.DistributorService.NamedFile("back.png","image/png",png()),
                new com.pms.finance.sales.internal.DistributorService.NamedFile("statement.pdf","application/pdf",pdf)))).get("id");
        List<Map<String,Object>> files=as(CASHIER,()->distributors.noticeFiles(id));
        assertThat(files).extracting(f->f.get("filename")).containsExactly("front.png","back.png","statement.pdf");
        assertThat(as(portal,()->distributors.noticeFile(id,(UUID)files.get(2).get("id"))).contentType()).isEqualTo("application/pdf");
        assertThat(as(CASHIER,()->distributors.noticeSlip(id)).filename()).as("older links open the first file").isEqualTo("front.png");
        assertThat(as(CASHIER,()->distributors.paymentNotices("NEW")))
                .anySatisfy(n->{assertThat(n.get("id")).isEqualTo(id);assertThat(((Number)n.get("file_count")).intValue()).isEqualTo(3);assertThat(n.get("has_slip")).isEqualTo(true);});
        assertThat(as(portal,()->reads.detail(o.id())).notices()).singleElement().satisfies(n->assertThat(n.hasSlip()).isTrue());
        // Another distributor can't open them.
        assertRule(()->as(portalUser(distributor("PREPAID")),()->distributors.noticeFiles(id)),"NOT_FOUND",true);

        // A wallet top-up takes several files too, and the wallet lists them.
        var top=new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("1000"),"MOMO","MULTI-TOP-"+Ids.newToken(),LocalDate.now());
        UUID topId=(UUID)as(portal,()->wallet.topUp(top,List.of(
                new com.pms.finance.sales.internal.DistributorService.NamedFile("momo-1.png","image/png",png()),
                new com.pms.finance.sales.internal.DistributorService.NamedFile("momo-2.png","image/png",png())))).get("id");
        @SuppressWarnings("unchecked")
        List<Map<String,Object>> topUps=(List<Map<String,Object>>)as(portal,()->wallet.wallet()).get("topUps");
        assertThat(topUps).anySatisfy(t->{assertThat(t.get("id")).isEqualTo(topId);assertThat((List<?>)t.get("files")).hasSize(2);});
    }

    /** A real (tiny) PNG, so the photo checks that read the image header accept it. */
    private static byte[] png() {
        try {
            var out=new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4,3,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static org.springframework.web.multipart.MultipartFile photo(String name) {
        return new org.springframework.mock.web.MockMultipartFile("files",name,"image/png",png());
    }

    @Test
    void expiryCancelsOnlyUncollectedTrucksAfterAPartialPickup() {
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,1200,true)));as(MANAGER,()->orders.approve(o.id(),null));
        verifyPaid(tellPaid(portal,o,"108000","PARTIAL-PICKUP-"+Ids.newToken()),"108000");
        clearForLoading(portal,o,"GC-FIRST-26","GC-LATER-26");
        var slips=loading.forOrder(o.id());
        loading.weighedIn(slips.getFirst().slipNo(),new LoadingService.WeighIn("GC-FIRST-26",new BigDecimal("15000"),"PARTIAL-WB",null));
        loading.weighedOut(slips.getFirst().slipNo(),new LoadingService.WeighOut(new BigDecimal("45000"),null,"PARTIAL-WB",null));
        jdbc.sql("UPDATE sales.orders SET pickup_deadline=now()-interval '1 second' WHERE id=:id").param("id",o.id()).update();
        as(MANAGER,()->orders.expirePickup(o.id()));
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
        assertThat(loading.get(slips.getFirst().id()).status()).isEqualTo("DISPATCHED");
        assertThat(loading.get(slips.get(1).id()).status()).isEqualTo("CANCELLED");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
    }

    @Test
    void truckPlatesAndIndividualPickupTimesCanChangeBeforeCollection() {
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(o.id(),null));
        verifyPaid(tellPaid(portal,o,"54000","PLATE-"+Ids.newToken()),"54000");
        var slip=loading.forOrder(o.id()).getFirst();
        as(portal,()->orders.assignTrucks(o.id(),List.of(new Sales.TruckAssignment(slip.id(),null,"GR-OLD-26","Driver",null))));
        String oldToken=loading.get(slip.id()).token();
        // Postgres keeps microseconds; Linux clocks give nanoseconds, which would never compare equal.
        var pickup=OffsetDateTime.now().plusHours(4).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        as(portal,()->orders.assignTrucks(o.id(),List.of(new Sales.TruckAssignment(slip.id(),null,"GR-NEW-26","Driver","0240000000",pickup))));
        var amended=loading.get(slip.id());
        assertThat(amended.vehicleReg()).isEqualTo("GR-NEW-26");
        assertThat(amended.pickupAt().toInstant()).isEqualTo(pickup.toInstant());
        assertThat(amended.token()).isNotEqualTo(oldToken);
        assertRule(()->as(portal,()->orders.assignTrucks(o.id(),List.of(new Sales.TruckAssignment(slip.id(),null,"GR-LATE-26","Driver",null,OffsetDateTime.now().plusHours(80))))),"PICKUP_TIME");
    }

    @Autowired com.pms.finance.sales.internal.DistributorExpenses expenses;

    @Test
    @org.springframework.security.test.context.support.WithMockUser(authorities = {"PERM_PORTAL_SELF", "PERM_PORTAL_ACCOUNT"})
    void distributorExpensesArePrivateAndPersistPaymentReferences() {
        CustomerView first = distributor("ACCOUNT"), second = distributor("ACCOUNT");
        var input = new com.pms.finance.sales.internal.DistributorExpenses.Expense("FUEL", "Diesel", new BigDecimal("350.00"),
                LocalDate.now(), null, "FUEL-123", "GC-123", false);
        UUID id = (UUID) as(portalUser(first), () -> expenses.create(input)).get("id");
        assertThat(as(portalUser(second), expenses::list)).isEmpty();
        assertRule(() -> as(portalUser(second), () -> expenses.paid(id)), "EXPENSE_NOT_FOUND");
        assertThat(as(portalUser(first), expenses::list)).anyMatch(e -> "FUEL-123".equals(e.get("reference")) && Boolean.FALSE.equals(e.get("paid")));
        as(portalUser(first), () -> expenses.paid(id));
        assertThat(as(portalUser(first), expenses::list)).allMatch(e -> Boolean.TRUE.equals(e.get("paid")));
    }

    @Test
    void smallBagOrdersKeepTheirExactQuantityOnTheLoadingSlip() {
        CustomerView c = distributor("ACCOUNT");
        var o = as(portalUser(c), () -> orders.create(order(c, 25, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        assertThat(loading.forOrder(o.id())).hasSize(1);
        assertThat(loading.forOrder(o.id()).getFirst().quantity()).isEqualByComparingTo("25");
        assertThat(orders.get(o.id()).total()).isEqualByComparingTo("2250.01");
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
        as(OFFICER,()->{try{return intelligence.field(mine.id(),"Visit agreed next load",tomorrow,5.6,-.1,java.util.List.of());}catch(java.io.IOException ex){throw new RuntimeException(ex);}});
        assertThat(as(OFFICER,()->intelligence.timeline(mine.id()))).anyMatch(row->"VISIT".equals(row.get("kind")));
        // A visit can carry several photos; seven is too many.
        List<org.springframework.web.multipart.MultipartFile> two=List.of(photo("shop.png"),photo("stock.png"));
        as(OFFICER,()->{try{return intelligence.field(mine.id(),"Visit with the shelf photos",null,null,null,two);}catch(java.io.IOException ex){throw new RuntimeException(ex);}});
        assertThat(as(OFFICER,()->intelligence.timeline(mine.id())))
                .anySatisfy(row->{assertThat(row.get("description")).isEqualTo("Visit with the shelf photos");assertThat(String.valueOf(row.get("attachments")).split(",")).hasSize(2);});
        List<org.springframework.web.multipart.MultipartFile> seven=java.util.stream.IntStream.range(0,7).mapToObj(i->photo("p"+i+".png")).toList();
        assertRule(()->as(OFFICER,()->{try{return intelligence.field(mine.id(),"Too many photos",null,null,null,seven);}catch(java.io.IOException ex){throw new RuntimeException(ex);}}),"PHOTO");
        assertRule(()->as(OTHER_OFFICER,()->intelligence.timeline(mine.id())),"NOT_YOUR_DISTRIBUTOR");
    }

    @Test
    void portalExperiencePersistsPersonalPreferencesAndScopesRecordedFacts() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        CustomerView other = distributor("ACCOUNT");
        CurrentUser otherPortal = portalUser(other);
        Sales.OrderView mine = as(portal, () -> orders.create(new Sales.OrderInput(c.id(),List.of(new Sales.LineInput("CEM-SALES-50",new BigDecimal("600"))),"PICKUP",null,LocalDate.now(),null,null,true)));
        Sales.OrderView theirs = as(otherPortal, () -> orders.create(new Sales.OrderInput(other.id(),List.of(new Sales.LineInput("CEM-SALES-50",new BigDecimal("600"))),"PICKUP",null,LocalDate.now(),null,null,true)));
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
    @org.springframework.security.test.context.support.WithMockUser(authorities="PERM_PORTAL_SELF")
    void portalOrderGoesFromApprovalThroughTheWeighbridgeToBilling() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);

        assertThat(as(portal, () -> orders.quote(order(c, 700, true))).trucks()).isEqualTo(2);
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
        // The manager doesn't pick the loading point: it goes to the less busy point, and only accounts may change it.
        assertThat(d.order().loadingPoint()).isBetween(1, 4);
        assertRule(() -> as(MANAGER, () -> orders.loadingPoint(o.id(), 2)), "FORBIDDEN");
        assertThat(as(CASHIER, () -> orders.loadingPoint(o.id(), 2)).loadingPoint()).isEqualTo(2);
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("108000.00");

        List<Sales.SlipView> slips = loading.forOrder(o.id());
        assertThat(slips).hasSize(2).allMatch(s -> "ISSUED".equals(s.status()) && s.quantity().compareTo(new BigDecimal("600")) == 0);
        Sales.SlipView first = slips.get(0);
        Sales.SlipView second = slips.get(1);

        as(portal, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(first.id(), null, "gr 4521-22", "Kofi Asante", "+233244000111"))));
        // Each truck is checked at the gate against its own slip: the named one may come, the other not until it is named.
        assertThat(loading.gate(first.slipNo()).problems()).noneMatch(p -> p.contains("No truck is named"));
        assertThat(loading.gate(second.slipNo()).problems()).contains("No truck is named on this slip yet. The distributor adds the truck and driver on the portal.");
        as(portal, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(second.id(), null, "GN 2020-19", "Yaw Mensah", null))));
        // Nobody sends the order for loading: once confirmed, the gate admits its trucks and the first weigh-in starts loading.
        assertThat(loading.gate(first.slipNo()).problems()).noneMatch(p -> p.contains("loading"));
        assertRule(() -> as(WEIGHBRIDGE, () -> loading.weighedIn(first.slipNo(), new LoadingService.WeighIn("AS 1111-20", new BigDecimal("15000"), "WB-1", null))),
                "VEHICLE_MISMATCH");
        assertThat(orders.get(o.id()).status()).as("a refused truck starts nothing").isEqualTo("CONFIRMED");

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
        // Weighed out is not sold: nothing is billed, in the accounts or in sales, until the gate lets each truck out.
        java.util.function.Supplier<Long> billed = () -> jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE order_ref = :o AND source_module = 'sales'")
                .param("o", o.orderNo()).query(Long.class).single();
        assertThat(billed.get()).isZero();
        Sales.SoldSoFar none = as(portal, () -> reads.detail(o.id())).sold();
        assertThat(none.trucks()).isEqualTo(2);
        assertThat(none.trucksInvoiced()).isZero();
        assertThat(none.invoiced()).isZero();
        assertThat(none.paid()).as("on account: nothing paid upfront, only invoiced trucks are owed").isNull();
        java.util.function.Supplier<BigDecimal> monthTonnes = () -> new BigDecimal(String.valueOf(
                ((java.util.Map<?, ?>) as(portal, () -> reads.portalHome()).get("month")).get("tonnes")));
        assertThat(monthTonnes.get()).as("the distributor's month counts only trucks that left").isZero();

        // The gate lets the first truck out: it is sold now, and invoiced for what it carries. The second is not.
        as(WEIGHBRIDGE, () -> { loading.left(first.slipNo(), java.time.OffsetDateTime.now()); return null; });
        assertThat(billed.get()).isEqualTo(1);
        assertThat(monthTonnes.get()).isPositive();
        assertThat(loading.get(first.id()).invoiceNo()).isNotNull();
        assertThat(loading.get(second.id()).invoiceNo()).isNull();
        Sales.SoldSoFar one = as(portal, () -> reads.detail(o.id())).sold();
        assertThat(one.trucksInvoiced()).isEqualTo(1);
        assertThat(one.invoiced()).isPositive().isLessThan(one.total());
        as(WEIGHBRIDGE, () -> { loading.left(second.slipNo(), java.time.OffsetDateTime.now()); return null; });
        assertThat(billed.get()).isEqualTo(2);
        assertThat(as(portal, () -> reads.detail(o.id())).sold().trucksInvoiced()).isEqualTo(2);

        assertRule(() -> as(OFFICER, () -> orders.confirmReceipt(o.id())), "NOT_FOUND", true);
        as(portal, () -> orders.confirmReceipt(o.id()));
        assertThat(orders.get(o.id()).status()).isEqualTo("DELIVERED");
        Sales.ClaimView claim = as(portal, () -> distributors.raiseClaim(o.id(), new com.pms.finance.sales.internal.DistributorService.ClaimInput(first.id(), "BROKEN", BigDecimal.ONE, "One bag arrived broken")));
        byte[] evidence = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=");
        as(portal, () -> distributors.addClaimPhoto(claim.id(), "evidence.png", "image/png", evidence));
        assertThat(as(portal, () -> distributors.claimPhotos(claim.id()))).hasSize(1);
        assertThat(as(portal, () -> distributors.claims(null))).anyMatch(k -> k.id().equals(claim.id()) && k.status().equals("OPEN"));
        // What the trucks carried went into the distributor's own store at receipt, less the broken bag they claimed.
        assertThat(jdbc.sql("SELECT kind || ' ' || trim_scale(quantity) || ' ' || coalesce(ref, '') FROM sales.stock_moves WHERE order_id = :o ORDER BY seq")
                .param("o", o.id()).query(String.class).list())
                .containsExactly("RECEIVED 1200 " + o.orderNo(), "CLAIM -1 " + claim.claimNo());
        assertThat(as(portal, () -> reads.detail(o.id())).events()).extracting(Sales.EventView::kind)
                .contains("CREATED", "SUBMITTED", "APPROVED", "CONFIRMED", "LOADING_STARTED", "WEIGHED_IN", "TRUCK_HELD", "TRUCK_RELEASED", "DISPATCHED", "DELIVERED");
        // Once invoiced, the order page opens the tax invoice itself, not the pro-forma: only this order's own invoices.
        java.util.List<java.util.Map<String, Object>> invoiced = as(portal, () -> reads.detail(o.id())).invoices();
        assertThat(invoiced).isNotEmpty().allSatisfy(i -> assertThat(i).containsKey("documentId"));
        UUID invoiceId = (UUID) invoiced.getFirst().get("id");
        String invoiceNo = (String) invoiced.getFirst().get("invoiceNo");
        byte[] invoicePdf = as(portal, () -> portalController.portalOrderInvoicePdf(o.id(), invoiceId)).getBody();
        assertThat(invoicePdf).startsWith((byte) '%', (byte) 'P', (byte) 'D', (byte) 'F');
        try (var parsed = org.apache.pdfbox.Loader.loadPDF(invoicePdf)) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(parsed)).contains(invoiceNo);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        assertRule(() -> as(portal, () -> portalController.portalOrderInvoicePdf(o.id(), UUID.randomUUID())), "NOT_FOUND", true);
        assertThat(as(portal, () -> reads.proformaInvoices())).filteredOn(i -> i.orderId().equals(o.id()))
                .extracting(OrderReads.ProformaInvoice::invoiceNo).contains(invoiceNo);
        assertThat(as(portalUser(distributor("PREPAID")), () -> reads.proformaInvoices())).noneMatch(i -> i.orderId().equals(o.id()));
        // Both trucks were weighed: billing keeps each one's net weight for the invoice.
        assertThat(jdbc.sql("SELECT net_kg FROM billing.billable_items WHERE order_ref = :o AND source_module = 'sales' AND tonnes IS NOT NULL ORDER BY source_ref")
                .param("o", o.orderNo()).query(BigDecimal.class).list()).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("30000"), new BigDecimal("30500"));
    }

    @Test
    void aPaidAndApprovedOrderGoesToThePlantByItselfAndItsFirstTruckInStartsTheLoading() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        assign(c, OFFICER);
        Sales.OrderView o = as(OFFICER, () -> orders.create(order(c, 1200, true)));
        assertThat(as(MANAGER, () -> orders.approve(o.id(), null)).order().status()).isEqualTo("CONFIRMED");
        List<Sales.SlipView> slips = loading.forOrder(o.id());

        // Distributors name their own trucks: sales staff can't.
        assertRule(() -> as(OFFICER, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(slips.get(0).id(), null, "GE 7000-24", "Kwame Ofori", null)))), "DISTRIBUTOR_TRUCKS");
        assertThat(as(OFFICER, () -> reads.detail(o.id())).can().assignTrucks()).isFalse();
        assertThat(as(portal, () -> reads.detail(o.id())).can().assignTrucks()).isTrue();

        // Nobody sends it for loading. Until every truck is named, the officer sees it waiting for the distributor's trucks.
        assertThat(waitingForTrucks(o)).isTrue();
        as(portal, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(slips.get(0).id(), null, "GE 7001-24", "Kwame Ofori", null))));
        assertThat(loading.gate(slips.get(0).slipNo()).problems()).noneMatch(p -> p.contains("No truck is named"));
        assertThat(loading.gate(slips.get(1).slipNo()).problems()).anyMatch(p -> p.contains("No truck is named"));
        assertThat(waitingForTrucks(o)).isTrue();
        as(portal, () -> orders.assignTrucks(o.id(), List.of(
                new Sales.TruckAssignment(slips.get(1).id(), null, "GE 7002-24", "Yaw Boakye", null))));
        assertThat(waitingForTrucks(o)).isFalse();
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        assertThat(as(portal, () -> reads.detail(o.id())).can().cancel()).as("nothing has started: the distributor may still cancel").isTrue();

        // The first truck in at the gate starts the loading: from then on only sales staff may cancel.
        as(OPERATOR, () -> { loadingApi.entered(slips.get(0).id(), java.time.OffsetDateTime.now()); return null; });
        assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");
        assertRule(() -> as(portal, () -> orders.cancel(o.id(), null)), "NOT_CANCELLABLE");
        as(OPERATOR, () -> { loadingApi.entered(slips.get(1).id(), java.time.OffsetDateTime.now()); return null; });
        assertThat(as(OFFICER, () -> reads.detail(o.id())).events()).extracting(Sales.EventView::kind)
                .containsOnlyOnce("LOADING_STARTED").doesNotContain("SENT_FOR_LOADING", "MARKED_LOADED");
    }

    /** Whether the sales officer's day lists the order as waiting for the distributor's trucks. */
    @SuppressWarnings("unchecked")
    private boolean waitingForTrucks(Sales.OrderView o) {
        Map<String, Object> day = as(OFFICER, () -> dashboards.myDay());
        return ((List<Sales.OrderView>) day.get("needsYou")).stream().anyMatch(x -> x.id().equals(o.id()));
    }

    @Test
    void anOrderWhoseTruckIsInCanBeCancelledByStaffUntilATruckIsWeighed() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        Sales.OrderView o = as(portal, () -> orders.create(order(c, 600, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        clearForLoading(portal, o, "GW 1200-25");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        as(OPERATOR, () -> { loadingApi.entered(loading.forOrder(o.id()).getFirst().id(), java.time.OffsetDateTime.now()); return null; });
        assertThat(orders.get(o.id()).status()).isEqualTo("LOADING");
        assertThat(as(MANAGER, () -> orders.cancel(o.id(), "Distributor called it off")).status()).isEqualTo("CANCELLED");
        assertThat(loading.forOrder(o.id())).allMatch(x -> "CANCELLED".equals(x.status()));
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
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

        Sales.OrderView o = as(portal, () -> orders.create(withPayment(order(c, 600, true),"WALLET")));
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

    @Autowired com.pms.finance.sales.internal.OrderPaymentVerification paymentVerification;
    @Autowired com.pms.finance.creditcontrol.internal.CreditControlService creditService;
    @Autowired com.pms.finance.documents.DocumentsApi documents;
    @Autowired com.pms.finance.portal.internal.PortalService accountPortal;
    @Autowired com.pms.finance.ledger.LedgerApi ledger;
    @Autowired com.pms.finance.receivables.internal.ReceiptService receiptService;
    @Autowired com.pms.finance.approvals.internal.ApprovalService approvals;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    static final CurrentUser CASHIER=person("test-cashier","Test cashier",Roles.CASHIER,null);

    private UUID tellPaid(CurrentUser portal, Sales.OrderView order, String amount, String ref){
        return (UUID)as(portal,()->distributors.paymentNotice(order.id(),new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal(amount),"BANK_TRANSFER",ref,LocalDate.now()),"proof.pdf","application/pdf","%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).get("id");
    }
    private Map<String,Object> verifyPaid(UUID notice,String amount){
        return as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal(amount),"BANK_TRANSFER",null,"Actual received amount checked against statement")));
    }

    @org.springframework.security.test.context.support.WithMockUser(authorities="PERM_PORTAL_SELF")
    @Test void submittedOrdersHaveAProformaTheDistributorSeesOnceApproved(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var draft=as(portal,()->orders.create(order(c,600,false)));
        assertThat(draft.proformaDocId()).isNull();
        var submitted=as(portal,()->orders.submit(draft.id()));
        assertThat(submitted.proformaDocId()).isNotNull();
        byte[] pdf=documents.content(submitted.proformaDocId());assertThat(new String(pdf,0,4,java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        // Until the sales manager approves, the distributor neither sees nor downloads it.
        assertThat(as(portal,()->reads.proformas())).extracting(Sales.OrderView::id).doesNotContain(submitted.id());
        assertRule(()->as(portal,()->portalController.orderPdf(submitted.id())),"NOT_APPROVED");
        assertThat(jdbc.sql("SELECT count(*) FROM billing.invoices WHERE order_ref=:o").param("o",submitted.orderNo()).query(Long.class).single()).isZero();
        assertThat(pdfText(submitted.proformaDocId())).contains("Pro-forma invoice","Please don't pay yet");
        // Approval keeps it a pro-forma, now to pay against; nothing is invoiced until the cement leaves.
        var approved=as(MANAGER,()->orders.approve(submitted.id(),null)).order();
        assertThat(as(portal,()->reads.proformas())).extracting(Sales.OrderView::id).contains(submitted.id());
        var other=portalUser(distributor("PREPAID"));assertThat(as(other,()->reads.proformas())).extracting(Sales.OrderView::id).doesNotContain(submitted.id());
        assertThat(approved.status()).isEqualTo("CREDIT_HOLD");
        assertThat(jdbc.sql("SELECT order_pdf_stage FROM sales.orders WHERE id=:id").param("id",approved.id()).query(String.class).single()).isEqualTo("APPROVED");
        assertThat(approved.proformaDocId()).isNotNull().isNotEqualTo(submitted.proformaDocId());
        assertThat(pdfText(approved.proformaDocId())).contains("Pro-forma invoice for this approved order","Pay any outstanding","It is not an invoice").doesNotContain("Please don't pay yet");
        // Existing cached PDFs refresh once to the current stage; earlier versions remain available.
        jdbc.sql("UPDATE sales.orders SET order_pdf_stage=NULL WHERE id=:id").param("id",submitted.id()).update();
        as(portal,()->portalController.orderPdf(submitted.id()));
        UUID refreshed=orders.get(submitted.id()).proformaDocId();
        assertThat(refreshed).isNotEqualTo(approved.proformaDocId());
        as(portal,()->portalController.orderPdf(submitted.id()));
        assertThat(orders.get(submitted.id()).proformaDocId()).isEqualTo(refreshed);
        assertThat(pdfText(refreshed)).contains("Pro-forma invoice for this approved order");
        as(portal,()->orders.cancel(submitted.id(),"No longer needed"));
        as(portal,()->portalController.orderPdf(submitted.id()));
        assertThat(pdfText(orders.get(submitted.id()).proformaDocId())).contains("This order is cancelled", "Do not pay").doesNotContain("Pay any outstanding balance");
        assertThat(jdbc.sql("SELECT count(*) FROM billing.invoices WHERE order_ref=:o").param("o",submitted.orderNo()).query(Long.class).single()).isZero();
    }
    private String pdfText(UUID doc){
        try (var parsed=org.apache.pdfbox.Loader.loadPDF(documents.content(doc))) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(parsed);
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    @Test void paymentReportsRequireProofAndTheOriginalMethodAndLockedAmount(){
        var c=distributor("PREPAID");var portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(o.id(),null));
        var proof="%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var correct=new com.pms.finance.sales.internal.DistributorService.NoticeInput(o.total(),"BANK_TRANSFER","PROOF-"+Ids.newToken(),LocalDate.now());
        assertRule(()->as(portal,()->distributors.paymentNotice(o.id(),correct,null,null,null)),"PAYMENT_PROOF_REQUIRED");
        assertRule(()->as(portal,()->distributors.paymentNotice(o.id(),new com.pms.finance.sales.internal.DistributorService.NoticeInput(o.total(),"MOMO","METHOD-"+Ids.newToken(),LocalDate.now()),"proof.pdf","application/pdf",proof)),"PAYMENT_METHOD_MISMATCH");
        assertRule(()->tellPaid(portal,o,"1.00","AMOUNT-"+Ids.newToken()),"PAYMENT_AMOUNT_CHANGED");
        assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).isEqualByComparingTo(o.total());
        tellPaid(portal,o,o.total().toPlainString(),correct.reference());
        assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).isZero();
        assertThat(as(portal,()->reads.detail(o.id())).can().payNotice()).isFalse();
        assertRule(()->tellPaid(portal,o,o.total().toPlainString(),"SECOND-"+Ids.newToken()),"PAYMENT_AMOUNT_CHANGED");
    }

    @Test void lockedPaymentAmountDeductsAccountCreditTheDistributorApplies(){
        var c=distributor("PREPAID");var portal=portalUser(c);
        onAccount(c,"27000");
        var o=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(o.id(),null));
        // A bank transfer order isn't paid from money on account by itself: the distributor applies it with Pay from wallet.
        assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).isEqualByComparingTo("54000");
        assertThat(as(portal,()->orders.payFromWallet(o.id())).status()).isEqualTo("CREDIT_HOLD");
        assertThat(orders.get(o.id()).paymentMethod()).isEqualTo("BANK_TRANSFER");
        assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).isEqualByComparingTo("27000");
        verifyPaid(tellPaid(portal,o,"27000","BALANCE-"+Ids.newToken()),"27000");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).isZero();
    }

    @Test void bankTransferAndMobileMoneyOrdersWaitForTheirOwnConfirmedPaymentWhateverIsOnAccount(){
        var c=distributor("PREPAID");var portal=portalUser(c);
        onAccount(c,"500000");
        for(String method:List.of("BANK_TRANSFER","MOMO")){
            var o=as(portal,()->orders.create(withPayment(order(c,600,true),method)));
            // Approval doesn't take the money on account: the order waits for its own payment, with no trucks issued.
            as(MANAGER,()->orders.approve(o.id(),null));
            assertThat(orders.get(o.id()).status()).as(method).isEqualTo("CREDIT_HOLD");
            assertThat(orders.get(o.id()).creditReasons()).as(method).contains("PAYMENT_REQUIRED");
            assertThat(loading.forOrder(o.id())).as(method).isEmpty();
            assertThat(as(portal,()->reads.detail(o.id())).paymentAmount()).as(method).isEqualByComparingTo("54000");
            // Checking again doesn't either: by staff, or by the hold checker when more money lands on the account.
            as(MANAGER,()->orders.recheck(o.id()));
            onAccount(c,"1000");
            waitFor(()->jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND listener_id LIKE '%SalesJobs%' AND serialized_event LIKE :c")
                    .param("c","%"+c.id()+"%").query(Long.class).single()==0);
            assertThat(orders.get(o.id()).status()).as(method).isEqualTo("CREDIT_HOLD");
            // The distributor reports the payment and the cashier confirms it: now the order goes ahead.
            UUID notice=(UUID)as(portal,()->distributors.paymentNotice(o.id(),new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("54000"),method,method+"-"+Ids.newToken(),LocalDate.now()),
                    "proof.pdf","application/pdf","%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).get("id");
            assertThat(orders.get(o.id()).status()).as(method).isEqualTo("CREDIT_HOLD");
            String account="MOMO".equals(method)?"MTN_MOMO":"BANK_TRANSFER";
            as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal("54000"),account,null,"Found on the statement")));
            assertThat(orders.get(o.id()).status()).as(method).isEqualTo("CONFIRMED");
            assertThat(orders.get(o.id()).paymentMethod()).as(method).isEqualTo(method);
            assertThat(loading.forOrder(o.id())).as(method).isNotEmpty();
        }
        // Money on account is used only when the distributor chooses Pay from wallet, which confirms the order at once.
        var chosen=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(chosen.id(),null));
        assertThat(orders.get(chosen.id()).status()).isEqualTo("CREDIT_HOLD");
        var paid=as(portal,()->orders.payFromWallet(chosen.id()));
        assertThat(paid.status()).isEqualTo("CONFIRMED");
        assertThat(paid.paymentMethod()).isEqualTo("WALLET");
        // A wallet order is still paid from the wallet when it is approved.
        var walletOrder=as(portal,()->orders.create(withPayment(order(c,600,true),"WALLET")));
        as(MANAGER,()->orders.approve(walletOrder.id(),null));
        assertThat(orders.get(walletOrder.id()).status()).isEqualTo("CONFIRMED");
    }

    @Test
    void aCompanyDeliveryAsksFleetForTrucksAndNeverRunsOutWhileItWaits() {
        CustomerView c = distributor("PREPAID");
        CurrentUser portal = portalUser(c);
        org.mockito.Mockito.when(staff.withRole(Roles.APPOINTMENT_OFFICER)).thenReturn(List.of(new StaffApi.Member("t-appt", "appt", "Test Appointments", "appt@example.test", true)));
        as(FINANCE, () -> pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE",
                "TONNE", null, null, "STD", true, "PRODUCTS")));
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                SELECT :i, :l, 'SVC-HAUL-ZONE-A', 'TONNE', 0, 50.00, '2025-01-01'
                WHERE NOT EXISTS (SELECT 1 FROM pricing.price_list_items WHERE price_list_id = :l AND sku = 'SVC-HAUL-ZONE-A')
                """).param("i", Ids.newId()).param("l", priceList).update();
        UUID site = (UUID) as(portal, () -> distributors.saveSite(null, null,
                new com.pms.finance.sales.internal.DistributorService.SiteInput("Company delivery store", "Accra", null, "Greater Accra", null, null))).get("id");
        onAccount(c, "200000");
        jdbc.sql("UPDATE customers.customers SET email = 'company-delivery@example.test' WHERE id = :c").param("c", c.id()).update();
        Sales.OrderView o = as(portal, () -> orders.create(new Sales.OrderInput(null, List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("600"))),
                "DELIVERY", site, tomorrow, "WALLET", null, true, List.of(), null, null, "COMPANY")));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.OrderView paid = orders.get(o.id());
        assertThat(paid.status()).isEqualTo("CONFIRMED");
        assertThat(paid.fullyPaidAt()).isNotNull();
        // Golden Cement's trucks deliver it: no collection deadline on the order or its trucks.
        assertThat(paid.pickupDeadline()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND collect_by IS NOT NULL").param("o", o.id())
                .query(Long.class).single()).isZero();
        // Fleet is asked to book a truck for each load; the distributor isn't asked to add trucks.
        Map<String, Object> fleet = jdbc.sql("SELECT recipient, subject, body FROM notifications.outbox WHERE dedupe_key LIKE :k")
                .param("k", "order:" + o.id() + ":fleet-booking%").query().singleRow();
        assertThat(fleet.get("recipient")).isEqualTo("appt@example.test");
        assertThat((String) fleet.get("subject")).isEqualTo("Book company trucks: " + o.orderNo());
        assertThat((String) fleet.get("body")).contains(loading.forOrder(o.id()).getFirst().slipNo()).contains("Company delivery store");
        assertThat(jdbc.sql("SELECT string_agg(body, ' ') FROM notifications.outbox WHERE dedupe_key LIKE :k").param("k", "order:" + o.id() + ":confirmed%")
                .query(String.class).single()).contains("Golden Cement trucks deliver it").doesNotContain("Add your trucks");

        // An order paid before this rule still has old deadlines: they no longer cancel anything.
        UUID slip = loading.forOrder(o.id()).getFirst().id();
        jdbc.sql("UPDATE sales.loading_slips SET collect_by = now() - interval '1 hour' WHERE id = :s").param("s", slip).update();
        jdbc.sql("UPDATE sales.orders SET pickup_deadline = now() - interval '1 hour' WHERE id = :o").param("o", o.id()).update();
        orders.expireTruck(slip);
        orders.expirePickup(o.id());
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        assertThat(loading.forOrder(o.id())).allMatch(s -> "ISSUED".equals(s.status()));
    }

    /** Tema Depot, 30 Dec: an order paid in full sat on "payment needed" because an invoice was 31 days overdue. */
    @Test void anOverdueHoldStopsCreditNotAnOrderPaidInFullOrItsTrucksWhileAHoldFinancePlacesStopsBoth(){
        var c=distributor("ACCOUNT");var portal=portalUser(c);
        UUID overdue=as(FINANCE,()->creditService.placeHold(c.id(),"OVERDUE","Oldest invoice 31 days overdue"));
        // On credit, the overdue hold still stops the order.
        var onCredit=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(onCredit.id(),null));
        assertThat(orders.get(onCredit.id()).status()).isEqualTo("CREDIT_HOLD");
        // Paid in full by bank transfer, it goes ahead once the cashier confirms the payment.
        var paid=as(portal,()->orders.create(withPayment(order(c,600,true),"BANK_TRANSFER")));
        as(MANAGER,()->orders.approve(paid.id(),null));
        assertThat(orders.get(paid.id()).creditReasons()).contains("PAYMENT_REQUIRED");
        payAndConfirm(portal,paid.id());
        assertThat(orders.get(paid.id()).status()).isEqualTo("CONFIRMED");
        assertThat(loading.forOrder(paid.id())).isNotEmpty();
        // The gate, the weighbridge and the loading bay let its trucks through too.
        String paidSlip=loading.forOrder(paid.id()).getFirst().slipNo();
        assertThat(loading.gate(paidSlip).payment().cleared()).isTrue();
        // Releasing the hold checks the credit order again straight away.
        as(FINANCE,()->{creditService.releaseHold(overdue,"Overdue invoice paid");return null;});
        waitFor(()->"CONFIRMED".equals(orders.get(onCredit.id()).status()));
        // Back on an overdue hold: the credit order's trucks wait at the gate, the paid order's don't.
        UUID again=as(FINANCE,()->creditService.placeHold(c.id(),"OVERDUE","Oldest invoice 46 days overdue"));
        var creditGate=loading.gate(loading.forOrder(onCredit.id()).getFirst().slipNo());
        assertThat(creditGate.payment().cleared()).isFalse();
        assertThat(creditGate.payment().message()).contains("overdue");
        assertThat(loading.gate(paidSlip).payment().cleared()).isTrue();
        as(FINANCE,()->{creditService.releaseHold(again,"Paid");return null;});
        // A hold Accounts places stops a paid order too, and says it is paid; releasing it confirms the order.
        UUID manual=as(FINANCE,()->creditService.placeHold(c.id(),"MANUAL","Account under review"));
        assertThat(loading.gate(paidSlip).payment().cleared()).isFalse();
        assertThat(loading.gate(paidSlip).payment().message()).isEqualTo("Finance put the distributor account on hold.");
        var second=as(portal,()->orders.create(withPayment(order(c,600,true),"BANK_TRANSFER")));
        as(MANAGER,()->orders.approve(second.id(),null));
        payAndConfirm(portal,second.id());
        var held=orders.get(second.id());
        assertThat(held.status()).isEqualTo("CREDIT_HOLD");
        assertThat(held.creditReasons()).contains("ON_HOLD").doesNotContain("PAYMENT_REQUIRED");
        assertThat(held.creditMessage()).startsWith("Paid in full, but Accounts has put");
        assertThat(loading.forOrder(second.id())).isEmpty();
        as(FINANCE,()->{creditService.releaseHold(manual,"Review done");return null;});
        waitFor(()->"CONFIRMED".equals(orders.get(second.id()).status()));
        assertThat(loading.gate(paidSlip).payment().cleared()).isTrue();
    }

    private void payAndConfirm(CurrentUser portal,UUID orderId){
        BigDecimal total=orders.get(orderId).total();
        UUID notice=(UUID)as(portal,()->distributors.paymentNotice(orderId,new com.pms.finance.sales.internal.DistributorService.NoticeInput(total,"BANK_TRANSFER","BT-"+Ids.newToken(),LocalDate.now()),
                "proof.pdf","application/pdf","%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).get("id");
        as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",total,"BANK_TRANSFER",null,"Found on the statement")));
    }

    private void onAccount(CustomerView c,String amount){
        as(CASHIER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal(amount),null,null,null,null,"ON-ACCOUNT-"+Ids.newToken(),null,OffsetDateTime.now(),null,List.of(),null,null)));
    }

    @Test void cashierVerificationPostsOneReceiptAndContinuesTheApprovedOrder(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        String ref="PAY-"+Ids.newToken();UUID notice=tellPaid(portal,order,"54000",ref);
        assertThat(tellPaid(portal,order,"54000",ref)).isEqualTo(notice);
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0");
        assertThat(orders.get(order.id()).status()).isEqualTo("CREDIT_HOLD");
        assertRule(()->as(MANAGER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal("54000"),"BANK_TRANSFER",null,null))),"FORBIDDEN");
        var found=verifyPaid(notice,"54000");assertThat(found.get("receipt_id")).isNotNull();assertThat(found.get("order_status")).isEqualTo("CONFIRMED");
        assertThat(verifyPaid(notice,"54000").get("receipt_id")).isEqualTo(found.get("receipt_id"));
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE payment_id=:p").param("p","order-notice:"+notice).query(Long.class).single()).isEqualTo(1);
        assertThat(loading.forOrder(order.id())).hasSize(1);
        @SuppressWarnings("unchecked") var accountBalances=(Map<String,Object>)accountPortal.summary(c.id()).get("balances");
        assertThat((BigDecimal)accountBalances.get("available")).isEqualByComparingTo(credit.position(c.id()).available());
        assertThat((BigDecimal)accountBalances.get("reserved")).isEqualByComparingTo("54000");
        assertRule(()->as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("NOT_FOUND",null,null,null,"Undo"))),"PAYMENT_ALREADY_POSTED");
        var detail=as(portal,()->reads.detail(order.id()));assertThat(detail.notices().getFirst().receiptId()).isEqualTo(found.get("receipt_id"));
    }

    @Test void paymentWaitsForApprovalAndAPartPaymentCannotReleaseAnOrderOrFundAnotherOrder(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var first=as(portal,()->orders.create(order(c,600,true)));
        // The sales manager approves first: paying before that is refused, and the portal offers no way to.
        assertRule(()->tellPaid(portal,first,"54000","EARLY-"+Ids.newToken()),"NOT_APPROVED_YET");
        assertThat(as(portal,()->reads.detail(first.id())).can().payNotice()).isFalse();
        var second=as(portal,()->orders.create(order(c,600,true)));
        assertThat(as(MANAGER,()->orders.approve(second.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(as(MANAGER,()->orders.approve(first.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(as(portal,()->reads.detail(first.id())).can().payNotice()).isTrue();
        UUID part=tellPaid(portal,first,"54000","PART-"+Ids.newToken());verifyPaid(part,"27000");
        assertThat(orders.get(first.id()).status()).isEqualTo("CREDIT_HOLD");assertThat(loading.forOrder(first.id())).isEmpty();
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("27000");
        UUID remainder=tellPaid(portal,first,"27000","REST-"+Ids.newToken());verifyPaid(remainder,"27000");
        assertThat(orders.get(first.id()).status()).isEqualTo("CONFIRMED");
        assertThat(orders.get(second.id()).status()).isEqualTo("CREDIT_HOLD");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("54000");
    }

    @Test void prepaymentByACreditCustomerWaitsForCashierAndSettlesItsDispatchInvoice(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(withPayment(order(c,600,true),"BANK_TRANSFER")));
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(orders.get(order.id()).creditReasons()).contains("PAYMENT_REQUIRED");
        UUID notice=tellPaid(portal,order,"54000","ACCOUNT-BANK-"+Ids.newToken());verifyPaid(notice,"54000");
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
        var slip=loading.forOrder(order.id()).getFirst();
        String bankTruck="BANK"+Ids.newToken().substring(0,6);
        clearForLoading(portal,order,bankTruck);
        loading.weighedIn(slip.slipNo(),new LoadingService.WeighIn(bankTruck,new BigDecimal("15000"),"WB-BANK",null));
        loading.loaded(slip.slipNo(),new LoadingService.Loaded(new BigDecimal("600"),1,null));
        var dispatched=loading.weighedOut(slip.slipNo(),new LoadingService.WeighOut(new BigDecimal("45000"),null,"WB-BANK",null));
        assertThat(dispatched.held()).isFalse();
        assertThat(dispatched.invoiceNo()).as("invoiced at the gate, not at the weighbridge").isNull();
        // Paid upfront, nothing sold yet: the money waits, held for the truck.
        Sales.SoldSoFar waiting=as(portal,()->reads.detail(order.id())).sold();
        assertThat(waiting.invoiced()).isZero();
        assertThat(waiting.paid()).isPositive();
        assertThat(waiting.held()).isEqualByComparingTo(waiting.paid());
        loading.left(slip.slipNo(),java.time.OffsetDateTime.now());
        waitFor(()->jdbc.sql("SELECT count(*) FROM billing.invoices WHERE order_ref=:o AND status='PAID'").param("o",order.orderNo()).query(Long.class).single()==1);
        Sales.SoldSoFar sold=as(portal,()->reads.detail(order.id())).sold();
        assertThat(sold.trucksInvoiced()).isEqualTo(1);
        assertThat(sold.invoiced()).isPositive();
        assertThat(sold.held()).as("the truck's invoice used what was paid").isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM billing.invoices WHERE order_ref=:o AND kind='INVOICE'").param("o",order.orderNo()).query(Long.class).single()).isEqualTo(1);
        assertThat(ledger.balance(com.pms.finance.ledger.AccountPurpose.RECEIVABLES,c.id(),null,null)).isEqualByComparingTo("0");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0");
    }

    @Test void aShortCountAtTheBayIsHeldAtTheExitBridgeAndTheReasonSaysHowManyBagsWentOn(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(withPayment(order(c,600,true),"CREDIT")));
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CONFIRMED");
        var slip=loading.forOrder(order.id()).getFirst();
        String truck="SHORT"+Ids.newToken().substring(0,6);
        clearForLoading(portal,order,truck);
        loading.weighedIn(slip.slipNo(),new LoadingService.WeighIn(truck,new BigDecimal("15000"),"WB-SHORT",null));
        loading.loaded(slip.slipNo(),new LoadingService.Loaded(new BigDecimal("590"),1,null));
        // The bags weigh true (590 × 50 kg), but the load is 1.7% under the slip's 30,000 kg: past the 0.5% limit.
        var out=loading.weighedOut(slip.slipNo(),new LoadingService.WeighOut(new BigDecimal("44500"),null,"WB-SHORT",null));
        assertThat(out.held()).isTrue();
        assertThat(out.holdReason()).isEqualTo("Net weight 29,500 kg against 30,000 kg on the slip (1.667% off; the limit is 0.5%). 590 of 600 bags were loaded.");
        assertThat(loading.get(slip.id()).holdReason()).isEqualTo(out.holdReason());
    }

    /** gc3, 4 Dec: an on-credit order's credit was subtracted from cash paid for another order, so a fully paid order stayed on hold. */
    @Test void aCreditAccountsOnCreditOrderNeverSwallowsCashPaidForAnotherOrder(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        var onCredit=as(portal,()->orders.create(withPayment(order(c,600,true),"CREDIT")));
        assertThat(as(MANAGER,()->orders.approve(onCredit.id(),null)).order().status()).isEqualTo("CONFIRMED");

        // Approved first, paid after: the cashier's confirmation confirms the order.
        var paidLater=as(portal,()->orders.create(withPayment(order(c,600,true),"BANK_TRANSFER")));
        assertThat(as(MANAGER,()->orders.approve(paidLater.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        verifyPaid(tellPaid(portal,paidLater,paidLater.total().toPlainString(),"LATER-"+Ids.newToken()),paidLater.total().toPlainString());
        assertThat(orders.get(paidLater.id()).status()).isEqualTo("CONFIRMED");
        assertThat(loading.forOrder(paidLater.id())).hasSize(1);

        // Not paid before approval: the manager's card says the invoice follows approval, and the cashier's check confirms it.
        var paidFirst=as(portal,()->orders.create(withPayment(order(c,600,true),"BANK_TRANSFER")));
        assertRule(()->tellPaid(portal,paidFirst,paidFirst.total().toPlainString(),"FIRST-"+Ids.newToken()),"NOT_APPROVED_YET");
        assertThat(cover(paidFirst.id()).level()).isEqualTo("ok");
        assertThat(cover(paidFirst.id()).text()).startsWith("Paid after approval: GHS ");
        assertThat(as(MANAGER,()->orders.approve(paidFirst.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        verifyPaid(tellPaid(portal,paidFirst,paidFirst.total().toPlainString(),"FIRST-"+Ids.newToken()),paidFirst.total().toPlainString());
        assertThat(orders.get(paidFirst.id()).status()).isEqualTo("CONFIRMED");

        // Credit holds only the on-credit order; the cash-paid orders hold the cash.
        assertThat(credit.reservedDeposits(c.id())).isEqualByComparingTo(paidLater.total().add(paidFirst.total()));
        assertThat(credit.position(c.id()).reserved()).isEqualByComparingTo(onCredit.total());
        assertThat(credit.position(c.id()).available()).isEqualByComparingTo(new BigDecimal("1000000").subtract(onCredit.total()));
    }
    private Sales.Check cover(UUID orderId){
        return as(MANAGER,()->reads.queue()).stream().filter(i->i.order().id().equals(orderId)).findFirst().orElseThrow()
                .checks().stream().filter(k->"cover".equals(k.key())).findFirst().orElseThrow();
    }

    @Test void existingReceiptsAreLinkedAndNotFoundNoticesExplainTheHold(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(order.id(),null));
        String ref="EXISTING-"+Ids.newToken();UUID notice=tellPaid(portal,order,"54000",ref);
        as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("NOT_FOUND",null,null,null,"Check the transfer reference and bank date")));
        assertThat(orders.get(order.id()).status()).isEqualTo("CREDIT_HOLD");
        assertThat(as(portal,()->reads.detail(order.id())).notices().getFirst().checkNote()).contains("transfer reference");
        var receipt=as(CASHIER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("54000"),null,null,null,null,ref,null,OffsetDateTime.now(),null,List.of(),null,null)));
        var found=verifyPaid(notice,"54000");assertThat(found.get("receipt_id")).isEqualTo(receipt.receiptId());
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE reference=:r").param("r",ref).query(Long.class).single()).isEqualTo(1);
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
    }

    @Test void paymentsAreRefusedUntilApprovalAndAnOrderWaitingForApprovalHoldsNoMoney(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var draft=as(portal,()->orders.create(order(c,600,false)));
        assertRule(()->tellPaid(portal,draft,"54000","DRAFT-"+Ids.newToken()),"PAYMENT_NOT_ALLOWED");
        var submitted=as(portal,()->orders.submit(draft.id()));
        assertRule(()->tellPaid(portal,submitted,"54000","PAID-BEFORE-"+Ids.newToken()),"NOT_APPROVED_YET");
        assertThat(jdbc.sql("SELECT count(*) FROM sales.payment_notices WHERE order_id=:o").param("o",submitted.id()).query(Long.class).single()).isZero();
        // Money already on the account (a top-up at the cashier) stays free while the order waits for approval.
        as(CASHIER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("54000"),null,null,null,null,"TOPUP-"+Ids.newToken(),null,OffsetDateTime.now(),null,List.of(),null,null)));
        assertThat(orders.get(submitted.id()).status()).isEqualTo("SUBMITTED");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
        as(MANAGER,()->orders.reject(submitted.id(),"Duplicate order; your money stays on your account"));
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("54000");
    }

    @Test void aPendingNoticeCannotBypassApprovalAfterTheOrderChanges(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var o=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(o.id(),null));
        UUID notice=tellPaid(portal,o,"54000","CHANGED-"+Ids.newToken());
        // A pending notice may outlive the approved order version (or have been raised under the old pay-first rule).
        jdbc.sql("UPDATE sales.orders SET status='SUBMITTED' WHERE id=:id").param("id",o.id()).update();
        assertRule(()->verifyPaid(notice,"54000"),"ORDER_NOT_APPROVED");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT receipt_id FROM sales.payment_notices WHERE id=:id").param("id",notice).query(UUID.class).optional()).isEmpty();
        as(MANAGER,()->orders.approve(o.id(),null));
        verifyPaid(notice,"54000");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
    }

    /** Orders paid before approval under the earlier rule: the money returns to the account and approval takes it. */
    @Test void moneyOnAccountBeforeApprovalPaysABankTransferOrderOnlyWhenTheDistributorChooses(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        as(CASHIER,()->receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(),"BANK_TRANSFER",new BigDecimal("54000"),null,null,null,null,"EARLIER-"+Ids.newToken(),null,OffsetDateTime.now(),null,List.of(),null,null)));
        assertThat(orders.get(order.id()).reservationId()).isNull();
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
        assertThat(loading.forOrder(order.id())).isEmpty();
        assertThat(as(portal,()->orders.payFromWallet(order.id())).status()).isEqualTo("CONFIRMED");
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("54000");
        assertThat(loading.forOrder(order.id())).hasSize(1);
    }

    @Test void simultaneousCashierConfirmationsCannotPostTwice() throws Exception {
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(order.id(),null));
        UUID notice=tellPaid(portal,order,"54000","CONCURRENT-"+Ids.newToken());
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var start=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Map<String,Object>> action=()->{start.await();return verifyPaid(notice,"54000");};
            var a=pool.submit(action);var b=pool.submit(action);start.countDown();
            assertThat(a.get(10,java.util.concurrent.TimeUnit.SECONDS).get("receipt_id")).isEqualTo(b.get(10,java.util.concurrent.TimeUnit.SECONDS).get("receipt_id"));
        }
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE payment_id=:p").param("p","order-notice:"+notice).query(Long.class).single()).isEqualTo(1);
    }

    @Test void mobileMoneyProviderAndVerifiedAmountAreCheckedBeforePosting(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(withPayment(order(c,600,true),"MOMO")));as(MANAGER,()->orders.approve(order.id(),null));
        UUID notice=(UUID)as(portal,()->distributors.paymentNotice(order.id(),new com.pms.finance.sales.internal.DistributorService.NoticeInput(new BigDecimal("54000"),"MOMO","TEL-"+Ids.newToken(),LocalDate.now()),"proof.pdf","application/pdf","%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).get("id");
        assertRule(()->verifyPaid(notice,"54000"),"RECEIPT_METHOD");
        assertRule(()->as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal("27000"),"TELECEL_CASH",null,null))),"NOTE_REQUIRED");
        assertThat(receivables.depositBalance(c.id())).isEqualByComparingTo("0");
        var result=as(CASHIER,()->paymentVerification.decide(notice,new com.pms.finance.sales.internal.OrderPaymentVerification.Decision("CONFIRMED",new BigDecimal("54000"),"TELECEL_CASH",null,"Checked provider statement")));
        assertThat(jdbc.sql("SELECT method FROM receivables.receipts WHERE id=:id").param("id",result.get("receipt_id")).query(String.class).single()).isEqualTo("TELECEL_CASH");
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
    }

    @Test void reversedClearedFundsBlockLoadingEvenAfterAnOrderWasConfirmed(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(order.id(),null));
        UUID notice=tellPaid(portal,order,"54000","REVERSED-"+Ids.newToken());var found=verifyPaid(notice,"54000");
        clearForLoading(portal,order,"GC-REVERSED");
        UUID posting=jdbc.sql("SELECT posted_entry_id FROM receivables.receipts WHERE id=:id").param("id",found.get("receipt_id")).query(UUID.class).single();
        as(FINANCE,()->new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx->ledger.reverse(posting,LocalDate.now(),"Test returned bank transfer")));
        var slip=loading.forOrder(order.id()).getFirst();
        assertRule(()->loading.weighedIn(slip.slipNo(),new LoadingService.WeighIn("GC-REVERSED",new BigDecimal("15000"),"WB-REVERSED",null)),"PAYMENT_NOT_CLEARED");
        assertThat(loading.gate(slip.slipNo()).problems()).anyMatch(p->p.contains("Cleared payment"));
    }

    /* ------------------------------------------------------------ the distributor's order across the weighbridge */

    @Autowired com.pms.finance.weighbridge.internal.Tickets weighbridge;
    static final CurrentUser SCALE_SOFTWARE = new CurrentUser("svc-weighbridge-software", "service-account-weighbridge-service", "Weighbridge software", null,
            Set.of(), Set.of(), Set.of("finance.inventory.write"), null, "weighbridge-service", "1", true);
    static final CurrentUser OPERATOR = person("t-wb-operator", "Ama Owusu", Roles.WEIGHBRIDGE_OPERATOR, null);

    @Test void aPaidPortalOrderIsLoadedDispatchedAndBilledByTheWeighbridgeAloneAndTheDistributorConfirmsIt(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(order.id(),new Sales.DecisionInput(null,LocalDate.now(),null)));
        assertThat(orders.get(order.id()).status()).as("approved, waiting for the money").isEqualTo("CREDIT_HOLD");
        UUID notice=tellPaid(portal,order,"54000","AUTO-"+Ids.newToken());
        var found=verifyPaid(notice,"54000");
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
        String reg="GP "+(1000+new java.util.Random().nextInt(9000))+"-26";
        clearForLoading(portal,order,reg);
        var slip=loading.forOrder(order.id()).getFirst();

        // The weighbridge sees only that sales cleared the load: the payment's figures stay with sales and finance.
        var gate=(com.pms.finance.sales.LoadingApi.GateCheck)weighbridge.lookupSlip(slip.slipNo()).get("gate");
        assertThat(gate.mayEnter()).isTrue();
        assertThat(gate.cleared()).isTrue();
        assertThat(gate.problems()).isEmpty();
        assertThat(loading.gate(slip.slipNo()).payment().receipts()).singleElement().satisfies(r->assertThat(r.receiptNo()).isEqualTo(found.get("receipt_no")));
        assertThat((String) found.get("receipt_no")).matches("GCGL-RCT-\\d{4}-\\d{6}");

        // Weighed in empty, then out full: nobody marks it loaded, the weigh-out does, then dispatches and bills it.
        String no="TST"+java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000L,9_999_999_999L);
        var in=as(SCALE_SOFTWARE,()->weighbridge.ingest(scaleTicket(no,reg,null,"15000")));
        assertThat(in.outcome()).isEqualTo("WEIGHED_IN");
        var out=as(SCALE_SOFTWARE,()->weighbridge.ingest(scaleTicket(no,reg,"45000",null)));
        assertThat(out.outcome()).isEqualTo("DISPATCHED");
        Sales.SlipView gone=loading.get(slip.id());
        assertThat(gone.status()).isEqualTo("DISPATCHED");
        assertThat(gone.loadedAt()).isNotNull();
        assertThat(gone.bagsLoaded()).isEqualByComparingTo("600");
        // Weighed out is not sold yet: the truck is invoiced as the gate lets it out.
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module='sales' AND source_ref=:s").param("s",slip.slipNo()).query(Long.class).single()).isZero();
        as(WEIGHBRIDGE,()->{loading.left(slip.slipNo(),java.time.OffsetDateTime.now());return null;});
        assertThat(jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module='sales' AND source_ref=:s").param("s",slip.slipNo()).query(Long.class).single()).isEqualTo(1);
        // Scanned again, the slip says when the truck left the way people say it.
        assertThat(loading.gate(slip.slipNo()).problems()).anyMatch(p->p.matches("This slip was already used: the truck left today at \\d\\d:\\d\\d\\."));

        // The distributor sees the truck weighed and gone, on the weighbridge's ticket, and confirms receipt.
        var seen=as(portal,()->reads.detail(order.id()));
        assertThat(seen.order().status()).isEqualTo("DISPATCHED");
        assertThat(seen.slips()).singleElement().satisfies(s->{
            assertThat(s.status()).isEqualTo("DISPATCHED");
            assertThat(s.weighbridgeTicket()).isEqualTo(no);
            assertThat(s.netKg()).isEqualByComparingTo("30000");
        });
        assertThat(seen.can().confirmReceipt()).isTrue();
        as(portal,()->orders.confirmReceipt(order.id()));
        assertThat(orders.get(order.id()).status()).isEqualTo("DELIVERED");
        assertThat(as(portal,()->reads.detail(order.id())).events()).extracting(Sales.EventView::kind)
                .containsSubsequence("APPROVED","PAYMENT_CONFIRMED","CONFIRMED","LOADING_STARTED","WEIGHED_IN","LOADED","DISPATCHED","DELIVERED");
    }

    @Test void anUnpaidTruckIsNotLoadedAndManualEntryShowsWhy(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        as(MANAGER,()->orders.approve(order.id(),new Sales.DecisionInput(null,LocalDate.now(),null)));
        UUID notice=tellPaid(portal,order,"54000","UNPAID-"+Ids.newToken());var found=verifyPaid(notice,"54000");
        String reg="GU "+(1000+new java.util.Random().nextInt(9000))+"-26";
        clearForLoading(portal,order,reg);
        // The bank returned the transfer after the order was sent for loading.
        UUID posting=jdbc.sql("SELECT posted_entry_id FROM receivables.receipts WHERE id=:id").param("id",found.get("receipt_id")).query(UUID.class).single();
        as(FINANCE,()->new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx->ledger.reverse(posting,LocalDate.now(),"Test returned bank transfer")));
        var slip=loading.forOrder(order.id()).getFirst();

        var gate=(com.pms.finance.sales.LoadingApi.GateCheck)weighbridge.lookupSlip(slip.slipNo()).get("gate");
        assertThat(gate.mayEnter()).isFalse();
        assertThat(gate.cleared()).isFalse();
        assertThat(gate.problems()).contains("Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.")
                .noneMatch(p->p.contains("GH₵"));
        // Sales and finance still see the figures.
        assertThat(loading.gate(slip.slipNo()).payment().shortfall()).isPositive();
        assertThat(loading.gate(slip.slipNo()).payment().message()).startsWith("Cleared payment is GH₵").contains("short of");

        // Manual entry refuses the truck, saying it is the payment.
        assertRule(()->as(OPERATOR,()->weighbridge.manual(new com.pms.finance.weighbridge.internal.Tickets.ManualEntry(reg,"DISPATCH",null,
                new BigDecimal("15000"),slip.slipNo(),null,null,null,null,"Driver 1",null,null,"Weighbridge software offline",null,null,null,null,null,"t-"+Ids.newId(),null,"ENTRY"))),
                "PAYMENT_NOT_CLEARED");
        // The scale's own ticket is recorded but does not load it.
        var t=as(SCALE_SOFTWARE,()->weighbridge.ingest(scaleTicket("TST"+java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000L,9_999_999_999L),reg,null,"15000")));
        assertThat(t.outcome()).isEqualTo("NOT_CLEARED");
        assertThat(t.outcomeNote()).contains("the payment isn't confirmed yet").doesNotContain("GH₵");
        assertThat(loading.get(slip.id()).status()).isEqualTo("ISSUED");
    }

    private static com.pms.finance.weighbridge.internal.Tickets.ScaleTicket scaleTicket(String no,String reg,String gross,String tare){
        return new com.pms.finance.weighbridge.internal.Tickets.ScaleTicket(no,null,reg,"DISPATCH",gross==null?null:new BigDecimal(gross),
                tare==null?null:new BigDecimal(tare),gross!=null?"EXITED":"PENDING",null,null,null,null,null,null,null,null,null,null,"Tsopoli",null);
    }

    @Test void anApprovedReceiptReversalSuspendsUnusedSlipsAndANewPaymentCanResumeTheOrder(){
        CustomerView c=distributor("PREPAID");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(order.id(),null));
        UUID notice=tellPaid(portal,order,"54000","RETURNED-"+Ids.newToken());var found=verifyPaid(notice,"54000");
        var original=loading.forOrder(order.id()).getFirst();
        var request=as(FINANCE,()->receiptService.requestReversal((UUID)found.get("receipt_id"),"Bank returned the transfer"));
        var approver=person("test-finance-manager","Finance manager",Roles.FINANCE_MANAGER,null);
        as(approver,()->approvals.decide(request.id(),true,"Verified bank return"));
        waitFor(()->"CREDIT_HOLD".equals(orders.get(order.id()).status()));
        assertThat(loading.get(original.id()).status()).isEqualTo("CANCELLED");
        assertThat(as(portal,()->reads.detail(order.id())).notices().getFirst().status()).isEqualTo("REVERSED");
        assertRule(()->verifyPaid(notice,"54000"),"PAYMENT_REVERSED");
        UUID replacement=tellPaid(portal,order,"54000","REPLACEMENT-"+Ids.newToken());verifyPaid(replacement,"54000");
        assertThat(orders.get(order.id()).status()).isEqualTo("CONFIRMED");
        assertThat(loading.forOrder(order.id())).hasSize(2).filteredOn(s->"ISSUED".equals(s.status())).hasSize(1);
        assertThat(loading.gate(original.slipNo()).mayEnter()).isFalse();
    }

    @Test void changingAnApprovedOrderRefreshesItsProformaAndIssuesNewSlipsWithoutSequenceConflicts(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));as(MANAGER,()->orders.approve(order.id(),null));
        var original=loading.forOrder(order.id()).getFirst();
        var changed=as(portal,()->orders.update(order.id(),order(c,1200,true)));
        assertThat(changed.status()).isEqualTo("SUBMITTED");assertThat(changed.proformaDocId()).isNotEqualTo(order.proformaDocId());
        assertThat(loading.get(original.id()).status()).isEqualTo("CANCELLED");
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CONFIRMED");
        assertThat(loading.forOrder(order.id())).hasSize(3).filteredOn(s->"ISSUED".equals(s.status())).hasSize(2);
        assertThat(loading.forOrder(order.id())).extracting(Sales.SlipView::truckSeq).doesNotHaveDuplicates();
    }

    @Test void anApprovedOrderChangedAfterwardsShowsTheManagerWhatChangedAgainstWhatTheyApprovedUntilTheyDecide(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        var order=as(portal,()->orders.create(order(c,600,true)));
        assertThat(as(MANAGER,()->orders.approve(order.id(),null)).order().status()).isEqualTo("CONFIRMED");
        assertThat(as(MANAGER,()->reads.detail(order.id())).amendment()).isNull();

        // The distributor doubles it and moves the day: back in the manager's queue, marked, with each change against the approval.
        var in=order(c,1200,true);
        var later=new Sales.OrderInput(in.customerId(),in.lines(),in.collection(),in.siteId(),tomorrow.plusDays(1),in.paymentMethod(),"Two more trucks",in.submit());
        var changed=as(portal,()->orders.update(order.id(),later));
        assertThat(changed.status()).isEqualTo("SUBMITTED");
        assertThat(changed.scheduledDate()).as("the manager chooses the day again").isNull();
        var item=as(MANAGER,()->reads.queue()).stream().filter(q->q.order().id().equals(order.id())).findFirst().orElseThrow();
        assertThat(item.clear()).as("decided on its own, never in a batch").isFalse();
        assertThat(item.amendment()).isNotNull();
        assertThat(item.amendment().by()).isNotBlank();
        assertThat(item.amendment().at()).isNotNull();
        assertThat(item.amendment().changes()).extracting(c2->c2.what()+": "+c2.before()+" → "+c2.after()).contains(
                "Test cement 42.5R, 50 kg: 600 bags → 1,200 bags", "Pickup day: "+day(tomorrow)+" → "+day(tomorrow.plusDays(1)), "Note: None → Two more trucks");
        assertThat(item.amendment().changes()).extracting(OrderChanges.Change::what).contains("Total");
        assertThat(as(portal,()->reads.detail(order.id())).events()).extracting(Sales.EventView::note)
                .anyMatch(n->n!=null&&n.startsWith("Changed after approval, so it needs approving again. Test cement 42.5R, 50 kg: 600 bags → 1,200 bags"));

        // Changed again before the manager looks: still against what they approved, not the last change.
        as(portal,()->orders.update(order.id(),new Sales.OrderInput(in.customerId(),List.of(new Sales.LineInput("CEM-SALES-50",BigDecimal.valueOf(900))),
                in.collection(),in.siteId(),tomorrow,in.paymentMethod(),null,in.submit())));
        assertThat(as(MANAGER,()->reads.detail(order.id())).amendment().changes()).extracting(c2->c2.what()+": "+c2.before()+" → "+c2.after())
                .contains("Test cement 42.5R, 50 kg: 600 bags → 900 bags").noneMatch(s->s.startsWith("Pickup day")||s.startsWith("Note"));

        // Approved again: the changes are dealt with, and the next change starts from this approval.
        as(MANAGER,()->orders.approve(order.id(),null));
        assertThat(as(MANAGER,()->reads.detail(order.id())).amendment()).isNull();
        assertThat(as(MANAGER,()->reads.queue())).noneMatch(q->q.order().id().equals(order.id()));
        as(portal,()->orders.update(order.id(),order(c,600,true)));
        assertThat(as(MANAGER,()->reads.detail(order.id())).amendment().changes()).extracting(c2->c2.what()+": "+c2.before()+" → "+c2.after())
                .contains("Test cement 42.5R, 50 kg: 900 bags → 600 bags");

        // Rejected: nothing is left waiting.
        as(MANAGER,()->orders.reject(order.id(),"Plant is full that week"));
        assertThat(jdbc.sql("SELECT approved_snapshot IS NULL FROM sales.orders WHERE id=:id").param("id",order.id()).query(Boolean.class).single()).isTrue();
    }
    private static String day(LocalDate d){return d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy",java.util.Locale.UK));}

    private UUID savedTruck(CurrentUser portal,UUID customer,String registration,String kind,String capacity){
        return (UUID)as(portal,()->distributors.saveTruck(customer,null,new com.pms.finance.sales.internal.DistributorService.TruckInput(registration,kind,new BigDecimal(capacity),"Driver "+registration,"+233244000111"))).get("id");
    }
    private Sales.OrderInput withTrucks(Sales.OrderInput in,List<com.pms.finance.sales.internal.OrderTruckPlans.Selection> selected){
        return new Sales.OrderInput(in.customerId(),in.lines(),in.collection(),in.siteId(),in.requestedDate(),in.paymentMethod(),in.notes(),in.submit(),selected);
    }
    private com.pms.finance.sales.internal.OrderTruckPlans.Selection selectedTruck(int load,UUID truck){return new com.pms.finance.sales.internal.OrderTruckPlans.Selection("CEM-SALES-50",load,truck);}

    @Test void selectedTrucksPersistBeforeApprovalAndPopulateTheCorrectLoadingSlips(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        UUID one=savedTruck(portal,c.id(),"GR SELECT 1","FLATBED","30"),two=savedTruck(portal,c.id(),"GR SELECT 2","FLATBED","32");
        var draft=as(portal,()->orders.create(withTrucks(order(c,1200,false),List.of(selectedTruck(1,one),selectedTruck(2,two)))));
        assertThat(loading.forOrder(draft.id())).isEmpty();
        assertThat(as(portal,()->reads.detail(draft.id())).plannedTrucks()).extracting(t->t.truckId()).containsExactly(one,two);
        var submitted=as(portal,()->orders.submit(draft.id()));assertThat(submitted.proformaDocId()).isNotNull();
        as(MANAGER,()->orders.approve(draft.id(),null));
        assertThat(loading.forOrder(draft.id())).extracting(Sales.SlipView::truckId).containsExactly(one,two);
        assertThat(loading.forOrder(draft.id())).extracting(Sales.SlipView::vehicleReg).containsExactly("GR SELECT 1","GR SELECT 2");
        assertThat(loading.forOrder(draft.id())).allMatch(s->s.driverName()!=null&&s.driverPhone()!=null);
    }

    @Test void truckSelectionRejectsOtherAccountsDuplicatesWrongTypesAndInsufficientCapacity(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        CustomerView other=distributor("ACCOUNT");CurrentUser otherPortal=portalUser(other);
        UUID own=savedTruck(portal,c.id(),"OWN SELECT","FLATBED","30"),foreign=savedTruck(otherPortal,other.id(),"OTHER SELECT","FLATBED","30"),small=savedTruck(portal,c.id(),"SMALL SELECT","FLATBED","20"),tanker=savedTruck(portal,c.id(),"TANK SELECT","TANKER","35");
        assertRule(()->as(portal,()->orders.create(withTrucks(order(c,600,true),List.of(selectedTruck(1,foreign))))),"TRUCK_UNAVAILABLE");
        assertRule(()->as(portal,()->orders.create(withTrucks(order(c,1200,true),List.of(selectedTruck(1,own),selectedTruck(2,own))))),"DUPLICATE_TRUCK");
        assertRule(()->as(portal,()->orders.create(withTrucks(order(c,600,true),List.of(selectedTruck(1,small))))),"TRUCK_CAPACITY");
        assertRule(()->as(portal,()->orders.create(withTrucks(order(c,600,true),List.of(selectedTruck(1,tanker))))),"TRUCK_KIND");
        assertRule(()->as(portal,()->orders.create(withTrucks(order(c,600,true),List.of(selectedTruck(2,own))))),"TRUCK_LOAD");
    }

    @Test void truckChoicesSurviveEditingAndAreRevalidatedWhenApprovalIssuesTheSlips(){
        CustomerView c=distributor("ACCOUNT");CurrentUser portal=portalUser(c);
        UUID one=savedTruck(portal,c.id(),"EDIT SELECT 1","FLATBED","30"),two=savedTruck(portal,c.id(),"EDIT SELECT 2","FLATBED","30");
        var draft=as(portal,()->orders.create(withTrucks(order(c,1200,false),List.of(selectedTruck(1,one),selectedTruck(2,two)))));
        as(portal,()->orders.update(draft.id(),order(c,600,false)));
        assertThat(as(portal,()->reads.detail(draft.id())).plannedTrucks()).extracting(t->t.truckId()).containsExactly(one);
        as(portal,()->orders.submit(draft.id()));
        as(portal,()->{distributors.removeTruck(c.id(),one);return null;});
        assertRule(()->as(MANAGER,()->orders.approve(draft.id(),null)),"TRUCK_UNAVAILABLE");
        assertThat(orders.get(draft.id()).status()).isEqualTo("SUBMITTED");assertThat(loading.forOrder(draft.id())).isEmpty();
        as(portal,()->orders.update(draft.id(),withTrucks(order(c,600,true),List.of(selectedTruck(1,two)))));
        as(MANAGER,()->orders.approve(draft.id(),null));
        assertThat(loading.forOrder(draft.id())).extracting(Sales.SlipView::truckId).containsExactly(two);
    }

    private CustomerView distributor(String type) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Test distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, "ACCOUNT".equals(type) ? 30 : 0, "ACCOUNT".equals(type) ? new BigDecimal("1000000") : BigDecimal.ZERO,
                "PER_DELIVERY", priceList, true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    /** Names a truck on every open slip: paid and approved, the trucks may then come to the gate. */
    private void clearForLoading(CurrentUser portal, Sales.OrderView o, String... regs) {
        List<Sales.SlipView> open = loading.forOrder(o.id()).stream().filter(x -> "ISSUED".equals(x.status())).toList();
        List<Sales.TruckAssignment> trucks = new java.util.ArrayList<>();
        for (int i = 0; i < open.size(); i++) {
            trucks.add(new Sales.TruckAssignment(open.get(i).id(), null, regs[Math.min(i, regs.length - 1)] + (i < regs.length ? "" : "-" + i), "Driver " + (i + 1), null));
        }
        as(portal, () -> orders.assignTrucks(o.id(), trucks));
    }

    private void assign(CustomerView c, CurrentUser officer) {
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", officer.id()).param("n", officer.displayName()).update();
    }

    private Sales.OrderInput order(CustomerView c, int bags, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                tomorrow, "ACCOUNT".equals(c.accountType()) ? null : "BANK_TRANSFER", null, submit);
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
