package com.pms.finance.sales.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.notifications.NotificationsApi.Attachment;
import com.pms.finance.notifications.NotificationsApi.Email;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.sales.internal.Sales.OrderView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The designed e-mails a customer gets with their documents: each invoice as its truck leaves (or as a Golden Cement
 * delivery is confirmed), each receipt, each credit note, the pro-forma to pay against, the confirmed order with its
 * trucks, and the delivery to confirm. They go to the account's e-mail and every portal owner, with the PDF attached.
 */
@Component
class CustomerMail {

    private static final Logger log = LoggerFactory.getLogger(CustomerMail.class);
    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);

    private final JdbcClient jdbc;
    private final PortalEmails portalEmails;
    private final NotificationsApi notifications;
    private final CustomersApi customers;
    private final BillingApi billing;
    private final FinanceProperties properties;
    private final ObjectProvider<SalesDocuments> documents;

    CustomerMail(JdbcClient jdbc, NotificationsApi notifications, CustomersApi customers, BillingApi billing,
                 FinanceProperties properties, ObjectProvider<SalesDocuments> documents, PortalEmails portalEmails) {
        this.jdbc = jdbc;
        this.portalEmails = portalEmails;
        this.notifications = notifications;
        this.customers = customers;
        this.billing = billing;
        this.properties = properties;
        this.documents = documents;
    }

    /** The account's e-mail plus every active owner's profile e-mail (retailers buy from the distributor: Golden Cement's papers aren't theirs). */
    Set<String> recipients(UUID customerId) {
        Set<String> out = new LinkedHashSet<>();
        CustomerView c = customers.get(customerId);
        if (c.email() != null && !c.email().isBlank()) {
            out.add(c.email().trim().toLowerCase(Locale.ROOT));
        }
        out.addAll(portalEmails.of(customerId, List.of("OWNER")));
        return out;
    }

    /* ------------------------------------------------------------------ invoices */

    @ApplicationModuleListener
    void onInvoice(BillingEvents.InvoiceIssued e) {
        if (SeedFlag.active() || !("INVOICE".equals(e.kind()) || "DEBIT_NOTE".equals(e.kind()))) {
            return;
        }
        try {
            invoice(e.invoiceId());
        } catch (RuntimeException ex) {
            log.warn("Invoice e-mail for {} not queued: {}", e.invoiceNo(), ex.getMessage());
        }
    }

    void invoice(UUID invoiceId) {
        BillingApi.InvoiceSnapshot s = billing.snapshot(invoiceId);
        BillingApi.InvoiceBalance h = s.header();
        CustomerView c = customers.get(h.customerId());
        Map<String, Object> slip = jdbc.sql("""
                SELECT l.slip_no, l.vehicle_reg, l.bags_loaded, l.quantity, l.uom, l.company_truck, o.order_no, o.id AS order_id
                FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id WHERE l.invoice_id = :i ORDER BY l.truck_seq LIMIT 1
                """).param("i", invoiceId).query().listOfRows().stream().findFirst().orElse(null);
        String orderNo = slip != null ? (String) slip.get("order_no") : s.orderRef();
        boolean company = slip != null && Boolean.TRUE.equals(slip.get("company_truck"));
        String truck = slip == null || company ? null : (String) (slip.get("vehicle_reg") != null ? slip.get("vehicle_reg") : slip.get("slip_no"));
        String loaded = slip == null ? null : loaded(slip);
        boolean settled = "PAID".equals(h.status()) || h.balance() != null && h.balance().signum() == 0;
        List<Map<String, Object>> lines = new ArrayList<>();
        for (BillingApi.LinePart l : s.lines()) {
            lines.add(map("description", l.description(), "amount", l.net(),
                    "detail", qty(l.quantity(), l.uom()) + " × GH₵ " + Amounts.moneyText(l.unitPrice())));
        }
        List<Map<String, Object>> taxes = new ArrayList<>();
        for (BillingApi.TaxPart t : s.taxes()) {
            taxes.add(map("label", t.component() + (t.rate() == null ? "" : " " + t.rate().stripTrailingZeros().toPlainString() + "%"), "amount", t.amount()));
        }
        List<String[]> facts = new ArrayList<>();
        facts.add(new String[] {"DEBIT_NOTE".equals(h.kind()) ? "Debit note" : "Invoice", h.invoiceNo()});
        facts.add(new String[] {"Date", DAY.format(h.invoiceDate())});
        facts.add(new String[] {"Order", orderNo});
        facts.add(new String[] {"Truck", truck});
        facts.add(new String[] {"Loading slip", slip == null ? null : (String) slip.get("slip_no")});
        facts.add(new String[] {"Due", settled ? "Paid" : DAY.format(h.dueDate())});
        Map<String, Object> model = model(c, "Invoice");
        model.putAll(map("kind", h.kind(), "invoiceNo", h.invoiceNo(), "orderNo", orderNo, "truck", truck, "loaded", loaded,
                "delivered", company, "total", h.total(), "balance", h.balance(), "subtotal", h.subtotal(), "settled", settled,
                "dueDate", h.dueDate(), "lines", lines, "taxes", taxes, "facts", facts, "attachment", h.invoiceNo() + ".pdf",
                "verifyUrl", null, "preheader", (truck != null ? "Truck " + truck + " left Tsopoli. " : "") + "Total GH₵ "
                        + Amounts.moneyText(h.total()) + (settled ? ", paid." : ", due " + DAY.format(h.dueDate()) + ".")));
        String docType = "DEBIT_NOTE".equals(h.kind()) ? "DEBIT_NOTE" : "INVOICE";
        String subject = ("DEBIT_NOTE".equals(h.kind()) ? "Debit note " : "Invoice ") + h.invoiceNo() + ": GH₵ " + Amounts.moneyText(h.total())
                + (truck != null ? " for truck " + truck : "");
        for (String to : recipients(c.id())) {
            notifications.queue(new Email(to, subject, "invoice", model, List.of(Attachment.document(docType, invoiceId, h.invoiceNo() + ".pdf")),
                    "invoice", invoiceId, "invoice-mail:" + invoiceId + ":" + to));
        }
    }

    /* ------------------------------------------------------------------ receipts */

    @ApplicationModuleListener
    void onReceipt(ReceivablesEvents.ReceiptPosted e) {
        if (SeedFlag.active()) {
            return;
        }
        try {
            receipt(e.receiptId());
        } catch (RuntimeException ex) {
            log.warn("Receipt e-mail for {} not queued: {}", e.receiptNo(), ex.getMessage());
        }
    }

    void receipt(UUID receiptId) {
        Map<String, Object> r = jdbc.sql("""
                SELECT receipt_no, customer_id, method, amount, settled_amount, reference, received_at, wht_amount, status
                FROM receivables.receipts WHERE id = :id
                """).param("id", receiptId).query().singleRow();
        if (!"POSTED".equals(r.get("status"))) {
            return;
        }
        CustomerView c = customers.get((UUID) r.get("customer_id"));
        String receiptNo = (String) r.get("receipt_no");
        BigDecimal amount = (BigDecimal) r.get("amount");
        List<Map<String, Object>> applied = new ArrayList<>();
        BigDecimal[] used = {BigDecimal.ZERO};
        jdbc.sql("""
                SELECT i.invoice_no, a.amount, i.total - i.paid_total - i.credited_total - i.written_off_total AS left_over
                FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.receipt_id = :r AND a.reversed_at IS NULL ORDER BY i.invoice_no
                """).param("r", receiptId).query().listOfRows().forEach(a -> {
                    BigDecimal left = (BigDecimal) a.get("left_over");
                    applied.add(map("label", "Invoice " + a.get("invoice_no"), "amount", a.get("amount"),
                            "detail", left != null && left.signum() > 0 ? "GH₵ " + Amounts.moneyText(left) + " still to pay" : "Paid in full"));
                    used[0] = used[0].add((BigDecimal) a.get("amount"));
                });
        Map<String, Object> notice = jdbc.sql("""
                SELECT n.order_id, o.order_no, o.status FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id = n.order_id
                WHERE n.receipt_id = :r
                """).param("r", receiptId).query().listOfRows().stream().findFirst().orElse(null);
        String next = null;
        if (notice != null && notice.get("order_no") != null) {
            String orderNo = (String) notice.get("order_no");
            next = switch (String.valueOf(notice.get("status"))) {
                case "CONFIRMED", "LOADING" -> "Order " + orderNo + " is confirmed: your loading slips follow in a separate email.";
                case "SUBMITTED" -> "Order " + orderNo + " is with our sales manager for approval. We confirm it as soon as it is approved.";
                default -> "It is recorded against order " + orderNo + ".";
            };
        } else if (notice != null) {
            next = "It's in your wallet in the portal and pays for your next order.";
        }
        BigDecimal settled = (BigDecimal) r.get("settled_amount");
        BigDecimal onAccount = Amounts.money((settled == null ? amount : settled).subtract(used[0]).max(BigDecimal.ZERO));
        List<String[]> facts = new ArrayList<>();
        facts.add(new String[] {"Receipt", receiptNo});
        OffsetDateTime receivedAt = at(r.get("received_at"));
        facts.add(new String[] {"Received", receivedAt == null ? null : DAY.format(receivedAt.atZoneSameInstant(ACCRA))});
        facts.add(new String[] {"Paid by", method((String) r.get("method"))});
        facts.add(new String[] {"Your reference", (String) r.get("reference")});
        BigDecimal wht = (BigDecimal) r.get("wht_amount");
        if (wht != null && wht.signum() > 0) {
            facts.add(new String[] {"Tax withheld by you", "GH₵ " + Amounts.moneyText(wht)});
        }
        Map<String, Object> model = model(c, "Receipt");
        model.putAll(map("tone", "green", "receiptNo", receiptNo, "amount", amount, "method", inSentence(method((String) r.get("method"))),
                "receivedOn", receivedAt, "applied", applied, "onAccount", applied.isEmpty() ? null : onAccount, "facts", facts,
                "attachment", receiptNo + ".pdf", "next", next,
                "preheader", "We received GH₵ " + Amounts.moneyText(amount) + ". Receipt " + receiptNo + " is attached."));
        String subject = "Receipt " + receiptNo + ": GH₵ " + Amounts.moneyText(amount) + " received";
        for (String to : recipients(c.id())) {
            notifications.queue(new Email(to, subject, "receipt", model, List.of(Attachment.document("RECEIPT", receiptId, receiptNo + ".pdf")),
                    "receipt", receiptId, "receipt-mail:" + receiptId + ":" + to));
        }
    }

    /* ------------------------------------------------------------------ credit notes */

    @ApplicationModuleListener
    void onCreditNote(ReceivablesEvents.CreditNoteApproved e) {
        if (SeedFlag.active()) {
            return;
        }
        try {
            String reason = jdbc.sql("SELECT reason FROM receivables.credit_notes WHERE id = :id").param("id", e.creditNoteId())
                    .query(String.class).optional().orElse(null);
            CustomerView c = customers.get(e.customerId());
            String kind = switch (String.valueOf(e.kind())) {
                case "FULL" -> "Full credit";
                case "VOID" -> "Invoice cancelled";
                default -> "Part credit";
            };
            List<String[]> facts = new ArrayList<>();
            facts.add(new String[] {"Credit note", e.creditNoteNo()});
            facts.add(new String[] {"Against invoice", e.invoiceNo()});
            facts.add(new String[] {"Date", DAY.format(e.occurredAt().atZoneSameInstant(ACCRA))});
            facts.add(new String[] {"Reason", reason});
            Map<String, Object> model = model(c, "Credit note");
            model.putAll(map("tone", "green", "creditNoteNo", e.creditNoteNo(), "invoiceNo", e.invoiceNo(), "total", e.total(), "reason", kind,
                    "facts", facts, "attachment", e.creditNoteNo() + ".pdf",
                    "preheader", "We've credited GH₵ " + Amounts.moneyText(e.total()) + " against invoice " + e.invoiceNo() + "."));
            String subject = "Credit note " + e.creditNoteNo() + ": GH₵ " + Amounts.moneyText(e.total());
            for (String to : recipients(c.id())) {
                notifications.queue(new Email(to, subject, "credit", model,
                        List.of(Attachment.document("CREDIT_NOTE", e.creditNoteId(), e.creditNoteNo() + ".pdf")),
                        "credit_note", e.creditNoteId(), "credit-mail:" + e.creditNoteId() + ":" + to));
            }
        } catch (RuntimeException ex) {
            log.warn("Credit note e-mail for {} not queued: {}", e.creditNoteNo(), ex.getMessage());
        }
    }

    /* ------------------------------------------------------------------ order steps */

    /** Approved, to be paid upfront: the pro-forma to pay against, with how to pay. */
    void proforma(OrderView o, String step) {
        CustomerView c = customers.get(o.customerId());
        boolean attached = false;
        try {
            SalesDocuments d = documents.getIfAvailable();
            if (d != null) {
                d.order(o.id());
                attached = true;
            }
        } catch (RuntimeException e) {
            log.warn("Pro-forma for {} not rendered for its e-mail: {}", o.orderNo(), e.getMessage());
        }
        BigDecimal pay = o.total();
        Map<String, Object> model = model(c, "Pro-forma");
        model.putAll(map("tone", "green", "orderNo", o.orderNo(), "toPay", pay, "total", o.total(), "lines", orderLines(o),
                "delivery", "DELIVERY".equals(o.collection()) || "COMPANY".equals(o.transportSource()),
                "attachment", "Pro-forma " + o.orderNo() + ".pdf", "orderUrl", portal(o), "creditNote", null,
                "preheader", "Pay GH₵ " + Amounts.moneyText(pay) + " quoting " + o.orderNo() + ", then tell us in the portal."));
        String subject = "Order " + o.orderNo() + " is approved: pay GH₵ " + Amounts.moneyText(pay) + " against your pro-forma";
        List<Attachment> files = attached ? List.of(Attachment.document(SalesDocuments.ORDER, o.id(), "Pro-forma " + o.orderNo() + ".pdf")) : List.of();
        for (String to : recipients(c.id())) {
            notifications.queue(new Email(to, subject, "proforma", model, files, "order", o.id(),
                    "order:" + o.id() + ":" + step + ":" + o.version() + ":" + to));
        }
    }

    /** Confirmed: the order's trucks (or loads, for Golden Cement trucks), their days and slips. */
    void confirmed(OrderView o, String step) {
        CustomerView c = customers.get(o.customerId());
        boolean company = "COMPANY".equals(o.transportSource());
        List<Map<String, Object>> trucks = new ArrayList<>();
        jdbc.sql("""
                SELECT l.slip_no, l.vehicle_reg, l.quantity, l.uom, l.collect_on, s.name AS site
                FROM sales.loading_slips l LEFT JOIN sales.delivery_sites s ON s.id = l.site_id
                WHERE l.order_id = :o AND l.status = 'ISSUED' ORDER BY l.truck_seq
                """).param("o", o.id()).query().listOfRows().forEach(r -> trucks.add(map("plate", company ? null : r.get("vehicle_reg"),
                        "quantity", qty((BigDecimal) r.get("quantity"), (String) r.get("uom")), "slipNo", r.get("slip_no"),
                        "day", day(r.get("collect_on"), o.scheduledDate()), "site", company ? r.get("site") : null)));
        LocalDate from = o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate();
        boolean paid = !"CREDIT".equals(o.paymentMethod());
        Map<String, Object> model = model(c, "Order confirmed");
        model.putAll(map("tone", "green", "orderNo", o.orderNo(), "company", company, "paid", paid, "from", from, "trucks", trucks,
                "deadline", company || o.pickupDeadline() == null ? null : o.pickupDeadline(), "orderUrl", portal(o),
                "preheader", company ? "Golden Cement trucks deliver it from " + DAY.format(from) + "."
                        : trucks.size() + (trucks.size() == 1 ? " loading slip is" : " loading slips are") + " ready. Add your trucks in the portal."));
        String subject = company ? "Order " + o.orderNo() + " confirmed for delivery from " + DAY.format(from)
                : "Order " + o.orderNo() + " confirmed for " + DAY.format(from);
        for (String to : recipients(c.id())) {
            notifications.queue(new Email(to, subject, "confirmed", model, List.of(), "order", o.id(),
                    "order:" + o.id() + ":" + step + ":" + o.version() + ":" + to));
        }
    }

    /** A Golden Cement truck delivered: the distributor confirms it, and it is invoiced then. */
    void deliveryToConfirm(OrderView o, Sales.SlipView s, String receivedBy, String invoiceBy) {
        CustomerView c = customers.get(o.customerId());
        String truck = s.vehicleReg() != null ? s.vehicleReg() : s.slipNo();
        String loaded = qty(s.bagsLoaded() != null && "BAG".equals(s.uom()) ? s.bagsLoaded() : s.quantity(), s.uom());
        List<String[]> facts = new ArrayList<>();
        facts.add(new String[] {"Order", o.orderNo()});
        facts.add(new String[] {"Truck", truck});
        facts.add(new String[] {"Loading slip", s.slipNo()});
        facts.add(new String[] {"Delivered", loaded});
        facts.add(new String[] {"Received by", receivedBy});
        Map<String, Object> model = model(c, "Delivery");
        model.putAll(map("tone", "blue", "truck", truck, "loaded", loaded, "orderNo", o.orderNo(), "receivedBy", receivedBy,
                "invoiceBy", invoiceBy, "facts", facts, "orderUrl", portal(o),
                "preheader", "Confirm it in the portal, or tell us what was short or broken."));
        String subject = "Please confirm: " + loaded + " delivered for " + o.orderNo();
        for (String to : recipients(c.id())) {
            notifications.queue(new Email(to, subject, "delivery", model, List.of(), "order", o.id(),
                    "order:" + o.id() + ":delivery-mail:" + s.slipNo() + ":" + to));
        }
    }

    /* ------------------------------------------------------------------ helpers */

    private Map<String, Object> model(CustomerView c, String pill) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("audience", "customer");
        m.put("account", c.name());
        m.put("pill", pill);
        m.put("accountUrl", site() + "/portal/account");
        return m;
    }

    private List<Map<String, Object>> orderLines(OrderView o) {
        List<Map<String, Object>> out = new ArrayList<>();
        jdbc.sql("SELECT description, quantity, uom, unit_price, net, tax, kind FROM sales.order_lines WHERE order_id = :o ORDER BY line_no")
                .param("o", o.id()).query().listOfRows().forEach(l -> {
                    BigDecimal net = (BigDecimal) l.get("net");
                    BigDecimal tax = l.get("tax") == null ? BigDecimal.ZERO : (BigDecimal) l.get("tax");
                    String detail = "PRODUCT".equals(l.get("kind"))
                            ? qty((BigDecimal) l.get("quantity"), (String) l.get("uom")) + " × GH₵ " + Amounts.moneyText((BigDecimal) l.get("unit_price")) + " + tax"
                            : "Including tax";
                    out.add(map("description", l.get("description"), "detail", detail, "amount", net == null ? null : net.add(tax)));
                });
        return out;
    }

    private String portal(OrderView o) {
        return site() + "/portal/orders/" + o.id();
    }

    private String site() {
        String s = properties.publicBaseUrl();
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /** A TIMESTAMPTZ as the database hands it back (java.sql.Timestamp) or as java.time. */
    static OffsetDateTime at(Object v) {
        if (v instanceof OffsetDateTime t) {
            return t;
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        return v instanceof java.time.Instant i ? i.atOffset(java.time.ZoneOffset.UTC) : null;
    }

    private static LocalDate day(Object value, LocalDate fallback) {
        return value instanceof java.sql.Date d ? d.toLocalDate() : value instanceof LocalDate l ? l : fallback;
    }

    private static String loaded(Map<String, Object> slip) {
        Object bags = slip.get("bags_loaded");
        String uom = (String) slip.get("uom");
        return qty(bags != null && "BAG".equals(uom) ? new BigDecimal(bags.toString()) : (BigDecimal) slip.get("quantity"), uom);
    }

    static String qty(Object quantity, String uom) {
        BigDecimal q = quantity instanceof BigDecimal b ? b : quantity == null ? BigDecimal.ZERO : new BigDecimal(quantity.toString());
        String n = q.stripTrailingZeros().scale() <= 0 ? String.format(Locale.UK, "%,d", q.setScale(0, RoundingMode.HALF_UP).longValue())
                : Amounts.quantityText(q);
        return "BAG".equals(uom) ? n + (q.compareTo(BigDecimal.ONE) == 0 ? " bag" : " bags") : n + " t";
    }

    /** "bank transfer" and "cash" in lower case mid-sentence; brand names such as "MTN Mobile Money" keep their capitals. */
    private static String inSentence(String label) {
        return label == null || label.startsWith("MTN") || label.startsWith("Telecel") || label.startsWith("AT ")
                ? label : label.toLowerCase(Locale.ROOT);
    }

    private static String method(String m) {
        return switch (m == null ? "" : m) {
            case "BANK_TRANSFER" -> "Bank transfer";
            case "BANK_DEPOSIT" -> "Bank deposit";
            case "CASH" -> "Cash";
            case "CHEQUE" -> "Cheque";
            case "MTN_MOMO" -> "MTN Mobile Money";
            case "TELECEL_CASH" -> "Telecel Cash";
            case "AT_MONEY" -> "AT Money";
            case "CARD" -> "Card";
            default -> m;
        };
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
