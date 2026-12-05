/** Shapes of the sales API (records are camelCase; plain map rows are snake_case) and how orders read on screen. */
import type { Tone } from "@pms/ui";

export type OrderStatus =
  | "DRAFT" | "SUBMITTED" | "RETURNED" | "APPROVED" | "CREDIT_HOLD" | "CONFIRMED" | "LOADING" | "DISPATCHED" | "DELIVERED"
  | "CLOSED" | "REJECTED" | "CANCELLED";

export type OrderView = {
  id: string; orderNo: string; customerId: string; customerName: string; customerCode: string; accountType: string;
  channel: "PORTAL" | "OFFICER"; status: OrderStatus; collection: "PICKUP" | "DELIVERY"; siteId: string | null; siteName: string | null;
  siteAddress: string | null; requestedDate: string; scheduledDate: string | null; loadingPoint: number | null; paymentMethod: string;
  priceFixedAt: string | null; priceValidUntil: string | null; net: string; tax: string; total: string; tonnes: string; trucks: number;
  notes: string | null; decisionNote: string | null; createdBy: string; createdName: string; submittedAt: string | null;
  decidedBy: string | null; decidedName: string | null; decidedAt: string | null; reservationId: string | null; creditReasons: string | null;
  creditMessage: string | null; proformaDocId: string | null; deliveredAt: string | null; officerId: string | null; officerName: string | null;
  version: number; createdAt: string; updatedAt: string; fullyPaidAt?: string | null; pickupDeadline?: string | null; pickupExpiredAt?: string | null;
};

export type LineView = {
  id: string; lineNo: number; sku: string; description: string; quantity: string; uom: string; unitPrice: string; listPrice: string;
  net: string; taxCode: string; tax: string; tonnes: string; perTruck: string | null; kind: "PRODUCT" | "DELIVERY";
};

export type SlipStatus = "ISSUED" | "WEIGHED_IN" | "LOADED" | "HELD" | "DISPATCHED" | "CANCELLED";
export type SlipView = {
  pickupAt?: string | null;
  id: string; slipNo: string; token: string; orderId: string; orderNo: string; truckSeq: number; sku: string; quantity: string; uom: string;
  tonnes: string; status: SlipStatus; truckId: string | null; vehicleReg: string | null; driverName: string | null; driverPhone: string | null;
  loadingPoint: number | null; tareKg: string | null; grossKg: string | null; netKg: string | null; bagsLoaded: string | null;
  weighbridgeTicket: string | null; holdReason: string | null; weighedInAt: string | null; loadedAt: string | null; dispatchedAt: string | null;
  receivedAt: string | null; invoiceId: string | null; invoiceNo: string | null; scheduledDate: string | null; customerName: string;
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
  /** Sales staff release a confirmed order to the plant. */
  sendForLoading: boolean;
  /** Sales staff record the trucks loaded: they leave, are billed, and the distributor confirms receipt. */
  markLoaded: boolean;
};
export type OrderInvoice = { id: string; invoiceNo: string; kind: string; invoiceDate: string; dueDate: string; total: string; balance: string; status: string };
export type OrderDetail = {
  order: OrderView; lines: LineView[]; slips: SlipView[]; events: EventView[]; checks: Check[]; invoices: OrderInvoice[];
  claims: ClaimView[]; notices: NoticeView[]; can: Actions; plannedTrucks?: PlannedTruck[];
  /** On: loading is automatic; each truck is marked loaded, dispatched and billed at its weigh-out. Off: sales marks orders loaded. */
  weighbridgeDispatch?: boolean;
};
export type QueueItem = {
  order: OrderView; lines: { sku: string; description: string; quantity: string; uom: string; kind: string; net: string }[];
  checks: Check[]; waitingMinutes: number; late: boolean; clear: boolean; ownOrder: boolean;
};
export type Decision = { order: OrderView; repriced: boolean; message: string | null };

export type CatalogItem = {
  sku: string; name: string; category: "CEMENT_BAGGED" | "CEMENT_BULK"; uom: string; kgPerUnit: string | null; unitPrice: string;
  taxCode: string; taxRate: string; perTruck: string; priceList: string | null;
  /** Null when the store doesn't track the product. Staff also get the free quantity and what production in progress is
   * still making; distributors only the level. */
  stock?: StockLevel | null; freeQuantity?: string | null; freeTonnes?: string | null; inProduction?: string | null; inProductionTonnes?: string | null;
};
export type StockLevel = "IN_STOCK" | "LIMITED" | "IN_PRODUCTION" | "OUT";
/**
 * Finished cement per product: in the store, held by approved orders, free to promise (free is below zero when oversold), what
 * production in progress is still making (the earliest planned for nextDue) and production planned but not started.
 */
