// HSE types, plain labels and small helpers shared by the safety screens.
import type { Tone } from "@pms/ui";

export const HSE = "/api/v1/hse";

export const MOST_FILES = 10;

type Label = [string, Tone];

export type IncidentStatus = "REPORTED" | "INVESTIGATING" | "CLOSED";
export type PermitStatus = "REQUESTED" | "APPROVED" | "REJECTED" | "CLOSED" | "CANCELLED";
export type PermitState = "REQUESTED" | "UPCOMING" | "LIVE" | "EXPIRED" | "REJECTED" | "CLOSED" | "CANCELLED";
export type Rating = "LOW" | "MEDIUM" | "HIGH" | "EXTREME";
export type ActionStatus = "OPEN" | "DONE" | "VERIFIED" | "CANCELLED";
export type ActionSource = "INCIDENT" | "INSPECTION" | "RISK" | "OTHER";
export type StandardStatus = "COMPLIANT" | "PARTLY" | "NOT_COMPLIANT" | "NOT_ASSESSED" | "WATCH";
export type FileSubject = "INCIDENT" | "PERMIT" | "INSPECTION" | "STANDARD" | "ACTION" | "DOCUMENT";
export type Potential = "LOW" | "MEDIUM" | "HIGH" | "MAJOR";
export type Priority = "HIGH" | "MEDIUM" | "LOW";

export type FileView = { id: string; fileName: string; contentType: string; sizeBytes: number; uploadedName: string | null; uploadedAt: string };

export type IncidentView = {
  id: string; incidentNo: string; kind: string; occurredAt: string; area: string; description: string; immediateAction: string | null;
  personName: string | null; personType: string | null; daysLost: number | null; rootCause: string | null; status: IncidentStatus;
  fromStaff: boolean; reportedBy: string | null; reportedName: string | null; reportedAt: string; reviewedName: string | null; reviewedAt: string | null;
  closedName: string | null; closedAt: string | null; closeNote: string | null; department: string | null; dangerNow: boolean; potential: Potential | null;
  escalatedAt: string | null; workStoppedAt: string | null; workStoppedName: string | null; workStopNote: string | null; workResumedAt: string | null;
  workResumedName: string | null; workResumeNote: string | null; authority: string | null; authorityNotifiedOn: string | null; authorityRef: string | null;
  lessons: string | null; openActions: number; unverifiedActions: number; files: number; kinds: string[]; investigatorName: string | null;
  hoursOff: number | null; monitoringUntil: string | null; comments: number; classLevel: number; notices: number; headReviewName: string | null;
  headReviewAt: string | null; headReviewNote: string | null; personPhone: string | null; personEmail: string | null; personCompany: string | null;
  personDepartment: string | null; personEmergency: string | null;
};

export type IncidentNotice = { id: string; authority: string; notifiedOn: string; reference: string | null; recordedName: string; recordedAt: string };

export const AUTHORITY: Record<string, string> = {
  DFI: "Department of Factories Inspectorate (DFI)", POLICE: "Ghana Police Service", LABOUR_OFFICE: "Labour Department", GNFS: "Ghana National Fire Service (GNFS)",
};

export type IncidentClass = { label: string; lead: string; deadline: string; days: number; external: boolean };

export const INCIDENT_CLASS: Record<number, IncidentClass> = {
  1: { label: "Near miss or unsafe condition", lead: "The supervisor and the HSE officer", deadline: "Actions in 7 days", days: 7, external: false },
  2: { label: "First aid case or minor damage", lead: "The HSE officer investigates", deadline: "Actions in 7 days", days: 7, external: false },
  3: { label: "Medical treatment or restricted work", lead: "The HSE coordinator and the supervisor", deadline: "Report in 3 days", days: 3, external: false },
  4: { label: "Lost-time injury", lead: "The head of safety leads", deadline: "Report in 3 days", days: 3, external: false },
  5: { label: "Serious or fatal incident, major release or fire", lead: "The general manager and the head of HSE lead, with a full investigation team",
    deadline: "Report in 3 days", days: 3, external: true },
};

