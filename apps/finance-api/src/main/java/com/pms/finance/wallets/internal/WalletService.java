package com.pms.finance.wallets.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesEvents;
import com.pms.finance.wallets.WalletEvents;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Service
public class WalletService {

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final ReceivablesApi receivables;
    private final CreditControlApi credit;
    private final BillingApi billing;
    private final LedgerApi ledger;
    private final NotificationsApi notifications;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;

    public WalletService(JdbcClient jdbc, CustomersApi customers, ReceivablesApi receivables, CreditControlApi credit,
                         BillingApi billing, LedgerApi ledger, NotificationsApi notifications, SettingsService settings,
                         FinanceClock clock, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.receivables = receivables;
        this.credit = credit;
        this.billing = billing;
        this.ledger = ledger;
        this.notifications = notifications;
        this.settings = settings;
        this.clock = clock;
        this.events = events;
    }

    /** A prepaid or cash invoice is settled from the customer's credit as soon as it is issued. */
    @ApplicationModuleListener
    void onInvoiceIssued(BillingEvents.InvoiceIssued e) {
        if (!"PREPAID".equals(e.accountType()) && !"CASH".equals(e.accountType())) {
            return;
        }
        CurrentUserProvider.runAs(CurrentUser.system("Prepaid wallet"), () -> settle(e.customerId(), e.invoiceId()));
    }

    @Transactional
    public BigDecimal settle(UUID customerId, UUID invoiceId) {
        // Money held for another paid order stays with it, or that order's trucks would be turned away at the gate.
        BigDecimal credit = receivables.depositBalance(customerId)
                .subtract(this.credit.reservedDepositsForOtherOrders(customerId, ordersOn(invoiceId)));
        if (credit.signum() <= 0) {
            return Amounts.ZERO;
        }
        BillingApi.InvoiceBalance inv = billing.balance(invoiceId);
        BigDecimal take = Amounts.min(credit, inv.balance());
        if (take.signum() <= 0) {
            return Amounts.ZERO;
        }
        return receivables.applyDeposits(customerId, List.of(new ReceivablesApi.Allocation(invoiceId, take)));
    }

    /** The orders an invoice bills (order numbers): their own holds may pay it. */
    private List<String> ordersOn(UUID invoiceId) {
        return jdbc.sql("""
                SELECT order_ref FROM billing.invoice_lines WHERE invoice_id = :i AND order_ref IS NOT NULL
                UNION SELECT order_ref FROM billing.invoices WHERE id = :i AND order_ref IS NOT NULL
                """).param("i", invoiceId).query(String.class).list();
    }

    /** Keep calls through the service proxy rather than reading its target's fields. */
    @Transactional
    public BigDecimal settleOpenInvoices(UUID customerId) {
        return receivables.applyDeposits(customerId, null);
    }

    /** One low-balance alert per prepaid customer per day. */
    @ApplicationModuleListener
    void onDepositsChanged(ReceivablesEvents.DepositsChanged e) {
        CustomerView c = customers.find(e.customerId()).orElse(null);
        if (c == null || !c.prepaid()) {
            return;
        }
        CurrentUserProvider.runAs(CurrentUser.system("Prepaid wallet"), () -> lowBalanceCheck(c));
    }

    @Transactional
    public void lowBalanceCheck(CustomerView c) {
        BigDecimal balance = receivables.depositBalance(c.id()).subtract(credit.reservedDeposits(c.id()));
        BigDecimal threshold = c.walletLowThreshold() != null ? c.walletLowThreshold() : settings.decimal(SettingKey.WALLET_LOW_BALANCE);
        if (threshold.signum() <= 0 || balance.compareTo(threshold) >= 0) {
            return;
        }
        LocalDate today = clock.today();
        int inserted = jdbc.sql("""
                INSERT INTO wallets.alerts (customer_id, alert_date, balance, threshold) VALUES (:c, :d, :b, :t)
                ON CONFLICT DO NOTHING
                """).param("c", c.id()).param("d", today).param("b", balance).param("t", threshold).update();
        if (inserted == 0) {
            return;
        }
        String company = settings.text(SettingKey.COMPANY_NAME);
        String text = company + ": the prepaid balance of " + c.name() + " (" + c.code() + ") is GHS "
                + Amounts.money(balance.max(BigDecimal.ZERO)).toPlainString()
                + ". Top up by MoMo, bank transfer or at the cash office so your trucks can load without delay.";
        if (c.phone() != null) {
            notifications.queue(NotificationsApi.Message.sms(c.phone(), text, "customer", c.id(), "wallet-low:sms:" + c.id() + ":" + today));
        }
        if (c.email() != null) {
            notifications.queue(NotificationsApi.Message.email(c.email(), "Prepaid balance low", text, "customer", c.id(),
                    "wallet-low:email:" + c.id() + ":" + today));
        }
        events.publishEvent(new WalletEvents.BalanceLow(Ids.newId(), c.id(), c.name(), balance, threshold, clock.now()));
    }

