"use client";

import { Button, dateTime, Field, Input, NativeSelect, Segmented, Textarea, toNumber } from "@pms/ui";
import * as React from "react";
import { NO_VESSEL, VesselFields } from "@/components/fleet/vessel";
import { api, useAction, useApi } from "@/lib/api";
import type { BulkBooking } from "@/lib/fleet";
import { type AppointmentOptions, decimalInput, type Driver, isoFromLocal, OPS, type Purpose, tonnesOf, TRUCK_KIND, type Vehicle } from "@/lib/operations";

type BulkPurpose = Exclude<Purpose, "OTHER">;
type Chosen = { vehicleId: string; driverId: string };

const BLANK = {
  purpose: "RAW_MATERIAL_PICKUP" as BulkPurpose, from: "discharge" as "discharge" | "vessel", dischargeId: "", supplierId: "", itemCode: "", expectedTonnes: "",
  orderId: "", destination: "", departAt: "", returnBy: "", loadsPerTruck: "1", tonnesPerLoad: "", placeId: "", note: "", ...NO_VESSEL,
};

/**
 * A bulk booking: several trucks booked at once for one bulk job. Raw material: a discharge already open, or a vessel opened
 * here with its supplier, product and papers; each truck goes back and forth for its loads. Finished products: a large order,
 * one delivery per truck. Each truck gets its own booking; the collective weight shows on the bulk booking and the warehouse.
 * <p>
 * A hook, not a dialog: the booking dialog switches between one truck and a bulk booking without closing.
 */
