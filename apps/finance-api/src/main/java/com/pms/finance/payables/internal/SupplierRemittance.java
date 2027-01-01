package com.pms.finance.payables.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.payables.PayablesApi.SupplierPaymentMade;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.SeedFlag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Remittance advice: when a bill in a payment run is marked paid, the supplier gets an e-mail saying what was paid,
 * against which bill, what withholding tax was kept back, and the payout reference. Suppliers without an e-mail
 * address are skipped. Each payment is e-mailed once.
 */
@Component
class SupplierRemittance {

    private static final Logger log = LoggerFactory.getLogger(SupplierRemittance.class);

    private final JdbcClient jdbc;
    private final NotificationsApi notifications;
    private final FinanceClock clock;

    SupplierRemittance(JdbcClient jdbc, NotificationsApi notifications, FinanceClock clock) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(SupplierPaymentMade e) {
        if (SeedFlag.active() || !"PAYMENT".equals(e.kind())) {
            return;
        }
        try {
            send(e.id());
        } catch (RuntimeException ex) {
            log.warn("Remittance advice for payment {} not queued: {}", e.id(), ex.getMessage());
        }
    }

    void send(UUID itemId) {
        Map<String, Object> r = jdbc.sql("""
                SELECT i.amount, i.wht_amount, i.net_amount, i.currency, i.payout_ref, i.paid_at,
                       b.id AS bill_id, b.bill_no, b.supplier_invoice_no, b.bill_date, b.po_ref, b.total, b.paid_total, b.credited_total,
                       r.run_no, s.id AS supplier_id, s.name, s.email, s.bank_name, s.bank_account, s.momo_number
                FROM payables.payment_run_items i
                JOIN payables.bills b ON b.id = i.bill_id
                JOIN payables.payment_runs r ON r.id = i.run_id
                JOIN payables.suppliers s ON s.id = i.supplier_id
                WHERE i.id = :id AND i.status = 'PAID'
                """).param("id", itemId).query().listOfRows().stream().findFirst().orElse(null);
        if (r == null) {
            return;
        }
        String email = (String) r.get("email");
        if (email == null || email.isBlank()) {
            return;
        }
        BigDecimal net = (BigDecimal) r.get("net_amount");
        BigDecimal gross = (BigDecimal) r.get("amount");
        BigDecimal wht = (BigDecimal) r.get("wht_amount");
        String currency = (String) r.get("currency");
        Object paid = r.get("paid_at");
        OffsetDateTime paidAt = paid instanceof OffsetDateTime t ? t
                : paid instanceof java.sql.Timestamp ts ? ts.toInstant().atOffset(java.time.ZoneOffset.UTC) : null;
        LocalDate paidOn = paidAt == null ? clock.today() : paidAt.atZoneSameInstant(clock.zone()).toLocalDate();
        String bank = (String) r.get("bank_account");
        String momo = (String) r.get("momo_number");
        String method = bank != null && !bank.isBlank() ? "bank transfer" : momo != null && !momo.isBlank() ? "mobile money" : null;
        String to = bank != null && !bank.isBlank()
                ? join((String) r.get("bank_name"), masked(bank))
                : momo != null && !momo.isBlank() ? masked(momo) : null;
        String billNo = (String) r.get("bill_no");
        String theirs = (String) r.get("supplier_invoice_no");

        String detail = join(theirs == null || theirs.isBlank() ? null : "Your invoice " + theirs,
                r.get("bill_date") == null ? null : "dated " + localDate(r.get("bill_date")).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")));
        List<Map<String, Object>> lines = new ArrayList<>();
        lines.add(row("label", "Bill " + billNo, "detail", detail, "amount", gross));

        BigDecimal left = ((BigDecimal) r.get("total")).subtract((BigDecimal) r.get("paid_total")).subtract((BigDecimal) r.get("credited_total"));
        List<Object[]> facts = new ArrayList<>();
        facts.add(new Object[]{"Payment run", r.get("run_no")});
        facts.add(new Object[]{"Payment reference", r.get("payout_ref")});
        facts.add(new Object[]{"Paid to", to});
        facts.add(new Object[]{"Your invoice", theirs});
        facts.add(new Object[]{"Our order", r.get("po_ref")});
        facts.add(new Object[]{"Still owed on this bill", left.signum() > 0 ? symbol(currency) + Amounts.moneyText(left) : "Nothing. Paid in full"});

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("tone", "green");
        model.put("pill", "Remittance");
        model.put("audience", "supplier");
        model.put("currency", currency);
        model.put("account", r.get("name"));
        model.put("paid", net);
        model.put("withheld", wht);
        model.put("method", method);
        model.put("paidOn", paidOn);
        model.put("lines", lines);
        model.put("facts", facts);
        model.put("preheader", symbol(currency) + Amounts.moneyText(net) + " paid against bill " + billNo
                + (r.get("payout_ref") == null ? "." : ", reference " + r.get("payout_ref") + "."));
        model.put("text", text((String) r.get("name"), currency, net, gross, wht, billNo, theirs, paidOn, method, to,
                (String) r.get("payout_ref"), left));

        notifications.queue(new NotificationsApi.Email(email.trim(),
                "Remittance advice: " + symbol(currency) + Amounts.moneyText(net) + " paid, bill " + billNo,
                "remit", model, List.of(), "supplier_payment", itemId, "remittance:" + itemId + ":" + email.trim().toLowerCase()));
    }

    private static String text(String name, String currency, BigDecimal net, BigDecimal gross, BigDecimal wht, String billNo,
                               String theirs, LocalDate paidOn, String method, String to, String ref, BigDecimal left) {
        String c = symbol(currency);
        StringBuilder b = new StringBuilder("Dear ").append(name).append(",\n\n")
                .append("We have paid you ").append(c).append(Amounts.moneyText(net)).append(" on ")
                .append(paidOn.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")));
        if (method != null) {
            b.append(" by ").append(method);
        }
        if (to != null) {
            b.append(" to ").append(to);
        }
        b.append(".\n\nBill ").append(billNo);
        if (theirs != null && !theirs.isBlank()) {
            b.append(" (your invoice ").append(theirs).append(')');
        }
        b.append(": ").append(c).append(Amounts.moneyText(gross)).append('\n');
        if (wht != null && wht.signum() > 0) {
            b.append("Withholding tax kept back for GRA: ").append(c).append(Amounts.moneyText(wht)).append('\n');
        }
        b.append("Paid to you: ").append(c).append(Amounts.moneyText(net)).append('\n');
        if (ref != null && !ref.isBlank()) {
            b.append("Payment reference: ").append(ref).append('\n');
        }
        b.append(left.signum() > 0 ? "Still owed on this bill: " + c + Amounts.moneyText(left) : "This bill is now paid in full.");
        return b.append("\n\nThank you.").toString();
    }

    private static LocalDate localDate(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) v;
    }

    private static String symbol(String currency) {
        return currency == null || "GHS".equals(currency) ? "GH₵ " : currency + " ";
    }

    /** Only the last four characters of an account or phone number. */
    static String masked(String v) {
        String t = v.replaceAll("\\s", "");
        return t.length() <= 4 ? t : "••••" + t.substring(t.length() - 4);
    }

    private static String join(String a, String b) {
        if (a == null || a.isBlank()) {
            return b;
        }
        return b == null || b.isBlank() ? a : a + " · " + b;
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
