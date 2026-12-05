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

    @Test
    void productionInProgressCountsTowardStockForOrdersCollectingOnOrAfterItsPlannedDay() {
        CustomerView c = distributor();
        CurrentUser portal = portalUser(c);
        Sales.OrderView first = as(portal, () -> orders.create(order(c, 600)));
        as(MANAGER, () -> orders.approve(first.id(), null));
        assertPosition(1000, 600, 400);
        Sales.OrderView second = as(portal, () -> orders.create(order(c, 600)));

        // Planned production that hasn't started is shown but never counted.
        production("PLANNED", 25, 0, LocalDate.now());
        assertThat(position().planned()).isEqualByComparingTo("500");
        assertThat(position().inProduction()).isEqualByComparingTo("0");
        assertRule(() -> as(MANAGER, () -> orders.approve(second.id(), null)), "STOCK_SHORT");

        // In progress but planned for after the collection: it doesn't count for this order.
        UUID late = production("IN_PROGRESS", 15, 5, tomorrow.plusDays(2));
        assertThat(position().inProduction()).isEqualByComparingTo("200");
        assertThat(position().nextDue()).isEqualTo(tomorrow.plusDays(2));
        assertThat(stockCheck(second).level()).isEqualTo("warn");
        assertThat(stockCheck(second).text()).contains("by 200 bags").contains("planned after the collection");
        assertRule(() -> as(MANAGER, () -> orders.approve(second.id(), null)), "STOCK_SHORT");

        // In progress and planned for today: it covers the 200 bags free stock lacks, so no reason is needed.
        UUID due = production("IN_PROGRESS", 20, 0, LocalDate.now());
        String dueNo = prodNo(due);
        List<Sales.Check> checks = as(MANAGER, () -> reads.detail(second.id())).checks();
        assertThat(checks).noneMatch(ch -> "stock".equals(ch.key()));
        Sales.Check fromProduction = checks.stream().filter(ch -> "production".equals(ch.key())).findFirst().orElseThrow();
        assertThat(fromProduction.level()).isEqualTo("warn");
        assertThat(fromProduction.text()).contains("only 400 bags free now").contains(dueNo + ": 400 bags due").doesNotContain(prodNo(late));
        assertThat(as(MANAGER, () -> orders.approve(second.id(), null)).order().status()).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT note FROM sales.order_events WHERE order_id = :o AND kind = 'STOCK_FROM_PRODUCTION'")
                .param("o", second.id()).query(String.class).single()).contains(dueNo);
        assertPosition(1000, 1200, -200);
        assertThat(position().inProduction()).isEqualByComparingTo("600");
        assertThat(position().nextDue()).isEqualTo(LocalDate.now());
        assertThat(position().level()).isEqualTo(StockPosition.IN_PRODUCTION);

        // The same production can't cover a third order: the second order's hold already takes most of it.
        Sales.OrderView third = as(portal, () -> orders.create(order(c, 600)));
        assertThat(stockCheck(third).level()).isEqualTo("warn");
        assertThat(stockCheck(third).text()).contains("by 400 bags").contains("counting production in progress");
        assertRule(() -> as(MANAGER, () -> orders.approve(third.id(), null)), "STOCK_SHORT");

        // Distributors see it is being produced; staff see how much.
        Sales.CatalogItem portalView = as(portal, () -> orders.catalog(c.id())).stream().filter(i -> sku.equals(i.sku())).findFirst().orElseThrow();
        assertThat(portalView.stock()).isEqualTo(StockPosition.IN_PRODUCTION);
        assertThat(portalView.inProduction()).isNull();
        Sales.CatalogItem staffView = as(OFFICER, () -> orders.catalog(c.id())).stream().filter(i -> sku.equals(i.sku())).findFirst().orElseThrow();
        assertThat(staffView.inProduction()).isEqualByComparingTo("600");
        assertThat(stock.production(sku)).extracting(StockPosition.Run::prodNo).containsExactly(dueNo, prodNo(late),
                stock.production(sku).get(2).prodNo());
        assertThat(stock.production(sku).get(2).status()).isEqualTo("PLANNED");

        // Output goes into the store and comes off what is in production: counted once.
        output(due, 400);
        assertPosition(1400, 1200, 200);
        assertThat(position().inProduction()).isEqualByComparingTo("200");
        assertThat(stock.production(sku)).extracting(StockPosition.Run::prodNo).doesNotContain(dueNo);
    }

    /* ================================================================ helpers */

    /** A production order for this test's product, as production records it: the status, tonnes planned and made so far. */
    private UUID production(String status, int plannedTonnes, int madeTonnes, LocalDate plannedFor) {
        UUID item = jdbc.sql("SELECT id FROM inventory.items WHERE sku = :sku").param("sku", sku).query(UUID.class).single();
        UUID boq = jdbc.sql("SELECT id FROM production.boqs WHERE product_sku = :sku").param("sku", sku).query(UUID.class).optional()
                .orElseGet(() -> {
                    UUID id = Ids.newId();
                    jdbc.sql("""
                            INSERT INTO production.boqs (id, product_sku, version, status, created_by, created_name, decided_by, decided_name, decided_at)
                            VALUES (:id, :sku, 1, 'ACTIVE', 't-boq-author', 'BOQ author', 't-boq-approver', 'BOQ approver', now())
                            """).param("id", id).param("sku", sku).update();
                    return id;
                });
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO production.orders (id, prod_no, product_sku, item_id, boq_id, planned_tonnes, planned_for, status, output_qty,
                    output_tonnes, created_by, created_name)
                VALUES (:id, :no, :sku, :item, :boq, :planned, :day, :status, :qty, :made, 't-planner', 'Production planner')
                """).param("id", id).param("no", "TPRD-" + UUID.randomUUID().toString().substring(24)).param("sku", sku).param("item", item)
                .param("boq", boq).param("planned", plannedTonnes).param("day", plannedFor).param("status", status)
                .param("qty", madeTonnes * 20).param("made", madeTonnes).update();
        return id;
    }

    /** Bags made on a production order: into the store, and onto the order's output, as production records output. */
    private void output(UUID productionOrder, int bags) {
        UUID item = jdbc.sql("SELECT id FROM inventory.items WHERE sku = :sku").param("sku", sku).query(UUID.class).single();
        as(FINANCE, () -> {
            inventory.post(new InventoryApi.Posting("OUTPUT", "PRODUCTION", Ids.newId(), prodNo(productionOrder), OffsetDateTime.now(),
                    "Made", List.of(new InventoryApi.Posting.Line(item, InventoryApi.FINISHED_GOODS, BigDecimal.valueOf(bags)))));
            return null;
        });
        jdbc.sql("UPDATE production.orders SET output_qty = output_qty + :q, output_tonnes = output_tonnes + :t WHERE id = :id")
                .param("q", bags).param("t", BigDecimal.valueOf(bags).divide(BigDecimal.valueOf(20))).param("id", productionOrder).update();
    }

    private String prodNo(UUID productionOrder) {
        return jdbc.sql("SELECT prod_no FROM production.orders WHERE id = :id").param("id", productionOrder).query(String.class).single();
    }

    private Sales.Check stockCheck(Sales.OrderView o) {
        return as(MANAGER, () -> reads.detail(o.id())).checks().stream().filter(ch -> "stock".equals(ch.key())).findFirst().orElseThrow();
    }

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
