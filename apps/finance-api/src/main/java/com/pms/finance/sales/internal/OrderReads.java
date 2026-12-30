package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.creditcontrol.CreditControlApi.Position;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.internal.Sales.Actions;
import com.pms.finance.sales.internal.Sales.Check;
import com.pms.finance.sales.internal.Sales.ClaimView;
import com.pms.finance.sales.internal.Sales.EventView;
import com.pms.finance.sales.internal.Sales.LineView;
import com.pms.finance.sales.internal.Sales.NoticeView;
import com.pms.finance.sales.internal.Sales.OrderDetail;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.SlipView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the order screens show: lists, one order in full, the approval queue and the portal home. */
@Service
@Transactional(readOnly = true)
public class OrderReads {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final Set<String> EDITABLE = Set.of("DRAFT", "SUBMITTED", "RETURNED", "CREDIT_HOLD", "CONFIRMED");
    private static final Set<String> CANCELLABLE = Set.of("DRAFT", "SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD", "CONFIRMED");

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final LoadingService loading;
    private final SalesAccess access;
    private final CreditControlApi credit;
    private final BillingApi billing;
    private final OrderTruckPlans truckPlans;
    private final OrderLoadDays loadDays;
    private final OrderLoadSites loadSites;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final com.pms.finance.receivables.ReceivablesApi receipts;
    private final StockPosition stock;
    private final DistributorStock distributorStock;
    private final OrderChanges changes;

    public OrderReads(JdbcClient jdbc, OrderService orders, LoadingService loading, SalesAccess access, CreditControlApi credit,
                      BillingApi billing, SettingsService settings, FinanceClock clock,com.pms.finance.receivables.ReceivablesApi receipts,OrderTruckPlans truckPlans,OrderLoadDays loadDays,OrderLoadSites loadSites,
                      StockPosition stock, DistributorStock distributorStock, OrderChanges changes) {
        this.distributorStock = distributorStock;
        this.changes = changes;
        this.jdbc = jdbc;
        this.orders = orders;
        this.loading = loading;
        this.access = access;
        this.credit = credit;
        this.billing = billing;
        this.settings = settings;
        this.clock = clock;
        this.receipts=receipts;
        this.truckPlans=truckPlans;
        this.loadDays=loadDays;
        this.loadSites=loadSites;
        this.stock = stock;
    }

    /* ================================================================ lists */

    /**
     * @param status one status, or ACTIVE, OPEN (waiting on someone) or ALL
     * @param scope  MINE (an officer's distributors), ALL
     */
    public PageResult<OrderView> list(String status, UUID customerId, String q, LocalDate from, LocalDate to, String scope,
                                      int page, int size) {
        return list(status, customerId, q, from, to, scope, null, null, page, size);
    }

    /**
     * Orders, newest first. The search finds an order by its number, the distributor's name or code, the sales officer,
     * the delivery site or a truck's registration; the day, payment method and pickup or delivery narrow it further.
     */
    public PageResult<OrderView> list(String status, UUID customerId, String q, LocalDate from, LocalDate to, String scope,
                                      String payment, String collection, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> p = new LinkedHashMap<>();
        if (access.isPortal()) {
            access.requirePortal(Set.of("OWNER", "BUYER", "ACCOUNTS", "VIEWER"), "view orders"); // suspended or deleted: nothing
            // The owner sees every order on the account (retailers' drafts too); a retailer only their own.
            where.append(" AND o.customer_id = :portal AND (o.created_by = :me OR :owner)");
            p.put("portal", access.portalCustomer());
            p.put("owner", "OWNER".equals(access.portalAccess()));
            p.put("me", access.user().id());
        } else {
            where.append(" AND ").append(Sales.SENT);
            if ("MINE".equalsIgnoreCase(scope) || (!access.isManager() && !access.canDecide() && access.isOfficer())) {
                where.append(" AND a.officer_id = :me");
                p.put("me", access.user().id());
            }
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            switch (status.toUpperCase(Locale.ROOT)) {
                case "ACTIVE", "SOLD" -> where.append(" AND o.status IN (:statuses)");
                case "OPEN" -> where.append(" AND o.status IN ('SUBMITTED','RETURNED','CREDIT_HOLD')");
                default -> where.append(" AND o.status = :status");
            }
            p.put("statuses", "SOLD".equalsIgnoreCase(status) ? Sales.SOLD : Sales.ACTIVE);
            p.put("status", status.toUpperCase(Locale.ROOT));
        }
        if (customerId != null) {
            where.append(" AND o.customer_id = :c");
            p.put("c", customerId);
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (o.order_no ILIKE :q OR c.name ILIKE :q OR c.code ILIKE :q OR a.officer_name ILIKE :q OR s.name ILIKE :q"
                    + " OR EXISTS (SELECT 1 FROM sales.loading_slips qs WHERE qs.order_id = o.id AND replace(qs.vehicle_reg, ' ', '') ILIKE replace(:q, ' ', '')))");
            p.put("q", "%" + q.trim() + "%");
        }
        if (payment != null && !payment.isBlank() && !"ALL".equalsIgnoreCase(payment)) {
            // Bank covers a transfer and a deposit; the rest match as they are.
            where.append(" AND o.payment_method IN (:payments)");
            String m = payment.toUpperCase(Locale.ROOT);
            p.put("payments", "BANK".equals(m) ? List.of("BANK_TRANSFER", "BANK_DEPOSIT") : List.of(m));
        }
        if (collection != null && !collection.isBlank() && !"ALL".equalsIgnoreCase(collection)) {
            where.append(" AND o.collection = :collection");
            p.put("collection", collection.toUpperCase(Locale.ROOT));
        }
        if (from != null) {
            where.append(" AND coalesce(o.scheduled_date, o.requested_date) >= :from");
            p.put("from", from);
        }
        if (to != null) {
            where.append(" AND coalesce(o.scheduled_date, o.requested_date) <= :to");
            p.put("to", to);
        }
        String base = OrderService.SELECT + where;
        long total = jdbc.sql("SELECT count(*) FROM (" + base + ") x").params(p).query(Long.class).single();
        List<OrderView> items = jdbc.sql(base + " ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset").params(p)
                .param("limit", size).param("offset", (long) page * size).query(OrderView.class).list();
        return new PageResult<>(items, page, size, total);
    }

