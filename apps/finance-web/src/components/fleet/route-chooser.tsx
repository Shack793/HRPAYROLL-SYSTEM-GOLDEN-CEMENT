"use client";

import { Badge, Button, cn, Field, Textarea } from "@pms/ui";
import { MapPin, RotateCcw, Search, Send } from "lucide-react";
import * as React from "react";
import { FleetMap, MAP_COLORS, type MapLine, type MapPin as Pin } from "@/components/fleet/fleet-map";
import { api, useAction } from "@/lib/api";
import { arrival, clock, km, type LatLng, minutes, type Plan, type Planned, ROUTE_STATUS, type Route, type RouteOptions, type TripRoute } from "@/lib/fleet";

type Choice = { key: string; name: string; path: LatLng[]; distanceKm: number; durationMin: number; routeId?: string; source: "LIBRARY" | "ROAD" | "DRAWN" };

/**
 * Choosing a trip's route: a saved route that fits, or a road found on the map from the plant to where the trip goes
 * (tap the map to add a point the road must pass, or the end when the trip has no place). The choice goes for approval.
 * {@code base} is the trip's address: the driver's own (/api/v1/driver/trips/{id}) or the office's (/api/v1/operations/appointments/{id}).
 * {@code leaveAt}, the trip's departure, gives each road its arrival time (from now, once that time has passed).
 */
