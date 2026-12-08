package com.pms.finance.platform.security;

import java.util.Set;
import java.util.UUID;

/**
 * Who is acting: a person signed in through Keycloak, another module's service account, or the
 * system itself (scheduled jobs and event listeners).
 *
 * @param customerId set for portal users: the only customer account they may see
 * @param clientId   the OAuth client (finance-web, inventory-service, ...)
 * @param acr        authentication strength from Keycloak; "2" or higher means a second factor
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
        boolean service) {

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

    public boolean isSystem() {
        return "system".equals(id);
    }
}
