// Stores for spares against a real PostgreSQL: a spare is received at the stores, issued to a department never beyond stock, flagged when low, and left out of stock planning.
package com.pms.finance.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.internal.StockControl.SpareIssueInput;
import com.pms.finance.inventory.internal.StockLedger.ItemInput;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class StoresIntegrationTest {

    static final CurrentUser RAW = person("t-st-raw", "Ama Mensah", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-st-sup", "Kofi Boateng", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser FINANCE = person("t-st-fin", "Efua Owusu", Roles.FINANCE_OFFICER);

    @Autowired StockLedger ledger;
    @Autowired StockControl control;
    @Autowired Forecasting forecasting;
    @Autowired FinanceClock clock;

    @Test
    void aSpareIsReceivedIssuedNeverBeyondStockFlaggedWhenLowAndNotPlanned() {
        String tag = String.valueOf(System.nanoTime() % 1_000_000_000L);
        var bearing = as(SUPERVISOR, () -> ledger.saveItem(null, new ItemInput("TSP" + tag, "Test bearing " + tag, "SPARE", "PIECE", null, null,
                new BigDecimal("5"), true, true)));
        assertThat(bearing.kind()).isEqualTo("SPARE");
        assertThat(bearing.critical()).isTrue();
        assertThatThrownBy(() -> as(SUPERVISOR, () -> ledger.saveItem(null, new ItemInput("TSX" + tag, "Bad unit " + tag, "SPARE", "TONNE", null, null,
                null, true, false)))).isInstanceOf(BusinessRuleException.class);

        as(RAW, () -> {
            ledger.post(new InventoryApi.Posting("RECEIPT", "PROCUREMENT_RECEIPT", UUID.randomUUID(), "GRN-" + tag, clock.now(), "Delivered",
                    List.of(new InventoryApi.Posting.Line(bearing.id(), InventoryApi.STORES, new BigDecimal("8")))));
            return null;
        });
        assertThat(ledger.balance(bearing.id(), InventoryApi.STORES)).isEqualByComparingTo("8");
        assertThat(as(RAW, () -> control.stores())).anySatisfy(s -> {
            assertThat(s.itemId()).isEqualTo(bearing.id());
            assertThat(s.critical()).isTrue();
            assertThat(s.belowReorder()).isFalse();
        });

        var issued = as(RAW, () -> control.issue(new SpareIssueInput(bearing.id(), new BigDecimal("5"), "Maintenance", "Mill drive")));
        assertThat(issued.remaining()).isEqualByComparingTo("3");
        assertThatThrownBy(() -> as(RAW, () -> control.issue(new SpareIssueInput(bearing.id(), new BigDecimal("4"), "Maintenance", null))))
                .isInstanceOf(BusinessRuleException.class).extracting(e -> ((BusinessRuleException) e).code()).isEqualTo("NOT_ENOUGH");
        assertThatThrownBy(() -> as(FINANCE, () -> control.issue(new SpareIssueInput(bearing.id(), BigDecimal.ONE, "Maintenance", null))))
                .isInstanceOf(BusinessRuleException.class).extracting(e -> ((BusinessRuleException) e).code()).isEqualTo("FORBIDDEN");
        assertThat(ledger.balance(bearing.id(), InventoryApi.STORES)).isEqualByComparingTo("3");

        assertThat(as(RAW, () -> control.stores())).anySatisfy(s -> {
            assertThat(s.itemId()).isEqualTo(bearing.id());
            assertThat(s.belowReorder()).isTrue();
        });
        assertThat(as(RAW, () -> ledger.summary()).get("belowReorder").toString()).contains(bearing.code());

        var plan = as(SUPERVISOR, () -> forecasting.plan(14));
        assertThat(plan.materials()).noneMatch(m -> m.itemId().equals(bearing.id()));
        assertThat(plan.products()).noneMatch(p -> p.itemId().equals(bearing.id()));
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
