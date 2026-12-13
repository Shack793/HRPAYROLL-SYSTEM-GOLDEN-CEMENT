"use client";

import { Badge, Button, Card, cn, type ColumnDef, DataTable, EmptyState, NativeSelect, PageHeader, Segmented, time } from "@pms/ui";
import { BookCheck, PencilLine, Scale } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { BridgesBoardCard } from "@/components/operations/bridges";
import { WeighbridgeStats, useWeighbridgeSummary } from "@/components/operations/live-stats";
import { OutcomeBadge, party, SourceBadge, TicketSheet } from "@/components/operations/ticket-sheet";
import { DateRange, SearchBox, Toolbar, today } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { kg, OPERATION, OPS, REVIEW, type Ticket, type WeighbridgeSummary } from "@/lib/operations";

/**
 * The weighbridge's live feed, SmartPort-style: the entry and exit bridges side by side, then every ticket from the weighbridge
 * software and Manual entry, with what each one did: weighed a cement truck in, dispatched and billed it, received material,
 * or why it couldn't yet.
 */
export default function Weighbridge() {
  const can = useCan();
  const router = useRouter();
  const [operation, setOperation] = useQueryState("operation", parseAsString.withDefault("ALL"));
  const [source, setSource] = useQueryState("source", parseAsString.withDefault(""));
  const [outcome, setOutcome] = useQueryState("outcome", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(today()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("ticket", parseAsString);
  const summary = useWeighbridgeSummary();
  const list = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, {
    operation: operation === "ALL" ? undefined : operation, source: source || undefined, outcome: outcome || undefined, q: q || undefined, from, to,
  }, { refetchInterval: 15_000, keepPrevious: true });

  const cols = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [
    { accessorKey: "ticketNo", header: "Weighing", cell: ({ row: { original: t } }) => (
      <div><p className={`font-mono text-[12.5px] font-medium text-ink ${t.voidedAt ? "line-through opacity-60" : ""}`}>{t.ticketNo}</p>
        <p className="flex items-center gap-2 text-[11.5px] text-faint">{time(t.weighedAt)}<SourceBadge t={t} /></p></div>
    ) },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: t } }) => (
      <div><p className="font-mono text-[13px] font-semibold text-ink">{t.vehicleReg}</p><p className="text-[11.5px] text-faint">{t.driverName ?? OPERATION[t.operation]}</p></div>
    ) },
    { accessorKey: "customerName", header: "For", cell: ({ row: { original: t } }) => (
      <div className="min-w-0"><p className="truncate text-fg">{party(t)}</p>
        <p className="truncate text-[11.5px] text-faint">{OPERATION[t.operation]} · {t.operation === "DISPATCH" ? [t.product, t.slipNo].filter(Boolean).join(" · ") : [t.material, t.waybillNo].filter(Boolean).join(" · ")}</p></div>
    ) },
    { accessorKey: "grossKg", header: "Gross", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular text-muted">{kg(t.grossKg)}</span> },
    { accessorKey: "tareKg", header: "Tare", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular text-muted">{kg(t.tareKg)}</span> },
    { accessorKey: "netKg", header: "Net", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="font-semibold tabular text-ink">{kg(t.netKg)}</span> },
    { accessorKey: "outcome", header: "Outcome", cell: ({ row: { original: t } }) => (
      <div className="flex flex-col items-start gap-1"><OutcomeBadge t={t} />
        {t.reviewStatus && !t.voidedAt ? <Badge tone={REVIEW[t.reviewStatus][1]} dot={false}>{REVIEW[t.reviewStatus][0]}</Badge> : null}</div>
    ) },
  ], []);

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Weighbridge"
        actions={<>
          <Button asChild><Link href="/operations/register"><BookCheck />Daily register</Link></Button>
          {can("WEIGHBRIDGE_RECORD") ? <Button variant="primary" onClick={() => router.push("/operations/manual-entry")}><PencilLine />Manual entry</Button> : null}
        </>} />
      <div className="mb-5"><WeighbridgeStats summary={summary.data} active={outcome || source || from !== today() || to !== today() ? undefined : operation}
        onPick={(o) => { setOperation(o === "ALL" || operation === o ? null : o); setOutcome(null); setSource(null); setFrom(null); setTo(null); }} /></div>
      {summary.data ? <Waiting w={summary.data.waiting} outcome={outcome} onPick={(o) => {
        // Trucks can be waiting since an earlier day: look back a month while a pill is picked.
        const on = outcome !== o; setOutcome(on ? o : null); setFrom(on ? daysBefore(today(), 30) : null); setTo(null);
      }} /> : null}
      <BridgesBoardCard onTicket={(id) => setOpen(id)} />
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Weighing, truck, customer, slip, supplier, driver" />
        <Segmented value={operation} onChange={(v) => setOperation(v === "ALL" ? null : v)}
          options={[{ value: "ALL", label: "Everything" }, { value: "DISPATCH", label: "Cement out" }, { value: "RECEIPT", label: "Material in" }]} />
        <NativeSelect value={source} onChange={(e) => setSource(e.target.value || null)} className="h-9 w-40" aria-label="Source">
          <option value="">Scale and manual</option><option value="SCALE">From the scale</option><option value="MANUAL">Manual entries</option>
        </NativeSelect>
        <NativeSelect value={outcome} onChange={(e) => setOutcome(e.target.value || null)} className="h-9 w-48" aria-label="Outcome">
          <option value="">Any outcome</option><option value="ATTENTION">Needs a hand</option><option value="UNRESOLVED">Not matched or not cleared</option><option value="WEIGHED_IN">Weighed in, loading</option>
          <option value="DISPATCHED">Dispatched</option><option value="SALES_HOLD">Held for the sales manager</option><option value="RECEIVED">Received</option>
          <option value="RECORDED">Recorded only</option>
        </NativeSelect>
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f === today() ? null : f || null); setTo(t === today() ? null : t || null); }} />
      </Toolbar>
      <Card>
        <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(t) => t.id} onRowClick={(t) => setOpen(t.id)}
          rowClassName={(t: Ticket) => (t.voidedAt ? "opacity-60" : "")}
          empty={<EmptyState icon={<Scale />} title="No weighings in this view" />} />
      </Card>
      <TicketSheet id={open} onClose={() => setOpen(null)} siblings={list.data?.map((t) => t.id)} onNavigate={(id) => setOpen(id)} />
    </>
  );
}

