// Tests for the supplier filters and checks.
import { describe, expect, it } from "vitest";
import { EMPTY_FORM, filterSuppliers, supplierBody, tabCounts, type SupplierView, usage, validateSupplier } from "./suppliers";

const s = (o: Partial<SupplierView>): SupplierView => ({
  id: "1", code: "SUP-001", name: "Tema Gypsum Ltd", category: "RAW_MATERIAL", tin: "C0012345678", phone: "+233 24 000 1111", email: null,
  address: null, status: "ACTIVE", createdAt: "2026-01-01", discharges: 0, receiptsYear: 0, ...o,
});
const rows = [s({}), s({ id: "2", code: "SUP-002", name: "Bag Makers", category: "PACKAGING", status: "BLOCKED", tin: null, phone: null }), s({ id: "3", name: "Old Haulier", category: "LOGISTICS", status: "CLOSED" })];

describe("supplier list", () => {
  it("counts and filters by tab, category and search", () => {
    expect(tabCounts(rows)).toEqual({ ACTIVE: 1, BLOCKED: 1, ALL: 3 });
    expect(filterSuppliers(rows, "ACTIVE", "", "").map((r) => r.id)).toEqual(["1"]);
    expect(filterSuppliers(rows, "ALL", "", "PACKAGING").map((r) => r.id)).toEqual(["2"]);
    expect(filterSuppliers(rows, "ALL", "sup-002", "").map((r) => r.id)).toEqual(["2"]);
    expect(filterSuppliers(rows, "ALL", "c0012", "").map((r) => r.id)).toEqual(["1", "3"]);
    expect(filterSuppliers(rows, "ALL", "000 1111", "")).toHaveLength(2);
  });
  it("describes use", () => {
    expect(usage(s({ discharges: 1, receiptsYear: 1 }))).toBe("1 discharge · 1 delivery this year");
    expect(usage(s({ discharges: 3, receiptsYear: 0 }))).toBe("3 discharges · 0 deliveries this year");
  });
});

describe("supplier checks", () => {
  it("accepts a good form and sends clean values", () => {
    const f = { ...EMPTY_FORM, name: " A&B Ltd. (Tema) ", tin: "c0012345678", phone: "+233 (24) 123-4567", email: "a@b.com" };
    expect(validateSupplier(f)).toEqual({});
    expect(supplierBody(f)).toMatchObject({ name: "A&B Ltd. (Tema)", tin: "C0012345678", address: undefined });
  });
  it("explains what is wrong", () => {
    const e = validateSupplier({ ...EMPTY_FORM, name: "A", tin: "123", phone: "12", email: "nope" });
    expect(Object.keys(e).sort()).toEqual(["email", "name", "phone", "tin"]);
    expect(validateSupplier({ ...EMPTY_FORM, name: "Bad*Name" }).name).toMatch(/only letters/);
    expect(validateSupplier({ ...EMPTY_FORM, name: "x".repeat(161) }).name).toMatch(/2 to 160/);
  });
  it("follows the server's rules for each field", () => {
    expect(validateSupplier({ ...EMPTY_FORM, name: "-Acme" }).name).toMatch(/Start the name/);
    expect(validateSupplier({ ...EMPTY_FORM, name: " tema   gypsum ltd " }, ["tema gypsum ltd"]).name).toBe("Already a supplier.");
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", tin: "c 001 234 5678" })).toEqual({});
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", tin: "-0012345678" }).tin).toBeDefined();
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", phone: "024+1234567" }).phone).toBeDefined();
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", email: "a@b.c" }).email).toBeDefined();
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", address: "Plot 4, Tema #2: Gate 3" })).toEqual({});
    expect(validateSupplier({ ...EMPTY_FORM, name: "Acme", address: "Box <1>" }).address).toBeDefined();
  });
});
