package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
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
 * A Golden Cement truck delivering to the distributor's site leaves the plant without an invoice. Its load is invoiced when the
 * distributor confirms the delivery, or by itself some hours after the driver records it. A distributor's own truck is still
 * invoiced as it leaves.
 */
@SpringBootTest
@ActiveProfiles("test")
class CompanyDeliveriesIntegrationTest {

    static final String SKU = "CEM-COMPANY-50";
    static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    static final CurrentUser FINANCE = person("t-fin-company", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager-company", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser PLANT = CurrentUser.system("Test plant");

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired LoadingService loading;
    @Autowired LoadingApi loadingApi;
    @Autowired CompanyDeliveries deliveries;
    @Autowired BillingApi billing;
    @Autowired SettingsService settings;
    @MockitoBean StaffApi staff;

    UUID priceList;
    final LocalDate today = LocalDate.now(ACCRA);

    @org.junit.jupiter.api.AfterEach void restoreAutoApproval() {
        as(CurrentUser.system("Test cleanup"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
    }

    @Autowired com.pms.finance.platform.settings.SettingsService autoApproval;
    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Manager approval test"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput(SKU, "Test cement 42.5R, 50 kg (company trucks)", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE", "TONNE",
                    null, null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-B", "Delivery, Zone B", "SERVICE", "TONNE",
                    null, null, "STD", true, "PRODUCTS"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-COMPANY'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-COMPANY', 'Test company truck prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from) VALUES
                        (:a, :l, :sku, 'BAG', 0, 75.00, '2025-01-01'),
                        (:b, :l, 'SVC-HAUL-ZONE-A', 'TONNE', 0, 50.00, '2025-01-01')
                    """).param("a", Ids.newId()).param("b", Ids.newId()).param("l", id).param("sku", SKU).update();
            return id;
        });
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                SELECT :i, :l, 'SVC-HAUL-ZONE-B', 'TONNE', 0, 80.00, '2025-01-01'
                WHERE NOT EXISTS (SELECT 1 FROM pricing.price_list_items WHERE price_list_id = :l AND sku = 'SVC-HAUL-ZONE-B')
                """).param("i", Ids.newId()).param("l", priceList).update();
    }

    @Test
    void eachTruckCanGoToItsOwnSiteAndDeliveryIsPricedByEachSitesZone() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        UUID kasoa = site(c, "Kasoa depot", "A");
        UUID tema = site(c, "Tema yard", "B");
        BigDecimal perTruck = BigDecimal.valueOf(settings.integer(SettingKey.SALES_TRUCK_MAX_BAGS));
        List<OrderLoadSites.LoadSite> split = List.of(new OrderLoadSites.LoadSite(SKU, 1, kasoa), new OrderLoadSites.LoadSite(SKU, 2, tema));
        Sales.OrderView o = as(me, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, perTruck.multiply(BigDecimal.TWO))),
                "DELIVERY", null, today.plusDays(1), null, null, true, null, null, split)));
        // The order's site is the first truck's; delivery is one line per zone, for the tonnes going there.
        assertThat(orders.get(o.id()).siteId()).isEqualTo(kasoa);
        List<Sales.LineView> haul = orders.lines(o.id()).stream().filter(l -> "DELIVERY".equals(l.kind())).toList();
        assertThat(haul).extracting(Sales.LineView::sku).containsExactly("SVC-HAUL-ZONE-A", "SVC-HAUL-ZONE-B");
        BigDecimal truckTonnes = orders.get(o.id()).tonnes().divide(BigDecimal.TWO);
        assertThat(haul).allSatisfy(l -> assertThat(l.quantity()).isEqualByComparingTo(truckTonnes));
        assertThat(haul.get(1).unitPrice()).isEqualByComparingTo("80.00");

        as(MANAGER, () -> orders.approve(o.id(), null));
        List<Sales.SlipView> slips = loading.forOrder(o.id()).stream().sorted(java.util.Comparator.comparing(Sales.SlipView::loadIndex)).toList();
        assertThat(slips).extracting(Sales.SlipView::siteName).containsExactly("Kasoa depot", "Tema yard");

        // The second truck is billed delivery at Zone B's price.
        LoadingApi.Slip first = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg("GC"), "Kofi Driver", "0240000006"));
        LoadingApi.Slip second = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg("GC"), "Yaw Driver", "0240000007"));
        assertThat(second.id()).isEqualTo(slips.get(1).id());
        weighOut(first.id());
        weighOut(second.id());
        as(me, () -> deliveries.confirm(o.id(), second.id()));
        assertThat(jdbc.sql("SELECT sku FROM billing.billable_items WHERE source_ref = :r ORDER BY line_no").param("r", second.slipNo()).query(String.class).list())
                .containsExactly(SKU, "SVC-HAUL-ZONE-B");

        // All to one site: one delivery line, as before; a site on another account is refused.
        Sales.OrderView same = as(me, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, perTruck.multiply(BigDecimal.TWO))),
                "DELIVERY", tema, today.plusDays(1), null, null, false)));
        assertThat(orders.lines(same.id()).stream().filter(l -> "DELIVERY".equals(l.kind())).map(Sales.LineView::sku).toList()).containsExactly("SVC-HAUL-ZONE-B");
        UUID elsewhere = site(distributor(), "Someone else's yard", "A");
        assertRule(() -> as(me, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, perTruck.multiply(BigDecimal.TWO))),
                "DELIVERY", kasoa, today.plusDays(1), null, null, false, null, null, List.of(new OrderLoadSites.LoadSite(SKU, 2, elsewhere))))), "UNKNOWN_SITE");
    }

    @Test
    void aGoldenCementDeliveryIsInvoicedWhenTheDistributorConfirmsIt() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        Sales.OrderView o = deliveryOrder(c, me, 2);
        String reg1 = reg("GC");
        String reg2 = reg("GC");
        LoadingApi.Slip booked1 = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg1, "Kofi Driver", "0240000001"));
        LoadingApi.Slip booked2 = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg2, "Yaw Driver", "0240000002"));
        assertThat(booked1.companyTruck()).isTrue();
        // The distributor can't swap a Golden Cement truck for their own.
        assertRule(() -> as(me, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(booked1.id(), null, "GR 1111-20", null, null, null, null)))),
                "COMPANY_TRUCK");

        // Out of the plant with no invoice: nothing reaches billing yet.
        LoadingService.WeighOutResult out1 = weighOut(booked1.id());
        assertThat(out1.held()).isFalse();
        assertThat(out1.invoiceNo()).isNull();
        assertThat(slip(booked1.id())).satisfies(s -> {
            assertThat(s.status()).isEqualTo("DISPATCHED");
            assertThat(s.companyTruck()).isTrue();
            assertThat(s.invoiceId()).isNull();
        });
        assertThat(billableItems(booked1.slipNo())).isZero();
        weighOut(booked2.id());
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");
        assertThat(billing.invoicesForOrder(o.orderNo())).isEmpty();

        // The driver's report alone neither invoices nor delivers.
        as(PLANT, () -> { loadingApi.deliveredToSite(booked1.slipNo(), "Ama Mensah", OffsetDateTime.now(), "Offloaded at bay 2"); return null; });
        assertThat(slip(booked1.id())).satisfies(s -> {
            assertThat(s.driverDeliveredAt()).isNotNull();
            assertThat(s.driverReceivedBy()).isEqualTo("Ama Mensah");
            assertThat(s.invoiceId()).isNull();
        });
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED");

        // Only the distributor confirms, and only once; then the load is invoiced.
        CurrentUser stranger = portalUser(distributor());
        assertThatThrownBy(() -> as(stranger, () -> deliveries.confirm(o.id(), booked1.id()))).isInstanceOf(NotFoundException.class);
        Sales.SlipView confirmed = as(me, () -> deliveries.confirm(o.id(), booked1.id()));
        assertThat(confirmed.invoiceNo()).isNotNull();
        assertThat(confirmed.deliveryConfirmedBy()).isEqualTo(me.label());
        assertThat(confirmed.deliveryAutoConfirmed()).isFalse();
        assertThat(confirmed.receivedAt()).isNotNull();
        assertThat(billing.invoicesForOrder(o.orderNo())).hasSize(1);
        assertRule(() -> as(me, () -> deliveries.confirm(o.id(), booked1.id())), "ALREADY_CONFIRMED");
        assertThat(orders.get(o.id()).status()).isEqualTo("DISPATCHED"); // the second truck is still waiting

        // Confirming receipt of the whole order confirms and invoices the truck still waiting.
        Sales.OrderView done = as(me, () -> deliveries.confirmReceipt(o.id()));
        assertThat(done.status()).isEqualTo("DELIVERED");
        assertThat(slip(booked2.id())).satisfies(s -> {
            assertThat(s.invoiceNo()).isNotNull();
            assertThat(s.deliveryConfirmedAt()).isNotNull();
        });
        assertThat(billing.invoicesForOrder(o.orderNo())).hasSize(2);
        assertThat(eventKinds(o.id())).contains("DELIVERED_TO_SITE", "DELIVERY_CONFIRMED");
    }

    @Test
    void anUnconfirmedDeliveryIsInvoicedByItselfAfterTheSetHours() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        Sales.OrderView o = deliveryOrder(c, me, 1);
        LoadingApi.Slip booked = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg("GC"), "Kofi Driver", "0240000003"));
        weighOut(booked.id());
        as(PLANT, () -> { loadingApi.deliveredToSite(booked.slipNo(), "Ama Mensah", OffsetDateTime.now(), null); return null; });
        assertThat(deliveries.overdue()).doesNotContain(booked.id());

        int hours = settings.integer(SettingKey.SALES_DELIVERY_AUTO_INVOICE_HOURS);
        jdbc.sql("UPDATE sales.loading_slips SET driver_delivered_at = now() - make_interval(hours => :h + 1) WHERE id = :id")
                .param("h", hours).param("id", booked.id()).update();
        assertThat(deliveries.overdue()).contains(booked.id());
        as(PLANT, () -> { deliveries.autoConfirm(booked.id()); return null; });

        assertThat(slip(booked.id())).satisfies(s -> {
            assertThat(s.invoiceNo()).isNotNull();
            assertThat(s.deliveryAutoConfirmed()).isTrue();
            assertThat(s.deliveryConfirmedBy()).contains(hours + " hours after the driver's report");
        });
        assertThat(orders.get(o.id()).status()).isEqualTo("DELIVERED");
        assertThat(eventKinds(o.id())).contains("DELIVERY_AUTO_INVOICED");
        assertThat(deliveries.overdue()).doesNotContain(booked.id());
    }

    @Test
    void withNoDriverReportTheDeliveryIsInvoicedAfterTheDeliveredDays() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        Sales.OrderView o = deliveryOrder(c, me, 1);
        LoadingApi.Slip booked = as(PLANT, () -> loadingApi.assignCompanyTruck(o.id(), reg("GC"), "Kofi Driver", "0240000004"));
        weighOut(booked.id());
        int days = settings.integer(SettingKey.SALES_AUTO_DELIVERED_DAYS);
        jdbc.sql("UPDATE sales.loading_slips SET dispatched_at = now() - make_interval(days => :d + 1) WHERE id = :id")
                .param("d", days).param("id", booked.id()).update();
        assertThat(deliveries.overdue()).contains(booked.id());
        as(PLANT, () -> { deliveries.autoConfirm(booked.id()); return null; });
        assertThat(slip(booked.id())).satisfies(s -> {
            assertThat(s.invoiceNo()).isNotNull();
            assertThat(s.deliveryConfirmedBy()).contains(days + " days after dispatch");
        });
        assertThat(orders.get(o.id()).status()).isEqualTo("DELIVERED");
    }

    @Test
    void aDistributorsOwnTruckIsStillInvoicedAsItLeaves() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        Sales.OrderView o = deliveryOrder(c, me, 1);
        Sales.SlipView s = loading.forOrder(o.id()).getFirst();
        as(me, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(s.id(), null, reg("GR"), "Own Driver", "0240000005", null, null))));
        assertThat(slip(s.id()).companyTruck()).isFalse();
        LoadingService.WeighOutResult out = weighOut(s.id());
        assertThat(out.invoiceNo()).as("weighed out is not sold: no invoice yet").isNull();
        // The gate lets it out: it is sold, and invoiced, now.
        as(PLANT, () -> { loading.left(s.slipNo(), java.time.OffsetDateTime.now()); return null; });
        assertThat(slip(s.id()).invoiceNo()).isNotNull();
        assertRule(() -> as(me, () -> deliveries.confirm(o.id(), s.id())), "NOT_COMPANY_TRUCK");
    }

    @Test
    void aTruckWhoseInvoiceWasQueuedAtAnEarlierWeighOutIsInvoicedAsTheGateLetsItOut() {
        CustomerView c = distributor();
        CurrentUser me = portalUser(c);
        Sales.OrderView o = deliveryOrder(c, me, 1);
        Sales.SlipView s = loading.forOrder(o.id()).getFirst();
        as(me, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(s.id(), null, reg("GR"), "Own Driver", "0240000006", null, null))));
        weighOut(s.id());
        // Before trucks were invoiced at the gate, a weigh-out whose invoice couldn't be issued left its items waiting for finance.
        refuseInvoices(c);
        BillingApi.IntakeResult queued;
        try {
            queued = as(PLANT, () -> loading.bill(slip(s.id()), orders.get(o.id()), OffsetDateTime.now(), null, java.util.Map.of()));
        } finally {
            allowInvoices();
        }
        assertThat(queued.status()).isEqualTo("QUEUED_FOR_BILLING");
        Supplier<Long> items = () -> jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_module = 'sales' AND source_ref = :s")
                .param("s", s.slipNo()).query(Long.class).single();
        long recorded = items.get();
        assertThat(recorded).isPositive();
        // Letting it out issues that invoice from the items already recorded: nothing is recorded twice.
        as(PLANT, () -> { loading.left(s.slipNo(), OffsetDateTime.now()); return null; });
        String invoiceNo = slip(s.id()).invoiceNo();
        assertThat(invoiceNo).isNotNull();
        assertThat(items.get()).isEqualTo(recorded);
        assertThat(jdbc.sql("SELECT status FROM billing.invoices WHERE invoice_no = :n").param("n", invoiceNo).query(String.class).single()).isEqualTo("ISSUED");
    }

    /* ---------------------------------------------------------------- helpers */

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

    private UUID site(CustomerView c, String name, String zone) {
        UUID site = Ids.newId();
        jdbc.sql("INSERT INTO sales.delivery_sites (id, customer_id, name, address, zone) VALUES (:id, :c, :n, 'Old Market Road', :z)")
                .param("id", site).param("c", c.id()).param("n", name).param("z", zone).update();
        return site;
    }

    private Sales.OrderView deliveryOrder(CustomerView c, CurrentUser me, int trucks) {
        UUID site = site(c, "Kasoa depot", "A");
        BigDecimal bags = BigDecimal.valueOf((long) trucks * settings.integer(SettingKey.SALES_TRUCK_MAX_BAGS));
        Sales.OrderView o = as(me, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, bags)), "DELIVERY", site,
                today.plusDays(1), null, null, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        return o;
    }

    /** At the plant: weighed in empty, loaded and weighed out at the slip's own weight. */
    private LoadingService.WeighOutResult weighOut(UUID slipId) {
        Sales.SlipView s = slip(slipId);
        jdbc.sql("UPDATE sales.loading_slips SET status = 'WEIGHED_IN', tare_kg = 14000, weighed_in_at = now(), bags_loaded = quantity WHERE id = :id")
                .param("id", slipId).update();
        BigDecimal gross = new BigDecimal("14000").add(s.tonnes().multiply(new BigDecimal("1000")));
        return as(PLANT, () -> loading.weighedOut(s.slipNo(), new LoadingService.WeighOut(gross, null, "T-" + Ids.newToken().substring(0, 6), OffsetDateTime.now())));
    }

    private Sales.SlipView slip(UUID id) {
        return loading.get(id);
    }

    private long billableItems(String slipNo) {
        return jdbc.sql("SELECT count(*) FROM billing.billable_items WHERE source_ref = :r").param("r", slipNo).query(Long.class).single();
    }

    private List<String> eventKinds(UUID orderId) {
        return jdbc.sql("SELECT kind FROM sales.order_events WHERE order_id = :o").param("o", orderId).query(String.class).list();
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Company truck distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-portal-company-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(),
                "finance-web", "1", false);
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
