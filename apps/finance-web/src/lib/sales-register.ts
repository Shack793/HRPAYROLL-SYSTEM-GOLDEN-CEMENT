import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { shortProduct } from "@/lib/sales";

/** One sale: one tax invoice for cement (a truck invoiced as it left, or a Golden Cement truck on confirmed delivery). */
export type SaleRow = {
  id: string; invoice_no: string; invoice_date: string; at: string; customer_id: string; customer_name: string; customer_code: string;
  region: string | null; order_no: string | null; order_id: string | null; collection: string | null; payment: string; transport: "OWN" | "COMPANY";
  sku: string | null; product: string; uom: string | null; quantity: string | null; bags: string | null; tonnes: string; products: number;
  vehicle: string | null; driver: string | null; slip_id: string | null; slip_no: string | null; officer_id: string | null; officer_name: string | null;
  net: string; tax: string; total: string; paid: string; credited: string; owed: string; paid_state: PaidState; has_pdf: boolean;
};
export type PaidState = "PAID" | "PART_PAID" | "OWED";

export type SaleList = { items: SaleRow[]; total: number; page: number; size: number; totals: { sales: number; tonnes: string; value: string; owed: string } };

export type Kpis = {
  sales: number; distributors: number; tonnes: string; bag_tonnes: string; bulk_tonnes: string; bags: string; value: string; net: string; tax: string;
  paid: string; owed: string; company_trucks: number; paid_sales: number; average_value: string;
};
export type Bucket = { bucket: number | string; sales: number | string; tonnes: string; value: string };
export type Group = { key: string; label: string; sales: number; tonnes: string; value: string };

export type RegisterSummary = {
  period: { from: string; to: string; previousFrom: string; previousTo: string; partial: boolean; hourly: boolean; today: string; scope: "ALL" | "MINE" };
  kpis: Kpis; previous: Kpis; returns: { notes: number; value: string };
  series: Bucket[]; averageDay?: Bucket[];
  byProduct: Group[]; byRegion: Group[]; byOfficer: Group[]; byPayment: Group[]; byTransport: Group[]; byPaid: Group[];
  month: { tonnes: string; value: string; target: string; month: string };
  latest: SaleRow[];
  choices: { products: { sku: string; name: string }[]; regions: string[]; officers: { id: string; name: string }[] };
};

export type SaleDetail = SaleRow & {
  issued_name: string | null;
  lines: { line_no: number; sku: string; description: string; quantity: string; uom: string; tonnes: string | null; unit_price: string; net_amount: string; tax_amount: string; line_total: string }[];
  journey: {
    order?: { order_no: string; channel: string; created_name: string | null; created_at: string | null; submitted_at: string | null; decided_at: string | null; decided_name: string | null; collection: string | null; transport_source: string | null };
    truck?: { slip_no: string; vehicle_reg: string | null; driver_name: string | null; driver_phone: string | null; company_truck: boolean | null; entered_at: string | null; weighed_in_at: string | null; loaded_at: string | null; left_at: string | null; driver_delivered_at: string | null; delivery_confirmed_at: string | null; delivery_auto_confirmed: boolean | null; tare_kg: string | null; gross_kg: string | null; net_kg: string | null; bags_loaded: number | null; weighbridge_ticket: string | null; loaded_by_name: string | null };
    paidAt: string | null;
    payments: { count: number; amount: string };
  };
};

export const PAY_LABEL: Record<string, string> = {
  CREDIT: "On account", WALLET: "Wallet", BANK_TRANSFER: "Bank transfer", MOMO: "Mobile money", CASH: "Cash", PREPAID: "Paid in advance",
};
export const PAID_LABEL: Record<PaidState, string> = { PAID: "Paid", PART_PAID: "Part paid", OWED: "Owed" };
export const PAID_TONE: Record<PaidState, "good" | "warn" | "neutral"> = { PAID: "good", PART_PAID: "warn", OWED: "neutral" };
export const TRANSPORT_LABEL: Record<string, string> = { OWN: "Own truck", COMPANY: "Golden Cement truck" };

/** "Cement CEM II/A-L 42.5R, 50 kg bag" → "CEM II/A-L 42.5R". */
export function productLabel(p: string | null | undefined): string {
  return p ? shortProduct(p) : "—";
}

/* ------------------------------------------------------------------ periods */

export type PeriodKey = "today" | "yesterday" | "week" | "month" | "custom";
export const PERIODS: { value: PeriodKey; label: string }[] = [
  { value: "today", label: "Today" }, { value: "yesterday", label: "Yesterday" }, { value: "week", label: "This week" },
  { value: "month", label: "This month" }, { value: "custom", label: "Pick dates" },
];

/** Today in Ghana, as yyyy-mm-dd. */
export function ghanaToday(): string {
  return new Date().toLocaleDateString("en-CA", { timeZone: "Africa/Accra" });
}

