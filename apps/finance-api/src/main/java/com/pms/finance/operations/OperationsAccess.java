// Rules every plant module shares: who is acting, who may decide a request, and plain checks on typed values.
package com.pms.finance.operations;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class OperationsAccess {

    private final FinanceProperties.Security security;

    public OperationsAccess(FinanceProperties properties) {
        this.security = properties.security();
    }

    public CurrentUser user() {
        return CurrentUserProvider.current();
    }

    public void require(Permission permission, String doing) {
        if (!user().has(permission)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to " + doing + ".");
        }
    }

    public CurrentUser approver(String requestedBy) {
        return decider(Permission.OPERATIONS_APPROVE, requestedBy, "operations supervisor");
    }

    public CurrentUser decider(Permission permission, String requestedBy, String who) {
        CurrentUser u = user();
        if (!u.has(permission)) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the " + who + " decides this.");
        }
        if (requestedBy != null && requestedBy.equals(u.id())) {
            throw new BusinessRuleException("OWN_REQUEST", "Someone else has to decide your own request.");
        }
        if (security.requireStepUp() && !u.isSystem() && u.acr().compareTo(security.stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before deciding.");
        }
        return u;
    }

    public static String regKey(String reg) {
        return reg == null ? null : reg.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    public static String text(String value, int max, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        if (v.length() > max) {
            throw new BusinessRuleException("TOO_LONG", field + " can be at most " + max + " characters.");
        }
        if (v.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
            throw new BusinessRuleException("BAD_TEXT", field + " contains characters that are not allowed.");
        }
        return v;
    }

    public static String requiredText(String value, int max, String message) {
        String v = text(value, max, "This");
        if (v == null) {
            throw new BusinessRuleException("REQUIRED", message);
        }
        return v;
    }

    public static BigDecimal positive(BigDecimal value, BigDecimal max, String message) {
        if (value == null || value.signum() <= 0 || value.compareTo(max) > 0 || value.stripTrailingZeros().scale() > 3) {
            throw new BusinessRuleException("BAD_QUANTITY", message);
        }
        return value;
    }
}
