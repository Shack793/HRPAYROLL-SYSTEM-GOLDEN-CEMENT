"use client";

import { Button, Card, dateTime, EmptyState, PageHeader, toNumber } from "@pms/ui";
import { ClipboardCheck, Fuel as FuelIcon } from "lucide-react";
import * as React from "react";
import { FleetMap, MAP_COLORS } from "@/components/fleet/fleet-map";
import { FuelSheet } from "@/components/fleet/fuel";
import { DecideButtons, DecideDialog } from "@/components/operations/bits";
import { api, useAction, useApi } from "@/lib/api";
import { arrival, clock, type Fuel, km, minutes, type Place, type WaitingRoute } from "@/lib/fleet";
import { useMe } from "@/lib/me";
import { OPS, PURPOSE } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** Routes drivers chose and fuel asked for, waiting for a supervisor or the appointments office; never one's own. */
export default function FleetApprovals() {
  const me = useMe();
  const data = useApi<{ routes: WaitingRoute[]; fuel: Fuel[] }>(`${OPS}/fleet/approvals`, undefined, { refetchInterval: 30_000 });
  const places = useApi<Place[]>(`${OPS}/fleet/places`);
  const plant = places.data?.find((p) => p.kind === "PLANT");
  const [deciding, setDeciding] = React.useState<{ route: WaitingRoute; how: "approve" | "decline" } | null>(null);
  const [fuel, setFuel] = React.useState<Fuel | null>(null);
  const decide = useAction(({ id, approve, note }: { id: string; approve: boolean; note: string }) =>
    api(`${OPS}/fleet/trip-routes/${id}/${approve ? "approve" : "reject"}`, { body: { note: note || null } }),
  { success: (_, v) => (v.approve ? "Route approved" : "Route sent back"), invalidate });
  const routes = data.data?.routes ?? [];
  const requests = data.data?.fuel ?? [];
  return (
    <>
      <PageHeader eyebrow="Fleet" title="Route and fuel approvals"
        description="The truck leaves only once its route is approved. Someone other than whoever asked decides." />
      <h2 className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Routes waiting ({routes.length})</h2>
      {!routes.length ? <Card className="mb-8"><EmptyState icon={<ClipboardCheck />} title={data.isLoading ? "Loading…" : "No route is waiting"} /></Card> : (
        <div className="mb-8 grid gap-4 lg:grid-cols-2">
          {routes.map((w) => {
            const own = w.route.proposedBy === me.id;
            return (
              <Card key={w.route.id} className="grid gap-3 p-4">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div>
                    <p className="font-mono text-[13.5px] font-semibold text-ink">{w.vehicleReg} · {w.apptNo}</p>
                    <p className="text-[12.5px] text-muted">{PURPOSE[w.purpose]}{w.tripsPlanned > 1 ? `, ${w.tripsPlanned} loads` : ""} · {w.driverName} · leaves {dateTime(w.departAt)}</p>
                    <p className="text-[12.5px] text-fg">To {w.placeName ?? w.goingTo ?? "—"}</p>
                  </div>
                  {own ? <span className="text-[12px] text-muted">You chose it: someone else decides</span> : <DecideButtons onPick={(how) => setDeciding({ route: w, how })} />}
                </div>
                <FleetMap height={220} fitKey={w.route.id} lines={[{ id: "r", points: w.route.path, color: MAP_COLORS.chosen, weight: 6 }]}
                  pins={plant ? [{ id: "plant", at: [plant.lat, plant.lng], kind: "plant", label: plant.name }] : []} label={`Route for ${w.apptNo}`} />
                <p className="text-[13px]"><span className="font-medium text-ink">{w.route.name}</span> · {km(w.route.distanceKm)} · about {minutes(w.route.durationMin)}
                  <span className="text-muted"> · chosen by {w.route.proposedName}, {dateTime(w.route.proposedAt)}</span></p>
                <p className="text-[12.5px] text-muted">{w.tripStatus === "SCHEDULED" ? `Leaves ${clock(w.departAt)}` : "On the road now"} · arrives about{" "}
                  <span className="font-medium text-fg">{clock(arrival(w.tripStatus === "SCHEDULED" ? w.departAt : null, w.route.durationMin))}</span></p>
                {w.route.proposerNote ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-fg">“{w.route.proposerNote}”</p> : null}
              </Card>
            );
          })}
        </div>
      )}
      <h2 className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Fuel waiting ({requests.length})</h2>
      <Card>
        {!requests.length ? <EmptyState icon={<FuelIcon />} title={data.isLoading ? "Loading…" : "No fuel request is waiting"} /> : (
          <ul className="divide-y divide-border">
            {requests.map((f) => (
              <li key={f.id} className="flex flex-wrap items-center justify-between gap-3 px-5 py-3 text-[13px]">
                <div>
                  <p><span className="font-mono font-semibold text-ink">{f.vehicleReg}</span> · {toNumber(f.litres)} L at {f.odometerKm.toLocaleString("en-GH")} km
                    {f.tankLitres ? <span className="text-faint"> (tank {toNumber(f.tankLitres)} L)</span> : null}</p>
                  <p className="text-[12.5px] text-muted">{f.reason} · asked by {f.requestedName}, {dateTime(f.requestedAt)}{f.apptNo ? ` · ${f.apptNo}` : ""}</p>
                </div>
                <Button size="sm" variant={f.requestedBy === me.id ? "ghost" : "primary"} onClick={() => setFuel(f)}>{f.requestedBy === me.id ? "Open" : "Decide"}</Button>
              </li>
            ))}
          </ul>
        )}
      </Card>
      <DecideDialog value={deciding?.how ?? null} onClose={() => setDeciding(null)} what={deciding ? `the route for ${deciding.route.apptNo}` : "the route"}
        figures={deciding ? [["Trip", `${deciding.route.apptNo} · ${deciding.route.vehicleReg}`], ["Route", deciding.route.route.name],
          ["Distance", km(deciding.route.route.distanceKm)], ["Chosen by", deciding.route.route.proposedName]] : undefined}
        onDecide={(approve, note) => decide.mutateAsync({ id: deciding!.route.route.id, approve, note })} />
      <FuelSheet request={fuel ? requests.find((r) => r.id === fuel.id) ?? fuel : null} onClose={() => setFuel(null)} />
    </>
  );
}
