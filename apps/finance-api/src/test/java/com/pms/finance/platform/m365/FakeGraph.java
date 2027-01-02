package com.pms.finance.platform.m365;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A small stand-in for Microsoft Graph and its sign-in, on a local port: mailboxes with folders and messages, the
 * PMS's "group" (mailboxes outside it answer 403 as Exchange's RBAC scope does), sendMail, drafts, attachments and
 * $batch. It checks the sign-in the way Entra does: a client assertion signed with the test certificate.
 */
public final class FakeGraph implements AutoCloseable {

    public static final String TENANT = "test-tenant";
    public static final String CLIENT = "test-client-id";
    public static final String TOKEN = "fake-graph-token";
    static final List<String> FOLDERS = List.of("inbox", "drafts", "outbox", "sentitems", "archive", "junkemail", "deleteditems");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final class Box {
        public final String address;
        public volatile boolean inScope;
        public final Map<String, Msg> messages = Collections.synchronizedMap(new LinkedHashMap<>());

        Box(String address, boolean inScope) {
            this.address = address;
            this.inScope = inScope;
        }

        public List<Msg> in(String folder) {
            synchronized (messages) {
                return messages.values().stream().filter(m -> m.folder.equals(folder)).toList();
            }
        }
    }

    public static final class Msg {
        public final String id = "AAMk" + UUID.randomUUID().toString().replace("-", "") + "=";
        public volatile String folder;
        public final ObjectNode json;
        public volatile byte[] mime;
        public final List<ObjectNode> attachments = new CopyOnWriteArrayList<>();

        Msg(String folder, ObjectNode json) {
            this.folder = folder;
            this.json = json;
            json.put("id", id);
        }
    }

    /** What was sent: from which mailbox, the message as Graph got it. */
    public record Sent(String mailbox, JsonNode message) {
        public List<String> to() {
            List<String> out = new ArrayList<>();
            message.path("toRecipients").forEach(r -> out.add(r.path("emailAddress").path("address").asString()));
            return out;
        }

        public List<String> bcc() {
            List<String> out = new ArrayList<>();
            message.path("bccRecipients").forEach(r -> out.add(r.path("emailAddress").path("address").asString()));
            return out;
        }

        public String header(String name) {
            for (JsonNode h : message.path("internetMessageHeaders")) {
                if (h.path("name").asString().equalsIgnoreCase(name)) {
                    return h.path("value").asString();
                }
            }
            return null;
        }
    }

    private final HttpServer server;
    private final PublicKey certificateKey;
    public final Map<String, Box> boxes = new ConcurrentHashMap<>();
    public final List<Sent> sent = new CopyOnWriteArrayList<>();
    public final List<String> requests = new CopyOnWriteArrayList<>();
    public volatile int tokens;
    /** When set, sendMail and draft sends answer this status (e.g. 403, 503). */
    public volatile int refuseSending;

    private static FakeGraph shared;

