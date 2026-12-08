/**
 * Formatting for Ghana: amounts in cedis (GH₵) with pesewas, tonnes to the kilogram, dates as
 * "24 Nov 2026". The API sends money as strings ("1240500.00"); these helpers accept strings or numbers.
 */
export type Numeric = string | number | null | undefined;

export const CURRENCY_SYMBOL = "GH₵";

export function toNumber(v: Numeric): number {
  if (v === null || v === undefined || v === "") return 0;
  const n = typeof v === "number" ? v : Number(v);
  return Number.isFinite(n) ? n : 0;
}

const money2 = new Intl.NumberFormat("en-GH", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const money0 = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 0 });
const num = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 2 });
const tonnes1 = new Intl.NumberFormat("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 });
const tonnes3 = new Intl.NumberFormat("en-GH", { minimumFractionDigits: 3, maximumFractionDigits: 3 });

/** GH₵ 1,240,500.00 */
export function money(v: Numeric, opts: { symbol?: boolean; decimals?: boolean } = {}): string {
  const n = toNumber(v);
  const s = (opts.decimals === false ? money0 : money2).format(Math.abs(n));
  const sign = n < 0 ? "−" : "";
  return opts.symbol === false ? `${sign}${s}` : `${sign}${CURRENCY_SYMBOL}\u00a0${s}`;
}

/** GH₵ 1.24M, GH₵ 920k */
export function compactMoney(v: Numeric, symbol = true): string {
  const n = toNumber(v);
  const a = Math.abs(n);
  const sign = n < 0 ? "−" : "";
  let s: string;
  if (a >= 1e9) s = `${(a / 1e9).toFixed(2)}B`;
  else if (a >= 1e6) s = `${(a / 1e6).toFixed(2)}M`;
  else if (a >= 1e4) s = `${(a / 1e3).toFixed(1)}k`;
  else s = money0.format(a);
  return symbol ? `${sign}${CURRENCY_SYMBOL}\u00a0${s}` : `${sign}${s}`;
}

export function number(v: Numeric): string {
  return num.format(toNumber(v));
}

export function tonnes(v: Numeric, precise = false): string {
  return `${(precise ? tonnes3 : tonnes1).format(toNumber(v))} t`;
}

export function percent(v: Numeric, digits = 1): string {
  return `${toNumber(v).toLocaleString("en-GH", { minimumFractionDigits: digits, maximumFractionDigits: digits })}%`;
}

export function pctChange(current: Numeric, previous: Numeric): number | null {
  const c = toNumber(current);
  const p = toNumber(previous);
  if (p === 0) return c === 0 ? 0 : null;
  return ((c - p) / Math.abs(p)) * 100;
}

const dateFmt = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Accra" });
const dateTimeFmt = new Intl.DateTimeFormat("en-GB", {
  day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Accra",
});
const timeFmt = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", timeZone: "Africa/Accra" });

function asDate(v: string | Date | null | undefined): Date | null {
  if (!v) return null;
  if (v instanceof Date) return v;
  // plain dates ("2026-11-24") are business dates, not instants
  return /^\d{4}-\d{2}-\d{2}$/.test(v) ? new Date(`${v}T12:00:00Z`) : new Date(v);
}

export function date(v: string | Date | null | undefined): string {
  const d = asDate(v);
  return d ? dateFmt.format(d) : "—";
}

export function dateTime(v: string | Date | null | undefined): string {
  const d = asDate(v);
  return d ? dateTimeFmt.format(d) : "—";
}

export function time(v: string | Date | null | undefined): string {
  const d = asDate(v);
  return d ? timeFmt.format(d) : "—";
}

/** "just now", "12 min ago", "3 h ago", "yesterday", then the date */
export function relative(v: string | Date | null | undefined): string {
  const d = asDate(v);
  if (!d) return "—";
  const s = (Date.now() - d.getTime()) / 1000;
  if (s < 45) return "just now";
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  if (s < 172800) return "yesterday";
  return date(d);
}

export function humanize(v: string | null | undefined): string {
  if (!v) return "—";
  const s = v.replace(/_/g, " ").toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

const METHODS: Record<string, string> = {
  CASH: "Cash", BANK_TRANSFER: "Bank transfer", CHEQUE: "Cheque", MTN_MOMO: "MTN MoMo",
  TELECEL_CASH: "Telecel Cash", AT_MONEY: "AT Money", CARD: "Card",
};

/** Shown in lists but never offered on the receipt form: a certificate received on its own, with no money. */
const LABEL_ONLY: Record<string, string> = { WITHHOLDING: "Withholding certificate" };

export function paymentMethod(v: string | null | undefined): string {
  return v ? (METHODS[v] ?? LABEL_ONLY[v] ?? humanize(v)) : "—";
}

export const PAYMENT_METHODS = Object.entries(METHODS).map(([value, label]) => ({ value, label }));
