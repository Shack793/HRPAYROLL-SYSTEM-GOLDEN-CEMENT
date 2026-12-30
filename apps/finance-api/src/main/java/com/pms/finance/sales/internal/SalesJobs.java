package com.pms.finance.sales.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalEvents;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.sales.internal.Sales.OrderView;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps orders moving without anyone pressing a button: an order waiting for money is confirmed
 * the moment the money arrives, dispatched orders are marked delivered after a few days, paid
 * orders are closed, and the sales manager hears about orders waiting too long.
 */
@Component
class SalesJobs {

    private static final Logger log = LoggerFactory.getLogger(SalesJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Sales desk");

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final BillingApi billing;
    private final com.pms.finance.receivables.ReceivablesApi receipts;
    private final com.pms.finance.creditcontrol.CreditControlApi credit;
    private final SettingsService settings;
    private final NotificationsApi notifications;
    private final SalesNotices notices;
    private final FinanceProperties properties;
    private final TransactionTemplate tx;
    private final CompanyDeliveries deliveries;

    SalesJobs(JdbcClient jdbc, OrderService orders, BillingApi billing, SettingsService settings, NotificationsApi notifications,
              SalesNotices notices, FinanceProperties properties, PlatformTransactionManager txManager, com.pms.finance.receivables.ReceivablesApi receipts,
              com.pms.finance.creditcontrol.CreditControlApi credit, CompanyDeliveries deliveries) {
        this.jdbc = jdbc;
        this.deliveries = deliveries;
        this.orders = orders;
        this.billing = billing;
        this.receipts=receipts;
        this.credit=credit;
        this.settings = settings;
        this.notifications = notifications;
        this.notices = notices;
        this.properties = properties;
        // Each order in its own transaction: one that fails doesn't undo the others (or the listener's own work).
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /* ------------------------------------------------------------ money arrived: try held orders again */

    /** Account customers choosing bank/MoMo prepayment also settle their dispatched loads from cleared deposits. */
    @ApplicationModuleListener
    void prepaidAccountInvoice(BillingEvents.InvoiceIssued e){
        if(!"ACCOUNT".equals(e.accountType()))return;
        var invoice=billing.snapshot(e.invoiceId());
        BigDecimal eligible=BigDecimal.ZERO;
        for(var line:invoice.lines()){
            if(line.sourceRef()!=null&&jdbc.sql("SELECT count(*) FROM sales.loading_slips s JOIN sales.orders o ON o.id=s.order_id WHERE s.slip_no=:ref AND o.customer_id=:c AND o.payment_method<>'CREDIT'").param("ref",line.sourceRef()).param("c",e.customerId()).query(Long.class).single()>0)
                eligible=eligible.add(line.net()).add(line.tax());
        }
        // Money held for another paid order stays with it: only what no other order holds pays this invoice.
        List<String> own=jdbc.sql("SELECT order_ref FROM billing.invoice_lines WHERE invoice_id=:i AND order_ref IS NOT NULL UNION SELECT order_ref FROM billing.invoices WHERE id=:i AND order_ref IS NOT NULL")
                .param("i",e.invoiceId()).query(String.class).list();
        BigDecimal free=receipts.depositBalance(e.customerId()).subtract(credit.reservedDepositsForOtherOrders(e.customerId(),own));
        BigDecimal take=eligible.subtract(invoice.header().paidTotal()).max(BigDecimal.ZERO).min(invoice.header().balance()).min(free);
        if(take.signum()>0){
            BigDecimal amount=take;
            CurrentUserProvider.runAs(ACTOR,()->receipts.applyDeposits(e.customerId(),List.of(new com.pms.finance.receivables.ReceivablesApi.Allocation(e.invoiceId(),amount))));
        }
    }

    @ApplicationModuleListener
    void receipt(ReceivablesEvents.ReceiptPosted e) {
        recheckCustomer(e.customerId());
    }

    @ApplicationModuleListener
    void deposits(ReceivablesEvents.DepositsChanged e) {
        recheckCustomer(e.customerId());
    }

    @ApplicationModuleListener
    void settled(BillingEvents.InvoiceSettled e) {
        recheckCustomer(e.customerId());
    }

    /** Accounts released a hold: the customer's held orders are checked again at once, not at the next quarter hour. */
    @ApplicationModuleListener
    void holdReleased(com.pms.finance.creditcontrol.CreditControlApi.CreditStatusChanged e) {
        if ("RELEASED".equals(e.status())) {
            recheckCustomer(e.customerId());
        }
    }

    /** Finance approved a credit override: the held order it names can go ahead. */
    @ApplicationModuleListener
    void override(ApprovalEvents.Decided e) {
        if (!ActionTypes.CREDIT_OVERRIDE.equals(e.actionType()) || !"APPROVED".equalsIgnoreCase(e.outcome()) || e.subjectRef() == null) {
            return;
        }
        String[] parts = e.subjectRef().trim().split("\\s+");
        List<UUID> ids = jdbc.sql("""
                SELECT o.id FROM sales.orders o JOIN customers.customers c ON c.id = o.customer_id
                WHERE o.status = 'CREDIT_HOLD' AND (o.order_no = :ref OR (CAST(:ref AS text) IS NULL AND c.code = :code))
                """).param("ref", parts.length > 1 ? parts[1] : null).param("code", parts[0]).query(UUID.class).list();
        ids.forEach(this::recheck);
    }

    private void recheckCustomer(UUID customerId) {
        if (SeedFlag.active() || customerId == null) {
            return;
        }
        jdbc.sql("SELECT id FROM sales.orders WHERE customer_id = :c AND status = 'CREDIT_HOLD' ORDER BY submitted_at")
                .param("c", customerId).query(UUID.class).list().forEach(this::recheck);
    }

    private void recheck(UUID orderId) {
        try {
            CurrentUserProvider.runAs(ACTOR, () -> tx.executeWithoutResult(s -> orders.recheckAsSystem(orderId)));
        } catch (RuntimeException ex) {
            log.warn("Could not re-check held order {}: {}", orderId, ex.getMessage());
        }
    }

    /** A safety net for holds the events missed (for example money posted while the service was down). */
    @Scheduled(cron = "0 */15 * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.credit-holds")
    public void recheckHolds() {
        if (!properties.jobs().enabled()) {
            return;
        }
        jdbc.sql("SELECT id FROM sales.orders WHERE status = 'CREDIT_HOLD' ORDER BY submitted_at LIMIT 200").query(UUID.class).list()
                .forEach(this::recheck);
    }

    @Scheduled(cron = "0 * * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.pickup-expiry")
    public void expirePickups() {
        if (!properties.jobs().enabled()) return;
        // A truck that missed its own 48 hours goes first, on its own; the order's other trucks keep their days.
        jdbc.sql("""
                SELECT l.id FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                WHERE l.status = 'ISSUED' AND l.expired_at IS NULL AND l.collect_by <= now() AND o.pickup_expired_at IS NULL
                  AND o.status IN ('CONFIRMED','LOADING') AND o.payment_method <> 'CREDIT' AND o.transport_source <> 'COMPANY'
                ORDER BY l.collect_by LIMIT 200
                """).query(UUID.class).list().forEach(id -> run(() -> orders.expireTruck(id), id));
        // Golden Cement's own trucks deliver company-transport orders: the plant books them, so those never run out.
        jdbc.sql("SELECT id FROM sales.orders WHERE pickup_deadline <= now() AND pickup_expired_at IS NULL AND status IN ('SUBMITTED','CREDIT_HOLD','CONFIRMED','LOADING') AND transport_source <> 'COMPANY' LIMIT 200")
                .query(UUID.class).list().forEach(id -> run(() -> orders.expirePickup(id), id));
    }

    /* ------------------------------------------------------------ delivered and closed */

    @Scheduled(cron = "0 20 * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.deliver-close")
    public void deliverAndClose() {
        if (!properties.jobs().enabled()) {
            return;
        }
        int days = settings.integer(SettingKey.SALES_AUTO_DELIVERED_DAYS);
        List<UUID> arrived = jdbc.sql("""
                SELECT o.id FROM sales.orders o WHERE o.status = 'DISPATCHED'
                  AND NOT EXISTS (SELECT 1 FROM sales.loading_slips l WHERE l.order_id = o.id AND l.status = 'DISPATCHED'
                                  AND l.dispatched_at > now() - make_interval(days => :d))
                  AND NOT EXISTS (SELECT 1 FROM sales.loading_slips l WHERE l.order_id = o.id AND %s)
                LIMIT 200
                """.formatted(CompanyDeliveries.AWAITING)).param("d", days).query(UUID.class).list();
        for (UUID id : arrived) {
            run(() -> {
                OrderView o = orders.lock(id);
                if ("DISPATCHED".equals(o.status())) {
                    orders.deliver(o, "Marked delivered " + days + " days after dispatch (no receipt confirmation or claim)");
                }
            }, id);
        }
        List<OrderView> delivered = jdbc.sql(OrderService.SELECT + " WHERE o.status = 'DELIVERED' LIMIT 300").query(OrderView.class).list();
        for (OrderView o : delivered) {
            List<BillingApi.InvoiceBalance> invoices = billing.invoicesForOrder(o.orderNo());
            boolean paid = !invoices.isEmpty() && invoices.stream().allMatch(i -> i.balance().compareTo(BigDecimal.ZERO) <= 0
                    || "VOID".equals(i.status()));
            long openClaims = jdbc.sql("SELECT count(*) FROM sales.claims WHERE order_id = :o AND status = 'OPEN'").param("o", o.id())
                    .query(Long.class).single();
            if (paid && openClaims == 0) {
                run(() -> {
                    OrderView now = orders.lock(o.id());
                    if ("DELIVERED".equals(now.status())) {
                        orders.move(now, "CLOSED", "CLOSED", "Delivered and paid", java.util.Map.of());
                    }
                }, o.id());
            }
        }
    }

    /* ------------------------------------------------------------ Golden Cement deliveries nobody confirmed */

    /** A company truck's delivery the distributor didn't confirm in time is invoiced anyway (and they are told). */
    @Scheduled(cron = "0 */10 * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.company-deliveries")
    public void invoiceUnconfirmedDeliveries() {
        if (!properties.jobs().enabled()) {
            return;
        }
        deliveries.overdue().forEach(id -> run(() -> deliveries.autoConfirm(id), id));
    }

    /* ------------------------------------------------------------ waiting too long */

    @Scheduled(cron = "0 */30 6-20 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.late-approvals")
    public void lateApprovals() {
        if (!properties.jobs().enabled()) {
            return;
        }
        int hours = settings.integer(SettingKey.SALES_APPROVAL_HOURS);
        List<OrderView> late = jdbc.sql(OrderService.SELECT + """
                 WHERE o.status = 'SUBMITTED' AND o.submitted_at < now() - make_interval(hours => :h) ORDER BY o.submitted_at LIMIT 50""")
                .param("h", hours).query(OrderView.class).list();
        if (late.isEmpty()) {
            return;
        }
        StringBuilder body = new StringBuilder(late.size() + (late.size() == 1 ? " order has" : " orders have")
                + " waited more than " + hours + " hours for approval:\n\n");
        late.forEach(o -> body.append("  ").append(o.orderNo()).append("  ").append(o.customerName()).append("  GHS ")
                .append(SalesNotices.money(o.total())).append('\n'));
        body.append("\nDecide them here: ").append(properties.publicBaseUrl()).append("/sales/approvals");
        String key = late.stream().map(OrderView::orderNo).sorted().reduce("", String::concat).hashCode() + "";
        run(() -> notices.managers().forEach(to -> notifications.queue(NotificationsApi.Message.email(to,
                "Orders waiting for approval: " + late.size(), body.toString(), "sales", null, "sales-late:" + key + ":" + to))), null);
    }

    private void run(Runnable work, UUID orderId) {
        try {
            CurrentUserProvider.runAs(ACTOR, () -> tx.executeWithoutResult(s -> work.run()));
        } catch (RuntimeException ex) {
            log.warn("Sales job step failed for {}: {}", orderId, ex.getMessage());
        }
    }
}
