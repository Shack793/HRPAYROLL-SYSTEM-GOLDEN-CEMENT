import type { Tone } from "@pms/ui";
import type { Num } from "./stock";

/**
 * Golden Cement's own stock, as the sales manager sees it: all the finished cement in the plant's store. An order's
 * cement is set aside only once it is paid (or approved on credit); orders not paid yet are shown, but take nothing,
 * so whoever pays first gets it.
 */

export type CompanyProduct = {
  sku: string; name: string; category: string | null; uom: "BAG" | "TONNE"; kgPerUnit: Num | null;
  /** In the store now; set aside for paid orders; free to sell (never below zero); how far paid orders are short. */
  inStore: Num; setAside: Num; free: Num; short: Num;
  /** Wanted by orders not paid yet: waiting for approval, or approved and waiting for payment. Taken off nothing. */
  awaitingApproval: Num; awaitingPayment: Num; unpaid: Num;
  reorderLevel: Num | null; level: "OK" | "LOW" | "OUT";
  /** Loaded out a day, and made a day, over the last 30 days; made in the last 7. */
  perDay: Num; madePerDay: Num; madeWeek: Num; daysLeft: number | null; runsOutOn: string | null;
  /** The last 14 days, oldest first. */
  daily: Num[]; dailyMade: Num[];
  /** Before VAT, at the distributors' price list. */
  price: Num | null; perTruck: Num; paidOrders: number; unpaidOrders: number; lastMoveAt: string | null;
};

export type CompanyOrder = {
  id: string; order_no: string; status: string; payment_method: string | null; scheduled_date: string | null; requested_date: string | null;
  submitted_at: string | null; fully_paid_at: string | null; pickup_deadline: string | null; customer_name: string; customer_code: string | null;
  trucks_left: number; tonnes: Num;
  /** What the order still has to collect. */
  lines: { sku: string; name: string; uom: "BAG" | "TONNE"; quantity: Num }[];
};

export type CompanyStockOverview = {
  products: CompanyProduct[];
  totals: { tonnes: Num; free: Num; setAside: Num; unpaid: Num; value: Num; low: number; madeToday: Num; leftToday: Num; madeWeek: Num };
  /** Paid orders holding stock, the next to load first. */
  paid: CompanyOrder[];
  /** Orders not paid yet, newest first. */
  unpaid: CompanyOrder[];
  lastMove: string | null;
};

export type PlantMove = {
  id: string; sku: string; kind: string; quantity: Num; balance: Num; note: string | null; ref: string | null; source_type: string;
  created_at: string; created_name: string | null; order_id: string | null; order_no: string | null; customer_name: string | null;
};

export const PLANT_MOVE: Record<string, { label: string; tone: Tone }> = {
  OPENING: { label: "Opening stock", tone: "violet" },
  OUTPUT: { label: "Made at the plant", tone: "good" },
  DISPATCH: { label: "Loaded onto a truck", tone: "accent" },
  COUNT: { label: "Stock count", tone: "violet" },
  ADJUSTMENT: { label: "Adjustment", tone: "neutral" },
  CORRECTION: { label: "Correction", tone: "neutral" },
  LOSS: { label: "Lost or damaged", tone: "bad" },
  RETURN: { label: "Returned to the store", tone: "warn" },
  RECEIPT: { label: "Received", tone: "good" },
  ISSUE: { label: "Taken out", tone: "warn" },
  CONSUMPTION: { label: "Used", tone: "warn" },
};

export const PLANT_MOVE_FILTERS = [
  { value: "ALL", label: "Everything" },
  { value: "IN", label: "In" },
  { value: "OUT", label: "Out" },
  { value: "OUTPUT", label: "Made" },
  { value: "DISPATCH", label: "Loaded" },
  { value: "COUNT", label: "Counts" },
  { value: "ADJUSTMENT", label: "Adjustments" },
  { value: "CORRECTION", label: "Corrections" },
  { value: "LOSS", label: "Losses" },
  { value: "RETURN", label: "Returns" },
] as const;

/** "12.5 t" from tonnes. */
export function tonnes(v: Num | null | undefined): string {
  const n = Number(v ?? 0);
  return `${n.toLocaleString("en-GH", { maximumFractionDigits: n >= 100 ? 0 : 1 })} t`;
}
