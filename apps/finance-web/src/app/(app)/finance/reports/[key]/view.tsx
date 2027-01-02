"use client";

import "@/components/payables/presentation.css";
import "@/components/reports/report-page.css";
import type { Definition, Report } from "@pms/api-client";
import { Button, Card, cn, date, EmptyState, Input, NativeSelect, money, number, Pagination, Skeleton, StatCard, StatGrid, tonnes, toNumber, usePaged } from "@pms/ui";
import { ArrowDown, ArrowUp, ArrowUpDown, ChartColumn, ChevronLeft, ChevronRight, Download, FileText, MousePointerClick, Printer } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useParams } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { RecordWindow } from "@/components/reports/record-window";
import { monthStart, today, SearchBox } from "@/components/toolbar";
import { useCan } from "@/lib/me";
import { download, useApi } from "@/lib/api";

import type { Supplier } from "@/lib/types";

type Col = { key: string; label: string; type: string };
type Row = Record<string, string | number | null> & { _style?: string; _open?: string };
type Sort = { key: string; dir: "asc" | "desc" } | null;

function cell(v: unknown, type: string): string {
  if (v === null || v === undefined || v === "") return "";
  switch (type) {
    case "money": return money(v as string, { symbol: false });
    case "number": return number(v as string);
    case "tonnes": return tonnes(v as string, true);
    case "percent": return `${toNumber(v as string).toLocaleString("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 })}%`;
    case "date": return date(String(v));
    default: return String(v);
  }
}
const numeric = (t: string) => ["money", "number", "tonnes", "percent"].includes(t);
const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;

/** Quick periods: the ones finance asks for every week. */
function presets(asAt: boolean): { label: string; from?: string; to: string }[] {
  const now = new Date();
  const y = now.getFullYear(), m = now.getMonth();
  const monthEnd = (yy: number, mm: number) => iso(new Date(yy, mm + 1, 0));
  if (asAt) return [
    { label: "Today", to: iso(now) },
    { label: "End of last month", to: monthEnd(y, m - 1) },
    { label: "End of last quarter", to: monthEnd(y, Math.floor(m / 3) * 3 - 1) },
    { label: "End of last year", to: iso(new Date(y - 1, 11, 31)) },
  ];
  const q = Math.floor(m / 3) * 3;
  return [
    { label: "This month", from: iso(new Date(y, m, 1)), to: iso(now) },
    { label: "Last month", from: iso(new Date(y, m - 1, 1)), to: monthEnd(y, m - 1) },
    { label: "This quarter", from: iso(new Date(y, q, 1)), to: iso(now) },
    { label: "Year to date", from: iso(new Date(y, 0, 1)), to: iso(now) },
    { label: "Last 12 months", from: iso(new Date(y, m - 11, 1)), to: iso(now) },
  ];
}

function compare(a: unknown, b: unknown, type: string): number {
  const blankA = a === null || a === undefined || a === "", blankB = b === null || b === undefined || b === "";
  if (blankA || blankB) return blankA === blankB ? 0 : blankA ? 1 : -1;
  if (numeric(type)) return toNumber(a as string) - toNumber(b as string);
  return String(a).localeCompare(String(b), "en-GH", { numeric: true, sensitivity: "base" });
}

