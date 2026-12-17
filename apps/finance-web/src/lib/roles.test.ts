import { describe, expect, it } from "vitest";
import { rankRoles, roleLabel, roleTitle } from "./roles";

describe("roleTitle", () => {
  it("names an administrator by the role that reaches furthest, whatever order the roles come in", () => {
    expect(roleTitle(["operations_supervisor", "hr_admin", "system_admin", "employee", "default-roles-pms"])).toBe("System administrator");
    expect(roleTitle(["employee", "hr_admin", "operations_supervisor"])).toBe("Operations supervisor");
  });

  it("puts finance, sales and plant roles before HR's, and the employee role last", () => {
    expect(roleTitle(["hr_officer", "employee", "weighbridge_operator"])).toBe("Weighbridge operator");
    expect(roleTitle(["employee", "receptionist"])).toBe("Receptionist");
    expect(roleTitle(["employee"])).toBe("Employee");
  });

  it("names a person with several everyday roles by the senior one", () => {
    expect(roleTitle(["weighbridge_operator", "sales_officer", "finance_officer", "hr_officer", "employee"])).toBe("Finance officer");
  });

  it("says nothing for no roles, and words a role it doesn't know", () => {
    expect(roleTitle([])).toBe("");
    expect(roleTitle(undefined)).toBe("");
    expect(roleLabel("silo_watcher")).toBe("Silo watcher");
    expect(rankRoles(["silo_watcher", "cashier"])).toEqual(["cashier", "silo_watcher"]);
  });
});