export function RouteChooser({ options, base, onSent, compact, leaveAt }: {
  options: RouteOptions; base: string; onSent?: (r: TripRoute) => void; compact?: boolean; leaveAt?: string | null;
}) {
  const [chosen, setChosen] = React.useState<Choice | null>(null);
  const [planned, setPlanned] = React.useState<Planned | null>(null);
  const [via, setVia] = React.useState<LatLng[]>([]);
  const [end, setEnd] = React.useState<LatLng | null>(null);
  const [note, setNote] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [fit, setFit] = React.useState(0);
  const plant: LatLng | null = options.plant ? [options.plant.lat, options.plant.lng] : null;
  const destination: LatLng | null = options.destination ? [options.destination.lat, options.destination.lng] : end;
  const fromRoute = (r: Route): Choice => ({ key: r.id, name: r.name, path: r.path, distanceKm: r.distanceKm, durationMin: r.durationMin, routeId: r.id, source: "LIBRARY" });
  const fromPlan = (p: Plan, i: number): Choice => ({ key: `plan-${i}`, name: p.label, path: p.path, distanceKm: p.distanceKm, durationMin: p.durationMin, source: p.source });

  const plan = async () => {
    setBusy(true);
    try {
      const out = await api<Planned>(`${base}/route/plan`, { body: { via, to: options.destination ? null : end } });
      setPlanned(out);
      setChosen(out.routes[0] ? fromPlan(out.routes[0], 0) : null);
      setFit((n) => n + 1);
    } catch (e) {
      setPlanned({ routes: [], roads: false, message: e instanceof Error ? e.message : "The road couldn't be found." });
    } finally {
      setBusy(false);
    }
  };

  const send = useAction(() => api<TripRoute>(`${base}/route`, {
    body: chosen?.routeId ? { routeId: chosen.routeId, note: note.trim() || null }
      : { name: chosen?.name, path: chosen?.path, durationMin: chosen?.durationMin, source: chosen?.source, note: note.trim() || null },
  }), { success: "Route sent for approval", onSuccess: (r) => { setChosen(null); setPlanned(null); setVia([]); setNote(""); onSent?.(r); } });

  const lines: MapLine[] = [
    ...(options.current && !chosen ? [{ id: "current", points: options.current.path, color: options.current.status === "APPROVED" ? MAP_COLORS.good : MAP_COLORS.chosen, weight: 6 }] : []),
    ...(planned?.routes ?? []).map((p, i) => ({ id: `p${i}`, points: p.path, color: chosen?.key === `plan-${i}` ? MAP_COLORS.chosen : MAP_COLORS.other,
      weight: chosen?.key === `plan-${i}` ? 7 : 4, dashed: chosen?.key !== `plan-${i}`, onClick: () => setChosen(fromPlan(p, i)), title: p.label })),
    ...(chosen?.source === "LIBRARY" ? [{ id: "library", points: chosen.path, color: MAP_COLORS.chosen, weight: 7 }] : []),
  ];
  const pins: Pin[] = [
    ...(plant ? [{ id: "plant", at: plant, kind: "plant" as const, label: options.plant!.name }] : []),
    ...(destination ? [{ id: "dest", at: destination, kind: "end" as const, label: options.destination?.name ?? "End" }] : []),
    ...via.map((v, i) => ({ id: `via${i}`, at: v, kind: "point" as const, label: `Via ${i + 1}`, title: "Tap to remove", onClick: () => setVia(via.filter((_, j) => j !== i)) })),
  ];
  const routes = [...options.suggested, ...options.others];
  const eta = (mins: number) => (leaveAt !== undefined ? ` · arrives about ${clock(arrival(leaveAt, mins))}` : "");

  if (!options.plant) {
    return <p className="rounded-lg border border-warn/30 bg-warn/5 p-3 text-[13px] text-warn">The plant isn't on the map yet. The appointments office puts it there on the Routes and places page.</p>;
  }

  return (
    <div className="grid gap-4">
      {options.current ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-surface-2 px-3 py-2.5 text-[13px]">
          <div><p className="font-medium text-ink">{options.current.name}</p>
            <p className="text-[12px] text-muted">{km(options.current.distanceKm)} · about {minutes(options.current.durationMin)}{eta(options.current.durationMin)} · chosen by {options.current.proposedName}</p></div>
          <Badge tone={ROUTE_STATUS[options.current.status][1]}>{ROUTE_STATUS[options.current.status][0]}</Badge>
        </div>
      ) : null}
      {options.history.find((h) => h.status === "REJECTED" && !options.current) ? (
        <p className="rounded-lg border border-bad/30 bg-bad/5 p-3 text-[13px] text-bad">
          Sent back: {options.history.find((h) => h.status === "REJECTED")!.decisionNote}. Choose another route.</p>
      ) : null}
      <FleetMap lines={lines} pins={pins} fitKey={`${fit}-${chosen?.key ?? ""}`} height={compact ? 300 : 380}
        onPick={options.editable ? (at) => (options.destination || end ? setVia([...via, at].slice(0, 20)) : setEnd(at)) : undefined}
        label="Route map" />
      {options.editable ? (
        <>
          <p className="text-[12.5px] text-muted">
            {options.destination ? "Choose a saved route, or find a road. Tap the map to add a place the road must pass." : end
              ? "Tap the map to add a place the road must pass, then find the road." : "This trip has no place on the map: tap where the truck is going."}
          </p>
          {routes.length ? (
            <div className="grid gap-1.5">
              <p className="text-[12px] font-semibold uppercase tracking-[0.06em] text-faint">Saved routes</p>
              {routes.map((r) => (
                <button key={r.id} type="button" onClick={() => { setChosen(fromRoute(r)); setFit((n) => n + 1); }}
                  className={cn("flex items-center justify-between gap-3 rounded-lg border px-3 py-2 text-left text-[13px] transition-colors",
                    chosen?.key === r.id ? "border-accent bg-accent/5" : "border-border hover:bg-surface-2")}>
                  <span><span className="font-medium text-ink">{r.name}</span>
                    {options.suggested.some((s) => s.id === r.id) ? <span className="ml-2 text-[11.5px] text-good">fits this trip</span> : null}
                    {r.notes ? <span className="block text-[12px] text-muted">{r.notes}</span> : null}</span>
                  <span className="shrink-0 text-right text-[12px] tabular text-muted">{km(r.distanceKm)} · {minutes(r.durationMin)}
                    {leaveAt !== undefined ? <><br />arrives {clock(arrival(leaveAt, r.durationMin))}</> : null}</span>
                </button>
              ))}
            </div>
          ) : null}
          <div className="flex flex-wrap gap-2">
            <Button size="sm" onClick={plan} loading={busy} disabled={!destination}><Search />Find a road</Button>
            {via.length || end ? <Button size="sm" variant="ghost" onClick={() => { setVia([]); setEnd(null); setPlanned(null); setChosen(null); }}><RotateCcw />Clear points</Button> : null}
          </div>
          {planned?.message ? <p className="text-[12.5px] text-warn">{planned.message}</p> : null}
          {planned?.routes.length ? (
            <div className="grid gap-1.5">
              {planned.routes.map((p, i) => (
                <button key={i} type="button" onClick={() => setChosen(fromPlan(p, i))}
                  className={cn("flex items-center justify-between gap-3 rounded-lg border px-3 py-2 text-left text-[13px]",
                    chosen?.key === `plan-${i}` ? "border-accent bg-accent/5" : "border-border hover:bg-surface-2")}>
                  <span className="font-medium text-ink"><MapPin className="mr-1 inline size-3.5 text-accent" />{p.label}</span>
                  <span className="shrink-0 text-right text-[12px] tabular text-muted">{km(p.distanceKm)} · {minutes(p.durationMin)}
                    {leaveAt !== undefined ? <><br />arrives {clock(arrival(leaveAt, p.durationMin))}</> : null}</span>
                </button>
              ))}
            </div>
          ) : null}
          {chosen ? (
            <div className="grid gap-3 rounded-xl border border-accent/40 bg-accent/5 p-3">
              <p className="text-[13px]"><span className="font-semibold text-ink">{chosen.name}</span> · {km(chosen.distanceKm)} · about {minutes(chosen.durationMin)}{eta(chosen.durationMin)}</p>
              <Field label="Note for the approver (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500}
                placeholder="Why this road (traffic, a closed bridge, ...)" /></Field>
              <Button variant="primary" loading={send.isPending} onClick={() => send.mutate(undefined)}><Send />Send for approval</Button>
            </div>
          ) : null}
        </>
      ) : <p className="text-[12.5px] text-muted">The route is chosen before the truck leaves.</p>}
    </div>
  );
}
