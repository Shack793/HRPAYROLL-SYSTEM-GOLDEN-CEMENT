import type { Me } from "@pms/api-client";

type Viewer = Pick<Me, "permissions" | "roles">;
// The executive co-signs supplier payment runs (a second signature after the finance manager's).
const REVIEW_ROLES = ["credit_controller", "finance_supervisor", "finance_manager", "executive", "general_manager"];
export const REQUEST_PERMISSIONS = ["CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST", "REFUND_REQUEST", "CREDIT_LIMITS_EDIT", "PRICING_EDIT", "RECEIPTS_REVERSE", "MANUAL_JOURNAL", "PAYABLES_EDIT", "PAYMENT_RUN", "PERIOD_CLOSE", "BUDGETS_EDIT", "CREDIT_CONTROL"];

/** Visibility follows task permissions from /me, never the broad FINANCE_VIEW grant. */
export const PAGE_ACCESS: Record<string, readonly string[]> = {
  // The Command centre, Finance & Billing's front page. Matched exactly: the finance pages below are not inside it.
  "/finance": ["COMMAND_CENTRE"],
  "/executive": ["EXECUTIVE_COCKPIT"],
  "/finance/approvals": ["APPROVAL_POLICIES_EDIT", ...REQUEST_PERMISSIONS],
  "/finance/reports": ["REPORTS_VIEW"],
  "/sales/intelligence": ["SALES_ORDERS"],
  "/sales": ["SALES_APPROVE", "EXECUTIVE_VIEW"],
  // Officers reach the queue only on the days they stand in for the sales manager (the page says so); the menu shows it to the manager.
  "/sales/approvals": ["SALES_APPROVE", "SALES_ORDERS"],
  "/sales/day": ["SALES_ORDERS"],
  "/sales/orders": ["SALES_VIEW"],
  // The whole company's finished-cement stock, for the sales manager.
  "/sales/stock": ["SALES_APPROVE"],
  "/sales/plan": ["SALES_VIEW"],
  "/sales/distributors": ["SALES_VIEW"],
  "/sales/claims": ["SALES_VIEW"],
  // Anonymous complaints from distributors and retailers: the sales manager and the executive.
  "/sales/complaints": ["SALES_APPROVE", "EXECUTIVE_VIEW"],
  "/sales/applications": ["SALES_ORDERS", "SALES_APPROVE"],
  "/sales/applications/new": ["SALES_ORDERS"],
  "/sales/team": ["SALES_VIEW"],
  "/sales/rebates": ["REBATES_MANAGE"],
  "/sales/profitability": ["MARGINS_VIEW"],
  "/finance/receivables/notices": ["RECEIPTS_RECORD"],
  "/finance/billing/unbilled": ["BILLING_RUN"],
  "/finance/billing/runs": ["BILLING_RUN"],
  "/finance/billing/invoices": ["INVOICE_ISSUE", "DEBIT_NOTE_CREATE", "CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST"],
  "/finance/billing/corrections": ["CREDIT_NOTE_REQUEST", "WRITE_OFF_REQUEST", "REFUND_REQUEST"],
  "/finance/receivables/receipts": ["RECEIPTS_RECORD", "RECEIPTS_REVERSE"],
  "/finance/receivables/allocation": ["ALLOCATE"],
  "/finance/receivables/rebates": ["REBATES_MANAGE", "CREDIT_NOTE_REQUEST"],
  "/finance/customers": ["CUSTOMERS_EDIT", "CREDIT_CONTROL", "CREDIT_LIMITS_EDIT"],
  "/finance/credit": ["CREDIT_CONTROL", "CREDIT_LIMITS_EDIT"],
  "/finance/wallets": ["WALLETS_MANAGE"],
  "/finance/collections": ["COLLECTIONS_WORK"],
  "/finance/banking": ["BANK_RECONCILE"],
  "/finance/payables/suppliers": ["PAYABLES_EDIT", "PAYABLES_MANAGE"],
  "/finance/payables/purchase-invoices": ["PAYABLES_EDIT", "PAYABLES_MANAGE"],
  "/finance/payables/bills": ["PAYABLES_EDIT", "PAYABLES_MANAGE"],
  "/finance/payables/received": ["PAYABLES_EDIT", "PAYABLES_MANAGE"],
  "/finance/payables/advances": ["PAYABLES_EDIT", "PAYABLES_MANAGE", "PAYMENT_RUN"],
  "/finance/payables/runs": ["PAYMENT_RUN"],
  "/finance/payables/vouchers": ["PAYABLES_EDIT", "PAYABLES_MANAGE", "PAYMENT_RUN"],
  "/finance/ledger/journals": ["MANUAL_JOURNAL"],
  "/finance/ledger/trial-balance": ["MANUAL_JOURNAL", "PERIOD_CLOSE", "LEDGER_ADMIN"],
  "/finance/ledger/close": ["PERIOD_CLOSE"],
  "/finance/ledger/accounts": ["LEDGER_ADMIN"],
  "/finance/costing": ["COSTING_EDIT"],
  "/finance/profitability": ["MARGINS_VIEW"],
  "/finance/budgets": ["BUDGETS_EDIT"],
  "/finance/pricing": ["PRICING_EDIT"],
  "/finance/staff": ["STAFF_MANAGE"],
  "/finance/settings": ["SETTINGS_EDIT"],
  "/finance/audit": ["AUDIT_VIEW"],
  "/portal": ["PORTAL_SELF"],
  // The distributor's account and its retailers: the owner's, never a retailer's.
  "/portal/account": ["PORTAL_ACCOUNT"],
  "/portal/team": ["PORTAL_ACCOUNT"],
  "/portal/stock": ["PORTAL_ACCOUNT"],
  // Plant: each role opens only its own stage of the line; supervisor and viewer see every stage.
  "/operations": ["OPERATIONS_OVERSIGHT"],
  "/operations/approvals": ["OPERATIONS_APPROVE"],
  "/operations/appointments": ["APPOINTMENTS_MANAGE", "OPERATIONS_OVERSIGHT", "GATE_RECORD", "WEIGHBRIDGE_RECORD"],
  // Several trucks booked at once for a vessel's discharge or a large order, and their collective weight.
  "/operations/bulk": ["APPOINTMENTS_MANAGE", "OPERATIONS_OVERSIGHT", "OPERATIONS_APPROVE", "FLEET_TRACK", "SUPPLY_MANAGE", "RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE"],
  "/operations/gate": ["GATE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/operations/dashboard": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/operations/weighbridge": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/operations/manual-entry": ["WEIGHBRIDGE_RECORD"],
  "/operations/manual-records": ["WEIGHBRIDGE_RECORD", "OPERATIONS_APPROVE", "OPERATIONS_OVERSIGHT"],
  "/operations/loading": ["FINISHED_GOODS_MANAGE", "WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  // The day's weighings against billing, kept by the weighbridge and the operations supervisor.
  "/operations/register": ["WEIGHBRIDGE_RECORD", "OPERATIONS_OVERSIGHT"],
  "/operations/warehouse": ["RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE", "OPERATIONS_OVERSIGHT"],
  "/operations/production": ["FINISHED_GOODS_MANAGE", "RAW_MATERIALS_MANAGE", "OPERATIONS_OVERSIGHT"],
  "/operations/planning": ["RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE", "OPERATIONS_OVERSIGHT"],
  "/operations/mill-log": ["MILL_LOG_VIEW"],
  "/operations/fleet": ["FLEET_MANAGE", "OPERATIONS_OVERSIGHT"],
  // The fleet on the road: where trucks are, the routes they follow, their approvals and fuel.
  "/operations/tracking": ["FLEET_TRACK", "OPERATIONS_OVERSIGHT"],
  "/operations/fleet-approvals": ["FLEET_APPROVE"],
  "/operations/routes": ["FLEET_MANAGE", "APPOINTMENTS_MANAGE", "FLEET_TRACK", "OPERATIONS_OVERSIGHT"],
  "/operations/fuel": ["FUEL_REQUEST", "FUEL_ISSUE", "FLEET_APPROVE", "OPERATIONS_OVERSIGHT"],
  // Supply: bulk discharges of raw material against the tonnes expected.
  "/operations/supply": ["SUPPLY_MANAGE", "OPERATIONS_OVERSIGHT", "OPERATIONS_APPROVE", "APPOINTMENTS_MANAGE"],
  "/operations/hse": ["HSE_VIEW"],
  "/operations/hse/report": ["SAFETY_REPORT"],
  "/operations/hse/waste": ["HSE_VIEW", "APPOINTMENTS_MANAGE", "WEIGHBRIDGE_RECORD"],
  "/operations/lab": ["QUALITY_VIEW"],
  "/procurement": ["PROCUREMENT_VIEW"],
  "/procurement/requisitions": ["OPERATIONS_VIEW", "FINANCE_VIEW", "COMPLIANCE_VIEW", "PROCUREMENT_VIEW"],
  "/procurement/quotes": ["PROCUREMENT_VIEW"],
  "/procurement/orders": ["PROCUREMENT_VIEW"],
  "/procurement/delivery-appointments": ["PROCUREMENT_VIEW", "GATE_RECORD", "OPERATIONS_OVERSIGHT", "APPOINTMENTS_MANAGE", "WAREHOUSE_RECEIVE", "PAYABLES_EDIT", "PAYABLES_MANAGE"],
  "/procurement/receiving": ["PROCUREMENT_VIEW"],
  "/procurement/invoices": ["PAYABLES_EDIT", "PROCUREMENT_VIEW"],
  "/procurement/suppliers": ["PROCUREMENT_VIEW"],
  "/procurement/stock": ["PROCUREMENT_VIEW"],
  "/management": ["MANAGEMENT_VIEW"],
  "/management/profitability": ["MARGINS_VIEW"],
  "/corporate": ["COMPLIANCE_VIEW"],
  "/finance/suppliers": ["SUPPLIERS_MANAGE"],
  "/finance/materials": ["MATERIALS_MANAGE"],
  // A company driver's own trips, from their phone.
  "/driver": ["DRIVER_APP"],
  // Correspondence: the secretary runs the registers, the general manager minutes and approves, every staff member has an inbox.
  "/correspondence/inbox": ["CORRESPONDENCE_ACT"],
  "/correspondence/incoming": ["CORRESPONDENCE_MANAGE", "CORRESPONDENCE_MINUTE", "CORRESPONDENCE_REPORT"],
  "/correspondence/outgoing": ["CORRESPONDENCE_MANAGE", "CORRESPONDENCE_MINUTE", "CORRESPONDENCE_REPORT"],
  "/correspondence/reports": ["CORRESPONDENCE_REPORT"],
  // Everyone's own account page; distributors have theirs at /portal/profile.
  "/profile": ["FINANCE_VIEW", "OPERATIONS_VIEW", "COMPLIANCE_VIEW", "CORRESPONDENCE_VIEW"],
  // Messages: everyone's own conversations; distributors have theirs at /portal/messages.
  "/messages": ["FINANCE_VIEW", "OPERATIONS_VIEW", "COMPLIANCE_VIEW", "CORRESPONDENCE_VIEW"],
};
/** Where each plant role starts its day. */
const PLANT_HOME: [string, string][] = [
  ["driver", "/driver"],
  ["operations_supervisor", "/operations/approvals"], ["weighbridge_operator", "/operations/dashboard"],
  ["raw_material_officer", "/operations/warehouse"], ["finished_goods_officer", "/operations/production"],
  ["appointment_officer", "/operations/appointments"], ["control_room", "/operations/mill-log"],
  ["hse_manager", "/operations/hse"], ["hse_officer", "/operations/hse"], ["quality_manager", "/operations/lab"], ["lab_analyst", "/operations/lab"],
  ["procurement_officer", "/procurement"], ["general_manager", "/management"],
  ["corporate_affairs_head", "/corporate"], ["corporate_affairs_officer", "/corporate"], ["operations_viewer", "/operations"],
];
const STAFF_PERMISSIONS = ["FINANCE_VIEW", "OPERATIONS_VIEW", "COMPLIANCE_VIEW", "STAFF_MANAGE", "CORRESPONDENCE_MANAGE"];
export function isStaff(permissions: readonly string[] | null | undefined): boolean {
  return (permissions ?? []).some((p) => STAFF_PERMISSIONS.includes(p));
}
/** Pages that belong to the person rather than to a job: reachable, but never anyone's landing page. */
const PERSONAL_PAGES = ["/webmail", "/emeet", "/profile", "/messages", "/procurement/requisitions"];

const pagePaths = Object.keys(PAGE_ACCESS).sort((a, b) => b.length - a.length);

export function canReviewRequest(me: Viewer, requiredRole: string | null | undefined, coSignerRole?: string | null, altRole?: string | null): boolean {
  if (!requiredRole) return false;
  if (coSignerRole && me.roles?.includes(coSignerRole)) return true;
  if (altRole && me.roles?.includes(altRole)) return true;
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
export function canAccessWebmail(me: Viewer): boolean {
  if (me.permissions?.includes("PORTAL_SELF")) return false;
  return isStaff(me.permissions) || (me.roles ?? []).some(role => ["hr_admin", "hr_officer", "hr_manager", "receptionist", "employee"].includes(role));
}
/** eMeet video meetings: the same people as My MailBox (staff, never distributors or retailers). */
export function canAccessEmeet(me: Viewer): boolean {
  return canAccessWebmail(me);
}
export function canAccessPage(me: Viewer, href: string): boolean {
  const path = href.split(/[?#]/)[0];
  if (path === "/webmail") return canAccessWebmail(me);
  if (path === "/emeet" || path.startsWith("/emeet/")) return canAccessEmeet(me);
  const route = pagePaths.find(route => path === route || (route !== "/finance" && path.startsWith(`${route}/`)));
  if (!route) return false;
  if (route === "/finance/approvals" && canReviewApprovals(me)) return true;
  return hasAnyPermission(me, PAGE_ACCESS[route]);
}
export function homeFor(me: Viewer): string {
  if (me.permissions?.includes("PORTAL_SELF") && !me.permissions.includes("PORTAL_ACCOUNT")) return "/portal/retailer";
  if (me.roles?.includes("executive") && canAccessPage(me, "/executive")) return "/executive";
  if (me.roles?.includes("sales_manager") && canAccessPage(me, "/sales/approvals")) return "/sales/approvals";
  if (me.roles?.includes("sales_officer") && canAccessPage(me, "/sales/day")) return "/sales/day";
  if (me.roles?.includes("secretary") && canAccessPage(me, "/correspondence/incoming")) return "/correspondence/incoming";
  const plant = PLANT_HOME.find(([role, path]) => me.roles?.includes(role) && canAccessPage(me, path));
  if (plant) return plant[1];
  const preferred = ["/finance", "/finance/receivables/receipts", "/finance/reports", "/finance/settings", "/correspondence/inbox", ...Object.keys(PAGE_ACCESS)].filter((path) => !PERSONAL_PAGES.includes(path));
  return preferred.find(path => canAccessPage(me, path)) ?? "/unavailable?reason=no-access";
}
