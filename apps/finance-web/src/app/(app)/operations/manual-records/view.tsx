"use client";

import { Badge, Button, Card, CardHeader, type ColumnDef, DataTable, Dialog, EmptyState, Field, Input, PageHeader, Segmented, Skeleton, StatCard, Textarea, dateTime, time, toNumber } from "@pms/ui";
import { Camera, CircleCheck, Download, Flag, GitCompareArrows, ListChecks, PencilLine, Scale, ShieldCheck } from "lucide-react";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OutcomeBadge, party, TicketSheet } from "@/components/operations/ticket-sheet";
import { DateRange, SearchBox, Toolbar, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type DuplicatePair, GROSS_REASON, kg, type ManualStats, OPERATION, OPS, signedKg, type Ticket } from "@/lib/operations";

/**
 * Manual records, SmartPort-style: every ticket logged by hand, voids and corrections, the reconciliation that finds a
 * hand-logged truck the weighbridge software sent again after an outage, and the supervisor's review of typed weights,
 * which never holds a truck up.
 */
export default function ManualRecords() {
  const can = useCan();
  const router = useRouter();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("records"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(today(-30)));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("ticket", parseAsString);
  const stats = useApi<ManualStats>(`${OPS}/weighbridge/manual/stats`, { from, to }, { refetchInterval: 30_000 });
  const list = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { source: "MANUAL", q: q || undefined, from, to, voided: true },
    { refetchInterval: 30_000, keepPrevious: true });
  const pairs = useApi<DuplicatePair[]>(tab === "reconcile" ? `${OPS}/weighbridge/manual/duplicates` : null, { from, to }, { refetchInterval: 60_000 });
  const reviewer = can("OPERATIONS_APPROVE");
  // Typed weights waiting for the supervisor, from the past year whatever the date range shows.
  const pending = useApi<Ticket[]>(reviewer ? `${OPS}/weighbridge/tickets` : null, { source: "MANUAL", review: "PENDING", from: today(-365), to: today() },
    { refetchInterval: 30_000 });
  const rows = list.data;

  const cols = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [
    { accessorKey: "ticketNo", header: "Weighing", cell: ({ row: { original: t } }) => (
      <div><p className={`font-mono text-[12.5px] font-semibold text-ink ${t.voidedAt ? "line-through" : ""}`}>{t.ticketNo}</p>
        <p className="text-[11.5px] text-faint">{dateTime(t.weighedAt)}</p></div>
    ) },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: t } }) => <div><p className="font-mono font-semibold text-ink">{t.vehicleReg}</p><p className="text-[11.5px] text-faint">{OPERATION[t.operation]}</p></div> },
    { accessorKey: "customerName", header: "For", cell: ({ row: { original: t } }) => <div className="min-w-0"><p className="truncate text-fg">{party(t)}</p><p className="truncate text-[11.5px] text-faint">{t.slipNo ?? t.material ?? ""}</p></div> },
    { accessorKey: "netKg", header: "Net", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="font-semibold tabular">{kg(t.netKg)}</span> },
    { accessorKey: "operatorName", header: "Logged by", cell: ({ row: { original: t } }) => (
      <div className="min-w-0"><p className="flex items-center gap-1.5 truncate text-fg">{t.operatorName ?? "—"}{t.hasPhoto ? <Camera className="size-3.5 shrink-0 text-accent" aria-label="Has a photo" /> : null}</p>
        {t.reason ? <p className="truncate text-[11.5px] text-faint">{t.reason}</p> : null}
        {t.grossReason ? <p className="truncate text-[11.5px] font-medium text-warn" title={t.grossNote ?? undefined}>{signedKg(t.grossDifferenceKg)} · {GROSS_REASON[t.grossReason]}</p> : null}</div>
    ) },
    { accessorKey: "outcome", header: "Did", cell: ({ row: { original: t } }) => t.voidedAt
      ? <div><Badge tone="neutral">Voided</Badge><p className="mt-0.5 max-w-[180px] truncate text-[11px] text-faint">{t.correctedBy ? `Replaced by ${t.correctedBy}` : t.voidReason}</p></div>
      : <div className="flex flex-col items-start gap-1">{t.reviewStatus === "REJECTED" ? <Badge tone="bad">Flagged</Badge> : <OutcomeBadge t={t} />}
        {t.reviewStatus === "PENDING" ? <Badge tone="warn" dot={false}>To review</Badge> : null}
        {t.correctsTicketNo ? <span className="text-[11px] text-faint">Corrects {t.correctsTicketNo}</span> : null}</div> },
  ], []);

  const csv = () => {
    const head = ["Weighing", "Weighed", "Truck", "Operation", "For", "Gross (kg)", "Tare (kg)", "Net (kg)", "Logged by", "Note", "Outcome", "Voided", "Corrects", "Replaced by"];
    const cell = (v: unknown) => { const s = v == null ? "" : String(v); const safe = /^[=+\-@]/.test(s) ? `'${s}` : s; return /[",\n]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe; };
    const lines = (rows ?? []).map((t) => [t.ticketNo, t.weighedAt, t.vehicleReg, OPERATION[t.operation], party(t), t.grossKg, t.tareKg, t.netKg, t.operatorName, t.reason,
      t.reviewStatus === "REJECTED" ? "FLAGGED" : t.outcome, t.voidedAt ? `Voided: ${t.voidReason}` : "", t.correctsTicketNo, t.correctedBy].map(cell).join(","));
    const blob = new Blob([[head.join(","), ...lines].join("\n")], { type: "text/csv;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = `manual-records-${from}-to-${to}.csv`;
    a.click();
    URL.revokeObjectURL(a.href);
  };

  const s = stats.data;
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Manual records"
        actions={<>
          <Button onClick={csv} disabled={!rows?.length}><Download />Export CSV</Button>
          {reviewer ? <GrossTolerance /> : null}
          {can("WEIGHBRIDGE_RECORD") ? <Button variant="primary" onClick={() => router.push("/operations/manual-entry")}><PencilLine />Manual entry</Button> : null}
        </>} />

      {!s ? <div className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-[150px] rounded-xl" />)}</div> : (
        <div className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          <StatCard label="Manual entries" value={toNumber(s.total)} />
          <StatCard label="Share of all weighings" value={toNumber(s.share_pct)} decimals={1} suffix="%" upIsGood={false} />
          <StatCard label="Net weighed by hand" value={toNumber(s.net_kg) / 1000} decimals={1} suffix="t" />
          <StatCard label="Voided" value={toNumber(s.voided)} upIsGood={false} />
        </div>
      )}

      {s && s.operators_top.length ? (
        <Card className="mb-5 p-4">
          <p className="mb-3 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Most active operators</p>
          <Bars rows={s.operators_top} />
        </Card>
      ) : null}

      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={tab} onChange={(v) => setTab(v === "records" ? null : v)} options={[
          { value: "records", label: <span className="flex items-center gap-1.5"><ListChecks className="size-4" />Records</span>, count: rows?.length },
          { value: "reconcile", label: <span className="flex items-center gap-1.5"><GitCompareArrows className="size-4" />Possible duplicates</span>, count: pairs.data?.length },
          ...(reviewer ? [{ value: "review", label: <span className="flex items-center gap-1.5"><ShieldCheck className="size-4" />To review</span>, count: pending.data?.length }] : []),
        ]} />
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} />
      </div>

      {tab === "review" && reviewer ? <Review rows={pending.data} loading={pending.isLoading} cols={cols} onOpen={(id) => setOpen(id)} />
        : tab === "reconcile" ? <Reconcile pairs={pairs.data} loading={pairs.isLoading} onOpen={(id) => setOpen(id)} /> : (
        <>
          <Toolbar>
            <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Weighing, truck, customer, supplier, operator" />
          </Toolbar>
          <Card>
            <DataTable columns={cols} data={rows} loading={list.isLoading} getRowId={(t) => t.id} onRowClick={(t) => setOpen(t.id)}
              rowClassName={(t: Ticket) => (t.voidedAt ? "opacity-60" : "")}
              empty={<EmptyState icon={<PencilLine />} title="No manual entries in this view" />} />
          </Card>
        </>
      )}

      <TicketSheet id={open} onClose={() => setOpen(null)} siblings={rows?.map((t) => t.id)} onNavigate={(id) => setOpen(id)} />
    </>
  );
}

