package com.pms.finance.platform.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Who is acting: a person signed in through Keycloak, another module's service account, or the
 * system itself (scheduled jobs and event listeners).
 *
 * @param customerId set for portal users: the only customer account they may see
 * @param clientId   the OAuth client (finance-web, inventory-service, ...)
 * @param acr        authentication strength from Keycloak; "2" or higher means a second factor
 * @param authTime   when they last proved who they are (Keycloak's {@code auth_time}): a step-up moves it, a token
 *                   refresh doesn't; null for service accounts and the system
 */
public record CurrentUser(
        String id,
        String username,
        String displayName,
        String email,
        Set<String> roles,
        Set<Permission> permissions,
        Set<String> scopes,
        UUID customerId,
        String clientId,
        String acr,
        boolean service,
        Instant authTime) {

    /** Without the time of sign-in: service accounts, the system, tests. */
    public CurrentUser(String id, String username, String displayName, String email, Set<String> roles, Set<Permission> permissions,
                       Set<String> scopes, UUID customerId, String clientId, String acr, boolean service) {
        this(id, username, displayName, email, roles, permissions, scopes, customerId, clientId, acr, service, null);
    }

    public static final CurrentUser SYSTEM = new CurrentUser("system", "system", "System", null, Set.of(),
            Set.of(Permission.values()), Set.of(), null, "finance-api", "0", true);

    public static CurrentUser system(String name) {
        return new CurrentUser("system", "system", name, null, Set.of(), Set.of(Permission.values()), Set.of(), null,
                "finance-api", "0", true);
    }

    public boolean has(Permission permission) {
        return permissions.contains(permission);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasScope(String scope) {
        return scopes.contains(scope);
    }

    public String label() {
        return displayName != null && !displayName.isBlank() ? displayName : username;
    }

    /**
     * Until when their second factor counts as fresh: {@code window} after the sign-in step that included it
     * (an authenticator code or a passkey, Keycloak level {@code acr} or higher). Null when this sign-in has none.
     */
    public Instant secondFactorUntil(String level, Duration window) {
        if (authTime == null || acr == null || level == null || acr.compareTo(level) < 0) {
            return null;
        }
        return authTime.plus(window);
    }

    public boolean isSystem() {
        return "system".equals(id);
    }
}
