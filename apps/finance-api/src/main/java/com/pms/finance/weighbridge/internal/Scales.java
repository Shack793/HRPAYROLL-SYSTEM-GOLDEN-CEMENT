package com.pms.finance.weighbridge.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.weighbridge.internal.Tickets.ScaleTicket;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The plant's two scale PCs, entry and exit, each sending its own tickets under its own numbers. A PC's number becomes a
 * plant number ({@code ENTRY-1001}), so the two PCs can count the same way without colliding. The tickets go through the
 * same intake as any weighbridge software: the entry PC's weighing opens the visit's ticket and the exit PC's completes it.
 * Each PC also reports a heartbeat, so the screens can tell a quiet scale from a disconnected one.
 */
@Service
@Transactional
public class Scales {

    static final int STALE_SECONDS = 120;
    private static final Pattern SCALE_ID = Pattern.compile("^[a-z][a-z0-9]{0,14}$");
    private static final Pattern SOURCE_NO = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,47}$");
    private static final String VIEW = """
            SELECT s.scale_id, s.bridge, s.label, s.client_id, s.enabled,
                   CASE WHEN NOT s.enabled THEN 'DISABLED'
                        WHEN s.last_seen_at IS NULL THEN 'NEVER_CONNECTED'
                        WHEN s.last_seen_at < now() - make_interval(secs => %d) THEN 'OFFLINE'
                        WHEN s.source_reachable = false THEN 'SOURCE_UNAVAILABLE'
                        WHEN s.pending > 0 OR s.parked > 0 OR s.scan_errors > 0 THEN 'ATTENTION'
                        ELSE 'CONNECTED' END AS state,
                   s.last_seen_at, s.last_heartbeat_at, s.source_reachable, s.pending, s.parked, s.scan_errors, s.agent,
                   (SELECT max(st.updated_at) FROM weighbridge.scale_tickets st WHERE st.scale_id = s.scale_id) AS last_ticket_at,
                   (SELECT count(*) FROM weighbridge.scale_tickets st WHERE st.scale_id = s.scale_id
                       AND st.created_at >= date_trunc('day', now() AT TIME ZONE 'Africa/Accra') AT TIME ZONE 'Africa/Accra') AS tickets_today
            FROM weighbridge.scales s
            """.formatted(STALE_SECONDS);

    private final JdbcClient jdbc;
    private final Tickets tickets;
    private final Json json;
    private final AuditService audit;

    Scales(JdbcClient jdbc, Tickets tickets, Json json, AuditService audit) {
        this.jdbc = jdbc;
        this.tickets = tickets;
        this.json = json;
        this.audit = audit;
    }

    /* ================================================================ the registry */

    @Transactional(readOnly = true)
    public List<ScaleView> list() {
        return jdbc.sql(VIEW + " ORDER BY s.bridge, s.scale_id").query(ScaleView.class).list();
    }

    @Transactional(readOnly = true)
    public ScaleView get(String scaleId) {
        return jdbc.sql(VIEW + " WHERE s.scale_id = :id").param("id", id(scaleId)).query(ScaleView.class).optional()
                .orElseThrow(() -> new NotFoundException("Scale " + scaleId));
    }

    /** Its name on the screens, the service account it sends with, and whether it may send at all. */
    public ScaleView update(String scaleId, Settings in) {
        ScaleView before = get(scaleId);
        String label = in.label() == null ? before.label() : OperationsAccess.requiredText(in.label(), 60, "Give the scale a name.");
        String client = in.clientId() == null ? before.clientId() : OperationsAccess.requiredText(in.clientId(), 120, "Name the service account.");
        if (!client.matches("[A-Za-z0-9._:-]{1,120}")) {
            throw new BusinessRuleException("BAD_CLIENT", "A service account is letters, digits, dots, colons, dashes or underscores.");
        }
        boolean enabled = in.enabled() == null ? before.enabled() : in.enabled();
        jdbc.sql("UPDATE weighbridge.scales SET label = :label, client_id = :client, enabled = :enabled, updated_at = now() WHERE scale_id = :id")
                .param("label", label).param("client", client).param("enabled", enabled).param("id", before.scaleId()).update();
        ScaleView after = get(scaleId);
        audit.record("weighbridge.scale.update", "weighbridge.scale", before.scaleId(),
                Map.of("label", before.label(), "clientId", before.clientId(), "enabled", before.enabled()),
                Map.of("label", after.label(), "clientId", after.clientId(), "enabled", after.enabled()));
        return after;
    }

    /* ================================================================ the scale PC's own calls */

    /** The PC checking in: who the plant takes it for, and the plant's clock to set its own by. */
    public ScaleHello hello(String scaleId) {
        ScaleView s = mine(scaleId, false);
        seen(s.scaleId());
        return new ScaleHello(get(s.scaleId()), OffsetDateTime.now());
    }

    /** After each scan, or every 30 seconds when idle: whether the scale software answers, and the PC's own queue. */
    public ScaleView heartbeat(String scaleId, Heartbeat h) {
        ScaleView s = mine(scaleId, false);
        int pending = h.pending() == null ? 0 : h.pending();
        int parked = h.parked() == null ? 0 : h.parked();
        int errors = h.scanErrors() == null ? 0 : h.scanErrors();
        if (pending < 0 || parked < 0 || errors < 0 || parked > pending) {
            throw new BusinessRuleException("SCALE_COUNTS", "Counts can't be negative, and held tickets are part of the pending ones.");
        }
        jdbc.sql("""
                UPDATE weighbridge.scales SET last_seen_at = now(), last_heartbeat_at = now(), source_reachable = :reachable,
                    pending = :pending, parked = :parked, scan_errors = :errors, agent = coalesce(:agent, agent), updated_at = now()
                WHERE scale_id = :id
                """).param("reachable", h.sourceReachable() == null || h.sourceReachable()).param("pending", pending).param("parked", parked)
                .param("errors", errors).param("agent", OperationsAccess.text(h.agent(), 120, "agent")).param("id", s.scaleId()).update();
        return get(s.scaleId());
    }

    /**
     * A ticket from the PC under its own number: the first post records the weighing, a later one with the same number may
     * add the missing weight or the software's status. Sending the same again changes nothing; a recorded weight that comes
     * back different is refused (409). {@code ticketNo} in the address, when given, must agree with the body.
     */
    public Intake submit(String scaleId, String addressNo, Map<String, Object> raw) {
        ScaleView s = mine(scaleId, true);
        Map<String, Object> p = ScalePayload.normalize(raw);
        ScalePayload.scaleOnly(p);
        String no = ScalePayload.text(p, "ticketNo", 48);
        if (addressNo != null) {
            if (no != null && !no.equals(addressNo)) {
                throw ScalePayload.bad("ticketNo in the body isn't the ticket in the address.");
            }
            no = addressNo;
        }
        no = sourceNo(no);
        String said = ScalePayload.text(p, "bridge", 20);
        if (said != null && !s.bridge().equals(tickets.bridge(said, null))) {
            throw new BusinessRuleException("WRONG_BRIDGE", "This is the " + s.label() + ": it weighs at the " + s.bridge().toLowerCase(Locale.ROOT) + " bridge.");
        }
        ScalePayload.Weights w = ScalePayload.weights(p);
        String operation = ScalePayload.operation(p);
        String internal = s.scaleId().toUpperCase(Locale.ROOT) + "-" + no;

        boolean created = jdbc.sql("""
                INSERT INTO weighbridge.scale_tickets(scale_id, source_ticket_no, internal_no) VALUES (:scale, :no, :internal)
                ON CONFLICT (scale_id, source_ticket_no) DO NOTHING
                """).param("scale", s.scaleId()).param("no", no).param("internal", internal).update() == 1;
        if (created && jdbc.sql("SELECT EXISTS (SELECT 1 FROM weighbridge.tickets WHERE ticket_no = :n OR second_ticket_no = :n)")
                .param("n", internal).query(Boolean.class).single()) {
            throw new ConflictException("The plant number " + internal + " is already on another ticket. Check the scale's numbering.");
        }
        jdbc.sql("SELECT 1 FROM weighbridge.scale_tickets WHERE scale_id = :scale AND source_ticket_no = :no FOR UPDATE")
                .param("scale", s.scaleId()).param("no", no).query(Integer.class).single();

        String scaleName = ScalePayload.text(p, "scaleName", 120);
        TicketView t = tickets.ingest(new ScaleTicket(internal, ScalePayload.date(p), ScalePayload.text(p, "vehicleReg", 40), operation,
                w.gross(), w.tare(), ScalePayload.text(p, "status", 20), ScalePayload.text(p, "loadingSlipRef", 200),
                ScalePayload.text(p, "supplierCode", 60), ScalePayload.text(p, "itemCode", 60), ScalePayload.text(p, "material", 120),
                ScalePayload.text(p, "waybillNo", 60), ScalePayload.number(p, "waybillKg"), ScalePayload.text(p, "appointmentNo", 60),
                ScalePayload.text(p, "driver", 120), ScalePayload.text(p, "driverPhone", 30), ScalePayload.text(p, "trailerNo", 20),
                scaleName == null ? s.label() : scaleName, ScalePayload.text(p, "operator", 120), s.bridge()));

        String payload = json.write(raw);
        boolean changed = created || !jdbc.sql("""
                SELECT payload = CAST(:payload AS jsonb) AND ticket_id IS NOT DISTINCT FROM :ticket
                FROM weighbridge.scale_tickets WHERE scale_id = :scale AND source_ticket_no = :no
                """).param("payload", payload).param("ticket", t.id()).param("scale", s.scaleId()).param("no", no).query(Boolean.class).single();
        if (changed) {
            jdbc.sql("""
                    UPDATE weighbridge.scale_tickets SET payload = CAST(:payload AS jsonb), ticket_id = :ticket, updated_at = clock_timestamp()
                    WHERE scale_id = :scale AND source_ticket_no = :no
                    """).param("payload", payload).param("ticket", t.id()).param("scale", s.scaleId()).param("no", no).update();
            jdbc.sql("""
                    INSERT INTO weighbridge.scale_submissions(scale_id, source_ticket_no, ticket_id, payload)
                    VALUES (:scale, :no, :ticket, CAST(:payload AS jsonb))
                    """).param("scale", s.scaleId()).param("no", no).param("ticket", t.id()).param("payload", payload).update();
        }
        seen(s.scaleId());
        return new Intake(created, one(s.scaleId(), no, t));
    }

    /** A ticket as the plant recorded it, by the PC's own number. */
    @Transactional(readOnly = true)
    public ScaleTicketView ticket(String scaleId, String no) {
        ScaleView s = mine(scaleId, false);
        return one(s.scaleId(), sourceNo(no), null);
    }

    /** The PC's tickets as the plant has them, newest change first (or oldest, to work through them), for reconciliation. */
    @Transactional(readOnly = true)
    public ScaleTicketPage tickets(String scaleId, Integer page, Integer size, OffsetDateTime from, OffsetDateTime to, String q, String sort) {
        ScaleView s = mine(scaleId, false);
        int p = page == null ? 1 : page;
        int n = size == null ? 20 : size;
        if (p < 1 || n < 1 || n > 200) {
            throw new BusinessRuleException("BAD_PAGE", "page starts at 1; size is 1 to 200.");
        }
        String order = sort == null || sort.isBlank() || "newest".equalsIgnoreCase(sort) ? "DESC"
                : "oldest".equalsIgnoreCase(sort) ? "ASC" : null;
        if (order == null) {
            throw new BusinessRuleException("BAD_SORT", "sort is newest or oldest.");
        }
        String query = OperationsAccess.text(q, 60, "q");
        String where = """
                FROM weighbridge.scale_tickets st JOIN weighbridge.tickets t ON t.id = st.ticket_id
                WHERE st.scale_id = :scale
                  AND (CAST(:from AS timestamptz) IS NULL OR st.updated_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR st.updated_at < :to)
                  AND (CAST(:q AS text) IS NULL OR st.source_ticket_no ILIKE :q OR t.vehicle_reg ILIKE :q
                       OR replace(t.vehicle_reg, ' ', '') ILIKE replace(:q, ' ', ''))
                """;
        String like = query == null ? null : "%" + query.replace("%", "").replace("_", "") + "%";
        long count = jdbc.sql("SELECT count(*) " + where).param("scale", s.scaleId()).param("from", from).param("to", to).param("q", like)
                .query(Long.class).single();
        List<Row> rows = jdbc.sql("SELECT st.source_ticket_no, st.internal_no, st.ticket_id, st.created_at, st.updated_at " + where
                        + " ORDER BY st.updated_at " + order + ", st.source_ticket_no " + order + " LIMIT :size OFFSET :offset")
                .param("scale", s.scaleId()).param("from", from).param("to", to).param("q", like).param("size", n)
                .param("offset", (long) (p - 1) * n).query(Row.class).list();
        Map<UUID, TicketView> visits = tickets.byIds(rows.stream().map(Row::ticketId).distinct().toList());
        List<ScaleTicketView> data = new ArrayList<>();
        for (Row r : rows) {
            data.add(new ScaleTicketView(s.scaleId(), s.bridge(), r.sourceTicketNo(), r.internalNo(), r.createdAt(), r.updatedAt(), visits.get(r.ticketId())));
        }
        return new ScaleTicketPage(data, count, p, n);
    }

    /** What the plant knows about a truck, for the PC to show its operator (last weights, its slip, a company truck). */
    @Transactional(readOnly = true)
    public Map<String, Object> vehicle(String scaleId, String reg) {
        mine(scaleId, false);
        return tickets.truck(reg);
    }

    /* ================================================================ helpers */

    /** The scale, if the caller is the service account it sends with. */
    private ScaleView mine(String scaleId, boolean sending) {
        ScaleView s = get(scaleId);
        String client = CurrentUserProvider.current().clientId();
        if (client == null || !client.equals(s.clientId())) {
            throw new AccessDeniedException("Only " + s.clientId() + " sends as the " + s.label() + ".");
        }
        if (sending && !s.enabled()) {
            throw new BusinessRuleException("SCALE_DISABLED", "The " + s.label() + " is switched off in the plant. Ask the plant to switch it on.");
        }
        return s;
    }

    private void seen(String scaleId) {
        jdbc.sql("UPDATE weighbridge.scales SET last_seen_at = now() WHERE scale_id = :id").param("id", scaleId).update();
    }

    private ScaleTicketView one(String scaleId, String no, TicketView known) {
        Row r = jdbc.sql("""
                SELECT source_ticket_no, internal_no, ticket_id, created_at, updated_at FROM weighbridge.scale_tickets
                WHERE scale_id = :scale AND source_ticket_no = :no AND ticket_id IS NOT NULL
                """).param("scale", scaleId).param("no", no).query(Row.class).optional()
                .orElseThrow(() -> new NotFoundException("Ticket " + no + " from the " + scaleId + " scale"));
        TicketView t = known != null && Objects.equals(known.id(), r.ticketId()) ? known : tickets.get(r.ticketId());
        String bridge = jdbc.sql("SELECT bridge FROM weighbridge.scales WHERE scale_id = :id").param("id", scaleId).query(String.class).single();
        return new ScaleTicketView(scaleId, bridge, r.sourceTicketNo(), r.internalNo(), r.createdAt(), r.updatedAt(), t);
    }

    private static String id(String scaleId) {
        String id = scaleId == null ? "" : scaleId.strip().toLowerCase(Locale.ROOT);
        if (!SCALE_ID.matcher(id).matches()) {
            throw new NotFoundException("Scale " + scaleId);
        }
        return id;
    }

    private static String sourceNo(String no) {
        if (no == null || no.isBlank()) {
            throw ScalePayload.bad("Send ticketNo, the scale's own ticket number.");
        }
        String n = no.strip();
        if (!SOURCE_NO.matcher(n).matches()) {
            throw ScalePayload.bad("A ticket number is up to 48 letters, digits, dots, dashes or slashes, starting with a letter or digit.");
        }
        return n;
    }

    /* ================================================================ records */

    public record ScaleView(String scaleId, String bridge, String label, String clientId, boolean enabled, String state,
                            OffsetDateTime lastSeenAt, OffsetDateTime lastHeartbeatAt, Boolean sourceReachable, int pending, int parked,
                            int scanErrors, String agent, OffsetDateTime lastTicketAt, long ticketsToday) {
    }

    public record ScaleHello(ScaleView scale, OffsetDateTime serverTime) {
    }

    public record Heartbeat(Boolean sourceReachable, Integer pending, Integer parked, Integer scanErrors, String agent) {
    }

    public record Settings(String label, String clientId, Boolean enabled) {
    }

    /**
     * One of the PC's tickets: its own number, the plant's number for it, and the visit's ticket it is part of (for the exit
     * PC, usually the entry PC's ticket that its weighing completed).
     */
    public record ScaleTicketView(String scaleId, String bridge, String ticketNo, String plantTicketNo, OffsetDateTime receivedAt,
                                  OffsetDateTime updatedAt, TicketView ticket) {
    }

    public record Intake(boolean created, ScaleTicketView ticket) {
    }

    /** SmartPort's list shape. */
    public record ScaleTicketPage(List<ScaleTicketView> data, long count, int page, int size) {
    }

    public record Row(String sourceTicketNo, String internalNo, UUID ticketId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }
}
