package com.pms.finance.sales.internal;

import com.pms.finance.platform.Json;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * An approved order changed afterwards goes back to the sales manager, who sees what changed against what they approved and
 * decides whether to approve it again. The order as it was approved is kept when it is first changed, and stays through any
 * further changes (and a return to the distributor) until the manager approves or rejects it, or the order is cancelled.
 */
@Component
public class OrderChanges {
    /** One thing that changed, in the words the sales manager reads: what, as approved, and as it is now. */
    public record Change(String what, String before, String after) {
    }

    /** An approved order that was changed: when, by whom, and what changed against the approved order. */
    public record Amendment(OffsetDateTime at, String by, List<Change> changes) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);
    private static final Map<String, String> PAYMENT = Map.of("CREDIT", "On account (credit)", "WALLET", "Wallet",
            "BANK_TRANSFER", "Bank transfer or deposit", "MOMO", "Mobile money", "CASH", "Cash at the cashier");
    private static final String NONE = "None";

    private final JdbcClient jdbc;
    private final Json json;

    OrderChanges(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** The order as the sales manager weighs it: its loads, collection, day, payment, total, named trucks and note. */
    Map<String, Object> snapshot(UUID orderId) {
        Map<String, Object> o = jdbc.sql("""
                SELECT o.collection, s.name AS site, o.requested_date, o.payment_method, o.total, o.notes, o.transport_source
                FROM sales.orders o LEFT JOIN sales.delivery_sites s ON s.id = o.site_id WHERE o.id = :id
                """).param("id", orderId).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        boolean delivery = "DELIVERY".equals(o.get("collection"));
        out.put("transport", "COMPANY".equals(o.get("transport_source")) ? "Company vehicles" : "Distributor vehicles");
        out.put("collection", delivery ? "Delivery to " + Objects.toString(o.get("site"), "the site") : "Pickup at the plant");
        out.put("day", ((java.sql.Date) o.get("requested_date")).toLocalDate().toString());
        out.put("dayLabel", delivery ? "Delivery day" : "Pickup day");
        // Trucks on different days: each one's day, in order.
        List<LocalDate> truckDays = jdbc.sql("""
                SELECT d.collect_on FROM sales.order_load_days d
                LEFT JOIN (SELECT sku, min(line_no) AS line_no FROM sales.order_lines WHERE order_id = :id GROUP BY sku) l ON l.sku = d.sku
                WHERE d.order_id = :id ORDER BY l.line_no NULLS LAST, d.sku, d.load_index
                """)
                .param("id", orderId).query(LocalDate.class).list();
        out.put("truckDays", truckDays.stream().distinct().count() > 1
                ? String.join(" · ", java.util.stream.IntStream.range(0, truckDays.size()).mapToObj(i -> "Truck " + (i + 1) + " " + truckDays.get(i).format(DAY)).toList())
                : "");
        // Trucks to different sites: each one's site, in order.
        List<String> truckSites = delivery ? jdbc.sql("""
                SELECT s.name FROM sales.order_load_sites d JOIN sales.delivery_sites s ON s.id = d.site_id
                LEFT JOIN (SELECT sku, min(line_no) AS line_no FROM sales.order_lines WHERE order_id = :id GROUP BY sku) l ON l.sku = d.sku
                WHERE d.order_id = :id ORDER BY l.line_no NULLS LAST, d.sku, d.load_index
                """).param("id", orderId).query(String.class).list() : List.of();
        out.put("truckSites", truckSites.stream().distinct().count() > 1
                ? String.join(" · ", java.util.stream.IntStream.range(0, truckSites.size()).mapToObj(i -> "Truck " + (i + 1) + " " + truckSites.get(i)).toList())
                : "");
        out.put("payment", PAYMENT.getOrDefault(Objects.toString(o.get("payment_method"), ""), OrderService.label((String) o.get("payment_method"))));
        out.put("total", "GHS " + money((BigDecimal) o.get("total")));
        out.put("notes", Objects.toString(o.get("notes"), ""));
        List<Map<String, String>> lines = new ArrayList<>();
        for (Map<String, Object> l : jdbc.sql("""
                SELECT sku, description, quantity, uom FROM sales.order_lines WHERE order_id = :id AND kind = 'PRODUCT' ORDER BY line_no
                """).param("id", orderId).query().listOfRows()) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("sku", (String) l.get("sku"));
            m.put("name", (String) l.get("description"));
            m.put("qty", quantity((BigDecimal) l.get("quantity"), (String) l.get("uom")));
            lines.add(m);
        }
        out.put("lines", lines);
        out.put("trucks", jdbc.sql("""
                SELECT t.reg_no || coalesce(' (' || t.driver_name || ')', '') FROM sales.order_trucks p JOIN sales.trucks t ON t.id = p.truck_id
                WHERE p.order_id = :id ORDER BY p.sku, p.load_index
                """).param("id", orderId).query(String.class).list());
        return out;
    }

    /** What differs between two snapshots, the approved one first. */
    @SuppressWarnings("unchecked")
    List<Change> diff(Map<String, Object> before, Map<String, Object> after) {
        List<Change> out = new ArrayList<>();
        Map<String, Map<String, String>> was = bySku((List<Map<String, String>>) before.getOrDefault("lines", List.of()));
        Map<String, Map<String, String>> now = bySku((List<Map<String, String>>) after.getOrDefault("lines", List.of()));
        Set<String> skus = new LinkedHashSet<>(was.keySet());
        skus.addAll(now.keySet());
        for (String sku : skus) {
            Map<String, String> b = was.get(sku), a = now.get(sku);
            String name = (a != null ? a : b).get("name");
            if (b == null) out.add(new Change(name, "Not ordered", a.get("qty")));
            else if (a == null) out.add(new Change(name, b.get("qty"), "Removed"));
            else if (!Objects.equals(b.get("qty"), a.get("qty"))) out.add(new Change(name, b.get("qty"), a.get("qty")));
        }
        same(out, "Collection", before.get("collection"), after.get("collection"));
        if (!Objects.equals(Objects.toString(before.get("truckDays"), ""), Objects.toString(after.get("truckDays"), ""))) {
            out.add(new Change("Truck days", Objects.toString(before.get("truckDays"), "").isEmpty() ? "All on one day" : before.get("truckDays").toString(),
                    Objects.toString(after.get("truckDays"), "").isEmpty() ? "All on one day" : after.get("truckDays").toString()));
        }
        if (!Objects.equals(Objects.toString(before.get("truckSites"), ""), Objects.toString(after.get("truckSites"), ""))) {
            out.add(new Change("Truck sites", Objects.toString(before.get("truckSites"), "").isEmpty() ? "All to one site" : before.get("truckSites").toString(),
                    Objects.toString(after.get("truckSites"), "").isEmpty() ? "All to one site" : after.get("truckSites").toString()));
        }
        if (!Objects.equals(before.get("day"), after.get("day"))) {
            out.add(new Change(String.valueOf(after.get("dayLabel")), day(before.get("day")), day(after.get("day"))));
        }
        List<String> trucksWas = (List<String>) before.getOrDefault("trucks", List.of());
        List<String> trucksNow = (List<String>) after.getOrDefault("trucks", List.of());
        if (!new LinkedHashSet<>(trucksWas).equals(new LinkedHashSet<>(trucksNow))) {
            out.add(new Change("Trucks", trucksWas.isEmpty() ? NONE + " named" : String.join(", ", trucksWas),
                    trucksNow.isEmpty() ? NONE + " named" : String.join(", ", trucksNow)));
        }
        same(out, "Transport", before.getOrDefault("transport", "Distributor vehicles"), after.getOrDefault("transport", "Distributor vehicles"));
        same(out, "Payment", before.get("payment"), after.get("payment"));
        same(out, "Note", blank(before.get("notes")), blank(after.get("notes")));
        same(out, "Total", before.get("total"), after.get("total"));
        return out;
    }

    /**
     * Keeps the order as it was approved, the first time it is changed afterwards (with {@code approved}); any change to an
     * order already holding one only moves the time and name on.
     */
    void remember(UUID orderId, Map<String, Object> approved, String by) {
        jdbc.sql("""
                UPDATE sales.orders SET approved_snapshot = coalesce(approved_snapshot, CAST(:s AS jsonb)), amended_at = now(), amended_name = :by
                WHERE id = :id AND (approved_snapshot IS NOT NULL OR CAST(:s AS jsonb) IS NOT NULL)
                """).param("s", approved == null ? null : json.write(approved)).param("by", by).param("id", orderId).update();
    }

    /** The manager decided (or the order ended): what was approved before no longer matters. */
    void forget(UUID orderId) {
        jdbc.sql("UPDATE sales.orders SET approved_snapshot = NULL, amended_at = NULL, amended_name = NULL WHERE id = :id AND approved_snapshot IS NOT NULL")
                .param("id", orderId).update();
    }

    /** The changes to an approved order still waiting for the manager, if it has any. */
    Optional<Amendment> of(UUID orderId) {
        return jdbc.sql("SELECT approved_snapshot::text AS snap, amended_at, amended_name FROM sales.orders WHERE id = :id AND approved_snapshot IS NOT NULL")
                .param("id", orderId).query().listOfRows().stream().findFirst()
                .map(r -> new Amendment(at(r.get("amended_at")), (String) r.get("amended_name"),
                        diff(json.readMap((String) r.get("snap")), snapshot(orderId))));
    }

    /** One line for the order's history: what changed, briefly. */
    static String summary(List<Change> changes) {
        if (changes.isEmpty()) return "Saved again with nothing changed";
        String s = String.join("; ", changes.stream().map(c -> c.what() + ": " + c.before() + " → " + c.after()).toList());
        return s.length() > 480 ? s.substring(0, 477) + "…" : s;
    }

    private static Map<String, Map<String, String>> bySku(List<Map<String, String>> lines) {
        Map<String, Map<String, String>> m = new LinkedHashMap<>();
        lines.forEach(l -> m.put(l.get("sku"), l));
        return m;
    }

    private static void same(List<Change> out, String what, Object before, Object after) {
        if (!Objects.equals(before, after)) out.add(new Change(what, Objects.toString(before, NONE), Objects.toString(after, NONE)));
    }

    private static String blank(Object v) {
        String s = Objects.toString(v, "").trim();
        return s.isEmpty() ? NONE : s;
    }

    private static String day(Object iso) {
        return iso == null ? NONE : LocalDate.parse(iso.toString()).format(DAY);
    }

    private static OffsetDateTime at(Object v) {
        return v instanceof OffsetDateTime o ? o : v instanceof java.sql.Timestamp t ? t.toInstant().atOffset(java.time.ZoneOffset.UTC) : null;
    }

    private static String quantity(BigDecimal q, String uom) {
        DecimalFormat f = new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(Locale.UK));
        return "TONNE".equals(uom) ? f.format(q) + " t" : f.format(q) + ("BAG".equals(uom) ? " bags" : " pcs");
    }

    private static String money(BigDecimal v) {
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.UK)).format(v);
    }
}
