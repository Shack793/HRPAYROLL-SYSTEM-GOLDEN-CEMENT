"use client";

import { Badge, Button, Card, CardHeader, type ColumnDef, DataTable, EmptyState, PageHeader, Segmented, Skeleton, StatCard, dateTime, time, toNumber } from "@pms/ui";
import { Ban, Camera, Check, ClipboardCheck, Download, GitCompareArrows, ListChecks, PencilLine, Percent, X } from "lucide-react";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { OutcomeBadge, party, TicketSheet } from "@/components/operations/ticket-sheet";
import { DateRange, SearchBox, Toolbar, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import { type DuplicatePair, kg, type ManualStats, OPERATION, OPS, REVIEW, type Ticket, tonnesOf } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/**
 * Manual records, SmartPort-style: every ticket logged by hand, the supervisor's review (one or a backlog at once), voids and
 * corrections, and the reconciliation that finds a hand-logged truck the weighbridge software sent again after an outage.
 */
export default function ManualRecords() {
  const can = useCan();
  const me = useMe();
  const router = useRouter();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("records"));
  const [review, setReview] = useQueryState("review", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(today(-30)));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("ticket", parseAsString);
  const [selected, setSelected] = React.useState<Set<string>>(new Set());
  const [rejecting, setRejecting] = React.useState(false);
  const stats = useApi<ManualStats>(`${OPS}/weighbridge/manual/stats`, { from, to }, { refetchInterval: 30_000 });
  const list = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { source: "MANUAL", review: review || undefined, q: q || undefined, from, to, voided: true },
    { refetchInterval: 30_000, keepPrevious: true });
  const pairs = useApi<DuplicatePair[]>(tab === "reconcile" ? `${OPS}/weighbridge/manual/duplicates` : null, { from, to }, { refetchInterval: 60_000 });
  const approver = can("OPERATIONS_APPROVE");
  const rows = list.data;
  const chosen = (rows ?? []).filter((t) => selected.has(t.id) && !t.voidedAt && t.reviewStatus !== "APPROVED" && t.operatorId !== me.id);

  const decide = useAction((x: { decision: "APPROVED" | "REJECTED"; note: string | null }) =>
    api<{ ok: number; failed: number; results: { ok: boolean; error?: string; ticketNo?: string }[] }>(`${OPS}/weighbridge/manual/review`,
      { body: { ids: chosen.map((t) => t.id), decision: x.decision, note: x.note } }),
  { success: (r, x) => `${r.ok} ${r.ok === 1 ? "entry" : "entries"} ${x.decision === "APPROVED" ? "approved" : "rejected"}${r.failed ? ` · ${r.failed} not: ${r.results.filter((y) => !y.ok).map((y) => y.error).join("; ")}` : ""}`,
    invalidate, onSuccess: () => setSelected(new Set()) });

  const cols = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [
    { accessorKey: "ticketNo", header: "Ticket", cell: ({ row: { original: t } }) => (
      <div><p className={`font-mono text-[12.5px] font-semibold text-ink ${t.voidedAt ? "line-through" : ""}`}>{t.ticketNo}</p>
        <p className="text-[11.5px] text-faint">{dateTime(t.weighedAt)}</p></div>
    ) },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: t } }) => <div><p className="font-mono font-semibold text-ink">{t.vehicleReg}</p><p className="text-[11.5px] text-faint">{OPERATION[t.operation]}</p></div> },
    { accessorKey: "customerName", header: "For", cell: ({ row: { original: t } }) => <div className="min-w-0"><p className="truncate text-fg">{party(t)}</p><p className="truncate text-[11.5px] text-faint">{t.slipNo ?? t.material ?? ""}</p></div> },
    { accessorKey: "netKg", header: "Net", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="font-semibold tabular">{kg(t.netKg)}</span> },
    { accessorKey: "reason", header: "Reason", cell: ({ row: { original: t } }) => (
      <div className="min-w-0"><p className="flex items-center gap-1.5 truncate text-fg">{t.reason}{t.hasPhoto ? <Camera className="size-3.5 shrink-0 text-accent" aria-label="Has a photo" /> : null}</p>
        <p className="truncate text-[11.5px] text-faint">{t.operatorName}{t.supervisor ? ` · authorised by ${t.supervisor}` : ""}</p></div>
    ) },
    { accessorKey: "reviewStatus", header: "Review", cell: ({ row: { original: t } }) => t.voidedAt
      ? <div><Badge tone="neutral">Voided</Badge><p className="mt-0.5 max-w-[180px] truncate text-[11px] text-faint">{t.correctedBy ? `Replaced by ${t.correctedBy}` : t.voidReason}</p></div>
      : <div className="flex flex-col items-start gap-1">{t.reviewStatus ? <Badge tone={REVIEW[t.reviewStatus][1]}>{REVIEW[t.reviewStatus][0]}</Badge> : null}
        {t.correctsTicketNo ? <span className="text-[11px] text-faint">Corrects {t.correctsTicketNo}</span> : t.reviewedName ? <span className="text-[11px] text-faint">{t.reviewedName}</span> : null}</div> },
    { accessorKey: "outcome", header: "Did", cell: ({ row: { original: t } }) => <OutcomeBadge t={t} /> },
  ], []);

  const csv = () => {
    const head = ["Ticket", "Weighed", "Truck", "Operation", "For", "Gross (kg)", "Tare (kg)", "Net (kg)", "Reason", "Supervisor", "Logged by", "Review", "Reviewed by", "Outcome", "Voided", "Corrects", "Replaced by"];
    const cell = (v: unknown) => { const s = v == null ? "" : String(v); const safe = /^[=+\-@]/.test(s) ? `'${s}` : s; return /[",\n]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe; };
    const lines = (rows ?? []).map((t) => [t.ticketNo, t.weighedAt, t.vehicleReg, OPERATION[t.operation], party(t), t.grossKg, t.tareKg, t.netKg, t.reason, t.supervisor, t.operatorName,
      t.reviewStatus, t.reviewedName, t.outcome, t.voidedAt ? `Voided: ${t.voidReason}` : "", t.correctsTicketNo, t.correctedBy].map(cell).join(","));
    const blob = new Blob([[head.join(","), ...lines].join("\n")], { type: "text/csv;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = `manual-records-${from}-to-${to}.csv`;
    a.click();
    URL.revokeObjectURL(a.href);
  };

  const s = stats.data;
  const topReason = s?.reasons[0];
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Manual records"
        actions={<>
          <Button onClick={csv} disabled={!rows?.length}><Download />Export CSV</Button>
          {can("WEIGHBRIDGE_RECORD") ? <Button variant="primary" onClick={() => router.push("/operations/manual-entry")}><PencilLine />Manual entry</Button> : null}
        </>} />

      {!s ? <div className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-[150px] rounded-xl" />)}</div> : (
        <div className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          <StatCard label="Manual entries" icon={<PencilLine />} value={toNumber(s.total)} />
          <StatCard label="Share of all tickets" icon={<Percent />} value={toNumber(s.share_pct)} decimals={1} suffix="%" upIsGood={false} />
          <StatCard label="Awaiting review" icon={<ClipboardCheck />} value={toNumber(s.pending_all)} upIsGood={false} onNavigate={() => { setTab(null); setReview("PENDING"); }} href="#review" />
          <StatCard label="Voided" icon={<Ban />} value={toNumber(s.voided)} upIsGood={false} />
        </div>
      )}

      {s && (s.reasons.length || s.operators_top.length) ? (
        <div className="mb-5 grid gap-4 lg:grid-cols-2">
          <Card className="p-4">
            <p className="mb-3 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Why by hand{topReason ? ` · mostly ${topReason.label.toLowerCase()}` : ""}</p>
            <Bars rows={s.reasons} />
          </Card>
          <Card className="p-4">
            <p className="mb-3 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Most active operators</p>
            <Bars rows={s.operators_top} />
          </Card>
        </div>
      ) : null}

      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={tab} onChange={(v) => setTab(v === "records" ? null : v)} options={[
          { value: "records", label: <span className="flex items-center gap-1.5"><ListChecks className="size-4" />Records</span>, count: rows?.length },
          { value: "reconcile", label: <span className="flex items-center gap-1.5"><GitCompareArrows className="size-4" />Possible duplicates</span>, count: pairs.data?.length },
        ]} />
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} />
      </div>

      {tab === "reconcile" ? <Reconcile pairs={pairs.data} loading={pairs.isLoading} onOpen={(id) => setOpen(id)} /> : (
        <>
          <Toolbar>
            <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Ticket, truck, customer, supplier, operator" />
            <Segmented value={review || "ALL"} onChange={(v) => setReview(v === "ALL" ? null : v)} options={[
              { value: "ALL", label: "All" }, { value: "PENDING", label: "Awaiting review", count: s?.pending_all }, { value: "APPROVED", label: "Approved" }, { value: "REJECTED", label: "Rejected" },
            ]} />
          </Toolbar>
          {approver && chosen.length ? (
            <div id="review" className="mb-3 flex flex-wrap items-center gap-3 rounded-xl border border-accent/30 bg-accent-soft px-4 py-2.5">
              <span className="text-[13px] font-medium text-accent-ink">{chosen.length} selected</span>
              <div className="flex-1" />
              <Button size="sm" variant="primary" loading={decide.isPending} onClick={() => decide.mutate({ decision: "APPROVED", note: null })}><Check />Approve</Button>
              <Button size="sm" onClick={() => setRejecting(true)}><X />Reject</Button>
              <Button size="sm" variant="ghost" onClick={() => setSelected(new Set())}>Clear</Button>
            </div>
          ) : null}
          <Card>
            <DataTable columns={cols} data={rows} loading={list.isLoading} getRowId={(t) => t.id} onRowClick={(t) => setOpen(t.id)}
              selectable={approver} selected={selected} onSelectedChange={setSelected} rowClassName={(t: Ticket) => (t.voidedAt ? "opacity-60" : "")}
              empty={<EmptyState icon={<PencilLine />} title="No manual entries in this view" />} />
          </Card>
        </>
      )}

      <ConfirmDialog open={rejecting} onClose={() => setRejecting(false)} title={`Reject ${chosen.length} ${chosen.length === 1 ? "entry" : "entries"}`}
        description="They stay on record as not accepted. Correct or void each once you know what happened." action="Reject" danger note="required" noteLabel="Why"
        onConfirm={(note) => decide.mutateAsync({ decision: "REJECTED", note })} />
      <TicketSheet id={open} onClose={() => setOpen(null)} siblings={rows?.map((t) => t.id)} onNavigate={(id) => setOpen(id)} />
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
            <Side title="Manual entry" no={p.manual_ticket_no} at={p.manual_at} net={p.manual_net} meta={`${p.operator_name ?? ""} · ${p.reason ?? ""}`} onOpen={() => onOpen(p.manual_id)} />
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
