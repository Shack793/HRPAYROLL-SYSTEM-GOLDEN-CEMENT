"use client";

import { Badge, Button, Card, cn, EmptyState, Field, Input, NativeSelect, PageHeader, Segmented, Textarea } from "@pms/ui";
import { MapPin, Plus, Route as RouteIcon, Search, X } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FleetMap, MAP_COLORS, type MapLine, type MapPin as Pin } from "@/components/fleet/fleet-map";
import { ConfirmDialog } from "@/components/operations/bits";
import { api, useAction, useApi } from "@/lib/api";
import { type Found, km, type LatLng, minutes, type Place, PLACE_KIND, type PlaceKind, type Plan, type Planned, type Route } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { OPS } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

type Mode = { kind: "list" } | { kind: "place"; place: Place | null } | { kind: "route" };

/** The places company trucks go and the routes between them, drawn on the map. Drivers choose from these for their trips. */
export default function Routes() {
  const can = useCan();
  const manage = can("FLEET_MANAGE");
  const editPlaces = manage || can("APPOINTMENTS_MANAGE");
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("routes"));
  const [selected, setSelected] = React.useState<string | null>(null);
  const [mode, setMode] = React.useState<Mode>({ kind: "list" });
  const [retiring, setRetiring] = React.useState<Route | null>(null);
  const places = useApi<Place[]>(`${OPS}/fleet/places`);
  const routes = useApi<Route[]>(`${OPS}/fleet/routes`);
  const plant = places.data?.find((p) => p.kind === "PLANT");
  const route = routes.data?.find((r) => r.id === selected) ?? null;

  // The editors draw on the shared map; the list shows every saved route.
  const [draft, setDraft] = React.useState<{ lines: MapLine[]; pins: Pin[]; pick?: (at: LatLng) => void; fit: number }>({ lines: [], pins: [], fit: 0 });
  const listLines: MapLine[] = (routes.data ?? []).map((r) => ({ id: r.id, points: r.path, color: r.id === selected ? MAP_COLORS.chosen : MAP_COLORS.route,
    weight: r.id === selected ? 7 : 4, opacity: selected && r.id !== selected ? 0.35 : 0.85, onClick: () => setSelected(r.id), title: r.name }));
  const placePins: Pin[] = (places.data ?? []).map((p) => ({ id: p.id, at: [p.lat, p.lng], kind: p.kind === "PLANT" ? "plant" : "place", label: p.name,
    title: `${p.name} · ${PLACE_KIND[p.kind]}`, onClick: editPlaces ? () => { setTab("places"); setMode({ kind: "place", place: p }); } : undefined }));
  const editing = mode.kind !== "list";

  return (
    <>
      <PageHeader eyebrow="Fleet" title="Routes and places"
        description="Put the plant, the port, quarries and customers on the map, and save the roads between them. Drivers choose from these for each trip."
        actions={<>
          {editPlaces ? <Button onClick={() => { setTab("places"); setMode({ kind: "place", place: null }); }}><MapPin />Add a place</Button> : null}
          {manage ? <Button variant="primary" disabled={!plant} onClick={() => { setTab("routes"); setMode({ kind: "route" }); }}><Plus />New route</Button> : null}
        </>} />
      {places.data && !plant ? (
        <Card className="mb-5 border-warn/40 bg-warn/5 p-4 text-[13.5px] text-warn">
          The plant isn't on the map yet. Add a place of kind "The plant": click where the plant is, or search for it. Every trip starts there.
        </Card>
      ) : null}
      <div className="grid gap-5 xl:grid-cols-[400px_1fr]">
        <Card className="max-h-[700px] overflow-y-auto p-4">
          {mode.kind === "place" ? (
            <PlaceEditor key={mode.place?.id ?? "new"} place={mode.place} hasPlant={!!plant} onDraw={setDraft} onDone={() => { setMode({ kind: "list" }); setDraft({ lines: [], pins: [], fit: 0 }); }} />
          ) : mode.kind === "route" ? (
            <RouteEditor places={places.data ?? []} plant={plant ?? null} onDraw={setDraft} onDone={(id) => { setMode({ kind: "list" }); setDraft({ lines: [], pins: [], fit: 0 }); if (id) setSelected(id); }} />
          ) : (
            <>
              <Segmented className="mb-4" value={tab} onChange={(v) => setTab(v === "routes" ? null : v)}
                options={[{ value: "routes", label: "Routes", count: routes.data?.length }, { value: "places", label: "Places", count: places.data?.length }]} />
              {tab === "places" ? (
                <ul className="grid gap-1.5">
                  {(places.data ?? []).map((p) => (
                    <li key={p.id} className="flex items-center justify-between gap-2 rounded-lg border border-border px-3 py-2 text-[13px]">
                      <span><span className="font-medium text-ink">{p.name}</span><span className="block text-[12px] text-muted">{PLACE_KIND[p.kind]}{p.address ? ` · ${p.address}` : ""}</span></span>
                      <span className="flex items-center gap-2">
                        {p.routes ? <span className="text-[11.5px] text-faint">{p.routes} route{p.routes > 1 ? "s" : ""}</span> : null}
                        {editPlaces ? <Button size="sm" variant="ghost" onClick={() => setMode({ kind: "place", place: p })}>Edit</Button> : null}
                      </span>
                    </li>
                  ))}
                  {!places.data?.length ? <EmptyState icon={<MapPin />} title="No places yet" /> : null}
                </ul>
              ) : (
                <ul className="grid gap-1.5">
                  {(routes.data ?? []).map((r) => (
                    <li key={r.id}>
                      <button type="button" onClick={() => setSelected(r.id === selected ? null : r.id)}
                        className={cn("grid w-full gap-0.5 rounded-lg border px-3 py-2 text-left text-[13px]", r.id === selected ? "border-accent bg-accent/5" : "border-border hover:bg-surface-2")}>
                        <span className="flex items-center justify-between gap-2"><span className="font-medium text-ink">{r.name}</span>
                          <span className="font-mono text-[11px] text-faint">{r.routeNo}</span></span>
                        <span className="text-[12px] text-muted">{r.originName} → {r.destinationName}</span>
                        <span className="text-[12px] tabular text-muted">{km(r.distanceKm)} · about {minutes(r.durationMin)} · {r.source === "ROAD" ? "follows the roads" : "drawn"}{r.trips ? ` · used on ${r.trips} trip${r.trips > 1 ? "s" : ""}` : ""}</span>
                        {r.notes ? <span className="text-[12px] text-faint">{r.notes}</span> : null}
                      </button>
                      {r.id === selected && manage ? <div className="mt-1.5 flex justify-end"><Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setRetiring(r)}>Retire</Button></div> : null}
                    </li>
                  ))}
                  {!routes.data?.length ? <EmptyState icon={<RouteIcon />} title="No routes yet" description={manage ? "Use New route to find the road from the plant to a place." : undefined} /> : null}
                </ul>
              )}
            </>
          )}
        </Card>
        <FleetMap lines={editing ? draft.lines : listLines} pins={editing ? [...placePins.map((p) => ({ ...p, onClick: undefined })), ...draft.pins] : placePins}
          onPick={editing ? draft.pick : undefined} fitKey={editing ? `edit-${draft.fit}` : `list-${routes.data?.length ?? 0}-${places.data?.length ?? 0}-${selected ?? ""}`}
          height={700} label="Routes and places" />
      </div>
      <ConfirmDialog open={!!retiring} onClose={() => setRetiring(null)} title={`Retire ${retiring?.name ?? ""}`} action="Retire" danger note="required" noteLabel="Why"
        description="Trips that took it keep their own copy of the line." onConfirm={(reason) => api(`${OPS}/fleet/routes/${retiring!.id}/retire`, { body: { reason } }).then(() => { setSelected(null); routes.refetch(); })} />
    </>
  );
}

