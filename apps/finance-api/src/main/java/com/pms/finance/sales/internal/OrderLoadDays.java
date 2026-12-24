package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each truck on an order has its own collection day. The trucks can all come on one day, or on different days within a few
 * days of the first (a setting). Before the loading slips exist the plan lives here; once they do, each slip carries its day
 * too, and the two are kept in step.
 */
@Service
@Transactional
public class OrderLoadDays {
    @io.swagger.v3.oas.annotations.media.Schema(name = "OrderLoadDay")
    public record LoadDay(String sku, int loadIndex, LocalDate day) {
    }

    private final JdbcClient db;
    private final SettingsService settings;
    private final FinanceClock clock;

    public OrderLoadDays(JdbcClient db, SettingsService settings, FinanceClock clock) {
        this.db = db;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<LoadDay> get(UUID order) {
        return db.sql("SELECT sku, load_index, collect_on AS day FROM sales.order_load_days WHERE order_id = :o ORDER BY collect_on, sku, load_index")
                .param("o", order).query(LoadDay.class).list();
    }

    /** How many truckloads each product has, from priced lines. */
    static Map<String, Integer> countsOfPriced(List<Sales.PricedLine> lines) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Sales.PricedLine l : lines) {
            if ("PRODUCT".equals(l.kind())) out.merge(l.sku(), loadsOf(l.loads(), l.quantity(), l.perTruck()), Integer::sum);
        }
        return out;
    }

    /** How many truckloads each product has, from an order's lines. */
    static Map<String, Integer> countsOfLines(List<Sales.LineView> lines) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Sales.LineView l : lines) {
            if ("PRODUCT".equals(l.kind())) out.merge(l.sku(), loadsOf(l.loads(), l.quantity(), l.perTruck()), Integer::sum);
        }
        return out;
    }

    private static int loadsOf(List<java.math.BigDecimal> loads, java.math.BigDecimal quantity, java.math.BigDecimal perTruck) {
        if (loads != null && !loads.isEmpty()) return loads.size();
        return Math.max(1, TruckLoads.split(quantity, perTruck).size());
    }

    /**
     * Every truckload with its day: the ones chosen, and the rest on the fallback day (or the first chosen day). The days
     * are from today on, and the last is no more than the setting's days after the first.
     */
    List<LoadDay> resolve(List<LoadDay> requested, Map<String, Integer> counts, LocalDate fallback) {
        Map<String, LocalDate> chosen = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (LoadDay d : requested == null ? List.<LoadDay>of() : requested) {
            if (d == null || d.sku() == null || d.day() == null) {
                throw new BusinessRuleException("TRUCK_DAY_REQUIRED", "Choose a collection day for each truck.");
            }
            Integer n = counts.get(d.sku());
            if (n == null || d.loadIndex() < 1 || d.loadIndex() > n) {
                throw new BusinessRuleException("TRUCK_LOAD", "Each day must belong to a truck on this order.");
            }
            if (!seen.add(d.sku() + ":" + d.loadIndex())) {
                throw new BusinessRuleException("DUPLICATE_LOAD", "Choose one day per truck.");
            }
            chosen.put(d.sku() + ":" + d.loadIndex(), d.day());
        }
        LocalDate rest = fallback != null ? fallback : chosen.values().stream().min(Comparator.naturalOrder()).orElse(null);
        List<LoadDay> out = new ArrayList<>();
        counts.forEach((sku, n) -> {
            for (int i = 1; i <= n; i++) {
                LocalDate day = chosen.getOrDefault(sku + ":" + i, rest);
                if (day == null) throw new BusinessRuleException("TRUCK_DAY_REQUIRED", "Choose a collection day for each truck.");
                out.add(new LoadDay(sku, i, day));
            }
        });
        List<LocalDate> all = out.stream().map(LoadDay::day).toList();
        check(all, all);
        return out;
    }

    /** The days that change are from today on, and every truck's day is within the spread of the first. */
    void check(List<LocalDate> days, List<LocalDate> changed) {
        if (days.isEmpty()) return;
        LocalDate first = days.stream().min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = days.stream().max(Comparator.naturalOrder()).orElseThrow();
        if (changed.stream().anyMatch(d -> d.isBefore(clock.today()))) {
            throw new BusinessRuleException("DATE_PASSED", "Choose collection days from today on.");
        }
        int spread = spread();
        if (ChronoUnit.DAYS.between(first, last) > spread) {
            throw new BusinessRuleException("TRUCK_DAYS_SPREAD", "The trucks on one order come within " + spread + " days of the first truck.");
        }
    }

    int spread() {
        return Math.max(0, settings.integer(SettingKey.SALES_TRUCK_DAY_SPREAD));
    }

    /** The same days moved together, so the first lands on the given day. */
    static List<LoadDay> shifted(List<LoadDay> days, LocalDate first) {
        LocalDate from = first(days);
        if (from == null || first == null) return days;
        long by = ChronoUnit.DAYS.between(from, first);
        return days.stream().map(d -> new LoadDay(d.sku(), d.loadIndex(), d.day().plusDays(by))).toList();
    }

    static LocalDate first(List<LoadDay> days) {
        return days.stream().map(LoadDay::day).min(Comparator.naturalOrder()).orElse(null);
    }

    static LocalDate last(List<LoadDay> days) {
        return days.stream().map(LoadDay::day).max(Comparator.naturalOrder()).orElse(null);
    }

    void save(UUID order, List<LoadDay> days) {
        db.sql("DELETE FROM sales.order_load_days WHERE order_id = :o").param("o", order).update();
        for (LoadDay d : days) {
            db.sql("INSERT INTO sales.order_load_days (order_id, sku, load_index, collect_on) VALUES (:o, :sku, :n, :d)")
                    .param("o", order).param("sku", d.sku()).param("n", d.loadIndex()).param("d", d.day()).update();
        }
    }

    /** One truck's day moved: the plan follows its slip. */
    void move(UUID order, String sku, int loadIndex, LocalDate day) {
        db.sql("""
                INSERT INTO sales.order_load_days (order_id, sku, load_index, collect_on) VALUES (:o, :sku, :n, :d)
                ON CONFLICT (order_id, sku, load_index) DO UPDATE SET collect_on = excluded.collect_on
                """).param("o", order).param("sku", sku).param("n", loadIndex).param("d", day).update();
    }

    /** The trucks that haven't come yet take their planned days. */
    void toSlips(UUID order) {
        db.sql("""
                UPDATE sales.loading_slips l SET collect_on = d.collect_on, collect_by = NULL
                FROM sales.order_load_days d
                WHERE l.order_id = :o AND d.order_id = l.order_id AND d.sku = l.sku AND d.load_index = l.load_index AND l.status = 'ISSUED'
                  AND l.collect_on IS DISTINCT FROM d.collect_on
                """).param("o", order).update();
    }

    /** The day planned for one truckload, or the fallback. */
    LocalDate dayFor(UUID order, String sku, int loadIndex, LocalDate fallback) {
        return db.sql("SELECT collect_on FROM sales.order_load_days WHERE order_id = :o AND sku = :sku AND load_index = :n")
                .param("o", order).param("sku", sku).param("n", loadIndex).query(LocalDate.class).optional().orElse(fallback);
    }
}
