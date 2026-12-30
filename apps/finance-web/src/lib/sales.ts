/** Shapes of the sales API (records are camelCase; plain map rows are snake_case) and how orders read on screen. */
import type { Tone } from "@pms/ui";

export type OrderStatus =
  | "DRAFT" | "SUBMITTED" | "RETURNED" | "APPROVED" | "CREDIT_HOLD" | "CONFIRMED" | "LOADING" | "DISPATCHED" | "DELIVERED"
  | "CLOSED" | "REJECTED" | "CANCELLED";

export type OrderView = {
  id: string; orderNo: string; customerId: string; customerName: string; customerCode: string; accountType: string;
  transportSource?: "OWN" | "COMPANY"; channel: "PORTAL" | "OFFICER"; status: OrderStatus; collection: "PICKUP" | "DELIVERY"; siteId: string | null; siteName: string | null;
  siteAddress: string | null; requestedDate: string; scheduledDate: string | null; loadingPoint: number | null; paymentMethod: string;
  priceFixedAt: string | null; priceValidUntil: string | null; net: string; tax: string; total: string; tonnes: string; trucks: number;
  notes: string | null; decisionNote: string | null; createdBy: string; createdName: string; submittedAt: string | null;
  decidedBy: string | null; decidedName: string | null; decidedAt: string | null; reservationId: string | null; creditReasons: string | null;
  creditMessage: string | null; proformaDocId: string | null; deliveredAt: string | null; officerId: string | null; officerName: string | null;
  version: number; createdAt: string; updatedAt: string; fullyPaidAt?: string | null; pickupDeadline?: string | null; pickupExpiredAt?: string | null;
  /** A retailer's order and its distributor's decision: PENDING (waiting), APPROVED or DECLINED. */
  reviewStatus?: "PENDING" | "APPROVED" | "DECLINED" | null; reviewRequestedAt?: string | null; reviewedName?: string | null;
  reviewedAt?: string | null; reviewNote?: string | null;
};

/** Retailers see prices only when their distributor shows them; the API then sends money as null. */
export const priced = (o: { total?: string | null } | null | undefined) => o?.total != null;

export type LineView = {
  id: string; lineNo: number; sku: string; description: string; quantity: string; uom: string; unitPrice: string; listPrice: string;
  net: string; taxCode: string; tax: string; tonnes: string; perTruck: string | null; kind: "PRODUCT" | "DELIVERY";
  /** One quantity per truck: bags, or a tanker's tonnes. */
  loads?: string[] | null;
};

export type SlipStatus = "ISSUED" | "WEIGHED_IN" | "LOADED" | "HELD" | "DISPATCHED" | "CANCELLED";
export type SlipView = {
  pickupAt?: string | null;
  id: string; slipNo: string; token: string; orderId: string; orderNo: string; truckSeq: number; sku: string; quantity: string; uom: string;
  tonnes: string; status: SlipStatus; truckId: string | null; vehicleReg: string | null; driverName: string | null; driverPhone: string | null;
  loadingPoint: number | null; tareKg: string | null; grossKg: string | null; netKg: string | null; bagsLoaded: string | null;
  weighbridgeTicket: string | null; holdReason: string | null; weighedInAt: string | null; loadedAt: string | null; dispatchedAt: string | null; leftAt?: string | null;
  receivedAt: string | null; invoiceId: string | null; invoiceNo: string | null; scheduledDate: string | null; customerName: string;
  /** When the gate let the truck in on this slip. */
  enteredAt?: string | null;
  /** A truck that broke down at the plant before loading gave this slip back for another truck. */
  brokeDownReg?: string | null; brokeDownAt?: string | null; breakdownReason?: string | null;
  /** The distributor's truck broke down on the road after it left with the cement. */
  roadBreakdownAt?: string | null; roadBreakdownNote?: string | null; roadBreakdownReg?: string | null;
  /** Which truckload of its product this slip carries (1, 2, …), the day it comes, and the end of its 48 hours (pay-first orders). */
  loadIndex?: number | null; collectOn?: string | null; collectBy?: string | null;
  /** The truck missed its 48 hours and was cancelled on its own. */
  expiredAt?: string | null;
  /** A Golden Cement truck delivering to the site: invoiced when the distributor confirms the delivery (or by itself later), not as it leaves. */
  companyTruck?: boolean; driverDeliveredAt?: string | null; driverReceivedBy?: string | null;
  deliveryConfirmedAt?: string | null; deliveryConfirmedBy?: string | null; deliveryAutoConfirmed?: boolean;
  /** A delivery order: where this truck goes (each truck can go to its own site). */
  siteId?: string | null; siteName?: string | null; siteAddress?: string | null;
};

