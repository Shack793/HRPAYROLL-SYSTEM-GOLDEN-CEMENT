// Writes every state-changing and every refused API call to the request log after the response is produced.
package com.pms.finance.platform.audit;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

public class RequestLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);
    private static final Set<String> READ_ONLY = Set.of("GET", "HEAD", "OPTIONS");
    private static final String ANONYMOUS_COMPLAINTS = "/api/v1/portal/complaints";

    private final JdbcClient jdbc;

    public RequestLogFilter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/v1/") || path.equals("/api/v1/live/stream")
                || (path.startsWith("/api/v1/driver/trips/") && path.endsWith("/positions"))
                // An anonymous complaint: logging the call would say who sent it.
                || ("POST".equals(request.getMethod()) && path.equals(ANONYMOUS_COMPLAINTS));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            int status = response.getStatus();
            if (!READ_ONLY.contains(request.getMethod()) || status == 401 || status == 403 || status == 429) {
                record(request, status, (System.nanoTime() - started) / 1_000_000);
            }
        }
    }

    private void record(HttpServletRequest request, int status, long millis) {
        try {
            String id = null;
            String name = null;
            String roles = null;
            String client = null;
            if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken) {
                CurrentUser user = CurrentUserProvider.current();
                id = user.id();
                name = user.label();
                roles = String.join(",", new TreeSet<>(user.roles()));
                client = user.clientId();
            }
            jdbc.sql("""
                    INSERT INTO platform.request_log (actor_id, actor_name, roles, client_id, method, path, status, duration_ms, ip, user_agent, request_id)
                    VALUES (:actor, :name, :roles, :client, :method, :path, :status, :millis, :ip, :agent, :requestId)""")
                    .param("actor", id)
                    .param("name", name)
                    .param("roles", roles)
                    .param("client", client)
                    .param("method", request.getMethod())
                    .param("path", cut(request.getRequestURI(), 300))
                    .param("status", status)
                    .param("millis", (int) Math.min(millis, Integer.MAX_VALUE))
                    .param("ip", request.getRemoteAddr())
                    .param("agent", cut(request.getHeader("User-Agent"), 200))
                    .param("requestId", MDC.get("requestId"))
                    .update();
        } catch (RuntimeException e) {
            log.warn("Request log write failed: {}", e.getMessage());
        }
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
