package com.pms.finance.mail.internal;

import com.pms.finance.mail.MailApi;
import com.pms.finance.platform.security.CurrentUser;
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

    MailNotices(JdbcClient jdbc, WebmailService mail) {
        this.jdbc = jdbc;
        this.mail = mail;
    }

    @Override
    @Transactional
    public void notice(Recipient to, String from, String subject, String body, String key) {
        if (to == null || to.userId() == null || to.userId().isBlank() || key == null || key.isBlank()) {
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
        jdbc.sql("""
                INSERT INTO mail.messages(id,owner_id,folder,sender,recipients,cc,subject,body,status,source_key)
                VALUES(:id,:u,'INBOX',:sender,:to,'',:s,:b,'RECEIVED',:key) ON CONFLICT(owner_id,source_key) DO NOTHING
                """).param("id", UUID.randomUUID()).param("u", to.userId()).param("sender", from).param("to", recipient)
                .param("s", subject).param("b", body).param("key", "notice:" + key).update();
    }
}