    /** Approved order documents (with prices): the owner's all, a retailer's own, and none when prices are hidden. */
    public List<OrderView> proformas(){
        if (!access.seesPrices()) return List.of();
        return jdbc.sql(OrderService.SELECT+" WHERE o.customer_id=:c AND o.submitted_at IS NOT NULL AND (o.status IN (:approved) OR (o.status = 'CANCELLED' AND EXISTS (SELECT 1 FROM sales.order_events e WHERE e.order_id = o.id AND e.kind = 'APPROVED'))) AND (NOT :retailer OR o.created_by=:me) ORDER BY o.submitted_at DESC, o.id DESC LIMIT 200")
            .param("approved", OrderService.INVOICED).param("c",access.portalCustomer()).param("retailer",access.isRetailer()).param("me",access.user().id()).query(OrderView.class).list();
    }

    /** Approval of the current order is required before a distributor can download its pro-forma. */
    public void requireApprovedDocument(OrderDetail detail) {
        OrderView order = detail.order();
        if (!OrderService.INVOICED.contains(order.status()) && !("CANCELLED".equals(order.status())
                && detail.events().stream().anyMatch(e -> "APPROVED".equals(e.kind())))) {
            throw new com.pms.finance.platform.error.BusinessRuleException("NOT_APPROVED",
                    "The pro-forma is available once the sales manager approves your order.");
        }
    }

    /** A tax invoice issued for one of the orders in {@link #proformas()}. */
    public record ProformaInvoice(UUID orderId, UUID invoiceId, String invoiceNo, LocalDate invoiceDate) {
    }

    /** The tax invoices issued so far for the same orders as {@link #proformas()}: once one exists, it replaces the pro-forma. */
    public List<ProformaInvoice> proformaInvoices() {
        if (!access.seesPrices()) return List.of();
        return jdbc.sql("""
                WITH o AS (SELECT id, order_no, customer_id FROM sales.orders
                           WHERE customer_id = :c AND submitted_at IS NOT NULL AND (status IN (:approved) OR (status = 'CANCELLED' AND EXISTS (SELECT 1 FROM sales.order_events e WHERE e.order_id = sales.orders.id AND e.kind = 'APPROVED'))) AND (NOT :retailer OR created_by = :me)
                           ORDER BY submitted_at DESC, id DESC LIMIT 200)
                SELECT o.id AS order_id, i.id AS invoice_id, i.invoice_no, i.invoice_date
                FROM o JOIN billing.invoices i ON i.order_ref = o.order_no AND i.customer_id = o.customer_id
                WHERE i.kind = 'INVOICE' AND i.invoice_no IS NOT NULL AND i.status IN ('ISSUED', 'PART_PAID', 'PAID', 'CREDITED', 'WRITTEN_OFF')
                ORDER BY i.invoice_date, i.invoice_no
                """).param("approved", OrderService.INVOICED).param("c", access.portalCustomer()).param("retailer", access.isRetailer()).param("me", access.user().id())
                .query(ProformaInvoice.class).list();
    }

