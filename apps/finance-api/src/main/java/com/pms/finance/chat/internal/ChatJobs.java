package com.pms.finance.chat.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.notifications.NotificationsApi.Message;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.sales.SalesDirectory;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A text message to a distributor when a desk's reply has sat unread for ten minutes (once per wait), and clearing away
 * files attached to messages never sent.
 */
@Component
class ChatJobs {

    static final Duration NUDGE_AFTER = Duration.ofMinutes(10);
    /** Older waits are left alone (after a server restart, say): the reminder would come too late to help. */
    static final Duration NUDGE_WITHIN = Duration.ofHours(12);

    private final JdbcClient jdbc;
    private final NotificationsApi notifications;
    private final SalesDirectory directory;
    private final FinanceClock clock;

    ChatJobs(JdbcClient jdbc, NotificationsApi notifications, SalesDirectory directory, FinanceClock clock) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.directory = directory;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    @SchedulerLock(name = "chat.nudges")
    public void scheduledNudges() {
        if (!SeedFlag.active()) {
            nudge();
        }
    }

    /** Returns how many distributors were sent a reminder. */
    @Transactional
    public int nudge() {
        OffsetDateTime now = clock.now();
        var waits = jdbc.sql("""
                        SELECT p.conversation_id, p.side, p.party_key, c.topic_ref, o.label AS from_label,
                               (SELECT max(m.id) FROM chat.messages m WHERE m.conversation_id = c.id AND m.kind = 'TEXT' AND m.side <> p.side) AS latest
                        FROM chat.parties p
                        JOIN chat.conversations c ON c.id = p.conversation_id
                        JOIN chat.parties o ON o.conversation_id = p.conversation_id AND o.side <> p.side
                        WHERE p.party_type = 'CUSTOMER' AND c.status = 'OPEN' AND o.party_type = 'DESK'
                          AND EXISTS (
                              SELECT 1 FROM chat.messages m
                              WHERE m.conversation_id = c.id AND m.kind = 'TEXT' AND m.side <> p.side
                                AND m.created_at <= :cutoff AND m.created_at > :oldest
                                AND m.id > coalesce(p.nudged_through, 0)
                                AND m.id > coalesce((SELECT max(r.last_read_id) FROM chat.reads r
                                                     WHERE r.conversation_id = c.id AND r.side = p.side), 0)
                                AND m.id > coalesce((SELECT max(y.id) FROM chat.messages y
                                                     WHERE y.conversation_id = c.id AND y.kind = 'TEXT' AND y.side = p.side), 0))
                        FOR UPDATE OF p SKIP LOCKED""")
                .param("cutoff", now.minus(NUDGE_AFTER)).param("oldest", now.minus(NUDGE_WITHIN)).query().listOfRows();
        int sent = 0;
        for (Map<String, Object> w : waits) {
            UUID conversation = (UUID) w.get("conversation_id");
            Long latest = (Long) w.get("latest");
            String phone = directory.distributor(UUID.fromString((String) w.get("party_key")))
                    .map(SalesDirectory.Distributor::phone).filter(p -> p != null && !p.isBlank()).orElse(null);
            jdbc.sql("UPDATE chat.parties SET nudged_through = :m WHERE conversation_id = :c AND side = :s")
                    .param("m", latest).param("c", conversation).param("s", w.get("side")).update();
            if (phone == null) {
                continue;
            }
            String about = w.get("topic_ref") == null ? "" : " about " + w.get("topic_ref");
            notifications.queue(Message.sms(phone, "Golden Cement: " + w.get("from_label") + " sent you a message" + about
                            + ". Open Messages in the distributor portal to reply.",
                    "chat-conversation", conversation, "chat-nudge:" + conversation + ":" + latest));
            sent++;
        }
        return sent;
    }

    /** Files uploaded for a message that was never sent. */
    @Scheduled(cron = "0 20 3 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "chat.unsent-attachments")
    @Transactional
    public void clearUnsentAttachments() {
        jdbc.sql("DELETE FROM chat.attachments WHERE conversation_id IS NULL AND created_at < :before")
                .param("before", clock.now().minusDays(1)).update();
    }
}
