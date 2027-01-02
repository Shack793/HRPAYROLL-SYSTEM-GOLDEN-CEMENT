package com.pms.finance.platform.m365;

import com.pms.finance.platform.m365.M365Graph.GraphException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Mail in Microsoft 365 mailboxes, through {@link M365Graph}: folders, messages, drafts, attachments and sending.
 * Folders go by their well-known names, so the PMS's seven folders map straight onto Outlook's.
 */
@Component
public class M365Mail {

    /** The PMS folder keys and the Outlook folders they are. */
    public static final Map<String, String> FOLDERS = folders();
    /** Graph's inline limit: a larger message goes as a draft with attachments uploaded one by one. */
    static final int SIMPLE_LIMIT = 2_500_000;
    static final int SIMPLE_ATTACHMENT = 3_000_000;
    static final int CHUNK = 320 * 1024 * 10;
    private static final String SELECT = "id,subject,bodyPreview,from,sender,toRecipients,ccRecipients,bccRecipients,isRead,flag,"
            + "receivedDateTime,sentDateTime,lastModifiedDateTime,isDraft,hasAttachments,parentFolderId";

    private final M365Graph graph;
    private final Map<String, Cached<Boolean>> mailboxes = new ConcurrentHashMap<>();
    private final Map<String, Cached<Map<String, String>>> folderIds = new ConcurrentHashMap<>();

    private record Cached<T>(T value, Instant until) {
        boolean fresh() {
            return Instant.now().isBefore(until);
        }
    }

    public M365Mail(M365Graph graph) {
        this.graph = graph;
    }

