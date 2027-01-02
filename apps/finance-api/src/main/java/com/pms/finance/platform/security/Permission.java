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
    /** Sign credit limits, loads over the limit and hold releases as the finance manager's alternate (the general manager). */
    CREDIT_APPROVE,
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
    /** The executive cockpit: the executive's alone. */
    EXECUTIVE_COCKPIT,
    EXECUTIVE_MANAGE,
    PAYABLES_EDIT,
    PAYMENT_RUN,
    /** Finance manager only: release a held bill against a PO amendment, edit a supplier's tax profile, close purchase price variance. */
    PAYABLES_MANAGE,
    /** Recording or revoking Golden Cement's own withholding-tax exemption certificate. */
    TAX_EXEMPTION_MANAGE,
    /** Volume rebate agreements with customers (sales manager, finance manager). */
    REBATES_MANAGE,
    /** Profit per bag and per tonne, by product and customer: finance, the sales manager, the general manager and the executive. */
    MARGINS_VIEW,
    COSTING_EDIT,
    BUDGETS_EDIT,
    /** Create, edit, suspend and delete sign-ins for staff and distributors (Keycloak). */
    STAFF_MANAGE,
    /** Signs in to the distributor portal: orders, deliveries and claims for their own account. */
    PORTAL_SELF,
    /** The distributor account's money: invoices, payments, statement, credit and expenses. Owners only, never retailers. */
    PORTAL_ACCOUNT,
    /** Sales dashboards, orders and distributors (read). */
    SALES_VIEW,
    /** Take orders for assigned distributors, follow up, prepare distributor applications. */
    SALES_ORDERS,
    /** Approve, return or reject orders; assign distributors; set targets; approve applications. */
    SALES_APPROVE,
    /** Works in the plant: signs in to the plant workspace. Opens no area by itself; each area needs its own permission. */
    OPERATIONS_VIEW,
    /** Sees every plant area, read only: the overview, the weighbridge, stock, production and the fleet. */
    OPERATIONS_OVERSIGHT,
    /** Company vehicles and drivers. */
    FLEET_MANAGE,
    /** Book company trucks out and record them at the gate. */
    APPOINTMENTS_MANAGE,
    /** Weigh trucks in and out (raw-material deliveries and company trips). */
    WEIGHBRIDGE_RECORD,
    /** Raw-material warehouse: confirm offloads, issue to production, take back unused material, counts. */
    RAW_MATERIALS_MANAGE,
    /** End product: production orders, output into finished goods, finished-goods counts. */
    FINISHED_GOODS_MANAGE,
    /** Draft bills of quantities. */
    BOQ_EDIT,
    /** Approve plant exceptions; never one's own request. */
    OPERATIONS_APPROVE,
    /** The gate: let trucks in (a cement truck on its loading slip) and out once their documents are checked. */
    GATE_RECORD,
    WEIGHBRIDGE_VIEW,
    WEIGHBRIDGE_APPROVE,
    WAREHOUSE_RECEIVE,
    WEIGHBRIDGE_GATE,
    /** Approve drivers' routes and fuel requests; never one's own. */
    FLEET_APPROVE,
    /** Live tracking: where company trucks are on their trips, and the routes they follow. */
    FLEET_TRACK,
    /** Ask for fuel for a company truck. */
    FUEL_REQUEST,
    /** Record the fuel given to a truck on an approved request. */
    FUEL_ISSUE,
    /** A company driver's own trips: choose the route, share the location on the road, confirm deliveries, ask for fuel. */
    DRIVER_APP,
    /** Bulk discharges of raw material: open them, match their loads, finish them against the expected tonnes. */
    SUPPLY_MANAGE,
    HSE_VIEW,
    HSE_MANAGE,
    HSE_APPROVE,
    QUALITY_VIEW,
    QUALITY_RECORD,
    QUALITY_APPROVE,
    COMPLIANCE_VIEW,
    COMPLIANCE_MANAGE,
    COMPLIANCE_APPROVE,
    SUPPLIERS_MANAGE,
    PROCUREMENT_VIEW,
    PROCUREMENT_MANAGE,
    PROCUREMENT_APPROVE,
    MANAGEMENT_VIEW,
    MILL_LOG_VIEW,
    MILL_LOG_RECORD,
    SAFETY_REPORT,
    STOCK_APPROVE,
    MATERIALS_MANAGE,
    /** The correspondence registers: see the letters one is party to, and one's own inbox. */
    CORRESPONDENCE_VIEW,
    /** Secretary: record, edit, forward, dispatch, close and file incoming and outgoing letters. */
    CORRESPONDENCE_MANAGE,
    /** General manager: write the minute on incoming letters and approve outgoing ones. */
    CORRESPONDENCE_MINUTE,
    /** Act on a letter sent to one: comment, start a review, submit a response and mark it complete. */
    CORRESPONDENCE_ACT,
    /** Correspondence reports and exports. */
    CORRESPONDENCE_REPORT;

    public String authority() {
        return "PERM_" + name();
    }
}
