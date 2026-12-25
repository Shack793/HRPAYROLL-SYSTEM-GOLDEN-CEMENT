// Tests for the HSE label maps and small helpers.
import { describe, expect, it } from "vitest";
import {
  accraDay, ACTION_SOURCE, allowedText, ACTION_STATUS, actionLabel, barPercent, classDue, closeBlockers, CONTROL_LEVEL, DEPARTMENT, departmentsText, ESCALATION, evidenceText, fixTitle, hasDaysLost,
  INCIDENT_CLASS, INCIDENT_KIND, INCIDENT_STATUS, INSPECTION_KIND, isRestricted, isSignificant, monthLabel, monthStartOf, needsPerson, ownerStatus, PERMIT_KIND, PERMIT_STATE,
  permitLengthOk, personLabel, PERSON_TYPE, plural, POTENTIAL, PRIORITY, RATING, readingLabel, RISK_ASPECT, RISK_OCCASION, riskBand, STAFF_KIND, STAFF_KINDS,
  STANDARD_STATUS, toggle, toIso, toLocalInput, TRAINING_KIND, type LoadView, wasteTotals, workStopped,
} from "./hse";

describe("riskBand", () => {
  it("puts scores into the four bands", () => {
    expect([1, 4].map(riskBand)).toEqual(["LOW", "LOW"]);
    expect([5, 9].map(riskBand)).toEqual(["MEDIUM", "MEDIUM"]);
    expect([10, 16].map(riskBand)).toEqual(["HIGH", "HIGH"]);
    expect([20, 25].map(riskBand)).toEqual(["EXTREME", "EXTREME"]);
  });
});

describe("label maps", () => {
  it("cover every value the API sends", () => {
    expect(Object.keys(INCIDENT_KIND)).toHaveLength(15);
    expect(Object.keys(STAFF_KIND)).toEqual(Object.keys(INCIDENT_KIND));
    STAFF_KINDS.forEach((k) => expect(INCIDENT_KIND[k]).toBeDefined());
    expect(Object.keys(PERSON_TYPE)).toEqual(["EMPLOYEE", "CLIENT", "VISITOR", "CONTRACTOR", "OTHER", "THIRD_PARTY"]);
    expect(Object.keys(INCIDENT_STATUS)).toEqual(["REPORTED", "INVESTIGATING", "CLOSED"]);
    expect(Object.keys(PERMIT_KIND)).toHaveLength(6);
    expect(Object.keys(PERMIT_STATE)).toHaveLength(7);
    expect(Object.keys(CONTROL_LEVEL)).toHaveLength(5);
    expect(Object.keys(RATING)).toEqual(["LOW", "MEDIUM", "HIGH", "EXTREME"]);
    expect(Object.keys(INSPECTION_KIND)).toHaveLength(12);
    expect(INSPECTION_KIND.DAILY_SITE).toBe("Daily site HSE inspection");
    expect(Object.keys(TRAINING_KIND)).toHaveLength(9);
    expect(Object.keys(STANDARD_STATUS)).toHaveLength(5);
    expect(Object.keys(ACTION_SOURCE)).toHaveLength(4);
    expect(STAFF_KINDS).toHaveLength(12);
    expect(STAFF_KINDS).toContain("OTHER");
    expect(STAFF_KINDS).toContain("FATALITY");
    expect(Object.keys(DEPARTMENT)).toEqual(["PRODUCTION", "LABORATORY", "MAINTENANCE", "WAREHOUSE", "WEIGHBRIDGE_GATE", "FLEET", "OFFICES"]);
    expect(Object.keys(POTENTIAL)).toEqual(["LOW", "MEDIUM", "HIGH", "MAJOR"]);
    expect(Object.keys(PRIORITY)).toEqual(["HIGH", "MEDIUM", "LOW"]);
    expect(Object.keys(ACTION_STATUS)).toEqual(["OPEN", "DONE", "VERIFIED", "CANCELLED"]);
    expect(Object.keys(RISK_ASPECT)).toEqual(["SAFETY", "HEALTH", "ENVIRONMENT"]);
    expect(Object.keys(RISK_OCCASION)).toEqual(["ROUTINE", "NON_ROUTINE", "EMERGENCY", "CONTRACTOR", "CHANGE"]);
    expect(ESCALATION[1]).toBe("Escalated to the head of HSE");
    expect(ESCALATION[2]).toBe("Escalated to top management");
  });

  it("uses the staff wording for the report form", () => {
    expect(STAFF_KIND.FIRST_AID).toBe("Someone was hurt");
    expect(INCIDENT_KIND.FIRST_AID).toBe("First aid case");
  });
});

