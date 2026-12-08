import { toNumber } from "@pms/ui";

/**
 * The distributor's stock and the retailers who order from it. Golden Cement never sees a retailer's order: the
 * distributor buys from Golden Cement, confirms each delivery into their store, and retailers order from what is free.
 * A retailer's bags are set aside only once they have paid (or straight away on credit terms).
 */

export type Num = string | number;

export type StockProduct = {
  sku: string; name: string; category: string | null; uom: "BAG" | "TONNE"; kgPerUnit: Num | null;
  /** Counted, received or priced at least once: on the shelf, not just in the catalogue. */
  stocked: boolean;
  /** setAside: bags paid retailer orders are owed. waiting/approved: unpaid orders (they take nothing); unpaid is both. */
  inStock: Num; waiting: Num; approved: Num; unpaid: Num; setAside: Num; keepBack: Num; free: Num; short: Num; onTheWay: Num;
  price: Num | null; alertBelow: Num | null; countedAt: string | null; low: boolean;
  perDay: Num; daysLeft: number | null; runsOutOn: string | null; daily: Num[]; perTruck: Num;
  reorder: { trucks: number; quantity: Num } | null;
};

export type Arriving = {
  id: string; order_no: string; status: string; collection: string; dispatched_at: string | null; gone: number; trucks: number;
  lines: { sku: string; name: string | null; uom: string; quantity: Num }[];
};

export type StockOverview = {
  started: boolean;
  products: StockProduct[];
  totals: { tonnes: Num; free: Num; setAside: Num; unpaid: Num; onTheWay: Num; value: Num; low: number };
  arriving: Arriving[];
  /** Retailer orders waiting for approval, approved (paid or not), and paid. */
  orders: { waiting: number; approved: number; paid: number };
  lastCount: string | null;
};

export type StockMove = {
  id: string; seq: number; sku: string; kind: MoveKind; quantity: Num; balance: Num; note: string | null; ref: string | null;
  order_id: string | null; retailer_order_id: string | null; created_at: string; created_name: string | null; retailer_name: string | null;
};

export type MoveKind = "RECEIVED" | "DELIVERED" | "COUNTED" | "DAMAGED" | "SOLD_OUTSIDE" | "CLAIM" | "ADJUSTED";

export const MOVE: Record<MoveKind, { label: string; tone: "good" | "accent" | "warn" | "bad" | "violet" | "neutral" }> = {
  RECEIVED: { label: "Received from Golden Cement", tone: "good" },
  DELIVERED: { label: "Handed to a retailer", tone: "accent" },
  COUNTED: { label: "Stock count", tone: "violet" },
  DAMAGED: { label: "Damaged", tone: "bad" },
  SOLD_OUTSIDE: { label: "Sold outside the app", tone: "warn" },
  CLAIM: { label: "Claimed from Golden Cement", tone: "bad" },
  ADJUSTED: { label: "Correction", tone: "neutral" },
};

/** Filters for the stock record. */
export const MOVE_FILTERS = [
  { value: "ALL", label: "Everything" },
  { value: "IN", label: "In" },
  { value: "OUT", label: "Out" },
  { value: "RECEIVED", label: "Received" },
  { value: "DELIVERED", label: "To retailers" },
  { value: "COUNTED", label: "Counts" },
  { value: "DAMAGED", label: "Damaged" },
  { value: "SOLD_OUTSIDE", label: "Sold outside" },
  { value: "CLAIM", label: "Claims" },
  { value: "ADJUSTED", label: "Corrections" },
] as const;

/* ------------------------------------------------------------------ retailer orders */

export type RetailerStatus = "WAITING" | "APPROVED" | "DELIVERED" | "DECLINED" | "CANCELLED";

export type RetailerLine = { sku: string; description: string; quantity: Num; uom: "BAG" | "TONNE"; unit_price: Num | null; amount: Num | null; tonnes: Num };

export type Check = { sku: string; inStore: Num; promised: Num; leftAfter: Num; enough: boolean };

export type Standing = {
  limitUnit: "TONNES" | "GHS" | null; monthlyLimit: Num | null; tonnes: Num; value: Num | null; orders: number;
  percent: number | null; remaining: Num | null;
};

export type RetailerOrder = {
  id: string; order_no: string; customer_id: string; retailer_id: string; retailer_name: string; status: RetailerStatus;
  handover: "COLLECT" | "DELIVER"; deliver_to: string | null; wanted_on: string; note: string | null; tonnes: Num; total: Num | null;
  decided_name: string | null; decided_at: string | null; decision_note: string | null; delivered_at: string | null; delivered_name: string | null;
  cancelled_at: string | null; cancelled_name: string | null; cancel_note: string | null; created_at: string; updated_at: string;
  lines: RetailerLine[];
  /** On the owner's board. */
  checks?: Check[]; standing?: Standing; date_passed?: boolean; due?: boolean;
};

