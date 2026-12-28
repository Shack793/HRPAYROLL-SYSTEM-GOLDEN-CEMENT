package com.pms.finance.sales.internal;

import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.sales.internal.Sales.OrderView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The distributor's wallet: the money they have paid Golden Cement that no invoice has used yet. It is the customer's
 * balance on the deposits account, the same figure finance sees. Part of it can be held for approved orders that are
 * waiting to be collected; the rest is free for the next order. Money held for an order comes back free when the
 * order is cancelled or its collection time runs out.
 */
@Service
@Transactional(readOnly = true)
public class DistributorWallet {

    /** Why a hold ended, when it means money came back to spend (other endings are the system replacing a hold). */
    private static final String RETURNED = """
            (r.release_reason LIKE 'Collection deadline expired%' OR r.release_reason LIKE 'Order cancelled%'
             OR r.release_reason LIKE 'Order rejected%' OR r.release_reason IN ('The hold ran out', 'Released by finance'))
            """;

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final ReceivablesApi receivables;
    private final CreditControlApi credit;
    private final OrderService orders;
    private final DistributorService distributors;
    private final SettingsService settings;

    public DistributorWallet(JdbcClient jdbc, SalesAccess access, ReceivablesApi receivables, CreditControlApi credit, OrderService orders,
                             DistributorService distributors, SettingsService settings) {
        this.jdbc = jdbc;
        this.access = access;
        this.receivables = receivables;
        this.credit = credit;
        this.orders = orders;
        this.distributors = distributors;
        this.settings = settings;
    }

    /** The headline figures: in the wallet, held for orders, free to spend, and payments still being checked. */
    public Map<String, Object> summary() {
        access.requirePortal(SalesAccess.PAYING, "see the wallet");
        return figures(access.portalCustomer());
    }

    /** The wallet page: the figures, what is held and for which orders, orders it can pay, and every movement. */
    public Map<String, Object> wallet() {
        access.requirePortal(SalesAccess.PAYING, "see the wallet");
        UUID c = access.portalCustomer();
        Map<String, Object> out = figures(c);
        out.put("holds", holds(c));
        out.put("waiting", waiting(c, (BigDecimal) out.get("available")));
        out.put("topUps", topUps(c));
        // Where to pay a top-up: Golden Cement's bank account and mobile money, as finance set them in Settings.
        out.put("payTo", Map.of("bank", settings.text(SettingKey.COMPANY_BANK_DETAILS), "momo", settings.text(SettingKey.COMPANY_MOMO_DETAILS)));
        out.put("history", history(c));
        return out;
    }

    /** Tell us about a payment made to top up the wallet: the cashier checks it, then it's in the wallet. */
    @Transactional
    public Map<String, Object> topUp(DistributorService.NoticeInput in, List<DistributorService.NamedFile> proof) {
        return distributors.topUpNotice(in, proof);
    }

    @Transactional
    public Map<String, Object> topUp(DistributorService.NoticeInput in, String filename, String contentType, byte[] slip) {
        return topUp(in, slip == null ? List.of() : List.of(new DistributorService.NamedFile(filename, contentType, slip)));
    }

    @Transactional
    public OrderView payOrder(UUID orderId) {
        return orders.payFromWallet(orderId);
    }

    /* ------------------------------------------------------------ parts */

    private Map<String, Object> figures(UUID c) {
        BigDecimal balance = receivables.depositBalance(c);
        BigDecimal held = credit.reservedDeposits(c);
        Map<String, Object> checking = jdbc.sql("""
                SELECT coalesce(sum(n.amount), 0) AS amount, count(*) AS count
                FROM sales.payment_notices n
                WHERE n.customer_id = :c AND n.status = 'NEW'
                """).param("c", c).query().singleRow();
        Map<String, Object> month = jdbc.sql("""
                SELECT coalesce(sum(l.credit) FILTER (WHERE e.source_type = 'receipt'), 0) AS paid_in,
                       coalesce(sum(l.debit) FILTER (WHERE e.source_type = 'credit_application'), 0) AS spent
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits')
                  AND l.customer_id = :c AND e.created_at >= date_trunc('month', now())
                """).param("c", c).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("balance", balance);
        out.put("held", held);
        out.put("available", balance.subtract(held).max(BigDecimal.ZERO));
        out.put("checking", checking.get("amount"));
        out.put("checkingCount", ((Number) checking.get("count")).intValue());
        out.put("paidInThisMonth", month.get("paid_in"));
        out.put("spentThisMonth", month.get("spent"));
        out.put("accountType", jdbc.sql("SELECT account_type FROM customers.customers WHERE id = :c").param("c", c).query(String.class).single());
        return out;
    }