type Draw = (d: { lines: MapLine[]; pins: Pin[]; pick?: (at: LatLng) => void; fit: number }) => void;

function PlaceEditor({ place, hasPlant, onDraw, onDone }: { place: Place | null; hasPlant: boolean; onDraw: Draw; onDone: () => void }) {
  const [f, setF] = React.useState({ name: place?.name ?? "", kind: (place?.kind ?? (hasPlant ? "SUPPLIER" : "PLANT")) as PlaceKind, address: place?.address ?? "",
    at: (place ? [place.lat, place.lng] : null) as LatLng | null, active: place?.active ?? true });
  const [q, setQ] = React.useState("");
  const [found, setFound] = React.useState<Found[] | null>(null);
  const [searching, setSearching] = React.useState(false);
  const [fit, setFit] = React.useState(1);
  React.useEffect(() => {
    onDraw({ lines: [], pins: f.at ? [{ id: "new", at: f.at, kind: "point", label: f.name || "New place" }] : [], pick: (at) => setF((x) => ({ ...x, at })), fit });
  }, [f.at, f.name, fit]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api<Place>(place ? `${OPS}/fleet/places/${place.id}` : `${OPS}/fleet/places`, {
    method: place ? "PATCH" : "POST",
    body: { name: f.name, kind: f.kind, lat: f.at?.[0], lng: f.at?.[1], address: f.address || null, active: f.active, version: place?.version ?? null },
  }), { success: place ? "Place saved" : "Place added", invalidate, onSuccess: onDone });
  const search = async () => {
    setSearching(true);
    try { setFound(await api<Found[]>(`${OPS}/fleet/places/search`, { query: { q } })); } catch { setFound([]); } finally { setSearching(false); }
  };
  return (
    <div className="grid gap-4">
      <div className="flex items-center justify-between"><h2 className="text-[15px] font-semibold text-ink">{place ? `Edit ${place.name}` : "Add a place"}</h2>
        <Button size="icon-sm" variant="ghost" aria-label="Close" onClick={onDone}><X /></Button></div>
      <p className="text-[12.5px] text-muted">Click the map where the place is, or search for it.</p>
      <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); if (q.trim().length >= 2) search(); }}>
        <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Tema Port, Shai Hills quarry…" aria-label="Search for a place" />
        <Button type="submit" loading={searching} disabled={q.trim().length < 2}><Search />Find</Button>
      </form>
      {found ? (
        <ul className="grid max-h-48 gap-1 overflow-y-auto">
          {found.map((r, i) => (
            <li key={i}><button type="button" className="w-full rounded-lg border border-border px-3 py-1.5 text-left text-[12.5px] hover:bg-surface-2"
              onClick={() => { setF({ ...f, at: [r.lat, r.lng], name: f.name || r.name, address: f.address || r.detail.slice(0, 300) }); setFit((n) => n + 1); }}>
              <span className="font-medium text-ink">{r.name}</span><span className="block truncate text-faint">{r.detail}</span></button></li>
          ))}
          {!found.length ? <li className="text-[12.5px] text-muted">Nothing found. Click the map instead.</li> : null}
        </ul>
      ) : null}
      <Field label="Name"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} maxLength={120} /></Field>
      <Field label="Kind"><NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as PlaceKind })} disabled={place?.kind === "PLANT"}>
        {Object.entries(PLACE_KIND).filter(([k]) => k !== "PLANT" || !hasPlant || place?.kind === "PLANT").map(([k, v]) => <option key={k} value={k}>{v}</option>)}
      </NativeSelect></Field>
      <Field label="Address or directions (optional)"><Textarea rows={2} value={f.address} onChange={(e) => setF({ ...f, address: e.target.value })} maxLength={300} /></Field>
      <p className="text-[12.5px] tabular text-muted">{f.at ? `On the map at ${f.at[0].toFixed(5)}, ${f.at[1].toFixed(5)}` : "Not on the map yet."}</p>
      {place && place.kind !== "PLANT" ? <label className="flex items-center gap-2 text-[13px]"><input type="checkbox" checked={!f.active} onChange={(e) => setF({ ...f, active: !e.target.checked })} />No longer used</label> : null}
      <Button variant="primary" disabled={f.name.trim().length < 2 || !f.at} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button>
    </div>
  );
}

