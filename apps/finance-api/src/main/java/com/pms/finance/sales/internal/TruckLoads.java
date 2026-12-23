package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/**
 * How an order goes onto trucks. Bagged cement: the fewest trucks of {@code min}–{@code max} bags, shared evenly
 * (2,500 bags → 834, 833, 833). Bulk cement: the tankers the distributor chooses, small or large (30 t, 50 t).
 */
@Service
public class TruckLoads {

    /** At most this many trucks on one order line. */
    static final int MAX_LOADS = 200;

    @io.swagger.v3.oas.annotations.media.Schema(name = "TruckRules")
    public record Rules(int minBags, int maxBags, List<BigDecimal> tankers) {
    }

    private final SettingsService settings;

    TruckLoads(SettingsService settings) {
        this.settings = settings;
    }

    public Rules rules() {
        int max = Math.max(1, settings.integer(SettingKey.SALES_TRUCK_MAX_BAGS));
        int min = Math.min(max, Math.max(1, settings.integer(SettingKey.SALES_TRUCK_MIN_BAGS)));
        TreeSet<BigDecimal> sizes = new TreeSet<>();
        for (SettingKey k : List.of(SettingKey.SALES_TANKER_SMALL_TONNES, SettingKey.SALES_TANKER_LARGE_TONNES)) {
            BigDecimal t = settings.decimal(k);
            if (t != null && t.signum() > 0) sizes.add(t.setScale(3, RoundingMode.HALF_UP));
        }
        if (sizes.isEmpty()) sizes.add(new BigDecimal("50.000"));
        return new Rules(min, max, List.copyOf(sizes));
    }

    /** The most a truck carries: bags for bagged cement, tonnes for bulk. */
    public BigDecimal perTruck(boolean bulk) {
        Rules r = rules();
        return bulk ? r.tankers().get(r.tankers().size() - 1) : BigDecimal.valueOf(r.maxBags());
    }

    /** The fewest bags a truck carries (bagged), or the smallest tanker (bulk). */
    public BigDecimal leastPerTruck(boolean bulk) {
        Rules r = rules();
        return bulk ? r.tankers().get(0) : BigDecimal.valueOf(r.minBags());
    }

    /** One quantity per truck for a new or changed order line, or a refusal that says what would work. */
    public List<BigDecimal> plan(boolean bulk, String product, BigDecimal quantity, List<BigDecimal> tankers) {
        return bulk ? tankers(product, quantity, tankers) : bags(product, quantity);
    }

    /** Bags shared evenly over the fewest trucks, each carrying between the least and the most bags. */
    List<BigDecimal> bags(String product, BigDecimal quantity) {
        Rules r = rules();
        long q = quantity.longValueExact();
        long n = Math.max(1, (q + r.maxBags() - 1) / r.maxBags());
        if (q < r.minBags()) {
            throw new BusinessRuleException("TRUCK_SPLIT", "At least " + bagsText(r.minBags()) + " fill a truck.");
        }
        if (q < (long) r.minBags() * n) {
            long fewer = (long) r.maxBags() * (n - 1), more = (long) r.minBags() * n;
            throw new BusinessRuleException("TRUCK_SPLIT", bagsText(q) + " can't be shared over trucks of " + Amounts.quantityText(BigDecimal.valueOf(r.minBags()))
                    + " to " + bagsText(r.maxBags()) + ". Order " + bagsText(fewer) + " (" + trucksText(n - 1) + ") or " + bagsText(more) + " (" + trucksText(n) + ").");
        }
        if (n > MAX_LOADS) {
            throw new BusinessRuleException("TOO_MANY_TRUCKS", "One order takes at most " + MAX_LOADS + " trucks of " + product + ".");
        }
        List<BigDecimal> out = new ArrayList<>();
        long base = q / n, extra = q % n;
        for (long i = 0; i < n; i++) out.add(BigDecimal.valueOf(base + (i < extra ? 1 : 0)));
        return out;
    }

    /** The tankers chosen, largest first; with none chosen, the fewest tankers that make the quantity exactly. */
    List<BigDecimal> tankers(String product, BigDecimal quantity, List<BigDecimal> chosen) {
        Rules r = rules();
        String sizes = sizesText(r.tankers());
        if (chosen != null && !chosen.isEmpty()) {
            List<BigDecimal> out = new ArrayList<>();
            for (BigDecimal t : chosen) {
                BigDecimal size = t == null ? null : r.tankers().stream().filter(s -> s.compareTo(t) == 0).findFirst().orElse(null);
                if (size == null) throw new BusinessRuleException("TANKER_SIZE", "Bulk cement goes in tankers of " + sizes + ".");
                out.add(size);
            }
            if (out.size() > MAX_LOADS) throw new BusinessRuleException("TOO_MANY_TRUCKS", "One order takes at most " + MAX_LOADS + " tankers of " + product + ".");
            BigDecimal sum = out.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (quantity != null && quantity.compareTo(sum) != 0) {
                throw new BusinessRuleException("TANKER_TOTAL", "The tankers chosen carry " + Amounts.quantityText(sum) + " t, not " + Amounts.quantityText(quantity) + " t.");
            }
            out.sort(Comparator.reverseOrder());
            return out;
        }
        List<BigDecimal> best = fewest(r.tankers(), quantity);
        if (best == null) {
            BigDecimal below = nearest(r.tankers(), quantity, -1), above = nearest(r.tankers(), quantity, 1);
            throw new BusinessRuleException("TANKER_SIZE", Amounts.quantityText(quantity) + " t doesn't fill tankers of " + sizes + ". Order "
                    + (below != null ? Amounts.quantityText(below) + " t or " : "") + Amounts.quantityText(above) + " t.");
        }
        if (best.size() > MAX_LOADS) throw new BusinessRuleException("TOO_MANY_TRUCKS", "One order takes at most " + MAX_LOADS + " tankers of " + product + ".");
        return best;
    }

