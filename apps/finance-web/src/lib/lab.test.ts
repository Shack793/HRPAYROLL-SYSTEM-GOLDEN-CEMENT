// Tests for the laboratory label maps, range text and bag weight helpers.
import { describe, expect, it } from "vitest";
import {
  bagPreview, DECISION, DISPATCH_KIND, dueFrom, FEEDBACK_STATUS, isDue, KIND_LABEL, label, parseWeights, percentOf, plural, rangeText, SAMPLE_STATUS, savedText,
  SILO_DECISION, specLabel, STAGE, trim, whereText,
} from "./lab";

describe("rangeText", () => {
  it("writes both limits, one limit or none", () => {
    expect(rangeText("3500.000", "4200", "cm²/g")).toBe("3500 to 4200 cm²/g");
    expect(rangeText("20.000", null, "MPa")).toBe("at least 20 MPa");
    expect(rangeText(null, "3.5", "%")).toBe("at most 3.5 %");
    expect(rangeText(null, null, "%")).toBe("No limit set");
    expect(rangeText("0", "5")).toBe("0 to 5");
  });
});

describe("trim", () => {
  it("drops trailing zeros and keeps text that is not a number", () => {
    expect(trim("3300.000")).toBe("3300");
    expect(trim("2.50")).toBe("2.5");
    expect(trim(null)).toBe("—");
    expect(trim("n/a")).toBe("n/a");
  });
});

describe("parseWeights", () => {
  it("splits on spaces, commas and new lines", () => {
    expect(parseWeights("50.1 49.8,50.4\n50\n\n").weights).toEqual([50.1, 49.8, 50.4, 50]);
  });
  it("keeps what it cannot read", () => {
    const p = parseWeights("50 abc 49.123 -3 0");
    expect(p.weights).toEqual([50]);
    expect(p.invalid).toEqual(["abc", "49.123", "-3", "0"]);
  });
  it("takes bags of 1 to 150 kg only", () => {
    const p = parseWeights("1 150 0.5 150.01 200");
    expect(p.weights).toEqual([1, 150]);
    expect(p.invalid).toEqual(["0.5", "150.01", "200"]);
  });
});

describe("bagPreview", () => {
  it("is empty without weights", () => {
    expect(bagPreview([], 50, 1)).toBeNull();
  });
  it("passes when the average is enough and no bag is too light", () => {
    const p = bagPreview([50, 50.4, 49.5, 50.5], 50, 1)!;
    expect(p).toMatchObject({ count: 4, min: 49.5, max: 50.5, under: 0, passed: true });
  });
  it("fails on a light bag", () => {
    expect(bagPreview([51, 51, 48.9], 50, 1)).toMatchObject({ under: 1, passed: false });
  });
  it("fails when the average is below nominal", () => {
    expect(bagPreview([49.8, 49.9, 50], 50, 1)).toMatchObject({ under: 0, passed: false });
  });
  it("accepts a bag exactly at the tolerance", () => {
    expect(bagPreview([49, 51], 50, 1)).toMatchObject({ under: 0, passed: true });
  });
});

describe("labels", () => {
  it("cover every enum", () => {
    expect(Object.keys(STAGE)).toEqual(["RAW_MATERIAL", "MILL", "SILO", "DISPATCH"]);
    expect(Object.keys(DISPATCH_KIND)).toEqual(["BAG", "BULK"]);
    expect(Object.keys(SAMPLE_STATUS)).toEqual(["TESTING", "COMPLETE", "CANCELLED"]);
    expect(Object.keys(DECISION)).toEqual(["ACCEPTED", "REJECTED"]);
    expect(Object.keys(SILO_DECISION)).toEqual(["RELEASED", "HELD"]);
    expect(Object.keys(FEEDBACK_STATUS)).toEqual(["OPEN", "ACKNOWLEDGED"]);
    expect(Object.keys(KIND_LABEL)).toEqual(["PROCESS", "CHEMICAL", "PHYSICAL"]);
  });
  it("uses the plain wording and tones", () => {
    expect(STAGE.DISPATCH).toBe("Reference sample at dispatch");
    expect(SAMPLE_STATUS.TESTING).toEqual(["Testing", "accent"]);
    expect(SILO_DECISION.HELD).toEqual(["On hold", "bad"]);
    expect(FEEDBACK_STATUS.OPEN).toEqual(["Waiting for the mill", "warn"]);
    expect(specLabel(true)).toEqual(["Within specification", "good"]);
    expect(specLabel(false)).toEqual(["Out of specification", "bad"]);
    expect(specLabel(null)).toEqual(["No specification", "neutral"]);
  });
  it("shows a dash for an empty key and the key itself when unknown", () => {
    expect(label(STAGE, null)).toBe("—");
    expect(label(STAGE, "OTHER")).toBe("OTHER");
  });
});

describe("small helpers", () => {
  it("works out a percentage", () => {
    expect(percentOf(9, 10)).toBe("90%");
    expect(percentOf(0, 0)).toBe("—");
  });
  it("tells when a test is due", () => {
    expect(isDue("2026-12-14", "2026-12-14")).toBe(true);
    expect(isDue("2026-12-21", "2026-12-14")).toBe(false);
    expect(isDue(null, "2026-12-14")).toBe(true);
  });
  it("dates a test by its age from the day the sample was taken in Accra", () => {
    expect(dueFrom("2026-12-14T23:30:00Z", 28)).toBe("2027-01-11");
    expect(dueFrom("2026-12-31T08:00:00Z", 2)).toBe("2027-01-02");
  });
  it("joins where a sample was taken", () => {
    expect(whereText({ point: "Mill 1", ticketNo: null, vehicleReg: null })).toBe("Mill 1");
    expect(whereText({ point: null, ticketNo: "T-1", vehicleReg: "GR 1234-20" })).toBe("T-1 · GR 1234-20");
    expect(whereText({ point: null, ticketNo: null, vehicleReg: null })).toBe("—");
  });
  it("counts one and many", () => {
    expect(plural(1, "bag")).toBe("1 bag");
    expect(plural(20, "bag")).toBe("20 bags");
  });
  it("says which results went to the mill", () => {
    expect(savedText([])).toBe("Results saved");
    expect(savedText(["Blaine fineness"])).toBe("Results saved. The mill has been told that Blaine fineness is out of specification.");
    expect(savedText(["Blaine fineness", "Residue on 45 µm", "SO₃"]))
      .toBe("Results saved. The mill has been told that Blaine fineness, Residue on 45 µm and SO₃ are out of specification.");
  });
});
