"use client";

import { Button, Card, cn, Input, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { ChevronLeft, ChevronRight, Factory, TriangleAlert } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SlipBadge } from "@/components/sales/bits";
import { NoteDialog } from "@/components/sales/order-detail";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { longDay, qty, shortDay, type SlipStatus, type SlipView } from "@/lib/sales";

type Plan = {
  date: string;
  lanes: { point: number | null; capacity?: number; label?: string; slips: SlipView[] }[];
  counts: Record<SlipStatus, number>;
  tonnes: string;
  capacity: number;
  held: SlipView[];
  week: { date: string; booked: number; capacity: number; waiting: number }[];
};

const FLOW: { status: SlipStatus; label: string; dot: string }[] = [
  { status: "ISSUED", label: "Booked", dot: "bg-faint" }, { status: "WEIGHED_IN", label: "On the weighbridge", dot: "bg-accent" },
  { status: "LOADED", label: "Loaded", dot: "bg-violet" }, { status: "HELD", label: "Held", dot: "bg-bad" }, { status: "DISPATCHED", label: "Left the plant", dot: "bg-good" },
];

function shift(d: string, days: number) {
  const x = new Date(`${d}T12:00:00Z`);
  x.setUTCDate(x.getUTCDate() + days);
  return x.toISOString().slice(0, 10);
}

