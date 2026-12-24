package com.pms.finance.sales.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.SlipView;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Golden Cement truck delivers to the distributor's site, so its load is invoiced when the distributor confirms the delivery,
 * not as it leaves the plant. The driver's report starts the clock: with no confirmation within the set hours (or, with no report
 * at all, the days after which a dispatched order counts as delivered), it is invoiced anyway and the distributor is told.
 */
@Service
@Transactional
class CompanyDeliveries {

    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK);

    /** Company trucks out of the plant whose delivery isn't confirmed yet. */
    static final String AWAITING = "l.company_truck AND l.status = 'DISPATCHED' AND l.delivery_confirmed_at IS NULL";

    private final JdbcClient jdbc;
    private final LoadingService loading;
    private final OrderService orders;
    private final SalesAccess access;
    private final SalesNotices notices;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final AuditService audit;

    CompanyDeliveries(JdbcClient jdbc, LoadingService loading, OrderService orders, SalesAccess access, SalesNotices notices,
                      SettingsService settings, FinanceClock clock, AuditService audit) {
        this.jdbc = jdbc;
        this.loading = loading;
        this.orders = orders;
        this.access = access;
        this.notices = notices;
        this.settings = settings;
        this.clock = clock;
        this.audit = audit;
    }

    /** The driver recorded the delivery at the site. The invoice waits for the distributor, or for the hours to run out. */
    void driverReported(UUID slipId, String receivedBy, OffsetDateTime at, String note) {
        SlipView s = lock(slipId);
        OffsetDateTime when = at != null ? at : clock.now();
        String by = receivedBy == null || receivedBy.isBlank() ? null : receivedBy.strip();
        if (!awaiting(s)) {
            // Billed already (a distributor's own truck, or a company load invoiced before this change): the old way.
            jdbc.sql("UPDATE sales.loading_slips SET received_at = coalesce(received_at, :at), driver_delivered_at = coalesce(driver_delivered_at, :at),"
                            + " driver_received_by = coalesce(driver_received_by, :by) WHERE id = :id AND status = 'DISPATCHED'")
                    .param("at", when).param("by", by).param("id", s.id()).update();
            orders.event(s.orderId(), "DELIVERED_TO_SITE", null, null, "Slip " + s.slipNo() + " delivered by company truck " + s.vehicleReg()
                    + (by == null ? "" : ": received by " + by) + (note == null || note.isBlank() ? "" : ". " + note.strip()), Map.of("slip", s.slipNo()));
            deliverIfAllReceived(s.orderId(), "Delivered by company truck" + (by == null ? "" : ": received by " + by));
            return;
        }
        if (s.driverDeliveredAt() != null) {
            return; // said once
        }
        jdbc.sql("UPDATE sales.loading_slips SET driver_delivered_at = :at, driver_received_by = :by WHERE id = :id")
                .param("at", when).param("by", by).param("id", s.id()).update();
        String invoiceBy = WHEN.format(when.plusHours(hours()).atZoneSameInstant(ACCRA));
        OrderView o = orders.get(s.orderId());
        orders.event(o.id(), "DELIVERED_TO_SITE", o.status(), o.status(), "Slip " + s.slipNo() + " delivered by company truck " + s.vehicleReg()
                        + (by == null ? "" : ": received by " + by) + (note == null || note.isBlank() ? "" : ". " + note.strip())
                        + ". Waiting for the distributor to confirm; invoiced then, or automatically on " + invoiceBy + ".",
                Map.of("slip", s.slipNo()));
        audit.record("loading_slip.driver_delivered", "loading_slip", s.id(), null,
                Map.of("receivedBy", by == null ? "" : by, "at", when.toString()));
        notices.deliveryToConfirm(o, loading.get(s.id()), by, invoiceBy);
        orders.slipChanged(s.id());
    }

    /** The distributor confirms one Golden Cement truck's delivery: it is invoiced now. */
    SlipView confirm(UUID orderId, UUID slipId) {
        OrderView o = ownOrder(orderId);
        SlipView s = lock(slipId);
        if (!s.orderId().equals(o.id())) {
            throw NotFoundException.of("Loading slip", slipId);
        }
        if (!s.companyTruck()) {
            throw new BusinessRuleException("NOT_COMPANY_TRUCK", "Only a Golden Cement truck's delivery is confirmed here. Your own truck was invoiced as it left.");
        }
        if (!"DISPATCHED".equals(s.status())) {
            throw new BusinessRuleException("NOT_DISPATCHED", "This truck hasn't left the plant yet.");
        }
        if (s.deliveryConfirmedAt() != null) {
            throw new BusinessRuleException("ALREADY_CONFIRMED", "This delivery is already confirmed.");
        }
        String by = access.user().label();
        settle(s, o, by, false);
        deliverIfAllReceived(o.id(), "Every delivery confirmed by " + by);
        return loading.get(s.id());
    }

    /** "Confirm receipt" of the whole order: every Golden Cement truck still waiting is confirmed and invoiced first. */
    OrderView confirmReceipt(UUID orderId) {
        OrderView o = ownOrder(orderId);
        if (!"DISPATCHED".equals(o.status())) {
            throw new BusinessRuleException("NOT_DISPATCHED", "Receipt is confirmed once every truck has left the plant.");
        }
        String by = access.user().label();
        waiting(o.id()).forEach(id -> settle(lock(id), o, by, false));
        return orders.confirmReceipt(orderId);
    }

    /**
     * Invoices company deliveries nobody confirmed: the set hours after the driver's report or, with no report, the days after
     * which a dispatched order counts as delivered. Run by the sales jobs, one slip per transaction.
     */
    List<UUID> overdue() {
        return jdbc.sql("""
                SELECT l.id FROM sales.loading_slips l
                WHERE %s AND ((l.driver_delivered_at IS NOT NULL AND l.driver_delivered_at <= now() - make_interval(hours => :h))
                           OR (l.driver_delivered_at IS NULL AND l.dispatched_at <= now() - make_interval(days => :d)))
                ORDER BY l.dispatched_at LIMIT 200
                """.formatted(AWAITING)).param("h", hours()).param("d", settings.integer(SettingKey.SALES_AUTO_DELIVERED_DAYS))
                .query(UUID.class).list();
    }

    void autoConfirm(UUID slipId) {
        SlipView s = lock(slipId);
        if (!awaiting(s)) {
            return;
        }
        OrderView o = orders.get(s.orderId());
        String why = s.driverDeliveredAt() != null
                ? "Automatically, " + hours() + " hours after the driver's report"
                : "Automatically, " + settings.integer(SettingKey.SALES_AUTO_DELIVERED_DAYS) + " days after dispatch";
        String invoiceNo = settle(s, o, why, true);
        notices.deliveryInvoicedUnconfirmed(o, loading.get(s.id()), invoiceNo);
        deliverIfAllReceived(o.id(), "Every delivery invoiced (" + why.toLowerCase(Locale.ROOT) + ")");
    }

    /* ================================================================ helpers */

    /** Confirms the delivery and bills it, dated now. Returns the invoice number, if one could be issued. */
    private String settle(SlipView s, OrderView o, String by, boolean automatic) {
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE sales.loading_slips SET delivery_confirmed_at = :at, delivery_confirmed_by = :by, delivery_auto_confirmed = :auto,
                    received_at = coalesce(received_at, :at) WHERE id = :id
                """).param("at", now).param("by", by).param("auto", automatic).param("id", s.id()).update();
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("companyTruck", true);
        extra.put("deliveryConfirmedBy", by);
        if (automatic) {
            extra.put("invoicedWithoutConfirmation", true);
        }
        List<String> released = jdbc.sql("SELECT released_over_tolerance FROM sales.loading_slips WHERE id = :id").param("id", s.id())
                .query(String.class).list();
        BillingApi.IntakeResult r = loading.bill(s, o, now, released.isEmpty() ? null : released.getFirst(), extra);
        if (r.invoiceId() != null) {
            jdbc.sql("UPDATE sales.loading_slips SET invoice_id = coalesce(invoice_id, :i), invoice_no = coalesce(invoice_no, :n) WHERE id = :id")
                    .param("i", r.invoiceId()).param("n", r.invoiceNo()).param("id", s.id()).update();
        }
        String invoice = r.invoiceNo() != null ? "invoice " + r.invoiceNo()
                : "invoice waiting in Billing" + (r.warnings() == null || r.warnings().isEmpty() ? "" : " (" + String.join(" ", r.warnings()).trim() + ")");
        orders.event(o.id(), automatic ? "DELIVERY_AUTO_INVOICED" : "DELIVERY_CONFIRMED", null, null, automatic
                        ? s.slipNo() + " invoiced without the distributor's confirmation (" + by.toLowerCase(Locale.ROOT) + "): " + invoice
                        : s.slipNo() + " delivery confirmed by " + by + ": " + invoice,
                Map.of("slip", s.slipNo()));
        audit.record(automatic ? "loading_slip.delivery_auto_invoiced" : "loading_slip.delivery_confirmed", "loading_slip", s.id(), null,
                Map.of("by", by, "invoice", r.invoiceNo() == null ? "" : r.invoiceNo()));
        orders.slipChanged(s.id());
        return r.invoiceNo();
    }

    private void deliverIfAllReceived(UUID orderId, String note) {
        OrderView o = orders.lock(orderId);
        boolean allReceived = jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM sales.loading_slips WHERE order_id = :o AND status <> 'CANCELLED' AND received_at IS NULL)")
                .param("o", o.id()).query(Boolean.class).single();
        if ("DISPATCHED".equals(o.status()) && allReceived) {
            orders.deliver(o, note);
        }
    }

    private List<UUID> waiting(UUID orderId) {
        return jdbc.sql("SELECT l.id FROM sales.loading_slips l WHERE l.order_id = :o AND " + AWAITING + " ORDER BY l.truck_seq")
                .param("o", orderId).query(UUID.class).list();
    }

    private OrderView ownOrder(UUID orderId) {
        OrderView o = orders.lock(orderId);
        if (!access.isPortal() || !o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", orderId);
        }
        access.requireOwnOrder(orderId, o.createdBy());
        return o;
    }

    private static boolean awaiting(SlipView s) {
        return s.companyTruck() && "DISPATCHED".equals(s.status()) && s.deliveryConfirmedAt() == null;
    }

    private SlipView lock(UUID id) {
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Loading slip", id));
        return loading.get(id);
    }

    private int hours() {
        return Math.max(1, settings.integer(SettingKey.SALES_DELIVERY_AUTO_INVOICE_HOURS));
    }
}
