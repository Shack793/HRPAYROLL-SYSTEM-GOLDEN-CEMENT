package com.pms.finance.staff.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.internal.IdentityDirectory.Person;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Decides staff role requests made before a system administrator's roles applied at once. No new ones are
 * made; {@link StaffRoleRequestsJob} closes those still waiting, and until it does a finance manager can still
 * approve one. The person must still exist, be active and be staff; otherwise the approval is refused.
 */
@Component
class StaffRoleGrantHandler implements ApprovalHandler {

    private final IdentityDirectory directory;
    private final AuditService audit;
    private final NotificationsApi notifications;

    StaffRoleGrantHandler(IdentityDirectory directory, AuditService audit, NotificationsApi notifications) {
        this.directory = directory;
        this.audit = audit;
        this.notifications = notifications;
    }

    @Override
    public String actionType() {
        return ActionTypes.STAFF_ROLE_GRANT;
    }

    @Override
    public void approved(Decision decision) {
        String id = String.valueOf(decision.payload().get("userId"));
        List<String> roles = roles(decision);
        if (id.equals(decision.decidedBy().id())) {
            throw new BusinessRuleException("OWN_ROLES", "You can't approve a role for yourself. Another finance manager must decide it.");
        }
        Person p = directory.person(id).orElseThrow(() ->
                new BusinessRuleException("PERSON_GONE", "This account no longer exists, so there is nothing to approve. Reject the request instead."));
        if (!p.enabled()) {
            throw new BusinessRuleException("PERSON_SUSPENDED", p.username() + " is suspended. Reactivate the account first, or reject the request.");
        }
        Set<String> current = directory.rolesOf(id);
        if (current.stream().anyMatch(Roles::isPortal)) {
            throw new BusinessRuleException("CUSTOMER_ONLY", "A distributor login can't hold staff roles.");
        }
        directory.grant(id, roles);
        audit.record("staff.role_granted", "user", id, Map.of("roles", current.stream().filter(Roles.ALL::contains).sorted().toList()),
                Map.of("added", roles, "request", decision.requestNo(), "approvedBy", decision.decidedBy().label()));
        if (p.email() != null && !p.email().isBlank()) {
            notifications.queue(NotificationsApi.Message.email(p.email(), "Golden Cement Ghana Ltd.: you have a new role",
                    "Hello " + p.firstName() + ",\n\nYou now have the " + StaffService.labels(roles) + " role in the Golden Cement Ghana Ltd. finance system, "
                            + "approved by " + decision.decidedBy().label() + " (" + decision.requestNo() + ").\n\n"
                            + "If you didn't expect this, tell your system administrator.\n\nGolden Cement Ghana Ltd. · Finance & Billing",
                    "user", decision.subjectId(), null));
        }
    }

    @Override
    public void rejected(Decision decision) {
        audit.record("staff.role_grant_" + ("CANCELLED".equals(decision.outcome()) ? "withdrawn" : "rejected"), "user",
                String.valueOf(decision.payload().get("userId")), null,
                Map.of("roles", roles(decision), "request", decision.requestNo(), "note", String.valueOf(decision.note())));
    }

    private static List<String> roles(Decision decision) {
        Object roles = decision.payload().get("roles");
        List<String> out = roles instanceof List<?> list ? list.stream().map(String::valueOf).filter(StaffService.PRIVILEGED::contains).toList() : List.of();
        if (out.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_GRANT", "This request names no role that needs approval.");
        }
        return out;
    }
}
