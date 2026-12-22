package com.pms.finance.sales.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.sales.internal.Sales.LineView;
import com.pms.finance.sales.internal.Sales.OrderView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A special price or discount on an order (sales module review, item 10). A sales officer asks for a lower price on an
 * order that isn't approved yet; the sales manager reviews it and the finance manager approves it. The approved price
 * replaces the list price on the order's lines, holds when the order is approved, and goes on to the invoice. Changing
 * the order's products drops it.
 */
@Service
public class SpecialPrices {

    static final Set<String> OPEN = Set.of("DRAFT", "SUBMITTED", "RETURNED");

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final OrderService orders;
    private final PricingApi pricing;
    private final ApprovalsApi approvals;
    private final AuditService audit;
    private final Json json;
    private final ObjectProvider<SalesDocuments> documents;

    public SpecialPrices(JdbcClient jdbc, SalesAccess access, @Lazy OrderService orders, PricingApi pricing, ApprovalsApi approvals,
                         AuditService audit, Json json, ObjectProvider<SalesDocuments> documents) {
        this.jdbc = jdbc;
        this.access = access;
        this.orders = orders;
        this.pricing = pricing;
        this.approvals = approvals;
        this.audit = audit;
        this.json = json;
        this.documents = documents;
    }

    public record PriceLine(String sku, BigDecimal price) {
    }

    public record RequestInput(List<PriceLine> lines, String reason) {
    }

