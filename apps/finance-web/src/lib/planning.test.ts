// Tests for the stock planning labels, quantity formats, plain-words explanations and form checks.
import { describe, expect, it } from "vitest";
import {
  accuracyLine, accuracyText, addDays, amount, arrivalsLine, arrivalWhen, biasText, CHECKS, CONFIDENCE, confidenceWhy, daysText, fieldError, figure, forecastRange,
  levelNote, levelText, MATERIAL_STATUS, type MaterialPlan, METHOD, methodLine, methodText, NEED_SOURCE, needText, orderByText, orderSub, orderSum, orderTone,
  positionSum, PRODUCT_STATE, productionSum, recentUseText, reorderLevelFor, reorderSum, runsOutText, shortDate, STATE_ORDER, statusText, STATUS_ORDER,
  tonnesText, unitName, urgentFirst, usedByText, weekdayText, weekRows, weekSpan, wholeInput, wholeOk,
} from "./planning";

const material = (over: Partial<MaterialPlan> = {}): MaterialPlan => ({
  itemId: "m1", code: "CLINKER", name: "Clinker", kind: "RAW_MATERIAL", uom: "TONNE", inWarehouse: "300.000", inProduction: "20.000", onHand: "320.000",
  arrivals: [], expected: "0.000", dailyNeed: "7.000", needSource: "FORECAST", horizonNeed: "98.000", recentUse: null, recentUseDays: 0, leadTimeDays: 30,
  leadTimeSet: true, orderMultiple: null, safetyStock: "140.000", suggestedReorderPoint: "350.000", reorderLevel: null, reorderPoint: "350.000",
  position: "320.000", coverDays: "45.7", runsOutOn: null, orderBy: "2026-12-15", suggestedOrder: "79.000", status: "ORDER_NOW", usedBy: ["Cement 42.5R"],
  ...over,
});

describe("quantities", () => {
  it("shows tonnes to one decimal below 100 and whole above", () => {
    expect(tonnesText("7")).toBe("7.0 t");
    expect(tonnesText("140.000")).toBe("140 t");
    expect(tonnesText("1234.567")).toBe("1,235 t");
    expect(figure("0.04")).toBe("0.0");
  });
  it("counts bags and paper bags, singular for one", () => {
    expect(amount("24000", "BAG")).toBe("24,000 bags");
    expect(amount("1.000", "PIECE")).toBe("1 paper bag");
    expect(amount("2.5", "PIECE")).toBe("2.5 paper bags");
    expect(amount("12", "TONNE")).toBe("12.0 t");
    expect(unitName("PIECE")).toBe("paper bags");
    expect(unitName("TONNE")).toBe("tonnes");
  });
  it("writes days of cover, a range and a service level", () => {
    expect(daysText("3.5")).toBe("3.5 days");
    expect(daysText("42.4")).toBe("42 days");
    expect(daysText("400")).toBe("Over a year");
    expect(daysText(null)).toBe("—");
    expect(forecastRange("120.5", "180")).toBe("121–180 t");
    expect(forecastRange("12", "18.25")).toBe("12.0–18.3 t");
    expect(levelText("95.0")).toBe("95");
    expect(levelText("97.5")).toBe("97.5");
  });
});

describe("dates", () => {
  it("adds days across a month and names a week", () => {
    expect(addDays("2026-12-29", 5)).toBe("2027-01-03");
    expect(shortDate("2026-12-07")).toBe("7 Dec");
    expect(weekSpan("2026-12-07", 7)).toBe("7 Dec to 13 Dec");
    expect(weekSpan("2027-01-11", 1)).toBe("11 Jan");
  });
  it("says when stock runs out and when to order", () => {
    expect(runsOutText(null)).toBe("Not within a year");
    expect(runsOutText("2027-01-03")).toBe("3 Jan 2027");
    expect(orderByText({ orderBy: "2026-12-15", status: "ORDER_NOW" }, "2026-12-15")).toBe("Now");
    expect(orderByText({ orderBy: "2026-12-20", status: "ORDER_SOON" }, "2026-12-15")).toBe("20 Dec 2026");
    expect(orderByText({ orderBy: null, status: "OK" }, "2026-12-15")).toBe("Not within a year");
    expect(orderByText({ orderBy: null, status: "NO_NEED" }, "2026-12-15")).toBe("—");
  });
  it("lists arrivals by their first day", () => {
    expect(arrivalsLine([])).toBe("Nothing booked");
    expect(arrivalsLine([{ from: "2026-12-20" }, { from: "2026-12-17" }])).toBe("2 arrivals, first 17 Dec");
    expect(arrivalWhen({ from: "2026-12-17", to: "2026-12-17" })).toBe("17 Dec 2026");
    expect(arrivalWhen({ from: "2026-12-17", to: "2026-12-20" })).toBe("17 Dec 2026 to 20 Dec 2026");
  });
});