export type Step = { kind: "PLACED" | "APPROVED" | "DECLINED" | "COLLECTED" | "DELIVERED" | "CANCELLED"; at: string; by: string | null; note: string | null };

export type RetailerOrderDetail = {
  order: RetailerOrder; steps: Step[]; owner: boolean;
  can: { approve: boolean; decline: boolean; handOver: boolean; cancel: boolean; orderAgain: boolean };
  distributor: { name: string; phone: string | null; email: string | null };
  invoice?: import("./retailer-billing").RetailerInvoice | null;
  payment?: { ready: boolean; reason: string; depositRequired?: Num; depositMet?: boolean };
  checks?: Check[]; standing?: Standing;
};

export type RetailerOrderList = {
  items: RetailerOrder[];
  counts: { waiting: number; approved: number; delivered: number; closed: number; total: number };
  retailers?: { id: string; name: string; orders: number }[];
};

export type Board = { waiting: RetailerOrder[]; approved: RetailerOrder[]; done: RetailerOrder[]; today: string };

export type ShopProduct = {
  sku: string; name: string; category: string | null; uom: "BAG" | "TONNE"; kgPerUnit: Num | null; price: Num | null; available: Num;
  state: "IN_STOCK" | "LOW" | "OUT";
};

export type Shop = {
  paymentTerms?: { terms: import("./retailer-billing").Terms; depositPercent: Num; creditDays: number; creditLimit: Num };
  distributor: { name: string; code: string | null; phone: string | null; email: string | null };
  owner: { name: string; email: string } | null;
  products: ShopProduct[];
  standing: Standing;
  today: string;
  lastOrder: { id: string; order_no: string; handover: string; deliver_to: string | null; lines: { sku: string; quantity: Num }[] } | null;
  lastDeliverTo: string | null;
};

/** How each status reads, to the owner and to the retailer. */
export function statusOf(s: RetailerStatus, handover: "COLLECT" | "DELIVER", owner: boolean, distributor = "your distributor") {
  switch (s) {
    case "WAITING": return { label: owner ? "Waiting for you" : `Waiting for ${distributor}`, tone: "warn" as const };
    case "APPROVED": return { label: owner ? (handover === "DELIVER" ? "To deliver" : "To be collected") : handover === "DELIVER" ? "Approved · on its way soon" : "Approved · ready to collect", tone: "accent" as const };
    case "DELIVERED": return { label: handover === "DELIVER" ? "Delivered" : "Collected", tone: "good" as const };
    case "DECLINED": return { label: "Declined", tone: "bad" as const };
    case "CANCELLED": return { label: "Cancelled", tone: "neutral" as const };
  }
}

/* ------------------------------------------------------------------ words and numbers */

const whole = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 0 });
const some = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 2 });

/** "600 bags", "1 bag", "35 t". */
export function qty(v: Num | null | undefined, uom: string | null | undefined): string {
  const n = toNumber(v ?? 0);
  if (uom === "TONNE") return `${some.format(n)} t`;
  return `${whole.format(n)} ${Math.abs(n) === 1 ? "bag" : "bags"}`;
}

/** "+600" / "−30". */
export function signed(v: Num): string {
  const n = toNumber(v);
  return `${n > 0 ? "+" : n < 0 ? "−" : ""}${some.format(Math.abs(n))}`;
}

export function unitWord(uom: string | null | undefined, n = 2): string {
  return uom === "TONNE" ? "t" : n === 1 ? "bag" : "bags";
}

/** "a bag" / "a tonne": prices are per unit. */
export function perUnit(uom: string | null | undefined): string {
  return uom === "TONNE" ? "a tonne" : "a bag";
}

/** Today's date in Accra, as yyyy-mm-dd. */
export function accraToday(offset = 0): string {
  const d = new Date(Date.now() + offset * 86_400_000);
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Accra", year: "numeric", month: "2-digit", day: "2-digit" }).format(d);
}

/** "Today", "Tomorrow", "Thu 18 Dec". */
export function dayWords(iso: string | null | undefined): string {
  if (!iso) return "—";
  const day = iso.slice(0, 10);
  if (day === accraToday()) return "Today";
  if (day === accraToday(1)) return "Tomorrow";
  if (day === accraToday(-1)) return "Yesterday";
  const d = new Date(`${day}T12:00:00Z`);
  return new Intl.DateTimeFormat("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" }).format(d);
}

/** Initials for a retailer's avatar. */
export function initials(name: string | null | undefined): string {
  return (name ?? "?").split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]!.toUpperCase()).join("") || "?";
}
