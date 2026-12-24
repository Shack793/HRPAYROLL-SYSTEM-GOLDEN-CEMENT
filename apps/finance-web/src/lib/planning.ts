// Stock planning: the shapes the forecast API returns, their labels and tones, and plain-words helpers for quantities, the forecast and the order arithmetic.
import { date, type Numeric, type Tone, toNumber } from "@pms/ui";
import { decimalOk, ITEM_KIND, type ItemKind, OPS, type Uom } from "@/lib/operations";

export const PLANNING = `${OPS}/inventory/forecast`;
export const HORIZONS = ["7", "14", "30"] as const;
export const DEFAULT_LEAD_TIME = 14;
export const DEFAULT_COVER = 7;

export type Horizon = (typeof HORIZONS)[number];
export type Method = "NONE" | "AVERAGE" | "MOVING_AVERAGE" | "SMOOTHING" | "TREND" | "INTERMITTENT";
export type Confidence = "NONE" | "ROUGH" | "FAIR" | "GOOD";
export type ProductState = "RUNS_OUT" | "LOW" | "OK";
export type MaterialStatus = "SHORT" | "ORDER_NOW" | "ORDER_SOON" | "OK" | "NO_NEED";
export type NeedSource = "FORECAST" | "RECENT_USE" | "NONE";
export type ArrivalSource = "DISCHARGE" | "PICKUP";

type Label = [string, Tone];

export type PlanSettings = { serviceLevelPct: string; historyDays: number; reviewDays: number; updatedName: string | null; updatedAt: string | null };

export type ItemSettings = {
  itemId: string; code: string; name: string; kind: ItemKind; uom: Uom; leadTimeDays: number | null; orderMultiple: string | null; coverDays: number | null;
  configured: boolean; updatedName: string | null; updatedAt: string | null;
};

export type PlanningSettings = { settings: PlanSettings; items: ItemSettings[] };

export type MaterialNeed = { itemId: string; code: string; name: string; uom: Uom; quantity: string };

export type Week = { start: string; days: number; actual: string | null; forecast: string | null };

export type Accuracy = { forecasts: number; error: string | null; bias: string | null };

export type ProductPlan = {
  itemId: string; code: string; name: string; uom: Uom; kgPerUnit: string | null; method: Method; alpha: string | null; beta: string | null; weekday: string[];
  historyDays: number; confidence: Confidence; weekError: string | null; forecastTonnes: string; lowTonnes: string; highTonnes: string; dailyTonnes: string;
  committedTonnes: string; committedOrders: number; likelyTonnes: string; demandTonnes: string; onHand: string; onHandTonnes: string; plannedTonnes: string;
  coverDays: string | null; runsOutOn: string | null; coverTargetDays: number; suggestedTonnes: string; state: ProductState; hasBoq: boolean;
  materials: MaterialNeed[]; weeks: Week[]; accuracy: Accuracy | null;
};

export type Arrival = { source: ArrivalSource; ref: string; quantity: string; from: string; to: string; onHold: boolean };

export type MaterialPlan = {
  itemId: string; code: string; name: string; kind: ItemKind; uom: Uom; inWarehouse: string; inProduction: string; onHand: string; arrivals: Arrival[];
  expected: string; dailyNeed: string; needSource: NeedSource; horizonNeed: string; recentUse: string | null; recentUseDays: number; leadTimeDays: number;
  leadTimeSet: boolean; orderMultiple: string | null; safetyStock: string; suggestedReorderPoint: string; reorderLevel: string | null; reorderPoint: string;
  position: string; coverDays: string | null; runsOutOn: string | null; orderBy: string | null; suggestedOrder: string; status: MaterialStatus; usedBy: string[];
};

export type Totals = { forecastTonnes: string; lowTonnes: string; highTonnes: string; committedTonnes: string; orderNow: number; orderSoon: number; shortages: number };

export type Plan = {
  today: string; days: number; settings: PlanSettings; products: ProductPlan[]; materials: MaterialPlan[]; totals: Totals; accuracy: Accuracy | null; notes: string[];
};

export type PlanSummary = { orderNow: number; orderSoon: number; shortages: number; runsOut: number };

