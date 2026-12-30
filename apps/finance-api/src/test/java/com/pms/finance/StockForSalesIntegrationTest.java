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
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.sales.internal.CompanyStock;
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
 * Stock reaches sales and distributors: an order's cement is set aside only once the order is paid (in full, or on the
 * distributor's credit account); each order says whether there is free cement for it (what is in the store less what
 * paid orders still have to collect), the sales manager sees the stock position, and distributors see only whether a
 * product is in stock, limited or made to order.
 */
@SpringBootTest
@ActiveProfiles("test")
class StockForSalesIntegrationTest {

    static final String SKU = "CEM-SALES-50";
    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser CASHIER = person("t-cashier", "Test cashier", Roles.CASHIER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired InventoryApi inventory;
    @Autowired ReceivablesApi receivables;
    @Autowired CompanyStock companyStock;
    @Autowired com.pms.finance.sales.internal.DistributorService distributors;
    @Autowired com.pms.finance.sales.internal.OrderPaymentVerification paymentVerification;
    @MockitoBean StaffApi staff;

    UUID priceList;

    @org.junit.jupiter.api.AfterEach void restoreAutoApproval() {
        as(CurrentUser.system("Test cleanup"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
    }

    @Autowired com.pms.finance.platform.settings.SettingsService autoApproval;
    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Manager approval test"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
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
    void onlyPaidOrdersSetStockAsideAndDistributorsSeeOnlyWhetherItIsInStock() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser owner = portal(c);
        InventoryApi.Item item = as(CurrentUser.SYSTEM, () -> inventory.finishedGoodFor(SKU, "BAG")).orElseThrow();
        jdbc.sql("UPDATE inventory.items SET reorder_level = NULL WHERE id = :i").param("i", item.id()).update();
        // other tests leave paid orders on this product: make at least 1000 bags free
        BigDecimal topUp = new BigDecimal("1000").add(line().free().negate().max(BigDecimal.ZERO));
        as(CurrentUser.SYSTEM, () -> {
            inventory.post(new Posting("OUTPUT", "TEST", Ids.newId(), "TEST", OffsetDateTime.now(), "Test output",
                    List.of(new Posting.Line(item.id(), InventoryApi.FINISHED_GOODS, topUp))));
            return null;
        });
        StockPosition.Line start = line();
        assertThat(start.free()).isEqualByComparingTo(start.inStore().subtract(start.promised()));
        assertThat(start.waiting()).isEqualByComparingTo(start.awaitingApproval().add(start.awaitingPayment()));
        assertThat(start.free()).isGreaterThanOrEqualTo(new BigDecimal("1000"));

        // placing an order sets nothing aside: free stock stays, and the order shows as wanted
        Sales.OrderView small = as(owner, () -> orders.create(order(c, 100, null)));
        assertThat(line().free()).isEqualByComparingTo(start.free());
        assertThat(line().awaitingApproval()).isEqualByComparingTo(start.awaitingApproval().add(new BigDecimal("100")));
        assertThat(line().inStore()).isEqualByComparingTo(start.inStore());
        assertThat(stockCheck(small)).satisfies(k -> {
            assertThat(k.level()).isEqualTo("ok");
            assertThat(k.text()).startsWith("Enough: needs 100 bags, ").endsWith(" free.");
        });

        // distributors see a word, never quantities
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("AVAILABLE"));
        jdbc.sql("UPDATE inventory.items SET reorder_level = :r WHERE id = :i").param("r", line().free().add(BigDecimal.ONE)).param("i", item.id()).update();
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("LIMITED"));
        jdbc.sql("UPDATE inventory.items SET reorder_level = NULL WHERE id = :i").param("i", item.id()).update();

        // an order larger than what is free says what the plant must make; unpaid orders don't hold stock from each other
        int big = start.free().intValue() + 500;
        Sales.OrderView large = as(owner, () -> orders.create(order(c, big, null)));
        assertThat(stockCheck(large)).satisfies(k -> {
            assertThat(k.level()).isEqualTo("warn");
            assertThat(k.text()).startsWith("Short: needs ").endsWith("The plant must make 500 bags more.");
        });
        assertThat(stockCheck(small).level()).isEqualTo("ok");
        assertThat(line().free()).isEqualByComparingTo(start.free());
        assertThat(as(MANAGER, reads::queue)).filteredOn(q -> q.order().id().equals(large.id())).singleElement()
                .satisfies(q -> assertThat(q.clear()).isFalse()); // a closer look, not "all checks clear"
        assertThat(line().free()).isEqualByComparingTo(start.free());
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("AVAILABLE"));

