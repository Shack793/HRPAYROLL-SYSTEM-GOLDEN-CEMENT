// Tests for the shared checks on numbers, lengths, dates and times in the plant forms.
import { describe, expect, it } from "vitest";
import { addYears, decimalOk, localIn, localWithin, tooShort } from "./operations";

describe("decimalOk", () => {
  it("takes numbers in range with no more decimals than allowed", () => {
    expect(decimalOk("12.5", 0, 100, 1)).toBe(true);
    expect(decimalOk("12.50", 0, 100, 1)).toBe(true);
    expect(decimalOk(".5", 0, 1, 1)).toBe(true);
    expect(decimalOk("12.55", 0, 100, 1)).toBe(false);
    expect(decimalOk("100.1", 0, 100, 1)).toBe(false);
    expect(decimalOk("0", 0.001, 10, 3)).toBe(false);
  });
  it("refuses what is not a plain number", () => {
    expect(decimalOk("", 0, 10, 2)).toBe(false);
    expect(decimalOk("-1", -5, 10, 2)).toBe(false);
    expect(decimalOk("1e3", 0, 10000, 2)).toBe(false);
    expect(decimalOk("1.2.3", 0, 10, 2)).toBe(false);
  });
});

describe("tooShort", () => {
  it("says so only when something short is typed", () => {
    expect(tooShort("", 5)).toBeUndefined();
    expect(tooShort(" abc ", 5)).toBe("At least 5 characters.");
    expect(tooShort("abcde", 5)).toBeUndefined();
  });
});

describe("dates and times", () => {
  it("adds years the way the server does, 29 February included", () => {
    expect(addYears("2026-12-14", 2)).toBe("2028-12-14");
    expect(addYears("2028-02-29", 1)).toBe("2029-02-28");
    expect(addYears("2028-02-29", -30)).toBe("1998-02-28");
  });
  it("checks a local time against a window around now", () => {
    const now = new Date(2026, 11, 14, 12, 0).getTime();
    expect(localIn(90, now)).toBe("2026-12-14T13:30");
    expect(localWithin("2026-12-14T12:05", -60, 10, now)).toBe(true);
    expect(localWithin("2026-12-14T12:11", -60, 10, now)).toBe(false);
    expect(localWithin("2026-12-14T10:59", -60, 10, now)).toBe(false);
    expect(localWithin("", -60, 10, now)).toBe(false);
  });
});