export const METHOD: Record<Method, string> = {
  NONE: "No forecast yet", AVERAGE: "Plain average", MOVING_AVERAGE: "Four-week average", SMOOTHING: "Weighted average", TREND: "Levelling trend",
  INTERMITTENT: "Occasional sales",
};

export const CONFIDENCE: Record<Confidence, Label> = {
  NONE: ["No forecast", "neutral"], ROUGH: ["Low confidence", "warn"], FAIR: ["Fair confidence", "accent"], GOOD: ["Good confidence", "good"],
};

export const PRODUCT_STATE: Record<ProductState, Label> = { RUNS_OUT: ["Runs out", "bad"], LOW: ["Running low", "warn"], OK: ["Enough", "good"] };

export const MATERIAL_STATUS: Record<MaterialStatus, Label> = {
  SHORT: ["Runs out before an order can arrive", "bad"], ORDER_NOW: ["Order now", "warn"], ORDER_SOON: ["Order soon", "accent"], OK: ["Enough", "good"],
  NO_NEED: ["Not needed", "neutral"],
};

export const NEED_SOURCE: Record<NeedSource, string> = { FORECAST: "From the cement forecast", RECENT_USE: "From recent use", NONE: "No active mix uses it" };

export const ARRIVAL_SOURCE: Record<ArrivalSource, string> = { DISCHARGE: "Bulk discharge", PICKUP: "Truck pickup" };

export const STATE_ORDER: ProductState[] = ["RUNS_OUT", "LOW", "OK"];
export const STATUS_ORDER: MaterialStatus[] = ["SHORT", "ORDER_NOW", "ORDER_SOON", "OK", "NO_NEED"];

const UNIT_ONE: Record<Uom, string> = { TONNE: "tonne", BAG: "bag", PIECE: "paper bag" };
const WEEKDAYS = ["Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays"];
const whole = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 0 });
const tenths = new Intl.NumberFormat("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 });
const upToTenths = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 1 });
const and = new Intl.ListFormat("en-GB", { type: "conjunction" });

