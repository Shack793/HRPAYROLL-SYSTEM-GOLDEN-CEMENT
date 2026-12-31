package com.pms.finance.meet.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The LiveKit server: join passes for the browser, the few room controls a host needs (end the meeting, mute or
 * remove someone), and checking that a webhook really came from our server. LiveKit's server API is plain HTTP
 * with JSON (Twirp), signed with the same key and secret as the passes.
 */
@Component
class LiveKit {

    /** A participant as LiveKit sees them, with the sids of their microphone tracks. */
    record Participant(String identity, String name, List<String> microphones) {
    }

    /** What a webhook tells us: the event, the room (our meeting code) and, for join/leave, who. */
    record Event(String event, String room, String identity, String name) {
    }

    private static final Logger log = LoggerFactory.getLogger(LiveKit.class);

    private final String url;
    private final String apiUrl;
    private final String key;
    private final String secret;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    LiveKit(@Value("${meet.livekit.url:}") String url, @Value("${meet.livekit.api-url:}") String apiUrl,
            @Value("${meet.livekit.key:}") String key, @Value("${meet.livekit.secret:}") String secret, ObjectMapper json) {
        this.url = url.trim();
        this.apiUrl = apiUrl.trim().replaceAll("/+$", "");
        this.key = key.trim();
        this.secret = secret;
        this.json = json;
    }

    /** Whether this server has a LiveKit server to send people to. A short secret is refused, never used. */
    boolean ready() {
        return !url.isEmpty() && !apiUrl.isEmpty() && !key.isEmpty() && secret != null && secret.length() >= 32;
    }

    private volatile long checkedAt;
    private volatile boolean answered;

    /**
     * Configured and answering. A stopped or unreachable video server would otherwise hand out passes nobody can use,
     * so its address is tried first; the answer is remembered for 15 seconds, as the menu badge asks often.
     */
    boolean answering() {
        if (!ready()) {
            return false;
        }
        long now = System.nanoTime();
        if (checkedAt != 0 && now - checkedAt < Duration.ofSeconds(15).toNanos()) {
            return answered;
        }
        boolean ok;
        try {
            HttpRequest ping = HttpRequest.newBuilder(URI.create(apiUrl + "/")).timeout(Duration.ofSeconds(3)).GET().build();
            ok = http.send(ping, HttpResponse.BodyHandlers.discarding()).statusCode() < 500;
        } catch (IOException e) {
            ok = false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ok = false;
        }
        if (!ok && (answered || checkedAt == 0)) {
            log.warn("eMeet's video server at {} isn't answering", apiUrl);
        }
        answered = ok;
        checkedAt = now;
        return ok;
    }

    /** The address browsers connect to (ws:// or wss://). */
    String url() {
        return url;
    }

    /** A pass into one room as one person. Hosts get room admin, so LiveKit lets them mute and remove. */
    String joinToken(String room, String identity, String name, String metadata, boolean host, Duration lifetime) {
        Map<String, Object> video = new LinkedHashMap<>();
        video.put("room", room);
        video.put("roomJoin", true);
        video.put("canPublish", true);
        video.put("canSubscribe", true);
        video.put("canPublishData", true);
        video.put("canUpdateOwnMetadata", true);
        if (host) {
            video.put("roomAdmin", true);
        }
        return sign(identity, name, metadata, video, lifetime);
    }

    void deleteRoom(String room) {
        call("DeleteRoom", Map.of("room", room), room);
    }

    void removeParticipant(String room, String identity) {
        call("RemoveParticipant", Map.of("room", room, "identity", identity), room);
    }

    void mute(String room, String identity, String trackSid) {
        call("MutePublishedTrack", Map.of("room", room, "identity", identity, "track_sid", trackSid, "muted", true), room);
    }

