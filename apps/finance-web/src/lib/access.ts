import type { Me } from "@pms/api-client";

type Viewer = Pick<Me, "permissions" | "roles">;
const REVIEW_ROLES = ["credit_controller", "finance_supervisor", "finance_manager"];
export const REQUEST_PERMISSIONS = ["CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST", "REFUND_REQUEST", "CREDIT_LIMITS_EDIT", "PRICING_EDIT", "RECEIPTS_REVERSE", "MANUAL_JOURNAL", "PAYABLES_EDIT", "PAYMENT_RUN", "PERIOD_CLOSE", "BUDGETS_EDIT", "CREDIT_CONTROL"];

/** Visibility follows task permissions from /me, never the broad FINANCE_VIEW grant. */
export const PAGE_ACCESS: Record<string, readonly string[]> = {
  "/": ["COMMAND_CENTRE"],
  "/executive": ["EXECUTIVE_VIEW"],
  "/approvals": ["APPROVAL_POLICIES_EDIT", ...REQUEST_PERMISSIONS],
  "/reports": ["REPORTS_VIEW"],
  "/sales/intelligence": ["SALES_ORDERS"],
  "/sales": ["SALES_APPROVE", "EXECUTIVE_VIEW"],
  // Officers reach the queue only on the days they stand in for the sales manager (the page says so); the menu shows it to the manager.
  "/sales/approvals": ["SALES_APPROVE", "SALES_ORDERS"],
  "/sales/day": ["SALES_ORDERS"],
  "/sales/orders": ["SALES_VIEW"],
  "/sales/plan": ["SALES_VIEW"],
  "/sales/distributors": ["SALES_VIEW"],
  "/sales/claims": ["SALES_VIEW"],
  "/sales/applications": ["SALES_ORDERS", "SALES_APPROVE"],
  "/sales/team": ["SALES_VIEW"],
  "/receivables/notices": ["RECEIPTS_RECORD"],
  "/billing/unbilled": ["BILLING_RUN"],
  "/billing/runs": ["BILLING_RUN"],
  "/billing/invoices": ["INVOICE_ISSUE", "DEBIT_NOTE_CREATE", "CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST"],
  "/billing/corrections": ["CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST", "REFUND_REQUEST"],
  "/receivables/receipts": ["RECEIPTS_RECORD", "RECEIPTS_REVERSE"],
  "/receivables/allocation": ["ALLOCATE"],
  "/customers": ["CUSTOMERS_EDIT", "CREDIT_CONTROL", "CREDIT_LIMITS_EDIT"],
  "/credit": ["CREDIT_CONTROL", "CREDIT_LIMITS_EDIT"],
  "/wallets": ["WALLETS_MANAGE"],
  "/collections": ["COLLECTIONS_WORK"],
  "/banking": ["BANK_RECONCILE"],
  "/payables/suppliers": ["PAYABLES_EDIT"],
  "/payables/bills": ["PAYABLES_EDIT"],
  "/payables/runs": ["PAYMENT_RUN"],
  "/ledger/journals": ["MANUAL_JOURNAL"],
  "/ledger/trial-balance": ["MANUAL_JOURNAL", "PERIOD_CLOSE", "LEDGER_ADMIN"],
  "/ledger/close": ["PERIOD_CLOSE"],
  "/ledger/accounts": ["LEDGER_ADMIN"],
  "/costing": ["COSTING_EDIT"],
  "/budgets": ["BUDGETS_EDIT"],
  "/pricing": ["PRICING_EDIT"],
  "/staff": ["STAFF_MANAGE"],
  "/settings": ["SETTINGS_EDIT"],
  "/audit": ["AUDIT_VIEW"],
  "/portal": ["PORTAL_SELF"],
  // Plant: each role opens only its own stage of the line; supervisor and viewer see every stage.
  "/plant": ["OPERATIONS_OVERSIGHT"],
  "/plant/approvals": ["OPERATIONS_APPROVE"],
  "/plant/appointments": ["APPOINTMENTS_MANAGE", "OPERATIONS_OVERSIGHT", "GATE_RECORD", "WEIGHBRIDGE_RECORD"],
  "/plant/gate": ["GATE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/plant/dashboard": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/plant/weighbridge": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/plant/manual-entry": ["WEIGHBRIDGE_RECORD"],
  "/plant/manual-records": ["WEIGHBRIDGE_RECORD", "OPERATIONS_APPROVE", "OPERATIONS_OVERSIGHT"],
  "/plant/loading": ["FINISHED_GOODS_MANAGE", "WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  // The day's weighings against billing, kept by the weighbridge and the operations supervisor.
  "/plant/register": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/plant/warehouse": ["RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE", "OPERATIONS_OVERSIGHT"],
  "/plant/production": ["FINISHED_GOODS_MANAGE", "RAW_MATERIALS_MANAGE", "OPERATIONS_OVERSIGHT"],
  "/plant/fleet": ["FLEET_MANAGE", "OPERATIONS_OVERSIGHT"],
  // The fleet on the road: where trucks are, the routes they follow, their approvals and fuel.
  "/plant/tracking": ["FLEET_TRACK", "OPERATIONS_OVERSIGHT"],
  "/plant/fleet-approvals": ["FLEET_APPROVE"],
  "/plant/routes": ["FLEET_MANAGE", "APPOINTMENTS_MANAGE", "FLEET_TRACK", "OPERATIONS_OVERSIGHT"],
  "/plant/fuel": ["FUEL_REQUEST", "FUEL_ISSUE", "FLEET_APPROVE", "OPERATIONS_OVERSIGHT"],
  // Supply: bulk discharges of raw material against the tonnes expected.
  "/supply": ["SUPPLY_MANAGE", "OPERATIONS_OVERSIGHT", "OPERATIONS_APPROVE"],
  // A company driver's own trips, from their phone.
  "/driver": ["DRIVER_APP"],
  // Everyone's own account page; distributors have theirs at /portal/profile.
  "/profile": ["FINANCE_VIEW", "OPERATIONS_VIEW"],
};
/** Where each plant role starts its day. */
const PLANT_HOME: [string, string][] = [
  ["driver", "/driver"],
  ["operations_supervisor", "/plant/approvals"], ["weighbridge_operator", "/plant/dashboard"],
  ["raw_material_officer", "/plant/warehouse"], ["finished_goods_officer", "/plant/production"],
  ["appointment_officer", "/plant/appointments"], ["gate_officer", "/plant/gate"], ["operations_viewer", "/plant"],
];
/** Pages that belong to the person rather than to a job: reachable, but never anyone's landing page. */
const PERSONAL_PAGES = ["/profile"];

const pagePaths = Object.keys(PAGE_ACCESS).sort((a, b) => b.length - a.length);

export function canReviewRequest(me: Viewer, requiredRole: string | null | undefined): boolean {
  if (!requiredRole) return false;
  if (me.roles?.includes(requiredRole)) return true;
  const ranks: Record<string, number> = { credit_controller: 1, finance_supervisor: 2, finance_manager: 3 };
  return (me.roles ?? []).some(role => (ranks[role] ?? 0) > (ranks[requiredRole] ?? Infinity));
}

export function hasAnyPermission(me: Viewer, permissions: readonly string[]): boolean {
  return permissions.some(permission => me.permissions?.includes(permission));
}
export function canReviewApprovals(me: Viewer): boolean {
  return (me.roles ?? []).some(role => REVIEW_ROLES.includes(role));
}
export function canRequestApprovals(me: Viewer): boolean {
  return hasAnyPermission(me, REQUEST_PERMISSIONS);
}
export function canAccessPage(me: Viewer, href: string): boolean {
  const path = href.split(/[?#]/)[0];
  const route = pagePaths.find(route => path === route || (route !== "/" && path.startsWith(`${route}/`)));
  if (!route) return false;
  if (route === "/approvals" && canReviewApprovals(me)) return true;
  return hasAnyPermission(me, PAGE_ACCESS[route]);
}
export function homeFor(me: Viewer): string {
  if (me.roles?.includes("executive") && canAccessPage(me, "/executive")) return "/executive";
  if (me.roles?.includes("sales_manager") && canAccessPage(me, "/sales/approvals")) return "/sales/approvals";
  if (me.roles?.includes("sales_officer") && canAccessPage(me, "/sales/day")) return "/sales/day";
  const plant = PLANT_HOME.find(([role, path]) => me.roles?.includes(role) && canAccessPage(me, path));
  if (plant) return plant[1];
  const preferred = ["/", "/receivables/receipts", "/reports", "/settings", ...Object.keys(PAGE_ACCESS)].filter((path) => !PERSONAL_PAGES.includes(path));
  return preferred.find(path => canAccessPage(me, path)) ?? "/unavailable?reason=no-access";
}