describe("labels", () => {
  it("names every state with words and a tone", () => {
    for (const map of [CONFIDENCE, PRODUCT_STATE, MATERIAL_STATUS]) {
      for (const [text, tone] of Object.values(map)) {
        expect(text.length).toBeGreaterThan(2);
        expect(["neutral", "accent", "good", "warn", "bad", "violet"]).toContain(tone);
      }
    }
    expect(MATERIAL_STATUS.SHORT[0]).toBe("Runs out before an order can arrive");
    expect(Object.keys(METHOD)).toHaveLength(6);
    expect(STATUS_ORDER).toHaveLength(Object.keys(MATERIAL_STATUS).length);
    expect(STATE_ORDER).toHaveLength(Object.keys(PRODUCT_STATE).length);
  });
  it("says where a material's need comes from and what uses it", () => {
    expect(needText({ needSource: "FORECAST", usedBy: ["A"] })).toBe(NEED_SOURCE.FORECAST);
    expect(needText({ needSource: "NONE", usedBy: [] })).toBe("No active mix uses it");
    expect(needText({ needSource: "NONE", usedBy: ["A"] })).toBe("Nothing forecast for the cement that uses it");
    expect(usedByText({ usedBy: ["Cement 32.5R", "Cement 42.5R"], kind: "RAW_MATERIAL" })).toBe("Used by Cement 32.5R and Cement 42.5R");
    expect(usedByText({ usedBy: [], kind: "PACKAGING" })).toBe("Packaging");
  });
  it("puts the most urgent rows first and keeps the rest in order", () => {
    const rows = [{ n: "a", s: "OK" }, { n: "b", s: "SHORT" }, { n: "c", s: "ORDER_SOON" }, { n: "d", s: "SHORT" }] as const;
    expect(urgentFirst([...rows], (r) => STATUS_ORDER.indexOf(r.s)).map((r) => r.n)).toEqual(["b", "d", "c", "a"]);
  });
});

describe("the forecast in plain words", () => {
  it("names the method and its confidence", () => {
    expect(methodLine({ method: "SMOOTHING", confidence: "GOOD" })).toBe("Weighted average · Good confidence");
    expect(methodLine({ method: "NONE", confidence: "NONE" })).toBe("No dispatches yet");
  });
  it("explains each method, with how fast it reacts only in words", () => {
    expect(methodText({ method: "SMOOTHING", historyDays: 91, dailyTonnes: "40", alpha: "0.10" })).toContain("reacts slowly");
    expect(methodText({ method: "TREND", historyDays: 91, dailyTonnes: "40", alpha: "0.50" })).toContain("reacts quickly");
    expect(methodText({ method: "MOVING_AVERAGE", historyDays: 91, dailyTonnes: "40", alpha: null })).toContain("predicted it best");
    expect(methodText({ method: "AVERAGE", historyDays: 10, dailyTonnes: "4", alpha: null })).toBe("With only 10 days of dispatches so far, the forecast is their plain daily average.");
    expect(methodText({ method: "AVERAGE", historyDays: 91, dailyTonnes: "0", alpha: null })).toBe("Nothing was dispatched in the last 91 days, so nothing is forecast.");
    for (const method of ["NONE", "INTERMITTENT"] as const) expect(methodText({ method, historyDays: 40, dailyTonnes: "1", alpha: null })).not.toMatch(/alpha|0\.\d/);
  });
  it("describes the weekday pattern", () => {
    const weekday = ["1.20", "1.10", "1.05", "1.00", "1.00", "0.60", "0.15"];
    expect(weekdayText({ weekday, method: "SMOOTHING", historyDays: 91 })).toBe("Mondays about 120 %, Saturdays about 60 % and Sundays about 15 % of a normal day.");
    expect(weekdayText({ weekday: ["1.02", "1", "1", "1", "1", "1", "0.98"], method: "SMOOTHING", historyDays: 91 })).toBe("Every day of the week is about the same.");
    expect(weekdayText({ weekday: ["1.3", "1.3", "1.3", "1.3", "1.3", "0.5", "0.01"], method: "TREND", historyDays: 91 })).toContain("Sundays under 5 %");
    const flat = ["1", "1", "1", "1", "1", "1", "1"];
    expect(weekdayText({ weekday: flat, method: "MOVING_AVERAGE", historyDays: 20 })).toBe("No weekday pattern yet: it needs four weeks of dispatches.");
    expect(weekdayText({ weekday: flat, method: "INTERMITTENT", historyDays: 91 })).toBe("No weekday pattern: dispatches are too occasional for one.");
    expect(weekdayText({ weekday: flat, method: "SMOOTHING", historyDays: 91 })).toBe("Every day of the week is about the same.");
  });
  it("gives the reason behind the confidence", () => {
    expect(confidenceWhy({ method: "NONE", historyDays: 0, weekError: null })).toBe("Nothing has been dispatched yet.");
    expect(confidenceWhy({ method: "AVERAGE", historyDays: 10, weekError: null })).toBe("Based on 10 days of dispatches; it could not be tested on whole weeks yet.");
    expect(confidenceWhy({ method: "TREND", historyDays: 91, weekError: "0.184" })).toBe("Based on 91 days of dispatches. Tested on recent weeks, it was off by about 18 % a week.");
  });
  it("reports the accuracy of kept forecasts and which way they lean", () => {
    expect(accuracyText(null)).toBeNull();
    expect(accuracyText({ forecasts: 30, error: "0.123", bias: "0.05" })).toBe("Off by about 12 % a week");
    expect(biasText({ forecasts: 30, error: "0.123", bias: "-0.08" })).toBe("On the whole, about 8 % too low.");
    expect(biasText({ forecasts: 30, error: "0.123", bias: "0.01" })).toBe("On the whole, neither too high nor too low.");
    expect(accuracyLine({ forecasts: 30, error: "0.123", bias: "0.05" })).toBe("Off by about 12 % a week, over 30 kept forecasts. On the whole, about 5 % too high.");
    expect(accuracyLine({ forecasts: 3, error: null, bias: null })).toContain("nothing to compare yet");
    expect(accuracyLine(null)).toContain("kept every night");
  });
  it("shows the production arithmetic", () => {
    const p = { demandTonnes: "300", dailyTonnes: "20", coverTargetDays: 7, onHandTonnes: "250", plannedTonnes: "50", suggestedTonnes: "140" };
    expect(productionSum(p)).toBe("300 t demand + 140 t for 7 days of cover − 250 t in store − 50.0 t planned = 140 t");
    expect(productionSum({ ...p, onHandTonnes: "900", suggestedTonnes: "0" })).toBe("300 t demand + 140 t for 7 days of cover − 900 t in store − 50.0 t planned: nothing extra to make");
  });
});

