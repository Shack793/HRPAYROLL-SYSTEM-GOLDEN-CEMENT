package com.pms.finance.platform.security;

import com.pms.finance.platform.FinanceProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * The API is an OAuth2 resource server: every call carries a Keycloak access token. Nothing here
 * uses cookies, so CSRF protection is not needed; the Next.js BFF holds the browser session.
 * After the token is checked: staff without a second factor are refused when MFA is required, and
 * every caller is rate-limited. In production the actuator listens on its own port, reachable only from
 * the monitoring network, where health, info and Prometheus need no token.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, KeycloakJwtConverter converter, FinanceProperties properties,
                                    @Value("${server.port:8080}") int serverPort,
                                    @Value("${management.server.port:-1}") int managementPort) throws Exception {
        RequestMatcher monitoringPort = request -> managementPort > 0 && managementPort != serverPort
                && request.getLocalPort() == managementPort;
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(monitoringPort).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/api/v1/public/**",
                                "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/actuator/**").hasAuthority(Permission.SETTINGS_EDIT.authority())
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .addFilterAfter(new MfaEnforcementFilter(properties), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new RateLimitFilter(properties), MfaEnforcementFilter.class)
                .headers(h -> h
                        .referrerPolicy(r -> r.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .frameOptions(f -> f.deny()));
        return http.build();
    }
}
