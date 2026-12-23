package com.pms.finance.demo;

import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.weighbridge.internal.LoadingBay;
import com.pms.finance.weighbridge.internal.Tickets;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
 * Development only, with {@code finance.seed.live-traffic=true}: today's trucks move through the plant
 * one step at a time (in at the gate, weighed empty, loaded at the bay, weighed loaded, out at the gate;
 * now and then one is held on weight), and distributors send new orders now and then, so the sales
 * manager's queue, the loading plan and the weighbridge screens can be watched updating live.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.live-traffic", havingValue = "true")
public class SalesTraffic {

    private static final Logger log = LoggerFactory.getLogger(SalesTraffic.class);

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final Tickets tickets;
    private final ScaleSoftware scale;
    private final Gate gate;
    private final LoadingBay bay;
    private final Random random = new Random();
    private long nextOrderAt = System.currentTimeMillis() + 4 * 60_000;

    public SalesTraffic(JdbcClient jdbc, OrderService orders, Tickets tickets, ScaleSoftware scale, Gate gate, LoadingBay bay) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.tickets = tickets;
        this.scale = scale;
        this.gate = gate;
        this.bay = bay;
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

    /** Moves one truck a step: out of the gate if it has been dispatched, otherwise on to its next stop. */
    private void truck() {
        List<Map<String, Object>> leaving = jdbc.sql("""
                SELECT p.id, coalesce(l.invoice_no, t.ticket_no) AS document FROM weighbridge.gate_passes p
                JOIN sales.loading_slips l ON l.id = p.slip_id
                LEFT JOIN weighbridge.tickets t ON t.slip_id = l.id AND t.outcome = 'DISPATCHED' AND t.voided_at IS NULL
                WHERE p.status = 'ON_SITE' AND l.status = 'DISPATCHED' ORDER BY p.entered_at LIMIT 1
                """).query().listOfRows();
        if (!leaving.isEmpty() && random.nextBoolean()) {
            Map<String, Object> p = leaving.getFirst();
            CurrentUserProvider.runAs(PlantDemoSeeder.GATE, () -> gate.exit((UUID) p.get("id"), (String) p.get("document")));
            return;
        }
        List<Map<String, Object>> next = jdbc.sql("""
                SELECT l.id, l.slip_no, l.status, l.tonnes, l.vehicle_reg, l.tare_kg AS slip_tare,
                       (SELECT p.id FROM weighbridge.gate_passes p WHERE p.slip_id = l.id AND p.broke_down_at IS NULL) AS pass,
                       (SELECT t.id FROM weighbridge.tickets t WHERE t.slip_id = l.id AND t.voided_at IS NULL AND t.gross_kg IS NULL
                          AND t.outcome = 'WEIGHED_IN' ORDER BY t.weighed_at DESC LIMIT 1) AS ticket,
                       (SELECT t.tare_kg FROM weighbridge.tickets t WHERE t.slip_id = l.id AND t.voided_at IS NULL AND t.gross_kg IS NULL
                          AND t.outcome = 'WEIGHED_IN' ORDER BY t.weighed_at DESC LIMIT 1) AS tare
                FROM sales.loading_slips l JOIN sales.orders o ON o.id = l.order_id
                WHERE o.scheduled_date <= current_date AND o.status = 'LOADING' AND l.status IN ('ISSUED','WEIGHED_IN','LOADED')
                  AND l.vehicle_reg IS NOT NULL
                ORDER BY (l.status <> 'ISSUED') DESC, random() LIMIT 1
                """).query().listOfRows();
        if (next.isEmpty()) {
            return;
        }
        Map<String, Object> s = next.getFirst();
        String slip = (String) s.get("slip_no");
        String reg = (String) s.get("vehicle_reg");
        switch ((String) s.get("status")) {
            case "ISSUED" -> {
                if (s.get("pass") == null) {
                    CurrentUserProvider.runAs(PlantDemoSeeder.GATE, () -> gate.admitCement(slip));
                } else {
                    scale.dispatchIn(reg, slip, BigDecimal.valueOf(14_200 + random.nextInt(2_300)), OffsetDateTime.now(), null);
                }
            }
            case "WEIGHED_IN" -> CurrentUserProvider.runAs(PlantDemoSeeder.FINISHED, () -> bay.confirm((UUID) s.get("id"), null));
            case "LOADED" -> {
                BigDecimal expected = ((BigDecimal) s.get("tonnes")).multiply(new BigDecimal("1000"));
                int off = random.nextDouble() < 0.1 ? 400 + random.nextInt(300) : random.nextInt(180) - 90;
                if (s.get("ticket") != null) {
                    BigDecimal gross = ((BigDecimal) s.get("tare")).add(expected).add(BigDecimal.valueOf(off));
                    scale.second(tickets.get((UUID) s.get("ticket")), gross, OffsetDateTime.now());
                } else if (s.get("slip_tare") != null) {
                    // Sent back to reload: weighed again on a new ticket, on the empty weight it came in with.
                    BigDecimal tare = (BigDecimal) s.get("slip_tare");
                    Tickets.TicketView t = scale.dispatchIn(reg, slip, tare, OffsetDateTime.now(), null);
                    scale.second(t, tare.add(expected).add(BigDecimal.valueOf(random.nextInt(120) - 60)), OffsetDateTime.now());
                }
            }
            default -> {
            }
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
        Sales.OrderInput in = new Sales.OrderInput(id, List.of(new Sales.LineInput(sku, BigDecimal.valueOf((800L + 10L * random.nextInt(21)) * trucks))), "PICKUP", null,
                LocalDate.now().plusDays(1 + random.nextInt(4)), null, null, true);
        CurrentUserProvider.runAs(SalesDemoSeeder.portal("seed-portal-" + id, "Accounts desk, " + c.getFirst().get("name"), id),
                () -> orders.create(in));
    }
}
