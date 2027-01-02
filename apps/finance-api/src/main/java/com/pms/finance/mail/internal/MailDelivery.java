package com.pms.finance.mail.internal;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import java.util.*;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable queue: recipient checkpoints avoid resending already accepted deliveries after a partial failure. */
@Service
public class MailDelivery {
    private final JdbcClient jdbc;
    private final WebmailService mail;
    private final JavaMailSenderImpl sender;
    private final TransactionTemplate transactions;
    private final MailAlerts alerts;
    public MailDelivery(JdbcClient jdbc, WebmailService mail, PlatformTransactionManager transactionManager,
        // Staff mail has its own sign-in on the mail server (webmail-service@ the mail domain), separate from the
        // system's notification emails; each falls back to the shared spring.mail settings when not set.
        @Value("${webmail.smtp-host:${spring.mail.host:localhost}}") String host, @Value("${webmail.smtp-port:${spring.mail.port:1025}}") int port,
        @Value("${webmail.smtp-username:${spring.mail.username:}}") String user, @Value("${webmail.smtp-password:${spring.mail.password:}}") String password,
        @Value("${webmail.smtp-tls:true}") boolean tls, @Value("${webmail.smtp-ssl:false}") boolean ssl, MailAlerts alerts) {
        this.jdbc=jdbc; this.mail=mail; this.sender=new JavaMailSenderImpl(); this.alerts=alerts;
        this.transactions=new TransactionTemplate(transactionManager);
        sender.setHost(host); sender.setPort(port); sender.setUsername(user); sender.setPassword(password);
        Properties p=sender.getJavaMailProperties();
        p.setProperty("mail.smtp.auth",String.valueOf(!user.isBlank()));
        p.setProperty("mail.smtp.starttls.enable",String.valueOf(tls && !ssl));
        p.setProperty("mail.smtp.starttls.required",String.valueOf(tls && !ssl));
        p.setProperty("mail.smtp.ssl.enable",String.valueOf(ssl));
        p.setProperty("mail.smtp.ssl.checkserveridentity","true");
        p.setProperty("mail.smtp.connectiontimeout","10000"); p.setProperty("mail.smtp.timeout","15000"); p.setProperty("mail.smtp.writetimeout","15000");
    }
    record Pending(UUID id, String ownerId, String sender, String recipients, String cc, String subject, String body, int attempts) {}
    record Attachment(String filename, String contentType, byte[] data) {}
    @Scheduled(fixedDelay=5000,initialDelay=15000)
    @SchedulerLock(name="webmail.deliver",lockAtMostFor="15m")
    public void deliver() {
        // Mail between colleagues is always delivered inside the app. Only outside addresses wait until delivery is
        // switched on (a company domain and its mail server); until then those messages stay in the Outbox.
        boolean outside=mail.deliveryEnabled();
        List<Pending> due=jdbc.sql("""
            SELECT m.id,m.owner_id,m.sender,m.recipients,m.cc,m.subject,m.body,m.attempts FROM mail.messages m
            WHERE m.status='QUEUED' AND m.next_attempt_at<=now()
              AND (:outside OR EXISTS(SELECT 1 FROM mail.delivery_recipients r JOIN mail.mailboxes b ON b.email=r.recipient
                                      WHERE r.message_id=m.id AND NOT r.delivered))
            ORDER BY m.created_at LIMIT 20
            """).param("outside",outside).query(Pending.class).list();
        for (Pending p:due) {
            try {
                List<String> recipients=jdbc.sql("""
                    SELECT r.recipient FROM mail.delivery_recipients r WHERE r.message_id=:id AND NOT r.delivered
                      AND (:outside OR EXISTS(SELECT 1 FROM mail.mailboxes b WHERE b.email=r.recipient))
                    ORDER BY r.recipient LIMIT 10
                    """).param("id",p.id()).param("outside",outside).query(String.class).list();
                for(String recipient:recipients) {
                    transactions.executeWithoutResult(tx -> {
                        String state=jdbc.sql("SELECT status FROM mail.messages WHERE id=:id FOR UPDATE").param("id",p.id()).query(String.class).single();
                        if(!"QUEUED".equals(state)) return;
                        boolean already=jdbc.sql("SELECT delivered FROM mail.delivery_recipients WHERE message_id=:id AND recipient=:r")
                            .param("id",p.id()).param("r",recipient).query(Boolean.class).single();
                        if(already) return;
                        Optional<String> local=jdbc.sql("SELECT user_id FROM mail.mailboxes WHERE email=:e").param("e",recipient).query(String.class).optional();
                        if(local.isPresent()) deliverLocal(p,local.get());
                        else if(recipient.endsWith("@"+mail.configuredDomain())) throw new IllegalStateException("Local mailbox is unavailable");
                        else {
                            try { sendExternal(p,recipient); }
                            catch(Exception e) { throw new IllegalStateException("SMTP delivery not confirmed",e); }
                        }
                        jdbc.sql("UPDATE mail.delivery_recipients SET delivered=true WHERE message_id=:id AND recipient=:r")
                            .param("id",p.id()).param("r",recipient).update();
                    });
                }
                jdbc.sql("""
                    UPDATE mail.messages SET status='SENT',folder='SENT',sent_at=now(),last_error=null WHERE id=:id AND status='QUEUED'
                    AND NOT EXISTS(SELECT 1 FROM mail.delivery_recipients WHERE message_id=:id AND NOT delivered)
                    """).param("id",p.id()).update();
            } catch(Exception e) {
                // Never persist provider errors: they may contain credentials or private SMTP conversation data.
                jdbc.sql("""
                    UPDATE mail.messages SET attempts=attempts+1,status=CASE WHEN attempts+1>=8 THEN 'FAILED' ELSE 'QUEUED' END,
                    last_error='Delivery was not confirmed. Check the mail server configuration or retry later.',
                    next_attempt_at=now()+make_interval(secs=>LEAST(3600,60*(attempts+1)*(attempts+1))) WHERE id=:id
                    """).param("id",p.id()).update();
            }
        }
    }
    private void deliverLocal(Pending p,String owner) {
        UUID id=UUID.randomUUID();
        int inserted=jdbc.sql("""
            INSERT INTO mail.messages(id,owner_id,folder,sender,recipients,cc,subject,body,status,source_key)
            VALUES(:id,:u,'INBOX',:sender,:to,:cc,:s,:b,'RECEIVED',:key) ON CONFLICT(owner_id,source_key) DO NOTHING
            """).param("id",id).param("u",owner).param("sender",p.sender()).param("to",p.recipients()).param("cc",p.cc())
            .param("s",p.subject()).param("b",p.body()).param("key","local:"+p.id()).update();
        if(inserted>0) jdbc.sql("INSERT INTO mail.attachments(id,message_id,filename,content_type,data) SELECT gen_random_uuid(),:new,filename,content_type,data FROM mail.attachments WHERE message_id=:old")
            .param("new",id).param("old",p.id()).update();
        if(inserted>0) alerts.arrived(owner);
    }
    private void sendExternal(Pending p,String recipient) throws Exception {
        MimeMessage message=sender.createMimeMessage();
        var files=jdbc.sql("SELECT filename,content_type,data FROM mail.attachments WHERE message_id=:id").param("id",p.id()).query(Attachment.class).list();
        MimeMessageHelper helper=new MimeMessageHelper(message,!files.isEmpty(),"UTF-8");
        helper.setFrom(p.sender());
        if(!p.recipients().isBlank()) helper.setTo(InternetAddress.parse(p.recipients(),true));
        if(!p.cc().isBlank()) helper.setCc(InternetAddress.parse(p.cc(),true));
        if(p.recipients().isBlank() && p.cc().isBlank()) message.setHeader("To","undisclosed-recipients:;");
        helper.setSubject(p.subject()); helper.setText(p.body(),false);
        for(Attachment f:files) helper.addAttachment(f.filename(),new ByteArrayResource(f.data()),f.contentType());
        message.setSentDate(new Date()); message.saveChanges();
        message.setHeader("Message-ID","<"+p.id()+"@"+mail.configuredDomain()+">");
        // SMTP envelope differs from the visible headers; Bcc addresses are never added to the message.
        try(Transport transport=sender.getSession().getTransport("smtp")) {
            transport.connect(sender.getHost(),sender.getPort(),sender.getUsername(),sender.getPassword());
            transport.sendMessage(message,new Address[]{new InternetAddress(recipient)});
        }
    }
}
