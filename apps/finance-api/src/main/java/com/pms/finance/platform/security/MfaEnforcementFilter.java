package com.pms.finance.platform.security;

import com.pms.finance.platform.FinanceProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * With {@code finance.security.require-mfa}, staff must have signed in with a second factor: a request
 * from a person holding any role other than customer, whose token's {@code acr} is below the step-up
 * level, is refused with {@code MFA_REQUIRED}. The web app answers that by sending the person to
 * Keycloak for their authenticator code (or to set one up). Customers and service accounts pass.
 */
public class MfaEnforcementFilter extends OncePerRequestFilter {

    private final FinanceProperties.Security security;

    public MfaEnforcementFilter(FinanceProperties properties) {
        this.security = properties.security();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !security.requireMfa();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken) {
            CurrentUser user = CurrentUserProvider.current();
            if (needsSecondFactor(user, security.stepUpAcr())) {
                Problems.write(response, HttpServletResponse.SC_FORBIDDEN, "Second factor required",
                        "Your organisation requires an authenticator code at sign-in. Sign in again to continue.", "MFA_REQUIRED");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    static boolean needsSecondFactor(CurrentUser user, String level) {
        boolean staff = !user.service() && user.roles().stream().anyMatch(r -> Roles.ALL.contains(r) && !Roles.CUSTOMER.equals(r));
        return staff && user.acr().compareTo(level) < 0;
    }
}
