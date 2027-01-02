package com.pms.finance.notifications.internal;

import com.pms.finance.platform.m365.M365Graph;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.platform.m365.M365Mailboxes;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bounces: an e-mail that came back ("no such mailbox") is marked Bounced in the outbox, and its address is put aside
 * so nothing more is sent to it until someone corrects it. Reports are read from the company's 365 mailboxes (where
 * replies to PMS e-mails land) and from the built-in no-reply mailbox (the SMTP route).
 */
@Service
public class BounceDesk {

    private static final Logger log = LoggerFactory.getLogger(BounceDesk.class);

    public record Bounced(String address, String reason, UUID outboxId, OffsetDateTime bouncedAt) {
    }

    private final JdbcClient jdbc;
    private final M365Mail m365;
    private final M365Mailboxes mailboxes;
    private final Set<String> refused = ConcurrentHashMap.newKeySet();

    BounceDesk(JdbcClient jdbc, M365Mail m365, M365Mailboxes mailboxes) {
        this.jdbc = jdbc;
        this.m365 = m365;
        this.mailboxes = mailboxes;
    }

    /**
     * Reads one report. Returns what it found: BOUNCED (permanent, addresses put aside), DELAYED (the other side is
     * still trying), NONE (not a report about our e-mail) or SEEN (read before).
     */
    @Transactional
    public String apply(String mailbox, String reportId, byte[] mime) {
        Bounces.Report report = Bounces.parse(mime);
        String outcome = report.failures().stream().anyMatch(Bounces.Failure::permanent) ? "BOUNCED"
                : !report.failures().isEmpty() ? "DELAYED" : "NONE";
        if (jdbc.sql("INSERT INTO notifications.bounce_reports(mailbox, message_id, outcome) VALUES (:m, :id, :o) ON CONFLICT DO NOTHING")
                .param("m", mailbox).param("id", reportId).param("o", outcome).update() == 0) {
            return "SEEN";
        }
        List<Bounces.Failure> permanent = report.failures().stream().filter(Bounces.Failure::permanent).toList();
        for (Bounces.Failure f : permanent) {
            UUID outbox = matching(report.outboxId(), f.address(), permanent.size() == 1);
            String reason = f.status() + (f.diagnostic().isBlank() ? " " + plain(f.status()) : " " + f.diagnostic());
            if (outbox != null) {
                jdbc.sql("""
                        UPDATE notifications.outbox SET status = 'BOUNCED', bounced_at = now(), last_error = :e
                        WHERE id = :id AND status IN ('SENT', 'BOUNCED')
                        """).param("e", "Bounced: " + reason).param("id", outbox).update();
            }
            jdbc.sql("""
                    INSERT INTO notifications.bounced_addresses(address, reason, outbox_id, bounced_at)
                    VALUES (:a, :r, :o, now())
                    ON CONFLICT (address) DO UPDATE SET reason = EXCLUDED.reason, outbox_id = EXCLUDED.outbox_id,
                        bounced_at = now(), cleared_at = NULL, cleared_by = NULL
                    """).param("a", f.address()).param("r", reason).param("o", outbox).update();
            log.info("E-mail to {} bounced ({})", f.address(), f.status());
        }
        return outcome;
    }

    /** The e-mail a report is about: the one named in it, else the last one sent to that address this week. */
    private UUID matching(UUID named, String address, boolean single) {
        if (named != null) {
            Optional<String> to = jdbc.sql("SELECT lower(recipient) FROM notifications.outbox WHERE id = :id").param("id", named)
                    .query(String.class).optional();
            if (to.isPresent() && (single || to.get().equals(address))) {
                return named;
            }
        }
        return jdbc.sql("""
                SELECT id FROM notifications.outbox WHERE channel = 'EMAIL' AND lower(recipient) = :a AND status = 'SENT'
                  AND sent_at > now() - interval '7 days' ORDER BY sent_at DESC LIMIT 1
                """).param("a", address).query(UUID.class).optional().orElse(null);
    }

    private static String plain(String status) {
        return switch (status) {
            case "5.1.1", "5.1.10" -> "No such mailbox";
            case "5.1.2" -> "No such domain";
            case "5.2.2" -> "Mailbox full";
            case "5.7.1" -> "Refused by the receiving server";
            default -> "Delivery failed";
        };
    }

    /** Every 5 minutes: new bounce reports in the company mailboxes PMS sends from. */
    @Scheduled(fixedDelayString = "${m365.bounce-check-ms:300000}", initialDelay = 120_000)
    @SchedulerLock(name = "notifications.bounces")
    public void readMailboxes() {
        if (!m365.enabled()) {
            return;
        }
        Set<String> boxes = new LinkedHashSet<>();
        for (M365Mailboxes.Shared s : mailboxes.shared()) {
            boxes.add(s.address());
        }
        boxes.add(mailboxes.notices());
        for (String box : boxes) {
            try {
                read(box);
                refused.remove(box);
            } catch (M365Graph.GraphException e) {
                if (refused.add(box)) {
                    log.warn("Can't read bounces in {}: {}", box, e.getMessage());
                }
            } catch (RuntimeException e) {
                log.warn("Reading bounces in {} failed: {}", box, e.getMessage());
            }
        }
    }

    void read(String box) {
        OffsetDateTime cursor = jdbc.sql("SELECT last_received FROM notifications.bounce_cursor WHERE mailbox = :m")
                .param("m", box).query(OffsetDateTime.class).optional()
                .orElse(OffsetDateTime.now(ZoneOffset.UTC).minusDays(2));
        OffsetDateTime latest = cursor;
        for (M365Mail.Summary s : m365.since(box, "INBOX", cursor)) {
            if (s.received() != null && s.received().isAfter(latest)) {
                latest = s.received();
            }
            String from = s.from() == null ? "" : s.from().email();
            if (!Bounces.looksLikeBounce(from, s.subject())) {
                continue;
            }
            boolean seen = jdbc.sql("SELECT EXISTS(SELECT 1 FROM notifications.bounce_reports WHERE mailbox = :m AND message_id = :id)")
                    .param("m", box).param("id", s.id()).query(Boolean.class).single();
            if (!seen) {
                apply(box, s.id(), m365.mime(box, s.id()));
            }
        }
        jdbc.sql("""
                INSERT INTO notifications.bounce_cursor(mailbox, last_received) VALUES (:m, :t)
                ON CONFLICT (mailbox) DO UPDATE SET last_received = GREATEST(notifications.bounce_cursor.last_received, EXCLUDED.last_received)
                """).param("m", box).param("t", latest).update();
    }

    public List<Bounced> bounced() {
        return jdbc.sql("""
                SELECT address, reason, outbox_id, bounced_at FROM notifications.bounced_addresses
                WHERE cleared_at IS NULL ORDER BY bounced_at DESC LIMIT 500
                """).query(Bounced.class).list();
    }

    public Optional<Bounced> bounced(String address) {
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT address, reason, outbox_id, bounced_at FROM notifications.bounced_addresses
                WHERE address = :a AND cleared_at IS NULL
                """).param("a", address.trim().toLowerCase(Locale.ROOT)).query(Bounced.class).optional();
    }

    /** Sending to it is allowed again (the address was corrected, or someone checked it). */
    @Transactional
    public boolean clear(String address, String by) {
        return jdbc.sql("""
                UPDATE notifications.bounced_addresses SET cleared_at = now(), cleared_by = :by
                WHERE address = :a AND cleared_at IS NULL
                """).param("a", address.trim().toLowerCase(Locale.ROOT)).param("by", by).update() > 0;
    }
}
