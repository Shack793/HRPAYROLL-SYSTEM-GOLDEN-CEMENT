import { describe, expect, it } from "vitest";
import { hasHrRole } from "./modules";

describe("HR & Payroll roles", () => {
  it("sends the front desk to HR like the rest of HR's staff", () => {
    expect(hasHrRole(["receptionist"])).toBe(true);
    expect(hasHrRole(["employee"])).toBe(true);
    expect(hasHrRole(["finance_officer", "sales_officer"])).toBe(false);
  });
});