export default function ReportPage() {
  const can = useCan();
  const { key } = useParams<{ key: string }>();
  const defs = useApi<Definition[]>("/api/v1/reports");
  const def = defs.data?.find((d) => d.key === key);
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(monthStart()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [asAt, setAsAt] = useQueryState("asAt", parseAsString.withDefault(today()));
  const [supplierId, setSupplierId] = useQueryState("supplierId", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const suppliers = useApi<Supplier[]>(def?.params?.includes("supplier") ? "/api/v1/payables/suppliers" : null);
  const params = def?.params ?? [];
  const byDate = params.includes("asAt");
  const query = { ...(byDate ? { asAt } : { from, to }), ...(params.includes("supplier") ? { supplierId } : {}) };
  const report = useApi<Report>(def && (!params.includes("supplier") || supplierId) ? `/api/v1/reports/${key}` : null, query, { keepPrevious: true });
  const r = report.data;
  const cols = (r?.columns ?? []) as Col[];
  const rows = (r?.rows ?? []) as Row[];
  // Flat lists sort, search and page; statements with headings and subtotals (income statement, balance sheet) stay whole.
  const flat = !rows.some((x) => x._style);
  const [q, setQ] = React.useState("");
  const [sort, setSort] = React.useState<Sort>(null);
  React.useEffect(() => { setSort(null); setQ(""); }, [key]);

  const shownAll = React.useMemo(() => {
    if (!flat) return rows;
    const needle = q.trim().toLowerCase();
    // Search what's on screen, never the hidden keys (_open and the like).
    const found = needle ? rows.filter((row) => cols.some((c) => String(cell(row[c.key], c.type) || row[c.key] || "").toLowerCase().includes(needle))) : rows;
    if (!sort) return found;
    const col = cols.find((c) => c.key === sort.key);
    const out = [...found].sort((a, b) => compare(a[sort.key], b[sort.key], col?.type ?? "text"));
    return sort.dir === "desc" ? out.reverse() : out;
  }, [flat, rows, cols, q, sort]);

  const paged = usePaged(flat ? shownAll : undefined, 25);
  const shown = flat ? paged.rows : rows;
  const totals = (r?.totals ?? {}) as Record<string, string | number | null>;
  // The window's ‹ › walk the rows in the order you see them, search and sort included.
  const sequence = React.useMemo(() => [...new Set(shownAll.map((x) => x._open).filter((x): x is string => !!x))], [shownAll]);

  // The open row's page follows ‹ ›, so closing the window leaves you on that row.
  const { pageSize, onPageChange, page } = paged.pager;
  React.useEffect(() => {
    if (!open || !flat) return;
    const i = shownAll.findIndex((x) => x._open === open);
    if (i >= 0 && Math.floor(i / pageSize) !== page) onPageChange(Math.floor(i / pageSize));
  }, [open, flat, shownAll, pageSize, page, onPageChange]);

  // Opening from the report adds a history step, so the browser's Back closes the window; moving inside it doesn't.
  const pushed = React.useRef(false);
  const openRow = (ref: string) => { pushed.current = true; setOpen(ref, { history: "push", scroll: false }); };
  const move = React.useCallback((ref: string) => setOpen(ref, { history: "replace", scroll: false }), [setOpen]);
  const close = () => {
    if (pushed.current && typeof window !== "undefined" && window.history.length > 1) { pushed.current = false; window.history.back(); }
    else setOpen(null, { history: "replace", scroll: false });
  };
  React.useEffect(() => { if (!open) pushed.current = false; }, [open]);

  // Data bars on the last money column, so the eye finds the big numbers first.
  const barCol = [...cols].reverse().find((c) => c.type === "money")?.key;
  const max = barCol ? Math.max(...rows.filter((x) => !x._style).map((x) => Math.abs(toNumber(x[barCol] as string))), 1) : 1;
  const opens = rows.some((x) => x._open);

  // Headline totals: the report's own totals row, or for statements their total lines.
  const headline = React.useMemo(() => {
    const money = cols.filter((c) => c.type === "money" || c.type === "tonnes");
    // The last money column (usually the balance) leads; columns that add up to nothing are left out.
    const ranked = [...money].sort((a, b) => (b.key === barCol ? 1 : 0) - (a.key === barCol ? 1 : 0));
    const fromTotals = ranked.filter((c) => totals[c.key] != null && toNumber(totals[c.key] as string) !== 0).slice(0, 3)
      .map((c) => ({ label: `Total ${c.label.toLowerCase()}`, value: toNumber(totals[c.key] as string), type: c.type }));
    if (fromTotals.length) return fromTotals;
    const lastMoney = [...cols].reverse().find((c) => c.type === "money");
    if (!flat && lastMoney) return rows.filter((x) => x._style === "total").slice(-3).map((x) => ({ label: String(x[cols[0].key] ?? "Total"), value: toNumber(x[lastMoney.key] as string), type: "money" }));
    return [];
  }, [cols, rows, totals, flat, barCol]);

  const focusRow = (el: HTMLElement | null, dir: 1 | -1) => {
    const all = [...(el?.closest("tbody")?.querySelectorAll<HTMLElement>("tr[data-open]") ?? [])];
    const i = all.indexOf(el as HTMLElement);
    all[i + dir]?.focus();
  };
  const sortBy = (c: Col) => {
    if (!flat) return;
    setSort((s) => (!s || s.key !== c.key ? { key: c.key, dir: numeric(c.type) ? "desc" : "asc" } : s.dir === (numeric(c.type) ? "desc" : "asc") ? { key: c.key, dir: s.dir === "asc" ? "desc" : "asc" } : null));
  };
  const period = byDate ? { asAt } : { from, to };
  const applyPreset = (p: { from?: string; to: string }) => { if (byDate) setAsAt(p.to); else { setFrom(p.from ?? null); setTo(p.to); } };
  const activePreset = presets(byDate).find((p) => (byDate ? p.to === asAt : p.from === from && p.to === to))?.label;

  return (
    <div className="ap-workspace">
      <div className="frp-head">
        <Link href="/finance/reports" className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg print:hidden"><ChevronLeft className="size-4" />Reports</Link>
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div className="min-w-0">
            <p className="frp-eyebrow">{def?.group ?? "Report"}</p>
            <h1 className="frp-title">{r?.title ?? def?.title ?? "Report"}</h1>
            <p className="frp-sub">{r?.subtitle ?? def?.description}</p>
          </div>
          <div className="flex flex-wrap items-center gap-2 print:hidden">
            {can("EXPORTS") ? <Button disabled={params.includes("supplier") && !supplierId} onClick={() => download(`/api/v1/reports/${key}/export`, { ...query, format: "pdf" })}><FileText />PDF</Button> : null}
            {can("EXPORTS") ? <Button disabled={params.includes("supplier") && !supplierId} onClick={() => download(`/api/v1/reports/${key}/export`, { ...query, format: "csv" })}><Download />CSV</Button> : null}
            <Button variant="ghost" size="icon" aria-label="Print" onClick={() => window.print()}><Printer /></Button>
          </div>
        </div>
      </div>

      <div className="ap-toolbar frp-toolbar print:hidden">
        <div className="flex flex-wrap items-center gap-2">
          {params.includes("supplier") ? <NativeSelect aria-label="Supplier" value={supplierId} onChange={(e) => setSupplierId(e.target.value || null)} className="sm:w-64"><option value="">Choose supplier…</option>{(suppliers.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</NativeSelect> : null}
          {byDate ? <label className="frp-date"><span>As at</span><Input type="date" value={asAt} max={today()} onChange={(e) => setAsAt(e.target.value || null)} className="h-9 w-[160px]" aria-label="As at" /></label> : !params.length ? null : (
            <div className="frp-date">
              <Input type="date" value={from} onChange={(e) => setFrom(e.target.value || null)} className="h-9 w-[150px]" aria-label="From" /><span>to</span>
              <Input type="date" value={to} max={today()} onChange={(e) => setTo(e.target.value || null)} className="h-9 w-[150px]" aria-label="To" />
            </div>
          )}
          {byDate || params.includes("from") ? (
            <div className="frp-presets" role="group" aria-label="Quick periods">
              {presets(byDate).map((p) => <button key={p.label} type="button" className={cn("frp-preset", activePreset === p.label && "is-on")} onClick={() => applyPreset(p)}>{p.label}</button>)}
            </div>
          ) : null}
        </div>
        {flat && rows.length > 10 ? <SearchBox value={q} onChange={setQ} placeholder="Search this report" className="sm:w-64" /> : null}
      </div>

      {r && rows.length && (headline.length || flat) ? (
        <StatGrid cols={Math.min(4, headline.length + (flat ? 1 : 0)) as 2 | 3 | 4} className="print:hidden">
          {flat ? <StatCard label={q ? "Rows found" : "Rows"} value={shownAll.length} sub={q ? `of ${number(rows.length)}` : undefined} /> : null}
          {headline.map((h) => <StatCard key={h.label} label={h.label} value={h.value} money={h.type === "money"} suffix={h.type === "tonnes" ? " t" : undefined}
            decimals={h.type === "tonnes" ? 1 : undefined} tone={h.value < 0 ? "bad" : undefined} />)}
        </StatGrid>
      ) : null}

      {params.includes("supplier") && !supplierId ? <EmptyState title="Choose a supplier to view their statement" /> : report.error ? <EmptyState title="Report could not be loaded" description={report.error.message} /> : !r ? <Skeleton className="h-96" /> : !rows.length ? (
        <Card><EmptyState icon={<ChartColumn />} title="Nothing in this period" /></Card>
      ) : (
        <Card className={cn("frp-card overflow-hidden rounded-[18px] transition-opacity", report.isFetching && "opacity-70")}>
          <div className="max-h-[calc(100vh-300px)] overflow-auto scrollbar-thin print:max-h-none">
            <table className="frp-table w-full text-[13.5px]">
              <thead className="sticky top-0 z-10 bg-surface-2">
                <tr className="text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                  {cols.map((c) => {
                    const on = sort?.key === c.key;
                    return (
                      <th key={c.key} className={cn("whitespace-nowrap px-4 py-2.5", numeric(c.type) && "text-right")} aria-sort={on ? (sort!.dir === "asc" ? "ascending" : "descending") : undefined}>
                        {flat ? (
                          <button type="button" className={cn("frp-sort", numeric(c.type) && "is-num", on && "is-on")} onClick={() => sortBy(c)} title={`Sort by ${c.label.toLowerCase()}`}>
                            {c.label}{on ? (sort!.dir === "asc" ? <ArrowUp /> : <ArrowDown />) : <ArrowUpDown className="frp-sort-idle" />}
                          </button>
                        ) : c.label}
                      </th>
                    );
                  })}
                  {opens ? <th aria-hidden className="w-8" /> : null}
                </tr>
              </thead>
              <tbody>
                {shown.map((row, i) => {
                  const ref = row._open;
                  return (
                    <tr key={`${ref ?? ""}${i}`} data-open={ref ? "" : undefined} tabIndex={ref ? 0 : undefined}
                      onClick={ref ? () => openRow(ref) : undefined}
                      onKeyDown={ref ? (e) => {
                        if (e.key === "Enter" || e.key === " ") { e.preventDefault(); openRow(ref); }
                        if (e.key === "ArrowDown") { e.preventDefault(); focusRow(e.currentTarget, 1); }
                        if (e.key === "ArrowUp") { e.preventDefault(); focusRow(e.currentTarget, -1); }
                      } : undefined}
                      aria-label={ref ? `Open ${String(row[cols[0]?.key] ?? "row")}` : undefined}
                      className={cn("border-t border-border",
                        row._style === "heading" && "bg-surface",
                        row._style === "total" && "bg-surface-2 font-semibold text-ink",
                        !row._style && "frp-row", ref && "is-open", ref && ref === open && "is-current")}>
                      {cols.map((c, j) => (
                        <td key={c.key} className={cn("relative whitespace-nowrap px-4 py-2", numeric(c.type) && "text-right tabular",
                          row._style === "heading" && "pt-5 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted",
                          c.type === "text" && j === 0 && !row._style && "font-medium text-fg frp-first",
                          c.type === "money" && toNumber(row[c.key] as string) < 0 && "text-bad")}>
                          {c.key === barCol && !row._style && row[c.key] != null ? (
                            <span aria-hidden className="frp-databar" style={{ width: `calc(${(Math.abs(toNumber(row[c.key] as string)) / max) * 100}% - 8px)` }} />
                          ) : null}
                          <span className="relative">{cell(row[c.key], c.type)}</span>
                        </td>
                      ))}
                      {opens ? <td className="frp-go" aria-hidden>{ref ? <ChevronRight /> : null}</td> : null}
                    </tr>
                  );
                })}
                {flat && !shownAll.length ? <tr><td colSpan={cols.length + (opens ? 1 : 0)} className="px-4 py-10 text-center text-muted">No row matches "{q}".</td></tr> : null}
              </tbody>
              {Object.keys(totals).length && !q ? (
                <tfoot className="sticky bottom-0 bg-surface-2">
                  <tr className="border-t-2 border-border-strong font-semibold text-ink">
                    {cols.map((c, i) => <td key={c.key} className={cn("whitespace-nowrap px-4 py-3", numeric(c.type) && "text-right tabular")}>{i === 0 ? "Total" : cell(totals[c.key], c.type)}</td>)}
                    {opens ? <td /> : null}
                  </tr>
                </tfoot>
              ) : null}
            </table>
          </div>
          <div className="frp-foot print:hidden">
            {opens ? <span className="frp-hint"><MousePointerClick />Open any row · <kbd>↑</kbd><kbd>↓</kbd> move · <kbd>Enter</kbd> open</span> : <span />}
            {flat ? <Pagination {...paged.pager} sizes={[25, 50, 100]} /> : null}
          </div>
        </Card>
      )}

      <RecordWindow value={open} period={period} sequence={sequence} onOpen={move} onClose={close} />
    </div>
  );
}
