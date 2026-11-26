"use client";
import { matchesQuery, SearchBox } from "@/components/toolbar";
import { Can } from "@/components/can";

import {
  Badge, Button, Card, CardHeader, cn, compactMoney, dateTime, Dialog, EmptyState, Field, humanize, Input, money, NativeSelect, PageHeader,
  Skeleton, StatCard, StatusBadge, toNumber, Segmented,
} from "@pms/ui";
import { PiggyBank, Plus, Save, Send, Target, TrendingDown, TrendingUp } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Budget = { id: string; fiscal_year: number; name: string; version: number; status: string; created_name: string; created_at: string; approved_name: string | null; approved_at: string | null; total: string; accounts: number };
type Variance = { budget: string; actual: string; year: number; through: string; budgetId: string | null; rows: { account_code: string; name: string; type: string; budget: string; actual: string; variance: string; variancePct: string | null; favourable: boolean }[] };
type Detail = Budget & { lines: { accountCode: string; accountName: string; type: string; months: string[]; total: string }[] };

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

export default function BudgetsPage() {
  const can = useCan();
  const budgets = useApi<Budget[]>("/api/v1/budgets");
  const years = [...new Set((budgets.data ?? []).map((b) => b.fiscal_year))].sort().reverse();
  const [year, setYear] = React.useState<number | null>(null);
  const y = year ?? years[0] ?? new Date().getFullYear();
  const variance = useApi<Variance>("/api/v1/budgets/variance", { year: y });
  const [kind, setKind] = React.useState("");
  const [q, setQ] = React.useState("");
  const [open, setOpen] = React.useState<string | null>(null);
  const [creating, setCreating] = React.useState(false);
  const v = variance.data;
  const revenue = (v?.rows ?? []).filter((r) => r.type === "REVENUE");
  const expense = (v?.rows ?? []).filter((r) => r.type === "EXPENSE");
  const sum = (rs: Variance["rows"], k: "budget" | "actual") => rs.reduce((s, r) => s + toNumber(r[k]), 0);

  return (
    <>
      <PageHeader title="Budgets"
        actions={<div className="flex gap-2">
          <NativeSelect value={String(y)} onChange={(e) => setYear(Number(e.target.value))} className="h-9 w-28" aria-label="Year">{(years.length ? years : [y]).map((x) => <option key={x}>{x}</option>)}</NativeSelect>
          {can("BUDGETS_EDIT") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />New budget</Button> : null}
        </div>} />

      {v ? (
        <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          <StatCard label={`Revenue to ${v.through}`} icon={<TrendingUp />} prefix="GH₵" value={sum(revenue, "actual")} sub={`budget ${compactMoney(sum(revenue, "budget"))}`}
            delta={sum(revenue, "budget") ? ((sum(revenue, "actual") - sum(revenue, "budget")) / sum(revenue, "budget")) * 100 : null} deltaLabel="against budget" />
          <StatCard label={`Costs to ${v.through}`} icon={<TrendingDown />} prefix="GH₵" value={sum(expense, "actual")} sub={`budget ${compactMoney(sum(expense, "budget"))}`} upIsGood={false}
            delta={sum(expense, "budget") ? ((sum(expense, "actual") - sum(expense, "budget")) / sum(expense, "budget")) * 100 : null} deltaLabel="against budget" />
          <StatCard label="Contribution" icon={<Target />} prefix="GH₵" value={sum(revenue, "actual") - sum(expense, "actual")} sub={`budget ${compactMoney(sum(revenue, "budget") - sum(expense, "budget"))}`} />
          <StatCard label="Budget for the year" icon={<PiggyBank />} prefix="GH₵" value={toNumber((budgets.data ?? []).find((b) => b.id === v.budgetId)?.total)} sub={v.budgetId ? "approved" : "no approved budget"} />
        </div>
      ) : null}

      <div className="grid gap-4 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader title="Budget against actual" description={v ? `January to ${v.through}` : undefined}
            actions={<Segmented value={kind} onChange={setKind} options={[{ value: "", label: "All" }, { value: "REVENUE", label: "Revenue" }, { value: "EXPENSE", label: "Costs" }]} />} />
          <div className="px-5 pb-3"><SearchBox value={q} onChange={setQ} placeholder="Account code or name" className="sm:w-full" /></div>
          <div className="grid gap-4 px-5 pb-5">
            {!v ? <Skeleton className="h-64" /> : !v.rows.length ? <EmptyState icon={<Target />} title={`No approved budget for ${y}`} /> : v.rows.filter((r) => (!kind || r.type === kind) && matchesQuery(q, r.account_code, r.name)).map((r) => {
              const b = toNumber(r.budget);
              const a = toNumber(r.actual);
              const max = Math.max(b, a, 1);
              return (
                <div key={r.account_code} className="grid gap-1.5">
                  <div className="flex items-baseline justify-between gap-3 text-[13px]">
                    <Link textOnly href={`/ledger/accounts?open=${r.account_code}`} className="truncate text-fg hover:text-accent"><span className="font-mono text-[11.5px] text-faint">{r.account_code}</span> {r.name}</Link>
                    <span className="flex items-baseline gap-2"><span className="tabular text-ink">{compactMoney(a)}</span><span className="text-[11.5px] text-faint">of {compactMoney(b)}</span>
                      <Badge tone={r.favourable ? "good" : "bad"} dot={false}>{r.variancePct == null ? "—" : `${toNumber(r.variancePct) > 0 ? "+" : ""}${toNumber(r.variancePct).toFixed(1)}%`}</Badge></span>
                  </div>
                  <div className="relative h-2 rounded-full bg-surface-3">
                    <div className="absolute inset-y-0 left-0 rounded-full transition-[width] duration-700" style={{ width: `${(a / max) * 100}%`, background: r.type === "REVENUE" ? "var(--chart-1)" : "var(--chart-3)" }} />
                    <div className="absolute -top-0.5 h-3 w-0.5 rounded bg-ink" style={{ left: `calc(${(b / max) * 100}% - 1px)` }} title={`Budget ${money(b)}`} />
                  </div>
                </div>
              );
            })}
            {v?.rows.length ? <p className="text-[11.5px] text-faint">Bars show actual; the black tick is the budget to date.</p> : null}
          </div>
        </Card>
        <Card>
          <CardHeader title="Versions" />
          <div className="grid gap-1 px-3 pb-3">
            {(budgets.data ?? []).map((b) => (
              <button key={b.id} type="button" onClick={() => setOpen(b.id)} className="flex items-center gap-3 rounded-lg px-2.5 py-2.5 text-left hover:bg-surface-2">
                <div className="min-w-0 flex-1"><p className="truncate text-[13.5px] font-medium text-fg">{b.name} <span className="text-faint">v{b.version}</span></p>
                  <p className="text-[12px] text-faint">{b.fiscal_year} · {b.accounts} accounts · {b.approved_name ? `approved by ${b.approved_name}` : `by ${b.created_name}`}</p></div>
                <StatusBadge status={b.status} />
                <span className="text-[13px] font-semibold tabular">{compactMoney(b.total)}</span>
              </button>
            ))}
            {!budgets.data?.length ? <p className="px-2 py-4 text-[13px] text-muted">No budgets yet.</p> : null}
          </div>
        </Card>
      </div>
      <BudgetDialog id={open} onClose={() => setOpen(null)} />
      <Can any={["BUDGETS_EDIT"]}><CreateDialog open={creating} onClose={() => setCreating(false)} budgets={budgets.data ?? []} onCreated={setOpen} /></Can>
    </>
  );
}