export type EventView = { id: number; at: string; actorName: string | null; kind: string; fromStatus: string | null; toStatus: string | null; note: string | null };
export type Check = { key: string; level: "ok" | "warn" | "stop"; text: string };
export type ClaimView = {
  id: string; claimNo: string; orderId: string; orderNo: string; slipId: string | null; slipNo: string | null; kind: "SHORT" | "BROKEN" | "OTHER";
  quantity: string | null; description: string; status: "OPEN" | "ACCEPTED" | "REJECTED"; resolution: string | null; raisedName: string;
  decidedName: string | null; decidedAt: string | null; createdAt: string; customerName: string; photos: number;
};
export type NoticeView = { id: string; amount: string; method: string; reference: string; paidOn: string; status: string; raisedName: string; hasSlip: boolean; createdAt: string; receiptId: string | null; receiptNo: string | null; verifiedAmount: string | null; checkNote: string | null };
export type Actions = {
  edit: boolean; submit: boolean; approve: boolean; cancel: boolean; recheck: boolean; confirmReceipt: boolean; claim: boolean;
  assignTrucks: boolean; reschedule: boolean; payNotice: boolean; askOverride: boolean;
  /** The distributor's wallet has free money to pay toward this order waiting for payment. */
  payFromWallet: boolean;
};
export type OrderInvoice = { id: string; invoiceNo: string; kind: string; invoiceDate: string; dueDate: string; total: string; balance: string; status: string; documentId: string | null };
/** One thing changed on an approved order: what, as the sales manager approved it, and as it is now. */
export type OrderChange = { what: string; before: string; after: string };
/** An approved order changed afterwards: back with the sales manager, who sees each change against what they approved. */
export type Amendment = { at: string | null; by: string | null; changes: OrderChange[] };

export type OrderDetail = {
  paymentAmount?: string; order: OrderView; lines: LineView[]; slips: SlipView[]; events: EventView[]; checks: Check[]; invoices: OrderInvoice[];
  claims: ClaimView[]; notices: NoticeView[]; can: Actions; plannedTrucks?: PlannedTruck[]; amendment?: Amendment | null;
  /** On: each truck is marked loaded and dispatched at its weigh-out, and invoiced as the gate lets it out. Off: the gate does both. */
  weighbridgeDispatch?: boolean;
  /** Each truckload's collection day, and how many days after the first truck the last may come. */
  loadDays?: LoadDay[]; truckDaySpread?: number;
  /** A delivery order: each truck's site. */
  loadSites?: LoadSite[];
  /** Hours after the driver's report that an unconfirmed Golden Cement delivery is invoiced anyway. */
  deliveryAutoInvoiceHours?: number;
  /** What has been sold so far: a truck is invoiced as it leaves the gate (a Golden Cement one once delivered). */
  sold?: SoldSoFar;
};
/** `paid` is the cleared money set aside for the order (null on credit); `held` is what of it waits for trucks still to come. */
export type SoldSoFar = { trucks: number; trucksInvoiced: number; invoiced: string; total: string; paid?: string | null; held?: string | null; returned?: string | null };
export type QueueItem = {
  order: OrderView; lines: { sku: string; description: string; quantity: string; uom: string; kind: string; net: string }[];
  checks: Check[]; waitingMinutes: number; late: boolean; clear: boolean; ownOrder: boolean; amendment?: Amendment | null;
};
export type Decision = { order: OrderView; repriced: boolean; message: string | null };