    /** The order's latest special price request (or null) and whether the person asking may ask for one now. */
    public Map<String, Object> view(UUID orderId) {
        requireStaff();
        OrderView o = orders.get(orderId);
        access.requireCustomer(o.customerId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("request", latest(orderId).orElse(null));
        out.put("canAsk", OPEN.contains(o.status()) && pendingId(orderId).isEmpty());
        out.put("approvedId", specialPriceId(orderId));
        return out;
    }

    @Transactional
    public Map<String, Object> request(UUID orderId, RequestInput in) {
        requireStaff();
        OrderView o = orders.lock(orderId);
        access.requireCustomer(o.customerId());
        if (!OPEN.contains(o.status())) {
            throw new BusinessRuleException("NOT_OPEN", "A special price can be asked for only before the order is approved. It is "
                    + OrderService.label(o.status()) + ".");
        }
        if (pendingId(orderId).isPresent()) {
            throw new BusinessRuleException("ALREADY_ASKED", "A special price for this order is already waiting for approval.");
        }
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why this customer should get the special price.");
        }
        if (reason.length() > 500) {
            throw new BusinessRuleException("REASON_TOO_LONG", "Keep the reason under 500 characters.");
        }
        Map<String, BigDecimal> asked = new LinkedHashMap<>();
        for (PriceLine l : in.lines() == null ? List.<PriceLine>of() : in.lines()) {
            if (l == null || l.sku() == null || l.price() == null) {
                continue;
            }
            asked.put(l.sku(), l.price());
        }
        List<LineView> products = orders.lines(orderId).stream().filter(l -> "PRODUCT".equals(l.kind())).toList();
        BigDecimal before = BigDecimal.ZERO;
        BigDecimal after = BigDecimal.ZERO;
        List<Map<String, Object>> lines = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        for (LineView l : products) {
            before = before.add(l.net());
            BigDecimal price = asked.remove(l.sku());
            if (price == null) {
                after = after.add(l.net());
                continue;
            }
            if (price.signum() <= 0 || price.stripTrailingZeros().scale() > 2) {
                throw new BusinessRuleException("BAD_PRICE", "Enter a price above zero, to the pesewa, for " + l.description() + ".");
            }
            BigDecimal list = l.listPrice() == null ? l.unitPrice() : l.listPrice();
            if (price.compareTo(list) >= 0) {
                throw new BusinessRuleException("NOT_A_DISCOUNT", "The special price for " + l.description()
                        + " must be below the list price of GHS " + Amounts.moneyText(list) + ".");
            }
            if (price.compareTo(l.unitPrice()) == 0) {
                after = after.add(l.net());
                continue;
            }
            price = price.setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = Amounts.money(l.quantity().multiply(price));
            after = after.add(net);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sku", l.sku());
            m.put("description", l.description());
            m.put("quantity", l.quantity());
            m.put("uom", l.uom());
            m.put("listPrice", list);
            m.put("currentPrice", l.unitPrice());
            m.put("price", price);
            m.put("taxCode", l.taxCode());
            lines.add(m);
            parts.add(Amounts.quantityText(l.quantity()) + " " + unit(l) + " of " + l.description() + " at GHS " + Amounts.moneyText(price)
                    + " (list " + Amounts.moneyText(list) + ")");
        }
        if (!asked.isEmpty()) {
            throw new BusinessRuleException("NOT_ON_ORDER", String.join(", ", asked.keySet()) + " isn't on this order.");
        }
        if (lines.isEmpty()) {
            throw new BusinessRuleException("NO_CHANGE", "Enter the special price for at least one product.");
        }
        BigDecimal discount = Amounts.money(before.subtract(after));
        if (discount.signum() <= 0) {
            throw new BusinessRuleException("NOT_A_DISCOUNT", "The special prices must bring the order's price down.");
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO sales.price_requests (id, order_id, status, reason, lines, net_before, net_after, discount, requested_by, requested_name)
                VALUES (:id, :o, 'PENDING', :reason, CAST(:lines AS jsonb), :before, :after, :discount, :by, :name)
                """).param("id", id).param("o", orderId).param("reason", reason).param("lines", json.write(lines))
                .param("before", Amounts.money(before)).param("after", Amounts.money(after)).param("discount", discount)
                .param("by", u.id()).param("name", u.label()).update();
        boolean manager = u.roles().contains(Roles.SALES_MANAGER);
        String summary = "Special price on " + o.orderNo() + " for " + o.customerName() + ": " + String.join("; ", parts)
                + ". GHS " + Amounts.moneyText(discount) + " off before tax. Reason: " + reason;
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(
                manager ? ActionTypes.SPECIAL_PRICE_BY_MANAGER : ActionTypes.SPECIAL_PRICE, "price_request", id, o.orderNo(), discount,
                summary, Map.of("orderId", orderId.toString(), "orderNo", o.orderNo())));
        jdbc.sql("UPDATE sales.price_requests SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("discount", discount);
        data.put("requestNo", t.requestNo());
        orders.event(orderId, "SPECIAL_PRICE_ASKED", o.status(), o.status(), "Special price asked for: GHS " + Amounts.moneyText(discount)
                + " off. " + reason, data);
        audit.record("order.special_price_asked", "order", orderId, null,
                Map.of("discount", discount.toPlainString(), "requestNo", t.requestNo(), "reason", reason));
        return view(orderId);
    }

    /** Takes back a waiting request: the person who asked, or the sales manager. */
    @Transactional
    public Map<String, Object> withdraw(UUID orderId) {
        requireStaff();
        OrderView o = orders.lock(orderId);
        access.requireCustomer(o.customerId());
        UUID approval = pendingApproval(orderId)
                .orElseThrow(() -> new BusinessRuleException("NOTHING_WAITING", "No special price for this order is waiting for approval."));
        String askedBy = jdbc.sql("SELECT requested_by FROM sales.price_requests WHERE order_id = :o AND status = 'PENDING'")
                .param("o", orderId).query(String.class).single();
        if (!access.user().id().equals(askedBy) && !access.canDecide()) {
            throw new BusinessRuleException("NOT_REQUESTER", "Only the person who asked, or the sales manager, can withdraw it.");
        }
        approvals.withdraw(approval, "Withdrawn by " + access.user().label());
        return view(orderId);
    }

    /** The order's products changed, or it was rejected or cancelled: a waiting request is withdrawn and an approved price dropped. */
    void dropFor(UUID orderId, String why) {
        pendingApproval(orderId).ifPresent(a -> approvals.withdraw(a, why));
        jdbc.sql("UPDATE sales.orders SET special_price_id = NULL WHERE id = :id AND special_price_id IS NOT NULL").param("id", orderId).update();
    }

    /** Before an order is changed: new products or quantities withdraw a waiting request and drop an approved price. */
    void beforeChange(UUID orderId, Sales.Priced fresh) {
        Map<String, BigDecimal> now = new LinkedHashMap<>();
        orders.lines(orderId).stream().filter(l -> "PRODUCT".equals(l.kind())).forEach(l -> now.merge(l.sku(), l.quantity(), BigDecimal::add));
        Map<String, BigDecimal> next = new LinkedHashMap<>();
        fresh.lines().stream().filter(l -> "PRODUCT".equals(l.kind())).forEach(l -> next.merge(l.sku(), l.quantity(), BigDecimal::add));
        boolean same = now.size() == next.size() && now.entrySet().stream()
                .allMatch(e -> next.containsKey(e.getKey()) && next.get(e.getKey()).compareTo(e.getValue()) == 0);
        if (!same) {
            dropFor(orderId, "The order's products changed");
        }
    }

    /** After an order's lines were written again at list prices: puts its approved special price back. True when it did. */
    boolean reapply(UUID orderId) {
        UUID id = specialPriceId(orderId);
        if (id == null) {
            return false;
        }
        String lines = jdbc.sql("SELECT lines::text FROM sales.price_requests WHERE id = :id").param("id", id).query(String.class).single();
        if (!apply(orderId, json.readList(lines))) {
            dropFor(orderId, "The order's products changed");
            return false;
        }
        return true;
    }

    /** Puts special prices on the order's lines (the list price stays) and totals the order again. False if a line no longer matches. */
    private boolean apply(UUID orderId, List<Map<String, Object>> lines) {
        Map<String, LineView> current = new LinkedHashMap<>();
        orders.lines(orderId).stream().filter(l -> "PRODUCT".equals(l.kind())).forEach(l -> current.put(l.sku(), l));
        for (Map<String, Object> l : lines) {
            LineView line = current.get(String.valueOf(l.get("sku")));
            BigDecimal qty = new BigDecimal(String.valueOf(l.get("quantity")));
            if (line == null || line.quantity().compareTo(qty) != 0) {
                return false;
            }
        }
        for (Map<String, Object> l : lines) {
            LineView line = current.get(String.valueOf(l.get("sku")));
            BigDecimal price = new BigDecimal(String.valueOf(l.get("price")));
            BigDecimal list = new BigDecimal(String.valueOf(l.get("listPrice")));
            BigDecimal net = Amounts.money(line.quantity().multiply(price));
            BigDecimal tax = Amounts.money(pricing.tax(line.taxCode(), net).totalTax());
            jdbc.sql("UPDATE sales.order_lines SET unit_price = :p, list_price = :l, net = :n, tax = :t WHERE id = :id")
                    .param("p", price).param("l", list).param("n", net).param("t", tax).param("id", line.id()).update();
        }
        jdbc.sql("""
                UPDATE sales.orders o SET net = s.net, tax = s.tax, total = s.net + s.tax, updated_at = now()
                FROM (SELECT sum(net) AS net, sum(tax) AS tax FROM sales.order_lines WHERE order_id = :o) s
                WHERE o.id = :o
                """).param("o", orderId).update();
        return true;
    }

    boolean pending(UUID orderId) {
        return pendingId(orderId).isPresent();
    }

    UUID specialPriceId(UUID orderId) {
        return jdbc.sql("SELECT special_price_id FROM sales.orders WHERE id = :id").param("id", orderId).query(UUID.class).optional().orElse(null);
    }

    /* ================================================================ decisions */

    void approved(ApprovalHandler.Decision d) {
        Map<String, Object> r = lockRequest(d.subjectId());
        if (!"PENDING".equals(r.get("status"))) {
            throw new BusinessRuleException("ALREADY_DECIDED", "This special price has already been decided.");
        }
        UUID orderId = (UUID) r.get("order_id");
        OrderView o = orders.lock(orderId);
        if (!OPEN.contains(o.status())) {
            throw new BusinessRuleException("ORDER_MOVED_ON", "Order " + o.orderNo() + " is now " + OrderService.label(o.status())
                    + ", so its price can no longer change. Reject this request.");
        }
        if (!apply(orderId, json.readList((String) r.get("lines")))) {
            throw new BusinessRuleException("ORDER_CHANGED", "Order " + o.orderNo() + " changed after the special price was asked for. Reject this request.");
        }
        jdbc.sql("UPDATE sales.orders SET special_price_id = :r WHERE id = :o").param("r", d.subjectId()).param("o", orderId).update();
        decide(d, "APPROVED");
        OrderView after = orders.get(orderId);
        orders.event(orderId, "SPECIAL_PRICE_APPROVED", o.status(), o.status(), "Special price approved by " + d.decidedBy().label()
                + ". The order now totals GHS " + Amounts.moneyText(after.total()) + " (was " + Amounts.moneyText(o.total()) + ").",
                Map.of("before", o.total(), "after", after.total(), "requestNo", d.requestNo()));
        audit.record("order.special_price_approved", "order", orderId, Map.of("total", o.total()), Map.of("total", after.total()));
        if (!com.pms.finance.platform.SeedFlag.active() && !"DRAFT".equals(o.status())) {
            documents.getObject().order(orderId, true);
        }
    }

    void rejected(ApprovalHandler.Decision d) {
        Map<String, Object> r = lockRequest(d.subjectId());
        if (!"PENDING".equals(r.get("status"))) {
            return;
        }
        boolean withdrawn = "CANCELLED".equals(d.outcome());
        decide(d, withdrawn ? "CANCELLED" : "REJECTED");
        UUID orderId = (UUID) r.get("order_id");
        OrderView o = orders.get(orderId);
        orders.event(orderId, withdrawn ? "SPECIAL_PRICE_WITHDRAWN" : "SPECIAL_PRICE_REJECTED", o.status(), o.status(),
                (withdrawn ? "Special price withdrawn" : "Special price refused by " + d.decidedBy().label())
                        + (d.note() == null || d.note().isBlank() ? "." : ": " + d.note().trim()), Map.of("requestNo", d.requestNo()));
    }

    private void decide(ApprovalHandler.Decision d, String status) {
        jdbc.sql("""
                UPDATE sales.price_requests SET status = :s, decided_name = :name, decided_at = now(), decision_note = :note WHERE id = :id
                """).param("s", status).param("name", d.decidedBy().label()).param("note", d.note()).param("id", d.subjectId()).update();
    }

    /* ================================================================ reads */

    private Optional<Map<String, Object>> latest(UUID orderId) {
        return jdbc.sql("""
                SELECT p.id, p.status, p.reason, p.lines::text AS lines, p.net_before, p.net_after, p.discount, p.requested_name,
                       p.requested_at, p.decided_name, p.decided_at, p.decision_note, p.approval_request_id, r.request_no,
                       (SELECT count(*) FROM approvals.signatures s WHERE s.request_id = p.approval_request_id) AS signatures,
                       r.approvals_required
                FROM sales.price_requests p LEFT JOIN approvals.requests r ON r.id = p.approval_request_id
                WHERE p.order_id = :o ORDER BY p.requested_at DESC LIMIT 1
                """).param("o", orderId).query().listOfRows().stream().findFirst().map(m -> {
            Map<String, Object> out = new LinkedHashMap<>(m);
            out.put("lines", json.readList((String) m.get("lines")));
            out.put("signers", m.get("approval_request_id") == null ? List.of() : approvals.signers((UUID) m.get("approval_request_id")));
            return out;
        });
    }

    private Optional<UUID> pendingId(UUID orderId) {
        return jdbc.sql("SELECT id FROM sales.price_requests WHERE order_id = :o AND status = 'PENDING'").param("o", orderId)
                .query(UUID.class).optional();
    }

    private Optional<UUID> pendingApproval(UUID orderId) {
        return jdbc.sql("SELECT approval_request_id FROM sales.price_requests WHERE order_id = :o AND status = 'PENDING' AND approval_request_id IS NOT NULL")
                .param("o", orderId).query(UUID.class).optional();
    }

    private Map<String, Object> lockRequest(UUID id) {
        return jdbc.sql("SELECT id, order_id, status, lines::text AS lines FROM sales.price_requests WHERE id = :id FOR UPDATE")
                .param("id", id).query().singleRow();
    }

    private void requireStaff() {
        if (access.isPortal()) {
            throw new BusinessRuleException("STAFF_ONLY", "Special prices are asked for by Golden Cement's sales staff.");
        }
    }

    private static String unit(LineView l) {
        return switch (String.valueOf(l.uom())) {
            case "BAG" -> "bags";
            case "TONNE" -> "t";
            default -> l.uom().toLowerCase();
        };
    }

    /** Asked for by a sales officer: the sales manager reviews, the finance manager approves. */
    @Component
    static class Handler implements ApprovalHandler {
        private final SpecialPrices prices;

        Handler(@Lazy SpecialPrices prices) {
            this.prices = prices;
        }

        @Override
        public String actionType() {
            return ActionTypes.SPECIAL_PRICE;
        }

        @Override
        public void approved(Decision d) {
            prices.approved(d);
        }

        @Override
        public void rejected(Decision d) {
            prices.rejected(d);
        }
    }

    /** Asked for by the sales manager: the finance manager approves. */
    @Component
    static class ByManager implements ApprovalHandler {
        private final SpecialPrices prices;

        ByManager(@Lazy SpecialPrices prices) {
            this.prices = prices;
        }

        @Override
        public String actionType() {
            return ActionTypes.SPECIAL_PRICE_BY_MANAGER;
        }

        @Override
        public void approved(Decision d) {
            prices.approved(d);
        }

        @Override
        public void rejected(Decision d) {
            prices.rejected(d);
        }
    }
}
