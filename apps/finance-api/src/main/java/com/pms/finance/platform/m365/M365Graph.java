package com.pms.finance.platform.m365;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The connection to Microsoft 365 through Microsoft Graph, for mail only. The PMS signs in as an app
 * (client credentials) with its certificate: a short signed assertion, never a password. Exchange limits what the app
 * may open to the mailboxes in one group the company's 365 admin controls (RBAC for Applications), so this class holds
 * no list of its own. Off unless the tenant, the app's ID and a certificate (or, failing that, a client secret) are set.
 */
@Component
public class M365Graph {

    private static final Logger log = LoggerFactory.getLogger(M365Graph.class);
    static final String SCOPE = "https://graph.microsoft.com/.default";

    private final String tenant;
    private final String clientId;
    private final String clientSecret;
    private final String graphBase;
    private final String loginBase;
    private final String domain;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private PrivateKey key;
    private String thumbprint;
    private String thumbprint256;
    private String token;
    private Instant tokenExpires = Instant.EPOCH;

    public M365Graph(@Value("${m365.tenant-id:}") String tenant, @Value("${m365.client-id:}") String clientId,
            @Value("${m365.certificate-file:}") String certificateFile, @Value("${m365.private-key-file:}") String keyFile,
            @Value("${m365.client-secret:}") String clientSecret, @Value("${m365.domain:goldencementghana.com}") String domain,
            @Value("${m365.graph-url:https://graph.microsoft.com/v1.0}") String graphBase,
            @Value("${m365.login-url:https://login.microsoftonline.com}") String loginBase) {
        this.tenant = tenant.trim();
        this.clientId = clientId.trim();
        this.clientSecret = clientSecret.trim();
        this.domain = domain.trim().toLowerCase(java.util.Locale.ROOT);
        this.graphBase = graphBase.replaceAll("/+$", "");
        this.loginBase = loginBase.replaceAll("/+$", "");
        if (!certificateFile.isBlank() && !keyFile.isBlank()) {
            try {
                loadCertificate(Path.of(certificateFile.trim()), Path.of(keyFile.trim()));
            } catch (Exception e) {
                throw new IllegalStateException("The Microsoft 365 certificate or key can't be read: " + e.getMessage(), e);
            }
        }
        if (enabled()) {
            log.info("Microsoft 365 mail is on for {} (app {}, {})", this.domain, this.clientId,
                    key != null ? "certificate " + thumbprint : "client secret");
        }
    }

    /** Set up: a tenant, an app and a way to sign in. */
    public boolean enabled() {
        return !tenant.isBlank() && !clientId.isBlank() && (key != null || !clientSecret.isBlank());
    }

    /** The company's 365 mail domain, lower case. */
    public String domain() {
        return domain;
    }

    /** Microsoft Graph said no, or didn't answer. {@code status} 0 means no answer at all. */
    public static class GraphException extends RuntimeException {
        private final int status;
        private final String code;
        private final boolean retryable;

        public GraphException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code == null ? "" : code;
            this.retryable = status == 0 || status == 429 || status >= 500;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }

