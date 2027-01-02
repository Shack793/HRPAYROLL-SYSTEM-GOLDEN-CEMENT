/** Letters in and out: the shapes the correspondence API returns, the words shown on screen, and the workflow checks. */

export const CORR = "/api/v1/correspondence";

type Tone = "neutral" | "accent" | "good" | "warn" | "bad" | "violet";

export type Direction = "IN" | "OUT";

export type LetterView = {
  id: string; referenceNo: string; direction: Direction; subject: string; category: string; priority: string; status: string;
  correspondent: string; correspondentRef: string | null; recipientOrganisation: string | null; recipientAddress: string | null;
  attention: string | null; letterDate: string; receivedOn: string | null; dueOn: string | null;
  signatory: string | null; body: string | null; notes: string | null; createdBy: string | null; createdName: string | null;
  createdAt: string; updatedAt: string; version: number;
  submittedToGmBy: string | null; submittedToGmByName: string | null; submittedToGmAt: string | null;
  minutedBy: string | null; minutedByName: string | null; minutedAt: string | null; minuteNote: string | null;
  returnedBy: string | null; returnedByName: string | null; returnedAt: string | null; returnReason: string | null;
  submittedApprovalBy: string | null; submittedApprovalByName: string | null; submittedApprovalAt: string | null;
  approvedBy: string | null; approvedByName: string | null; approvedAt: string | null; approvalNote: string | null;
  dispatchedBy: string | null; dispatchedByName: string | null; dispatchedAt: string | null; dispatchNote: string | null;
  closedBy: string | null; closedByName: string | null; closedAt: string | null; closeNote: string | null;
  routeCount: number; openRouteCount: number;
};

export type RouteView = {
  id: string; letterId: string; kind: string; staffId: string; staffName: string; actionRequired: string; instructions: string | null;
  dueOn: string | null; status: string; assignedBy: string | null; assignedName: string | null; assignedAt: string;
  startedAt: string | null; submittedAt: string | null; completedBy: string | null; completedName: string | null;
  completedAt: string | null; completionNote: string | null; overdue: boolean;
};

export type EntryView = { id: string; routeId: string | null; kind: string; body: string; actorId: string | null; actorName: string | null; at: string };
export type EventView = { id: string; step: string; note: string | null; actorId: string | null; actorName: string | null; at: string };
export type CorrFileView = {
  id: string; letterId: string; routeId: string | null; kind: string; fileName: string; contentType: string; sizeBytes: number;
  uploadedName: string | null; uploadedAt: string;
};
export type Detail = {
  letter: LetterView; routes: RouteView[]; entries: EntryView[]; events: EventView[]; files: CorrFileView[];
  canManage: boolean; canMinute: boolean; canAct: boolean; myRouteIds: string[];
};
export type InboxItem = { route: RouteView; letter: LetterView };
export type PersonView = { id: string; name: string; email: string | null };
export type Options = {
  categories: string[]; priorities: string[]; actionRequired: string[]; routeKinds: string[];
  outgoingRequiresApproval: boolean;
};
export type LetterInput = {
  subject: string; category: string; priority: string; correspondent: string; correspondentRef?: string | null;
  recipientOrganisation?: string | null; recipientAddress?: string | null; attention?: string | null;
  letterDate: string; receivedOn?: string | null; dueOn?: string | null; signatory?: string | null; body?: string | null;
  notes?: string | null;
};
export type RouteInput = {
  staffId: string; kind: string; actionRequired: string; instructions?: string | null; dueOn?: string | null;
};

export type IncomingSummary = {
  total: number; received: number; pendingGmReview: number; returnedToSecretary: number; minuted: number;
  forwardedForAction: number; forwardedForInformation: number; underReview: number; responseSubmitted: number;
  actionCompleted: number; closed: number;
};
export type OutgoingSummary = {
  total: number; draft: number; pendingApproval: number; returned: number; approved: number; dispatched: number; closed: number;
};
export type CategoryRow = { category: string; incoming: number; outgoing: number; total: number };
export type StaffRow = {
  staffId: string; staffName: string; assigned: number; pending: number; underReview: number; responseSubmitted: number;
  completed: number; overdue: number;
};
export type Summary = {
  from: string; to: string; incoming: IncomingSummary; outgoing: OutgoingSummary; overdueLetters: number; overdueRoutes: number;
  avgMinuteDays: number | null; avgResponseDays: number | null; byCategory: CategoryRow[]; byStaff: StaffRow[];
};
export type Counts = { inbox: number; toSubmit: number; pendingReview: number; pendingApproval: number; total: number; today: number };

