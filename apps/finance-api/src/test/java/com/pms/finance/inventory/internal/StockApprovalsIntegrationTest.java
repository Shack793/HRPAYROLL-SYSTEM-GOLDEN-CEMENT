// Stock adjustments, counts that differ and dumping requests change stock only once finance and the general manager have both signed; paper sacks are now two paper bag types.
package com.pms.finance.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.internal.Disposals.DisposalInput;
import com.pms.finance.inventory.internal.Disposals.DisposalView;
import com.pms.finance.inventory.internal.StockControl.AdjustmentInput;
import com.pms.finance.inventory.internal.StockControl.AdjustmentView;
import com.pms.finance.inventory.internal.StockControl.CountInput;
import com.pms.finance.inventory.internal.StockControl.CountView;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class StockApprovalsIntegrationTest {

    static final CurrentUser STORE = person("t-sa-store", "Kojo Store", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-sa-ops", "Ama Supervisor", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser GM = person("t-sa-gm", "Nana Manager", Roles.GENERAL_MANAGER);
    static final CurrentUser FINANCE = person("t-sa-fin", "Efua Finance", Roles.FINANCE_SUPERVISOR);

    @Autowired StockControl control;
    @Autowired Disposals disposals;
    @Autowired StockLedger ledger;
    @Autowired ApprovalsApi approvals;
    @Autowired JdbcClient jdbc;
    @Autowired FinanceClock clock;

    UUID clay;

    @BeforeEach
    void clay() {
        clay = UUID.randomUUID();
        String code = "TCLAY" + System.nanoTime() % 1_000_000_000L;
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom) VALUES (:id, :code, 'Test clay', 'RAW_MATERIAL', 'TONNE')")
                .param("id", clay).param("code", code).update();
        as(STORE, () -> {
            ledger.post(new InventoryApi.Posting("OPENING", "TEST", UUID.randomUUID(), "T-OPEN-" + code, clock.now(), "Opening count",
                    List.of(new InventoryApi.Posting.Line(clay, InventoryApi.RAW_MATERIALS, new BigDecimal("100")))));
            return null;
        });
    }

    @Test
    void anAdjustmentChangesStockOnlyWhenTheGeneralManagerAndFinanceHaveSigned() {
        AdjustmentView a = as(STORE, () -> control.requestAdjustment(new AdjustmentInput(clay, "RAW_MATERIALS", new BigDecimal("-5"), "SPILLAGE",
                "Wet clay swept up at the bay")));
        assertThat(a.status()).isEqualTo("PENDING");
        assertThat(a.approvalId()).isNotNull();
        assertRule(() -> as(SUPERVISOR, () -> control.decideAdjustment(a.id(), true, null)), "FORBIDDEN");
        AdjustmentView signed = as(GM, () -> control.decideAdjustment(a.id(), true, null));
        assertThat(signed.signedBy()).isEqualTo("Nana Manager");
        assertThat(signed.signedByMe()).isTrue();
        assertThat(as(FINANCE, () -> control.adjustment(a.id())).signedByMe()).isFalse();
        assertThat(balance()).isEqualByComparingTo("100");
        assertRule(() -> as(GM, () -> control.decideAdjustment(a.id(), true, null)), "ALREADY_SIGNED");
        as(FINANCE, () -> approvals.sign(a.approvalId(), true, "Checked against the bay photos"));
        AdjustmentView done = control.adjustment(a.id());
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.decidedName()).isEqualTo("Efua Finance");
        assertThat(balance()).isEqualByComparingTo("95");

        AdjustmentView b = as(STORE, () -> control.requestAdjustment(new AdjustmentInput(clay, "RAW_MATERIALS", new BigDecimal("3"), "FOUND",
                "Found behind the clinker bay")));
        as(FINANCE, () -> approvals.sign(b.approvalId(), true, null));
        assertRule(() -> as(FINANCE, () -> approvals.sign(b.approvalId(), true, null)), "ALREADY_SIGNED");
        assertRule(() -> as(GM, () -> control.decideAdjustment(b.id(), false, null)), "REASON_REQUIRED");
        as(GM, () -> control.decideAdjustment(b.id(), false, "Not what the weighbridge shows"));
        assertThat(control.adjustment(b.id()).status()).isEqualTo("REJECTED");
        assertThat(balance()).isEqualByComparingTo("95");
    }

    @Test
    void aCountThatMatchesNeedsNoOneAndOneThatDiffersWaitsForBothSignatures() {
        CountView same = as(STORE, () -> control.submitCount(new CountInput("RAW_MATERIALS", null, List.of(new CountInput.CountLine(clay, new BigDecimal("100"))))));
        assertThat(same.status()).isEqualTo("APPROVED");
        assertThat(same.approvalId()).isNull();
        CountView off = as(STORE, () -> control.submitCount(new CountInput("RAW_MATERIALS", "Month-end count",
                List.of(new CountInput.CountLine(clay, new BigDecimal("97.5"))))));
        assertThat(off.status()).isEqualTo("SUBMITTED");
        assertThat(as(GM, () -> control.decideCount(off.id(), true, null)).signedByMe()).isTrue();
        assertThat(balance()).isEqualByComparingTo("100");
        as(FINANCE, () -> approvals.sign(off.approvalId(), true, null));
        assertThat(control.count(off.id()).status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualByComparingTo("97.5");
    }

    @Test
    void dumpingIsAskedForSignedAndCanBeCancelledBeforeATruckIsBooked() {
        assertRule(() -> as(STORE, () -> disposals.request(new DisposalInput(clay, new BigDecimal("150"), "WET", "Soaked in the rain", "Ningo dump site", null))),
                "NOT_ENOUGH");
        DisposalView d = as(STORE, () -> disposals.request(new DisposalInput(clay, new BigDecimal("12.5"), "WET", "Soaked in the rain", "Ningo dump site", null)));
        assertThat(d.status()).isEqualTo("PENDING");
        assertThat(d.disposalNo()).startsWith("DMP-");
        assertThat(as(GM, () -> disposals.decide(d.id(), true, null)).signedByMe()).isTrue();
        as(FINANCE, () -> approvals.sign(d.approvalId(), true, null));
        assertThat(disposals.job(d.id()).orElseThrow().status()).isEqualTo("APPROVED");
        assertThat(disposals.toBook()).extracting(j -> j.id()).contains(d.id());
        assertThat(balance()).isEqualByComparingTo("100");
        DisposalView cancelled = as(STORE, () -> disposals.cancel(d.id(), "Dried out and usable again"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");

        DisposalView e = as(STORE, () -> disposals.request(new DisposalInput(clay, new BigDecimal("2"), "SWEEPINGS", "Floor sweepings", "Ningo dump site", null)));
        as(STORE, () -> disposals.cancel(e.id(), "Asked twice"));
        assertThat(jdbc.sql("SELECT status FROM approvals.requests WHERE id = :id").param("id", e.approvalId()).query(String.class).single())
                .isEqualTo("CANCELLED");
    }

    @Test
    void paperSacksAreTwoPaperBagTypes() {
        assertThat(jdbc.sql("SELECT code FROM inventory.items WHERE code LIKE 'PAPER-BAG-%' AND kind = 'PACKAGING' ORDER BY code").query(String.class).list())
                .containsExactly("PAPER-BAG-32.5R", "PAPER-BAG-42.5R");
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.items WHERE code = 'SACK-50KG'").query(Long.class).single()).isZero();
    }

    private BigDecimal balance() {
        return ledger.balance(clay, InventoryApi.RAW_MATERIALS);
    }

    private static CurrentUser person(String id, String name, String role) {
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
