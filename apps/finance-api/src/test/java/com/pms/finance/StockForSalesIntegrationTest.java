package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.sales.internal.StockPosition;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Stock reaches sales and distributors: each order waiting for approval says whether there is free cement for it
 * (what is in the store less what approved orders still have to collect), the sales manager sees the stock position,
 * and distributors see only whether a product is in stock, limited or made to order.
 */
@SpringBootTest
@ActiveProfiles("test")
class StockForSalesIntegrationTest {

    static final String SKU = "CEM-SALES-50";
    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired InventoryApi inventory;
    @MockitoBean StaffApi staff;

    UUID priceList;

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput(SKU, "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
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
    void salesSeesFreeStockOnEachOrderAndDistributorsOnlyWhetherItIsInStock() {
        CustomerView c = distributor();
        CurrentUser owner = portal(c);
        InventoryApi.Item item = as(CurrentUser.SYSTEM, () -> inventory.finishedGoodFor(SKU, "BAG")).orElseThrow();
        jdbc.sql("UPDATE inventory.items SET reorder_level = NULL WHERE id = :i").param("i", item.id()).update();
        // other tests leave orders promised on this product: make at least 1000 bags free
        BigDecimal topUp = new BigDecimal("1000").add(line().free().negate().max(BigDecimal.ZERO));
        as(CurrentUser.SYSTEM, () -> {
            inventory.post(new Posting("OUTPUT", "TEST", Ids.newId(), "TEST", OffsetDateTime.now(), "Test output",
                    List.of(new Posting.Line(item.id(), InventoryApi.FINISHED_GOODS, topUp))));
            return null;
        });
        StockPosition.Line start = line();
        assertThat(start.free()).isEqualByComparingTo(start.inStore().subtract(start.promised()).subtract(start.waiting()));
        assertThat(start.free()).isGreaterThanOrEqualTo(new BigDecimal("1000"));

        // placing an order takes its cement out of the free stock at once; the store goes down only as trucks leave
        Sales.OrderView small = as(owner, () -> orders.create(order(c, 100)));
        assertThat(line().free()).isEqualByComparingTo(start.free().subtract(new BigDecimal("100")));
        assertThat(line().waiting()).isEqualByComparingTo(start.waiting().add(new BigDecimal("100")));
        assertThat(line().inStore()).isEqualByComparingTo(start.inStore());
        assertThat(stockCheck(small)).satisfies(k -> {
            assertThat(k.level()).isEqualTo("ok");
            assertThat(k.text()).startsWith("Enough stock. This order needs 100 bags and ");
        });

        // distributors see a word, never quantities
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("AVAILABLE"));
        jdbc.sql("UPDATE inventory.items SET reorder_level = :r WHERE id = :i").param("r", line().free().add(BigDecimal.ONE)).param("i", item.id()).update();
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("LIMITED"));
        jdbc.sql("UPDATE inventory.items SET reorder_level = NULL WHERE id = :i").param("i", item.id()).update();

        // first come, first served: the small order sent first is counted ahead of the large one, which says what the plant must make
        int big = start.free().intValue() + 500;
        Sales.OrderView large = as(owner, () -> orders.create(order(c, big)));
        assertThat(stockCheck(large)).satisfies(k -> {
            assertThat(k.level()).isEqualTo("warn");
            assertThat(k.text()).startsWith("Not enough stock. This order needs ").contains(" for orders sent before this one.")
                    .endsWith("The plant must make 600 bags more before this order can load.");
        });
        assertThat(stockCheck(small).level()).isEqualTo("ok"); // the later, larger order doesn't push it back
        assertThat(as(MANAGER, reads::queue)).filteredOn(q -> q.order().id().equals(large.id())).singleElement()
                .satisfies(q -> assertThat(q.clear()).isFalse()); // a closer look, not "all checks clear"
        assertThat(line().level()).isEqualTo("OUT");
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("MADE_TO_ORDER"));

        // approving the large order moves its cement from waiting to promised: free doesn't drop twice, and the small order is now short
        StockPosition.Line beforeApproval = line();
        as(MANAGER, () -> orders.approve(large.id(), null));
        assertThat(line().promised()).isEqualByComparingTo(beforeApproval.promised().add(new BigDecimal(big)));
        assertThat(line().free()).isEqualByComparingTo(beforeApproval.free());
        assertThat(stockCheck(small).level()).isEqualTo("warn");
        as(MANAGER, () -> orders.cancel(large.id(), "Test over"));
        as(MANAGER, () -> orders.cancel(small.id(), "Test over"));
        assertThat(line().free()).isEqualByComparingTo(start.free()); // cancelled orders give their cement back
    }

    /* ------------------------------------------------------------ helpers */

    private StockPosition.Line line() {
        return as(MANAGER, reads::stock).stream().filter(l -> SKU.equals(l.sku())).findFirst().orElseThrow();
    }

    private Sales.Check stockCheck(Sales.OrderView o) {
        return as(MANAGER, () -> reads.detail(o.id())).checks().stream().filter(k -> k.key().equals("stock-" + SKU)).findFirst().orElseThrow();
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Stock distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("100000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private static Sales.OrderInput order(CustomerView c, int bags) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, BigDecimal.valueOf(bags))), "PICKUP", null,
                LocalDate.now().plusDays(1), null, null, true);
    }

    private static CurrentUser portal(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-stock-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Owner of " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }
}