/** What is waiting at the weighbridge right now, each a filter for the tickets below. */
const daysBefore = (day: string, n: number) => new Date(Date.parse(`${day}T12:00:00Z`) - n * 86_400_000).toISOString().slice(0, 10);

function Waiting({ w, outcome, onPick }: { w: WeighbridgeSummary["waiting"]; outcome: string; onPick: (outcome: string) => void }) {
  const items = [
    { key: "WEIGHED_IN", label: "weighed in, loading", n: w.weighed_in, tone: "accent" },
    { key: "SALES_HOLD", label: "held for the sales manager", n: w.sales_hold, tone: "warn" },
    { key: "UNRESOLVED", label: "not matched or not cleared", n: w.unmatched, tone: "bad" },
  ].filter((i) => i.n > 0);
  if (!items.length) return null;
  return (
    <div className="-mt-1 mb-4 flex flex-wrap items-center gap-2 text-[12.5px]">
      <span className="text-muted">Right now:</span>
      {items.map((i) => (
        <button key={i.key} type="button" aria-pressed={outcome === i.key} onClick={() => onPick(i.key)}
          className={cn("inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 font-medium transition-colors",
            outcome === i.key ? "border-accent bg-accent-soft text-accent-ink" : "border-border bg-surface text-fg hover:border-border-strong")}>
          <span className={cn("size-1.5 rounded-full", i.tone === "bad" ? "bg-bad" : i.tone === "warn" ? "bg-warn" : "bg-accent")} />
          <span className="tabular font-semibold">{i.n}</span> {i.label}
        </button>
      ))}
    </div>
  );
}