    /** Top-ups the distributor told us about, newest first: being checked, in the wallet, or not found. */
    private List<Map<String, Object>> topUps(UUID c) {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT n.id, n.amount, n.method, n.reference, n.paid_on, n.created_at, n.raised_name, n.check_note, n.checked_at,
                       n.verified_amount, r.receipt_no,
                       CASE WHEN r.status = 'REVERSED' THEN 'REVERSED' ELSE n.status END AS status,
                       EXISTS (SELECT 1 FROM sales.payment_notice_files f WHERE f.notice_id = n.id) AS has_slip
                FROM sales.payment_notices n LEFT JOIN receivables.receipts r ON r.id = n.receipt_id
                WHERE n.customer_id = :c AND n.order_id IS NULL
                ORDER BY n.created_at DESC LIMIT 20
                """).param("c", c).query().listOfRows().stream().map(DistributorWallet::camel).toList();
        if (rows.isEmpty()) {
            return rows;
        }
        // Each top-up's proof, in the order it was sent.
        Map<Object, List<Map<String, Object>>> files = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT f.notice_id, f.id, f.filename, f.content_type FROM sales.payment_notice_files f
                WHERE f.notice_id IN (:ids) ORDER BY f.notice_id, f.position
                """).param("ids", rows.stream().map(r -> r.get("id")).toList()).query().listOfRows()
                .forEach(f -> files.computeIfAbsent(f.get("notice_id"), k -> new ArrayList<>())
                        .add(Map.of("id", f.get("id"), "filename", f.get("filename"), "contentType", f.get("content_type"))));
        return rows.stream().map(r -> {
            Map<String, Object> out = new LinkedHashMap<>(r);
            out.put("files", files.getOrDefault(r.get("id"), List.of()));
            return out;
        }).toList();
    }

    /** Money set aside for approved orders that haven't been collected and billed yet. */
    private List<Map<String, Object>> holds(UUID c) {
        return jdbc.sql("""
                SELECT r.id, r.amount, r.remaining, r.expires_at, r.created_at,
                       o.id AS order_id, o.order_no, o.status, o.total, o.tonnes, o.pickup_deadline, o.created_name,
                       o.wallet_confirmed_at AS verified_at, o.wallet_confirmed_name AS verified_by
                FROM creditcontrol.reservations r
                LEFT JOIN sales.orders o ON o.order_no = r.order_ref AND o.customer_id = r.customer_id
                WHERE r.customer_id = :c AND r.status = 'ACTIVE' AND r.funding = 'DEPOSIT' AND r.expires_at > now() AND r.remaining > 0
                ORDER BY r.created_at DESC
                """).param("c", c).query().listOfRows().stream().map(DistributorWallet::camel).toList();
    }

    /** Approved orders waiting for payment, with what each still needs and whether the wallet can pay it now. */
    private List<Map<String, Object>> waiting(UUID c, BigDecimal available) {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT o.id, o.order_no, o.status, o.payment_method, o.total, o.tonnes, o.created_name, o.created_at,
                       o.scheduled_date, o.credit_message, o.transport_source
                FROM sales.orders o
                WHERE o.customer_id = :c AND o.status = 'CREDIT_HOLD'
                ORDER BY o.created_at DESC
                """).param("c", c).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = camel(r);
            BigDecimal due = orders.paymentAmount((UUID) r.get("id"));
            BigDecimal total = (BigDecimal) r.get("total");
            boolean onCredit = "CREDIT".equals(r.get("payment_method"));
            m.put("due", due);
            m.put("onCredit", onCredit);
            // What pressing "Pay from wallet" would take now, and whether that pays it in full.
            BigDecimal pays = onCredit ? (available.compareTo(total) >= 0 ? total : BigDecimal.ZERO) : available.min(due);
            m.put("walletPays", pays);
            m.put("walletCovers", pays.signum() > 0 && pays.compareTo(due) >= 0);
            out.add(m);
        }
        return out;
    }

    /**
     * Every movement of the wallet, newest first, each with the balance it left: money paid in, invoices it paid,
     * reversals, and (without changing the balance) money held for an order coming back to spend.
     */
    private List<Map<String, Object>> history(UUID c) {
        List<Map<String, Object>> moves = jdbc.sql("""
                WITH lines AS (
                    SELECT l.id, l.debit, l.credit, e.id AS entry_id, e.entry_no, e.source_type, e.source_id, e.source_no,
                           coalesce(l.memo, e.memo) AS memo, e.created_at,
                           sum(l.credit - l.debit) OVER (ORDER BY e.created_at, e.entry_no, l.line_no) AS balance
                    FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                    WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits')
                      AND l.customer_id = :c
                )
                SELECT x.*, rc.receipt_no, rc.method, rc.reference,
                       (SELECT string_agg(DISTINCT o.order_no, ', ') FROM sales.payment_notices n JOIN sales.orders o ON o.id = n.order_id
                         WHERE n.receipt_id = rc.id) AS paid_for,
                       EXISTS (SELECT 1 FROM sales.payment_notices n WHERE n.receipt_id = rc.id AND n.order_id IS NULL) AS top_up,
                       inv.id AS invoice_id, inv.invoice_no, inv.order_ref, ord.id AS order_id,
                       ord.wallet_confirmed_at AS verified_at, ord.wallet_confirmed_name AS verified_by
                FROM lines x
                LEFT JOIN receivables.receipts rc ON x.source_type = 'receipt' AND rc.id = x.source_id
                LEFT JOIN LATERAL (
                    SELECT i.id, i.invoice_no, i.order_ref FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                    WHERE x.source_type = 'credit_application' AND a.customer_id = :c AND a.kind = 'DEPOSIT'
                      AND a.created_at = x.created_at AND a.amount = x.debit
                    LIMIT 1
                ) inv ON true
                LEFT JOIN sales.orders ord ON ord.order_no = inv.order_ref AND ord.customer_id = :c
                ORDER BY x.created_at DESC, x.entry_no DESC
                LIMIT 300
                """).param("c", c).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : moves) {
            BigDecimal amount = ((BigDecimal) r.get("credit")).subtract((BigDecimal) r.get("debit"));
            String type = (String) r.get("source_type");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("at", r.get("created_at"));
            m.put("amount", amount);
            m.put("balance", r.get("balance"));
            if ("receipt".equals(type)) {
                m.put("kind", "PAID_IN");
                m.put("title", Boolean.TRUE.equals(r.get("top_up")) ? "Wallet top-up" : "Payment received");
                m.put("reference", r.get("receipt_no"));
                m.put("method", r.get("method"));
                m.put("detail", r.get("reference") == null ? null : "Ref " + r.get("reference"));
                m.put("orderNo", r.get("paid_for"));
            } else if ("credit_application".equals(type)) {
                m.put("kind", "SPENT");
                m.put("title", r.get("invoice_no") == null ? "Paid an invoice" : "Paid invoice " + r.get("invoice_no"));
                m.put("reference", r.get("invoice_no"));
                m.put("invoiceId", r.get("invoice_id"));
                m.put("orderNo", r.get("order_ref"));
                m.put("orderId", r.get("order_id"));
                // Its order's wallet payment was confirmed with 2FA: when, and by whom.
                m.put("verifiedAt", r.get("verified_at"));
                m.put("verifiedBy", r.get("verified_by"));
            } else if ("reversal".equals(type)) {
                m.put("kind", "REVERSED");
                m.put("title", amount.signum() < 0 ? "Payment reversed" : "Payment of an invoice undone");
                m.put("detail", r.get("memo"));
                m.put("reference", r.get("source_no"));
            } else {
                m.put("kind", amount.signum() < 0 ? "OUT" : "IN");
                m.put("title", amount.signum() < 0 ? "Taken from the wallet" : "Added to the wallet");
                m.put("detail", r.get("memo"));
                m.put("reference", r.get("source_no"));
            }
            out.add(m);
        }
        // Money held for an order coming back to spend: it never left the wallet, so the balance doesn't move.
        List<Map<String, Object>> back = jdbc.sql("""
                SELECT r.id, r.remaining, r.released_at, r.release_reason, o.id AS order_id, o.order_no
                FROM creditcontrol.reservations r
                LEFT JOIN sales.orders o ON o.order_no = r.order_ref AND o.customer_id = r.customer_id
                WHERE r.customer_id = :c AND r.funding = 'DEPOSIT' AND r.released_at IS NOT NULL AND r.remaining > 0
                  AND r.status IN ('RELEASED', 'EXPIRED') AND
                """ + RETURNED + """
                ORDER BY r.released_at DESC
                LIMIT 100
                """).param("c", c).query().listOfRows();
        for (Map<String, Object> r : back) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("at", r.get("released_at"));
            m.put("amount", r.get("remaining"));
            m.put("balance", null);
            m.put("kind", "FREED");
            m.put("title", "Free to spend again");
            m.put("detail", freedBecause((String) r.get("release_reason")));
            m.put("orderNo", r.get("order_no"));
            m.put("orderId", r.get("order_id"));
            out.add(m);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.get("at"))).reversed());
        return out;
    }

    private static String freedBecause(String reason) {
        if (reason == null) {
            return "The hold ended";
        }
        if (reason.startsWith("Collection deadline expired")) {
            return "The collection time ran out";
        }
        if (reason.startsWith("Order cancelled")) {
            return "The order was cancelled";
        }
        if (reason.startsWith("Order rejected")) {
            return "The order was rejected";
        }
        if (reason.equals("Released by finance")) {
            return "Golden Cement finance released the hold";
        }
        return "The hold ended";
    }

    private static Map<String, Object> camel(Map<String, Object> row) {
        Map<String, Object> m = new LinkedHashMap<>();
        row.forEach((k, v) -> {
            StringBuilder b = new StringBuilder();
            boolean up = false;
            for (char ch : k.toCharArray()) {
                if (ch == '_') {
                    up = true;
                } else {
                    b.append(up ? Character.toUpperCase(ch) : ch);
                    up = false;
                }
            }
            m.put(b.toString(), v);
        });
        return m;
    }

    /* ------------------------------------------------------------ API */

    @Tag(name = "Distributor portal")
    @RestController
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    static class WalletController {

        private final DistributorWallet wallet;

        WalletController(DistributorWallet wallet) {
            this.wallet = wallet;
        }

        @Operation(summary = "The distributor's wallet: money paid in and not yet used, what is held for orders, and its history")
        @GetMapping("/api/v1/portal/wallet")
        public Map<String, Object> wallet() {
            return wallet.wallet();
        }

        @Operation(summary = "The wallet's headline figures, for the order form and home")
        @GetMapping("/api/v1/portal/wallet/summary")
        public Map<String, Object> summary() {
            return wallet.summary();
        }

        @Operation(summary = "Tell accounts about a bank or mobile money payment made to top up the wallet, with one to five photos or PDFs (parts named \"files\")")
        @PostMapping(path = "/api/v1/portal/wallet/top-ups", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        public Map<String, Object> topUp(@RequestParam BigDecimal amount, @RequestParam String method, @RequestParam String reference,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidOn,
                                         @RequestPart(value = "file", required = false) MultipartFile file,
                                         @RequestPart(value = "files", required = false) List<MultipartFile> files) throws IOException {
            return wallet.topUp(new DistributorService.NoticeInput(amount, method, reference, paidOn), SalesController.uploads(file, files));
        }

        @Operation(summary = "Pay an order waiting for payment from the wallet's free money")
        @PostMapping("/api/v1/portal/orders/{id}/pay-from-wallet")
        public OrderView pay(@PathVariable UUID id) {
            return wallet.payOrder(id);
        }
    }
}
