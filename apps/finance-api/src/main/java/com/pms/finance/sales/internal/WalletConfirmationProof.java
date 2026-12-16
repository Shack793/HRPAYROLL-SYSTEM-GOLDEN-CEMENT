package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** A wallet-only proof signed by Keycloak; neither a browser flag nor an elevated access token. */
@Component
class WalletConfirmationProof {
    private final JwtDecoder decoder;
    private final FinanceClock clock;

    WalletConfirmationProof(JwtDecoder decoder, FinanceClock clock) {
        this.decoder = decoder;
        this.clock = clock;
    }

    Instant until(int minutes) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request)
                || !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken authentication)) return null;
        String encoded = request.getRequest().getHeader("x-wallet-confirmation");
        if (encoded == null || encoded.isBlank() || encoded.length() > 16000) return null;
        try {
            Jwt proof = decoder.decode(encoded); // The normal realm signature, issuer, audience and expiry validators apply.
            Jwt access = authentication.getToken();
            String sid = access.getClaimAsString("sid");
            if (sid == null || !sid.equals(proof.getClaimAsString("sid"))
                    || !Objects.equals(access.getSubject(), proof.getSubject())
                    || !Objects.equals(access.getIssuer(), proof.getIssuer())
                    || !"finance-web".equals(access.getClaimAsString("azp"))
                    || !"finance-web".equals(proof.getClaimAsString("azp"))
                    || !"wallet-payment".equals(proof.getClaimAsString("purpose"))
                    || !"pms-wallet-confirmation".equals(proof.getClaimAsString("typ"))
                    || !proof.getAudience().contains("finance-api")
                    || proof.getIssuedAt() == null || proof.getExpiresAt() == null
                    || proof.getIssuedAt().isAfter(clock.instant().plusSeconds(30))) return null;
            Instant until = proof.getIssuedAt().plus(Duration.ofMinutes(minutes));
            if (until.isAfter(proof.getExpiresAt())) until = proof.getExpiresAt();
            return until.isAfter(clock.instant()) ? until : null;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
}