/** Typed weights waiting for the supervisor: confirm them, or flag one with the reason. The truck has carried on meanwhile. */
function Review({ rows, loading, cols, onOpen }: { rows: Ticket[] | undefined; loading: boolean; cols: ColumnDef<Ticket, unknown>[]; onOpen: (id: string) => void }) {
  const [flag, setFlag] = React.useState<Ticket | null>(null);
  const [note, setNote] = React.useState("");
  const invalidate = [`${OPS}/weighbridge`];
  type Result = { ok: number; failed: number; results: { ok: boolean; error?: string }[] };
  const failures = (r: Result) => r.results.filter((x) => !x.ok && x.error).map((x) => x.error).join(" ");
  const confirm = useAction((ids: string[]) => api<Result>(`${OPS}/weighbridge/manual/review`, { body: { ids, decision: "APPROVED" } }), {
    success: (r) => r.failed ? `${r.ok} confirmed. ${failures(r)}` : `${r.ok} confirmed`, invalidate,
  });
  const reject = useAction(() => api<Result>(`${OPS}/weighbridge/manual/review`, { body: { ids: [flag?.id], decision: "REJECTED", note } }), {
    success: (r) => r.failed ? failures(r) : `${flag?.ticketNo} flagged`, invalidate, onSuccess: () => { setFlag(null); setNote(""); },
  });
  const columns = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [...cols.filter((c) => (c as { accessorKey?: string }).accessorKey !== "outcome"), {
    id: "review", header: "", cell: ({ row: { original: t } }) => (
      <div className="flex justify-end gap-1" onClick={(e) => e.stopPropagation()}>
        <Button size="sm" variant="soft" loading={confirm.isPending && confirm.variables?.length === 1 && confirm.variables[0] === t.id} onClick={() => confirm.mutate([t.id])}><CircleCheck />Confirm</Button>
        <Button size="sm" variant="ghost" onClick={() => setFlag(t)}><Flag />Flag</Button>
      </div>
    ),
  }], [cols, confirm]);
  return (
    <>
      <div className="mb-3 flex items-center justify-between gap-3">
        <p className="text-[13px] text-muted">Weights typed by hand. Trucks aren't held while they wait.</p>
        <Button variant="primary" disabled={!rows?.length} loading={confirm.isPending && (confirm.variables?.length ?? 0) > 1}
          onClick={() => confirm.mutate((rows ?? []).slice(0, 200).map((t) => t.id))}><CircleCheck />Confirm all</Button>
      </div>
      <Card>
        <DataTable columns={columns} data={rows} loading={loading} getRowId={(t) => t.id} onRowClick={(t) => onOpen(t.id)}
          empty={<EmptyState icon={<ShieldCheck />} title="Nothing to review" />} />
      </Card>
      <Dialog open={!!flag} onOpenChange={(o) => { if (!o) { setFlag(null); setNote(""); } }} title={`Flag ${flag?.ticketNo ?? ""}?`}
        description="It shows on the daily dispatch reconciliation. A truck still on site can't leave until it's corrected."
        footer={<><Button onClick={() => { setFlag(null); setNote(""); }}>Cancel</Button><Button variant="danger" disabled={note.trim().length < 3} loading={reject.isPending} onClick={() => reject.mutate(undefined)}>Flag weight</Button></>}>
        <Field label="Why"><Textarea autoFocus value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Tare 2 t lighter than this truck's usual weight" /></Field>
      </Dialog>
    </>
  );
}

