import { describe, expect, it } from "vitest";
import { attribute, cents, outcome, suggest, type Invoice, type Source, type Workbench } from "./plan";

const inv = (id: string, balance: string, daysOverdue = 0, extra: Partial<Invoice> = {}): Invoice => ({
  id, invoiceNo: `INV-${id}`, invoiceDate: "2026-11-01", dueDate: "2026-12-01", total: balance, settled: "0", balance, status: "ISSUED",
  daysOverdue, orders: [], claimNo: null, referencedBy: [], ...extra,
});
const src = (id: string | null, amount: string): Source => ({
  receiptId: id, receiptNo: id ? `RCT-${id}` : null, receivedAt: "2026-12-01T10:00:00Z", method: "BANK_TRANSFER", reference: null, amount, ageDays: 3,
});

describe("allocation strategies", () => {
  const invoices = [inv("a", "1000.00", 40), inv("b", "300.00", 0), inv("c", "500.00", 70), inv("d", "200.00", 0, { claimNo: "CL-1" })];

  it("pays the oldest first and skips invoices under a claim", () => {
    const s = suggest("OLDEST", invoices, [], cents("1200"));
    expect(s.a.cents).toBe(100000);
    expect(s.b.cents).toBe(20000);
    expect(s.d).toBeUndefined();
  });

  it("pays the most overdue first", () => {
    const s = suggest("OVERDUE", invoices, [], cents("600"));
    expect(Object.keys(s)).toEqual(["c", "a"]);
    expect(s.c.cents).toBe(50000);
  });

  it("clears as many invoices in full as it can", () => {
    const s = suggest("MOST", invoices, [], cents("850"));
    expect(Object.keys(s).sort()).toEqual(["b", "c"]);
  });

  it("finds invoices that add up exactly to a receipt", () => {
    const s = suggest("EXACT", invoices, [src("r1", "800.00")], cents("800"));
    expect(Object.keys(s).sort()).toEqual(["b", "c"]);
    expect(s.b.source).toBe("r1");
  });

  it("pays invoices a receipt names in its reference", () => {
    const s = suggest("REFERENCE", [inv("a", "1000.00", 0, { referencedBy: ["r2"] }), inv("b", "300.00")], [src("r1", "100"), src("r2", "400")], cents("500"));
    expect(s).toEqual({ a: { cents: 40000, source: "r2" } });
  });
});

describe("attribution", () => {
  it("spends a named receipt first, then the oldest with money left", () => {
    const { flows, short } = attribute({ a: { cents: 30000, source: "r2" }, b: { cents: 25000, source: null } }, [src("r1", "200"), src("r2", "300"), src(null, "100")]);
    expect(short).toEqual([]);
    expect(flows).toEqual([
      { source: "r2", invoiceId: "a", cents: 30000 },
      { source: "r1", invoiceId: "b", cents: 20000 },
      { source: "other", invoiceId: "b", cents: 5000 },
    ]);
  });

  it("notices a receipt asked for more than it has", () => {
    expect(attribute({ a: { cents: 50000, source: "r1" } }, [src("r1", "200")]).short).toEqual(["r1"]);
  });
});

describe("outcome", () => {
  const wb = {
    customer: { id: "c", code: "C1", name: "C", accountType: "ACCOUNT", status: "ACTIVE", termsDays: 30, whtAgent: false, vatWithholdingAgent: false, hasEmail: true, hasPhone: true },
    credit: "1500", held: "0", available: "1500", sources: [], openTotal: "1500.00",
    invoices: [inv("a", "1000.00", 50), inv("b", "500.00", 0)],
    position: { limit: "2000", exposure: "1900", available: "100", overdue: "1000", oldestOverdueDays: 50, onHold: true, holdReasons: [], active: true, maxOverdueDays: 45 },
    heldOrders: [{ id: "o1", orderNo: "SO-1", total: "800", prepayment: false }, { id: "o2", orderNo: "SO-2", total: "50", prepayment: true }],
    autoApply: false, tolerance: "5", whtRate: "0.03", vatWithholdingRate: "0.07", recent: [],
  } as Workbench;

  it("clears the overdue and frees the held credit order", () => {
    const o = outcome(wb, { a: { cents: 100000, source: null } });
    expect(o.overdueCleared).toBe(100000);
    expect(o.oldestAfter).toBe(0);
    expect(o.closes).toBe(1);
    expect(o.releases.map((r) => r.orderNo)).toEqual(["SO-1"]);
  });

  it("frees nothing while the oldest overdue is still past the hold limit", () => {
    expect(outcome(wb, { b: { cents: 50000, source: null } }).releases).toEqual([]);
  });
});
