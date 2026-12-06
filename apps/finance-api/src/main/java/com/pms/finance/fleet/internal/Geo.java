package com.pms.finance.fleet.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Distances on the map. Points are {@code [lat, lng]} in degrees. Distances between points follow the great circle;
 * the distance from a point to a route is measured on a flat map centred on the point, which is exact enough for the
 * few kilometres that matter when a truck strays from its road.
 */
final class Geo {

    private static final double EARTH_M = 6_371_008.8;
    private static final double M_PER_DEGREE = Math.PI / 180 * EARTH_M;
    /** Routes are kept to this many points: plenty for a road on screen, small enough to send to a phone. */
    static final int MAX_POINTS = 1500;

    private Geo() {
    }

    /** Where a point lies against a route: how far off it, and how far along the route its nearest spot is. */
    record Nearest(double metres, double alongKm) {
    }

    static double metres(double lat1, double lng1, double lat2, double lng2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = p2 - p1;
        double dl = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    static double metres(double[] a, double[] b) {
        return metres(a[0], a[1], b[0], b[1]);
    }

    static double lengthKm(List<double[]> path) {
        double m = 0;
        for (int i = 1; i < path.size(); i++) {
            m += metres(path.get(i - 1), path.get(i));
        }
        return m / 1000;
    }

    /** The nearest spot on the route to the point. */
    static Nearest nearest(List<double[]> path, double lat, double lng) {
        if (path.isEmpty()) {
            return new Nearest(Double.MAX_VALUE, 0);
        }
        if (path.size() == 1) {
            return new Nearest(metres(path.getFirst()[0], path.getFirst()[1], lat, lng), 0);
        }
        double best = Double.MAX_VALUE;
        double bestAlong = 0;
        double travelled = 0;
        double[] hit = new double[2];
        for (int i = 0; i < path.size() - 1; i++) {
            double[] a = path.get(i);
            double[] b = path.get(i + 1);
            toSegment(a, b, lat, lng, hit);
            double segment = metres(a, b);
            if (hit[0] < best) {
                best = hit[0];
                bestAlong = travelled + hit[1] * segment;
            }
            travelled += segment;
        }
        return new Nearest(best, bestAlong / 1000);
    }

    /** Distance in metres from the point to the segment a-b ({@code out[0]}), and how far along the segment it lands, 0 to 1 ({@code out[1]}). */
    private static void toSegment(double[] a, double[] b, double lat, double lng, double[] out) {
        double cos = Math.cos(Math.toRadians(lat));
        double ax = (a[1] - lng) * cos * M_PER_DEGREE;
        double ay = (a[0] - lat) * M_PER_DEGREE;
        double dx = (b[1] - a[1]) * cos * M_PER_DEGREE;
        double dy = (b[0] - a[0]) * M_PER_DEGREE;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
        out[0] = Math.hypot(ax + t * dx, ay + t * dy);
        out[1] = t;
    }

    /** The same line with fewer points (Douglas-Peucker), finer first, until it has at most {@code max} points. */
    static List<double[]> simplify(List<double[]> path, int max) {
        if (path.size() <= max) {
            return path;
        }
        for (double tolerance = 2; ; tolerance *= 2) {
            List<double[]> out = simplify(path, tolerance);
            if (out.size() <= max || tolerance > 5000) {
                return out;
            }
        }
    }

    private static List<double[]> simplify(List<double[]> path, double toleranceM) {
        int n = path.size();
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        Deque<int[]> todo = new ArrayDeque<>();
        todo.push(new int[] {0, n - 1});
        while (!todo.isEmpty()) {
            int[] span = todo.pop();
            int from = span[0];
            int to = span[1];
            if (to - from < 2) {
                continue;
            }
            double worst = -1;
            int at = -1;
            double[] hit = new double[2];
            for (int i = from + 1; i < to; i++) {
                toSegment(path.get(from), path.get(to), path.get(i)[0], path.get(i)[1], hit);
                if (hit[0] > worst) {
                    worst = hit[0];
                    at = i;
                }
            }
            if (worst > toleranceM) {
                keep[at] = true;
                todo.push(new int[] {from, at});
                todo.push(new int[] {at, to});
            }
        }
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (keep[i]) {
                out.add(path.get(i));
            }
        }
        return out;
    }

    /** A line drawn on the map, checked and rounded to six decimals (about 10 cm). */
    static List<double[]> line(List<double[]> points, int min, int max, String what) {
        if (points == null || points.size() < min) {
            throw new BusinessRuleException("BAD_LINE", what + " needs at least " + min + " points on the map.");
        }
        if (points.size() > 20_000) {
            throw new BusinessRuleException("BAD_LINE", what + " has too many points.");
        }
        List<double[]> out = new ArrayList<>(points.size());
        for (double[] p : points) {
            out.add(point(p, what));
        }
        return simplify(out, max);
    }

    static double[] point(double[] p, String what) {
        if (p == null || p.length != 2 || !valid(p[0], p[1])) {
            throw new BusinessRuleException("BAD_POINT", what + " has a point that isn't on the map.");
        }
        return new double[] {round6(p[0]), round6(p[1])};
    }

    static boolean valid(double lat, double lng) {
        return Double.isFinite(lat) && Double.isFinite(lng) && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180
                && !(Math.abs(lat) < 1e-6 && Math.abs(lng) < 1e-6);
    }

    static double round6(double v) {
        return Math.round(v * 1_000_000d) / 1_000_000d;
    }

    static double round2(double v) {
        return Math.round(v * 100d) / 100d;
    }
}
