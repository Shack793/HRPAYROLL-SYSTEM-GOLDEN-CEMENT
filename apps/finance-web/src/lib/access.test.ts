import { describe, expect, it } from "vitest";
import { canAccessPage, canReviewRequest, homeFor } from "./access";

const viewer = (permissions: string[], roles: string[] = []) => ({ permissions, roles });

describe("role-scoped workspace access", () => {
  it("keeps executive intelligence behind its own permission and gives executives their cockpit landing page", () => {
    expect(canAccessPage(viewer(["FINANCE_VIEW", "REPORTS_VIEW", "COMMAND_CENTRE"]), "/executive")).toBe(false);
    const executive = viewer(["FINANCE_VIEW", "EXECUTIVE_VIEW", "COMMAND_CENTRE"], ["executive"]);
    expect(canAccessPage(executive, "/executive")).toBe(true);
    expect(homeFor(executive)).toBe("/executive");
    expect(canAccessPage(executive, "/billing/invoices")).toBe(false);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/executive")).toBe(false);
  });
  it("does not treat FINANCE_VIEW as permission to use every module", () => {
    const me = viewer(["FINANCE_VIEW", "RECEIPTS_RECORD", "ALLOCATE"]);
    expect(homeFor(me)).toBe("/receivables/receipts");
    expect(canAccessPage(me, "/receivables/receipts?new=1")).toBe(true);
    for (const path of ["/", "/settings", "/customers/123", "/billing/runs?new=1", "/approvals", "/unknown"]) expect(canAccessPage(me, path)).toBe(false);
  });
  it("keeps explicit auditing, reporting and customer permissions scoped", () => {
    const auditor = viewer(["FINANCE_VIEW", "AUDIT_VIEW", "REPORTS_VIEW", "EXPORTS"]);
    expect(homeFor(auditor)).toBe("/reports");
    expect(canAccessPage(auditor, "/reports/income-statement")).toBe(true);
    expect(canAccessPage(auditor, "/audit")).toBe(true);
    expect(canAccessPage(auditor, "/settings")).toBe(false);
    expect(homeFor(viewer(["PORTAL_SELF"]))).toBe("/portal");
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/customers")).toBe(false);
    expect(homeFor(viewer([]))).toBe("/signed-out?error=no-access");
  });
  it("lets every staff member and customer open their own profile without making it a landing page", () => {
    expect(canAccessPage(viewer(["FINANCE_VIEW", "RECEIPTS_RECORD"]), "/profile?account=success")).toBe(true);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/portal/profile")).toBe(true);
    expect(canAccessPage(viewer(["PORTAL_SELF"]), "/profile")).toBe(false);
    expect(homeFor(viewer(["FINANCE_VIEW"]))).toBe("/signed-out?error=no-access");
  });
  it("matches approver seniority without granting approval powers to administrators", () => {
    expect(canReviewRequest(viewer([], ["finance_manager"]), "finance_supervisor")).toBe(true);
    expect(canReviewRequest(viewer([], ["finance_supervisor"]), "finance_manager")).toBe(false);
    expect(canReviewRequest(viewer(["APPROVAL_POLICIES_EDIT"], ["system_admin"]), "credit_controller")).toBe(false);
    expect(canReviewRequest(viewer([], ["finance_manager"]), "unknown")).toBe(false);
  });
});
