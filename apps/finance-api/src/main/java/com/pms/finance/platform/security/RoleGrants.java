package com.pms.finance.platform.security;

import static com.pms.finance.platform.security.Permission.*;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The permission matrix. Segregation of duties: administrators manage people, settings and policies
 * but do not post money; executives manage settings and read financial data; sales approves orders but not credit or prices;
 * distributors see only their own account, and the retailers they add see only their own orders.
 */
public final class RoleGrants {

    private static final Set<Permission> SUPERVISOR = EnumSet.of(
            FINANCE_VIEW, CUSTOMERS_EDIT, CREDIT_LIMITS_EDIT, PRICING_EDIT, RECEIPTS_REVERSE, CREDIT_CONTROL,
            WALLETS_MANAGE, COLLECTIONS_WORK, PERIOD_CLOSE, REPORTS_VIEW, EXPORTS, AUDIT_VIEW,
            COMMAND_CENTRE, COSTING_EDIT, BUDGETS_EDIT, EXECUTIVE_VIEW, EXECUTIVE_MANAGE, SALES_VIEW, MARGINS_VIEW);

    private static final Map<String, Set<Permission>> BASE = Map.ofEntries(
            Map.entry(Roles.FINANCE_OFFICER, EnumSet.of(
                    FINANCE_VIEW, CUSTOMERS_EDIT, BILLING_RUN, INVOICE_ISSUE, DEBIT_NOTE_CREATE, PROFORMA_CREATE,
                    RECEIPTS_RECORD, ALLOCATE, CREDIT_NOTE_REQUEST, WRITE_OFF_REQUEST, REFUND_REQUEST, WALLETS_MANAGE,
                    BANK_RECONCILE, COLLECTIONS_WORK, MANUAL_JOURNAL, REPORTS_VIEW, EXPORTS, COMMAND_CENTRE,
                    PAYABLES_EDIT, PAYMENT_RUN, MARGINS_VIEW)),
            Map.entry(Roles.CASHIER, EnumSet.of(FINANCE_VIEW, RECEIPTS_RECORD, ALLOCATE, PROFORMA_CREATE)),
            Map.entry(Roles.CREDIT_CONTROLLER, EnumSet.of(
                    FINANCE_VIEW, CREDIT_CONTROL, CREDIT_LIMITS_EDIT, COLLECTIONS_WORK, WALLETS_MANAGE, REPORTS_VIEW,
                    COMMAND_CENTRE, SALES_VIEW)),
            Map.entry(Roles.FINANCE_SUPERVISOR, SUPERVISOR),
            Map.entry(Roles.FINANCE_MANAGER, union(SUPERVISOR, EnumSet.of(APPROVAL_POLICIES_EDIT, LEDGER_ADMIN, PROCUREMENT_VIEW, PAYABLES_MANAGE, TAX_EXEMPTION_MANAGE, REBATES_MANAGE))),
            Map.entry(Roles.AUDITOR, EnumSet.of(FINANCE_VIEW, REPORTS_VIEW, EXPORTS, AUDIT_VIEW, PROCUREMENT_VIEW, CORRESPONDENCE_REPORT)),
            // The executive cockpit is the executive's alone. EXECUTIVE_VIEW, which finance supervisors share, opens the sales overview
            // and the anonymous complaints, not the cockpit.
            Map.entry(Roles.EXECUTIVE, EnumSet.of(FINANCE_VIEW, REPORTS_VIEW, COMMAND_CENTRE, EXECUTIVE_VIEW, EXECUTIVE_COCKPIT, SETTINGS_EDIT, SALES_VIEW, MARGINS_VIEW,
                    HSE_VIEW, QUALITY_VIEW, COMPLIANCE_VIEW, COMPLIANCE_APPROVE, PROCUREMENT_VIEW, CORRESPONDENCE_REPORT)),
            Map.entry(Roles.DISTRIBUTOR, EnumSet.of(PORTAL_SELF, PORTAL_ACCOUNT)),
            Map.entry(Roles.CUSTOMER, EnumSet.of(PORTAL_SELF, PORTAL_ACCOUNT)),
            Map.entry(Roles.RETAILER, EnumSet.of(PORTAL_SELF)),
            Map.entry(Roles.SYSTEM_ADMIN, EnumSet.of(FINANCE_VIEW, COMMAND_CENTRE, SETTINGS_EDIT, APPROVAL_POLICIES_EDIT, LEDGER_ADMIN, AUDIT_VIEW, STAFF_MANAGE,
                    SUPPLIERS_MANAGE, MATERIALS_MANAGE)),
            // HR administrators manage every sign-in and its roles, but open no finance data of their own.
            Map.entry(Roles.HR_ADMIN, EnumSet.of(STAFF_MANAGE)),
            Map.entry(Roles.SALES_MANAGER, EnumSet.of(FINANCE_VIEW, SALES_VIEW, SALES_ORDERS, SALES_APPROVE, REPORTS_VIEW, REBATES_MANAGE, MARGINS_VIEW)),
            Map.entry(Roles.SALES_OFFICER, EnumSet.of(FINANCE_VIEW, SALES_VIEW, SALES_ORDERS)),
            Map.entry(Roles.APPOINTMENT_OFFICER, EnumSet.of(OPERATIONS_VIEW, FLEET_MANAGE, APPOINTMENTS_MANAGE, FLEET_APPROVE, FLEET_TRACK,
                    FUEL_REQUEST, FUEL_ISSUE)),
            // The weighbridge operator also runs the gate: trucks in on their slip, out once dispatched and their documents checked.
            Map.entry(Roles.WEIGHBRIDGE_OPERATOR, EnumSet.of(OPERATIONS_VIEW, WEIGHBRIDGE_RECORD, WEIGHBRIDGE_VIEW, GATE_RECORD, WEIGHBRIDGE_GATE)),
            Map.entry(Roles.RAW_MATERIAL_OFFICER, EnumSet.of(OPERATIONS_VIEW, RAW_MATERIALS_MANAGE, SUPPLY_MANAGE)),
            Map.entry(Roles.FINISHED_GOODS_OFFICER, EnumSet.of(OPERATIONS_VIEW, FINISHED_GOODS_MANAGE, BOQ_EDIT, MILL_LOG_VIEW)),
            Map.entry(Roles.OPERATIONS_SUPERVISOR, EnumSet.of(OPERATIONS_VIEW, OPERATIONS_OVERSIGHT, OPERATIONS_APPROVE, FLEET_APPROVE, FLEET_TRACK,
                    HSE_VIEW, QUALITY_VIEW, MILL_LOG_VIEW, MATERIALS_MANAGE)),
            Map.entry(Roles.OPERATIONS_VIEWER, EnumSet.of(OPERATIONS_VIEW, OPERATIONS_OVERSIGHT, FLEET_TRACK, HSE_VIEW, QUALITY_VIEW, MILL_LOG_VIEW)),
            Map.entry(Roles.WEIGHBRIDGE_SUPERVISOR, EnumSet.of(OPERATIONS_VIEW, OPERATIONS_OVERSIGHT, OPERATIONS_APPROVE, WEIGHBRIDGE_VIEW, WEIGHBRIDGE_APPROVE)),
            Map.entry(Roles.WAREHOUSE_OFFICER, EnumSet.of(OPERATIONS_VIEW, RAW_MATERIALS_MANAGE, WEIGHBRIDGE_VIEW, WAREHOUSE_RECEIVE)),
            // A driver sees only their own trips; the plant sign-in opens nothing else.
            Map.entry(Roles.DRIVER, EnumSet.of(OPERATIONS_VIEW, DRIVER_APP)),
            Map.entry(Roles.HSE_OFFICER, EnumSet.of(OPERATIONS_VIEW, HSE_VIEW, HSE_MANAGE)),
            Map.entry(Roles.HSE_MANAGER, EnumSet.of(OPERATIONS_VIEW, HSE_VIEW, HSE_MANAGE, HSE_APPROVE)),
            Map.entry(Roles.LAB_ANALYST, EnumSet.of(OPERATIONS_VIEW, QUALITY_VIEW, QUALITY_RECORD, MILL_LOG_VIEW)),
            Map.entry(Roles.QUALITY_MANAGER, EnumSet.of(OPERATIONS_VIEW, QUALITY_VIEW, QUALITY_RECORD, QUALITY_APPROVE, MILL_LOG_VIEW)),
            Map.entry(Roles.PROCUREMENT_OFFICER, EnumSet.of(OPERATIONS_VIEW, PROCUREMENT_VIEW, PROCUREMENT_MANAGE)),
            Map.entry(Roles.GENERAL_MANAGER, EnumSet.of(OPERATIONS_VIEW, OPERATIONS_OVERSIGHT, HSE_VIEW, QUALITY_VIEW, FLEET_TRACK, PROCUREMENT_VIEW,
                    PROCUREMENT_APPROVE, MANAGEMENT_VIEW, MARGINS_VIEW, CREDIT_APPROVE, MILL_LOG_VIEW, STOCK_APPROVE, COMPLIANCE_VIEW,
                    CORRESPONDENCE_MINUTE, CORRESPONDENCE_REPORT)),
            Map.entry(Roles.SECRETARY, EnumSet.of(CORRESPONDENCE_MANAGE, CORRESPONDENCE_REPORT)),
            Map.entry(Roles.CONTROL_ROOM, EnumSet.of(OPERATIONS_VIEW, MILL_LOG_VIEW, MILL_LOG_RECORD)),
            Map.entry(Roles.CORPORATE_AFFAIRS_OFFICER, EnumSet.of(COMPLIANCE_VIEW, COMPLIANCE_MANAGE)),
            Map.entry(Roles.CORPORATE_AFFAIRS_HEAD, EnumSet.of(COMPLIANCE_VIEW, COMPLIANCE_MANAGE, COMPLIANCE_APPROVE)));

    private static final Map<String, Set<Permission>> GRANTS = everyoneReports(BASE);

    private RoleGrants() {
    }

    private static Map<String, Set<Permission>> everyoneReports(Map<String, Set<Permission>> base) {
        Map<String, Set<Permission>> out = new java.util.HashMap<>(base);
        for (String role : Roles.ALL) {
            if (!Roles.isPortal(role)) {
                out.put(role, union(base.getOrDefault(role, EnumSet.noneOf(Permission.class)),
                        EnumSet.of(SAFETY_REPORT, CORRESPONDENCE_VIEW, CORRESPONDENCE_ACT)));
            }
        }
        return Map.copyOf(out);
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
