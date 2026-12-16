package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.pms.finance.platform.FinanceClock;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class WalletConfirmationProofTest {
    private final Instant now = Instant.parse("2026-12-12T10:00:00Z");
    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private final FinanceClock clock = mock(FinanceClock.class);
    private final WalletConfirmationProof proof = new WalletConfirmationProof(decoder, clock);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private Jwt.Builder token(String subject, String sid) {
        return Jwt.withTokenValue("signed").header("alg", "RS256").issuer("https://id.example/realms/pms")
                .subject(subject).audience(java.util.List.of("finance-api")).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("sid", sid).claim("azp", "finance-web");
    }
    private Jwt.Builder wallet() {
        return token("user", "session").claim("typ", "pms-wallet-confirmation").claim("purpose", "wallet-payment");
    }
    @BeforeEach void setup() {
        when(clock.instant()).thenReturn(now);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token("user", "session").claim("acr", "1").build()));
        request.addHeader("x-wallet-confirmation", "signed");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
    @AfterEach void cleanup() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }
    @Test void signedSessionBoundProofWorksWithoutChangingAccessTokenStrength() {
        when(decoder.decode("signed")).thenReturn(wallet().build());
        assertThat(proof.until(15)).isEqualTo(now.plusSeconds(900));
        assertThat(proof.until(5)).isEqualTo(now.plusSeconds(300));
        assertThat(((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication()).getToken().getClaimAsString("acr")).isEqualTo("1");
    }
    @Test void anotherUserOrAnotherSessionCannotReuseConfirmation() {
        when(decoder.decode("signed")).thenReturn(wallet().subject("other").build());
        assertThat(proof.until(15)).isNull();
        when(decoder.decode("signed")).thenReturn(wallet().claim("sid", "other-session").build());
        assertThat(proof.until(15)).isNull();
    }
    @Test void expiredWrongPurposeAndFutureDatedProofAreRefused() {
        when(decoder.decode("signed")).thenReturn(wallet().issuedAt(now.minusSeconds(901)).expiresAt(now.minusSeconds(1)).build());
        assertThat(proof.until(15)).isNull();
        when(decoder.decode("signed")).thenReturn(wallet().claim("purpose", "approval").build());
        assertThat(proof.until(15)).isNull();
        when(decoder.decode("signed")).thenReturn(wallet().issuedAt(now.plusSeconds(60)).build());
        assertThat(proof.until(15)).isNull();
    }
    @Test void forgedUnsignedOrMissingProofIsRefused() {
        when(decoder.decode("signed")).thenThrow(new JwtException("Invalid signature"));
        assertThat(proof.until(15)).isNull();
        request.removeHeader("x-wallet-confirmation");
        assertThat(proof.until(15)).isNull();
    }
}