function BudgetDialog({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const { data } = useApi<Detail>(id ? `/api/v1/budgets/${id}` : null);
  const [grid, setGrid] = React.useState<Record<string, string[]>>({});
  React.useEffect(() => { if (data) setGrid(Object.fromEntries(data.lines.map((l) => [l.accountCode, l.months.map((m) => String(toNumber(m)))]))); }, [data]);
  const editable = data?.status === "DRAFT" && can("BUDGETS_EDIT");
  const save = useAction(() => api(`/api/v1/budgets/${id}/lines`, { method: "PUT", body: Object.entries(grid).map(([accountCode, months]) => ({ accountCode, months: months.map((m) => toNumber(m).toFixed(2)) })) }), { success: "Budget saved", invalidate: ["/api/v1/budgets"] });
  const submit = useAction(() => api(`/api/v1/budgets/${id}/submit`, { method: "POST" }), { success: "Sent to the finance manager for approval", invalidate: ["/api/v1/budgets", "/api/v1/approvals"], onSuccess: onClose });
  const total = Object.values(grid).flat().reduce((s, v) => s + toNumber(v), 0);
  return (
    <Dialog open={!!id} onOpenChange={(o) => !o && onClose()} className="max-w-[min(1200px,calc(100vw-32px))]"
      title={data ? <span className="flex items-center gap-2.5">{data.name} v{data.version} <StatusBadge status={data.status} /></span> : "Budget"}
      description={data ? `${data.fiscal_year} · ${data.created_name}, ${dateTime(data.created_at)}${data.approved_name ? ` · approved by ${data.approved_name}` : ""}` : undefined}
      footer={editable ? <>
        <span className="mr-auto self-center text-[13px] text-muted">Total <span className="font-semibold text-fg tabular">{money(total)}</span></span>
        <Button loading={save.isPending} onClick={() => save.mutate(undefined)}><Save />Save</Button>
        <Button variant="primary" loading={submit.isPending} onClick={() => save.mutateAsync(undefined).then(() => submit.mutate(undefined))}><Send />Submit for approval</Button>
      </> : undefined}>
      {!data ? <Skeleton className="h-64" /> : (
        <div className="overflow-x-auto">
          <table className="w-full text-[12.5px]">
            <thead><tr className="text-left text-[11px] font-semibold uppercase tracking-[0.06em] text-faint"><th className="sticky left-0 bg-surface py-2 pr-3">Account</th>{MONTHS.map((m) => <th key={m} className="px-1 py-2 text-right">{m}</th>)}<th className="py-2 pl-3 text-right">Year</th></tr></thead>
            <tbody>
              {data.lines.map((l) => (
                <tr key={l.accountCode} className="border-t border-border">
                  <td className="sticky left-0 bg-surface py-1.5 pr-3"><p className="whitespace-nowrap font-medium text-fg">{l.accountName}</p><p className="font-mono text-[11px] text-faint">{l.accountCode} · {humanize(l.type)}</p></td>
                  {(grid[l.accountCode] ?? l.months).map((m, i) => (
                    <td key={i} className="px-0.5 py-1">
                      {editable ? <input value={m} inputMode="decimal" aria-label={`${l.accountName} ${MONTHS[i]}`}
                        onChange={(e) => setGrid((g) => ({ ...g, [l.accountCode]: (g[l.accountCode] ?? []).map((x, j) => (j === i ? e.target.value.replace(/[^0-9.]/g, "") : x)) }))}
                        className="h-8 w-[84px] rounded-md border border-border bg-surface px-1.5 text-right tabular outline-none focus:border-accent" />
                        : <span className="block w-[84px] text-right tabular text-muted">{compactMoney(m, false)}</span>}
                    </td>
                  ))}
                  <td className={cn("py-1.5 pl-3 text-right font-semibold tabular")}>{compactMoney((grid[l.accountCode] ?? l.months).reduce((s, v) => s + toNumber(v), 0), false)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Dialog>
  );
}

function CreateDialog({ open, onClose, budgets, onCreated }: { open: boolean; onClose: () => void; budgets: Budget[]; onCreated: (id: string) => void }) {
  const [year, setYear] = React.useState(String(new Date().getFullYear() + 1));
  const [name, setName] = React.useState("Operating budget");
  const [copy, setCopy] = React.useState("");
  const m = useAction(() => api<{ id: string }>("/api/v1/budgets", { body: { fiscalYear: Number(year), name: `${name} ${year}`, copyFrom: copy || null } }), {
    success: "Draft budget created", invalidate: ["/api/v1/budgets"], onSuccess: (b) => { onClose(); onCreated(b.id); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="New budget"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}>Create draft</Button></>}>
      <div className="grid gap-4 sm:grid-cols-[120px_1fr]">
        <Field label="Year"><Input value={year} inputMode="numeric" onChange={(e) => setYear(e.target.value)} /></Field>
        <Field label="Name"><Input value={name} onChange={(e) => setName(e.target.value)} /></Field>
        <Field label="Start from" className="sm:col-span-2"><NativeSelect value={copy} onChange={(e) => setCopy(e.target.value)}><option value="">Empty</option>{budgets.map((b) => <option key={b.id} value={b.id}>{b.name} v{b.version}</option>)}</NativeSelect></Field>
      </div>
    </Dialog>
  );
}
