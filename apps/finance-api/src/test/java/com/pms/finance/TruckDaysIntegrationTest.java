package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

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
import com.pms.finance.sales.internal.DistributorService;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderLoadDays.LoadDay;
import com.pms.finance.sales.internal.OrderPaymentVerification;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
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
 * Each truck on an order has its own collection day: chosen when ordering, adjusted by the sales manager, moved by the
 * distributor once paid. Each truck has 48 hours from its own day, and one that misses it is cancelled alone.
 */
@SpringBootTest
@ActiveProfiles("test")
class TruckDaysIntegrationTest {

    static final String SKU = "CEM-DAYS-50";
    static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    static final CurrentUser FINANCE = person("t-fin-days", "Test Finance", Roles.FINANCE_OFFICER, null);
    static final CurrentUser MANAGER = person("t-salesmanager-days", "Kwaku Mensah", Roles.SALES_MANAGER, null);
    static final CurrentUser CASHIER = person("t-cashier-days", "Test cashier", Roles.CASHIER, null);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired LoadingService loading;
    @Autowired CreditControlApi credit;
    @Autowired DistributorService distributors;
    @Autowired OrderPaymentVerification paymentVerification;
    @Autowired com.pms.finance.platform.settings.SettingsService settings;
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
            pricing.upsertProduct(new PricingService.ProductInput(SKU, "Test cement 42.5R, 50 kg (days)", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-DAYS'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-DAYS', 'Test truck day prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, :sku, 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).param("sku", SKU).update();
            return id;
        });
    }

    @Test
    void eachTruckHasItsOwnDayAndItsOwnFortyEightHours() {
        CustomerView c = distributor("PREPAID");
        CurrentUser portal = portalUser(c);
        LocalDate d1 = today.plusDays(1), d2 = today.plusDays(3);

        // Days too far apart, or in the past, are refused.
        assertRule(() -> as(portal, () -> orders.create(order(c, List.of(new LoadDay(SKU, 1, d1), new LoadDay(SKU, 2, today.plusDays(9)))))), "TRUCK_DAYS_SPREAD");
        assertRule(() -> as(portal, () -> orders.create(order(c, List.of(new LoadDay(SKU, 1, today.minusDays(1)), new LoadDay(SKU, 2, d1))))), "DATE_OUT_OF_RANGE");
        assertRule(() -> as(portal, () -> orders.create(order(c, List.of(new LoadDay(SKU, 3, d1))))), "TRUCK_LOAD");

        var o = as(portal, () -> orders.create(order(c, List.of(new LoadDay(SKU, 2, d2), new LoadDay(SKU, 1, d1)))));
        assertThat(o.requestedDate()).isEqualTo(d1);
        assertThat(reads.detail(o.id()).loadDays()).extracting(LoadDay::loadIndex, LoadDay::day)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, d1), org.assertj.core.groups.Tuple.tuple(2, d2));

        as(MANAGER, () -> orders.approve(o.id(), null));
        BigDecimal total = orders.get(o.id()).total();
        verifyPaid(tellPaid(portal, o, total.toPlainString(), "DAYS-" + Ids.newToken()), total.toPlainString());
        var paid = orders.get(o.id());
        assertThat(paid.status()).isEqualTo("CONFIRMED");

        List<Sales.SlipView> slips = slips(o.id());
        assertThat(slips).hasSize(2);
        Sales.SlipView first = slips.get(0), second = slips.get(1);
        assertThat(first.loadIndex()).isEqualTo(1);
        assertThat(first.collectOn()).isEqualTo(d1);
        assertThat(second.collectOn()).isEqualTo(d2);
        assertThat(first.collectBy()).isCloseTo(due(paid.fullyPaidAt(), d1), within(1, ChronoUnit.SECONDS));
        assertThat(second.collectBy()).isCloseTo(due(paid.fullyPaidAt(), d2), within(1, ChronoUnit.SECONDS));
        assertThat(paid.pickupDeadline()).isCloseTo(second.collectBy(), within(1, ChronoUnit.SECONDS));

        // The gate goes by each truck's own day.
        assertThat(loading.gate(second.slipNo()).scheduledDate()).isEqualTo(d2);
        assertThat(loading.gate(second.slipNo()).problems()).anySatisfy(p -> assertThat(p).startsWith("Booked for"));

        // Paid and approved: the distributor changes only trucks and days, not what was ordered.
        assertRule(() -> as(portal, () -> orders.update(o.id(), order(c, List.of()))), "PAID_ORDER");
        assertThat(as(portal, () -> reads.detail(o.id())).can().edit()).isFalse();
        assertThat(as(portal, () -> reads.detail(o.id())).can().assignTrucks()).isTrue();

        // A day alone moves one truck; its 48 hours start again from the new day.
        LocalDate moved = today.plusDays(2);
        as(portal, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(second.id(), null, null, null, null, null, moved))));
        Sales.SlipView after = slip(o.id(), second.id());
        assertThat(after.collectOn()).isEqualTo(moved);
        assertThat(after.collectBy()).isCloseTo(due(paid.fullyPaidAt(), moved), within(1, ChronoUnit.SECONDS));
        assertThat(reads.detail(o.id()).events()).anySatisfy(e -> assertThat(e.kind()).isEqualTo("TRUCK_DAYS_CHANGED"));
        assertThat(reads.detail(o.id()).loadDays()).anySatisfy(d -> {
            assertThat(d.loadIndex()).isEqualTo(2);
            assertThat(d.day()).isEqualTo(moved);
        });
        // Not beyond the spread from the first truck, and not into the past.
        assertRule(() -> as(portal, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(second.id(), null, null, null, null, null, d1.plusDays(8))))), "TRUCK_DAYS_SPREAD");
        assertRule(() -> as(portal, () -> orders.assignTrucks(o.id(), List.of(new Sales.TruckAssignment(second.id(), null, null, null, null, null, today.minusDays(1))))), "DATE_PASSED");

        // The first truck misses its 48 hours: it is cancelled alone and its share is no longer held.
        BigDecimal held = credit.reserved(c.id());
        jdbc.sql("UPDATE sales.loading_slips SET collect_by = now() - interval '1 second' WHERE id = :s").param("s", first.id()).update();
        as(MANAGER, () -> orders.expireTruck(first.id()));
        assertThat(slip(o.id(), first.id()).status()).isEqualTo("CANCELLED");
        assertThat(slip(o.id(), first.id()).expiredAt()).isNotNull();
        assertThat(slip(o.id(), second.id()).status()).isEqualTo("ISSUED");
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        assertThat(orders.get(o.id()).pickupExpiredAt()).isNull();
        assertThat(credit.reserved(c.id())).isLessThan(held).isGreaterThan(BigDecimal.ZERO);
        assertThat(reads.detail(o.id()).events()).anySatisfy(e -> assertThat(e.kind()).isEqualTo("TRUCK_EXPIRED"));

        // The last truck misses its time too: the order ends and nothing stays held.
        jdbc.sql("UPDATE sales.loading_slips SET collect_by = now() - interval '1 second' WHERE id = :s").param("s", second.id()).update();
        as(MANAGER, () -> orders.expireTruck(second.id()));
        assertThat(orders.get(o.id()).status()).isEqualTo("CANCELLED");
        assertThat(orders.get(o.id()).pickupExpiredAt()).isNotNull();
        assertThat(credit.reserved(c.id())).isEqualByComparingTo("0");
    }

    @Test
    void allTrucksOnOneDayByDefaultAndTheManagerCanSpreadOrMoveThem() {
        CustomerView c = distributor("ACCOUNT");
        CurrentUser portal = portalUser(c);
        LocalDate d1 = today.plusDays(1);
        var o = as(portal, () -> orders.create(new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, twoTrucks())), "PICKUP", null,
                d1, null, null, true)));
        assertThat(reads.detail(o.id()).loadDays()).hasSize(2).allSatisfy(d -> assertThat(d.day()).isEqualTo(d1));

        // The manager gives the second truck its own day when approving.
        as(MANAGER, () -> orders.approve(o.id(), new Sales.DecisionInput(null, null, null, List.of(new LoadDay(SKU, 2, today.plusDays(4))))));
        assertThat(orders.get(o.id()).status()).isEqualTo("CONFIRMED");
        List<Sales.SlipView> slips = slips(o.id());
        assertThat(slips).extracting(Sales.SlipView::collectOn).containsExactly(d1, today.plusDays(4));
        // Credit orders have no 48-hour clock.
        assertThat(slips).allSatisfy(s -> assertThat(s.collectBy()).isNull());

        // Moving the order moves every truck together.
        as(MANAGER, () -> orders.reschedule(o.id(), new Sales.DecisionInput("Plant shutdown", today.plusDays(2), null)));
        assertThat(slips(o.id())).extracting(Sales.SlipView::collectOn).containsExactly(today.plusDays(2), today.plusDays(5));
        assertThat(orders.get(o.id()).scheduledDate()).isEqualTo(today.plusDays(2));

        // A truck already at the plant keeps its day.
        UUID atPlant = slips(o.id()).get(0).id();
        jdbc.sql("UPDATE sales.loading_slips SET status = 'WEIGHED_IN' WHERE id = :s").param("s", atPlant).update();
        assertRule(() -> as(MANAGER, () -> orders.reschedule(o.id(), new Sales.DecisionInput(null, null, null, List.of(new LoadDay(SKU, 1, today.plusDays(3)))))), "SLIP_IN_USE");
        // The other one still moves.
        as(MANAGER, () -> orders.reschedule(o.id(), new Sales.DecisionInput(null, null, null, List.of(new LoadDay(SKU, 2, today.plusDays(3))))));
        assertThat(slip(o.id(), slips(o.id()).get(1).id()).collectOn()).isEqualTo(today.plusDays(3));
    }

    /* ---------------------------------------------------------------- helpers */

    private Sales.OrderInput order(CustomerView c, List<LoadDay> days) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, twoTrucks())), "PICKUP", null,
                today.plusDays(1), "ACCOUNT".equals(c.accountType()) ? null : "BANK_TRANSFER", null, true, null, days);
    }

    /** Two full trucks of bags, whatever the truck size is set to. */
    private BigDecimal twoTrucks() {
        return BigDecimal.valueOf(2L * settings.integer(com.pms.finance.platform.settings.SettingKey.SALES_TRUCK_MAX_BAGS));
    }

    private static OffsetDateTime due(OffsetDateTime paidAt, LocalDate day) {
        OffsetDateTime start = day.atStartOfDay(ACCRA).toOffsetDateTime();
        return (paidAt.isAfter(start) ? paidAt : start).plusHours(48);
    }

    private List<Sales.SlipView> slips(UUID order) {
        return loading.forOrder(order).stream().filter(s -> !"CANCELLED".equals(s.status()) || s.expiredAt() != null)
                .sorted(Comparator.comparing(Sales.SlipView::loadIndex)).toList();
    }

    private Sales.SlipView slip(UUID order, UUID id) {
        return loading.forOrder(order).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private UUID tellPaid(CurrentUser portal, Sales.OrderView order, String amount, String ref) {
        return (UUID) as(portal, () -> distributors.paymentNotice(order.id(), new DistributorService.NoticeInput(new BigDecimal(amount), "BANK_TRANSFER", ref, LocalDate.now()),
                "proof.pdf", "application/pdf", "%PDF-1.4 test proof".getBytes()).get("id"));
    }

    private void verifyPaid(UUID notice, String amount) {
        as(CASHIER, () -> paymentVerification.decide(notice, new OrderPaymentVerification.Decision("CONFIRMED", new BigDecimal(amount), "BANK_TRANSFER", null,
                "Checked against the statement")));
    }

    private CustomerView distributor(String type) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Truck days distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, "ACCOUNT".equals(type) ? 30 : 0, "ACCOUNT".equals(type) ? new BigDecimal("1000000") : BigDecimal.ZERO,
                "PER_DELIVERY", priceList, true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-portal-days-" + Ids.newToken().substring(0, 8);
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
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
