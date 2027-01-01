package com.pms.finance.staff.internal;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keycloak's admin REST API for one realm, called as the {@code finance-admin} service account. The
 * account's token is cached until shortly before it expires. Keycloak's refusals become the API's own
 * problems: a clash is a conflict, a broken password rule is a business rule with Keycloak's words.
 */
@Component
class KeycloakDirectory implements IdentityDirectory {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST = new ParameterizedTypeReference<>() { };
    private static final int ALL = 2000;

    private final FinanceProperties.Identity config;
    private final RestClient http;
    private final JsonMapper json = JsonMapper.builder().build();
    private volatile String token;
    private volatile Instant tokenExpires = Instant.EPOCH;

    KeycloakDirectory(FinanceProperties properties) {
        this.config = properties.identity();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder().requestFactory(factory).baseUrl(config.adminUrl().replaceAll("/$", "")).build();
    }

    /* ------------------------------------------------------------------ people */

    @Override
    public List<Person> people() {
        List<Map<String, Object>> users = get("/users?briefRepresentation=false&first=0&max=" + ALL, LIST);
        return users.stream().filter(u -> !String.valueOf(u.get("username")).startsWith("service-account-"))
                .map(KeycloakDirectory::person).toList();
    }

    @Override
    public List<Person> withAttribute(String name, String value) {
        String q = java.net.URLEncoder.encode(name + ":" + value, StandardCharsets.UTF_8);
        List<Map<String, Object>> users = get("/users?briefRepresentation=false&exact=true&first=0&max=" + ALL + "&q=" + q, LIST);
        // Keycloak matches the attribute; the check here keeps a looser match by an older server from leaking anyone else.
        return users.stream().map(KeycloakDirectory::person).filter(p -> value.equals(p.attribute(name))).toList();
    }

