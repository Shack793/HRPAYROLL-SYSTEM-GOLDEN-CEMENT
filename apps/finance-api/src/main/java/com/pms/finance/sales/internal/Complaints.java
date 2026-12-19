package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Anonymous complaints. A distributor or retailer sends one from the portal; the sales manager and the executive read
 * it and may reply. Nothing kept says who sent it: no person, no account, no exact time (only the day), and the
 * request log skips the call. The sender keeps the reference to read the reply, which is the only way back to them.
 */
@Service
@Transactional
public class Complaints {

    /** Where complaints are sent. The request log leaves this call out, so it never records who sent one. */
    public static final String SEND_PATH = "/api/v1/portal/complaints";
    static final Set<String> TOPICS = Set.of("SERVICE", "DELIVERY", "STAFF", "QUALITY", "BILLING", "OTHER");
    private static final String CODE = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record ComplaintInput(String topic, String message) {}

    public record ReplyInput(String status, String reply) {}

    /** What management sees. */
    public record ComplaintView(UUID id, String reference, String topic, String message, LocalDate receivedOn, String status,
                                String reply, String handledName, OffsetDateTime handledAt) {}

    /** What the sender sees with their reference: the status and the reply, never who handled it. */
    public record Followup(String reference, String topic, LocalDate receivedOn, String status, String reply) {}

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final FinanceClock clock;

    public Complaints(JdbcClient jdbc, SalesAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    /** Sends a complaint. Only a portal sign-in may, but nothing about it is kept. */
    public Followup send(ComplaintInput in) {
        if (!access.isPortal()) {
            throw new BusinessRuleException("PORTAL_ONLY", "Complaints are sent from the distributor portal.");
        }
        if ("NONE".equals(access.portalAccess())) {
            throw new BusinessRuleException("PORTAL_ACCESS", "This sign-in is no longer active.");
        }
        String topic = Objects.toString(in.topic(), "").trim().toUpperCase(Locale.ROOT);
        if (!TOPICS.contains(topic)) {
            throw new BusinessRuleException("BAD_TOPIC", "Choose what the complaint is about.");
        }
        String message = Objects.toString(in.message(), "").trim();
        if (message.length() < 10) {
            throw new BusinessRuleException("MESSAGE_REQUIRED", "Tell us what happened, in at least 10 characters.");
        }
        if (message.length() > 2000) {
            throw new BusinessRuleException("MESSAGE_TOO_LONG", "Keep the complaint under 2,000 characters.");
        }
        String reference = reference();
        LocalDate today = clock.today();
        jdbc.sql("INSERT INTO sales.complaints (id, reference, topic, message, received_on) VALUES (:id, :ref, :topic, :message, :day)")
                .param("id", Ids.newId()).param("ref", reference).param("topic", topic).param("message", message).param("day", today).update();
        return new Followup(reference, topic, today, "NEW", null);
    }

    /** The sender's view of their complaint, by its reference. */
    @Transactional(readOnly = true)
    public Followup followup(String reference) {
        if (!access.isPortal()) {
            throw new BusinessRuleException("PORTAL_ONLY", "Complaints are followed up from the distributor portal.");
        }
        String ref = Objects.toString(reference, "").trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("SELECT reference, topic, received_on, status, reply FROM sales.complaints WHERE reference = :ref")
                .param("ref", ref).query(Followup.class).optional()
                .orElseThrow(() -> new NotFoundException("No complaint has that reference"));
    }

    @Transactional(readOnly = true)
    public List<ComplaintView> list(String status) {
        String s = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.toUpperCase(Locale.ROOT);
        return jdbc.sql("""
                SELECT id, reference, topic, message, received_on, status, reply, handled_name, handled_at FROM sales.complaints
                WHERE CAST(:s AS text) IS NULL OR status = :s
                ORDER BY CASE status WHEN 'NEW' THEN 0 WHEN 'READ' THEN 1 ELSE 2 END, received_on DESC, reference
                LIMIT 500
                """).param("s", s).query(ComplaintView.class).list();
    }

    /** Marks a complaint read or closed, with an optional reply the sender sees under their reference. */
    public ComplaintView handle(UUID id, ReplyInput in) {
        String status = Objects.toString(in.status(), "").trim().toUpperCase(Locale.ROOT);
        if (!Set.of("READ", "CLOSED").contains(status)) {
            throw new BusinessRuleException("BAD_STATUS", "Mark it read or closed.");
        }
        String reply = in.reply() == null || in.reply().isBlank() ? null : in.reply().trim();
        if (reply != null && reply.length() > 2000) {
            throw new BusinessRuleException("REPLY_TOO_LONG", "Keep the reply under 2,000 characters.");
        }
        CurrentUser u = access.user();
        int changed = jdbc.sql("""
                UPDATE sales.complaints SET status = :s, reply = coalesce(:reply, reply), handled_name = :name, handled_at = now() WHERE id = :id
                """).param("s", status).param("reply", reply).param("name", u.label()).param("id", id).update();
        if (changed == 0) {
            throw NotFoundException.of("Complaint", id);
        }
        return jdbc.sql("SELECT id, reference, topic, message, received_on, status, reply, handled_name, handled_at FROM sales.complaints WHERE id = :id")
                .param("id", id).query(ComplaintView.class).single();
    }

    @Transactional(readOnly = true)
    public long unread() {
        return jdbc.sql("SELECT count(*) FROM sales.complaints WHERE status = 'NEW'").query(Long.class).single();
    }

    /** C-XXXX-XXXX from an alphabet without look-alike letters: hard to guess, easy to read out. */
    private String reference() {
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder b = new StringBuilder("C-");
            for (int i = 0; i < 8; i++) {
                if (i == 4) {
                    b.append('-');
                }
                b.append(CODE.charAt(RANDOM.nextInt(CODE.length())));
            }
            String ref = b.toString();
            if (jdbc.sql("SELECT count(*) FROM sales.complaints WHERE reference = :r").param("r", ref).query(Long.class).single() == 0) {
                return ref;
            }
        }
        throw new IllegalStateException("Could not make a complaint reference");
    }
}
