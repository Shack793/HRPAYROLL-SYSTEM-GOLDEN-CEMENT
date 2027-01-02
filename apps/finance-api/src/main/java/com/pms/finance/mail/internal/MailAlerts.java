package com.pms.finance.mail.internal;

import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.m365.M365Graph;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.staff.StaffApi;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The new-mail alert: a "mail" event to the person's open screens, so My MailBox's badge moves and the bell rings.
 * Built-in mailboxes say so the moment a message lands; for Microsoft 365 the inboxes of the people with a screen open
 * are checked every 45 seconds.
 */
@Component
class MailAlerts {

    private final JdbcClient jdbc;
    private final LiveHub live;
    private final M365Mail m365;
    private final StaffApi staff;
    /** The last unread count each online person was told about (365 only). */
    private final Map<String, Long> told = new ConcurrentHashMap<>();

    MailAlerts(JdbcClient jdbc, LiveHub live, M365Mail m365, StaffApi staff) {
        this.jdbc = jdbc;
        this.live = live;
        this.m365 = m365;
        this.staff = staff;
    }

    /** A message landed in a built-in inbox: tell its owner once it's saved. */
    void arrived(String ownerId) {
        if (ownerId == null) {
            return;
        }
        Runnable tell = () -> {
            long unread = jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id = :u AND folder = 'INBOX' AND NOT is_read")
                    .param("u", ownerId).query(Long.class).single();
            live.sendTo(List.of(LiveHub.userTag(ownerId)), "mail", Map.of("unread", unread, "fresh", true));
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    tell.run();
                }
            });
        } else {
            tell.run();
        }
    }

    @Scheduled(fixedDelay = 45_000, initialDelay = 60_000)
    void check365() {
        if (!m365.enabled()) {
            return;
        }
        Set<String> online = live.onlineUsers();
        told.keySet().retainAll(online);
        int checked = 0;
        for (String userId : online) {
            if (checked++ >= 200) {
                break;
            }
            String email = staff.member(userId).map(StaffApi.Member::email).orElse(null);
            email = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
            if (!email.endsWith("@" + m365.domain())) {
                continue;
            }
            try {
                if (!m365.opens(email)) {
                    continue;
                }
                long unread = m365.unread(email);
                Long before = told.put(userId, unread);
                if (before == null || before != unread) {
                    boolean fresh = before != null && unread > before;
                    live.sendTo(List.of(LiveHub.userTag(userId)), "mail", Map.of("unread", unread, "fresh", fresh));
                }
            } catch (M365Graph.GraphException e) {
                // 365 is busy or down: try again next round.
            }
        }
    }
}
