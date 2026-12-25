package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.documents.DocumentsApi.StoredDocument;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.sales.SalesEvents;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.SlipView;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales order and loading-slip PDFs. Orders render when someone opens them (and again after a
 * reprice); a slip renders when it is issued and again when its truck or date changes, so the copy
 * the driver brings and the one the gate checks always agree.
 */
@Component
class SalesDocuments implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {

    private static final Logger log = LoggerFactory.getLogger(SalesDocuments.class);
    static final String ORDER = "SALES_ORDER";
    static final String SLIP = "LOADING_SLIP";
    /** When this build started: slip copies stored before it may carry an older layout. */
    private static final java.time.OffsetDateTime STARTED = java.time.OffsetDateTime.now();

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final LoadingService loading;
    private final CustomersApi customers;
    private final PricingApi pricing;
    private final DocumentsApi documents;
    private final FinanceProperties properties;
    private final OrderTruckPlans truckPlans;
    private final ObjectProvider<DocumentsApi.Reprinter> reprinters;

    SalesDocuments(JdbcClient jdbc, OrderService orders, LoadingService loading, CustomersApi customers, PricingApi pricing,
                   DocumentsApi documents, FinanceProperties properties, OrderTruckPlans truckPlans,
                   ObjectProvider<DocumentsApi.Reprinter> reprinters) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.loading = loading;
        this.customers = customers;
        this.pricing = pricing;
        this.documents = documents;
        this.properties = properties;
        this.truckPlans=truckPlans;
        this.reprinters = reprinters;
    }

    /**
     * One of the order's own tax invoices or debit notes, as its stored PDF: printed now if billing hasn't yet.
     * {@code invoices} is the order's list from {@link OrderReads#detail}, so callers have already checked access.
     */
    public StoredDocument orderInvoice(List<Map<String, Object>> invoices, UUID invoiceId) {
        Map<String, Object> invoice = invoices.stream().filter(i -> invoiceId.equals(i.get("id"))).findFirst()
                .orElseThrow(() -> NotFoundException.of("Invoice", invoiceId));
        String type = "DEBIT_NOTE".equals(invoice.get("kind")) ? "DEBIT_NOTE" : "INVOICE";
        Optional<StoredDocument> doc = documents.latest(type, invoiceId);
        if (doc.isEmpty()) {
            reprinters.orderedStream().filter(r -> r.reprints(type)).findFirst().ifPresent(r -> r.reprint(type, invoiceId));
            doc = documents.latest(type, invoiceId);
        }
        return doc.orElseThrow(() -> NotFoundException.of("Invoice PDF", invoiceId));
    }

    /** The order PDF: the stored copy, or a new one if prices were fixed again since. Callers check access first. */
    @Transactional
    public StoredDocument order(UUID orderId) {
        return order(orderId, false);
    }

    /**
     * The order PDF, printed again when {@code fresh}. It is always a pro-forma: until the sales manager approves the order
     * it says don't pay yet; once approved the distributor pays against it. The only invoice is the one made as each
     * truck leaves the plant.
     */
    @Transactional
    public StoredDocument order(UUID orderId, boolean fresh) {
        jdbc.sql("SELECT id FROM sales.orders WHERE id = :id FOR UPDATE").param("id", orderId).query(UUID.class).single();
        OrderView o = orders.get(orderId);
        Optional<StoredDocument> latest = documents.latest(ORDER, orderId);
        boolean approved = OrderService.INVOICED.contains(o.status()) || "CANCELLED".equals(o.status()) && jdbc.sql(
                "SELECT count(*) FROM sales.order_events WHERE order_id = :o AND kind = 'APPROVED'").param("o", orderId).query(Long.class).single() > 0;
        String stage = "CANCELLED".equals(o.status()) ? "CANCELLED" : approved ? "APPROVED" : "PROFORMA";
        String storedStage = jdbc.sql("SELECT order_pdf_stage FROM sales.orders WHERE id=:id").param("id", orderId).query(String.class).optional().orElse(null);
        // A truck weighed since the last print changes the weighbridge table, so the order prints again.
        java.time.OffsetDateTime lastWeighing = jdbc.sql("""
                SELECT max(greatest(weighed_in_at, dispatched_at)) FROM sales.loading_slips WHERE order_id = :o
                """).param("o", orderId).query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class)).list().stream()
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
        boolean stale = fresh || !stage.equals(storedStage) || latest.isEmpty() || (o.priceFixedAt() != null && latest.get().createdAt().isBefore(o.priceFixedAt()))
                || latest.get().createdAt().isBefore(o.updatedAt().minusSeconds(1)) && !"DRAFT".equals(o.status())
                || lastWeighing != null && latest.get().createdAt().isBefore(lastWeighing);
        if (!stale) {
            return latest.get();
        }
        CustomerView c = customers.get(o.customerId());
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Pro-forma invoice");
        model.put("approved", approved);
        model.put("order", o);
        model.put("customer", c);
        model.put("lines", orders.lines(orderId));
        model.put("plannedTrucks",truckPlans.get(orderId));
        // Trucks going to different sites: each one's site, in the order's product order.
        List<String> sites = "DELIVERY".equals(o.collection()) ? jdbc.sql("""
                SELECT s.name FROM sales.order_load_sites d JOIN sales.delivery_sites s ON s.id = d.site_id
                LEFT JOIN (SELECT sku, min(line_no) AS line_no FROM sales.order_lines WHERE order_id = :o GROUP BY sku) l ON l.sku = d.sku
                WHERE d.order_id = :o ORDER BY l.line_no NULLS LAST, d.sku, d.load_index
                """).param("o", orderId).query(String.class).list() : List.of();
        model.put("truckSites", sites.stream().distinct().count() > 1
                ? java.util.stream.IntStream.range(0, sites.size()).mapToObj(i -> "Truck " + (i + 1) + ": " + sites.get(i)).toList() : List.of());
        // Every truck the weighbridge has weighed, or that left: empty, full and the cement between them.
        model.put("weighbridge", loading.forOrder(orderId).stream()
                .filter(s -> !"CANCELLED".equals(s.status()) && (s.tareKg() != null || "DISPATCHED".equals(s.status()))).toList());
        model.put("day", o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate());
        model.put("status", OrderService.label(o.status()).substring(0, 1).toUpperCase() + OrderService.label(o.status()).substring(1));
        model.put("payment", OrderService.label(o.paymentMethod()).replace("momo", "mobile money"));
        String token = latest.map(StoredDocument::verifyToken).orElseGet(Ids::newToken);
        LocalDate date = o.submittedAt() != null ? o.submittedAt().atZoneSameInstant(java.time.ZoneId.of(properties.timeZone())).toLocalDate()
                : o.createdAt().atZoneSameInstant(java.time.ZoneId.of(properties.timeZone())).toLocalDate();
        StoredDocument doc = documents.render(new DocumentsApi.RenderRequest(ORDER, orderId, o.orderNo(), "sales-order", model, token, c.id(),
                new DocumentsApi.Verification(ORDER, o.orderNo(), date, c.name(), o.total(), properties.baseCurrency()), latest.isPresent()));
        jdbc.sql("UPDATE sales.orders SET proforma_doc_id = :d, order_pdf_stage = :stage WHERE id = :id").param("d", doc.id()).param("stage", stage).param("id", orderId).update();
        return doc;
    }

    /** The slip PDF; renders it if it isn't stored yet. Callers check access first. */
    @Transactional
    public StoredDocument slip(UUID slipId, boolean fresh) {
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id = :id FOR UPDATE").param("id", slipId).query(UUID.class).single();
        SlipView s = loading.get(slipId);
        Optional<StoredDocument> latest = documents.latest(SLIP, slipId);
        // A slip still waiting for its truck is printed again once if an older build printed it, so a changed layout
        // reaches the copy the driver brings. Slips already used stay as they were.
        boolean outdated = latest.isPresent() && "ISSUED".equals(s.status()) && latest.get().createdAt().isBefore(STARTED);
        if (latest.isPresent() && !fresh && !outdated) {
            return latest.get();
        }
        OrderView o = orders.get(s.orderId());
        CustomerView c = customers.get(o.customerId());
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Loading slip");
        model.put("slip", s);
        model.put("pickupAt", s.pickupAt());
        model.put("customer", c);
        model.put("trucks", o.trucks());
        // Whether the order is cleared for the plant, for the gate. A paid and approved (confirmed) order is cleared by
        // itself: nobody sends it. Orders a sales officer sent for loading before that step was retired keep their name.
        boolean released = List.of("CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED").contains(o.status());
        model.put("released", released);
        if (released) {
            jdbc.sql("SELECT kind, actor_name, at FROM sales.order_events WHERE order_id = :o AND kind IN ('SENT_FOR_LOADING', 'CONFIRMED') "
                            + "ORDER BY (kind = 'SENT_FOR_LOADING') DESC, id DESC LIMIT 1")
                    .param("o", o.id()).query((rs, n) -> {
                        if ("SENT_FOR_LOADING".equals(rs.getString("kind"))) model.put("releasedBy", rs.getString("actor_name"));
                        model.put("releasedAt", rs.getObject("at", java.time.OffsetDateTime.class).atZoneSameInstant(java.time.ZoneId.of(properties.timeZone()))
                                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.UK)));
                        return true;
                    }).list();
        }
        model.put("day", o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate());
        model.put("product", pricing.product(s.sku()).map(PricingApi.Product::name).orElse(s.sku()));
        String n = Amounts.quantityText(s.quantity());
        model.put("quantity", "BAG".equals(s.uom()) ? n + " bags" : n + " t");
        return documents.render(new DocumentsApi.RenderRequest(SLIP, slipId, s.slipNo(), "loading-slip", model, s.token(), c.id(),
                new DocumentsApi.Verification(SLIP, s.slipNo(), (LocalDate) model.get("day"), c.name(), null, null), latest.isPresent()));
    }

    /** A slip is (re)printed when it is issued and whenever its truck, driver or date changes. */
    @ApplicationModuleListener
    void onSlip(SalesEvents.LoadingSlipChanged e) {
        if (SeedFlag.active() || !"ISSUED".equals(e.status())) {
            return;
        }
        try {
            slip(e.slipId(), true);
        } catch (RuntimeException ex) {
            log.warn("Could not render loading slip {}: {}", e.slipNo(), ex.getMessage());
        }
    }

    @Override
    public boolean supports(String docType) {
        return List.of(ORDER, SLIP).contains(docType);
    }

    @Override
    public boolean reprints(String docType) {
        return ORDER.equals(docType) || SLIP.equals(docType);
    }

    @Override
    @Transactional
    public void reprint(String docType, UUID subjectId) {
        if (ORDER.equals(docType)) {
            order(subjectId, true);
        } else {
            slip(subjectId, true);
        }
    }

    @Override
    public Optional<String> status(String docType, UUID subjectId) {
        String table = ORDER.equals(docType) ? "sales.orders" : "sales.loading_slips";
        return jdbc.sql("SELECT status FROM " + table + " WHERE id = :id").param("id", subjectId).query(String.class).optional();
    }
}