describe("incident rules", () => {
  it("asks for a person on injury kinds and days lost only when time was lost", () => {
    expect(needsPerson("FIRST_AID")).toBe(true);
    expect(needsPerson("NEAR_MISS")).toBe(false);
    expect(needsPerson("CHEMICAL_EXPOSURE")).toBe(true);
    expect(needsPerson("UNSAFE_EQUIPMENT")).toBe(false);
    expect(hasDaysLost("LOST_TIME")).toBe(true);
    expect(hasDaysLost("FATALITY")).toBe(true);
    expect(hasDaysLost("FIRST_AID")).toBe(false);
    expect(needsPerson(["NEAR_MISS", "FIRST_AID"])).toBe(true);
    expect(needsPerson(["NEAR_MISS", "OTHER"])).toBe(false);
    expect(hasDaysLost(["FIRE", "LOST_TIME"])).toBe(true);
    expect(isRestricted(["NEAR_MISS", "RESTRICTED_WORK"])).toBe(true);
    expect(personLabel(["CHEMICAL_EXPOSURE"])).toBe("Who was exposed");
    expect(personLabel(["CHEMICAL_EXPOSURE", "FIRST_AID"])).toBe("Who was hurt");
    expect(personLabel(["FIRST_AID", "FATALITY"])).toBe("Who died");
    expect(toggle(["FIRE"], "OTHER", true)).toEqual(["FIRE", "OTHER"]);
    expect(toggle(["FIRE", "OTHER"], "FIRE", false)).toEqual(["OTHER"]);
    expect(departmentsText([])).toBe("All departments");
    expect(departmentsText(["LABORATORY", "OFFICES"])).toBe(`${DEPARTMENT.LABORATORY}, ${DEPARTMENT.OFFICES}`);
  });
});

