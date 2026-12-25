"use client";

import type { TrialBalance } from "@pms/api-client";
import { Badge, Button, Card, cn, Input, money, PageHeader, Skeleton, toNumber, Segmented } from "@pms/ui";
import { CircleCheck, Download, FileText, TriangleExclamationPoint } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import { today, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { download, useApi } from "@/lib/api";

const ORDER = ["ASSET", "LIABILITY", "EQUITY", "REVENUE", "EXPENSE"];
const TITLE: Record<string, string> = { ASSET: "Assets", LIABILITY: "Liabilities", EQUITY: "Equity", REVENUE: "Revenue", EXPENSE: "Expenses" };

export default function TrialBalancePage() {
  const [asAt, setAsAt] = useQueryState("asAt", parseAsString.withDefault(today()));
  const { data, isLoading } = useApi<TrialBalance>("/api/v1/ledger/trial-balance", { asAt }, { keepPrevious: true });
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [type, setType] = useQueryState("type", parseAsString.withDefault(""));
  const rows = (data?.rows ?? []).filter((r) => (!type || r.type === type) && matchesQuery(q, r.code, r.name));
  const filtered = Boolean(q || type);

  return (
    <>
      <PageHeader title="Trial balance"
        actions={<div className="flex items-center gap-2">
          <Input type="date" value={asAt} max={today()} onChange={(e) => setAsAt(e.target.value || null)} className="h-9 w-[160px]" aria-label="As at" />
          <Button onClick={() => download("/api/v1/reports/trial-balance/export", { format: "pdf", asAt })}><FileText />PDF</Button>
          <Button onClick={() => download("/api/v1/reports/trial-balance/export", { format: "csv", asAt })}><Download />CSV</Button>
        </div>} />
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Account code or name" />
        <Segmented value={type} onChange={(v) => setType(v || null)} options={[{ value: "", label: "All" }, ...ORDER.map((t) => ({ value: t, label: TITLE[t] }))]} />
        {filtered ? <span className="text-[12.5px] text-muted">Totals cover the whole trial balance.</span> : null}
      </Toolbar>
      {isLoading || !data ? <Skeleton className="h-96" /> : (
        <Card className="overflow-hidden">
          <div className={cn("flex items-center gap-2 border-b border-border px-5 py-3 text-[13.5px]", data.balanced ? "bg-good-soft text-good" : "bg-bad-soft text-bad")}>
            {data.balanced ? <CircleCheck className="size-4" /> : <TriangleExclamationPoint className="size-4" />}
            {data.balanced ? `Balanced at ${money(data.totalDebit)}` : `Out of balance by ${money(Math.abs(toNumber(data.totalDebit) - toNumber(data.totalCredit)))}`}
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-[13.5px]">
              <thead className="sticky top-0 bg-surface-2">
                <tr className="text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                  <th className="w-24 px-5 py-2.5">Code</th><th className="px-3 py-2.5">Account</th><th className="w-44 px-3 py-2.5 text-right">Debit</th><th className="w-44 px-5 py-2.5 text-right">Credit</th>
                </tr>
              </thead>
              {ORDER.map((type) => {
                const group = rows.filter((r) => r.type === type && (toNumber(r.debit) || toNumber(r.credit)));
                if (!group.length) return null;
                const dr = group.reduce((s, r) => s + toNumber(r.debit), 0);
                const cr = group.reduce((s, r) => s + toNumber(r.credit), 0);
                return (
                  <tbody key={type}>
                    <tr className="border-t border-border bg-surface"><td colSpan={4} className="px-5 pb-1 pt-4 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">{TITLE[type]}</td></tr>
                    {group.map((r) => (
                      <tr key={r.code} className="hover:bg-surface-2">
                        <td className="px-5 py-1.5 font-mono text-[12.5px] text-muted">{r.code}</td>
                        <td className="px-3 py-1.5"><Link textOnly href={`/finance/ledger/accounts?open=${r.code}`} className="text-fg hover:text-accent">{r.name}</Link></td>
                        <td className="px-3 py-1.5 text-right tabular">{toNumber(r.debit) ? money(r.debit, { symbol: false }) : ""}</td>
                        <td className="px-5 py-1.5 text-right tabular">{toNumber(r.credit) ? money(r.credit, { symbol: false }) : ""}</td>
                      </tr>
                    ))}
                    <tr className="text-[12.5px] text-muted"><td /><td className="px-3 py-1.5">Total {TITLE[type].toLowerCase()}</td>
                      <td className="border-t border-border px-3 py-1.5 text-right tabular">{dr ? money(dr, { symbol: false }) : ""}</td>
                      <td className="border-t border-border px-5 py-1.5 text-right tabular">{cr ? money(cr, { symbol: false }) : ""}</td></tr>
                  </tbody>
                );
              })}
              <tfoot>
                <tr className="border-t-2 border-border-strong bg-surface-2 text-[14.5px] font-semibold text-ink">
                  <td className="px-5 py-3" colSpan={2}>Total <Badge tone={data.balanced ? "good" : "bad"} className="ml-2">{data.balanced ? "Balanced" : "Out of balance"}</Badge></td>
                  <td className="px-3 py-3 text-right tabular">{money(data.totalDebit)}</td>
                  <td className="px-5 py-3 text-right tabular">{money(data.totalCredit)}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        </Card>
      )}
    </>
  );
}