export const STATUS: Record<string, [label: string, tone: Tone]> = {
  RECEIVED: ["Received", "warn"],
  PENDING_GM_REVIEW: ["Pending GM review", "warn"],
  RETURNED_TO_SECRETARY: ["Returned to secretary", "bad"],
  MINUTED: ["Minuted", "accent"],
  FORWARDED_FOR_ACTION: ["Forwarded for action", "accent"],
  FORWARDED_FOR_INFORMATION: ["Forwarded for information", "violet"],
  UNDER_REVIEW: ["Under review", "accent"],
  RESPONSE_SUBMITTED: ["Response submitted", "violet"],
  ACTION_COMPLETED: ["Action completed", "good"],
  CLOSED: ["Closed", "neutral"],
  DRAFT: ["Draft", "neutral"],
  PENDING_APPROVAL: ["Pending approval", "warn"],
  RETURNED: ["Returned", "bad"],
  APPROVED: ["Approved", "good"],
  DISPATCHED: ["Dispatched", "accent"],
};

export const STATUSES_IN = ["RECEIVED", "PENDING_GM_REVIEW", "RETURNED_TO_SECRETARY", "MINUTED", "FORWARDED_FOR_ACTION", "FORWARDED_FOR_INFORMATION", "UNDER_REVIEW", "RESPONSE_SUBMITTED", "ACTION_COMPLETED", "CLOSED"];
export const STATUSES_OUT = ["DRAFT", "PENDING_APPROVAL", "RETURNED", "APPROVED", "DISPATCHED", "CLOSED"];

export const PRIORITY: Record<string, [label: string, tone: Tone]> = {
  NORMAL: ["Normal", "neutral"],
  URGENT: ["Urgent", "warn"],
  CONFIDENTIAL: ["Confidential", "bad"],
};

export const ROUTE_STATUS: Record<string, [label: string, tone: Tone]> = {
  PENDING: ["Pending", "warn"],
  UNDER_REVIEW: ["Under review", "accent"],
  RESPONSE_SUBMITTED: ["Response submitted", "violet"],
  ACTION_COMPLETED: ["Completed", "good"],
};

export const ACTION_REQUIRED: Record<string, [label: string, tone: Tone]> = {
  FOR_ACTION: ["Action required", "warn"],
  FOR_INFORMATION: ["For information", "neutral"],
  REVIEW: ["Review", "accent"],
  FOLLOW_UP: ["Follow up", "neutral"],
};

export const ROUTE_KIND: Record<string, [label: string, tone: Tone]> = {
  PRIMARY: ["Primary recipient", "accent"],
  CC: ["Copy (CC)", "neutral"],
};

export const STEP: Record<string, string> = {
  CREATED: "Created", VIEWED: "Viewed", UPDATED: "Details changed", SUBMITTED_TO_GM: "Sent to the general manager", MINUTED: "Minuted",
  RETURNED_TO_SECRETARY: "Returned to secretary", REVIEW_STARTED: "Review started", COMMENTED: "Comment added",
  RESPONSE_SUBMITTED: "Response submitted", ACTION_COMPLETED: "Action completed", CLOSED: "Closed",
  SUBMITTED_FOR_APPROVAL: "Sent for approval", APPROVED: "Approved", RETURNED: "Returned", DISPATCHED: "Dispatched",
  OVERDUE_REMINDED: "Overdue reminder sent", FILE_ATTACHED: "File attached",
};

export const ENTRY_KIND: Record<string, string> = { MINUTE: "Minute", RESPONSE: "Response", COMMENT: "Comment", COMPLETION: "Completion", INSTRUCTION: "Instruction", CLOSE: "Closed", APPROVAL: "Approval", APPROVAL_RETURN: "Returned for changes", DISPATCH: "Dispatch" };
export const FILE_KIND: Record<string, string> = { SCAN: "Scanned letter", ATTACHMENT: "Attachment", MINUTE: "Minute note", RESPONSE: "Response" };

export const canEdit = (l: LetterView) => l.direction === "IN" ? ["RECEIVED", "RETURNED_TO_SECRETARY"].includes(l.status) : ["DRAFT", "RETURNED"].includes(l.status);
export const canSubmitGm = (l: LetterView) => l.direction === "IN" && ["RECEIVED", "RETURNED_TO_SECRETARY"].includes(l.status);
export const canSubmitApproval = (l: LetterView) => l.direction === "OUT" && ["DRAFT", "RETURNED"].includes(l.status);
export const canDispatch = (l: LetterView) => l.direction === "OUT" && l.status === "APPROVED";
export const canClose = (l: LetterView) => l.direction === "IN"
  ? ["MINUTED", "FORWARDED_FOR_ACTION", "FORWARDED_FOR_INFORMATION", "UNDER_REVIEW", "RESPONSE_SUBMITTED", "ACTION_COMPLETED"].includes(l.status)
  : l.status === "DISPATCHED";
export const canMinute = (l: LetterView) => l.direction === "IN" && l.status === "PENDING_GM_REVIEW";
export const canReturnToSecretary = (l: LetterView) => l.direction === "IN" && l.status === "PENDING_GM_REVIEW";
export const canApprove = (l: LetterView) => l.direction === "OUT" && l.status === "PENDING_APPROVAL";
export const canReturnOutgoing = (l: LetterView) => l.direction === "OUT" && l.status === "PENDING_APPROVAL";