describe("the reorder arithmetic", () => {
  it("writes the reorder point with the real numbers", () => {
    expect(reorderSum(material(), "95.0")).toBe("7.0 t a day × 30 days lead time + 140 t safety stock (95 % service level) = 350 t");
    expect(reorderSum(material({ needSource: "RECENT_USE", safetyStock: "0.000", suggestedReorderPoint: "210.000" }), "95.0")).toBe("7.0 t a day × 30 days lead time = 210 t");
  });
  it("says which reorder point the plan uses", () => {
    expect(levelNote(material())).toContain("No reorder level is set");
    expect(levelNote(material({ reorderLevel: "400.000" }))).toBe("The reorder level set in the warehouse, 400 t, is higher, so the plan uses that.");
    expect(levelNote(material({ reorderLevel: "300.000" }))).toContain("is not higher");
  });
  it("adds up stock and what is on the way, then the order", () => {
    expect(positionSum(material({ expected: "30", position: "350" }))).toBe("320 t in stock + 30.0 t on the way = 350 t");
    expect(orderSum(material(), 7)).toBe("350 t reorder point + 49.0 t for 7 days until the next review − 320 t in stock and on the way = 79.0 t, rounded up to a whole tonne: 79.0 t");
    expect(orderSum(material({ orderMultiple: "25.000", suggestedOrder: "100.000" }), 7)).toContain("rounded up to whole orders of 25.0 t: 100 t");
    expect(orderSum(material({ suggestedOrder: "0.000" }), 7)).toBeNull();
  });
  it("states what to do for each status", () => {
    expect(statusText(material({ status: "SHORT", runsOutOn: "2027-01-03" }), 7)).toBe("At this rate it runs out on 3 Jan 2027, before an order placed today could arrive (30 days).");
    expect(statusText(material({ status: "ORDER_SOON", orderBy: "2026-12-19" }), 7)).toContain("within 7 days: order by 19 Dec 2026");
    expect(statusText(material({ status: "OK", orderBy: null }), 7)).toBe("Enough for now: no order falls due within a year.");
    expect(statusText(material({ status: "NO_NEED" }), 7)).toContain("no order is suggested");
  });
  it("compares recent use with the forecast need", () => {
    expect(recentUseText(material({ recentUse: "7.840", recentUseDays: 22 }))).toBe("Used 7.8 t a day over the last four weeks: about 12 % more than the forecast need of 7.0 t a day.");
    expect(recentUseText(material({ recentUse: "7.100", recentUseDays: 22 }))).toContain("about the same as");
    expect(recentUseText(material({ recentUse: "7.000", recentUseDays: 22, needSource: "RECENT_USE" }))).toContain("the plan takes this as the daily need");
    expect(recentUseText(material({ recentUse: null, recentUseDays: 3 }))).toBe("Used on only 3 days in the last four weeks, too few to compare.");
    expect(recentUseText(material())).toBe("Nothing was recorded as used in the last four weeks.");
  });
  it("rounds the suggested reorder point up to a whole unit within the server's limit", () => {
    expect(reorderLevelFor("349.200")).toBe(350);
    expect(reorderLevelFor("350.000")).toBe(350);
    expect(reorderLevelFor("100000000.500")).toBeNull();
  });
});

