package com.pms.finance.platform.security;

import static com.pms.finance.platform.security.Permission.*;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The permission matrix. Segregation of duties: administrators manage people, settings and policies
 * but do not post money; executives manage settings and read financial data; customers see only their own account.
 */
public final class RoleGrants {

    private static final Set<Permission> SUPERVISOR = EnumSet.of(
            FINANCE_VIEW, CUSTOMERS_EDIT, CREDIT_LIMITS_EDIT, PRICING_EDIT, RECEIPTS_REVERSE, CREDIT_CONTROL,
            WALLETS_MANAGE, COLLECTIONS_WORK, PERIOD_CLOSE, REPORTS_VIEW, EXPORTS, AUDIT_VIEW,
            COMMAND_CENTRE, COSTING_EDIT, BUDGETS_EDIT, EXECUTIVE_VIEW, EXECUTIVE_MANAGE);

    private static final Map<String, Set<Permission>> GRANTS = Map.of(
            Roles.FINANCE_OFFICER, EnumSet.of(
                    FINANCE_VIEW, CUSTOMERS_EDIT, BILLING_RUN, INVOICE_ISSUE, DEBIT_NOTE_CREATE, PROFORMA_CREATE,
                    RECEIPTS_RECORD, ALLOCATE, CREDIT_NOTE_REQUEST, WRITE_OFF_REQUEST, REFUND_REQUEST, WALLETS_MANAGE,
                    BANK_RECONCILE, COLLECTIONS_WORK, MANUAL_JOURNAL, REPORTS_VIEW, EXPORTS, COMMAND_CENTRE,
                    PAYABLES_EDIT, PAYMENT_RUN),
            Roles.CASHIER, EnumSet.of(FINANCE_VIEW, RECEIPTS_RECORD, ALLOCATE, PROFORMA_CREATE),
            Roles.CREDIT_CONTROLLER, EnumSet.of(
                    FINANCE_VIEW, CREDIT_CONTROL, CREDIT_LIMITS_EDIT, COLLECTIONS_WORK, WALLETS_MANAGE, REPORTS_VIEW,
                    COMMAND_CENTRE),
            Roles.FINANCE_SUPERVISOR, SUPERVISOR,
            Roles.FINANCE_MANAGER, union(SUPERVISOR, EnumSet.of(APPROVAL_POLICIES_EDIT, LEDGER_ADMIN)),
            Roles.AUDITOR, EnumSet.of(FINANCE_VIEW, REPORTS_VIEW, EXPORTS, AUDIT_VIEW),
            Roles.EXECUTIVE, EnumSet.of(FINANCE_VIEW, REPORTS_VIEW, COMMAND_CENTRE, EXECUTIVE_VIEW, SETTINGS_EDIT),
            Roles.CUSTOMER, EnumSet.of(PORTAL_SELF),
            Roles.SYSTEM_ADMIN, EnumSet.of(FINANCE_VIEW, SETTINGS_EDIT, APPROVAL_POLICIES_EDIT, LEDGER_ADMIN, AUDIT_VIEW, STAFF_MANAGE));

    private RoleGrants() {
    }

    public static Set<Permission> permissionsFor(Set<String> roles) {
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        roles.forEach(r -> out.addAll(GRANTS.getOrDefault(r, Set.of())));
        return out;
    }

    public static Map<String, Set<Permission>> matrix() {
        return GRANTS;
    }

    private static Set<Permission> union(Set<Permission> a, Set<Permission> b) {
        Set<Permission> s = EnumSet.copyOf(a);
        s.addAll(b);
        return s;
    }
}
