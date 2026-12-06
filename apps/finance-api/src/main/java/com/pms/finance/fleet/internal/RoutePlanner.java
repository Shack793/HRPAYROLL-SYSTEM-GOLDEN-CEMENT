package com.pms.finance.fleet.internal;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * Road routes and place names from the map services in {@link MapsProperties}. A service that is off, slow or down never
 * stops the work: routes fall back to straight lines between the chosen points (marked as drawn), and place search to the
 * saved places. Only coordinates and the words typed in the search box leave the plant; nothing about trips or people.
 */
@Service
public class RoutePlanner {

    private static final Logger log = LoggerFactory.getLogger(RoutePlanner.class);
    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST = new ParameterizedTypeReference<>() { };
    /** The router's times are for a car; a loaded truck takes about a quarter longer. */
    static final double TRUCK_FACTOR = 1.25;
    /** A straight line is no road: its time assumes 40 km/h. */
    static final double DRAWN_KMH = 40;

    private final MapsProperties maps;
    private final RestClient http;
    private long lastSearch;

    RoutePlanner(MapsProperties maps) {
        this.maps = maps;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NORMAL).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        // Plain answers: the client's own gzip handling fails on the router's replies ("incorrect header check"), which
        // left every route drawn as straight lines. Its answers are small.
        factory.enableCompression(false);
        this.http = RestClient.builder().requestFactory(factory).defaultHeader("User-Agent", maps.userAgent())
                .defaultHeader("Accept", "application/json").build();
    }

    /** One way to drive between the points. */
    public record Plan(String label, List<double[]> path, double distanceKm, int durationMin, String source) {
    }

    /** The ways found, and whether they follow the roads. */
    public record Planned(List<Plan> routes, boolean roads, String message) {
    }

    public record Found(String name, String detail, double lat, double lng) {
    }

    /**
     * Ways to drive through the points in order ({@code [lat, lng]}, at least two). Between two points the router offers
     * up to three alternatives, fastest first; through more points, one.
     */
    Planned plan(List<double[]> points) {
        if (!blank(maps.routingUrl())) {
            try {
                List<Plan> roads = roads(points);
                if (!roads.isEmpty()) {
                    return new Planned(roads, true, null);
                }
            } catch (RuntimeException e) {
                log.warn("Road router unavailable ({}): drawing straight lines", e.getMessage());
            }
        }
        return new Planned(List.of(drawn(points)), false, blank(maps.routingUrl())
                ? "Road routing is switched off: the route is drawn straight between the points. Add points along the road to follow it."
                : "The road router can't be reached just now: the route is drawn straight between the points. Try again, or add points along the road.");
    }

    /** A line straight through the points, timed at 40 km/h. */
    static Plan drawn(List<double[]> points) {
        double km = Geo.lengthKm(points);
        return new Plan("Drawn on the map", points, Geo.round2(km), Math.max(1, (int) Math.ceil(km / DRAWN_KMH * 60)), "DRAWN");
    }

    private List<Plan> roads(List<double[]> points) {
        String coords = points.stream().map(p -> String.format(Locale.ROOT, "%.6f,%.6f", p[1], p[0])).collect(Collectors.joining(";"));
        String url = maps.routingUrl().replaceAll("/$", "") + "/route/v1/driving/" + coords
                + "?overview=full&geometries=geojson&steps=true&alternatives=" + (points.size() == 2 ? "3" : "false");
        Map<String, Object> body = http.get().uri(URI.create(url)).retrieve().body(MAP);
        if (body == null || !"Ok".equals(body.get("code")) || !(body.get("routes") instanceof List<?> routes)) {
            throw new IllegalStateException("router answered " + (body == null ? "nothing" : body.get("code")));
        }
        List<Plan> out = new ArrayList<>();
        for (Object o : routes) {
            if (!(o instanceof Map<?, ?> r) || !(r.get("geometry") instanceof Map<?, ?> g) || !(g.get("coordinates") instanceof List<?> coordinates)) {
                continue;
            }
            List<double[]> path = new ArrayList<>(coordinates.size());
            for (Object c : coordinates) {
                if (c instanceof List<?> xy && xy.size() >= 2 && xy.get(0) instanceof Number lng && xy.get(1) instanceof Number lat
                        && Geo.valid(lat.doubleValue(), lng.doubleValue())) {
                    path.add(new double[] {Geo.round6(lat.doubleValue()), Geo.round6(lng.doubleValue())});
                }
            }
            if (path.size() < 2) {
                continue;
            }
            double metres = r.get("distance") instanceof Number n ? n.doubleValue() : Geo.lengthKm(path) * 1000;
            double seconds = r.get("duration") instanceof Number n ? n.doubleValue() : metres / 1000 / DRAWN_KMH * 3600;
            String roadNames = r.get("legs") instanceof List<?> legs ? legs.stream()
                    .map(l -> l instanceof Map<?, ?> m && m.get("summary") instanceof String s ? s.strip() : "")
                    .filter(s -> !s.isEmpty()).distinct().collect(Collectors.joining(", ")) : "";
            String label = out.isEmpty() ? "Fastest" : "Alternative " + out.size();
            out.add(new Plan(roadNames.isEmpty() ? label : label + " via " + roadNames, Geo.simplify(path, Geo.MAX_POINTS),
                    Geo.round2(metres / 1000), Math.max(1, (int) Math.ceil(seconds * TRUCK_FACTOR / 60)), "ROAD"));
        }
        return out;
    }

    /** Places matching the words, in the country set for the plant. Empty when the service is off or can't be reached. */
    List<Found> search(String words) {
        if (blank(maps.geocodingUrl()) || words == null || words.strip().length() < 3) {
            return List.of();
        }
        try {
            pace();
            String url = maps.geocodingUrl().replaceAll("/$", "") + "/search?format=jsonv2&limit=8&addressdetails=0&accept-language=en"
                    + (blank(maps.countryCodes()) ? "" : "&countrycodes=" + URLEncoder.encode(maps.countryCodes(), StandardCharsets.UTF_8))
                    + "&q=" + URLEncoder.encode(words.strip(), StandardCharsets.UTF_8);
            List<Map<String, Object>> found = http.get().uri(URI.create(url)).retrieve().body(LIST);
            if (found == null) {
                return List.of();
            }
            List<Found> out = new ArrayList<>();
            for (Map<String, Object> f : found) {
                try {
                    double lat = Double.parseDouble(String.valueOf(f.get("lat")));
                    double lng = Double.parseDouble(String.valueOf(f.get("lon")));
                    String display = String.valueOf(f.getOrDefault("display_name", ""));
                    String name = f.get("name") instanceof String n && !n.isBlank() ? n : display.split(",")[0];
                    if (Geo.valid(lat, lng)) {
                        out.add(new Found(name, display, Geo.round6(lat), Geo.round6(lng)));
                    }
                } catch (NumberFormatException ignored) {
                    // an entry without coordinates is skipped
                }
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("Place search unavailable: {}", e.getMessage());
            return List.of();
        }
    }

    /** The public place search allows one request a second. */
    private synchronized void pace() {
        long wait = lastSearch + 1100 - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(Math.min(wait, 1100));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastSearch = System.currentTimeMillis();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
