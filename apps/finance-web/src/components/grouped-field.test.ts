import { describe, expect, it } from "vitest";
import { groupDigits, plainDigits } from "./grouped-field";

describe("numbers people type", () => {
  it("shows thousands separated and keeps what is half typed", () => {
    expect(groupDigits("4450")).toBe("4,450");
    expect(groupDigits("1234567.5")).toBe("1,234,567.5");
    expect(groupDigits("54000.00")).toBe("54,000.00");
    expect(groupDigits("12.")).toBe("12.");
    expect(groupDigits(".5")).toBe("0.5");
    expect(groupDigits("999")).toBe("999");
    expect(groupDigits("")).toBe("");
  });

  it("hands back plain digits, one point, to the places allowed", () => {
    expect(plainDigits("4,450", 0)).toBe("4450");
    expect(plainDigits("4,450.75", 0)).toBe("4450");
    expect(plainDigits("4,450.756", 2)).toBe("4450.75");
    expect(plainDigits("1.2.3", 2)).toBe("1.23");
    expect(plainDigits("GH₵ 1,000", 2)).toBe("1000");
  });
});
