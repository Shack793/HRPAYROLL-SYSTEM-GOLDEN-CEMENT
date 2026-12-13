package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * When a sign-in last proved who it is comes from Keycloak's {@code auth_time} (seconds since the epoch): a step-up with
 * the authenticator code moves it, a token refresh keeps it. A second factor counts as fresh for a window after it.
 */
class SecondFactorTimeTest {

    @Test
    void aStepUpCountsForTheWindowAfterItsSignInStep() {
        Instant at = Instant.parse("2026-12-09T10:00:00Z");
        CurrentUser stepped = CurrentUserProvider.fromJwt(jwt(Map.of("acr", "2", "auth_time", at.getEpochSecond())), Set.of());
        assertThat(stepped.authTime()).isEqualTo(at);
        assertThat(stepped.secondFactorUntil("2", Duration.ofMinutes(15))).isEqualTo(at.plus(Duration.ofMinutes(15)));

        // A password-only sign-in has no second factor, however recent.
        CurrentUser password = CurrentUserProvider.fromJwt(jwt(Map.of("acr", "1", "auth_time", at.getEpochSecond())), Set.of());
        assertThat(password.secondFactorUntil("2", Duration.ofMinutes(15))).isNull();

        // No auth_time, or a malformed one: nothing fresh.
        assertThat(CurrentUserProvider.fromJwt(jwt(Map.of("acr", "2")), Set.of()).secondFactorUntil("2", Duration.ofMinutes(15))).isNull();
        assertThat(CurrentUserProvider.fromJwt(jwt(Map.of("acr", "2", "auth_time", "soon")), Set.of()).authTime()).isNull();
    }

    private static Jwt jwt(Map<String, Object> claims) {
        Jwt.Builder b = Jwt.withTokenValue("t").header("alg", "none").subject("user-1").claim("preferred_username", "ama")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        claims.forEach(b::claim);
        return b.build();
    }
}
