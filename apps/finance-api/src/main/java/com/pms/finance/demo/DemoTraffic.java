package com.pms.finance.demo;

import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.receivables.ReceivablesApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Development only: a steady trickle of deliveries, payments and credit decisions through the real
 * integration paths, so the command centre can be watched updating live. Enable with
 * {@code finance.seed.live-traffic=true}.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.live-traffic", havingValue = "true")
public class DemoTraffic {

    private static final Logger log = LoggerFactory.getLogger(DemoTraffic.class);

    private final JdbcClient jdbc;
    private final BillingApi billing;
    private final ReceivablesApi receivables;
    private final CreditControlApi credit;
    private final PricingApi pricing;
    private final FinanceClock clock;
    private final BillingRunService runs;
    private final InvoiceService invoices;
    private final Random random = new Random();
    private long nextAt;
    private long nextRunAt = System.currentTimeMillis() + 120_000;

    public DemoTraffic(JdbcClient jdbc, BillingApi billing, ReceivablesApi receivables, CreditControlApi credit,
                       PricingApi pricing, FinanceClock clock, BillingRunService runs, InvoiceService invoices) {
        this.jdbc = jdbc;
        this.runs = runs;
        this.invoices = invoices;
        this.billing = billing;
        this.receivables = receivables;
        this.credit = credit;
        this.pricing = pricing;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 30_000)
    public void tick() {
        if (SeedFlag.active() || System.currentTimeMillis() < nextAt) {
            return;
        }
        nextAt = System.currentTimeMillis() + 15_000 + random.nextInt(20_000);
        try {
            if (System.currentTimeMillis() >= nextRunAt) {
                nextRunAt = System.currentTimeMillis() + 15 * 60_000;
                billingRun();
                return;
            }
            double r = random.nextDouble();
            if (r < 0.62) {
                delivery();
            } else if (r < 0.86) {
                payment();
            } else {
                heldLoad();
            }
        } catch (RuntimeException e) {
            log.debug("Demo traffic: {}", e.getMessage());
        }
    }

    private void delivery() {
        List<Map<String, Object>> custs = jdbc.sql("""
                SELECT id, account_type, segment, name FROM customers.customers WHERE status = 'ACTIVE' AND account_type IN ('ACCOUNT','PREPAID','CASH')
                ORDER BY random() LIMIT 1
                """).query().listOfRows();
        if (custs.isEmpty()) {
            return;
        }
        Map<String, Object> c = custs.getFirst();
        UUID id = (UUID) c.get("id");
        String type = (String) c.get("account_type");
        int bags = "WALK_IN".equals(c.get("segment")) ? 20 + 10 * random.nextInt(8) : 200 + 100 * random.nextInt(6);
        String sku = random.nextBoolean() ? "CEM-II-32.5R-50KG" : "CEM-II-42.5R-50KG";
        String dn = "DN-" + clock.today().getYear() + "-L" + Ids.newToken().substring(0, 6).toUpperCase();
        BigDecimal estimate = pricing.tryQuote(id, sku, "BAG", BigDecimal.valueOf(bags), clock.today())
                .map(q -> q.net().add(pricing.tax(q.taxCode(), q.net()).totalTax())).orElse(BigDecimal.ZERO);
        if (!"ACCOUNT".equals(type)) {
            BigDecimal available = receivables.depositBalance(id).subtract(credit.reservedDeposits(id));
            if (available.compareTo(estimate) < 0) {
                BigDecimal topUp = "CASH".equals(type) ? estimate : estimate.add(BigDecimal.valueOf(150_000));
                CurrentUserProvider.runAs(DemoDataSeeder.PAYMENTS, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(id,
                        "CASH".equals(type) ? "CASH" : "MTN_MOMO", Amounts.money(topUp), null, null, null, null,
                        "CASH".equals(type) ? null : "MP" + (100000000L + random.nextInt(899999999)), (String) c.get("name"),
                        clock.now(), "live-" + Ids.newToken(), List.of(), null, "Top-up before loading")));
            }
            CurrentUserProvider.runAs(DemoDataSeeder.PAYMENTS, () -> credit.check(new CreditControlApi.CheckRequest(id.toString(),
                    Amounts.money(estimate), dn, true, 4)));
        }
        BigDecimal kg = BigDecimal.valueOf(bags * 50L + random.nextInt(120) - 60);
        BillableEvent e = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", dn), clock.now(), id.toString(), null,
                List.of(new BillableEvent.DeliveryLine(sku, BigDecimal.valueOf(bags), "BAG", null, null)),
                new BillableEvent.Weighbridge("WB-L" + Ids.newToken().substring(0, 6).toUpperCase(), kg.setScale(3, RoundingMode.HALF_UP),
                        "GR " + (1000 + random.nextInt(8999)) + " - 24"), Map.of());
        CurrentUserProvider.runAs(DemoDataSeeder.INVENTORY, () -> billing.ingest(e));
    }

    private void payment() {
        List<Map<String, Object>> open = jdbc.sql("""
                SELECT i.id, i.customer_id, i.total - i.paid_total - i.credited_total - i.written_off_total AS balance, c.name
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                WHERE i.status IN ('ISSUED','PART_PAID') AND c.account_type = 'ACCOUNT'
                  AND i.due_date <= CAST(:soon AS date) AND i.issued_at < now() - interval '2 hours'
                ORDER BY random() LIMIT 1
                """).param("soon", clock.today().plusDays(5).toString()).query().listOfRows();
        if (open.isEmpty()) {
            return;
        }
        Map<String, Object> i = open.getFirst();
        BigDecimal amount = (BigDecimal) i.get("balance");
        if (random.nextDouble() < 0.3) {
            amount = Amounts.money(amount.multiply(new BigDecimal("0.5")));
        }
        String method = random.nextDouble() < 0.6 ? "BANK_TRANSFER" : "MTN_MOMO";
        BigDecimal pay = amount;
        CurrentUserProvider.runAs(DemoDataSeeder.PAYMENTS, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(
                (UUID) i.get("customer_id"), method, pay, null, null, null, null,
                method.equals("MTN_MOMO") ? "MP" + (100000000L + random.nextInt(899999999)) : "FT" + (26200000000L + random.nextInt(999999999)),
                (String) i.get("name"), clock.now(), "live-" + Ids.newToken(),
                List.of(new ReceivablesApi.Allocation((UUID) i.get("id"), pay)), null, null)));
    }

    /** What the finance officer does through the day: bill account deliveries that have come in, and issue the drafts. */
    private void billingRun() {
        CurrentUserProvider.runAs(DemoDataSeeder.OFFICER, () -> {
            var r = runs.run(new BillingRunService.RunScope(null, clock.today(), null, null));
            for (UUID id : r.invoiceIds()) {
                try {
                    invoices.issue(id);
                } catch (RuntimeException e) {
                    log.debug("Demo draft not issued: {}", e.getMessage());
                }
            }
            return null;
        });
    }

    private void heldLoad() {
        List<UUID> held = jdbc.sql("SELECT customer_id FROM creditcontrol.holds WHERE active ORDER BY random() LIMIT 1")
                .query(UUID.class).list();
        if (held.isEmpty()) {
            return;
        }
        CurrentUserProvider.runAs(DemoDataSeeder.PAYMENTS, () -> credit.check(new CreditControlApi.CheckRequest(held.getFirst().toString(),
                BigDecimal.valueOf(20_000 + random.nextInt(60_000)), "SO-" + clock.today().getYear() + "-" + (1200 + random.nextInt(800)),
                false, null)));
    }
}
