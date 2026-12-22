"use client";

import { Badge, Button, Card, cn, dateTime, EmptyState, relative, Skeleton, time, toNumber } from "@pms/ui";
import { Ban, CircleCheck, Clock, FileText, Phone, Scale, Truck, Undo2, Warehouse } from "lucide-react";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { kg, OFFLOAD_BAY, type OffloadBay, type OffloadBoard, OPS, type Ticket, tonnesOf } from "@/lib/operations";
import { truckMatches } from "@/lib/warehouse";

const OFFLOADS = `${OPS}/warehouse/offloads`;
const invalidate = ["/api/v1/operations"];
type Waiting = OffloadBoard["toOffload"][number];

/** How long a truck has waited since it was weighed loaded, and whether that is long for a load to come off. */
function waited(t: Ticket) {
  const since = t.grossAt ?? t.weighedAt;
  const minutes = Math.max(0, Math.round((Date.now() - new Date(since).getTime()) / 60_000));
  return { since, minutes, long: minutes >= 45 };
}

/**
 * Offloading at the raw materials warehouse. Each delivery weighed loaded waits here: the officer checks the load against the
 * waybill and marks it offloaded into a bay, which lets the exit bridge weigh the truck empty; or refuses it, and the truck
 * leaves with its load. Today's decisions sit below, each undoable while the truck is here and not weighed empty.
 */
export function OffloadDesk({ truck, onTicket }: { truck: string; onTicket: (id: string) => void }) {
  const can = useCan();
  const acts = can("RAW_MATERIALS_MANAGE");
  const board = useApi<OffloadBoard>(OFFLOADS, undefined, { refetchInterval: 15_000 });
  const [offloading, setOffloading] = React.useState<Waiting | null>(null);
  const [refusing, setRefusing] = React.useState<Waiting | null>(null);
  const [undoing, setUndoing] = React.useState<Ticket | null>(null);
  const b = board.data;
  const rows = (b?.toOffload ?? []).filter((w) => truckMatches(w.ticket.vehicleReg, truck));
  const today = (b?.today ?? []).filter((t) => truckMatches(t.vehicleReg, truck));
  const undo = useAction((t: Ticket) => api<Ticket>(`${OFFLOADS}/${t.id}/undo`, { method: "POST" }),
    { success: (_: Ticket, was: Ticket) => was.refusedAt ? "Refusal undone" : "Offload undone", invalidate });
  return (
    <section className="grid gap-4" aria-label="To offload">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="flex items-center gap-2 text-[15px] font-semibold text-ink">
          <Warehouse className="size-4 text-accent" />To offload
          {b ? <span className={cn("rounded-full px-2 py-0.5 text-[12px] font-semibold tabular", rows.length ? "bg-accent-soft text-accent-ink" : "bg-surface-3 text-muted")}>{rows.length}</span> : null}
        </h2>
        <p className="text-[12.5px] text-muted">Check the load against the waybill, then confirm the bay. The exit bridge weighs it empty after.</p>
      </div>
      {!b ? <Skeleton className="h-40" /> : rows.length ? (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {rows.map((w) => <OffloadCard key={w.ticket.id} w={w} acts={acts} onOffload={() => setOffloading(w)} onRefuse={() => setRefusing(w)} onTicket={onTicket} />)}
        </div>
      ) : (
        <Card><EmptyState icon={<Truck />} title={truck ? `No truck matching “${truck}” to offload` : "No truck waiting to offload"} /></Card>
      )}
      {today.length ? <Today rows={today} acts={acts} onUndo={setUndoing} onTicket={onTicket} /> : null}
      <OffloadDialog w={offloading} bays={b?.bays ?? []} onClose={() => setOffloading(null)} />
      <RefuseDialog w={refusing} onClose={() => setRefusing(null)} />
      <ConfirmDialog open={!!undoing} onClose={() => setUndoing(null)} title={undoing?.refusedAt ? "Undo the refusal" : "Undo the offload"}
        description="The truck goes back on the list to offload."
        figures={undoing ? [["Truck", <span key="t" className="font-mono">{undoing.vehicleReg}</span>],
          [undoing.refusedAt ? "Refused" : "Bay", undoing.refusedAt ? undoing.refusalReason : undoing.offloadBay ? OFFLOAD_BAY[undoing.offloadBay] : "—"]] : undefined}
        action="Undo" onConfirm={() => undo.mutateAsync(undoing!)} />
    </section>
  );
}

