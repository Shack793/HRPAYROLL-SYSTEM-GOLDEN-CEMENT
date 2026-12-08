package com.pms.finance.platform.security;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Development only: the local stack served through a tunnel signs people in on the tunnel's address, and Keycloak
 * stamps those tokens with that address as their issuer. FINANCE_EXTRA_ISSUERS (comma-separated) lists such
 * issuers to accept besides the configured one. Tokens must still be signed with the realm's keys, be in date and
 * name this API as their audience. Without the setting, Spring Boot's own token check applies unchanged.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("!'${FINANCE_EXTRA_ISSUERS:}'.isBlank()")
class ExtraIssuersConfig {

    @Bean
    JwtDecoder jwtDecoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
                          @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri:}") String jwkSetUri,
                          @Value("${spring.security.oauth2.resourceserver.jwt.audiences}") List<String> audiences,
                          @Value("${FINANCE_EXTRA_ISSUERS}") String extraIssuers) {
        Set<String> issuers = Arrays.stream(extraIssuers.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        issuers.add(issuer);
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(jwkSetUri.isBlank() ? issuer + "/protocol/openid-connect/certs" : jwkSetUri).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefault(),
                new JwtClaimValidator<String>(JwtClaimNames.ISS, issuers::contains),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, aud -> aud != null && aud.stream().anyMatch(audiences::contains))));
        return decoder;
    }
}
