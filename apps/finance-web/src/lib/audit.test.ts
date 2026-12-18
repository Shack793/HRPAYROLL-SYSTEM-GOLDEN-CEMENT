import { describe, expect, it } from "vitest";
import { auditAction, auditChanges, auditLabel } from "./audit";

describe("audit details for a nontechnical reader", () => {
  it("shows the screenshot's credit release as labelled changes", () => {
    expect(auditAction("credit.reservation_released")).toBe("Credit reservation released");
    const { fields } = auditChanges('{"status":"ACTIVE"}', '{"status":"RELEASED","reason":"Replacing the anticipated payment reservation (SO-2026-003029)"}');
    expect(fields).toEqual([
      { key: "status", label: "Status", before: "Active", after: "Released", changed: true, technical: false },
      { key: "reason", label: "Reason", before: "Not recorded", after: "Replacing the anticipated payment reservation (SO-2026-003029)", changed: true, technical: false },
    ]);
  });
  it("explains nested fields and items without exposing object syntax", () => {
    const { fields } = auditChanges(null, JSON.stringify({ customer: { creditLimit: 25000 }, items: [{ quantity: 4, unitPrice: 12.5 }] }));
    expect(fields.map((f) => [f.label, f.after])).toEqual([
      ["Customer · Credit limit", "25,000"], ["Items · Item 1 · Quantity", "4"], ["Items · Item 1 · Unit price", "12.5"],
    ]);
  });
  it("keeps zero and false distinct from missing values", () => {
    const { fields } = auditChanges('{"enabled":true,"amount":12}', '{"enabled":false,"amount":0}');
    expect(fields.map((f) => f.after)).toEqual(["No", "0"]);
    expect(auditChanges('{"reason":"Duplicate"}', null).fields[0].after).toBe("Not recorded");
  });
  it("identifies unchanged fields, empty arrays and roles", () => {
    expect(auditChanges('{"roles":["finance_manager"]}', '{"roles":["finance_manager"]}').fields[0])
      .toMatchObject({ changed: false, after: "Finance manager" });
    expect(auditChanges(null, '{"roles":[]}').fields[0].after).toBe("None");
  });
  it("separates internal references from business details", () => {
    const { fields } = auditChanges(null, '{"customerId":"01234567-89ab-cdef-0123-456789abcdef","invoiceNo":"INV-2026-000001"}');
    expect(fields[0].technical).toBe(true);
    expect(fields[1]).toMatchObject({ technical: false, after: "INV-2026-000001" });
  });
  it("does not guess or expose malformed legacy details", () => {
    expect(auditChanges('{broken json', '{"status":"ACTIVE"}')).toMatchObject({ unavailable: true,
      fields: [{ before: "Details unavailable", after: "Active" }] });
  });
  it("renders dates, currency codes and unfamiliar activity names clearly", () => {
    expect(auditLabel("dueDate")).toBe("Due date");
    expect(auditAction("invoice.issued")).toBe("Invoice issued");
    expect(auditChanges(null, '{"dueDate":"2026-12-17","currency":"GHS"}').fields.map((f) => f.after))
      .toEqual(["17 Dec 2026", "GHS"]);
  });
});