    /** One for the whole test run, so every Spring test that uses it shares one application context. */
    public static synchronized FakeGraph shared() {
        if (shared == null) {
            try {
                shared = new FakeGraph();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return shared;
    }

    /** The settings that point the PMS at this Graph. */
    public void register(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("m365.tenant-id", () -> TENANT);
        registry.add("m365.client-id", () -> CLIENT);
        registry.add("m365.certificate-file", () -> "src/test/resources/m365/test.pem");
        registry.add("m365.private-key-file", () -> "src/test/resources/m365/test.key");
        registry.add("m365.graph-url", this::graphUrl);
        registry.add("m365.login-url", this::url);
        registry.add("m365.domain", () -> "goldencementghana.com");
    }

    public FakeGraph() throws IOException {
        this(Path.of("src/test/resources/m365/test.pem"));
    }

    public FakeGraph(Path certificate) throws IOException {
        try (var in = Files.newInputStream(certificate)) {
            certificateKey = ((X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in)).getPublicKey();
        } catch (Exception e) {
            throw new IOException(e);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String graphUrl() {
        return url() + "/v1.0";
    }

    public Box mailbox(String address, boolean inScope) {
        return boxes.computeIfAbsent(address.toLowerCase(Locale.ROOT), a -> new Box(a, inScope));
    }

    public Box box(String address) {
        return boxes.get(address.toLowerCase(Locale.ROOT));
    }

    /** A message arriving in a mailbox (from outside). */
    public Msg receive(String mailbox, String folder, String from, String subject, String html, byte[] mime) {
        ObjectNode m = JSON.createObjectNode();
        m.put("subject", subject);
        m.put("bodyPreview", html == null ? "" : html.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim());
        m.set("from", address(from));
        m.set("sender", address(from));
        ArrayNode to = m.putArray("toRecipients");
        to.add(address(mailbox));
        m.putArray("ccRecipients");
        m.putArray("bccRecipients");
        m.put("isRead", false);
        m.putObject("flag").put("flagStatus", "notFlagged");
        m.put("receivedDateTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
        m.put("sentDateTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
        m.put("isDraft", false);
        m.put("hasAttachments", false);
        m.put("parentFolderId", folder + "-id");
        m.putObject("body").put("contentType", "html").put("content", html == null ? "" : html);
        Msg msg = new Msg(folder, m);
        msg.mime = mime;
        mailbox(mailbox, true).messages.put(msg.id, msg);
        return msg;
    }

    private static ObjectNode address(String email) {
        ObjectNode a = JSON.createObjectNode();
        a.putObject("emailAddress").put("address", email).put("name", email.substring(0, email.indexOf('@')));
        return a;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ------------------------------------------------------------------ the server

    private record Answer(int status, Object body, String type) {
        static Answer json(int status, Object body) {
            return new Answer(status, body, "application/json");
        }

        static Answer error(int status, String code, String message) {
            return json(status, Map.of("error", Map.of("code", code, "message", message)));
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        Answer a;
        try {
            byte[] raw = ex.getRequestBody().readAllBytes();
            String path = ex.getRequestURI().getRawPath();
            String query = ex.getRequestURI().getRawQuery();
            requests.add(ex.getRequestMethod() + " " + URLDecoder.decode(path, StandardCharsets.UTF_8) + (query == null ? "" : "?" + URLDecoder.decode(query, StandardCharsets.UTF_8)));
            if (path.equals("/" + TENANT + "/oauth2/v2.0/token")) {
                a = token(new String(raw, StandardCharsets.UTF_8));
            } else if (path.startsWith("/upload/")) {
                a = upload(path, ex.getRequestHeaders().getFirst("Content-Range"), raw);
            } else if (!("Bearer " + TOKEN).equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                a = Answer.error(401, "InvalidAuthenticationToken", "Access token is empty.");
            } else if (path.startsWith("/v1.0/")) {
                a = route(ex.getRequestMethod(), path.substring("/v1.0".length()), query, raw.length == 0 ? null : JSON.readTree(raw));
            } else {
                a = Answer.error(404, "NotFound", "No such endpoint");
            }
        } catch (RuntimeException e) {
            a = Answer.error(500, "FakeGraphError", String.valueOf(e));
        }
        byte[] out = a.body == null ? new byte[0] : a.body instanceof byte[] b ? b : JSON.writeValueAsBytes(a.body);
        if (a.body != null) {
            ex.getResponseHeaders().set("Content-Type", a.type);
        }
        ex.sendResponseHeaders(a.status, out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            ex.getResponseBody().write(out);
        }
        ex.close();
    }

    private Answer token(String form) {
        Map<String, String> f = new LinkedHashMap<>();
        for (String part : form.split("&")) {
            int eq = part.indexOf('=');
            f.put(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
        }
        if (!CLIENT.equals(f.get("client_id")) || !"https://graph.microsoft.com/.default".equals(f.get("scope"))
                || !"client_credentials".equals(f.get("grant_type"))) {
            return Answer.json(400, Map.of("error", "invalid_request", "error_description", "Bad client or scope"));
        }
        String assertion = f.get("client_assertion");
        if (assertion == null || !validAssertion(assertion)) {
            return Answer.json(401, Map.of("error", "invalid_client", "error_description", "AADSTS700027: Client assertion failed signature validation."));
        }
        tokens++;
        return Answer.json(200, Map.of("access_token", TOKEN, "token_type", "Bearer", "expires_in", 3599));
    }

    private boolean validAssertion(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) {
            return false;
        }
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initVerify(certificateKey);
            rsa.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!rsa.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                return false;
            }
            JsonNode header = JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            long now = System.currentTimeMillis() / 1000;
            return "RS256".equals(header.path("alg").asString()) && !header.path("x5t").asString("").isBlank()
                    && (url() + "/" + TENANT + "/oauth2/v2.0/token").equals(claims.path("aud").asString())
                    && CLIENT.equals(claims.path("iss").asString()) && CLIENT.equals(claims.path("sub").asString())
                    && claims.path("exp").asLong() > now && claims.path("nbf").asLong() <= now + 60;
        } catch (Exception e) {
            return false;
        }
    }

    private static final Pattern USER = Pattern.compile("^/users/([^/]+)(/.*)?$");

    private Answer route(String method, String path, String rawQuery, JsonNode body) {
        if (path.equals("/$batch") && method.equals("POST")) {
            ArrayNode responses = JSON.createArrayNode();
            for (JsonNode r : body.path("requests")) {
                String url = r.path("url").asString();
                int q = url.indexOf('?');
                Answer one = route(r.path("method").asString(), q < 0 ? url : url.substring(0, q), q < 0 ? null : url.substring(q + 1), null);
                ObjectNode res = responses.addObject();
                res.put("id", r.path("id").asString());
                res.put("status", one.status);
                res.set("body", JSON.valueToTree(one.body == null ? Map.of() : one.body));
            }
            return Answer.json(200, Map.of("responses", responses));
        }
        Matcher m = USER.matcher(path);
        if (!m.matches()) {
            return Answer.error(404, "NotFound", "No such endpoint");
        }
        String address = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        Box box = boxes.get(address);
        if (box == null) {
            return Answer.error(404, "ErrorInvalidUser", "The requested user '" + address + "' is invalid.");
        }
        if (!box.inScope) {
            return Answer.error(403, "ErrorAccessDenied", "Access is denied. Check credentials and try again.");
        }
        String rest = m.group(2) == null ? "" : m.group(2);
        Map<String, String> query = query(rawQuery);
        String[] seg = rest.isEmpty() ? new String[0] : rest.substring(1).split("/");
        for (int i = 0; i < seg.length; i++) {
            seg[i] = URLDecoder.decode(seg[i], StandardCharsets.UTF_8);
        }
        if (seg.length >= 2 && seg[0].equals("mailFolders")) {
            String folder = seg[1];
            if (!FOLDERS.contains(folder)) {
                return Answer.error(404, "ErrorInvalidIdMalformed", "Folder");
            }
            List<Msg> in = box.in(folder);
            if (seg.length == 2) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("id", folder + "-id");
                f.put("totalItemCount", in.size());
                f.put("unreadItemCount", in.stream().filter(x -> !x.json.path("isRead").asBoolean()).count());
                return Answer.json(200, f);
            }
            if (seg.length == 3 && seg[2].equals("messages") && method.equals("GET")) {
                List<Msg> list = new ArrayList<>(in);
                String filter = query.getOrDefault("$filter", "");
                Matcher after = Pattern.compile("receivedDateTime gt (\\S+)").matcher(filter);
                Comparator<Msg> byTime = Comparator.comparing(x -> x.json.path("receivedDateTime").asString(""));
                if (after.find()) {
                    OffsetDateTime t = OffsetDateTime.parse(after.group(1));
                    list = list.stream().filter(x -> OffsetDateTime.parse(x.json.path("receivedDateTime").asString()).isAfter(t))
                            .sorted(byTime).toList();
                } else {
                    list = list.stream().sorted(byTime.reversed()).toList();
                }
                if (filter.contains("flagged")) {
                    list = list.stream().filter(x -> "flagged".equals(x.json.path("flag").path("flagStatus").asString())).toList();
                }
                String search = query.get("$search");
                if (search != null) {
                    String words = search.replace("\"", "").toLowerCase(Locale.ROOT);
                    list = list.stream().filter(x -> x.json.toString().toLowerCase(Locale.ROOT).contains(words)).toList();
                }
                return Answer.json(200, Map.of("value", list.stream().map(x -> x.json).toList()));
            }
        }
        if (seg.length == 1 && seg[0].equals("sendMail") && method.equals("POST")) {
            if (refuseSending != 0) {
                return Answer.error(refuseSending, refuseSending == 403 ? "ErrorAccessDenied" : "ServiceUnavailable", "Refused");
            }
            JsonNode message = body.path("message");
            sent.add(new Sent(address, message));
            if (body.path("saveToSentItems").asBoolean(false)) {
                ObjectNode copy = (ObjectNode) message.deepCopy();
                copy.put("isRead", true);
                copy.put("parentFolderId", "sentitems-id");
                copy.put("receivedDateTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
                copy.set("from", address(address));
                Msg msg = new Msg("sentitems", copy);
                box.messages.put(msg.id, msg);
            }
            return new Answer(202, null, null);
        }
        if (seg.length == 1 && seg[0].equals("messages") && method.equals("POST")) {
            ObjectNode draft = (ObjectNode) body.deepCopy();
            draft.put("isDraft", true);
            draft.put("isRead", true);
            draft.put("parentFolderId", "drafts-id");
            draft.put("receivedDateTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
            draft.set("from", address(address));
            ArrayNode files = (ArrayNode) draft.remove("attachments");
            Msg msg = new Msg("drafts", draft);
            if (files != null) {
                files.forEach(f -> msg.attachments.add(attachment((ObjectNode) f)));
            }
            box.messages.put(msg.id, msg);
            return Answer.json(201, draft);
        }
        if (seg.length >= 2 && seg[0].equals("messages")) {
            Msg msg = box.messages.get(seg[1]);
            if (msg == null) {
                return Answer.error(404, "ErrorItemNotFound", "The specified object was not found in the store.");
            }
            if (seg.length == 2) {
                switch (method) {
                    case "GET" -> {
                        ObjectNode out = msg.json.deepCopy();
                        if (query.getOrDefault("$expand", "").startsWith("attachments")) {
                            ArrayNode list = out.putArray("attachments");
                            msg.attachments.forEach(x -> list.add(meta(x)));
                        }
                        return Answer.json(200, out);
                    }
                    case "PATCH" -> {
                        body.properties().forEach(e -> msg.json.set(e.getKey(), e.getValue()));
                        return Answer.json(200, msg.json);
                    }
                    case "DELETE" -> {
                        box.messages.remove(msg.id);
                        return new Answer(204, null, null);
                    }
                    default -> {
                        return Answer.error(405, "MethodNotAllowed", method);
                    }
                }
            }
            switch (seg[2]) {
                case "$value" -> {
                    return new Answer(200, msg.mime == null ? new byte[0] : msg.mime, "message/rfc822");
                }
                case "move" -> {
                    msg.folder = body.path("destinationId").asString();
                    msg.json.put("parentFolderId", msg.folder + "-id");
                    return Answer.json(201, msg.json);
                }
                case "send" -> {
                    if (refuseSending != 0) {
                        return Answer.error(refuseSending, "Refused", "Refused");
                    }
                    ObjectNode sentCopy = msg.json.deepCopy();
                    ArrayNode files = sentCopy.putArray("attachments");
                    msg.attachments.forEach(files::add);
                    sent.add(new Sent(address, sentCopy));
                    msg.folder = "sentitems";
                    msg.json.put("isDraft", false);
                    msg.json.put("parentFolderId", "sentitems-id");
                    return new Answer(202, null, null);
                }
                case "createForward" -> {
                    ObjectNode draft = JSON.createObjectNode();
                    draft.put("subject", "FW: " + msg.json.path("subject").asString());
                    draft.put("isDraft", true);
                    draft.put("parentFolderId", "drafts-id");
                    draft.put("receivedDateTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
                    draft.putArray("toRecipients");
                    Msg fwd = new Msg("drafts", draft);
                    fwd.attachments.addAll(msg.attachments);
                    box.messages.put(fwd.id, fwd);
                    return Answer.json(201, draft);
                }
                case "attachments" -> {
                    if (seg.length == 3 && method.equals("POST")) {
                        ObjectNode a = attachment((ObjectNode) body.deepCopy());
                        msg.attachments.add(a);
                        return Answer.json(201, meta(a));
                    }
                    if (seg.length == 3 && method.equals("GET")) {
                        return Answer.json(200, Map.of("value", msg.attachments.stream().map(FakeGraph::meta).toList()));
                    }
                    if (seg.length == 4 && seg[3].equals("createUploadSession")) {
                        JsonNode item = body.path("AttachmentItem");
                        ObjectNode a = JSON.createObjectNode();
                        a.put("@odata.type", "#microsoft.graph.fileAttachment");
                        a.put("id", "att-" + UUID.randomUUID());
                        a.put("name", item.path("name").asString());
                        a.put("contentType", item.path("contentType").asString());
                        a.put("size", item.path("size").asLong());
                        a.put("isInline", false);
                        a.put("contentBytes", "");
                        uploads.put(a.path("id").asString(), new Upload(msg, a, new byte[(int) item.path("size").asLong()]));
                        return Answer.json(201, Map.of("uploadUrl", url() + "/upload/" + a.path("id").asString()));
                    }
                    ObjectNode a = msg.attachments.stream().filter(x -> x.path("id").asString().equals(seg[3])).findFirst().orElse(null);
                    if (a == null) {
                        return Answer.error(404, "ErrorItemNotFound", "attachment");
                    }
                    if (method.equals("DELETE")) {
                        msg.attachments.remove(a);
                        return new Answer(204, null, null);
                    }
                    if (seg.length == 5 && seg[4].equals("$value")) {
                        return new Answer(200, Base64.getDecoder().decode(a.path("contentBytes").asString("")), a.path("contentType").asString());
                    }
                    return Answer.json(200, meta(a));
                }
                default -> {
                    return Answer.error(404, "NotFound", "No such endpoint");
                }
            }
        }
        return Answer.error(404, "NotFound", "No such endpoint " + rest);
    }

    private record Upload(Msg msg, ObjectNode attachment, byte[] data) {
    }

    private final Map<String, Upload> uploads = new ConcurrentHashMap<>();

    private Answer upload(String path, String range, byte[] chunk) {
        Upload u = uploads.get(path.substring("/upload/".length()));
        if (u == null) {
            return Answer.error(404, "ErrorItemNotFound", "upload");
        }
        Matcher m = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)").matcher(range == null ? "" : range);
        if (!m.matches()) {
            return Answer.error(400, "InvalidRange", "range");
        }
        int from = Integer.parseInt(m.group(1));
        System.arraycopy(chunk, 0, u.data, from, chunk.length);
        if (from + chunk.length >= u.data.length) {
            u.attachment.put("contentBytes", Base64.getEncoder().encodeToString(u.data));
            u.msg.attachments.add(u.attachment);
            uploads.remove(path.substring("/upload/".length()));
            return new Answer(201, null, null);
        }
        return Answer.json(200, Map.of("nextExpectedRanges", List.of((from + chunk.length) + "-")));
    }

    private static ObjectNode attachment(ObjectNode a) {
        if (!a.has("id")) {
            a.put("id", "att-" + UUID.randomUUID());
        }
        if (!a.has("size")) {
            a.put("size", Base64.getDecoder().decode(a.path("contentBytes").asString("")).length);
        }
        if (!a.has("isInline")) {
            a.put("isInline", false);
        }
        return a;
    }

    private static ObjectNode meta(ObjectNode a) {
        ObjectNode out = a.deepCopy();
        out.remove("contentBytes");
        return out;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> q = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return q;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            String k = URLDecoder.decode(eq < 0 ? part : part.substring(0, eq), StandardCharsets.UTF_8);
            q.put(k, eq < 0 ? "" : URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return q;
    }
}
