package com.pms.finance.mail.internal;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.pms.finance.platform.m365.M365Graph.GraphException;
import com.pms.finance.platform.m365.M365Mail;
import com.pms.finance.platform.m365.M365Mailboxes;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.staff.StaffApi;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * My MailBox for staff whose mailbox is in Microsoft 365: the same screens as the built-in mailbox, read live from 365
 * (nothing is copied), so what they do in Outlook shows here and the other way round. Staff also open the company's
 * shared mailboxes (Accounts, Sales, HR) that their role works in.
 */
@Service
class M365Webmail {

    static final String ME = "me";

    private final M365Mail mail;
    private final M365Mailboxes shared;
    private final StaffApi staff;
    private final JdbcClient jdbc;
    private final WebmailService builtIn;

    M365Webmail(M365Mail mail, M365Mailboxes shared, StaffApi staff, JdbcClient jdbc, WebmailService builtIn) {
        this.mail = mail;
        this.shared = shared;
        this.staff = staff;
        this.jdbc = jdbc;
        this.builtIn = builtIn;
    }

    record Item(String id, String folder, String sender, String recipients, String cc, String bcc, String subject, String body,
            boolean isRead, boolean starred, String status, int attempts, String lastError, OffsetDateTime createdAt,
            OffsetDateTime sentAt, boolean hasAttachments) {
    }

    record FileInfo(String id, String filename, String contentType, long size) {
    }

    record Detail(Item message, List<FileInfo> attachments, String html) {
    }

    /** A mailbox the person can switch to: their own, or a shared one. */
    record Choice(String key, String email, String name, boolean shared) {
    }

    /** The current person's own 365 address, when 365 is on and their mailbox is open to the PMS. */
    Optional<String> own(CurrentUser user) {
        if (!mail.enabled() || user.email() == null) {
            return Optional.empty();
        }
        String email = user.email().trim().toLowerCase(Locale.ROOT);
        if (!email.endsWith("@" + mail.domain())) {
            return Optional.empty();
        }
        try {
            return mail.opens(email) ? Optional.of(email) : Optional.empty();
        } catch (GraphException e) {
            return Optional.empty();
        }
    }

    /** Whether a request for this mailbox key is served from 365. */
    boolean serves(String key) {
        CurrentUser user = CurrentUserProvider.current();
        MailPolicy.staff(user);
        return ME.equals(normal(key)) ? own(user).isPresent() : mail.enabled();
    }

    /** The mailboxes this person may open: their own (365 or built-in) and the shared ones of their role. */
    List<Choice> choices() {
        CurrentUser user = CurrentUserProvider.current();
        List<Choice> list = new ArrayList<>();
        Optional<String> own = own(user);
        list.add(new Choice(ME, own.orElse(""), user.label(), false));
        if (mail.enabled()) {
            for (M365Mailboxes.Shared s : shared.shared()) {
                if (s.roles().stream().anyMatch(user::hasRole) && opensQuietly(s.address())) {
                    list.add(new Choice(s.key(), s.address(), s.name(), true));
                }
            }
        }
        return list;
    }

    private boolean opensQuietly(String address) {
        try {
            return mail.opens(address);
        } catch (GraphException e) {
            return false;
        }
    }