export type CatalogItem = {
  sku: string; name: string; category: "CEMENT_BAGGED" | "CEMENT_BULK"; uom: string; kgPerUnit: string | null; unitPrice: string;
  taxCode: string; taxRate: string; perTruck: string; priceList: string | null;
  /** Whether there is cement free for new orders: a word, never a quantity. Null when the plant does not track the product. */
  stock: StockWord | null;
  /** The fewest bags on a truck, or the smallest tanker. */
  leastPerTruck?: string;
  /** Bulk: the tanker sizes to choose from, in tonnes. */
  loadSizes?: string[] | null;
};
export type StockWord = "AVAILABLE" | "LIMITED" | "MADE_TO_ORDER";
/**
 * A finished product in the store: what is there, what paid orders still have to collect (set aside), what is free, and
 * what orders not paid yet want (waiting for approval or for payment). Unpaid orders take nothing from the free stock.
 */
export type StockLine = {
  sku: string; name: string; uom: string; inStore: string; promised: string; free: string; waiting: string;
  awaitingApproval: string; awaitingPayment: string; reorderLevel: string | null; level: "OK" | "LOW" | "OUT";
};
export type PricedLine = { sku: string; description: string; quantity: string; uom: string; unitPrice: string; net: string; taxCode: string; tax: string; tonnes: string; perTruck: string | null; kind: string; loads?: string[] | null };
export type Priced = { lines: PricedLine[]; net: string; tax: string; total: string; tonnes: string; trucks: number };
export type Position = {
  customerId: string; accountType: string; limit: string; exposure: string; reserved: string; available: string; overdue: string;
  oldestOverdueDays: number; onHold: boolean; active: boolean;
  /** Why it is on hold: OVERDUE (automatic) stops credit only; MANUAL (placed by finance) stops every order. */
  holds?: string[];
};
/** A delivery order: where one truck goes. */
export type LoadSite = { sku: string; loadIndex: number; siteId: string; siteName?: string | null };

export type Site = { id: string; name: string; address: string; digital_address: string | null; zone: "A" | "B"; contact_phone: string | null };
export type Truck = { id: string; reg_no: string; kind: "FLATBED" | "TANKER"; capacity_t: string; driver_name: string | null; driver_phone: string | null; last_trip?: string | null };
export type Day = { date: string; booked: number; capacity: number; level: "open" | "busy" | "full" };
export type PlannedTruck = {sku:string;loadIndex:number;truckId:string;vehicleReg:string;driverName:string|null;driverPhone:string|null;kind:string;capacityT:string};
/** One truckload's collection day: {@code loadIndex} counts the product's trucks from 1. */
export type LoadDay = { sku: string; loadIndex: number; day: string };
export type OrderInput = {
  transportSource?: "OWN" | "COMPANY";
  customerId?: string | null; lines: { sku: string; quantity: number; loads?: number[] }[]; collection: "PICKUP" | "DELIVERY"; siteId?: string | null;
  requestedDate: string; paymentMethod?: string | null; notes?: string | null; submit?: boolean; plannedTrucks?: {sku:string;loadIndex:number;truckId:string}[];
  /** A day for each truck. Leave out to collect everything on {@code requestedDate}. */
  loadDays?: LoadDay[];
  /** A delivery order: a site for each truck. Leave out to send every truck to {@code siteId}. */
  loadSites?: LoadSite[];
};