function OffloadCard({ w, acts, onOffload, onRefuse, onTicket }: {
  w: Waiting; acts: boolean; onOffload: () => void; onRefuse: () => void; onTicket: (id: string) => void;
}) {
  const t = w.ticket;
  const wait = waited(t);
  const facts: [string, React.ReactNode][] = [
    ["Material", t.material ?? "Not named"],
    ["Loaded", <span key="l" className="font-semibold tabular text-ink">{kg(t.grossKg)}</span>],
    ["Waybill", t.waybillNo || t.waybillKg ? <span key="w">{t.waybillNo ?? "No number"}{t.waybillKg ? <span className="text-faint"> · {kg(t.waybillKg)}</span> : null}</span> : "None given"],
    ["Booking", w.booking ? <span key="b" className="font-mono text-[12px]">{w.booking.appointmentNo}<span className="font-sans text-faint"> · {w.booking.poNo}</span></span>
      : t.apptNo ? <span key="a" className="font-mono text-[12px]">{t.apptNo}</span> : "Not booked"],
  ];
  return (
    <Card className="flex flex-col gap-3 p-4">
      <div className="flex items-start justify-between gap-3">
        <button type="button" onClick={() => onTicket(t.id)} className="min-w-0 text-left">
          <p className="font-mono text-[16px] font-semibold leading-tight text-ink hover:text-accent">{t.vehicleReg}</p>
          <p className="truncate text-[12.5px] text-muted">{t.supplierName ?? (t.apptNo ? "Company truck" : "Supplier to match")}</p>
        </button>
        <Badge tone={wait.long ? "warn" : "accent"} dot={false}>
          <Clock className="size-3" />{wait.minutes < 1 ? "just weighed" : `${wait.minutes} min`}
        </Badge>
      </div>
      <dl className="grid grid-cols-2 gap-x-3 gap-y-2 text-[12.5px]">
        {facts.map(([k, v]) => (
          <div key={k} className="min-w-0">
            <dt className="text-[11px] font-medium uppercase tracking-[0.06em] text-faint">{k}</dt>
            <dd className="truncate text-fg">{v}</dd>
          </div>
        ))}
      </dl>
      {w.booking ? (
        <p className="flex items-center gap-1.5 text-[12px] text-muted"><FileText className="size-3.5 shrink-0 text-faint" />
          Booked for up to {w.booking.unit === "TONNE" ? tonnesOf(w.booking.expectedQuantity) : `${toNumber(w.booking.expectedQuantity)} ${w.booking.unit.toLowerCase()}`}</p>
      ) : null}
      {t.driverName || t.driverPhone ? (
        <p className="flex items-center gap-1.5 text-[12px] text-muted"><Phone className="size-3.5 shrink-0 text-faint" />
          {t.driverName ?? "Driver"}{t.driverPhone ? <a href={`tel:${t.driverPhone}`} className="text-accent hover:underline">{t.driverPhone}</a> : null}</p>
      ) : null}
      {t.tareKg ? (
        <p className="flex items-start gap-1.5 rounded-lg bg-warn-soft px-2.5 py-1.5 text-[12px] text-warn">
          <Scale className="mt-0.5 size-3.5 shrink-0" />Already weighed empty ({kg(t.tareKg)}): confirm the bay to put it in stock.</p>
      ) : null}
      {acts ? (
        <div className="mt-auto flex flex-wrap gap-2 pt-1">
          {!t.tareKg ? <Button variant="ghost" onClick={onRefuse} className="text-bad hover:bg-bad-soft"><Ban />Refuse load</Button> : null}
          <Button variant="primary" onClick={onOffload} className="flex-1"><Warehouse />Mark as offloaded</Button>
        </div>
      ) : <p className="mt-auto text-[12px] text-faint">The raw materials officer confirms it.</p>}
    </Card>
  );
}

