"use client";

import { Badge, Button, Card, cn, dateTime, EmptyState, LiveDot, PageHeader, time } from "@pms/ui";
import { AlertTriangle, Map as MapIcon, Navigation, Phone } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FleetMap, MAP_COLORS, type MapLine, type MapPin } from "@/components/fleet/fleet-map";
import { TripTimeline } from "@/components/fleet/trip-timeline";
import { OpsBadge, Tile } from "@/components/operations/bits";
import { Facts } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { ago, arrival, clock, type GoogleWay, googleMapsUrl, km, type LatLng, type LiveTrip, minutes, type Place, ROUTE_STATUS, type TripDetail } from "@/lib/fleet";
import { OPS, PURPOSE } from "@/lib/operations";

/**
 * Where the company's trucks are, every few seconds: each truck sharing its location on the map, moving as it drives, with
 * when it should arrive; between loads and leaving today; and what needs attention. A chosen truck shows its route and trail,
 * and the map follows it.
 */
export default function Tracking() {
  const [selected, setSelected] = useQueryState("trip", parseAsString);
  const live = useApi<LiveTrip[]>(`${OPS}/fleet/live`, undefined, { refetchInterval: 5_000, keepPrevious: true });
  const places = useApi<Place[]>(`${OPS}/fleet/places`);
  const detail = useApi<TripDetail>(selected ? `${OPS}/fleet/live/${selected}` : null, undefined, { refetchInterval: 10_000, keepPrevious: true });
  const [fit, setFit] = React.useState(0);
  const trips = live.data ?? [];
  const out = trips.filter((t) => t.status === "DEPARTED");
  const between = trips.filter((t) => t.status === "BETWEEN_TRIPS");
  const leaving = trips.filter((t) => t.status === "SCHEDULED");
  const attention = trips.filter((t) => t.alerts.length && t.status !== "SCHEDULED");
  const plant = places.data?.find((p) => p.kind === "PLANT");
  React.useEffect(() => { if (live.data) setFit((n) => n + 1); }, [!!live.data, selected]); // eslint-disable-line react-hooks/exhaustive-deps
  const one = selected ? detail.data : undefined;
  // The points that keep Google Maps on the chosen truck's route, the way it is heading now.
  const routed = one && one.trip.routeId && one.trip.routePath.length > 1 ? one.trip : null;
  const google = useApi<GoogleWay>(routed ? `${OPS}/appointments/${routed.appointmentId}/route/google` : null,
    routed ? { back: routed.homeward, route: routed.routeId } : undefined);

  const lines: MapLine[] = one
    ? [
      ...(one.trip.routePath.length > 1 ? [{ id: "route", points: one.trip.routePath, color: one.trip.routeStatus === "APPROVED" ? MAP_COLORS.route : MAP_COLORS.chosen, weight: 6, title: one.trip.routeName ?? undefined }] : []),
      ...(one.trail.length > 1 ? [{ id: "trail", points: one.trail.map((f) => [f.lat, f.lng] as LatLng), color: MAP_COLORS.trail, weight: 4, title: "Where the truck has been" }] : []),
    ]
    : trips.filter((t) => t.routePath.length > 1 && t.status !== "SCHEDULED").map((t) => ({ id: t.appointmentId, points: t.routePath, color: t.alerts.length ? MAP_COLORS.off : MAP_COLORS.other,
      weight: 3, opacity: 0.6, dashed: true, onClick: () => setSelected(t.appointmentId), title: `${t.vehicleReg}: ${t.routeName ?? ""}` }));
  const pins: MapPin[] = [
    ...(plant ? [{ id: "plant", at: [plant.lat, plant.lng] as LatLng, kind: "plant" as const, label: plant.name }] : []),
    ...(one?.trip.placeLat != null && one.trip.placeLng != null ? [{ id: "dest", at: [one.trip.placeLat, one.trip.placeLng] as LatLng, kind: "end" as const, label: one.trip.placeName ?? "" }] : []),
    // Every truck sharing its location, the chosen one or not: the map shows the whole fleet on the road.
    ...trips.filter((t) => t.lat != null && t.lng != null).map((t) => ({
      id: t.appointmentId, at: [t.lat!, t.lng!] as LatLng, kind: "truck" as const, label: t.vehicleReg, alert: t.alerts.length > 0 && t.status !== "SCHEDULED",
      color: selected && t.appointmentId !== selected ? MAP_COLORS.other : undefined,
      title: [t.vehicleReg, t.driverName, t.homeward ? "back to the plant" : t.goingTo, eta(t), `seen ${ago(t.lastSeenAt)}`].filter(Boolean).join(" · "),
      onClick: () => setSelected(t.appointmentId),
    })),
  ];

  return (
    <>
      <PageHeader eyebrow="Fleet" title="Live tracking" description="Positions come from the drivers' phones while their trip page is open."
        actions={<span className="flex items-center gap-2 text-[12.5px] text-muted"><LiveDot live={!live.isError} />{live.dataUpdatedAt ? `Updated ${time(new Date(live.dataUpdatedAt))}` : "Loading…"}</span>} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="Out on the road" value={live.data ? out.length : "—"} />
        <Tile label="Between loads" value={live.data ? between.length : "—"} />
        <Tile label="Leaving today" value={live.data ? leaving.length : "—"} />
        <Tile label="Need attention" value={live.data ? attention.length : "—"} tone={attention.length ? "bad" : undefined} />
      </div>
      <div className="grid gap-5 xl:grid-cols-[380px_1fr]">
        <Card className="max-h-[680px] overflow-y-auto">
          {!trips.length ? <EmptyState icon={<Navigation />} title={live.isLoading ? "Loading…" : "No truck is out"} description="Trucks out, between loads and leaving today show here." />
            : (
              <ul className="divide-y divide-border">
                {selected ? <li className="p-3"><Button size="sm" variant="ghost" onClick={() => setSelected(null)}>Show every truck</Button></li> : null}
                {trips.map((t) => (
                  <li key={t.appointmentId}>
                    <button type="button" onClick={() => setSelected(t.appointmentId === selected ? null : t.appointmentId)}
                      className={cn("grid w-full gap-1 px-4 py-3 text-left transition-colors hover:bg-surface-2", t.appointmentId === selected && "bg-accent/5")}>
                      <span className="flex items-center justify-between gap-2">
                        <span className="font-mono text-[13px] font-semibold text-ink">{t.vehicleReg}</span>
                        <OpsBadge status={t.status} />
                      </span>
                      <span className="text-[12.5px] text-muted">{t.driverName} · {PURPOSE[t.purpose]}{t.tripsPlanned > 1 ? ` · load ${Math.min(t.tripsDone + 1, t.tripsPlanned)} of ${t.tripsPlanned}` : ""}</span>
                      <span className="text-[12.5px] text-fg">{t.homeward ? "Back to the plant" : t.goingTo ?? t.placeName ?? "—"}</span>
                      <span className="flex flex-wrap gap-x-3 text-[11.5px] text-faint">
                        {t.status === "SCHEDULED" ? <span>Leaves {time(t.departAt)}</span> : <span className={t.signal === "LIVE" ? "text-good" : t.signal === "SILENT" ? "text-warn" : ""}>
                          {t.signal === "NONE" ? "Not sharing" : `Seen ${ago(t.lastSeenAt)}`}</span>}
                        {eta(t) ? <span className="font-medium text-fg">{eta(t)}</span> : null}
                        {t.leftKm != null && t.status === "DEPARTED" ? <span>{km(t.leftKm)} to go</span> : null}
                        {t.speedKmh != null && t.signal === "LIVE" ? <span>{Math.round(t.speedKmh)} km/h</span> : null}
                      </span>
                      {t.alerts.map((a) => <span key={a} className="flex items-center gap-1 text-[12px] font-medium text-bad"><AlertTriangle className="size-3.5" />{a}</span>)}
                    </button>
                  </li>
                ))}
              </ul>
            )}
        </Card>
        <div className="grid content-start gap-5">
          <FleetMap lines={lines} pins={pins} fitKey={`${fit}`} follow={selected} height={one ? 440 : 600} label="Where the trucks are" />
          {one ? (
            <Card className="grid gap-5 p-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <p className="font-mono text-[15px] font-semibold text-ink">{one.trip.vehicleReg} · {one.trip.apptNo}</p>
                  <p className="text-[13px] text-muted">{PURPOSE[one.trip.purpose]} · {one.trip.goingTo ?? "—"}</p>
                </div>
                <div className="flex flex-wrap gap-2">
                  {one.trip.routeStatus ? <Badge tone={ROUTE_STATUS[one.trip.routeStatus][1]}>Route {ROUTE_STATUS[one.trip.routeStatus][0].toLowerCase()}</Badge> : <Badge tone="warn">No route</Badge>}
                  {one.trip.routePath.length > 1 ? <a href={googleMapsUrl(one.trip.routePath, { back: one.trip.homeward,
                    points: google.data?.tripRouteId === one.trip.routeId && google.data.back === one.trip.homeward ? google.data.points : null,
                    from: one.trip.status === "DEPARTED" && one.trip.lat != null && one.trip.lng != null ? [one.trip.lat, one.trip.lng] : null }) ?? undefined}
                    target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-[12.5px] font-medium text-accent hover:bg-surface-2">
                    <MapIcon className="size-3.5" />{one.trip.status === "DEPARTED" && one.trip.lat != null ? "The way ahead in Google Maps" : "Route in Google Maps"}</a> : null}
                  {one.trip.driverPhone ? <a href={`tel:${one.trip.driverPhone.replace(/\s/g, "")}`} className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-[12.5px] font-medium text-accent hover:bg-surface-2"><Phone className="size-3.5" />Call {one.trip.driverName}</a> : null}
                </div>
              </div>
              {one.trip.alerts.length ? <ul className="grid gap-1 rounded-lg border border-bad/30 bg-bad/5 p-3 text-[13px] text-bad">{one.trip.alerts.map((a) => <li key={a}>{a}</li>)}</ul> : null}
              <Facts cols={4} items={[
                ["Driver", one.trip.driverName], ["Left", one.trip.departedAt ? dateTime(one.trip.departedAt) : "Not yet"], ["Due back", dateTime(one.trip.returnBy)],
                ["Last seen", one.trip.lastSeenAt ? `${ago(one.trip.lastSeenAt)}${one.trip.accuracyM ? ` (±${Math.round(one.trip.accuracyM)} m)` : ""}` : "Not sharing"],
                ["Route", one.trip.routeName ? `${one.trip.routeName}, ${km(one.trip.routeKm)}` : "None"], ["Driven", km(one.trip.drivenKm)],
                [one.trip.homeward ? "To the plant" : "To go", one.trip.leftKm != null ? `${km(one.trip.leftKm)}, about ${minutes(one.trip.etaMin)}` : "—"],
                [arrives(one.trip)?.label ?? "Arrives about", arrives(one.trip) ? clock(arrives(one.trip)!.at) : "—"],
                ["Off the route", one.trip.offRouteM != null ? `${(one.trip.offRouteM / 1000).toFixed(1)} km` : "—"],
                ...(one.trip.tripsPlanned > 1 ? [["Loads", `${one.trip.tripsDone} of ${one.trip.tripsPlanned} in`]] as [string, React.ReactNode][] : []),
                ...(one.trip.dischargeNo ? [["Discharge", one.trip.dischargeNo]] as [string, React.ReactNode][] : []),
                ...(one.trip.tripRef ? [["Slip or weighing", one.trip.tripRef]] as [string, React.ReactNode][] : []),
              ]} />
              <div>
                <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Timeline</p>
                <TripTimeline events={one.events} />
              </div>
            </Card>
          ) : null}
        </div>
      </div>
    </>
  );
}

/**
 * When the truck should arrive: from its last position along the route, or, without one, from when it left (or leaves)
 * and the route's time. Heading back to the plant once loaded or delivered.
 */
function arrives(t: LiveTrip): { label: string; at: string } | null {
  if (t.etaAt) return { label: t.homeward ? "Back about" : "Arrives about", at: t.etaAt };
  if (t.status === "DEPARTED" && !t.homeward && t.routeMin) return { label: "Due about", at: arrival(t.departedAt, t.routeMin)! };
  if (t.status === "SCHEDULED" && t.routeMin) return { label: "Planned arrival", at: arrival(t.departAt, t.routeMin)! };
  return null;
}

function eta(t: LiveTrip): string | null {
  const a = arrives(t);
  return a ? `${a.label} ${clock(a.at)}` : null;
}
