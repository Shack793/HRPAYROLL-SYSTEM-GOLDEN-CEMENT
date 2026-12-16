// Stock planning arithmetic on worked examples: cement running out, orders as a floor, planned production, materials through the mix, reorder timing and safety stock.
package com.pms.finance.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockPlannerTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    static final StockPlanner.Settings SETTINGS = new StockPlanner.Settings(TODAY, 14, 95, 7);
    static final UUID CLINKER = UUID.randomUUID();

    @Test
    void cementThatRunsOutGetsProductionSuggested() {
        var plan = StockPlanner.product(SETTINGS, product(steady(10), 50, List.of(), List.of(), List.of()));
        assertThat(plan.demandTonnes()).isCloseTo(140, within(1e-6));
        assertThat(plan.runsOutOn()).isEqualTo(TODAY.plusDays(5));
        assertThat(plan.coverDays()).isCloseTo(5, within(1e-6));
        assertThat(plan.suggestedTonnes()).isCloseTo(140 + 70 - 50, within(1e-6));
        assertThat(plan.state()).isEqualTo("RUNS_OUT");
    }

    @Test
    void confirmedOrdersAreTheLeastDemandCounted() {
        var plan = StockPlanner.product(SETTINGS, product(new double[0], 30,
                List.of(new StockPlanner.Dated(TODAY.plusDays(3), 100)), List.of(), List.of()));
        assertThat(plan.forecast().total()).isZero();
        assertThat(plan.committedTonnes()).isCloseTo(100, within(1e-6));
        assertThat(plan.demandTonnes()).isCloseTo(100, within(1e-6));
        assertThat(plan.runsOutOn()).isEqualTo(TODAY.plusDays(3));
        assertThat(plan.suggestedTonnes()).isCloseTo(70, within(1e-6));
    }

    @Test
    void ordersPastTheirDateCountFromToday() {
        var plan = StockPlanner.product(SETTINGS, product(new double[0], 0,
                List.of(new StockPlanner.Dated(TODAY.minusDays(4), 20)), List.of(), List.of()));
        assertThat(plan.runsOutOn()).isEqualTo(TODAY);
    }

    @Test
    void plannedProductionCoversPartOfTheNeed() {
        var plan = StockPlanner.product(SETTINGS, product(steady(10), 50, List.of(),
                List.of(new StockPlanner.Dated(TODAY.plusDays(2), 100)), List.of()));
        assertThat(plan.plannedTonnes()).isCloseTo(100, within(1e-6));
        assertThat(plan.runsOutOn()).isEqualTo(TODAY.plusDays(15));
        assertThat(plan.suggestedTonnes()).isCloseTo(140 + 70 - 50 - 100, within(1e-6));
        assertThat(plan.state()).isEqualTo("LOW");
    }

    @Test
    void materialsFollowTheMixAndAreOrderedInTime() {
        var cement = product(steady(10), 1000, List.of(), List.of(), List.of(new StockPlanner.Ratio(CLINKER, 0.7)));
        var plenty = StockPlanner.plan(SETTINGS, List.of(cement), List.of(clinker(100, List.of(), 30.0, null))).materials().getFirst();
        assertThat(plenty.dailyNeed()).isCloseTo(7, within(1e-6));
        assertThat(plenty.needSource()).isEqualTo("FORECAST");
        assertThat(plenty.safetyStock()).isCloseTo(0, within(1e-6));
        assertThat(plenty.suggestedReorderPoint()).isCloseTo(70, within(1e-6));
        assertThat(plenty.status()).isEqualTo("ORDER_SOON");
        assertThat(plenty.orderBy()).isEqualTo(TODAY.plusDays(4));
        assertThat(plenty.runsOutOn()).isEqualTo(TODAY.plusDays(14));
        assertThat(plenty.suggestedOrder()).isEqualTo(30);
        assertThat(plenty.usedBy()).containsExactly("Cement CEM II 42.5R, 50 kg bag");

        var low = StockPlanner.plan(SETTINGS, List.of(cement), List.of(clinker(50, List.of(), null, null))).materials().getFirst();
        assertThat(low.status()).isEqualTo("SHORT");
        assertThat(low.runsOutOn()).isEqualTo(TODAY.plusDays(7));
        assertThat(low.orderBy()).isEqualTo(TODAY);
        assertThat(low.suggestedOrder()).isEqualTo(119 - 50);

        var coming = StockPlanner.plan(SETTINGS, List.of(cement),
                List.of(clinker(50, List.of(new StockPlanner.Dated(TODAY.plusDays(3), 100)), null, null))).materials().getFirst();
        assertThat(coming.expected()).isCloseTo(100, within(1e-6));
        assertThat(coming.runsOutOn()).isEqualTo(TODAY.plusDays(21));
        assertThat(coming.status()).isEqualTo("OK");
        assertThat(coming.suggestedOrder()).isZero();
    }

    @Test
    void aMaterialNothingUsesNeedsNoOrder() {
        var plan = StockPlanner.plan(SETTINGS, List.of(), List.of(clinker(10, List.of(), null, 200.0))).materials().getFirst();
        assertThat(plan.status()).isEqualTo("NO_NEED");
        assertThat(plan.reorderPoint()).isCloseTo(200, within(1e-6));
        assertThat(plan.suggestedOrder()).isZero();
    }

    @Test
    void recentUseStandsInWhenNoMixUsesTheMaterial() {
        var m = new StockPlanner.Material(CLINKER, "CLINKER", "Clinker", "RAW_MATERIAL", "TONNE", 100, 0, List.of(), 10, null, null, 5.0);
        var plan = StockPlanner.plan(SETTINGS, List.of(), List.of(m)).materials().getFirst();
        assertThat(plan.needSource()).isEqualTo("RECENT_USE");
        assertThat(plan.dailyNeed()).isCloseTo(5, within(1e-6));
        assertThat(plan.horizonNeed()).isCloseTo(70, within(1e-6));
    }

    @Test
    void aHigherServiceLevelKeepsMoreSafetyStock() {
        double[] uneven = new double[56];
        for (int t = 0; t < uneven.length; t++) {
            uneven[t] = t % 2 == 0 ? 5 : 15;
        }
        var cement = product(uneven, 1000, List.of(), List.of(), List.of(new StockPlanner.Ratio(CLINKER, 0.7)));
        var at90 = StockPlanner.plan(new StockPlanner.Settings(TODAY, 14, 90, 7), List.of(cement), List.of(clinker(100, List.of(), null, null)))
                .materials().getFirst();
        var at99 = StockPlanner.plan(new StockPlanner.Settings(TODAY, 14, 99, 7), List.of(cement), List.of(clinker(100, List.of(), null, null)))
                .materials().getFirst();
        assertThat(at90.safetyStock()).isPositive();
        assertThat(at99.safetyStock()).isGreaterThan(at90.safetyStock());
        assertThat(at99.safetyStock() / at90.safetyStock()).isCloseTo(2.3263 / 1.2816, within(1e-3));
    }

    @Test
    void aHigherReorderLevelSetByHandIsKept() {
        var cement = product(steady(10), 1000, List.of(), List.of(), List.of(new StockPlanner.Ratio(CLINKER, 0.7)));
        var plan = StockPlanner.plan(SETTINGS, List.of(cement), List.of(clinker(1000, List.of(), null, 500.0))).materials().getFirst();
        assertThat(plan.suggestedReorderPoint()).isCloseTo(70, within(1e-6));
        assertThat(plan.reorderPoint()).isCloseTo(500, within(1e-6));
    }

    private static double[] steady(double perDay) {
        double[] y = new double[56];
        Arrays.fill(y, perDay);
        return y;
    }

    private static StockPlanner.Product product(double[] history, double onHand, List<StockPlanner.Dated> committed,
                                                List<StockPlanner.Dated> production, List<StockPlanner.Ratio> ratios) {
        return new StockPlanner.Product(UUID.randomUUID(), "CEM-II-42.5R-50KG", "Cement CEM II 42.5R, 50 kg bag", "BAG", 50.0, onHand, history,
                TODAY.minusDays(history.length), committed, committed.size(), 0, production, 7, ratios);
    }

    private static StockPlanner.Material clinker(double onHand, List<StockPlanner.Dated> arrivals, Double multiple, Double reorderLevel) {
        return new StockPlanner.Material(CLINKER, "CLINKER", "Clinker", "RAW_MATERIAL", "TONNE", onHand, 0, arrivals, 10, multiple, reorderLevel, null);
    }
}
