// Corporate affairs and compliance types, plain labels and small helpers shared by the CA&C screens.
import type { Tone } from "@pms/ui";

export const CAC = "/api/v1/compliance";

type Label = [string, Tone];

export type PillarKey = string;
export type TriggerKind = "ALERT" | "PLAN" | "REQUEST" | "ISSUE";
export type RequestStatus = "AWAITING_APPROVAL" | "RETURNED" | "IN_PROGRESS" | "EVIDENCE_NEEDED" | "COMPLETED" | "CANCELLED";
export type EvidenceKind = "MINUTES" | "PHOTO" | "RECEIPT" | "LETTER" | "REPORT" | "OTHER";
export type LicenceState = "VALID" | "DUE" | "EXPIRED" | "NO_DATE";
export type TrailStep = "SUBMITTED" | "CHANGED" | "RETURNED" | "RESUBMITTED" | "APPROVED" | "ACTION_DONE" | "EVIDENCE_FILED" | "COMPLETED" | "CANCELLED";

export type Pillar = {
  pillar: PillarKey; label: string; description: string | null; weightPct: number; approverId: string | null; approverName: string | null; active: boolean;
  open: number; completed: number; progressPct: number;
};

export type PillarInput = { label: string; description?: string; weightPct: number; approverId?: string };
export type Person = { id: string; name: string };

export type Summary = { awaitingMe: number; backToMe: number; attention: number };

export type RequestView = {
  id: string; requestNo: string; pillar: PillarKey; pillarLabel: string; trigger: TriggerKind; title: string; details: string | null; ownerId: string; ownerName: string;
  approverId: string | null; approverName: string | null; dueOn: string; doneOn: string | null; status: RequestStatus; overdue: boolean; licenceId: string | null; licenceName: string | null;
  returnReason: string | null; approvedAt: string | null; approvalNote: string | null; actionNote: string | null; actionAt: string | null; completedAt: string | null;
  completedName: string | null; cancelReason: string | null; createdBy: string; createdName: string; createdAt: string; evidence: number;
};

export type Evidence = { id: string; kind: EvidenceKind; fileName: string; contentType: string; sizeBytes: number; uploadedName: string | null; uploadedAt: string };
export type TrailEvent = { step: TrailStep; note: string | null; actorName: string | null; at: string };
export type RequestDetail = { request: RequestView; events: TrailEvent[]; evidence: Evidence[] };

export type LicenceView = {
  id: string; name: string; authority: string; law: string | null; referenceNo: string | null; issuedOn: string | null; expiresOn: string | null;
  renewDaysBefore: number; ownerName: string | null; note: string | null; active: boolean; state: LicenceState; daysLeft: number | null;
  openRequestId: string | null; openRequestNo: string | null; updatedName: string | null; updatedAt: string | null; files: number; legal: number; renewals: number;
  department: string | null; typeId: string | null; about: string | null; supporting: string | null;
};

export type LicenceFile = { id: string; kind: "EVIDENCE" | "LEGAL"; fileName: string; contentType: string; sizeBytes: number; uploadedName: string; uploadedAt: string };
export type LicenceType = { id: string; department: string; name: string; authority: string; purpose: string | null; supporting: string | null; law: string | null };
export type LicenceTerm = {
  id: string; referenceNo: string | null; issuedOn: string | null; expiresOn: string | null; renewedAt: string; renewedName: string; note: string | null; files: LicenceFile[];
};
export type LicenceDetail = { licence: LicenceView; files: LicenceFile[]; terms: LicenceTerm[] };
export type LicenceHistoryRow = {
  licenceId: string; name: string; department: string | null; authority: string; referenceNo: string | null; issuedOn: string | null; expiresOn: string | null;
  kind: "RENEWED" | "RETIRED"; at: string; byName: string | null; note: string | null;
};
export type RenewInput = { referenceNo?: string; issuedOn?: string; expiresOn: string; note?: string };

export const CAC_DEPARTMENTS = ["HSE", "QUALITY", "PRODUCTION", "LOGISTICS", "HR", "FINANCE", "IT", "CORPORATE", "INSURANCE"] as const;
export const CAC_DEPARTMENT: Record<string, string> = {
  HSE: "Health, Safety and Environment", QUALITY: "Quality Control and Laboratory", PRODUCTION: "Production, Engineering and Maintenance",
  LOGISTICS: "Logistics and Procurement", HR: "Human Resources", FINANCE: "Finance", IT: "Information Technology",
  CORPORATE: "Corporate Affairs and Compliance", INSURANCE: "Insurance policies and coverage",
};

export const MOST_LICENCE_FILES = 10;

