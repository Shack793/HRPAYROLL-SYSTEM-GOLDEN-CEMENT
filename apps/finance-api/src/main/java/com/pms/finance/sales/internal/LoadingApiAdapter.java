package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.sales.LoadingApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The plant's view of loading slips; the sales rules themselves stay in {@link LoadingService}. */
@Component
@Transactional
class LoadingApiAdapter implements LoadingApi {

    static final String SELECT = """
            SELECT l.id, l.slip_no, l.token, l.order_id, o.order_no, o.status AS order_status, o.collection, o.customer_id,
                   c.name AS customer_name, c.code AS customer_code, l.truck_seq, l.sku,
                   coalesce((SELECT ol.description FROM sales.order_lines ol WHERE ol.order_id = l.order_id AND ol.sku = l.sku
                             AND ol.kind = 'PRODUCT' LIMIT 1), l.sku) AS product,
                   l.quantity, l.uom, l.tonnes, l.status, l.vehicle_reg, l.driver_name, l.driver_phone, l.loading_point,
                   coalesce(l.collect_on, o.scheduled_date) AS scheduled_date, l.tare_kg, l.gross_kg, l.net_kg, l.bags_loaded, l.weighbridge_ticket, l.hold_reason,
                   l.weighed_in_at, l.loaded_at, l.dispatched_at, l.invoice_no, l.loaded_by_name AS loaded_by
            FROM sales.loading_slips l
            JOIN sales.orders o ON o.id = l.order_id
            JOIN customers.customers c ON c.id = o.customer_id
            """;

    private final JdbcClient jdbc;
    private final LoadingService loading;
    private final OrderService orders;
    private final SalesNotices notices;
    private final FinanceClock clock;
    private final SalesAccess access;

