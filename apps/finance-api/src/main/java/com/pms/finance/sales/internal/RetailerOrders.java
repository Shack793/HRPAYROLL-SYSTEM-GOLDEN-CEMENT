package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.pricing.PricingApi.Product;
import com.pms.finance.sales.internal.DistributorStock.Position;
import com.pms.finance.sales.internal.DistributorStock.Setting;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A retailer's order from their distributor's stock. It never reaches Golden Cement: retailers deal with their
 * distributor, and the distributor deals with Golden Cement.
 * <ol>
 *   <li>the retailer orders up to what is free in the distributor's store; nothing is set aside yet;</li>
 *   <li>the distributor approves it (the bags must be in the store) or declines it with a reason;</li>
 *   <li>the retailer pays (or is on credit terms): only now are the bags set aside for them;</li>
 *   <li>the distributor hands it over (collected, or delivered): the bags leave the store.</li>
 * </ol>
 * The retailer may cancel while it waits; the distributor may cancel it until it is handed over.
 */
@Service
@Transactional
public class RetailerOrders {

    static final String SELECT = """
            SELECT r.id, r.order_no, r.customer_id, r.retailer_id, r.retailer_name, r.status, r.handover, r.deliver_to, r.wanted_on,
                   r.note, r.tonnes, r.total, r.decided_name, r.decided_at, r.decision_note, r.delivered_at, r.delivered_name,
                   r.cancelled_at, r.cancelled_name, r.cancel_note, r.created_at, r.updated_at
            FROM sales.retailer_orders r
            """;
    private static final Map<String, Set<String>> VIEWS = Map.of(
            "OPEN", Set.of("WAITING", "APPROVED"),
            "WAITING", Set.of("WAITING"),
            "APPROVED", Set.of("APPROVED"),
            "DELIVERED", Set.of("DELIVERED"),
            "CLOSED", Set.of("DECLINED", "CANCELLED"),
            "ALL", Set.of("WAITING", "APPROVED", "DELIVERED", "DECLINED", "CANCELLED"));
    private static final int MAX_DAYS_AHEAD = 60;

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final DistributorStock stock;
    private final RetailerRules rules;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SalesNotices notices;
    private final RetailerBilling billing;

    RetailerOrders(JdbcClient jdbc, SalesAccess access, DistributorStock stock, RetailerRules rules, NumberSeries numbers,
                   AuditService audit, FinanceClock clock, SalesNotices notices, RetailerBilling billing) {
        this.jdbc = jdbc;
        this.access = access;
        this.stock = stock;
        this.rules = rules;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.notices = notices;
        this.billing = billing;
    }

    public record LineInput(String sku, BigDecimal quantity) {
    }

    public record OrderInput(List<LineInput> lines, String handover, String deliverTo, LocalDate wantedOn, String note) {
    }

    /* ================================================================ the retailer */

