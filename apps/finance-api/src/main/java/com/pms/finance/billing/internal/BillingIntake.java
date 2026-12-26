package com.pms.finance.billing.internal;

import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi.IntakeResult;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Product;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes in billable events. Each line becomes an unbilled item keyed by its source, so the same
 * delivery sent twice is recorded once. Cash and prepaid customers are invoiced at once (inside a
 * savepoint: if that fails, the items are still recorded and wait for the next billing run).
 */
@Component
public class BillingIntake {

    static final Set<String> UOMS = Set.of("BAG", "TONNE", "KG", "TRIP", "EACH");

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final PricingApi pricing;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final Json json;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate savepoint;

    public BillingIntake(JdbcClient jdbc, CustomersApi customers, PricingApi pricing, SettingsService settings,
                         FinanceClock clock, Json json, ApplicationEventPublisher events,
                         PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.pricing = pricing;
        this.settings = settings;
        this.clock = clock;
        this.json = json;
        this.events = events;
        this.savepoint = new TransactionTemplate(transactions);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Transactional
    public IntakeResult ingest(BillableEvent e, InvoiceService invoices) {
        CustomerView customer = customers.findByReference(e.customerRef()).orElseThrow(() -> new BusinessRuleException(
                "UNKNOWN_CUSTOMER", "Finance has no customer " + e.customerRef() + ". Create the billing account first.",
                Map.of("customerRef", e.customerRef())));
        List<String> unknown = new ArrayList<>();
        for (BillableEvent.DeliveryLine l : e.lines()) {
            if (pricing.product(l.sku()).isEmpty()) {
                unknown.add(l.sku());
            }
            if (!UOMS.contains(l.uom())) {
                throw new BusinessRuleException("BAD_UOM", "Unit " + l.uom() + " is not one of " + UOMS + ".");
            }
        }
        if (!unknown.isEmpty()) {
            throw new BusinessRuleException("UNKNOWN_PRODUCT", "Finance does not know these products: " + String.join(", ", unknown)
                    + ". Sync them from the Products module first.", Map.of("skus", unknown));
        }
        LocalDate deliveryDate = e.occurredAt() != null ? e.occurredAt().atZoneSameInstant(clock.zone()).toLocalDate() : clock.today();
        List<UUID> ids = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        BigDecimal estimated = Amounts.ZERO;
        int lineNo = 0;
        BigDecimal weighbridgeTonnes = e.weighbridge() != null && e.weighbridge().netKg() != null
                ? e.weighbridge().netKg().divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP) : null;
        long cementLines = e.lines().stream().filter(l -> pricing.product(l.sku()).map(p -> p.category().startsWith("CEMENT")).orElse(false)).count();
        for (BillableEvent.DeliveryLine l : e.lines()) {
            lineNo++;
            Product p = pricing.product(l.sku()).orElseThrow();
            BigDecimal qty = Amounts.quantity(l.quantity());
            // tonnes describe cement moved; service lines priced per tonne (haulage) carry none
            BigDecimal tonnes = !p.category().startsWith("CEMENT") ? null
                    : weighbridgeTonnes != null && cementLines == 1 ? weighbridgeTonnes : pricing.tonnes(l.sku(), qty, l.uom());
            BigDecimal net = null;
            BigDecimal total = null;
            String priceError = null;
            if (l.unitPrice() != null) {
                net = Amounts.extend(qty, l.unitPrice());
            } else {
                Optional<PricingApi.Quote> q = pricing.tryQuote(customer.id(), l.sku(), l.uom(), qty, deliveryDate);
                if (q.isPresent()) {
                    net = q.get().net();
                } else {
                    priceError = "No price on " + deliveryDate + " for " + l.sku() + " (" + l.uom() + ")";
                    warnings.add(priceError);
                }
            }
            if (net != null) {
                total = net.add(pricing.tax(customer.taxCodeFor(p.taxCode()), net).totalTax());
                estimated = estimated.add(total);
            }
            Optional<UUID> id = jdbc.sql("""
                    INSERT INTO billing.billable_items (id, source_module, source_type, source_ref, line_no, occurred_at,
                        delivery_date, customer_id, order_ref, sku, description, quantity, uom, tonnes, net_kg, vehicle,
                        weighbridge_ticket, unit_price_override, estimated_net, estimated_total, price_error, attributes,
                        status, received_by)
                    VALUES (:id, :mod, :type, :ref, :line, :at, :dd, :cust, :order, :sku, :desc, :qty, :uom, :tonnes, :kg,
                        :vehicle, :wb, :override, :net, :total, :err, CAST(:attrs AS jsonb), 'UNBILLED', :by)
                    ON CONFLICT (source_module, source_type, source_ref, line_no) DO NOTHING
                    RETURNING id
                    """)
                    .param("id", Ids.newId()).param("mod", e.source().module()).param("type", e.source().type())
                    .param("ref", e.source().ref()).param("line", lineNo)
                    .param("at", e.occurredAt() != null ? e.occurredAt() : clock.now()).param("dd", deliveryDate)
                    .param("cust", customer.id()).param("order", blank(e.orderRef())).param("sku", l.sku())
                    .param("desc", l.description()).param("qty", qty).param("uom", l.uom()).param("tonnes", tonnes)
                    .param("kg", e.weighbridge() != null ? e.weighbridge().netKg() : null)
                    .param("vehicle", e.weighbridge() != null ? e.weighbridge().vehicle() : null)
                    .param("wb", e.weighbridge() != null ? e.weighbridge().ticket() : null)
                    .param("override", l.unitPrice()).param("net", net).param("total", total).param("err", priceError)
                    .param("attrs", json.write(e.attributes() == null ? Map.of() : e.attributes()))
                    .param("by", CurrentUserProvider.current().clientId())
                    .query(UUID.class).optional();
            id.ifPresent(ids::add);
        }
        if (ids.isEmpty()) {
            List<Map<String, Object>> existing = jdbc.sql("""
                    SELECT b.id, b.status, i.id AS invoice_id, i.invoice_no FROM billing.billable_items b
                    LEFT JOIN billing.invoices i ON i.id = b.invoice_id
                    WHERE b.source_module = :mod AND b.source_type = :type AND b.source_ref = :ref ORDER BY b.line_no
                    """).param("mod", e.source().module()).param("type", e.source().type()).param("ref", e.source().ref())
                    .query().listOfRows();
            Map<String, Object> first = existing.getFirst();
            return new IntakeResult(existing.stream().map(r -> (UUID) r.get("id")).toList(), "DUPLICATE",
                    (UUID) first.get("invoice_id"), (String) first.get("invoice_no"), null,
                    List.of("This delivery was already received; nothing was added."));
        }
        events.publishEvent(new BillingEvents.ItemsReceived(customer.id(), blank(e.orderRef()), e.source().ref(),
                Amounts.money(estimated), ids));

        // Every cement truck is invoiced as it leaves the gate (a Golden Cement delivery once it is confirmed), whatever the
        // customer's terms: no invoice is made from the order alone, and no truck waits for a billing run.
        boolean dispatch = isDispatch(e.source().module(), e.source().type());
        boolean autoInvoice = dispatch || (customer.cash() || customer.prepaid()) && settings.flag(SettingKey.BILLING_AUTO_ISSUE_CASH_PREPAID);
        if (autoInvoice && warnings.isEmpty()) {
            try {
                InvoiceService.Issued issued = savepoint.execute(s -> {
                    List<InvoiceService.PricedLine> lines = new ArrayList<>();
                    for (ItemRow item : items(ids)) {
                        lines.add(invoices.price(item));
                    }
                    UUID invoiceId = invoices.createDraft(customer, "INVOICE", "PER_DELIVERY", e.source().ref(),
                            blank(e.orderRef()), deliveryDate, lines, null, null);
                    return invoices.issue(invoiceId);
                });
                return new IntakeResult(ids, "INVOICED", issued.invoiceId(), issued.invoiceNo(), issued.total(), warnings);
            } catch (RuntimeException ex) {
                warnings.add("Recorded, but not invoiced at once: " + ex.getMessage());
            }
        }
        return new IntakeResult(ids, "QUEUED_FOR_BILLING", null, null, Amounts.money(estimated), warnings);
    }

