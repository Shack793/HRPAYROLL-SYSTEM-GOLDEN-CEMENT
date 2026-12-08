package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Observed gateway health, independent of whether a truck has crossed the scale recently. */
@Service
@Transactional
public class GatewayMonitor {
    private final JdbcClient jdbc;

    public GatewayMonitor(JdbcClient jdbc) { this.jdbc = jdbc; }

    private String client() {
        String id = CurrentUserProvider.current().clientId();
        return id == null ? CurrentUserProvider.current().id() : id;
    }

    private String source(String value) {
        String s = value == null || value.isBlank() ? "default" : value.strip();
        if (!s.matches("[A-Za-z0-9._-]{1,60}")) {
            throw new BusinessRuleException("GATEWAY_SOURCE", "Use a source name of up to 60 letters, digits, dots, underscores or hyphens.");
        }
        return s;
    }

    public void heartbeat(Heartbeat h) {
        if (h.source() == null || h.source().isBlank() || h.sourceReachable() == null) {
            throw new BusinessRuleException("GATEWAY_HEARTBEAT", "Provide the gateway source and sourceReachable status.");
        }
        if (h.pending() < 0 || h.parked() < 0 || h.scanErrors() < 0 || h.parked() > h.pending()) {
            throw new BusinessRuleException("GATEWAY_COUNTS", "Queue counts must be non-negative; parked records are part of the pending queue.");
        }
        jdbc.sql("""
            INSERT INTO weighbridge.gateways(client_id,source,source_reachable,pending,parked,scan_errors)
            VALUES (:client,:source,:reachable,:pending,:parked,:errors)
            ON CONFLICT(client_id,source) DO UPDATE SET last_seen_at=now(),source_reachable=excluded.source_reachable,
                pending=excluded.pending,parked=excluded.parked,scan_errors=excluded.scan_errors
            """).param("client", client()).param("source", source(h.source())).param("reachable", h.sourceReachable())
                .param("pending", h.pending()).param("parked", h.parked()).param("errors", h.scanErrors()).update();
    }

    @Transactional(readOnly = true)
    public Map<String,Object> status() {
        List<Map<String,Object>> gateways = jdbc.sql("""
            SELECT source, last_seen_at AS "lastSeenAt", source_reachable AS "sourceReachable", pending, parked,
                scan_errors AS "scanErrors", CASE WHEN last_seen_at < now() - interval '120 seconds' THEN 'OFFLINE'
                WHEN NOT source_reachable THEN 'SOURCE_UNAVAILABLE' WHEN pending > 0 OR parked > 0 OR scan_errors > 0 THEN 'ATTENTION'
                ELSE 'CONNECTED' END AS state FROM weighbridge.gateways ORDER BY last_seen_at DESC
            """).query().listOfRows();
        List<Map<String,Object>> recent = jdbc.sql("""
            SELECT t.scale_name AS source, t.ticket_no AS "clientRef", t.id AS "ticketId", t.ticket_no AS "ticketNo",
                t.vehicle_reg AS "vehicleReg", coalesce(t.gross_kg, t.tare_kg) AS "weightKg", t.gross_kg AS "grossKg", t.tare_kg AS "tareKg",
                t.net_kg AS "netKg", t.weighed_at AS "capturedAt", t.last_imported_at AS "receivedAt", t.outcome AS status, t.operation AS kind
            FROM weighbridge.tickets t WHERE t.source = 'SCALE' ORDER BY t.last_imported_at DESC NULLS LAST, t.id DESC LIMIT 20
            """).query().listOfRows();
        long today = jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE source = 'SCALE' AND created_at >= date_trunc('day',now() AT TIME ZONE 'Africa/Accra') AT TIME ZONE 'Africa/Accra'")
                .query(Long.class).single();
        return Map.of("gateways", gateways, "recent", recent, "acceptedToday", today, "checkedAt", OffsetDateTime.now(), "staleAfterSeconds", 120);
    }

    public record Heartbeat(String source, Boolean sourceReachable, int pending, int parked, int scanErrors) {}
}
