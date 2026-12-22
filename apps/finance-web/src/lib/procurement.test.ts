// Tests for the procurement label maps and small helpers.
import { describe, expect, it } from "vitest";
import {
  amountIn, awardNeedsReason, awardReasonWhy, BILL_STATUS, decimalBad, expiryWords, label, matchInvoice, ORDER_STATUS, QUOTE_REQUEST_STATUS, QUOTE_STATUS,
  quantityText, quantityWithUnit, receiptProblem, REQUISITION_STATUS, requisitionTotal,
} from "./procurement";

describe("status words", () => {
  it("cover every status the API sends, with the words the screens use", () => {
    expect(Object.keys(REQUISITION_STATUS)).toEqual(["SUBMITTED", "RETURNED", "APPROVED", "ORDERED", "DONE", "REJECTED", "CANCELLED"]);
    expect(Object.keys(ORDER_STATUS)).toHaveLength(8);
    expect(Object.keys(QUOTE_REQUEST_STATUS)).toEqual(["OPEN", "AWARDED", "CANCELLED"]);
    expect(Object.keys(QUOTE_STATUS)).toEqual(["REQUESTED", "RECEIVED", "DECLINED"]);
    expect(Object.keys(BILL_STATUS)).toHaveLength(8);
    expect(BILL_STATUS.ON_HOLD).toEqual(["On hold: Finance review", "warn"]);
    expect(REQUISITION_STATUS.SUBMITTED[0]).toBe("Waiting for the GM");
    expect(ORDER_STATUS.PART_RECEIVED[0]).toBe("Part delivered");
  });
  it("shows an unknown status as it came", () => {
    expect(label(ORDER_STATUS, "NEW_ONE")).toEqual(["NEW_ONE", "neutral"]);
    expect(label(ORDER_STATUS, null)).toEqual(["—", "neutral"]);
  });
});

describe("amounts", () => {
  const fmt = (n: number, o: { symbol: boolean }) => `${o.symbol ? "GH₵ " : ""}${n.toFixed(2)}`;
  it("uses the cedi sign for cedis and the code for other money", () => {
    expect(amountIn(10, "GHS", fmt)).toBe("GH₵ 10.00");
    expect(amountIn(10, "USD", fmt)).toBe("USD 10.00");
    expect(amountIn(null, "USD", fmt)).toBe("—");
    expect(amountIn("328040.50", "GHS", fmt)).toBe("GH₵ 328040.50");
    expect(amountIn("12.5", "EUR", fmt)).toBe("EUR 12.50");
  });
  it("writes a quantity with its unit, singular for one", () => {
    expect([quantityWithUnit("1.000", "JOB"), quantityWithUnit("2", "JOB"), quantityWithUnit("120", "METRE"), quantityWithUnit("0.5", "TONNE")]).toEqual(["1 job", "2 jobs", "120 metres", "0.5 tonnes"]);
  });
  it("shows quantities the API sends as strings without trailing zeros", () => {
    expect([quantityText("328040.000"), quantityText("4.500"), quantityText(12), quantityText(null), quantityText("0.001")]).toEqual(["328,040", "4.5", "12", "0", "0.001"]);
  });
  it("adds up a requisition and rounds to the pesewa", () => {
    expect(requisitionTotal([{ quantity: "2", price: "10.005" }, { quantity: "x", price: "5" }])).toBe(20.01);
  });
  it("rejects zero, too many decimals and text", () => {
    expect(["0", "1.234", "abc", ""].map((v) => decimalBad(v, 2))).toEqual([true, true, true, true]);
    expect(["1", "1.5", ".5", "12.34"].map((v) => decimalBad(v, 2))).toEqual([false, false, false, false]);
  });
});

describe("awarding", () => {
  it("needs a reason when it is not the lowest or too few quotes came in", () => {
    expect(awardNeedsReason({ reasonNeededToAward: false }, { lowest: true })).toBe(false);
    expect(awardNeedsReason({ reasonNeededToAward: false }, { lowest: false })).toBe(true);
    expect(awardNeedsReason({ reasonNeededToAward: true }, { lowest: true })).toBe(true);
    expect(awardReasonWhy({ reasonNeededToAward: false }, { lowest: true })).toBeNull();
    expect(awardReasonWhy({ reasonNeededToAward: true }, { lowest: false })).toContain("not the lowest");
  });
});

describe("documents", () => {
  it("flags what expires within 30 days or has expired", () => {
    expect(expiryWords("2026-12-01", "2026-12-19")).toEqual(["Expired", "bad"]);
    expect(expiryWords("2026-12-19", "2026-12-19")).toEqual(["Expires today", "warn"]);
    expect(expiryWords("2027-01-10", "2026-12-19")).toEqual(["Expires in 22 days", "warn"]);
    expect(expiryWords("2027-06-01", "2026-12-19")).toBeNull();
    expect(expiryWords(null, "2026-12-19")).toBeNull();
  });
});

describe("receiving", () => {
  const line = { orderLineId: "a", received: "", rejected: "", reason: "", remaining: 10, description: "Bags" };
  it("asks for a quantity, a reason for rejects and nothing over what is expected", () => {
    expect(receiptProblem([line])).toContain("at least one line");
    expect(receiptProblem([{ ...line, received: "5", rejected: "6" }])).toContain("not accepted than was delivered");
    expect(receiptProblem([{ ...line, received: "5", rejected: "1" }])).toContain("why");
    expect(receiptProblem([{ ...line, received: "11" }])).toContain("only 10 still to come");
    expect(receiptProblem([{ ...line, received: "5", rejected: "1", reason: "Torn" }])).toBeUndefined();
    expect(receiptProblem([{ ...line, received: "4" }])).toBeUndefined();
  });
});

describe("invoice match", () => {
  const lines = [{ orderLineId: "a", description: "Bags", accepted: 100, poPrice: 10 }];
  it("passes when price, quantity and total agree", () => {
    const m = matchInvoice(lines, {}, 20, 1200, 2);
    expect(m).toEqual({ net: 1000, vat: 200, total: 1200, problems: [] });
  });
  it("says why it does not match", () => {
    expect(matchInvoice(lines, { a: "11" }, 20, 1320, 2).problems[0]).toContain("The price of \"Bags\"");
    expect(matchInvoice(lines, {}, 20, 1500, 2).problems[0]).toContain("printed total");
  });
});