    /** The address behind a mailbox key, after checking the person may open it. */
    String address(String key) {
        CurrentUser user = CurrentUserProvider.current();
        MailPolicy.staff(user);
        String k = normal(key);
        if (ME.equals(k)) {
            return own(user).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Your mailbox isn't in Microsoft 365."));
        }
        M365Mailboxes.Shared box = shared.shared().stream().filter(s -> s.key().equals(k)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "No such mailbox."));
        if (box.roles().stream().noneMatch(user::hasRole)) {
            throw new ResponseStatusException(FORBIDDEN, "The " + box.name() + " mailbox is for its team.");
        }
        return box.address();
    }

    static String normal(String key) {
        return key == null || key.isBlank() ? ME : key.trim().toLowerCase(Locale.ROOT);
    }

    Map<String, Object> summary(String key) {
        String box = address(key);
        Map<String, M365Mail.Count> counts = call(() -> mail.counts(box));
        Map<String, Long> folders = new LinkedHashMap<>();
        counts.forEach((k, c) -> folders.put(k, c.total()));
        CurrentUser user = CurrentUserProvider.current();
        boolean mine = ME.equals(normal(key));
        String name = mine ? user.label()
                : shared.shared().stream().filter(s -> s.address().equals(box)).map(M365Mailboxes.Shared::name).findFirst().orElse(box);
        Map<String, Object> mailbox = new LinkedHashMap<>();
        mailbox.put("userId", mine ? user.id() : normal(key));
        mailbox.put("email", box);
        mailbox.put("displayName", name);
        mailbox.put("signature", mine ? signature(user.id()) : "");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mailbox", mailbox);
        out.put("folders", folders);
        out.put("unread", counts.getOrDefault("INBOX", new M365Mail.Count(0, 0)).unread());
        out.put("deliveryEnabled", true);
        out.put("domainConfigured", true);
        out.put("provider", "M365");
        out.put("current", normal(key));
        out.put("mailboxes", choices());
        return out;
    }

    long unread(String key) {
        String box = address(key);
        return call(() -> mail.unread(box));
    }

    List<Item> list(String key, String folder, String search, int page, boolean starred) {
        if (!MailPolicy.FOLDERS.contains(folder)) {
            throw MailPolicy.bad("Unknown mail folder.");
        }
        String q = Objects.toString(search, "");
        if (q.length() > 200 || page < 0 || page > 1000) {
            throw MailPolicy.bad("Invalid search or page.");
        }
        String box = address(key);
        return call(() -> mail.list(box, folder, q, page, starred)).stream().map(s -> item(s, s.preview())).toList();
    }

    Detail detail(String key, String id) {
        String box = address(key);
        M365Mail.Message m = call(() -> mail.message(box, id));
        if (!m.summary().read()) {
            try {
                mail.markRead(box, id, true);
            } catch (GraphException ignored) {
                // Still shows; it's marked read next time.
            }
        }
        String safe = safeHtml(m.html());
        return new Detail(item(m.summary(), MailDeliver.text(m.html())), m.attachments().stream()
                .map(a -> new FileInfo(a.id(), a.name(), a.contentType(), a.size())).toList(), safe);
    }

    String draft(String key, String id, WebmailService.Draft draft) {
        String box = address(key);
        M365Mail.Draft d = draftOf(draft);
        if (id == null) {
            return call(() -> mail.createDraft(box, d, Map.of()));
        }
        call(() -> {
            mail.updateDraft(box, id, d);
            return null;
        });
        return id;
    }

    String forward(String key, String source, WebmailService.Draft draft) {
        String box = address(key);
        String id = call(() -> mail.createForward(box, source));
        call(() -> {
            mail.updateDraft(box, id, draftOf(draft));
            return null;
        });
        return id;
    }

    void send(String key, String id) {
        String box = address(key);
        call(() -> {
            mail.sendDraft(box, id);
            return null;
        });
    }

    void change(String key, String id, WebmailService.Change change) {
        String box = address(key);
        call(() -> {
            if (change.isRead() != null) {
                mail.markRead(box, id, change.isRead());
            }
            if (change.starred() != null) {
                mail.flag(box, id, change.starred());
            }
            if (change.folder() != null) {
                if (!MailPolicy.FOLDERS.contains(change.folder()) || List.of("OUTBOX", "DRAFTS", "SENT").contains(change.folder())) {
                    throw MailPolicy.bad("Choose Inbox, Archive, Spam or Trash.");
                }
                mail.move(box, id, change.folder());
            }
            return null;
        });
    }

    void delete(String key, String id) {
        String box = address(key);
        M365Mail.Message m = call(() -> mail.message(box, id));
        if (!"TRASH".equals(m.summary().folder()) && !m.summary().draft()) {
            throw MailPolicy.bad("Move the message to Trash first.");
        }
        call(() -> {
            mail.delete(box, id);
            return null;
        });
    }

    FileInfo attach(String key, String id, MultipartFile file) throws IOException {
        String box = address(key);
        List<M365Mail.Attachment> existing = call(() -> mail.attachments(box, id));
        long size = existing.stream().mapToLong(M365Mail.Attachment::size).sum();
        if (file.isEmpty() || size + file.getSize() > 10L * 1024 * 1024 || existing.size() >= 10) {
            throw MailPolicy.bad("Use at most 10 attachments totalling 10 MB.");
        }
        String filename = Objects.toString(file.getOriginalFilename(), "attachment").replaceAll("[\\\\/\\r\\n\\p{Cntrl}]", "_");
        if (filename.length() > 200) {
            filename = filename.substring(filename.length() - 200);
        }
        M365Mail.File f = new M365Mail.File(filename, "application/octet-stream", file.getBytes(), null);
        M365Mail.Attachment a = call(() -> mail.attach(box, id, f));
        return new FileInfo(a.id(), a.name(), a.contentType(), a.size());
    }

    void removeAttachment(String key, String id, String attachment) {
        String box = address(key);
        call(() -> {
            mail.removeAttachment(box, id, attachment);
            return null;
        });
    }

    WebmailService.FileData download(String key, String id, String attachment) {
        String box = address(key);
        M365Mail.Attachment info = call(() -> mail.attachmentInfo(box, id, attachment));
        byte[] data = call(() -> mail.attachment(box, id, attachment));
        return new WebmailService.FileData(info.name(), info.contentType(), data);
    }

    void preferences(WebmailService.Preferences value) {
        if (value.signature() == null || value.signature().length() > 4000) {
            throw MailPolicy.bad("Signature must be at most 4,000 characters.");
        }
        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO mail.m365_preferences(user_id, signature) VALUES (:u, :s)
                ON CONFLICT (user_id) DO UPDATE SET signature = excluded.signature
                """).param("u", user.id()).param("s", value.signature()).update();
    }

    private String signature(String userId) {
        return jdbc.sql("SELECT signature FROM mail.m365_preferences WHERE user_id = :u").param("u", userId)
                .query(String.class).optional().orElse("");
    }

    /**
     * The address book: colleagues with a company address (365 or built-in mailbox), by name. Distributors and
     * retailers aren't in it; staff can still type any address.
     */
    List<WebmailService.Mailbox> directory() {
        MailPolicy.staff(CurrentUserProvider.current());
        Map<String, WebmailService.Mailbox> people = new LinkedHashMap<>();
        String company = mail.domain();
        for (StaffApi.Member m : staff.everyone()) {
            String email = m.email() == null ? "" : m.email().trim().toLowerCase(Locale.ROOT);
            if (email.endsWith("@" + company) || email.endsWith("." + company)) {
                people.putIfAbsent(email, new WebmailService.Mailbox(m.id(), email, m.name(), ""));
            }
        }
        for (M365Mailboxes.Shared s : shared.shared()) {
            people.putIfAbsent(s.address(), new WebmailService.Mailbox(s.key(), s.address(), "Golden Cement " + s.name(), ""));
        }
        for (WebmailService.Mailbox b : builtIn.directoryRows()) {
            people.putIfAbsent(b.email(), b);
        }
        return people.values().stream().sorted(java.util.Comparator.comparing(WebmailService.Mailbox::displayName,
                String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private Item item(M365Mail.Summary s, String body) {
        String status = s.draft() ? "DRAFT" : "SENT";
        return new Item(s.id(), s.folder(), s.from() == null ? "" : s.from().display(), join(s.to()), join(s.cc()), join(s.bcc()),
                s.subject(), body, s.read(), s.flagged(), status, 0, null, s.received(), s.sent(), s.hasAttachments());
    }

    private static String join(List<M365Mail.Address> list) {
        return String.join(", ", list.stream().map(M365Mail.Address::display).toList());
    }

    private static M365Mail.Draft draftOf(WebmailService.Draft draft) {
        List<String> to = MailPolicy.addresses(draft.recipients());
        List<String> cc = MailPolicy.addresses(draft.cc());
        List<String> bcc = MailPolicy.addresses(draft.bcc());
        LinkedHashSet<String> all = new LinkedHashSet<>(to);
        all.addAll(cc);
        all.addAll(bcc);
        if (all.size() > 50) {
            throw MailPolicy.bad("Send to no more than 50 recipients.");
        }
        String subject = Objects.toString(draft.subject(), "");
        String body = Objects.toString(draft.body(), "");
        if (subject.length() > 998 || subject.contains("\n") || subject.contains("\r") || body.length() > 200000) {
            throw MailPolicy.bad("Subject or message is too long, or contains invalid headers.");
        }
        return new M365Mail.Draft(to, cc, bcc, subject, textHtml(body));
    }

    /** What the person typed, as HTML that keeps their lines. */
    static String textHtml(String text) {
        String escaped = org.jsoup.nodes.Entities.escape(text);
        return "<div style=\"font-family:Calibri,Arial,Helvetica,sans-serif;font-size:11pt;white-space:pre-wrap\">"
                + escaped.replace("\r\n", "\n").replace("\n", "<br>") + "</div>";
    }

    /**
     * A received message's HTML, safe to show: no scripts, forms, frames or event handlers; links open in a new tab.
     * The page also shows it in a sandboxed frame with no scripts, so this is the second lock, not the only one.
     */
    static String safeHtml(String html) {
        Safelist allowed = Safelist.relaxed()
                .addTags("font", "center", "hr", "span", "div", "style")
                .addAttributes(":all", "style", "class", "align", "valign", "bgcolor", "width", "height", "border",
                        "cellpadding", "cellspacing", "dir", "color", "face", "size")
                .addProtocols("img", "src", "http", "https", "data")
                .addProtocols("a", "href", "http", "https", "mailto", "tel")
                .preserveRelativeLinks(false);
        Document doc = Jsoup.parse(Jsoup.clean(html == null ? "" : html, "", allowed,
                new Document.OutputSettings().prettyPrint(false)));
        doc.select("a[href]").forEach(a -> a.attr("target", "_blank").attr("rel", "noopener noreferrer"));
        doc.select("img[src]").forEach(img -> {
            String src = img.attr("src");
            if (src.startsWith("data:") && !src.matches("(?s)data:image/(png|jpe?g|gif|webp|bmp);base64,.*")) {
                img.removeAttr("src");
            }
        });
        return doc.body().html();
    }

    private static <T> T call(Supplier<T> work) {
        try {
            return work.get();
        } catch (GraphException e) {
            if (e.status() == 404) {
                throw new ResponseStatusException(NOT_FOUND, "That message isn't there any more.");
            }
            if (e.status() == 403) {
                throw new ResponseStatusException(FORBIDDEN, "Microsoft 365 didn't let the PMS open this mailbox.");
            }
            if (e.status() == 400) {
                throw new ResponseStatusException(BAD_REQUEST, e.getMessage());
            }
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(BAD_REQUEST, e.getMessage());
        }
    }
}