describe("labels for actions and readings", () => {
  it("shows an open action past its date as overdue", () => {
    expect(actionLabel({ status: "OPEN", overdue: true })).toEqual(["Overdue", "bad"]);
    expect(actionLabel({ status: "OPEN", overdue: false })[0]).toBe("Open");
    expect(actionLabel({ status: "DONE", overdue: false })[0]).toBe("Done, HSE to check");
    expect(actionLabel({ status: "VERIFIED", overdue: false })).toEqual(["Checked: it worked", "good"]);
    expect(actionLabel({ status: "CANCELLED", overdue: true })[0]).toBe("Cancelled");
  });

  it("tells the department where its action stands, with the reason when HSE sent it back", () => {
    expect(ownerStatus({ status: "OPEN", reworkNote: null })).toEqual(["Open", "neutral"]);
    expect(ownerStatus({ status: "OPEN", reworkNote: "Guard still loose" })).toEqual(["Sent back by HSE: Guard still loose", "bad"]);
    expect(ownerStatus({ status: "DONE", reworkNote: "Guard still loose" })[0]).toBe("Done, waiting for HSE to check");
    expect(ownerStatus({ status: "VERIFIED", reworkNote: null })[0]).toBe("Checked by HSE");
  });

  it("counts evidence in words", () => {
    expect(evidenceText(0)).toBe("No evidence yet");
    expect(evidenceText(1)).toBe("1 evidence file");
    expect(evidenceText(3)).toBe("3 evidence files");
  });

  it("says no limit set when there is no limit", () => {
    expect(readingLabel({ limitValue: null, exceeded: false })[0]).toBe("No limit set");
    expect(readingLabel({ limitValue: "50", exceeded: true })[0]).toBe("Over the limit");
    expect(readingLabel({ limitValue: "50", exceeded: false })[0]).toBe("Within limit");
  });

  it("tells a groundwater reading under its lowest allowed from one over the limit", () => {
    expect(readingLabel({ limitValue: "8.5", limitMin: "6.5", exceeded: true, value: "5.9" })[0]).toBe("Under the lowest allowed");
    expect(readingLabel({ limitValue: "8.5", limitMin: "6.5", exceeded: true, value: "9.1" })[0]).toBe("Over the limit");
    expect(readingLabel({ limitValue: null, limitMin: "6.5", exceeded: false, value: "7" })[0]).toBe("Within limit");
    expect(allowedText("6.5", "8.5", "pH")).toBe("6.5 to 8.5 pH");
    expect(allowedText(null, "50", "µg/m³")).toBe("Up to 50 µg/m³");
    expect(allowedText("2", null, "mg/L")).toBe("At least 2 mg/L");
    expect(allowedText(null, null, "NTU")).toBe("No limit set");
  });

  it("adds up only the waste that left the site, by type", () => {
    const load = (wasteType: string, status: string, netKg: string | null) => ({ wasteType, status, netKg }) as LoadView;
    const totals = wasteTotals([load("INDUSTRIAL", "DONE", "6240.5"), load("INDUSTRIAL", "RECORDED", "1000"), load("OFFICE", "RECORDED", "320"),
      load("OFFICE", "BOOKED", null), load("INDUSTRIAL", "CANCELLED", null), load("OFFICE", "WEIGHED_IN", null)]);
    expect(totals.INDUSTRIAL).toEqual({ loads: 2, kg: 7240.5 });
    expect(totals.OFFICE).toEqual({ loads: 1, kg: 320 });
  });

  it("titles an action from a failed item and what is wrong, within 300 characters", () => {
    expect(fixTitle({ item: "Exits kept clear", ok: false, note: "Pallets in the way" })).toBe("Fix: Exits kept clear – Pallets in the way");
    expect(fixTitle({ item: "Exits kept clear", ok: false, note: null })).toBe("Fix: Exits kept clear");
    const long = fixTitle({ item: "Exits kept clear", ok: false, note: "x".repeat(400) });
    expect(long).toHaveLength(300);
    expect(long.endsWith("…")).toBe(true);
  });

  it("counts one and many", () => {
    expect(plural(1, "reading")).toBe("1 reading");
    expect(plural(0, "reading")).toBe("0 readings");
    expect(plural(3, "failed item")).toBe("3 failed items");
  });
});

