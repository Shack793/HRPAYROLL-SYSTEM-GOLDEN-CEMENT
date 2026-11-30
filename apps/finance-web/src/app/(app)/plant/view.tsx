"use client";

import { Badge, Card, CardHeader, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { ArrowRight, ChevronRight } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type FleetSummary, type InventorySummary, kg, OPS, type ProductionSummary, qty, tonnesOf, type WeighbridgeSummary } from "@/lib/operations";

type Task = { count: number; value?: string; label: string; href: string };

/** The plant today: stock, the weighbridge, production and the fleet, and the work waiting for the reader. */
export default function OperationsOverview() {
  const can = useCan();
  const stock = useApi<InventorySummary>(`${OPS}/inventory/summary`, undefined, { refetchInterval: 60_000 });
  const bridge = useApi<WeighbridgeSummary>(`${OPS}/weighbridge/summary`, undefined, { refetchInterval: 30_000 });
  const production = useApi<ProductionSummary>(`${OPS}/production/summary`, undefined, { refetchInterval: 60_000 });
  const fleet = useApi<FleetSummary>(`${OPS}/fleet/summary`, undefined, { refetchInterval: 60_000 });
  const s = stock.data, b = bridge.data, p = production.data, f = fleet.data;

  const tasks: Task[] = [];
  if (b && can("WEIGHBRIDGE_RECORD")) tasks.push({ count: b.open, label: "trucks waiting for their second weighing", href: "/plant/weighbridge" });
  if (b && can("RAW_MATERIALS_MANAGE")) {
    tasks.push({ count: b.awaiting_offload, label: "offloads to confirm", href: "/plant/weighbridge?status=AWAITING_OFFLOAD" });
    tasks.push({ count: b.openFlags, label: "weighbridge flags to check", href: "/plant/weighbridge?status=ALL" });
  }
  if (p && can("FINISHED_GOODS_MANAGE")) {
    tasks.push({ count: toNumber(p.toPlanTonnes) > 0 ? 1 : 0, value: tonnesOf(p.toPlanTonnes), label: "of confirmed orders to plan", href: "/plant/production?tab=demand" });
    tasks.push({ count: p.in_progress, label: "production orders in progress", href: "/plant/production?status=IN_PROGRESS" });
  }
  if (p && can("RAW_MATERIALS_MANAGE")) tasks.push({ count: p.planned, label: "planned production orders waiting for material", href: "/plant/production?status=PLANNED" });
  if (can("OPERATIONS_APPROVE") && b && s && p) {
    tasks.push({ count: b.held + b.pendingCorrections + s.pendingAdjustments + s.pendingCounts + p.closing + p.pendingBoqs, label: "requests waiting for your approval", href: "/plant/approvals" });
  }
  if (f && (can("APPOINTMENTS_MANAGE") || can("FLEET_MANAGE"))) {
    tasks.push({ count: f.expiring.length, label: "truck or driver papers running out", href: "/plant/fleet" });
    tasks.push({ count: f.bookedToday, label: "trucks booked out today", href: "/plant/appointments" });
  }
  const open = tasks.filter((t) => t.count > 0);
  // Read-only oversight has nothing to act on: no task list.
  const acts = ["WEIGHBRIDGE_RECORD", "RAW_MATERIALS_MANAGE", "FINISHED_GOODS_MANAGE", "OPERATIONS_APPROVE", "APPOINTMENTS_MANAGE", "FLEET_MANAGE"].some((x) => can(x));
  const received = b?.receivedToday.reduce((sum, r) => sum + toNumber(r.kg), 0) ?? 0;
  const made = p?.madeToday.reduce((sum, m) => sum + toNumber(m.tonnes), 0) ?? 0;

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Operations overview" description="The line today, in the order material moves through the plant." />
      <ol className="mb-5 grid gap-2 lg:grid-cols-5" aria-label="Line of operation">
        <Stage n={1} title="Truck appointments" href="/plant/appointments" value={f ? f.bookedToday : "—"} unit="booked today"
          sub={f ? `${f.onTrip} out now · ${f.available} trucks available` : undefined} />
        <Stage n={2} title="Weighbridge" href="/plant/weighbridge" value={b ? b.open : "—"} unit="waiting to weigh again"
          sub={b ? `${b.held} held for the supervisor` : undefined} />
        <Stage n={3} title="Warehouse receiving" href="/plant/warehouse" value={b ? b.awaiting_offload : "—"} unit="to offload"
          sub={`${kg(received)} received today`} warn={!!b?.awaiting_offload} />
        <Stage n={4} title="Production" href="/plant/production" value={p ? p.in_progress : "—"} unit="in production"
          sub={p ? `${p.planned} waiting for material · ${tonnesOf(made)} made today` : undefined} />
        <Stage n={5} title="Finished goods" href="/plant/warehouse?tab=stock" value={s ? s.dispatchedToday.length : "—"} unit="products dispatched today"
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
          <CardHeader title="Stock" description="Raw materials and sacks in the store; cement in the finished-goods store." />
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
