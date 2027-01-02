package com.pms.finance.reporting.internal;

import static com.pms.finance.reporting.internal.Detail.blocks;
import static com.pms.finance.reporting.internal.Detail.totals;
import static com.pms.finance.reporting.internal.Detail.band;
import static com.pms.finance.reporting.internal.Detail.bands;
import static com.pms.finance.reporting.internal.Detail.bar;
import static com.pms.finance.reporting.internal.Detail.bars;
import static com.pms.finance.reporting.internal.Detail.date;
import static com.pms.finance.reporting.internal.Detail.f;
import static com.pms.finance.reporting.internal.Detail.fields;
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
import static com.pms.finance.reporting.internal.Detail.when;
import static com.pms.finance.reporting.internal.SalesWindows.fmt;
import static com.pms.finance.reporting.internal.SalesWindows.join;
import static com.pms.finance.reporting.internal.SalesWindows.list;
import static com.pms.finance.reporting.internal.SalesWindows.monthLabel;
import static com.pms.finance.reporting.internal.WindowReads.day;
import static com.pms.finance.reporting.internal.WindowReads.dec;
import static com.pms.finance.reporting.internal.WindowReads.file;
import static com.pms.finance.reporting.internal.WindowReads.nz;
import static com.pms.finance.reporting.internal.WindowReads.str;
import static com.pms.finance.reporting.internal.WindowReads.toneOf;
import static com.pms.finance.reporting.internal.WindowReads.words;

import com.pms.finance.payables.VouchersApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Report windows for payables: supplier bills, payments, advances, goods received and suppliers. */
@Component
class PayablesWindows {

    private static final Map<String, String> BILL_STATUS = Map.of("DRAFT", "Draft", "PENDING_APPROVAL", "Waiting for the finance manager",
            "POSTED", "Posted, unpaid", "PART_PAID", "Part paid", "PAID", "Paid", "ON_HOLD", "On hold", "REJECTED", "Rejected", "VOID", "Void");
    private static final Map<String, String> RUN_STATUS = Map.of("DRAFT", "Draft", "PENDING_APPROVAL", "Waiting for approval",
            "APPROVED", "Approved, not paid yet", "PROCESSING", "Part paid", "COMPLETED", "Paid", "CANCELLED", "Cancelled", "REJECTED", "Rejected");

    private final WindowReads r;
    private final VouchersApi vouchers;

    PayablesWindows(WindowReads r, VouchersApi vouchers) {
        this.r = r;
        this.vouchers = vouchers;
    }

    /* ================================================================ F · supplier bill */

