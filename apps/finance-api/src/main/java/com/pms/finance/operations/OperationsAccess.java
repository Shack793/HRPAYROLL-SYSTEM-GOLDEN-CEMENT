package com.pms.finance.operations;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * The rules every plant module shares. An exception (a typed weight, a stored tare, a stock adjustment,
 * a count, a bill of quantities, a production loss) is decided by the operations supervisor, never by
 * the person who raised it, and with a fresh second factor when the installation requires one.
 */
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

    /** The person deciding {@code requestedBy}'s request: the operations supervisor, not the requester. */
    public CurrentUser approver(String requestedBy) {
        CurrentUser u = user();
        if (!u.has(Permission.OPERATIONS_APPROVE)) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the operations supervisor decides this.");
        }
        if (requestedBy != null && requestedBy.equals(u.id())) {
            throw new BusinessRuleException("OWN_REQUEST", "Someone else has to decide your own request.");
        }
        if (security.requireStepUp() && !u.isSystem() && u.acr().compareTo(security.stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before deciding.");
        }
        return u;
    }

    /** A registration compared without spaces or dashes, in capitals: "GR 4410-24" and "gr441024" are the same truck. */
    public static String regKey(String reg) {
        return reg == null ? null : reg.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    /** Trimmed text, or null when blank; refused when longer than {@code max}. */
    public static String text(String value, int max, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        if (v.length() > max) {
            throw new BusinessRuleException("TOO_LONG", field + " can be at most " + max + " characters.");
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

    /** A positive quantity no bigger than {@code max}, with at most three decimals. */
    public static BigDecimal positive(BigDecimal value, BigDecimal max, String message) {
        if (value == null || value.signum() <= 0 || value.compareTo(max) > 0 || value.stripTrailingZeros().scale() > 3) {
            throw new BusinessRuleException("BAD_QUANTITY", message);
        }
        return value;
    }
}