    /* ================================================================ one order */

    private static final Set<String> ISSUED_INVOICES = Set.of("ISSUED", "PART_PAID", "PAID", "CREDITED", "WRITTEN_OFF");

    /** What has been sold of the order so far: only its invoiced trucks count. */
    private Sales.SoldSoFar sold(OrderView o, List<SlipView> slips, List<Map<String, Object>> invoices) {
        List<SlipView> open = slips.stream().filter(s -> !"CANCELLED".equals(s.status())).toList();
        int trucks = Math.max(open.size(), open.isEmpty() ? o.trucks() : 0);
        int invoicedTrucks = (int) open.stream().filter(s -> s.invoiceId() != null).count();
        BigDecimal invoiced = invoices.stream().filter(i -> "INVOICE".equals(i.get("kind")) && ISSUED_INVOICES.contains(String.valueOf(i.get("status"))))
                .map(i -> (BigDecimal) i.get("total")).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = "CREDIT".equals(o.paymentMethod()) ? null : orders.funded(o.id());
        BigDecimal held = null, returned = null;
        if (paid != null) {
            // Paid but not yet invoiced: still held for the trucks to come, or (a cancelled truck, a missed deadline) back in the wallet.
            BigDecimal rest = paid.subtract(invoiced).max(BigDecimal.ZERO);
            BigDecimal reserved = orders.held(o);
            held = reserved == null ? (invoicedTrucks >= trucks ? BigDecimal.ZERO : rest) : reserved.min(rest);
            returned = reserved == null ? null : rest.subtract(held);
        }
        return new Sales.SoldSoFar(trucks, invoicedTrucks, invoiced, o.total(), paid, held, returned);
    }