    private static Map<String, String> folders() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("INBOX", "inbox");
        map.put("DRAFTS", "drafts");
        map.put("OUTBOX", "outbox");
        map.put("SENT", "sentitems");
        map.put("ARCHIVE", "archive");
        map.put("SPAM", "junkemail");
        map.put("TRASH", "deleteditems");
        return java.util.Collections.unmodifiableMap(map);
    }

    public boolean enabled() {
        return graph.enabled();
    }

    public String domain() {
        return graph.domain();
    }

    public record Address(String name, String email) {
        public String display() {
            return name == null || name.isBlank() || name.equalsIgnoreCase(email) ? email : name + " <" + email + ">";
        }
    }

    public record Summary(String id, String folder, Address from, List<Address> to, List<Address> cc, List<Address> bcc,
            String subject, String preview, boolean read, boolean flagged, boolean draft, boolean hasAttachments,
            OffsetDateTime received, OffsetDateTime sent) {
    }

    public record Attachment(String id, String name, String contentType, long size, boolean inline, String contentId) {
    }

    public record Message(Summary summary, String html, List<Attachment> attachments) {
    }

    public record Count(long total, long unread) {
    }

    public record File(String name, String contentType, byte[] data, String contentId) {
        public File {
            contentType = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
        }
    }

    public record Draft(List<String> to, List<String> cc, List<String> bcc, String subject, String html) {
    }

    /** A message the PMS sends by itself (an invoice, a notice) from one of the company's mailboxes. */
    public record Outgoing(String mailbox, List<String> to, List<String> bcc, String replyTo, String subject, String html,
            List<File> files, Map<String, String> headers) {
    }

    /**
     * Whether the PMS may open this mailbox: it exists in 365 and is in the group the admin opened to the PMS. Remembered
     * for ten minutes (five when it isn't), so a change in the group shows within minutes.
     */
    public boolean opens(String address) {
        if (!enabled() || address == null || !address.contains("@")) {
            return false;
        }
        String key = address.trim().toLowerCase(Locale.ROOT);
        Cached<Boolean> known = mailboxes.get(key);
        if (known != null && known.fresh()) {
            return known.value();
        }
        boolean open;
        try {
            graph.get(user(key) + "/mailFolders/inbox?$select=id");
            open = true;
        } catch (GraphException e) {
            if (e.retryable()) {
                if (known != null) {
                    return known.value();
                }
                throw e;
            }
            open = false;
        }
        mailboxes.put(key, new Cached<>(open, Instant.now().plusSeconds(open ? 600 : 300)));
        return open;
    }

    /** Forget what's known about a mailbox (after the admin changes the group, or in tests). */
    public void forget(String address) {
        mailboxes.remove(address.trim().toLowerCase(Locale.ROOT));
    }

    /** Totals and unread counts for the seven folders, in one batched call. */
    public Map<String, Count> counts(String mailbox) {
        List<Map<String, Object>> requests = new ArrayList<>();
        FOLDERS.forEach((key, wk) -> requests.add(Map.of("id", key, "method", "GET",
                "url", user(mailbox) + "/mailFolders/" + wk + "?$select=id,totalItemCount,unreadItemCount")));
        JsonNode answer = graph.post("/$batch", Map.of("requests", requests));
        Map<String, Count> counts = new LinkedHashMap<>();
        Map<String, String> ids = new LinkedHashMap<>();
        for (JsonNode r : answer.path("responses")) {
            String key = r.path("id").asString();
            if (r.path("status").asInt() == 200) {
                JsonNode b = r.path("body");
                counts.put(key, new Count(b.path("totalItemCount").asLong(), b.path("unreadItemCount").asLong()));
                ids.put(b.path("id").asString(), key);
            } else {
                counts.put(key, new Count(0, 0));
            }
        }
        if (!ids.isEmpty()) {
            folderIds.put(mailbox.toLowerCase(Locale.ROOT), new Cached<>(ids, Instant.now().plusSeconds(3600)));
        }
        return counts;
    }

    public long unread(String mailbox) {
        return graph.get(user(mailbox) + "/mailFolders/inbox?$select=unreadItemCount").path("unreadItemCount").asLong();
    }

    /** A page of a folder, newest first; a search gives its best 50. */
    public List<Summary> list(String mailbox, String folder, String search, int page, boolean flagged) {
        String wk = wellKnown(folder);
        StringBuilder path = new StringBuilder(user(mailbox) + "/mailFolders/" + wk + "/messages?$select=" + SELECT + "&$top=50");
        if (search != null && !search.isBlank()) {
            if (page > 0) {
                return List.of();
            }
            path.append("&$search=").append(enc("\"" + search.replace("\"", " ").replace("\\", " ").trim() + "\""));
        } else if (flagged) {
            path.append("&$filter=").append(enc("flag/flagStatus eq 'flagged'")).append("&$skip=").append(page * 50);
        } else {
            path.append("&$orderby=").append(enc("receivedDateTime desc")).append("&$skip=").append(page * 50);
        }
        List<Summary> items = new ArrayList<>();
        for (JsonNode m : graph.get(path.toString()).path("value")) {
            items.add(summary(m, folder));
        }
        return items;
    }

    /** One message with its HTML (inline pictures put in as data, so they show without another request) and attachments. */
    public Message message(String mailbox, String id) {
        JsonNode m = graph.get(user(mailbox) + "/messages/" + enc(id) + "?$select=" + SELECT + ",body"
                + "&$expand=" + enc("attachments($select=id,name,contentType,size,isInline)"));
        String folder = folderOf(mailbox, m.path("parentFolderId").asString(""));
        List<Attachment> files = new ArrayList<>();
        for (JsonNode a : m.path("attachments")) {
            if (!"#microsoft.graph.fileAttachment".equals(a.path("@odata.type").asString("#microsoft.graph.fileAttachment"))) {
                continue;
            }
            files.add(new Attachment(a.path("id").asString(), a.path("name").asString("attachment"),
                    a.path("contentType").asString("application/octet-stream"), a.path("size").asLong(), a.path("isInline").asBoolean(), null));
        }
        JsonNode body = m.path("body");
        String html = "html".equalsIgnoreCase(body.path("contentType").asString(""))
                ? body.path("content").asString("")
                : "<pre style=\"white-space:pre-wrap;font-family:inherit\">" + escape(body.path("content").asString("")) + "</pre>";
        html = inlinePictures(mailbox, id, html, files);
        return new Message(summary(m, folder), html, files.stream().filter(f -> !f.inline()).toList());
    }

    private String inlinePictures(String mailbox, String id, String html, List<Attachment> files) {
        if (!html.contains("cid:")) {
            return html;
        }
        long budget = 2_000_000;
        for (Attachment a : files) {
            if (!a.inline() || !a.contentType().startsWith("image/") || a.size() > budget) {
                continue;
            }
            String name = a.name();
            java.util.regex.Matcher cid = java.util.regex.Pattern
                    .compile("cid:(" + java.util.regex.Pattern.quote(name) + "[^\"'\\s)>]*)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            if (!cid.find()) {
                continue;
            }
            try {
                byte[] data = attachment(mailbox, id, a.id());
                budget -= data.length;
                String uri = "data:" + a.contentType() + ";base64," + Base64.getEncoder().encodeToString(data);
                html = html.replace("cid:" + cid.group(1), uri);
            } catch (GraphException e) {
                // A picture that won't load stays a broken image; the message still opens.
            }
        }
        return html;
    }

    public byte[] attachment(String mailbox, String id, String attachmentId) {
        return graph.bytes(user(mailbox) + "/messages/" + enc(id) + "/attachments/" + enc(attachmentId) + "/$value");
    }

    public Attachment attachmentInfo(String mailbox, String id, String attachmentId) {
        JsonNode a = graph.get(user(mailbox) + "/messages/" + enc(id) + "/attachments/" + enc(attachmentId)
                + "?$select=id,name,contentType,size,isInline");
        return new Attachment(a.path("id").asString(), a.path("name").asString("attachment"),
                a.path("contentType").asString("application/octet-stream"), a.path("size").asLong(), a.path("isInline").asBoolean(), null);
    }

    public void markRead(String mailbox, String id, boolean read) {
        graph.patch(user(mailbox) + "/messages/" + enc(id), Map.of("isRead", read));
    }

    public void flag(String mailbox, String id, boolean flagged) {
        graph.patch(user(mailbox) + "/messages/" + enc(id), Map.of("flag", Map.of("flagStatus", flagged ? "flagged" : "notFlagged")));
    }

    public void move(String mailbox, String id, String folder) {
        graph.post(user(mailbox) + "/messages/" + enc(id) + "/move", Map.of("destinationId", wellKnown(folder)));
    }

    /** Gone for good from the user's view (Exchange keeps it in Recoverable Items for the retention period). */
    public void delete(String mailbox, String id) {
        graph.delete(user(mailbox) + "/messages/" + enc(id));
    }

    public String createDraft(String mailbox, Draft draft, Map<String, String> headers) {
        Map<String, Object> body = draftBody(draft);
        if (headers != null && !headers.isEmpty()) {
            body.put("internetMessageHeaders", headers.entrySet().stream()
                    .map(h -> Map.of("name", h.getKey(), "value", h.getValue())).toList());
        }
        return graph.post(user(mailbox) + "/messages", body).path("id").asString();
    }

    public void updateDraft(String mailbox, String id, Draft draft) {
        graph.patch(user(mailbox) + "/messages/" + enc(id), draftBody(draft));
    }

    public void sendDraft(String mailbox, String id) {
        graph.post(user(mailbox) + "/messages/" + enc(id) + "/send", null);
    }

    /** A forward of the message as a new draft, with its attachments. */
    public String createForward(String mailbox, String id) {
        return graph.post(user(mailbox) + "/messages/" + enc(id) + "/createForward", Map.of()).path("id").asString();
    }

    public List<Attachment> attachments(String mailbox, String id) {
        List<Attachment> files = new ArrayList<>();
        for (JsonNode a : graph.get(user(mailbox) + "/messages/" + enc(id) + "/attachments?$select=id,name,contentType,size,isInline").path("value")) {
            files.add(new Attachment(a.path("id").asString(), a.path("name").asString("attachment"),
                    a.path("contentType").asString("application/octet-stream"), a.path("size").asLong(), a.path("isInline").asBoolean(), null));
        }
        return files;
    }

    /** Adds a file to a draft: in one call up to 3 MB, otherwise through an upload session in chunks. */
    public Attachment attach(String mailbox, String draftId, File file) {
        if (file.data().length <= SIMPLE_ATTACHMENT) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("@odata.type", "#microsoft.graph.fileAttachment");
            body.put("name", file.name());
            body.put("contentType", file.contentType());
            body.put("contentBytes", Base64.getEncoder().encodeToString(file.data()));
            if (file.contentId() != null) {
                body.put("isInline", true);
                body.put("contentId", file.contentId());
            }
            JsonNode a = graph.post(user(mailbox) + "/messages/" + enc(draftId) + "/attachments", body);
            return new Attachment(a.path("id").asString(), file.name(), file.contentType(), file.data().length, file.contentId() != null, file.contentId());
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("attachmentType", "file");
        item.put("name", file.name());
        item.put("size", file.data().length);
        item.put("contentType", file.contentType());
        if (file.contentId() != null) {
            item.put("isInline", true);
            item.put("contentId", file.contentId());
        }
        String url = graph.post(user(mailbox) + "/messages/" + enc(draftId) + "/attachments/createUploadSession",
                Map.of("AttachmentItem", item)).path("uploadUrl").asString("");
        byte[] data = file.data();
        for (int from = 0; from < data.length; from += CHUNK) {
            int to = Math.min(data.length, from + CHUNK);
            graph.upload(url, java.util.Arrays.copyOfRange(data, from, to), from, data.length);
        }
        return attachments(mailbox, draftId).stream().filter(a -> a.name().equals(file.name()) && a.size() >= data.length)
                .reduce((a, b) -> b).orElse(new Attachment("", file.name(), file.contentType(), data.length, false, null));
    }

    public void removeAttachment(String mailbox, String draftId, String attachmentId) {
        graph.delete(user(mailbox) + "/messages/" + enc(draftId) + "/attachments/" + enc(attachmentId));
    }

    /**
     * Sends a message the PMS composed, keeping a copy in the mailbox's Sent Items. Small ones go in one call; larger
     * ones (Graph takes at most 4 MB per request) as a draft, their files added one by one, then sent.
     */
    public void send(Outgoing out) {
        long size = out.files().stream().mapToLong(f -> f.data().length).sum();
        Map<String, Object> message = draftBody(new Draft(out.to(), List.of(), out.bcc() == null ? List.of() : out.bcc(), out.subject(), out.html()));
        if (out.replyTo() != null && !out.replyTo().isBlank()) {
            message.put("replyTo", List.of(recipient(out.replyTo())));
        }
        if (out.headers() != null && !out.headers().isEmpty()) {
            message.put("internetMessageHeaders", out.headers().entrySet().stream()
                    .map(h -> Map.of("name", h.getKey(), "value", h.getValue())).toList());
        }
        if (size <= SIMPLE_LIMIT) {
            message.put("attachments", out.files().stream().map(f -> {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("@odata.type", "#microsoft.graph.fileAttachment");
                a.put("name", f.name());
                a.put("contentType", f.contentType());
                a.put("contentBytes", Base64.getEncoder().encodeToString(f.data()));
                if (f.contentId() != null) {
                    a.put("isInline", true);
                    a.put("contentId", f.contentId());
                }
                return a;
            }).toList());
            graph.post(user(out.mailbox()) + "/sendMail", Map.of("message", message, "saveToSentItems", true));
            return;
        }
        String id = graph.post(user(out.mailbox()) + "/messages", message).path("id").asString();
        try {
            for (File f : out.files()) {
                attach(out.mailbox(), id, f);
            }
            sendDraft(out.mailbox(), id);
        } catch (RuntimeException e) {
            try {
                delete(out.mailbox(), id);
            } catch (RuntimeException ignored) {
                // A half-built draft left behind is harmless; the send is retried from the outbox.
            }
            throw e;
        }
    }

    /** Messages that came into a folder since a time, oldest first (for reading bounces). */
    public List<Summary> since(String mailbox, String folder, OffsetDateTime after) {
        String path = user(mailbox) + "/mailFolders/" + wellKnown(folder) + "/messages?$select=" + SELECT + "&$top=50"
                + "&$filter=" + enc("receivedDateTime gt " + after.toInstant()) + "&$orderby=" + enc("receivedDateTime asc");
        List<Summary> items = new ArrayList<>();
        for (JsonNode m : graph.get(path).path("value")) {
            items.add(summary(m, folder));
        }
        return items;
    }

    /** The message exactly as it arrived (MIME), for reading a bounce's report. */
    public byte[] mime(String mailbox, String id) {
        return graph.bytes(user(mailbox) + "/messages/" + enc(id) + "/$value");
    }

    private Map<String, Object> draftBody(Draft d) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", d.subject() == null ? "" : d.subject());
        body.put("body", Map.of("contentType", "HTML", "content", d.html() == null ? "" : d.html()));
        body.put("toRecipients", d.to().stream().map(M365Mail::recipient).toList());
        body.put("ccRecipients", d.cc().stream().map(M365Mail::recipient).toList());
        body.put("bccRecipients", d.bcc().stream().map(M365Mail::recipient).toList());
        return body;
    }

    private static Map<String, Object> recipient(String raw) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*\"?([^\"<]*?)\"?\\s*<([^>]+)>\\s*$").matcher(raw);
        String name = m.matches() ? m.group(1).trim() : "";
        String email = (m.matches() ? m.group(2) : raw).trim();
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("address", email);
        if (!name.isBlank()) {
            address.put("name", name);
        }
        return Map.of("emailAddress", address);
    }

    private Summary summary(JsonNode m, String folder) {
        JsonNode from = m.path("from").isMissingNode() || m.path("from").isNull() ? m.path("sender") : m.path("from");
        return new Summary(m.path("id").asString(), folder, address(from), addresses(m.path("toRecipients")),
                addresses(m.path("ccRecipients")), addresses(m.path("bccRecipients")), m.path("subject").asString(""),
                m.path("bodyPreview").asString(""), m.path("isRead").asBoolean(true),
                "flagged".equals(m.path("flag").path("flagStatus").asString("")), m.path("isDraft").asBoolean(false),
                m.path("hasAttachments").asBoolean(false), time(m, "receivedDateTime", "lastModifiedDateTime"), time(m, "sentDateTime", null));
    }

    private static OffsetDateTime time(JsonNode m, String field, String fallback) {
        String v = m.path(field).asString("");
        if (v.isBlank() && fallback != null) {
            v = m.path(fallback).asString("");
        }
        return v.isBlank() ? null : OffsetDateTime.parse(v);
    }

    private static Address address(JsonNode node) {
        JsonNode a = node.path("emailAddress");
        return new Address(a.path("name").asString(""), a.path("address").asString(""));
    }

    private static List<Address> addresses(JsonNode list) {
        List<Address> out = new ArrayList<>();
        for (JsonNode r : list) {
            out.add(address(r));
        }
        return out;
    }

    private String folderOf(String mailbox, String parentId) {
        String key = mailbox.toLowerCase(Locale.ROOT);
        Cached<Map<String, String>> ids = folderIds.get(key);
        if (ids == null || !ids.fresh() || !ids.value().containsKey(parentId)) {
            try {
                counts(mailbox);
            } catch (GraphException e) {
                return "INBOX";
            }
            ids = folderIds.get(key);
        }
        return Optional.ofNullable(ids).map(c -> c.value().get(parentId)).orElse("OTHER");
    }

    private static String wellKnown(String folder) {
        String wk = FOLDERS.get(folder);
        if (wk == null) {
            throw new IllegalArgumentException("Unknown mail folder");
        }
        return wk;
    }

    static String user(String mailbox) {
        String m = mailbox == null ? "" : mailbox.trim().toLowerCase(Locale.ROOT);
        if (!m.matches("[a-z0-9._%+'-]+@[a-z0-9.-]+\\.[a-z]{2,}")) {
            throw new IllegalArgumentException("Not a mailbox address");
        }
        return "/users/" + enc(m);
    }

    static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
