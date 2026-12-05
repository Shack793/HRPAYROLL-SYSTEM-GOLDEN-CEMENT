"use client";

import { Button, Card, cn, Field, Input, PageHeader, relative, Skeleton, toNumber, StatCard } from "@pms/ui";
import { Info, PackageCheck, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type BayLane, kg, type LoadingBoard, type LoadingSlip, OPS, qty } from "@/lib/operations";

type BayTruck = BayLane["trucks"][number];

/** What needs a hand first: trucks on the bay, then loaded ones, held ones, those still to come, and the ones gone. */
const ORDER: Record<string, number> = { WEIGHED_IN: 0, LOADED: 1, HELD: 2, ISSUED: 3, DISPATCHED: 4, CANCELLED: 5 };

/** The loading bay: today's cement trucks by loading point and the bulk spouts; packing confirms the bags on each. */
export default function LoadingBay() {
  const can = useCan();
  const [date, setDate] = useQueryState("date", parseAsString.withDefault(today()));
  const [loading, setLoading] = React.useState<LoadingSlip | null>(null);
  const board = useApi<LoadingBoard>(`${OPS}/loading-bay`, { date }, { refetchInterval: 10_000, keepPrevious: true });
  const b = board.data;
  const all = b?.lanes.flatMap((l) => l.trucks) ?? [];
  const count = (status: string) => all.filter((t) => t.slip.status === status).length;
  const confirm = can("FINISHED_GOODS_MANAGE") && !!b?.weighbridgeDispatch;

  return (
    <div className="ops-workspace">
      <PageHeader eyebrow="Plant operations" title="Loading bay" />
      <OperationsNav />
      <div className="ops-section-heading"><div><h2>Loading points</h2></div><div className="flex flex-wrap gap-2"><Input type="date" value={date} onChange={e => setDate(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" /><RefreshStatus updatedAt={board.dataUpdatedAt} refreshing={board.isFetching} onRefresh={() => board.refetch()} /></div></div>
      {board.error ? <OperationsError message={board.error.message} retry={() => board.refetch()} /> : null}
      {b && !b.weighbridgeDispatch ? (
        <p className="mb-5 flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-[13px] text-warn">
          <Info className="mt-0.5 size-4 shrink-0" />Weighbridge dispatch is off: sales marks orders loaded.
        </p>
      ) : null}
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Loading now" icon={<PackageCheck />} value={b ? count("WEIGHED_IN") + count("LOADED") : 0} />
        <StatCard label="Still to come" icon={<Truck />} value={b ? count("ISSUED") : 0} />
        <StatCard label="Held" icon={<Info />} value={b ? count("HELD") : 0} upIsGood={false} />
        <StatCard label="Gone" icon={<PackageCheck />} value={b ? count("DISPATCHED") : 0} />
      </div>
      {!b ? <div className="grid gap-4 lg:grid-cols-3"><Skeleton className="h-72" /><Skeleton className="h-72" /><Skeleton className="h-72" /></div> : (
        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-[repeat(auto-fit,minmax(250px,1fr))]">
          {b.lanes.map((lane) => <Lane key={lane.label} lane={lane} confirm={confirm} onLoad={setLoading} />)}
        </div>
      )}
      <Confirm slip={loading} onClose={() => setLoading(null)} />
    </div>
  );
}

function Lane({ lane, confirm, onLoad }: { lane: BayLane; confirm: boolean; onLoad: (s: LoadingSlip) => void }) {
  const trucks = [...lane.trucks].sort((a, b) => (ORDER[a.slip.status] ?? 9) - (ORDER[b.slip.status] ?? 9));
  const busy = trucks.filter((t) => t.slip.status === "WEIGHED_IN" || t.slip.status === "LOADED").length;
  return (
    <Card className="flex flex-col">
      <div className="flex items-center justify-between gap-2 border-b border-border px-4 py-3">
        <div className="flex items-center gap-2">
          <span className={cn("grid size-7 place-items-center rounded-lg text-[12px] font-semibold",
            lane.point ? "bg-accent-soft text-accent-ink" : "bg-surface-3 text-muted")}>{lane.point ?? "B"}</span>
          <p className="text-[13.5px] font-semibold text-ink">{lane.label}</p>
        </div>
        <span className="text-[12px] text-muted">{busy ? `${busy} on the bay · ` : ""}{trucks.length} {trucks.length === 1 ? "truck" : "trucks"}</span>
      </div>
      {!trucks.length ? (
        <p className="flex flex-1 items-center justify-center gap-2 px-4 py-10 text-[12.5px] text-faint"><Truck className="size-4" />No trucks here</p>
      ) : (
        <ul className="grid gap-2 p-3">
          {trucks.map((t) => <TruckCard key={t.slip.id} truck={t} confirm={confirm} onLoad={onLoad} />)}
        </ul>
      )}
    </Card>
  );
}

function TruckCard({ truck: { slip: s, ticket }, confirm, onLoad }: { truck: BayTruck; confirm: boolean; onLoad: (s: LoadingSlip) => void }) {
  const done = s.status === "DISPATCHED" || s.status === "CANCELLED";
  const now = s.status === "WEIGHED_IN" || s.status === "LOADED";
  return (
    <li className={cn("grid gap-2 rounded-xl border bg-surface p-3 text-[12.5px] transition-colors",
      now ? "border-accent/40 shadow-[0_0_0_3px_var(--color-accent-soft)]" : "border-border", done && "opacity-70")}>
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="font-mono text-[14px] font-semibold text-ink">{s.vehicleReg ?? "Truck not named"}</p>
          <p className="truncate text-muted">{s.customerName}</p>
        </div>
        <OpsBadge status={s.status} context="slip" />
      </div>
      <p className="text-fg"><span className="font-semibold tabular">{qty(s.bagsLoaded ?? s.quantity, s.uom)}</span> {s.product}</p>
      <dl className="grid grid-cols-2 gap-x-3 gap-y-0.5 text-[11.5px] text-faint">
        <dt>Slip</dt><dd className="truncate text-right font-mono">{s.slipNo}</dd>
        {ticket ? <><dt>Ticket</dt><dd className="text-right font-mono">{ticket.ticket_no}</dd></> : null}
        {ticket ? <><dt>Empty</dt><dd className="text-right tabular">{kg(ticket.first_kg)}</dd></> : null}
        {s.netKg ? <><dt>Net</dt><dd className="text-right tabular">{kg(s.netKg)}</dd></> : null}
        <dt>Driver</dt><dd className="truncate text-right">{s.driverName ?? "—"}</dd>
      </dl>
      {s.status === "HELD" && s.holdReason ? <p className="rounded-lg bg-bad-soft px-2 py-1.5 text-[11.5px] text-bad">{s.holdReason}</p> : null}
      {now ? (
        <div className="flex items-center justify-between gap-2 rounded-lg bg-accent-soft px-2.5 py-1.5 text-[11.5px] font-medium text-accent-ink">
          <span className="flex min-w-0 items-center gap-2"><span className="bay-live" aria-hidden="true" />
            <span className="truncate">{s.status === "LOADED" ? `${qty(s.bagsLoaded ?? s.quantity, s.uom)} counted` : "Loading"}{ticket ? ` · in ${relative(ticket.first_at)}` : ""}</span></span>
          {confirm && s.uom === "BAG" ? <button type="button" onClick={() => onLoad(s)} className="shrink-0 font-semibold underline-offset-2 hover:underline">Short load</button> : null}
        </div>
      ) : null}
    </li>
  );
}

/** A truck that went short: packing counts the bags put on, so the customer is billed for those. Loading itself is confirmed at the weigh-out. */
function Confirm({ slip, onClose }: { slip: LoadingSlip | null; onClose: () => void }) {
  const [bags, setBags] = React.useState("");
  React.useEffect(() => { if (slip) setBags(String(toNumber(slip.quantity))); }, [slip]);
  const save = useAction(() => api<LoadingSlip>(`${OPS}/loading-bay/slips/${slip!.id}/loaded`, { body: { bags: slip!.uom === "BAG" ? bags : null } }),
    { success: (s) => `${s.vehicleReg}: ${qty(s.bagsLoaded ?? s.quantity, s.uom)} counted`, invalidate: ["/api/v1/operations"] });
  if (!slip) return null;
  const bagged = slip.uom === "BAG";
  const n = toNumber(bags);
  const max = toNumber(slip.quantity);
  const ok = !bagged || (Number.isInteger(n) && n > 0 && n <= max);
  return (
    <ConfirmDialog open={!!slip} onClose={onClose} title={`Short load: ${slip.vehicleReg}`}
      figures={[["Customer", slip.customerName], ["On the slip", `${qty(slip.quantity, slip.uom)} ${slip.product}`], ["Slip", slip.slipNo]]}
      action="Save bag count" disabled={!ok} onConfirm={() => save.mutateAsync(undefined)}>
      {bagged ? (
        <Field label="Bags put on the truck" hint={n < max && n > 0 ? `${max - n} short of the slip: the customer is billed for ${n}.` : "Whole bags, up to the slip."}>
          <Input inputMode="numeric" autoFocus value={bags} onChange={(e) => setBags(e.target.value.replace(/[^0-9]/g, ""))} className="text-right tabular" />
        </Field>
      ) : null}
    </ConfirmDialog>
  );
}