/** Every truck booked for a day, lane by lane, moving as the weighbridge reports in and out. */
export default function LoadingPlan() {
  const can = useCan();
  const [day, setDay] = useQueryState("date", parseAsString.withDefault(today()));
  const plan = useApi<Plan>("/api/v1/sales/plan", { date: day }, { refetchInterval: 20_000, keepPrevious: true });
  const [hold, setHold] = React.useState<{ slip: SlipView; kind: "release" | "reweigh" } | null>(null);
  const act = useAction((a: { id: string; kind: "release" | "reweigh"; note: string }) => api(`/api/v1/sales/slips/${a.id}/${a.kind}`, { body: { note: a.note } }),
    { success: (_o, a) => a.kind === "release" ? "Truck released and billed" : "Truck sent back to reload", invalidate: ["/api/v1/sales"] });
  const p = plan.data;
  const total = p ? Object.values(p.counts).reduce((s, n) => s + n, 0) : 0;

  return (
    <>
      <PageHeader eyebrow="Sales" title="Loading plan" description={`${longDay(day)} · four loading points and the bulk spouts at Tsopoli`}
        actions={<div className="flex items-center gap-1.5">
          <Button size="icon" aria-label="Day before" onClick={() => setDay(shift(day, -1))}><ChevronLeft /></Button>
          <Input type="date" className="w-40" value={day} onChange={(e) => e.target.value && setDay(e.target.value)} aria-label="Day" />
          <Button size="icon" aria-label="Day after" onClick={() => setDay(shift(day, 1))}><ChevronRight /></Button>
          {day !== today() ? <Button variant="ghost" onClick={() => setDay(null)}>Today</Button> : null}
        </div>} />

      {!p ? <div className="grid gap-4"><Skeleton className="h-16" /><Skeleton className="h-96" /></div> : (
        <>
          <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-6">
            {FLOW.map((f) => (
              <div key={f.status} className={cn("rounded-xl border bg-surface px-4 py-3 shadow-card", f.status === "HELD" && p.counts.HELD ? "border-bad/40" : "border-border")}>
                <p className="flex items-center gap-2 text-[12px] font-medium text-muted"><span className={cn("size-2 rounded-full", f.dot)} />{f.label}</p>
                <p className="text-[22px] font-semibold tabular text-ink">{p.counts[f.status] ?? 0}</p>
              </div>
            ))}
            <div className="rounded-xl border border-border bg-surface px-4 py-3 shadow-card">
              <p className="text-[12px] font-medium text-muted">Trucks and tonnes</p>
              <p className="text-[22px] font-semibold tabular text-ink">{total}<span className="text-[13px] font-normal text-muted"> / {p.capacity}</span></p>
              <p className="text-[11.5px] text-faint">{toNumber(p.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t booked</p>
            </div>
          </div>

          {p.held.length ? (
            <Card className="mb-5 border-bad/35 p-4">
              <p className="mb-3 flex items-center gap-2 font-semibold text-bad"><TriangleAlert className="size-4" />Held at the weighbridge</p>
              <ul className="grid gap-2.5 md:grid-cols-2">
                {p.held.map((s) => (
                  <li key={s.id} className="flex flex-wrap items-center gap-3 rounded-lg border border-border bg-surface p-3">
                    <div className="min-w-0 flex-1">
                      <p className="font-mono text-[14px] font-semibold text-ink">{s.vehicleReg ?? s.slipNo} <span className="font-sans text-[12px] font-normal text-muted">· {s.customerName}</span></p>
                      <p className="text-[12px] text-bad">{s.holdReason}</p>
                    </div>
                    {can("SALES_APPROVE") ? <div className="flex gap-2">
                      <Button size="sm" variant="primary" onClick={() => setHold({ slip: s, kind: "release" })}>Release</Button>
                      <Button size="sm" onClick={() => setHold({ slip: s, kind: "reweigh" })}>Reload</Button>
                    </div> : null}
                  </li>
                ))}
              </ul>
            </Card>
          ) : null}

          <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-5">
            {p.lanes.map((lane) => {
              const n = lane.slips.length;
              const full = lane.capacity ? n >= lane.capacity : false;
              return (
                <section key={lane.point ?? "bulk"} className="flex min-h-[200px] flex-col rounded-xl border border-border bg-surface-2/60">
                  <header className="flex items-center justify-between border-b border-border px-3.5 py-2.5">
                    <p className="flex items-center gap-2 text-[13px] font-semibold text-ink">{lane.point ? `Loading point ${lane.point}` : <><Factory className="size-3.5" />{lane.label ?? "Bulk"}</>}</p>
                    <span className={cn("rounded-full px-2 text-[11.5px] font-semibold tabular", full ? "bg-bad-soft text-bad" : "bg-surface-3 text-muted")}>{n}{lane.capacity ? `/${lane.capacity}` : ""}</span>
                  </header>
                  <ul className="grid gap-2 p-2.5">
                    {lane.slips.map((s) => (
                      <li key={s.id}>
                        <Link href={`/sales/orders/${s.orderId}`} className={cn("block rounded-lg border bg-surface p-2.5 transition-colors hover:border-border-strong",
                          s.status === "HELD" ? "border-bad/40" : s.status === "DISPATCHED" ? "border-border opacity-70" : "border-border")}>
                          <div className="flex items-center justify-between gap-2"><span className="font-mono text-[13px] font-semibold text-ink">{s.vehicleReg ?? "No truck yet"}</span><SlipBadge status={s.status} /></div>
                          <p className="mt-1 truncate text-[12.5px] font-medium text-fg">{s.customerName}</p>
                          <p className="text-[11.5px] text-faint">{qty(s.quantity, s.uom)} · {s.orderNo} · truck {s.truckSeq}</p>
                        </Link>
                      </li>
                    ))}
                    {!n ? <li className="py-6 text-center text-[12px] text-faint">Nothing booked</li> : null}
                  </ul>
                </section>
              );
            })}
          </div>

          <Card className="mt-6 p-4">
            <p className="mb-3 text-[13px] font-semibold text-ink">The week from {shortDay(p.date)}</p>
            <div className="grid grid-cols-7 gap-2">
              {p.week.map((w) => {
                const used = w.capacity ? Math.min(100, (w.booked / w.capacity) * 100) : 0;
                return (
                  <button key={w.date} type="button" onClick={() => setDay(w.date === today() ? null : w.date)}
                    className={cn("grid gap-1.5 rounded-lg border p-2.5 text-left transition-colors", w.date === day ? "border-accent bg-accent-soft/40" : "border-border hover:border-border-strong")}>
                    <span className="text-[12px] font-medium text-fg">{shortDay(w.date)}</span>
                    <span className="h-1.5 overflow-hidden rounded-full bg-surface-3"><span className={cn("block h-full", used >= 100 ? "bg-bad" : used >= 80 ? "bg-warn" : "bg-accent")} style={{ width: `${used}%` }} /></span>
                    <span className="text-[11.5px] tabular text-muted">{w.booked}/{w.capacity}{w.waiting ? <span className="text-warn"> +{w.waiting} asked</span> : null}</span>
                  </button>
                );
              })}
            </div>
          </Card>
        </>
      )}
      <NoteDialog open={!!hold} onClose={() => setHold(null)} description={hold?.slip.holdReason ?? undefined}
        title={hold?.kind === "release" ? `Release ${hold.slip.vehicleReg ?? hold.slip.slipNo}` : `Send ${hold?.slip.vehicleReg ?? ""} back to reload`}
        label="Note" action={hold?.kind === "release" ? "Release and bill" : "Send back"} onSubmit={(note) => act.mutateAsync({ id: hold!.slip.id, kind: hold!.kind, note })} />
    </>
  );
}