        /** Busy, down or unreachable: worth trying again later. */
        public boolean retryable() {
            return retryable;
        }
    }

    /** A Graph answer: its status, the JSON body (or null) and the raw bytes. */
    public record Reply(int status, JsonNode body, byte[] raw, Map<String, String> headers) {
    }

    public JsonNode get(String path) {
        return call("GET", path, null, null).body();
    }

    public byte[] bytes(String path) {
        return call("GET", path, null, null).raw();
    }

    public JsonNode post(String path, Object body) {
        return call("POST", path, body, null).body();
    }

    public JsonNode patch(String path, Object body) {
        return call("PATCH", path, body, null).body();
    }

    public void delete(String path) {
        call("DELETE", path, null, null);
    }

    /**
     * One Graph call. Paths are relative to v1.0 ({@code /users/...}); an absolute {@code https://graph...} URL (a next
     * page) is used as it is. Every call asks for immutable IDs, so a message keeps its ID when it's moved.
     */
    public Reply call(String method, String path, Object body, Map<String, String> headers) {
        String url = path.startsWith("https://") || path.startsWith(graphBase + "/") ? path : graphBase + path;
        if (!url.startsWith(graphBase)) {
            throw new IllegalArgumentException("Not a Microsoft Graph address");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(45))
                .header("Authorization", "Bearer " + accessToken())
                .header("Prefer", "IdType=\"ImmutableId\"")
                .header("Accept", "application/json");
        if (headers != null) {
            headers.forEach(request::header);
        }
        try {
            if (body != null) {
                request.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<byte[]> response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            return answer(response);
        } catch (IOException e) {
            throw new GraphException(0, "unreachable", "Microsoft 365 didn't answer: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException(0, "interrupted", "Interrupted");
        }
    }

    /** A PUT of raw bytes to an upload session's own URL, which carries its own authorisation (no token is sent). */
    public Reply upload(String uploadUrl, byte[] chunk, long from, long total) {
        // Microsoft's upload addresses are https (on outlook.office.com); a test Graph may be on plain http.
        if (!uploadUrl.startsWith("https://") && !uploadUrl.startsWith(origin(graphBase) + "/")) {
            throw new IllegalArgumentException("Not an upload address");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(uploadUrl)).timeout(Duration.ofSeconds(120))
                .header("Content-Range", "bytes " + from + "-" + (from + chunk.length - 1) + "/" + total)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(chunk)).build();
        try {
            return answer(http.send(request, HttpResponse.BodyHandlers.ofByteArray()));
        } catch (IOException e) {
            throw new GraphException(0, "unreachable", "Microsoft 365 didn't answer: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException(0, "interrupted", "Interrupted");
        }
    }

    private Reply answer(HttpResponse<byte[]> response) {
        int status = response.statusCode();
        byte[] raw = response.body() == null ? new byte[0] : response.body();
        String type = response.headers().firstValue("Content-Type").orElse("");
        JsonNode node = null;
        if (raw.length > 0 && type.contains("json")) {
            try {
                node = json.readTree(raw);
            } catch (RuntimeException e) {
                node = null;
            }
        }
        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().firstValue("Location").ifPresent(v -> headers.put("Location", v));
        response.headers().firstValue("Retry-After").ifPresent(v -> headers.put("Retry-After", v));
        if (status >= 400) {
            String code = node != null ? node.path("error").path("code").asString("") : "";
            String message = node != null ? node.path("error").path("message").asString("") : "";
            if (status == 401) {
                synchronized (this) {
                    tokenExpires = Instant.EPOCH;
                }
            }
            throw new GraphException(status, code, describe(status, code, message));
        }
        return new Reply(status, node, raw, headers);
    }

    private static String describe(int status, String code, String message) {
        return switch (status) {
            case 401 -> "Microsoft 365 didn't accept the PMS sign-in (" + code + ")";
            case 403 -> "Microsoft 365 refused: this mailbox isn't open to the PMS (" + code + ")";
            case 404 -> "Not found in Microsoft 365 (" + code + ")";
            case 429 -> "Microsoft 365 is busy; try again shortly";
            default -> "Microsoft 365 answered " + status + (code.isBlank() ? "" : " " + code)
                    + (message.isBlank() ? "" : ": " + (message.length() > 200 ? message.substring(0, 200) : message));
        };
    }

    /** A Graph token, kept until five minutes before it runs out. */
    synchronized String accessToken() {
        if (!enabled()) {
            throw new GraphException(0, "off", "Microsoft 365 isn't connected");
        }
        if (token != null && Instant.now().isBefore(tokenExpires.minusSeconds(300))) {
            return token;
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", clientId);
        form.put("scope", SCOPE);
        form.put("grant_type", "client_credentials");
        if (key != null) {
            form.put("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
            form.put("client_assertion", assertion());
        } else {
            form.put("client_secret", clientSecret);
        }
        StringBuilder encoded = new StringBuilder();
        form.forEach((k, v) -> encoded.append(encoded.isEmpty() ? "" : "&").append(k).append('=')
                .append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl())).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(encoded.toString())).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode body = json.readTree(response.body());
            if (response.statusCode() != 200 || !body.hasNonNull("access_token")) {
                String error = body.path("error").asString("") + " " + body.path("error_description").asString("");
                throw new GraphException(response.statusCode() == 200 ? 401 : response.statusCode(), body.path("error").asString("sign-in"),
                        "Microsoft 365 sign-in failed: " + (error.length() > 240 ? error.substring(0, 240) : error).trim());
            }
            token = body.get("access_token").asString();
            tokenExpires = Instant.now().plusSeconds(body.path("expires_in").asLong(3600));
            return token;
        } catch (IOException e) {
            throw new GraphException(0, "unreachable", "Microsoft 365 sign-in didn't answer: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException(0, "interrupted", "Interrupted");
        }
    }

    private static String origin(String url) {
        URI u = URI.create(url);
        return u.getScheme() + "://" + u.getRawAuthority();
    }

    String tokenUrl() {
        return loginBase + "/" + tenant + "/oauth2/v2.0/token";
    }

    /** The signed client assertion (RS256, with the certificate's SHA-1 and SHA-256 thumbprints). */
    String assertion() {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("x5t", thumbprint);
        header.put("x5t#S256", thumbprint256);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("aud", tokenUrl());
        claims.put("iss", clientId);
        claims.put("sub", clientId);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("nbf", now - 30);
        claims.put("iat", now - 30);
        claims.put("exp", now + 600);
        String signing = b64.encodeToString(json.writeValueAsBytes(header)) + "." + b64.encodeToString(json.writeValueAsBytes(claims));
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(key);
            rsa.update(signing.getBytes(StandardCharsets.US_ASCII));
            return signing + "." + b64.encodeToString(rsa.sign());
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Couldn't sign the Microsoft 365 sign-in", e);
        }
    }

    private void loadCertificate(Path certificate, Path privateKey) throws Exception {
        X509Certificate cert;
        try (var in = Files.newInputStream(certificate)) {
            cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        thumbprint = b64.encodeToString(MessageDigest.getInstance("SHA-1").digest(cert.getEncoded()));
        thumbprint256 = b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
        String pem = Files.readString(privateKey);
        if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw new IllegalArgumentException("convert the key to PKCS#8 (openssl pkcs8 -topk8 -nocrypt)");
        }
        String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }
}