    public List<Map<String, Object>> wallets() {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> rows = jdbc.sql("""
                WITH dep AS (SELECT customer_id, sum(credit) - sum(debit) AS balance FROM ledger.journal_lines
                             WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits')
                               AND customer_id IS NOT NULL GROUP BY customer_id),
                     res AS (SELECT customer_id, sum(remaining) AS reserved FROM creditcontrol.reservations
                             WHERE status = 'ACTIVE' AND expires_at > now() AND funding = 'DEPOSIT' GROUP BY customer_id),
                     top AS (SELECT DISTINCT ON (customer_id) customer_id, amount, received_at FROM receivables.receipts
                             WHERE status = 'POSTED' ORDER BY customer_id, received_at DESC),
                     use AS (SELECT customer_id, sum(total) AS used_30d FROM billing.invoices
                             WHERE status NOT IN ('DRAFT','DISCARDED','VOID') AND kind = 'INVOICE' AND invoice_date >= :since
                             GROUP BY customer_id)
                SELECT c.id, c.code, c.name, c.phone, c.wallet_low_threshold, c.status, c.account_type,
                       coalesce(dep.balance, 0) AS balance, coalesce(res.reserved, 0) AS reserved,
                       coalesce(dep.balance, 0) - coalesce(res.reserved, 0) AS available,
                       top.amount AS last_top_up, top.received_at AS last_top_up_at, coalesce(use.used_30d, 0) AS used_30d
                FROM customers.customers c LEFT JOIN dep ON dep.customer_id = c.id LEFT JOIN res ON res.customer_id = c.id
                LEFT JOIN top ON top.customer_id = c.id LEFT JOIN use ON use.customer_id = c.id
                -- Prepaid customers always; any other distributor once they have money on account or held for orders.
                WHERE c.account_type = 'PREPAID' OR coalesce(dep.balance, 0) <> 0 OR coalesce(res.reserved, 0) > 0
                ORDER BY available
                """).param("since", clock.today().minusDays(30)).query().listOfRows();
        for (Map<String, Object> r : rows) {
            BigDecimal available = (BigDecimal) r.get("available");
            BigDecimal threshold = (BigDecimal) r.get("wallet_low_threshold");
            BigDecimal used = (BigDecimal) r.get("used_30d");
            r.put("low", available.compareTo(threshold) < 0);
            r.put("days_left", used.signum() > 0 ? available.multiply(BigDecimal.valueOf(30)).divide(used, 0, java.math.RoundingMode.DOWN) : null);
            out.add(r);
        }
        return out;
    }

    public Map<String, Object> wallet(UUID customerId) {
        CustomerView c = customers.get(customerId);
        String code = ledger.accountFor(AccountPurpose.CUSTOMER_DEPOSITS);
        List<Map<String, Object>> lines = new ArrayList<>();
        BigDecimal[] running = {Amounts.ZERO};
        jdbc.sql("""
                SELECT l.entry_date, e.entry_no, e.source_type, e.source_no, coalesce(l.memo, e.memo) AS memo, l.debit, l.credit
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = :a AND l.customer_id = :c ORDER BY l.entry_date, e.entry_no
                """).param("a", code).param("c", customerId).query((rs, i) -> {
            BigDecimal in = rs.getBigDecimal("credit");
            BigDecimal out = rs.getBigDecimal("debit");
            running[0] = running[0].add(in).subtract(out);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", rs.getObject("entry_date", LocalDate.class));
            m.put("entryNo", rs.getString("entry_no"));
            m.put("sourceType", rs.getString("source_type"));
            m.put("sourceNo", rs.getString("source_no"));
            m.put("memo", rs.getString("memo"));
            m.put("in", Amounts.money(in));
            m.put("out", Amounts.money(out));
            m.put("balance", Amounts.money(running[0]));
            lines.add(m);
            return null;
        }).list();
        BigDecimal reserved = credit.reservedDeposits(customerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", c);
        out.put("balance", Amounts.money(running[0]));
        out.put("reserved", reserved);
        out.put("available", Amounts.money(running[0]).subtract(reserved));
        out.put("lines", lines);
        return out;
    }

    @Tag(name = "Prepaid wallets")
    @RestController
    @RequestMapping("/api/v1/wallets")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    static class WalletController {

        private final WalletService service;

        WalletController(WalletService service) {
            this.service = service;
        }

        @GetMapping
        public List<Map<String, Object>> list() {
            return service.wallets();
        }

        @GetMapping("/{customerId}")
        public Map<String, Object> wallet(@PathVariable UUID customerId) {
            return service.wallet(customerId);
        }

        /** Applies any unused credit to the customer's open invoices now (oldest first). */
        @PostMapping("/{customerId}/settle")
        @PreAuthorize("hasAuthority('PERM_WALLETS_MANAGE')")
        public Map<String, Object> settleAll(@PathVariable UUID customerId) {
            return Map.of("applied", service.settleOpenInvoices(customerId));
        }
    }
}
