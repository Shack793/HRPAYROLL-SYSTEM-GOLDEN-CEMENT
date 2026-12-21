// Supplier invoices: finance records one against an order and its deliveries; a matching invoice becomes a bill in payables.
package com.pms.finance.procurement.internal;

import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoiceInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoicePriceInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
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
    private final LedgerApi ledger;

    Invoices(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, PayablesApi payables, Orders orders, PurchaseSettings settings, LedgerApi ledger) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.payables = payables;
        this.orders = orders;
        this.settings = settings;
        this.ledger = ledger;
    }

    private record Check(BigDecimal net, BigDecimal vat, BigDecimal computed, Map<UUID, BigDecimal[]> perLine, List<String> problems) {
    }

    private static final String CHOSEN = """
            SELECT rl.id, rl.order_line_id, r.grn_no, r.kind, r.ticket_no, r.received_on, r.voided_at, r.order_id, rl.invoice_id, %s AS accepted,
                   ol.description, ol.unit_price, ol.line_no
            FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
            WHERE %s ORDER BY r.received_on, r.grn_no, ol.line_no FOR UPDATE OF rl
            """;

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
        String tin = jdbc.sql("SELECT tin FROM payables.suppliers WHERE id = :id").param("id", o.supplierId()).query(String.class).optional().orElse(null);
        if (tin == null || tin.isBlank()) {
            throw new BusinessRuleException("NO_TIN", o.supplierName() + " has no TIN on file. Add it in Suppliers before recording their invoice.");
        }
        String invoiceNo = OperationsAccess.requiredText(in.invoiceNo(), 60, "Enter the supplier's invoice number.");
        LocalDate today = clock.today();
        LocalDate orderDay = o.createdAt().atZoneSameInstant(clock.zone()).toLocalDate();
        LocalDate date = Values.day(in.invoiceDate(), orderDay.minusDays(30), today, "The invoice date is no later than today and no earlier than 30 days before the order.");
        BigDecimal printed = Values.decimal(in.printedTotal(), new BigDecimal("0.01"), new BigDecimal("1000000000000"), 2, "Enter the invoice total as printed, including VAT.");
        if (in.receiptLineIds() == null || in.receiptLineIds().isEmpty() || in.receiptLineIds().size() > MOST_LINES) {
            throw new BusinessRuleException("NO_DELIVERIES", "Choose the deliveries this invoice covers.");
        }
        UUID id = in.invoiceId();
        if (id == null || jdbc.sql("SELECT count(*) FROM procurement.files WHERE subject_type = 'INVOICE' AND subject_id = :id").param("id", id).query(Long.class).single() == 0) {
            throw new BusinessRuleException("DOCUMENT_REQUIRED", "Attach the supplier's invoice (a scan or a photo).");
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.invoices WHERE id = :id").param("id", id).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_INVOICE", "That invoice is already recorded.");
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:key))").param("key", "procurement.invoice." + o.supplierId() + "." + invoiceNo.toLowerCase()).query().listOfRows();
        if (jdbc.sql("SELECT count(*) FROM procurement.invoices WHERE supplier_id = :s AND lower(invoice_no) = lower(:n) AND status <> 'REJECTED'").param("s", o.supplierId())
                .param("n", invoiceNo).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_INVOICE", "Invoice " + invoiceNo + " from " + o.supplierName() + " is already recorded.");
        }
        List<UUID> ids = new ArrayList<>(new LinkedHashSet<>(in.receiptLineIds()));
        List<Map<String, Object>> chosen = jdbc.sql(CHOSEN.formatted(PurchaseRules.ACCEPTED_QTY, "rl.id IN (:ids)")).param("ids", ids).query().listOfRows();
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
        Check check = check(o, chosen, price, printed);
        CurrentUser me = access.user();
        boolean hold = !check.problems().isEmpty();
        String reasons = hold ? "Invoice " + invoiceNo + " does not match " + o.poNo() + ": " + String.join("; ", check.problems()) + "." : null;
        PayablesApi.PurchaseBill bill = hold ? null : makeBill(o, chosen, price, date, invoiceNo);
        jdbc.sql("""
                INSERT INTO procurement.invoices (id, order_id, supplier_id, invoice_no, invoice_date, printed_total, net_total, vat_total, computed_total,
                    bill_id, bill_no, match_note, status, hold_reasons, created_by, created_name)
                VALUES (:id, :order, :supplier, :no, :date, :printed, :net, :vat, :computed, :bill, :billNo, :note, :status, :reasons, :by, :name)
                """).param("id", id).param("order", orderId).param("supplier", o.supplierId()).param("no", invoiceNo).param("date", date)
                .param("printed", printed).param("net", check.net()).param("vat", check.vat()).param("computed", check.computed())
                .param("bill", hold ? null : bill.billId()).param("billNo", hold ? null : bill.billNo()).param("note", hold ? reasons : matchNote(o, chosen))
                .param("status", hold ? "ON_HOLD" : "RECORDED").param("reasons", reasons).param("by", me.id()).param("name", me.label()).update();
        if (!hold) {
            priceDifference(o, chosen, price, date, id, invoiceNo);
        }
        check.perLine().forEach((lineId, q) -> jdbc.sql("INSERT INTO procurement.invoice_lines (invoice_id, order_line_id, quantity, unit_price) VALUES (:i, :l, :q, :p)")
                .param("i", id).param("l", lineId).param("q", q[0]).param("p", q[1]).update());
        if (jdbc.sql("UPDATE procurement.receipt_lines SET invoice_id = :i WHERE id IN (:ids) AND invoice_id IS NULL").param("i", id).param("ids", ids).update() != ids.size()) {
            throw new BusinessRuleException("BAD_DELIVERIES", "One of the chosen deliveries was just invoiced by someone else.");
        }
        audit.record(hold ? "procurement.invoice_held" : "procurement.invoice_recorded", "procurement_invoice", id, null,
                Map.of("order", o.poNo(), "invoice", invoiceNo, "total", check.computed()));
        return orders.invoices("i.id = :key", id).get(0);
    }

    PurchaseInvoiceView recheck(UUID id) {
        access.require(Permission.PAYABLES_EDIT, "check supplier invoices again");
        Map<String, Object> inv = held(id);
        Orders.Row o = orders.lock((UUID) inv.get("order_id"));
        List<Map<String, Object>> chosen = jdbc.sql(CHOSEN.formatted(PurchaseRules.ACCEPTED_QTY, "rl.invoice_id = :id")).param("id", id).query().listOfRows();
        Map<UUID, BigDecimal> price = new HashMap<>();
        jdbc.sql("SELECT order_line_id, unit_price FROM procurement.invoice_lines WHERE invoice_id = :id").param("id", id).query().listOfRows()
                .forEach(r -> price.put((UUID) r.get("order_line_id"), (BigDecimal) r.get("unit_price")));
        Check check = check(o, chosen, price, (BigDecimal) inv.get("printed_total"));
        String invoiceNo = (String) inv.get("invoice_no");
        if (!check.problems().isEmpty()) {
            String reasons = "Invoice " + invoiceNo + " does not match " + o.poNo() + ": " + String.join("; ", check.problems()) + ".";
            jdbc.sql("UPDATE procurement.invoices SET hold_reasons = :r, match_note = :r, net_total = :n, vat_total = :v, computed_total = :c WHERE id = :id")
                    .param("r", reasons).param("n", check.net()).param("v", check.vat()).param("c", check.computed()).param("id", id).update();
            audit.record("procurement.invoice_checked", "procurement_invoice", id, null, Map.of("result", "still on hold"));
            return orders.invoices("i.id = :key", id).get(0);
        }
        PayablesApi.PurchaseBill bill = makeBill(o, chosen, price, ((java.sql.Date) inv.get("invoice_date")).toLocalDate(), invoiceNo);
        jdbc.sql("""
                UPDATE procurement.invoices SET status = 'RECORDED', hold_reasons = NULL, bill_id = :b, bill_no = :bn, match_note = :note,
                    net_total = :n, vat_total = :v, computed_total = :c WHERE id = :id
                """).param("b", bill.billId()).param("bn", bill.billNo()).param("note", matchNote(o, chosen)).param("n", check.net()).param("v", check.vat())
                .param("c", check.computed()).param("id", id).update();
        priceDifference(o, chosen, price, ((java.sql.Date) inv.get("invoice_date")).toLocalDate(), id, invoiceNo);
        audit.record("procurement.invoice_recorded", "procurement_invoice", id, Map.of("status", "ON_HOLD"), Map.of("status", "RECORDED", "bill", bill.billNo()));
        return orders.invoices("i.id = :key", id).get(0);
    }

    PurchaseInvoiceView reject(UUID id, PurchaseNote in) {
        access.require(Permission.PAYABLES_EDIT, "reject supplier invoices");
        held(id);
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is rejected, for example that the supplier is to send a corrected invoice or credit note (3 to 500 characters).");
        CurrentUser me = access.user();
        jdbc.sql("UPDATE procurement.receipt_lines SET invoice_id = NULL WHERE invoice_id = :id").param("id", id).update();
        jdbc.sql("UPDATE procurement.invoices SET status = 'REJECTED', reject_reason = :r, rejected_by = :by, rejected_name = :name, rejected_at = :now WHERE id = :id")
                .param("r", reason).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        audit.record("procurement.invoice_rejected", "procurement_invoice", id, Map.of("status", "ON_HOLD"), Map.of("status", "REJECTED", "reason", reason));
        return orders.invoices("i.id = :key", id).stream().findFirst().orElse(null);
    }

    private Map<String, Object> held(UUID id) {
        Map<String, Object> inv = jdbc.sql("SELECT id, order_id, invoice_no, invoice_date, printed_total, status FROM procurement.invoices WHERE id = :id FOR UPDATE")
                .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Invoice", id));
        if (!"ON_HOLD".equals(inv.get("status"))) {
            throw new BusinessRuleException("WRONG_STATUS", "Only an invoice on hold can be checked again or rejected.");
        }
        return inv;
    }

    private Check check(Orders.Row o, List<Map<String, Object>> chosen, Map<UUID, BigDecimal> price, BigDecimal printed) {
        BigDecimal tolerance = settings.limits().priceTolerancePct();
        List<String> problems = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        Map<UUID, BigDecimal[]> perLine = new LinkedHashMap<>();
        for (Map<String, Object> c : chosen) {
            UUID lineId = (UUID) c.get("order_line_id");
            BigDecimal invPrice = price.getOrDefault(lineId, (BigDecimal) c.get("unit_price"));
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
        return new Check(net, vat, computed, perLine, problems);
    }

    private String matchNote(Orders.Row o, List<Map<String, Object>> chosen) {
        LinkedHashSet<String> grns = new LinkedHashSet<>();
        chosen.forEach(c -> grns.add((String) c.get("grn_no")));
        return "Matched in Procurement against " + o.poNo() + " (received " + String.join(", ", grns) + ")";
    }

    private String valuedRef(Map<String, Object> c) {
        String grnNo = (String) c.get("grn_no");
        String ref = PurchaseRules.grnRef(grnNo, ((Number) c.get("line_no")).intValue());
        return valued(ref) ? ref : valued(grnNo) ? grnNo : null;
    }

    private void priceDifference(Orders.Row o, List<Map<String, Object>> chosen, Map<UUID, BigDecimal> price, LocalDate date, UUID invoiceId, String invoiceNo) {
        BigDecimal rate = ledger.fxRate(o.currency(), date);
        Map<String, BigDecimal> byAccount = new LinkedHashMap<>();
        for (Map<String, Object> c : chosen) {
            String ref = "WEIGHBRIDGE".equals(c.get("kind")) ? null : valuedRef(c);
            if (ref == null) {
                continue;
            }
            BigDecimal po = (BigDecimal) c.get("unit_price");
            BigDecimal diff = Amounts.money(Amounts.extend((BigDecimal) c.get("accepted"), price.getOrDefault((UUID) c.get("order_line_id"), po).subtract(po)).multiply(rate));
            if (diff.signum() != 0) {
                String account = jdbc.sql("SELECT inventory_account FROM payables.goods_received WHERE grn_no = :g").param("g", ref).query(String.class).single();
                byAccount.merge(account, diff, BigDecimal::add);
            }
        }
        BigDecimal net = BigDecimal.ZERO;
        JournalRequest.Builder j = null;
        LocalDate day = "CLOSED".equals(ledger.periodStatus(date)) ? clock.today() : date;
        for (Map.Entry<String, BigDecimal> e : byAccount.entrySet()) {
            if (e.getValue().signum() == 0) {
                continue;
            }
            if (j == null) {
                j = JournalRequest.on(day).source("procurement_invoice", invoiceId, invoiceNo).memo("Price difference on " + invoiceNo + ", " + o.poNo());
            }
            if (e.getValue().signum() > 0) {
                j.debit(e.getKey(), e.getValue());
            } else {
                j.credit(e.getKey(), e.getValue().negate());
            }
            net = net.add(e.getValue());
        }
        if (j != null) {
            if (net.signum() > 0) {
                j.credit(AccountPurpose.GRNI, net).supplier(o.supplierId());
            } else if (net.signum() < 0) {
                j.debit(AccountPurpose.GRNI, net.negate()).supplier(o.supplierId());
            }
            ledger.post(j.build());
        }
    }

    private boolean valued(String grn) {
        return jdbc.sql("SELECT count(*) FROM payables.goods_received WHERE grn_no = :g AND posted_entry_id IS NOT NULL AND voided_at IS NULL").param("g", grn)
                .query(Long.class).single() > 0;
    }

    private PayablesApi.PurchaseBill makeBill(Orders.Row o, List<Map<String, Object>> chosen, Map<UUID, BigDecimal> price, LocalDate date, String invoiceNo) {
        String account = settings.accountFor(o.category());
        List<PayablesApi.PurchaseLine> billLines = new ArrayList<>();
        for (Map<String, Object> c : chosen) {
            String grnNo = (String) c.get("grn_no");
            String cite = "WEIGHBRIDGE".equals(c.get("kind")) ? "GRN-" + c.get("ticket_no") : valuedRef(c);
            billLines.add(new PayablesApi.PurchaseLine(c.get("description") + " (" + grnNo + ")", cite == null ? account : null, cite,
                    (BigDecimal) c.get("accepted"), price.getOrDefault((UUID) c.get("order_line_id"), (BigDecimal) c.get("unit_price"))));
        }
        return payables.billPurchase(new PayablesApi.PurchaseInvoice(o.supplierId(), invoiceNo, date, date.plusDays(o.paymentTermsDays()),
                o.currency(), null, o.poNo(), matchNote(o, chosen), billLines));
    }

    @Transactional(readOnly = true)
    PurchaseInvoiceList list(String view) {
        if (!access.user().has(Permission.PROCUREMENT_VIEW) && !access.user().has(Permission.PAYABLES_EDIT)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see supplier invoices.");
        }
        String v = Values.oneOf(view == null ? "TO_RECORD" : view, List.of("TO_RECORD", "RECORDED", "ON_HOLD"), "Choose to record, recorded or on hold.");
        if ("RECORDED".equals(v) || "ON_HOLD".equals(v)) {
            return new PurchaseInvoiceList(List.of(), orders.invoices("i.status = '" + v + "'", "all"));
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
