package com.pms.finance.reporting.internal;

import static com.pms.finance.reporting.internal.Detail.blocks;
import static com.pms.finance.reporting.internal.Detail.compare;
import static com.pms.finance.reporting.internal.Detail.totals;
import static com.pms.finance.reporting.internal.Detail.band;
import static com.pms.finance.reporting.internal.Detail.bands;
import static com.pms.finance.reporting.internal.Detail.bar;
import static com.pms.finance.reporting.internal.Detail.bars;
import static com.pms.finance.reporting.internal.Detail.date;
import static com.pms.finance.reporting.internal.Detail.f;
import static com.pms.finance.reporting.internal.Detail.fields;
import static com.pms.finance.reporting.internal.Detail.link;
import static com.pms.finance.reporting.internal.Detail.money;
import static com.pms.finance.reporting.internal.Detail.note;
import static com.pms.finance.reporting.internal.Detail.num;
import static com.pms.finance.reporting.internal.Detail.pct;
import static com.pms.finance.reporting.internal.Detail.status;
import static com.pms.finance.reporting.internal.Detail.step;
import static com.pms.finance.reporting.internal.Detail.steps;
import static com.pms.finance.reporting.internal.Detail.table;
import static com.pms.finance.reporting.internal.Detail.text;
import static com.pms.finance.reporting.internal.Detail.toned;
import static com.pms.finance.reporting.internal.Detail.tonnes;
import static com.pms.finance.reporting.internal.Detail.when;
import static com.pms.finance.reporting.internal.WindowReads.dec;
import static com.pms.finance.reporting.internal.WindowReads.day;
import static com.pms.finance.reporting.internal.WindowReads.file;
import static com.pms.finance.reporting.internal.WindowReads.margins;
import static com.pms.finance.reporting.internal.WindowReads.nz;
import static com.pms.finance.reporting.internal.WindowReads.str;
import static com.pms.finance.reporting.internal.WindowReads.toneOf;
import static com.pms.finance.reporting.internal.WindowReads.words;

import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Report windows for sales and receivables: invoices, corrections, receipts, customers, trucks, products and days. */
@Component
class SalesWindows {

    private static final Map<String, String> INVOICE_STATUS = Map.of("ISSUED", "Issued, unpaid", "PART_PAID", "Part paid", "PAID", "Paid",
            "VOID", "Void", "DISCARDED", "Discarded", "DRAFT", "Draft", "WRITTEN_OFF", "Written off");
    private static final Map<String, String> METHODS = Map.of("CASH", "Cash", "BANK_TRANSFER", "Bank transfer", "CHEQUE", "Cheque",
            "MTN_MOMO", "MTN mobile money", "TELECEL_CASH", "Telecel Cash", "AT_MONEY", "AT Money", "CARD", "Card", "WALLET", "Wallet");

    private final WindowReads r;

    SalesWindows(WindowReads r) {
        this.r = r;
    }

    /* ================================================================ A · invoice */

