import { describe, expect, it } from "vitest";
import { compactMoney, money, pctChange, tonnes, toNumber } from "../../../../packages/ui/src/lib/format";
import { url } from "./api";

const NBSP = " ";

describe("money", () => {
  it("formats cedis with pesewas and keeps the symbol on the same line", () => {
    expect(money("1240500")).toBe(`GH₵${NBSP}1,240,500.00`);
    expect(money(0.5)).toBe(`GH₵${NBSP}0.50`);
  });
  it("shows a true minus sign for negative amounts", () => {
    expect(money("-760724.00")).toBe(`−GH₵${NBSP}760,724.00`);
  });
  it("can drop the symbol or the pesewas", () => {
    expect(money("1500000", { symbol: false })).toBe("1,500,000.00");
    expect(money("1500000.40", { decimals: false })).toBe(`GH₵${NBSP}1,500,000`);
  });
  it("treats missing or malformed values as zero rather than NaN", () => {
    expect(money(null)).toBe(`GH₵${NBSP}0.00`);
    expect(toNumber("not a number")).toBe(0);
  });
});

describe("compactMoney", () => {
  it("abbreviates large amounts", () => {
    expect(compactMoney("11163881.04")).toBe(`GH₵${NBSP}11.16M`);
    expect(compactMoney(261400)).toBe(`GH₵${NBSP}261.4k`);
    expect(compactMoney(9850)).toBe(`GH₵${NBSP}9,850`);
    expect(compactMoney(2_500_000_000, false)).toBe("2.50B");
  });
});

describe("pctChange", () => {
  it("compares with the earlier figure", () => {
    expect(pctChange(120, 100)).toBeCloseTo(20);
    expect(pctChange(80, 100)).toBeCloseTo(-20);
  });
  it("has no percentage when the earlier figure was zero", () => {
    expect(pctChange(50, 0)).toBeNull();
    expect(pctChange(0, 0)).toBe(0);
  });
});

describe("tonnes", () => {
  it("rounds to a tenth, or to the kilogram when precise", () => {
    expect(tonnes("44.979")).toBe("45.0 t");
    expect(tonnes("44.979", true)).toBe("44.979 t");
  });
});

describe("url", () => {
  it("goes through the BFF and leaves out empty filters", () => {
    expect(url("/api/v1/billing/invoices", { status: "DRAFT", q: "", page: 0, overdue: undefined }))
      .toBe("/finance/api/bff/api/v1/billing/invoices?status=DRAFT&page=0");
  });
  it("repeats array parameters", () => {
    expect(url("/api/v1/x", { id: ["a", "b"] })).toBe("/finance/api/bff/api/v1/x?id=a&id=b");
  });
});
