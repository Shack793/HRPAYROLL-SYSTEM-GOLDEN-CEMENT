// Supplier invoices: finance records one against an order and its deliveries; a matching invoice becomes a bill in payables.
package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoiceInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoicePriceInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseInvoiceList;
import com.pms.finance.procurement.ProcurementViews.PurchaseInvoiceView;
import com.pms.finance.procurement.ProcurementViews.PurchaseToInvoiceLine;
import com.pms.finance.procurement.ProcurementViews.PurchaseToInvoiceView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Invoices {

    private static final int MOST_LINES = 200;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final PayablesApi payables;
    private final Orders orders;
    private final PurchaseSettings settings;

    Invoices(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, PayablesApi payables, Orders orders, PurchaseSettings settings) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.payables = payables;
        this.orders = orders;
        this.settings = settings;
    }

    PurchaseInvoiceView record(UUID orderId, PurchaseInvoiceInput in) {
        access.require(Permission.PAYABLES_EDIT, "record supplier invoices");
        orders.refresh(orderId);
        Orders.Row o = orders.lock(orderId);
        if (!List.of("ISSUED", "PART_RECEIVED", "RECEIVED", "CLOSED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is \"" + PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()).toLowerCase()
                    + "\", so it cannot be invoiced yet.");
        }
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the invoice.");
        }
        String invoiceNo = OperationsAccess.requiredText(in.invoiceNo(), 60, "Enter the supplier's invoice number.");
        LocalDate today = clock.today();
        LocalDate orderDay = o.createdAt().atZoneSameInstant(clock.zone()).toLocalDate();
        LocalDate date = Values.day(in.invoiceDate(), orderDay.minusDays(30), today, "The invoice date is no later than today and no earlier than 30 days before the order.");
        BigDecimal printed = Values.decimal(in.printedTotal(), new BigDecimal("0.01"), new BigDecimal("1000000000000"), 2, "Enter the invoice total as printed, including VAT.");
        if (in.receiptLineIds() == null || in.receiptLineIds().isEmpty() || in.receiptLineIds().size() > MOST_LINES) {
            throw new BusinessRuleException("NO_DELIVERIES", "Choose the deliveries this invoice covers.");
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:key))").param("key", "procurement.invoice." + o.supplierId() + "." + invoiceNo.toLowerCase()).query().listOfRows();
        if (jdbc.sql("SELECT count(*) FROM procurement.invoices WHERE supplier_id = :s AND lower(invoice_no) = lower(:n) AND superseded_at IS NULL").param("s", o.supplierId())
                .param("n", invoiceNo).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_INVOICE", "Invoice " + invoiceNo + " from " + o.supplierName() + " is already recorded.");
        }
        List<UUID> ids = new ArrayList<>(new LinkedHashSet<>(in.receiptLineIds()));
        List<Map<String, Object>> chosen = jdbc.sql("""
                SELECT rl.id, rl.order_line_id, r.grn_no, r.kind, r.ticket_no, r.received_on, r.voided_at, r.order_id, rl.invoice_id, %s AS accepted,
                       ol.description, ol.unit_price, ol.item_id, i.code AS item_code, i.kind AS item_kind
                FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
                LEFT JOIN inventory.items i ON i.id = ol.item_id
                WHERE rl.id IN (:ids) ORDER BY r.received_on, r.grn_no, ol.line_no FOR UPDATE OF rl
                """.formatted(PurchaseRules.ACCEPTED_QTY)).param("ids", ids).query().listOfRows();
        if (chosen.size() != ids.size()) {
            throw new BusinessRuleException("BAD_DELIVERIES", "One of the chosen deliveries was not found.");
        }
        for (Map<String, Object> c : chosen) {
            if (!orderId.equals(c.get("order_id")) || c.get("voided_at") != null || c.get("invoice_id") != null
                    || ((BigDecimal) c.get("accepted")).signum() <= 0) {
                throw new BusinessRuleException("BAD_DELIVERIES", "Delivery " + c.get("grn_no") + " cannot be invoiced: it is on another order, voided, "
                        + "wholly rejected, or already invoiced.");
            }
        }
        BigDecimal tolerance = settings.limits().priceTolerancePct();
        Map<UUID, BigDecimal> price = new HashMap<>();
        if (in.prices() != null) {
            for (PurchaseInvoicePriceInput p : in.prices()) {
                if (p == null || p.orderLineId() == null || chosen.stream().noneMatch(c -> p.orderLineId().equals(c.get("order_line_id")))
                        || price.put(p.orderLineId(), Values.decimal(p.unitPrice(), new BigDecimal("0.0001"), PurchaseRules.MAX_PRICE, 4,
                                "Enter the invoice price above zero.")) != null) {
                    throw new BusinessRuleException("BAD_PRICES", "Each price must belong to one of the chosen deliveries' order lines, once.");
                }
            }
        }
        List<String> problems = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        Map<UUID, BigDecimal[]> perLine = new LinkedHashMap<>();
        for (Map<String, Object> c : chosen) {
            UUID lineId = (UUID) c.get("order_line_id");
            BigDecimal poPrice = (BigDecimal) c.get("unit_price");
            BigDecimal invPrice = price.getOrDefault(lineId, poPrice);
            BigDecimal accepted = (BigDecimal) c.get("accepted");
            net = net.add(Amounts.extend(accepted, invPrice));
            perLine.merge(lineId, new BigDecimal[]{accepted, invPrice}, (a, b) -> new BigDecimal[]{a[0].add(b[0]), a[1]});
        }
        for (Map.Entry<UUID, BigDecimal[]> e : perLine.entrySet()) {
            Map<String, Object> c = chosen.stream().filter(x -> e.getKey().equals(x.get("order_line_id"))).findFirst().orElseThrow();
            BigDecimal poPrice = (BigDecimal) c.get("unit_price");
            BigDecimal allowed = poPrice.multiply(BigDecimal.ONE.add(tolerance.divide(Amounts.HUNDRED, 6, RoundingMode.HALF_UP)));
            if (e.getValue()[1].compareTo(allowed) > 0) {
                problems.add("the price of \"" + c.get("description") + "\" is " + o.currency() + " " + Amounts.moneyText(e.getValue()[1]) + " but the order says "
                        + Amounts.moneyText(poPrice) + " (up to " + Amounts.quantityText(tolerance) + "% more is allowed)");
            }
        }
        net = Amounts.money(net);
        BigDecimal vat = Amounts.percentOf(net, o.vatRate());
        BigDecimal computed = net.add(vat);
        BigDecimal gap = printed.subtract(computed).abs();
        if (gap.compareTo(computed.multiply(tolerance).divide(Amounts.HUNDRED, 6, RoundingMode.HALF_UP)) > 0) {
            problems.add("the printed total is " + o.currency() + " " + Amounts.moneyText(printed) + " but the accepted deliveries at these prices come to "
                    + Amounts.moneyText(computed) + (o.vatRate().signum() > 0 ? " including " + Amounts.quantityText(o.vatRate()) + "% VAT" : "")
                    + " (up to " + Amounts.quantityText(tolerance) + "% difference is allowed)");
        }
        if (!problems.isEmpty()) {
            throw new BusinessRuleException("MATCH_FAILED", "Invoice " + invoiceNo + " does not match " + o.poNo() + ": " + String.join("; ", problems) + ".");
        }

        String category = o.category();
        String account = settings.accountFor(category);
        List<PayablesApi.PurchaseLine> billLines = new ArrayList<>();
        LinkedHashSet<String> grns = new LinkedHashSet<>();
        for (Map<String, Object> c : chosen) {
            String kind = (String) c.get("kind");
            String grnNo = (String) c.get("grn_no");
            grns.add(grnNo);
            String cite = null;
            if ("WEIGHBRIDGE".equals(kind)) {
                cite = "GRN-" + c.get("ticket_no");
            } else if ("STORE".equals(kind) && "PACKAGING".equals(c.get("item_kind"))) {
                cite = grnNo;
            }
            billLines.add(new PayablesApi.PurchaseLine(c.get("description") + " (" + grnNo + ")", cite == null ? account : null, cite, (String) c.get("item_code"),
                    (BigDecimal) c.get("accepted"), price.getOrDefault((UUID) c.get("order_line_id"), (BigDecimal) c.get("unit_price"))));
        }
        String note = "Matched in Procurement against " + o.poNo() + " (received " + String.join(", ", grns) + ")";
        PayablesApi.PurchaseBill bill = payables.billPurchase(new PayablesApi.PurchaseInvoice(o.supplierId(), invoiceNo, date, date.plusDays(o.paymentTermsDays()),
                o.currency(), o.fxRate(), o.poNo(), note, billLines));
        if (bill.total().compareTo(computed) != 0) {
            throw new BusinessRuleException("TAX_PROFILE_CHANGED", "The Finance tax calculation no longer agrees with " + o.poNo()
                    + ". Ask Finance to review the supplier tax profile and the purchase order before recording this invoice.");
        }
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO procurement.invoices (id, order_id, supplier_id, invoice_no, invoice_date, printed_total, net_total, vat_total, computed_total,
                    bill_id, bill_no, match_note, created_by, created_name)
                VALUES (:id, :order, :supplier, :no, :date, :printed, :net, :vat, :computed, :bill, :billNo, :note, :by, :name)
                """).param("id", id).param("order", orderId).param("supplier", o.supplierId()).param("no", invoiceNo).param("date", date)
                .param("printed", printed).param("net", net).param("vat", vat).param("computed", computed).param("bill", bill.billId())
                .param("billNo", bill.billNo()).param("note", note).param("by", me.id()).param("name", me.label()).update();
        perLine.forEach((lineId, q) -> jdbc.sql("INSERT INTO procurement.invoice_lines (invoice_id, order_line_id, quantity, unit_price) VALUES (:i, :l, :q, :p)")
                .param("i", id).param("l", lineId).param("q", q[0]).param("p", q[1]).update());
        if (jdbc.sql("UPDATE procurement.receipt_lines SET invoice_id = :i WHERE id IN (:ids) AND invoice_id IS NULL").param("i", id).param("ids", ids).update() != ids.size()) {
            throw new BusinessRuleException("BAD_DELIVERIES", "One of the chosen deliveries was just invoiced by someone else.");
        }
        audit.record("procurement.invoice_recorded", "procurement_invoice", id, null,
                Map.of("order", o.poNo(), "invoice", invoiceNo, "bill", bill.billNo(), "total", computed, "deliveries", grns));
        return orders.invoices("i.id = :key", id).get(0);
    }

    PurchaseInvoiceView releaseDeliveries(UUID invoiceId, String reason) {
        access.require(Permission.PAYABLES_EDIT, "release deliveries for a corrected supplier invoice");
        String why = OperationsAccess.requiredText(reason, 500, "Explain why a replacement invoice is needed.");
        UUID orderId = jdbc.sql("SELECT order_id FROM procurement.invoices WHERE id = :id").param("id", invoiceId)
                .query(UUID.class).optional().orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "The supplier invoice was not found."));
        orders.lock(orderId);
        Map<String, Object> invoice = jdbc.sql("SELECT bill_id, superseded_at FROM procurement.invoices WHERE id = :id FOR UPDATE")
                .param("id", invoiceId).query().singleRow();
        if (invoice.get("superseded_at") != null) {
            return orders.invoices("i.id = :key", invoiceId).get(0);
        }
        var bill = payables.billState((UUID) invoice.get("bill_id"))
                .orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "The linked Finance bill was not found."));
        if (!List.of("REJECTED", "VOID").contains(bill.status())) {
            throw new BusinessRuleException("BILL_STILL_ACTIVE", "Only a rejected or void Finance bill can release its deliveries. Resolve or withdraw its approval first.");
        }
        int released = jdbc.sql("UPDATE procurement.receipt_lines SET invoice_id = NULL WHERE invoice_id = :id")
                .param("id", invoiceId).update();
        jdbc.sql("UPDATE procurement.invoices SET superseded_at = :at, superseded_by = :by, superseded_reason = :why WHERE id = :id")
                .param("at", clock.now()).param("by", access.user().id()).param("why", why).param("id", invoiceId).update();
        audit.record("procurement.invoice_deliveries_released", "procurement_invoice", invoiceId, null,
                Map.of("bill", bill.billNo(), "deliveries", released, "reason", why));
        return orders.invoices("i.id = :key", invoiceId).get(0);
    }

    @Transactional(readOnly = true)
    java.util.Optional<PurchaseInvoiceView> forBill(UUID billId) {
        if (!access.user().has(Permission.PROCUREMENT_VIEW) && !access.user().has(Permission.PAYABLES_EDIT)
                && !access.user().has(Permission.PAYABLES_MANAGE)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see supplier invoices.");
        }
        return orders.invoices("i.bill_id = :key", billId).stream().findFirst();
    }

    @Transactional(readOnly = true)
    PurchaseInvoiceList list(String view) {
        if (!access.user().has(Permission.PROCUREMENT_VIEW) && !access.user().has(Permission.PAYABLES_EDIT)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see supplier invoices.");
        }
        String v = Values.oneOf(view == null ? "TO_RECORD" : view, List.of("TO_RECORD", "RECORDED"), "Choose to record or recorded.");
        if ("RECORDED".equals(v)) {
            return new PurchaseInvoiceList(List.of(), orders.invoices("true", "all"));
        }
        Map<UUID, List<PurchaseToInvoiceLine>> lines = new LinkedHashMap<>();
        Map<UUID, Map<String, Object>> heads = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT o.id AS order_id, o.po_no, o.supplier_id, s.name AS supplier_name, o.currency, o.vat_rate, rl.id AS receipt_line_id, rl.order_line_id,
                       r.grn_no, r.received_on, r.ticket_no, ol.description, %s AS accepted, ol.unit_price
                FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.orders o ON o.id = r.order_id
                JOIN payables.suppliers s ON s.id = o.supplier_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
                WHERE r.voided_at IS NULL AND rl.invoice_id IS NULL AND %s > 0 AND o.status IN ('ISSUED','PART_RECEIVED','RECEIVED','CLOSED')
                ORDER BY o.po_no, r.received_on, r.grn_no LIMIT 1000
                """.formatted(PurchaseRules.ACCEPTED_QTY, PurchaseRules.ACCEPTED_QTY)).query().listOfRows().forEach(r -> {
                    UUID order = (UUID) r.get("order_id");
                    heads.putIfAbsent(order, r);
                    lines.computeIfAbsent(order, k -> new ArrayList<>()).add(new PurchaseToInvoiceLine((UUID) r.get("receipt_line_id"), (UUID) r.get("order_line_id"),
                            (String) r.get("grn_no"), ((java.sql.Date) r.get("received_on")).toLocalDate(), (String) r.get("ticket_no"),
                            (String) r.get("description"), (BigDecimal) r.get("accepted"), (BigDecimal) r.get("unit_price")));
                });
        List<PurchaseToInvoiceView> out = new ArrayList<>();
        heads.forEach((id, r) -> out.add(new PurchaseToInvoiceView(id, (String) r.get("po_no"), (UUID) r.get("supplier_id"), (String) r.get("supplier_name"),
                (String) r.get("currency"), (BigDecimal) r.get("vat_rate"), lines.get(id))));
        return new PurchaseInvoiceList(out, List.of());
    }
}
