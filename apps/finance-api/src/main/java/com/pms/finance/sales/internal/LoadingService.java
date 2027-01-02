package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.internal.Sales.LineView;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.SlipView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Trucks at the plant. The weighbridge (and packing) report each loading slip in and out; at
 * weigh-out the load is checked against the slip and, within tolerance, sent to billing. Outside
 * tolerance the truck is held for the sales manager.
 */
@Service
@Transactional
public class LoadingService {

    private static final Logger log = LoggerFactory.getLogger(LoadingService.class);

    static final String SLIP_SELECT = """
            SELECT l.id, l.slip_no, l.token, l.order_id, o.order_no, l.truck_seq, l.sku, l.quantity, l.uom, l.tonnes, l.status,
                   l.truck_id, l.vehicle_reg, l.driver_name, l.driver_phone, l.loading_point, l.tare_kg, l.gross_kg, l.net_kg,
                   l.bags_loaded, l.weighbridge_ticket, l.hold_reason, l.weighed_in_at, l.loaded_at, l.dispatched_at,
                   l.received_at, l.invoice_id, l.invoice_no, coalesce(l.collect_on, o.scheduled_date) AS scheduled_date, c.name AS customer_name, l.pickup_at, l.left_at,
                   l.loaded_by_name AS loaded_by, l.entered_at, bd.vehicle_reg AS broke_down_reg, bd.broke_down_at, bd.breakdown_reason,
                   l.road_breakdown_at, l.road_breakdown_note, l.road_breakdown_reg, l.load_index, l.collect_on, l.collect_by, l.expired_at,
                   l.company_truck, l.driver_delivered_at, l.driver_received_by, l.delivery_confirmed_at, l.delivery_confirmed_by,
                   l.delivery_auto_confirmed, site.id AS site_id, site.name AS site_name, site.address AS site_address
            FROM sales.loading_slips l
            JOIN sales.orders o ON o.id = l.order_id
            JOIN customers.customers c ON c.id = o.customer_id
            LEFT JOIN sales.delivery_sites site ON site.id = coalesce(l.site_id, CASE WHEN o.collection = 'DELIVERY' THEN o.site_id END)
            LEFT JOIN LATERAL (SELECT p.vehicle_reg, p.broke_down_at, p.breakdown_reason FROM weighbridge.gate_passes p
                               WHERE p.slip_id = l.id AND p.broke_down_at IS NOT NULL ORDER BY p.broke_down_at DESC LIMIT 1) bd ON true
            """;

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final SalesAccess access;
    private final BillingApi billing;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SalesNotices notices;