    Detail bill(UUID id) {
        Map<String, Object> b = r.one("Supplier bill", id, """
                SELECT b.*, s.name AS supplier, s.code AS supplier_code, s.tin AS supplier_tin,
                       b.total - b.paid_total - b.credited_total AS balance,
                       (SELECT o.id FROM procurement.orders o WHERE o.po_no = b.po_ref LIMIT 1) AS po_id
                FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id
                """, Map.of("id", id));
        String st = str(b.get("status"));
        String cur = str(b.get("currency")).trim();
        BigDecimal balance = dec(b.get("balance"));
        LocalDate due = day(b.get("due_date"));
        boolean late = due != null && balance.signum() > 0 && due.isBefore(r.clock.today()) && !"VOID".equals(st);
        Detail.Builder d = new Detail.Builder("bill", id.toString())
                .head("Supplier bill", str(b.get("bill_no")), words(st, BILL_STATUS), late ? "bad" : toneOf(st))
                .subtitle(b.get("supplier") + (b.get("supplier_invoice_no") != null ? " · their invoice " + b.get("supplier_invoice_no") : ""))
                .figure("Supplier", b.get("supplier"), "text", null, str(b.get("supplier_code")), "supplier:" + b.get("supplier_id"))
                .figure("Total" + ("GHS".equals(cur) ? "" : " · " + cur), b.get("total"), "money")
                .figure("Withholding tax", b.get("wht_amount"), "money", null, dec(b.get("wht_rate")).signum() > 0
                        ? dec(b.get("wht_rate")).stripTrailingZeros().toPlainString() + "%" : null, null)
                .figure("Still owed", balance.max(BigDecimal.ZERO), "money", balance.signum() > 0 ? (late ? "bad" : "warn") : "good",
                        late ? java.time.temporal.ChronoUnit.DAYS.between(due, r.clock.today()) + " days past due" : null, null)
                .page("Open in Payables", "/finance/payables/bills?open=" + id);
        if ("ON_HOLD".equals(st)) {
            d.notice("warn", "On hold: " + (b.get("hold_reason") != null ? b.get("hold_reason") : "a match difference") + ".");
        } else if ("VOID".equals(st)) {
            d.notice("bad", "Voided" + (b.get("void_reason") != null ? ": " + b.get("void_reason") : "") + ".");
        } else if (b.get("waiting_for_trucks") != null) {
            d.notice("info", "Waiting for every truck to be offloaded: " + b.get("waiting_for_trucks") + ".");
        }
        List<Map<String, Object>> journey = new ArrayList<>();
        journey.add(step("Recorded", b.get("created_at"), "done", str(b.get("created_name"))));
        journey.add(step("Finance manager approved", b.get("approved_at"), b.get("approved_at") != null ? "done"
                : "REJECTED".equals(st) ? "bad" : "todo", str(b.get("approved_name"))));
        journey.add(step("Posted to the ledger", null, b.get("posted_entry_id") != null ? "done" : "todo", null));
        journey.add(step("Paid", null, "PAID".equals(st) ? "done" : "PART_PAID".equals(st) ? "current" : "todo", null));
        mark(journey);
        d.tab("overview", "Overview", null, blocks(
                steps(null, journey),
                fields(null, List.of(
                        f("Their invoice", b.get("supplier_invoice_no")), f("Bill date", b.get("bill_date"), "date"),
                        toned(f("Due", b.get("due_date"), "date"), late ? "bad" : null),
                        Detail.link("Purchase order", b.get("po_ref"), b.get("po_id") != null ? "/procurement/orders?open=" + b.get("po_id") : null),
                        f("Supplier TIN", b.get("supplier_tin")),
                        f("Match", words(b.get("match_status"), Map.of("MATCHED", "Matched to the PO and goods received", "UNMATCHED", "Not matched",
                                "DIFFERENCE", "Differs from the PO"))),
                        f("Match note", b.get("match_notes")),
                        f("Currency", "GHS".equals(cur) ? null : cur + " at " + dec(b.get("fx_rate")).stripTrailingZeros().toPlainString()),
                        f("Relief licence", b.get("relief_licence_no")),
                        f("Released by", b.get("released_name") == null ? null : b.get("released_name") + " · " + words(b.get("release_kind"),
                                Map.of("CREDIT_NOTE", "supplier credit note", "PO_AMENDMENT", "PO amendment")) + " " + b.get("release_ref")),
                        f("Notes", b.get("notes")))),
                bands("Where the bill stands", "money", List.of(
                        band("Paid", dec(b.get("paid_total")).subtract(dec(b.get("wht_withheld"))).subtract(dec(b.get("advance_applied"))), "good"),
                        band("Tax withheld", b.get("wht_withheld"), "info"), band("Advance applied", b.get("advance_applied"), "info"),
                        band("Credited", b.get("credited_total"), "neutral"), band("Still owed", balance.max(BigDecimal.ZERO), late ? "bad" : "warn")))));
        List<Map<String, Object>> lines = r.list("""
                SELECT l.line_no, l.description, l.account_code || coalesce(' ' || a.name, '') AS account, l.grn_no, l.quantity, l.unit_price,
                       l.net_amount, l.tax_code, l.tax_amount, l.grn_cost, l.ppv, (SELECT g.id FROM payables.goods_received g WHERE g.grn_no = l.grn_no) AS grn_id
                FROM payables.bill_lines l LEFT JOIN ledger.accounts a ON a.code = l.account_code WHERE l.bill_id = :id ORDER BY l.line_no
                """, Map.of("id", id));
        lines.forEach(l -> {
            if (l.get("grn_id") != null) {
                l.put("_open", "grn:" + l.get("grn_id"));
            }
        });
        Map<String, Object> lt = new LinkedHashMap<>();
        lt.put("net_amount", b.get("subtotal"));
        lt.put("tax_amount", b.get("tax_total"));
        d.tab("lines", "Lines", lines.size(), blocks(table(null, List.of(text("description", "Description"), text("account", "Account"),
                text("grn_no", "GRN"), num("quantity", "Quantity"), money("unit_price", "Unit price"), money("net_amount", "Net"),
                text("tax_code", "Tax"), money("tax_amount", "Tax amount"), money("grn_cost", "Received cost"), money("ppv", "Price variance")), lines, lt)));
        List<Map<String, Object>> taxes = r.list("""
                SELECT t.component, t.rate, t.amount, t.input_account || coalesce(' ' || a.name, '') AS account
                FROM payables.bill_taxes t LEFT JOIN ledger.accounts a ON a.code = t.input_account WHERE t.bill_id = :id ORDER BY t.component
                """, Map.of("id", id));
        d.tab("tax", "Tax", null, blocks(
                table("Input tax on the bill", List.of(text("component", "Tax"), pct("rate", "Rate"), money("amount", "Amount"), text("account", "Account")),
                        taxes, totals("amount", b.get("tax_total"))),
                fields("Withholding tax", List.of(f("Rate", dec(b.get("wht_rate")).signum() > 0 ? b.get("wht_rate") : null, "percent"),
                        f("To withhold", nz(dec(b.get("wht_amount"))), "money"), f("Withheld so far", nz(dec(b.get("wht_withheld"))), "money")))));
        List<Map<String, Object>> pays = r.list("""
                SELECT i.id, r.run_no, r.id AS run_id, i.status, i.amount, i.wht_amount, i.net_amount, i.payout_ref, i.paid_at, i.paid_entry_id
                FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id WHERE i.bill_id = :id ORDER BY r.created_at
                """, Map.of("id", id));
        pays.forEach(p -> p.put("_open", "payment:" + p.get("id")));
        List<Map<String, Object>> advances = r.list("""
                SELECT x.applied_at, a.id, a.advance_no, x.amount, x.applied_name, x.entry_id FROM payables.advance_applications x
                JOIN payables.advances a ON a.id = x.advance_id WHERE x.bill_id = :id ORDER BY x.applied_at
                """, Map.of("id", id));
        advances.forEach(a -> a.put("_open", "advance:" + a.get("id")));
        List<Map<String, Object>> credits = r.list("""
                SELECT note_no, note_date, supplier_credit_ref, total, status, reason, posted_entry_id FROM payables.debit_notes WHERE bill_id = :id ORDER BY created_at
                """, Map.of("id", id));
        d.tab("payments", "Payments", pays.size() + advances.size() + credits.size(), blocks(
                table("Payment runs", List.of(text("run_no", "Run"), status("status", "Status"), money("amount", "Gross"), money("wht_amount", "WHT"),
                        money("net_amount", "Net paid"), text("payout_ref", "Bank reference"), when("paid_at", "Paid")), pays),
                table("Advances applied", List.of(when("applied_at", "Applied"), text("advance_no", "Advance"), money("amount", "Amount"),
                        text("applied_name", "By")), advances),
                table("Supplier credit notes", List.of(date("note_date", "Dated"), text("note_no", "Number"), text("supplier_credit_ref", "Their reference"),
                        money("total", "Total"), status("status", "Status"), text("reason", "Reason")), credits),
                pays.isEmpty() && advances.isEmpty() && credits.isEmpty() ? note("neutral", "Nothing paid or credited yet.") : null));
        d.docs(billPapers(id, str(b.get("po_ref")), lines));
        Set<String> runs = new LinkedHashSet<>();
        pays.forEach(p -> runs.add(p.get("run_id") + "~" + b.get("supplier_id")));
        runs.forEach(k -> d.doc(file("voucher", k, "Payment voucher, " + runNo(pays, k), "Payment voucher", "application/pdf", null, null, null)));
        List<UUID> entries = new ArrayList<>(list((UUID) b.get("posted_entry_id")));
        pays.forEach(p -> entries.add((UUID) p.get("paid_entry_id")));
        advances.forEach(a -> entries.add((UUID) a.get("entry_id")));
        credits.forEach(c -> entries.add((UUID) c.get("posted_entry_id")));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, entries)));
        d.tab("history", "History", null, blocks(r.history(List.of("bill"), id)));
        return d.build();
    }

    private static String runNo(List<Map<String, Object>> pays, String key) {
        return pays.stream().filter(p -> key.startsWith(String.valueOf(p.get("run_id")))).map(p -> str(p.get("run_no"))).findFirst().orElse("");
    }

    /** What backs a bill: the supplier's invoice scans, the PO, and each GRN's weighing. */
    private List<Detail.Doc> billPapers(UUID billId, String poRef, List<Map<String, Object>> lines) {
        List<Detail.Doc> out = new ArrayList<>();
        for (Map<String, Object> f : r.list("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM payables.bill_files WHERE bill_id = :id ORDER BY uploaded_at
                """, Map.of("id", billId))) {
            out.add(file("bill-file", f.get("id"), str(f.get("file_name")), kind(str(f.get("kind"))), str(f.get("content_type")), f.get("size_bytes"),
                    str(f.get("uploaded_name")), r.ts(f.get("uploaded_at"))));
        }
        for (Map<String, Object> f : r.list("""
                SELECT f.id, f.file_name, f.content_type, f.size_bytes, f.uploaded_name, f.uploaded_at FROM procurement.files f
                JOIN procurement.invoices i ON i.id = f.subject_id WHERE f.subject_type = 'INVOICE' AND i.bill_id = :id ORDER BY f.uploaded_at
                """, Map.of("id", billId))) {
            out.add(file("procurement-file", f.get("id"), str(f.get("file_name")), "Supplier invoice", str(f.get("content_type")), f.get("size_bytes"),
                    str(f.get("uploaded_name")), r.ts(f.get("uploaded_at"))));
        }
        out.add(r.storedByNo("PURCHASE_ORDER", poRef, "Purchase order"));
        lines.stream().map(l -> str(l.get("grn_no"))).filter(Objects::nonNull).distinct().forEach(g -> r.maybe(
                "SELECT ticket_no FROM payables.goods_received WHERE grn_no = :g", Map.of("g", g)).ifPresent(t -> out.addAll(r.ticketDocs(str(t.get("ticket_no"))))));
        return out.stream().filter(Objects::nonNull).toList();
    }

    private static String kind(String k) {
        if (k == null) {
            return "Attachment";
        }
        return switch (k) {
            case "INVOICE", "SUPPLIER_INVOICE" -> "Supplier invoice";
            case "DELIVERY_NOTE" -> "Delivery note";
            case "WHT_CERTIFICATE" -> "WHT certificate";
            case "WHT_EXEMPTION" -> "WHT exemption certificate";
            case "TIN" -> "TIN certificate";
            case "REGISTRATION" -> "Business registration";
            default -> Character.toUpperCase(k.charAt(0)) + k.substring(1).toLowerCase().replace('_', ' ');
        };
    }

    /* ================================================================ G · supplier payment (a supplier's share of a run) */

    Detail payment(UUID itemId) {
        Map<String, Object> first = r.one("Supplier payment", itemId, """
                SELECT i.run_id, i.supplier_id FROM payables.payment_run_items i WHERE i.id = :id
                """, Map.of("id", itemId));
        return paymentGroup((UUID) first.get("run_id"), (UUID) first.get("supplier_id"), "payment", itemId.toString());
    }

    Detail paymentGroup(UUID runId, UUID supplierId, String type, String key) {
        Map<String, Object> run = r.one("Payment run", runId, "SELECT * FROM payables.payment_runs WHERE id = :id", Map.of("id", runId));
        Map<String, Object> s = r.one("Supplier", supplierId, "SELECT * FROM payables.suppliers WHERE id = :id", Map.of("id", supplierId));
        List<Map<String, Object>> items = r.list("""
                SELECT i.id, i.status, i.currency, i.amount, i.wht_amount, i.net_amount, i.payout_ref, i.paid_at, i.paid_entry_id,
                       b.id AS bill_id, b.bill_no, b.supplier_invoice_no, b.po_ref, b.wht_rate, b.fx_rate
                FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :r AND i.supplier_id = :s ORDER BY b.bill_no
                """, Map.of("r", runId, "s", supplierId));
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal wht = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        long paid = 0;
        Set<String> refs = new LinkedHashSet<>();
        Object paidAt = null;
        for (Map<String, Object> i : items) {
            gross = gross.add(dec(i.get("amount")));
            wht = wht.add(dec(i.get("wht_amount")));
            net = net.add(dec(i.get("net_amount")));
            if ("PAID".equals(i.get("status"))) {
                paid++;
                if (i.get("payout_ref") != null) {
                    refs.add(str(i.get("payout_ref")));
                }
                paidAt = i.get("paid_at");
            }
            i.put("_open", "bill:" + i.get("bill_id"));
        }
        String runStatus = str(run.get("status"));
        boolean all = !items.isEmpty() && paid == items.size();
        String state = all ? "Paid" : paid > 0 ? "Part paid" : words(runStatus, RUN_STATUS);
        String cur = items.isEmpty() ? "GHS" : str(items.getFirst().get("currency")).trim();
        Detail.Builder d = new Detail.Builder(type, key)
                .head("Supplier payment", run.get("run_no") + " · " + s.get("code"), state, all ? "good" : paid > 0 ? "warn" : toneOf(runStatus))
                .subtitle(str(s.get("name")))
                .figure("Supplier", s.get("name"), "text", null, str(s.get("code")), "supplier:" + supplierId)
                .figure("Gross" + ("GHS".equals(cur) ? "" : " · " + cur), gross, "money")
                .figure("Tax withheld", wht, "money", wht.signum() > 0 ? "info" : null, null, null)
                .figure("Net paid", net, "money", all ? "good" : null, refs.isEmpty() ? null : String.join(", ", refs), null)
                .page("Open the payment run", "/finance/payables/runs?open=" + runId);
        if ("CANCELLED".equals(runStatus) || "REJECTED".equals(runStatus)) {
            d.notice("bad", "This payment run was " + ("CANCELLED".equals(runStatus) ? "cancelled" : "rejected")
                    + (run.get("cancellation_reason") != null ? ": " + run.get("cancellation_reason") : "") + ".");
        }
        List<Map<String, Object>> journey = List.of(
                step("Prepared", run.get("created_at"), "done", str(run.get("created_name"))),
                step("Approved", run.get("approved_at"), run.get("approved_at") != null ? "done" : "REJECTED".equals(runStatus) ? "bad" : "current",
                        str(run.get("approved_name"))),
                step("Paid", paidAt, all ? "done" : run.get("approved_at") != null ? "current" : "todo", refs.isEmpty() ? null : String.join(", ", refs)));
        d.tab("overview", "Overview", null, blocks(
                steps(null, journey),
                fields(null, List.of(f("Payment run", run.get("run_no")), f("Run date", run.get("run_date"), "date"),
                        f("Paid by", s.get("momo_number") != null && s.get("bank_account") == null ? "Mobile money" : "Bank transfer"),
                        f("To", join(join(s.get("bank_name"), s.get("bank_account")), s.get("momo_number"))),
                        f("Supplier TIN", s.get("tin")),
                        f("Bank reference", refs.isEmpty() ? null : String.join(", ", refs)), f("Paid", paidAt, "datetime"))),
                bands(null, "money", List.of(band("Net paid", net, "good"), band("Tax withheld", wht, "info")))));
        d.tab("bills", "Bills", items.size(), blocks(table(null, List.of(text("bill_no", "Bill"), text("supplier_invoice_no", "Their invoice"),
                text("po_ref", "PO"), money("amount", "Gross"), pct("wht_rate", "WHT rate"), money("wht_amount", "WHT"), money("net_amount", "Net"),
                status("status", "Status"), text("payout_ref", "Bank reference")), items, Map.of("amount", gross, "wht_amount", wht, "net_amount", net))));
        vouchers.find(runId, supplierId, null).ifPresent(v -> d.figure("Payment voucher", v.voucherNo(), "text",
                VouchersApi.tone(v.status()), VouchersApi.label(v.status()), "voucher:" + v.id()));
        String no = vouchers.find(runId, supplierId, null).map(VouchersApi.Voucher::voucherNo).orElse(null);
        d.doc(file("voucher", runId + "~" + supplierId, no != null ? "Payment voucher " + no : "Payment voucher", "Payment voucher",
                "application/pdf", null, null, null));
        d.doc(file("voucher-pack", runId + "~" + supplierId, "Voucher pack (voucher, invoices, PO, GRN)", "Voucher pack", "application/pdf",
                null, null, null));
        for (Map<String, Object> i : items) {
            d.docs(billPapers((UUID) i.get("bill_id"), str(i.get("po_ref")), r.list("SELECT grn_no FROM payables.bill_lines WHERE bill_id = :b",
                    Map.of("b", i.get("bill_id")))));
        }
        List<UUID> entries = new ArrayList<>();
        items.forEach(i -> entries.add((UUID) i.get("paid_entry_id")));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, entries)));
        d.tab("history", "History", null, blocks(r.history(List.of("payment_run"), runId)));
        return d.build();
    }

    /* ================================================================ G2 · payment voucher */

    /**
     * A payment voucher through its life: prepared, approved (the authority to pay), paid and reconciled to the bank
     * statement, or stopped. The bills it pays with what was owed before and after, the payments made and who confirmed
     * them, and the voucher itself.
     */
    Detail voucher(UUID id) {
        Map<String, Object> v = r.one("Payment voucher", id, """
                SELECT st.*, s.name AS supplier, s.code AS supplier_code, s.tin, s.bank_name, s.bank_account, s.momo_number,
                       s.bank_checked_name, s.bank_checked_at,
                       (SELECT count(*) FROM payables.supplier_bank_changes c WHERE c.supplier_id = s.id AND c.status = 'PENDING') AS bank_waiting,
                       coalesce(r.created_name, a.created_name) AS prepared_name, coalesce(r.created_at, a.created_at) AS prepared_at,
                       coalesce(r.approved_name, a.approved_name) AS approved_name, coalesce(r.approved_at, a.approved_at) AS approved_at,
                       r.cancellation_reason
                FROM payables.payment_voucher_status st JOIN payables.suppliers s ON s.id = st.supplier_id
                LEFT JOIN payables.payment_runs r ON r.id = st.run_id
                LEFT JOIN payables.advances a ON a.id = st.advance_id
                WHERE st.voucher_id = :id
                """, Map.of("id", id));
        String status = str(v.get("status"));
        boolean advance = v.get("advance_id") != null;
        String cur = str(v.get("currency")).trim();
        BigDecimal net = dec(v.get("net"));
        BigDecimal paidNet = dec(v.get("paid_net"));
        long bankItems = ((Number) v.get("bank_items")).longValue();
        long matched = ((Number) v.get("matched_items")).longValue();
        boolean stopped = "REJECTED".equals(status) || "CANCELLED".equals(status);
        Detail.Builder d = new Detail.Builder("voucher", id.toString())
                .head("Payment voucher", str(v.get("voucher_no")), VouchersApi.label(status), VouchersApi.tone(status))
                .subtitle(str(v.get("supplier")) + " · " + (advance ? "Advance " : "Payment run ") + v.get("source_no"))
                .figure("Supplier", v.get("supplier"), "text", null, str(v.get("supplier_code")), "supplier:" + v.get("supplier_id"))
                .figure("To pay" + ("GHS".equals(cur) ? "" : " · " + cur), net, "money")
                .figure("Paid", paidNet, "money", paidNet.compareTo(net) >= 0 && net.signum() > 0 ? "good" : paidNet.signum() > 0 ? "warn" : null,
                        str(v.get("reference")), null)
                .figure("Bank statement", bankItems == 0 ? "—" : matched + " of " + bankItems + " matched", "text",
                        bankItems > 0 && matched >= bankItems ? "good" : bankItems > 0 ? "warn" : null, null, null)
                .page(advance ? "Open in Advances" : "Open the payment run",
                        advance ? "/finance/payables/advances?open=" + v.get("advance_id") : "/finance/payables/runs?open=" + v.get("run_id"));
        if ("DRAFT".equals(status) || "PENDING_APPROVAL".equals(status)) {
            d.notice("warn", "Not an authority to pay: no money may be paid on this voucher until it is approved.");
        } else if (stopped) {
            d.notice("bad", "This payment was " + ("CANCELLED".equals(status) ? "cancelled" : "rejected")
                    + (v.get("cancellation_reason") != null ? ": " + v.get("cancellation_reason") : "") + ". Nothing was paid.");
        } else if (((Number) v.get("bank_waiting")).longValue() > 0) {
            d.notice("warn", "A change to this supplier's bank details is waiting for approval: payments go to the details on file.");
        }
        String approvedState = v.get("approved_at") != null ? "done" : stopped ? "bad" : "PENDING_APPROVAL".equals(status) ? "current" : "todo";
        boolean anyPaid = paidNet.signum() > 0 || ((Number) v.get("paid_items")).longValue() > 0;
        List<Map<String, Object>> journey = List.of(
                step("Prepared", v.get("prepared_at"), "done", str(v.get("prepared_name"))),
                step(stopped ? ("CANCELLED".equals(status) ? "Cancelled" : "Rejected") : "Approved to pay", v.get("approved_at"), approvedState,
                        str(v.get("approved_name"))),
                step("PARTIALLY_PAID".equals(status) ? "Partly paid" : "Paid", v.get("paid_at"),
                        List.of("PAID", "RECONCILED").contains(status) ? "done" : anyPaid || "APPROVED".equals(status) ? "current" : "todo",
                        str(v.get("reference"))),
                step("Reconciled", null, "RECONCILED".equals(status) ? "done" : "PAID".equals(status) ? "current" : "todo",
                        bankItems == 0 ? null : matched + " of " + bankItems + " on a statement"));
        String bankLine = join(join(v.get("bank_name"), v.get("bank_account")), v.get("momo_number") != null ? "MoMo " + v.get("momo_number") : null);
        d.tab("overview", "Overview", null, blocks(
                steps(null, journey),
                fields(null, List.of(f("Pay to", v.get("supplier")), f("Supplier TIN", v.get("tin")),
                        f("Method", v.get("bank_account") != null ? "Bank transfer" : v.get("momo_number") != null ? "Mobile money" : "Cheque"),
                        f("Bank details", bankLine),
                        f("Bank details approved", v.get("bank_checked_name") == null ? "As given when the supplier was added"
                                : v.get("bank_checked_name") + " · " + fmt(day(v.get("bank_checked_at")))),
                        f(advance ? "Advance" : "Payment run", v.get("source_no"), null, advance ? "advance:" + v.get("advance_id") : null),
                        f("Pay on", v.get("pay_on"), "date"), f("Bank reference", v.get("reference")), f("Paid", v.get("paid_at"), "datetime"))),
                dec(v.get("wht")).signum() == 0 && paidNet.signum() == 0 ? null
                        : bands(null, "money", List.of(band("Net to pay", net, null), band("Tax withheld", v.get("wht"), "info"), band("Paid", paidNet, "good")))));
        List<Map<String, Object>> items;
        if (advance) {
            items = r.list("""
                    SELECT a.advance_no AS bill_no, NULL AS supplier_invoice_no, a.po_ref, a.amount, 0 AS wht_amount, a.amount AS net_amount,
                           CASE WHEN a.paid_at IS NOT NULL THEN 'PAID' ELSE 'PENDING' END AS status, a.paid_ref AS payout_ref, a.paid_at,
                           a.paid_name, NULL::numeric AS owed_before, NULL::numeric AS owed_after,
                           sl.line_date AS bank_date, sl.reference AS bank_reference, 'advance:' || a.id AS _open
                    FROM payables.advances a
                    LEFT JOIN LATERAL (SELECT l.line_date, l.reference FROM banking.payment_matches m JOIN banking.statement_lines l ON l.id = m.line_id
                                       WHERE m.kind = 'ADVANCE' AND m.payment_id = a.id AND m.matched LIMIT 1) sl ON true
                    WHERE a.id = :a
                    """, Map.of("a", v.get("advance_id")));
        } else {
            items = r.list("""
                    SELECT b.bill_no, b.supplier_invoice_no, b.po_ref, i.amount, i.wht_amount, i.net_amount, i.status, i.payout_ref, i.paid_at, i.paid_name,
                           CASE WHEN i.status = 'PAID' THEN b.total - b.paid_total - b.credited_total + i.amount ELSE b.total - b.paid_total - b.credited_total END AS owed_before,
                           CASE WHEN i.status = 'PAID' THEN b.total - b.paid_total - b.credited_total ELSE greatest(b.total - b.paid_total - b.credited_total - i.amount, 0) END AS owed_after,
                           sl.line_date AS bank_date, sl.reference AS bank_reference, 'bill:' || b.id AS _open
                    FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                    LEFT JOIN LATERAL (SELECT l.line_date, l.reference FROM banking.payment_matches m JOIN banking.statement_lines l ON l.id = m.line_id
                                       WHERE m.kind = 'PAYMENT' AND m.payment_id = i.id AND m.matched LIMIT 1) sl ON true
                    WHERE i.run_id = :r AND i.supplier_id = :s ORDER BY b.bill_no
                    """, Map.of("r", v.get("run_id"), "s", v.get("supplier_id")));
        }
        if (!advance) {
            d.tab("bills", "Bills", items.size(), blocks(table(null, List.of(text("bill_no", "Bill"), text("supplier_invoice_no", "Their invoice"),
                    text("po_ref", "PO"), money("owed_before", "Owed before"), money("amount", "Settles"), money("wht_amount", "WHT"),
                    money("net_amount", "Net"), money("owed_after", "Left after"), status("status", "Status")), items,
                    totals("amount", v.get("gross"), "wht_amount", v.get("wht"), "net_amount", net))));
        }
        List<Map<String, Object>> paid = items.stream().filter(i -> "PAID".equals(i.get("status"))).toList();
        d.tab("payments", "Payments", paid.size(), blocks(
                paid.isEmpty() ? note("neutral", stopped ? "Nothing was paid on this voucher." : "Nothing paid yet. The officer confirms each payment with its bank reference.")
                        : table(null, List.of(when("paid_at", "Paid"), text("bill_no", advance ? "Advance" : "Bill"), text("payout_ref", "Bank reference"),
                                money("net_amount", "Net"), text("paid_name", "Confirmed by"), date("bank_date", "On the statement"),
                                text("bank_reference", "Statement reference")), paid, totals("net_amount", paidNet))));
        if (advance) {
            d.tab("history", "History", null, blocks(r.history(List.of("advance"), v.get("advance_id"))));
        } else {
            d.tab("history", "History", null, blocks(r.history(List.of("payment_run"), v.get("run_id"))));
        }
        String key = advance ? str(v.get("advance_id")) : v.get("run_id") + "~" + v.get("supplier_id");
        d.doc(file(advance ? "advance-voucher" : "voucher", key, "Payment voucher " + v.get("voucher_no"), "Payment voucher",
                "application/pdf", null, null, null));
        if (!advance) {
            d.doc(file("voucher-pack", key, "Voucher pack (voucher, invoices, PO, GRN)", "Voucher pack", "application/pdf", null, null, null));
        }
        return d.build();
    }

    /* ================================================================ H · supplier advance */

    Detail advance(UUID id) {
        Map<String, Object> a = r.one("Supplier advance", id, """
                SELECT a.*, s.name AS supplier, s.code AS supplier_code, s.bank_name, s.bank_account, s.momo_number,
                       coalesce((SELECT sum(x.amount) FROM payables.advance_applications x WHERE x.advance_id = a.id), 0) AS applied,
                       (SELECT o.id FROM procurement.orders o WHERE o.po_no = a.po_ref LIMIT 1) AS po_id
                FROM payables.advances a JOIN payables.suppliers s ON s.id = a.supplier_id WHERE a.id = :id
                """, Map.of("id", id));
        String st = str(a.get("status"));
        BigDecimal open = dec(a.get("amount")).subtract(dec(a.get("applied")));
        String cur = str(a.get("currency")).trim();
        Detail.Builder d = new Detail.Builder("advance", id.toString())
                .head("Supplier advance", str(a.get("advance_no")), words(st, Map.of("PENDING_APPROVAL", "Waiting for approval", "APPROVED", "Approved, not paid yet",
                        "PAID", open.signum() > 0 ? "Paid, not all applied" : "Paid and applied")), toneOf(st))
                .subtitle(str(a.get("supplier")))
                .figure("Supplier", a.get("supplier"), "text", null, str(a.get("supplier_code")), "supplier:" + a.get("supplier_id"))
                .figure("Advanced" + ("GHS".equals(cur) ? "" : " · " + cur), a.get("amount"), "money")
                .figure("Applied to bills", a.get("applied"), "money", "info", null, null)
                .figure("Still open", open, "money", open.signum() > 0 ? "warn" : "good", null, null)
                .page("Open in Advances", "/finance/payables/advances?open=" + id);
        List<Map<String, Object>> journey = List.of(
                step("Requested", a.get("created_at"), "done", str(a.get("created_name"))),
                step("Approved", a.get("approved_at"), a.get("approved_at") != null ? "done" : "REJECTED".equals(st) ? "bad" : "current", str(a.get("approved_name"))),
                step("Paid", a.get("paid_at"), a.get("paid_at") != null ? "done" : a.get("approved_at") != null ? "current" : "todo", str(a.get("paid_ref"))),
                step("Applied to bills", null, a.get("paid_at") == null ? "todo" : open.signum() <= 0 ? "done" : "current", null));
        d.tab("overview", "Overview", null, blocks(steps(null, journey),
                fields(null, List.of(f("For", a.get("purpose")),
                        Detail.link("Purchase order", a.get("po_ref"), a.get("po_id") != null ? "/procurement/orders?open=" + a.get("po_id") : null),
                        f("Paid to", join(join(a.get("bank_name"), a.get("bank_account")), a.get("momo_number"))),
                        f("Bank reference", a.get("paid_ref")), f("Paid by", a.get("paid_name")),
                        f("Exchange rate", "GHS".equals(cur) ? null : dec(a.get("fx_rate")).stripTrailingZeros().toPlainString()))),
                bands(null, "money", List.of(band("Applied", a.get("applied"), "info"), band("Open", open.max(BigDecimal.ZERO), "warn")))));
        List<Map<String, Object>> apps = r.list("""
                SELECT x.applied_at, b.id AS bill_id, b.bill_no, b.supplier_invoice_no, x.amount, x.applied_name, x.entry_id
                FROM payables.advance_applications x JOIN payables.bills b ON b.id = x.bill_id WHERE x.advance_id = :id ORDER BY x.applied_at
                """, Map.of("id", id));
        apps.forEach(x -> x.put("_open", "bill:" + x.get("bill_id")));
        d.tab("applications", "Applied", apps.size(), blocks(table(null, List.of(when("applied_at", "Applied"), text("bill_no", "Bill"),
                text("supplier_invoice_no", "Their invoice"), money("amount", "Amount"), text("applied_name", "By")), apps,
                totals("amount", a.get("applied"))), apps.isEmpty() ? note("neutral", "Not applied to a bill yet.") : null));
        String no = vouchers.find(null, null, id).map(VouchersApi.Voucher::voucherNo).orElse(null);
        d.doc(file("advance-voucher", id, no != null ? "Payment voucher " + no : "Payment voucher", "Payment voucher", "application/pdf", null, null, null));
        d.doc(r.storedByNo("PURCHASE_ORDER", str(a.get("po_ref")), "Purchase order"));
        List<UUID> entries = new ArrayList<>(list((UUID) a.get("paid_entry_id")));
        apps.forEach(x -> entries.add((UUID) x.get("entry_id")));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, entries)));
        d.tab("history", "History", null, blocks(r.history(List.of("advance"), id)));
        return d.build();
    }

    /* ================================================================ I · goods received */

    Detail grn(String key) {
        UUID id = uuidOrNull(key);
        Map<String, Object> g = r.one("Goods received note", key, """
                SELECT g.*, s.name AS supplier, s.code AS supplier_code, (SELECT o.id FROM procurement.orders o WHERE o.po_no = g.po_ref LIMIT 1) AS po_id
                FROM payables.goods_received g JOIN payables.suppliers s ON s.id = g.supplier_id
                WHERE g.id = CAST(:id AS uuid) OR g.grn_no = :no
                """, java.util.Map.of("id", id == null ? "00000000-0000-0000-0000-000000000000" : id.toString(), "no", key));
        UUID gid = (UUID) g.get("id");
        List<Map<String, Object>> billed = r.list("""
                SELECT b.id AS bill_id, b.bill_no, b.status, l.description, l.quantity, l.net_amount, l.grn_cost, l.ppv, e.entry_date
                FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id LEFT JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                WHERE l.grn_no = :n ORDER BY b.bill_no, l.line_no
                """, Map.of("n", g.get("grn_no")));
        billed.forEach(x -> x.put("_open", "bill:" + x.get("bill_id")));
        List<Map<String, Object>> returns = r.list("""
                SELECT return_no, sku, quantity, base_amount, reason, created_name, created_at, entry_id FROM payables.grn_returns WHERE grn_id = :g ORDER BY created_at
                """, Map.of("g", gid));
        BigDecimal value = dec(g.get("base_total"));
        BigDecimal invoiced = billed.stream().filter(x -> x.get("entry_date") != null).map(x -> dec(x.get("grn_cost"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal returned = returns.stream().map(x -> dec(x.get("base_amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal open = value.subtract(invoiced).subtract(returned);
        boolean voided = g.get("voided_at") != null;
        Detail.Builder d = new Detail.Builder("grn", gid.toString())
                .head("Goods received note", str(g.get("grn_no")), voided ? "Voided" : open.signum() == 0 ? "Fully invoiced" : "Waiting for the bill",
                        voided ? "bad" : open.signum() == 0 ? "good" : "warn")
                .subtitle(str(g.get("supplier")))
                .figure("Supplier", g.get("supplier"), "text", null, str(g.get("supplier_code")), "supplier:" + g.get("supplier_id"))
                .figure("Received value", value, "money")
                .figure("Invoiced", invoiced, "money", "good", null, null)
                .figure("Not invoiced", open, "money", open.signum() != 0 ? "warn" : null, null, null)
                .page("Open in Payables", "/finance/payables/received?open=" + gid);
        if (voided) {
            d.notice("bad", "Voided" + (g.get("void_reason") != null ? ": " + g.get("void_reason") : "") + ".");
        }
        List<Map<String, Object>> goods = r.list("""
                SELECT x->>'sku' AS sku, x->>'description' AS description, CAST(x->>'quantity' AS numeric) AS quantity, x->>'uom' AS uom,
                       CAST(x->>'unitCost' AS numeric) AS unit_cost, round(CAST(x->>'quantity' AS numeric) * CAST(x->>'unitCost' AS numeric), 2) AS value
                FROM payables.goods_received g, jsonb_array_elements(g.lines) x WHERE g.id = :g
                """, Map.of("g", gid));
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(f("Received", g.get("received_on"), "date"),
                        Detail.link("Purchase order", g.get("po_ref"), g.get("po_id") != null ? "/procurement/orders?open=" + g.get("po_id") : null),
                        f("Weighbridge ticket", g.get("ticket_no")), f("Received by", g.get("received_by")),
                        f("Into", g.get("inventory_account")),
                        f("Currency", "GHS".equals(str(g.get("currency")).trim()) ? null : str(g.get("currency")).trim() + " at "
                                + dec(g.get("fx_rate")).stripTrailingZeros().toPlainString()))),
                table("Goods", List.of(text("description", "Goods"), text("sku", "Code"), num("quantity", "Quantity"), text("uom", "Unit"),
                        money("unit_cost", "Unit cost"), money("value", "Value")), goods, totals("value", g.get("txn_total"))),
                bands(null, "money", List.of(band("Invoiced", invoiced, "good"), band("Returned", returned, "neutral"), band("Not invoiced", open.max(BigDecimal.ZERO), "warn")))));
        d.tab("billing", "Billed", billed.size() + returns.size(), blocks(
                table("Bill lines against it", List.of(text("bill_no", "Bill"), status("status", "Status"), text("description", "Line"),
                        num("quantity", "Quantity"), money("net_amount", "Billed"), money("grn_cost", "Received cost"), money("ppv", "Price variance")), billed),
                table("Returned to the supplier", List.of(when("created_at", "Returned"), text("return_no", "Return"), text("sku", "Goods"),
                        num("quantity", "Quantity"), money("base_amount", "Value"), text("reason", "Reason")), returns),
                billed.isEmpty() ? note("warn", "No supplier bill has been matched to this delivery yet.") : null));
        d.docs(r.ticketDocs(str(g.get("ticket_no"))));
        d.doc(r.storedByNo("PURCHASE_ORDER", str(g.get("po_ref")), "Purchase order"));
        List<UUID> entries = new ArrayList<>(list((UUID) g.get("posted_entry_id")));
        returns.forEach(x -> entries.add((UUID) x.get("entry_id")));
        d.tab("ledger", "Ledger", null, blocks(r.ledger(null, entries)));
        d.tab("history", "History", null, blocks(r.history(List.of("goods_received"), gid)));
        return d.build();
    }

    /* ================================================================ J · supplier */

    Detail supplier(UUID id, WindowReads.Period p) {
        Map<String, Object> s = r.one("Supplier", id, "SELECT * FROM payables.suppliers WHERE id = :id", Map.of("id", id));
        LocalDate at = p.end();
        LocalDate from = p.start() != null ? p.start() : at.withDayOfMonth(1);
        Map<String, Object> age = r.one("Supplier", id, """
                SELECT coalesce(sum(b) FILTER (WHERE d <= 0), 0) AS current, coalesce(sum(b) FILTER (WHERE d BETWEEN 1 AND 30), 0) AS d1_30,
                       coalesce(sum(b) FILTER (WHERE d BETWEEN 31 AND 60), 0) AS d31_60, coalesce(sum(b) FILTER (WHERE d BETWEEN 61 AND 90), 0) AS d61_90,
                       coalesce(sum(b) FILTER (WHERE d > 90), 0) AS d90_plus, coalesce(sum(b), 0) AS total, count(*) AS open
                FROM (SELECT round((total - paid_total - credited_total) * fx_rate, 2) AS b, CAST(:at AS date) - due_date AS d
                      FROM payables.bills WHERE supplier_id = :id AND status IN ('POSTED','PART_PAID')) x
                """, Map.of("id", id, "at", at));
        BigDecimal owed = dec(age.get("total"));
        BigDecimal overdue = owed.subtract(dec(age.get("current")));
        BigDecimal advances = dec(r.one("Supplier", id, """
                SELECT coalesce(sum(round((a.amount - coalesce((SELECT sum(x.amount) FROM payables.advance_applications x WHERE x.advance_id = a.id), 0)) * a.fx_rate, 2)), 0) AS open
                FROM payables.advances a WHERE a.supplier_id = :id AND a.status = 'PAID'
                """, Map.of("id", id)).get("open"));
        BigDecimal paidIn = dec(r.one("Supplier", id, """
                SELECT coalesce(sum(round(i.net_amount * coalesce(i.payment_fx_rate, 1), 2)), 0) AS paid FROM payables.payment_run_items i
                WHERE i.supplier_id = :id AND i.status = 'PAID' AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                """, Map.of("id", id, "f", from, "t", at)).get("paid"));
        String st = str(s.get("status"));
        Detail.Builder d = new Detail.Builder("supplier", id.toString())
                .head("Supplier", str(s.get("code")), words(st, Map.of("ACTIVE", "Active")), toneOf(st))
                .subtitle(str(s.get("name")))
                .figure("We owe", owed, "money", overdue.signum() > 0 ? "warn" : null, age.get("open") + " open bill" + (((Number) age.get("open")).longValue() == 1 ? "" : "s"), null)
                .figure("Past due", overdue, "money", overdue.signum() > 0 ? "bad" : "good", null, null)
                .figure("Advances open", advances, "money", advances.signum() > 0 ? "info" : null, null, null)
                .figure("Paid in the period", paidIn, "money", null, fmt(from) + " to " + fmt(at), null)
                .page("Open the supplier", "/finance/payables/suppliers?open=" + id);
        if (Boolean.TRUE.equals(s.get("wht_exempt")) && s.get("wht_exempt_expires_on") != null && day(s.get("wht_exempt_expires_on")).isBefore(r.clock.today())) {
            d.notice("warn", "The withholding exemption certificate expired on " + fmt(day(s.get("wht_exempt_expires_on"))) + ": tax is withheld again.");
        }
        d.tab("overview", "Overview", null, blocks(
                fields(null, List.of(f("Name", s.get("name")), f("TIN", s.get("tin")), f("Category", words(s.get("category"), Map.of())),
                        f("Currency", str(s.get("currency")).trim()), f("Terms", s.get("terms_days") == null ? null : s.get("terms_days") + " days"),
                        f("Withholding", Boolean.TRUE.equals(s.get("wht_exempt")) ? "Exempt, certificate " + s.get("wht_exempt_cert_no")
                                + (s.get("wht_exempt_expires_on") != null ? " to " + fmt(day(s.get("wht_exempt_expires_on"))) : "")
                                : (Boolean.FALSE.equals(s.get("resident")) ? "Non-resident, " : "") + words(s.get("wht_type"), Map.of())
                                + (s.get("wht_rate_override") != null ? " at " + dec(s.get("wht_rate_override")).stripTrailingZeros().toPlainString() + "%" : "")),
                        f("VAT registered", Boolean.TRUE.equals(s.get("vat_registered")) ? "Yes" : "No"),
                        f("Bank", join(s.get("bank_name"), s.get("bank_account"))), f("Mobile money", s.get("momo_number")),
                        f("Contact", join(s.get("phone"), s.get("email"))), f("Address", s.get("address")))),
                bands("What we owe, by due date · " + fmt(at), "money", List.of(band("Not yet due", age.get("current"), "good"),
                        band("1–30 days", age.get("d1_30"), "warn"), band("31–60 days", age.get("d31_60"), "warn"),
                        band("61–90 days", age.get("d61_90"), "bad"), band("Over 90 days", age.get("d90_plus"), "bad")))));
        List<Map<String, Object>> open = r.list("""
                SELECT id, bill_no, supplier_invoice_no, bill_date, due_date, status, total, total - paid_total - credited_total AS balance,
                       greatest(CAST(:at AS date) - due_date, 0) AS days
                FROM payables.bills WHERE supplier_id = :id AND status IN ('POSTED','PART_PAID','ON_HOLD','PENDING_APPROVAL','DRAFT')
                ORDER BY due_date NULLS LAST, bill_no LIMIT 200
                """, Map.of("id", id, "at", at));
        open.forEach(o -> {
            o.put("_open", "bill:" + o.get("id"));
            if (((Number) o.get("days")).intValue() > 0 && List.of("POSTED", "PART_PAID").contains(o.get("status"))) {
                o.put("_tone", "warn");
            }
        });
        d.tab("bills", "Open bills", open.size(), blocks(table(null, List.of(text("bill_no", "Bill"), text("supplier_invoice_no", "Their invoice"),
                date("bill_date", "Dated"), date("due_date", "Due"), num("days", "Days past due"), status("status", "Status"), money("total", "Total"),
                money("balance", "Owed")), open)));
        List<Map<String, Object>> monthly = r.list("""
                WITH m AS (SELECT to_char(d, 'YYYY-MM') AS month FROM generate_series(date_trunc('month', CAST(:at AS date)) - interval '11 months',
                                  date_trunc('month', CAST(:at AS date)), interval '1 month') d)
                SELECT m.month,
                       (SELECT coalesce(sum(round(total * fx_rate, 2)), 0) FROM payables.bills WHERE supplier_id = :id AND status IN ('POSTED','PART_PAID','PAID')
                          AND to_char(bill_date, 'YYYY-MM') = m.month) AS billed,
                       (SELECT coalesce(sum(round(net_amount * coalesce(payment_fx_rate, 1), 2)), 0) FROM payables.payment_run_items
                          WHERE supplier_id = :id AND status = 'PAID' AND to_char((paid_at AT TIME ZONE 'Africa/Accra')::date, 'YYYY-MM') = m.month) AS paid
                FROM m ORDER BY m.month
                """, Map.of("id", id, "at", at));
        List<Map<String, Object>> barItems = new ArrayList<>();
        monthly.forEach(m -> barItems.add(bar(monthLabel(str(m.get("month"))), m.get("billed"), m.get("paid"))));
        List<Map<String, Object>> pays = r.list("""
                SELECT i.id, i.paid_at, r.run_no, b.bill_no, i.amount, i.wht_amount, i.net_amount, i.payout_ref
                FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.supplier_id = :id AND i.status = 'PAID' AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY i.paid_at DESC
                """, Map.of("id", id, "f", from, "t", at));
        pays.forEach(x -> x.put("_open", "payment:" + x.get("id")));
        List<Map<String, Object>> advs = r.list("""
                SELECT id, advance_no, purpose, status, amount, paid_at FROM payables.advances WHERE supplier_id = :id ORDER BY created_at DESC LIMIT 50
                """, Map.of("id", id));
        advs.forEach(x -> x.put("_open", "advance:" + x.get("id")));
        d.tab("activity", "Payments", pays.size() + advs.size(), blocks(
                bars("Billed and paid, last 12 months (GHS)", "money", List.of("Billed", "Paid"), barItems),
                table("Payments in the period", List.of(when("paid_at", "Paid"), text("run_no", "Run"), text("bill_no", "Bill"), money("amount", "Gross"),
                        money("wht_amount", "WHT"), money("net_amount", "Net"), text("payout_ref", "Bank reference")), pays),
                table("Advances", List.of(text("advance_no", "Advance"), text("purpose", "For"), status("status", "Status"), money("amount", "Amount"),
                        when("paid_at", "Paid")), advs)));
        for (Map<String, Object> f : r.list("""
                SELECT id, kind, file_name, content_type, uploaded_name, uploaded_at FROM payables.supplier_files WHERE supplier_id = :id ORDER BY uploaded_at DESC
                """, Map.of("id", id))) {
            d.doc(file("supplier-file", f.get("id"), str(f.get("file_name")), kind(str(f.get("kind"))), str(f.get("content_type")), null,
                    str(f.get("uploaded_name")), r.ts(f.get("uploaded_at"))));
        }
        for (Map<String, Object> f : r.list("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM procurement.files
                WHERE subject_type = 'SUPPLIER' AND subject_id = :id ORDER BY uploaded_at DESC
                """, Map.of("id", id))) {
            d.doc(file("procurement-file", f.get("id"), str(f.get("file_name")), kind(str(f.get("kind"))), str(f.get("content_type")), f.get("size_bytes"),
                    str(f.get("uploaded_name")), r.ts(f.get("uploaded_at"))));
        }
        d.doc(file("supplier-statement", id + "?from=" + from + "&to=" + at, "Supplier statement, " + fmt(from) + " to " + fmt(at), "Supplier statement",
                "application/pdf", null, null, null));
        d.tab("history", "History", null, blocks(r.history(List.of("supplier", "payables_supplier"), id)));
        return d.build();
    }

    /* ================================================================ helpers */

    private static void mark(List<Map<String, Object>> journey) {
        for (Map<String, Object> s : journey) {
            if ("current".equals(s.get("state")) || "bad".equals(s.get("state"))) {
                return;
            }
            if ("todo".equals(s.get("state"))) {
                s.put("state", "current");
                return;
            }
        }
    }

    static UUID uuidOrNull(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @SuppressWarnings("unused")
    private static BigDecimal round(BigDecimal b) {
        return b.setScale(2, RoundingMode.HALF_UP);
    }
}
