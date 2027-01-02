package com.pms.finance.mail.internal;

import com.pms.finance.mail.MailApi;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.platform.m365.M365Mailboxes;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.staff.StaffApi;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Notices from the system into a colleague's inbox. Nothing leaves the company: no SMTP, no outbox. */
@Component
class MailNotices implements MailApi {

    private final JdbcClient jdbc;
    private final WebmailService mail;
    private final M365Mail m365;
    private final M365Mailboxes mailboxes;
    private final StaffApi staff;
    private final MailAlerts alerts;

    MailNotices(JdbcClient jdbc, WebmailService mail, M365Mail m365, M365Mailboxes mailboxes, StaffApi staff, MailAlerts alerts) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.m365 = m365;
        this.mailboxes = mailboxes;
        this.staff = staff;
        this.alerts = alerts;
    }

    @Override
    @Transactional
    public void notice(Recipient to, String from, String subject, String body, String key) {
        if (to == null || to.userId() == null || to.userId().isBlank() || key == null || key.isBlank()) {
            return;
        }
        if (sentThrough365(to, subject, body, key)) {
            return;
        }
        // Their mailbox, opened the same way it is on their first visit to My MailBox.
        CurrentUser who = new CurrentUser(to.userId(), to.username(), to.name(), null, Set.of(), Set.of(), Set.of(),
                null, "finance-api", "0", false);
        jdbc.sql("""
                INSERT INTO mail.mailboxes(user_id,email,display_name) VALUES(:u,:e,:n)
                ON CONFLICT DO NOTHING
                """).param("u", to.userId()).param("e", MailPolicy.automaticAddress(who, mail.configuredDomain()))
                .param("n", to.name() == null || to.name().isBlank() ? to.username() : to.name()).update();
        String recipient = jdbc.sql("SELECT email FROM mail.mailboxes WHERE user_id=:u").param("u", to.userId())
                .query(String.class).optional().orElse(null);
        if (recipient == null) {
            return;
        }
        if (jdbc.sql("""
                INSERT INTO mail.messages(id,owner_id,folder,sender,recipients,cc,subject,body,status,source_key)
                VALUES(:id,:u,'INBOX',:sender,:to,'',:s,:b,'RECEIVED',:key) ON CONFLICT(owner_id,source_key) DO NOTHING
                """).param("id", UUID.randomUUID()).param("u", to.userId()).param("sender", from).param("to", recipient)
                .param("s", subject).param("b", body).param("key", "notice:" + key).update() > 0) {
            alerts.arrived(to.userId());
        }
    }

    /**
     * Staff whose mailbox is in Microsoft 365 get the notice there, from the PMS notices mailbox. If 365 can't take it,
     * it goes to the built-in mailbox instead, so it's never lost.
     */
    private boolean sentThrough365(Recipient to, String subject, String body, String key) {
        if (!m365.enabled()) {
            return false;
        }
        try {
            String email = staff.member(to.userId()).map(StaffApi.Member::email).orElse("");
            email = email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
            if (!email.endsWith("@" + m365.domain()) || !m365.opens(email)) {
                return false;
            }
            if (jdbc.sql("INSERT INTO mail.inbound_receipts(source_key) VALUES(:k) ON CONFLICT DO NOTHING")
                    .param("k", "notice365:" + key + ":" + to.userId()).update() == 0) {
                return true;
            }
            m365.send(new M365Mail.Outgoing(mailboxes.notices(), java.util.List.of(email), java.util.List.of(), null,
                    subject, M365Webmail.textHtml(body), java.util.List.of(), java.util.Map.of()));
            return true;
        } catch (RuntimeException e) {
            jdbc.sql("DELETE FROM mail.inbound_receipts WHERE source_key = :k").param("k", "notice365:" + key + ":" + to.userId()).update();
            return false;
        }
    }
}
