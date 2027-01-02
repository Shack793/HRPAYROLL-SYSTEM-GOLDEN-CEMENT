import { date, dateTime, money, number, tonnes, toNumber } from "@pms/ui";

/** What a report row opens, as GET /api/v1/reports/details returns it. One shape for every record type. */
export type Tone = "neutral" | "accent" | "good" | "warn" | "bad" | "violet" | "info";
export type Format = "text" | "money" | "number" | "tonnes" | "percent" | "date" | "datetime" | "status" | string;

export type Figure = { label: string; value: unknown; format: Format; tone?: Tone | null; hint?: string | null; open?: string | null };
export type Column = { key: string; label: string; type: Format };
export type Row = Record<string, unknown> & { _open?: string; _tone?: Tone };

export type FieldItem = { label: string; value: unknown; format?: Format; tone?: Tone | null; open?: string; href?: string };
export type Block =
  | { kind: "fields"; title?: string; items: FieldItem[] }
  | { kind: "table"; title?: string; columns: Column[]; rows: Row[]; totals?: Record<string, unknown> }
  | { kind: "note"; title?: string; text: string; tone?: Tone }
  | { kind: "bands"; title?: string; format: Format; items: { label: string; value: number | string; tone?: Tone | null }[] }
  | { kind: "steps"; title?: string; items: { label: string; at?: string | null; state: "done" | "current" | "todo" | "bad" | string; detail?: string | null }[] }
  | { kind: "timeline"; title?: string; items: { at?: string | null; who?: string | null; text: string; tone?: Tone | null }[] }
  | { kind: "compare"; title?: string; left: { label: string; value: unknown }; right: { label: string; value: unknown }; difference?: unknown; tone?: Tone; verdict?: string }
  | { kind: "bars"; title?: string; format: Format; series: string[]; items: { label: string; a?: number | string | null; b?: number | string | null }[] };

export type Tab = { key: string; label: string; count?: number | null; blocks: Block[] };
export type Doc = { name: string; kind: string; url: string; contentType: string; size?: number | null; addedBy?: string | null; addedAt?: string | null };

export type RecordDetail = {
  ref: string; type: string; kind: string; number: string; status?: string | null; tone?: Tone | null; subtitle?: string | null;
  figures: Figure[]; tabs: Tab[]; documents: Doc[]; page?: { label: string; href: string } | null; notice?: { tone: Tone; text: string } | null;
};

export const isNumeric = (t: Format) => ["money", "number", "tonnes", "percent"].includes(t);

/** A value as the window shows it: money to the pesewa, tonnes to the kilo, dates as days. */
export function show(v: unknown, format: Format = "text", symbol = false): string {
  if (v === null || v === undefined || v === "") return "—";
  switch (format) {
    case "money": return money(v as string, { symbol });
    case "number": return number(v as string);
    case "tonnes": return tonnes(v as string, true);
    case "percent": return `${toNumber(v as string).toLocaleString("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 })}%`;
    case "date": return date(String(v));
    case "datetime": return dateTime(String(v));
    case "status": return String(v).replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase());
    default: return String(v);
  }
}

/** The tone a status word suggests, for table badges. */
export function statusTone(v: unknown): Tone {
  const s = String(v ?? "").toUpperCase();
  if (/(PAID|POSTED|COMPLETED|CLEARED|DELIVERED|APPROVED|MATCHED|CONFIRMED|ISSUED|ACTIVE|AGREES|DISPATCHED|SETTLED|APPLIED)$/.test(s)) return s.includes("PART") ? "warn" : "good";
  if (/(REJECTED|VOID|FAILED|CANCELLED|REVERSED|BOUNCED|OVERDUE|BLOCKED|DIFFERS|FLAGGED)/.test(s)) return "bad";
  if (/(PENDING|HOLD|DRAFT|PART|WAITING|OPEN|UNBILLED|PROCESSING|REVIEW|DUE)/.test(s)) return "warn";
  return "neutral";
}

/** A report row's window, by its type, for the eyebrow icon and the "Open in" page. */
export const TYPE_LABEL: Record<string, string> = {
  invoice: "Invoice", "credit-note": "Credit note", "write-off": "Write-off", receipt: "Receipt", customer: "Customer", slip: "Truck dispatch",
  billable: "Truck dispatch", product: "Product", "collections-day": "Day's collections", "tonnage-day": "Day's dispatches", bill: "Supplier bill",
  payment: "Supplier payment", advance: "Supplier advance", grn: "Goods received", supplier: "Supplier", account: "Ledger account", journal: "Journal",
  check: "Check", voucher: "Payment voucher", earnings: "Earnings to date",
};

export const docUrl = (url: string, download = false) => `/api/bff${url}${download ? (url.includes("?") ? "&" : "?") + "download=true" : ""}`;

export function size(n?: number | null): string {
  if (!n) return "";
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${Math.round(n / 1024)} KB`;
  return `${(n / 1024 / 1024).toFixed(1)} MB`;
}