    /** The smallest quantity at or above {@code need} that loads cleanly, for reorder suggestions. */
    public BigDecimal atLeast(boolean bulk, BigDecimal need) {
        Rules r = rules();
        if (need == null || need.signum() <= 0) return BigDecimal.ZERO;
        if (!bulk) {
            long q = need.setScale(0, RoundingMode.CEILING).longValue();
            long n = Math.max(1, (q + r.maxBags() - 1) / r.maxBags());
            return BigDecimal.valueOf(Math.max(q, (long) r.minBags() * n));
        }
        if (fewest(r.tankers(), need) != null) return need;
        return nearest(r.tankers(), need, 1);
    }

    /** One quantity per truck for a line saved before loads were kept: whole trucks of {@code perTruck}, the rest on the last. */
    public static List<BigDecimal> split(BigDecimal quantity, BigDecimal perTruck) {
        List<BigDecimal> out = new ArrayList<>();
        if (quantity == null || quantity.signum() <= 0) return out;
        if (perTruck == null || perTruck.signum() <= 0) return List.of(quantity);
        BigDecimal left = quantity;
        while (left.signum() > 0 && out.size() < 10_000) {
            BigDecimal q = left.min(perTruck);
            out.add(q);
            left = left.subtract(q);
        }
        return out;
    }

    /* ------------------------------------------------------------------ tanker arithmetic, in kilograms */

    private static List<BigDecimal> fewest(List<BigDecimal> sizes, BigDecimal tonnes) {
        long q = kg(tonnes);
        if (q <= 0) return null;
        long large = kg(sizes.get(sizes.size() - 1)), small = kg(sizes.get(0));
        if (sizes.size() == 1 || large == small) {
            return q % large == 0 ? repeat(sizes.get(sizes.size() - 1), q / large, null, 0) : null;
        }
        long bestTrucks = Long.MAX_VALUE, bestLarge = -1;
        for (long nl = q / large; nl >= 0; nl--) {
            long rest = q - nl * large;
            if (rest % small == 0 && nl + rest / small < bestTrucks) {
                bestTrucks = nl + rest / small;
                bestLarge = nl;
            }
        }
        if (bestLarge < 0) return null;
        return repeat(sizes.get(sizes.size() - 1), bestLarge, sizes.get(0), (q - bestLarge * large) / small);
    }

    private static List<BigDecimal> repeat(BigDecimal a, long na, BigDecimal b, long nb) {
        List<BigDecimal> out = new ArrayList<>();
        for (long i = 0; i < na && out.size() <= MAX_LOADS; i++) out.add(a);
        for (long i = 0; i < nb && out.size() <= MAX_LOADS; i++) out.add(b);
        return out;
    }

    /** The nearest tonnage below (direction -1) or above (+1) that tankers carry exactly. */
    private static BigDecimal nearest(List<BigDecimal> sizes, BigDecimal tonnes, int direction) {
        long step = kg(sizes.get(0));
        for (BigDecimal s : sizes) step = gcd(step, kg(s));
        long q = kg(tonnes), start = direction < 0 ? (q - 1) / step * step : (q / step + 1) * step;
        for (long v = start; v > 0 && v <= q + kg(sizes.get(sizes.size() - 1)) * 2; v += direction * step) {
            BigDecimal t = BigDecimal.valueOf(v).movePointLeft(3).setScale(3, RoundingMode.HALF_UP);
            if (fewest(sizes, t) != null) return t;
        }
        return direction < 0 ? null : sizes.get(0);
    }

    private static long kg(BigDecimal tonnes) {
        return tonnes.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    private static long gcd(long a, long b) {
        return b == 0 ? Math.max(1, a) : gcd(b, a % b);
    }

    private static String bagsText(long n) {
        return Amounts.quantityText(BigDecimal.valueOf(n)) + (n == 1 ? " bag" : " bags");
    }

    private static String trucksText(long n) {
        return n + (n == 1 ? " truck" : " trucks");
    }

    private static String sizesText(List<BigDecimal> sizes) {
        List<String> s = sizes.stream().map(t -> Amounts.quantityText(t) + " t").toList();
        return s.size() == 1 ? s.get(0) : String.join(", ", s.subList(0, s.size() - 1)) + " or " + s.get(s.size() - 1);
    }
}