export function classDue(reportedAt: string, level: number): string {
  const start = accraDay(reportedAt);
  if (!start) return "";
  const d = new Date(`${start}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + (INCIDENT_CLASS[level]?.days ?? 7));
  return d.toISOString().slice(0, 10);
}

export type IncidentComment = { id: string; body: string; authorName: string; authorRole: string; createdAt: string };

export type IncidentInput = {
  kinds: string[]; occurredAt: string; area: string; description: string; immediateAction?: string; personName?: string; personType?: string;
  daysLost?: number; rootCause?: string; department: string; dangerNow?: boolean; potential?: string; workStopped?: boolean; hoursOff?: number;
  monitoringUntil?: string; personRef?: string; personPhone?: string; personCompany?: string;
};

export type ActionView = {
  id: string; actionNo: string; source: ActionSource; sourceId: string | null; sourceNo: string | null; title: string; ownerName: string; dueOn: string;
  status: ActionStatus; priority: Priority; department: string | null; overdue: boolean; doneNote: string | null; doneBy: string | null; doneName: string | null;
  doneAt: string | null; verifiedName: string | null; verifiedAt: string | null; verifyNote: string | null; reworks: number; reworkNote: string | null;
  escalation: number; escalatedAt: string | null; cancelReason: string | null; createdName: string | null; createdAt: string; evidence: number;
};

export type Lesson = { incidentNo: string; kind: string; area: string; department: string | null; lessons: string; closedAt: string };

export type RiskView = {
  id: string; riskNo: string; area: string; activity: string; hazard: string; consequence: string | null; aspect: string; occasion: string; likelihood: number;
  severity: number; score: number; controls: string; controlLevel: string; residualLikelihood: number; residualSeverity: number; residualScore: number;
  rating: Rating; residualRating: Rating; ownerName: string; reviewOn: string; reviewDue: boolean; status: "ACTIVE" | "RETIRED"; retireReason: string | null;
  updatedName: string | null; updatedAt: string; openActions: number;
};

export type PermitView = {
  id: string; permitNo: string; kind: string; location: string; work: string; crew: string; precautions: string; isolationPoints: string | null;
  gasTest: string | null; validFrom: string; validTo: string; status: PermitStatus; state: PermitState; requestedBy: string; requestedName: string | null;
  requestedAt: string; decidedName: string | null; decidedAt: string | null; decisionNote: string | null; closedName: string | null; closedAt: string | null;
  closeNote: string | null; cancelReason: string | null; files: number; scope: PermitScope; contractor: string | null; stepCount: number;
};

export type PermitScope = "OUR_STAFF" | "EXTERNAL";

export const PERMIT_SCOPE: Record<PermitScope, string> = { OUR_STAFF: "Our staff", EXTERNAL: "External contractor" };

export type InspectionView = {
  id: string; inspectionNo: string; kind: string; area: string; inspectedOn: string; checked: number; failed: number; note: string | null;
  createdName: string | null; createdAt: string; openActions: number; files: number;
};

export type InspectionItem = { item: string; ok: boolean | null; note: string | null; na?: boolean };

export type LimitView = {
  parameter: string; label: string; unit: string; medium: string; limitValue: string | null; limitMin: string | null; basis: string | null;
  updatedName: string | null; updatedAt: string | null;
};

export type ReadingView = {
  id: string; parameter: string; label: string; unit: string; medium: string; point: string; measuredAt: string; value: string; limitValue: string | null;
  limitMin: string | null; exceeded: boolean; note: string | null; recordedName: string | null; recordedAt: string;
};

export const SPILL_SUBSTANCE: Record<string, string> = {
  CEMENT: "Cement", CLINKER: "Clinker", DIESEL: "Diesel", OIL: "Oil", CHEMICAL: "Chemical", WASTE_WATER: "Waste water", OTHER: "Other",
};
export const SPILL_UNIT: Record<string, string> = { KG: "kg", TONNE: "tonnes", LITRE: "litres" };

export type SpillView = {
  id: string; spillNo: string; occurredAt: string; location: string; substance: string; quantity: string | null; unit: string | null; cause: string | null;
  cleanup: string; reachedWater: boolean; reportedToEpa: boolean; recordedName: string; recordedAt: string;
};

export const WASTE_TYPE: Record<string, string> = { INDUSTRIAL: "Industrial", OFFICE: "Office" };
export const WASTE_STATUS: Record<string, Label> = {
  BOOKED: ["Booked", "accent"], WEIGHED_IN: ["Weighed in empty", "warn"], DONE: ["Weighed out", "good"], RECORDED: ["Recorded by HSE", "good"],
  CANCELLED: ["Cancelled", "neutral"],
};

export type LoadView = {
  id: string; loadNo: string; wasteType: string; description: string; onDate: string; truckOwner: "COMPANY" | "CONTRACTOR"; vehicleId: string | null;
  vehicleReg: string; contractor: string | null; driverName: string | null; destination: string; status: string; tareKg: string | null; grossKg: string | null;
  netKg: string | null; weighedInAt: string | null; weighedInName: string | null; weighedOutAt: string | null; weighedOutName: string | null; note: string | null;
  bookedName: string; bookedAt: string; cancelReason: string | null;
};

export function wasteTotals(loads: LoadView[]): Record<string, { loads: number; kg: number }> {
  const out: Record<string, { loads: number; kg: number }> = { INDUSTRIAL: { loads: 0, kg: 0 }, OFFICE: { loads: 0, kg: 0 } };
  for (const l of loads) {
    if ((l.status === "DONE" || l.status === "RECORDED") && out[l.wasteType]) {
      out[l.wasteType].loads += 1;
      out[l.wasteType].kg += Number(l.netKg ?? 0);
    }
  }
  return out;
}

export function allowedText(min: string | null | undefined, max: string | null | undefined, unit: string): string {
  const has = (v: string | null | undefined) => v !== null && v !== undefined && v !== "";
  if (has(min) && has(max)) return `${plain(min)} to ${plain(max)} ${unit}`;
  if (has(max)) return `Up to ${plain(max)} ${unit}`;
  if (has(min)) return `At least ${plain(min)} ${unit}`;
  return "No limit set";
}

export type TrainingView = {
  id: string; kind: string; topic: string; heldOn: string; facilitator: string; attendees: number; note: string | null; recordedName: string | null; recordedAt: string;
  departments: string[]; method: string | null; named: number; tasks: number;
};

export type Attendee = { ref: string | null; name: string; department: string | null };
export type ToolboxTask = { task: string; hazards: string; controls: string };
export type TrainingRecord = {
  trainingId: string; name: string; department: string | null; heldOn: string; kind: string; topic: string; method: string | null; facilitator: string;
};

export const TRAINING_METHOD: Record<string, string> = {
  CLASSROOM: "Classroom", PRACTICAL: "Practical demonstration", ON_THE_JOB: "On the job", BRIEFING: "Briefing at the work area", ONLINE: "Online",
};

export type StandardView = {
  id: string; reference: string; title: string; authority: string; requirement: string; howWeComply: string | null; status: StandardStatus;
  reviewedOn: string | null; nextReviewOn: string | null; reviewDue: boolean; ownerName: string | null; updatedName: string | null; updatedAt: string | null; files: number;
  departments: string[];
};

export type HoursView = { month: string; employeeHours: string; contractorHours: string; updatedName: string | null; updatedAt: string | null };

export type HseOptions = {
  incidentKinds: string[]; staffKinds: string[]; seriousKinds: string[]; injuryKinds: string[]; authorities: string[]; departments: string[];
  potentials: string[]; priorities: string[]; personTypes: string[]; permitKinds: string[]; controlLevels: string[]; riskAspects: string[];
  riskOccasions: string[]; checklists: Record<string, string[]>; trainingKinds: string[]; standardStatuses: string[];
};

export type Exceedance = { id: string; label: string; unit: string; point: string; measured_at: string; value: string; limit_value: string | null; limit_min: string | null };

export type Overview = {
  lastLtiAt: string | null; daysWithoutLti: number | null; recordsSince: string | null;
  rates: { since: string | null; hours: string; ltis: number; fatalities: number; recordables: number; daysLost: number; ltifr: string | null; trifr: string | null; severityRate: string | null; monthsWithHours: number };
  incidents: { open: number; new_reports: number; near_misses_30: number; observations_30: number; incidents_30: number };
  actions: { open: number; overdue: number; to_verify: number; verified_30: number; escalated: number; high_open: number };
  permits: { awaiting: number; live: number; to_close: number };
  inspections: { this_month: number; failed_items: number; checked_items: number };
  risks: { active: number; high: number; reviews_due: number };
  environment: { exceedances_30: number; readings_30: number };
  training: { sessions_this_month: number; people_this_month: number; last_drill: string | null };
  standards: { not_compliant: number; partly: number; not_assessed: number; reviews_due: number };
  trend: { month: string; incidents: number; near_misses: number }[];
  workStopped: IncidentView[]; actionsToVerify: ActionView[]; lessons: Lesson[]; overdueActions: ActionView[]; permitsToDecide: PermitView[];
  permitsToClose: PermitView[]; newReports: IncidentView[]; exceedances: Exceedance[]; papers: Paper[];
};

export type Paper = { holderType: "VEHICLE" | "DRIVER"; holderId: string; holder: string; paper: string; until: string; daysLeft: number };

export const PAPER: Record<string, string> = { ROADWORTHY: "Roadworthy certificate", INSURANCE: "Insurance", LICENCE: "Driving licence" };

export type Summary = { newReports: number; permitsAwaiting: number; actionsToVerify: number; workStopped: number; papersDue: number; attention: number };

export const INCIDENT_KIND: Record<string, string> = {
  OBSERVATION: "Unsafe act or condition", NEAR_MISS: "Near miss", FIRST_AID: "First aid case", MEDICAL_TREATMENT: "Medical treatment case",
  RESTRICTED_WORK: "Restricted work case", LOST_TIME: "Lost-time injury", FATALITY: "Fatality", PROPERTY_DAMAGE: "Damage to property or equipment",
  FIRE: "Fire", ENVIRONMENTAL: "Spill or dust release", VEHICLE: "Vehicle incident", CHEMICAL_EXPOSURE: "Chemical exposure",
  UNSAFE_EQUIPMENT: "Unsafe equipment or method", NON_COMPLIANCE: "Suspected non-compliance", OTHER: "Other",
};

export const STAFF_KIND: Record<string, string> = {
  ...INCIDENT_KIND, OBSERVATION: "Something unsafe (act or condition)", NEAR_MISS: "A near miss (no one hurt)", FIRST_AID: "Someone was hurt",
  FATALITY: "Fatality (someone died)", OTHER: "Something else",
};

export const STAFF_KINDS = ["OBSERVATION", "NEAR_MISS", "FIRST_AID", "FATALITY", "PROPERTY_DAMAGE", "FIRE", "ENVIRONMENTAL", "VEHICLE", "CHEMICAL_EXPOSURE", "UNSAFE_EQUIPMENT", "NON_COMPLIANCE", "OTHER"];
export const PERSON_KINDS = ["FIRST_AID", "MEDICAL_TREATMENT", "RESTRICTED_WORK", "LOST_TIME", "FATALITY", "CHEMICAL_EXPOSURE"];
export const DAYS_KINDS = ["LOST_TIME", "FATALITY"];
export const SERIOUS_KINDS = ["MEDICAL_TREATMENT", "RESTRICTED_WORK", "LOST_TIME", "FATALITY", "PROPERTY_DAMAGE", "FIRE", "ENVIRONMENTAL", "VEHICLE", "CHEMICAL_EXPOSURE"];
export const HIGH_POTENTIALS = ["HIGH", "MAJOR"];

export const PERSON_TYPE: Record<string, string> = {
  EMPLOYEE: "Employee", CLIENT: "Client", VISITOR: "Visitor", CONTRACTOR: "Contractor", OTHER: "Someone else", THIRD_PARTY: "Someone else",
};

export const PERSON_TYPES = ["EMPLOYEE", "CLIENT", "VISITOR", "CONTRACTOR", "OTHER"];
export const LOOKED_UP = ["EMPLOYEE", "CLIENT", "VISITOR"];

export type PersonHit = { ref: string; name: string; detail: string };
export type PersonValue = { type: string; ref: string; name: string; phone: string; company: string; detail: string };
export const NO_PERSON: PersonValue = { type: "", ref: "", name: "", phone: "", company: "", detail: "" };

export function personOk(p: PersonValue): boolean {
  return !!p.type && p.name.trim().length >= 2;
}

export function personBody(p: PersonValue) {
  return {
    personType: p.type, personName: p.name.trim(), personRef: p.ref || undefined, personPhone: p.ref ? undefined : p.phone.trim() || undefined,
    personCompany: p.ref ? undefined : p.company.trim() || undefined,
  };
}

export const DEPARTMENT: Record<string, string> = {
  PRODUCTION: "Production", LABORATORY: "Laboratory", MAINTENANCE: "Maintenance", WAREHOUSE: "Warehouse", WEIGHBRIDGE_GATE: "Weighbridge and gate",
  FLEET: "Fleet and transport", OFFICES: "Offices and other",
};

export const POTENTIAL: Record<Potential, Label> = { LOW: ["Low", "good"], MEDIUM: ["Medium", "warn"], HIGH: ["High", "bad"], MAJOR: ["Major", "bad"] };

export const PRIORITY: Record<Priority, Label> = { HIGH: ["High", "bad"], MEDIUM: ["Medium", "warn"], LOW: ["Low", "neutral"] };

export const ACTION_STATUS: Record<ActionStatus, Label> = {
  OPEN: ["Open", "neutral"], DONE: ["Done, HSE to check", "warn"], VERIFIED: ["Checked: it worked", "good"], CANCELLED: ["Cancelled", "neutral"],
};

export const ESCALATION: Record<number, string> = { 1: "Escalated to the head of HSE", 2: "Escalated to top management" };

export const RISK_ASPECT: Record<string, string> = { SAFETY: "Safety", HEALTH: "Health", ENVIRONMENT: "Environment" };

export const RISK_OCCASION: Record<string, string> = {
  ROUTINE: "Routine", NON_ROUTINE: "Non-routine", EMERGENCY: "Emergency", CONTRACTOR: "Contractor work", CHANGE: "A change",
};

export const INCIDENT_STATUS: Record<IncidentStatus, Label> = { REPORTED: ["Reported", "warn"], INVESTIGATING: ["Under investigation", "accent"], CLOSED: ["Closed", "good"] };

export const PERMIT_KIND: Record<string, string> = {
  HOT_WORK: "Hot work", CONFINED_SPACE: "Confined space entry", WORK_AT_HEIGHT: "Work at height", ELECTRICAL_ISOLATION: "Electrical isolation: LOTOTO (lock out, tag out, try out)",
  EXCAVATION: "Excavation", LIFTING: "Lifting",
};

export const PERMIT_STATE: Record<PermitState, Label> = {
  REQUESTED: ["Waiting for approval", "warn"], UPCOMING: ["Approved, not started", "accent"], LIVE: ["Live", "good"], EXPIRED: ["Ended, not closed", "bad"],
  CLOSED: ["Closed", "neutral"], REJECTED: ["Refused", "bad"], CANCELLED: ["Cancelled", "neutral"],
};

export const CONTROL_LEVEL: Record<string, string> = {
  ELIMINATION: "Elimination", SUBSTITUTION: "Substitution", ENGINEERING: "Engineering control", ADMINISTRATIVE: "Procedure or training", PPE: "PPE only",
};

export const RATING: Record<Rating, Label> = { LOW: ["Low", "good"], MEDIUM: ["Medium", "warn"], HIGH: ["High", "bad"], EXTREME: ["Extreme", "bad"] };

export const INSPECTION_KIND: Record<string, string> = {
  DAILY_SITE: "Daily site HSE inspection", HOUSEKEEPING: "Housekeeping", PPE: "PPE", FIRE_EQUIPMENT: "Fire equipment", ELECTRICAL: "Electrical", MOBILE_EQUIPMENT: "Mobile equipment",
  DUST_CONTROL: "Dust control", FIRST_AID: "First aid", WORK_AT_HEIGHT: "Work at height", GENERAL: "General", LABORATORY: "Laboratory",
  CONTRACTOR_WORK: "Contractor work",
};

export const TRAINING_KIND: Record<string, string> = {
  INDUCTION: "Induction", TOOLBOX_TALK: "Toolbox talk", FIRE_DRILL: "Fire drill", EVACUATION_DRILL: "Evacuation drill", FIRST_AID: "First aid training",
  PPE: "PPE training", CONFINED_SPACE: "Confined space training", WORK_AT_HEIGHT: "Work at height training", OTHER: "Other",
};

export const STANDARD_STATUS: Record<StandardStatus, Label> = {
  COMPLIANT: ["Complies", "good"], PARTLY: ["Partly", "warn"], NOT_COMPLIANT: ["Does not comply", "bad"], NOT_ASSESSED: ["Not assessed", "neutral"], WATCH: ["Watching", "violet"],
};

export const ACTION_SOURCE: Record<ActionSource, string> = { INCIDENT: "Incident", INSPECTION: "Inspection", RISK: "Risk", OTHER: "Other" };

export function actionLabel(a: Pick<ActionView, "status" | "overdue">): Label {
  return a.status === "OPEN" && a.overdue ? ["Overdue", "bad"] : ACTION_STATUS[a.status];
}

export function ownerStatus(a: Pick<ActionView, "status" | "reworkNote">): Label {
  if (a.status === "OPEN") return a.reworkNote ? [`Sent back by HSE: ${a.reworkNote}`, "bad"] : ["Open", "neutral"];
  if (a.status === "DONE") return ["Done, waiting for HSE to check", "warn"];
  return a.status === "VERIFIED" ? ["Checked by HSE", "good"] : ["Cancelled", "neutral"];
}

export function evidenceText(count: number): string {
  return count ? plural(count, "evidence file") : "No evidence yet";
}

export function workStopped(i: Pick<IncidentView, "workStoppedAt" | "workResumedAt">): boolean {
  return !!i.workStoppedAt && !i.workResumedAt;
}

export function isSignificant(i: Pick<IncidentView, "kind" | "potential" | "dangerNow">, serious: string[] = SERIOUS_KINDS): boolean {
  return serious.includes(i.kind) || (!!i.potential && HIGH_POTENTIALS.includes(i.potential)) || i.dangerNow;
}

export function closeBlockers(
  i: Pick<IncidentView, "classLevel" | "notices" | "openActions" | "unverifiedActions" | "workStoppedAt" | "workResumedAt" | "authority">,
): string[] {
  const out: string[] = [];
  if (i.openActions > 0) out.push(`${plural(i.openActions, "action")} still open: finish or cancel ${i.openActions === 1 ? "it" : "them"}.`);
  if (i.unverifiedActions > 0) out.push(`${plural(i.unverifiedActions, "action")} done but not yet checked by HSE.`);
  if (workStopped(i)) out.push("Work is still stopped: the HSE manager lets it restart first.");
  if (i.classLevel === 5 && !i.notices && !i.authority) out.push("The general manager has not recorded the notice to the authorities.");
  return out;
}

export function accraDay(iso: string): string {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? "" : d.toLocaleDateString("en-CA", { timeZone: "Africa/Accra" });
}

const ACTION_TITLE_MAX = 300;

export function fixTitle(failed: InspectionItem): string {
  const text = failed.note ? `Fix: ${failed.item} – ${failed.note}` : `Fix: ${failed.item}`;
  return text.length > ACTION_TITLE_MAX ? `${text.slice(0, ACTION_TITLE_MAX - 1).trimEnd()}…` : text;
}

export function readingLabel(r: { limitValue: string | null; limitMin?: string | null; exceeded: boolean; value?: string }): Label {
  const none = (v: string | null | undefined) => v === null || v === undefined;
  if (none(r.limitValue) && none(r.limitMin)) return ["No limit set", "neutral"];
  if (!r.exceeded) return ["Within limit", "good"];
  return !none(r.limitMin) && Number(r.value) < Number(r.limitMin) ? ["Under the lowest allowed", "bad"] : ["Over the limit", "bad"];
}

export function label(map: Record<string, string>, key: string | null | undefined): string {
  if (!key) return "—";
  return map[key] ?? key;
}

export function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? "" : "s"}`;
}

export function riskBand(score: number): Rating {
  if (score >= 17) return "EXTREME";
  if (score >= 10) return "HIGH";
  if (score >= 5) return "MEDIUM";
  return "LOW";
}

export function needsPerson(kinds: string | string[]): boolean {
  return [kinds].flat().some((k) => PERSON_KINDS.includes(k));
}

export function hasDaysLost(kinds: string | string[]): boolean {
  return [kinds].flat().some((k) => DAYS_KINDS.includes(k));
}

export function departmentsText(list: string[] | null | undefined): string {
  return list?.length ? list.map((d) => label(DEPARTMENT, d)).join(", ") : "All departments";
}

export function isRestricted(kinds: string[]): boolean {
  return kinds.includes("RESTRICTED_WORK");
}

export function personLabel(kinds: string[]): string {
  if (kinds.includes("FATALITY")) return "Who died";
  return kinds.some((k) => k !== "CHEMICAL_EXPOSURE" && PERSON_KINDS.includes(k)) ? "Who was hurt" : "Who was exposed";
}

export function toggle(list: string[], value: string, on: boolean): string[] {
  return on ? (list.includes(value) ? list : [...list, value]) : list.filter((v) => v !== value);
}

export function toIso(local: string): string {
  const d = new Date(local);
  return Number.isNaN(d.getTime()) ? "" : d.toISOString();
}

export function toLocalInput(value: Date | string): string {
  const d = typeof value === "string" ? new Date(value) : value;
  if (Number.isNaN(d.getTime())) return "";
  const p = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

export function nowLocal(): string {
  return toLocalInput(new Date());
}

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

export function monthLabel(month: string): string {
  const m = /^(\d{4})-(\d{2})/.exec(month);
  if (!m) return month;
  return `${MONTHS[Number(m[2]) - 1] ?? m[2]} ${m[1]}`;
}

export function monthStartOf(input: string): string {
  return /^\d{4}-\d{2}$/.test(input) ? `${input}-01` : "";
}

export function permitLengthOk(fromLocal: string, toLocal: string): boolean {
  const a = new Date(fromLocal).getTime();
  const b = new Date(toLocal).getTime();
  if (Number.isNaN(a) || Number.isNaN(b)) return false;
  const span = b - a;
  return span >= 15 * 60_000 && span <= 24 * 3_600_000;
}

export function plain(n: string | number | null | undefined): string {
  if (n === null || n === undefined || n === "") return "—";
  const v = Number(n);
  return Number.isFinite(v) ? v.toLocaleString("en-GB", { maximumFractionDigits: 3 }) : String(n);
}

export function barPercent(value: number, max: number): number {
  if (max <= 0 || value <= 0) return 0;
  return Math.max(2, Math.min(100, Math.round((value / max) * 100)));
}

export type DocumentCategory = "POLICY" | "PROCEDURE" | "PLAN" | "OTHER";
export type DocumentStatus = "NOT_REVIEWED" | "OVERDUE" | "DUE_SOON" | "CURRENT";
export type DocumentView = {
  id: string; category: DocumentCategory; name: string; reviewMonths: number; alsoWhenNeeded: boolean; responsible: string; version: number;
  lastReviewedOn: string | null; nextReviewOn: string | null; lastChange: string | null; active: boolean; updatedAt: string; status: DocumentStatus; files: number;
};
export type DocumentReview = { id: string; reviewedOn: string; version: number; change: string; approvedBy: string | null; recordedName: string; recordedAt: string };
export type DocumentDetail = { document: DocumentView; reviews: DocumentReview[]; files: FileView[] };

export const DOCUMENT_CATEGORY: Record<DocumentCategory, string> = { POLICY: "Policy", PROCEDURE: "Procedure", PLAN: "Plan", OTHER: "Other" };
export const DOCUMENT_STATUS: Record<DocumentStatus, [string, Tone]> = {
  NOT_REVIEWED: ["Not reviewed yet", "warn"], OVERDUE: ["Overdue", "bad"], DUE_SOON: ["Due within a month", "warn"], CURRENT: ["Done", "good"],
};

export function frequencyText(months: number, whenNeeded: boolean): string {
  const every = months === 12 ? "Annual" : months === 24 ? "Every two years" : months === 6 ? "Every six months" : `Every ${months} months`;
  return whenNeeded ? `${every} or whenever necessary` : every;
}

export type KpiRow = { kpi: string; months: (string | null)[]; total: string | null; percent: boolean };
export type KpiYear = { year: number; rows: KpiRow[] };

export type Contact = { id: string; service: boolean; role: string; person: string | null; phone: string; email: string | null; position: number; updatedName: string; updatedAt: string };

