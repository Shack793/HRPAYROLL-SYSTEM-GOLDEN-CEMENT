package com.pms.finance.fleet.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** The points that keep Google Maps on a trip's route, worked out against a stand-in road router. */
class GoogleMapsTest {

    /** Straight from a to b in steps of about 100 m. */
    static List<double[]> straight(double[] a, double[] b) {
        int n = Math.max(1, (int) Math.ceil(Geo.metres(a, b) / 100));
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            out.add(new double[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t});
        }
        return out;
    }

    /** Straight through the points in turn. */
    static List<double[]> through(double[]... points) {
        List<double[]> out = new ArrayList<>(List.of(points[0]));
        for (int i = 1; i < points.length; i++) {
            List<double[]> leg = straight(points[i - 1], points[i]);
            out.addAll(leg.subList(1, leg.size()));
        }
        return out;
    }

    /** A router whose fastest road between points is the straight line, shifted east by {@code eastDegrees}. */
    static Function<List<double[]>, List<double[]>> router(double eastDegrees) {
        return pts -> through(pts.stream().map(p -> new double[] {p[0], p[1] + eastDegrees}).toArray(double[][]::new));
    }

    static final double[] PLANT = {5.8347, 0.2182};
    static final double[] PORT = {5.5647, 0.2182};

    @Test
    void aRouteOnTheFastestRoadGetsPointsSpreadAlongIt() {
        List<double[]> line = straight(PLANT, PORT);
        GoogleMaps.Fit fit = GoogleMaps.fit(line, router(0), false);

        assertThat(fit.fitted()).isTrue();
        assertThat(fit.points()).hasSize(3);
        // a quarter, half and three quarters of the way, in order
        double total = PLANT[0] - PORT[0];
        for (int k = 0; k < 3; k++) {
            assertThat(fit.points().get(k)[0]).isCloseTo(PLANT[0] - total * (k + 1) / 4, within(0.002));
        }
    }

    @Test
    void aRouteOffTheFastestRoadGetsAPointOnTheStretchWhereItLeavesIt() {
        // the approved road swings about 3 km east for 5 km in the middle; the fastest goes straight on
        double[] off1 = {5.7347, 0.2182};
        double[] east1 = {5.7247, 0.2452};
        double[] east2 = {5.6747, 0.2452};
        double[] back1 = {5.6647, 0.2182};
        List<double[]> line = through(PLANT, off1, east1, east2, back1, PORT);
        GoogleMaps.Fit fit = GoogleMaps.fit(line, router(0), false);

        assertThat(fit.fitted()).isTrue();
        assertThat(fit.points()).hasSizeBetween(1, 3);
        assertThat(fit.points()).anySatisfy(p -> assertThat(p[1]).isGreaterThan(0.24));
        // the points follow the route in order
        for (int k = 1; k < fit.points().size(); k++) {
            assertThat(Geo.nearest(line, fit.points().get(k)[0], fit.points().get(k)[1]).alongKm())
                    .isGreaterThan(Geo.nearest(line, fit.points().get(k - 1)[0], fit.points().get(k - 1)[1]).alongKm());
        }
    }

    @Test
    void theWayBackTakesItsPointsFromTheRoadBackOnTheOtherSide() {
        // the road out reversed; the router's road back runs 30 m east of it, like the other side of a dual carriageway
        List<double[]> line = straight(PORT, PLANT);
        Function<List<double[]>, List<double[]>> roadBack = router(0.00027);
        GoogleMaps.Fit fit = GoogleMaps.fit(line, roadBack, true);

        assertThat(fit.fitted()).isTrue();
        assertThat(fit.points()).hasSize(3);
        List<double[]> road = roadBack.apply(List.of(line.getFirst(), line.getLast()));
        for (double[] p : fit.points()) {
            assertThat(Geo.nearest(road, p[0], p[1]).metres()).isLessThan(1);
            assertThat(Geo.nearest(line, p[0], p[1]).metres()).isGreaterThan(20);
        }
    }

    @Test
    void withoutTheRouterThePointsAreOnlySpread() {
        GoogleMaps.Fit fit = GoogleMaps.fit(straight(PLANT, PORT), pts -> null, false);

        assertThat(fit.fitted()).isFalse();
        assertThat(fit.points()).hasSize(3);
    }

    @Test
    void aShortWayNeedsNoPoints() {
        GoogleMaps.Fit fit = GoogleMaps.fit(straight(PLANT, new double[] {5.8177, 0.2182}), router(0), false);

        assertThat(fit.fitted()).isTrue();
        assertThat(fit.points()).isEmpty();
    }

    @Test
    void aSpotAlongAPath() {
        double[] mid = GoogleMaps.pointAt(List.of(PLANT, PORT), Geo.lengthKm(List.of(PLANT, PORT)) / 2);
        assertThat(mid[0]).isCloseTo((PLANT[0] + PORT[0]) / 2, within(1e-6));
        assertThat(GoogleMaps.pointAt(List.of(PLANT, PORT), 999)).isEqualTo(PORT);
    }
}
