"use client";

import { Button, cn, number, Skeleton, toNumber } from "@pms/ui";
import type { UseQueryResult } from "@tanstack/react-query";
import { ArrowRight, Check, CircleAlert, MapPin, PackageOpen, RefreshCw, ShieldCheck, Truck, TriangleAlert } from "lucide-react";
import * as React from "react";
import { TruckPhoto } from "@/components/sales/truck-photo";
import type { ApiError } from "@/lib/api";
import { shortProduct } from "@/lib/sales";

export type CompanyVehicle = { regNo: string; kind: string; capacityT: string };
/** One load on the order that needs a Golden Cement truck. */
export type TransportLoad = { key: string; n: number; name: string; load: string; kind: string; tonnes: number };

const KIND = { FLATBED: "Flatbed", TANKER: "Bulk tanker" } as Record<string, string>;
const kindWord = (k: string) => KIND[k] ?? k;

/**
 * Which free truck could carry which load: the heaviest loads first, each on the smallest truck of its kind that holds it.
 * Dispatch makes the real booking after approval; this only shows whether today's free trucks cover the order.
 */
export function matchLoads(loads: TransportLoad[], vehicles: CompanyVehicle[]) {
  const free = [...vehicles].sort((a, b) => toNumber(a.capacityT) - toNumber(b.capacityT));
  const byLoad = new Map<string, CompanyVehicle | null>();
  for (const load of [...loads].sort((a, b) => b.tonnes - a.tonnes)) {
    const i = free.findIndex((v) => v.kind === load.kind && toNumber(v.capacityT) >= load.tonnes);
    byLoad.set(load.key, i < 0 ? null : free.splice(i, 1)[0]);
  }
  return byLoad;
}

function ago(at: number, now: number) {
  const s = Math.max(0, Math.round((now - at) / 1000));
  if (s < 10) return "just now";
  if (s < 60) return `${s}s ago`;
  return `${Math.round(s / 60)} min ago`;
}