    static boolean isDispatch(String module, String type) {
        return "sales".equals(module) && "LOADING_SLIP".equals(type);
    }

    /**
     * Invoices a dispatched truck whose invoice could not be issued when it was weighed out (a missing price, say), once
     * finance has fixed the cause. The truck waits at the gate until then.
     */
    @Transactional
    public IntakeResult invoiceDispatch(String slipNo, InvoiceService invoices) {
        List<ItemRow> rows = jdbc.sql(ITEM_SELECT + " WHERE source_module = 'sales' AND source_type = 'LOADING_SLIP' AND source_ref = :r"
                        + " AND status = 'UNBILLED' ORDER BY line_no FOR UPDATE")
                .param("r", slipNo).query(ItemRow.class).list();
        if (rows.isEmpty()) {
            List<Map<String, Object>> done = jdbc.sql("""
                    SELECT i.id, i.invoice_no FROM billing.billable_items b JOIN billing.invoices i ON i.id = b.invoice_id
                    WHERE b.source_module = 'sales' AND b.source_type = 'LOADING_SLIP' AND b.source_ref = :r AND i.status <> 'DRAFT' LIMIT 1
                    """).param("r", slipNo).query().listOfRows();
            if (!done.isEmpty()) {
                return new IntakeResult(List.of(), "DUPLICATE", (UUID) done.getFirst().get("id"), (String) done.getFirst().get("invoice_no"),
                        null, List.of("This truck is already invoiced."));
            }
            throw new NotFoundException("No dispatched truck " + slipNo + " is waiting for its invoice.");
        }
        CustomerView customer = customers.get(rows.getFirst().customerId());
        List<InvoiceService.PricedLine> lines = new ArrayList<>();
        for (ItemRow item : rows) {
            lines.add(invoices.price(item));
        }
        UUID invoiceId = invoices.createDraft(customer, "INVOICE", "PER_DELIVERY", slipNo, rows.getFirst().orderRef(),
                rows.getFirst().deliveryDate(), lines, null, null);
        InvoiceService.Issued issued = invoices.issue(invoiceId);
        return new IntakeResult(rows.stream().map(ItemRow::id).toList(), "INVOICED", issued.invoiceId(), issued.invoiceNo(), issued.total(), List.of());
    }

    List<ItemRow> items(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(ITEM_SELECT + " WHERE id IN (:ids) ORDER BY delivery_date, source_ref, line_no")
                .param("ids", ids).query(ItemRow.class).list();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static final String ITEM_SELECT = """
            SELECT id, source_module, source_type, source_ref, line_no, delivery_date, customer_id, order_ref, sku,
                   description, quantity, uom, tonnes, unit_price_override, estimated_total
            FROM billing.billable_items""";

    record ItemRow(UUID id, String sourceModule, String sourceType, String sourceRef, int lineNo, LocalDate deliveryDate,
                   UUID customerId, String orderRef, String sku, String description, BigDecimal quantity, String uom,
                   BigDecimal tonnes, BigDecimal unitPriceOverride, BigDecimal estimatedTotal) {
    }
}