function RouteEditor({ places, plant, onDraw, onDone }: { places: Place[]; plant: Place | null; onDraw: Draw; onDone: (id?: string) => void }) {
  const [origin, setOrigin] = React.useState(plant?.id ?? "");
  const [destination, setDestination] = React.useState("");
  const [via, setVia] = React.useState<LatLng[]>([]);
  const [planned, setPlanned] = React.useState<Planned | null>(null);
  const [chosen, setChosen] = React.useState(0);
  const [name, setName] = React.useState("");
  const [notes, setNotes] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [fit, setFit] = React.useState(1);
  const from = places.find((p) => p.id === origin);
  const to = places.find((p) => p.id === destination);
  const plan: Plan | undefined = planned?.routes[chosen];
  React.useEffect(() => {
    onDraw({
      lines: (planned?.routes ?? []).map((p, i) => ({ id: `p${i}`, points: p.path, color: i === chosen ? MAP_COLORS.chosen : MAP_COLORS.other, weight: i === chosen ? 7 : 4,
        dashed: i !== chosen, onClick: () => setChosen(i), title: p.label })),
      pins: via.map((v, i) => ({ id: `via${i}`, at: v, kind: "point" as const, label: `Via ${i + 1}`, title: "Click to remove", onClick: () => { setVia(via.filter((_, j) => j !== i)); setPlanned(null); } })),
      pick: (at) => { setVia((v) => [...v, at].slice(0, 20)); setPlanned(null); }, fit,
    });
  }, [planned, chosen, via, fit]); // eslint-disable-line react-hooks/exhaustive-deps
  const find = async () => {
    if (!from || !to) return;
    setBusy(true);
    try {
      const out = await api<Planned>(`${OPS}/fleet/routes/plan`, { body: { points: [[from.lat, from.lng], ...via, [to.lat, to.lng]] } });
      setPlanned(out);
      setChosen(0);
      setName((n) => n || `${from.kind === "PLANT" ? "Plant" : from.name} to ${to.name}`);
      setFit((n) => n + 1);
    } finally { setBusy(false); }
  };
  const save = useAction(() => api<Route>(`${OPS}/fleet/routes`, {
    body: { name, originId: origin, destinationId: destination, via, path: plan?.path, source: plan?.source, durationMin: plan?.durationMin, notes: notes || null },
  }), { success: (r) => `${r.name} saved`, invalidate, onSuccess: (r) => onDone(r.id) });
  return (
    <div className="grid gap-4">
      <div className="flex items-center justify-between"><h2 className="text-[15px] font-semibold text-ink">New route</h2>
        <Button size="icon-sm" variant="ghost" aria-label="Close" onClick={() => onDone()}><X /></Button></div>
      <Field label="From"><NativeSelect value={origin} onChange={(e) => { setOrigin(e.target.value); setPlanned(null); }}>
        <option value="">Choose…</option>{places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect></Field>
      <Field label="To"><NativeSelect value={destination} onChange={(e) => { setDestination(e.target.value); setPlanned(null); }}>
        <option value="">Choose…</option>{places.filter((p) => p.id !== origin).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect></Field>
      <p className="text-[12.5px] text-muted">Click the map to add places the road must pass ({via.length} added); click one again to remove it.</p>
      <Button onClick={find} loading={busy} disabled={!from || !to}><Search />Find the road</Button>
      {planned?.message ? <p className="text-[12.5px] text-warn">{planned.message}</p> : null}
      {planned?.routes.length ? (
        <div className="grid gap-1.5">
          {planned.routes.map((p, i) => (
            <button key={i} type="button" onClick={() => setChosen(i)} className={cn("flex items-center justify-between gap-2 rounded-lg border px-3 py-2 text-left text-[13px]",
              i === chosen ? "border-accent bg-accent/5" : "border-border hover:bg-surface-2")}>
              <span className="font-medium text-ink">{p.label}</span><span className="shrink-0 text-[12px] tabular text-muted">{km(p.distanceKm)} · {minutes(p.durationMin)}</span>
            </button>
          ))}
        </div>
      ) : null}
      {plan ? <>
        <Field label="Name"><Input value={name} onChange={(e) => setName(e.target.value)} maxLength={120} /></Field>
        <Field label="Notes for drivers (optional)"><Textarea rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1000} placeholder="Tolls, checkpoints, roads to avoid…" /></Field>
        <div className="flex items-center gap-2 text-[12.5px] text-muted"><Badge tone={plan.source === "ROAD" ? "good" : "warn"}>{plan.source === "ROAD" ? "Follows the roads" : "Drawn"}</Badge>{km(plan.distanceKm)} · about {minutes(plan.durationMin)}</div>
        <Button variant="primary" disabled={name.trim().length < 3} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save the route</Button>
      </> : null}
    </div>
  );
}