    Detail invoice(UUID id) {
        Map<String, Object> i = r.one("Invoice", id, """
                SELECT i.*, c.name AS customer, c.code AS customer_code, c.tin AS customer_tin,
                       i.total - i.paid_total - i.credited_total - i.written_off_total AS balance,
                       (SELECT o.id FROM sales.orders o WHERE o.order_no = i.order_ref LIMIT 1) AS order_id,
                       (SELECT r.invoice_no FROM billing.invoices r WHERE r.id = i.related_invoice_id) AS related_no
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id WHERE i.id = :id
                """, Map.of("id", id));
        String st = str(i.get("status"));
        BigDecimal balance = dec(i.get("balance"));
        LocalDate due = day(i.get("due_date"));
        long overdue = due != null && balance.signum() > 0 && due.isBefore(r.clock.today())
                ? java.time.temporal.ChronoUnit.DAYS.between(due, r.clock.today()) : 0;
        String kind = switch (str(i.get("kind"))) {
            case "DEBIT_NOTE" -> "Debit note";
            case "PROFORMA" -> "Pro-forma invoice";
            default -> "Tax invoice";
        };
        Detail.Builder d = new Detail.Builder("invoice", id.toString())
                .head(kind, str(i.get("invoice_no")), words(st, INVOICE_STATUS), "ISSUED".equals(st) && overdue > 0 ? "bad" : toneOf(st))
                .subtitle(str(i.get("customer")))
                .figure("Customer", i.get("customer"), "text", null, str(i.get("customer_code")), "customer:" + i.get("customer_id"))
                .figure("Total", i.get("total"), "money")
                .figure("Balance", balance, "money", balance.signum() > 0 ? (overdue > 0 ? "bad" : "warn") : "good",
                        overdue > 0 ? overdue + " days overdue" : null, null)
                .figure("E-VAT", evat(str(i.get("evat_status"))), "text", toneOf(str(i.get("evat_status"))), null, null)
                .page("Open in Billing", "/finance/billing/invoices?open=" + id);
        if ("VOID".equals(st) || "DISCARDED".equals(st)) {
            d.notice("bad", "This invoice was " + ("VOID".equals(st) ? "voided" : "discarded") + " after it was issued.");
        }
        List<Map<String, Object>> slips = r.list("""
                SELECT s.id, s.slip_no, s.vehicle_reg, s.uom, coalesce(s.bags_loaded, s.quantity) AS quantity, round(coalesce(s.net_kg / 1000, s.tonnes), 3) AS tonnes,
                       s.weighbridge_ticket, s.left_at, s.company_truck, s.delivery_confirmed_at
                FROM sales.loading_slips s WHERE s.invoice_id = :id ORDER BY s.truck_seq, s.slip_no
                """, Map.of("id", id));
        List<Map<String, Object>> trucks = new ArrayList<>();
        for (Map<String, Object> s : slips) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("slip_no", s.get("slip_no"));
            t.put("vehicle_reg", s.get("vehicle_reg"));
            t.put("load", "BAG".equals(s.get("uom")) ? dec(s.get("quantity")).stripTrailingZeros().toPlainString() + " bags" : s.get("tonnes") + " t");
            t.put("tonnes", s.get("tonnes"));
            t.put("left_at", s.get("left_at"));
            t.put("_open", "slip:" + s.get("id"));
            trucks.add(t);
        }
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(
                        f("Invoice date", i.get("invoice_date"), "date"),
                        toned(f("Due", i.get("due_date"), "date"), overdue > 0 ? "bad" : null),
                        f("Customer", i.get("customer") + (i.get("customer_tin") != null ? " · TIN " + i.get("customer_tin") : ""), "text", "customer:" + i.get("customer_id")),
                        link("Order", i.get("order_ref"), i.get("order_id") != null ? "/sales/orders/" + i.get("order_id") : null),
                        f("Corrects", i.get("related_no"), "text", i.get("related_invoice_id") != null ? "invoice:" + i.get("related_invoice_id") : null),
                        f("Issued by", join(i.get("issued_name"), null), "text"),
                        f("Issued", i.get("issued_at"), "datetime"),
                        f("Drafted by", i.get("created_name"), "text"),
                        f("Notes", i.get("notes"), "text"))),
                bands("Where the money stands", "money", List.of(
                        band("Paid", i.get("paid_total"), "good"), band("Credited", i.get("credited_total"), "info"),
                        band("Written off", i.get("written_off_total"), "neutral"), band("Still owed", balance.max(BigDecimal.ZERO), overdue > 0 ? "bad" : "warn"))),
                table(slips.size() == 1 ? "The truck behind it" : "The trucks behind it", List.of(text("slip_no", "Loading slip"), text("vehicle_reg", "Truck"),
                        text("load", "Loaded"), tonnes("tonnes", "Tonnes"), when("left_at", "Left the plant")), trucks)));
        List<Map<String, Object>> lines = r.list("""
                SELECT line_no, description, sku, quantity, uom, tonnes, unit_price, net_amount, tax_amount, line_total, source_ref,
                       (SELECT s.id FROM sales.loading_slips s WHERE s.slip_no = l.source_ref LIMIT 1) AS slip_id
                FROM billing.invoice_lines l WHERE invoice_id = :id ORDER BY line_no
                """, Map.of("id", id));
        lines.forEach(l -> {
            if (l.get("slip_id") != null) {
                l.put("_open", "slip:" + l.get("slip_id"));
            }
        });
        Map<String, Object> lineTotals = new LinkedHashMap<>();
        lineTotals.put("net_amount", i.get("subtotal"));
        lineTotals.put("tax_amount", i.get("tax_total"));
        lineTotals.put("line_total", i.get("total"));
        d.tab("lines", "Lines", lines.size(), blocks(table(null, List.of(text("description", "Description"), text("source_ref", "Truck"),
                num("quantity", "Quantity"), text("uom", "Unit"), tonnes("tonnes", "Tonnes"), money("unit_price", "Unit price"),
                money("net_amount", "Net"), money("tax_amount", "Tax"), money("line_total", "Total")), lines, lineTotals)));
        List<Map<String, Object>> taxes = r.list("""
                SELECT component, rate, base, amount, output_account FROM billing.invoice_taxes WHERE invoice_id = :id
                ORDER BY CASE component WHEN 'NHIL' THEN 1 WHEN 'GETFund' THEN 2 WHEN 'COVID-19' THEN 3 WHEN 'VAT' THEN 4 ELSE 5 END
                """, Map.of("id", id));
        d.tab("tax", "Tax", null, blocks(
                table("Taxes and levies", List.of(text("component", "Tax"), pct("rate", "Rate"), money("base", "On"), money("amount", "Amount"),
                        text("output_account", "Account")), taxes, totals("amount", i.get("tax_total"))),
                fields("E-VAT (GRA)", List.of(
                        toned(f("Status", evat(str(i.get("evat_status")))), toneOf(str(i.get("evat_status")))),
                        f("Reference", i.get("evat_reference")),
                        f("Signed", i.get("evat_signed_at"), "datetime"),
                        toned(f("Error", i.get("evat_error")), "bad")))));
        List<Map<String, Object>> pays = r.list("""
                SELECT a.created_at AS at, CASE a.kind WHEN 'RECEIPT' THEN 'Receipt' WHEN 'CREDIT' THEN 'Credit on account' ELSE initcap(lower(a.kind)) END AS kind,
                       coalesce(rc.receipt_no, src.receipt_no) AS number, a.amount, a.created_name AS by, a.reversed_at,
                       coalesce(a.receipt_id, a.source_receipt_id) AS receipt_id
                FROM receivables.allocations a LEFT JOIN receivables.receipts rc ON rc.id = a.receipt_id
                LEFT JOIN receivables.receipts src ON src.id = a.source_receipt_id
                WHERE a.invoice_id = :id ORDER BY a.created_at
                """, Map.of("id", id));
        pays.forEach(p -> {
            if (p.get("receipt_id") != null) {
                p.put("_open", "receipt:" + p.get("receipt_id"));
            }
            if (p.get("reversed_at") != null) {
                p.put("kind", p.get("kind") + " (reversed)");
                p.put("_tone", "bad");
            }
        });
        List<Map<String, Object>> corrections = r.list("""
                SELECT n.id, n.cn_no AS number, (n.decided_at AT TIME ZONE 'Africa/Accra')::date AS day, 'Credit note' AS kind, n.total AS amount, n.status, 'credit-note' AS t
                FROM receivables.credit_notes n WHERE n.invoice_id = :id
                UNION ALL
                SELECT w.id, w.write_off_no, (w.decided_at AT TIME ZONE 'Africa/Accra')::date, 'Write-off', w.amount, w.status, 'write-off'
                FROM receivables.write_offs w WHERE w.invoice_id = :id ORDER BY 3 NULLS LAST
                """, Map.of("id", id));
        corrections.forEach(c -> c.put("_open", c.get("t") + ":" + c.get("id")));
        d.tab("payments", "Payments", pays.size() + corrections.size(), blocks(
                table("Receipts and credit applied", List.of(when("at", "When"), text("kind", "Kind"), text("number", "Receipt"), money("amount", "Amount"),
                        text("by", "By")), pays),
                table("Credit notes and write-offs", List.of(date("day", "Approved"), text("kind", "Kind"), text("number", "Number"), money("amount", "Amount"),
                        status("status", "Status")), corrections)));
        List<Detail.Doc> docs = new ArrayList<>();
        Detail.Doc pdf = "DRAFT".equals(i.get("status")) ? null : r.stored("INVOICE", id, str(i.get("invoice_no")), kind + " PDF");
        docs.add(pdf);
        for (Map<String, Object> s : slips) {
            docs.add(r.slipDoc((UUID) s.get("id"), str(s.get("slip_no"))));
            docs.addAll(r.ticketDocs(str(s.get("weighbridge_ticket"))));
        }
        d.docs(docs.stream().filter(java.util.Objects::nonNull).toList());
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, list((UUID) i.get("posted_entry_id"), (UUID) i.get("cogs_entry_id")))));
        d.tab("history", "History", null, blocks(r.history(List.of("invoice"), id)));
        return d.build();
    }

    private static String evat(String s) {
        if (s == null) {
            return "Not sent";
        }
        return switch (s) {
            case "SIGNED" -> "Signed";
            case "PENDING" -> "Waiting for GRA";
            case "FAILED" -> "Failed";
            case "NOT_REQUIRED" -> "Not required";
            default -> Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase().replace('_', ' ');
        };
    }

    /* ================================================================ B · credit note, write-off */

    Detail creditNote(UUID id) {
        Map<String, Object> n = r.one("Credit note", id, """
                SELECT n.*, c.name AS customer, c.code AS customer_code, i.invoice_no FROM receivables.credit_notes n
                JOIN customers.customers c ON c.id = n.customer_id LEFT JOIN billing.invoices i ON i.id = n.invoice_id WHERE n.id = :id
                """, Map.of("id", id));
        String st = str(n.get("status"));
        String kind = switch (str(n.get("kind"))) {
            case "REBATE" -> "Volume rebate credit note";
            case "RETURN" -> "Credit note, goods returned";
            default -> "Credit note";
        };
        Detail.Builder d = new Detail.Builder("credit-note", id.toString())
                .head(kind, n.get("cn_no") != null ? str(n.get("cn_no")) : "Requested", words(st, Map.of("APPROVED", "Approved", "PENDING_APPROVAL", "Waiting for approval")), toneOf(st))
                .subtitle(str(n.get("customer")))
                .figure("Customer", n.get("customer"), "text", null, str(n.get("customer_code")), "customer:" + n.get("customer_id"))
                .figure("Net", n.get("net_amount"), "money")
                .figure("Tax", n.get("tax_amount"), "money")
                .figure("Total", n.get("total"), "money")
                .page("Open in Corrections", "/finance/billing/corrections");
        if ("REJECTED".equals(st)) {
            d.notice("bad", "This credit note was rejected" + (n.get("decision_note") != null ? ": " + n.get("decision_note") : "."));
        }
        List<Map<String, Object>> taxes = new ArrayList<>();
        r.list("SELECT s->>'component' AS component, CAST(s->>'amount' AS numeric) AS amount, s->>'account' AS account FROM receivables.credit_notes n, jsonb_array_elements(n.tax_split) s WHERE n.id = :id",
                Map.of("id", id)).forEach(taxes::add);
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(
                        f("Corrects invoice", n.get("invoice_no"), "text", n.get("invoice_id") != null ? "invoice:" + n.get("invoice_id") : null),
                        f("Reason", n.get("reason")),
                        f("Requested by", n.get("requested_name")), f("Requested", n.get("requested_at"), "datetime"),
                        f("Approved by", n.get("decided_name")), f("Decided", n.get("decided_at"), "datetime"),
                        f("Decision note", n.get("decision_note")),
                        f("Held on the account", nz(dec(n.get("to_account"))), "money"),
                        f("Goods returned", n.get("return_quantity") == null ? null : dec(n.get("return_quantity")).stripTrailingZeros().toPlainString()
                                + ("BAG".equals(n.get("return_uom")) ? " bags" : " t") + (n.get("return_description") != null ? " of " + n.get("return_description") : "")),
                        f("Return received", n.get("return_received_at"), "datetime"))),
                table("Tax taken back", List.of(text("component", "Tax"), money("amount", "Amount"), text("account", "Account")), taxes)));
        d.doc(r.stored("CREDIT_NOTE", id, str(n.get("cn_no")), "Credit note PDF"));
        d.doc(r.stored("INVOICE", (UUID) n.get("invoice_id"), str(n.get("invoice_no")), "The original invoice"));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, list((UUID) n.get("posted_entry_id"), (UUID) n.get("return_entry_id")))));
        d.tab("history", "History", null, blocks(r.history(List.of("credit_note"), id)));
        return d.build();
    }

    Detail writeOff(UUID id) {
        Map<String, Object> w = r.one("Write-off", id, """
                SELECT w.*, c.name AS customer, c.code AS customer_code, i.invoice_no FROM receivables.write_offs w
                JOIN customers.customers c ON c.id = w.customer_id JOIN billing.invoices i ON i.id = w.invoice_id WHERE w.id = :id
                """, Map.of("id", id));
        String st = str(w.get("status"));
        Detail.Builder d = new Detail.Builder("write-off", id.toString())
                .head("Write-off", str(w.get("write_off_no")), words(st, Map.of("APPROVED", "Approved", "PENDING_APPROVAL", "Waiting for approval")), toneOf(st))
                .subtitle(str(w.get("customer")))
                .figure("Customer", w.get("customer"), "text", null, str(w.get("customer_code")), "customer:" + w.get("customer_id"))
                .figure("Written off", w.get("amount"), "money")
                .figure("Invoice", w.get("invoice_no"), "text", null, null, "invoice:" + w.get("invoice_id"))
                .page("Open in Corrections", "/finance/billing/corrections");
        d.tab("overview", "Overview", null, blocks(fields(null, List.of(
                f("Invoice", w.get("invoice_no"), "text", "invoice:" + w.get("invoice_id")), f("Reason", w.get("reason")),
                f("Requested by", w.get("requested_name")), f("Requested", w.get("created_at"), "datetime"),
                f("Approved by", w.get("decided_name")), f("Decided", w.get("decided_at"), "datetime")))));
        d.doc(r.stored("INVOICE", (UUID) w.get("invoice_id"), str(w.get("invoice_no")), "The invoice written off"));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, list((UUID) w.get("posted_entry_id")))));
        d.tab("history", "History", null, blocks(r.history(List.of("write_off"), id)));
        return d.build();
    }

    /* ================================================================ C · receipt */

    Detail receipt(UUID id) {
        Map<String, Object> rc = r.one("Receipt", id, """
                SELECT r.*, c.name AS customer, c.code AS customer_code, c.tin AS customer_tin,
                       (SELECT coalesce(sum(a.amount), 0) FROM receivables.allocations a WHERE a.receipt_id = r.id AND a.reversed_at IS NULL) AS applied,
                       (SELECT a.code || ' ' || a.name FROM ledger.accounts a WHERE a.code = r.ledger_account) AS account
                FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id WHERE r.id = :id
                """, Map.of("id", id));
        String st = str(rc.get("status"));
        BigDecimal onAccount = dec(rc.get("settled_amount")).subtract(dec(rc.get("applied")));
        Detail.Builder d = new Detail.Builder("receipt", id.toString())
                .head("Official receipt", str(rc.get("receipt_no")), "REVERSED".equals(st) ? "Reversed" : "Received", "REVERSED".equals(st) ? "bad" : "good")
                .subtitle(str(rc.get("customer")))
                .figure("Customer", rc.get("customer"), "text", null, str(rc.get("customer_code")), "customer:" + rc.get("customer_id"))
                .figure("Received", rc.get("amount"), "money", null, words(rc.get("method"), METHODS), null)
                .figure("Settled", rc.get("settled_amount"), "money", null, dec(rc.get("wht_amount")).add(dec(rc.get("vat_withheld_amount"))).signum() > 0
                        ? "with tax withheld" : null, null)
                .figure("On account", onAccount.max(BigDecimal.ZERO), "money", onAccount.signum() > 0 ? "info" : null, onAccount.signum() > 0 ? "not applied yet" : null, null)
                .page("Open in Receipts", "/finance/receivables/receipts?open=" + id);
        if ("REVERSED".equals(st)) {
            d.notice("bad", "Reversed" + (rc.get("reversed_at") != null ? "" : "") + (rc.get("reversal_reason") != null ? ": " + rc.get("reversal_reason") : "."));
        }
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(
                        f("Received", rc.get("received_at"), "datetime"), f("Method", words(rc.get("method"), METHODS)),
                        f("Reference", rc.get("reference")), f("Paid by", rc.get("payer_name")),
                        f("Cashier", "payments-service".equals(rc.get("cashier_name")) ? "Bank feed, matched automatically" : rc.get("cashier_name")),
                        f("Into", rc.get("account")), f("Note", rc.get("note")))),
                fields("Tax withheld by the customer", List.of(
                        f("Withholding tax", nz(dec(rc.get("wht_amount"))), "money"), f("WHT certificate", rc.get("wht_certificate_no")),
                        f("VAT withheld", nz(dec(rc.get("vat_withheld_amount"))), "money"), f("VAT certificate", rc.get("vat_withholding_certificate_no"))))));
        List<Map<String, Object>> alloc = r.list("""
                SELECT a.created_at AS at, i.invoice_no, i.invoice_date, a.amount, a.reversed_at, a.invoice_id, a.created_name AS by
                FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.receipt_id = :id OR a.source_receipt_id = :id ORDER BY a.created_at
                """, Map.of("id", id));
        alloc.forEach(a -> {
            a.put("_open", "invoice:" + a.get("invoice_id"));
            if (a.get("reversed_at") != null) {
                a.put("_tone", "bad");
            }
        });
        d.tab("allocations", "Allocations", alloc.size(), blocks(
                table("Invoices it settled", List.of(when("at", "Applied"), text("invoice_no", "Invoice"), date("invoice_date", "Invoice date"),
                        money("amount", "Amount"), text("by", "By")), alloc, totals("amount", rc.get("applied"))),
                onAccount.signum() > 0 ? note("info", "GHS " + onAccount.setScale(2, RoundingMode.HALF_UP).toPlainString()
                        + " of this receipt is held as credit on the customer's account.") : null,
                alloc.isEmpty() ? note("neutral", "Not applied to an invoice yet.") : null));
        d.doc(r.stored("RECEIPT", id, str(rc.get("receipt_no")), "Receipt PDF"));
        for (Map<String, Object> fl : r.list("""
                SELECT f.id, f.filename, f.content_type, length(f.bytes) AS size, n.raised_name, f.created_at
                FROM sales.payment_notice_files f JOIN sales.payment_notices n ON n.id = f.notice_id WHERE n.receipt_id = :id ORDER BY f.position
                """, Map.of("id", id))) {
            d.doc(file("notice-file", fl.get("id"), str(fl.get("filename")), "Proof of payment", str(fl.get("content_type")), fl.get("size"),
                    str(fl.get("raised_name")), fl.get("created_at")));
        }
        for (Map<String, Object> fl : r.list("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM receivables.receipt_files WHERE receipt_id = :id ORDER BY uploaded_at
                """, Map.of("id", id))) {
            d.doc(file("receipt-file", fl.get("id"), str(fl.get("file_name")), switch (str(fl.get("kind"))) {
                case "WHT_CERTIFICATE" -> "WHT certificate";
                case "VAT_CERTIFICATE" -> "VAT withholding certificate";
                default -> "Attachment";
            }, str(fl.get("content_type")), fl.get("size_bytes"), str(fl.get("uploaded_name")), fl.get("uploaded_at")));
        }
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, list((UUID) rc.get("posted_entry_id"), (UUID) rc.get("reversal_entry_id")))));
        d.tab("history", "History", null, blocks(r.history(List.of("receipt"), id)));
        return d.build();
    }

    /* ================================================================ D · customer */

    Detail customer(UUID id, WindowReads.Period p) {
        Map<String, Object> c = r.one("Customer", id, """
                SELECT c.*, k.name AS contact_name, coalesce(nullif(k.phone, ''), c.phone) AS contact_phone, coalesce(nullif(k.email, ''), c.email) AS contact_email
                FROM customers.customers c LEFT JOIN LATERAL (SELECT name, phone, email FROM customers.contacts WHERE customer_id = c.id
                ORDER BY receives_statements DESC, created_at LIMIT 1) k ON true WHERE c.id = :id
                """, Map.of("id", id));
        LocalDate at = p.end();
        LocalDate from = p.start() != null ? p.start() : at.withDayOfMonth(1);
        Map<String, Object> age = r.one("Customer", id, """
                SELECT coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current, coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d1_30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d31_60, coalesce(sum(b) FILTER (WHERE d BETWEEN 61 AND 90), 0) AS d61_90,
                       coalesce(sum(b) FILTER (WHERE d > 90), 0) AS d90_plus, coalesce(sum(b), 0) AS total, count(*) AS open
                FROM (SELECT total - paid_total - credited_total - written_off_total AS b, CAST(:at AS date) - due_date AS d
                      FROM billing.invoices WHERE customer_id = :id AND status IN ('ISSUED','PART_PAID') AND invoice_date <= :at) x
                """, Map.of("id", id, "at", at));
        BigDecimal owed = dec(age.get("total"));
        BigDecimal overdue = owed.subtract(dec(age.get("current")));
        BigDecimal limit = dec(c.get("credit_limit"));
        String ar = "(SELECT code FROM ledger.accounts WHERE purpose = 'receivables')";
        Map<String, Object> st = r.one("Customer", id, """
                SELECT coalesce(sum(l.debit - l.credit) FILTER (WHERE l.entry_date < :f), 0) AS opening,
                       coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :f), 0) AS debits,
                       coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :f), 0) AS credits,
                       coalesce(sum(l.debit - l.credit), 0) AS closing
                FROM ledger.journal_lines l WHERE l.account_code = """ + ar + " AND l.customer_id = :id AND l.entry_date <= :t",
                Map.of("id", id, "f", from, "t", at));
        String status = str(c.get("status"));
        Detail.Builder d = new Detail.Builder("customer", id.toString())
                .head(segment(str(c.get("segment"))), str(c.get("code")), words(status, Map.of("ACTIVE", "Active")), toneOf(status))
                .subtitle(str(c.get("name")))
                .figure("Owes", owed, "money", overdue.signum() > 0 ? "warn" : null, age.get("open") + " open invoice" + (((Number) age.get("open")).longValue() == 1 ? "" : "s"), null)
                .figure("Overdue", overdue, "money", overdue.signum() > 0 ? "bad" : "good", null, null)
                .figure("Credit limit", limit, "money", null, limit.signum() > 0 ? owed.multiply(BigDecimal.valueOf(100)).divide(limit, 0, RoundingMode.HALF_UP) + "% used" : null, null)
                .figure("Closing balance", st.get("closing"), "money", null, "ledger, " + fmt(at), null)
                .page("Open the customer", "/finance/customers/" + id);
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(f("Name", c.get("name")), f("Trading as", c.get("trade_name")), f("TIN", c.get("tin")),
                        f("Account", words(c.get("account_type"), Map.of("ACCOUNT", "On account (credit)", "PREPAID", "Pays first", "CASH", "Cash"))),
                        f("Terms", c.get("terms_days") == null ? null : c.get("terms_days") + " days"),
                        f("Contact", join(c.get("contact_name"), join(c.get("contact_phone"), c.get("contact_email")))),
                        f("Region", c.get("region")), f("Address", c.get("address")),
                        f("Withholding agent", Boolean.TRUE.equals(c.get("wht_agent")) ? "Yes" : null))),
                bands("What's owed, by age · " + fmt(at), "money", List.of(band("Not yet due", age.get("current"), "good"),
                        band("1–30 days", age.get("d1_30"), "warn"), band("31–60 days", age.get("d31_60"), "warn"),
                        band("61–90 days", age.get("d61_90"), "bad"), band("Over 90 days", age.get("d90_plus"), "bad")))));
        List<Map<String, Object>> open = r.list("""
                SELECT id, invoice_no, invoice_date, due_date, total, total - paid_total - credited_total - written_off_total AS balance,
                       greatest(CAST(:at AS date) - due_date, 0) AS days_overdue
                FROM billing.invoices WHERE customer_id = :id AND status IN ('ISSUED','PART_PAID') AND invoice_date <= :at
                ORDER BY due_date, invoice_no LIMIT 200
                """, Map.of("id", id, "at", at));
        open.forEach(o -> {
            o.put("_open", "invoice:" + o.get("id"));
            if (((Number) o.get("days_overdue")).intValue() > 0) {
                o.put("_tone", ((Number) o.get("days_overdue")).intValue() > 60 ? "bad" : "warn");
            }
        });
        d.tab("invoices", "Open invoices", open.size(), blocks(table(null, List.of(text("invoice_no", "Invoice"), date("invoice_date", "Dated"),
                date("due_date", "Due"), num("days_overdue", "Days overdue"), money("total", "Total"), money("balance", "Owed")), open,
                Map.of("balance", owed))));
        List<Map<String, Object>> moves = r.list("""
                SELECT l.entry_date, e.entry_no, e.source_no, e.source_type, e.source_id, coalesce(l.memo, e.memo) AS memo, l.debit, l.credit, e.id AS entry_id
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = """ + ar + " AND l.customer_id = :id AND l.entry_date BETWEEN :f AND :t ORDER BY l.entry_date, e.entry_no LIMIT 400",
                Map.of("id", id, "f", from, "t", at));
        BigDecimal run = dec(st.get("opening"));
        List<Map<String, Object>> statement = new ArrayList<>();
        Map<String, Object> bf = new LinkedHashMap<>();
        bf.put("entry_date", from);
        bf.put("what", "Brought forward");
        bf.put("balance", run);
        bf.put("_tone", "muted");
        statement.add(bf);
        for (Map<String, Object> m : moves) {
            run = run.add(dec(m.get("debit"))).subtract(dec(m.get("credit")));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("entry_date", m.get("entry_date"));
            row.put("what", sourceLabel(str(m.get("source_type"))));
            row.put("ref", m.get("source_no") != null ? m.get("source_no") : m.get("entry_no"));
            row.put("debit", nz(dec(m.get("debit"))));
            row.put("credit", nz(dec(m.get("credit"))));
            row.put("balance", run);
            row.put("_open", WindowRefs.source(str(m.get("source_type")), m.get("source_id"), m.get("entry_id")));
            statement.add(row);
        }
        Map<String, Object> stTotals = new LinkedHashMap<>();
        stTotals.put("debit", st.get("debits"));
        stTotals.put("credit", st.get("credits"));
        stTotals.put("balance", st.get("closing"));
        d.tab("statement", "Statement", moves.size(), blocks(
                fields(fmt(from) + " to " + fmt(at), List.of(f("Opening balance", st.get("opening"), "money"), f("Sales and charges", st.get("debits"), "money"),
                        f("Payments and credits", st.get("credits"), "money"), f("Closing balance", st.get("closing"), "money"))),
                table(null, List.of(date("entry_date", "Date"), text("what", "Entry"), text("ref", "Number"), money("debit", "Debit"), money("credit", "Credit"),
                        money("balance", "Balance")), statement, stTotals)));
        List<Map<String, Object>> monthly = r.list("""
                WITH m AS (SELECT to_char(d, 'YYYY-MM') AS month FROM generate_series(date_trunc('month', CAST(:at AS date)) - interval '11 months',
                                  date_trunc('month', CAST(:at AS date)), interval '1 month') d)
                SELECT m.month,
                       (SELECT coalesce(sum(total), 0) FROM billing.invoices WHERE customer_id = :id AND kind = 'INVOICE' AND status NOT IN ('DRAFT','DISCARDED','VOID')
                          AND to_char(invoice_date, 'YYYY-MM') = m.month) AS billed,
                       (SELECT coalesce(sum(settled_amount), 0) FROM receivables.receipts WHERE customer_id = :id AND status = 'POSTED'
                          AND to_char((received_at AT TIME ZONE 'Africa/Accra')::date, 'YYYY-MM') = m.month) AS paid
                FROM m ORDER BY m.month
                """, Map.of("id", id, "at", at));
        List<Map<String, Object>> barsItems = new ArrayList<>();
        monthly.forEach(m -> barsItems.add(bar(monthLabel(str(m.get("month"))), m.get("billed"), m.get("paid"))));
        List<Map<String, Object>> receipts = r.list("""
                SELECT id, receipt_no, received_at, method, amount, settled_amount, status FROM receivables.receipts
                WHERE customer_id = :id AND (received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY received_at DESC LIMIT 100
                """, Map.of("id", id, "f", from, "t", at));
        receipts.forEach(x -> {
            x.put("_open", "receipt:" + x.get("id"));
            x.put("method", words(x.get("method"), METHODS));
        });
        d.tab("activity", "Activity", receipts.size(), blocks(
                bars("Billed and paid, last 12 months", "money", List.of("Billed", "Paid"), barsItems),
                table("Receipts in the period", List.of(when("received_at", "Received"), text("receipt_no", "Receipt"), text("method", "Method"),
                        money("settled_amount", "Settled"), status("status", "Status")), receipts)));
        if (margins()) {
            Map<String, Object> pr = r.one("Customer", id, """
                    SELECT coalesce((SELECT sum(l.net_amount) FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id JOIN pricing.products p ON p.sku = l.sku
                              WHERE i.customer_id = :id AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID')
                                AND p.category LIKE 'CEMENT%' AND i.invoice_date BETWEEN :f AND :t), 0) AS revenue,
                           coalesce((SELECT sum(CASE kind WHEN 'SALE' THEN amount ELSE -amount END) FROM costing.cogs_lines
                              WHERE customer_id = :id AND NOT reversed AND on_date BETWEEN :f AND :t), 0) AS cost,
                           coalesce((SELECT sum(CASE kind WHEN 'SALE' THEN tonnes ELSE -tonnes END) FROM costing.cogs_lines
                              WHERE customer_id = :id AND NOT reversed AND on_date BETWEEN :f AND :t), 0) AS tonnes
                    """, Map.of("id", id, "f", from, "t", at));
            BigDecimal rev = dec(pr.get("revenue"));
            BigDecimal gp = rev.subtract(dec(pr.get("cost")));
            BigDecimal t = dec(pr.get("tonnes"));
            d.tab("profit", "Profit", null, blocks(
                    fields(fmt(from) + " to " + fmt(at) + " · cement", List.of(f("Sales", rev, "money"), f("Cost of sales", pr.get("cost"), "money"),
                            toned(f("Gross profit", gp, "money"), gp.signum() >= 0 ? "good" : "bad"),
                            f("Margin", rev.signum() > 0 ? gp.multiply(BigDecimal.valueOf(100)).divide(rev, 1, RoundingMode.HALF_UP) : null, "percent"),
                            f("Tonnes", t, "tonnes"), f("Profit a tonne", t.signum() > 0 ? gp.divide(t, 2, RoundingMode.HALF_UP) : null, "money"),
                            f("Profit a 50 kg bag", t.signum() > 0 ? gp.divide(t, 6, RoundingMode.HALF_UP).multiply(new BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP) : null, "money")))));
        }
        d.doc(file("statement", id + "?from=" + from + "&to=" + at, "Statement of account, " + fmt(from) + " to " + fmt(at), "Statement of account",
                "application/pdf", null, null, null));
        d.tab("history", "History", null, blocks(r.history(List.of("customer"), id)));
        return d.build();
    }

    /* ================================================================ E · truck dispatch */

    Detail slip(UUID id) {
        Map<String, Object> s = r.one("Loading slip", id, """
                SELECT s.*, o.order_no, o.id AS order_id, o.transport_source, c.name AS customer, c.id AS customer_id, c.code AS customer_code,
                       coalesce(p.name, s.sku) AS product, i.status AS invoice_status, i.total AS invoice_total, i.evat_status,
                       (SELECT name FROM sales.delivery_sites ds WHERE ds.id = s.site_id) AS site
                FROM sales.loading_slips s JOIN sales.orders o ON o.id = s.order_id JOIN customers.customers c ON c.id = o.customer_id
                LEFT JOIN pricing.products p ON p.sku = s.sku LEFT JOIN billing.invoices i ON i.id = s.invoice_id WHERE s.id = :id
                """, Map.of("id", id));
        Map<String, Object> gate = r.maybe("""
                SELECT pass_no, entered_at, entered_name, exited_at, exited_name, broke_down_at, breakdown_reason FROM weighbridge.gate_passes
                WHERE slip_id = :id ORDER BY (broke_down_at IS NULL) DESC, entered_at DESC LIMIT 1
                """, Map.of("id", id)).orElse(Map.of());
        Map<String, Object> t = s.get("weighbridge_ticket") == null ? Map.of() : r.maybe("""
                SELECT id, ticket_no, source, tare_kg, gross_kg, net_kg, tare_bridge, gross_bridge, tare_at, gross_at, tare_source, gross_source,
                       review_status, reviewed_name, review_note, operator_name, weighed_at, expected_gross_kg, gross_difference_kg,
                       gross_reason, gross_note
                FROM weighbridge.tickets WHERE ticket_no = :n AND voided_at IS NULL LIMIT 1
                """, Map.of("n", s.get("weighbridge_ticket"))).orElse(Map.of());
        List<Map<String, Object>> unbilled = r.list("""
                SELECT id, status, price_error, estimated_total FROM billing.billable_items WHERE source_ref = :n AND status IN ('UNBILLED','ON_DRAFT')
                """, Map.of("n", s.get("slip_no")));
        boolean bags = "BAG".equals(s.get("uom"));
        boolean company = Boolean.TRUE.equals(s.get("company_truck"));
        BigDecimal tonnesOut = s.get("net_kg") != null ? dec(s.get("net_kg")).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP) : dec(s.get("tonnes"));
        String st = str(s.get("status"));
        Detail.Builder d = new Detail.Builder("slip", id.toString())
                .head("Truck dispatch", str(s.get("slip_no")), s.get("left_at") != null ? "Left the plant" : words(st, Map.of("ISSUED", "Waiting for the truck",
                        "WEIGHED_IN", "Inside, weighed empty", "LOADED", "Loaded", "DISPATCHED", "Weighed out")), s.get("left_at") != null ? "good" : toneOf(st))
                .subtitle(s.get("customer") + " · " + (s.get("vehicle_reg") != null ? s.get("vehicle_reg") : "no truck yet"))
                .figure("Customer", s.get("customer"), "text", null, str(s.get("customer_code")), "customer:" + s.get("customer_id"))
                .figure(bags ? "Bags" : "Tonnes", bags ? (s.get("bags_loaded") != null ? s.get("bags_loaded") : s.get("quantity")) : tonnesOut, bags ? "number" : "tonnes",
                        null, bags && s.get("bags_loaded") != null && dec(s.get("bags_loaded")).compareTo(dec(s.get("quantity"))) != 0 ? "ordered " + dec(s.get("quantity")).stripTrailingZeros().toPlainString() : null, null)
                .figure("Net weight", s.get("net_kg") == null ? null : dec(s.get("net_kg")).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP), "tonnes")
                .figure("Invoice", s.get("invoice_no") != null ? s.get("invoice_no") : unbilled.isEmpty() ? "Not yet" : "Not invoiced", "text",
                        s.get("invoice_no") != null ? "good" : !unbilled.isEmpty() && unbilled.getFirst().get("price_error") != null ? "bad" : "warn", null,
                        s.get("invoice_id") != null ? "invoice:" + s.get("invoice_id") : null)
                .page("Open the order", "/sales/orders/" + s.get("order_id"));
        if (!unbilled.isEmpty() && unbilled.getFirst().get("price_error") != null) {
            d.notice("bad", "Not invoiced: " + unbilled.getFirst().get("price_error") + ". Finance fixes the price in Pricing; the invoice follows by itself.");
        } else if (s.get("left_at") != null && s.get("invoice_id") == null && !company) {
            d.notice("bad", "This truck left the plant without an invoice. Billing → Unbilled lists it for finance.");
        } else if (s.get("road_breakdown_at") != null) {
            d.notice("warn", "Broke down on the road" + (s.get("road_breakdown_note") != null ? ": " + s.get("road_breakdown_note") : "") + ".");
        }
        List<Map<String, Object>> journey = new ArrayList<>();
        journey.add(step("Gate in", gate.get("entered_at") != null ? gate.get("entered_at") : s.get("entered_at"), gate.get("entered_at") != null || s.get("entered_at") != null ? "done" : "todo",
                str(gate.get("pass_no"))));
        journey.add(step("Weighed empty", s.get("weighed_in_at"), s.get("weighed_in_at") != null ? "done" : "todo", s.get("tare_kg") != null ? kg(s.get("tare_kg")) : null));
        journey.add(step("Loaded", s.get("loaded_at"), s.get("loaded_at") != null ? "done" : "todo", str(s.get("loaded_by_name"))));
        journey.add(step("Weighed loaded", s.get("dispatched_at"), s.get("dispatched_at") != null ? "done" : "todo", s.get("gross_kg") != null ? kg(s.get("gross_kg")) : null));
        journey.add(step("Left the plant", s.get("left_at"), s.get("left_at") != null ? "done" : "todo", str(gate.get("exited_name"))));
        journey.add(step(company ? "Invoiced on delivery" : "Invoiced", null, s.get("invoice_id") != null ? "done" : !unbilled.isEmpty() && unbilled.getFirst().get("price_error") != null ? "bad" : "todo",
                str(s.get("invoice_no"))));
        if (company) {
            journey.add(step("Delivery confirmed", s.get("delivery_confirmed_at"), s.get("delivery_confirmed_at") != null ? "done" : "todo",
                    Boolean.TRUE.equals(s.get("delivery_auto_confirmed")) ? "confirmed automatically" : str(s.get("driver_received_by"))));
        }
        markCurrent(journey);
        d.tab("overview", "Overview", null, blocks(
                steps(null, journey),
                fields(null, List.of(
                        link("Order", s.get("order_no"), "/sales/orders/" + s.get("order_id")),
                        f("Product", s.get("product")),
                        f("Ordered", dec(s.get("quantity")).stripTrailingZeros().toPlainString() + (bags ? " bags" : " t")),
                        f("Truck", s.get("vehicle_reg")), f("Driver", join(s.get("driver_name"), s.get("driver_phone"))),
                        f("Transport", company ? "Golden Cement truck" : "The customer's own truck"),
                        f("Loading point", s.get("loading_point")), f("Delivered to", s.get("site")),
                        f("Collect by", s.get("collect_by"), "datetime"))),
                s.get("invoice_id") == null ? null : fields("Invoice", List.of(
                        f("Invoice", s.get("invoice_no"), "text", "invoice:" + s.get("invoice_id")),
                        f("Total", s.get("invoice_total"), "money"), toned(f("E-VAT", evat(str(s.get("evat_status")))), toneOf(str(s.get("evat_status")))))),
                unbilled.isEmpty() ? null : fields("Waiting to be invoiced", List.of(
                        f("Status", words(unbilled.getFirst().get("status"), Map.of("UNBILLED", "Not invoiced yet", "ON_DRAFT", "On a draft invoice"))),
                        f("Estimated value", unbilled.getFirst().get("estimated_total"), "money"),
                        toned(f("Problem", unbilled.getFirst().get("price_error")), "bad"),
                        f("Who fixes it", unbilled.getFirst().get("price_error") != null ? "Finance, in Pricing" : null)))));
        if (!t.isEmpty()) {
            d.tab("weighing", "Weighing", null, blocks(fields("Ticket " + t.get("ticket_no"), List.of(
                    f("Empty (tare)", kg(t.get("tare_kg"))), f("Bridge, empty", join(t.get("tare_bridge"), source(t.get("tare_source")))), f("Weighed empty", t.get("tare_at"), "datetime"),
                    f("Loaded (gross)", kg(t.get("gross_kg"))), f("Bridge, loaded", join(t.get("gross_bridge"), source(t.get("gross_source")))), f("Weighed loaded", t.get("gross_at"), "datetime"),
                    toned(f("Net", kg(t.get("net_kg"))), "good"),
                    toned(f("Review", words(t.get("review_status"), Map.of("PENDING", "Typed by hand, waiting for the supervisor",
                            "APPROVED", t.get("reviewed_name") != null ? "Typed, confirmed by " + t.get("reviewed_name") : "Confirmed", "REJECTED", "Flagged"))),
                            "REJECTED".equals(t.get("review_status")) ? "bad" : "PENDING".equals(t.get("review_status")) ? "warn" : null),
                    f("Review note", t.get("review_note")), f("Operator", t.get("operator_name")))),
                    t.get("expected_gross_kg") == null ? null : compare("Loaded weight typed by hand", "Expected (empty + load)",
                            kg(t.get("expected_gross_kg")), "Typed", kg(t.get("gross_kg")), signedKg(t.get("gross_difference_kg")),
                            t.get("gross_reason") != null ? "warn" : "good",
                            t.get("gross_reason") == null ? "Within the tolerance"
                                    : words(t.get("gross_reason"), Map.of("BAGS_SHORT", "Bags short", "EXTRA_BAGS", "Extra bags",
                                            "BAG_WEIGHT", "Bag weight off", "SCALE", "Scale problem", "OTHER", "Other"))
                                      + (t.get("gross_note") != null ? ": " + t.get("gross_note") : "") + ". The invoice bills the bags.")));
        }
        d.doc(r.slipDoc(id, str(s.get("slip_no"))));
        d.docs(r.ticketDocs(str(s.get("weighbridge_ticket"))));
        d.doc(r.stored("INVOICE", (UUID) s.get("invoice_id"), str(s.get("invoice_no")), "Invoice PDF"));
        d.tab("history", "History", null, blocks(r.history(List.of("loading_slip"), id)));
        return d.build();
    }

    /** "+120 kg" or "−80 kg". */
    private static String signedKg(Object v) {
        if (v == null) {
            return null;
        }
        BigDecimal d = dec(v);
        return (d.signum() > 0 ? "+" : d.signum() < 0 ? "−" : "") + kg(d.abs());
    }

    /** An unbilled delivery: its truck's window when there is one, otherwise the delivery line itself. */
    Detail billable(UUID id) {
        Map<String, Object> b = r.one("Delivery", id, """
                SELECT b.*, c.name AS customer, (SELECT s.id FROM sales.loading_slips s WHERE s.slip_no = b.source_ref LIMIT 1) AS slip_id
                FROM billing.billable_items b JOIN customers.customers c ON c.id = b.customer_id WHERE b.id = :id
                """, Map.of("id", id));
        if (b.get("slip_id") != null) {
            return slip((UUID) b.get("slip_id"));
        }
        Detail.Builder d = new Detail.Builder("billable", id.toString())
                .head("Delivery to invoice", str(b.get("source_ref")), words(b.get("status"), Map.of("UNBILLED", "Not invoiced", "ON_DRAFT", "On a draft")), "warn")
                .subtitle(str(b.get("customer")))
                .figure("Customer", b.get("customer"), "text", null, null, "customer:" + b.get("customer_id"))
                .figure("Estimated value", b.get("estimated_total"), "money")
                .page("Open Unbilled", "/finance/billing/unbilled");
        if (b.get("price_error") != null) {
            d.notice("bad", "Not invoiced: " + b.get("price_error") + ".");
        }
        d.tab("overview", "Overview", null, blocks(fields(null, List.of(f("Delivered", b.get("delivery_date"), "date"), f("Order", b.get("order_ref")),
                f("Product", join(b.get("sku"), b.get("description"))), f("Quantity", dec(b.get("quantity")).stripTrailingZeros().toPlainString() + " " + b.get("uom")),
                f("Truck", b.get("vehicle"), "text"), f("Weighbridge ticket", b.get("weighbridge_ticket"))))));
        d.docs(r.ticketDocs(str(b.get("weighbridge_ticket"))));
        return d.build();
    }

    /* ================================================================ M · product */

    Detail product(String sku, WindowReads.Period p) {
        Map<String, Object> pr = r.one("Product", sku, "SELECT * FROM pricing.products WHERE sku = :s", Map.of("s", sku));
        LocalDate to = p.end();
        LocalDate from = p.start() != null ? p.start() : to.withDayOfMonth(1);
        Map<String, Object> s = r.one("Product", sku, """
                SELECT count(DISTINCT i.id) AS invoices, coalesce(sum(l.quantity) FILTER (WHERE l.uom = 'BAG'), 0) AS bags, coalesce(sum(l.tonnes), 0) AS tonnes,
                       coalesce(sum(l.net_amount), 0) AS net, coalesce(sum(l.tax_amount), 0) AS tax
                FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id
                WHERE l.sku = :s AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                """, Map.of("s", sku, "f", from, "t", to));
        BigDecimal tonnes = dec(s.get("tonnes"));
        BigDecimal net = dec(s.get("net"));
        Detail.Builder d = new Detail.Builder("product", sku)
                .head("Product", sku, Boolean.TRUE.equals(pr.get("active")) ? "On sale" : "Not on sale", Boolean.TRUE.equals(pr.get("active")) ? "good" : "neutral")
                .subtitle(pr.get("name") + " · " + fmt(from) + " to " + fmt(to))
                .figure("Net revenue", net, "money")
                .figure("Tonnes", tonnes, "tonnes")
                .figure("Price a tonne", tonnes.signum() > 0 ? net.divide(tonnes, 2, RoundingMode.HALF_UP) : null, "money")
                .figure("Invoices", s.get("invoices"), "number")
                .page("Open Pricing", "/finance/pricing");
        List<Map<String, Object>> customers = r.list("""
                SELECT c.id, c.code, c.name, count(DISTINCT i.id) AS invoices, coalesce(sum(l.tonnes), 0) AS tonnes, sum(l.net_amount) AS net
                FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id JOIN customers.customers c ON c.id = i.customer_id
                WHERE l.sku = :s AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                GROUP BY c.id ORDER BY net DESC LIMIT 25
                """, Map.of("s", sku, "f", from, "t", to));
        customers.forEach(c -> c.put("_open", "customer:" + c.get("id")));
        List<Map<String, Object>> daily = r.list("""
                SELECT i.invoice_date AS day, coalesce(sum(l.tonnes), 0) AS tonnes, sum(l.net_amount) AS net
                FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id
                WHERE l.sku = :s AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                GROUP BY 1 ORDER BY 1
                """, Map.of("s", sku, "f", from, "t", to));
        List<Map<String, Object>> dayBars = new ArrayList<>();
        daily.forEach(x -> dayBars.add(bar(shortDay(day(x.get("day"))), x.get("net"), null)));
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(f("Product", pr.get("name")), f("Category", words(pr.get("category"), Map.of())),
                        f("Sold by", "BAG".equals(pr.get("base_uom")) ? "The bag, " + dec(pr.get("kg_per_unit")).stripTrailingZeros().toPlainString() + " kg" : "The tonne"),
                        f("Bags", nz(dec(s.get("bags"))), "number"), f("Tax charged", s.get("tax"), "money"))),
                bars("Net revenue by day", "money", List.of("Net revenue"), dayBars),
                table("Biggest customers", List.of(text("code", "Code"), text("name", "Customer"), num("invoices", "Invoices"), tonnes("tonnes", "Tonnes"),
                        money("net", "Net revenue")), customers)));
        if (margins()) {
            Map<String, Object> c = r.one("Product", sku, """
                    SELECT coalesce(sum(CASE kind WHEN 'SALE' THEN tonnes ELSE -tonnes END), 0) AS tonnes,
                           coalesce(sum(CASE kind WHEN 'SALE' THEN amount ELSE -amount END), 0) AS cost,
                           coalesce(round(sum(CASE kind WHEN 'SALE' THEN 1 ELSE -1 END * tonnes * coalesce(standard_cost_per_tonne, cost_per_tonne)), 2), 0) AS standard
                    FROM costing.cogs_lines WHERE sku = :s AND NOT reversed AND on_date BETWEEN :f AND :t
                    """, Map.of("s", sku, "f", from, "t", to));
            BigDecimal ct = dec(c.get("tonnes"));
            BigDecimal cost = dec(c.get("cost"));
            BigDecimal gp = net.subtract(cost);
            BigDecimal bagKg = "BAG".equals(pr.get("base_uom")) ? dec(pr.get("kg_per_unit")) : null;
            d.tab("cost", "Cost and profit", null, blocks(
                    fields(null, List.of(f("Cost of sales", cost, "money"), f("At standard cost", c.get("standard"), "money"),
                            toned(f("Against standard", cost.subtract(dec(c.get("standard"))), "money"), cost.compareTo(dec(c.get("standard"))) > 0 ? "bad" : "good"),
                            toned(f("Gross profit", gp, "money"), gp.signum() >= 0 ? "good" : "bad"),
                            f("Margin", net.signum() > 0 ? gp.multiply(BigDecimal.valueOf(100)).divide(net, 1, RoundingMode.HALF_UP) : null, "percent"),
                            f("Cost a tonne", ct.signum() > 0 ? cost.divide(ct, 2, RoundingMode.HALF_UP) : null, "money"),
                            f("Profit a tonne", ct.signum() > 0 ? gp.divide(ct, 2, RoundingMode.HALF_UP) : null, "money"),
                            f("Profit a bag", ct.signum() > 0 && bagKg != null && bagKg.signum() > 0
                                    ? gp.divide(ct, 6, RoundingMode.HALF_UP).multiply(bagKg).divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP) : null, "money"))),
                    bands("Where each cedi of sales went", "money", List.of(band("Cost of sales", cost.max(BigDecimal.ZERO), "neutral"),
                            band("Gross profit", gp.max(BigDecimal.ZERO), "good")))));
        }
        List<Map<String, Object>> invoices = r.list("""
                SELECT i.id, i.invoice_no, i.invoice_date, c.name AS customer, sum(l.quantity) AS quantity, coalesce(sum(l.tonnes), 0) AS tonnes, sum(l.net_amount) AS net
                FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id JOIN customers.customers c ON c.id = i.customer_id
                WHERE l.sku = :s AND i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                GROUP BY i.id, c.name ORDER BY i.invoice_date DESC, i.invoice_no DESC LIMIT 100
                """, Map.of("s", sku, "f", from, "t", to));
        invoices.forEach(x -> x.put("_open", "invoice:" + x.get("id")));
        d.tab("invoices", "Invoices", ((Number) s.get("invoices")).intValue(), blocks(table(((Number) s.get("invoices")).intValue() > 100 ? "The latest 100" : null,
                List.of(date("invoice_date", "Dated"), text("invoice_no", "Invoice"), text("customer", "Customer"), num("quantity", "Quantity"),
                        tonnes("tonnes", "Tonnes"), money("net", "Net")), invoices)));
        return d.build();
    }

    /* ================================================================ N · day summaries */

    Detail collectionsDay(LocalDate day) {
        List<Map<String, Object>> receipts = r.list("""
                SELECT r.id, r.receipt_no, r.received_at, c.name AS customer, r.method, r.reference, r.amount, r.wht_amount, r.vat_withheld_amount, r.settled_amount
                FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id
                WHERE r.status = 'POSTED' AND (r.received_at AT TIME ZONE 'Africa/Accra')::date = :d ORDER BY r.received_at
                """, Map.of("d", day));
        BigDecimal total = receipts.stream().map(x -> dec(x.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, BigDecimal> byMethod = new LinkedHashMap<>();
        receipts.forEach(x -> {
            byMethod.merge(words(x.get("method"), METHODS), dec(x.get("amount")), BigDecimal::add);
            x.put("_open", "receipt:" + x.get("id"));
            x.put("method", words(x.get("method"), METHODS));
        });
        List<Map<String, Object>> parts = new ArrayList<>();
        String[] tones = {"good", "info", "warn", "neutral", "bad"};
        int k = 0;
        for (Map.Entry<String, BigDecimal> e : byMethod.entrySet()) {
            parts.add(band(e.getKey(), e.getValue(), tones[k++ % tones.length]));
        }
        Detail.Builder d = new Detail.Builder("collections-day", day.toString())
                .head("Collections", fullDay(day), receipts.size() + " receipt" + (receipts.size() == 1 ? "" : "s"), "info")
                .figure("Received", total, "money")
                .figure("Receipts", receipts.size(), "number")
                .figure("Tax withheld", receipts.stream().map(x -> dec(x.get("wht_amount")).add(dec(x.get("vat_withheld_amount")))).reduce(BigDecimal.ZERO, BigDecimal::add), "money")
                .page("Open Receipts", "/finance/receivables/receipts?from=" + day + "&to=" + day);
        d.tab("receipts", "Receipts", receipts.size(), blocks(bands("By method", "money", parts),
                table(null, List.of(when("received_at", "Time"), text("receipt_no", "Receipt"), text("customer", "Customer"), text("method", "Method"),
                        text("reference", "Reference"), money("amount", "Received")), receipts, Map.of("amount", total))));
        return d.build();
    }

    Detail tonnageDay(LocalDate day) {
        List<Map<String, Object>> trucks = r.list("""
                SELECT s.id, s.slip_no, s.vehicle_reg, c.name AS customer, coalesce(p.name, b.sku) AS product, b.tonnes, b.status, b.price_error, s.invoice_no, s.company_truck
                FROM billing.billable_items b JOIN pricing.products p ON p.sku = b.sku JOIN customers.customers c ON c.id = b.customer_id
                LEFT JOIN sales.loading_slips s ON s.slip_no = b.source_ref
                WHERE p.category LIKE 'CEMENT%' AND b.status <> 'CANCELLED' AND b.delivery_date = :d ORDER BY b.received_at
                """, Map.of("d", day));
        BigDecimal out = BigDecimal.ZERO;
        BigDecimal billed = BigDecimal.ZERO;
        for (Map<String, Object> t : trucks) {
            out = out.add(dec(t.get("tonnes")));
            boolean inv = "INVOICED".equals(t.get("status"));
            if (inv) {
                billed = billed.add(dec(t.get("tonnes")));
            }
            t.put("state", inv ? "Invoiced" : t.get("price_error") != null ? "Not invoiced: " + t.get("price_error")
                    : Boolean.TRUE.equals(t.get("company_truck")) ? "Invoiced on delivery" : "Not invoiced yet");
            t.put("_tone", inv ? null : t.get("price_error") != null ? "bad" : "warn");
            if (t.get("id") != null) {
                t.put("_open", "slip:" + t.get("id"));
            }
        }
        BigDecimal gap = out.subtract(billed);
        Detail.Builder d = new Detail.Builder("tonnage-day", day.toString())
                .head("Tonnage", fullDay(day), gap.signum() == 0 ? "All invoiced" : "Not all invoiced", gap.signum() == 0 ? "good" : "warn")
                .figure("Dispatched", out, "tonnes")
                .figure("Invoiced", billed, "tonnes", "good", null, null)
                .figure("Not yet invoiced", gap, "tonnes", gap.signum() > 0 ? "warn" : null, null, null)
                .figure("Trucks", trucks.size(), "number");
        d.tab("trucks", "Trucks", trucks.size(), blocks(
                bands(null, "tonnes", List.of(band("Invoiced", billed, "good"), band("Not yet invoiced", gap, "warn"))),
                table(null, List.of(text("slip_no", "Loading slip"), text("vehicle_reg", "Truck"), text("customer", "Customer"), text("product", "Product"),
                        tonnes("tonnes", "Tonnes"), text("invoice_no", "Invoice"), text("state", "Check")), trucks, Map.of("tonnes", out))));
        return d.build();
    }

    /* ================================================================ helpers */

    private static void markCurrent(List<Map<String, Object>> journey) {
        for (Map<String, Object> s : journey) {
            if ("todo".equals(s.get("state"))) {
                s.put("state", "current");
                return;
            }
            if ("bad".equals(s.get("state"))) {
                return;
            }
        }
    }

    static String sourceLabel(String type) {
        if (type == null) {
            return "Entry";
        }
        return switch (type) {
            case "invoice" -> "Invoice";
            case "debit_note" -> "Debit note";
            case "receipt" -> "Receipt";
            case "credit_application" -> "Credit applied";
            case "credit_note" -> "Credit note";
            case "write_off" -> "Write-off";
            case "reversal" -> "Reversal";
            case "manual_journal" -> "Journal";
            default -> Character.toUpperCase(type.charAt(0)) + type.substring(1).replace('_', ' ');
        };
    }

    private static String segment(String s) {
        if (s == null) {
            return "Customer";
        }
        return switch (s) {
            case "DISTRIBUTOR" -> "Distributor";
            case "RETAILER" -> "Retailer";
            case "CONTRACTOR" -> "Contractor";
            default -> Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase().replace('_', ' ');
        };
    }

    private static String kg(Object v) {
        if (v == null) {
            return null;
        }
        return String.format("%,d kg", dec(v).setScale(0, RoundingMode.HALF_UP).longValue());
    }

    private static String source(Object s) {
        if (s == null) {
            return null;
        }
        return switch (String.valueOf(s)) {
            case "SCALE" -> "from the scale";
            case "MANUAL" -> "typed by hand";
            case "STORED" -> "stored tare";
            default -> String.valueOf(s).toLowerCase();
        };
    }

    static String join(Object a, Object b) {
        String s = java.util.stream.Stream.of(a, b).filter(x -> x != null && !String.valueOf(x).isBlank()).map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(" · "));
        return s.isEmpty() ? null : s;
    }

    static List<UUID> list(UUID... ids) {
        List<UUID> l = new ArrayList<>();
        for (UUID u : ids) {
            if (u != null) {
                l.add(u);
            }
        }
        return l;
    }

    static String fmt(LocalDate d) {
        return d == null ? "" : d.format(DateTimeFormatter.ofPattern("d MMM yyyy"));
    }

    private static String fullDay(LocalDate d) {
        return d.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy"));
    }

    private static String shortDay(LocalDate d) {
        return d == null ? "" : d.format(DateTimeFormatter.ofPattern("d MMM"));
    }

    static String monthLabel(String ym) {
        LocalDate d = LocalDate.parse(ym + "-01");
        return d.format(DateTimeFormatter.ofPattern("MMM yy"));
    }

    @SuppressWarnings("unused")
    private static void unsupported(String what) {
        throw new BusinessRuleException("NO_WINDOW", "There's no detail window for " + what + ".");
    }
}
