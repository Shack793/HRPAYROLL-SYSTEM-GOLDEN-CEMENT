package com.pms.finance.fleet.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import org.springframework.stereotype.Component;

/** Who may decide a driver's route or a fuel request: a supervisor or the appointments office, never the person who asked. */
@Component
class FleetAccess {

    private final OperationsAccess access;
    private final FinanceProperties.Security security;

    FleetAccess(OperationsAccess access, FinanceProperties properties) {
        this.access = access;
        this.security = properties.security();
    }

    CurrentUser user() {
        return access.user();
    }

    CurrentUser approver(String requestedBy, String what) {
        CurrentUser u = access.user();
        if (!u.has(Permission.FLEET_APPROVE)) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the operations supervisor or the appointments office approves " + what + ".");
        }
        if (requestedBy != null && requestedBy.equals(u.id())) {
            throw new BusinessRuleException("OWN_REQUEST", "Someone else has to decide " + what + " you asked for.");
        }
        if (security.requireStepUp() && !u.isSystem() && u.acr().compareTo(security.stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before deciding.");
        }
        return u;
    }
}
