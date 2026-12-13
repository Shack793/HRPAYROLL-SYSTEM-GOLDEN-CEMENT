package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.TripRoutes.TripRouteView;
import com.pms.finance.platform.error.NotFoundException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/**
 * A trip's route handed to Google Maps, so the driver can drive it with Google's turn-by-turn navigation. A Google Maps
 * link can't carry a whole route: only where to go and a few points to pass on the way (three when it opens in a phone's
 * browser), and between those Google takes its own fastest road. So the points go where the route leaves the fastest
 * road. Our road router stands in for Google's: a point goes where the route lies farthest from the router's road
 * through the points so far, until the two agree or the points run out. Points left over are spread along the route, so
 * that a road Google finds faster (in traffic, say) can't pull the truck off it either.
 * <p>
 * The way back to the plant is the route the other way round, fitted from the destination. Its spread points come from
 * the router's road back, on the right side of a dual carriageway, rather than from the road out. Without the router the
 * points are simply spread along the route. Each route's points are worked out once and kept.
 */
@Service
public class GoogleMaps {

    /** The most points a Google Maps link takes when it opens in a phone's browser. */
    static final int POINTS = 3;
    /** The route and the router's road agree where they are no further apart than this. */
    static final double AGREE_M = 150;
    /** A way shorter than this needs no points. */
    static final double SHORT_KM = 3;
    /** Spread points are kept at least this far apart, and from the start and the end. */
    static final double GAP_KM = 1;

    private final TripRoutes routes;
    private final RouteLibrary library;
    private final Map<String, Way> kept = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Way> eldest) {
            return size() > 500;
        }
    });

    GoogleMaps(TripRoutes routes, RouteLibrary library) {
        this.routes = routes;
        this.library = library;
    }

    /**
     * The points to pass, in order, on the way to where the trip goes ({@code back} false) or back to the plant.
     * {@code fitted} is false when the road router couldn't be asked and the points are only spread along the route.
     */
    public record Way(UUID tripRouteId, boolean back, List<double[]> points, boolean fitted) {
    }

    /** For the trip's approved route; with {@code approvedOnly} false, the route waiting for approval will do. */
    public Way way(UUID appointmentId, boolean back, boolean approvedOnly) {
        TripRouteView r = (approvedOnly ? routes.approved(appointmentId) : routes.live(appointmentId))
                .orElseThrow(() -> new NotFoundException(approvedOnly ? "An approved route for this trip" : "A route for this trip"));
        String key = r.id() + (back ? ":back" : ":out");
        Way known = kept.get(key);
        if (known != null) {
            return known;
        }
        Fit fit = fit(back ? r.path().reversed() : r.path(), this::fastest, back);
        Way way = new Way(r.id(), back, fit.points(), fit.fitted());
        if (fit.fitted()) {
            kept.put(key, way);
        }
        return way;
    }

    /** The router's fastest road through the points, or null when it can't be asked. */
    private List<double[]> fastest(List<double[]> through) {
        RoutePlanner.Planned planned = library.plan(through);
        return planned.roads() && !planned.routes().isEmpty() ? planned.routes().getFirst().path() : null;
    }

    record Fit(List<double[]> points, boolean fitted) {
    }

    /**
     * The points for a line ({@code [lat, lng]}, start to end); see the class. {@code router} gives the fastest road
     * through the points it is handed (the first and last are the ends), or null when it can't.
     */
    static Fit fit(List<double[]> line, Function<List<double[]>, List<double[]>> router, boolean back) {
        if (line.size() < 3 || Geo.lengthKm(line) < SHORT_KM) {
            return new Fit(List.of(), true);
        }
        List<Integer> picks = new ArrayList<>();
        while (true) {
            List<double[]> through = new ArrayList<>(picks.size() + 2);
            through.add(line.getFirst());
            picks.forEach(i -> through.add(line.get(i)));
            through.add(line.getLast());
            List<double[]> road = router.apply(through);
            if (road == null || road.size() < 2) {
                return new Fit(spread(line, picks, null), false);
            }
            int worst = farthest(line, road);
            if (worst < 0 || picks.size() == POINTS) {
                return new Fit(spread(line, picks, back ? road : null), true);
            }
            picks.add(worst);
            Collections.sort(picks);
        }
    }

    /**
     * The point of the line farthest from the road, when that is further than {@link #AGREE_M}; otherwise -1. About 400
     * points of the line are measured: on a route of a few hundred kilometres, one every kilometre or so.
     */
    static int farthest(List<double[]> line, List<double[]> road) {
        int worst = -1;
        double worstM = AGREE_M;
        int step = Math.max(1, line.size() / 400);
        for (int i = 1; i < line.size() - 1; i += step) {
            double m = Geo.nearest(road, line.get(i)[0], line.get(i)[1]).metres();
            if (m > worstM) {
                worstM = m;
                worst = i;
            }
        }
        return worst;
    }

    /**
     * The picked points, and more put into the longest stretches between them until there are {@link #POINTS}. With a
     * {@code road} (the way back), a spread point is moved onto it where it runs with the line.
     */
    static List<double[]> spread(List<double[]> line, List<Integer> picks, List<double[]> road) {
        double[] along = new double[line.size()];
        for (int i = 1; i < line.size(); i++) {
            along[i] = along[i - 1] + Geo.metres(line.get(i - 1), line.get(i)) / 1000;
        }
        double total = along[line.size() - 1];
        record At(double km, double[] point) {
        }
        List<At> out = new ArrayList<>();
        picks.forEach(i -> out.add(new At(along[i], line.get(i))));
        while (out.size() < POINTS) {
            out.sort(Comparator.comparingDouble(At::km));
            // the longest stretch between the start, the points so far and the end
            double from = 0;
            double to = 0;
            double prev = 0;
            for (int k = 0; k <= out.size(); k++) {
                double next = k < out.size() ? out.get(k).km() : total;
                if (next - prev > to - from) {
                    from = prev;
                    to = next;
                }
                prev = next;
            }
            if (to - from < 2 * GAP_KM) {
                break;
            }
            double mid = (from + to) / 2;
            int i = 1;
            while (i < line.size() - 2 && along[i] < mid) {
                i++;
            }
            if (along[i] - from < GAP_KM || to - along[i] < GAP_KM) {
                break;
            }
            double[] p = line.get(i);
            if (road != null) {
                Geo.Nearest n = Geo.nearest(road, p[0], p[1]);
                if (n.metres() <= AGREE_M) {
                    p = pointAt(road, n.alongKm());
                }
            }
            out.add(new At(along[i], p));
        }
        out.sort(Comparator.comparingDouble(At::km));
        return out.stream().map(a -> new double[] {Geo.round6(a.point()[0]), Geo.round6(a.point()[1])}).toList();
    }

    /** The spot {@code km} along the path. */
    static double[] pointAt(List<double[]> path, double km) {
        double left = km * 1000;
        for (int i = 1; i < path.size(); i++) {
            double[] a = path.get(i - 1);
            double[] b = path.get(i);
            double m = Geo.metres(a, b);
            if (left <= m) {
                double t = m == 0 ? 0 : left / m;
                return new double[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t};
            }
            left -= m;
        }
        return path.getLast();
    }
}