describe("summary tiles", () => {
  it("colours the order tile by the worst case and says why in words", () => {
    expect(orderTone({ orderNow: 2, shortages: 1 })).toBe("bad");
    expect(orderTone({ orderNow: 2, shortages: 0 })).toBe("warn");
    expect(orderTone({ orderNow: 0, shortages: 0 })).toBeUndefined();
    expect(orderSub({ orderSoon: 3, shortages: 0 })).toBe("3 more soon");
    expect(orderSub({ orderSoon: 0, shortages: 1 })).toBe("1 runs out before an order can arrive · 0 more soon");
  });
  it("turns the weeks into chart rows", () => {
    const rows = weekRows([{ start: "2026-12-08", days: 7, actual: "120.500", forecast: null }, { start: "2027-01-12", days: 2, actual: null, forecast: "30.000" }]);
    expect(rows).toEqual([
      { start: "2026-12-08", label: "8 Dec", days: 7, actual: 120.5, forecast: null },
      { start: "2027-01-12", label: "12 Jan", days: 2, actual: null, forecast: 30 },
    ]);
  });
});

describe("form checks", () => {
  it("keep the server's limits", () => {
    expect([CHECKS.serviceLevel.ok("50"), CHECKS.serviceLevel.ok("99.9"), CHECKS.serviceLevel.ok("97.50")]).toEqual([true, true, true]);
    expect([CHECKS.serviceLevel.ok("49.9"), CHECKS.serviceLevel.ok("100"), CHECKS.serviceLevel.ok("95.55")]).toEqual([false, false, false]);
    expect([CHECKS.historyDays.ok("28"), CHECKS.historyDays.ok("365"), CHECKS.historyDays.ok("27"), CHECKS.historyDays.ok("366")]).toEqual([true, true, false, false]);
    expect([CHECKS.reviewDays.ok("1"), CHECKS.reviewDays.ok("30"), CHECKS.reviewDays.ok("0"), CHECKS.reviewDays.ok("31")]).toEqual([true, true, false, false]);
    expect([CHECKS.leadTimeDays.ok("1"), CHECKS.leadTimeDays.ok("365"), CHECKS.leadTimeDays.ok("0"), CHECKS.leadTimeDays.ok("366")]).toEqual([true, true, false, false]);
    expect([CHECKS.coverDays.ok("0"), CHECKS.coverDays.ok("60"), CHECKS.coverDays.ok("61"), CHECKS.coverDays.ok("")]).toEqual([true, true, false, false]);
    expect([CHECKS.orderMultiple.ok(""), CHECKS.orderMultiple.ok("0.001"), CHECKS.orderMultiple.ok("10000000"), CHECKS.orderMultiple.ok("25.5")]).toEqual([true, true, true, true]);
    expect([CHECKS.orderMultiple.ok("0"), CHECKS.orderMultiple.ok("0.0005"), CHECKS.orderMultiple.ok("10000000.001")]).toEqual([false, false, false]);
  });
  it("show an error only for something typed that is out of range", () => {
    expect(fieldError(CHECKS.historyDays, "")).toBeUndefined();
    expect(fieldError(CHECKS.historyDays, "91")).toBeUndefined();
    expect(fieldError(CHECKS.historyDays, "12")).toBe("From 28 to 365 days.");
  });
  it("take whole numbers only", () => {
    expect(wholeOk("14", 1, 365)).toBe(true);
    expect(wholeOk("1.5", 1, 365)).toBe(false);
    expect(wholeOk("-3", 0, 60)).toBe(false);
    expect(wholeInput("1a4.7", 3)).toBe("147");
    expect(wholeInput("12345", 3)).toBe("123");
  });
});
