// Logs refused authorizations and failed authentications at WARN with who, what and the request id.
package com.pms.finance.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class SecurityEventsLog {

    private static final Logger log = LoggerFactory.getLogger(SecurityEventsLog.class);

    @EventListener
    void denied(AuthorizationDeniedEvent<?> event) {
        Authentication auth = event.getAuthentication().get();
        String who = auth instanceof JwtAuthenticationToken token ? token.getName() : "anonymous";
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            log.warn("Authorization denied for {}: {} {} (request {})", who, request.getMethod(), request.getRequestURI(),
                    MDC.get("requestId"));
        } else {
            log.warn("Authorization denied for {} (request {})", who, MDC.get("requestId"));
        }
    }

    AuthenticationEntryPoint entryPoint() {
        BearerTokenAuthenticationEntryPoint delegate = new BearerTokenAuthenticationEntryPoint();
        return (HttpServletRequest request, HttpServletResponse response, AuthenticationException e) -> {
            log.warn("Authentication failed for anonymous: {} {} (request {}): {}", request.getMethod(), request.getRequestURI(),
                    MDC.get("requestId"), e.getClass().getSimpleName());
            delegate.commence(request, response, e);
        };
    }
}