function Bars({ rows }: { rows: { label: string; n: number }[] }) {
  const max = Math.max(1, ...rows.map((r) => toNumber(r.n)));
  return (
    <ul className="grid gap-2">
      {rows.slice(0, 5).map((r) => (
        <li key={r.label} className="grid grid-cols-[minmax(0,160px)_1fr_auto] items-center gap-3 text-[12.5px]">
          <span className="truncate text-fg">{r.label}</span>
          <span className="h-2 rounded-full bg-surface-3"><span className="block h-2 rounded-full bg-accent" style={{ width: `${(toNumber(r.n) * 100) / max}%` }} /></span>
          <span className="font-semibold tabular text-ink">{r.n}</span>
        </li>
      ))}
    </ul>
  );
}

/** Pairs a person should look at: the same truck logged by hand and sent by the scale (or logged twice) close together. */
function Reconcile({ pairs, loading, onOpen }: { pairs: DuplicatePair[] | undefined; loading: boolean; onOpen: (id: string) => void }) {
  if (loading || !pairs) return <Skeleton className="h-48" />;
  if (!pairs.length) {
    return <Card><EmptyState icon={<GitCompareArrows />} title="Nothing looks duplicated" /></Card>;
  }
  return (
    <Card>
      <CardHeader title="Possible duplicate weighings" />
      <ul className="divide-y divide-border border-t border-border">
        {pairs.map((p) => (
          <li key={`${p.manual_id}-${p.other_id}`} className="grid gap-3 px-5 py-4 lg:grid-cols-[auto_1fr_1fr_auto] lg:items-center">
            <Badge tone={p.confidence === "high" ? "bad" : p.confidence === "medium" ? "warn" : "neutral"}>{p.confidence === "high" ? "Likely duplicate" : p.confidence === "medium" ? "Possible" : "Unlikely"}</Badge>
            <Side title="Manual entry" no={p.manual_ticket_no} at={p.manual_at} net={p.manual_net} meta={[p.operator_name, p.reason].filter(Boolean).join(" · ")} onOpen={() => onOpen(p.manual_id)} />
            <Side title={p.other_source === "SCALE" ? "From the scale" : "Another manual entry"} no={p.other_ticket_no} at={p.other_at} net={p.other_net} meta={p.vehicle_reg} onOpen={() => onOpen(p.other_id)} />
            <p className="text-right text-[12px] text-muted">{p.minutes_apart} min apart{p.manual_net && p.other_net ? <><br />{kg(Math.abs(toNumber(p.manual_net) - toNumber(p.other_net)))} net difference</> : null}</p>
          </li>
        ))}
      </ul>
    </Card>
  );
}