export type LicenceInput = {
  name: string; authority: string; law?: string; referenceNo?: string; issuedOn?: string; expiresOn?: string; renewDaysBefore?: number; ownerName?: string; note?: string;
  department: string; typeId?: string; about?: string;
};

export type Overview = {
  cycle: string; cycleStart: string; cycleEnd: string; cycles: string[]; overallPct: number; weightsPct: number; stepPct: number;
  counts: { open: number; awaiting_me: number; overdue: number; evidence_needed: number };
  pillars: Pillar[]; items: RequestView[]; licencesDue: LicenceView[];
};

export type Options = {
  pillars: Pillar[]; triggers: TriggerKind[]; departments: string[]; evidenceKinds: EvidenceKind[]; stepPct: number; owners: Person[]; approvers: Person[];
};

export type RequestInput = {
  pillar: PillarKey; trigger?: TriggerKind; title: string; details: string; ownerId?: string; approverId?: string; dueOn?: string; licenceId?: string; doneOn?: string;
};

export const TRIGGER: Record<TriggerKind, string> = { ALERT: "Alert", PLAN: "Plan", REQUEST: "Request", ISSUE: "Issue" };

export const STATUS: Record<RequestStatus, Label> = {
  AWAITING_APPROVAL: ["Awaiting approval", "warn"], RETURNED: ["Returned", "bad"], IN_PROGRESS: ["In progress", "accent"],
  EVIDENCE_NEEDED: ["Evidence needed", "violet"], COMPLETED: ["Completed", "good"], CANCELLED: ["Cancelled", "neutral"],
};

export const STEP: Record<TrailStep, string> = {
  SUBMITTED: "Logged", CHANGED: "Changed", RETURNED: "Returned", RESUBMITTED: "Sent again", APPROVED: "Signed", ACTION_DONE: "Action done",
  EVIDENCE_FILED: "Evidence filed", COMPLETED: "Completed", CANCELLED: "Cancelled",
};

export const EVIDENCE_KIND: Record<EvidenceKind, string> = {
  MINUTES: "Minutes", PHOTO: "Photo", RECEIPT: "Receipt", LETTER: "Letter", REPORT: "Report", OTHER: "Other",
};

export const LICENCE_STATE: Record<LicenceState, Label> = {
  VALID: ["Valid", "good"], DUE: ["Due for renewal", "warn"], EXPIRED: ["Expired", "bad"], NO_DATE: ["No date set", "neutral"],
};

export const WORKFLOW: [string, string][] = [
  ["Trigger", "An alert, plan, request or issue starts the work."],
  ["Form or log", "A digital entry with an owner and a deadline."],
  ["Approval", "The pillar approver signs it, or returns it to the form."],
  ["Action", "The owner carries out the task."],
  ["Evidence filed", "Minutes, photos and receipts are kept with the request."],
  ["KPI dashboard", "Each completed action adds to the pillar's progress."],
];

export const OPEN_STATUSES: RequestStatus[] = ["AWAITING_APPROVAL", "RETURNED", "IN_PROGRESS", "EVIDENCE_NEEDED"];

export const MOST_EVIDENCE = 10;

export function isOpen(status: RequestStatus): boolean {
  return OPEN_STATUSES.includes(status);
}

export function cycleLabel(cycle: string | null | undefined): string {
  const m = /^(\d{4})-Q([1-4])$/.exec(cycle ?? "");
  return m ? `Q${m[2]} ${m[1]}` : cycle ?? "";
}

export function statusLabel(r: Pick<RequestView, "status" | "overdue">): Label {
  return r.overdue && isOpen(r.status) ? ["Overdue", "bad"] : STATUS[r.status];
}

export function progressText(p: Pick<Pillar, "progressPct" | "weightPct">): string {
  return `${p.progressPct}% of ${p.weightPct}%`;
}

export function barPercent(p: Pick<Pillar, "progressPct" | "weightPct">): number {
  return p.weightPct > 0 ? Math.max(0, Math.min(100, Math.round((p.progressPct / p.weightPct) * 100))) : 0;
}

export function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? "" : "s"}`;
}

export function daysText(l: Pick<LicenceView, "state" | "daysLeft">): string {
  if (l.daysLeft === null || l.state === "NO_DATE") return "";
  if (l.daysLeft < 0) return `Expired ${plural(-l.daysLeft, "day")} ago`;
  if (l.daysLeft === 0) return "Expires today";
  return `${plural(l.daysLeft, "day")} left`;
}

export function renewalDue(expiresOn: string | null | undefined, today: string, fallbackDays = 14): string {
  if (expiresOn && expiresOn > today) return expiresOn;
  const d = new Date(`${today}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + fallbackDays);
  return d.toISOString().slice(0, 10);
}