function Today({ rows, acts, onUndo, onTicket }: { rows: Ticket[]; acts: boolean; onUndo: (t: Ticket) => void; onTicket: (id: string) => void }) {
  return (
    <Card className="p-4">
      <p className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Today</p>
      <ul className="grid gap-1.5">
        {rows.map((t) => {
          const here = t.gatePassStatus !== "LEFT";
          const undoable = acts && here && !t.tareKg;
          const where = t.refusedAt ? null : t.outcome === "RECEIVED" ? "In stock" : t.tareKg ? "Weighed empty" : "To weigh empty";
          return (
            <li key={t.id} className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-xl bg-surface-2 px-3 py-2 text-[12.5px]">
              <button type="button" onClick={() => onTicket(t.id)} className="font-mono text-[13px] font-semibold text-ink hover:text-accent">{t.vehicleReg}</button>
              {t.refusedAt
                ? <Badge tone="bad" dot={false}><Ban className="size-3" />Refused</Badge>
                : <Badge tone="good" dot={false}><CircleCheck className="size-3" />{t.offloadBay ? OFFLOAD_BAY[t.offloadBay] : "Offloaded"}</Badge>}
              <span className="min-w-0 flex-1 truncate text-muted">
                {t.refusedAt ? t.refusalReason : [t.material, t.supplierName].filter(Boolean).join(" · ")}
              </span>
              <span className="text-[11.5px] text-faint" title={dateTime(t.refusedAt ?? t.offloadedAt ?? t.weighedAt)}>
                {t.refusedName ?? t.offloadedName} · {time(t.refusedAt ?? t.offloadedAt ?? t.weighedAt)}
              </span>
              {where ? <span className={cn("text-[11.5px] font-medium", t.outcome === "RECEIVED" ? "text-good" : "text-accent-ink")}>{where}</span>
                : <span className="text-[11.5px] font-medium text-bad">{here ? "Leaves loaded" : "Left loaded"}</span>}
              {undoable ? <Button size="sm" variant="ghost" onClick={() => onUndo(t)}><Undo2 />Undo</Button> : null}
            </li>
          );
        })}
      </ul>
    </Card>
  );
}

function OffloadDialog({ w, bays, onClose }: { w: Waiting | null; bays: OffloadBoard["bays"]; onClose: () => void }) {
  const [bay, setBay] = React.useState<OffloadBay | null>(null);
  React.useEffect(() => { if (w) setBay(w.suggestedBay); }, [w]);
  const save = useAction((note: string) => api(`${OFFLOADS}/${w!.ticket.id}`, { body: { bay, note: note || null } }),
    { success: `${w?.ticket.vehicleReg ?? "Truck"} offloaded: to the exit bridge`, invalidate });
  const t = w?.ticket;
  return (
    <ConfirmDialog open={!!w} onClose={onClose} title="Mark as offloaded" description="The load is off the truck and matches the waybill."
      figures={t ? [["Truck", <span key="t" className="font-mono">{t.vehicleReg}</span>], ["Material", t.material ?? "—"], ["Loaded", kg(t.grossKg)]] : undefined}
      action="Mark as offloaded" disabled={!bay} note="optional" noteLabel="Note (optional)" placeholder="e.g. some fines at the bottom"
      onConfirm={(note) => save.mutateAsync(note)}>
      <fieldset className="grid gap-2">
        <legend className="mb-1 text-[13px] font-medium text-fg">Bay</legend>
        <div className="grid grid-cols-2 gap-2" role="radiogroup" aria-label="Bay">
          {bays.map((o) => {
            const on = bay === o.value;
            return (
              <button key={o.value} type="button" role="radio" aria-checked={on} onClick={() => setBay(o.value)}
                className={cn("flex items-center justify-between gap-2 rounded-xl border px-3 py-2.5 text-left text-[13px] font-medium transition",
                  on ? "border-accent bg-accent-soft text-accent-ink ring-2 ring-accent/20" : "border-border bg-surface hover:border-accent/40 hover:bg-surface-2")}>
                {o.label}
                {on ? <CircleCheck className="size-4 shrink-0" /> : w?.suggestedBay === o.value ? <span className="text-[11px] font-normal text-faint">usual</span> : null}
              </button>
            );
          })}
        </div>
      </fieldset>
    </ConfirmDialog>
  );
}

function RefuseDialog({ w, onClose }: { w: Waiting | null; onClose: () => void }) {
  const save = useAction((reason: string) => api(`${OFFLOADS}/${w!.ticket.id}/refuse`, { body: { reason } }),
    { success: `${w?.ticket.vehicleReg ?? "Truck"} refused: it leaves with its load`, invalidate });
  const t = w?.ticket;
  return (
    <ConfirmDialog open={!!w} onClose={onClose} title="Refuse the load" danger
      description="Nothing is received. The truck leaves loaded, without an empty weight, and Procurement sees why."
      figures={t ? [["Truck", <span key="t" className="font-mono">{t.vehicleReg}</span>], ["Supplier", t.supplierName ?? "—"], ["Material", t.material ?? "—"]] : undefined}
      action="Refuse load" note="required" noteLabel="Reason" noteMin={3} placeholder="e.g. wet and caked, not what was ordered"
      onConfirm={(reason) => save.mutateAsync(reason)} />
  );
}
