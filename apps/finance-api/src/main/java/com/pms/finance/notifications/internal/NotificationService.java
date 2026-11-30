package com.pms.finance.notifications.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import jakarta.mail.internet.MimeMessage;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService implements NotificationsApi {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final JdbcClient jdbc;
    private final SettingsService settings;
    private final ObjectProvider<JavaMailSender> mail;
    private final SmsGateway sms;

    public NotificationService(JdbcClient jdbc, SettingsService settings, ObjectProvider<JavaMailSender> mail,
                               SmsGateway sms) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.mail = mail;
        this.sms = sms;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void queue(Message m) {
        if (m.recipient() == null || m.recipient().isBlank()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO notifications.outbox (id, channel, recipient, subject, body, related_type, related_id, dedupe_key, status)
                VALUES (:id, :ch, :to, :subject, :body, :type, :rid, :dedupe, 'PENDING')
                ON CONFLICT (dedupe_key) DO NOTHING
                """).param("id", Ids.newId()).param("ch", m.channel()).param("to", m.recipient().trim())
                .param("subject", m.subject()).param("body", m.body()).param("type", m.relatedType())
                .param("rid", m.relatedId()).param("dedupe", m.dedupeKey()).update();
    }

    /** Sends what is due, oldest first. Failures back off: 1, 4, 9 ... minutes, giving up after 8 tries. */
    @Scheduled(fixedDelay = 30_000, initialDelay = 20_000)
    @SchedulerLock(name = "notifications.send")
    @Transactional
    public void sendDue() {
        boolean email = settings.flag(SettingKey.NOTIFY_EMAIL_ENABLED);
        boolean text = settings.flag(SettingKey.NOTIFY_SMS_ENABLED);
        if (!email && !text) {
            return;
        }
        List<Pending> due = jdbc.sql("""
                SELECT id, channel, recipient, subject, body, attempts FROM notifications.outbox
                WHERE status = 'PENDING' AND next_attempt_at <= now() AND channel IN (:channels)
                ORDER BY created_at LIMIT 25 FOR UPDATE SKIP LOCKED
                """).param("channels", channels(email, text)).query(Pending.class).list();
        for (Pending p : due) {
            try {
                if ("EMAIL".equals(p.channel())) {
                    sendEmail(p);
                } else {
                    sms.send(p.recipient(), p.body(), settings.text(SettingKey.NOTIFY_SMS_SENDER_ID));
                }
                jdbc.sql("UPDATE notifications.outbox SET status = 'SENT', sent_at = now(), attempts = attempts + 1 WHERE id = :id")
                        .param("id", p.id()).update();
            } catch (RuntimeException e) {
                int attempts = p.attempts() + 1;
                log.warn("Could not send {} to {}: {}", p.channel(), p.recipient(), e.getMessage());
                jdbc.sql("""
                        UPDATE notifications.outbox SET attempts = :a, last_error = :err,
                          status = CASE WHEN :a >= 8 THEN 'FAILED' ELSE 'PENDING' END,
                          next_attempt_at = now() + make_interval(mins => :a * :a)
                        WHERE id = :id
                        """).param("a", attempts).param("err", String.valueOf(e.getMessage())).param("id", p.id()).update();
            }
        }
    }

    private static List<String> channels(boolean email, boolean text) {
        return email && text ? List.of("EMAIL", "SMS") : email ? List.of("EMAIL") : List.of("SMS");
    }

    private void sendEmail(Pending p) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            throw new IllegalStateException("No mail server is configured");
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            String from = settings.text(SettingKey.COMPANY_EMAIL);
            helper.setFrom(from == null || from.isBlank() ? "finance@localhost" : from);
            helper.setTo(p.recipient());
            helper.setSubject(p.subject() == null ? settings.text(SettingKey.COMPANY_NAME) : p.subject());
            helper.setText(p.body(), false);
            sender.send(message);
        } catch (jakarta.mail.MessagingException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    public PageResult<OutboxItem> outbox(String status, Integer page, Integer size) {
        long total = jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE (CAST(:s AS text) IS NULL OR status = :s)")
                .param("s", status).query(Long.class).single();
        List<OutboxItem> items = jdbc.sql("""
                SELECT id, channel, recipient, subject, body, related_type, related_id, status, attempts, last_error,
                       created_at, sent_at FROM notifications.outbox WHERE (CAST(:s AS text) IS NULL OR status = :s)
                ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                """).param("s", status).param("limit", PageResult.limit(size)).param("offset", PageResult.offset(page, size))
                .query(OutboxItem.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    @Transactional
    public void retry(UUID id) {
        jdbc.sql("UPDATE notifications.outbox SET status = 'PENDING', next_attempt_at = now() WHERE id = :id AND status = 'FAILED'")
                .param("id", id).update();
    }

    record Pending(UUID id, String channel, String recipient, String subject, String body, int attempts) {
    }

    public record OutboxItem(UUID id, String channel, String recipient, String subject, String body, String relatedType,
                             UUID relatedId, String status, int attempts, String lastError, OffsetDateTime createdAt,
                             OffsetDateTime sentAt) {
    }
}
