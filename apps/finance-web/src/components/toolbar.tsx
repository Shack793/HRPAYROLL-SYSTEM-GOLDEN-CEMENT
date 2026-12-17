"use client";

import { useGroupedField } from "@/components/grouped-field";
import { cn, Input, money, Pagination, toNumber, usePaged } from "@pms/ui";
import { Search, X } from "lucide-react";
import * as React from "react";

/** One row of filters above a list: search on the left, choices and date range to the right. */
export function Toolbar({ children, className }: { children: React.ReactNode; className?: string }) {
  return <div className={cn("mb-4 flex flex-wrap items-center gap-2.5", className)}>{children}</div>;
}

export function SearchBox({ value, onChange, placeholder = "Search…", className, onSubmit, inputRef, label }: {
  value: string; onChange: (v: string) => void; placeholder?: string; className?: string;
  /** Enter pressed (a scanner sends it after the code): the search applies at once. */
  onSubmit?: (v: string) => void; inputRef?: React.Ref<HTMLInputElement>; label?: string;
}) {
  const [local, setLocal] = React.useState(value);
  React.useEffect(() => setLocal(value), [value]);
  React.useEffect(() => {
    if (local === value) return;
    const t = setTimeout(() => onChange(local), 250);
    return () => clearTimeout(t);
  }, [local, value, onChange]);
  return (
    <div className={cn("relative w-full sm:w-72", className)}>
      <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
      <Input ref={inputRef} value={local} onChange={(e) => setLocal(e.target.value)} placeholder={placeholder} className="h-9 pl-9 pr-8" aria-label={label}
        onKeyDown={onSubmit ? (e) => { if (e.key === "Enter") { e.preventDefault(); onChange(local); onSubmit(local); } } : undefined} />
      {local ? (
        <button type="button" aria-label="Clear search" onClick={() => { setLocal(""); onChange(""); }}
          className="absolute right-2 top-1/2 -translate-y-1/2 rounded p-0.5 text-faint hover:text-fg"><X className="size-3.5" /></button>
      ) : null}
    </div>
  );
}

export function DateRange({ from, to, onChange }: { from: string; to: string; onChange: (from: string, to: string) => void }) {
  return (
    <div className="flex items-center gap-1.5 text-[13px] text-muted">
      <Input type="date" value={from} onChange={(e) => onChange(e.target.value, to)} className="h-9 w-[150px]" aria-label="From" />
      <span>to</span>
      <Input type="date" value={to} onChange={(e) => onChange(from, e.target.value)} className="h-9 w-[150px]" aria-label="To" />
    </div>
  );
}

/** A money field: digits only, thousands separated as you type, to the pesewa on blur, with the cedi sign inside. */
export function MoneyInput({ value, onChange, placeholder = "0.00", autoFocus, id, max }: {
  value: string; onChange: (v: string) => void; placeholder?: string; autoFocus?: boolean; id?: string; max?: number;
}) {
  const field = useGroupedField(value, onChange, 2);
  return (
    <div className="relative">
      <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-[13px] font-medium text-faint">GH₵</span>
      <Input id={id} autoFocus={autoFocus} placeholder={placeholder} {...field}
        onBlur={() => value && onChange(toNumber(value).toFixed(2))}
        className="pl-12 text-right tabular" aria-describedby={max ? `${id}-max` : undefined} />
      {max !== undefined ? (
        <button type="button" id={`${id}-max`} onClick={() => onChange(max.toFixed(2))}
          className="absolute -bottom-5 right-0 text-[11.5px] font-medium text-accent hover:underline">Use {money(max)}</button>
      ) : null}
    </div>
  );
}

/** Today in Accra as yyyy-mm-dd. */
export function today(offsetDays = 0): string {
  const d = new Date(Date.now() + offsetDays * 86_400_000);
  return d.toLocaleDateString("en-CA", { timeZone: "Africa/Accra" });
}

export function monthStart(): string {
  return `${today().slice(0, 8)}01`;
}

/** Stacked label above a value, used in detail sheets. */
export function Facts({ items, cols = 3 }: { items: [React.ReactNode, React.ReactNode][]; cols?: 2 | 3 | 4 }) {
  return (
    <dl className={cn("grid gap-x-6 gap-y-4 rounded-xl border border-border bg-surface p-4", cols === 2 ? "sm:grid-cols-2" : cols === 4 ? "sm:grid-cols-4" : "sm:grid-cols-3")}>
      {items.map(([k, v], i) => (
        <div key={i} className="grid gap-0.5">
          <dt className="text-[12px] text-muted">{k}</dt>
          <dd className="text-[14px] font-medium text-fg">{v ?? "—"}</dd>
        </div>
      ))}
    </dl>
  );
}

