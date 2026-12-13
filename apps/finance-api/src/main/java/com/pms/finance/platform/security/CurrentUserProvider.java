package com.pms.finance.platform.security;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Reads the acting user from the security context; jobs and listeners act as the system. */
public final class CurrentUserProvider {

    private static final ThreadLocal<CurrentUser> OVERRIDE = new ThreadLocal<>();

    private CurrentUserProvider() {
    }

    public static CurrentUser current() {
        CurrentUser forced = OVERRIDE.get();
        if (forced != null) {
            return forced;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            return fromJwt(token.getToken(), KeycloakJwtConverter.roles(token.getToken()));
        }
        return CurrentUser.SYSTEM;
    }

    /** Runs {@code work} as the given actor (for example a named system job). */
    public static <T> T runAs(CurrentUser user, Supplier<T> work) {
        CurrentUser previous = OVERRIDE.get();
        OVERRIDE.set(user);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                OVERRIDE.remove();
            } else {
                OVERRIDE.set(previous);
            }
        }
    }

    public static void runAs(CurrentUser user, Runnable work) {
        runAs(user, () -> {
            work.run();
            return null;
        });
    }

    static CurrentUser fromJwt(Jwt jwt, Set<String> roles) {
        String username = firstNonBlank(jwt.getClaimAsString("preferred_username"), jwt.getSubject());
        String name = firstNonBlank(jwt.getClaimAsString("name"), username);
        String clientId = firstNonBlank(jwt.getClaimAsString("azp"), jwt.getClaimAsString("client_id"));
        boolean service = username != null && username.startsWith("service-account-");
        UUID customerId = null;
        Object cid = jwt.getClaims().get("customer_id");
        if (cid instanceof String s && !s.isBlank()) {
            try {
                customerId = UUID.fromString(s);
            } catch (IllegalArgumentException ignored) {
                // a malformed attribute simply gives no portal access
            }
        } else if (cid instanceof List<?> list && !list.isEmpty()) {
            try {
                customerId = UUID.fromString(String.valueOf(list.getFirst()));
            } catch (IllegalArgumentException ignored) {
                // see above
            }
        }
        return new CurrentUser(jwt.getSubject(), username, name, jwt.getClaimAsString("email"), roles,
                RoleGrants.permissionsFor(roles), scopes(jwt), customerId, clientId,
                firstNonBlank(jwt.getClaimAsString("acr"), "0"), service, authTime(jwt));
    }

    /** Keycloak's {@code auth_time}: seconds since the epoch, when this sign-in last asked for a password, code or key. */
    static Instant authTime(Jwt jwt) {
        try {
            return jwt.hasClaim("auth_time") ? jwt.getClaimAsInstant("auth_time") : null;
        } catch (RuntimeException e) {
            return null; // a malformed claim counts as no recent sign-in
        }
    }

    static Set<String> scopes(Jwt jwt) {
        Object scope = jwt.getClaims().get("scope");
        Set<String> out = new HashSet<>(KeycloakJwtConverter.integrationScopes(jwt));
        if (scope instanceof String s) {
            for (String part : s.split(" ")) {
                if (!part.isBlank()) {
                    out.add(part);
                }
            }
        } else if (scope instanceof Collection<?> c) {
            c.forEach(v -> out.add(String.valueOf(v)));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Set<String> claimRoles(Map<String, Object> holder) {
        if (holder == null) {
            return Set.of();
        }
        Object roles = holder.get("roles");
        return roles instanceof Collection<?> c ? new HashSet<>((Collection<String>) c) : Set.of();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
