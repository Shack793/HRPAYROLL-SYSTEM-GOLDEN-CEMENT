import { describe, expect, it } from "vitest";
import { plateKey, rawLoadKey, type RawLoad, truckMatches } from "./warehouse";

describe("truck search", () => {
  it("finds a truck however its number is typed", () => {
    expect(truckMatches("GT 8812-21", "gt8812")).toBe(true);
    expect(truckMatches("GT 8812-21", "8812 21")).toBe(true);
    expect(truckMatches("GT 8812-21", "GT-8812-21")).toBe(true);
    expect(truckMatches("GT 8812-21", " gt 88 ")).toBe(true);
  });

  it("leaves out other trucks, and a load with no truck named", () => {
    expect(truckMatches("GR 4521-22", "8812")).toBe(false);
    expect(truckMatches("GR 4521-22", "GT")).toBe(false);
    expect(truckMatches(null, "GT")).toBe(false);
  });

  it("finds every truck when nothing is typed", () => {
    expect(truckMatches("GR 4521-22", "")).toBe(true);
    expect(truckMatches("GR 4521-22", " - ")).toBe(true);
    expect(truckMatches(null, null)).toBe(true);
  });

  it("keeps only letters and digits of a truck number", () => {
    expect(plateKey("gt 8812-21")).toBe("GT881221");
    expect(plateKey(undefined)).toBe("");
  });
});

describe("raw load key", () => {
  const load = (over: Partial<RawLoad>) => ({ kind: "COMPANY_TRUCK", appointmentId: "a1", tripNo: 2, passNo: null, ...over }) as RawLoad;

  it("tells a booking's trips apart, and a supplier's truck by its gate pass", () => {
    expect(rawLoadKey(load({}))).toBe("trip-a1-2");
    expect(rawLoadKey(load({ tripNo: 1 }))).not.toBe(rawLoadKey(load({})));
    expect(rawLoadKey(load({ kind: "SUPPLIER_TRUCK", appointmentId: null, tripNo: 0, passNo: "GP-2026-000009" }))).toBe("pass-GP-2026-000009");
  });
});
