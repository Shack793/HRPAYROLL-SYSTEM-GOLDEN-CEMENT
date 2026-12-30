package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.DistributorService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.OrderTruckPlans;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Orders go onto trucks of 800–1,000 bags, shared evenly (anything over 1,000 bags is two or more trucks), and bulk
 * cement onto the 30 t and 50 t tankers the distributor chooses. Each truck gets its own loading slip.
 */
@SpringBootTest
@ActiveProfiles("test")
class TruckLoadsIntegrationTest {

    static final CurrentUser FINANCE = person("t-tl-fin", "Truck Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser SALES_MANAGER = person("t-tl-sm", "Truck Sales Manager", Roles.SALES_MANAGER);
    static final CurrentUser SALES_OFFICER = person("t-tl-so", "Truck Sales Officer", Roles.SALES_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired com.pms.finance.fleet.FleetApi companyFleet;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired DistributorService distributors;
    @Autowired TestTruckRules truckRules;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void setUp() {
        truckRules.real();
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-TL-50", "Truck test cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            pricing.upsertProduct(new PricingService.ProductInput("CEM-TL-BULK", "Truck test cement, bulk", "CEMENT_BULK", "TONNE",
                    null, null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TL-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TL-STD', 'Truck test prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-TL-50', 'BAG', 0, 100.00, '2025-01-01'), (:j, :l, 'CEM-TL-BULK', 'TONNE', 0, 1500.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("j", Ids.newId()).param("l", id).update();
            return id;
        });
        // A truckload is cheaper than a single bag or tonne, as on the distributors' price list.
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                SELECT :i, :l, 'CEM-TL-50', 'BAG', 800, 97.50, '2025-01-01'
                WHERE NOT EXISTS (SELECT 1 FROM pricing.price_list_items WHERE price_list_id = :l AND sku = 'CEM-TL-50' AND min_qty = 800)
                """).param("i", Ids.newId()).param("l", priceList).update();
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                SELECT :i, :l, 'CEM-TL-BULK', 'TONNE', 30, 1450.00, '2025-01-01'
                WHERE NOT EXISTS (SELECT 1 FROM pricing.price_list_items WHERE price_list_id = :l AND sku = 'CEM-TL-BULK' AND min_qty = 30)
                """).param("i", Ids.newId()).param("l", priceList).update();
        when(staff.withRole(anyString())).thenReturn(List.of());
    }

    @AfterEach
    void back() {
        truckRules.classic();
    }

    @Test
    void bagsAreSharedEvenlyOverTrucksOf800To1000() {
        CustomerView c = distributor();
        assertThat(loads(quote(c, 800))).containsExactly("800");
        assertThat(loads(quote(c, 1000))).containsExactly("1000");
        assertThat(loads(quote(c, 1800))).containsExactly("900", "900");
        Sales.Priced big = quote(c, 2500);
        assertThat(loads(big)).containsExactly("834", "833", "833");
        assertThat(big.trucks()).isEqualTo(3);
        assertThat(loads(quote(c, 5000))).hasSize(5).containsOnly("1000");
    }

    @Test
    void amountsThatDontFillTrucksAreRefusedWithWhatWouldWork() {
        CustomerView c = distributor();
        assertThatThrownBy(() -> quote(c, 799)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("At least 800 bags fill a truck.");
        assertThatThrownBy(() -> quote(c, 1500)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("1,500 bags can't be shared over trucks of 800 to 1,000 bags. Order 1,000 bags (1 truck) or 1,600 bags (2 trucks).");
        assertThatThrownBy(() -> quote(c, 2100)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Order 2,000 bags (2 trucks) or 2,400 bags (3 trucks)");
    }

    @Test
    void bulkGoesInThe30And50TonneTankersChosen() {
        CustomerView c = distributor();
        Sales.Priced chosen = quoteBulk(c, 130, List.of(new BigDecimal("50"), new BigDecimal("30"), new BigDecimal("50")));
        assertThat(loads(chosen)).containsExactly("50", "50", "30");
        assertThat(chosen.trucks()).isEqualTo(3);
        assertThat(chosen.tonnes()).isEqualByComparingTo("130");
        // Only the tonnes: the fewest tankers that make it exactly.
        assertThat(loads(quoteBulk(c, 110, null))).containsExactly("50", "30", "30");
        assertThat(loads(quoteBulk(c, 150, null))).containsExactly("50", "50", "50");
        assertRule(() -> quoteBulk(c, 35, List.of(new BigDecimal("35"))), "TANKER_SIZE");
        assertRule(() -> quoteBulk(c, 100, List.of(new BigDecimal("50"))), "TANKER_TOTAL");
        assertThatThrownBy(() -> quoteBulk(c, 70, null)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("70 t doesn't fill tankers of 30 t or 50 t. Order 60 t or 80 t.");
    }

    @Test
    void theCatalogTellsTheOrderScreenTheTruckSizes() {
        CustomerView c = distributor();
        List<Sales.CatalogItem> catalog = orders.catalog(c.id());
        Sales.CatalogItem bags = catalog.stream().filter(i -> i.sku().equals("CEM-TL-50")).findFirst().orElseThrow();
        Sales.CatalogItem bulk = catalog.stream().filter(i -> i.sku().equals("CEM-TL-BULK")).findFirst().orElseThrow();
        assertThat(bags.perTruck()).isEqualByComparingTo("1000");
        assertThat(bags.leastPerTruck()).isEqualByComparingTo("800");
        assertThat(bags.loadSizes()).isNull();
        assertThat(bulk.loadSizes()).extracting(BigDecimal::stripTrailingZeros).extracting(BigDecimal::toPlainString).containsExactly("30", "50");
    }

    /** 30 Dec: the order screen showed 80.00 a bag while the review charged 78.50, the price from 800 bags. */
    @Test
    void theCatalogShowsThePriceOfATruckloadTheOrderWillGetNotOfOneBag() {
        CustomerView c = distributor();
        List<Sales.CatalogItem> catalog = orders.catalog(c.id());
        Sales.CatalogItem bags = catalog.stream().filter(i -> i.sku().equals("CEM-TL-50")).findFirst().orElseThrow();
        Sales.CatalogItem bulk = catalog.stream().filter(i -> i.sku().equals("CEM-TL-BULK")).findFirst().orElseThrow();
        assertThat(bags.unitPrice()).isEqualByComparingTo("97.50");
        assertThat(bulk.unitPrice()).isEqualByComparingTo("1450.00");
        assertThat(quote(c, 800).lines().getFirst().unitPrice()).isEqualByComparingTo(bags.unitPrice());
        assertThat(quote(c, 1000).lines().getFirst().unitPrice()).isEqualByComparingTo(bags.unitPrice());
        assertThat(quoteBulk(c, 30, null).lines().getFirst().unitPrice()).isEqualByComparingTo(bulk.unitPrice());
    }

    @Test
    void eachTruckGetsItsOwnSlipAndTheOrderGoesToTheSalesManager() {
        CustomerView c = distributor();
        assign(c, SALES_OFFICER);
        Sales.OrderView o = as(SALES_OFFICER, () -> orders.create(order(c, 2500, true)));
        assertThat(o.status()).as("taken by sales: the sales manager decides").isEqualTo("SUBMITTED");
        assertThat(o.trucks()).isEqualTo(3);
        assertRule(() -> as(SALES_OFFICER, () -> orders.approve(o.id(), null)), "NOT_APPROVER");
        as(SALES_MANAGER, () -> orders.approve(o.id(), null));
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        List<BigDecimal> slips = jdbc.sql("SELECT quantity FROM sales.loading_slips WHERE order_id = :o ORDER BY truck_seq")
                .param("o", o.id()).query(BigDecimal.class).list();
        assertThat(slips).extracting(BigDecimal::stripTrailingZeros).extracting(BigDecimal::toPlainString).containsExactly("834", "833", "833");
    }

    @Test
    void anUnchangedQuantityKeepsItsTrucksAndAChangedOneFollowsTheRules() {
        CustomerView c = distributor();
        assign(c, SALES_OFFICER);
        // Placed while trucks took up to 600 bags.
        truckRules.classic();
        Sales.OrderView o = as(SALES_OFFICER, () -> orders.create(order(c, 600, false)));
        truckRules.real();
        as(SALES_OFFICER, () -> orders.update(o.id(), new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-TL-50", BigDecimal.valueOf(600))),
                "PICKUP", null, tomorrow.plusDays(1), null, "New day", false)));
        assertThat(lineLoads(o.id())).isEqualTo("600");
        assertThatThrownBy(() -> as(SALES_OFFICER, () -> orders.update(o.id(), order(c, 700, false))))
                .isInstanceOf(BusinessRuleException.class).hasMessage("At least 800 bags fill a truck.");
        as(SALES_OFFICER, () -> orders.update(o.id(), order(c, 1800, false)));
        assertThat(lineLoads(o.id())).isEqualTo("900,900");
    }

    @Test
    void aSavedTruckTooSmallForItsLoadCantBeNamed() {
        CustomerView c = distributor();
        CurrentUser portal = portalUser(c);
        DistributorService.TruckInput small = new DistributorService.TruckInput("GT " + (1000 + (int) (Math.random() * 8999)) + "-24", "FLATBED",
                new BigDecimal("30"), "Kojo Driver", "+233 24 555 0101");
        UUID truckId = (UUID) as(portal, () -> distributors.saveTruck(c.id(), null, small)).get("id");
        assertThat(truckId).isNotNull();
        Sales.OrderInput in = new Sales.OrderInput(null, List.of(new Sales.LineInput("CEM-TL-50", BigDecimal.valueOf(900))), "PICKUP", null,
                tomorrow, null, null, false, List.of(new OrderTruckPlans.Selection("CEM-TL-50", 1, truckId)));
        assertThatThrownBy(() -> as(portal, () -> orders.create(in))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot carry this load of 45 tonnes");
    }

    @Test
    void companyTransportIsSavedAndAnEditKeepsItUntilExplicitlyChanged() {
        CustomerView c = distributor();
        CurrentUser portal = portalUser(c);
        UUID site = (UUID) as(portal, () -> distributors.saveSite(null, null,
                new DistributorService.SiteInput("Transport test store", "Accra", null, "Greater Accra", null, null))).get("id");
        var lines = List.of(new Sales.LineInput("CEM-TL-50", BigDecimal.valueOf(900)));
        var input = new Sales.OrderInput(null, lines, "DELIVERY", site, tomorrow, null, null, false, List.of(), null, null, "COMPANY");
        Sales.OrderView o = as(portal, () -> orders.create(input));
        assertThat(orders.get(o.id()).transportSource()).isEqualTo("COMPANY");
        assertThat(jdbc.sql("SELECT count(*) FROM sales.order_trucks WHERE order_id=:o").param("o", o.id()).query(Integer.class).single()).isZero();
        as(portal, () -> orders.update(o.id(), new Sales.OrderInput(null, lines, "DELIVERY", site, tomorrow.plusDays(1), null, "Keep transport", false)));
        assertThat(orders.get(o.id()).transportSource()).isEqualTo("COMPANY");
        as(portal, () -> orders.update(o.id(), new Sales.OrderInput(null, lines, "PICKUP", null, tomorrow, null, null, false, List.of(), null, null, "OWN")));
        assertThat(orders.get(o.id()).transportSource()).isEqualTo("OWN");
        assertThatThrownBy(() -> as(portal, () -> orders.create(new Sales.OrderInput(null, lines, "PICKUP", null, tomorrow, null, null, false, List.of(), null, null, "COMPANY"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("delivery site");
    }

    @Test
    void companyAvailabilityExcludesMaintenanceAndExpiredVehicles() {
        UUID id = Ids.newId();
        String reg = "CT " + Ids.newToken().substring(0, 8).toUpperCase();
        jdbc.sql("INSERT INTO fleet.vehicles(id,fleet_no,reg_no,kind,capacity_t,roadworthy_until,insurance_until) VALUES(:id,:no,:reg,'FLATBED',50,CURRENT_DATE+30,CURRENT_DATE+30)")
                .param("id", id).param("no", reg).param("reg", reg).update();
        try {
            assertThat(companyFleet.availableDeliveryVehicles()).extracting(com.pms.finance.fleet.FleetApi.DeliveryVehicle::regNo).contains(reg);
            jdbc.sql("UPDATE fleet.vehicles SET status='MAINTENANCE' WHERE id=:id").param("id", id).update();
            assertThat(companyFleet.availableDeliveryVehicles()).extracting(com.pms.finance.fleet.FleetApi.DeliveryVehicle::regNo).doesNotContain(reg);
            jdbc.sql("UPDATE fleet.vehicles SET status='AVAILABLE',insurance_until=CURRENT_DATE-1 WHERE id=:id").param("id", id).update();
            assertThat(companyFleet.availableDeliveryVehicles()).extracting(com.pms.finance.fleet.FleetApi.DeliveryVehicle::regNo).doesNotContain(reg);
        } finally { jdbc.sql("UPDATE fleet.vehicles SET status='RETIRED' WHERE id=:id").param("id", id).update(); }
    }

    /* ================================================================ helpers */

    private Sales.Priced quote(CustomerView c, int bags) {
        return as(SALES_MANAGER, () -> orders.quote(order(c, bags, false)));
    }

    private Sales.Priced quoteBulk(CustomerView c, int tonnes, List<BigDecimal> tankers) {
        return as(SALES_MANAGER, () -> orders.quote(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-TL-BULK", BigDecimal.valueOf(tonnes), tankers)), "PICKUP", null, tomorrow, null, null, false)));
    }

    private static List<String> loads(Sales.Priced p) {
        return p.lines().stream().filter(l -> "PRODUCT".equals(l.kind())).flatMap(l -> l.loads().stream())
                .map(BigDecimal::stripTrailingZeros).map(BigDecimal::toPlainString).toList();
    }

    private String lineLoads(UUID order) {
        return jdbc.sql("SELECT array_to_string(loads, ',') FROM sales.order_lines WHERE order_id = :o AND kind = 'PRODUCT'")
                .param("o", order).query(String.class).single().replace(".000", "");
    }

    private Sales.OrderInput order(CustomerView c, int bags, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-TL-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                tomorrow, null, null, submit);
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Truck distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("50000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private void assign(CustomerView c, CurrentUser officer) {
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", officer.id()).param("n", officer.displayName()).update();
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-tl-portal-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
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
