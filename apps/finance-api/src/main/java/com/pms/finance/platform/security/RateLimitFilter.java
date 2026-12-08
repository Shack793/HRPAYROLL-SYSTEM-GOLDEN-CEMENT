package com.pms.finance.platform.security;

import com.pms.finance.platform.FinanceProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Requests per minute: per signed-in person, per service account (another module) and per address for
 * everything else (the public document check and account links, and failed sign-ins). Over the limit
 * the caller gets 429 with Retry-After. JSON bodies over the configured size are refused with 413.
 * Counted per instance; behind several instances the reverse proxy's limits still apply as a whole.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final FinanceProperties.RateLimit limits;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimitFilter(FinanceProperties properties) {
        this(properties.security().rateLimit(), System::currentTimeMillis);
    }

    RateLimitFilter(FinanceProperties.RateLimit limits, LongSupplier clock) {
        this.limits = limits;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !limits.enabled() || request.getRequestURI().startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String type = request.getContentType();
        if (type != null && type.contains("json") && request.getContentLengthLong() > limits.maxJsonBytes()) {
            Problems.write(response, 413, "Too large", "The request is larger than the API accepts.", "PAYLOAD_TOO_LARGE");
            return;
        }
        String key;
        int limit;
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken) {
            CurrentUser user = CurrentUserProvider.current();
            key = user.service() ? "svc:" + user.clientId() : "user:" + user.id();
            limit = user.service() ? limits.perService() : limits.perUser();
        } else {
            key = "ip:" + request.getRemoteAddr();
            limit = limits.perAddress();
        }
        long now = clock.getAsLong();
        long minute = now / 60_000;
        Window w = windows.compute(key, (k, old) -> old == null || old.minute != minute ? new Window(minute) : old);
        int used = w.count.incrementAndGet();
        response.setHeader("RateLimit-Limit", String.valueOf(limit));
        response.setHeader("RateLimit-Remaining", String.valueOf(Math.max(0, limit - used)));
        if (windows.size() > 20_000) {
            windows.entrySet().removeIf(e -> e.getValue().minute < minute);
        }
        if (used > limit) {
            long retry = Math.max(1, 60 - (now / 1000) % 60);
            response.setHeader("Retry-After", String.valueOf(retry));
            if (used == limit + 1) {
                log.warn("Rate limit reached for {} ({} requests a minute)", key, limit);
            }
            Problems.write(response, 429, "Too many requests", "Too many requests in a short time. Try again in " + retry + " seconds.",
                    "RATE_LIMITED");
            return;
        }
        chain.doFilter(request, response);
    }

    private static final class Window {
        final long minute;
        final AtomicInteger count = new AtomicInteger();

        Window(long minute) {
            this.minute = minute;
        }
    }
}