    LoadingApiAdapter(JdbcClient jdbc, LoadingService loading, OrderService orders, SalesNotices notices, FinanceClock clock,
                      SalesAccess access) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.loading = loading;
        this.orders = orders;
        this.notices = notices;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Slip> find(String ref) {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(SELECT + " WHERE l.slip_no = :r OR l.token = :r").param("r", LoadingApi.reference(ref)).query(Slip.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Slip> slip(UUID slipId) {
        return jdbc.sql(SELECT + " WHERE l.id = :id").param("id", slipId).query(Slip.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Slip portalSlip(UUID slipId) {
        if (!access.isPortal()) {
            throw NotFoundException.of("Loading slip", slipId);
        }
        Slip s = slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        String createdBy = jdbc.sql("SELECT created_by FROM sales.orders WHERE id = :o").param("o", s.orderId()).query(String.class).single();
        access.requirePortalOrder(s.orderId(), s.customerId(), s.orderStatus(), createdBy);
        return s;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Slip> openSlipsForVehicle(String vehicleReg) {
        String key = key(vehicleReg);
        if (key == null || key.length() < 3) {
            return List.of();
        }
        return jdbc.sql(SELECT + """
                 WHERE regexp_replace(upper(l.vehicle_reg), '[\\s-]', '', 'g') = :k
                   AND l.status IN ('ISSUED','WEIGHED_IN','LOADED','HELD') AND o.status IN ('CONFIRMED','LOADING')
                 ORDER BY (l.status <> 'ISSUED' AND l.weighed_in_at > :since) DESC,
                          (coalesce(l.collect_on, o.scheduled_date, :today) > :today),
                          CASE WHEN coalesce(l.collect_on, o.scheduled_date, :today) <= :today THEN coalesce(l.collect_on, o.scheduled_date, :today) END DESC NULLS LAST,
                          coalesce(l.collect_on, o.scheduled_date), l.created_at, o.order_no, l.truck_seq
                 LIMIT 20""")
                .param("k", key).param("since", clock.now().minusHours(48)).param("today", clock.today()).query(Slip.class).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Slip> search(String text, int limit) {
        int n = Math.max(1, Math.min(limit, 20));
        String q = text == null ? "" : text.strip();
        if (q.isEmpty()) {
            return jdbc.sql(SELECT + """
                     WHERE l.status IN ('ISSUED','WEIGHED_IN','LOADED','HELD') AND o.status IN ('CONFIRMED','LOADING')
                     ORDER BY (o.status = 'LOADING') DESC, (l.status <> 'ISSUED') DESC, coalesce(l.collect_on, o.scheduled_date), l.slip_no LIMIT :n""")
                    .param("n", n).query(Slip.class).list();
        }
        String reg = key(q);
        return jdbc.sql(SELECT + """
                 WHERE strpos(lower(l.slip_no), lower(:q)) > 0 OR l.token = :q OR strpos(lower(o.order_no), lower(:q)) > 0
                    OR strpos(lower(c.name), lower(:q)) > 0 OR strpos(lower(coalesce(l.driver_name, '')), lower(:q)) > 0
                    OR (length(:reg) >= 2 AND strpos(regexp_replace(upper(coalesce(l.vehicle_reg, '')), '[\\s-]', '', 'g'), :reg) > 0)
                 ORDER BY CASE WHEN l.status IN ('ISSUED','WEIGHED_IN','LOADED','HELD') THEN 0 WHEN l.status = 'DISPATCHED' THEN 1 ELSE 2 END,
                          (upper(l.slip_no) = upper(:q)) DESC, l.dispatched_at DESC NULLS LAST, coalesce(l.collect_on, o.scheduled_date) DESC NULLS LAST, l.slip_no DESC
                 LIMIT :n""")
                .param("q", q).param("reg", reg).param("n", n).query(Slip.class).list();
    }

    @Override
    @Transactional(readOnly = true)
    public GateCheck gate(String ref) {
        LoadingService.GateCheck g = loading.gate(ref);
        Slip slip = slip(g.slip().id()).orElseThrow();
        // The plant has no business with the money: the payment's figures stay with sales and finance, and the reason is said plainly.
        List<String> problems = new java.util.ArrayList<>(g.problems().stream()
                .map(p -> p.equals(g.payment().message()) ? notCleared(g.payment().status()) : p).toList());
        if (!g.payment().cleared() && !problems.contains(notCleared(g.payment().status()))) {
            problems.add(notCleared(g.payment().status()));
        }
        // A slip without a truck is already refused by sales' own check ("No truck is named on this slip yet. …").
        return new GateCheck(slip, problems.isEmpty(), problems, g.payment().cleared());
    }

    /** Why sales hasn't cleared a load, without its figures. */
    static String notCleared(String status) {
        return "ON_HOLD".equals(status) ? "Sales hasn't cleared this load: the customer's account is on hold. Send the driver to the sales office."
                : "Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.";
    }

    /** A load refused for its payment reaches the plant without the payment's figures. */
    private static <T> T plainly(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (BusinessRuleException e) {
            if ("PAYMENT_NOT_CLEARED".equals(e.code())) {
                throw new BusinessRuleException("PAYMENT_NOT_CLEARED", notCleared(e.getMessage() != null && e.getMessage().contains("on hold") ? "ON_HOLD" : "NOT_PAID"));
            }
            throw e;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Slip> expected(LocalDate day) {
        return jdbc.sql(SELECT + """
                 WHERE (coalesce(l.collect_on, o.scheduled_date) <= :d AND o.status IN ('CONFIRMED','LOADING') AND l.status IN ('ISSUED','WEIGHED_IN','LOADED','HELD'))
                    OR (l.status = 'DISPATCHED' AND l.dispatched_at >= :from AND l.dispatched_at < :to)
                 ORDER BY l.loading_point NULLS LAST, coalesce(l.collect_on, o.scheduled_date), o.order_no, l.truck_seq""")
                .param("d", day).param("from", day.atStartOfDay(java.time.ZoneId.of("Africa/Accra")).toOffsetDateTime())
                .param("to", day.plusDays(1).atStartOfDay(java.time.ZoneId.of("Africa/Accra")).toOffsetDateTime())
                .query(Slip.class).list();
    }

    @Override
    public Slip weighedIn(String ref, String vehicleReg, BigDecimal tareKg, String ticketNo, OffsetDateTime at) {
        Sales.SlipView s = plainly(() -> loading.weighedIn(ref, new LoadingService.WeighIn(vehicleReg, tareKg, ticketNo, at)));
        return slip(s.id()).orElseThrow();
    }

    @Override
    public Slip weighInWithdrawn(String ref, String reason) {
        Sales.SlipView s = loading.weighInWithdrawn(ref, reason);
        return slip(s.id()).orElseThrow();
    }

    @Override
    public Slip loaded(String ref, BigDecimal bagsLoaded) {
        Sales.SlipView s = loading.loadedAtBay(ref, bagsLoaded);
        return slip(s.id()).orElseThrow();
    }

    @Override
    public Slip truckBrokeDown(String ref, String vehicleReg, String reason) {
        Sales.SlipView s = loading.truckBrokeDown(ref, vehicleReg, reason);
        return slip(s.id()).orElseThrow();
    }

    @Override
    public Slip loadUndone(String ref, String reason) {
        Sales.SlipView s = loading.loadUndone(ref, reason);
        return slip(s.id()).orElseThrow();
    }

    @Override
    public Slip dispatchedAtExit(String ref, OffsetDateTime at) {
        Sales.SlipView s = plainly(() -> loading.dispatchedAtExit(ref, at));
        return slip(s.id()).orElseThrow();
    }

    @Override
    public WeighOut weighedOut(String ref, BigDecimal grossKg, BigDecimal tareKg, String ticketNo, OffsetDateTime at) {
        LoadingService.WeighOutResult r = plainly(() -> loading.weighedOut(ref, new LoadingService.WeighOut(grossKg, tareKg, ticketNo, at)));
        return new WeighOut(slip(r.slip().id()).orElseThrow(), r.held(), r.holdReason(), r.invoiceNo());
    }

    @Override
    public void left(String ref, OffsetDateTime at) {
        loading.left(ref, at);
    }

    @Override
    @Transactional
    public void entered(UUID slipId, OffsetDateTime at) {
        jdbc.sql("UPDATE sales.loading_slips SET entered_at = coalesce(entered_at, :at) WHERE id = :id").param("at", at).param("id", slipId).update();
        // Nobody sends an order for loading: the first of its trucks the gate lets in starts it.
        slip(slipId).ifPresent(s -> {
            Sales.OrderView o = orders.lock(s.orderId());
            if ("CONFIRMED".equals(o.status())) {
                orders.startLoading(o, s.slipNo(), (s.vehicleReg() == null ? s.slipNo() : s.vehicleReg() + " on " + s.slipNo()) + " let in at the gate");
            }
        });
    }

    @Override
    public Slip assignCompanyTruck(UUID orderId, String vehicleReg, String driverName, String driverPhone) {
        Sales.OrderView o = orders.lock(orderId);
        if (!"DELIVERY".equals(o.collection())) {
            throw new BusinessRuleException("PICKUP_ORDER", "Order " + o.orderNo() + " is collected by the distributor, not delivered.");
        }
        if (!java.util.Set.of("CONFIRMED", "LOADING").contains(o.status())) {
            throw new BusinessRuleException("ORDER_NOT_CONFIRMED", "Order " + o.orderNo() + " is " + OrderService.label(o.status()) + ".");
        }
        String reg = vehicleReg == null ? null : vehicleReg.strip().toUpperCase();
        if (reg == null || reg.isEmpty()) {
            throw new BusinessRuleException("REG_REQUIRED", "Name the truck.");
        }
        List<Map<String, Object>> taken = jdbc.sql("""
                SELECT slip_no FROM sales.loading_slips WHERE order_id = :o AND status NOT IN ('CANCELLED','DISPATCHED')
                  AND regexp_replace(upper(vehicle_reg), '[\\s-]', '', 'g') = :k
                """).param("o", orderId).param("k", key(reg)).query().listOfRows();
        if (!taken.isEmpty()) {
            return find((String) taken.getFirst().get("slip_no")).orElseThrow(); // booked twice: the same slip
        }
        UUID slipId = jdbc.sql("""
                SELECT id FROM sales.loading_slips WHERE order_id = :o AND status = 'ISSUED' AND vehicle_reg IS NULL
                ORDER BY truck_seq LIMIT 1 FOR UPDATE
                """).param("o", orderId).query(UUID.class).optional()
                .orElseThrow(() -> new BusinessRuleException("ALL_TRUCKS_NAMED", "Every truck on order " + o.orderNo() + " is already booked."));
        jdbc.sql("UPDATE sales.loading_slips SET truck_id = NULL, vehicle_reg = :r, driver_name = :d, driver_phone = :p WHERE id = :id")
                .param("r", reg).param("d", driverName).param("p", driverPhone).param("id", slipId).update();
        orders.event(orderId, "TRUCKS_ASSIGNED", o.status(), o.status(), "Company truck " + reg + " booked to deliver", Map.of("truck", reg));
        notices.driverSlip(o, slipId);
        orders.slipChanged(slipId);
        return slip(slipId).orElseThrow();
    }

    @Override
    public void schedulePickup(UUID slipId, OffsetDateTime pickupAt) {
        var s=slip(slipId).orElseThrow(()->NotFoundException.of("Loading slip",slipId));
        var o=orders.lock(s.orderId());
        if (!"ISSUED".equals(s.status()) || pickupAt==null || pickupAt.isBefore(java.time.OffsetDateTime.now())
                || (o.pickupDeadline()!=null && pickupAt.isAfter(o.pickupDeadline())))
            throw new BusinessRuleException("PICKUP_TIME", "Choose a pickup time before the order's collection deadline for an unused truck slip.");
        jdbc.sql("UPDATE sales.loading_slips SET pickup_at=:at WHERE id=:id").param("at",pickupAt).param("id",slipId).update();
        orders.slipChanged(slipId);
    }

    @Override
    public void releaseCompanyTruck(UUID slipId, String vehicleReg) {
        Slip s = slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        if (!"ISSUED".equals(s.status()) || s.vehicleReg() == null || !key(s.vehicleReg()).equals(key(vehicleReg))) {
            return; // already used, or another truck: leave it
        }
        if (jdbc.sql("SELECT count(*) FROM weighbridge.gate_passes WHERE slip_id=:id AND broke_down_at IS NULL").param("id",slipId).query(Long.class).single()>0)
            throw new BusinessRuleException("TRUCK_ALREADY_ADMITTED", "This truck has entered the gate. Its appointment cannot be changed.");
        jdbc.sql("UPDATE sales.loading_slips SET vehicle_reg = NULL, driver_name = NULL, driver_phone = NULL, token=encode(gen_random_bytes(16),'hex'), pickup_at=NULL WHERE id = :id AND status = 'ISSUED'")
                .param("id", slipId).update();
        orders.event(s.orderId(), "TRUCKS_ASSIGNED", s.orderStatus(), s.orderStatus(), "Company truck " + s.vehicleReg() + " no longer booked",
                Map.of("slip", s.slipNo()));
        orders.slipChanged(slipId);
    }

    @Override
    public void loadTransferred(String slipNo, String fromReg, String toReg, String reason) {
        find(slipNo).ifPresent(s -> orders.event(s.orderId(), "TRUCK_REPLACED", s.orderStatus(), s.orderStatus(),
                "Slip " + s.slipNo() + ": company truck " + fromReg + " replaced by " + toReg + (reason == null ? "" : ", " + reason),
                Map.of("slip", s.slipNo(), "from", String.valueOf(fromReg), "to", String.valueOf(toReg))));
    }

    @Override
    public void deliveredToSite(String slipNo, String receivedBy, OffsetDateTime at, String note) {
        find(slipNo).ifPresent(s -> {
            jdbc.sql("UPDATE sales.loading_slips SET received_at = coalesce(received_at, :at) WHERE id = :id AND status = 'DISPATCHED'")
                    .param("at", at).param("id", s.id()).update();
            orders.event(s.orderId(), "DELIVERED_TO_SITE", s.orderStatus(), s.orderStatus(),
                    "Slip " + s.slipNo() + " delivered by company truck " + s.vehicleReg() + ": received by " + receivedBy
                            + (note == null ? "" : ". " + note),
                    Map.of("slip", s.slipNo(), "receivedBy", receivedBy));
            Sales.OrderView o = orders.lock(s.orderId());
            boolean allReceived = jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM sales.loading_slips WHERE order_id = :o AND status <> 'CANCELLED'"
                    + " AND received_at IS NULL)").param("o", o.id()).query(Boolean.class).single();
            if ("DISPATCHED".equals(o.status()) && allReceived) {
                orders.deliver(o, "Delivered by company truck: received by " + receivedBy);
            }
        });
    }

    static String key(String reg) {
        return reg == null ? null : reg.replaceAll("[\\s-]", "").toUpperCase();
    }
}
