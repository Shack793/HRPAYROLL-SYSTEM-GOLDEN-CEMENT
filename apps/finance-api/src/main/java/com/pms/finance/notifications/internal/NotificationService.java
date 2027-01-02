package com.pms.finance.notifications.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import com.pms.finance.platform.m365.M365Graph;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.platform.m365.M365Mailboxes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Locale;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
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
    private static final byte[] LOGO = logo();

    private final JdbcClient jdbc;
    private final SettingsService settings;
    private final ObjectProvider<JavaMailSender> mail;
    private final SmsGateway sms;
    private final EmailRenderer renderer;
    private final DocumentsApi documents;
    private final String fromAddress;
    private final List<String> onlyTo;
    private final boolean holdTestAddresses;
    private final M365Mail m365;
    private final M365Mailboxes mailboxes;
    private final boolean smtpFallback;
    private final BounceDesk bounces;

    public NotificationService(JdbcClient jdbc, SettingsService settings, ObjectProvider<JavaMailSender> mail, SmsGateway sms,
                               EmailRenderer renderer, DocumentsApi documents,
                               @Value("${finance.mail.from:}") String fromAddress,
                               @Value("${finance.mail.only-to:}") String onlyTo,
                               @Value("${finance.mail.hold-test-addresses:false}") boolean holdTestAddresses,
                               M365Mail m365, M365Mailboxes mailboxes,
                               @Value("${finance.mail.m365-smtp-fallback:true}") boolean smtpFallback, BounceDesk bounces) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.mail = mail;
        this.sms = sms;
        this.renderer = renderer;
        this.documents = documents;
        this.fromAddress = fromAddress == null ? "" : fromAddress.trim();
        this.onlyTo = Arrays.stream((onlyTo == null ? "" : onlyTo).split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
        this.holdTestAddresses = holdTestAddresses;
        this.m365 = m365;
        this.mailboxes = mailboxes;
        this.smtpFallback = smtpFallback;
        this.bounces = bounces;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void queue(Message m) {
        if (m.recipient() == null || m.recipient().isBlank()) {
            return;
        }
        String html = null;
        if ("EMAIL".equals(m.channel())) {
            try {
                html = renderer.notice(m.subject(), m.body(), m.relatedType()).html();
            } catch (RuntimeException e) {
                log.warn("E-mail design not applied to \"{}\": {}", m.subject(), e.getMessage());
            }
        }
        insert(m.channel(), m.recipient(), m.subject(), m.body(), html, null, m.relatedType(), m.relatedId(), m.dedupeKey(), 0);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void queue(Email e) {
        if (e.to() == null || e.to().isBlank()) {
            return;
        }
        EmailRenderer.Rendered r;
        try {
            r = renderer.render(e.template(), e.subject(), e.model());
        } catch (RuntimeException ex) {
            // A design problem never stops the work that sent the e-mail: the message still goes, as plain text.
            log.warn("E-mail template {} failed for \"{}\": {}", e.template(), e.subject(), ex.getMessage());
            Object text = e.model().get("text");
            r = new EmailRenderer.Rendered(null, text instanceof String t ? t : e.subject());
        }
        // A stored document (an invoice PDF) is made just after the work that sends it: give it a moment.
        int delay = e.attachments().stream().anyMatch(a -> a.docType() != null) ? 40 : 0;
        UUID id = insert("EMAIL", e.to(), e.subject(), r.text(), r.html(), e.template(), e.relatedType(), e.relatedId(), e.dedupeKey(), delay);
        if (id == null) {
            return;
        }
        int position = 0;
        for (Attachment a : e.attachments()) {
            jdbc.sql("""
                    INSERT INTO notifications.outbox_files (id, outbox_id, position, filename, content_type, doc_type, subject_id, content)
                    VALUES (:id, :o, :p, :f, :ct, :dt, :s, :c)
                    """).param("id", Ids.newId()).param("o", id).param("p", position++).param("f", a.filename())
                    .param("ct", a.contentType() == null ? "application/pdf" : a.contentType()).param("dt", a.docType())
                    .param("s", a.subjectId()).param("c", a.content()).update();
        }
    }

    /** Returns the new row's id, or null when this dedupe key was already queued. */
    private UUID insert(String channel, String to, String subject, String body, String html, String template, String relatedType,
                        UUID relatedId, String dedupeKey, int delaySeconds) {
        UUID id = Ids.newId();
        int rows = jdbc.sql("""
                INSERT INTO notifications.outbox (id, channel, recipient, subject, body, html, template, related_type, related_id,
                                                  dedupe_key, status, next_attempt_at)
                VALUES (:id, :ch, :to, :subject, :body, :html, :template, :type, :rid, :dedupe, 'PENDING',
                        now() + make_interval(secs => :delay))
                ON CONFLICT (dedupe_key) DO NOTHING
                """).param("id", id).param("ch", channel).param("to", to.trim()).param("subject", subject)
                .param("body", body == null ? "" : body).param("html", html).param("template", template).param("type", relatedType)
                .param("rid", relatedId).param("dedupe", dedupeKey).param("delay", delaySeconds).update();
        return rows == 1 ? id : null;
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
                SELECT id, channel, recipient, subject, body, html, related_type, template, attempts FROM notifications.outbox
                WHERE status = 'PENDING' AND next_attempt_at <= now() AND channel IN (:channels)
                ORDER BY created_at LIMIT 25 FOR UPDATE SKIP LOCKED
                """).param("channels", channels(email, text)).query(Pending.class).list();
        for (Pending p : due) {
            try {
                if ("EMAIL".equals(p.channel())) {
                    if (holdTestAddresses && reserved(p.recipient())) {
                        jdbc.sql("UPDATE notifications.outbox SET status = 'HELD', last_error = :e WHERE id = :id")
                                .param("e", "Test address: its domain can't receive e-mail").param("id", p.id()).update();
                        continue;
                    }
                    if (!allowed(p.recipient())) {
                        jdbc.sql("UPDATE notifications.outbox SET status = 'HELD', last_error = :e WHERE id = :id")
                                .param("e", "Test site: only " + String.join(", ", onlyTo) + " receive e-mail").param("id", p.id()).update();
                        continue;
                    }
                    Optional<String> bounced = bounced(p.recipient());
                    if (bounced.isPresent()) {
                        jdbc.sql("UPDATE notifications.outbox SET status = 'HELD', last_error = :e WHERE id = :id")
                                .param("e", bounced.get()).param("id", p.id()).update();
                        continue;
                    }
                    String via = sendEmail(p);
                    jdbc.sql("UPDATE notifications.outbox SET status = 'SENT', sent_at = now(), attempts = attempts + 1, last_error = NULL, sent_via = :v WHERE id = :id")
                            .param("v", via).param("id", p.id()).update();
                    continue;
                } else {
                    sms.send(p.recipient(), p.body(), settings.text(SettingKey.NOTIFY_SMS_SENDER_ID));
                }
                jdbc.sql("UPDATE notifications.outbox SET status = 'SENT', sent_at = now(), attempts = attempts + 1, last_error = NULL WHERE id = :id")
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

    /**
     * Addresses that can never receive mail: no "@", or a domain reserved for examples and testing (RFC 2606 and 6761), which
     * demo and test data use. Sending to them only bounces, and bounces count against the mail server with Gmail and others,
     * so a site that sends real mail (finance.mail.hold-test-addresses) holds them. A development inbox (Mailpit) takes them all.
     */
    static boolean reserved(String recipient) {
        String to = recipient == null ? "" : recipient.trim().toLowerCase(Locale.ROOT);
        int at = to.lastIndexOf('@');
        if (at < 1 || at == to.length() - 1) {
            return true;
        }
        String domain = to.substring(at + 1);
        return List.of("example.com", "example.net", "example.org").contains(domain)
                || List.of("example", "test", "invalid", "localhost", "local").stream()
                        .anyMatch(tld -> domain.equals(tld) || domain.endsWith("." + tld));
    }

    /** On a test site (finance.mail.only-to), only the listed addresses or domains get e-mail; the rest are held. */
    boolean allowed(String recipient) {
        if (onlyTo.isEmpty()) {
            return true;
        }
        String to = recipient.trim().toLowerCase(Locale.ROOT);
        String domain = to.substring(to.indexOf('@') + 1);
        return onlyTo.stream().anyMatch(o -> o.contains("@") && !o.startsWith("@") ? o.equals(to)
                : domain.equals(o.replaceFirst("^@", "")) || domain.endsWith("." + o.replaceFirst("^@", "")));
    }

    /** A unique Message-ID on the sender address's domain. */
    static String messageId(String from) {
        String f = from == null ? "" : from.trim().toLowerCase(Locale.ROOT);
        int at = f.lastIndexOf('@');
        String domain = at > 0 && at < f.length() - 1 ? f.substring(at + 1) : "localhost";
        return "<" + java.util.UUID.randomUUID() + "@" + domain + ">";
    }

    private static List<String> channels(boolean email, boolean text) {
        return email && text ? List.of("EMAIL", "SMS") : email ? List.of("EMAIL") : List.of("SMS");
    }

    /**
     * An address that bounced for good ("no such mailbox") and hasn't been cleared: sending again only hurts the
     * company's standing with other mail servers.
     */
    Optional<String> bounced(String recipient) {
        return jdbc.sql("""
                SELECT 'This address bounced on ' || to_char(bounced_at AT TIME ZONE 'UTC', 'DD Mon YYYY') || ': ' || reason
                FROM notifications.bounced_addresses WHERE address = :a AND cleared_at IS NULL
                """).param("a", recipient.trim().toLowerCase(Locale.ROOT)).query(String.class).optional();
    }

    /**
     * Sends one e-mail and says how it went out. With Microsoft 365 connected it goes from the company mailbox that
     * suits it (Accounts, Sales or PMS notices), so replies reach the right team; if 365 refuses or stays down for three
     * tries, the SMTP server sends it instead, so an invoice never waits on a setup problem.
     */
    private String sendEmail(Pending p) {
        if (m365.enabled()) {
            String from = mailboxes.senderFor(p.recipient(), p.relatedType(), p.template(), m365.domain());
            try {
                sendThrough365(p, from);
                return "m365:" + from;
            } catch (M365Graph.GraphException e) {
                if (!smtpFallback || (e.retryable() && p.attempts() < 2)) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
                log.warn("Microsoft 365 couldn't send \"{}\" from {} ({}); sending through SMTP", p.subject(), from, e.getMessage());
                sendSmtp(p);
                return "smtp (365: " + e.getMessage() + ")";
            }
        }
        sendSmtp(p);
        return "smtp";
    }

    private void sendThrough365(Pending p, String from) {
        String html = p.html();
        if (html == null) {
            try {
                html = renderer.notice(p.subject(), p.body(), p.relatedType()).html();
            } catch (RuntimeException e) {
                html = "<pre style=\"white-space:pre-wrap;font-family:Arial,sans-serif\">"
                        + org.jsoup.nodes.Entities.escape(p.body() == null ? "" : p.body()) + "</pre>";
            }
        }
        List<M365Mail.File> files = new ArrayList<>();
        if (LOGO != null && html.contains("cid:logo")) {
            files.add(new M365Mail.File("logo.png", "image/png", LOGO, "logo"));
        }
        for (FileRow f : files(p.id())) {
            byte[] bytes = f.content() != null ? f.content() : stored(f, p.attempts());
            if (bytes != null) {
                files.add(new M365Mail.File(f.filename(), f.contentType(), bytes, null));
            }
        }
        m365.send(new M365Mail.Outgoing(from, List.of(p.recipient()), List.of(), null,
                p.subject() == null ? settings.text(SettingKey.COMPANY_NAME) : p.subject(), html, files,
                Map.of("X-PMS-Outbox", p.id().toString())));
    }

    private List<FileRow> files(UUID outboxId) {
        return jdbc.sql("""
                SELECT filename, content_type, doc_type, subject_id, content FROM notifications.outbox_files
                WHERE outbox_id = :id ORDER BY position
                """).param("id", outboxId).query(FileRow.class).list();
    }

    private void sendSmtp(Pending p) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            throw new IllegalStateException("No mail server is configured");
        }
        List<FileRow> files = files(p.id());
        String html = p.html();
        if (html == null) {
            try {
                html = renderer.notice(p.subject(), p.body(), p.relatedType()).html();
            } catch (RuntimeException e) {
                log.debug("Sending \"{}\" as plain text: {}", p.subject(), e.getMessage());
            }
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            boolean multipart = html != null || !files.isEmpty();
            MimeMessageHelper helper = multipart
                    ? new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8")
                    : new MimeMessageHelper(message, "UTF-8");
            String company = settings.text(SettingKey.COMPANY_NAME);
            String replyTo = settings.text(SettingKey.COMPANY_EMAIL);
            String from = !fromAddress.isEmpty() ? fromAddress : replyTo == null || replyTo.isBlank() ? "finance@localhost" : replyTo.trim();
            helper.setFrom(new InternetAddress(from, company == null || company.isBlank() ? null : company, "UTF-8"));
            // Replies go to the company e-mail, unless it's a placeholder that can't receive: Gmail and others count a
            // reply address on a fake domain against the message.
            if (replyTo != null && !replyTo.isBlank() && !replyTo.trim().equalsIgnoreCase(from) && !reserved(replyTo)) {
                helper.setReplyTo(replyTo.trim());
            }
            // Message-ID on the sender's own domain, not the container's name (Spring keeps one set here): a mismatch
            // is one of the things spam filters score.
            message.setHeader("Message-ID", messageId(from));
            message.setHeader("X-PMS-Outbox", p.id().toString());
            helper.setTo(p.recipient());
            helper.setSubject(p.subject() == null ? company : p.subject());
            if (html != null) {
                helper.setText(p.body(), html);
                if (LOGO != null && html.contains("cid:logo")) {
                    helper.addInline("logo", new ByteArrayResource(LOGO), "image/png");
                }
            } else {
                helper.setText(p.body(), false);
            }
            for (FileRow f : files) {
                byte[] bytes = f.content() != null ? f.content() : stored(f, p.attempts());
                if (bytes != null) {
                    helper.addAttachment(f.filename(), new ByteArrayResource(bytes), f.contentType());
                }
            }
            sender.send(message);
        } catch (jakarta.mail.MessagingException | UnsupportedEncodingException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /**
     * A stored document's latest version. Not there yet means try again later; after about an hour of tries (five) the
     * e-mail goes without it rather than not at all: the words still say what's owed and the portal has the document.
     */
    private byte[] stored(FileRow f, int attempts) {
        Optional<DocumentsApi.StoredDocument> doc = documents.latest(f.docType(), f.subjectId());
        if (doc.isEmpty()) {
            if (attempts >= 5) {
                log.warn("{} still isn't stored; sending the e-mail without it", f.filename());
                return null;
            }
            throw new IllegalStateException(f.filename() + " isn't ready yet");
        }
        return documents.content(doc.get().id());
    }

    private static byte[] logo() {
        try (InputStream in = new ClassPathResource("brand/email-logo.png").getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    /** The e-mail and text log: newest first, searchable by recipient or subject, by kind, channel and state. */
    public PageResult<OutboxItem> outbox(String status, String q, String type, String channel, Integer page, Integer size) {
        String where = """
                WHERE (CAST(:s AS text) IS NULL OR status = :s)
                  AND (CAST(:ch AS text) IS NULL OR channel = :ch)
                  AND (CAST(:t AS text) IS NULL OR related_type = :t OR template = :t)
                  AND (CAST(:q AS text) IS NULL OR recipient ILIKE :q OR subject ILIKE :q OR body ILIKE :q)
                """;
        String like = q == null || q.isBlank() ? null : "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        long total = jdbc.sql("SELECT count(*) FROM notifications.outbox " + where)
                .param("s", status).param("ch", channel).param("t", type).param("q", like).query(Long.class).single();
        List<OutboxItem> items = jdbc.sql("""
                SELECT id, channel, recipient, subject, body, related_type, related_id, status, attempts, last_error,
                       created_at, sent_at, template, sent_via, bounced_at, html IS NOT NULL AS has_html FROM notifications.outbox
                """ + where + """
                ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                """).param("s", status).param("ch", channel).param("t", type).param("q", like)
                .param("limit", PageResult.limit(size)).param("offset", PageResult.offset(page, size))
                .query(OutboxItem.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    /** How many of each state, for the log's filter chips. */
    public Map<String, Long> outboxCounts() {
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        for (String s : List.of("PENDING", "SENT", "FAILED", "HELD", "BOUNCED")) {
            counts.put(s, 0L);
        }
        jdbc.sql("SELECT status, count(*) AS n FROM notifications.outbox WHERE created_at > now() - interval '90 days' GROUP BY status")
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getLong(2))).list()
                .forEach(e -> counts.put(e.getKey(), e.getValue()));
        return counts;
    }

    /**
     * Send it again. A bounced address is allowed again too (Try again means someone checked it), so a corrected or
     * mistakenly bounced address gets its e-mail.
     */
    @Transactional
    public void retry(UUID id, String by) {
        Optional<String> to = jdbc.sql("""
                UPDATE notifications.outbox SET status = 'PENDING', next_attempt_at = now(), attempts = 0, bounced_at = NULL
                WHERE id = :id AND status IN ('FAILED', 'HELD', 'BOUNCED') RETURNING recipient
                """).param("id", id).query(String.class).optional();
        to.ifPresent(r -> bounces.clear(r, by));
    }

    @Override
    public String bounceReport(String mailbox, String reportId, byte[] mime) {
        return bounces.apply(mailbox, reportId, mime);
    }

    /** The designed HTML of one e-mail, for looking at it in Settings. */
    public Optional<String> html(UUID id) {
        return jdbc.sql("SELECT html FROM notifications.outbox WHERE id = :id AND channel = 'EMAIL'").param("id", id)
                .query(String.class).optional();
    }

    record Pending(UUID id, String channel, String recipient, String subject, String body, String html, String relatedType,
                   String template, int attempts) {
    }

    record FileRow(String filename, String contentType, String docType, UUID subjectId, byte[] content) {
    }

    public record OutboxItem(UUID id, String channel, String recipient, String subject, String body, String relatedType,
                             UUID relatedId, String status, int attempts, String lastError, OffsetDateTime createdAt,
                             OffsetDateTime sentAt, String template, String sentVia, OffsetDateTime bouncedAt, boolean hasHtml) {
    }
}
