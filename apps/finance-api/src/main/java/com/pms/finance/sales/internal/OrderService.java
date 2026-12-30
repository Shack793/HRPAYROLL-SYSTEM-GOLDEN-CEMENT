package com.pms.finance.sales.internal;

import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.creditcontrol.CreditControlApi.CreditDecision;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Product;
import com.pms.finance.pricing.PricingApi.Quote;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.sales.SalesEvents;
import com.pms.finance.sales.internal.Sales.CatalogItem;
import com.pms.finance.sales.internal.Sales.DecisionInput;
import com.pms.finance.sales.internal.Sales.LineInput;
import com.pms.finance.sales.internal.Sales.OrderInput;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.Priced;
import com.pms.finance.sales.internal.Sales.PricedLine;
import com.pms.finance.sales.internal.Sales.TruckAssignment;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order lifecycle. Every change goes through {@link #move}, which checks the step is allowed,
 * writes the timeline and audit trail, and tells the people and modules that care.
 */
@Service
@Transactional
public class OrderService {

    static final String SELECT = """
            SELECT o.id, o.order_no, o.customer_id, c.name AS customer_name, c.code AS customer_code, c.account_type,
                   o.channel, o.status, o.collection, o.site_id, s.name AS site_name, s.address AS site_address,
                   o.requested_date, o.scheduled_date, o.loading_point, o.payment_method, o.price_fixed_at, o.price_valid_until,
                   o.net, o.tax, o.total, o.tonnes, o.trucks, o.notes, o.decision_note, o.created_by, o.created_name,
                   o.submitted_at, o.decided_by, o.decided_name, o.decided_at, o.reservation_id, o.credit_reasons,
                   o.credit_message, o.proforma_doc_id, o.delivered_at, a.officer_id, a.officer_name, o.version,
                   o.created_at, o.updated_at, o.fully_paid_at, o.pickup_deadline, o.pickup_expired_at,
                   o.review_status, o.review_requested_at, o.reviewed_name, o.reviewed_at, o.review_note, o.transport_source
            FROM sales.orders o
            JOIN customers.customers c ON c.id = o.customer_id
            LEFT JOIN sales.delivery_sites s ON s.id = o.site_id
            LEFT JOIN sales.assignments a ON a.customer_id = o.customer_id
            """;

    private static final Set<String> EDITABLE = Set.of("DRAFT", "SUBMITTED", "RETURNED", "CREDIT_HOLD", "CONFIRMED");
    /** Approved and paid (or cleared on credit): the distributor changes only its trucks and their days. */
    static final Set<String> PAID_AND_APPROVED = Set.of("CONFIRMED", "LOADING");
    private static final Set<String> CANCELLABLE = Set.of("DRAFT", "SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING");
    /** The sales manager approves first; only then is the order's invoice paid and reported to the cashier. */
    static final Set<String> PAYABLE = Set.of("APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING");
    /** Approved orders: the distributor pays against their pro-forma; the invoice comes as each truck leaves. */
    static final Set<String> INVOICED = Set.of("APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final OrderTruckPlans truckPlans;
    private final CustomersApi customers;
    private final PricingApi pricing;
    private final CreditControlApi credit;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;
    private final SalesNotices notices;
    private final Json json;
    private final org.springframework.beans.factory.ObjectProvider<SalesDocuments> documents;
    private final com.pms.finance.receivables.ReceivablesApi receipts;
    private final StockPosition stock;
    private final DistributorStock distributorStock;
    private final OrderChanges changes;
    private final WalletConfirmation confirmation;
    private final org.springframework.beans.factory.ObjectProvider<SpecialPrices> specialPrices;
    private final TruckLoads truckLoads;
    private final OrderLoadDays loadDays;
    private final OrderLoadSites loadSites;

    public OrderService(JdbcClient jdbc, SalesAccess access, CustomersApi customers, PricingApi pricing, CreditControlApi credit,
                        NumberSeries numbers, AuditService audit, SettingsService settings, FinanceClock clock,
                        ApplicationEventPublisher events, SalesNotices notices, Json json, org.springframework.beans.factory.ObjectProvider<SalesDocuments> documents, com.pms.finance.receivables.ReceivablesApi receipts,OrderTruckPlans truckPlans,
                        StockPosition stock, DistributorStock distributorStock, OrderChanges changes, WalletConfirmation confirmation,
                        org.springframework.beans.factory.ObjectProvider<SpecialPrices> specialPrices, TruckLoads truckLoads, OrderLoadDays loadDays,
                        OrderLoadSites loadSites) {
        this.jdbc = jdbc;
        this.loadDays = loadDays;
        this.loadSites = loadSites;
        this.truckLoads = truckLoads;
        this.specialPrices = specialPrices;
        this.confirmation = confirmation;
        this.changes = changes;
        this.access = access;
        this.customers = customers;
        this.pricing = pricing;
        this.credit = credit;
        this.numbers = numbers;
        this.audit = audit;
        this.settings = settings;
        this.clock = clock;
        this.events = events;
        this.notices = notices;
        this.json = json;
        this.documents = documents;
        this.receipts=receipts;
        this.truckPlans=truckPlans;
        this.stock = stock;
        this.distributorStock = distributorStock;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public OrderView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = :id").param("id", id).query(OrderView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Order", id));
    }

    @Transactional(readOnly = true)
    public Optional<OrderView> byNumber(String orderNo) {
        return jdbc.sql(SELECT + " WHERE o.order_no = :n").param("n", orderNo).query(OrderView.class).optional();
    }

    /** What a distributor can order, at their own prices. */
    @Transactional(readOnly = true)
    public List<CatalogItem> catalog(UUID customerId) {
        LocalDate today = clock.today();
        List<CatalogItem> out = new ArrayList<>();
        Map<String, String> inStock = stock.availability();
        for (Product p : pricing.products()) {
            if (!p.active() || !orderable(p)) {
                continue;
            }
            boolean bulk = "CEMENT_BULK".equals(p.category());
            // Priced at the least one truck carries, the smallest order there is: a price list's break for a truckload
            // (e.g. 80.00 a bag, 78.50 from 800 bags) then shows the price the order will actually get.
            pricing.tryQuote(customerId, p.sku(), p.baseUom(), truckLoads.leastPerTruck(bulk), today).ifPresent(q -> {
                BigDecimal rate = pricing.tax(q.taxCode(), new BigDecimal("100.00")).totalTax().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);
                out.add(new CatalogItem(p.sku(), p.name(), p.category(), p.baseUom(), p.kgPerUnit(), q.unitPrice(), q.taxCode(), rate,
                        perTruck(p), q.priceListCode(), inStock.get(p.sku()), truckLoads.leastPerTruck(bulk), bulk ? truckLoads.rules().tankers() : null));
            });
        }
        return out;
    }

    static boolean orderable(Product p) {
        return "CEMENT_BAGGED".equals(p.category()) || "CEMENT_BULK".equals(p.category());
    }

    /** The most a truck carries: bags for bagged cement, tonnes for the largest bulk tanker. */
    BigDecimal perTruck(Product p) {
        return truckLoads.perTruck("CEMENT_BULK".equals(p.category()));
    }

    /** Prices an order without saving it: what the order screen shows while the distributor builds it. */
    @Transactional(readOnly = true)
    public Priced quote(OrderInput in) {
        UUID customerId = access.isPortal() ? access.portalCustomer() : Objects.requireNonNull(in.customerId(), "customerId");
        access.requireCustomer(customerId);
        return price(customers.get(customerId), in, false);
    }

    /* ================================================================ creating and changing */

    public OrderView create(OrderInput in) {
        in = in == null ? null : in.withFirstDay();
        CurrentUser u = access.user();
        UUID customerId;
        String channel;
        if (access.isPortal()) {
            access.requirePortal(SalesAccess.ORDERING, "place orders");
            requireNotRetailer();
            customerId = access.portalCustomer();
            channel = "PORTAL";
        } else {
            if (!access.isOfficer()) {
                throw new BusinessRuleException("FORBIDDEN", "Only sales staff and distributors place orders.");
            }
            customerId = Objects.requireNonNull(in.customerId(), "Choose the distributor.");
            access.requireCustomer(customerId);
            channel = "OFFICER";
        }
        CustomerView c = customers.get(customerId);
        Priced p = price(c, in, false);
        String transport = transportSource(in, "OWN");
        String pay = paymentMethod(c, in.paymentMethod());
        if (Boolean.TRUE.equals(in.submit()) && WalletConfirmation.drawsOnWallet(pay)) {
            confirmation.require("send this order"); // before anything is written, so the same request can simply be sent again
        }
        UUID id = Ids.newId();
        String no = numbers.next("SO", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO sales.orders (id, order_no, customer_id, channel, status, collection, site_id, requested_date,
                    payment_method, net, tax, total, tonnes, trucks, notes, created_by, created_name, transport_source)
                VALUES (:id, :no, :c, :ch, 'DRAFT', :col, :site, :req, :pay, :net, :tax, :total, :t, :trucks, :notes, :by, :name, :transport)
                """).param("id", id).param("no", no).param("c", customerId).param("ch", channel).param("col", collection(in))
                .param("site", in.siteId()).param("req", in.requestedDate()).param("pay", pay)
                .param("net", p.net()).param("tax", p.tax()).param("total", p.total()).param("t", p.tonnes()).param("trucks", p.trucks())
                .param("transport", transport).param("notes", trim(in.notes())).param("by", u.id()).param("name", u.label()).update();
        writeLines(id, p);
        truckPlans.save(id,customerId,"COMPANY".equals(transport) ? List.of() : plannedFor(in),p.lines());
        loadDays.save(id, loadDays.resolve(in.loadDays(), OrderLoadDays.countsOfPriced(p.lines()), in.requestedDate()));
        saveSites(id, in, p);
        event(id, "CREATED", null, "DRAFT", null, Map.of("total", p.total(), "channel", channel));
        audit.record("order.created", "order", id, null, Map.of("orderNo", no, "customer", c.code(), "total", p.total()));
        OrderView o = get(id);
        return Boolean.TRUE.equals(in.submit()) ? submit(id) : o;
    }

    public OrderView update(UUID id, OrderInput in) {
        in = in == null ? null : in.withFirstDay();
        OrderView o = lock(id);
        guardEditor(o);
        requireNotRetailer();
        if (access.isPortal() && PAID_AND_APPROVED.contains(o.status()) && o.fullyPaidAt() != null) {
            throw new BusinessRuleException("PAID_ORDER", "This order is approved and paid: you can change only its trucks and pickup days.");
        }
        if (!EDITABLE.contains(o.status())) {
            throw new BusinessRuleException("NOT_EDITABLE", "This order can't be changed now: it is " + label(o.status()) + ".");
        }
        if ("CONFIRMED".equals(o.status()) && slipsBeyond(id, "ISSUED") > 0) {
            throw new BusinessRuleException("LOADING_STARTED", "A truck for this order is already at the plant, so it can't be changed.");
        }
        CustomerView c = customers.get(o.customerId());
        Priced p = price(c, in, false, lines(id));
        String transport = transportSource(in, o.transportSource());
        // Different products or quantities: a special price asked for or approved on the old ones no longer applies.
        specialPrices.getObject().beforeChange(id, p);
        boolean afterApproval = Set.of("CONFIRMED", "CREDIT_HOLD").contains(o.status());
        String pay = paymentMethod(c, in.paymentMethod());
        if ((afterApproval || "SUBMITTED".equals(o.status()) || Boolean.TRUE.equals(in.submit())) && WalletConfirmation.drawsOnWallet(pay)) {
            confirmation.require("send this order"); // it goes back for approval, which takes free wallet money for it
        }
        // The order as the sales manager approved it, to show them what changed when it comes back to them.
        Map<String, Object> approved = afterApproval ? changes.snapshot(id) : null;
        if (afterApproval || o.reservationId()!=null) {
            releaseCredit(o, "Order changed after approval");
            cancelSlips(id);
        }
        if (afterApproval) {
            // The day and loading point were the manager's, for the order they approved: they choose again for this one.
            jdbc.sql("UPDATE sales.orders SET scheduled_date = NULL, loading_point = NULL WHERE id = :id").param("id", id).update();
        }
        jdbc.sql("""
                UPDATE sales.orders SET collection = :col, site_id = :site, requested_date = :req, payment_method = :pay,
                    net = :net, tax = :tax, total = :total, tonnes = :t, trucks = :trucks, notes = :notes, transport_source = :transport,
                    reservation_id = NULL, updated_at = now()
                WHERE id = :id
                """).param("col", collection(in)).param("site", in.siteId()).param("req", in.requestedDate())
                .param("pay", pay).param("net", p.net()).param("tax", p.tax()).param("total", p.total())
                .param("t", p.tonnes()).param("trucks", p.trucks()).param("transport", transport).param("notes", trim(in.notes()))
                .param("id", id).update();
        jdbc.sql("DELETE FROM sales.order_lines WHERE order_id = :id").param("id", id).update();
        writeLines(id, p);
        if (specialPrices.getObject().reapply(id)) {
            OrderView kept = get(id);
            p = new Priced(p.lines(), kept.net(), kept.tax(), kept.total(), p.tonnes(), p.trucks());
        }
        truckPlans.save(id,o.customerId(),"COMPANY".equals(transport) ? List.of() : plannedFor(in),p.lines());
        loadDays.save(id, loadDays.resolve(in.loadDays(), OrderLoadDays.countsOfPriced(p.lines()), in.requestedDate()));
        saveSites(id, in, p);
        changes.remember(id, approved, access.user().label());
        List<OrderChanges.Change> changed = changes.of(id).map(OrderChanges.Amendment::changes).orElse(null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", p.total());
        data.put("before", o.total());
        if (changed != null) data.put("changes", changed);
        event(id, "CHANGED", o.status(), o.status(), afterApproval ? "Changed after approval, so it needs approving again. " + OrderChanges.summary(changed)
                : changed != null ? "Changed again since it was approved. " + OrderChanges.summary(changed) : null, data);
        audit.record("order.changed", "order", id, Map.of("total", o.total(), "status", o.status()), Map.of("total", p.total()));
        if (afterApproval || "SUBMITTED".equals(o.status())) {
            // Back in the queue with the new details (and new prices).
            return resubmit(get(id), afterApproval ? "Changed after approval" : "Changed while waiting");
        }
        return Boolean.TRUE.equals(in.submit()) ? submit(id) : get(id);
    }

    public OrderView submit(UUID id) {
        OrderView o = lock(id);
        guardEditor(o);
        requireNotRetailer();
        if (!Set.of("DRAFT", "RETURNED").contains(o.status())) {
            throw new BusinessRuleException("NOT_A_DRAFT", "Only a draft or returned order can be sent for approval.");
        }
        CustomerView c = customers.get(o.customerId());
        if (c.pending()) {
            throw new BusinessRuleException("ACCOUNT_NOT_ACTIVE", c.name() + "'s account is waiting for finance's approval. Orders can be sent once it's approved.");
        }
        if (!c.active()) {
            throw new BusinessRuleException("ACCOUNT_NOT_ACTIVE", c.name() + "'s account is " + c.status().toLowerCase() + ". Contact your sales officer.");
        }
        if (o.requestedDate().isBefore(clock.today())) {
            throw new BusinessRuleException("DATE_PASSED", "The " + (Objects.equals(o.collection(), "DELIVERY") ? "delivery" : "pickup")
                    + " date has passed. Choose a new date.");
        }
        if (WalletConfirmation.drawsOnWallet(o.paymentMethod())) {
            confirmation.require("send this order");
        }
        return resubmit(o, null);
    }

    /** Retailers buy from their distributor's stock: they never place, change or send a Golden Cement order. */
    private void requireNotRetailer() {
        if (access.isRetailer()) {
            throw new BusinessRuleException("RETAILERS_ORDER_FROM_STOCK",
                    "You order from your distributor's stock, not from Golden Cement. Use Order cement.");
        }
    }

    /** Fixes prices for the hold period and puts the order in the sales manager's queue. */
    private OrderView resubmit(OrderView o, String note) {
        int holdDays = settings.integer(SettingKey.SALES_PRICE_HOLD_DAYS);
        jdbc.sql("""
                UPDATE sales.orders SET price_fixed_at = now(), price_valid_until = :until, submitted_at = now(),
                    decision_note = NULL, credit_reasons = NULL, credit_message = NULL, updated_at = now() WHERE id = :id
                """).param("until", clock.today().plusDays(holdDays)).param("id", o.id()).update();
        OrderView moved = move(get(o.id()), "SUBMITTED", "SUBMITTED", note, Map.of());
        if (WalletConfirmation.drawsOnWallet(moved.paymentMethod())) {
            confirmation.stamp(o.id());
        }
        if (autoApprovable(moved)) {
            // A distributor's own order at list prices, within the limit and with nothing overdue: approved by the system.
            approveAs(moved, new DecisionInput(AUTO_APPROVAL_NOTE, null, null, null), CurrentUser.system(AUTO_APPROVER));
            if (o.reservationId() != null && !"CREDIT".equals(o.paymentMethod())) paymentRecorded(o.id());
            return get(o.id());
        }
        if (!com.pms.finance.platform.SeedFlag.active()) documents.getObject().order(o.id());
        notices.submitted(get(o.id()));
        // Money paid under the earlier rule (before approval) waits on the account until approval takes it.
        if (o.reservationId() != null && !"CREDIT".equals(o.paymentMethod())) paymentRecorded(o.id());
        return get(o.id());
    }

    /* ================================================================ the sales manager's decisions */

    /** Approves (with an optional new date or loading point), then reserves credit or prepaid funds. */
    public Decision approve(UUID id, DecisionInput in) {
        OrderView o = lock(id);
        requireDecider(o);
        return approveAs(o, in, access.user());
    }

    static final String AUTO_APPROVER = "Automatic approval";
    static final String AUTO_APPROVAL_NOTE = "Approved automatically: list prices, within the credit limit, nothing overdue";

    /**
     * Sales controls, section 5, only when switched on in Settings (off by default, so the sales manager sees every
     * order): a standard order is approved by the system when it's within the limit. Only a distributor's own order qualifies: one sales staff placed for them, a special price, an account on hold or overdue,
     * or a credit order beyond what the account has available goes to the sales manager.
     */
    private boolean autoApprovable(OrderView o) {
        if (!settings.flag(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS) || !access.isPortal()
                || !Objects.equals(o.customerId(), access.portalCustomer())) {
            return false;
        }
        if (specialPrices.getObject().pending(o.id()) || specialPrices.getObject().specialPriceId(o.id()) != null) {
            return false;
        }
        CreditControlApi.Position p = credit.position(o.customerId());
        if (p == null || !p.active() || p.onHold() || p.oldestOverdueDays() > 0
                || p.overdue() != null && p.overdue().signum() > 0) {
            return false;
        }
        return !"CREDIT".equals(o.paymentMethod()) || p.available() != null && p.available().compareTo(o.total()) >= 0;
    }

    private Decision approveAs(OrderView o, DecisionInput in, CurrentUser u) {
        UUID id = o.id();
        if (!"SUBMITTED".equals(o.status())) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for approval: it is " + label(o.status()) + ".");
        }
        if (specialPrices.getObject().pending(id)) {
            throw new BusinessRuleException("SPECIAL_PRICE_PENDING", "A special price for " + o.orderNo()
                    + " is waiting for the finance manager. Approve the order once it's decided, or withdraw it.");
        }
        // Prices hold for a set time; after that the order is repriced and looked at again. An approved special price holds.
        boolean special = specialPrices.getObject().specialPriceId(id) != null;
        if (!special && o.priceValidUntil() != null && o.priceValidUntil().isBefore(clock.today())) {
            Priced p = price(customers.get(o.customerId()), inputOf(o), true);
            if (p.total().compareTo(o.total()) != 0) {
                jdbc.sql("UPDATE sales.orders SET net = :n, tax = :x, total = :t, price_fixed_at = now(), price_valid_until = :u, updated_at = now() WHERE id = :id")
                        .param("n", p.net()).param("x", p.tax()).param("t", p.total())
                        .param("u", clock.today().plusDays(settings.integer(SettingKey.SALES_PRICE_HOLD_DAYS))).param("id", id).update();
                jdbc.sql("DELETE FROM sales.order_lines WHERE order_id = :id").param("id", id).update();
                writeLines(id, p);
                event(id, "REPRICED", "SUBMITTED", "SUBMITTED", "Prices changed since the order was sent",
                        Map.of("before", o.total(), "after", p.total()));
                if (!com.pms.finance.platform.SeedFlag.active()) documents.getObject().order(id);
                return new Decision(get(id), true, "Prices have changed since this order was sent. It now totals GHS "
                        + Amounts.moneyText(p.total()) + " (was GHS " + Amounts.moneyText(o.total()) + "). Check it and approve again.");
            }
        }
        List<OrderLoadDays.LoadDay> days = decidedDays(o, in);
        LocalDate date = OrderLoadDays.first(days);
        if (date.isBefore(clock.today())) {
            throw new BusinessRuleException("DATE_PASSED", "Choose a pickup date from today on.");
        }
        loadDays.save(id, days);
        // Sales don't choose the loading point: approval books the least busy one, and accounts may change it when they confirm payment.
        Integer point = bagged(id) ? quietestPoint(date) : null;
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        if (point != null && (point < 1 || point > points)) {
            throw new BusinessRuleException("NO_SUCH_POINT", "Loading points are numbered 1 to " + points + ".");
        }
        jdbc.sql("""
                UPDATE sales.orders SET scheduled_date = :d, loading_point = :p, decided_by = :by, decided_name = :name,
                    decided_at = now(), decision_note = :note, updated_at = now() WHERE id = :id
                """).param("d", date).param("p", point).param("by", u.id()).param("name", u.label())
                .param("note", in == null ? null : trim(in.note())).param("id", id).update();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("scheduledDate", date.toString());
        if (point != null) {
            data.put("loadingPoint", point);
        }
        if (!date.equals(o.requestedDate())) {
            data.put("requestedDate", o.requestedDate().toString());
        }
        if (!date.equals(OrderLoadDays.last(days))) {
            data.put("lastTruckDate", OrderLoadDays.last(days).toString());
        }
        OrderView approved = move(get(id), "APPROVED", "APPROVED", in == null ? null : trim(in.note()), data);
        if (u.isSystem()) {
            // The history shows the system approved it, not the distributor who sent it.
            jdbc.sql("""
                    UPDATE sales.order_events SET actor_id = :a, actor_name = :n
                    WHERE id = (SELECT max(id) FROM sales.order_events WHERE order_id = :o AND kind = 'APPROVED')
                    """).param("a", u.id()).param("n", u.label()).param("o", id).update();
        }
        audit.record("order.approved", "order", id, Map.of("status", "SUBMITTED"), Map.of("status", "APPROVED", "scheduledDate", date.toString()));
        reserve(approved);
        // Approval reprints the pro-forma as approved, for the distributor to pay against.
        if (!com.pms.finance.platform.SeedFlag.active()) documents.getObject().order(id, true);
        return new Decision(get(id), false, null);
    }

    public OrderView returnOrder(UUID id, String note) {
        OrderView o = lock(id);
        requireDecider(o);
        requireNote(note, "Say what the distributor should change.");
        if (!"SUBMITTED".equals(o.status())) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for approval.");
        }
        releaseCredit(o,"Order returned for changes");
        jdbc.sql("UPDATE sales.orders SET reservation_id=NULL WHERE id=:id").param("id",id).update();
        decided(id, note);
        OrderView r = move(get(id), "RETURNED", "RETURNED", note.trim(), Map.of());
        audit.record("order.returned", "order", id, Map.of("status", "SUBMITTED"), Map.of("status", "RETURNED", "note", note.trim()));
        notices.returned(r);
        return r;
    }

    public OrderView reject(UUID id, String note) {
        OrderView o = lock(id);
        requireDecider(o);
        requireNote(note, "Say why the order is rejected.");
        if (!"SUBMITTED".equals(o.status())) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for approval.");
        }
        releaseCredit(o,"Order rejected");
        jdbc.sql("UPDATE sales.orders SET reservation_id=NULL WHERE id=:id").param("id",id).update();
        decided(id, note);
        OrderView r = move(get(id), "REJECTED", "REJECTED", note.trim(), Map.of());
        specialPrices.getObject().dropFor(id, "The order was rejected");
        audit.record("order.rejected", "order", id, Map.of("status", "SUBMITTED"), Map.of("status", "REJECTED", "note", note.trim()));
        notices.rejected(r);
        return r;
    }

    /** Asks credit control again for an order on hold (after a payment or an override). */
    public OrderView recheck(UUID id) {
        OrderView o = lock(id);
        if (!access.isPortal()) {
            access.requireCustomer(o.customerId());
        } else if (!o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", id);
        } else {
            access.requireOwnOrder(id, o.createdBy());
        }
        if (!"CREDIT_HOLD".equals(o.status())) {
            throw new BusinessRuleException("NOT_ON_HOLD", "This order isn't waiting for payment or credit.");
        }
        if (WalletConfirmation.drawsOnWallet(o.paymentMethod())) {
            confirmation.require("check this order again");
            confirmation.stamp(id);
        }
        return reserve(o);
    }

    /**
     * The distributor pays an order waiting for payment from their wallet: the money they have paid in and not yet used
     * (left over from a cancelled order or one whose collection time ran out, or paid ahead). The wallet covers what it
     * can; a wallet that covers all of it confirms the order and issues its loading slips, as a verified payment would.
     */
    public OrderView payFromWallet(UUID id) {
        OrderView o = lock(id);
        if (access.isPortal()) {
            if (!o.customerId().equals(access.portalCustomer())) {
                throw NotFoundException.of("Order", id);
            }
            access.requirePortal(SalesAccess.PAYING, "pay from the wallet");
        } else {
            access.requireCustomer(o.customerId());
        }
        if ("SUBMITTED".equals(o.status())) {
            throw new BusinessRuleException("NOT_APPROVED", "Golden Cement approves this order first. Your wallet pays it as soon as it is approved.");
        }
        if (!"CREDIT_HOLD".equals(o.status())) {
            throw new BusinessRuleException("NOT_WAITING", "This order isn't waiting for payment.");
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k", "credit:" + o.customerId()).query().listOfRows();
        BigDecimal own = o.reservationId() == null ? BigDecimal.ZERO : jdbc.sql("""
                SELECT coalesce(sum(remaining), 0) FROM creditcontrol.reservations WHERE id = :id AND status = 'ACTIVE' AND expires_at > now()
                """).param("id", o.reservationId()).query(BigDecimal.class).single();
        BigDecimal free = receipts.depositBalance(o.customerId()).subtract(credit.reservedDeposits(o.customerId())).max(BigDecimal.ZERO);
        if (free.signum() <= 0) {
            throw new BusinessRuleException("WALLET_EMPTY", "Your wallet has nothing free to pay with.");
        }
        BigDecimal due = paymentAmount(id);
        boolean covers = own.add(free).compareTo(o.total()) >= 0;
        if ("CREDIT".equals(o.paymentMethod()) && !covers) {
            // An order on credit is only moved to the wallet when the wallet pays all of it.
            throw new BusinessRuleException("WALLET_SHORT", "Your wallet has GHS " + SalesNotices.money(free)
                    + " free; this order is GHS " + SalesNotices.money(o.total()) + ". It stays on your credit account.");
        }
        confirmation.require("pay from your wallet");
        if (covers && !"WALLET".equals(o.paymentMethod())) {
            jdbc.sql("UPDATE sales.orders SET payment_method = 'WALLET', updated_at = now() WHERE id = :id").param("id", id).update();
        }
        // The distributor chose to pay from the wallet: what is free in it counts for this order now.
        OrderView after = reserve(get(id), free);
        BigDecimal left = paymentAmount(id);
        BigDecimal used = due.subtract(left).max(BigDecimal.ZERO);
        if (used.signum() <= 0 && "CREDIT_HOLD".equals(after.status())) {
            // Nothing could be taken (the account is on hold, for example): undo and say why.
            String why = jdbc.sql("SELECT credit_message FROM sales.orders WHERE id = :id").param("id", id).query(String.class).optional().orElse(null);
            throw new BusinessRuleException("WALLET_NOT_USED", "Your wallet couldn't pay this order" + (why == null || why.isBlank() ? "." : ": " + why));
        }
        boolean verified = confirmation.required();
        confirmation.stamp(id);
        event(id, "WALLET_PAYMENT", o.status(), after.status(), "Paid GHS " + SalesNotices.money(used) + " from the wallet"
                + (verified ? ", verified with 2FA" : "")
                + (left.signum() > 0 ? "; GHS " + SalesNotices.money(left) + " still to pay" : ""),
                Map.of("amount", used, "left", left, "verified", verified));
        audit.record("order.wallet_payment", "order", id, Map.of("status", o.status(), "due", due),
                Map.of("status", after.status(), "paid", used, "left", left, "verified", verified));
        return get(id);
    }

    /**
     * The sales manager asks finance to let a held order load over the credit position. Finance
     * decides it in Approvals; when they approve, the order is confirmed by itself.
     */
    public OrderView requestOverride(UUID id, String reason) {
        OrderView o = lock(id);
        if(!"CREDIT".equals(o.paymentMethod()))throw new BusinessRuleException("PREPAYMENT_REQUIRED","This order requires cleared payment; a credit override cannot replace it.");
        if (!access.canDecide()) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the sales manager asks finance for a credit override.");
        }
        if (!"CREDIT_HOLD".equals(o.status())) {
            throw new BusinessRuleException("NOT_ON_HOLD", "This order isn't waiting for payment or credit.");
        }
        requireNote(reason, "Say why this order should load over the credit limit.");
        if (overrideAsked(id)) {
            throw new BusinessRuleException("OVERRIDE_ASKED", "Finance already has a request for this order.");
        }
        String requestNo = credit.requestOverride(o.customerId(), o.orderNo(), o.total(), reason.trim());
        event(id, "OVERRIDE_REQUESTED", o.status(), o.status(), "Asked finance for a credit override (" + requestNo + "): " + reason.trim(),
                Map.of("approval", requestNo));
        audit.record("order.override_requested", "order", id, null, Map.of("approval", requestNo, "amount", o.total()));
        return get(id);
    }

    /** Has the manager already asked finance about this hold? */
    @Transactional(readOnly = true)
    public boolean overrideAsked(UUID orderId) {
        return jdbc.sql("""
                SELECT count(*) FROM sales.order_events e WHERE e.order_id = :o AND e.kind = 'OVERRIDE_REQUESTED'
                  AND e.id > coalesce((SELECT max(h.id) FROM sales.order_events h WHERE h.order_id = :o AND h.kind = 'CREDIT_HOLD'), 0)
                """).param("o", orderId).query(Long.class).single() > 0;
    }

    /** Run by the hold checker: no access check, acting as the system. */
    OrderView recheckAsSystem(UUID id) {
        OrderView o = lock(id);
        return "CREDIT_HOLD".equals(o.status()) ? reserve(o) : o;
    }

    /** Recheck live cleared funds at the gate/dispatch, including reversed or reallocated deposits. */
    String fundingProblem(OrderView o){
        LoadingApi.Payment p=payment(o,null);
        return p.cleared()?null:p.message();
    }

    /**
     * Where the money for an order stands for loading: on credit, the account must be open; otherwise cleared deposits (less
     * what other orders hold) must cover every truck still to leave. {@code slipTonnes} prices one truck, when asked about one.
     */
    LoadingApi.Payment payment(OrderView o,BigDecimal slipTonnes){
        var position=credit.position(o.customerId());
        BigDecimal verified=BigDecimal.ZERO,awaiting=BigDecimal.ZERO;
        int waiting=0;
        List<LoadingApi.Receipt> paid=new ArrayList<>();
        for(Map<String,Object> n:jdbc.sql("""
                SELECT n.status,n.amount,n.verified_amount,n.method,n.paid_on,r.receipt_no,r.status AS receipt_status
                FROM sales.payment_notices n LEFT JOIN receivables.receipts r ON r.id=n.receipt_id
                WHERE n.order_id=:o ORDER BY n.created_at,n.id""").param("o",o.id()).query().listOfRows()){
            if("CONFIRMED".equals(n.get("status"))&&"POSTED".equals(n.get("receipt_status"))&&n.get("verified_amount")!=null){
                verified=verified.add((BigDecimal)n.get("verified_amount"));
                paid.add(new LoadingApi.Receipt((String)n.get("receipt_no"),(BigDecimal)n.get("verified_amount"),(String)n.get("method"),
                        n.get("paid_on") instanceof java.sql.Date d?d.toLocalDate():(LocalDate)n.get("paid_on")));
            }else if("NEW".equals(n.get("status"))){
                awaiting=awaiting.add((BigDecimal)n.get("amount"));
                waiting++;
            }
        }
        BigDecimal tonnes=jdbc.sql("SELECT coalesce(sum(tonnes),0) FROM sales.loading_slips WHERE order_id=:id AND status NOT IN ('DISPATCHED','CANCELLED')").param("id",o.id()).query(BigDecimal.class).single();
        BigDecimal needed=share(o,tonnes);
        BigDecimal truck=slipTonnes==null?null:share(o,slipTonnes);
        boolean onAccount="CREDIT".equals(o.paymentMethod());
        BigDecimal limit=onAccount?position.limit():null,headroom=onAccount?position.available():null;
        // The same rule as the credit check: an automatic hold for overdue invoices stops trucks on credit, not trucks paid for.
        if(!position.active()||(onAccount?position.onHold():position.stopsPaidOrders())){
            return new LoadingApi.Payment(o.paymentMethod(),"ON_HOLD",false,o.total(),truck,needed,null,BigDecimal.ZERO,verified,awaiting,waiting,limit,headroom,paid,
                    !position.active()?"The distributor account is blocked."
                    :position.stopsPaidOrders()?"Finance put the distributor account on hold."
                    :"The distributor account is on credit hold: an invoice is overdue.");
        }
        if(onAccount){
            return new LoadingApi.Payment(o.paymentMethod(),"ON_CREDIT",true,o.total(),truck,needed,null,BigDecimal.ZERO,verified,awaiting,waiting,limit,headroom,paid,null);
        }
        BigDecimal own=o.reservationId()==null?BigDecimal.ZERO:jdbc.sql("SELECT coalesce(sum(remaining),0) FROM creditcontrol.reservations WHERE id=:id AND status='ACTIVE' AND expires_at>now()").param("id",o.reservationId()).query(BigDecimal.class).single();
        BigDecimal available=receipts.depositBalance(o.customerId()).subtract(credit.reservedDeposits(o.customerId())).add(own);
        BigDecimal shortfall=needed.subtract(available).max(BigDecimal.ZERO);
        if(shortfall.signum()==0){
            return new LoadingApi.Payment(o.paymentMethod(),"PAID",true,o.total(),truck,needed,available,BigDecimal.ZERO,verified,awaiting,waiting,null,null,paid,null);
        }
        String message="Cleared payment is GH₵ "+SalesNotices.money(shortfall)+" short of the GH₵ "+SalesNotices.money(needed)+" still to load"
                +(waiting>0?" ("+waiting+(waiting==1?" payment is":" payments are")+" waiting for the cashier)":"")
                +". The cashier must verify the payment before this truck is loaded.";
        return new LoadingApi.Payment(o.paymentMethod(),"NOT_PAID",false,o.total(),truck,needed,available.max(BigDecimal.ZERO),shortfall,verified,awaiting,waiting,null,null,paid,message);
    }

    /** What part of the order a number of tonnes is worth. */
    private static BigDecimal share(OrderView o,BigDecimal tonnes){
        return o.tonnes().signum()==0?o.total():o.total().multiply(tonnes).divide(o.tonnes(),2,RoundingMode.HALF_UP);
    }
    void requireFunding(OrderView o){
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k","credit:"+o.customerId()).query().listOfRows();
        String problem=fundingProblem(o);
        if(problem!=null)throw new BusinessRuleException("PAYMENT_NOT_CLEARED",problem);
    }

    void paymentReversed(UUID id,String reason){
        OrderView o=lock(id);
        if("CREDIT".equals(o.paymentMethod()))return;
        if("SUBMITTED".equals(o.status())&&o.reservationId()!=null)paymentRecorded(id);
        if(Set.of("CONFIRMED","LOADING").contains(o.status())&&slipsBeyond(id,"ISSUED")==0&&fundingProblem(o)!=null){
            releaseCredit(o,"Verified payment reversed");cancelSlips(id);
            jdbc.sql("UPDATE sales.orders SET reservation_id=NULL,credit_reasons='PAYMENT_REVERSED',credit_message=:m WHERE id=:id").param("m","Payment was reversed: "+reason).param("id",id).update();
            move(get(id),"CREDIT_HOLD","PAYMENT_REVERSED",reason,Map.of());
        } else event(id,"PAYMENT_REVERSED",o.status(),o.status(),reason,Map.of());
    }

    BigDecimal paymentAmount(UUID id) {
        OrderView o = get(id);
        BigDecimal[] f = fundedAndWaiting(o);
        return o.total().subtract(f[0]).subtract(f[1]).max(BigDecimal.ZERO);
    }

    /** The cleared money set aside for an order: verified payments, or the account credit it holds. */
    BigDecimal funded(UUID id) {
        return fundedAndWaiting(get(id))[0];
    }

    /**
     * Money still set aside for this order's trucks to come: what is left of its reservation while it is active. Once the
     * reservation is used up or released (a cancelled truck, the deadline) that money is spent or back in the wallet.
     * {@code null} for an order with no reservation.
     */
    BigDecimal held(OrderView o) {
        if (o.reservationId() == null) return null;
        return jdbc.sql("""
                SELECT CASE WHEN status='ACTIVE' AND expires_at>now() THEN remaining ELSE 0 END FROM creditcontrol.reservations WHERE id=:id
                """).param("id", o.reservationId()).query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    private BigDecimal[] fundedAndWaiting(OrderView o) {
        UUID id = o.id();
        Map<String,Object> paid = jdbc.sql("""
                SELECT coalesce(sum(n.amount) FILTER (WHERE n.status='NEW'),0) AS waiting,
                    coalesce(sum(coalesce(n.verified_amount,n.amount)) FILTER (WHERE n.status='CONFIRMED' AND r.status='POSTED'),0) AS verified
                FROM sales.payment_notices n LEFT JOIN receivables.receipts r ON r.id=n.receipt_id WHERE n.order_id=:id
                """).param("id",id).query().singleRow();
        // Cleared account credit already reserved for this order reduces the payment too. It overlaps verified notices.
        BigDecimal reserved = o.reservationId() == null ? BigDecimal.ZERO : jdbc.sql("""
                SELECT coalesce(sum(amount),0) FROM creditcontrol.reservations WHERE id=:id
                    AND (status='CONSUMED' OR (status='ACTIVE' AND expires_at>now()))
                """).param("id",o.reservationId()).query(BigDecimal.class).single();
        BigDecimal funded = reserved.max((BigDecimal)paid.get("verified"));
        return new BigDecimal[] {funded, (BigDecimal) paid.get("waiting")};
    }

    /**
     * A verified payment counts once the sales manager has approved the order: it confirms an order waiting for payment.
     * Before approval nothing is set aside; an order still holding money from the earlier pay-first rule gives it back to
     * the account, where approval takes it.
     */
    OrderView paymentRecorded(UUID id){
        OrderView o=lock(id);
        if("CREDIT_HOLD".equals(o.status()))return reserve(o);
        if(!"SUBMITTED".equals(o.status())||o.reservationId()==null||"CREDIT".equals(o.paymentMethod()))return o;
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k","credit:"+o.customerId()).query().listOfRows();
        releaseCredit(o,"Payments count once the order is approved");
        jdbc.sql("UPDATE sales.orders SET reservation_id=NULL WHERE id=:id").param("id",id).update();
        return get(id);
    }

    private OrderView reserve(OrderView o) {
        return reserve(o, BigDecimal.ZERO);
    }

    /**
     * Sets money aside for an approved order and confirms it once it is covered. {@code walletNow}: wallet money the
     * distributor is applying to it at this moment with Pay from wallet (verified with 2FA).
     */
    private OrderView reserve(OrderView o, BigDecimal walletNow) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k","credit:"+o.customerId()).query().listOfRows();
        releaseCredit(o,"Replacing the provisional payment reservation");
        jdbc.sql("UPDATE sales.orders SET reservation_id=NULL WHERE id=:id").param("id",o.id()).update();
        LocalDate lastDay = lastDay(o);
        int hours = (int) Math.max(24, Duration.between(clock.now(),
                lastDay.plusDays(3).atStartOfDay(clock.zone())).toHours());
        // Bank transfer and mobile money orders are paid by money sent for them: never by the rest of the wallet.
        BigDecimal paidFor = paysByOwnPayments(o.paymentMethod()) ? paidFor(o.id()).add(walletNow) : null;
        boolean unpaid = paidFor != null && paidFor.compareTo(o.total()) < 0;
        CreditDecision d = unpaid ? null
                : credit.check(new CreditControlApi.CheckRequest(o.customerCode(), o.total(), o.orderNo(), true, hours, !"CREDIT".equals(o.paymentMethod())));
        if (d != null && "APPROVED".equals(d.decision())) {
            if (!"CREDIT".equals(o.paymentMethod())) startPickupWindow(o);
            jdbc.sql("UPDATE sales.orders SET reservation_id = :r, credit_reasons = :why, credit_message = NULL, updated_at = now() WHERE id = :id")
                    .param("r", d.reservationId()).param("why", String.join(",", d.reasons())).param("id", o.id()).update();
            OrderView confirmed = move(get(o.id()), "CONFIRMED", "CONFIRMED",
                    d.reasons().contains("OVERRIDE_APPLIED") ? "Credit approved under an override" : null,
                    Map.of("credit", d.reasons().contains("OVERRIDE_APPLIED") ? "override" : "approved"));
            issueSlips(confirmed);
            notices.confirmed(confirmed);
            return get(o.id());
        }
        List<String> reasons = d == null ? List.of("PAYMENT_REQUIRED") : d.reasons();
        String message = d == null ? o.customerName() + " must pay first: GHS " + SalesNotices.money(o.total()) + " needed, GHS "
                + SalesNotices.money(paidFor) + " paid for this order."
                : reasons.contains("ON_HOLD") && !reasons.contains("PAYMENT_REQUIRED") && !"CREDIT".equals(o.paymentMethod())
                ? "Paid in full, but Accounts has put " + o.customerName() + "'s account on hold. The order is confirmed as soon as they release it."
                : d.message();
        if(!"CREDIT".equals(o.paymentMethod())&&reasons.contains("PAYMENT_REQUIRED")){
            BigDecimal available=receipts.depositBalance(o.customerId()).subtract(credit.reservedDeposits(o.customerId())).max(BigDecimal.ZERO).min(o.total());
            if(paidFor!=null)available=available.min(paidFor);
            if(available.signum()>0){
                var partial=credit.check(new CreditControlApi.CheckRequest(o.customerCode(),available,o.orderNo(),true,hours,true));
                if("APPROVED".equals(partial.decision()))jdbc.sql("UPDATE sales.orders SET reservation_id=:r WHERE id=:id").param("r",partial.reservationId()).param("id",o.id()).update();
            }
        }
        jdbc.sql("UPDATE sales.orders SET credit_reasons = :why, credit_message = :m, updated_at = now() WHERE id = :id")
                .param("why", String.join(",", reasons)).param("m", message).param("id", o.id()).update();
        if (!"CREDIT_HOLD".equals(o.status())) {
            OrderView held = move(get(o.id()), "CREDIT_HOLD", "CREDIT_HOLD", message, Map.of("reasons", reasons));
            notices.creditHold(held);
            return held;
        }
        return get(o.id());
    }

    /**
     * Paid by a bank transfer or mobile money payment reported for the order and confirmed by the cashier. Cash is paid at
     * the cashier onto the account (it has no payment report), so a cash order still draws on the account.
     */
    static boolean paysByOwnPayments(String paymentMethod) {
        return "BANK_TRANSFER".equals(paymentMethod) || "MOMO".equals(paymentMethod);
    }

    /**
     * What has been paid for this order: payments reported for it and confirmed by the cashier (still posted), and wallet
     * money the distributor applied to it with Pay from wallet.
     */
    private BigDecimal paidFor(UUID orderId) {
        BigDecimal confirmed = jdbc.sql("""
                SELECT coalesce(sum(coalesce(n.verified_amount, n.amount)), 0) FROM sales.payment_notices n
                JOIN receivables.receipts r ON r.id = n.receipt_id
                WHERE n.order_id = :o AND n.status = 'CONFIRMED' AND r.status = 'POSTED'
                """).param("o", orderId).query(BigDecimal.class).single();
        BigDecimal fromWallet = jdbc.sql("""
                SELECT coalesce(sum((data->>'amount')::numeric), 0) FROM sales.order_events
                WHERE order_id = :o AND kind = 'WALLET_PAYMENT' AND data->>'amount' IS NOT NULL
                """).param("o", orderId).query(BigDecimal.class).single();
        return confirmed.add(fromWallet);
    }

    private void startPickupWindow(OrderView o) {
        if (o.fullyPaidAt() != null || "CREDIT".equals(o.paymentMethod())) return;
        var paid = clock.now();
        if ("COMPANY".equals(o.transportSource())) {
            // Golden Cement's trucks deliver it: the plant books them, so nothing is cancelled while a load waits for one.
            jdbc.sql("UPDATE sales.orders SET fully_paid_at = :at WHERE id = :id AND fully_paid_at IS NULL").param("at", paid).param("id", o.id()).update();
            return;
        }
        int changed = jdbc.sql("UPDATE sales.orders SET fully_paid_at=:at, pickup_deadline=:due WHERE id=:id AND fully_paid_at IS NULL")
                .param("at", paid).param("due", paid.plusHours(48)).param("id", o.id()).update();
        if (changed > 0) {
            var due = refreshDeadlines(o.id());
            boolean oneDay = Objects.equals(OrderLoadDays.first(loadDays.get(o.id())), OrderLoadDays.last(loadDays.get(o.id())));
            event(o.id(), "PICKUP_DEADLINE_SET", o.status(), o.status(), oneDay
                    ? "To be collected within 48 hours of full payment. Anything not collected is cancelled, and its money goes back to the distributor's wallet."
                    : "Each truck is collected within 48 hours of its own day. A truck that misses its time is cancelled, and its share goes back to the distributor's wallet.",
                    Map.of("deadline", (due == null ? paid.plusHours(48) : due).toString()));
            notices.pickupDeadline(get(o.id()));
        }
    }

    /**
     * Once a pay-first order is paid, each truck that hasn't come must come within 48 hours of its own day, or of payment if
     * that is later. The order's deadline is the last of them. Returns it, or null before payment.
     */
    java.time.OffsetDateTime refreshDeadlines(UUID id) {
        Map<String, Object> o = jdbc.sql("SELECT fully_paid_at, payment_method, pickup_expired_at, transport_source FROM sales.orders WHERE id = :id")
                .param("id", id).query().singleRow();
        if ("COMPANY".equals(o.get("transport_source")) && o.get("pickup_expired_at") == null) {
            // Delivered by Golden Cement's trucks: no truck of the distributor's to wait for, so no deadline (also when an
            // order paid for with its own trucks is changed to company transport).
            jdbc.sql("UPDATE sales.loading_slips SET collect_by = NULL WHERE order_id = :id AND status = 'ISSUED' AND collect_by IS NOT NULL")
                    .param("id", id).update();
            jdbc.sql("UPDATE sales.orders SET pickup_deadline = NULL WHERE id = :id AND pickup_deadline IS NOT NULL").param("id", id).update();
            return null;
        }
        if (o.get("fully_paid_at") == null || "CREDIT".equals(o.get("payment_method")) || o.get("pickup_expired_at") != null) return null;
        String zone = clock.zone().getId();
        jdbc.sql("""
                UPDATE sales.loading_slips l
                SET collect_by = greatest(o.fully_paid_at, (l.collect_on::timestamp AT TIME ZONE :zone)) + interval '48 hours'
                FROM sales.orders o
                WHERE o.id = l.order_id AND l.order_id = :id AND l.status = 'ISSUED' AND l.expired_at IS NULL AND l.collect_on IS NOT NULL
                  AND l.collect_by IS NULL
                """).param("zone", zone).param("id", id).update();
        // With slips, the last waiting truck's time; before them, the last planned day's.
        java.time.OffsetDateTime due = jdbc.sql("""
                SELECT coalesce(
                    (SELECT max(collect_by) FROM sales.loading_slips WHERE order_id = :id AND status = 'ISSUED' AND expired_at IS NULL),
                    (SELECT max(greatest(o.fully_paid_at, (d.collect_on::timestamp AT TIME ZONE :zone))) + interval '48 hours'
                     FROM sales.order_load_days d JOIN sales.orders o ON o.id = d.order_id WHERE d.order_id = :id
                       AND NOT EXISTS (SELECT 1 FROM sales.loading_slips l WHERE l.order_id = :id AND l.status <> 'CANCELLED')))
                """).param("id", id).param("zone", zone).query(java.time.OffsetDateTime.class).optional().orElse(null);
        if (due != null) {
            jdbc.sql("UPDATE sales.orders SET pickup_deadline = :due WHERE id = :id").param("due", due).param("id", id).update();
        }
        return due;
    }

    /** The day the order's last truck comes. */
    LocalDate lastDay(OrderView o) {
        LocalDate last = OrderLoadDays.last(loadDays.get(o.id()));
        LocalDate day = o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate();
        return last == null || last.isBefore(day) ? day : last;
    }

    /** The days the sales manager approves: each truck's own, or every truck moved together to a new first day. */
    private List<OrderLoadDays.LoadDay> decidedDays(OrderView o, DecisionInput in) {
        Map<String, Integer> counts = OrderLoadDays.countsOfLines(lines(o.id()));
        List<OrderLoadDays.LoadDay> current = loadDays.get(o.id());
        if (current.isEmpty()) current = loadDays.resolve(null, counts, o.requestedDate());
        if (in != null && in.loadDays() != null && !in.loadDays().isEmpty()) {
            Map<String, OrderLoadDays.LoadDay> merged = new LinkedHashMap<>();
            current.forEach(d -> merged.put(d.sku() + ":" + d.loadIndex(), d));
            for (OrderLoadDays.LoadDay d : in.loadDays()) {
                if (d != null && d.sku() != null) merged.put(d.sku() + ":" + d.loadIndex(), d);
            }
            return loadDays.resolve(new ArrayList<>(merged.values()), counts, null);
        }
        List<OrderLoadDays.LoadDay> days = in != null && in.scheduledDate() != null ? OrderLoadDays.shifted(current, in.scheduledDate()) : current;
        return loadDays.resolve(days, counts, null);
    }

    /** More time for one truck, never less: it broke down at the plant. The order's deadline follows. */
    void extendTruck(UUID slipId, java.time.OffsetDateTime due) {
        jdbc.sql("UPDATE sales.loading_slips SET collect_by = :due WHERE id = :id AND (collect_by IS NULL OR collect_by < :due)")
                .param("due", due).param("id", slipId).update();
    }

    /** More time to collect, never less: a truck broke down at the plant. */
    void extendPickup(OrderView o, java.time.OffsetDateTime due, String note) {
        int changed = jdbc.sql("UPDATE sales.orders SET pickup_deadline = :due WHERE id = :id AND pickup_expired_at IS NULL AND pickup_deadline < :due")
                .param("due", due).param("id", o.id()).update();
        if (changed > 0) {
            event(o.id(), "PICKUP_DEADLINE_EXTENDED", o.status(), o.status(), note, Map.of("deadline", due.toString()));
        }
    }

    /**
     * One truck missed its 48 hours: it is cancelled on its own and its share of the money goes back to the distributor's
     * wallet. The order's other trucks keep their days. The last truck to go this way closes the order as the deadline does.
     */
    public OrderView expireTruck(UUID slipId) {
        UUID orderId = jdbc.sql("SELECT order_id FROM sales.loading_slips WHERE id = :s").param("s", slipId).query(UUID.class).optional().orElse(null);
        if (orderId == null) return null;
        OrderView o = lock(orderId);
        Map<String, Object> s = jdbc.sql("SELECT slip_no, status, collect_by, expired_at, tonnes, vehicle_reg, collect_on FROM sales.loading_slips WHERE id = :s FOR UPDATE")
                .param("s", slipId).query().singleRow();
        java.time.OffsetDateTime due = s.get("collect_by") instanceof java.sql.Timestamp ts ? ts.toInstant().atOffset(java.time.ZoneOffset.UTC) : (java.time.OffsetDateTime) s.get("collect_by");
        if (!"ISSUED".equals(s.get("status")) || s.get("expired_at") != null || due == null || due.isAfter(clock.now())
                || o.pickupExpiredAt() != null || "CREDIT".equals(o.paymentMethod()) || "COMPANY".equals(o.transportSource())
                || !PAID_AND_APPROVED.contains(o.status())) return o;
        long others = jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND id <> :s AND status NOT IN ('DISPATCHED','CANCELLED')")
                .param("o", orderId).param("s", slipId).query(Long.class).single();
        if (others == 0) {
            // The last truck: the order ends as at its deadline.
            jdbc.sql("UPDATE sales.orders SET pickup_deadline = least(pickup_deadline, :now) WHERE id = :id").param("now", clock.now()).param("id", orderId).update();
            return expirePickup(orderId);
        }
        BigDecimal tonnes = (BigDecimal) s.get("tonnes");
        BigDecimal value = share(o, tonnes);
        jdbc.sql("UPDATE sales.loading_slips SET status = 'CANCELLED', expired_at = :now WHERE id = :s").param("now", clock.now()).param("s", slipId).update();
        if (o.reservationId() != null) credit.reduce(o.reservationId(), value, "Truck " + s.get("slip_no") + " missed its collection time (" + o.orderNo() + ")");
        refreshDeadlines(orderId);
        String what = s.get("slip_no") + (s.get("vehicle_reg") == null ? "" : " (" + s.get("vehicle_reg") + ")");
        event(orderId, "TRUCK_EXPIRED", o.status(), o.status(),
                what + " wasn't collected within 48 hours of its day. That truck is cancelled; GHS " + Amounts.moneyText(value)
                        + " goes back to your wallet. The other trucks keep their days.",
                Map.of("slip", String.valueOf(s.get("slip_no")), "tonnes", tonnes, "value", value));
        audit.record("loading_slip.expired", "loading_slip", slipId, Map.of("status", "ISSUED"), Map.of("status", "CANCELLED", "value", value));
        notices.truckExpired(get(orderId), what, value);
        slipChanged(slipId);
        OrderView after = get(orderId);
        // Every remaining truck has left: the order is dispatched.
        long open = jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND status NOT IN ('DISPATCHED','CANCELLED')").param("o", orderId).query(Long.class).single();
        if (open == 0 && "LOADING".equals(after.status())) {
            move(after, "DISPATCHED", "DISPATCHED", "All trucks still due have left", Map.of());
        }
        return get(orderId);
    }

    /** Called by the scheduler with one locked order per transaction. In-flight trucks are never cancelled. */
    public OrderView expirePickup(UUID id) {
        OrderView o = lock(id);
        if (o.pickupDeadline() == null || o.pickupDeadline().isAfter(clock.now()) || o.pickupExpiredAt() != null
                || "COMPANY".equals(o.transportSource()) // Golden Cement delivers: it never runs out on the distributor
                || !Set.of("SUBMITTED", "CREDIT_HOLD", "CONFIRMED", "LOADING").contains(o.status())) return o;
        long inFlight = jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id=:o AND status IN ('WEIGHED_IN','LOADED','HELD')")
                .param("o", id).query(Long.class).single();
        if (inFlight > 0) return o;
        long collected = jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id=:o AND status='DISPATCHED'")
                .param("o", id).query(Long.class).single();
        releaseCredit(o, "Collection deadline expired; unused money is back in the wallet");
        cancelSlips(id);
        jdbc.sql("UPDATE sales.orders SET pickup_expired_at=:at WHERE id=:id").param("at", clock.now()).param("id", id).update();
        String to = collected > 0 ? "DISPATCHED" : "CANCELLED";
        OrderView expired = move(o, to, collected > 0 ? "DISPATCHED" : "CANCELLED",
                "48-hour collection deadline expired. Uncollected quantities cancelled; the unused money is back in your wallet for another order.", Map.of("expired", true));
        audit.record("order.pickup_expired", "order", id, Map.of("status", o.status()), Map.of("status", to));
        notices.pickupExpired(expired);
        return get(id);
    }

    /* ================================================================ after approval */

    public OrderView cancel(UUID id, String reason) {
        OrderView o = lock(id);
        if (access.isPortal()) {
            if (!o.customerId().equals(access.portalCustomer())) {
                throw NotFoundException.of("Order", id);
            }
            access.requirePortal(SalesAccess.ORDERING, "cancel orders");
            access.requireOwnOrder(id, o.createdBy());
            if ("LOADING".equals(o.status())) {
                throw new BusinessRuleException("NOT_CANCELLABLE", "Its trucks have started loading. Ask your sales officer to cancel it.");
            }
        } else {
            access.requireCustomer(o.customerId());
            requireNote(reason, "Say why the order is cancelled.");
        }
        if (!CANCELLABLE.contains(o.status())) {
            throw new BusinessRuleException("NOT_CANCELLABLE", "This order can't be cancelled: it is " + label(o.status()) + ".");
        }
        if (slipsBeyond(id, "ISSUED") > 0) {
            throw new BusinessRuleException("LOADING_STARTED", "A truck for this order is already at the plant. Ask your sales officer.");
        }
        releaseCredit(o, "Order cancelled");
        cancelSlips(id);
        OrderView c = move(o, "CANCELLED", "CANCELLED", trim(reason), Map.of());
        specialPrices.getObject().dropFor(id, "The order was cancelled");
        audit.record("order.cancelled", "order", id, Map.of("status", o.status()), Map.of("status", "CANCELLED", "reason", String.valueOf(reason)));
        notices.cancelled(c);
        return c;
    }

    /** The sales manager moves a confirmed order to another day or loading point. */
    public OrderView reschedule(UUID id, DecisionInput in) {
        OrderView o = lock(id);
        if (!access.canDecide()) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the sales manager can move an approved order.");
        }
        boolean perTruck = in != null && in.loadDays() != null && !in.loadDays().isEmpty();
        if (!Set.of("CONFIRMED", "CREDIT_HOLD").contains(o.status()) || in == null || (in.scheduledDate() == null && !perTruck)) {
            throw new BusinessRuleException("NOT_SCHEDULABLE", "Choose a new date for a confirmed order.");
        }
        if (in.scheduledDate() != null && in.scheduledDate().isBefore(clock.today())) {
            throw new BusinessRuleException("DATE_PASSED", "Choose a date from today on.");
        }
        List<OrderLoadDays.LoadDay> days = movedDays(o, in);
        Integer point = o.loadingPoint(); // the loading point is for accounts to change (see loadingPoint)
        LocalDate first = OrderLoadDays.first(days);
        in = new DecisionInput(in.note(), first, in.loadingPoint(), in.loadDays());
        jdbc.sql("UPDATE sales.orders SET scheduled_date = :d, loading_point = :p, updated_at = now() WHERE id = :id")
                .param("d", first).param("p", point).param("id", id).update();
        loadDays.save(id, days);
        loadDays.toSlips(id);
        refreshDeadlines(id);
        jdbc.sql("UPDATE sales.loading_slips SET loading_point = :p WHERE order_id = :id AND status = 'ISSUED'")
                .param("p", point).param("id", id).update();
        event(id, "RESCHEDULED", o.status(), o.status(), trim(in.note()),
                Map.of("from", String.valueOf(o.scheduledDate()), "to", in.scheduledDate().toString(), "loadingPoint", String.valueOf(point)));
        audit.record("order.rescheduled", "order", id, Map.of("scheduledDate", String.valueOf(o.scheduledDate())),
                Map.of("scheduledDate", in.scheduledDate().toString()));
        OrderView r = get(id);
        notices.rescheduled(r);
        return r;
    }

    /**
     * Puts trucks and drivers on the loading slips, and texts each driver their slip. Distributors run their own trucks,
     * so only they (or their retailer, on their own order) name them; sales staff don't.
     */
    public OrderView assignTrucks(UUID id, List<TruckAssignment> assignments) {
        if (!access.isPortal()) {
            throw new BusinessRuleException("DISTRIBUTOR_TRUCKS", "Distributors add their own trucks and drivers on the portal.");
        }
        OrderView o = lock(id);
        if (!o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", id);
        }
        access.requirePortal(SalesAccess.ORDERING, "assign trucks");
        access.requireOwnOrder(id, o.createdBy());
        if (!Set.of("CONFIRMED", "LOADING").contains(o.status())) {
            throw new BusinessRuleException("NOT_CONFIRMED", "Trucks are added once the order is confirmed.");
        }
        List<TruckAssignment> all = assignments == null ? List.of() : assignments;
        List<String> dayChanges = moveTruckDays(o, all);
        int trucks = 0;
        for (TruckAssignment a : all) {
            if (a.truckId() == null && a.vehicleReg() == null) continue; // a new day only
            if ("COMPANY".equals(o.transportSource())) throw new BusinessRuleException("COMPANY_TRANSPORT", "Company transport is assigned by dispatch. Change the order to use your own vehicles first.");
            trucks++;
            Map<String, Object> slip = jdbc.sql("SELECT status,vehicle_reg,token,pickup_at,collect_by,company_truck FROM sales.loading_slips WHERE id = :s AND order_id = :o FOR UPDATE")
                    .param("s", a.slipId()).param("o", id).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> NotFoundException.of("Loading slip", a.slipId()));
            if (!"ISSUED".equals(slip.get("status"))) {
                throw new BusinessRuleException("SLIP_IN_USE", "That truck is already at the plant; its details can't change.");
            }
            if (jdbc.sql("SELECT count(*) FROM weighbridge.gate_passes WHERE slip_id = :s AND broke_down_at IS NULL").param("s", a.slipId()).query(Long.class).single() > 0) {
                throw new BusinessRuleException("TRUCK_ALREADY_ADMITTED", "This truck has entered the gate. Its plate cannot be changed.");
            }
            String reg = trim(a.vehicleReg());
            String driver = trim(a.driverName());
            String phone = trim(a.driverPhone());
            if (a.truckId() != null) {
                Map<String, Object> t = jdbc.sql("SELECT reg_no, driver_name, driver_phone FROM sales.trucks WHERE id = :t AND customer_id = :c AND active")
                        .param("t", a.truckId()).param("c", o.customerId()).query().listOfRows().stream().findFirst()
                        .orElseThrow(() -> NotFoundException.of("Truck", a.truckId()));
                reg = (String) t.get("reg_no");
                driver = driver != null ? driver : (String) t.get("driver_name");
                phone = phone != null ? phone : (String) t.get("driver_phone");
            }
            if (reg == null) {
                throw new BusinessRuleException("REG_REQUIRED", "Enter the truck's registration number.");
            }
            if (Boolean.TRUE.equals(slip.get("company_truck")) && !reg.equalsIgnoreCase(Objects.toString(slip.get("vehicle_reg"), ""))) {
                throw new BusinessRuleException("COMPANY_TRUCK", "A Golden Cement truck is booked to deliver this load; its truck is changed by the plant.");
            }
            // The truck's own 48 hours (after any day change above), or the order's for a slip without one.
            java.time.OffsetDateTime due = slip.get("collect_by") instanceof java.sql.Timestamp ts ? ts.toInstant().atOffset(java.time.ZoneOffset.UTC) : o.pickupDeadline();
            if (a.pickupAt() != null && (a.pickupAt().isBefore(clock.now()) || (due != null && a.pickupAt().isAfter(due))))
                throw new BusinessRuleException("PICKUP_TIME", "Choose a future arrival time within this truck's 48 hours.");
            String token = slip.get("vehicle_reg") == null || Objects.equals(reg.toUpperCase(), slip.get("vehicle_reg")) ? (String) slip.get("token") : Ids.newToken();
            jdbc.sql("UPDATE sales.loading_slips SET truck_id = :t, vehicle_reg = :r, driver_name = :d, driver_phone = :p, pickup_at=coalesce(:pickup,pickup_at), token=:token WHERE id = :s")
                    .param("t", a.truckId()).param("r", reg.toUpperCase()).param("d", driver).param("p", phone).param("pickup", a.pickupAt())
                    .param("token", token).param("s", a.slipId()).update();
            audit.record("loading_slip.truck_changed", "loading_slip", a.slipId(), null,
                    Map.of("vehicleReg", reg.toUpperCase(), "order", o.orderNo()));
            notices.driverSlip(o, a.slipId());
            slipChanged(a.slipId());
        }
        if (trucks > 0) event(id, "TRUCKS_ASSIGNED", o.status(), o.status(), null, Map.of("trucks", trucks));
        if (!dayChanges.isEmpty()) {
            event(id, "TRUCK_DAYS_CHANGED", o.status(), o.status(), String.join("; ", dayChanges) + ".", Map.of("changes", dayChanges));
            notices.truckDaysChanged(get(id), dayChanges);
        }
        return get(id);
    }

    private static final java.time.format.DateTimeFormatter DAY_TEXT = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);

    /** The distributor moves trucks that haven't come yet to other days, within the spread of the first truck's day. */
    private List<String> moveTruckDays(OrderView o, List<TruckAssignment> all) {
        List<TruckAssignment> moves = all.stream().filter(a -> a != null && a.collectOn() != null).toList();
        if (moves.isEmpty()) return List.of();
        List<Map<String, Object>> slips = jdbc.sql("""
                SELECT id, slip_no, status, sku, load_index, coalesce(collect_on, :fallback) AS collect_on, vehicle_reg
                FROM sales.loading_slips WHERE order_id = :o AND status <> 'CANCELLED' FOR UPDATE
                """).param("o", o.id()).param("fallback", o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate()).query().listOfRows();
        Map<UUID, Map<String, Object>> byId = new HashMap<>();
        slips.forEach(r -> byId.put((UUID) r.get("id"), r));
        Map<UUID, LocalDate> next = new LinkedHashMap<>();
        for (TruckAssignment a : moves) {
            Map<String, Object> r = byId.get(a.slipId());
            if (r == null) throw NotFoundException.of("Loading slip", a.slipId());
            LocalDate was = ((java.sql.Date) r.get("collect_on")).toLocalDate();
            if (was.equals(a.collectOn())) continue;
            if (!"ISSUED".equals(r.get("status"))) throw new BusinessRuleException("SLIP_IN_USE", "That truck is already at the plant; its day can't change.");
            next.put(a.slipId(), a.collectOn());
        }
        if (next.isEmpty()) return List.of();
        List<LocalDate> every = slips.stream().map(r -> next.getOrDefault((UUID) r.get("id"), ((java.sql.Date) r.get("collect_on")).toLocalDate())).toList();
        loadDays.check(every, new ArrayList<>(next.values()));
        List<String> out = new ArrayList<>();
        next.forEach((slipId, day) -> {
            Map<String, Object> r = byId.get(slipId);
            // A pickup time on another day no longer fits; the distributor can give a new one.
            jdbc.sql("""
                    UPDATE sales.loading_slips SET collect_on = :d, collect_by = NULL,
                           pickup_at = CASE WHEN (pickup_at AT TIME ZONE :zone)::date = :d THEN pickup_at END
                    WHERE id = :s
                    """).param("d", day).param("zone", clock.zone().getId()).param("s", slipId).update();
            if (r.get("load_index") != null) loadDays.move(o.id(), (String) r.get("sku"), ((Number) r.get("load_index")).intValue(), day);
            String truck = r.get("vehicle_reg") != null ? (String) r.get("vehicle_reg") : (String) r.get("slip_no");
            out.add(truck + " moved from " + ((java.sql.Date) r.get("collect_on")).toLocalDate().format(DAY_TEXT) + " to " + day.format(DAY_TEXT));
            audit.record("loading_slip.day_changed", "loading_slip", slipId, Map.of("collectOn", r.get("collect_on").toString()), Map.of("collectOn", day.toString()));
            slipChanged(slipId);
        });
        LocalDate first = every.stream().min(Comparator.naturalOrder()).orElse(null);
        jdbc.sql("UPDATE sales.orders SET scheduled_date = :d, updated_at = now() WHERE id = :id").param("d", first).param("id", o.id()).update();
        refreshDeadlines(o.id());
        return out;
    }

    /** The distributor confirms the cement arrived. */
    public OrderView confirmReceipt(UUID id) {
        OrderView o = lock(id);
        if (!access.isPortal() || !o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", id);
        }
        access.requireOwnOrder(id, o.createdBy());
        if (!"DISPATCHED".equals(o.status())) {
            throw new BusinessRuleException("NOT_DISPATCHED", "Receipt is confirmed once every truck has left the plant.");
        }
        return deliver(o, "Receipt confirmed by " + access.user().label());
    }

    OrderView deliver(OrderView o, String note) {
        jdbc.sql("UPDATE sales.loading_slips SET received_at = coalesce(received_at, now()) WHERE order_id = :id AND status = 'DISPATCHED'")
                .param("id", o.id()).update();
        jdbc.sql("UPDATE sales.orders SET delivered_at = now() WHERE id = :id").param("id", o.id()).update();
        OrderView done = move(get(o.id()), "DELIVERED", "DELIVERED", note, Map.of());
        // What the trucks carried goes into the distributor's own store.
        distributorStock.received(done);
        return done;
    }

    /* ================================================================ loading */

    /* ================================================================ status changes */

    /** The only way an order's status changes: checks the step, records it and tells everyone who cares. */
    /**
     * A paid and approved (confirmed) order goes to the plant by itself: nobody sends it. Its first truck in, let in at the gate
     * or weighed in empty at the weighbridge, starts its loading. Called with the order locked.
     */
    OrderView startLoading(OrderView o, String slipNo, String how) {
        OrderView after = move(o, "LOADING", "LOADING_STARTED", how, Map.of("slip", slipNo));
        audit.record("order.loading_started", "order", o.id(), Map.of("status", "CONFIRMED"), Map.of("status", "LOADING", "slip", slipNo));
        return after;
    }

    OrderView move(OrderView o, String to, String kind, String note, Map<String, Object> data) {
        if (!Sales.NEXT.getOrDefault(o.status(), Set.of()).contains(to)) {
            throw new BusinessRuleException("BAD_STEP", "An order that is " + label(o.status()) + " can't become " + label(to) + ".");
        }
        int n = jdbc.sql("UPDATE sales.orders SET status = :to, version = version + 1, updated_at = now() WHERE id = :id AND version = :v")
                .param("to", to).param("id", o.id()).param("v", o.version()).update();
        if (n == 0) {
            throw new ConflictException("Someone else changed this order at the same time. Open it again.");
        }
        event(o.id(), kind, o.status(), to, note, data);
        // Approved again, rejected or cancelled: the changes since the last approval have been dealt with.
        if (Set.of("APPROVED", "REJECTED", "CANCELLED").contains(to)) changes.forget(o.id());
        OrderView after = get(o.id());
        if (!o.status().equals(to)) {
            events.publishEvent(new SalesEvents.OrderStatusChanged(Ids.newId(), o.id(), o.orderNo(), o.customerId(), o.customerName(),
                    o.status(), to, after.total(), after.tonnes(), after.trucks(), after.scheduledDate(), clock.now()));
        }
        return after;
    }

    void event(UUID orderId, String kind, String from, String to, String note, Map<String, Object> data) {
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO sales.order_events (order_id, actor_id, actor_name, kind, from_status, to_status, note, data)
                VALUES (:o, :a, :n, :k, :f, :t, :note, CAST(:d AS jsonb))
                """).param("o", orderId).param("a", u.id()).param("n", u.label()).param("k", kind).param("f", from).param("t", to)
                .param("note", note).param("d", json.write(data == null ? Map.of() : data)).update();
    }

    OrderView lock(UUID id) {
        jdbc.sql("SELECT id FROM sales.orders WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Order", id));
        OrderView o = get(id);
        if (access.isPortal() && !o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", id);
        }
        access.requireSent(o);
        return o;
    }

    List<Sales.LineView> lines(UUID orderId) {
        return jdbc.sql("""
                SELECT id, line_no, sku, description, quantity, uom, unit_price, list_price, net, tax_code, tax, tonnes, per_truck, kind,
                       array_to_string(loads, ',') AS loads
                FROM sales.order_lines WHERE order_id = :o ORDER BY line_no
                """).param("o", orderId).query((rs, i) -> {
                    BigDecimal quantity = rs.getBigDecimal("quantity"), per = rs.getBigDecimal("per_truck");
                    String kind = rs.getString("kind"), loads = rs.getString("loads");
                    List<BigDecimal> plan = loads != null && !loads.isBlank()
                            ? Arrays.stream(loads.split(",")).map(String::trim).map(BigDecimal::new).toList()
                            : "PRODUCT".equals(kind) ? TruckLoads.split(quantity, per) : null;
                    return new Sales.LineView(rs.getObject("id", UUID.class), rs.getInt("line_no"), rs.getString("sku"), rs.getString("description"),
                            quantity, rs.getString("uom"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("list_price"), rs.getBigDecimal("net"),
                            rs.getString("tax_code"), rs.getBigDecimal("tax"), rs.getBigDecimal("tonnes"), per, kind, plan);
                }).list();
    }

    /* ================================================================ pricing */

    Priced price(CustomerView c, OrderInput in, boolean ignoreDate) {
        return price(c, in, ignoreDate, List.of());
    }

    /**
     * {@code ignoreDate}: an order already sent, priced again; its trucks stay as they are. {@code before}: the order's
     * lines before a change; a product whose quantity didn't change keeps its trucks.
     */
    Priced price(CustomerView c, OrderInput in, boolean ignoreDate, List<Sales.LineView> before) {
        if (in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("NO_LINES", "Choose at least one product.");
        }
        LocalDate date = in.requestedDate();
        if (date == null) {
            throw new BusinessRuleException("DATE_REQUIRED", "Choose a pickup or delivery date.");
        }
        if (!ignoreDate && (date.isBefore(clock.today()) || date.isAfter(clock.today().plusDays(60)))) {
            throw new BusinessRuleException("DATE_OUT_OF_RANGE", "Choose a date between today and 60 days ahead.");
        }
        LocalDate priceDate = clock.today();
        List<PricedLine> lines = new ArrayList<>();
        BigDecimal tonnes = BigDecimal.ZERO;
        int trucks = 0;
        Map<String, BigDecimal> merged = new LinkedHashMap<>();
        Map<String, List<BigDecimal>> chosen = new HashMap<>();
        for (LineInput l : in.lines()) {
            if (l == null || l.sku() == null || l.quantity() == null || l.quantity().signum() <= 0) {
                throw new BusinessRuleException("BAD_LINE", "Each product needs a quantity above zero.");
            }
            merged.merge(l.sku(), l.quantity(), BigDecimal::add);
            if (l.loads() != null && !l.loads().isEmpty()) chosen.computeIfAbsent(l.sku(), k -> new ArrayList<>()).addAll(l.loads());
        }
        Map<String, Sales.LineView> kept = new HashMap<>();
        for (Sales.LineView l : before) if ("PRODUCT".equals(l.kind())) kept.put(l.sku(), l);
        for (Map.Entry<String, BigDecimal> e : merged.entrySet()) {
            Product p = pricing.product(e.getKey()).filter(Product::active).filter(OrderService::orderable)
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT", e.getKey() + " can't be ordered."));
            BigDecimal qty = e.getValue();
            BigDecimal per = perTruck(p);
            if ("BAG".equals(p.baseUom()) && qty.stripTrailingZeros().scale() > 0) {
                throw new BusinessRuleException("WHOLE_BAGS", "Enter a whole number of bags.");
            }
            List<BigDecimal> loads = loadsFor(p, qty, chosen.get(p.sku()), ignoreDate, kept.get(p.sku()));
            Quote q = pricing.quote(c.id(), p.sku(), p.baseUom(), qty, priceDate);
            BigDecimal net = Amounts.money(q.net());
            BigDecimal tax = pricing.tax(q.taxCode(), net).totalTax();
            BigDecimal t = pricing.tonnes(p.sku(), qty, p.baseUom());
            tonnes = tonnes.add(t);
            trucks += loads.size();
            lines.add(new PricedLine(p.sku(), p.name(), qty, p.baseUom(), q.unitPrice(), net, q.taxCode(), tax, t, per, "PRODUCT", loads));
        }
        if ("DELIVERY".equals(collection(in))) {
            if (in.siteId() == null) {
                throw new BusinessRuleException("SITE_REQUIRED", "Choose where to deliver.");
            }
            // Each truck to its own site, or all to the order's: delivery is priced by each site's zone, for the tonnes going there.
            Map<String, UUID> sites = OrderLoadSites.chosen(in.loadSites(), OrderLoadDays.countsOfPriced(lines));
            Map<UUID, String> zones = new HashMap<>();
            Map<String, BigDecimal> byZone = new LinkedHashMap<>();
            for (PricedLine l : List.copyOf(lines)) {
                if (!"PRODUCT".equals(l.kind())) continue;
                List<BigDecimal> loads = l.loads() != null && !l.loads().isEmpty() ? l.loads() : TruckLoads.split(l.quantity(), l.perTruck());
                for (int i = 1; i <= loads.size(); i++) {
                    UUID site = sites.getOrDefault(l.sku() + ":" + i, in.siteId());
                    String zone = zones.computeIfAbsent(site, sid -> jdbc.sql("SELECT zone FROM sales.delivery_sites WHERE id = :s AND customer_id = :c AND active")
                            .param("s", sid).param("c", c.id()).query(String.class).optional()
                            .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SITE", "That delivery site isn't on this account.")));
                    byZone.merge(zone, pricing.tonnes(l.sku(), loads.get(i - 1), l.uom()), BigDecimal::add);
                }
            }
            if (byZone.isEmpty()) {
                byZone.put(zones.computeIfAbsent(in.siteId(), sid -> jdbc.sql("SELECT zone FROM sales.delivery_sites WHERE id = :s AND customer_id = :c AND active")
                        .param("s", sid).param("c", c.id()).query(String.class).optional()
                        .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SITE", "That delivery site isn't on this account."))), tonnes);
            }
            if (byZone.size() == 1) {
                byZone.put(byZone.keySet().iterator().next(), tonnes); // one zone: the order's tonnes, exactly as before
            }
            for (Map.Entry<String, BigDecimal> z : byZone.entrySet()) {
                String zone = z.getKey();
                BigDecimal zoneTonnes = z.getValue().setScale(3, RoundingMode.HALF_UP);
                String sku = "SVC-HAUL-ZONE-" + zone;
                Product haul = pricing.product(sku).orElseThrow(() -> new BusinessRuleException("DELIVERY_NOT_PRICED", "Delivery to zone " + zone + " has no price yet."));
                Quote q = pricing.quote(c.id(), sku, haul.baseUom(), zoneTonnes, priceDate);
                BigDecimal net = Amounts.money(q.net());
                lines.add(new PricedLine(sku, haul.name(), zoneTonnes, haul.baseUom(), q.unitPrice(), net, q.taxCode(),
                        pricing.tax(q.taxCode(), net).totalTax(), BigDecimal.ZERO, null, "DELIVERY", null));
            }
        }
        BigDecimal net = lines.stream().map(PricedLine::net).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tax = lines.stream().map(PricedLine::tax).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Priced(lines, Amounts.money(net), Amounts.money(tax), Amounts.money(net.add(tax)), tonnes.setScale(3, RoundingMode.HALF_UP), trucks);
    }

    /** One quantity per truck for a product line: kept as it was, or worked out under today's truck rules. */
    private List<BigDecimal> loadsFor(Product p, BigDecimal qty, List<BigDecimal> chosen, boolean existing, Sales.LineView before) {
        boolean bulk = "CEMENT_BULK".equals(p.category());
        if (existing && chosen != null && !chosen.isEmpty()
                && chosen.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(qty) == 0) {
            return List.copyOf(chosen);
        }
        if (before != null && before.quantity().compareTo(qty) == 0 && before.loads() != null && !before.loads().isEmpty()
                && (chosen == null || chosen.isEmpty() || sameLoads(chosen, before.loads()))) {
            return before.loads();
        }
        return truckLoads.plan(bulk, p.name(), qty, chosen);
    }

    private static boolean sameLoads(List<BigDecimal> a, List<BigDecimal> b) {
        List<BigDecimal> x = a.stream().map(BigDecimal::stripTrailingZeros).sorted().toList();
        List<BigDecimal> y = b.stream().map(BigDecimal::stripTrailingZeros).sorted().toList();
        return x.equals(y);
    }

    private void writeLines(UUID orderId, Priced p) {
        int n = 1;
        for (PricedLine l : p.lines()) {
            jdbc.sql("""
                    INSERT INTO sales.order_lines (id, order_id, line_no, sku, description, quantity, uom, unit_price, list_price,
                        net, tax_code, tax, tonnes, per_truck, kind, loads)
                    VALUES (:id, :o, :n, :sku, :d, :q, :u, :p, :p, :net, :tc, :tax, :t, :per, :k, CAST(:loads AS numeric(14,3)[]))
                    """).param("id", Ids.newId()).param("o", orderId).param("n", n++).param("sku", l.sku()).param("d", l.description())
                    .param("q", l.quantity()).param("u", l.uom()).param("p", l.unitPrice()).param("net", l.net()).param("tc", l.taxCode())
                    .param("tax", l.tax()).param("t", l.tonnes()).param("per", l.perTruck()).param("k", l.kind())
                    .param("loads", l.loads() == null || l.loads().isEmpty() ? null
                            : "{" + String.join(",", l.loads().stream().map(BigDecimal::toPlainString).toList()) + "}").update();
        }
    }

    private OrderInput inputOf(OrderView o) {
        List<LineInput> lines = lines(o.id()).stream().filter(l -> "PRODUCT".equals(l.kind()))
                .map(l -> new LineInput(l.sku(), l.quantity(), l.loads())).toList();
        return new OrderInput(o.customerId(), lines, o.collection(), o.siteId(), o.requestedDate(), o.paymentMethod(), o.notes(), false,
                null, null, loadSites.get(o.id()), o.transportSource());
    }

    /** A delivery order keeps each truck's site; a pickup order has none. */
    private void saveSites(UUID id, OrderInput in, Priced p) {
        String collection = collection(in);
        loadSites.save(id, collection, "DELIVERY".equals(collection)
                ? OrderLoadSites.resolve(in.loadSites(), OrderLoadDays.countsOfPriced(p.lines()), in.siteId()) : List.of());
    }

    /* ================================================================ loading slips */

    private void issueSlips(OrderView o) {
        int seq = jdbc.sql("SELECT coalesce(max(truck_seq),0)+1 FROM sales.loading_slips WHERE order_id=:id").param("id",o.id()).query(Integer.class).single();
        for (Sales.LineView l : lines(o.id())) {
            if (!"PRODUCT".equals(l.kind()) || l.loads() == null) {
                continue;
            }
            int loadIndex=1;
            for (BigDecimal q : l.loads()) {
                var selected=truckPlans.forLoad(o.id(),o.customerId(),l.sku(),loadIndex++,l.uom(),pricing.tonnes(l.sku(),q,l.uom()));
                UUID slipId = Ids.newId();
                jdbc.sql("""
                        INSERT INTO sales.loading_slips (id, slip_no, token, order_id, truck_seq, sku, quantity, uom, tonnes, loading_point, load_index, collect_on, site_id)
                        VALUES (:id, :no, :tok, :o, :seq, :sku, :q, :u, :t, :p, :n, :day, :site)
                        """).param("id", slipId).param("no", numbers.next("LS", clock.today().getYear())).param("tok", token())
                        .param("site", "DELIVERY".equals(o.collection()) ? loadSites.siteFor(o.id(), l.sku(), loadIndex - 1, o.siteId()) : null)
                        .param("o", o.id()).param("seq", seq++).param("sku", l.sku()).param("q", q).param("u", l.uom())
                        .param("t", pricing.tonnes(l.sku(), q, l.uom())).param("p", o.loadingPoint())
                        .param("n", loadIndex - 1).param("day", loadDays.dayFor(o.id(), l.sku(), loadIndex - 1,
                                o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate())).update();
                if(selected!=null){
                    jdbc.sql("UPDATE sales.loading_slips SET truck_id=:t,vehicle_reg=:r,driver_name=:d,driver_phone=:p WHERE id=:id")
                        .param("t",selected.id()).param("r",selected.vehicleReg()).param("d",selected.driverName()).param("p",selected.driverPhone()).param("id",slipId).update();
                    notices.driverSlip(o,slipId);
                }
                slipChanged(slipId);
            }
        }
        refreshDeadlines(o.id());
    }

    /**
     * New days for trucks that haven't come yet: each truck's own, or all of them moved together. Trucks already at the
     * plant or gone keep theirs, and every day stays within the spread of the first.
     */
    private List<OrderLoadDays.LoadDay> movedDays(OrderView o, DecisionInput in) {
        Map<String, Integer> counts = OrderLoadDays.countsOfLines(lines(o.id()));
        List<OrderLoadDays.LoadDay> current = loadDays.get(o.id());
        if (current.isEmpty()) current = loadDays.resolve(null, counts, o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate());
        Map<String, String> fixed = new HashMap<>();
        jdbc.sql("SELECT sku, load_index, status, coalesce(vehicle_reg, slip_no) AS truck FROM sales.loading_slips WHERE order_id = :o AND status NOT IN ('ISSUED','CANCELLED') AND load_index IS NOT NULL")
                .param("o", o.id()).query().listOfRows().forEach(r -> fixed.put(r.get("sku") + ":" + r.get("load_index"), (String) r.get("truck")));
        Map<String, OrderLoadDays.LoadDay> merged = new LinkedHashMap<>();
        current.forEach(d -> merged.put(d.sku() + ":" + d.loadIndex(), d));
        List<OrderLoadDays.LoadDay> wanted = in.loadDays() != null && !in.loadDays().isEmpty() ? in.loadDays()
                : OrderLoadDays.shifted(current.stream().filter(d -> !fixed.containsKey(d.sku() + ":" + d.loadIndex())).toList(), in.scheduledDate());
        List<LocalDate> moved = new ArrayList<>();
        for (OrderLoadDays.LoadDay d : wanted) {
            if (d == null || d.sku() == null || d.day() == null) throw new BusinessRuleException("TRUCK_DAY_REQUIRED", "Choose a collection day for each truck.");
            String key = d.sku() + ":" + d.loadIndex();
            if (!merged.containsKey(key)) throw new BusinessRuleException("TRUCK_LOAD", "Each day must belong to a truck on this order.");
            if (merged.get(key).day().equals(d.day())) continue;
            if (fixed.containsKey(key)) throw new BusinessRuleException("SLIP_IN_USE", fixed.get(key) + " is already at the plant or gone: its day can't change.");
            merged.put(key, d);
            moved.add(d.day());
        }
        List<OrderLoadDays.LoadDay> days = new ArrayList<>(merged.values());
        loadDays.check(days.stream().map(OrderLoadDays.LoadDay::day).toList(), moved);
        return days;
    }

    void cancelSlips(UUID orderId) {
        List<UUID> ids = jdbc.sql("UPDATE sales.loading_slips SET status = 'CANCELLED' WHERE order_id = :o AND status = 'ISSUED' RETURNING id")
                .param("o", orderId).query(UUID.class).list();
        ids.forEach(this::slipChanged);
    }

    void slipChanged(UUID slipId) {
        Sales.SlipView s = jdbc.sql(LoadingService.SLIP_SELECT + " WHERE l.id = :id").param("id", slipId).query(Sales.SlipView.class).single();
        UUID customerId = jdbc.sql("SELECT customer_id FROM sales.orders WHERE id = :o").param("o", s.orderId()).query(UUID.class).single();
        events.publishEvent(new SalesEvents.LoadingSlipChanged(Ids.newId(), s.id(), s.slipNo(), s.orderNo(), customerId, s.status(), s.sku(),
                s.quantity(), s.uom(), s.vehicleReg(), s.loadingPoint(), s.scheduledDate(), clock.now()));
    }

    private int slipsBeyond(UUID orderId, String status) {
        return jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND status NOT IN ('CANCELLED', :s)")
                .param("o", orderId).param("s", status).query(Integer.class).single();
    }

    private void releaseCredit(OrderView o, String reason) {
        if (o.reservationId() != null) {
            credit.release(o.reservationId(), reason + " (" + o.orderNo() + ")");
        }
    }

    private static String token() {
        byte[] b = new byte[18];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static final Set<String> POINT_OPEN = Set.of("APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING");

    /**
     * Accounts choose the loading point, usually as they confirm the payment: a point, or none for the least busy point
     * that day. Trucks not yet loaded move with it; bulk cement loads at the silo and has none.
     */
    public OrderView loadingPoint(UUID id, Integer point) {
        if (!access.user().has(com.pms.finance.platform.security.Permission.RECEIPTS_RECORD)) {
            throw new BusinessRuleException("FORBIDDEN", "Accounts choose the loading point.");
        }
        OrderView o = lock(id);
        if (!bagged(id)) {
            throw new BusinessRuleException("BULK_NO_POINT", "Bulk cement loads at the silo, so it has no loading point.");
        }
        if (!POINT_OPEN.contains(o.status())) {
            throw new BusinessRuleException("NOT_OPEN", "The loading point can change only before the trucks have loaded.");
        }
        LocalDate day = o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate();
        int p = point != null ? point : quietestPoint(day);
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        if (p < 1 || p > points) {
            throw new BusinessRuleException("NO_SUCH_POINT", "Loading points are numbered 1 to " + points + ".");
        }
        if (Integer.valueOf(p).equals(o.loadingPoint())) {
            return o;
        }
        jdbc.sql("UPDATE sales.orders SET loading_point = :p, updated_at = now() WHERE id = :id").param("p", p).param("id", id).update();
        jdbc.sql("UPDATE sales.loading_slips SET loading_point = :p WHERE order_id = :id AND status = 'ISSUED'").param("p", p).param("id", id).update();
        event(id, "LOADING_POINT", o.status(), o.status(), "Loading point " + p + (point == null ? " (the least busy that day)" : ""),
                Map.of("from", String.valueOf(o.loadingPoint()), "to", p));
        return get(id);
    }

    /* ================================================================ rules */

    private boolean bagged(UUID orderId) {
        return lines(orderId).stream().anyMatch(l -> "PRODUCT".equals(l.kind()) && "BAG".equals(l.uom()));
    }

    /** The loading point with the fewest trucks booked on a day. */
    int quietestPoint(LocalDate date) {
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        Map<Integer, Integer> booked = new LinkedHashMap<>();
        for (int p = 1; p <= points; p++) {
            booked.put(p, 0);
        }
        jdbc.sql("""
                SELECT l.loading_point, count(*) AS n FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                WHERE coalesce(l.collect_on, o.scheduled_date) = :d AND l.status <> 'CANCELLED' AND l.loading_point IS NOT NULL GROUP BY l.loading_point
                """).param("d", date).query().listOfRows()
                .forEach(r -> booked.computeIfPresent(((Number) r.get("loading_point")).intValue(), (k, v) -> ((Number) r.get("n")).intValue()));
        return booked.entrySet().stream().min(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(1);
    }

    private void requireDecider(OrderView o) {
        if (!access.canDecide()) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the sales manager (or their stand-in) decides orders.");
        }
        if (access.user().id().equals(o.createdBy())) {
            throw new BusinessRuleException("OWN_ORDER", "You took this order, so someone else must decide it.");
        }
    }

    private void guardEditor(OrderView o) {
        access.requireCustomer(o.customerId());
        if (access.isPortal()) {
            if ("DRAFT".equals(o.status()) && !o.createdBy().equals(access.user().id()) && !"OWNER".equals(access.portalAccess()))
                throw NotFoundException.of("Order", o.id());
            access.requirePortal(SalesAccess.ORDERING, "change orders");
            access.requireOwnOrder(o.id(), o.createdBy());
        } else {
            access.requireCustomer(o.customerId());
        }
    }

    private void decided(UUID id, String note) {
        CurrentUser u = access.user();
        jdbc.sql("UPDATE sales.orders SET decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note WHERE id = :id")
                .param("by", u.id()).param("name", u.label()).param("note", note.trim()).param("id", id).update();
    }

    private static void requireNote(String note, String message) {
        if (note == null || note.trim().length() < 3) {
            throw new BusinessRuleException("NOTE_REQUIRED", message);
        }
    }

    /**
     * The trucks the distributor chose for each load. Distributors run their own trucks, on orders they collect and on
     * deliveries alike; sales staff never choose them, so an order staff take or change keeps what the distributor chose
     * (null keeps the saved choice).
     */
    private List<OrderTruckPlans.Selection> plannedFor(OrderInput in) {
        if (!access.isPortal()) {
            if (in.plannedTrucks() != null && !in.plannedTrucks().isEmpty()) {
                throw new BusinessRuleException("DISTRIBUTOR_TRUCKS", "Distributors choose their own trucks on the portal.");
            }
            return null;
        }
        return in.plannedTrucks();
    }

    static String transportSource(OrderInput in, String previous) {
        String source = in.transportSource() == null ? Objects.toString(previous, "OWN") : in.transportSource();
        if (!Set.of("OWN", "COMPANY").contains(source)) {
            throw new BusinessRuleException("TRANSPORT_SOURCE", "Choose your own vehicles or company vehicles.");
        }
        if ("COMPANY".equals(source)) {
            if (!"DELIVERY".equals(collection(in))) throw new BusinessRuleException("COMPANY_DELIVERY", "Choose a delivery site for company transport.");
            if (in.plannedTrucks() != null && !in.plannedTrucks().isEmpty()) throw new BusinessRuleException("COMPANY_TRUCKS", "Do not select distributor trucks when requesting company vehicles.");
        }
        return source;
    }

    private static String collection(OrderInput in) {
        return "DELIVERY".equalsIgnoreCase(Objects.toString(in.collection(), "")) ? "DELIVERY" : "PICKUP";
    }

    /** How the distributor will pay, limited to what their account allows. */
    static String paymentMethod(CustomerView c, String requested) {
        List<String> allowed = switch (c.accountType()) {
            case "ACCOUNT" -> List.of("CREDIT", "WALLET", "BANK_TRANSFER", "MOMO");
            case "PREPAID" -> List.of("WALLET", "BANK_TRANSFER", "MOMO");
            default -> List.of("BANK_TRANSFER", "MOMO", "CASH", "WALLET");
        };
        if (requested == null || requested.isBlank()) {
            return allowed.getFirst();
        }
        String r = requested.trim().toUpperCase();
        if (!allowed.contains(r)) {
            throw new BusinessRuleException("PAYMENT_METHOD", "This account pays by " + String.join(", ",
                    allowed.stream().map(OrderService::label).toList()) + ".");
        }
        return r;
    }

    static String label(String code) {
        return code == null ? "" : code.toLowerCase().replace('_', ' ');
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** An approval's outcome: {@code repriced} means prices changed and the manager must look again. */
    public record Decision(OrderView order, boolean repriced, String message) {
    }
}