export function Section({ title, actions, children, className }: { title: React.ReactNode; actions?: React.ReactNode; children: React.ReactNode; className?: string }) {
  return (
    <section className={cn("grid gap-2.5", className)}>
      <div className="flex items-center justify-between gap-3">
        <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</h3>
        {actions}
      </div>
      {children}
    </section>
  );
}

type SortValue = string | number | null | undefined;

/** Ascending order for a column's sort values: numbers by size, text by its words and numbers, blanks last. */
function compareSort(a: SortValue, b: SortValue): number {
  const blankA = a === null || a === undefined || a === "";
  const blankB = b === null || b === undefined || b === "";
  if (blankA || blankB) return blankA === blankB ? 0 : blankA ? 1 : -1;
  if (typeof a === "number" && typeof b === "number") return a - b;
  return String(a).localeCompare(String(b), "en", { numeric: true, sensitivity: "base" });
}

/**
 * A plain table for detail sheets (lines, taxes, allocations); the DataTable is for lists. Pages at 10 rows. A column with
 * {@code sort} (the value to order the rows by) has a header to click: ascending, then descending, then as given.
 */
export function MiniTable<T>({ rows, cols, empty = "Nothing yet.", foot, pageSize = 10 }: {
  rows: T[] | undefined;
  cols: { h: React.ReactNode; c: (r: T) => React.ReactNode; right?: boolean; className?: string; sort?: (r: T) => SortValue }[];
  empty?: string;
  foot?: React.ReactNode[];
  pageSize?: number;
}) {
  const [order, setOrder] = React.useState<{ col: number; desc: boolean } | null>(null);
  const key = order ? cols[order.col]?.sort : undefined;
  const sorted = rows && order && key ? [...rows].sort((a, b) => compareSort(key(a), key(b)) * (order.desc ? -1 : 1)) : rows;
  const paged = usePaged(sorted, pageSize);
  const toggle = (i: number) => setOrder((o) => (o?.col !== i ? { col: i, desc: false } : !o.desc ? { col: i, desc: true } : null));
  return (
    <div className="overflow-x-auto rounded-xl border border-border bg-surface">
      <table className="w-full text-[13px]">
        <thead>
          <tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
            {cols.map((c, i) => (
              <th key={i} className={cn("whitespace-nowrap px-3 py-2", c.right && "text-right")}
                aria-sort={c.sort ? (order?.col === i ? (order.desc ? "descending" : "ascending") : "none") : undefined}>
                {c.sort ? (
                  <button type="button" onClick={() => toggle(i)} className={cn("inline-flex items-center gap-1 uppercase tracking-[0.06em] hover:text-fg",
                    order?.col === i && "text-fg")}>
                    {c.h}<span aria-hidden className="text-[10px]">{order?.col === i ? (order.desc ? "▼" : "▲") : "↕"}</span>
                  </button>
                ) : c.h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {!paged.rows.length ? (
            <tr><td colSpan={cols.length} className="px-3 py-6 text-center text-muted">{empty}</td></tr>
          ) : paged.rows.map((r, i) => (
            <tr key={i} className="border-b border-border last:border-0">
              {cols.map((c, j) => <td key={j} className={cn("px-3 py-2 align-top text-fg", c.right && "whitespace-nowrap text-right tabular", c.className)}>{c.c(r)}</td>)}
            </tr>
          ))}
        </tbody>
        {foot ? (
          <tfoot>
            <tr className="border-t border-border bg-surface-2 font-semibold">
              {foot.map((f, i) => <td key={i} className={cn("px-3 py-2 tabular", i > 0 && "text-right")}>{f}</td>)}
            </tr>
          </tfoot>
        ) : null}
      </table>
      <Pagination {...paged.pager} sizes={[pageSize, 25, 50]} />
    </div>
  );
}

/** True when any of the values contains the search text, ignoring case. An empty search matches everything. */
export function matchesQuery(q: string | null | undefined, ...values: unknown[]): boolean {
  const needle = (q ?? "").trim().toLowerCase();
  if (!needle) return true;
  return values.some((v) => v !== null && v !== undefined && String(v).toLowerCase().includes(needle));
}