    /** What the retailer's distributor has: each product with what is free to order, its price, and the retailer's limit. */
    @Transactional(readOnly = true)
    public Map<String, Object> shop() {
        UUID c = requireRetailer();
        String me = access.user().id();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("distributor", jdbc.sql("SELECT name, code, phone, email FROM customers.customers WHERE id = :c").param("c", c).query().singleRow());
        out.put("owner", jdbc.sql("""
                SELECT name, email FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL
                """).param("c", c).query().listOfRows().stream().findFirst().orElse(null));
        out.put("products", products(c));
        out.put("paymentTerms", billing.policy(c, me));
        out.put("standing", rules.standing(me, c, true));
        out.put("today", clock.today());
        out.put("lastOrder", jdbc.sql("""
                SELECT r.id, r.order_no, r.handover, r.deliver_to FROM sales.retailer_orders r
                WHERE r.customer_id = :c AND r.retailer_id = :u AND r.status <> 'CANCELLED' ORDER BY r.created_at DESC, r.id DESC LIMIT 1
                """).param("c", c).param("u", me).query().listOfRows().stream().findFirst().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("lines", jdbc.sql("SELECT sku, quantity FROM sales.retailer_order_lines WHERE order_id = :o ORDER BY line_no")
                    .param("o", r.get("id")).query().listOfRows());
            return m;
        }).orElse(null));
        out.put("lastDeliverTo", jdbc.sql("""
                SELECT deliver_to FROM sales.retailer_orders WHERE customer_id = :c AND retailer_id = :u AND handover = 'DELIVER'
                ORDER BY created_at DESC LIMIT 1
                """).param("c", c).param("u", me).query(String.class).optional().orElse(null));
        return out;
    }

    /** The products a distributor has stocked, each with what a retailer can order now. */
    List<Map<String, Object>> products(UUID c) {
        Map<String, Position> pos = stock.positions(c);
        Map<String, Setting> set = stock.settingsOf(c);
        Set<String> stocked = new java.util.HashSet<>(set.keySet());
        stocked.addAll(jdbc.sql("SELECT DISTINCT sku FROM sales.stock_moves WHERE customer_id = :c").param("c", c).query(String.class).list());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Product p : stock.products().values()) {
            if (!stocked.contains(p.sku())) {
                continue;
            }
            Position x = pos.get(p.sku());
            Setting s = set.getOrDefault(p.sku(), Setting.NONE);
            BigDecimal free = x.free();
            boolean low = s.alertBelow() != null && x.unpromised().compareTo(s.alertBelow()) < 0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sku", p.sku());
            m.put("name", p.name());
            m.put("category", p.category());
            m.put("uom", p.baseUom());
            m.put("kgPerUnit", p.kgPerUnit());
            m.put("price", s.price());
            m.put("available", free);
            m.put("state", free.signum() <= 0 ? "OUT" : low ? "LOW" : "IN_STOCK");
            out.add(m);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> "OUT".equals(m.get("state"))).thenComparing(m -> (String) m.get("name")));
        return out;
    }

    /** The retailer orders from their distributor's stock. Its bags are set aside once it is paid, not before. */
    public Map<String, Object> place(OrderInput in) {
        UUID c = requireRetailer();
        CurrentUser u = access.user();
        if (in == null || in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("NOTHING_ORDERED", "Choose at least one product.");
        }
        String handover = Objects.toString(in.handover(), "COLLECT").toUpperCase(Locale.ROOT);
        if (!Set.of("COLLECT", "DELIVER").contains(handover)) {
            throw new BusinessRuleException("HANDOVER", "Choose whether you collect it or want it delivered.");
        }
        String deliverTo = trim(in.deliverTo());
        if ("DELIVER".equals(handover) && (deliverTo == null || deliverTo.length() < 3)) {
            throw new BusinessRuleException("DELIVER_TO_REQUIRED", "Say where to deliver it.");
        }
        if (deliverTo != null && deliverTo.length() > 200) {
            throw new BusinessRuleException("DELIVER_TO_LONG", "Keep the delivery address under 200 characters.");
        }
        LocalDate today = clock.today();
        LocalDate wanted = in.wantedOn() == null ? today : in.wantedOn();
        if (wanted.isBefore(today)) {
            throw new BusinessRuleException("DATE_PASSED", "Choose today or a later day.");
        }
        if (wanted.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw new BusinessRuleException("DATE_TOO_FAR", "Choose a day in the next two months.");
        }
        String note = trim(in.note());
        if (note != null && note.length() > 500) {
            throw new BusinessRuleException("NOTE_LONG", "Keep the note under 500 characters.");
        }
        Map<String, BigDecimal> wantedQty = new LinkedHashMap<>();
        for (LineInput l : in.lines()) {
            Product p = stock.product(l.sku());
            if (l.quantity() == null || l.quantity().signum() <= 0) {
                throw new BusinessRuleException("QUANTITY_REQUIRED", "Enter how much " + p.name() + " you want.");
            }
            if ("BAG".equals(p.baseUom()) && l.quantity().stripTrailingZeros().scale() > 0) {
                throw new BusinessRuleException("WHOLE_BAGS", "Order whole bags of " + p.name() + ".");
            }
            wantedQty.merge(p.sku(), l.quantity(), BigDecimal::add);
        }

        stock.lock(c);
        String distributor = distributorName(c);
        Map<String, Position> pos = stock.positions(c);
        Map<String, Setting> set = stock.settingsOf(c);
        Map<String, Product> products = stock.products();
        List<Map<String, Object>> lines = new ArrayList<>();
        BigDecimal tonnes = BigDecimal.ZERO, total = BigDecimal.ZERO;
        boolean priced = true;
        for (var e : wantedQty.entrySet()) {
            Product p = products.get(e.getKey());
            BigDecimal free = pos.get(p.sku()).free();
            if (e.getValue().compareTo(free) > 0) {
                throw new BusinessRuleException("NOT_ENOUGH_STOCK", free.signum() <= 0
                        ? distributor + " has no " + p.name() + " free right now."
                        : distributor + " has " + DistributorStock.plain(free) + " " + DistributorStock.unit(p, free) + " of " + p.name()
                                + " free right now. Order up to that.");
            }
            BigDecimal price = set.getOrDefault(p.sku(), Setting.NONE).price();
            BigDecimal t = DistributorStock.tonnes(p, e.getValue());
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("sku", p.sku());
            l.put("description", p.name());
            l.put("quantity", e.getValue());
            l.put("uom", p.baseUom());
            l.put("unitPrice", price);
            l.put("amount", price == null ? null : price.multiply(e.getValue()).setScale(2, RoundingMode.HALF_UP));
            l.put("tonnes", t);
            lines.add(l);
            tonnes = tonnes.add(t);
            if (price == null) {
                priced = false;
            } else {
                total = total.add((BigDecimal) l.get("amount"));
            }
        }
        BigDecimal orderTotal = priced ? total : null;
        rules.requireWithin(c, u.id(), tonnes, orderTotal, distributor);

        UUID id = Ids.newId();
        String no = numbers.next("RO", today.getYear());
        jdbc.sql("""
                INSERT INTO sales.retailer_orders (id, order_no, customer_id, retailer_id, retailer_name, status, handover, deliver_to,
                    wanted_on, note, tonnes, total)
                VALUES (:id, :no, :c, :u, :name, 'WAITING', :h, :to, :on, :note, :t, :total)
                """).param("id", id).param("no", no).param("c", c).param("u", u.id()).param("name", u.label()).param("h", handover)
                .param("to", "DELIVER".equals(handover) ? deliverTo : null).param("on", wanted).param("note", note).param("t", tonnes)
                .param("total", orderTotal).update();
        int n = 0;
        for (Map<String, Object> l : lines) {
            jdbc.sql("""
                    INSERT INTO sales.retailer_order_lines (order_id, line_no, sku, description, quantity, uom, unit_price, amount, tonnes)
                    VALUES (:o, :n, :s, :d, :q, :u, :p, :a, :t)
                    """).param("o", id).param("n", ++n).param("s", l.get("sku")).param("d", l.get("description")).param("q", l.get("quantity"))
                    .param("u", l.get("uom")).param("p", l.get("unitPrice")).param("a", l.get("amount")).param("t", l.get("tonnes")).update();
        }
        audit.record("sales.retailer_order_placed", "retailer_order", id, null, Map.of("orderNo", no, "tonnes", tonnes, "retailer", u.label()));
        notices.retailerOrderPlaced(c, id, no, u.label(), summary(lines));
        return detail(id);
    }

    /* ================================================================ both sides */

    /** Retailer orders: a retailer sees their own; the owner sees every retailer's. */
    @Transactional(readOnly = true)
    public Map<String, Object> list(String view, String retailer, String q) {
        return list(view, retailer, q, null);
    }

    /**
     * The same, in the order asked for: "newest" or "oldest" by when the order was placed; otherwise the work queue
     * (waiting first, then approved by the day wanted, then the rest newest first).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(String view, String retailer, String q, String sort) {
        Scope s = scope();
        String by = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        String order = switch (by) {
            case "newest" -> "r.created_at DESC, r.order_no DESC";
            case "oldest" -> "r.created_at ASC, r.order_no ASC";
            default -> """
                    CASE r.status WHEN 'WAITING' THEN 0 WHEN 'APPROVED' THEN 1 ELSE 2 END,
                    CASE WHEN r.status IN ('WAITING', 'APPROVED') THEN r.wanted_on END, r.created_at DESC""";
        };
        Set<String> statuses = VIEWS.getOrDefault(view == null ? "ALL" : view.toUpperCase(Locale.ROOT), VIEWS.get("ALL"));
        Map<String, Object> p = new HashMap<>();
        p.put("c", s.customer());
        p.put("st", statuses);
        p.put("who", s.owner() ? (retailer == null || retailer.isBlank() ? null : retailer) : s.me());
        p.put("q", q == null || q.isBlank() ? null : "%" + q.trim() + "%");
        List<Map<String, Object>> items = jdbc.sql(SELECT + """
                 WHERE r.customer_id = :c AND r.status IN (:st) AND (CAST(:who AS text) IS NULL OR r.retailer_id = :who)
                   AND (CAST(:q AS text) IS NULL OR r.order_no ILIKE :q OR r.retailer_name ILIKE :q)
                 ORDER BY""" + " " + order + " LIMIT 200").params(p).query().listOfRows();
        withLines(items);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("counts", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'WAITING') AS waiting, count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'DELIVERED') AS delivered, count(*) FILTER (WHERE status IN ('DECLINED', 'CANCELLED')) AS closed,
                       count(*) AS total
                FROM sales.retailer_orders WHERE customer_id = :c AND (CAST(:who AS text) IS NULL OR retailer_id = :who)
                """).param("c", s.customer()).param("who", s.owner() ? null : s.me()).query().singleRow());
        if (s.owner()) {
            out.put("retailers", jdbc.sql("""
                    SELECT retailer_id AS id, max(retailer_name) AS name, count(*) AS orders FROM sales.retailer_orders
                    WHERE customer_id = :c GROUP BY retailer_id ORDER BY max(retailer_name)
                    """).param("c", s.customer()).query().listOfRows());
        }
        return out;
    }

    /** One order with its lines and steps; the owner also sees how it sits against the store and the retailer's limit. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        Scope s = scope();
        Map<String, Object> o = row(id, s);
        String status = (String) o.get("status");
        withLines(List.of(o));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", o);
        out.put("steps", steps(o));
        out.put("invoice", billing.forOrder(id));
        out.put("payment", billing.release(id));
        out.put("owner", s.owner());
        Map<String, Object> can = new LinkedHashMap<>();
        can.put("approve", s.owner() && "WAITING".equals(status));
        can.put("decline", s.owner() && "WAITING".equals(status));
        can.put("handOver", s.owner() && Set.of("WAITING", "APPROVED").contains(status));
        can.put("cancel", s.owner() ? Set.of("WAITING", "APPROVED").contains(status) : "WAITING".equals(status));
        can.put("orderAgain", !s.owner());
        out.put("can", can);
        out.put("distributor", jdbc.sql("SELECT name, phone, email FROM customers.customers WHERE id = :c").param("c", s.customer()).query().singleRow());
        if (s.owner()) {
            out.put("checks", checks(s.customer(), o));
            out.put("standing", rules.standing((String) o.get("retailer_id"), s.customer(), true));
        }
        return out;
    }

    /** The retailer cancels while it waits; the owner cancels until it is handed over, saying why. */
    public Map<String, Object> cancel(UUID id, String note) {
        Scope s = scope();
        stock.lock(s.customer());
        Map<String, Object> o = row(id, s);
        String status = (String) o.get("status");
        String why = trim(note);
        if (s.owner()) {
            if (!Set.of("WAITING", "APPROVED").contains(status)) {
                throw new BusinessRuleException("NOT_OPEN", "Only an order that hasn't been handed over can be cancelled.");
            }
            requireNote(why, "Tell the retailer why you're cancelling it.");
        } else if (!"WAITING".equals(status)) {
            throw new BusinessRuleException("NOT_WAITING", "APPROVED".equals(status)
                    ? distributorName(s.customer()) + " has approved it, so ask them to cancel it."
                    : "This order can't be cancelled now.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE sales.retailer_orders SET status = 'CANCELLED', cancelled_at = now(), cancelled_name = :name, cancel_note = :note,
                    updated_at = now() WHERE id = :id
                """).param("name", u.label()).param("note", why).param("id", id).update();
        billing.cancelOrder(id);
        audit.record("sales.retailer_order_cancelled", "retailer_order", id, Map.of("status", status), Map.of("status", "CANCELLED"));
        if (s.owner()) {
            notices.retailerOrderChanged(s.customer(), id, (String) o.get("order_no"), (String) o.get("retailer_id"), "cancelled",
                    distributorName(s.customer()) + " cancelled your order " + o.get("order_no") + ": " + why);
        }
        return detail(id);
    }

    /* ================================================================ the distributor */

    /** The owner's board: orders waiting for them (with what the store has), orders to hand over, and the last ones done. */
    @Transactional(readOnly = true)
    public Map<String, Object> board() {
        UUID c = requireOwner();
        LocalDate today = clock.today();
        List<Map<String, Object>> waiting = jdbc.sql(SELECT + " WHERE r.customer_id = :c AND r.status = 'WAITING' ORDER BY r.created_at, r.id")
                .param("c", c).query().listOfRows();
        List<Map<String, Object>> approved = jdbc.sql(SELECT + " WHERE r.customer_id = :c AND r.status = 'APPROVED' ORDER BY r.wanted_on, r.decided_at")
                .param("c", c).query().listOfRows();
        List<Map<String, Object>> done = jdbc.sql(SELECT + """
                 WHERE r.customer_id = :c AND r.status IN ('DELIVERED', 'DECLINED', 'CANCELLED') AND r.updated_at >= now() - interval '30 days'
                 ORDER BY r.updated_at DESC LIMIT 12""").param("c", c).query().listOfRows();
        withLines(waiting);
        withLines(approved);
        withLines(done);
        for (Map<String, Object> o : waiting) {
            o.put("checks", checks(c, o));
            o.put("standing", rules.standing((String) o.get("retailer_id"), c, true));
            o.put("date_passed", day(o.get("wanted_on")).isBefore(today));
        }
        for (Map<String, Object> o : approved) {
            o.put("checks", checks(c, o));
            o.put("due", !day(o.get("wanted_on")).isAfter(today));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("waiting", waiting);
        out.put("approved", approved);
        out.put("done", done);
        out.put("today", today);
        return out;
    }

    /**
     * The owner approves: the bags must be in the store and not set aside for a paid order. Approving sets nothing aside:
     * the bags are set aside once the retailer has paid (or straight away on credit terms).
     */
    public Map<String, Object> approve(UUID id) {
        UUID c = requireOwner();
        stock.lock(c);
        Map<String, Object> o = row(id, scope());
        if (!"WAITING".equals(o.get("status"))) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for your approval.");
        }
        requireInStore(c, o);
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE sales.retailer_orders SET status = 'APPROVED', decided_by = :by, decided_name = :name, decided_at = now(),
                    decision_note = NULL, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("id", id).update();
        billing.issue(c, o);
        audit.record("sales.retailer_order_approved", "retailer_order", id, Map.of("status", "WAITING"), Map.of("status", "APPROVED"));
        notices.retailerOrderChanged(c, id, (String) o.get("order_no"), (String) o.get("retailer_id"), "approved",
                distributorName(c) + " approved your order " + o.get("order_no") + ". "
                        + ("DELIVER".equals(o.get("handover")) ? "They'll deliver it to " + o.get("deliver_to") + "." : "You can collect it from their store."));
        return detail(id);
    }

    /** The owner declines with a reason. */
    public Map<String, Object> decline(UUID id, String note) {
        UUID c = requireOwner();
        stock.lock(c);
        Map<String, Object> o = row(id, scope());
        if (!"WAITING".equals(o.get("status"))) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for your approval.");
        }
        String why = trim(note);
        requireNote(why, "Tell the retailer why, so they can order again.");
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE sales.retailer_orders SET status = 'DECLINED', decided_by = :by, decided_name = :name, decided_at = now(),
                    decision_note = :note, updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("note", why).param("id", id).update();
        audit.record("sales.retailer_order_declined", "retailer_order", id, Map.of("status", "WAITING"), Map.of("status", "DECLINED", "note", why));
        notices.retailerOrderChanged(c, id, (String) o.get("order_no"), (String) o.get("retailer_id"), "declined",
                distributorName(c) + " declined your order " + o.get("order_no") + ": " + why);
        return detail(id);
    }

    /** The owner hands it over (collected or delivered): its bags leave the store. One step from waiting, too. */
    public Map<String, Object> handOver(UUID id) {
        UUID c = requireOwner();
        stock.lock(c);
        Map<String, Object> o = row(id, scope());
        String status = (String) o.get("status");
        if (!Set.of("WAITING", "APPROVED").contains(status)) {
            throw new BusinessRuleException("NOT_OPEN", "DELIVERED".equals(status) ? "This order was handed over already." : "This order is closed.");
        }
        billing.requireRelease(c, o);
        // The bags must be there, and not set aside for another paid order.
        requireInStore(c, o);
        String no = (String) o.get("order_no");
        String who = (String) o.get("retailer_name");
        for (Map<String, Object> l : lines(id)) {
            stock.record(c, (String) l.get("sku"), "DELIVERED", ((BigDecimal) l.get("quantity")).negate(),
                    ("DELIVER".equals(o.get("handover")) ? "Delivered to " : "Collected by ") + who, no, null, id);
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE sales.retailer_orders SET status = 'DELIVERED', delivered_at = now(), delivered_name = :name,
                    decided_by = coalesce(decided_by, :by), decided_name = coalesce(decided_name, :name), decided_at = coalesce(decided_at, now()),
                    updated_at = now() WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("id", id).update();
        audit.record("sales.retailer_order_handed_over", "retailer_order", id, Map.of("status", status), Map.of("status", "DELIVERED"));
        notices.retailerOrderChanged(c, id, no, (String) o.get("retailer_id"), "DELIVER".equals(o.get("handover")) ? "delivered" : "collected",
                "Your order " + no + " from " + distributorName(c) + " was " + ("DELIVER".equals(o.get("handover")) ? "delivered" : "collected") + ".");
        return detail(id);
    }

    /* ================================================================ helpers */

    private record Scope(UUID customer, boolean owner, String me) {
    }

    private Scope scope() {
        access.requirePortal(SalesAccess.ORDERING, "see retailer orders");
        return new Scope(access.portalCustomer(), !access.isRetailer(), access.user().id());
    }

    private UUID requireRetailer() {
        access.requirePortal(SalesAccess.ORDERING, "order cement");
        if (!access.isRetailer()) {
            throw new BusinessRuleException("NOT_A_RETAILER", "Retailers order from your stock here. You buy from Golden Cement: use Place an order.");
        }
        return access.portalCustomer();
    }

    private UUID requireOwner() {
        access.requireOwner("look after your retailers' orders");
        return access.portalCustomer();
    }

    private Map<String, Object> row(UUID id, Scope s) {
        Map<String, Object> o = jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Order", id));
        if (!s.customer().equals(o.get("customer_id")) || (!s.owner() && !s.me().equals(o.get("retailer_id")))) {
            throw NotFoundException.of("Order", id);
        }
        return new LinkedHashMap<>(o);
    }

    private List<Map<String, Object>> lines(UUID orderId) {
        return jdbc.sql("""
                SELECT sku, description, quantity, uom, unit_price, amount, tonnes FROM sales.retailer_order_lines WHERE order_id = :o ORDER BY line_no
                """).param("o", orderId).query().listOfRows();
    }

    void withLines(List<Map<String, Object>> orders) {
        if (orders.isEmpty()) {
            return;
        }
        Map<Object, List<Map<String, Object>>> byOrder = jdbc.sql("""
                SELECT order_id, sku, description, quantity, uom, unit_price, amount, tonnes FROM sales.retailer_order_lines
                WHERE order_id IN (:ids) ORDER BY order_id, line_no
                """).param("ids", orders.stream().map(o -> o.get("id")).toList()).query().listOfRows().stream()
                .collect(Collectors.groupingBy(l -> l.get("order_id"), LinkedHashMap::new, Collectors.toList()));
        for (Map<String, Object> o : orders) {
            List<Map<String, Object>> ls = byOrder.getOrDefault(o.get("id"), List.of());
            ls.forEach(l -> l.remove("order_id"));
            o.put("lines", ls);
        }
    }

    /** Each line against the store: what is in it and what other paid orders have set aside. Unpaid orders take nothing. */
    private List<Map<String, Object>> checks(UUID c, Map<String, Object> o) {
        Map<String, BigDecimal> inStore = stock.inStock(c);
        Map<String, BigDecimal> promised = stock.paid(c, (UUID) o.get("id"));
        List<Map<String, Object>> out = new ArrayList<>();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ls = (List<Map<String, Object>>) o.get("lines");
        for (Map<String, Object> l : ls) {
            String sku = (String) l.get("sku");
            BigDecimal have = inStore.getOrDefault(sku, BigDecimal.ZERO);
            BigDecimal other = promised.getOrDefault(sku, BigDecimal.ZERO);
            BigDecimal left = have.subtract(other).subtract((BigDecimal) l.get("quantity"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sku", sku);
            m.put("inStore", have);
            m.put("promised", other);
            m.put("leftAfter", left);
            m.put("enough", left.signum() >= 0);
            out.add(m);
        }
        return out;
    }

    private void requireInStore(UUID c, Map<String, Object> o) {
        withLines(List.of(o));
        Map<String, Product> products = stock.products();
        for (Map<String, Object> k : checks(c, o)) {
            if (!(Boolean) k.get("enough")) {
                Product p = products.get((String) k.get("sku"));
                BigDecimal room = ((BigDecimal) k.get("inStore")).subtract((BigDecimal) k.get("promised")).max(BigDecimal.ZERO);
                throw new BusinessRuleException("NOT_ENOUGH_STOCK", "Your store has " + DistributorStock.plain(room) + " "
                        + DistributorStock.unit(p, room) + " of " + (p == null ? k.get("sku") : p.name())
                        + " that isn't set aside for paid orders. Count your stock if that's wrong, or decline it.");
            }
        }
    }

    /** The order's steps so far, oldest first. */
    private static List<Map<String, Object>> steps(Map<String, Object> o) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(step("PLACED", o.get("created_at"), o.get("retailer_name"), o.get("note")));
        String status = (String) o.get("status");
        if (o.get("decided_at") != null) {
            boolean declined = "DECLINED".equals(status);
            out.add(step(declined ? "DECLINED" : "APPROVED", o.get("decided_at"), o.get("decided_name"), declined ? o.get("decision_note") : null));
        }
        if (o.get("delivered_at") != null) {
            out.add(step("DELIVER".equals(o.get("handover")) ? "DELIVERED" : "COLLECTED", o.get("delivered_at"), o.get("delivered_name"), null));
        }
        if (o.get("cancelled_at") != null) {
            out.add(step("CANCELLED", o.get("cancelled_at"), o.get("cancelled_name"), o.get("cancel_note")));
        }
        out.sort(Comparator.comparing(m -> instant(m.get("at"))));
        return out;
    }

    private static Map<String, Object> step(String kind, Object at, Object by, Object note) {
        Map<String, Object> m = new HashMap<>();
        m.put("kind", kind);
        m.put("at", at);
        m.put("by", by);
        m.put("note", note);
        return m;
    }

    private static LocalDate day(Object v) {
        if (v instanceof LocalDate d) {
            return d;
        }
        if (v instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return LocalDate.parse(String.valueOf(v));
    }

    private static java.time.Instant instant(Object v) {
        if (v instanceof OffsetDateTime o) {
            return o.toInstant();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        if (v instanceof java.time.Instant i) {
            return i;
        }
        return java.time.Instant.EPOCH;
    }

    private String distributorName(UUID c) {
        return jdbc.sql("SELECT name FROM customers.customers WHERE id = :c").param("c", c).query(String.class).single();
    }

    private static String summary(List<Map<String, Object>> lines) {
        return lines.stream().map(l -> DistributorStock.plain((BigDecimal) l.get("quantity")) + ("TONNE".equals(l.get("uom")) ? " t " : " bags ")
                + l.get("description")).collect(Collectors.joining(", "));
    }

    private static void requireNote(String note, String message) {
        if (note == null || note.length() < 3) {
            throw new BusinessRuleException("NOTE_REQUIRED", message);
        }
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /* ================================================================ the API */

    @Tag(name = "Distributor portal")
    @RestController
    @RequestMapping("/api/v1/portal")
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public static class Controller {

        private final RetailerOrders orders;

        public Controller(RetailerOrders orders) {
            this.orders = orders;
        }

        @Operation(summary = "For a retailer: what their distributor has free to order, at the distributor's prices")
        @GetMapping("/shop")
        public Map<String, Object> shop() {
            return orders.shop();
        }

        @Operation(summary = "For a retailer: order from the distributor's stock (it never goes to Golden Cement)")
        @PostMapping("/shop/orders")
        public Map<String, Object> place(@RequestBody OrderInput in) {
            return orders.place(in);
        }

        @Operation(summary = "Retailer orders (view: OPEN, WAITING, APPROVED, DELIVERED, CLOSED or ALL; sort: newest or oldest): a retailer's own, or every retailer's for the owner")
        @GetMapping("/retailer-orders")
        public Map<String, Object> list(@RequestParam(required = false) String view, @RequestParam(required = false) String retailer,
                                        @RequestParam(required = false) String q, @RequestParam(required = false) String sort) {
            return orders.list(view, retailer, q, sort);
        }

        @Operation(summary = "For the owner: retailer orders waiting for you, to hand over, and the last ones done")
        @GetMapping("/retailer-orders/board")
        public Map<String, Object> board() {
            return orders.board();
        }

        @GetMapping("/retailer-orders/{id}")
        public Map<String, Object> detail(@PathVariable UUID id) {
            return orders.detail(id);
        }

        @PostMapping("/retailer-orders/{id}/approve")
        public Map<String, Object> approve(@PathVariable UUID id) {
            return orders.approve(id);
        }

        @PostMapping("/retailer-orders/{id}/decline")
        public Map<String, Object> decline(@PathVariable UUID id, @RequestBody SalesController.Note in) {
            return orders.decline(id, in == null ? null : in.note());
        }

        @Operation(summary = "For the owner: the order was collected or delivered; its bags leave your store")
        @PostMapping("/retailer-orders/{id}/hand-over")
        public Map<String, Object> handOver(@PathVariable UUID id) {
            return orders.handOver(id);
        }

        @PostMapping("/retailer-orders/{id}/cancel")
        public Map<String, Object> cancel(@PathVariable UUID id, @RequestBody(required = false) SalesController.Note in) {
            return orders.cancel(id, in == null ? null : in.note());
        }
    }
}