    List<Participant> participants(String room) {
        JsonNode answer = call("ListParticipants", Map.of("room", room), room);
        List<Participant> people = new ArrayList<>();
        if (answer == null) {
            return people;
        }
        for (JsonNode p : answer.path("participants")) {
            List<String> mics = new ArrayList<>();
            for (JsonNode t : p.path("tracks")) {
                if ("MICROPHONE".equals(t.path("source").asString("")) && !t.path("muted").asBoolean(false)) {
                    mics.add(t.path("sid").asString(""));
                }
            }
            people.add(new Participant(p.path("identity").asString(""), p.path("name").asString(""), mics));
        }
        return people;
    }

    /**
     * A webhook, checked: LiveKit signs each one with our secret and puts the SHA-256 of the body in the pass.
     * Anything unsigned, signed with another key, or with a body that doesn't match is refused.
     */
    Event verify(String authorization, String body) {
        if (!ready() || authorization == null || authorization.isBlank() || body == null) {
            throw new SecurityException("Unsigned webhook.");
        }
        String token = authorization.startsWith("Bearer ") ? authorization.substring(7) : authorization;
        try {
            SignedJWT jwt = SignedJWT.parse(token.trim());
            if (!jwt.verify(new MACVerifier(secret.getBytes(StandardCharsets.UTF_8)))) {
                throw new SecurityException("Bad webhook signature.");
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!key.equals(claims.getIssuer())) {
                throw new SecurityException("Webhook from another key.");
            }
            Date expires = claims.getExpirationTime();
            if (expires != null && expires.toInstant().isBefore(Instant.now().minusSeconds(60))) {
                throw new SecurityException("Expired webhook.");
            }
            String digest = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
            if (!MessageDigest.isEqual(digest.getBytes(StandardCharsets.UTF_8),
                    String.valueOf(claims.getClaim("sha256")).getBytes(StandardCharsets.UTF_8))) {
                throw new SecurityException("Webhook body doesn't match its signature.");
            }
        } catch (ParseException | JOSEException | NoSuchAlgorithmException e) {
            throw new SecurityException("Unreadable webhook.", e);
        }
        JsonNode event = json.readTree(body);
        return new Event(event.path("event").asString(""), event.path("room").path("name").asString(""),
                event.path("participant").path("identity").asString(""), event.path("participant").path("name").asString(""));
    }

    /** A signed webhook body, as LiveKit would send it: for tests. */
    String signWebhook(String body) {
        try {
            String digest = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(key).claim("sha256", digest)
                    .notBeforeTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String sign(String identity, String name, String metadata, Map<String, Object> video, Duration lifetime) {
        if (!ready()) {
            throw new IllegalStateException("LiveKit isn't configured.");
        }
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(key).notBeforeTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plus(lifetime))).claim("video", video);
        if (identity != null) {
            claims.subject(identity).jwtID(identity + ":" + now.toEpochMilli());
        }
        if (name != null) {
            claims.claim("name", name);
        }
        if (metadata != null) {
            claims.claim("metadata", metadata);
        }
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims.build());
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Couldn't sign a LiveKit pass.", e);
        }
    }

    /** One room-service call. A room that no longer exists is not an error: there is nothing left to do. */
    private JsonNode call(String method, Map<String, Object> body, String room) {
        if (!ready()) {
            return null;
        }
        Map<String, Object> grant = new LinkedHashMap<>();
        grant.put("room", room);
        grant.put("roomAdmin", true);
        grant.put("roomList", true);
        grant.put("roomCreate", true);
        String token = sign(null, null, null, grant, Duration.ofMinutes(2));
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + "/twirp/livekit.RoomService/" + method))
                .timeout(Duration.ofSeconds(6)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404 || response.body().contains("\"not_found\"")) {
                return null;
            }
            if (response.statusCode() >= 300) {
                log.warn("LiveKit {} for room {} answered {}: {}", method, room, response.statusCode(), response.body());
                throw new BusinessRuleException("MEET_VIDEO", "The video server refused that. Try again.");
            }
            return response.body().isBlank() ? null : json.readTree(response.body());
        } catch (java.io.IOException e) {
            log.warn("LiveKit {} for room {} failed: {}", method, room, e.getMessage());
            throw new BusinessRuleException("MEET_VIDEO", "The video server can't be reached right now. Try again in a moment.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted.");
        }
    }
}
