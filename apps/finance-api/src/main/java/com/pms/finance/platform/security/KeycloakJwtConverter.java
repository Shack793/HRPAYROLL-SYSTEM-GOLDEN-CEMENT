package com.pms.finance.platform.security;

import com.pms.finance.platform.FinanceProperties;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Turns a Keycloak access token into authorities: {@code ROLE_x} for realm roles (and roles on the
 * finance-api client), {@code PERM_x} for each permission those roles grant, and {@code SCOPE_x}
 * for OAuth scopes (used by other modules' service accounts).
 */
@Component
public class KeycloakJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private static String clientId = "finance-api";

    public KeycloakJwtConverter(FinanceProperties properties) {
        clientId = properties.security().clientId();
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Set<String> roles = roles(jwt);
        List<GrantedAuthority> authorities = new ArrayList<>();
        roles.forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r)));
        RoleGrants.permissionsFor(roles).forEach(p -> authorities.add(new SimpleGrantedAuthority(p.authority())));
        CurrentUserProvider.scopes(jwt).forEach(s -> authorities.add(new SimpleGrantedAuthority("SCOPE_" + s)));
        String name = jwt.getClaimAsString("preferred_username");
        return new JwtAuthenticationToken(jwt, authorities, name != null ? name : jwt.getSubject());
    }

    @SuppressWarnings("unchecked")
    static Set<String> roles(Jwt jwt) {
        Set<String> roles = new HashSet<>(CurrentUserProvider.claimRoles(jwt.getClaimAsMap("realm_access")));
        Map<String, Object> resourceAccess = jwt.getClaimAsMap("resource_access");
        if (resourceAccess != null && resourceAccess.get(clientId) instanceof Map<?, ?> client) {
            roles.addAll(CurrentUserProvider.claimRoles((Map<String, Object>) client));
        }
        roles.retainAll(Roles.ALL);
        return roles;
    }

    /**
     * Integration grants: roles on the finance-api client held by other modules' service accounts
     * ("billable-events.write", "credit-check", ...), exposed as scopes {@code finance.<role>}.
     */
    @SuppressWarnings("unchecked")
    static Set<String> integrationScopes(Jwt jwt) {
        Set<String> out = new HashSet<>();
        Map<String, Object> resourceAccess = jwt.getClaimAsMap("resource_access");
        if (resourceAccess != null && resourceAccess.get(clientId) instanceof Map<?, ?> client) {
            for (String r : CurrentUserProvider.claimRoles((Map<String, Object>) client)) {
                if (!Roles.ALL.contains(r)) {
                    out.add("finance." + r);
                }
            }
        }
        return out;
    }
}
