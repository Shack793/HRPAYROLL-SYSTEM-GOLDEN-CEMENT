// Stock planning arithmetic: cement demand against stock and planned production, what production needs through the bills of quantities, and when to order each material.
package com.pms.finance.inventory.internal;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class StockPlanner {

    static final int PROJECTION_DAYS = 365;

    record Settings(LocalDate today, int horizon, double serviceLevelPct, int reviewDays) {
    }

    record Dated(LocalDate on, double quantity) {
    }

    record Ratio(UUID materialId, double perTonne) {
    }

    record Product(UUID id, String code, String name, String uom, Double kgPerUnit, double onHandTonnes, double[] history,
                   LocalDate historyFirst, List<Dated> committed, int committedOrders, double likelyTonnes, List<Dated> production,
                   int coverDays, List<Ratio> ratios) {
    }

    record Material(UUID id, String code, String name, String kind, String uom, double inWarehouse, double inProduction,
                    List<Dated> arrivals, int leadTimeDays, Double orderMultiple, Double reorderLevel, Double recentUse) {
    }

    record ProductPlan(Product product, ForecastMath.Result forecast, double committedTonnes, double demandTonnes, double plannedTonnes,
                       Double coverDays, LocalDate runsOutOn, double suggestedTonnes, String state) {
    }

    record MaterialPlan(Material material, double dailyNeed, String needSource, double sigma, double horizonNeed, double safetyStock,
                        double suggestedReorderPoint, double reorderPoint, double expected, double position, Double coverDays,
                        LocalDate runsOutOn, LocalDate orderBy, double suggestedOrder, String status, List<String> usedBy) {
    }

    record Plan(List<ProductPlan> products, List<MaterialPlan> materials) {
    }

    private StockPlanner() {
    }

    static Plan plan(Settings s, List<Product> products, List<Material> materials) {
        List<ProductPlan> productPlans = products.stream().map(p -> product(s, p)).toList();
        Map<UUID, double[]> need = new HashMap<>();
        Map<UUID, List<String>> usedBy = new HashMap<>();
        for (ProductPlan pp : productPlans) {
            double production = pp.plannedTonnes() + pp.suggestedTonnes();
            for (Ratio r : pp.product().ratios()) {
                double[] v = need.computeIfAbsent(r.materialId(), k -> new double[3]);
                v[0] += pp.forecast().rate() * r.perTonne();
                v[1] += Math.pow(pp.forecast().sigma() * r.perTonne(), 2);
                v[2] += production * r.perTonne();
                usedBy.computeIfAbsent(r.materialId(), k -> new ArrayList<>()).add(pp.product().name());
            }
        }
        double z = ForecastMath.z(s.serviceLevelPct() / 100);
        List<MaterialPlan> materialPlans = materials.stream()
                .map(m -> material(s, m, need.getOrDefault(m.id(), new double[3]), z, usedBy.getOrDefault(m.id(), List.of())))
                .toList();
        return new Plan(productPlans, materialPlans);
    }

    static ProductPlan product(Settings s, Product p) {
        ForecastMath.Result f = ForecastMath.forecast(p.history(), p.historyFirst(), s.horizon());
        LocalDate end = s.today().plusDays(s.horizon() - 1L);
        double[] committedByDay = byDay(p.committed(), s.today(), s.horizon());
        double[] productionByDay = byDay(p.production(), s.today(), s.horizon());
        double cumForecast = 0;
        double cumCommitted = 0;
        double cumProduction = 0;
        double demand = 0;
        LocalDate runsOut = null;
        for (int d = 0; d < s.horizon(); d++) {
            cumForecast += f.daily()[d];
            cumCommitted += committedByDay[d];
            cumProduction += productionByDay[d];
            demand = Math.max(cumForecast, cumCommitted);
            if (runsOut == null && p.onHandTonnes() + cumProduction - demand < -1e-9) {
                runsOut = s.today().plusDays(d);
            }
        }
        double rate = f.rate();
        double left = p.onHandTonnes() + cumProduction - demand;
        if (runsOut == null && rate > 0) {
            long more = (long) Math.floor(left / rate) + 1;
            runsOut = ChronoUnit.DAYS.between(s.today(), end) + more < PROJECTION_DAYS ? end.plusDays(more) : null;
        }
        Double cover = rate > 0 ? Math.max(0, p.onHandTonnes()) / rate : null;
        double suggested = Math.max(0, demand + rate * p.coverDays() - p.onHandTonnes() - cumProduction);
        String state = runsOut != null && !runsOut.isAfter(end) ? "RUNS_OUT" : suggested > 1e-9 ? "LOW" : "OK";
        return new ProductPlan(p, f, cumCommitted, demand, cumProduction, cover, runsOut, suggested, state);
    }

    static MaterialPlan material(Settings s, Material m, double[] need, double z, List<String> usedBy) {
        double onHand = m.inWarehouse() + m.inProduction();
        double expected = m.arrivals().stream().mapToDouble(Dated::quantity).sum();
        double position = onHand + expected;
        boolean fromForecast = need[0] > 0;
        boolean fromUse = !fromForecast && m.recentUse() != null && m.recentUse() > 0;
        double daily = fromForecast ? need[0] : fromUse ? m.recentUse() : 0;
        String source = fromForecast ? "FORECAST" : fromUse ? "RECENT_USE" : "NONE";
        double sigma = fromForecast ? Math.sqrt(need[1]) : 0;
        double horizonNeed = fromForecast ? need[2] : daily * s.horizon();
        if (daily <= 0) {
            double level = m.reorderLevel() == null ? 0 : m.reorderLevel();
            return new MaterialPlan(m, 0, source, 0, 0, 0, 0, level, expected, position, null, null, null, 0, "NO_NEED", usedBy);
        }
        double safety = z * sigma * Math.sqrt(m.leadTimeDays());
        double suggestedRop = daily * m.leadTimeDays() + safety;
        double rop = m.reorderLevel() == null ? suggestedRop : Math.max(m.reorderLevel(), suggestedRop);
        double[] arrivals = byDay(m.arrivals(), s.today(), PROJECTION_DAYS);
        LocalDate runsOut = null;
        double stock = onHand;
        for (int d = 0; d < PROJECTION_DAYS; d++) {
            stock += arrivals[d] - daily;
            if (stock < -1e-9) {
                runsOut = s.today().plusDays(d);
                break;
            }
        }
        long untilOrder = position <= rop ? 0 : (long) Math.floor((position - rop) / daily);
        LocalDate orderBy = untilOrder < PROJECTION_DAYS ? s.today().plusDays(untilOrder) : null;
        String status = runsOut != null && runsOut.isBefore(s.today().plusDays(m.leadTimeDays())) ? "SHORT"
                : position <= rop ? "ORDER_NOW"
                : position <= rop + daily * s.reviewDays() ? "ORDER_SOON" : "OK";
        double target = rop + daily * s.reviewDays();
        double suggestedOrder = "OK".equals(status) ? 0 : ForecastMath.roundUp(target - position, m.orderMultiple());
        return new MaterialPlan(m, daily, source, sigma, horizonNeed, safety, suggestedRop, rop, expected, position, Math.max(0, onHand) / daily,
                runsOut, orderBy, suggestedOrder, status, usedBy);
    }

    static double[] byDay(List<Dated> items, LocalDate today, int days) {
        double[] out = new double[days];
        for (Dated item : items) {
            long index = Math.max(0, ChronoUnit.DAYS.between(today, item.on()));
            if (index < days) {
                out[(int) index] += item.quantity();
            }
        }
        return out;
    }
}
