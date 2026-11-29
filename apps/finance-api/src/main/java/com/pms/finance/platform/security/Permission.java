package com.pms.finance.platform.security;

/**
 * What a person may do. Keycloak realm roles map to permissions in {@link RoleGrants}; endpoints
 * check permissions ({@code hasAuthority('PERM_...')}), never role names, so the matrix can change
 * in one place.
 */
public enum Permission {
    FINANCE_VIEW,
    CUSTOMERS_EDIT,
    CREDIT_LIMITS_EDIT,
    PRICING_EDIT,
    BILLING_RUN,
    INVOICE_ISSUE,
    DEBIT_NOTE_CREATE,
    PROFORMA_CREATE,
    RECEIPTS_RECORD,
    RECEIPTS_REVERSE,
    ALLOCATE,
    CREDIT_NOTE_REQUEST,
    WRITE_OFF_REQUEST,
    REFUND_REQUEST,
    CREDIT_CONTROL,
    WALLETS_MANAGE,
    BANK_RECONCILE,
    COLLECTIONS_WORK,
    MANUAL_JOURNAL,
    PERIOD_CLOSE,
    LEDGER_ADMIN,
    SETTINGS_EDIT,
    APPROVAL_POLICIES_EDIT,
    REPORTS_VIEW,
    EXPORTS,
    AUDIT_VIEW,
    COMMAND_CENTRE,
    EXECUTIVE_VIEW,
    EXECUTIVE_MANAGE,
    PAYABLES_EDIT,
    PAYMENT_RUN,
    COSTING_EDIT,
    BUDGETS_EDIT,
    /** Create, edit, suspend and delete sign-ins for staff and distributors (Keycloak). */
    STAFF_MANAGE,
    PORTAL_SELF,
    /** Sales dashboards, orders and distributors (read). */
    SALES_VIEW,
    /** Take orders for assigned distributors, follow up, prepare distributor applications. */
    SALES_ORDERS,
    /** Approve, return or reject orders; assign distributors; set targets; approve applications. */
    SALES_APPROVE,
    WEIGHBRIDGE_VIEW,
    WEIGHBRIDGE_APPROVE,
    WAREHOUSE_RECEIVE,
    WEIGHBRIDGE_GATE;

    public String authority() {
        return "PERM_" + name();
    }
}
