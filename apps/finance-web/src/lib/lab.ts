// Laboratory types, plain labels and small helpers shared by the quality control screens.
import type { Tone } from "@pms/ui";

export const LAB = "/api/v1/quality";
export const FEEDBACK = "/api/v1/quality/feedback";
export const MILL_TESTS = "/api/v1/quality/mill-tests";

export type MillResult = { parameter: string; label: string; unit: string; value: string; minValue: string | null; maxValue: string | null; inSpec: boolean | null };
export type MillTest = { sampleId: string; sampleNo: string; subject: string; point: string | null; sampledAt: string; status: string; results: MillResult[] };

type Label = [string, Tone];

export type Stage = "RAW_MATERIAL" | "MILL" | "SILO" | "DISPATCH";
export type DispatchKind = "BAG" | "BULK";
export type SampleStatus = "TESTING" | "COMPLETE" | "CANCELLED";
export type Decision = "ACCEPTED" | "REJECTED";
export type SiloDecision = "RELEASED" | "HELD";
export type FeedbackStatus = "OPEN" | "ACKNOWLEDGED";
export type ParameterKind = "PROCESS" | "CHEMICAL" | "PHYSICAL";

export type Parameter = { code: string; label: string; unit: string; kind: ParameterKind; ageDays: number | null };

export type Settings = {
  bagNominalKg: string; bagToleranceKg: string; bagBasis: string | null; retainDays: number; retainBasis: string | null;
  updatedName?: string | null; updatedAt?: string | null;
};

export type LabOptions = { stages: Stage[]; parameters: Parameter[]; grades: string[]; materials: string[]; settings: Settings };

export type SpecView = {
  id: string; subject: string; subjectKind: "PRODUCT" | "MATERIAL"; parameter: string; label: string; unit: string; kind: ParameterKind; stages: string[];
  minValue: string | null; maxValue: string | null; basis: string | null; active: boolean; updatedName: string | null; updatedAt: string | null;
};

export type SampleView = {
  id: string; sampleNo: string; stage: Stage; subject: string | null; point: string | null; dispatchKind: DispatchKind | null; ticketId: string | null;
  ticketNo: string | null; vehicleReg: string | null; supplierName: string | null; sealNo: string | null; sampledAt: string; note: string | null;
  status: SampleStatus; completeNote: string | null; decision: Decision | null; decisionNote: string | null; decidedName: string | null; decidedAt: string | null;
  retainUntil: string | null; cancelReason: string | null; createdName: string | null; createdAt: string; results: number; outOfSpec: number;
};

export type Planned = {
  parameter: string; label: string; unit: string; kind: ParameterKind; minValue: string | null; maxValue: string | null; basis: string | null;
  dueOn: string | null; done: boolean;
};

export type ResultView = {
  id: string; sampleId: string; parameter: string; value: string; minValue: string | null; maxValue: string | null; inSpec: boolean | null;
  testedAt: string; testedName: string | null; corrections: number; correctionNote: string | null;
};

export type SampleDetail = { sample: SampleView; planned: Planned[]; results: ResultView[] };

export type ResultsSaved = { sample: SampleView; saved: ResultView[]; toldMill: string[] };

export type SampleInput = {
  stage: Stage; subject?: string; point?: string; dispatchKind?: DispatchKind; ticketId?: string; sealNo?: string; sampledAt?: string; note?: string;
};

export type Due = {
  sampleId: string; sampleNo: string; stage: Stage; subject: string | null; point: string | null; parameter: string; label: string; dueOn: string; overdue: boolean;
};

export type Receipt = { id: string; ticket_no: string; weighed_at: string; vehicle_reg: string | null; supplier_name: string | null; material: string | null; net_kg: string };

export type Feedback = {
  id: string; sampleId: string; sampleNo: string; point: string | null; parameter: string; value: string; minValue: string | null; maxValue: string | null;
  message: string; status: FeedbackStatus; createdAt: string; acknowledgedName: string | null; acknowledgedAt: string | null; actionNote: string | null;
};

export type Bag = {
  id: string; checkNo: string; packer: string; spout: string | null; subject: string; checkedAt: string; bags: number; meanKg: string; minKg: string; maxKg: string;
  sdKg: string | null; nominalKg: string; toleranceKg: string; underTolerance: number; dropTest: "PASS" | "FAIL" | null; passed: boolean; note: string | null;
  checkedName: string | null; createdAt: string;
};

export type Silo = {
  id: string; silo: string; subject: string; decision: SiloDecision; sampleId: string | null; sampleNo: string | null; note: string | null;
  decidedName: string | null; decidedAt: string;
};

export type OutOfSpec = {
  id: string; sample_id: string; sample_no: string; stage: Stage; subject: string | null; point: string | null; parameter: string; value: string;
  min_value: string | null; max_value: string | null; tested_at: string;
};

export type Overview = {
  flow: { raw_materials: number; mill: number; silo: number; bag_checks: number; bulk: number; reference: number; chemical: number; physical: number; feedback: number };
  counts: {
    samples_today: number; testing: number; out_of_spec_7: number; checked_30: number; in_spec_30: number; bag_checks_today: number;
    bag_checks_failed_today: number; rejected_30: number;
  };
  due: Due[]; receipts: Receipt[]; feedback: Feedback[]; silos: Silo[]; outOfSpec: OutOfSpec[]; bagChecks: Bag[];
};