export type StockPosition = {
  sku: string; name: string; uom: string; kgPerUnit: string | null; onHand: string; held: string; free: string;
  onHandTonnes: string; heldTonnes: string; freeTonnes: string; reorderLevel: string | null; level: StockLevel;
  inProduction: string; inProductionTonnes: string; nextDue: string | null; planned: string; plannedTonnes: string;
};
/** A production order still to deliver: in progress counts toward stock from its planned day; planned isn't counted. */
export type ProductionRun = { id: string; prodNo: string; status: "IN_PROGRESS" | "PLANNED"; plannedFor: string; remaining: string; remainingTonnes: string };
export type StockHold = { orderId: string; orderNo: string; customerName: string; status: string; scheduledDate: string | null; quantity: string; tonnes: string };
export const STOCK_LEVEL: Record<StockLevel, { label: string; tone: string }> = {
  IN_STOCK: { label: "In stock", tone: "text-emerald-700 bg-emerald-50 border-emerald-200" },
  LIMITED: { label: "Limited stock", tone: "text-amber-800 bg-amber-50 border-amber-200" },
  IN_PRODUCTION: { label: "Being produced", tone: "text-sky-800 bg-sky-50 border-sky-200" },
  OUT: { label: "Out of stock", tone: "text-red-700 bg-red-50 border-red-200" },
};
export type PricedLine = { sku: string; description: string; quantity: string; uom: string; unitPrice: string; net: string; taxCode: string; tax: string; tonnes: string; perTruck: string | null; kind: string };
export type Priced = { lines: PricedLine[]; net: string; tax: string; total: string; tonnes: string; trucks: number };
export type Position = {
  customerId: string; accountType: string; limit: string; exposure: string; reserved: string; available: string; overdue: string;
  oldestOverdueDays: number; onHold: boolean; active: boolean;
};
export type Site = { id: string; name: string; address: string; digital_address: string | null; zone: "A" | "B"; contact_phone: string | null };
export type Truck = { id: string; reg_no: string; kind: "FLATBED" | "TANKER"; capacity_t: string; driver_name: string | null; driver_phone: string | null; last_trip?: string | null };
export type Day = { date: string; booked: number; capacity: number; level: "open" | "busy" | "full" };
export type PlannedTruck = {sku:string;loadIndex:number;truckId:string;vehicleReg:string;driverName:string|null;driverPhone:string|null;kind:string;capacityT:string};
export type OrderInput = {
  customerId?: string | null; lines: { sku: string; quantity: number }[]; collection: "PICKUP" | "DELIVERY"; siteId?: string | null;
  requestedDate: string; paymentMethod?: string | null; notes?: string | null; submit?: boolean; plannedTrucks?: {sku:string;loadIndex:number;truckId:string}[];
};

export const STATUS_META: Record<OrderStatus, { label: string; tone: Tone; portal?: string }> = {
  DRAFT: { label: "Draft", tone: "neutral" },
  SUBMITTED: { label: "Waiting for approval", tone: "warn", portal: "With our sales manager" },
  RETURNED: { label: "Returned", tone: "violet", portal: "Needs your changes" },
  APPROVED: { label: "Approved", tone: "accent" },
  CREDIT_HOLD: { label: "Waiting for payment", tone: "bad", portal: "Payment needed" },
  CONFIRMED: { label: "Confirmed", tone: "good", portal: "Confirmed: loading soon" },
  LOADING: { label: "Sent for loading", tone: "accent", portal: "Loading at the plant" },
  DISPATCHED: { label: "On the way", tone: "accent" },
  DELIVERED: { label: "Delivered", tone: "good" },
  CLOSED: { label: "Closed", tone: "neutral", portal: "Done" },
  REJECTED: { label: "Rejected", tone: "bad", portal: "Not accepted" },
  CANCELLED: { label: "Cancelled", tone: "neutral" },
};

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
  { status: ["LOADING"], label: "Sent for loading" },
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
  CREDIT: "On account (credit)", WALLET: "Prepaid balance", BANK_TRANSFER: "Bank transfer or deposit", MOMO: "Mobile money", CASH: "Cash at the cashier",
};
export const PAYMENT_BY_TYPE: Record<string, string[]> = {
  ACCOUNT: ["CREDIT", "BANK_TRANSFER", "MOMO"], PREPAID: ["WALLET", "BANK_TRANSFER", "MOMO"], CASH: ["BANK_TRANSFER", "MOMO", "CASH"],
};

export const EVENT_LABEL: Record<string, string> = {
  CREATED: "Order started", SUBMITTED: "Sent for approval", CHANGED: "Order changed", REPRICED: "Prices updated", APPROVED: "Approved",
  RETURNED: "Sent back for changes", REJECTED: "Not accepted", CREDIT_HOLD: "Waiting for payment or credit", CONFIRMED: "Confirmed: loading slips issued",
  OVERRIDE_REQUESTED: "Credit override asked of finance", RESCHEDULED: "Moved to another day", TRUCKS_ASSIGNED: "Trucks added", LOADING: "Loading started",
  SENT_FOR_LOADING: "Sent for loading", MARKED_LOADED: "Marked as loaded",
  WEIGHED_IN: "Truck on the weighbridge", LOADED: "Truck loaded", TRUCK_HELD: "Truck held at the weighbridge", TRUCK_RELEASED: "Held truck released",
  TRUCK_REWEIGH: "Truck sent back to reload", TRUCK_DISPATCHED: "Truck left the plant", DISPATCHED: "All trucks left the plant", DELIVERED: "Delivered",
  CLOSED: "Closed: delivered and paid", CANCELLED: "Cancelled", INVOICED: "Invoiced", CLAIM_RAISED: "Problem reported", CLAIM_ACCEPTED: "Claim accepted",
  CLAIM_REJECTED: "Claim not accepted", PAYMENT_NOTICE: "Payment reported", PAYMENT_CONFIRMED: "Accounts found the payment",
  PAYMENT_NOT_FOUND: "Accounts could not find the payment",
};

export const CHECK_LABEL: Record<string, string> = {
  cover: "Money", overdue: "Overdue", account: "Account", hold: "Credit hold", size: "Order size", capacity: "Plant capacity", date: "Date", price: "Prices", stock: "Stock", production: "From production",
};

/** "1,200 bags" or "35 t". */
export function qty(quantity: string | number, uom: string): string {
  const n = Number(quantity);
  const s = n.toLocaleString("en-GH", { maximumFractionDigits: 3 });
  if (uom === "BAG") return `${s} ${n === 1 ? "bag" : "bags"}`;
  if (uom === "TONNE") return `${s} t`;
  return `${s} ${uom.toLowerCase()}`;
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
export function shortDay(d: string | null | undefined): string {
  if (!d) return "—";
  return new Date(`${d}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "Africa/Accra" });
}