export const STATUS_META: Record<OrderStatus, { label: string; tone: Tone; portal?: string }> = {
  DRAFT: { label: "Draft", tone: "neutral" },
  SUBMITTED: { label: "Waiting for approval", tone: "warn", portal: "With our sales manager" },
  RETURNED: { label: "Returned", tone: "violet", portal: "Needs your changes" },
  APPROVED: { label: "Approved", tone: "accent" },
  CREDIT_HOLD: { label: "Waiting for payment", tone: "bad", portal: "Payment needed" },
  CONFIRMED: { label: "Confirmed", tone: "good", portal: "Confirmed: loading soon" },
  LOADING: { label: "Loading", tone: "accent", portal: "Loading at the plant" },
  DISPATCHED: { label: "On the way", tone: "accent" },
  DELIVERED: { label: "Delivered", tone: "good" },
  CLOSED: { label: "Closed", tone: "neutral", portal: "Done" },
  REJECTED: { label: "Rejected", tone: "bad", portal: "Not accepted" },
  CANCELLED: { label: "Cancelled", tone: "neutral" },
};

/** Paid for in full, but held because Accounts put the account on hold: there is nothing more to pay. */
export function paidButHeld(o: { status: string; paymentMethod?: string | null; creditReasons?: string | null }) {
  if (o.status !== "CREDIT_HOLD" || !o.creditReasons || o.paymentMethod === "CREDIT") return false;
  const why = o.creditReasons.split(",");
  return why.includes("ON_HOLD") && !why.includes("PAYMENT_REQUIRED");
}

export const SLIP_META: Record<SlipStatus, { label: string; tone: Tone }> = {
  ISSUED: { label: "Booked", tone: "neutral" },
  WEIGHED_IN: { label: "On the weighbridge", tone: "accent" },
  LOADED: { label: "Loaded", tone: "accent" },
  HELD: { label: "Held: weight", tone: "bad" },
  DISPATCHED: { label: "Left the plant", tone: "good" },
  CANCELLED: { label: "Cancelled", tone: "neutral" },
};

/** The happy path, for the progress line on an order. */
export const STEPS: { status: OrderStatus[]; label: string }[] = [
  { status: ["SUBMITTED", "RETURNED"], label: "Sent" },
  { status: ["APPROVED", "CREDIT_HOLD"], label: "Approved" },
  { status: ["CONFIRMED"], label: "Confirmed" },
  { status: ["LOADING"], label: "Loading" },
  { status: ["DISPATCHED"], label: "On the way" },
  { status: ["DELIVERED", "CLOSED"], label: "Delivered" },
];
const ORDER: OrderStatus[] = ["DRAFT", "SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED"];
/** Index of the step an order has reached (−1 before sending; null when it left the path). */
export function stepOf(status: OrderStatus): number | null {
  if (status === "REJECTED" || status === "CANCELLED") return null;
  if (status === "DRAFT") return -1;
  const i = STEPS.findIndex((s) => s.status.includes(status));
  return i < 0 ? ORDER.indexOf(status) : i;
}

export const PAYMENT_LABEL: Record<string, string> = {
  CREDIT: "On account (credit)", WALLET: "Wallet", BANK_TRANSFER: "Bank transfer or deposit", MOMO: "Mobile money", CASH: "Cash at the cashier",
};
export const PAYMENT_BY_TYPE: Record<string, string[]> = {
  ACCOUNT: ["CREDIT", "WALLET", "BANK_TRANSFER", "MOMO"], PREPAID: ["WALLET", "BANK_TRANSFER", "MOMO"], CASH: ["BANK_TRANSFER", "MOMO", "CASH", "WALLET"],
};