export function shiftDay(day: string, by: number): string {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + by);
  return d.toISOString().slice(0, 10);
}

export function periodDates(period: PeriodKey, from: string, to: string, today = ghanaToday()): { from: string; to: string } {
  switch (period) {
    case "yesterday": { const y = shiftDay(today, -1); return { from: y, to: y }; }
    case "week": { const dow = (new Date(`${today}T12:00:00Z`).getUTCDay() + 6) % 7; return { from: shiftDay(today, -dow), to: today }; }
    case "month": return { from: `${today.slice(0, 8)}01`, to: today };
    case "custom": return { from: from || today, to: to || from || today };
    default: return { from: today, to: today };
  }
}

/** "vs yesterday by now", "vs the same days last month"… for the cards' comparison. */
export function compareLabel(period: PeriodKey, partial: boolean): string {
  switch (period) {
    case "today": return partial ? "vs yesterday by now" : "vs yesterday";
    case "yesterday": return "vs the day before";
    case "week": return partial ? "vs last week by now" : "vs last week";
    case "month": return partial ? "vs last month, same days" : "vs last month";
    default: return "vs the days before";
  }
}

export function change(now: number, before: number): number | null {
  if (!before) return now ? null : 0;
  return Math.round(((now - before) / before) * 1000) / 10;
}

/* ------------------------------------------------------------------ filters, kept in the address */

export function useRegisterFilters(prefix = "") {
  const k = (n: string) => `${prefix}${n}`;
  const [period, setPeriod] = useQueryState(k("period"), parseAsString.withDefault("today"));
  const [from, setFrom] = useQueryState(k("from"), parseAsString.withDefault(""));
  const [to, setTo] = useQueryState(k("to"), parseAsString.withDefault(""));
  const [q, setQ] = useQueryState(k("q"), parseAsString.withDefault(""));
  const [product, setProduct] = useQueryState(k("product"), parseAsString.withDefault(""));
  const [region, setRegion] = useQueryState(k("region"), parseAsString.withDefault(""));
  const [officer, setOfficer] = useQueryState(k("officer"), parseAsString.withDefault(""));
  const [payment, setPayment] = useQueryState(k("payment"), parseAsString.withDefault(""));
  const [transport, setTransport] = useQueryState(k("transport"), parseAsString.withDefault(""));
  const [paid, setPaid] = useQueryState(k("paid"), parseAsString.withDefault(""));
  const [hour, setHour] = useQueryState(k("hour"), parseAsInteger);
  const [sort, setSort] = useQueryState(k("sort"), parseAsString.withDefault("newest"));
  const [page, setPage] = useQueryState(k("page"), parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState(k("size"), parseAsInteger.withDefault(25));
  const [sale, setSale] = useQueryState(k("sale"), parseAsString);

  const p = (PERIODS.some((x) => x.value === period) ? period : "today") as PeriodKey;
  const dates = periodDates(p, from, to);
  const query = React.useMemo(() => ({
    from: dates.from, to: dates.to, q: q || undefined, product: product || undefined, region: region || undefined, officer: officer || undefined,
    payment: payment || undefined, transport: transport || undefined, paid: paid || undefined, hour: hour ?? undefined,
  }), [dates.from, dates.to, q, product, region, officer, payment, transport, paid, hour]);

  const reset = () => { setPage(null); };
  return {
    period: p, dates, query, q, product, region, officer, payment, transport, paid, hour, sort, page, size, sale,
    setPeriod: (v: PeriodKey) => { setPeriod(v === "today" ? null : v); setHour(null); if (v !== "custom") { setFrom(null); setTo(null); } reset(); },
    setRange: (f: string, t: string) => { setPeriod("custom"); setFrom(f || null); setTo(t || null); setHour(null); reset(); },
    setQ: (v: string) => { setQ(v || null); reset(); },
    setProduct: (v: string) => { setProduct(v || null); reset(); },
    setRegion: (v: string) => { setRegion(v || null); reset(); },
    setOfficer: (v: string) => { setOfficer(v || null); reset(); },
    setPayment: (v: string) => { setPayment(v || null); reset(); },
    setTransport: (v: string) => { setTransport(v || null); reset(); },
    setPaid: (v: string) => { setPaid(v || null); reset(); },
    setHour: (v: number | null) => { setHour(v); reset(); },
    setSort: (v: string) => { setSort(v === "newest" ? null : v); reset(); },
    setPage: (v: number) => setPage(v || null),
    setSize: (v: number) => { setSize(v === 25 ? null : v); setPage(null); },
    setSale: (v: string | null) => setSale(v),
    clear: () => { setQ(null); setProduct(null); setRegion(null); setOfficer(null); setPayment(null); setTransport(null); setPaid(null); setHour(null); setPage(null); },
    filtered: !!(q || product || region || officer || payment || transport || paid || hour != null),
  };
}

export type RegisterFilters = ReturnType<typeof useRegisterFilters>;
