package com.pms.finance.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.BigRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Scale;
import net.jqwik.api.constraints.Size;

/** Money rules that must hold for any amounts, not just the examples we thought of. */
class AmountsProperties {

    @Property
    void moneyAlwaysHasTwoDecimals(@ForAll @BigRange(min = "-1000000000", max = "1000000000") @Scale(6) BigDecimal v) {
        assertThat(Amounts.money(v).scale()).isEqualTo(2);
    }

    @Property
    void proratingNeverMovesMoreThanAPesewaPerPart(@ForAll @BigRange(min = "0.01", max = "100000000") @Scale(2) BigDecimal total,
                                                   @ForAll @Size(min = 1, max = 12) List<@IntRange(min = 1, max = 1_000_000) Integer> weights) {
        BigDecimal whole = BigDecimal.valueOf(weights.stream().mapToLong(Integer::longValue).sum());
        BigDecimal sum = BigDecimal.ZERO;
        for (Integer w : weights) {
            sum = sum.add(Amounts.prorate(total, BigDecimal.valueOf(w), whole));
        }
        BigDecimal maxDrift = new BigDecimal("0.01").multiply(BigDecimal.valueOf(weights.size()));
        assertThat(sum.subtract(total).abs()).isLessThanOrEqualTo(maxDrift);
    }

    @Property
    void percentOfIsMonotonic(@ForAll @BigRange(min = "0", max = "10000000") @Scale(2) BigDecimal a,
                              @ForAll @BigRange(min = "0", max = "10000000") @Scale(2) BigDecimal b) {
        BigDecimal lo = a.min(b);
        BigDecimal hi = a.max(b);
        assertThat(Amounts.percentOf(lo, new BigDecimal("15"))).isLessThanOrEqualTo(Amounts.percentOf(hi, new BigDecimal("15")));
    }

    @Property(tries = 200)
    void idsAreVersion7AndSortByCreation(@ForAll @IntRange(min = 2, max = 50) int n) throws InterruptedException {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ids.add(Ids.newId());
            if (i % 10 == 0) {
                Thread.sleep(1);
            }
        }
        assertThat(ids).allSatisfy(id -> assertThat(id.version()).isEqualTo(7));
        for (int i = 1; i < ids.size(); i++) {
            long prev = ids.get(i - 1).getMostSignificantBits() >>> 16;
            long next = ids.get(i).getMostSignificantBits() >>> 16;
            assertThat(next).isGreaterThanOrEqualTo(prev);
        }
    }
}