export type Summary = { testsDue: number; receiptsAwaiting: number; attention: number };

export const STAGE: Record<Stage, string> = {
  RAW_MATERIAL: "Raw material on receipt", MILL: "Cement mill", SILO: "Cement silo", DISPATCH: "Reference sample at dispatch",
};

export const DISPATCH_KIND: Record<DispatchKind, string> = { BAG: "From bags", BULK: "From a bulk truck" };

export const SAMPLE_STATUS: Record<SampleStatus, Label> = { TESTING: ["Testing", "accent"], COMPLETE: ["Complete", "good"], CANCELLED: ["Cancelled", "neutral"] };

export const DECISION: Record<Decision, Label> = { ACCEPTED: ["Accepted", "good"], REJECTED: ["Rejected", "bad"] };

export const SILO_DECISION: Record<SiloDecision, Label> = { RELEASED: ["Released for dispatch", "good"], HELD: ["On hold", "bad"] };

export const FEEDBACK_STATUS: Record<FeedbackStatus, Label> = { OPEN: ["Waiting for the mill", "warn"], ACKNOWLEDGED: ["Acknowledged", "good"] };

export const KIND_LABEL: Record<ParameterKind, string> = { PROCESS: "Mill control", CHEMICAL: "Chemical", PHYSICAL: "Physical" };

export const SPEC_STAGES = ["MILL", "SILO", "DISPATCH"] as const;

export function specLabel(inSpec: boolean | null | undefined): Label {
  if (inSpec === true) return ["Within specification", "good"];
  if (inSpec === false) return ["Out of specification", "bad"];
  return ["No specification", "neutral"];
}

export function label(map: Record<string, string>, key: string | null | undefined): string {
  if (!key) return "—";
  return map[key] ?? key;
}

export function trim(v: string | number | null | undefined): string {
  if (v === null || v === undefined || v === "") return "—";
  const n = Number(v);
  return Number.isFinite(n) ? String(n) : String(v);
}

export function rangeText(min: string | number | null | undefined, max: string | number | null | undefined, unit?: string | null): string {
  const hasMin = min !== null && min !== undefined && min !== "";
  const hasMax = max !== null && max !== undefined && max !== "";
  const u = unit ? ` ${unit}` : "";
  if (hasMin && hasMax) return `${trim(min)} to ${trim(max)}${u}`;
  if (hasMin) return `at least ${trim(min)}${u}`;
  if (hasMax) return `at most ${trim(max)}${u}`;
  return "No limit set";
}

export function percentOf(part: number, whole: number): string {
  if (!whole) return "—";
  return `${Math.round((part / whole) * 100)}%`;
}

export function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? "" : "s"}`;
}

export function savedText(toldMill: string[]): string {
  if (!toldMill.length) return "Results saved";
  const what = new Intl.ListFormat("en-GB", { type: "conjunction" }).format(toldMill);
  return `Results saved. The mill has been told that ${what} ${toldMill.length === 1 ? "is" : "are"} out of specification.`;
}

export type ParsedWeights = { weights: number[]; invalid: string[] };

export function parseWeights(text: string): ParsedWeights {
  const weights: number[] = [];
  const invalid: string[] = [];
  for (const token of text.split(/[\s,;]+/).filter(Boolean)) {
    if (/^\d+(\.\d{1,2})?$/.test(token) && Number(token) >= 1 && Number(token) <= 150) weights.push(Number(token));
    else invalid.push(token);
  }
  return { weights, invalid };
}

export type BagPreview = { count: number; mean: number; min: number; max: number; under: number; passed: boolean };

export function bagPreview(weights: number[], nominal: number, tolerance: number): BagPreview | null {
  if (!weights.length) return null;
  const sum = weights.reduce((a, b) => a + b, 0);
  const mean = sum / weights.length;
  const min = Math.min(...weights);
  const max = Math.max(...weights);
  const floor = nominal - tolerance;
  const under = weights.filter((w) => w < floor - 1e-9).length;
  return { count: weights.length, mean, min, max, under, passed: mean >= nominal - 1e-9 && under === 0 };
}

export function kgText(n: number): string {
  return `${Math.round(n * 100) / 100} kg`;
}

export function isDue(dueOn: string | null | undefined, today: string): boolean {
  return !dueOn || dueOn <= today;
}

export function dueFrom(sampledAt: string, ageDays: number): string {
  const day = new Date(sampledAt).toLocaleDateString("en-CA", { timeZone: "Africa/Accra" });
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + ageDays);
  return d.toISOString().slice(0, 10);
}

export function toIso(local: string): string {
  const d = new Date(local);
  return Number.isNaN(d.getTime()) ? "" : d.toISOString();
}

export function nowLocal(): string {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

export function whereText(s: Pick<SampleView, "point" | "ticketNo" | "vehicleReg">): string {
  const parts = [s.point, s.ticketNo, s.vehicleReg].filter(Boolean);
  return parts.length ? parts.join(" · ") : "—";
}
