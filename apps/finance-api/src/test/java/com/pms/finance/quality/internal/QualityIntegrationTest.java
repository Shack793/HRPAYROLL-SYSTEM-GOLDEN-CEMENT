// The lab against a real PostgreSQL: specifications, mill feedback, corrections, raw material decisions, bag weights and silo release.
package com.pms.finance.quality.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class QualityIntegrationTest {

    static final String GRADE = "CEM II/A-L 42.5R";
    static final CurrentUser ANALYST = person("t-lab", "Efua Sarpong", Roles.LAB_ANALYST);
    static final CurrentUser MANAGER = person("t-quality", "Yaw Boateng", Roles.QUALITY_MANAGER);
    static final CurrentUser PRODUCTION = person("t-finished", "Kojo Asare", Roles.FINISHED_GOODS_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired Specs specs;
    @Autowired Samples samples;
    @Autowired Dispatch dispatch;
    @Autowired LabDashboard dashboard;
    @Autowired MillTests millTests;

    @Test
    void aMillResultOutOfSpecificationReachesTheControlRoomAndACorrectionNeedsItsReason() {
        assertRule(() -> as(ANALYST, () -> specs.save(new Specs.SpecInput(GRADE, "PRODUCT", "BLAINE", List.of("MILL", "SILO"), new BigDecimal("3500"),
                new BigDecimal("4200"), "Plant target"))), "FORBIDDEN");
        var spec = as(MANAGER, () -> specs.save(new Specs.SpecInput(GRADE, "PRODUCT", "BLAINE", List.of("MILL", "SILO"), new BigDecimal("3500"),
                new BigDecimal("4200"), "Plant target, to confirm with plant trials")));
        assertThat(spec.stages()).containsExactly("MILL", "SILO");

        assertRule(() -> as(ANALYST, () -> samples.register(sample("MILL", null, null, null))), "REQUIRED");
        var mill = as(ANALYST, () -> samples.register(sample("MILL", "Mill 1", null, null)));
        assertThat(mill.sampleNo()).startsWith("LAB-");
        var told = as(ANALYST, () -> samples.record(mill.id(), results("BLAINE", "3300", null)));
        assertThat(told.get("toldMill")).isEqualTo(List.of("Blaine fineness"));
        var open = as(ANALYST, () -> dispatch.feedback("OPEN")).stream().filter(f -> f.sampleId().equals(mill.id())).findFirst().orElseThrow();
        assertThat(open.message()).contains("Blaine fineness 3300").contains("below 3500").contains("Mill 1");
        assertRule(() -> as(PRODUCTION, () -> dispatch.acknowledge(open.id(), null)), "REQUIRED");
        var done = as(PRODUCTION, () -> dispatch.acknowledge(open.id(), "Separator speed raised from 80 to 86 %"));
        assertThat(done.status()).isEqualTo("ACKNOWLEDGED");

        assertRule(() -> as(ANALYST, () -> samples.record(mill.id(), results("BLAINE", "3600", null))), "CORRECTION_REASON");
        var corrected = as(ANALYST, () -> samples.record(mill.id(), results("BLAINE", "3600", "Typed 3300 instead of 3600")));
        assertThat(((Samples.SampleView) corrected.get("sample")).outOfSpec()).isZero();
        as(ANALYST, () -> samples.record(mill.id(), results("SO3", "2.9", null)));
        var millTest = as(PRODUCTION, () -> millTests.list(1)).stream().filter(t -> t.sampleId().equals(mill.id())).findFirst().orElseThrow();
        assertThat(millTest.results()).extracting(MillTests.Result::parameter).containsExactly("BLAINE", "SO3");
        assertThat(millTest.results().getFirst().inSpec()).isTrue();
        assertRule(() -> as(PRODUCTION, () -> millTests.list(91)), "BAD_NUMBER");

        var silo = as(ANALYST, () -> samples.register(sample("SILO", "Silo 2", null, null)));
        assertRule(() -> as(ANALYST, () -> samples.record(silo.id(), results("STRENGTH_2D", "24", null))), "TOO_EARLY");
        assertThat(as(ANALYST, samples::due)).anyMatch(d -> d.get("sampleId").equals(silo.id()) && d.get("parameter").equals("SO3"));
    }

    @Test
    void aRawMaterialDeliveryIsSampledOnceAndOnlyTheQualityManagerDecidesOnIt() {
        UUID ticket = delivery();
        assertThat(as(ANALYST, samples::receipts)).anyMatch(r -> r.get("id").equals(ticket));
        var raw = as(ANALYST, () -> samples.register(new Samples.SampleInput("RAW_MATERIAL", null, null, null, ticket, null, null, null)));
        assertThat(raw.subject()).isEqualTo("Clinker");
        assertRule(() -> as(ANALYST, () -> samples.register(new Samples.SampleInput("RAW_MATERIAL", null, null, null, ticket, null, null, null))),
                "ALREADY_SAMPLED");
        assertRule(() -> as(MANAGER, () -> samples.decide(raw.id(), new Samples.SampleDecisionInput("ACCEPTED", null))), "NO_RESULTS");
        as(ANALYST, () -> samples.record(raw.id(), results("FREE_LIME", "2.5", null)));
        assertRule(() -> as(ANALYST, () -> samples.decide(raw.id(), new Samples.SampleDecisionInput("REJECTED", "Free lime too high"))), "NOT_APPROVER");
        assertRule(() -> as(MANAGER, () -> samples.decide(raw.id(), new Samples.SampleDecisionInput("ACCEPTED", null))), "REQUIRED");
        var rejected = as(MANAGER, () -> samples.decide(raw.id(), new Samples.SampleDecisionInput("REJECTED", "Free lime 2.5 % above the 2.0 % limit")));
        assertThat(rejected.decision()).isEqualTo("REJECTED");
        assertThat(as(ANALYST, samples::receipts)).noneMatch(r -> r.get("id").equals(ticket));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aNewTestHasNoPassOrFailUntilTheQualityManagerSetsItsLimits() {
        String grade = "Trial grade " + Ids.newToken().substring(0, 6);
        as(MANAGER, () -> specs.save(new Specs.SpecInput(grade, "PRODUCT", "SO3", List.of("SILO"), null, new BigDecimal("3.5"), "Trial limit")));
        var first = as(ANALYST, () -> samples.register(new Samples.SampleInput("SILO", grade, "Silo 3", null, null, null, null, null)));
        as(ANALYST, () -> samples.record(first.id(), results("FINAL_SET", "640", null)));
        as(ANALYST, () -> samples.record(first.id(), results("SIO2", "21.4", null)));
        var untested = (List<Samples.ResultView>) as(ANALYST, () -> samples.detail(first.id())).get("results");
        assertThat(untested).extracting(Samples.ResultView::parameter).containsExactly("FINAL_SET", "SIO2");
        assertThat(untested).allMatch(r -> r.inSpec() == null && r.minValue() == null && r.maxValue() == null);

        assertRule(() -> as(ANALYST, () -> specs.save(new Specs.SpecInput(grade, "PRODUCT", "FINAL_SET", List.of("SILO"), null, new BigDecimal("600"),
                "EN 197-1"))), "FORBIDDEN");
        as(MANAGER, () -> specs.save(new Specs.SpecInput(grade, "PRODUCT", "FINAL_SET", List.of("SILO"), null, new BigDecimal("600"), "Plant limit")));
        var second = as(ANALYST, () -> samples.register(new Samples.SampleInput("SILO", grade, "Silo 3", null, null, null, null, null)));
        as(ANALYST, () -> samples.record(second.id(), results("FINAL_SET", "640", null)));
        var judged = (List<Samples.ResultView>) as(ANALYST, () -> samples.detail(second.id())).get("results");
        assertThat(judged).singleElement().satisfies(r -> {
            assertThat(r.inSpec()).isFalse();
            assertThat(r.maxValue()).isEqualByComparingTo("600");
        });
        assertRule(() -> as(ANALYST, () -> samples.record(second.id(), results("STRENGTH_1D", "11", null))), "TOO_EARLY");
        assertThat(Specs.PARAMETERS).containsKeys("FE2O3", "AL2O3", "CAO", "SIEVE", "METHYLENE_BLUE");
    }

    @Test
    void bagWeightsAreJudgedAgainstTheToleranceAndASiloIsReleasedOnlyOnAGoodSample() {
        assertRule(() -> as(ANALYST, () -> dispatch.checkBags(bags(null, "50.3", "50.1", "50.0"))), "BAD_CHOICE");
        var light = as(ANALYST, () -> dispatch.checkBags(bags("PASS", "50.2", "50.1", "49.3")));
        assertThat(light.passed()).isFalse();
        assertThat(light.underTolerance()).isEqualTo(1);
        assertThat(light.checkNo()).startsWith("BAG-");
        var good = as(ANALYST, () -> dispatch.checkBags(bags("PASS", "50.3", "50.1", "50.0")));
        assertThat(good.passed()).isTrue();
        assertThat(good.dropTest()).isEqualTo("PASS");
        var burst = as(ANALYST, () -> dispatch.checkBags(bags("FAIL", "50.3", "50.1", "50.0")));
        assertThat(burst.passed()).isFalse();
        assertThat(burst.underTolerance()).isZero();
        assertThat(good.meanKg()).isEqualByComparingTo("50.133");

        assertRule(() -> as(ANALYST, () -> samples.register(sample("DISPATCH", "Packer 1", "BAG", null))), "REQUIRED");
        var bad = as(ANALYST, () -> samples.register(sample("DISPATCH", "Packer 1", "BAG", "S-1001")));
        assertThat(bad.retainUntil()).isNotNull();
        as(ANALYST, () -> samples.record(bad.id(), results("SO3", "4.6", null)));
        var fine = as(ANALYST, () -> samples.register(sample("DISPATCH", "Bulk truck GR 4410-24", "BULK", "S-1002")));
        as(ANALYST, () -> samples.record(fine.id(), results("SO3", "3.1", null)));

        assertRule(() -> as(ANALYST, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "RELEASED", fine.id(), null))), "NOT_APPROVER");
        assertRule(() -> as(MANAGER, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "RELEASED", null, null))), "REQUIRED");
        assertRule(() -> as(MANAGER, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "RELEASED", bad.id(), null))), "OUT_OF_SPEC");
        var released = as(MANAGER, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "RELEASED", fine.id(), null)));
        assertThat(released.decision()).isEqualTo("RELEASED");
        assertRule(() -> as(MANAGER, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "HELD", null, null))), "REQUIRED");
        as(MANAGER, () -> dispatch.decideSilo(new Dispatch.SiloInput("Silo 9", GRADE, "HELD", null, "Bag check failed on packer 1")));
        assertThat(as(ANALYST, dispatch::silos)).anyMatch(s -> s.silo().equals("Silo 9") && s.decision().equals("HELD"));
        assertThat(as(ANALYST, dashboard::overview)).containsKeys("flow", "counts", "due", "silos");
    }

    private UUID delivery() {
        jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom)
                SELECT :id, :code, 'Clinker', 'RAW_MATERIAL', 'TONNE' WHERE NOT EXISTS (SELECT 1 FROM inventory.items WHERE name = 'Clinker')
                """).param("id", Ids.newId()).param("code", "LABCLK-" + Ids.newToken().substring(0, 6).toUpperCase()).update();
        UUID item = jdbc.sql("SELECT id FROM inventory.items WHERE name = 'Clinker' LIMIT 1").query(UUID.class).single();
        UUID ticket = Ids.newId();
        jdbc.sql("""
                INSERT INTO weighbridge.tickets (id, ticket_no, source, operation, weighed_at, vehicle_reg, item_id, material, supplier_name, gross_kg,
                    gross_at, tare_kg, tare_at, status, outcome)
                VALUES (:id, :no, 'SCALE', 'RECEIPT', :at, 'GT 1234-26', :item, 'Clinker', 'Lab test supplier', 45000, :at, 15000, :at, 'EXITED', 'RECEIVED')
                """).param("id", ticket).param("no", "LABT-" + Ids.newToken().substring(0, 8)).param("at", OffsetDateTime.now().minusHours(1))
                .param("item", item).update();
        return ticket;
    }

    private static Samples.SampleInput sample(String stage, String point, String dispatchKind, String seal) {
        return new Samples.SampleInput(stage, GRADE, point, dispatchKind, null, seal, null, null);
    }

    private static Samples.ResultsInput results(String parameter, String value, String correction) {
        return new Samples.ResultsInput(List.of(new Samples.ResultInput(parameter, new BigDecimal(value))), null, correction);
    }

    private static Dispatch.BagInput bags(String drop, String... weights) {
        return new Dispatch.BagInput("Packer 1", "3", GRADE, null, java.util.Arrays.stream(weights).map(BigDecimal::new).toList(), drop, null);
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
}