export function useBulkBooking({ active, dischargeId, purpose, onBooked, onClose }: {
  active: boolean; dischargeId?: string | null; purpose?: Purpose; onBooked: (b: BulkBooking) => void; onClose: () => void;
}): { body: React.ReactNode; footer: React.ReactNode } {
  const options = useApi<AppointmentOptions>(active ? `${OPS}/appointments/options` : null);
  const vehicles = useApi<Vehicle[]>(active ? `${OPS}/fleet/vehicles` : null);
  const drivers = useApi<Driver[]>(active ? `${OPS}/fleet/drivers` : null);
  const [f, setF] = React.useState(BLANK);
  const [chosen, setChosen] = React.useState<Chosen[]>([]);
  React.useEffect(() => {
    if (!active) return;
    setF({ ...BLANK, purpose: purpose === "FINISHED_PRODUCT_DELIVERY" ? purpose : "RAW_MATERIAL_PICKUP", dischargeId: dischargeId ?? "" });
    setChosen([]);
  }, [active]); // eslint-disable-line react-hooks/exhaustive-deps

  const raw = f.purpose === "RAW_MATERIAL_PICKUP";
  const discharges = options.data?.discharges ?? [];
  const discharge = raw && f.from === "discharge" ? discharges.find((d) => d.id === f.dischargeId) : undefined;
  const order = !raw ? options.data?.orders.find((o) => o.id === f.orderId) : undefined;
  const places = (options.data?.places ?? []).filter((p) => p.kind !== "PLANT" && p.active);
  const trucks = (vehicles.data ?? []).filter((v) => v.status === "AVAILABLE").sort((a, b) => a.regNo.localeCompare(b.regNo));
  const people = (drivers.data ?? []).filter((d) => d.active).sort((a, b) => a.name.localeCompare(b.name));
  const loads = raw ? Number(f.loadsPerTruck) || 0 : 1;
  const tonnesEach = (v: Vehicle) => (raw && toNumber(f.tonnesPerLoad) > 0 ? toNumber(f.tonnesPerLoad) : toNumber(v.capacityT));
  const picked = chosen.map((c) => trucks.find((v) => v.id === c.vehicleId)).filter((v): v is Vehicle => !!v);
  const carries = picked.reduce((s, v) => s + tonnesEach(v) * loads, 0);
  const target = raw ? (discharge ? toNumber(discharge.expectedTonnes) - toNumber(discharge.receivedTonnes) : toNumber(f.expectedTonnes)) : toNumber(order?.tonnes);
  const twice = new Set(chosen.map((c) => c.driverId).filter((d, i, all) => d && all.indexOf(d) !== i));

  /** A truck's usual driver comes with it, unless another truck already has them. */
  const toggle = (v: Vehicle, on: boolean) => setChosen((now) => {
    if (!on) return now.filter((c) => c.vehicleId !== v.id);
    const usual = people.find((d) => d.defaultVehicleId === v.id && d.status === "ACTIVE");
    const free = usual && !now.some((c) => c.driverId === usual.id) ? usual.id : "";
    return [...now, { vehicleId: v.id, driverId: free }];
  });
  const drive = (vehicleId: string, driverId: string) => setChosen((now) => now.map((c) => c.vehicleId === vehicleId ? { ...c, driverId } : c));

  const save = useAction(() => api<BulkBooking>(`${OPS}/bulk-bookings`, {
    body: {
      purpose: f.purpose, departAt: isoFromLocal(f.departAt), returnBy: isoFromLocal(f.returnBy), placeId: f.placeId || null, note: f.note.trim() || null,
      trucks: chosen, loadsPerTruck: raw ? loads : 1, tonnesPerLoad: raw && f.tonnesPerLoad ? f.tonnesPerLoad : null,
      dischargeId: raw && f.from === "discharge" ? f.dischargeId || null : null,
      discharge: raw && f.from === "vessel" ? {
        supplierId: f.supplierId, itemCode: f.itemCode, expectedTonnes: f.expectedTonnes, vesselName: f.vesselName.trim(), voyageNo: f.voyageNo.trim() || null,
        billOfLading: f.billOfLading.trim() || null, portBerth: f.portBerth.trim() || null, arrivedOn: f.vesselArrivedOn || null, note: f.note.trim() || null,
      } : null,
      orderId: raw ? null : f.orderId || null, destination: raw ? null : f.destination.trim() || null,
    },
  }), {
    success: (b) => `${b.bulkNo} booked: ${b.bookings} truck${b.bookings === 1 ? "" : "s"}`, invalidate: ["/api/v1/operations", "/api/v1/supply"],
    onSuccess: (b) => { onClose(); onBooked(b); },
  });

  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const when = !!f.departAt && !!f.returnBy && f.returnBy > f.departAt;
  const job = raw
    ? (f.from === "discharge" ? !!f.dischargeId
      : !!f.supplierId && !!f.itemCode && toNumber(f.expectedTonnes) > 0 && f.vesselName.trim().length >= 2) && loads >= 1 && loads <= 60
    : !!f.orderId;
  const ok = job && when && chosen.length > 0 && chosen.every((c) => c.driverId) && twice.size === 0;

  const body = (
    <div className="grid gap-4 sm:grid-cols-2">
      <Field label="What the trucks do" className="sm:col-span-2">
        <Segmented className="justify-self-start" value={f.purpose} onChange={(v) => setF({ ...f, purpose: v })} options={[
          { value: "RAW_MATERIAL_PICKUP", label: "Raw material: a vessel's discharge" }, { value: "FINISHED_PRODUCT_DELIVERY", label: "Finished product: a large order" },
        ]} />
      </Field>
      {raw ? <>
        <Field label="The discharge" className="sm:col-span-2">
          <Segmented className="justify-self-start" value={f.from} onChange={(v) => setF({ ...f, from: v })} options={[
            { value: "discharge", label: "One already open", count: discharges.length }, { value: "vessel", label: "A new vessel" },
          ]} />
        </Field>
        {f.from === "discharge" ? <>
          <Field label="Discharge" className="sm:col-span-2" hint={discharges.length ? undefined : "None is open: choose a new vessel"}>
            <NativeSelect value={f.dischargeId} onChange={set("dischargeId")}>
              <option value="">Choose…</option>
              {discharges.map((d) => <option key={d.id} value={d.id}>{d.dischargeNo} · {d.itemName} from {d.supplierName} · {d.source} · {tonnesOf(d.receivedTonnes)} of {tonnesOf(d.expectedTonnes)} in{d.status === "ON_HOLD" ? " · on hold" : ""}</option>)}
            </NativeSelect>
          </Field>
          {discharge?.status === "ON_HOLD" ? <p className="rounded-lg border border-warn/30 bg-warn/5 px-3 py-2 text-[12.5px] text-warn sm:col-span-2">
            {discharge.dischargeNo} is on hold: the trucks can be booked, but none goes out until it resumes.</p> : null}
        </> : <>
          <Field label="Supplier"><NativeSelect value={f.supplierId} onChange={set("supplierId")}><option value="">Choose…</option>
            {(options.data?.suppliers ?? []).filter((s) => s.category === "RAW_MATERIAL").map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</NativeSelect></Field>
          <Field label="Product"><NativeSelect value={f.itemCode} onChange={set("itemCode")}><option value="">Choose…</option>
            {(options.data?.materials ?? []).map((m) => <option key={m.code} value={m.code}>{m.name}</option>)}</NativeSelect></Field>
          <VesselFields value={f} onChange={(v) => setF({ ...f, ...v })} />
          <Field label="Tonnes on the bill of lading"><Input inputMode="decimal" value={f.expectedTonnes} onChange={(e) => setF({ ...f, expectedTonnes: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
          <p className="text-[12px] text-faint sm:col-span-2">Opens the vessel's discharge in Supply: every load weighed in counts towards it, the supplier's own trucks' too.</p>
        </>}
      </> : <>
        <Field label="Confirmed order" className="sm:col-span-2">
          <NativeSelect value={f.orderId} onChange={(e) => { const o = options.data?.orders.find((x) => x.id === e.target.value); setF({ ...f, orderId: e.target.value, destination: o?.site_address ?? f.destination }); }}>
            <option value="">Choose…</option>
            {(options.data?.orders ?? []).map((o) => <option key={o.id} value={o.id}>{o.order_no} · {o.customer_name} · {tonnesOf(o.tonnes)}{o.bulk ? " bulk" : ""} · {o.booked}/{o.trucks} trucks booked</option>)}
          </NativeSelect>
        </Field>
        {order?.bulk ? <p className="text-[12.5px] text-muted sm:col-span-2">Bulk cement: choose tankers.</p> : null}
        <Field label="Deliver to" className="sm:col-span-2"><Input value={f.destination} onChange={set("destination")} maxLength={300} /></Field>
      </>}
      <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted sm:col-span-2">When</p>
      <Field label="The trucks leave"><Input type="datetime-local" value={f.departAt} onChange={set("departAt")} /></Field>
      <Field label="Due back" hint={f.departAt && f.returnBy && !when ? "After they leave" : undefined}><Input type="datetime-local" value={f.returnBy} onChange={set("returnBy")} /></Field>
      {raw ? <>
        <Field label="Loads per truck" hint="Each truck goes back and forth this many times">
          <Input inputMode="numeric" value={f.loadsPerTruck} onChange={(e) => setF({ ...f, loadsPerTruck: e.target.value.replace(/\D/g, "").slice(0, 2) })} className="text-right tabular" />
        </Field>
        <Field label="Tonnes per load (optional)" hint="Empty: each truck's capacity">
          <Input inputMode="decimal" value={f.tonnesPerLoad} onChange={(e) => setF({ ...f, tonnesPerLoad: decimalInput(e.target.value) })} className="text-right tabular" />
        </Field>
      </> : null}
      <Field label={raw ? "Pickup place on the map (optional)" : "Place on the map (optional)"} className="sm:col-span-2" hint="Its saved routes are offered to the drivers">
        <NativeSelect value={f.placeId} onChange={set("placeId")}><option value="">None</option>{places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect>
      </Field>
      <div className="sm:col-span-2">
        <div className="mb-2 flex flex-wrap items-baseline justify-between gap-2">
          <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Trucks and drivers</p>
          <p className="text-[12px] text-muted tabular">{chosen.length} of {trucks.length} available chosen</p>
        </div>
        {!trucks.length ? <p className="text-[13px] text-muted">{vehicles.isLoading ? "Loading…" : "No truck is available."}</p> : (
          <ul className="grid max-h-72 gap-1 overflow-y-auto rounded-lg border border-border p-1 scrollbar-thin">
            {trucks.map((v) => {
              const c = chosen.find((x) => x.vehicleId === v.id);
              return (
                <li key={v.id} className={`grid grid-cols-[auto_1fr] items-center gap-x-3 gap-y-1 rounded-md px-2 py-1.5 sm:grid-cols-[auto_1fr_15rem] ${c ? "bg-accent/5" : ""}`}>
                  <input type="checkbox" className="size-4" checked={!!c} onChange={(e) => toggle(v, e.target.checked)} aria-label={`Book ${v.regNo}`} id={`bulk-${v.id}`} />
                  <label htmlFor={`bulk-${v.id}`} className="cursor-pointer text-[13px]">
                    <span className="font-mono font-semibold text-ink">{v.regNo}</span>
                    <span className="text-muted"> · {TRUCK_KIND[v.kind]} · {toNumber(v.capacityT)} t</span>
                    {v.onTrip || v.betweenLoads ? <span className="block text-[11.5px] text-warn">Out now on {v.onTrip ?? v.betweenLoads}</span>
                      : v.nextBooking ? <span className="block text-[11.5px] text-faint">Next booked {dateTime(v.nextBooking)}</span> : null}
                  </label>
                  {c ? (
                    <NativeSelect className={`col-start-2 h-8 sm:col-start-3 ${twice.has(c.driverId) ? "border-bad" : ""}`} value={c.driverId}
                      onChange={(e) => drive(v.id, e.target.value)} aria-label={`Driver of ${v.regNo}`}>
                      <option value="">Driver…</option>
                      {people.map((d) => <option key={d.id} value={d.id}>{d.name}{d.status !== "ACTIVE" ? ` · ${d.status.toLowerCase().replace("_", " ")}` : ""}{d.onTrip ? " · out now" : ""}</option>)}
                    </NativeSelect>
                  ) : null}
                </li>
              );
            })}
          </ul>
        )}
        {twice.size ? <p className="mt-2 text-[12.5px] text-bad">A driver is chosen for two trucks: each truck needs its own driver.</p> : null}
        {chosen.length ? (
          <p className="mt-2 text-[12.5px] text-muted tabular">
            {chosen.length} truck{chosen.length === 1 ? "" : "s"}{raw ? ` × ${loads || 0} load${loads === 1 ? "" : "s"} = ${chosen.length * (loads || 0)} loads` : ""}, about {tonnesOf(carries)}
            {target > 0 ? <> of the {tonnesOf(target)} {raw ? (discharge ? "still to come" : "on the bill of lading") : "ordered"}
              {carries < target ? <span className="text-warn"> ({tonnesOf(target - carries)} short: add trucks or loads, or extend the bookings later)</span> : null}</> : null}
          </p>
        ) : null}
      </div>
      <Field label="Note (optional)" className="sm:col-span-2" hint="On every truck's booking"><Textarea rows={2} value={f.note} onChange={set("note")} maxLength={500} /></Field>
    </div>
  );
  const footer = <>
    <Button variant="ghost" onClick={onClose}>Back</Button>
    <Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>
      {chosen.length > 1 ? `Book ${chosen.length} trucks` : "Book"}</Button>
  </>;
  return { body, footer };
}

/** How much of what is expected has come over the weighbridge; full is done, not over a limit. */
export function WeightBar({ tonnes, expected, className }: { tonnes: string | number; expected: string | number | null; className?: string }) {
  const pct = toNumber(expected) > 0 ? Math.min(100, Math.max(0, (toNumber(tonnes) / toNumber(expected)) * 100)) : 0;
  return (
    <div className={`h-1.5 overflow-hidden rounded-full bg-accent-soft ${className ?? ""}`} role="img" aria-label={`${Math.round(pct)}% of the tonnes expected`}>
      <div className={`h-full rounded-full ${pct >= 100 ? "bg-good" : "bg-accent"}`} style={{ width: `${pct}%` }} />
    </div>
  );
}
