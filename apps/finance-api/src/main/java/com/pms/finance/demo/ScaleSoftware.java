package com.pms.finance.demo;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.weighbridge.internal.Tickets;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Development only: stands in for the weighbridge software at Tsopoli's two bridges, posting tickets the way the
 * real ones do through the integration API. The entry bridge weighs a truck coming in under its own number; the
 * exit bridge weighs it going out under another, and the API joins the two into the visit's ticket.
 */
@Component
@ConditionalOnExpression("${finance.seed.demo-data:false} or ${finance.seed.live-traffic:false}")
public class ScaleSoftware {

    static final CurrentUser SOFTWARE = new CurrentUser("service-account-weighbridge-service", "service-account-weighbridge-service",
            "Weighbridge software", null, Set.of(), Set.of(), Set.of("finance.weighbridge.write"), null, "weighbridge-service", "1", true);
    private static final String ENTRY = "Entry weighbridge";
    private static final String EXIT = "Exit weighbridge";

    private final Tickets tickets;
    private final JdbcClient jdbc;
    private AtomicLong next;

    public ScaleSoftware(Tickets tickets, JdbcClient jdbc) {
        this.tickets = tickets;
        this.jdbc = jdbc;
    }

    /** The software's own ticket numbers: TSP followed by a running number. */
    private synchronized String number() {
        if (next == null) {
            next = new AtomicLong(104_500 + jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE source = 'SCALE'").query(Long.class).single());
        }
        return "TSP" + next.incrementAndGet();
    }

    /** A cement truck weighed empty against its loading slip. */
    public TicketView dispatchIn(String reg, String slipRef, BigDecimal tareKg, OffsetDateTime at, String driver) {
        return post(new ScaleTicket(number(), at, reg, "DISPATCH", null, tareKg, "PENDING", slipRef, null, null, null, null, null, null, driver,
                null, null, ENTRY, "Yaw Mensah", "ENTRY"));
    }

    /** A supplier's or company truck weighed loaded on arrival. */
    public TicketView receiptIn(String reg, String supplierCode, String itemCode, String waybillNo, BigDecimal waybillKg, BigDecimal grossKg,
                                OffsetDateTime at, String driver) {
        return post(new ScaleTicket(number(), at, reg, "RECEIPT", grossKg, null, "PENDING", null, supplierCode, itemCode, null, waybillNo, waybillKg,
                null, driver, null, null, ENTRY, "Yaw Mensah", "ENTRY"));
    }

    /** The exit bridge's weighing on its own ticket: loaded out for cement, empty out for a receipt. Joined to the visit's ticket. */
    public TicketView second(TicketView t, BigDecimal kg, OffsetDateTime at) {
        boolean dispatch = "DISPATCH".equals(t.operation());
        return post(new ScaleTicket(number(), at, t.vehicleReg(), t.operation(), dispatch ? kg : null, dispatch ? null : kg, "EXITED",
                t.slipNo(), null, null, null, null, null, null, null, null, null, EXIT, "Abena Owusu", "EXIT"));
    }

    private TicketView post(ScaleTicket in) {
        return CurrentUserProvider.runAs(SOFTWARE, () -> tickets.ingest(in));
    }
}
