// Proves the request log records changes and refusals with their actor, skips plain reads, and can never be rewritten.
package com.pms.finance.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.audit.RequestLogFilter;
import com.pms.finance.platform.security.Roles;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {"finance.security.rate-limit.per-user=2", "finance.security.require-mfa=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestLogIntegrationTest {

    private static final String RUN = java.util.UUID.randomUUID().toString().substring(0, 8);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    FilterChainProxy chain;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aChangeIsLoggedWithItsStatusAndActor() throws Exception {
        signIn();
        call("POST", "/api/v1/rl-test/" + RUN + "/post-ok", 201);
        Map<String, Object> row = jdbc.sql("SELECT * FROM platform.request_log WHERE path = '/api/v1/rl-test/" + RUN + "/post-ok'").query().singleRow();
        assertThat(row.get("status")).isEqualTo(201);
        assertThat(row.get("method")).isEqualTo("POST");
        assertThat(row.get("actor_id")).isEqualTo("rl-user");
        assertThat(row.get("actor_name")).isEqualTo("Ama Test");
        assertThat(row.get("roles")).isEqualTo(Roles.CASHIER);
        assertThat(row.get("ip")).isEqualTo("203.0.113.9");
    }

    @Test
    void aSuccessfulReadIsNotLoggedButARefusedOneIs() throws Exception {
        signIn();
        call("GET", "/api/v1/rl-test/" + RUN + "/get-ok", 200);
        call("GET", "/api/v1/rl-test/" + RUN + "/get-forbidden", 403);
        SecurityContextHolder.clearContext();
        call("GET", "/api/v1/rl-test/" + RUN + "/get-anonymous", 401);
        List<String> paths = jdbc.sql("SELECT path FROM platform.request_log WHERE path LIKE '/api/v1/rl-test/" + RUN + "/get-%' ORDER BY id")
                .query(String.class).list();
        assertThat(paths).containsExactly("/api/v1/rl-test/" + RUN + "/get-forbidden", "/api/v1/rl-test/" + RUN + "/get-anonymous");
        assertThat(jdbc.sql("SELECT actor_id FROM platform.request_log WHERE path = '/api/v1/rl-test/" + RUN + "/get-anonymous'")
                .query(String.class).optional()).isEmpty();
    }

    @Test
    void liveStreamsAndDriverPositionsAreLeftOut() throws Exception {
        call("POST", "/api/v1/driver/trips/rl-" + RUN + "/positions", 204);
        assertThat(jdbc.sql("SELECT count(*) FROM platform.request_log WHERE path = '/api/v1/driver/trips/rl-" + RUN + "/positions'")
                .query(Long.class).single()).isZero();
    }

    @Test
    void loggedRowsCannotBeChangedOrRemoved() throws Exception {
        call("POST", "/api/v1/rl-test/" + RUN + "/immutable", 200);
        assertThatThrownBy(() -> jdbc.sql("UPDATE platform.request_log SET status = 200").update())
                .hasMessageContaining("request log rows are never changed");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM platform.request_log").update())
                .hasMessageContaining("request log rows are never changed");
    }

    @Test
    void theFiltersRunInTheOrderBearerRequestLogMfaRateLimit() {
        List<String> names = chain.getFilterChains().get(0).getFilters().stream().map(f -> f.getClass().getSimpleName()).toList();
        assertThat(names.indexOf("BearerTokenAuthenticationFilter")).isGreaterThanOrEqualTo(0)
                .isLessThan(names.indexOf("RequestLogFilter"));
        assertThat(names.indexOf("RequestLogFilter")).isLessThan(names.indexOf("MfaEnforcementFilter"));
        assertThat(names.indexOf("MfaEnforcementFilter")).isLessThan(names.indexOf("RateLimitFilter"));
    }

    @Test
    void aRateLimitedRequestIsLoggedWithItsActor() throws Exception {
        String user = "rl-limited-" + RUN;
        String path = "/api/v1/rl-test/" + RUN + "/limited";
        for (int i = 0; i < 3; i++) {
            mvc.perform(get(path).with(jwt().jwt(b -> b.subject(user).claim("preferred_username", "kojo")
                    .claim("realm_access", Map.of("roles", List.of(Roles.CUSTOMER))).claim("acr", "1"))));
        }
        Map<String, Object> row = jdbc.sql("SELECT status, actor_id FROM platform.request_log WHERE path = :p").param("p", path)
                .query().singleRow();
        assertThat(row.get("status")).isEqualTo(429);
        assertThat(row.get("actor_id")).isEqualTo(user);
    }

    @Test
    void aSecondFactorRefusalIsLoggedWithItsActor() throws Exception {
        String user = "rl-mfa-" + RUN;
        String path = "/api/v1/rl-test/" + RUN + "/mfa";
        mvc.perform(get(path).with(jwt().jwt(b -> b.subject(user).claim("preferred_username", "ama")
                .claim("realm_access", Map.of("roles", List.of(Roles.CASHIER))).claim("acr", "1"))));
        Map<String, Object> row = jdbc.sql("SELECT status, actor_id FROM platform.request_log WHERE path = :p").param("p", path)
                .query().singleRow();
        assertThat(row.get("status")).isEqualTo(403);
        assertThat(row.get("actor_id")).isEqualTo(user);
    }

    private void call(String method, String path, int status) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("203.0.113.9");
        request.addHeader("User-Agent", "rl-test");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RequestLogFilter(jdbc).doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(status));
    }

    private static void signIn() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("rl-user").claim("preferred_username", "ama")
                .claim("name", "Ama Test").claim("azp", "finance-web").claim("realm_access", Map.of("roles", List.of(Roles.CASHIER)))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