export const EVENT_LABEL: Record<string, string> = {
  CREATED: "Order started", SUBMITTED: "Sent for approval", CHANGED: "Order changed", REPRICED: "Prices updated", APPROVED: "Approved",
  RETURNED: "Sent back for changes", REJECTED: "Not accepted", CREDIT_HOLD: "Waiting for payment or credit", CONFIRMED: "Confirmed: loading slips issued",
  OVERRIDE_REQUESTED: "Credit override asked of finance", RESCHEDULED: "Moved to another day", TRUCKS_ASSIGNED: "Trucks added", LOADING: "Loading started",
  SENT_FOR_LOADING: "Sent for loading", LOADING_STARTED: "Loading started: first truck in", MARKED_LOADED: "Marked as loaded",
  WEIGHED_IN: "Truck on the weighbridge", LOADED: "Truck loaded", LOAD_RECOUNTED: "Bag count corrected", LOAD_UNDONE: "Loading undone", TRUCK_HELD: "Truck held at the weighbridge", TRUCK_RELEASED: "Held truck released",
  TRUCK_REWEIGH: "Truck sent back to reload", TRUCK_DISPATCHED: "Truck weighed out", TRUCK_LEFT: "Truck left the plant", DISPATCHED: "All trucks dispatched", DELIVERED: "Delivered",
  CLOSED: "Closed: delivered and paid", CANCELLED: "Cancelled", INVOICED: "Invoiced", CLAIM_RAISED: "Problem reported", CLAIM_ACCEPTED: "Claim accepted",
  CLAIM_REJECTED: "Claim not accepted", PAYMENT_NOTICE: "Payment reported", PAYMENT_CONFIRMED: "Accounts found the payment",
  PAYMENT_NOT_FOUND: "Accounts could not find the payment", WALLET_PAYMENT: "Paid from the wallet",
  SENT_FOR_REVIEW: "Sent to the distributor for approval", REVIEW_APPROVED: "Approved by the distributor", REVIEW_DECLINED: "Declined by the distributor",
  PICKUP_DEADLINE_SET: "Paid in full: 48 hours to collect", TRUCK_BROKE_DOWN: "Truck broke down at the plant",
  PICKUP_DEADLINE_EXTENDED: "More time to collect", ROAD_BREAKDOWN: "Truck broke down on the road",
};

/** The order was cancelled by its 48-hour collection deadline, not by a person. */
export const collectionExpired = (e: Pick<EventView, "kind" | "note">) => e.kind === "CANCELLED" && /collection deadline expired/i.test(e.note ?? "");

/** An order event's title in plain words; an order cancelled by the collection deadline says so. */
export function eventTitle(e: Pick<EventView, "kind" | "note">): string {
  if (collectionExpired(e)) return "Cancelled: not collected in time";
  return EVENT_LABEL[e.kind] ?? e.kind.replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase());
}
/** The note worth showing under an event's title: none where the title already says it all. */
export function eventNote(e: Pick<EventView, "kind" | "note">): string | null {
  return e.kind === "PICKUP_DEADLINE_SET" ? null : e.note;
}

export type Change = { what: string; before: string; after: string };
/**
 * An order-changed note ("Why. What: before → after; …") as its lead sentence and its changes, so they can be laid out as
 * a list; null when the note doesn't read that way, and it is shown as written.
 */
export function changeNote(note: string | null | undefined): { lead: string; changes: Change[] } | null {
  if (!note || !note.includes(" → ")) return null;
  const m = note.match(/^([^→]*?\.)\s+(.*)$/s);
  const lead = m ? m[1] : "";
  const parts = (m ? m[2] : note).split("; ");
  const changes: Change[] = [];
  for (const [i, part] of parts.entries()) {
    const arrow = part.indexOf(" → "), colon = part.indexOf(": ");
    if (arrow < 0 || colon < 0 || colon > arrow) {
      if (i === parts.length - 1 && part.endsWith("…") && changes.length) break; // cut short when stored
      return null;
    }
    changes.push({ what: part.slice(0, colon), before: part.slice(colon + 2, arrow), after: part.slice(arrow + 3) });
  }
  return changes.length ? { lead, changes } : null;
}

export const CHECK_LABEL: Record<string, string> = {
  cover: "Money", overdue: "Overdue", account: "Account", hold: "Credit hold", size: "Order size", capacity: "Plant capacity", date: "Date", price: "Prices",
};

/** "1,200 bags" or "35 t". */
export function qty(quantity: string | number, uom: string): string {
  const n = Number(quantity);
  const s = n.toLocaleString("en-GH", { maximumFractionDigits: 3 });
  if (uom === "BAG") return `${s} ${n === 1 ? "bag" : "bags"}`;
  if (uom === "TONNE") return `${s} t`;
  return `${s} ${uom.toLowerCase()}`;
}

