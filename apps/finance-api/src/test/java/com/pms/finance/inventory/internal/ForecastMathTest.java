// Forecast arithmetic on known series: empty and short histories, steady sales, a weekday pattern, a rising trend, rare sales, the normal table and order sizes.
package com.pms.finance.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class ForecastMathTest {

    static final LocalDate MONDAY = LocalDate.of(2026, 10, 5);

    @Test
    void noHistoryForecastsNothing() {
        var f = ForecastMath.forecast(new double[0], MONDAY, 7);
        assertThat(f.method()).isEqualTo(ForecastMath.Method.NONE);
        assertThat(f.total()).isZero();
    }

    @Test
    void aShortHistoryUsesItsPlainAverage() {
        double[] y = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
        var f = ForecastMath.forecast(y, MONDAY, 7);
        assertThat(f.method()).isEqualTo(ForecastMath.Method.AVERAGE);
        assertThat(f.daily()).containsOnly(55.0);
        assertThat(f.weekError()).isNull();
    }

    @Test
    void steadySalesAreForecastFlatWithNoError() {
        double[] y = new double[56];
        Arrays.fill(y, 40);
        var f = ForecastMath.forecast(y, MONDAY, 14);
        assertThat(f.method()).isEqualTo(ForecastMath.Method.MOVING_AVERAGE);
        for (double d : f.daily()) {
            assertThat(d).isCloseTo(40, within(1e-9));
        }
        assertThat(f.sigma()).isCloseTo(0, within(1e-9));
        assertThat(f.weekError()).isCloseTo(0, within(1e-9));
        assertThat(f.low()).isCloseTo(f.high(), within(1e-9));
    }

    @Test
    void quietSundaysStayQuietInTheForecast() {
        double[] y = new double[56];
        for (int t = 0; t < y.length; t++) {
            y[t] = MONDAY.plusDays(t).getDayOfWeek() == DayOfWeek.SUNDAY ? 4 : 40;
        }
        var f = ForecastMath.forecast(y, MONDAY, 7);
        LocalDate start = MONDAY.plusDays(y.length);
        assertThat(start.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(f.daily()[6]).isLessThan(0.3 * f.daily()[0]);
        assertThat(f.total()).isCloseTo(244, within(244 * 0.08));
        assertThat(f.weekday()[6]).isLessThan(0.4);
    }

    @Test
    void risingSalesAreFollowedRatherThanAveraged() {
        double[] y = new double[70];
        for (int t = 0; t < y.length; t++) {
            y[t] = 10 + 0.5 * t;
        }
        var f = ForecastMath.forecast(y, MONDAY, 7);
        double average = Arrays.stream(y, y.length - 28, y.length).average().orElseThrow();
        assertThat(f.method()).isIn(ForecastMath.Method.TREND, ForecastMath.Method.SMOOTHING);
        assertThat(f.rate()).isGreaterThan(average + 5);
        assertThat(f.daily()[0]).isCloseTo(y[y.length - 1], within(4.0));
    }

    @Test
    void neitherATrendNorNoiseLooksLikeAWeekdayPattern() {
        double[] rising = new double[70];
        double[] uneven = new double[70];
        for (int t = 0; t < rising.length; t++) {
            rising[t] = 10 + 0.5 * t;
            uneven[t] = t % 2 == 0 ? 5 : 15;
        }
        for (double f : ForecastMath.weekdayFactors(rising, MONDAY)) {
            assertThat(f).isCloseTo(1, within(0.01));
        }
        for (double f : ForecastMath.weekdayFactors(uneven, MONDAY)) {
            assertThat(f).isCloseTo(1, within(0.05));
        }
    }

    @Test
    void rareSalesUseCrostonsMethod() {
        double[] y = new double[60];
        for (int t = 5; t < y.length; t += 6) {
            y[t] = 30;
        }
        var f = ForecastMath.forecast(y, MONDAY, 7);
        assertThat(f.method()).isEqualTo(ForecastMath.Method.INTERMITTENT);
        assertThat(f.daily()[0]).isBetween(4.0, 5.5);
        assertThat(f.daily()).containsOnly(f.daily()[0]);
        assertThat(f.weekday()).containsOnly(1.0);
    }

    @Test
    void theRangeHoldsTheForecast() {
        double[] y = new double[56];
        for (int t = 0; t < y.length; t++) {
            y[t] = t % 2 == 0 ? 30 : 50;
        }
        var f = ForecastMath.forecast(y, MONDAY, 14);
        assertThat(f.sigma()).isPositive();
        assertThat(f.low()).isLessThan(f.total());
        assertThat(f.high()).isGreaterThan(f.total());
        assertThat(f.low()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void serviceLevelsMatchTheNormalTable() {
        assertThat(ForecastMath.z(0.5)).isCloseTo(0, within(1e-9));
        assertThat(ForecastMath.z(0.9)).isCloseTo(1.2816, within(1e-3));
        assertThat(ForecastMath.z(0.95)).isCloseTo(1.6449, within(1e-3));
        assertThat(ForecastMath.z(0.99)).isCloseTo(2.3263, within(1e-3));
        assertThat(ForecastMath.z(0.999)).isCloseTo(3.0902, within(1e-3));
        assertThat(ForecastMath.z(0.01)).isCloseTo(-2.3263, within(1e-3));
        assertThatThrownBy(() -> ForecastMath.z(1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ordersRoundUpToWholeUnitsOrTheOrderSize() {
        assertThat(ForecastMath.roundUp(0, 30.0)).isZero();
        assertThat(ForecastMath.roundUp(-5, 10.0)).isZero();
        assertThat(ForecastMath.roundUp(30, 30.0)).isEqualTo(30);
        assertThat(ForecastMath.roundUp(31, 30.0)).isEqualTo(60);
        assertThat(ForecastMath.roundUp(12.2, null)).isEqualTo(13);
    }
}
