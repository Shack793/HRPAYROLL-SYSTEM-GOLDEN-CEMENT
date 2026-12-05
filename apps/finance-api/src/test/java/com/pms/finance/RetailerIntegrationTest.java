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
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.PortalExperience;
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
 * Retailers order through their distributor's account: their orders wait for the distributor's approval (unless
 * switched off), stay within a monthly limit, are visible only to them and the owner, and never reach the account's money.
 */
@SpringBootTest
@ActiveProfiles("test")
class RetailerIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired Retailers retailers;
    @Autowired PortalExperience experience;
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
    void aRetailersOrderWaitsForTheDistributorWhoApprovesOrDeclinesIt() {
        CustomerView c = distributor();
        CurrentUser owner = owner(c), ama = retailer(c, "Ama Retail");
        addRetailer(c, ama, true, null, null);

        Sales.OrderView o = as(ama, () -> orders.create(order(c, 600, true)));
        assertThat(o.status()).isEqualTo("DRAFT");
        assertThat(o.reviewStatus()).isEqualTo("PENDING");
        assertThat(o.createdBy()).isEqualTo(ama.id());
        assertThat(as(MANAGER, reads::queue)).noneMatch(q -> q.order().id().equals(o.id())); // Golden Cement doesn't see it yet

        // the owner sees it with what Ama ordered this month; Ama can't approve it, nor send it twice
        Map<String, Object> approvals = as(owner, retailers::approvals);
        assertThat((List<?>) approvals.get("pending")).singleElement().satisfies(p -> {
            assertThat(((Sales.OrderView) ((Map<?, ?>) p).get("order")).id()).isEqualTo(o.id());
            assertThat(new BigDecimal(String.valueOf(((Map<?, ?>) ((Map<?, ?>) p).get("standing")).get("tonnes")))).isEqualByComparingTo("30");
        });
        assertThat(as(owner, reads::portalHome).get("approvals")).isEqualTo(1L);
        assertRule(() -> as(ama, () -> retailers.approve(o.id())), "PORTAL_ACCESS");
        assertThat(as(ama, () -> reads.detail(o.id())).can().submit()).isFalse();

        // declined, with the reason; Ama changes it and sends it again
        assertRule(() -> as(owner, () -> retailers.decline(o.id(), " ")), "NOTE_REQUIRED");
        Sales.OrderView declined = as(owner, () -> retailers.decline(o.id(), "Too much for this week"));
        assertThat(declined.reviewStatus()).isEqualTo("DECLINED");
        assertThat(declined.reviewNote()).isEqualTo("Too much for this week");
        assertThat(declined.status()).isEqualTo("DRAFT");
        assertRule(() -> as(owner, () -> retailers.approve(o.id())), "NOT_WAITING");
        Sales.OrderView again = as(ama, () -> orders.update(o.id(), order(c, 400, true)));
        assertThat(again.reviewStatus()).isEqualTo("PENDING");

        // approved: it goes to Golden Cement as the distributor's order, still Ama's
        Sales.OrderView approved = as(owner, () -> retailers.approve(o.id()));
        assertThat(approved.status()).isEqualTo("SUBMITTED");
        assertThat(approved.reviewStatus()).isEqualTo("APPROVED");
        assertThat(approved.reviewedName()).isEqualTo(owner.displayName());
        assertThat(approved.createdBy()).isEqualTo(ama.id());
        assertThat(as(MANAGER, reads::queue)).anyMatch(q -> q.order().id().equals(o.id()));
        assertRule(() -> as(ama, () -> orders.update(o.id(), order(c, 300, false))), "NOT_EDITABLE"); // approved: ask the owner
        assertThat(((List<?>) as(owner, retailers::approvals).get("decided"))).isNotEmpty();
        assertThat(as(ama, () -> orders.cancel(o.id(), null)).status()).isEqualTo("CANCELLED"); // they may still cancel their own
    }

    @Test
    void retailersStayWithinTheirMonthlyLimitAndSeeOnlyTheirOwnOrders() {
        CustomerView c = distributor();
        CurrentUser owner = owner(c), yaw = retailer(c, "Yaw Retail"), esi = retailer(c, "Esi Retail");
        addRetailer(c, yaw, false, new BigDecimal("20"), "TONNES");
        addRetailer(c, esi, true, null, null);

        assertRule(() -> as(yaw, () -> orders.create(order(c, 600, true))), "RETAILER_LIMIT"); // 30 t over 20 t
        Sales.OrderView y = as(yaw, () -> orders.create(order(c, 300, true)));               // 15 t, no approval needed
        assertThat(y.status()).isEqualTo("SUBMITTED");
        assertThat(y.reviewStatus()).isNull();
        assertRule(() -> as(yaw, () -> orders.create(order(c, 200, true))), "RETAILER_LIMIT"); // 15 + 10 t
        Sales.OrderView small = as(yaw, () -> orders.create(order(c, 100, true)));              // 15 + 5 t: exactly the limit
        assertThat(small.status()).isEqualTo("SUBMITTED");

        Sales.OrderView e = as(esi, () -> orders.create(order(c, 100, false)));
        Sales.OrderView mine = as(owner, () -> orders.create(order(c, 100, true)));

        // each retailer sees only their own; the owner sees everyone's
        assertThat(as(yaw, () -> reads.list(null, null, null, null, null, null, 0, 50)).items()).extracting(Sales.OrderView::id)
                .containsExactlyInAnyOrder(y.id(), small.id());
        assertThat(as(owner, () -> reads.list(null, null, null, null, null, null, 0, 50)).items()).extracting(Sales.OrderView::id)
                .contains(y.id(), small.id(), e.id(), mine.id());
        assertThatThrownBy(() -> as(yaw, () -> reads.detail(e.id()))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> as(yaw, () -> reads.detail(mine.id()))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> as(esi, () -> orders.cancel(y.id(), null))).isInstanceOf(NotFoundException.class);
        assertThat(as(yaw, experience::activity)).allMatch(a -> Set.of(y.id(), small.id()).contains(a.get("order_id")));
        assertThat(as(yaw, reads::proformas)).isEmpty(); // prices are hidden from retailers by default

        // a retailer's home is theirs; the owner's is the distributor portal
        Map<String, Object> home = as(yaw, retailers::home);
        assertThat(home.get("pricesVisible")).isEqualTo(false);
        assertThat(((Map<?, ?>) home.get("counts")).get("in_progress")).isEqualTo(2L);
        assertThat(((Map<?, ?>) home.get("standing")).get("percent")).isEqualTo(100);
        assertThat(((Map<?, ?>) home.get("standing")).get("value")).isNull();
        assertThat((List<?>) home.get("active")).hasSize(2);
        assertRule(() -> as(owner, retailers::home), "NOT_A_RETAILER");
        Map<String, Object> portalHome = as(yaw, reads::portalHome);
        assertThat(portalHome.get("retailer")).isEqualTo(true);
        assertThat(portalHome.get("position")).isNull();

        // the owner follows them
        Map<String, Object> activity = as(owner, retailers::activity);
        assertThat((List<?>) activity.get("top")).singleElement() // Esi hasn't sent anything yet
                .satisfies(t -> assertThat(((Map<?, ?>) t).get("name")).isEqualTo("Yaw Retail"));
        assertThat(((Map<?, ?>) activity.get("retailers")).get("active")).isEqualTo(2L);
        assertThat(((Number) ((Map<?, ?>) activity.get("month")).get("orders")).intValue()).isEqualTo(2); // Esi's is an unsent draft

        // no money for retailers (expenses are refused at the web layer: RetailerWebTest); the owner decides on prices
        assertRule(() -> as(yaw, experience::insights), "PORTAL_ACCESS");
        assertRule(() -> as(yaw, () -> retailers.saveSettings(true)), "PORTAL_ACCESS");
        as(owner, () -> retailers.saveSettings(true));
        assertThat(as(yaw, retailers::home).get("pricesVisible")).isEqualTo(true);
        assertThat(as(yaw, reads::proformas)).extracting(Sales.OrderView::id).containsExactlyInAnyOrder(y.id(), small.id());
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

    private void addRetailer(CustomerView c, CurrentUser u, boolean approval, BigDecimal limit, String unit) {
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, needs_approval, monthly_limit, limit_unit, retailer_role_at)
                VALUES (:u, :c, :n, :e, 'BUYER', :a, :l, :unit, now())
                """).param("u", u.id()).param("c", c.id()).param("n", u.displayName()).param("e", u.id() + "@test.invalid")
                .param("a", approval).param("l", limit).param("unit", unit).update();
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Retail distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
    }

    private Sales.OrderInput order(CustomerView c, int bags, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                tomorrow, null, null, submit);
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
