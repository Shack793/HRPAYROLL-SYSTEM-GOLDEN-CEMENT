package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.LoadingApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two weighbridges side by side. The entry bridge waits for trucks the gate let in that are not weighed yet; the exit
 * bridge for trucks weighed once, with their first weight already on screen so the net shows the moment the second comes in.
 */
@Service
@Transactional(readOnly = true)
public class Bridges {

    private final JdbcClient jdbc;
    private final Gate gate;
    private final Tickets tickets;
    private final LoadingApi loading;
    private final FinanceClock clock;
    private final SettingsService settings;

    Bridges(JdbcClient jdbc, Gate gate, Tickets tickets, LoadingApi loading, FinanceClock clock, SettingsService settings) {
        this.jdbc = jdbc;
        this.gate = gate;
        this.tickets = tickets;
        this.loading = loading;
        this.clock = clock;
        this.settings = settings;
    }

    public Map<String, Object> board() {
        // In through the gate, not weighed yet on this visit: cement trucks and deliveries (other visits are not weighed).
        List<Gate.PassView> toWeighIn = gate.onSite().stream().filter(p -> p.ticketId() == null && !"OTHER".equals(p.purpose())).toList();
        List<Map<String, Object>> toWeighOut = tickets.waitingForSecondWeight().stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ticket", t);
            LoadingApi.Slip slip = t.slipId() == null ? null : loading.slip(t.slipId()).orElse(null);
            m.put("slip", slip);
            m.put("stage", stage(t, slip));
            m.put("bridge", Tickets.bridgeFor(t.operation(), t.grossKg() == null));
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("toWeighIn", toWeighIn);
        out.put("toWeighOut", toWeighOut);
        out.put("recent", jdbc.sql("""
                SELECT * FROM (
                  SELECT t.id, t.ticket_no, t.second_ticket_no, t.vehicle_reg, t.operation, t.tare_bridge AS bridge, 'TARE' AS kind, t.tare_kg AS kg,
                         t.tare_at AS at, t.tare_source AS source, t.tare_by AS weighed_by, t.net_kg, t.outcome,
                         coalesce(t.customer_name, t.supplier_name) AS party, t.tare_note AS note
                  FROM weighbridge.tickets t WHERE t.voided_at IS NULL AND t.tare_at > :since
                  UNION ALL
                  SELECT t.id, t.ticket_no, t.second_ticket_no, t.vehicle_reg, t.operation, t.gross_bridge, 'GROSS', t.gross_kg, t.gross_at,
                         t.gross_source, t.gross_by, t.net_kg, t.outcome, coalesce(t.customer_name, t.supplier_name), NULL
                  FROM weighbridge.tickets t WHERE t.voided_at IS NULL AND t.gross_at > :since
                ) w ORDER BY at DESC LIMIT 40
                """).param("since", clock.now().minusHours(12)).query().listOfRows());
        out.put("unrecorded", gate.unrecorded().size());
        Map<String, Object> scales = new LinkedHashMap<>();
        scales.put("entry", settings.text(SettingKey.OPS_ENTRY_SCALES));
        scales.put("exit", settings.text(SettingKey.OPS_EXIT_SCALES));
        out.put("scales", scales);
        return out;
    }

    /** Where a truck weighed once is now: loading or ready to weigh out for cement; offloading, offloaded or refused for a delivery. */
    private static String stage(Tickets.TicketView t, LoadingApi.Slip slip) {
        if (Tickets.RECEIPT.equals(t.operation())) {
            // Weighed loaded: at the warehouse until it confirms the offload (or refuses the load), then to weigh empty.
            return t.grossKg() == null ? "OUT_TO_COLLECT" : t.refusedAt() != null ? "REFUSED" : t.offloadedAt() != null ? "OFFLOADED" : "OFFLOADING";
        }
        if (slip == null) {
            return "UNMATCHED";
        }
        return switch (slip.status()) {
            case "LOADED" -> "READY";
            case "WEIGHED_IN" -> "LOADING";
            default -> slip.status();
        };
    }
}
