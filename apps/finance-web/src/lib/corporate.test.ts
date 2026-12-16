// Tests for the corporate affairs label maps and small helpers.
import { describe, expect, it } from "vitest";
import {
  barPercent, cycleLabel, daysText, EVIDENCE_KIND, LICENCE_STATE, PILLAR, plural, progressText, renewalDue, STATUS, statusLabel, STEP, TRIGGER,
} from "./corporate";

describe("cycleLabel", () => {
  it("turns 2026-Q4 into Q4 2026", () => {
    expect(cycleLabel("2026-Q4")).toBe("Q4 2026");
    expect(cycleLabel("2025-Q1")).toBe("Q1 2025");
  });
  it("leaves other text alone", () => {
    expect(cycleLabel("later")).toBe("later");
    expect(cycleLabel(undefined)).toBe("");
  });
});

describe("statusLabel", () => {
  it("shows Overdue for an open request past its date", () => {
    expect(statusLabel({ status: "IN_PROGRESS", overdue: true })).toEqual(["Overdue", "bad"]);
    expect(statusLabel({ status: "AWAITING_APPROVAL", overdue: true })[0]).toBe("Overdue");
  });
  it("shows the status otherwise", () => {
    expect(statusLabel({ status: "IN_PROGRESS", overdue: false })).toEqual(["In progress", "accent"]);
    expect(statusLabel({ status: "COMPLETED", overdue: true })).toEqual(["Completed", "good"]);
  });
});

describe("progress", () => {
  it("reads 10% of 20%", () => {
    expect(progressText({ progressPct: 10, weightPct: 20 })).toBe("10% of 20%");
  });
  it("sizes the bar from the weight", () => {
    expect(barPercent({ progressPct: 10, weightPct: 20 })).toBe(50);
    expect(barPercent({ progressPct: 30, weightPct: 20 })).toBe(100);
    expect(barPercent({ progressPct: 0, weightPct: 0 })).toBe(0);
  });
});

describe("licence dates", () => {
  it("says how long is left", () => {
    expect(daysText({ state: "VALID", daysLeft: 90 })).toBe("90 days left");
    expect(daysText({ state: "DUE", daysLeft: 1 })).toBe("1 day left");
    expect(daysText({ state: "EXPIRED", daysLeft: -3 })).toBe("Expired 3 days ago");
    expect(daysText({ state: "NO_DATE", daysLeft: null })).toBe("");
  });
  it("sets the renewal due date", () => {
    expect(renewalDue("2027-03-01", "2026-12-14")).toBe("2027-03-01");
    expect(renewalDue("2026-12-01", "2026-12-14")).toBe("2026-12-28");
    expect(renewalDue(null, "2026-12-25")).toBe("2027-01-08");
  });
  it("counts one day and many", () => {
    expect(plural(1, "day")).toBe("1 day");
    expect(plural(60, "day")).toBe("60 days");
  });
});

describe("label maps", () => {
  it("cover every value the API sends", () => {
    expect(Object.keys(PILLAR)).toEqual(["GOVERNMENT", "STAKEHOLDER", "COMMUNICATIONS", "SUSTAINABILITY", "POLICY"]);
    expect(Object.keys(TRIGGER)).toEqual(["ALERT", "PLAN", "REQUEST", "ISSUE"]);
    expect(Object.keys(STATUS)).toHaveLength(6);
    expect(Object.keys(STEP)).toHaveLength(9);
    expect(Object.keys(EVIDENCE_KIND)).toEqual(["MINUTES", "PHOTO", "RECEIPT", "LETTER", "REPORT", "OTHER"]);
    expect(Object.keys(LICENCE_STATE)).toEqual(["VALID", "DUE", "EXPIRED", "NO_DATE"]);
  });
});
