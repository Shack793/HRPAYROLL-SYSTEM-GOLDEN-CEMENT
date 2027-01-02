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
    /**
     * Someone a distributor added to order through their account (a shop or retailer they supply). Orders on the
     * distributor's account, never sees its invoices, statement or credit, and only their own orders.
     */
    public static final String RETAILER = "retailer";
    public static final String SALES_MANAGER = "sales_manager";
    public static final String SALES_OFFICER = "sales_officer";
    /**
     * Plant operations: runs the company fleet. Keeps the trucks and drivers, books trucks out, keeps the routes, approves
     * drivers' routes and fuel (never their own request), records fuel issued and follows trucks live.
     */
    public static final String APPOINTMENT_OFFICER = "appointment_officer";
    /** A company truck driver: their own trips from their phone (route, location on the road, deliveries, fuel). */
    public static final String DRIVER = "driver";
    /** Plant operations: weighs trucks in and out at the weighbridge. */
    public static final String WEIGHBRIDGE_OPERATOR = "weighbridge_operator";
    /** Plant operations: the raw-material warehouse (offloads, issues to production, returns). */
    public static final String RAW_MATERIAL_OFFICER = "raw_material_officer";
    /** Plant operations: the end product (production from confirmed orders, output, finished goods). */
    public static final String FINISHED_GOODS_OFFICER = "finished_goods_officer";
    /** Plant operations: approves exceptions (typed weights, stored tares, stock adjustments, counts, bills of quantities). */
    public static final String OPERATIONS_SUPERVISOR = "operations_supervisor";
    /** Plant operations, read only. */
    public static final String OPERATIONS_VIEWER = "operations_viewer";
    public static final String WEIGHBRIDGE_SUPERVISOR = "weighbridge_supervisor";
    public static final String WAREHOUSE_OFFICER = "warehouse_officer";
    /** HR & Payroll: runs HR administration (employees, payroll, leave and HR settings). */
    public static final String HR_ADMIN = "hr_admin";
    /** HR & Payroll: keeps employee records, attendance and leave, and prepares payroll. */
    public static final String HR_OFFICER = "hr_officer";
    /** HR & Payroll: manages a team (their leave, attendance and performance). */
    public static final String HR_MANAGER = "hr_manager";
    /** Front desk: logs visitors and hosts, and can create their own tickets. */
    public static final String RECEPTIONIST = "receptionist";
    /** The secretary: the incoming and outgoing letter registers, GM minutes and the reply tracking. */
    public static final String SECRETARY = "secretary";
    /** HR & Payroll: every member of staff (their own payslips, leave and attendance). */
    public static final String EMPLOYEE = "employee";
    public static final String HSE_OFFICER = "hse_officer";
    public static final String HSE_MANAGER = "hse_manager";
    public static final String LAB_ANALYST = "lab_analyst";
    public static final String QUALITY_MANAGER = "quality_manager";
    public static final String PROCUREMENT_OFFICER = "procurement_officer";
    public static final String GENERAL_MANAGER = "general_manager";
    public static final String CONTROL_ROOM = "control_room";
    public static final String CORPORATE_AFFAIRS_OFFICER = "corporate_affairs_officer";
    public static final String CORPORATE_AFFAIRS_HEAD = "corporate_affairs_head";
    public static final String SYSTEM_ADMIN = "system_admin";

    public static final List<String> ALL = List.of(FINANCE_OFFICER, CASHIER, CREDIT_CONTROLLER, FINANCE_SUPERVISOR,
            FINANCE_MANAGER, AUDITOR, EXECUTIVE, SALES_MANAGER, SALES_OFFICER, APPOINTMENT_OFFICER, WEIGHBRIDGE_OPERATOR,
            RAW_MATERIAL_OFFICER, FINISHED_GOODS_OFFICER, OPERATIONS_SUPERVISOR, OPERATIONS_VIEWER, WEIGHBRIDGE_SUPERVISOR,
            WAREHOUSE_OFFICER, DRIVER, HSE_OFFICER, HSE_MANAGER, LAB_ANALYST, QUALITY_MANAGER, PROCUREMENT_OFFICER,
            GENERAL_MANAGER, CONTROL_ROOM, CORPORATE_AFFAIRS_OFFICER, CORPORATE_AFFAIRS_HEAD, HR_ADMIN, HR_OFFICER, HR_MANAGER, RECEPTIONIST, SECRETARY, EMPLOYEE,
            DISTRIBUTOR, RETAILER, SYSTEM_ADMIN);

    /** A distributor sign-in, under the current or the former role name. */
    public static boolean isDistributor(String role) {
        return DISTRIBUTOR.equals(role) || CUSTOMER.equals(role);
    }

    /** Any distributor-portal sign-in: a distributor (current or former name) or a retailer they added. */
    public static boolean isPortal(String role) {
        return isDistributor(role) || RETAILER.equals(role);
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
