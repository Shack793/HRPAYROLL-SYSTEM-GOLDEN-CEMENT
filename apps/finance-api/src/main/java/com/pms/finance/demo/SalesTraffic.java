package com.pms.finance.demo;

import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import java.math.BigDecimal;
import java.time.LocalDate;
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
 * Development only, with {@code finance.seed.live-traffic=true}: today's trucks move through the
 * weighbridge (now and then one is held), and distributors send new orders now and then, so the
 * sales manager's queue and the loading plan can be watched updating live.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.live-traffic", havingValue = "true")
public class SalesTraffic {

    private static final Logger log = LoggerFactory.getLogger(SalesTraffic.class);

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final LoadingService loading;
    private final Random random = new Random();
    private long nextOrderAt = System.currentTimeMillis() + 4 * 60_000;

    public SalesTraffic(JdbcClient jdbc, OrderService orders, LoadingService loading) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.loading = loading;
    }

    @Scheduled(fixedDelay = 45_000, initialDelay = 90_000)
    public void tick() {
        if (SeedFlag.active()) {
            return;
        }
        try {
            truck();
            if (System.currentTimeMillis() >= nextOrderAt) {
                nextOrderAt = System.currentTimeMillis() + (5 + random.nextInt(6)) * 60_000L;
                newOrder();
            }
        } catch (RuntimeException e) {
            log.debug("Sales traffic: {}", e.getMessage());
        }
    }

    /** Moves one of today's trucks a step: in, or out (mostly on weight). */
    private void truck() {
        List<Map<String, Object>> next = jdbc.sql("""
                SELECT l.slip_no, l.status, l.tonnes, l.vehicle_reg, l.tare_kg FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                WHERE o.scheduled_date = current_date AND o.status IN ('CONFIRMED','LOADING') AND l.status IN ('ISSUED','WEIGHED_IN','LOADED')
                ORDER BY (l.status <> 'ISSUED') DESC, random() LIMIT 1
                """).query().listOfRows();
        if (next.isEmpty()) {
            return;
        }
        Map<String, Object> s = next.getFirst();
        String slip = (String) s.get("slip_no");
        if ("ISSUED".equals(s.get("status"))) {
            String reg = s.get("vehicle_reg") != null ? (String) s.get("vehicle_reg") : "GR " + (1000 + random.nextInt(8999)) + "-" + (19 + random.nextInt(6));
            CurrentUserProvider.runAs(SalesDemoSeeder.WEIGHBRIDGE, () -> loading.weighedIn(slip,
                    new LoadingService.WeighIn(reg, BigDecimal.valueOf(14_200 + random.nextInt(2_300)), "WB-L" + random.nextInt(999_999), null)));
        } else {
            BigDecimal expected = ((BigDecimal) s.get("tonnes")).multiply(new BigDecimal("1000"));
            int off = random.nextDouble() < 0.1 ? 400 + random.nextInt(300) : random.nextInt(180) - 90;
            BigDecimal gross = ((BigDecimal) s.get("tare_kg")).add(expected).add(BigDecimal.valueOf(off));
            CurrentUserProvider.runAs(SalesDemoSeeder.WEIGHBRIDGE, () -> loading.weighedOut(slip, new LoadingService.WeighOut(gross, null, null, null)));
        }
    }

    /** A distributor sends an order for the next few days (while the queue isn't already long). */
    private void newOrder() {
        long waiting = jdbc.sql("SELECT count(*) FROM sales.orders WHERE status = 'SUBMITTED'").query(Long.class).single();
        if (waiting >= 8) {
            return;
        }
        List<Map<String, Object>> c = jdbc.sql("""
                SELECT c.id, c.name FROM customers.customers c JOIN sales.assignments a ON a.customer_id = c.id
                WHERE c.status = 'ACTIVE' ORDER BY random() LIMIT 1
                """).query().listOfRows();
        if (c.isEmpty()) {
            return;
        }
        UUID id = (UUID) c.getFirst().get("id");
        String sku = random.nextDouble() < 0.6 ? "CEM-II-32.5R-50KG" : "CEM-II-42.5R-50KG";
        int trucks = 1 + random.nextInt(3);
        Sales.OrderInput in = new Sales.OrderInput(id, List.of(new Sales.LineInput(sku, BigDecimal.valueOf(600L * trucks))), "PICKUP", null,
                LocalDate.now().plusDays(1 + random.nextInt(4)), null, null, true);
        CurrentUserProvider.runAs(SalesDemoSeeder.portal("seed-portal-" + id, "Accounts desk, " + c.getFirst().get("name"), id),
                () -> orders.create(in));
    }
}
