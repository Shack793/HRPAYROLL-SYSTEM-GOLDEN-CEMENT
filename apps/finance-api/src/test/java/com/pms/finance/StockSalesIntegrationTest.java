package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.StockPosition;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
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
 * Finished cement linked to sales against a real PostgreSQL: approved orders hold stock, the manager approves short
 * only with a reason, a cancelled order gives its stock back, and a dispatch takes the same cement off the store and
 * off the order's hold, so free stock never jumps.
 */
@SpringBootTest
@ActiveProfiles("test")
class StockSalesIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired LoadingService loading;
    @Autowired InventoryApi inventory;
    @Autowired StockPosition stock;
    @MockitoBean StaffApi staff;

    /** A product of this test only, so other tests' orders never hold its stock. */
    String sku;
    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void setUp() {
        sku = "CEM-STK-" + Ids.newToken().substring(0, 6).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "X");
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput(sku, "Stock test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = Ids.newId();
        jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, :code, 'Stock test prices')")
                .param("id", priceList).param("code", "T-" + sku).update();
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                VALUES (:i, :l, :sku, 'BAG', 0, 75.00, '2025-01-01')
                """).param("i", Ids.newId()).param("l", priceList).param("sku", sku).update();
        UUID item = Ids.newId();
        jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit)
                VALUES (:id, :code, 'Stock test cement 42.5R, 50 kg', 'FINISHED_GOOD', 'BAG', :sku, 50)
                """).param("id", item).param("code", sku).param("sku", sku).update();
        // 1,000 bags (50 t) counted into the store.
        as(FINANCE, () -> {
            inventory.post(new InventoryApi.Posting("OPENING", "TEST", Ids.newId(), "OPENING", OffsetDateTime.now().minusDays(1),
                    "Opening count", List.of(new InventoryApi.Posting.Line(item, InventoryApi.FINISHED_GOODS, new BigDecimal("1000")))));
            return null;
        });
    }

    @Test
    void approvedOrdersHoldStockAndShortApprovalNeedsAReason() {
        assertPosition(1000, 0, 1000);
        assertThat(position().onHandTonnes()).isEqualByComparingTo("50");
        CustomerView c = distributor();
        CurrentUser portal = portalUser(c);

        // Sent but not yet approved: nothing held.
        Sales.OrderView first = as(portal, () -> orders.create(order(c, 600)));
        assertPosition(1000, 0, 1000);
        assertThat(as(MANAGER, () -> reads.detail(first.id())).checks())
                .anySatisfy(ch -> assertThat(ch.key() + ch.level()).isEqualTo("stockok"));
        assertThat(as(MANAGER, () -> orders.approve(first.id(), null)).order().status()).isEqualTo("CONFIRMED");
        assertPosition(1000, 600, 400);
        assertThat(stock.holds(sku)).extracting(StockPosition.Hold::orderId).containsExactly(first.id());

        // The second order needs more than is free: the card warns and approval wants a reason.
        Sales.OrderView second = as(portal, () -> orders.create(order(c, 600)));
        Sales.Check check = as(MANAGER, () -> reads.detail(second.id())).checks().stream()
                .filter(ch -> "stock".equals(ch.key())).findFirst().orElseThrow();
        assertThat(check.level()).isEqualTo("warn");
        assertThat(check.text()).contains("by 200 bags").contains("only 400 bags free").contains("600 bags held");
        assertRule(() -> as(MANAGER, () -> orders.approve(second.id(), null)), "STOCK_SHORT");
        assertRule(() -> as(MANAGER, () -> orders.approve(second.id(), new Sales.DecisionInput(null, null, null, " "))), "STOCK_SHORT");
        assertThat(orders.get(second.id()).status()).isEqualTo("SUBMITTED");
        as(MANAGER, () -> orders.approve(second.id(), new Sales.DecisionInput(null, null, null, "Kiln 2 output covers it by Friday")));
        assertThat(orders.get(second.id()).status()).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT note FROM sales.order_events WHERE order_id = :o AND kind = 'STOCK_SHORT_ACCEPTED'")
                .param("o", second.id()).query(String.class).single()).contains("Kiln 2 output covers it by Friday");
        assertPosition(1000, 1200, -200);
        assertThat(position().level()).isEqualTo(StockPosition.OUT);

        // Cancelling gives the stock back.
        as(MANAGER, () -> orders.cancel(second.id(), "Distributor changed plans"));
        assertPosition(1000, 600, 400);

        // Staff see how much is free; the distributor sees only whether there is stock.
        Sales.CatalogItem staffView = as(OFFICER, () -> orders.catalog(c.id())).stream().filter(i -> sku.equals(i.sku())).findFirst().orElseThrow();
        assertThat(staffView.freeQuantity()).isEqualByComparingTo("400");
        assertThat(staffView.freeTonnes()).isEqualByComparingTo("20");
        assertThat(staffView.stock()).isEqualTo(StockPosition.LIMITED);
        Sales.CatalogItem portalView = as(portal, () -> orders.catalog(c.id())).stream().filter(i -> sku.equals(i.sku())).findFirst().orElseThrow();
        assertThat(portalView.stock()).isEqualTo(StockPosition.LIMITED);
        assertThat(portalView.freeQuantity()).isNull();
        assertThat(portalView.freeTonnes()).isNull();
    }

    @Test
    void aRejectedOrderNeverHoldsAndADispatchMovesStockOffTheStoreAndTheHoldTogether() {
        CustomerView c = distributor();
        CurrentUser portal = portalUser(c);
        Sales.OrderView rejected = as(portal, () -> orders.create(order(c, 600)));
        as(MANAGER, () -> orders.reject(rejected.id(), "Wrong product"));
        assertPosition(1000, 0, 1000);

        Sales.OrderView o = as(portal, () -> orders.create(order(c, 600)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        assertPosition(1000, 600, 400);
        clearForLoading(portal, o, "GS 7711-26");
        Sales.SlipView slip = loading.forOrder(o.id()).getFirst();
        as(MANAGER, () -> loading.weighedIn(slip.slipNo(), new LoadingService.WeighIn("GS 7711-26", new BigDecimal("15000"), "STK-WB", null)));
        assertPosition(1000, 600, 400);
        as(MANAGER, () -> loading.weighedOut(slip.slipNo(), new LoadingService.WeighOut(new BigDecimal("45000"), null, "STK-WB", null)));
        assertThat(loading.get(slip.id()).status()).isEqualTo("DISPATCHED");
        // Until the store posts the dispatch the truckload still counts on both sides; free stock stays put.
        assertThat(position().free()).isEqualByComparingTo("400");
        waitFor(() -> position().onHand().compareTo(new BigDecimal("400")) == 0);
        assertPosition(400, 0, 400);
        assertThat(stock.holds(sku)).isEmpty();
    }

    /* ================================================================ helpers */

    private StockPosition.Stock position() {
        return stock.forSku(sku, null).orElseThrow();
    }

    private void assertPosition(int onHand, int held, int free) {
        StockPosition.Stock s = position();
        assertThat(s.onHand()).as("on hand").isEqualByComparingTo(BigDecimal.valueOf(onHand));
        assertThat(s.held()).as("held").isEqualByComparingTo(BigDecimal.valueOf(held));
        assertThat(s.free()).as("free").isEqualByComparingTo(BigDecimal.valueOf(free));
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Stock test distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private Sales.OrderInput order(CustomerView c, int bags) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(sku, BigDecimal.valueOf(bags))), "PICKUP", null, tomorrow, null, null, true);
    }

    /** Names a truck on every open slip and sends the order for loading. */
    private void clearForLoading(CurrentUser portal, Sales.OrderView o, String reg) {
        List<Sales.TruckAssignment> trucks = loading.forOrder(o.id()).stream().filter(x -> "ISSUED".equals(x.status()))
                .map(x -> new Sales.TruckAssignment(x.id(), null, reg, "Driver", null)).toList();
        as(portal, () -> orders.assignTrucks(o.id(), trucks));
        as(MANAGER, () -> orders.sendForLoading(o.id(), null));
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-portal-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(),
                "finance-web", "1", false);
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
