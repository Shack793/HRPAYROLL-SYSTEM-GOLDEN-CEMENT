package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.DistributorStock;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.RetailerOrders;
import com.pms.finance.sales.internal.Retailers;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
 * Retailers buy only from their distributor's own stock: they order up to what is free, the distributor approves (or
 * declines), the bags are set aside once the retailer has paid, the distributor hands it over, and the bags leave the
 * store. Golden Cement never sees a retailer's order. The distributor keeps a stock record of every bag in and out.
 */
@SpringBootTest
@ActiveProfiles("test")
class RetailerIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final String SKU = "CEM-SALES-50";

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired Retailers retailers;
    @Autowired RetailerOrders shop;
    @Autowired DistributorStock stock;
    @Autowired com.pms.finance.sales.internal.RetailerBilling billing;
    @MockitoBean StaffApi staff;

    UUID priceList;
    LocalDate tomorrow = LocalDate.now().plusDays(1);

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
    void retailersOrderFromTheDistributorsStockAndGoldenCementNeverSeesIt() {
        CustomerView c = distributor();
        CurrentUser owner = owner(c), ama = retailer(c, "Ama Retail"), esi = retailer(c, "Esi Retail");
        addRetailer(c, ama, null, null);
        addRetailer(c, esi, null, null);

        // Before the distributor has stock, there is nothing to order.
        assertThat((List<?>) as(ama, shop::shop).get("products")).isEmpty();
        assertRule(() -> as(ama, () -> shop.place(order(600))), "NOT_ENOUGH_STOCK");

        // The owner counts the store, sets their price, keeps 100 bags back and wants a warning under 300.
        as(owner, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, new BigDecimal("1000"))), null)));
        as(owner, () -> stock.save(SKU, new DistributorStock.SettingInput(new BigDecimal("85"), new BigDecimal("100"), new BigDecimal("300"))));
        Map<String, Object> product = item(as(ama, shop::shop));
        assertThat((BigDecimal) product.get("available")).isEqualByComparingTo("900");
        assertThat((BigDecimal) product.get("price")).isEqualByComparingTo("85");
        assertThat(product.get("state")).isEqualTo("IN_STOCK");

        // Up to what is free, never more; and a retailer never places a Golden Cement order.
        assertRule(() -> as(ama, () -> shop.place(order(950))), "NOT_ENOUGH_STOCK");
        assertRule(() -> as(ama, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, BigDecimal.TEN)),
                "PICKUP", null, tomorrow, null, null, true))), "RETAILERS_ORDER_FROM_STOCK");
        Map<String, Object> placed = order(as(ama, () -> shop.place(order(600))));
        assertThat(placed.get("status")).isEqualTo("WAITING");
        assertThat((BigDecimal) placed.get("total")).isEqualByComparingTo("51000");
        assertThat((BigDecimal) placed.get("tonnes")).isEqualByComparingTo("30");
        UUID amaOrder = (UUID) placed.get("id");

        // Nothing is set aside until a retailer pays: Esi still sees all 900 free and can order too.
        assertThat((BigDecimal) item(as(esi, shop::shop)).get("available")).isEqualByComparingTo("900");
        UUID esiOrder = (UUID) order(as(esi, () -> shop.place(order(300)))).get("id");
        assertThat((BigDecimal) item(as(esi, shop::shop)).get("available")).isEqualByComparingTo("900");
        assertThat(item(as(esi, shop::shop)).get("state")).isEqualTo("IN_STOCK");
        Map<?, ?> wanted = ((List<?>) as(owner, stock::overview).get("products")).stream().map(p -> (Map<?, ?>) p)
                .filter(p -> SKU.equals(p.get("sku"))).findFirst().orElseThrow();
        assertThat((BigDecimal) wanted.get("setAside")).isEqualByComparingTo("0");
        assertThat((BigDecimal) wanted.get("unpaid")).isEqualByComparingTo("900");

        // Golden Cement never sees any of it.
        assertThat(jdbc.sql("SELECT count(*) FROM sales.orders WHERE customer_id = :c").param("c", c.id()).query(Long.class).single()).isZero();
        assertThat(as(MANAGER, () -> reads.list("ALL", c.id(), null, null, null, "ALL", 0, 100)).items()).isEmpty();
        assertThat(as(MANAGER, reads::queue)).noneMatch(q -> q.order().customerId().equals(c.id()));

        // The owner sees both, with what the store has; retailers can't decide.
        Map<String, Object> board = as(owner, shop::board);
        assertThat((List<?>) board.get("waiting")).hasSize(2);
        assertThat(as(owner, reads::portalHome).get("approvals")).isEqualTo(2L);
        assertRule(() -> as(ama, () -> shop.approve(amaOrder)), "PORTAL_ACCESS");
        assertThatThrownBy(() -> as(esi, () -> shop.detail(amaOrder))).isInstanceOf(NotFoundException.class);

        // Declined, with the reason.
        assertRule(() -> as(owner, () -> shop.decline(esiOrder, " ")), "NOTE_REQUIRED");
        assertThat(order(as(owner, () -> shop.decline(esiOrder, "Pay last month's balance first"))).get("decision_note"))
                .isEqualTo("Pay last month's balance first");
        assertThat((BigDecimal) item(as(esi, shop::shop)).get("available")).isEqualByComparingTo("900");

        // Approved, then handed over: the bags leave the store and the record shows it.
        assertThat(order(as(owner, () -> shop.approve(amaOrder))).get("status")).isEqualTo("APPROVED");
        assertThat((BigDecimal) item(as(esi, shop::shop)).get("available")).isEqualByComparingTo("900"); // approved, not paid: nothing set aside
        assertRule(() -> as(ama, () -> shop.cancel(amaOrder, null)), "NOT_WAITING"); // approved: ask the distributor
        assertThat(as(owner, reads::portalHome).get("toHandOver")).isEqualTo(1L);
        assertRule(() -> as(owner, () -> shop.handOver(amaOrder)), "RETAILER_PAYMENT_REQUIRED");
        UUID invoiceId = (UUID) ((Map<?, ?>) as(owner, () -> shop.detail(amaOrder)).get("invoice")).get("id");
        Map<String, Object> paid = as(owner, () -> billing.report(new com.pms.finance.sales.internal.RetailerBilling.PaymentInput(
                ama.id(), invoiceId, new BigDecimal("51000"), "CASH", null, null, null, UUID.randomUUID())));
        as(owner, () -> billing.decidePayment((UUID) paid.get("id"), true, null));
        // Paid: now Ama's 600 bags are set aside, and others can have only what is left.
        assertThat((BigDecimal) item(as(esi, shop::shop)).get("available")).isEqualByComparingTo("300");
        Map<?, ?> aside = ((List<?>) as(owner, stock::overview).get("products")).stream().map(p -> (Map<?, ?>) p)
                .filter(p -> SKU.equals(p.get("sku"))).findFirst().orElseThrow();
        assertThat((BigDecimal) aside.get("setAside")).isEqualByComparingTo("600");
        assertThat((BigDecimal) aside.get("unpaid")).isEqualByComparingTo("0");
        Map<String, Object> handed = as(owner, () -> shop.handOver(amaOrder));
        assertThat(order(handed).get("status")).isEqualTo("DELIVERED");
        assertThat(((List<?>) handed.get("steps")).stream().map(x -> String.valueOf(((Map<?, ?>) x).get("kind"))).toList())
                .containsExactly("PLACED", "APPROVED", "COLLECTED");
        assertRule(() -> as(owner, () -> shop.handOver(amaOrder)), "NOT_OPEN");
        assertThat(inStore(c)).isEqualByComparingTo("400");
        assertThat(as(owner, () -> stock.moves(null, null, 0, 10)).items())
                .extracting(m -> m.get("kind"), m -> ((BigDecimal) m.get("quantity")).intValue(), m -> ((BigDecimal) m.get("balance")).intValue())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("DELIVERED", -600, 400), org.assertj.core.groups.Tuple.tuple("COUNTED", 1000, 1000));

        // 400 in the store, nothing promised: under the 300 warning only once more goes.
        Map<String, Object> overview = as(owner, stock::overview);
        Map<?, ?> mine = ((List<?>) overview.get("products")).stream().map(p -> (Map<?, ?>) p).filter(p -> SKU.equals(p.get("sku"))).findFirst().orElseThrow();
        assertThat((BigDecimal) mine.get("free")).isEqualByComparingTo("300");
        assertThat(mine.get("low")).isEqualTo(false);
        assertThat(mine.get("daysLeft")).isNotNull(); // 600 bags went in the last 30 days: it knows the pace
    }

    @Test
    void ownersCountAdjustAndKeepAStockRecordThatNeverGoesBelowZero() {
        CustomerView c = distributor();
        CurrentUser owner = owner(c), kojo = retailer(c, "Kojo Retail");
        addRetailer(c, kojo, null, null);
        as(owner, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, new BigDecimal("500"))), null)));

        // Out for a reason, never below zero; a correction says what it is for.
        as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "DAMAGED", null, new BigDecimal("10"), "Wet bags")));
        as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "SOLD_OUTSIDE", null, new BigDecimal("40"), null)));
        assertRule(() -> as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "ADJUSTED", "IN", new BigDecimal("5"), null))), "NOTE_REQUIRED");
        as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "ADJUSTED", "IN", new BigDecimal("5"), "Found behind the shed")));
        assertRule(() -> as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "DAMAGED", null, new BigDecimal("1000"), null))), "NOT_ENOUGH_STOCK");
        assertRule(() -> as(owner, () -> stock.adjust(new DistributorStock.AdjustInput(SKU, "DAMAGED", null, new BigDecimal("2.5"), null))), "WHOLE_BAGS");
        assertThat(inStore(c)).isEqualByComparingTo("455");

        // A count sets the store to what is there: the difference is its own line.
        as(owner, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, new BigDecimal("450"))), "Friday count")));
        assertThat(as(owner, () -> stock.moves(SKU, "COUNTED", 0, 10)).items()).extracting(m -> ((BigDecimal) m.get("quantity")).intValue())
                .containsExactly(-5, 500);
        assertThat(as(owner, () -> stock.moves(null, "OUT", 0, 10)).total()).isEqualTo(3);

        // A retailer's order can't be approved once the store no longer holds its bags.
        UUID o = (UUID) order(as(kojo, () -> shop.place(order(400)))).get("id");
        as(owner, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, new BigDecimal("300"))), "Recount")));
        assertRule(() -> as(owner, () -> shop.approve(o)), "NOT_ENOUGH_STOCK");
        Map<?, ?> check = (Map<?, ?>) ((List<?>) as(owner, () -> shop.detail(o)).get("checks")).get(0);
        assertThat(check.get("enough")).isEqualTo(false);
        assertThat(as(kojo, () -> shop.cancel(o, null)).get("can")).isNotNull();
        assertThat(order(as(kojo, () -> shop.detail(o))).get("status")).isEqualTo("CANCELLED");

        // The stock and its record are the owner's: retailers and Golden Cement staff see neither.
        assertRule(() -> as(kojo, stock::overview), "PORTAL_ACCESS");
        assertRule(() -> as(kojo, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, BigDecimal.ONE)), null))), "PORTAL_ACCESS");
        assertRule(() -> as(MANAGER, stock::overview), "NOT_A_DISTRIBUTOR");
        // The record can only grow: the application may not change or remove a line.
        assertThat(jdbc.sql("SELECT count(*) FROM sales.stock_moves WHERE customer_id = :c").param("c", c.id()).query(Long.class).single()).isEqualTo(6);
    }

    @Test
    void retailersStayWithinTheirMonthlyLimitAndSeeOnlyTheirOwnOrders() {
        CustomerView c = distributor();
        CurrentUser owner = owner(c), yaw = retailer(c, "Yaw Retail"), esi = retailer(c, "Esi Retail");
        addRetailer(c, yaw, new BigDecimal("20"), "TONNES");
        addRetailer(c, esi, null, null);
        CurrentUser cashLimited = retailer(c, "Cash limited");
        addRetailer(c, cashLimited, new BigDecimal("1000"), "GHS");
        as(owner, () -> stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU, new BigDecimal("5000"))), null)));

        assertRule(() -> as(cashLimited, () -> shop.place(order(1))), "RETAILER_PRICE_REQUIRED");
        assertRule(() -> as(yaw, () -> shop.place(order(600))), "RETAILER_LIMIT");           // 30 t over 20 t
        UUID y = (UUID) order(as(yaw, () -> shop.place(order(300)))).get("id");               // 15 t, waiting
        assertRule(() -> as(yaw, () -> shop.place(order(200))), "RETAILER_LIMIT");           // 15 (waiting counts) + 10 t
        UUID small = (UUID) order(as(yaw, () -> shop.place(order(100)))).get("id");           // exactly the limit
        UUID e = (UUID) order(as(esi, () -> shop.place(order(100)))).get("id");

        // Each retailer sees only their own; the owner sees everyone's.
        assertThat(items(as(yaw, () -> shop.list("ALL", null, null)))).containsExactlyInAnyOrder(y, small);
        assertThat(items(as(owner, () -> shop.list("ALL", null, null)))).containsExactlyInAnyOrder(y, small, e);
        assertThat(items(as(owner, () -> shop.list("ALL", esi.id(), null)))).containsExactly(e);
        // Newest first, or oldest first, when asked.
        assertThat(items(as(owner, () -> shop.list("ALL", null, null, "newest")))).containsExactly(e, small, y);
        assertThat(items(as(owner, () -> shop.list("ALL", null, null, "oldest")))).containsExactly(y, small, e);
        assertThat(items(as(yaw, () -> shop.list("ALL", null, null, "newest")))).containsExactly(small, y);
        assertThatThrownBy(() -> as(yaw, () -> shop.detail(e))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> as(esi, () -> shop.cancel(y, null))).isInstanceOf(NotFoundException.class);

        // A retailer's home is theirs; the owner's is the distributor portal.
        Map<String, Object> home = as(yaw, retailers::home);
        assertThat(((Map<?, ?>) home.get("counts")).get("waiting")).isEqualTo(2L);
        assertThat(((Map<?, ?>) home.get("standing")).get("percent")).isEqualTo(100);
        assertThat((List<?>) home.get("open")).hasSize(2);
        for (Object entry : (List<?>) home.get("open")) {
            Map<?, ?> row = (Map<?, ?>) entry;
            assertThat((List<?>) row.get("lines")).hasSize(1);
            assertThat(((Map<?, ?>) ((List<?>) row.get("lines")).getFirst()).get("sku")).isEqualTo(SKU);
        }
        assertThat((List<?>) home.get("products")).isNotEmpty();
        assertRule(() -> as(owner, retailers::home), "NOT_A_RETAILER");
        assertRule(() -> as(owner, shop::shop), "NOT_A_RETAILER");
        assertThat(as(yaw, reads::portalHome).get("retailer")).isEqualTo(true);

        // The owner follows them.
        Map<String, Object> activity = as(owner, retailers::activity);
        assertThat(activity.get("pending")).isEqualTo(3L);
        assertThat((List<?>) activity.get("top")).first().satisfies(t -> assertThat(((Map<?, ?>) t).get("name")).isEqualTo("Yaw Retail"));
        assertThat(((Number) ((Map<?, ?>) activity.get("month")).get("orders")).intValue()).isEqualTo(3);
    }

    @Test
    void retailerSignInsGetTheRetailerRoleWithoutTheAccountsMoney() {
        Set<Permission> retailer = RoleGrants.permissionsFor(Set.of(Roles.RETAILER));
        assertThat(retailer).containsExactly(Permission.PORTAL_SELF);
        assertThat(RoleGrants.permissionsFor(Set.of(Roles.DISTRIBUTOR))).contains(Permission.PORTAL_SELF, Permission.PORTAL_ACCOUNT);
        assertThat(Roles.isPortal(Roles.RETAILER)).isTrue();
        assertThat(Roles.isDistributor(Roles.RETAILER)).isFalse();
    }

    /* ------------------------------------------------------------ helpers */

    private RetailerOrders.OrderInput order(int bags) {
        return new RetailerOrders.OrderInput(List.of(new RetailerOrders.LineInput(SKU, BigDecimal.valueOf(bags))), "COLLECT", null, tomorrow, null);
    }

    private BigDecimal inStore(CustomerView c) {
        return jdbc.sql("SELECT coalesce(sum(quantity), 0) FROM sales.stock_moves WHERE customer_id = :c AND sku = :s")
                .param("c", c.id()).param("s", SKU).query(BigDecimal.class).single();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> order(Map<String, Object> detail) {
        return (Map<String, Object>) detail.get("order");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> item(Map<String, Object> shop) {
        return ((List<Map<String, Object>>) shop.get("products")).stream().filter(p -> SKU.equals(p.get("sku"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<UUID> items(Map<String, Object> list) {
        return ((List<Map<String, Object>>) list.get("items")).stream().map(o -> (UUID) o.get("id")).toList();
    }

    private void addRetailer(CustomerView c, CurrentUser u, BigDecimal limit, String unit) {
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, monthly_limit, limit_unit, retailer_role_at)
                VALUES (:u, :c, :n, :e, 'BUYER', :l, :unit, now())
                """).param("u", u.id()).param("c", c.id()).param("n", u.displayName()).param("e", u.id() + "@test.invalid")
                .param("l", limit).param("unit", unit).update();
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Retail distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private static CurrentUser owner(CustomerView c) {
        return portal(c, "Owner of " + c.name(), Roles.DISTRIBUTOR);
    }

    private static CurrentUser retailer(CustomerView c, String name) {
        return portal(c, name, Roles.RETAILER);
    }

    private static CurrentUser portal(CustomerView c, String name, String role) {
        Set<String> roles = Set.of(role);
        String id = "t-" + role + "-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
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

    private interface Runnable {
        void run();
    }
}
