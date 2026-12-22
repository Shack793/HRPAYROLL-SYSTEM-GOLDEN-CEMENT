// Stock planning against a real PostgreSQL: dispatches and a confirmed order become a forecast, materials follow the active mix, and settings, reorder levels, nightly forecasts and accuracy behave.
package com.pms.finance.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ForecastingIntegrationTest {

    static final CurrentUser RAW = person("t-raw", "Ama Mensah", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-supervisor", "Kofi Boateng", Roles.OPERATIONS_SUPERVISOR);

    @Autowired JdbcClient jdbc;
    @Autowired Forecasting forecasting;
    @Autowired StockLedger ledger;
    @Autowired FinanceClock clock;

    @Test
    void dispatchesAndAConfirmedOrderBecomeAPlanThatTheSupervisorTunes() {
        String tag = String.valueOf(System.nanoTime() % 1_000_000_000L);
        String sku = "TFC" + tag + "-50KG";
        UUID clinker = UUID.randomUUID();
        UUID cement = UUID.randomUUID();
        LocalDate today = clock.today();
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom, reorder_level) VALUES (:id, :code, :name, 'RAW_MATERIAL', 'TONNE', 50)")
                .param("id", clinker).param("code", "TCLK" + tag).param("name", "Test clinker " + tag).update();
        jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit) VALUES (:id, :code, :name, 'FINISHED_GOOD', 'BAG', :sku, 50)
                """).param("id", cement).param("code", sku).param("name", "Test cement " + tag).param("sku", sku).update();
        as(SUPERVISOR, () -> {
            ledger.post(new InventoryApi.Posting("OPENING", "TEST", UUID.randomUUID(), "T-OPEN-" + tag, clock.now().minusDays(40), "Opening count",
                    List.of(new InventoryApi.Posting.Line(clinker, InventoryApi.RAW_MATERIALS, new BigDecimal("300")),
                            new InventoryApi.Posting.Line(cement, InventoryApi.FINISHED_GOODS, new BigDecimal("1000")))));
            return null;
        });
        UUID boq = UUID.randomUUID();
        jdbc.sql("INSERT INTO production.boqs (id, product_sku, version, status, created_by, created_name) VALUES (:id, :sku, 1, 'DRAFT', 't-fg', 'Kojo Asare')")
                .param("id", boq).param("sku", sku).update();
        jdbc.sql("INSERT INTO production.boq_lines (boq_id, item_id, qty_per_tonne, allowance_pct) VALUES (:b, :m, 0.7, 0)")
                .param("b", boq).param("m", clinker).update();
        jdbc.sql("""
                UPDATE production.boqs SET status = 'ACTIVE', submitted_at = now(), decided_by = 't-supervisor', decided_name = 'Kofi Boateng',
                    decided_at = now() WHERE id = :id
                """).param("id", boq).update();
        UUID customer = UUID.randomUUID();
        jdbc.sql("INSERT INTO customers.customers (id, code, name, segment, category, account_type, credit_limit) VALUES (:id, :code, :name, 'CONTRACTOR', 'CONSTRUCTION', 'ACCOUNT', 1000)")
                .param("id", customer).param("code", "FC-" + tag).param("name", "Forecast test " + tag).update();
        UUID delivered = order(customer, "DELIVERED", today.minusDays(40), sku, 7000, tag + "A");
        for (int d = 1; d <= 35; d++) {
            slip(delivered, d, sku, 200, today.minusDays(d).atTime(10, 0).atZone(clock.zone()).toOffsetDateTime(), tag + "A" + d);
        }
        order(customer, "CONFIRMED", today.plusDays(2), sku, 4000, tag + "B");

        var plan = forecasting.plan(14);
        var product = plan.products().stream().filter(p -> p.itemId().equals(cement)).findFirst().orElseThrow();
        assertThat(product.method()).isNotEqualTo("NONE");
        assertThat(product.historyDays()).isEqualTo(35);
        assertThat(product.forecastTonnes().doubleValue()).isCloseTo(140, within(0.5));
        assertThat(product.committedTonnes().doubleValue()).isCloseTo(200, within(1e-6));
        assertThat(product.committedOrders()).isEqualTo(1);
        assertThat(product.demandTonnes().doubleValue()).isCloseTo(200, within(1e-6));
        assertThat(product.onHandTonnes().doubleValue()).isCloseTo(50, within(1e-6));
        assertThat(product.runsOutOn()).isEqualTo(today.plusDays(2));
        assertThat(product.state()).isEqualTo("RUNS_OUT");
        assertThat(product.suggestedTonnes().doubleValue()).isCloseTo(200 + 70 - 50, within(0.5));
        assertThat(product.materials()).singleElement().satisfies(m -> assertThat(m.quantity().doubleValue()).isCloseTo(220 * 0.7, within(0.5)));
        assertThat(product.weeks()).hasSize(8 + 2);

        var material = plan.materials().stream().filter(m -> m.itemId().equals(clinker)).findFirst().orElseThrow();
        assertThat(material.needSource()).isEqualTo("FORECAST");
        assertThat(material.dailyNeed().doubleValue()).isCloseTo(7, within(0.01));
        assertThat(material.onHand().doubleValue()).isCloseTo(300, within(1e-6));
        assertThat(material.leadTimeDays()).isEqualTo(Forecasting.DEFAULT_LEAD_TIME);
        assertThat(material.leadTimeSet()).isFalse();
        assertThat(material.suggestedReorderPoint().doubleValue()).isCloseTo(7 * 14, within(0.1));
        assertThat(material.reorderPoint().doubleValue()).isCloseTo(7 * 14, within(0.1));
        assertThat(material.status()).isEqualTo("OK");
        assertThat(material.usedBy()).containsExactly("Test cement " + tag);

        assertRule(() -> as(RAW, () -> forecasting.saveSettings(new Forecasting.PlanningSettingsInput(new BigDecimal("97.5"), 120, 10))), "FORBIDDEN");
        var before = forecasting.settings();
        var saved = as(SUPERVISOR, () -> forecasting.saveSettings(new Forecasting.PlanningSettingsInput(new BigDecimal("97.5"), 120, 10)));
        assertThat(saved.serviceLevelPct()).isEqualByComparingTo("97.5");
        assertThat(saved.updatedName()).isEqualTo("Kofi Boateng");
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action = 'inventory.planning_settings_changed' AND actor_name = 'Kofi Boateng'")
                .query(Long.class).single()).isPositive();
        assertRule(() -> as(SUPERVISOR, () -> forecasting.saveSettings(new Forecasting.PlanningSettingsInput(new BigDecimal("99.95"), 120, 10))), "BAD_NUMBER");
        as(SUPERVISOR, () -> forecasting.saveSettings(new Forecasting.PlanningSettingsInput(before.serviceLevelPct(), before.historyDays(), before.reviewDays())));

        assertRule(() -> as(SUPERVISOR, () -> forecasting.saveItem(clinker, new Forecasting.PlanningItemInput(0, null, null))), "BAD_NUMBER");
        as(SUPERVISOR, () -> forecasting.saveItem(clinker, new Forecasting.PlanningItemInput(21, new BigDecimal("25"), null)));
        as(SUPERVISOR, () -> forecasting.saveItem(cement, new Forecasting.PlanningItemInput(null, null, 10)));
        var tuned = forecasting.plan(14);
        var tunedMaterial = tuned.materials().stream().filter(m -> m.itemId().equals(clinker)).findFirst().orElseThrow();
        assertThat(tunedMaterial.leadTimeDays()).isEqualTo(21);
        assertThat(tunedMaterial.leadTimeSet()).isTrue();
        assertThat(tunedMaterial.orderMultiple()).isEqualByComparingTo("25");
        assertThat(tuned.products().stream().filter(p -> p.itemId().equals(cement)).findFirst().orElseThrow().coverTargetDays()).isEqualTo(10);

        assertRule(() -> as(RAW, () -> forecasting.setReorderLevel(clinker, new Forecasting.ReorderLevelInput(new BigDecimal("147.5")))), "FORBIDDEN");
        assertRule(() -> as(SUPERVISOR, () -> forecasting.setReorderLevel(cement, new Forecasting.ReorderLevelInput(new BigDecimal("10")))),
                "NOT_A_MATERIAL");
        as(SUPERVISOR, () -> forecasting.setReorderLevel(clinker, new Forecasting.ReorderLevelInput(new BigDecimal("147.5"))));
        assertThat(jdbc.sql("SELECT reorder_level FROM inventory.items WHERE id = :id").param("id", clinker).query(BigDecimal.class).single())
                .isEqualByComparingTo("147.5");

        forecasting.snapshot();
        forecasting.snapshot();
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.forecast_snapshots WHERE item_id = :id AND made_on = :on")
                .param("id", cement).param("on", today).query(Long.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.sql("UPDATE inventory.forecast_snapshots SET tonnes = 0 WHERE item_id = :id").param("id", cement).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("kept as they were made");

        jdbc.sql("INSERT INTO inventory.forecast_snapshots (made_on, item_id, days, tonnes, method) VALUES (:on, :id, 7, 77, 'SMOOTHING')")
                .param("on", today.minusDays(10)).param("id", cement).update();
        var measured = forecasting.plan(14).products().stream().filter(p -> p.itemId().equals(cement)).findFirst().orElseThrow();
        assertThat(measured.accuracy()).isNotNull();
        assertThat(measured.accuracy().forecasts()).isEqualTo(1);
        assertThat(measured.accuracy().error().doubleValue()).isCloseTo(0.1, within(1e-3));
        assertThat(measured.accuracy().bias().doubleValue()).isCloseTo(0.1, within(1e-3));
        assertThat(forecasting.summary()).containsKeys("orderNow", "orderSoon", "shortages", "runsOut");
    }

    private UUID order(UUID customer, String status, LocalDate requested, String sku, int bags, String ref) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO sales.orders (id, order_no, customer_id, channel, status, requested_date, payment_method, created_by, created_name)
                VALUES (:id, :no, :customer, 'OFFICER', :status, :requested, 'CASH', 't-sales', 'Efua Owusu')
                """).param("id", id).param("no", "SO-T" + ref).param("customer", customer).param("status", status)
                .param("requested", requested).update();
        jdbc.sql("""
                INSERT INTO sales.order_lines (id, order_id, line_no, sku, description, quantity, uom, unit_price, list_price, net, tax_code, tax, kind)
                VALUES (:id, :order, 1, :sku, 'Test cement', :qty, 'BAG', 80, 80, :net, 'VAT', 0, 'PRODUCT')
                """).param("id", UUID.randomUUID()).param("order", id).param("sku", sku).param("qty", bags).param("net", bags * 80).update();
        return id;
    }

    private void slip(UUID order, int seq, String sku, int bags, OffsetDateTime at, String ref) {
        jdbc.sql("""
                INSERT INTO sales.loading_slips (id, slip_no, token, order_id, truck_seq, sku, quantity, uom, tonnes, status, bags_loaded, dispatched_at)
                VALUES (:id, :no, :token, :order, :seq, :sku, :qty, 'BAG', :tonnes, 'DISPATCHED', :qty, :at)
                """).param("id", UUID.randomUUID()).param("no", "LS-T" + ref).param("token", "t" + ref).param("order", order).param("seq", seq)
                .param("sku", sku).param("qty", bags).param("tonnes", bags * 0.05).param("at", at).update();
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
