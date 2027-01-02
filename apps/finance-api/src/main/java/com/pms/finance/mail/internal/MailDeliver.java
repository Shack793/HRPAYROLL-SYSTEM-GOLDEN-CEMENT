package com.pms.finance.mail.internal;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import com.pms.finance.platform.m365.M365Graph;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.platform.m365.M365Mailboxes;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.staff.StaffApi;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.parser.Parser;
import org.jsoup.safety.Safelist;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Other company apps (HR first) put a message straight into colleagues' My MailBox inboxes, with no SMTP and no
 * outside inbox. Reached only inside the server (nginx doesn't route it) and only with the shared delivery key.
 * Each recipient is a member of staff by sign-in id or e-mail; their mailbox is opened if they never used it.
 */
@RestController
class MailDeliver {

    record Attachment(String filename, String content) { }

    record Request(List<String> to, String fromName, String subject, String html, String text, List<Attachment> attachments, String key) { }

    record Result(List<String> delivered, List<String> unknown) { }

    private static final int MAX_RECIPIENTS = 200;
    private static final int MAX_BODY = 1_000_000;
    private static final int MAX_FILE = 10 * 1024 * 1024;

    private final JdbcClient jdbc;
    private final MailInboundStore store;
    private final WebmailService mail;
    private final StaffApi staff;
    private final String key;
    private final String senderLocal;
    private final M365Mail m365;
    private final M365Mailboxes companyMailboxes;

    MailDeliver(JdbcClient jdbc, MailInboundStore store, WebmailService mail, StaffApi staff,
                @Value("${webmail.deliver-key:}") String key, @Value("${webmail.deliver-sender:hr}") String senderLocal,
                M365Mail m365, M365Mailboxes companyMailboxes) {
        this.jdbc = jdbc;
        this.store = store;
        this.mail = mail;
        this.staff = staff;
        this.key = key;
        this.senderLocal = senderLocal;
        this.m365 = m365;
        this.companyMailboxes = companyMailboxes;
    }

    @PostMapping("/api/v1/public/mail/deliver")
    Result deliver(@RequestHeader(value = "X-Mail-Deliver-Key", required = false) String supplied, @RequestBody Request r) {
        String given = Objects.toString(supplied, "");
        if (key.length() < 32 || given.length() > 1024
                || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(UNAUTHORIZED, "Mail delivery authentication failed.");
        }
        List<String> to = r.to() == null ? List.of() : r.to().stream().filter(Objects::nonNull).map(String::trim)
                .filter(s -> !s.isEmpty()).distinct().toList();
        if (to.isEmpty() || to.size() > MAX_RECIPIENTS) {
            throw MailPolicy.bad("Give between 1 and " + MAX_RECIPIENTS + " recipients.");
        }
        String subject = Objects.toString(r.subject(), "").replaceAll("[\\r\\n]+", " ").strip();
        if (subject.isEmpty() || subject.length() > 300) {
            throw MailPolicy.bad("Give a subject of up to 300 characters.");
        }
        String body = r.text() != null && !r.text().isBlank() ? r.text() : text(Objects.toString(r.html(), ""));
        if (body.length() > MAX_BODY) {
            throw MailPolicy.bad("The message is too long.");
        }
        List<MailInboundStore.File> files = new ArrayList<>();
        for (Attachment a : r.attachments() == null ? List.<Attachment>of() : r.attachments()) {
            byte[] data;
            try {
                data = Base64.getMimeDecoder().decode(Objects.toString(a.content(), ""));
            } catch (IllegalArgumentException e) {
                throw MailPolicy.bad("An attachment isn't valid base64.");
            }
            if (data.length > MAX_FILE) {
                throw MailPolicy.bad("Each attachment can be up to 10 MB.");
            }
            String name = Objects.toString(a.filename(), "attachment").replaceAll("[\\\\/\\r\\n\"]", "_").strip();
            files.add(new MailInboundStore.File(name.isEmpty() ? "attachment" : name.substring(0, Math.min(name.length(), 180)), data));
        }

        Map<String, String> mailboxes = new LinkedHashMap<>();
        Map<String, String> in365 = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        for (String who : to) {
            StaffApi.Member m = staff.colleague(who).orElse(null);
            if (m == null) {
                unknown.add(who);
                continue;
            }
            Optional<String> office = office365(m);
            if (office.isPresent()) {
                in365.put(who, office.get());
            } else {
                mailboxes.put(who, mailbox(m));
            }
        }
        String source365 = r.key() == null || r.key().isBlank() ? UUID.randomUUID().toString() : r.key().strip();
        if (!in365.isEmpty()) {
            send365(in365, subject, r.html(), body, files, source365);
        }
        if (!mailboxes.isEmpty()) {
            String fromName = Objects.toString(r.fromName(), "").replaceAll("[\\r\\n<>\"]", " ").strip();
            String sender = (fromName.isEmpty() ? "Golden Cement HR" : fromName) + " <" + senderLocal + "@" + mail.configuredDomain() + ">";
            List<String> envelope = List.copyOf(new java.util.LinkedHashSet<>(mailboxes.values()));
            String source = r.key() == null || r.key().isBlank() ? UUID.randomUUID().toString() : r.key().strip();
            store.receive("deliver:" + senderLocal + ":" + source, sender, String.join(", ", envelope), "", subject, body, envelope, files, false);
        }
        List<String> delivered = new ArrayList<>(mailboxes.keySet());
        delivered.addAll(in365.keySet());
        return new Result(delivered, unknown);
    }

    /** Their Microsoft 365 address, when 365 is connected and their mailbox is open to the PMS. */
    private Optional<String> office365(StaffApi.Member m) {
        if (!m365.enabled() || m.email() == null) {
            return Optional.empty();
        }
        String email = m.email().trim().toLowerCase(java.util.Locale.ROOT);
        try {
            return email.endsWith("@" + m365.domain()) && m365.opens(email) ? Optional.of(email) : Optional.empty();
        } catch (M365Graph.GraphException e) {
            return Optional.empty();
        }
    }

    /**
     * Staff in Microsoft 365 get it in their own 365 mailbox, from the HR shared mailbox, so it shows in My MailBox and
     * in Outlook alike. One message per delivery key: the same key again sends nothing.
     */
    private void send365(Map<String, String> people, String subject, String html, String text, List<MailInboundStore.File> files, String source) {
        List<String> fresh = new ArrayList<>();
        for (String email : new java.util.LinkedHashSet<>(people.values())) {
            if (jdbc.sql("INSERT INTO mail.inbound_receipts(source_key) VALUES(:k) ON CONFLICT DO NOTHING")
                    .param("k", "deliver365:" + senderLocal + ":" + source + ":" + email).update() == 1) {
                fresh.add(email);
            }
        }
        if (fresh.isEmpty()) {
            return;
        }
        String content = html != null && !html.isBlank() ? html : M365Webmail.textHtml(text);
        List<M365Mail.File> attached = files.stream()
                .map(f -> new M365Mail.File(f.filename(), "application/octet-stream", f.data(), null)).toList();
        String hr = companyMailboxes.hr().address();
        try {
            if (fresh.size() == 1) {
                m365.send(new M365Mail.Outgoing(hr, fresh, List.of(), null, subject, content, attached, Map.of()));
            } else {
                m365.send(new M365Mail.Outgoing(hr, List.of(hr), fresh, null, subject, content, attached, Map.of()));
            }
        } catch (M365Graph.GraphException e) {
            for (String email : fresh) {
                jdbc.sql("DELETE FROM mail.inbound_receipts WHERE source_key = :k")
                        .param("k", "deliver365:" + senderLocal + ":" + source + ":" + email).update();
            }
            throw new ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Microsoft 365 didn't take the message; try again: " + e.getMessage());
        }
    }

    /** Their My MailBox address, opening the mailbox the same way their first visit would. */
    private String mailbox(StaffApi.Member m) {
        CurrentUser who = new CurrentUser(m.id(), m.username(), m.name(), null, Set.of(), Set.of(), Set.of(), null, "finance-api", "0", false);
        jdbc.sql("INSERT INTO mail.mailboxes(user_id,email,display_name) VALUES(:u,:e,:n) ON CONFLICT DO NOTHING")
                .param("u", m.id()).param("e", MailPolicy.automaticAddress(who, mail.configuredDomain()))
                .param("n", m.name() == null || m.name().isBlank() ? m.username() : m.name()).update();
        return jdbc.sql("SELECT email FROM mail.mailboxes WHERE user_id=:u").param("u", m.id()).query(String.class).single();
    }

    /** An HTML e-mail as readable plain text: My MailBox shows messages as text. */
    static String text(String html) {
        if (html.isBlank()) {
            return "";
        }
        Document d = Jsoup.parse(html);
        d.outputSettings(new Document.OutputSettings().prettyPrint(false));
        d.select("script, style, head, title").remove();
        d.select("a[href]").forEach(a -> {
            String href = a.attr("href");
            if (href.startsWith("http") && !a.text().strip().equals(href)) {
                a.append(" (" + href + ")");
            }
        });
        d.select("br").after("\\n");
        d.select("li").prepend("\\n• ");
        d.select("p, div, tr, table, h1, h2, h3, h4, h5, h6, ul, ol, blockquote").after("\\n\\n");
        d.select("td, th").after(" ");
        String marked = d.body().html().replace("\\n", "\n");
        String plain = Parser.unescapeEntities(Jsoup.clean(marked, "", Safelist.none(),
                new Document.OutputSettings().prettyPrint(false)), false);
        return plain.replace('\u00a0', ' ').replaceAll("[ \\t]+", " ").replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n").strip();
    }
}