/** "Cement CEM II/B-L 32.5R, 50 kg bag" → "CEM II/B-L 32.5R": the grade is what tells loads apart. */
export function shortProduct(name: string): string {
  return name.replace(/^Cement\s+/i, "").replace(/,\s*\d+\s*kg bag$/i, "").trim() || name;
}

export function truckCount(n: number): string {
  return `${n} ${n === 1 ? "truck" : "trucks"}`;
}

/** "3 h 10 min" from minutes. */
export function waited(minutes: number): string {
  if (minutes < 60) return `${minutes} min`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  if (h < 24) return m ? `${h} h ${m} min` : `${h} h`;
  const d = Math.floor(h / 24);
  return `${d} d ${h % 24} h`;
}

/** Monday 30 November, in Accra. */
export function longDay(d: string | null | undefined): string {
  if (!d) return "—";
  return new Date(`${d}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", timeZone: "Africa/Accra" });
}
/** A calendar day as "YYYY-MM-DD", whether the API sent "2026-12-04", a full timestamp or epoch milliseconds. */
export function dayOf(d: string | number | null | undefined): string | null {
  if (d === null || d === undefined || d === "") return null;
  const day = typeof d === "number" ? new Date(d).toISOString().slice(0, 10) : String(d).slice(0, 10);
  return /^\d{4}-\d{2}-\d{2}$/.test(day) ? day : null;
}

export function shortDay(d: string | number | null | undefined): string {
  const day = dayOf(d);
  if (!day) return "—";
  return new Date(`${day}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "Africa/Accra" });
}

/** The distributor's wallet: money paid in that no invoice has used, part of it held for approved orders. */
export type WalletSummary = {
  balance: string; held: string; available: string; checking: string; checkingCount: number;
  paidInThisMonth: string; spentThisMonth: string; accountType: string;
};
export type WalletHold = {
  id: string; amount: string; remaining: string; expiresAt: string; createdAt: string;
  orderId: string | null; orderNo: string | null; status: string | null; total: string | null; tonnes: string | null; pickupDeadline: string | null; createdName: string | null;
  /** When and by whom the order's wallet payment was confirmed with 2FA. */
  verifiedAt?: string | null; verifiedBy?: string | null;
};
export type WalletWaiting = {
  id: string; orderNo: string; status: string; paymentMethod: string; total: string; tonnes: string; createdName: string | null; createdAt: string;
  scheduledDate: string | null; creditMessage: string | null; due: string; onCredit: boolean; walletPays: string; walletCovers: boolean;
  transportSource?: "OWN" | "COMPANY";
};
export type WalletMove = {
  id: string; at: string; amount: string; balance: string | null; kind: "PAID_IN" | "SPENT" | "REVERSED" | "FREED" | "IN" | "OUT";
  title: string; detail?: string | null; reference?: string | null; method?: string | null; orderNo?: string | null; orderId?: string | null; invoiceId?: string | null;
  verifiedAt?: string | null; verifiedBy?: string | null;
};
/** Money a distributor sent to top up the wallet: being checked (NEW), in the wallet (CONFIRMED), not found, or reversed. */
export type WalletTopUp = {
  id: string; amount: string; method: string; reference: string; paidOn: string | null; createdAt: string; raisedName: string | null;
  checkNote: string | null; checkedAt: string | null; verifiedAmount: string | null; receiptNo: string | null;
  status: "NEW" | "CONFIRMED" | "NOT_FOUND" | "REVERSED"; hasSlip: boolean; files?: { id: string; filename: string; contentType: string }[];
};
/** Where distributors pay Golden Cement, as finance set it in Settings; blank when not set. */
export type WalletPayTo = { bank: string; momo: string };
export type Wallet = WalletSummary & { holds: WalletHold[]; waiting: WalletWaiting[]; history: WalletMove[]; topUps: WalletTopUp[]; payTo?: WalletPayTo | null };
