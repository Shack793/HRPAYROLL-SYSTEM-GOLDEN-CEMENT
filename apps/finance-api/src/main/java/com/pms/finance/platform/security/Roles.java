package com.pms.finance.platform.security;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Keycloak realm roles used by finance, and their rank as approvers. */
public final class Roles {

    public static final String FINANCE_OFFICER = "finance_officer";
    public static final String CASHIER = "cashier";
    public static final String CREDIT_CONTROLLER = "credit_controller";
    public static final String FINANCE_SUPERVISOR = "finance_supervisor";
    public static final String FINANCE_MANAGER = "finance_manager";
    public static final String AUDITOR = "auditor";
    public static final String EXECUTIVE = "executive";
    /** A distributor's own sign-in: the distributor portal for one account. */
    public static final String DISTRIBUTOR = "distributor";
    /** What distributor sign-ins were called before November 2026; still honoured, never given. */
    public static final String CUSTOMER = "customer";
    public static final String SALES_MANAGER = "sales_manager";
    public static final String SALES_OFFICER = "sales_officer";
    public static final String WEIGHBRIDGE_SUPERVISOR = "weighbridge_supervisor";
    public static final String WAREHOUSE_OFFICER = "warehouse_officer";
    public static final String GATE_OFFICER = "gate_officer";
    public static final String SYSTEM_ADMIN = "system_admin";

    public static final List<String> ALL = List.of(FINANCE_OFFICER, CASHIER, CREDIT_CONTROLLER, FINANCE_SUPERVISOR,
            FINANCE_MANAGER, AUDITOR, EXECUTIVE, SALES_MANAGER, SALES_OFFICER, DISTRIBUTOR, SYSTEM_ADMIN, WEIGHBRIDGE_SUPERVISOR, WAREHOUSE_OFFICER, GATE_OFFICER);

    /** A distributor sign-in, under the current or the former role name. */
    public static boolean isDistributor(String role) {
        return DISTRIBUTOR.equals(role) || CUSTOMER.equals(role);
    }

    /** Approver seniority: a policy that needs a supervisor can also be decided by a manager. */
    private static final Map<String, Integer> APPROVER_RANK = Map.of(
            CREDIT_CONTROLLER, 1,
            FINANCE_SUPERVISOR, 2,
            FINANCE_MANAGER, 3);

    private Roles() {
    }

    public static boolean canApproveAs(Set<String> userRoles, String requiredRole) {
        int needed = APPROVER_RANK.getOrDefault(requiredRole, Integer.MAX_VALUE);
        if (userRoles.contains(requiredRole)) {
            return true;
        }
        return userRoles.stream().anyMatch(r -> APPROVER_RANK.getOrDefault(r, 0) > needed);
    }
}
