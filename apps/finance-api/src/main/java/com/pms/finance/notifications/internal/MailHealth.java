package com.pms.finance.notifications.internal;

import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The sending alarm: when e-mails have been failing for 15 minutes and none has gone out in that time (a wrong
 * password, a closed port, 365 refusing), the people who look after Settings see it at the top of every page.
 */
@Component
public class MailHealth {

    private static final Logger log = LoggerFactory.getLogger(MailHealth.class);

    public record Health(boolean failing, long waiting, String lastError, OffsetDateTime since, OffsetDateTime checkedAt) {
    }

    record Stuck(long waiting, OffsetDateTime oldest, String lastError) {
    }

    private final JdbcClient jdbc;
    private final SettingsService settings;
    private final LiveHub live;
    private volatile Health current = new Health(false, 0, null, null, null);

    MailHealth(JdbcClient jdbc, SettingsService settings, LiveHub live) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.live = live;
    }

    public Health health() {
        return current;
    }

    @Scheduled(fixedDelay = 120_000, initialDelay = 90_000)
    public void check() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (!settings.flag(SettingKey.NOTIFY_EMAIL_ENABLED)) {
            current = new Health(false, 0, null, null, now);
            return;
        }
        Stuck stuck = jdbc.sql("""
                SELECT count(*) AS waiting, min(created_at) AS oldest,
                       (array_agg(last_error ORDER BY created_at DESC))[1] AS last_error
                FROM notifications.outbox
                WHERE channel = 'EMAIL' AND attempts > 0 AND last_error IS NOT NULL AND status IN ('PENDING', 'FAILED')
                  AND created_at > now() - interval '1 day'
                """).query(Stuck.class).single();
        long sent = jdbc.sql("""
                SELECT count(*) FROM notifications.outbox WHERE channel = 'EMAIL' AND status IN ('SENT', 'BOUNCED')
                  AND sent_at > now() - interval '15 minutes'
                """).query(Long.class).single();
        boolean failing = stuck.waiting() > 0 && stuck.oldest() != null && stuck.oldest().isBefore(now.minusMinutes(15)) && sent == 0;
        Health before = current;
        String error = stuck.lastError() == null ? null
                : stuck.lastError().length() > 300 ? stuck.lastError().substring(0, 300) + "…" : stuck.lastError();
        current = new Health(failing, stuck.waiting(), failing ? error : null,
                failing ? (before.failing() && before.since() != null ? before.since() : stuck.oldest()) : null, now);
        if (failing != before.failing()) {
            if (failing) {
                log.error("E-mail sending has been failing for 15 minutes: {} waiting. Last error: {}", stuck.waiting(), error);
            } else {
                log.info("E-mail sending works again");
            }
            live.publish("email.health", Map.of("failing", failing));
        }
    }
}
