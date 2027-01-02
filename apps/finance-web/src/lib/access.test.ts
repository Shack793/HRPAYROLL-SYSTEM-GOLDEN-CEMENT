import { describe, expect, it } from "vitest";
import { canAccessPage, canReviewRequest, homeFor, isStaff } from "./access";

const viewer = (permissions: string[], roles: string[] = []) => ({ permissions, roles });

describe("role-scoped workspace access", () => {
  it("opens payables controls by task permission and allows an executive co-signature", () => {
    const manager = viewer(["FINANCE_VIEW", "PAYABLES_MANAGE"], ["finance_manager"]);
    for (const path of ["/finance/payables/suppliers", "/finance/payables/bills", "/finance/payables/received", "/finance/payables/advances"]) {
      expect(canAccessPage(manager, path)).toBe(true);
      expect(canAccessPage(viewer(["FINANCE_VIEW"]), path)).toBe(false);
    }
    expect(canAccessPage(viewer(["PAYMENT_RUN"]), "/finance/payables/advances")).toBe(true);
    expect(canReviewRequest(viewer([], ["executive"]), "finance_manager", "executive")).toBe(true);
    expect(canReviewRequest(viewer([], ["executive"]), "finance_manager")).toBe(false);
    expect(canReviewRequest(viewer([], ["finance_officer"]), "finance_manager", "executive")).toBe(false);
  });
  it("keeps executive intelligence behind its own permission and gives executives their cockpit landing page", () => {
    expect(canAccessPage(viewer(["FINANCE_VIEW", "REPORTS_VIEW", "COMMAND_CENTRE"]), "/executive")).toBe(false);
    // Finance supervisors and managers share EXECUTIVE_VIEW (sales overview, complaints), but the cockpit is the executive's alone.
    expect(canAccessPage(viewer(["FINANCE_VIEW", "EXECUTIVE_VIEW", "COMMAND_CENTRE", "SALES_VIEW"], ["finance_supervisor"]), "/executive")).toBe(false);
    expect(canAccessPage(viewer(["FINANCE_VIEW", "EXECUTIVE_VIEW", "COMMAND_CENTRE", "SALES_VIEW"], ["finance_supervisor"]), "/sales")).toBe(true);
    const executive = viewer(["FINANCE_VIEW", "EXECUTIVE_VIEW", "EXECUTIVE_COCKPIT", "COMMAND_CENTRE"], ["executive"]);
    expect(canAccessPage(executive, "/executive")).toBe(true);
    expect(homeFor(executive)).toBe("/executive");
    expect(canAccessPage(executive, "/finance/billing/invoices")).toBe(false);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/executive")).toBe(false);
  });
  it("does not treat FINANCE_VIEW as permission to use every module", () => {
    const me = viewer(["FINANCE_VIEW", "RECEIPTS_RECORD", "ALLOCATE"]);
    expect(homeFor(me)).toBe("/finance/receivables/receipts");
    expect(canAccessPage(me, "/finance/receivables/receipts?new=1")).toBe(true);
    for (const path of ["/finance", "/finance/settings", "/finance/customers/123", "/finance/billing/runs?new=1", "/finance/approvals", "/unknown"]) expect(canAccessPage(me, path)).toBe(false);
  });
  it("keeps explicit auditing, reporting and customer permissions scoped", () => {
    const auditor = viewer(["FINANCE_VIEW", "AUDIT_VIEW", "REPORTS_VIEW", "EXPORTS"]);
    expect(homeFor(auditor)).toBe("/finance/reports");
    expect(canAccessPage(auditor, "/finance/reports/income-statement")).toBe(true);
    expect(canAccessPage(auditor, "/finance/audit")).toBe(true);
    expect(canAccessPage(auditor, "/finance/settings")).toBe(false);
    expect(homeFor(viewer(["PORTAL_SELF", "PORTAL_ACCOUNT"]))).toBe("/portal");
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/finance/customers")).toBe(false);
    expect(homeFor(viewer([]))).toBe("/unavailable?reason=no-access");
  });
  it("keeps a distributor's account and retailers away from the retailers it adds", () => {
    const distributor = viewer(["PORTAL_SELF", "PORTAL_ACCOUNT"]), retailer = viewer(["PORTAL_SELF"]);
    expect(homeFor(retailer)).toBe("/portal/retailer");
    for (const page of ["/portal/account", "/portal/account?tab=statement", "/portal/team", "/portal/team/orders"]) {
      expect(canAccessPage(retailer, page)).toBe(false);
      expect(canAccessPage(distributor, page)).toBe(true);
    }
    for (const page of ["/portal/retailer", "/portal/orders", "/portal/order", "/portal/tracking"]) expect(canAccessPage(retailer, page)).toBe(true);
  });
  it("lets every staff member and customer open their own profile without making it a landing page", () => {
    expect(canAccessPage(viewer(["FINANCE_VIEW", "RECEIPTS_RECORD"]), "/profile?account=success")).toBe(true);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/portal/profile")).toBe(true);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/profile")).toBe(false);
    expect(homeFor(viewer(["FINANCE_VIEW"]))).toBe("/unavailable?reason=no-access");
  });
  it("gives each plant role only its own stage of the line, and keeps it out of finance", () => {
    const PLANT = ["/operations", "/operations/dashboard", "/operations/approvals", "/operations/appointments", "/operations/gate", "/operations/weighbridge", "/operations/manual-entry",
      "/operations/manual-records", "/operations/loading", "/operations/register", "/operations/warehouse", "/operations/production", "/operations/planning", "/operations/fleet"];
    const roles: [string, string[], string, string[]][] = [
      ["appointment_officer", ["FLEET_MANAGE", "APPOINTMENTS_MANAGE"], "/operations/appointments", ["/operations/appointments", "/operations/fleet"]],
      ["weighbridge_operator", ["WEIGHBRIDGE_RECORD", "WEIGHBRIDGE_VIEW", "GATE_RECORD", "WEIGHBRIDGE_GATE"], "/operations/dashboard",
        ["/operations/appointments", "/operations/dashboard", "/operations/gate", "/operations/weighbridge", "/operations/manual-entry", "/operations/manual-records", "/operations/loading", "/operations/register"]],
      ["raw_material_officer", ["RAW_MATERIALS_MANAGE"], "/operations/warehouse", ["/operations/warehouse", "/operations/production", "/operations/planning"]],
      ["finished_goods_officer", ["FINISHED_GOODS_MANAGE", "BOQ_EDIT"], "/operations/production",
        ["/operations/loading", "/operations/warehouse", "/operations/production", "/operations/planning"]],
      ["operations_supervisor", ["OPERATIONS_OVERSIGHT", "OPERATIONS_APPROVE"], "/operations/approvals", PLANT.filter((p) => p !== "/operations/manual-entry")],
      ["operations_viewer", ["OPERATIONS_OVERSIGHT"], "/operations", PLANT.filter((p) => p !== "/operations/approvals" && p !== "/operations/manual-entry")],
    ];
    for (const [role, permissions, home, pages] of roles) {
      const me = viewer(["OPERATIONS_VIEW", ...permissions], [role]);
      expect(homeFor(me)).toBe(home);
      for (const page of PLANT) expect([role, page, canAccessPage(me, page)]).toEqual([role, page, pages.includes(page)]);
      expect(canAccessPage(me, "/profile")).toBe(true);
      for (const path of ["/finance", "/finance/billing/invoices", "/sales/orders", "/finance/ledger/journals", "/finance/settings"]) expect(canAccessPage(me, path)).toBe(false);
    }
    // Working in the plant opens no page by itself.
    expect(PLANT.some((p) => canAccessPage(viewer(["OPERATIONS_VIEW"], []), p))).toBe(false);
    expect(canAccessPage(viewer(["OPERATIONS_VIEW", "OPERATIONS_OVERSIGHT"], ["operations_viewer"]), "/operations/weighbridge?status=HELD")).toBe(true);
    expect(canAccessPage(viewer(["FINANCE_VIEW", "RECEIPTS_RECORD"]), "/operations")).toBe(false);
    // Finance staff with reports open nothing in the plant.
    expect(PLANT.filter((p) => canAccessPage(viewer(["FINANCE_VIEW", "REPORTS_VIEW"]), p))).toEqual([]);
  });
  it("opens the fleet on the road, supply, bulk bookings and the driver's own trips only to their roles", () => {
    const FLEET = ["/operations/tracking", "/operations/fleet-approvals", "/operations/routes", "/operations/fuel", "/operations/supply", "/operations/supply/abc", "/operations/bulk", "/operations/bulk/abc", "/driver",
      "/driver/trips/abc", "/driver/fuel"];
    const roles: [string, string[], string, string[]][] = [
      // The appointments officer runs a vessel's trucks: they hold, resume and complete its discharge.
      ["appointment_officer", ["FLEET_MANAGE", "APPOINTMENTS_MANAGE", "FLEET_APPROVE", "FLEET_TRACK", "FUEL_REQUEST", "FUEL_ISSUE"], "/operations/appointments",
        ["/operations/tracking", "/operations/fleet-approvals", "/operations/routes", "/operations/fuel", "/operations/supply", "/operations/supply/abc", "/operations/bulk", "/operations/bulk/abc"]],
      ["operations_supervisor", ["OPERATIONS_OVERSIGHT", "OPERATIONS_APPROVE", "FLEET_APPROVE", "FLEET_TRACK"], "/operations/approvals",
        ["/operations/tracking", "/operations/fleet-approvals", "/operations/routes", "/operations/fuel", "/operations/supply", "/operations/supply/abc", "/operations/bulk", "/operations/bulk/abc"]],
      ["operations_viewer", ["OPERATIONS_OVERSIGHT", "FLEET_TRACK"], "/operations", ["/operations/tracking", "/operations/routes", "/operations/fuel", "/operations/supply", "/operations/supply/abc",
        "/operations/bulk", "/operations/bulk/abc"]],
      ["raw_material_officer", ["RAW_MATERIALS_MANAGE", "SUPPLY_MANAGE"], "/operations/warehouse", ["/operations/supply", "/operations/supply/abc", "/operations/bulk", "/operations/bulk/abc"]],
      ["finished_goods_officer", ["FINISHED_GOODS_MANAGE"], "/operations/production", ["/operations/bulk", "/operations/bulk/abc"]],
      ["driver", ["DRIVER_APP"], "/driver", ["/driver", "/driver/trips/abc", "/driver/fuel"]],
    ];
    for (const [role, permissions, home, pages] of roles) {
      const me = viewer(["OPERATIONS_VIEW", ...permissions], [role]);
      expect([role, homeFor(me)]).toEqual([role, home]);
      for (const page of FLEET) expect([role, page, canAccessPage(me, page)]).toEqual([role, page, pages.includes(page)]);
    }
    // A driver sees nothing else of the plant, and nothing of finance.
    const driver = viewer(["OPERATIONS_VIEW", "DRIVER_APP"], ["driver"]);
    for (const path of ["/operations", "/operations/appointments", "/operations/fleet", "/operations/gate", "/", "/sales/orders"]) expect(canAccessPage(driver, path)).toBe(false);
    expect(canAccessPage(driver, "/profile")).toBe(true);
  });
  it("sends the HSE, laboratory and corporate affairs roles to their own work and keeps them out of each other's", () => {
    const hse = viewer(["OPERATIONS_VIEW", "HSE_VIEW", "HSE_MANAGE", "SAFETY_REPORT"], ["hse_officer"]);
    expect(homeFor(hse)).toBe("/operations/hse");
    for (const path of ["/operations/hse", "/operations/hse/permits", "/operations/hse/report", "/operations/hse/waste", "/messages", "/profile"]) expect([path, canAccessPage(hse, path)]).toEqual([path, true]);
    for (const path of ["/operations/lab", "/corporate", "/operations/supply", "/finance/suppliers"]) expect([path, canAccessPage(hse, path)]).toEqual([path, false]);
    const lab = viewer(["OPERATIONS_VIEW", "QUALITY_VIEW", "QUALITY_RECORD", "QUALITY_APPROVE", "SAFETY_REPORT"], ["quality_manager"]);
    expect(homeFor(lab)).toBe("/operations/lab");
    expect(canAccessPage(lab, "/operations/lab/specifications")).toBe(true);
    expect(canAccessPage(lab, "/operations/hse")).toBe(false);
    expect(canAccessPage(lab, "/operations/hse/report")).toBe(true);
    expect(canAccessPage(lab, "/operations/hse/waste")).toBe(false);
    const logistics = viewer(["OPERATIONS_VIEW", "APPOINTMENTS_MANAGE", "SAFETY_REPORT"], ["appointment_officer"]);
    const scale = viewer(["OPERATIONS_VIEW", "WEIGHBRIDGE_RECORD", "SAFETY_REPORT"], ["weighbridge_operator"]);
    for (const who of [logistics, scale]) {
      expect(canAccessPage(who, "/operations/hse/waste")).toBe(true);
      expect(canAccessPage(who, "/operations/hse")).toBe(false);
      expect(canAccessPage(who, "/operations/hse/environment")).toBe(false);
    }
    const corporate = viewer(["COMPLIANCE_VIEW", "COMPLIANCE_MANAGE", "SAFETY_REPORT"], ["corporate_affairs_officer"]);
    expect(isStaff(corporate.permissions)).toBe(true);
    expect(homeFor(corporate)).toBe("/corporate");
    for (const path of ["/corporate", "/corporate/requests/abc", "/corporate/licences", "/messages", "/profile"]) expect([path, canAccessPage(corporate, path)]).toEqual([path, true]);
    expect(canAccessPage(corporate, "/operations/hse/report")).toBe(true);
    for (const path of ["/operations", "/finance"]) expect([path, canAccessPage(corporate, path)]).toEqual([path, false]);
    expect(canAccessPage(viewer(["COMPLIANCE_VIEW", "COMPLIANCE_MANAGE"], ["corporate_affairs_officer"]), "/operations/hse/report")).toBe(false);
    const admin = viewer(["FINANCE_VIEW", "COMMAND_CENTRE", "SETTINGS_EDIT", "STAFF_MANAGE", "SUPPLIERS_MANAGE"], ["system_admin", "operations_supervisor"]);
    expect(canAccessPage(admin, "/finance")).toBe(true);
    expect(canAccessPage(admin, "/finance/suppliers")).toBe(true);
    expect(isStaff([])).toBe(false);
  });
  it("sends procurement and the general manager to their own pages and shows other staff only their requisitions", () => {
    const buyer = viewer(["OPERATIONS_VIEW", "PROCUREMENT_VIEW", "PROCUREMENT_MANAGE"], ["procurement_officer"]);
    expect(homeFor(buyer)).toBe("/procurement");
    for (const path of ["/procurement", "/procurement/quotes", "/procurement/suppliers", "/procurement/requisitions"]) expect([path, canAccessPage(buyer, path)]).toEqual([path, true]);
    expect(canAccessPage(buyer, "/management")).toBe(false);
    const manager = viewer(["OPERATIONS_VIEW", "OPERATIONS_OVERSIGHT", "PROCUREMENT_VIEW", "PROCUREMENT_APPROVE", "MANAGEMENT_VIEW"], ["general_manager"]);
    expect(homeFor(manager)).toBe("/management");
    expect(canAccessPage(manager, "/procurement/orders")).toBe(true);
    const gm = viewer(["OPERATIONS_VIEW", "OPERATIONS_OVERSIGHT", "MANAGEMENT_VIEW", "COMPLIANCE_VIEW"], ["general_manager"]);
    expect(homeFor(gm)).toBe("/management");
    expect(canAccessPage(gm, "/corporate/licences")).toBe(true);
    const staff = viewer(["OPERATIONS_VIEW"], ["hse_officer"]);
    expect(canAccessPage(staff, "/procurement/requisitions")).toBe(true);
    for (const path of ["/procurement", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/management"]) expect([path, canAccessPage(staff, path)]).toEqual([path, false]);
    const store = viewer(["OPERATIONS_VIEW", "RAW_MATERIALS_MANAGE"], ["raw_material_officer"]);
    expect(canAccessPage(store, "/procurement/receiving")).toBe(false);
    expect(canAccessPage(store, "/procurement/orders")).toBe(false);
    expect(canAccessPage(viewer(["OPERATIONS_VIEW", "PROCUREMENT_VIEW", "PROCUREMENT_MANAGE"], ["procurement_officer"]), "/procurement/stock")).toBe(true);
    expect(canAccessPage(viewer(["FINANCE_VIEW", "PAYABLES_EDIT"], ["finance_officer"]), "/procurement/stock")).toBe(false);
    expect(canAccessPage(viewer(["OPERATIONS_VIEW"], ["hse_officer"]), "/procurement/stock")).toBe(false);
    const officer = viewer(["FINANCE_VIEW", "PAYABLES_EDIT", "PAYMENT_RUN"], ["finance_officer"]);
    for (const path of ["/procurement/requisitions", "/procurement/invoices"]) expect([path, canAccessPage(officer, path)]).toEqual([path, true]);
    for (const path of ["/procurement", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/suppliers"]) expect([path, canAccessPage(officer, path)]).toEqual([path, false]);
  });
  it("sends the control room to the mill log and lets the plant's readers open it", () => {
    const room = viewer(["OPERATIONS_VIEW", "MILL_LOG_VIEW", "MILL_LOG_RECORD", "SAFETY_REPORT"], ["control_room"]);
    expect(isStaff(room.permissions)).toBe(true);
    expect(homeFor(room)).toBe("/operations/mill-log");
    for (const path of ["/operations/mill-log", "/operations/hse/report", "/messages", "/profile"]) expect([path, canAccessPage(room, path)]).toEqual([path, true]);
    for (const path of ["/operations", "/operations/production", "/operations/warehouse", "/operations/lab", "/finance"]) expect([path, canAccessPage(room, path)]).toEqual([path, false]);
    for (const reader of [viewer(["OPERATIONS_VIEW", "QUALITY_VIEW", "MILL_LOG_VIEW"], ["lab_analyst"]), viewer(["OPERATIONS_VIEW", "MANAGEMENT_VIEW", "MILL_LOG_VIEW"], ["general_manager"])]) {
      expect(canAccessPage(reader, "/operations/mill-log")).toBe(true);
    }
    expect(canAccessPage(viewer(["OPERATIONS_VIEW", "GATE_RECORD"], ["gate_officer"]), "/operations/mill-log")).toBe(false);
  });
  it("adds up the pages of a sign-in that holds roles from several modules", () => {
    const multiRole = viewer([
      "FINANCE_VIEW", "RECEIPTS_RECORD", "ALLOCATE",
      "SALES_VIEW", "SALES_ORDERS",
      "OPERATIONS_VIEW", "WEIGHBRIDGE_RECORD",
    ], ["finance_officer", "sales_officer", "weighbridge_operator", "hr_officer", "employee"]);
    expect(homeFor(multiRole)).toBe("/sales/day");
    for (const path of ["/finance/receivables/receipts", "/sales/orders", "/operations/dashboard", "/operations/weighbridge"]) {
      expect(canAccessPage(multiRole, path)).toBe(true);
    }
    expect(canAccessPage(multiRole, "/finance/settings")).toBe(false);
  });
  it("lets an HR administrator manage every sign-in without opening finance data", () => {
    const hrAdmin = viewer(["STAFF_MANAGE"], ["hr_admin"]);
    expect(canAccessPage(hrAdmin, "/finance/staff")).toBe(true);
    expect(homeFor(hrAdmin)).toBe("/finance/staff");
    for (const path of ["/finance", "/finance/customers", "/operations", "/sales/orders", "/finance/settings"]) {
      expect(canAccessPage(hrAdmin, path)).toBe(false);
    }
  });
  it("matches approver seniority without granting approval powers to administrators", () => {
    expect(canReviewRequest(viewer([], ["finance_manager"]), "finance_supervisor")).toBe(true);
    expect(canReviewRequest(viewer([], ["finance_supervisor"]), "finance_manager")).toBe(false);
    expect(canReviewRequest(viewer(["APPROVAL_POLICIES_EDIT"], ["system_admin"]), "credit_controller")).toBe(false);
    expect(canReviewRequest(viewer([], ["finance_manager"]), "unknown")).toBe(false);
  });
  it("sends the secretary to the incoming register and keeps correspondence pages behind their task permissions", () => {
    const secretary = viewer(["CORRESPONDENCE_VIEW", "CORRESPONDENCE_MANAGE", "CORRESPONDENCE_REPORT", "CORRESPONDENCE_ACT", "SAFETY_REPORT"], ["secretary"]);
    expect(isStaff(secretary.permissions)).toBe(true);
    expect(homeFor(secretary)).toBe("/correspondence/incoming");
    for (const path of ["/correspondence/incoming", "/correspondence/outgoing", "/correspondence/inbox", "/correspondence/reports", "/profile", "/messages"]) {
      expect([path, canAccessPage(secretary, path)]).toEqual([path, true]);
    }
    expect(canAccessPage(secretary, "/finance")).toBe(false);
    const staff = viewer(["FINANCE_VIEW", "CORRESPONDENCE_VIEW", "CORRESPONDENCE_ACT"], ["employee"]);
    expect(homeFor(staff)).toBe("/correspondence/inbox");
    expect(canAccessPage(staff, "/correspondence/inbox")).toBe(true);
    expect(canAccessPage(staff, "/profile")).toBe(true);
    for (const path of ["/correspondence/incoming", "/correspondence/outgoing", "/correspondence/reports"]) {
      expect([path, canAccessPage(staff, path)]).toEqual([path, false]);
    }
    const manager = viewer(["OPERATIONS_VIEW", "MANAGEMENT_VIEW", "CORRESPONDENCE_VIEW", "CORRESPONDENCE_MINUTE", "CORRESPONDENCE_ACT"], ["general_manager"]);
    expect(homeFor(manager)).toBe("/management");
    expect(canAccessPage(manager, "/correspondence/incoming")).toBe(true);
    expect(canAccessPage(manager, "/correspondence/outgoing")).toBe(true);
    expect(canAccessPage(manager, "/correspondence/reports")).toBe(false);
    const auditor = viewer(["FINANCE_VIEW", "AUDIT_VIEW", "CORRESPONDENCE_VIEW", "CORRESPONDENCE_REPORT"], ["auditor"]);
    expect(canAccessPage(auditor, "/correspondence/reports")).toBe(true);
    expect(canAccessPage(auditor, "/correspondence/incoming")).toBe(true);
    expect(canAccessPage(auditor, "/correspondence/inbox")).toBe(false);
  });
});


describe("staff webmail", () => {
  it("opens for HR employees and managers without finance permissions", () => {
    for (const role of ["employee", "hr_manager", "hr_admin", "hr_officer", "receptionist"]) {
      expect(canAccessPage(viewer([], [role]), "/webmail")).toBe(true);
    }
    expect(canAccessPage(viewer(["OPERATIONS_VIEW"], ["driver"]), "/webmail")).toBe(true);
    expect(canAccessPage(viewer(["FINANCE_VIEW"], ["finance_manager"]), "/webmail")).toBe(true);
    expect(homeFor(viewer(["FINANCE_VIEW"]))).not.toBe("/webmail");
  });
  it("excludes portal accounts and people with no staff access", () => {
    expect(canAccessPage(viewer(["PORTAL_SELF"], ["distributor"]), "/webmail")).toBe(false);
    expect(canAccessPage(viewer(["PORTAL_SELF"], ["employee"]), "/webmail")).toBe(false);
    expect(canAccessPage(viewer([], []), "/webmail")).toBe(false);
  });
});

describe("eMeet", () => {
  it("opens the list and every meeting room for the same staff as My MailBox", () => {
    for (const role of ["employee", "hr_manager", "hr_officer", "receptionist"]) {
      expect(canAccessPage(viewer([], [role]), "/emeet")).toBe(true);
      expect(canAccessPage(viewer([], [role]), "/emeet/bcd-fghj-kmn")).toBe(true);
    }
    expect(canAccessPage(viewer(["FINANCE_VIEW"], ["finance_manager"]), "/emeet/bcd-fghj-kmn")).toBe(true);
    expect(canAccessPage(viewer(["OPERATIONS_VIEW"], ["driver"]), "/emeet")).toBe(true);
    expect(homeFor(viewer(["FINANCE_VIEW"]))).not.toBe("/emeet");
  });
  it("keeps distributors, retailers and people with no staff access out", () => {
    for (const path of ["/emeet", "/emeet/bcd-fghj-kmn"]) {
      expect(canAccessPage(viewer(["PORTAL_SELF"], ["distributor"]), path)).toBe(false);
      expect(canAccessPage(viewer(["PORTAL_SELF"], ["employee"]), path)).toBe(false);
      expect(canAccessPage(viewer([], []), path)).toBe(false);
    }
  });
});
