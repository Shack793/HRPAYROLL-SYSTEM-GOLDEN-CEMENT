"use client";

import { Badge, Button, Card, CardHeader, compactMoney, date, Dialog, EmptyState, Field, Input, Meter, NativeSelect, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { CalendarRange, ChevronLeft, ChevronRight, Target, UserRoundCheck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";

type Row = { officer_id: string; officer_name: string; target: string | null; tonnes: string; value: string; orders: number; distributors: number; active: number; activities: number };
type Member = { id: string; name: string; email: string };
type StandIn = { id: string; deputy_id: string; deputy_name: string; from_date: string; until_date: string; active: boolean };

function monthOf(d: string) { return `${d.slice(0, 7)}-01`; }
function shiftMonth(m: string, n: number) { const d = new Date(`${m}T12:00:00Z`); d.setUTCMonth(d.getUTCMonth() + n); return d.toISOString().slice(0, 7) + "-01"; }

/** Each officer's month against target, and the sales manager's stand-in while away. */
export default function Team() {
  const can = useCan();
  const me = useMe();
  const manager = can("SALES_APPROVE");
  const [month, setMonth] = useQueryState("month", parseAsString.withDefault(monthOf(today())));
  const team = useApi<Row[]>("/api/v1/sales/team", { month });
  const staff = useApi<Member[]>("/api/v1/sales/staff");
  const standIns = useApi<StandIn[]>("/api/v1/sales/stand-ins");
  const [editing, setEditing] = React.useState<Record<string, string>>({});
  const [naming, setNaming] = React.useState(false);
  const setTarget = useAction((a: { officerId: string; tonnes: number }) => api("/api/v1/sales/targets", { method: "PUT", body: { officerId: a.officerId, month, tonnes: a.tonnes } }),
    { success: "Target saved", invalidate: ["/api/v1/sales"], onSuccess: (_o, a) => setEditing((e) => { const n = { ...e }; delete n[a.officerId]; return n; }) });
  const end = useAction((id: string) => api(`/api/v1/sales/stand-ins/${id}/end`, { body: {} }), { success: "Stand-in ended", invalidate: ["/api/v1/sales/stand-ins"] });
  const label = new Date(`${month}T12:00:00Z`).toLocaleDateString("en-GB", { month: "long", year: "numeric" });
  // Officers without a row yet (no distributors and no target) can still be given a target.
  const rows: Row[] = [...(team.data ?? [])];
  for (const m of staff.data ?? []) if (m.id !== me.id && !rows.some((r) => r.officer_id === m.id)) rows.push({ officer_id: m.id, officer_name: m.name, target: null, tonnes: "0", value: "0", orders: 0, distributors: 0, active: 0, activities: 0 });
  const totalT = rows.reduce((s, r) => s + toNumber(r.tonnes), 0);
  const totalTarget = rows.reduce((s, r) => s + toNumber(r.target), 0);

  return (
    <>
      <PageHeader eyebrow="Sales" title="Team and targets" description={`${label}: tonnes sold by each officer's distributors against their target.`}
        actions={<div className="flex items-center gap-1.5">
          <Button size="icon" aria-label="Month before" onClick={() => setMonth(shiftMonth(month, -1))}><ChevronLeft /></Button>
          <span className="min-w-36 text-center text-[13.5px] font-medium text-fg">{label}</span>
          <Button size="icon" aria-label="Month after" onClick={() => setMonth(shiftMonth(month, 1))}><ChevronRight /></Button>
        </div>} />
      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_340px]">
        <Card className="overflow-hidden">
          <CardHeader title="Officers" description={`${totalT.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t of ${totalTarget.toLocaleString("en-GH")} t together`} />
          {!team.data ? <Skeleton className="m-5 h-40" /> : !rows.length ? <EmptyState icon={<Target />} title="No sales officers yet" /> : (
            <div className="overflow-x-auto">
              <table className="w-full text-[13px]">
                <thead><tr className="border-y border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                  <th className="px-5 py-2">Officer</th><th className="px-3 py-2">Against target</th><th className="px-3 py-2 text-right">Value</th><th className="px-3 py-2 text-right">Orders</th>
                  <th className="px-3 py-2 text-right">Ordering</th><th className="px-3 py-2 text-right">Calls and visits</th><th className="px-5 py-2 text-right">Target (t)</th>
                </tr></thead>
                <tbody>
                  {rows.map((r) => {
                    const tg = toNumber(r.target);
                    const pct = tg ? Math.round((toNumber(r.tonnes) / tg) * 100) : null;
                    return (
                      <tr key={r.officer_id} className="border-b border-border last:border-0">
                        <td className="px-5 py-3 font-medium text-fg">{r.officer_name}</td>
                        <td className="w-64 px-3 py-3"><div className="flex items-center gap-3"><Meter value={pct === null ? null : Math.min(100, pct)} className="flex-1" />
                          <span className="w-24 text-right tabular"><span className="font-semibold text-ink">{toNumber(r.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</span>{pct !== null ? <span className="text-faint"> {pct}%</span> : null}</span></div></td>
                        <td className="px-3 py-3 text-right tabular">{compactMoney(r.value)}</td>
                        <td className="px-3 py-3 text-right tabular">{r.orders}</td>
                        <td className="px-3 py-3 text-right tabular">{r.active}/{r.distributors}</td>
                        <td className="px-3 py-3 text-right tabular">{r.activities}</td>
                        <td className="px-5 py-3 text-right">
                          {manager ? (editing[r.officer_id] !== undefined ? (
                            <form className="flex justify-end gap-1.5" onSubmit={(e) => { e.preventDefault(); setTarget.mutate({ officerId: r.officer_id, tonnes: Number(editing[r.officer_id]) || 0 }); }}>
                              <Input autoFocus className="h-8 w-24 text-right" inputMode="numeric" value={editing[r.officer_id]} onChange={(e) => setEditing({ ...editing, [r.officer_id]: e.target.value.replace(/[^\d.]/g, "") })} />
                              <Button size="sm" variant="primary" type="submit" loading={setTarget.isPending}>Save</Button>
                            </form>
                          ) : <button type="button" className="tabular font-medium text-accent hover:underline" onClick={() => setEditing({ ...editing, [r.officer_id]: tg ? String(tg) : "" })}>{tg ? tg.toLocaleString("en-GH") : "Set"}</button>)
                            : <span className="tabular">{tg ? tg.toLocaleString("en-GH") : "—"}</span>}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </Card>
        <Card>
          <CardHeader title="Stand-in" description="Who decides orders while the sales manager is away" actions={manager ? <Button size="sm" onClick={() => setNaming(true)}><UserRoundCheck />Name one</Button> : null} />
          <ul className="grid gap-2 px-5 pb-5">
            {(standIns.data ?? []).map((s) => (
              <li key={s.id} className="flex items-center gap-3 rounded-lg border border-border p-3">
                <CalendarRange className="size-4 shrink-0 text-faint" />
                <div className="min-w-0 flex-1"><p className="text-[13px] font-medium text-fg">{s.deputy_name}</p><p className="text-[12px] text-muted">{date(s.from_date)} to {date(s.until_date)}</p></div>
                {s.active ? <Badge tone="good">Today</Badge> : s.until_date < today() ? <Badge>Past</Badge> : <Badge tone="accent">Coming</Badge>}
                {manager && s.until_date >= today() ? <Button size="sm" variant="ghost" onClick={() => end.mutate(s.id)}>End</Button> : null}
              </li>
            ))}
            {!standIns.data?.length ? <p className="text-[13px] text-muted">No stand-in named. While named, they see the approvals queue and decide orders (but never ones they took).</p> : null}
          </ul>
        </Card>
      </div>
      <StandInDialog open={naming} onClose={() => setNaming(false)} staff={(staff.data ?? []).filter((m) => m.id !== me.id)} />
    </>
  );
}

function StandInDialog({ open, onClose, staff }: { open: boolean; onClose: () => void; staff: Member[] }) {
  const [f, setF] = React.useState({ deputyId: "", from: today(), until: today(4) });
  React.useEffect(() => { if (open) setF({ deputyId: "", from: today(), until: today(4) }); }, [open]);
  const save = useAction(() => api("/api/v1/sales/stand-ins", { body: f }), { success: "Stand-in named", invalidate: ["/api/v1/sales/stand-ins"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Name a stand-in" description="They decide orders on these days. Up to a month at a time."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!f.deputyId} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Officer" className="sm:col-span-2"><NativeSelect value={f.deputyId} onChange={(e) => setF({ ...f, deputyId: e.target.value })}><option value="" disabled>Choose…</option>{staff.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}</NativeSelect></Field>
        <Field label="From"><Input type="date" value={f.from} min={today()} onChange={(e) => setF({ ...f, from: e.target.value })} /></Field>
        <Field label="Until"><Input type="date" value={f.until} min={f.from} onChange={(e) => setF({ ...f, until: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}