function Side({ title, no, at, net, meta, onOpen }: { title: string; no: string; at: string; net: string | null; meta: string; onOpen: () => void }) {
  return (
    <button onClick={onOpen} className="rounded-xl border border-border bg-surface-2 px-3 py-2 text-left hover:border-border-strong">
      <p className="text-[11px] font-semibold uppercase tracking-[0.06em] text-faint">{title}</p>
      <p className="font-mono text-[13px] font-semibold text-ink">{no}</p>
      <p className="text-[12px] text-muted">{time(at)} · net {kg(net)} · {meta}</p>
    </button>
  );
}

/**
 * How far a loaded weight typed at the exit bridge may be from the expected one (empty weight plus the load) before the
 * operator must say why. The weighbridge supervisor and the operations supervisor set it.
 */
function GrossTolerance() {
  const current = useApi<{ toleranceKg: string }>(`${OPS}/weighbridge/manual/gross-tolerance`);
  const [open, setOpen] = React.useState(false);
  const [value, setValue] = React.useState("");
  const now = current.data ? Math.round(toNumber(current.data.toleranceKg)) : null;
  const typed = value.trim() === "" ? NaN : Number(value);
  const bad = !Number.isFinite(typed) || typed < 0 || typed > 2000;
  const save = useAction(() => api(`${OPS}/weighbridge/manual/gross-tolerance`, { method: "PUT", body: { toleranceKg: typed } }), {
    success: `Loaded-weight tolerance set to ±${typed.toLocaleString("en-GH")} kg`,
    invalidate: [`${OPS}/weighbridge`],
    onSuccess: () => setOpen(false),
  });
  return (
    <>
      <Button onClick={() => { setValue(now !== null ? String(now) : ""); setOpen(true); }} disabled={now === null} title="Loaded-weight tolerance at the exit bridge">
        <Scale />±{now !== null ? now.toLocaleString("en-GH") : "…"} kg</Button>
      <Dialog open={open} onOpenChange={setOpen} title="Loaded-weight tolerance"
        description="A loaded weight typed at the exit bridge further than this from the empty weight plus the load needs a reason. The truck still leaves; you review it here."
        footer={<><Button onClick={() => setOpen(false)}>Cancel</Button><Button variant="primary" disabled={bad || typed === now} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
        <Field label="Tolerance, kg either way" error={value && bad ? "Between 0 and 2,000 kg." : undefined}>
          <Input inputMode="numeric" value={value} onChange={(e) => setValue(e.target.value.replace(/[^0-9]/g, "").slice(0, 4))} autoFocus
            className="h-11 text-right text-[17px] font-semibold tabular" placeholder="100" />
        </Field>
        <p className="mt-2 text-[12px] text-muted">{Number.isFinite(typed) && !bad ? `About ${Math.max(1, Math.round(typed / 50))} bag${Math.round(typed / 50) === 1 ? "" : "s"} of 50 kg.` : " "}</p>
      </Dialog>
    </>
  );
}