export function CompanyTransportPanel({ vehicles, loads, siteName, onUseOwn, onAdjustLoads, onChooseSite }: {
  vehicles: UseQueryResult<CompanyVehicle[], ApiError>; loads: TransportLoad[]; siteName: string | null;
  onUseOwn: () => void; onAdjustLoads: () => void; onChooseSite: () => void;
}) {
  const [filter, setFilter] = React.useState<"ALL" | "FLATBED" | "TANKER">("ALL");
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => { const t = window.setInterval(() => setNow(Date.now()), 5000); return () => window.clearInterval(t); }, []);
  const list = vehicles.data ?? [];
  const match = matchLoads(loads, list);
  const matchedRegs = new Map([...match.entries()].filter(([, v]) => !!v).map(([key, v]) => [v!.regNo, loads.find((l) => l.key === key)!.n]));
  const covered = loads.filter((l) => match.get(l.key)).length;
  const missing = loads.filter((l) => !match.get(l.key));
  const all = loads.length > 0 && covered === loads.length;
  const counts = { ALL: list.length, FLATBED: list.filter((v) => v.kind === "FLATBED").length, TANKER: list.filter((v) => v.kind === "TANKER").length };
  const shown = list.filter((v) => filter === "ALL" || v.kind === filter)
    .sort((a, b) => Number(matchedRegs.has(b.regNo)) - Number(matchedRegs.has(a.regNo)) || a.regNo.localeCompare(b.regNo));

  return (
    <div className="company-transport" data-state={vehicles.error ? "error" : !vehicles.data ? "loading" : !loads.length ? "idle" : all ? "covered" : "short"} aria-live="polite">
      <div className="company-transport-head">
        <span className="company-transport-badge" aria-hidden><Truck /></span>
        <div className="min-w-0 flex-1">
          <p className="company-transport-title">Golden Cement transport</p>
          <p className="company-transport-sub">Dispatch books the truck and time after approval.</p>
        </div>
        <button type="button" className="company-transport-live" onClick={() => { void vehicles.refetch(); setNow(Date.now()); }} disabled={vehicles.isFetching}
          aria-label={`Check free trucks again${vehicles.dataUpdatedAt ? `, last checked ${ago(vehicles.dataUpdatedAt, now)}` : ""}`}>
          <i aria-hidden />{vehicles.isFetching ? "Checking…" : vehicles.dataUpdatedAt ? `Live · ${ago(vehicles.dataUpdatedAt, now)}` : "Live"}
          <RefreshCw className={cn(vehicles.isFetching && "animate-spin")} />
        </button>
      </div>

      <button type="button" className="company-transport-site" data-set={!!siteName} onClick={onChooseSite}>
        <MapPin />{siteName ? <>Delivering to <strong>{siteName}</strong></> : <>Choose a delivery site</>}<ArrowRight />
      </button>

      {vehicles.error ? (
        <div className="company-transport-note" data-tone="bad">
          <CircleAlert /><div className="min-w-0 flex-1"><strong>Couldn't check the company trucks.</strong><span>Check your connection, then try again.</span></div>
          <Button size="sm" onClick={() => vehicles.refetch()}><RefreshCw />Try again</Button>
        </div>
      ) : !vehicles.data ? (
        <div className="grid gap-2"><Skeleton className="h-14 rounded-xl" /><div className="grid grid-cols-3 gap-2"><Skeleton className="h-28 rounded-xl" /><Skeleton className="h-28 rounded-xl" /><Skeleton className="h-28 rounded-xl" /></div></div>
      ) : (
        <>
          {loads.length ? (
            <div className="company-transport-cover">
              <div className="company-transport-meter">
                <p><strong className="tabular">{covered} of {loads.length}</strong> {loads.length === 1 ? "load" : "loads"} covered by free trucks</p>
                <span className="company-transport-bar" role="meter" aria-label="Loads covered" aria-valuemin={0} aria-valuemax={loads.length} aria-valuenow={covered}>
                  <span style={{ width: `${(covered / loads.length) * 100}%` }} />
                </span>
              </div>
              <ul className="company-transport-loads">
                {loads.map((l, i) => {
                  const v = match.get(l.key);
                  return (
                    <li key={l.key} data-ok={!!v} style={{ "--i": i } as React.CSSProperties}>
                      <span className="company-transport-load"><b>Truck {l.n}</b><span title={l.name}>{shortProduct(l.name)}</span><em className="tabular">{l.load} · {number(l.tonnes)} t</em></span>
                      <span className="company-transport-link" aria-hidden />
                      {v ? <span className="company-transport-pick"><Check /><b>{v.regNo}</b><span>{kindWord(v.kind)} · {number(toNumber(v.capacityT))} t</span></span>
                        : <span className="company-transport-pick is-none"><TriangleAlert /><span>No free {kindWord(l.kind).toLowerCase()} of {number(l.tonnes)} t+</span></span>}
                    </li>
                  );
                })}
              </ul>
            </div>
          ) : (
            <p className="company-transport-hint"><PackageOpen />Choose your cement first: we'll match each truckload to a free Golden Cement truck.</p>
          )}

          {missing.length ? (
            <div className="company-transport-note" data-tone="warn" role="alert">
              <TriangleAlert />
              <div className="min-w-0 flex-1">
                <strong>{missing.length === 1 ? `Truck ${missing[0].n} has` : `${missing.length} loads have`} no free company truck right now.</strong>
                <span>Change your loads, use your own vehicles, or check again shortly.</span>
              </div>
              <div className="company-transport-note-actions">
                <Button size="sm" variant="ghost" onClick={onAdjustLoads}>Change loads</Button>
                <Button size="sm" onClick={onUseOwn}>Use my vehicles</Button>
              </div>
            </div>
          ) : all ? (
            <p className="company-transport-ok"><ShieldCheck />Every load has a free truck. Dispatch confirms them after approval.</p>
          ) : null}

          <div className="company-transport-fleet">
            <div className="company-transport-fleet-head">
              <p>{list.length} {list.length === 1 ? "truck" : "trucks"} free now</p>
              {counts.FLATBED && counts.TANKER ? (
                <div className="company-transport-filter" role="group" aria-label="Show trucks">
                  {(["ALL", "FLATBED", "TANKER"] as const).map((k) => (
                    <button key={k} type="button" aria-pressed={filter === k} onClick={() => setFilter(k)}>
                      {k === "ALL" ? "All" : k === "FLATBED" ? "Flatbeds" : "Tankers"}<span className="tabular">{counts[k]}</span>
                    </button>
                  ))}
                </div>
              ) : null}
            </div>
            {list.length ? (
              <ul className="company-transport-trucks" aria-label="Free company trucks">
                {shown.map((v) => {
                  const n = matchedRegs.get(v.regNo);
                  return (
                    <li key={v.regNo} data-matched={!!n}>
                      <span className="company-transport-truck-art"><TruckPhoto bulk={v.kind === "TANKER"} company registration={v.regNo} /></span>
                      <span className="company-transport-truck-reg">{v.regNo}</span>
                      <span className="company-transport-truck-spec">{kindWord(v.kind)} · {number(toNumber(v.capacityT))} t</span>
                      <span className="company-transport-truck-tag">{n ? <><Check />For truck {n}</> : "Free"}</span>
                    </li>
                  );
                })}
              </ul>
            ) : (
              <p className="company-transport-empty"><Truck />No company trucks are free right now. We check again every 30 seconds.</p>
            )}
          </div>
        </>
      )}
    </div>
  );
}
