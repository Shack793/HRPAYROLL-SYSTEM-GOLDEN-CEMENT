"use client";

import { Badge, cn, dateTime } from "@pms/ui";
import { eventTone, TRIP_EVENT, type TripEvent, type TripLoad, LOAD_STATUS } from "@/lib/fleet";
import { tonnesOf } from "@/lib/operations";

/** A trip's timeline, oldest first: route chosen and approved, out, loaded, delivered, off route, back. */
export function TripTimeline({ events, className }: { events: TripEvent[] | undefined; className?: string }) {
  if (!events?.length) return <p className={cn("text-[13px] text-muted", className)}>Nothing has happened on this trip yet.</p>;
  return (
    <ol className={cn("relative grid gap-3 border-l border-border pl-4", className)}>
      {events.map((e) => (
        <li key={e.id} className="relative">
          <span className={cn("absolute -left-[21px] top-1.5 size-2.5 rounded-full border-2 border-surface",
            eventTone(e.kind) === "bad" ? "bg-bad" : eventTone(e.kind) === "good" ? "bg-good" : eventTone(e.kind) === "warn" ? "bg-warn" : "bg-faint")} />
          <div className="flex flex-wrap items-baseline justify-between gap-x-3">
            <p className="text-[13px] font-medium text-ink">{TRIP_EVENT[e.kind] ?? e.kind}</p>
            <p className="text-[11.5px] tabular text-faint">{dateTime(e.at)}</p>
          </div>
          {e.detail ? <p className="text-[12.5px] text-muted">{e.detail}</p> : null}
          {e.actorName ? <p className="text-[11.5px] text-faint">{e.actorName}</p> : null}
        </li>
      ))}
    </ol>
  );
}

/** A pickup's loads: out, loaded at the supplier, in over the weighbridge. */
export function LoadList({ loads, planned }: { loads: TripLoad[] | undefined; planned: number }) {
  if (!loads?.length) return <p className="text-[13px] text-muted">No load yet: {planned} booked.</p>;
  return (
    <ul className="divide-y divide-border rounded-xl border border-border bg-surface text-[13px]">
      {loads.map((l) => (
        <li key={l.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2">
          <span className="font-medium text-ink">Load {l.tripNo}{planned > 1 ? ` of ${planned}` : ""}</span>
          <span className="text-[12px] text-muted">
            {l.departedAt ? `out ${dateTime(l.departedAt)}` : "out unrecorded"}{l.waybillNo ? ` · waybill ${l.waybillNo}` : ""}
            {l.ticketNo ? ` · weighing ${l.ticketNo}` : ""}{l.netTonnes ? ` · ${tonnesOf(l.netTonnes)}` : ""}
          </span>
          <Badge tone={LOAD_STATUS[l.status][1]}>{LOAD_STATUS[l.status][0]}</Badge>
          {l.note ? <p className="w-full text-[12px] text-faint">{l.note}</p> : null}
        </li>
      ))}
    </ul>
  );
}
