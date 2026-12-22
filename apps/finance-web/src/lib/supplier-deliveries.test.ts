import { describe, expect, it } from "vitest";
import { arrivalAllowed, type SupplierDelivery } from "./supplier-deliveries";
const booking = { status: "SCHEDULED", exceptionApproved: false, arrivalFrom: "2026-12-22T10:00:00Z", arrivalTo: "2026-12-22T12:00:00Z" } as SupplierDelivery;
describe("supplier arrival clearance", () => {
  it("accepts the scheduled window and its 30 minute margin", () => {
    expect(arrivalAllowed(booking, Date.parse("2026-12-22T09:30:00Z"))).toBe(true);
    expect(arrivalAllowed(booking, Date.parse("2026-12-22T12:30:00Z"))).toBe(true);
    expect(arrivalAllowed(booking, Date.parse("2026-12-22T09:29:59Z"))).toBe(false);
    expect(arrivalAllowed(booking, Date.parse("2026-12-22T12:30:01Z"))).toBe(false);
  });
  it("allows an approved timing exception while scheduled", () => {
    expect(arrivalAllowed({ ...booking, exceptionApproved: true }, Date.parse("2026-12-22T08:00:00Z"))).toBe(true);
  });
  it("never admits cancelled, pending, already arrived or completed bookings", () => {
    for (const status of ["CANCELLED", "AWAITING_EXCEPTION", "ARRIVED", "RECEIVED", "COMPLETED", "VOIDED"])
      expect(arrivalAllowed({ ...booking, status, exceptionApproved: true }, Date.parse(booking.arrivalFrom))).toBe(false);
  });
});