    public OrderDetail detail(UUID id) {
        OrderView o = orders.get(id);
        if (access.isPortal()) {
            access.requirePortalOrder(id, o.customerId(), o.status(), o.createdBy());
        } else {
            access.requireSent(o);
            access.requireCustomer(o.customerId());
        }
        List<LineView> lines = orders.lines(id);
        List<SlipView> slips = loading.forOrder(id);
        List<EventView> events = jdbc.sql("""
                SELECT id, at, actor_name, kind, from_status, to_status, note FROM sales.order_events
                WHERE order_id = :o AND (:portal OR kind NOT IN (:hidden)) ORDER BY id
                """).param("o", id).param("portal", access.isPortal()).param("hidden", Sales.DISTRIBUTOR_ONLY_EVENTS)
                .query(EventView.class).list();
        List<Check> checks = !access.isPortal() && Set.of("SUBMITTED", "CREDIT_HOLD").contains(o.status()) ? checks(o) : List.of();
        List<Map<String, Object>> invoices = billing.invoicesForOrder(o.orderNo()).stream().map(i -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i.id());
            m.put("invoiceNo", i.invoiceNo());
            m.put("kind", i.kind());
            m.put("invoiceDate", i.invoiceDate());
            m.put("dueDate", i.dueDate());
            m.put("total", i.total());
            m.put("balance", i.balance());
            m.put("status", i.status());
            m.put("documentId", i.documentId());
            return m;
        }).toList();
        return new OrderDetail(o, lines, slips, events, checks, invoices, claims(id), notices(id), actions(o, slips), truckPlans.get(id),
                settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH), orders.paymentAmount(id), changes.of(id).orElse(null),
                loadDays.get(id), loadDays.spread(), loadSites.get(id), Math.max(1, settings.integer(SettingKey.SALES_DELIVERY_AUTO_INVOICE_HOURS)),
                sold(o, slips, invoices));
    }

    List<ClaimView> claims(UUID orderId) {
        return jdbc.sql(CLAIM_SELECT + " WHERE k.order_id = :o ORDER BY k.created_at DESC, k.id DESC").param("o", orderId).query(ClaimView.class).list();
    }

    static final String CLAIM_SELECT = """
            SELECT k.id, k.claim_no, k.order_id, o.order_no, k.slip_id, l.slip_no, k.kind, k.quantity, k.description, k.status,
                   k.resolution, k.raised_name, k.decided_name, k.decided_at, k.created_at, c.name AS customer_name,
                   (SELECT count(*) FROM sales.claim_photos p WHERE p.claim_id = k.id)::int AS photos
            FROM sales.claims k JOIN sales.orders o ON o.id = k.order_id JOIN customers.customers c ON c.id = o.customer_id
            LEFT JOIN sales.loading_slips l ON l.id = k.slip_id
            """;

    private List<NoticeView> notices(UUID orderId) {
        return jdbc.sql("""
                SELECT n.id,n.amount,n.method,n.reference,n.paid_on,CASE WHEN r.status='REVERSED' THEN 'REVERSED' ELSE n.status END AS status,n.raised_name,EXISTS (SELECT 1 FROM sales.payment_notice_files f WHERE f.notice_id=n.id) AS has_slip,n.created_at,
                       n.receipt_id,r.receipt_no,n.verified_amount,n.check_note
                FROM sales.payment_notices n LEFT JOIN receivables.receipts r ON r.id=n.receipt_id WHERE n.order_id = :o ORDER BY n.created_at DESC, n.id DESC
                """).param("o", orderId).query(NoticeView.class).list();
    }

    /** What the person looking may do with this order now (the API checks again when they do it). */
    Actions actions(OrderView o, List<SlipView> slips) {
        String s = o.status();
        boolean started = slips.stream().anyMatch(x -> !Set.of("ISSUED", "CANCELLED").contains(x.status()));
        boolean openSlips = slips.stream().anyMatch(x -> "ISSUED".equals(x.status()));
        if (access.isPortal()) {
            String a = access.portalAccess();
            boolean orders = SalesAccess.ORDERING.contains(a);
            boolean pays = SalesAccess.PAYING.contains(a);
            boolean pending = "PENDING".equals(o.reviewStatus()) && Set.of("DRAFT", "RETURNED").contains(s);
            // A retailer changes only what the distributor hasn't approved yet.
            boolean retailerLocked = access.isRetailer() && !Set.of("DRAFT", "RETURNED").contains(s);
            return new Actions(
                    // Approved and paid: the distributor changes only trucks and days (assignTrucks), not what was ordered.
                    orders && EDITABLE.contains(s) && !started && !retailerLocked && !(OrderService.PAID_AND_APPROVED.contains(s) && o.fullyPaidAt() != null),
                    orders && Set.of("DRAFT", "RETURNED").contains(s) && !(pending && access.isRetailer()),
                    false,
                    orders && CANCELLABLE.contains(s) && !started,
                    "CREDIT_HOLD".equals(s),
                    "DISPATCHED".equals(s),
                    orders && Set.of("DISPATCHED", "DELIVERED").contains(s),
                    orders && !"COMPANY".equals(o.transportSource()) && Set.of("CONFIRMED", "LOADING").contains(s) && openSlips,
                    false,
                    pays && OrderService.PAYABLE.contains(s) && Set.of("BANK_TRANSFER","MOMO","WALLET").contains(o.paymentMethod()) && this.orders.paymentAmount(o.id()).signum() > 0,
                    false,
                    pays && "CREDIT_HOLD".equals(s) && walletPays(o));
        }
        boolean staff = access.isOfficer() || access.canDecide();
        boolean decider = access.canDecide();
        boolean own = access.user().id().equals(o.createdBy());
        return new Actions(
                staff && EDITABLE.contains(s) && !started,
                staff && Set.of("DRAFT", "RETURNED").contains(s),
                decider && "SUBMITTED".equals(s) && !own,
                staff && (CANCELLABLE.contains(s) || "LOADING".equals(s)) && !started,
                staff && "CREDIT_HOLD".equals(s),
                false,
                false,
                false, // distributors name their own trucks
                decider && Set.of("CONFIRMED", "CREDIT_HOLD").contains(s),
                false,
                // Sales sends nothing for loading and marks nothing loaded: a paid and approved order goes to the plant by itself,
                // the warehouse marks each truck loaded, and the gate (or the exit weighbridge) dispatches and bills it.
                decider && "CREDIT".equals(o.paymentMethod()) && "CREDIT_HOLD".equals(s) && !orders.overrideAsked(o.id()),
                false);
    }

    /**
     * Can the distributor's wallet pay toward this held order now? Any free money pays toward an order that is paid
     * upfront; an order on credit moves to the wallet only when the wallet pays all of it.
     */
    private boolean walletPays(OrderView o) {
        java.math.BigDecimal free = receipts.depositBalance(o.customerId()).subtract(credit.reservedDeposits(o.customerId()));
        if (free.signum() <= 0) {
            return false;
        }
        return !"CREDIT".equals(o.paymentMethod()) || free.compareTo(o.total()) >= 0;
    }

    /* ================================================================ the approval queue */

    public List<QueueItem> queue() {
        if (!access.canDecide()) {
            return List.of();
        }
        int hours = settings.integer(SettingKey.SALES_APPROVAL_HOURS);
        List<OrderView> waiting = jdbc.sql(OrderService.SELECT + " WHERE o.status = 'SUBMITTED' ORDER BY o.submitted_at DESC, o.id DESC")
                .query(OrderView.class).list();
        List<QueueItem> out = new ArrayList<>();
        for (OrderView o : waiting) {
            List<Check> checks = checks(o);
            long waited = o.submittedAt() == null ? 0 : Duration.between(o.submittedAt(), clock.now()).toMinutes();
            // Changed after the manager approved it: they look at the changes and decide it on its own, never in a batch.
            OrderChanges.Amendment amended = changes.of(o.id()).orElse(null);
            boolean clear = amended == null && checks.stream().allMatch(c -> "ok".equals(c.level()));
            List<Map<String, Object>> lines = orders.lines(o.id()).stream().map(l -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("sku", l.sku());
                m.put("description", l.description());
                m.put("quantity", l.quantity());
                m.put("uom", l.uom());
                m.put("kind", l.kind());
                m.put("net", l.net());
                return m;
            }).toList();
            out.add(new QueueItem(o, lines, checks, waited, waited > hours * 60L, clear,
                    access.user().id().equals(o.createdBy()), amended));
        }
        return out;
    }

    /** The facts the sales manager weighs before approving: money, history, plant capacity and price. */
    List<Check> checks(OrderView o) {
        List<Check> out = new ArrayList<>();
        Position p = credit.position(o.customerId());
        BigDecimal need = o.total();
        if (!p.active()) {
            out.add(new Check("account", "stop", "Account not active."));
        }
        if (p.onHold()) {
            // An automatic hold for overdue invoices stops credit only: an order paid in full still goes ahead.
            boolean stops = p.stopsPaidOrders() || "CREDIT".equals(o.paymentMethod());
            String why = p.stopsPaidOrders() ? "Finance put this account on hold." : "On credit hold: an invoice is overdue.";
            out.add(new Check("hold", stops ? "stop" : "warn", stops ? why : why + " Paid in full, this order still goes ahead."));
        }
        if ("CREDIT".equals(o.paymentMethod())) {
            if ("CREDIT_HOLD".equals(o.status()) || p.available().compareTo(need) < 0) {
                BigDecimal shortBy = need.subtract(p.available()).max(BigDecimal.ZERO);
                out.add(new Check("cover", "warn", "GHS " + SalesNotices.money(shortBy) + " over the credit limit. Waits for payment or an override."));
            } else {
                out.add(new Check("cover", "ok", "Within credit: GHS " + SalesNotices.money(p.available()) + " available."));
            }
        } else {
            BigDecimal own=o.reservationId()==null?BigDecimal.ZERO:jdbc.sql("SELECT coalesce(sum(remaining),0) FROM creditcontrol.reservations WHERE id=:id AND status='ACTIVE' AND expires_at>now()").param("id",o.reservationId()).query(BigDecimal.class).single();
            BigDecimal available=receipts.depositBalance(o.customerId()).subtract(credit.reservedDeposits(o.customerId())).add(own);
            // What the cashier has done with the payments reported for this order, so the manager sees it on the card.
            Map<String, Object> paid = jdbc.sql("""
                    SELECT coalesce(sum(n.verified_amount) FILTER (WHERE n.status = 'CONFIRMED' AND r.status = 'POSTED'), 0) AS verified,
                           coalesce(sum(n.amount) FILTER (WHERE n.status = 'NEW'), 0) AS waiting
                    FROM sales.payment_notices n LEFT JOIN receivables.receipts r ON r.id = n.receipt_id WHERE n.order_id = :o
                    """).param("o", o.id()).query().singleRow();
            BigDecimal verified = (BigDecimal) paid.get("verified"), waiting = (BigDecimal) paid.get("waiting");
            String cashier = verified.signum() > 0 ? "GHS " + SalesNotices.money(verified) + " verified. " : "";
            if (available.compareTo(need) < 0 && "SUBMITTED".equals(o.status()) && verified.signum() == 0 && waiting.signum() == 0) {
                // Approval comes first: the money is asked for afterwards, so an unpaid order is expected here.
                out.add(new Check("cover", "ok", "Paid after approval: GHS " + SalesNotices.money(need.subtract(available).max(BigDecimal.ZERO)) + " to pay"
                        + (available.signum() > 0 ? " (GHS " + SalesNotices.money(available) + " on account)." : ".")));
            } else if (available.compareTo(need) < 0) {
                out.add(new Check("cover", "warn", cashier + "GHS " + SalesNotices.money(need.subtract(available).max(BigDecimal.ZERO)) + " still to pay before loading."
                        + (waiting.signum() > 0 ? " GHS " + SalesNotices.money(waiting) + " with the cashier." : "")));
            } else {
                out.add(new Check("cover", "ok", verified.signum() > 0 ? "Paid in full." : "Covered by GHS " + SalesNotices.money(available) + " on account."));
            }
        }
        if (p.overdue().signum() > 0) {
            out.add(new Check("overdue", p.oldestOverdueDays() > 30 ? "stop" : "warn", "GHS " + SalesNotices.money(p.overdue())
                    + " overdue (oldest " + p.oldestOverdueDays() + (p.oldestOverdueDays() == 1 ? " day)." : " days).")));
        }
        Map<String, Object> history = jdbc.sql("""
                SELECT count(*) AS n, coalesce(avg(tonnes), 0) AS avg_t FROM sales.orders
                WHERE customer_id = :c AND id <> :o AND status IN (:sold) AND created_at >= now() - interval '180 days'
                """).param("c", o.customerId()).param("o", o.id()).param("sold", Sales.SOLD).query().singleRow();
        long n = ((Number) history.get("n")).longValue();
        BigDecimal avg = new BigDecimal(history.get("avg_t").toString()).setScale(1, RoundingMode.HALF_UP);
        if (n == 0) {
            out.add(new Check("size", "warn", "First order in six months."));
        } else if (avg.signum() > 0 && o.tonnes().compareTo(avg.multiply(new BigDecimal("2"))) > 0) {
            out.add(new Check("size", "warn", o.tonnes().divide(avg, 1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    + "× their usual " + Amounts.quantityText(avg) + " t."));
        } else {
            out.add(new Check("size", "ok", "Usual size (" + Amounts.quantityText(avg) + " t average)."));
        }
        LocalDate day = o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate();
        if (day.isBefore(clock.today())) {
            out.add(new Check("date", "stop", DAY.format(day) + " has passed. Pick a new date."));
        } else {
            int capacity = capacity();
            int booked = trucksOn(day, o.id());
            String text = DAY.format(day) + ": " + booked + " of " + capacity + " truck slots booked, this adds " + o.trucks() + ".";
            out.add(new Check("capacity", booked + o.trucks() > capacity ? "warn" : "ok",
                    booked + o.trucks() > capacity ? DAY.format(day) + " is full (" + booked + " of " + capacity + " slots). Pick another date." : text));
        }
        if (o.priceValidUntil() != null) {
            if (o.priceValidUntil().isBefore(clock.today())) {
                out.add(new Check("price", "warn", "Held until " + DAY.format(o.priceValidUntil()) + ". Approving uses today's prices."));
            } else {
                out.add(new Check("price", "ok", "Held until " + DAY.format(o.priceValidUntil()) + "."));
            }
        }
        out.addAll(stock.checks(o, orders.lines(o.id())));
        return out;
    }

    /** Finished cement for sales staff: in store, set aside for paid orders, free, and wanted by orders not paid yet. */
    public List<StockPosition.Line> stock() {
        return stock.all();
    }

    int capacity() {
        return settings.integer(SettingKey.SALES_LOADING_POINTS) * settings.integer(SettingKey.SALES_TRUCKS_PER_POINT);
    }

    /** Trucks already booked to load on a day (confirmed or approved orders), leaving one order out. */
    int trucksOn(LocalDate day, UUID except) {
        // Each truck counts on its own day: slips once they exist, the planned days before.
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                        WHERE coalesce(l.collect_on, o.scheduled_date) = :d AND l.status <> 'CANCELLED'
                          AND o.status IN ('CONFIRMED','LOADING') AND o.id <> :o)
                     + (SELECT count(*) FROM sales.order_load_days d JOIN sales.orders o ON o.id = d.order_id
                        WHERE d.collect_on = :d AND o.status IN ('APPROVED','CREDIT_HOLD') AND o.id <> :o
                          AND NOT EXISTS (SELECT 1 FROM sales.loading_slips l WHERE l.order_id = o.id AND l.status <> 'CANCELLED'))
                """).param("d", day).param("o", except == null ? UUID.randomUUID() : except).query(Integer.class).single();
    }

    /** Small numbers for the navigation badges. */
    /** Orders by status for the orders page's figure cards, scoped like the list (an officer sees their own distributors). */
    public Map<String, Object> statusSummary(String scope) {
        boolean mine = "MINE".equalsIgnoreCase(scope) || (!access.isManager() && !access.canDecide() && access.isOfficer());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byStatus", jdbc.sql("""
                SELECT o.status, count(*) AS orders, coalesce(sum(o.tonnes), 0) AS tonnes, coalesce(sum(o.total), 0) AS value
                FROM sales.orders o LEFT JOIN sales.assignments a ON a.customer_id = o.customer_id
                WHERE (NOT :mine OR a.officer_id = :me) AND o.status NOT IN ('DRAFT')
                GROUP BY o.status
                """).param("mine", mine).param("me", access.user().id()).query().listOfRows());
        out.put("deliveredThisMonth", jdbc.sql("""
                SELECT count(*) AS orders, coalesce(sum(o.tonnes), 0) AS tonnes, coalesce(sum(o.total), 0) AS value
                FROM sales.orders o LEFT JOIN sales.assignments a ON a.customer_id = o.customer_id
                WHERE (NOT :mine OR a.officer_id = :me) AND o.status IN ('DELIVERED','CLOSED')
                  AND coalesce(o.delivered_at, o.updated_at) >= date_trunc('month', CAST(:today AS date))
                """).param("mine", mine).param("me", access.user().id()).param("today", clock.today()).query().singleRow());
        return out;
    }

    public Map<String, Object> counts() {
        boolean decider = access.canDecide();
        Map<String, Object> m = new LinkedHashMap<>(jdbc.sql("""
                SELECT (SELECT count(*) FROM sales.orders WHERE status = 'SUBMITTED') AS waiting,
                       (SELECT count(*) FROM sales.loading_slips WHERE status = 'HELD') AS held,
                       (SELECT count(*) FROM sales.claims WHERE status = 'OPEN') AS claims,
                       (SELECT count(*) FROM sales.applications WHERE status = 'SUBMITTED') AS applications,
                       (SELECT count(*) FROM sales.payment_notices WHERE status = 'NEW') AS notices
                """).query().singleRow());
        if (!decider) {
            m.put("waiting", 0);
            m.put("applications", 0);
        }
        return m;
    }

    /* ================================================================ the portal home */

    public Map<String, Object> portalHome() {
        UUID c = access.portalCustomer();
        Map<String, Object> out = new LinkedHashMap<>();
        if (access.isRetailer()) {
            // Retailers have their own home (/retailer/home); the portal shell still asks this for its badges.
            out.put("access", access.portalAccess());
            out.put("retailer", true);
            out.put("teamMember", true);
            out.put("position", null);
            out.put("pricesVisible", access.seesPrices());
            out.put("distributor", jdbc.sql("SELECT name FROM customers.customers WHERE id = :c").param("c", c).query(String.class).single());
            out.put("counts", jdbc.sql("""
                    SELECT count(*) FILTER (WHERE status = 'WAITING') AS waiting,
                           count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                           count(*) FILTER (WHERE status = 'DECLINED' AND decided_at >= now() - interval '7 days') AS declined
                    FROM sales.retailer_orders WHERE customer_id = :c AND retailer_id = :u
                    """).param("c", c).param("u", access.user().id()).query().singleRow());
            return out;
        }
        out.put("retailer", false);
        // Retailers' orders from the distributor's own stock: waiting for them, and approved but not yet handed over.
        Map<String, Object> retail = jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'WAITING') AS waiting, count(*) FILTER (WHERE status = 'APPROVED') AS approved
                FROM sales.retailer_orders WHERE customer_id = :c
                """).param("c", c).query().singleRow();
        out.put("approvals", retail.get("waiting"));
        out.put("toHandOver", retail.get("approved"));
        out.put("stockLow", "OWNER".equals(access.portalAccess()) ? distributorStock.lowCount(c) : 0L);
        Position p = credit.position(c);
        out.put("position", p);
        out.put("access", access.portalAccess());
        out.put("teamMember", jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE customer_id=:c AND user_id=:u AND active AND access <> 'OWNER'")
                .param("c",c).param("u",access.user().id()).query(Long.class).single()>0);
        out.put("counts", jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'SUBMITTED') AS waiting,
                       count(*) FILTER (WHERE status = 'RETURNED') AS returned,
                       count(*) FILTER (WHERE status = 'CREDIT_HOLD') AS payment_needed,
                       count(*) FILTER (WHERE status IN ('CONFIRMED','LOADING')) AS confirmed,
                       count(*) FILTER (WHERE status = 'DISPATCHED') AS on_the_way,
                       count(*) FILTER (WHERE status = 'DRAFT') AS drafts
                FROM sales.orders WHERE customer_id = :c
                """).param("c", c).query().singleRow());
        out.put("needsYou", jdbc.sql(OrderService.SELECT + """
                 WHERE o.customer_id = :c AND (o.status IN ('RETURNED','CREDIT_HOLD','DISPATCHED')
                   OR (o.status IN ('CONFIRMED','LOADING') AND EXISTS (SELECT 1 FROM sales.loading_slips l
                        WHERE l.order_id = o.id AND l.status = 'ISSUED' AND l.vehicle_reg IS NULL)))
                 ORDER BY o.updated_at DESC LIMIT 8""").param("c", c).query(OrderView.class).list());
        out.put("upcoming", jdbc.sql(OrderService.SELECT + """
                 WHERE o.customer_id = :c AND o.status IN ('SUBMITTED','APPROVED','CREDIT_HOLD','CONFIRMED','LOADING')
                 ORDER BY coalesce(o.scheduled_date, o.requested_date) LIMIT 6""").param("c", c).query(OrderView.class).list());
        out.put("recent", jdbc.sql(OrderService.SELECT + " WHERE o.customer_id = :c AND o.status <> 'DRAFT' ORDER BY o.created_at DESC, o.id DESC LIMIT 6")
                .param("c", c).query(OrderView.class).list());
        LocalDate month = clock.today().withDayOfMonth(1);
        // Bought means invoiced: a truck counts once it has left the gate (or its Golden Cement delivery is confirmed).
        out.put("month", jdbc.sql("""
                SELECT coalesce(sum((SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l WHERE l.invoice_id = i.id AND l.sku NOT LIKE 'SVC-%')), 0) AS tonnes,
                       coalesce(sum(i.total), 0) AS value, count(DISTINCT i.order_ref) AS orders
                FROM billing.invoices i WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                  AND i.invoice_date >= :m AND i.invoice_date < :end
                """).param("c", c).param("invoiced", SalesDashboards.INVOICED).param("m", month).param("end", month.plusMonths(1)).query().singleRow());
        out.put("monthly", jdbc.sql("""
                SELECT to_char(date_trunc('month', i.invoice_date), 'YYYY-MM') AS month,
                       sum((SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l WHERE l.invoice_id = i.id AND l.sku NOT LIKE 'SVC-%')) AS tonnes,
                       sum(i.total) AS value
                FROM billing.invoices i WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                  AND i.invoice_date >= :since AND i.invoice_date < :end
                GROUP BY 1 ORDER BY 1
                """).param("c", c).param("invoiced", SalesDashboards.INVOICED).param("since", month.minusMonths(5)).param("end", month.plusMonths(1)).query().listOfRows());
        // The last order, to order the same again in one step.
        out.put("lastOrder", jdbc.sql("""
                SELECT o.id, o.order_no, o.collection, o.site_id FROM sales.orders o
                WHERE o.customer_id = :c AND o.status IN (:sold) ORDER BY o.created_at DESC, o.id DESC LIMIT 1
                """).param("c", c).param("sold", Sales.SOLD).query().listOfRows().stream().findFirst().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("lines", jdbc.sql("SELECT sku, description, quantity, uom FROM sales.order_lines WHERE order_id = :o AND kind = 'PRODUCT' ORDER BY line_no")
                    .param("o", r.get("id")).query().listOfRows());
            return m;
        }).orElse(null));
        out.put("officer", jdbc.sql("SELECT officer_id, officer_name, territory FROM sales.assignments WHERE customer_id = :c")
                .param("c", c).query().listOfRows().stream().findFirst().orElse(null));
        return out;
    }

    /** Free truck slots for the next days, so a distributor can pick a date that is open. */
    public List<Map<String, Object>> availability(int days) {
        int capacity = capacity();
        List<Map<String, Object>> out = new ArrayList<>();
        LocalDate d = clock.today();
        for (int i = 0; i < Math.min(days, 60); i++, d = d.plusDays(1)) {
            int booked = trucksOn(d, null);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d);
            m.put("booked", booked);
            m.put("capacity", capacity);
            m.put("level", booked >= capacity ? "full" : booked >= capacity * 0.8 ? "busy" : "open");
            out.add(m);
        }
        return out;
    }

    public record QueueItem(OrderView order, List<Map<String, Object>> lines, List<Check> checks, long waitingMinutes, boolean late,
                            boolean clear, boolean ownOrder, OrderChanges.Amendment amendment) {
    }
}