export function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? "" : "s"}`;
}

export function pct(v: Numeric): number {
  return Math.round(toNumber(v) * 100);
}

export function figure(v: Numeric, counted = false): string {
  const n = toNumber(v);
  return Math.abs(n) >= 100 ? whole.format(n) : (counted ? upToTenths : tenths).format(n);
}

export function tonnesText(v: Numeric): string {
  return `${figure(v)} t`;
}

export function amount(v: Numeric, uom: Uom): string {
  if (uom === "TONNE") return tonnesText(v);
  return `${figure(v, true)} ${UNIT_ONE[uom]}${toNumber(v) === 1 ? "" : "s"}`;
}

export function unitName(uom: Uom): string {
  return `${UNIT_ONE[uom]}s`;
}

export function daysText(v: Numeric): string {
  if (v === null || v === undefined || v === "") return "—";
  const n = toNumber(v);
  return n > 365 ? "Over a year" : `${n < 10 ? tenths.format(n) : whole.format(n)} days`;
}

export function levelText(v: Numeric): string {
  return upToTenths.format(toNumber(v));
}

export function forecastRange(low: Numeric, high: Numeric): string {
  return `${figure(low)}–${tonnesText(high)}`;
}

export function shortDate(day: string): string {
  return new Date(`${day}T12:00:00Z`).toLocaleDateString("en-GB", { day: "numeric", month: "short", timeZone: "UTC" });
}

export function addDays(day: string, n: number): string {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

export function weekSpan(start: string, days: number): string {
  return days <= 1 ? shortDate(start) : `${shortDate(start)} to ${shortDate(addDays(start, days - 1))}`;
}

export function runsOutText(day: string | null): string {
  return day ? date(day) : "Not within a year";
}

export function orderByText(m: Pick<MaterialPlan, "orderBy" | "status">, today: string): string {
  if (m.status === "NO_NEED") return "—";
  if (!m.orderBy) return "Not within a year";
  return m.orderBy <= today ? "Now" : date(m.orderBy);
}

export function arrivalWhen(a: Pick<Arrival, "from" | "to">): string {
  return a.from === a.to ? date(a.from) : `${date(a.from)} to ${date(a.to)}`;
}

export function arrivalsLine(arrivals: Pick<Arrival, "from">[]): string {
  if (!arrivals.length) return "Nothing booked";
  const first = arrivals.map((a) => a.from).sort()[0];
  return `${plural(arrivals.length, "arrival")}, first ${shortDate(first)}`;
}

export function usedByText(m: Pick<MaterialPlan, "usedBy" | "kind">): string {
  return m.usedBy.length ? `Used by ${and.format(m.usedBy)}` : ITEM_KIND[m.kind];
}

export function needText(m: Pick<MaterialPlan, "needSource" | "usedBy">): string {
  return m.needSource === "NONE" && m.usedBy.length ? "Nothing forecast for the cement that uses it" : NEED_SOURCE[m.needSource];
}

export function methodLine(p: Pick<ProductPlan, "method" | "confidence">): string {
  return p.method === "NONE" ? "No dispatches yet" : `${METHOD[p.method]} · ${CONFIDENCE[p.confidence][0]}`;
}

function pace(alpha: Numeric): string {
  const a = toNumber(alpha);
  return a <= 0.1 ? "slowly" : a <= 0.3 ? "at a moderate pace" : "quickly";
}

export function methodText(p: Pick<ProductPlan, "method" | "historyDays" | "dailyTonnes" | "alpha">): string {
  const tested = "Of the methods tried on the recent past, this one predicted it best.";
  const reacts = p.alpha === null ? "" : ` It reacts ${pace(p.alpha)} to changes in sales.`;
  switch (p.method) {
    case "NONE":
      return "No cement of this kind has been dispatched yet, so there is nothing to forecast from. Confirmed orders still count as demand.";
    case "AVERAGE":
      return toNumber(p.dailyTonnes) > 0 ? `With only ${plural(p.historyDays, "day")} of dispatches so far, the forecast is their plain daily average.`
        : `Nothing was dispatched in the last ${plural(p.historyDays, "day")}, so nothing is forecast.`;
    case "MOVING_AVERAGE":
      return `The average day of the last four weeks, carried forward. ${tested}`;
    case "SMOOTHING":
      return `A running average that counts recent days more than older ones.${reacts} ${tested}`;
    case "TREND":
      return `A running average with a trend, for sales that are rising or falling; the trend levels off over the coming days.${reacts} ${tested}`;
    case "INTERMITTENT":
      return "This cement goes out on only some days, so the forecast follows how much leaves on a day with dispatches and how many days pass between them.";
  }
}

export function weekdayText(p: Pick<ProductPlan, "weekday" | "method" | "historyDays">): string {
  const factors = p.weekday.map(toNumber);
  if (factors.length !== 7 || factors.every((f) => Math.abs(f - 1) < 0.005)) {
    if (p.method === "INTERMITTENT") return "No weekday pattern: dispatches are too occasional for one.";
    return p.historyDays < 28 ? "No weekday pattern yet: it needs four weeks of dispatches." : "Every day of the week is about the same.";
  }
  const days = factors.flatMap((f, i) => {
    const share = Math.round(f * 20) * 5;
    return Math.abs(share - 100) >= 15 ? [`${WEEKDAYS[i]} ${share < 5 ? "under 5" : `about ${share}`} %`] : [];
  });
  return days.length ? `${and.format(days)} of a normal day.` : "Every day of the week is about the same.";
}

export function confidenceWhy(p: Pick<ProductPlan, "method" | "historyDays" | "weekError">): string {
  if (p.method === "NONE") return "Nothing has been dispatched yet.";
  const based = `Based on ${plural(p.historyDays, "day")} of dispatches`;
  return p.weekError === null ? `${based}; it could not be tested on whole weeks yet.`
    : `${based}. Tested on recent weeks, it was off by about ${pct(p.weekError)} % a week.`;
}

export function accuracyText(a: Accuracy | null): string | null {
  return a && a.error !== null ? `Off by about ${pct(a.error)} % a week` : null;
}

export function biasText(a: Accuracy | null): string | null {
  if (!a || a.bias === null) return null;
  const b = toNumber(a.bias);
  return Math.abs(b) < 0.02 ? "On the whole, neither too high nor too low." : `On the whole, about ${pct(Math.abs(b))} % too ${b > 0 ? "high" : "low"}.`;
}

export function accuracyLine(a: Accuracy | null): string {
  if (!a) return "Being measured: a forecast of the next 7 days is kept every night and compared with what is dispatched.";
  const off = accuracyText(a);
  if (!off) return `${plural(a.forecasts, "forecast")} kept so far, but nothing was dispatched in the weeks they cover, so there is nothing to compare yet.`;
  return [`${off}, over ${plural(a.forecasts, "kept forecast")}.`, biasText(a)].filter(Boolean).join(" ");
}

export function productionSum(p: Pick<ProductPlan, "demandTonnes" | "dailyTonnes" | "coverTargetDays" | "onHandTonnes" | "plannedTonnes" | "suggestedTonnes">): string {
  const cover = toNumber(p.dailyTonnes) * p.coverTargetDays;
  const sum = `${tonnesText(p.demandTonnes)} demand + ${tonnesText(cover)} for ${plural(p.coverTargetDays, "day")} of cover − ${tonnesText(p.onHandTonnes)} in store − ${tonnesText(p.plannedTonnes)} planned`;
  return toNumber(p.suggestedTonnes) > 0 ? `${sum} = ${tonnesText(p.suggestedTonnes)}` : `${sum}: nothing extra to make`;
}

export function reorderSum(m: Pick<MaterialPlan, "dailyNeed" | "leadTimeDays" | "safetyStock" | "suggestedReorderPoint" | "uom">, serviceLevelPct: Numeric): string {
  const safety = toNumber(m.safetyStock) > 0 ? ` + ${amount(m.safetyStock, m.uom)} safety stock (${levelText(serviceLevelPct)} % service level)` : "";
  return `${amount(m.dailyNeed, m.uom)} a day × ${plural(m.leadTimeDays, "day")} lead time${safety} = ${amount(m.suggestedReorderPoint, m.uom)}`;
}

export function levelNote(m: Pick<MaterialPlan, "reorderLevel" | "suggestedReorderPoint" | "uom">): string {
  if (m.reorderLevel === null) return "No reorder level is set for it in the warehouse, so the plan uses this figure.";
  const set = amount(m.reorderLevel, m.uom);
  return toNumber(m.reorderLevel) > toNumber(m.suggestedReorderPoint) ? `The reorder level set in the warehouse, ${set}, is higher, so the plan uses that.`
    : `The reorder level set in the warehouse, ${set}, is not higher, so the plan uses this figure.`;
}

export function positionSum(m: Pick<MaterialPlan, "onHand" | "expected" | "position" | "uom">): string {
  return `${amount(m.onHand, m.uom)} in stock + ${amount(m.expected, m.uom)} on the way = ${amount(m.position, m.uom)}`;
}

export function orderSum(m: Pick<MaterialPlan, "reorderPoint" | "dailyNeed" | "position" | "suggestedOrder" | "orderMultiple" | "uom">, reviewDays: number): string | null {
  if (toNumber(m.suggestedOrder) <= 0) return null;
  const use = toNumber(m.dailyNeed) * reviewDays;
  const gap = toNumber(m.reorderPoint) + use - toNumber(m.position);
  const step = m.orderMultiple ? `whole orders of ${amount(m.orderMultiple, m.uom)}` : `a whole ${UNIT_ONE[m.uom]}`;
  return `${amount(m.reorderPoint, m.uom)} reorder point + ${amount(use, m.uom)} for ${plural(reviewDays, "day")} until the next review − ${amount(m.position, m.uom)} `
    + `in stock and on the way = ${amount(gap, m.uom)}, rounded up to ${step}: ${amount(m.suggestedOrder, m.uom)}`;
}

export function statusText(m: Pick<MaterialPlan, "status" | "runsOutOn" | "leadTimeDays" | "orderBy">, reviewDays: number): string {
  switch (m.status) {
    case "SHORT":
      return `At this rate it runs out on ${date(m.runsOutOn)}, before an order placed today could arrive (${plural(m.leadTimeDays, "day")}).`;
    case "ORDER_NOW":
      return "Stock and what is on the way are at or below the reorder point: order now.";
    case "ORDER_SOON":
      return `Stock and what is on the way reach the reorder point within ${plural(reviewDays, "day")}: order by ${date(m.orderBy)}.`;
    case "OK":
      return m.orderBy ? `Enough for now: the next order falls due about ${date(m.orderBy)}.` : "Enough for now: no order falls due within a year.";
    case "NO_NEED":
      return "Nothing uses it at the moment, so no order is suggested.";
  }
}

export function recentUseText(m: Pick<MaterialPlan, "recentUse" | "recentUseDays" | "dailyNeed" | "needSource" | "uom">): string {
  if (m.recentUse === null) {
    return m.recentUseDays ? `Used on only ${plural(m.recentUseDays, "day")} in the last four weeks, too few to compare.` : "Nothing was recorded as used in the last four weeks.";
  }
  const used = `Used ${amount(m.recentUse, m.uom)} a day over the last four weeks`;
  if (m.needSource === "RECENT_USE") return `${used}; the plan takes this as the daily need.`;
  const need = toNumber(m.dailyNeed);
  if (m.needSource !== "FORECAST" || need <= 0) return `${used}.`;
  const change = Math.round(((toNumber(m.recentUse) - need) / need) * 100);
  const versus = Math.abs(change) < 5 ? "about the same as" : `about ${Math.abs(change)} % ${change > 0 ? "more" : "less"} than`;
  return `${used}: ${versus} the forecast need of ${amount(m.dailyNeed, m.uom)} a day.`;
}

export function orderTone(t: Pick<Totals, "orderNow" | "shortages">): "bad" | "warn" | undefined {
  return t.shortages > 0 ? "bad" : t.orderNow > 0 ? "warn" : undefined;
}

export function orderSub(t: Pick<Totals, "orderSoon" | "shortages">): string {
  const soon = `${t.orderSoon} more soon`;
  return t.shortages ? `${t.shortages} ${t.shortages === 1 ? "runs" : "run"} out before an order can arrive · ${soon}` : soon;
}

export function urgentFirst<T>(rows: T[], rank: (row: T) => number): T[] {
  return [...rows].sort((a, b) => rank(a) - rank(b));
}

export type WeekRow = { start: string; label: string; days: number; actual: number | null; forecast: number | null };

export function weekRows(weeks: Week[]): WeekRow[] {
  return weeks.map((w) => ({
    start: w.start, label: shortDate(w.start), days: w.days, actual: w.actual === null ? null : toNumber(w.actual), forecast: w.forecast === null ? null : toNumber(w.forecast),
  }));
}

export function wholeOk(v: string, min: number, max: number): boolean {
  return /^\d{1,6}$/.test(v) && Number(v) >= min && Number(v) <= max;
}

export function wholeInput(v: string, length: number): string {
  return v.replace(/\D/g, "").slice(0, length);
}

type Check = { ok: (v: string) => boolean; error: string };

export const CHECKS = {
  serviceLevel: { ok: (v) => decimalOk(v, 50, 99.9, 1), error: "From 50 to 99.9 %, with up to one decimal." },
  historyDays: { ok: (v) => wholeOk(v, 28, 365), error: "From 28 to 365 days." },
  reviewDays: { ok: (v) => wholeOk(v, 1, 30), error: "From 1 to 30 days." },
  leadTimeDays: { ok: (v) => wholeOk(v, 1, 365), error: "From 1 to 365 days." },
  orderMultiple: { ok: (v) => v === "" || decimalOk(v, 0.001, 10_000_000, 3), error: "More than 0 and at most 10,000,000, with up to three decimals." },
  coverDays: { ok: (v) => wholeOk(v, 0, 60), error: "From 0 to 60 days." },
} satisfies Record<string, Check>;

export function fieldError(check: Check, v: string): string | undefined {
  return v !== "" && !check.ok(v) ? check.error : undefined;
}

export function reorderLevelFor(suggested: Numeric): number | null {
  const level = Math.ceil(toNumber(suggested));
  return level >= 0 && level <= 100_000_000 ? level : null;
}