describe("closing an incident", () => {
  const open = { kind: "NEAR_MISS", classLevel: 1, notices: 0, openActions: 0, unverifiedActions: 0, workStoppedAt: null, workResumedAt: null, authority: null };

  it("treats a serious kind, a high or major potential or danger now as significant", () => {
    expect(isSignificant({ kind: "NEAR_MISS", potential: null, dangerNow: false })).toBe(false);
    expect(isSignificant({ kind: "NEAR_MISS", potential: "MEDIUM", dangerNow: false })).toBe(false);
    expect(isSignificant({ kind: "CHEMICAL_EXPOSURE", potential: null, dangerNow: false })).toBe(true);
    expect(isSignificant({ kind: "NEAR_MISS", potential: "MAJOR", dangerNow: false })).toBe(true);
    expect(isSignificant({ kind: "OBSERVATION", potential: "LOW", dangerNow: true })).toBe(true);
    expect(isSignificant({ kind: "FIRE", potential: null, dangerNow: false }, ["FIRE"])).toBe(true);
  });

  it("knows work is stopped until it is let restart", () => {
    expect(workStopped({ workStoppedAt: null, workResumedAt: null })).toBe(false);
    expect(workStopped({ workStoppedAt: "2026-12-15T08:00:00Z", workResumedAt: null })).toBe(true);
    expect(workStopped({ workStoppedAt: "2026-12-15T08:00:00Z", workResumedAt: "2026-12-15T12:00:00Z" })).toBe(false);
  });

  it("says in words what still blocks closing", () => {
    expect(closeBlockers(open)).toEqual([]);
    expect(closeBlockers({ ...open, openActions: 1 })).toEqual(["1 action still open: finish or cancel it."]);
    expect(closeBlockers({ ...open, openActions: 2, unverifiedActions: 1 })).toEqual([
      "2 actions still open: finish or cancel them.", "1 action done but not yet checked by HSE.",
    ]);
    expect(closeBlockers({ ...open, workStoppedAt: "2026-12-15T08:00:00Z" })).toEqual(["Work is still stopped: the HSE manager lets it restart first."]);
    expect(closeBlockers({ ...open, classLevel: 4 })).toEqual([]);
    expect(closeBlockers({ ...open, classLevel: 5 })).toEqual(["The general manager has not recorded the notice to the authorities."]);
    expect(closeBlockers({ ...open, classLevel: 5, notices: 2 })).toEqual([]);
    expect(closeBlockers({ ...open, classLevel: 5, authority: "Factories Inspectorate" })).toEqual([]);
  });

  it("gives each class its lead and deadline", () => {
    expect(Object.keys(INCIDENT_CLASS)).toEqual(["1", "2", "3", "4", "5"]);
    expect(INCIDENT_CLASS[5].external).toBe(true);
    expect([1, 2, 3, 4].every((n) => !INCIDENT_CLASS[n].external)).toBe(true);
    expect(classDue("2026-12-20T09:00:00Z", 1)).toBe("2026-12-27");
    expect(classDue("2026-12-20T09:00:00Z", 3)).toBe("2026-12-23");
    expect(classDue("2026-12-31T23:30:00Z", 5)).toBe("2027-01-03");
  });
});

describe("dates", () => {
  it("gives the day in Accra", () => {
    expect(accraDay("2026-12-14T23:30:00Z")).toBe("2026-12-14");
    expect(accraDay("2026-12-15T00:30:00+01:00")).toBe("2026-12-14");
    expect(accraDay("")).toBe("");
  });

  it("turns a datetime-local value into an ISO time", () => {
    expect(toIso("2026-12-14T09:30")).toBe(new Date(2026, 11, 14, 9, 30).toISOString());
    expect(toIso("")).toBe("");
  });

  it("round trips through the datetime-local format", () => {
    expect(toLocalInput(new Date(2026, 0, 5, 7, 8))).toBe("2026-01-05T07:08");
  });

  it("writes months plainly and builds the first of the month", () => {
    expect(monthLabel("2026-12-01")).toBe("Dec 2026");
    expect(monthLabel("2026-12")).toBe("Dec 2026");
    expect(monthStartOf("2026-12")).toBe("2026-12-01");
    expect(monthStartOf("")).toBe("");
  });

  it("accepts a permit of 15 minutes to 24 hours", () => {
    expect(permitLengthOk("2026-12-14T08:00", "2026-12-14T08:15")).toBe(true);
    expect(permitLengthOk("2026-12-14T08:00", "2026-12-14T08:10")).toBe(false);
    expect(permitLengthOk("2026-12-14T08:00", "2026-12-15T08:00")).toBe(true);
    expect(permitLengthOk("2026-12-14T08:00", "2026-12-15T08:01")).toBe(false);
    expect(permitLengthOk("", "")).toBe(false);
  });
});

describe("barPercent", () => {
  it("scales bars to the largest value and keeps small ones visible", () => {
    expect(barPercent(0, 10)).toBe(0);
    expect(barPercent(10, 10)).toBe(100);
    expect(barPercent(1, 1000)).toBe(2);
    expect(barPercent(5, 0)).toBe(0);
  });
});
