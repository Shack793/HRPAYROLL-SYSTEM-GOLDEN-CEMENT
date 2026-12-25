"use client";

import "@/components/payables/presentation.css";
import type { Definition, Report } from "@pms/api-client";
import { Button, Card, cn, date, EmptyState, Input, NativeSelect, money, number, Pagination, Skeleton, tonnes, toNumber, usePaged } from "@pms/ui";
import { ChartColumn, ChevronLeft, Download, FileSpreadsheet, Printer } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useParams } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { monthStart, today, matchesQuery, SearchBox } from "@/components/toolbar";
import { useCan } from "@/lib/me";
import { download, useApi } from "@/lib/api";

import type { Supplier } from "@/lib/types";

type Col = { key: string; label: string; type: string };
type Row = Record<string, string | number | null> & { _style?: string };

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

export default function ReportPage() {
  const can = useCan();
  const { key } = useParams<{ key: string }>();
  const defs = useApi<Definition[]>("/api/v1/reports");
  const def = defs.data?.find((d) => d.key === key);
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(monthStart()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [asAt, setAsAt] = useQueryState("asAt", parseAsString.withDefault(today()));
  const [supplierId, setSupplierId] = useQueryState("supplierId", parseAsString.withDefault(""));
  const suppliers = useApi<Supplier[]>(def?.params?.includes("supplier") ? "/api/v1/payables/suppliers" : null);
  const params = def?.params ?? [];
  const query = { ...(params.includes("asAt") ? { asAt } : { from, to }), ...(params.includes("supplier") ? { supplierId } : {}) };
  const report = useApi<Report>(def && (!params.includes("supplier") || supplierId) ? `/api/v1/reports/${key}` : null, query, { keepPrevious: true });
  const r = report.data;
  const cols = (r?.columns ?? []) as Col[];
  const rows = (r?.rows ?? []) as Row[];
  // Flat lists page; statements with headings and subtotals (income statement, balance sheet) stay whole.
  const flat = !rows.some((x) => x._style);
  const [q, setQ] = React.useState("");
  const found = flat ? rows.filter((row) => matchesQuery(q, ...cols.map((c) => row[c.key]))) : rows;
  const paged = usePaged(flat ? found : undefined, 25);
  const shown = flat ? paged.rows : rows;
  const totals = (r?.totals ?? {}) as Record<string, string | number | null>;
  // Data bars on the last money column, so the eye finds the big numbers first.
  const barCol = [...cols].reverse().find((c) => c.type === "money")?.key;
  const max = barCol ? Math.max(...rows.filter((x) => !x._style).map((x) => Math.abs(toNumber(x[barCol] as string))), 1) : 1;

  return (
    <div className="ap-workspace">
      <div>
        <Link href="/finance/reports" className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg print:hidden"><ChevronLeft className="size-4" />Reports</Link>
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div>
            <p className="mb-1 text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{def?.group}</p>
            <h1 className="text-[26px] font-semibold leading-tight">{r?.title ?? def?.title ?? "Report"}</h1>
            <p className="mt-1 text-[13.5px] text-muted">{r?.subtitle ?? def?.description}</p>
          </div>
          <div className="ap-toolbar w-full print:hidden">
            {params.includes("supplier") ? <NativeSelect aria-label="Supplier" value={supplierId} onChange={(e) => setSupplierId(e.target.value || null)}><option value="">Choose supplier…</option>{(suppliers.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</NativeSelect> : null}
            {flat && rows.length > 10 ? <SearchBox value={q} onChange={setQ} placeholder="Search this report" className="sm:w-56" /> : null}
            {params.includes("asAt") ? <Input type="date" value={asAt} max={today()} onChange={(e) => setAsAt(e.target.value || null)} className="h-9 w-[160px]" aria-label="As at" /> : !params.length ? null : (
              <div className="flex items-center gap-1.5 text-[13px] text-muted">
                <Input type="date" value={from} onChange={(e) => setFrom(e.target.value || null)} className="h-9 w-[150px]" aria-label="From" />to
                <Input type="date" value={to} max={today()} onChange={(e) => setTo(e.target.value || null)} className="h-9 w-[150px]" aria-label="To" />
              </div>
            )}
            {can("EXPORTS") ? <Button disabled={params.includes("supplier") && !supplierId} onClick={() => download(`/api/v1/reports/${key}/export`, { ...query, format: "xlsx" })}><FileSpreadsheet />Excel</Button> : null}
            {can("EXPORTS") ? <Button disabled={params.includes("supplier") && !supplierId} onClick={() => download(`/api/v1/reports/${key}/export`, { ...query, format: "csv" })}><Download />CSV</Button> : null}
            <Button variant="ghost" size="icon" aria-label="Print" onClick={() => window.print()}><Printer /></Button>
          </div>
        </div>
      </div>

      {params.includes("supplier") && !supplierId ? <EmptyState title="Choose a supplier to view their statement" /> : report.error ? <EmptyState title="Report could not be loaded" description={report.error.message} /> : !r ? <Skeleton className="h-96" /> : !rows.length ? (
        <Card><EmptyState icon={<ChartColumn />} title="Nothing in this period" /></Card>
      ) : (
        <Card className={cn("overflow-hidden rounded-[18px] transition-opacity", report.isFetching && "opacity-70")}>
          <div className="max-h-[calc(100vh-260px)] overflow-auto scrollbar-thin print:max-h-none">
            <table className="w-full text-[13.5px]">
              <thead className="sticky top-0 z-10 bg-surface-2">
                <tr className="text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                  {cols.map((c) => <th key={c.key} className={cn("whitespace-nowrap px-4 py-2.5", numeric(c.type) && "text-right")}>{c.label}</th>)}
                </tr>
              </thead>
              <tbody>
                {shown.map((row, i) => (
                  <tr key={i} className={cn("border-t border-border",
                    row._style === "heading" && "bg-surface",
                    row._style === "total" && "bg-surface-2 font-semibold text-ink",
                    !row._style && "hover:bg-surface-2")}>
                    {cols.map((c, j) => (
                      <td key={c.key} className={cn("relative whitespace-nowrap px-4 py-2", numeric(c.type) && "text-right tabular",
                        row._style === "heading" && "pt-5 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted",
                        c.type === "text" && j === 0 && !row._style && "font-medium text-fg")}>
                        {c.key === barCol && !row._style && row[c.key] != null ? (
                          <span aria-hidden className="absolute inset-y-1.5 right-2 rounded-[3px] bg-accent/10" style={{ width: `calc(${(Math.abs(toNumber(row[c.key] as string)) / max) * 100}% - 8px)` }} />
                        ) : null}
                        <span className="relative">{cell(row[c.key], c.type)}</span>
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
              {Object.keys(totals).length ? (
                <tfoot className="sticky bottom-0 bg-surface-2">
                  <tr className="border-t-2 border-border-strong font-semibold text-ink">
                    {cols.map((c, i) => <td key={c.key} className={cn("whitespace-nowrap px-4 py-3", numeric(c.type) && "text-right tabular")}>{i === 0 ? "Total" : cell(totals[c.key], c.type)}</td>)}
                  </tr>
                </tfoot>
              ) : null}
            </table>
          </div>
          {flat ? <Pagination {...paged.pager} sizes={[25, 50, 100]} className="print:hidden" /> : null}
        </Card>
      )}
    </div>
  );
}