    @Override
    public Optional<Person> person(String id) {
        try {
            Map<String, Object> u = get("/users/" + id + "?userProfileMetadata=false", MAP);
            return String.valueOf(u.get("username")).startsWith("service-account-") ? Optional.empty() : Optional.of(person(u));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Person> byEmail(String email) {
        String e = java.net.URLEncoder.encode(email, StandardCharsets.UTF_8);
        List<Map<String, Object>> users = get("/users?briefRepresentation=true&exact=true&first=0&max=5&email=" + e, LIST);
        return users.stream().filter(u -> !String.valueOf(u.get("username")).startsWith("service-account-"))
                .map(KeycloakDirectory::person).filter(p -> p.email() != null && p.email().equalsIgnoreCase(email)).findFirst();
    }

    @Override
    public Map<String, Set<String>> members(Collection<String> roles) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (String role : roles) {
            try {
                List<Map<String, Object>> users = get("/roles/" + role + "/users?briefRepresentation=true&first=0&max=" + ALL, LIST);
                out.put(role, users.stream().map(u -> String.valueOf(u.get("id"))).collect(Collectors.toSet()));
            } catch (NotFoundException e) {
                out.put(role, Set.of());
            }
        }
        return out;
    }

    @Override
    public Set<String> rolesOf(String id) {
        List<Map<String, Object>> roles = get("/users/" + id + "/role-mappings/realm", LIST);
        return roles.stream().map(r -> String.valueOf(r.get("name"))).collect(Collectors.toSet());
    }

    @Override
    public String create(NewPerson p) {
        Map<String, Object> rep = new LinkedHashMap<>();
        rep.put("username", p.username());
        rep.put("firstName", p.firstName());
        rep.put("lastName", p.lastName());
        rep.put("email", p.email());
        rep.put("emailVerified", true);
        rep.put("enabled", p.enabled());
        rep.put("requiredActions", p.requiredActions());
        rep.put("attributes", p.attributes());
        if (p.password() != null) {
            rep.put("credentials", List.of(Map.of("type", "password", "value", p.password(), "temporary", p.temporary())));
        }
        var response = http.post().uri("/admin/realms/{realm}/users", config.realm()).headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON).body(rep).retrieve().onStatus(HttpStatusCode::isError, this::fail)
                .toBodilessEntity();
        URI location = response.getHeaders().getLocation();
        if (location == null) {
            throw new IllegalStateException("Keycloak created the user but did not say where");
        }
        String path = location.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public void update(Person p) {
        Map<String, Object> rep = get("/users/" + p.id(), MAP);
        rep.put("firstName", p.firstName());
        rep.put("lastName", p.lastName());
        rep.put("email", p.email());
        rep.put("enabled", p.enabled());
        rep.put("requiredActions", p.requiredActions());
        rep.put("attributes", p.attributes());
        send("PUT", "/users/" + p.id(), rep);
    }

    @Override
    public void grant(String id, Collection<String> roles) {
        if (!roles.isEmpty()) {
            send("POST", "/users/" + id + "/role-mappings/realm", roleReps(roles));
        }
    }

    @Override
    public void revoke(String id, Collection<String> roles) {
        if (!roles.isEmpty()) {
            send("DELETE", "/users/" + id + "/role-mappings/realm", roleReps(roles));
        }
    }

    @Override
    public void delete(String id) {
        send("DELETE", "/users/" + id, null);
    }

    @Override
    public void sendActionsEmail(String id, List<String> actions, int lifespanSeconds) {
        // Through the web app's client, so the page after the last step links back to the PMS, not Keycloak's account page.
        try {
            send("PUT", "/users/" + id + "/execute-actions-email?client_id=finance-web&lifespan=" + lifespanSeconds, actions);
        } catch (RuntimeException e) {
            send("PUT", "/users/" + id + "/execute-actions-email?lifespan=" + lifespanSeconds, actions);
        }
    }

    @Override
    public void setPassword(String id, String password, boolean temporary) {
        send("PUT", "/users/" + id + "/reset-password", Map.of("type", "password", "value", password, "temporary", temporary));
    }

    @Override
    public List<Credential> credentials(String id) {
        return get("/users/" + id + "/credentials", LIST).stream().map(c -> new Credential(String.valueOf(c.get("id")),
                String.valueOf(c.get("type")), (String) c.get("userLabel"), instant(c.get("createdDate")))).toList();
    }

    @Override
    public void deleteCredential(String id, String credentialId) {
        send("DELETE", "/users/" + id + "/credentials/" + credentialId, null);
    }

    @Override
    public List<Session> sessions(String id) {
        return get("/users/" + id + "/sessions", LIST).stream().map(s -> {
            Object clients = s.get("clients");
            List<String> names = clients instanceof Map<?, ?> m ? m.values().stream().map(String::valueOf).toList() : List.of();
            return new Session(String.valueOf(s.get("id")), (String) s.get("ipAddress"), instant(s.get("start")),
                    instant(s.get("lastAccess")), names);
        }).toList();
    }

    @Override
    public void signOut(String id) {
        send("POST", "/users/" + id + "/logout", null);
    }

    @Override
    public Lockout lockout(String id) {
        Map<String, Object> b = get("/../../attack-detection/brute-force/users/" + id, MAP);
        Object ip = b.get("lastIPFailure");
        return new Lockout(Boolean.TRUE.equals(b.get("disabled")), number(b.get("numFailures")), instant(b.get("lastFailure")),
                ip == null || "n/a".equals(ip) ? null : String.valueOf(ip));
    }

    @Override
    public void unlock(String id) {
        send("DELETE", "/../../attack-detection/brute-force/users/" + id, null);
    }

    @Override
    public String selfId() {
        String[] parts = token().split("\\.");
        Map<String, Object> claims = json.readValue(java.util.Base64.getUrlDecoder().decode(parts[1]), Map.class);
        return String.valueOf(claims.get("sub"));
    }

    @Override
    public List<SignInEvent> events(Collection<String> types, Instant since, int max) {
        StringBuilder q = new StringBuilder("/events?first=0&max=").append(max)
                .append("&dateFrom=").append(java.time.LocalDate.ofInstant(since, java.time.ZoneOffset.UTC));
        types.forEach(t -> q.append("&type=").append(t));
        return get(q.toString(), LIST).stream().map(e -> {
            Object details = e.get("details");
            String username = details instanceof Map<?, ?> d && d.get("username") != null ? String.valueOf(d.get("username")) : null;
            return new SignInEvent(String.valueOf(e.get("type")), (String) e.get("userId"), username, instant(e.get("time")),
                    (String) e.get("ipAddress"), (String) e.get("error"));
        }).filter(e -> e.time() != null && !e.time().isBefore(since)).toList();
    }

    @Override
    public List<AdminChange> adminChanges(Instant since, int max) {
        String q = "/admin-events?first=0&max=" + max + "&dateFrom=" + java.time.LocalDate.ofInstant(since, java.time.ZoneOffset.UTC);
        return get(q, LIST).stream().map(e -> {
            Map<?, ?> auth = e.get("authDetails") instanceof Map<?, ?> m ? m : Map.of();
            return new AdminChange(instant(e.get("time")), String.valueOf(e.get("operationType")), String.valueOf(e.get("resourceType")),
                    (String) e.get("resourcePath"), (String) auth.get("clientId"), (String) auth.get("userId"), (String) auth.get("ipAddress"));
        }).filter(e -> e.time() != null && !e.time().isBefore(since)).toList();
    }

    /* ------------------------------------------------------------------ plumbing */

    private List<Map<String, Object>> roleReps(Collection<String> roles) {
        Map<String, Map<String, Object>> byName = get("/roles?briefRepresentation=true&first=0&max=" + ALL, LIST).stream()
                .collect(Collectors.toMap(r -> String.valueOf(r.get("name")), Function.identity()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String role : roles) {
            Map<String, Object> rep = byName.get(role);
            if (rep == null) {
                throw new BusinessRuleException("UNKNOWN_ROLE", "The role " + role + " does not exist in Keycloak.");
            }
            out.add(Map.of("id", rep.get("id"), "name", rep.get("name")));
        }
        return out;
    }

    private <T> T get(String path, ParameterizedTypeReference<T> type) {
        return http.get().uri(realmPath(path)).headers(h -> h.setBearerAuth(token())).retrieve()
                .onStatus(HttpStatusCode::isError, this::fail).body(type);
    }

    private void send(String method, String path, Object body) {
        var spec = http.method(org.springframework.http.HttpMethod.valueOf(method)).uri(realmPath(path)).headers(h -> h.setBearerAuth(token()));
        if (body != null) {
            spec = spec.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        spec.retrieve().onStatus(HttpStatusCode::isError, this::fail).toBodilessEntity();
    }

    /** {@code /users/..} is under the realm; {@code /../../attack-detection/..} is the realm's sibling resource. */
    private URI realmPath(String path) {
        String base = config.adminUrl().replaceAll("/$", "") + "/admin/realms/" + config.realm();
        String full = path.startsWith("/../../") ? base + "/" + path.substring("/../../".length()) : base + path;
        return URI.create(full);
    }

    private synchronized String token() {
        if (token != null && Instant.now().isBefore(tokenExpires)) {
            return token;
        }
        if (config.clientSecret() == null || config.clientSecret().isBlank()) {
            throw new BusinessRuleException("IDENTITY_NOT_CONFIGURED",
                    "Staff management is not configured: set KEYCLOAK_ADMIN_CLIENT_SECRET for the finance-admin client.");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", config.clientId());
        form.add("client_secret", config.clientSecret());
        Map<String, Object> response;
        try {
            response = http.post().uri("/realms/{realm}/protocol/openid-connect/token", config.realm())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(MAP);
        } catch (RuntimeException e) {
            throw new BusinessRuleException("IDENTITY_UNAVAILABLE", "The sign-in service (Keycloak) could not be reached. Try again shortly.");
        }
        token = String.valueOf(response.get("access_token"));
        tokenExpires = Instant.now().plusSeconds(Math.max(30, number(response.get("expires_in")) - 30));
        return token;
    }

    private void fail(org.springframework.http.HttpRequest request, ClientHttpResponse response) throws java.io.IOException {
        int status = response.getStatusCode().value();
        String body = StreamUtils.copyToString(response.getBody(), StandardCharsets.UTF_8);
        String message = message(body);
        if (status == 401) {
            token = null;
        }
        switch (status) {
            case 404 -> throw new NotFoundException("That person");
            case 409 -> throw new ConflictException(message != null ? friendly(message) : "Someone already has that username or email.");
            case 400 -> throw new BusinessRuleException("IDENTITY_REJECTED", message != null ? friendly(message) : "Keycloak refused the change.");
            case 401, 403 -> throw new BusinessRuleException("IDENTITY_FORBIDDEN",
                    "The finance-admin service account is not allowed to manage users. Check its realm-management roles.");
            default -> throw new BusinessRuleException("IDENTITY_UNAVAILABLE", "The sign-in service answered " + status + ". Try again shortly.");
        }
    }

    private String message(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> m = json.readValue(body, new tools.jackson.core.type.TypeReference<HashMap<String, Object>>() { });
            Object v = m.getOrDefault("errorMessage", m.getOrDefault("error_description", m.get("error")));
            return v == null ? null : String.valueOf(v);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Keycloak's message keys and English sentences, in the words the admin screen uses. */
    private static String friendly(String m) {
        if (m.contains("same username")) {
            return "Someone already has that username.";
        }
        if (m.contains("same email")) {
            return "Someone already uses that email address.";
        }
        if (m.toLowerCase().contains("password is not allowed") || m.contains("invalidPasswordBlacklistedMessage")) {
            return "That password is too common and easy to guess. Choose another.";
        }
        if (m.toLowerCase().contains("password")) {
            return m.replace("Invalid password: ", "The password does not meet the policy: ");
        }
        return m;
    }

    private static Person person(Map<String, Object> u) {
        @SuppressWarnings("unchecked")
        Map<String, List<String>> attributes = u.get("attributes") instanceof Map<?, ?> a ? new LinkedHashMap<>((Map<String, List<String>>) a) : new LinkedHashMap<>();
        @SuppressWarnings("unchecked")
        List<String> actions = u.get("requiredActions") instanceof List<?> l ? new ArrayList<>((List<String>) l) : new ArrayList<>();
        return new Person(String.valueOf(u.get("id")), String.valueOf(u.get("username")), (String) u.get("firstName"),
                (String) u.get("lastName"), (String) u.get("email"), Boolean.TRUE.equals(u.get("enabled")),
                instant(u.get("createdTimestamp")), actions, attributes, Boolean.TRUE.equals(u.get("totp")));
    }

    private static Instant instant(Object millis) {
        return millis instanceof Number n && n.longValue() > 0 ? Instant.ofEpochMilli(n.longValue()) : null;
    }

    private static int number(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }
}