    public LoadingService(JdbcClient jdbc, OrderService orders, SalesAccess access, BillingApi billing, SettingsService settings,
                          AuditService audit, FinanceClock clock, SalesNotices notices) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.access = access;
        this.billing = billing;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.notices = notices;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public SlipView get(UUID id) {
        return jdbc.sql(SLIP_SELECT + " WHERE l.id = :id").param("id", id).query(SlipView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Loading slip", id));
    }

    /** By slip number (LS-2026-000123) or the token in its QR code. */
    @Transactional(readOnly = true)
    public SlipView find(String ref) {
        return jdbc.sql(SLIP_SELECT + " WHERE l.slip_no = :r OR l.token = :r").param("r", com.pms.finance.sales.LoadingApi.reference(ref)).query(SlipView.class).optional()
                .orElseThrow(() -> new NotFoundException("Loading slip " + ref));
    }

    @Transactional(readOnly = true)
    public List<SlipView> forOrder(UUID orderId) {
        return jdbc.sql(SLIP_SELECT + " WHERE l.order_id = :o ORDER BY l.truck_seq").param("o", orderId).query(SlipView.class).list();
    }

    /** What the gate sees when a slip is scanned: the slip, and whether the truck may come in. */
    @Transactional(readOnly = true)
    public GateCheck gate(String ref) {
        SlipView s = find(ref);
        OrderView o = orders.get(s.orderId());
        List<String> problems = new ArrayList<>();
        OffsetDateTime due = s.collectBy() != null ? s.collectBy() : o.pickupDeadline();
        if (due != null && !due.isAfter(clock.now()) && "ISSUED".equals(s.status())) {
            problems.add("This truck's 48-hour collection time ran out " + when(due) + ". Send the driver to the sales office.");
        }
        if ("HELD".equals(s.status())) {
            problems.add("This truck is held at the weighbridge. The sales manager must resolve the hold.");
        }
        if ("CANCELLED".equals(s.status())) {
            problems.add("This slip was cancelled.");
        } else if ("DISPATCHED".equals(s.status())) {
            problems.add(s.dispatchedAt() == null ? "This slip was already used: the truck has left."
                    : "This slip was already used: the truck left " + when(s.dispatchedAt()) + ".");
        }
        if (!Set.of("CONFIRMED", "LOADING").contains(o.status())) {
            problems.add("The order is " + OrderService.label(o.status()) + ".");
        }
        if ("ISSUED".equals(s.status()) && s.vehicleReg() == null) {
            // Each truck is checked against its own slip, so a slip without one can't come in. The order's other trucks can.
            problems.add("No truck is named on this slip yet. The distributor adds the truck and driver on the portal.");
        }
        java.time.LocalDate booked = s.collectOn() != null ? s.collectOn() : o.scheduledDate();
        if (booked != null && booked.isAfter(clock.today())) {
            problems.add("Booked for " + day(booked) + ", not today.");
        }
        com.pms.finance.sales.LoadingApi.Payment payment = orders.payment(o, s.tonnes());
        if (!payment.cleared()) {
            problems.add(payment.message());
        }
        return new GateCheck(s, o.orderNo(), o.customerName(), o.customerCode(), booked, o.loadingPoint(),
                problems.isEmpty(), problems, payment);
    }

    private static final java.time.format.DateTimeFormatter DATE = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.UK);
    private static final java.time.format.DateTimeFormatter CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.UK);

    /** A moment the way the people at the plant say it: "today at 12:02", "yesterday at 18:40", "on Mon 30 Nov 2026 at 12:02". */
    String when(OffsetDateTime at) {
        java.time.ZonedDateTime local = at.atZoneSameInstant(clock.zone());
        LocalDate d = local.toLocalDate(), today = clock.today();
        String time = local.format(CLOCK);
        if (d.equals(today)) return "today at " + time;
        if (d.equals(today.minusDays(1))) return "yesterday at " + time;
        if (d.equals(today.plusDays(1))) return "tomorrow at " + time;
        return "on " + local.format(DATE) + " at " + time;
    }

    /** A day in words: "tomorrow (Tue 8 Dec 2026)" or "Tue 8 Dec 2026". */
    String day(LocalDate d) {
        return d.equals(clock.today().plusDays(1)) ? "tomorrow (" + d.format(DATE) + ")" : d.format(DATE);
    }

    /* ================================================================ weighbridge and packing */

    /** The truck is on the weighbridge empty (tare). The order is now loading. */
    public SlipView weighedIn(String ref, WeighIn in) {
        SlipView s = lockSlip(ref);
        OrderView o = orders.lock(s.orderId());
        if ("WEIGHED_IN".equals(s.status()) || "LOADED".equals(s.status())) {
            return s; // the weighbridge sent it again
        }
        if (!"ISSUED".equals(s.status())) {
            throw new BusinessRuleException("SLIP_NOT_OPEN", "Slip " + s.slipNo() + " is " + OrderService.label(s.status()) + ".");
        }
        if (!Set.of("CONFIRMED", "LOADING").contains(o.status())) {
            throw new BusinessRuleException("ORDER_NOT_CONFIRMED", "Order " + o.orderNo() + " is " + OrderService.label(o.status()) + ": don't load.");
        }
        OffsetDateTime truckDue = s.collectBy() != null ? s.collectBy() : o.pickupDeadline();
        if (truckDue != null && !truckDue.isAfter(clock.now()) && "ISSUED".equals(s.status()))
            throw new BusinessRuleException("PICKUP_EXPIRED", "This truck's 48-hour pickup time has expired.");
        orders.requireFunding(o);
        String reg = norm(in.vehicleReg());
        if (s.vehicleReg() != null && reg != null && !norm(s.vehicleReg()).equals(reg)) {
            throw new BusinessRuleException("VEHICLE_MISMATCH", "Slip " + s.slipNo() + " is for " + s.vehicleReg() + ", not " + in.vehicleReg() + ".");
        }
        if (in.tareKg() == null || in.tareKg().signum() <= 0) {
            throw new BusinessRuleException("TARE_REQUIRED", "Send the empty (tare) weight in kg.");
        }
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'WEIGHED_IN', tare_kg = :t, vehicle_reg = coalesce(vehicle_reg, :r),
                    weighbridge_ticket = coalesce(:k, weighbridge_ticket), weighed_in_at = coalesce(:at, now()) WHERE id = :id
                """).param("t", in.tareKg()).param("r", reg).param("k", in.ticket()).param("at", in.at()).param("id", s.id()).update();
        if ("CONFIRMED".equals(o.status())) {
            // Nobody sends the order for loading: the first truck in starts it.
            o = orders.startLoading(o, s.slipNo(), s.slipNo() + " weighed in empty at the weighbridge");
        }
        orders.event(o.id(), "WEIGHED_IN", o.status(), o.status(), s.slipNo() + " weighed in: " + (reg != null ? reg : s.vehicleReg()),
                Map.of("slip", s.slipNo()));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /**
     * The weighbridge closed an unfinished weigh-in on this slip: the truck came back on a later slip without finishing it.
     * The slip is open again, without its empty weight or bag count, for whenever the truck comes for it.
     */
    public SlipView weighInWithdrawn(String ref, String reason) {
        SlipView s = lockSlip(ref);
        if (!"WEIGHED_IN".equals(s.status()) && !"LOADED".equals(s.status())) {
            return s;
        }
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'ISSUED', tare_kg = NULL, weighed_in_at = NULL, weighbridge_ticket = NULL,
                    bags_loaded = NULL, loaded_at = NULL WHERE id = :id
                """).param("id", s.id()).update();
        orders.event(s.orderId(), "WEIGH_IN_WITHDRAWN", null, null, s.slipNo() + " is open again: " + reason, Map.of("slip", s.slipNo()));
        audit.record("loading_slip.weigh_in_withdrawn", "loading_slip", s.id(), Map.of("status", s.status()), Map.of("status", "ISSUED", "reason", reason));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /**
     * The distributor's truck broke down inside the plant before it was loaded (the gate recorded it). The slip goes back to
     * them without a truck and without its empty weight, with a new code for the replacement's driver, and the order has
     * 24 more hours to collect.
     */
    public SlipView truckBrokeDown(String ref, String vehicleReg, String reason) {
        SlipView s = lockSlip(ref);
        if (!Set.of("ISSUED", "WEIGHED_IN").contains(s.status())) {
            throw new BusinessRuleException("SLIP_NOT_OPEN", "Slip " + s.slipNo() + " is " + OrderService.label(s.status()) + ".");
        }
        OrderView o = orders.lock(s.orderId());
        String truck = vehicleReg != null ? vehicleReg : s.vehicleReg();
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'ISSUED', truck_id = NULL, vehicle_reg = NULL, driver_name = NULL, driver_phone = NULL,
                    tare_kg = NULL, weighed_in_at = NULL, weighbridge_ticket = NULL, bags_loaded = NULL, loaded_at = NULL, loaded_by_name = NULL,
                    entered_at = NULL, pickup_at = NULL, token = :token WHERE id = :id
                """).param("token", com.pms.finance.platform.Ids.newToken()).param("id", s.id()).update();
        orders.event(o.id(), "TRUCK_BROKE_DOWN", o.status(), o.status(),
                s.slipNo() + ": truck " + truck + " broke down at the plant before loading (" + reason + "). The distributor names a replacement truck.",
                Map.of("slip", s.slipNo(), "truck", String.valueOf(truck)));
        OffsetDateTime due = null;
        OffsetDateTime truckDue = s.collectBy() != null ? s.collectBy() : o.pickupDeadline();
        if (truckDue != null && o.pickupExpiredAt() == null) {
            OffsetDateTime now = clock.now();
            due = (truckDue.isAfter(now) ? truckDue : now).plusHours(24);
            orders.extendTruck(s.id(), due);
            orders.extendPickup(o, due, "24 more hours to collect, to " + when(due) + ": truck " + truck + " broke down at the plant.");
        }
        audit.record("loading_slip.truck_broke_down", "loading_slip", s.id(), Map.of("status", s.status(), "vehicleReg", String.valueOf(truck)),
                Map.of("status", "ISSUED", "reason", reason));
        notices.truckBrokeDown(orders.get(o.id()), s.slipNo(), truck, reason, due == null ? null : when(due));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /**
     * The distributor's truck broke down on the road after it left the plant, and another truck took the load on. Noted on the
     * slip and the order for everyone to see. The cement is billed and theirs, so nothing about money or stock changes.
     */
    public SlipView roadBreakdown(UUID slipId, String note, String replacementReg) {
        if (!access.isPortal()) {
            throw new BusinessRuleException("DISTRIBUTOR_TRUCKS", "Distributors report their own trucks' breakdowns on the portal.");
        }
        SlipView s = lockSlip(slipId);
        OrderView o = orders.get(s.orderId());
        if (!o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Loading slip", slipId);
        }
        access.requireOwnOrder(o.id(), o.createdBy());
        if (!"DISPATCHED".equals(s.status())) {
            throw new BusinessRuleException("NOT_ON_THE_ROAD", "This truck hasn't left the plant. A breakdown at the plant is recorded at the gate.");
        }
        if (!Set.of("LOADING", "DISPATCHED").contains(o.status())) {
            throw new BusinessRuleException("ORDER_" + o.status(), "Order " + o.orderNo() + " is " + OrderService.label(o.status()) + ".");
        }
        String what = note == null ? "" : note.strip().replaceAll("\\s+", " ");
        if (what.length() < 3) throw new BusinessRuleException("NOTE_REQUIRED", "Say what happened to the truck.");
        if (what.length() > 300) throw new BusinessRuleException("NOTE_TOO_LONG", "Keep it under 300 characters.");
        String reg = replacementReg == null || replacementReg.isBlank() ? null : replacementReg.strip().toUpperCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        if (reg != null && !reg.matches("[A-Z0-9][A-Z0-9 -]{1,18}[A-Z0-9]")) {
            throw new BusinessRuleException("REG_INVALID", "Enter the other truck's registration, for example GR 1234-24.");
        }
        if (reg != null && s.vehicleReg() != null && reg.replaceAll("[ -]", "").equals(s.vehicleReg().toUpperCase(java.util.Locale.ROOT).replaceAll("[ -]", ""))) {
            throw new BusinessRuleException("SAME_TRUCK", "That's the truck that broke down. Enter the one that took the load.");
        }
        var u = access.user();
        jdbc.sql("""
                UPDATE sales.loading_slips SET road_breakdown_at = :at, road_breakdown_note = :n, road_breakdown_reg = :r,
                    road_breakdown_by = :by, road_breakdown_name = :name WHERE id = :id
                """).param("at", clock.now()).param("n", what).param("r", reg).param("by", u.id()).param("name", u.label()).param("id", s.id()).update();
        String truck = s.vehicleReg() != null ? s.vehicleReg() : s.slipNo();
        orders.event(o.id(), "ROAD_BREAKDOWN", o.status(), o.status(),
                s.slipNo() + ": truck " + truck + " broke down on the road" + (reg == null ? "" : ", load moved to " + reg) + ". " + what,
                reg == null ? Map.of("slip", s.slipNo(), "truck", truck) : Map.of("slip", s.slipNo(), "truck", truck, "to", reg));
        audit.record("loading_slip.road_breakdown", "loading_slip", s.id(), null,
                reg == null ? Map.of("note", what) : Map.of("note", what, "replacement", reg));
        notices.roadBreakdown(o, s.slipNo(), truck, what, reg);
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /** Packing reports the bags put on the truck (optional: bulk tankers skip it). */
    public SlipView loaded(String ref, Loaded in) {
        SlipView s = lockSlip(ref);
        if ("LOADED".equals(s.status())) {
            return s;
        }
        if (!"WEIGHED_IN".equals(s.status())) {
            throw new BusinessRuleException("NOT_WEIGHED_IN", "Slip " + s.slipNo() + " must be weighed in before loading.");
        }
        BigDecimal bags = in.bagsLoaded() == null ? s.quantity() : in.bagsLoaded();
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'LOADED', bags_loaded = :b, loading_point = coalesce(:p, loading_point),
                    loaded_at = coalesce(:at, now()) WHERE id = :id
                """).param("b", bags).param("p", in.loadingPoint()).param("at", in.at()).param("id", s.id()).update();
        orders.event(s.orderId(), "LOADED", null, null, s.slipNo() + ": " + Amounts.quantityText(bags) + " loaded", Map.of("slip", s.slipNo()));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /**
     * The loading bay put the bags on the truck (bulk: filled it). With the weighbridge dispatching, after the empty weigh-in;
     * without it, straight from the slip (the bay checks the gate let the truck in). Said again with another count, the
     * count is corrected: the truck is still on site and not yet billed.
     */
    public SlipView loadedAtBay(String ref, BigDecimal bags) {
        SlipView s = lockSlip(ref);
        BigDecimal count = bags == null ? s.quantity() : bags;
        String who = access.user().label();
        if ("LOADED".equals(s.status())) {
            if (s.bagsLoaded() != null && s.bagsLoaded().compareTo(count) == 0) {
                return s;
            }
            jdbc.sql("UPDATE sales.loading_slips SET bags_loaded = :b, loaded_by_name = :who WHERE id = :id")
                    .param("b", count).param("who", who).param("id", s.id()).update();
            orders.event(s.orderId(), "LOAD_RECOUNTED", null, null, s.slipNo() + ": count corrected to " + Amounts.quantityText(count)
                    + (s.bagsLoaded() == null ? "" : " (was " + Amounts.quantityText(s.bagsLoaded()) + ")"), Map.of("slip", s.slipNo()));
            orders.slipChanged(s.id());
            return get(s.id());
        }
        boolean weighbridge = settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH);
        if (!"WEIGHED_IN".equals(s.status()) && !(!weighbridge && "ISSUED".equals(s.status()))) {
            throw new BusinessRuleException("NOT_ON_BAY", "Slip " + s.slipNo() + " is " + stateText(s.status()) + (weighbridge
                    ? ": a truck is loaded after it is weighed in empty." : ": it can't be loaded now."));
        }
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'LOADED', bags_loaded = :b, loaded_at = now(), loaded_by_name = :who WHERE id = :id
                """).param("b", count).param("who", who).param("id", s.id()).update();
        orders.event(s.orderId(), "LOADED", null, null, s.slipNo() + ": " + Amounts.quantityText(count) + " loaded", Map.of("slip", s.slipNo()));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /** The bay marked a truck loaded by mistake: it waits to be loaded again, without its count. Nothing happens to one not loaded. */
    public SlipView loadUndone(String ref, String reason) {
        SlipView s = lockSlip(ref);
        if (!"LOADED".equals(s.status())) {
            return s;
        }
        String back = s.weighedInAt() != null ? "WEIGHED_IN" : "ISSUED";
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = :back, bags_loaded = NULL, loaded_at = NULL, loaded_by_name = NULL WHERE id = :id
                """).param("back", back).param("id", s.id()).update();
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        orders.event(s.orderId(), "LOAD_UNDONE", null, null, s.slipNo() + ": loading undone" + (why == null ? " at the loading bay" : ": " + why),
                Map.of("slip", s.slipNo()));
        audit.record("loading_slip.load_undone", "loading_slip", s.id(), Map.of("status", "LOADED", "bags", String.valueOf(s.bagsLoaded())),
                Map.of("status", back, "reason", why == null ? "" : why));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /**
     * Without the weighbridge dispatching, the gate let a truck the bay loaded out: it is dispatched and billed for what the bay
     * put on it, and it has left (the distributor hears by text). A truck already dispatched only leaves.
     */
    public SlipView dispatchedAtExit(String ref, OffsetDateTime at) {
        SlipView s = lockSlip(ref);
        if (!"DISPATCHED".equals(s.status())) {
            if (settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH)) {
                throw new BusinessRuleException("WEIGH_OUT_FIRST", s.vehicleReg() + " is dispatched at the exit weighbridge: weigh it out first.");
            }
            if (!"LOADED".equals(s.status())) {
                throw new BusinessRuleException("NOT_LOADED", s.vehicleReg() + " (slip " + s.slipNo() + ") isn't marked loaded at the loading bay yet.");
            }
            BigDecimal kg = s.tonnes().multiply(new BigDecimal("1000"));
            if ("BAG".equals(s.uom()) && s.bagsLoaded() != null && s.quantity().signum() > 0) {
                kg = kg.multiply(s.bagsLoaded()).divide(s.quantity(), 1, RoundingMode.HALF_UP);
            }
            jdbc.sql("UPDATE sales.loading_slips SET net_kg = coalesce(net_kg, :n) WHERE id = :id").param("n", kg).param("id", s.id()).update();
            dispatch(get(s.id()), at, null);
        }
        left(s.slipNo(), at); // the sale is made here: its invoice is issued as it leaves, or it stays inside
        return get(s.id());
    }

    /** Where a slip stands, in words for a refusal. */
    private static String stateText(String status) {
        return switch (status) {
            case "ISSUED" -> "waiting for its truck";
            case "WEIGHED_IN" -> "on the weighbridge";
            case "LOADED" -> "loaded";
            case "HELD" -> "held";
            case "DISPATCHED" -> "dispatched";
            case "CANCELLED" -> "cancelled";
            default -> status.toLowerCase(java.util.Locale.ROOT);
        };
    }

    /** The truck is on the weighbridge full (gross). Checked against the slip, then billed or held. */
    public WeighOutResult weighedOut(String ref, WeighOut in) {
        SlipView s = lockSlip(ref);
        if ("DISPATCHED".equals(s.status())) {
            return new WeighOutResult(s, false, null, s.invoiceNo(), List.of()); // sent again
        }
        if ("HELD".equals(s.status())) {
            return new WeighOutResult(s, true, s.holdReason(), null, List.of());
        }
        if (!Set.of("WEIGHED_IN", "LOADED").contains(s.status())) {
            throw new BusinessRuleException("NOT_WEIGHED_IN", "Slip " + s.slipNo() + " was never weighed in.");
        }
        if (in.grossKg() == null || in.grossKg().signum() <= 0) {
            throw new BusinessRuleException("GROSS_REQUIRED", "Send the loaded (gross) weight in kg.");
        }
        BigDecimal tare = in.tareKg() != null ? in.tareKg() : s.tareKg();
        BigDecimal net = in.grossKg().subtract(tare);
        if (net.signum() <= 0) {
            throw new BusinessRuleException("NO_LOAD", "The gross weight is not above the tare weight.");
        }
        BigDecimal expected = s.tonnes().multiply(new BigDecimal("1000"));
        BigDecimal diffPct = net.subtract(expected).abs().multiply(new BigDecimal("100")).divide(expected, 3, RoundingMode.HALF_UP);
        BigDecimal tolerance = settings.decimal(SettingKey.SALES_WEIGHT_TOLERANCE);
        jdbc.sql("""
                UPDATE sales.loading_slips SET gross_kg = :g, tare_kg = :t, net_kg = :n,
                    weighbridge_ticket = coalesce(:k, weighbridge_ticket) WHERE id = :id
                """).param("g", in.grossKg()).param("t", tare).param("n", net).param("k", in.ticket()).param("id", s.id()).update();
        if (diffPct.compareTo(tolerance) > 0 && !Boolean.TRUE.equals(in.reviewedLater())) {
            String reason = "Net weight " + kg(net) + " kg against " + kg(expected) + " kg on the slip (" + diffPct.stripTrailingZeros().toPlainString()
                    + "% off; the limit is " + tolerance.stripTrailingZeros().toPlainString() + "%)."
                    + shortCount(s);
            jdbc.sql("UPDATE sales.loading_slips SET status = 'HELD', hold_reason = :r WHERE id = :id").param("r", reason).param("id", s.id()).update();
            orders.event(s.orderId(), "TRUCK_HELD", null, null, s.slipNo() + " held: " + reason, Map.of("slip", s.slipNo()));
            audit.record("loading_slip.held", "loading_slip", s.id(), null, Map.of("reason", reason));
            notices.held(orders.get(s.orderId()), s.slipNo(), reason);
            orders.slipChanged(s.id());
            return new WeighOutResult(get(s.id()), true, reason, null, List.of());
        }
        return dispatch(get(s.id()), in.at(), null);
    }

    /* ================================================================ the sales manager, for held trucks */

    /** Accepts the weighed load as it is and lets the truck go. */
    public WeighOutResult release(UUID slipId, String note) {
        requireManager();
        SlipView s = lockSlip(slipId);
        if (!"HELD".equals(s.status())) {
            throw new BusinessRuleException("NOT_HELD", "This truck isn't held.");
        }
        requireNote(note);
        orders.event(s.orderId(), "TRUCK_RELEASED", null, null, s.slipNo() + " released: " + note.trim(), Map.of("slip", s.slipNo()));
        audit.record("loading_slip.released", "loading_slip", s.id(), Map.of("status", "HELD"), Map.of("status", "DISPATCHED", "note", note.trim()));
        return dispatch(s, null, note.trim());
    }

    /** Sends the truck back to be loaded again and re-weighed. */
    public SlipView reweigh(UUID slipId, String note) {
        requireManager();
        SlipView s = lockSlip(slipId);
        if (!"HELD".equals(s.status())) {
            throw new BusinessRuleException("NOT_HELD", "This truck isn't held.");
        }
        requireNote(note);
        jdbc.sql("UPDATE sales.loading_slips SET status = 'WEIGHED_IN', gross_kg = NULL, net_kg = NULL, hold_reason = NULL WHERE id = :id")
                .param("id", s.id()).update();
        orders.event(s.orderId(), "TRUCK_REWEIGH", null, null, s.slipNo() + " sent back to load again: " + note.trim(), Map.of("slip", s.slipNo()));
        audit.record("loading_slip.reweigh", "loading_slip", s.id(), Map.of("status", "HELD"), Map.of("status", "WEIGHED_IN", "note", note.trim()));
        orders.slipChanged(s.id());
        return get(s.id());
    }

    /* ================================================================ dispatch and billing */

    /**
     * Weighed out (or loaded, without the weighbridge): the cement is on the truck, so it comes off the plant's stock. Nothing is
     * sold yet: a distributor's own truck is invoiced as the gate lets it out, a Golden Cement truck once the delivery is confirmed.
     */
    private WeighOutResult dispatch(SlipView s, OffsetDateTime at, String releaseNote) {
        OrderView o = orders.get(s.orderId());
        orders.requireFunding(o);
        jdbc.sql("""
                UPDATE sales.loading_slips SET status = 'DISPATCHED', dispatched_at = coalesce(:at, now()), hold_reason = NULL,
                    released_over_tolerance = coalesce(:rel, released_over_tolerance) WHERE id = :id
                """).param("at", at).param("rel", releaseNote).param("id", s.id()).update();
        orders.slipChanged(s.id());
        OrderView now = orders.get(o.id());
        long open = jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND status NOT IN ('DISPATCHED','CANCELLED')")
                .param("o", o.id()).query(Long.class).single();
        String how = s.grossKg() != null ? " weighed out" : " loaded";
        if (open == 0 && Set.of("CONFIRMED", "LOADING").contains(now.status())) {
            boolean waiting = jdbc.sql("""
                    SELECT EXISTS (SELECT 1 FROM sales.loading_slips WHERE order_id = :o AND company_truck AND status = 'DISPATCHED' AND invoice_id IS NULL)
                    """).param("o", o.id()).query(Boolean.class).single();
            orders.move(now, "DISPATCHED", "DISPATCHED", "All trucks" + how
                    + (waiting ? "; Golden Cement deliveries are invoiced once the distributor confirms them" : "; each is invoiced as it leaves the gate"), Map.of());
        } else {
            orders.event(o.id(), "TRUCK_DISPATCHED", now.status(), now.status(), s.slipNo() + (s.companyTruck()
                            ? how + ": a Golden Cement delivery, invoiced once the distributor confirms it"
                            : how + ": invoiced as it leaves the gate"),
                    Map.of("slip", s.slipNo()));
        }
        return new WeighOutResult(get(s.id()), false, null, null, List.of());
    }

    /**
     * Bills one truck's load: bulk by what the weighbridge saw, bags by the bags loaded, at the order's price. Dated {@code at}:
     * when the truck was dispatched, or for a Golden Cement delivery when the distributor confirmed it.
     */
    BillingApi.IntakeResult bill(SlipView s, OrderView o, OffsetDateTime at, String releaseNote, Map<String, Object> extra) {
        List<LineView> lines = orders.lines(o.id());
        LineView product = lines.stream().filter(l -> "PRODUCT".equals(l.kind()) && l.sku().equals(s.sku())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Slip " + s.slipNo() + " has no order line"));
        boolean bulk = "TONNE".equals(s.uom());
        BigDecimal netT = s.netKg().divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
        BigDecimal quantity = bulk ? netT : (s.bagsLoaded() != null ? s.bagsLoaded() : s.quantity());
        List<BillableEvent.DeliveryLine> billed = new ArrayList<>();
        billed.add(new BillableEvent.DeliveryLine(s.sku(), quantity, s.uom(), product.unitPrice(), product.description()));
        // Delivery at the price for the zone of this truck's own site (an order's trucks can go to different sites).
        String zoneSku = s.siteId() == null ? null : jdbc.sql("SELECT 'SVC-HAUL-ZONE-' || zone FROM sales.delivery_sites WHERE id = :s")
                .param("s", s.siteId()).query(String.class).optional().orElse(null);
        lines.stream().filter(l -> "DELIVERY".equals(l.kind())).filter(l -> zoneSku == null || zoneSku.equals(l.sku())).findFirst()
                .or(() -> lines.stream().filter(l -> "DELIVERY".equals(l.kind())).findFirst())
                .ifPresent(d -> billed.add(new BillableEvent.DeliveryLine(d.sku(), bulk ? netT : s.tonnes(), d.uom(), d.unitPrice(), d.description())));
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("loadingSlip", s.slipNo());
        attributes.put("prepaidOrder", !"CREDIT".equals(o.paymentMethod()));
        attributes.put("truck", s.truckSeq());
        if (s.loadingPoint() != null) {
            attributes.put("loadingPoint", s.loadingPoint());
        }
        if (s.driverName() != null) {
            attributes.put("driver", s.driverName());
        }
        if (releaseNote != null) {
            attributes.put("releasedOverTolerance", releaseNote);
        }
        attributes.putAll(extra);
        return billing.ingest(new BillableEvent(new BillableEvent.Source("sales", "LOADING_SLIP", s.slipNo()),
                at != null ? at : clock.now(), o.customerCode(), o.orderNo(), billed,
                // Only a weighed truck carries a net weight to billing: one marked loaded by hand left at the slip's plan.
                new BillableEvent.Weighbridge(s.weighbridgeTicket(), s.grossKg() != null ? s.netKg() : null, s.vehicleReg()), attributes));
    }

    /**
     * The gate let a dispatched truck out: it has left the plant, and the distributor hears it by text. Once the last truck of
     * the order is out, they hear the order is on its way. Said once; a truck not yet dispatched hasn't left on its slip.
     * <p>
     * This is when a distributor's own truck is sold: its invoice is issued now, for what it carries, and only then does it count
     * in the accounts and in sales. If the invoice can't be issued, everything rolls back and the truck stays inside.
     */
    public void left(String ref, OffsetDateTime at) {
        SlipView s = lockSlip(ref);
        if (!"DISPATCHED".equals(s.status()) || s.leftAt() != null) {
            return;
        }
        OrderView o = orders.get(s.orderId());
        String invoiced = null;
        if (!s.companyTruck() && s.invoiceId() == null) {
            orders.requireFunding(o);
            String released = jdbc.sql("SELECT released_over_tolerance FROM sales.loading_slips WHERE id = :id").param("id", s.id())
                    .query(String.class).optional().orElse(null);
            BillingApi.IntakeResult r = bill(s, o, at, released, Map.of());
            // Recorded at an earlier weigh-out but never invoiced (before trucks were invoiced at the gate): issue it now.
            if (r.invoiceId() == null && "DUPLICATE".equals(r.status())) {
                try {
                    r = billing.invoiceDispatch(s.slipNo());
                } catch (RuntimeException ex) {
                    throw new BusinessRuleException("NOT_INVOICED", s.vehicleReg() + " can't leave yet: its invoice couldn't be issued. " + ex.getMessage());
                }
            }
            if (r.invoiceId() == null) {
                throw new BusinessRuleException("NOT_INVOICED", s.vehicleReg() + " can't leave yet: its invoice couldn't be issued. "
                        + String.join(" ", r.warnings() == null ? List.of() : r.warnings()).trim());
            }
            jdbc.sql("UPDATE sales.loading_slips SET invoice_id = :i, invoice_no = :n WHERE id = :id")
                    .param("i", r.invoiceId()).param("n", r.invoiceNo()).param("id", s.id()).update();
            invoiced = r.invoiceNo();
        }
        jdbc.sql("UPDATE sales.loading_slips SET left_at = :at WHERE id = :id").param("at", at).param("id", s.id()).update();
        orders.event(o.id(), "TRUCK_LEFT", o.status(), o.status(), s.slipNo() + " left the plant"
                + (invoiced == null ? "" : " and was invoiced (" + invoiced + ")"), Map.of("slip", s.slipNo()));
        notices.truckLeft(o, get(s.id()));
        long inside = jdbc.sql("""
                SELECT count(*) FROM sales.loading_slips WHERE order_id = :o AND status <> 'CANCELLED' AND (status <> 'DISPATCHED' OR left_at IS NULL)
                """).param("o", o.id()).query(Long.class).single();
        if (inside == 0 && "DISPATCHED".equals(o.status())) {
            notices.dispatched(o);
        }
        orders.slipChanged(s.id());
    }

    /** Links each truck to the invoice that billed it. */
    @ApplicationModuleListener
    void invoiced(BillingEvents.InvoiceIssued e) {
        try {
            BillingApi.InvoiceSnapshot snap = billing.snapshot(e.invoiceId());
            List<String> refs = snap.lines().stream().map(BillingApi.LinePart::sourceRef).filter(r -> r != null && r.startsWith("LS-")).distinct().toList();
            if (refs.isEmpty()) {
                return;
            }
            // The order first, then its trucks: the order a distributor confirming a delivery takes them in, so the two
            // can't deadlock (a deadlock here used to drop the truck's link to its invoice).
            Optional<OrderView> order = snap.orderRef() == null ? Optional.empty() : orders.byNumber(snap.orderRef());
            order.ifPresent(o -> orders.lock(o.id()));
            jdbc.sql("UPDATE sales.loading_slips SET invoice_id = :i, invoice_no = :n WHERE slip_no IN (:refs)")
                    .param("i", e.invoiceId()).param("n", e.invoiceNo()).param("refs", refs).update();
            order.ifPresent(o -> orders.event(o.id(), "INVOICED", o.status(), o.status(),
                    "Invoice " + e.invoiceNo() + " issued", Map.of("invoice", e.invoiceNo(), "total", e.total())));
        } catch (RuntimeException ex) {
            log.warn("Could not link invoice {} to its loading slips: {}", e.invoiceNo(), ex.getMessage());
        }
    }

    /* ================================================================ helpers */

    private SlipView lockSlip(String ref) {
        SlipView s = find(ref);
        return lockSlip(s.id());
    }

    private SlipView lockSlip(UUID id) {
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Loading slip", id));
        return get(id);
    }

    private void requireManager() {
        if (!access.canDecide()) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the sales manager (or their stand-in) releases held trucks.");
        }
    }

    private static void requireNote(String note) {
        if (note == null || note.trim().length() < 3) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Add a note saying why.");
        }
    }

    private static String norm(String reg) {
        return reg == null || reg.isBlank() ? null : reg.replaceAll("[\\s-]", "").toUpperCase();
    }

    private static String kg(BigDecimal v) {
        return Amounts.quantityText(v.setScale(0, RoundingMode.HALF_UP));
    }

    /** " 590 of 600 bags were loaded." when packing counted fewer bags than the slip, so sales sees why the load is light. */
    private static String shortCount(SlipView s) {
        if (!"BAG".equals(s.uom()) || s.bagsLoaded() == null || s.quantity() == null || s.bagsLoaded().compareTo(s.quantity()) >= 0) {
            return "";
        }
        return " " + Amounts.quantityText(s.bagsLoaded()) + " of " + Amounts.quantityText(s.quantity()) + " bags were loaded.";
    }

    Optional<SlipView> optional(UUID id) {
        return jdbc.sql(SLIP_SELECT + " WHERE l.id = :id").param("id", id).query(SlipView.class).optional();
    }

    /* ================================================================ shapes */

    public record WeighIn(String vehicleReg, BigDecimal tareKg, String ticket, OffsetDateTime at) {
    }

    public record Loaded(BigDecimal bagsLoaded, Integer loadingPoint, OffsetDateTime at) {
    }

    /** {@code reviewedLater}: typed by hand at the weighbridge and reviewed by its supervisor, so never held for its weight. */
    public record WeighOut(BigDecimal grossKg, BigDecimal tareKg, String ticket, OffsetDateTime at, Boolean reviewedLater) {

        public WeighOut(BigDecimal grossKg, BigDecimal tareKg, String ticket, OffsetDateTime at) {
            this(grossKg, tareKg, ticket, at, null);
        }
    }

    public record WeighOutResult(SlipView slip, boolean held, String holdReason, String invoiceNo, List<String> warnings) {
    }

    public record GateCheck(SlipView slip, String orderNo, String customerName, String customerCode, java.time.LocalDate scheduledDate,
                            Integer loadingPoint, boolean mayEnter, List<String> problems, com.pms.finance.sales.LoadingApi.Payment payment) {
    }
}
