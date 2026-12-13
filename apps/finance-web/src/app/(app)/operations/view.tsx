"use client";

import { Badge, Card, CardHeader, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { ArrowRight, ChevronRight } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type FleetSummary, type GatePass, type InventorySummary, kg, type LoadingBoard, OPS, type ProductionSummary, qty, tonnesOf, type WeighbridgeSummary } from "@/lib/operations";

type Task = { count: number; value?: string; label: string; href: string };

/** The plant today: stock, the weighbridge, production and the fleet, and the work waiting for the reader. */
export default function OperationsOverview() {
  const can = useCan();
  const stock = useApi<InventorySummary>(`${OPS}/inventory/summary`, undefined, { refetchInterval: 60_000 });
  const bridge = useApi<WeighbridgeSummary>(`${OPS}/weighbridge/summary`, undefined, { refetchInterval: 30_000 });
  const production = useApi<ProductionSummary>(`${OPS}/production/summary`, undefined, { refetchInterval: 60_000 });
  const fleet = useApi<FleetSummary>(`${OPS}/fleet/summary`, undefined, { refetchInterval: 60_000 });
  const gate = useApi<GatePass[]>(`${OPS}/gate/on-site`, undefined, { refetchInterval: 30_000 });
  const bay = useApi<LoadingBoard>(`${OPS}/loading-bay`, undefined, { refetchInterval: 30_000 });
  const s = stock.data, b = bridge.data, p = production.data, f = fleet.data;
  const slips = bay.data?.lanes.flatMap((l) => l.trucks.map((t) => t.slip)) ?? [];
  const slipCount = (status: string) => slips.filter((x) => x.status === status).length;
  const leaving = (gate.data ?? []).filter((x) => x.purpose === "CEMENT_DISPATCH" && x.slipStatus === "DISPATCHED").length;
  const dispatchedKg = b?.dispatchedToday.reduce((sum, r) => sum + toNumber(r.kg), 0) ?? 0;
  const dispatchedTrucks = b?.dispatchedToday.reduce((sum, r) => sum + toNumber(r.trucks), 0) ?? 0;

  const tasks: Task[] = [];
  if (gate.data && can("GATE_RECORD")) tasks.push({ count: leaving, label: "dispatched trucks to let out at the gate", href: "/operations/gate" });
  if (bay.data && can("FINISHED_GOODS_MANAGE")) tasks.push({ count: slipCount("WEIGHED_IN"), label: "trucks on the loading bay to confirm", href: "/operations/loading" });
  if (b && can("WEIGHBRIDGE_RECORD")) {
    tasks.push({ count: slipCount("LOADED"), label: "loaded cement trucks to weigh out", href: "/operations/weighbridge?operation=DISPATCH" });
    tasks.push({ count: b.waiting.unmatched, label: "weighings to match or retry", href: "/operations/weighbridge?outcome=ATTENTION" });
    tasks.push({ count: b.waiting.one_weight, label: "trucks weighed only once", href: "/operations/weighbridge" });
  }

  if (p && can("FINISHED_GOODS_MANAGE")) {
    tasks.push({ count: toNumber(p.toPlanTonnes) > 0 ? 1 : 0, value: tonnesOf(p.toPlanTonnes), label: "of confirmed orders to plan", href: "/operations/production?tab=demand" });
    tasks.push({ count: p.in_progress, label: "production orders in progress", href: "/operations/production?status=IN_PROGRESS" });
  }
  if (p && can("RAW_MATERIALS_MANAGE")) tasks.push({ count: p.planned, label: "planned production orders waiting for material", href: "/operations/production?status=PLANNED" });
  if (can("OPERATIONS_APPROVE") && b && s && p) {
    tasks.push({ count: b.waiting.review + s.pendingAdjustments + s.pendingCounts + p.closing + p.pendingBoqs, label: "requests waiting for your approval", href: "/operations/approvals" });
  }
  if (f && (can("APPOINTMENTS_MANAGE") || can("FLEET_MANAGE"))) {
    tasks.push({ count: f.expiring.length, label: "truck or driver papers running out", href: "/operations/fleet" });
    tasks.push({ count: f.bookedToday, label: "trucks booked out today", href: "/operations/appointments" });
  }
  const open = tasks.filter((t) => t.count > 0);
  // Read-only oversight has nothing to act on: no task list.
  const acts = ["GATE_RECORD", "WEIGHBRIDGE_RECORD", "RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE", "OPERATIONS_APPROVE", "APPOINTMENTS_MANAGE", "FLEET_MANAGE"].some((x) => can(x));
  const received = b?.receivedToday.reduce((sum, r) => sum + toNumber(r.kg), 0) ?? 0;
  const made = p?.madeToday.reduce((sum, m) => sum + toNumber(m.tonnes), 0) ?? 0;

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Operations overview" />
      <h2 className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Cement out today</h2>
      <ol className="mb-5 grid gap-2 lg:grid-cols-4" aria-label="Cement out">
        <Stage n={1} title="Gate" href="/operations/gate" value={gate.data ? gate.data.filter((x) => x.purpose === "CEMENT_DISPATCH").length : "—"} unit="cement trucks on site"
          sub={gate.data ? `${leaving} ready to leave · ${slipCount("ISSUED")} still to come` : undefined} />
        <Stage n={2} title="Weighbridge, in" href="/operations/weighbridge?kind=CEMENT_DISPATCH" value={b ? b.waiting.weighed_in : "—"} unit="weighed in"
          sub={b ? `${b.waiting.sales_hold} held for the sales manager` : undefined} warn={!!b?.waiting.sales_hold} />
        <Stage n={3} title="Loading bay" href="/operations/loading" value={bay.data ? slipCount("WEIGHED_IN") : "—"} unit="being loaded"
          sub={bay.data ? `${slipCount("LOADED")} loaded, to weigh out` : undefined} />
        <Stage n={4} title="Weighbridge, out" href="/operations/register" value={b ? dispatchedTrucks : "—"} unit="dispatched and billed"
          sub={`${tonnesOf(dispatchedKg / 1000)} out today`} last />
      </ol>
      <h2 className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Material in and production</h2>
      <ol className="mb-5 grid gap-2 lg:grid-cols-5" aria-label="Line of operation">
        <Stage n={1} title="Truck appointments" href="/operations/appointments" value={f ? f.bookedToday : "—"} unit="booked today"
          sub={f ? `${f.onTrip} out now · ${f.available} trucks available` : undefined} />
        <Stage n={2} title="Weighbridge" href="/operations/weighbridge?operation=RECEIPT" value={b ? b.today.received_trucks : "—"} unit="material trucks in"
          sub={b ? `${b.waiting.review} manual entries to review` : undefined} />
        <Stage n={3} title="Warehouse receiving" href="/operations/warehouse" value={b ? b.waiting.one_weight : "—"} unit="weighed once"
          sub={`${kg(received)} received today`} />
        <Stage n={4} title="Production" href="/operations/production" value={p ? p.in_progress : "—"} unit="in production"
          sub={p ? `${p.planned} waiting for material · ${tonnesOf(made)} made today` : undefined} />
        <Stage n={5} title="Finished goods" href="/operations/warehouse?tab=stock" value={s ? s.dispatchedToday.length : "—"} unit="products dispatched today"
          sub={s?.dispatchedToday.map((d) => `${d.name.replace(/^Cement /, "")} ${qty(d.quantity, d.uom)}`).join(" · ") || "Nothing dispatched yet"} last />
      </ol>
      <div className={acts ? "grid gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]" : "grid gap-5"}>
        {acts ? <Card>
          <CardHeader title="Waiting for you" />
          {!s || !b || !p || !f ? <div className="p-5"><Skeleton className="h-32" /></div> : !open.length ? (
            <p className="border-t border-border px-5 py-8 text-center text-[13px] text-muted">Nothing is waiting for you.</p>
          ) : (
            <ul className="divide-y divide-border border-t border-border">
              {open.map((t) => (
                <li key={t.label}>
                  <Link href={t.href} className="flex items-center justify-between gap-3 px-5 py-3 hover:bg-surface-2">
                    <span className="text-[13.5px] text-fg"><span className="mr-1.5 font-semibold tabular text-ink">{t.value ?? t.count}</span>{t.label}</span>
                    <ChevronRight className="size-4 text-faint" />
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card> : null}
        <Card>
          <CardHeader title="Stock" />
          {!s ? <div className="p-5"><Skeleton className="h-40" /></div> : (
            <ul className="divide-y divide-border border-t border-border">
              {s.items.map((i) => {
                const store = i.kind === "FINISHED_GOOD" ? i.inStore : i.inWarehouse;
                return (
                  <li key={i.id} className="flex items-center justify-between gap-3 px-5 py-2.5 text-[13px]">
                    <span className="text-fg">{i.name}</span>
                    <span className="flex items-center gap-2">
                      {s.belowReorder.includes(i.code) ? <Badge tone="warn">Below reorder level</Badge> : null}
                      <span className="font-semibold tabular text-ink">{qty(store, i.uom)}</span>
                    </span>
                  </li>
                );
              })}
            </ul>
          )}
        </Card>
      </div>
    </>
  );
}

/** One stage of the line, linking to the page where it is worked. */
function Stage({ n, title, href, value, unit, sub, warn, last }: {
  n: number; title: string; href: string; value: React.ReactNode; unit: string; sub?: string; warn?: boolean; last?: boolean;
}) {
  return (
    <li className="relative">
      <Link href={href} className="flex h-full flex-col gap-1.5 rounded-xl border border-border bg-surface p-4 shadow-card transition-colors hover:border-border-strong">
        <span className="flex items-center gap-2 text-[12px] font-medium text-muted">
          <span className="grid size-5 place-items-center rounded-full bg-accent-soft text-[11px] font-semibold text-accent-ink">{n}</span>{title}
        </span>
        <span className="flex items-baseline gap-1.5">
          <span className={`text-[26px] font-semibold tabular ${warn ? "text-warn" : "text-ink"}`}>{value}</span>
          <span className="text-[12.5px] text-muted">{unit}</span>
        </span>
        {sub ? <span className="text-[12px] text-faint">{sub}</span> : null}
      </Link>
      {last ? null : <ArrowRight aria-hidden className="absolute -right-[13px] top-1/2 z-10 hidden size-4 -translate-y-1/2 text-faint lg:block" />}
    </li>
  );
}