        // an account order pays with its credit: approving it confirms it, and only now is its cement set aside
        StockPosition.Line beforeApproval = line();
        assertThat(as(MANAGER, () -> orders.approve(large.id(), null)).order().status()).isEqualTo("CONFIRMED");
        assertThat(line().promised()).isEqualByComparingTo(beforeApproval.promised().add(new BigDecimal(big)));
        assertThat(line().free()).isEqualByComparingTo(beforeApproval.free().subtract(new BigDecimal(big)));
        assertThat(line().awaitingApproval()).isEqualByComparingTo(beforeApproval.awaitingApproval().subtract(new BigDecimal(big)));
        assertThat(stockCheck(small).level()).isEqualTo("warn");
        assertThat(line().level()).isEqualTo("OUT");
        assertThat(as(owner, () -> orders.catalog(c.id()))).filteredOn(i -> SKU.equals(i.sku())).singleElement()
                .satisfies(i -> assertThat(i.stock()).isEqualTo("MADE_TO_ORDER"));
        as(MANAGER, () -> orders.cancel(large.id(), "Test over"));
        as(MANAGER, () -> orders.cancel(small.id(), "Test over"));
        assertThat(line().free()).isEqualByComparingTo(start.free()); // cancelled orders give their cement back
        assertThat(line().waiting()).isEqualByComparingTo(start.waiting());

        // a prepaid order approved and waiting for its money sets nothing aside; the verified payment does
        CustomerView prepaid = distributor("PREPAID");
        CurrentUser prepaidOwner = portal(prepaid);
        Sales.OrderView o = as(prepaidOwner, () -> orders.create(order(prepaid, 200, "BANK_TRANSFER")));
        assertThat(as(MANAGER, () -> orders.approve(o.id(), null)).order().status()).isEqualTo("CREDIT_HOLD");
        assertThat(line().free()).isEqualByComparingTo(start.free());
        assertThat(line().awaitingPayment()).isEqualByComparingTo(start.awaitingPayment().add(new BigDecimal("200")));
        // 200 bags x 75.00 + 20% = 18,000.00, reported for the order and confirmed by the cashier
        UUID notice = (UUID) as(prepaidOwner, () -> distributors.paymentNotice(o.id(), new com.pms.finance.sales.internal.DistributorService.NoticeInput(
                new BigDecimal("18000.00"), "BANK_TRANSFER", "BT-ST-" + Ids.newToken().substring(0, 6), java.time.LocalDate.now()),
                "proof.pdf", "application/pdf", "%PDF-1.4 test proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).get("id");
        as(CASHIER, () -> paymentVerification.decide(notice, new com.pms.finance.sales.internal.OrderPaymentVerification.Decision(
                "CONFIRMED", new BigDecimal("18000.00"), "BANK_TRANSFER", null, "Found on the statement")));
        waitFor(() -> "CONFIRMED".equals(orders.get(o.id()).status()));
        assertThat(line().promised()).isEqualByComparingTo(start.promised().add(new BigDecimal("200")));
        assertThat(line().free()).isEqualByComparingTo(start.free().subtract(new BigDecimal("200")));
        assertThat(line().awaitingPayment()).isEqualByComparingTo(start.awaitingPayment());

        // the sales manager's stock page counts the same way
        java.util.Map<String, Object> page = as(MANAGER, companyStock::overview);
        assertThat((List<?>) page.get("products")).map(p -> (java.util.Map<?, ?>) p).filteredOn(p -> SKU.equals(p.get("sku"))).singleElement()
                .satisfies(p -> {
                    assertThat((BigDecimal) p.get("setAside")).isEqualByComparingTo(line().promised());
                    assertThat((BigDecimal) p.get("free")).isEqualByComparingTo(line().free().max(BigDecimal.ZERO));
                });
        List<Object> paidIds = ((List<?>) page.get("paid")).stream().<Object>map(p -> ((java.util.Map<?, ?>) p).get("id")).toList();
        assertThat(paidIds).contains(o.id());
        assertThat(as(MANAGER, () -> companyStock.moves(SKU, "IN", 0, 10)).items()).isNotEmpty()
                .allSatisfy(m -> assertThat((BigDecimal) m.get("quantity")).isPositive());
        assertThat(as(MANAGER, () -> companyStock.moves(null, null, 0, 10)).items()).isNotEmpty();
        as(MANAGER, () -> orders.cancel(o.id(), "Test over"));
        assertThat(line().free()).isEqualByComparingTo(start.free());
    }

    /* ------------------------------------------------------------ helpers */

    private StockPosition.Line line() {
        return as(MANAGER, reads::stock).stream().filter(l -> SKU.equals(l.sku())).findFirst().orElseThrow();
    }

    private Sales.Check stockCheck(Sales.OrderView o) {
        return as(MANAGER, () -> reads.detail(o.id())).checks().stream().filter(k -> k.key().equals("stock-" + SKU)).findFirst().orElseThrow();
    }

    private CustomerView distributor(String type) {
        boolean account = "ACCOUNT".equals(type);
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Stock distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, account ? 30 : 0, account ? new BigDecimal("100000000") : BigDecimal.ZERO, "PER_DELIVERY", priceList,
                true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    private static Sales.OrderInput order(CustomerView c, int bags, String payment) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, BigDecimal.valueOf(bags))), "PICKUP", null,
                LocalDate.now().plusDays(1), payment, null, true);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("condition not met within 15 s");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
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
