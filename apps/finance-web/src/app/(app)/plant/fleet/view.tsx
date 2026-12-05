"use client";

import { Button, Card, CardHeader, type ColumnDef, DataTable, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Textarea, toNumber } from "@pms/ui";
import { AlertTriangle, History, Pencil, Plus, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OpsBadge, Tile } from "@/components/operations/bits";
import { BreakdownSheet, ReportBreakdownDialog, TruckHistoryDialog } from "@/components/operations/breakdowns";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Breakdown, decimalInput, type Driver, type FleetSummary, kg, OPS, TRUCK_KIND, type Vehicle } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** The company's trucks and drivers, with the papers that keep them on the road. */
export default function Fleet() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("trucks"));
  const [truck, setTruck] = React.useState<Vehicle | "new" | null>(null);
  const [driver, setDriver] = React.useState<Driver | "new" | null>(null);
  const [broke, setBroke] = React.useState<Vehicle | null>(null);
  const [history, setHistory] = React.useState<Vehicle | null>(null);
  const [breakdown, setBreakdown] = useQueryState("breakdown", parseAsString);
  const summary = useApi<FleetSummary>(`${OPS}/fleet/summary`);
  const vehicles = useApi<Vehicle[]>(`${OPS}/fleet/vehicles`);
  const drivers = useApi<Driver[]>(`${OPS}/fleet/drivers`);
  const breakdowns = useApi<Breakdown[]>(`${OPS}/fleet/breakdowns`);
  const manage = can("FLEET_MANAGE");
  const report = manage || can("APPOINTMENTS_MANAGE");
  const s = summary.data;
  const openBreakdowns = breakdowns.data?.filter((b) => b.status === "OPEN").length;

  const truckCols = React.useMemo<ColumnDef<Vehicle, unknown>[]>(() => [
    { accessorKey: "regNo", header: "Truck", cell: ({ row: { original: v } }) => <div><p className="font-mono text-[13px] font-semibold text-ink">{v.regNo}</p><p className="text-[11.5px] text-faint">{v.fleetNo}{v.makeModel ? ` · ${v.makeModel}` : ""}</p></div> },
    { accessorKey: "kind", header: "Kind", cell: ({ row: { original: v } }) => <span className="text-muted">{TRUCK_KIND[v.kind]} · {toNumber(v.capacityT)} t</span> },
    { accessorKey: "storedTareKg", header: "Empty weight", meta: { align: "right" }, cell: ({ row: { original: v } }) => <div className="text-right"><p className="tabular">{kg(v.storedTareKg)}</p>{v.storedTareAt ? <p className="text-[11.5px] text-faint">{date(v.storedTareAt)}</p> : null}</div> },
    { id: "papers", header: "Roadworthy · insurance", cell: ({ row: { original: v } }) => <span className="text-muted">{date(v.roadworthyUntil)} · {date(v.insuranceUntil)}</span> },
    { id: "now", header: "Now", cell: ({ row: { original: v } }) => <div><OpsBadge status={v.status === "BROKEN_DOWN" ? v.status : v.onTrip ? "DEPARTED" : v.status} />
      {v.openBreakdownId ? <button type="button" className="mt-1 block font-mono text-[11.5px] text-accent hover:underline" onClick={() => setBreakdown(v.openBreakdownId)}>{v.openBreakdown}</button>
        : v.nextBooking && !v.onTrip ? <p className="mt-1 text-[11.5px] text-faint">Next: {dateTime(v.nextBooking)}</p> : null}</div> },
    { id: "edit", header: "", cell: ({ row: { original: v } }) => <div className="flex justify-end gap-1">
      {report && v.status !== "RETIRED" && v.status !== "BROKEN_DOWN" ? <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setBroke(v)}><AlertTriangle />Broke down</Button> : null}
      <Button size="icon-sm" variant="ghost" aria-label={`${v.regNo} history`} onClick={() => setHistory(v)}><History /></Button>
      {manage ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${v.regNo}`} onClick={() => setTruck(v)}><Pencil /></Button> : null}
    </div> },
  ], [manage, report, setBreakdown]);
  const breakdownCols = React.useMemo<ColumnDef<Breakdown, unknown>[]>(() => [
    { accessorKey: "breakdownNo", header: "Breakdown", cell: ({ row: { original: b } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{b.breakdownNo}</p><p className="text-[11.5px] text-faint">{dateTime(b.occurredAt)}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: b } }) => <span className="font-mono text-[13px] font-semibold text-ink">{b.vehicleReg}</span> },
    { id: "what", header: "Where · what", cell: ({ row: { original: b } }) => <div><p className="text-fg">{b.location}</p><p className="text-[11.5px] text-faint">{b.description}</p></div> },
    { id: "trip", header: "Trip", cell: ({ row: { original: b } }) => b.tripNo ? <div><p className="font-mono text-[12.5px] text-muted">{b.tripNo}</p>{b.reliefNo ? <p className="text-[11.5px] text-good">Relief {b.reliefNo} · {b.reliefReg}</p> : b.tripStatus === "DEPARTED" && b.status === "OPEN" ? <p className="text-[11.5px] text-warn">Needs a relief truck</p> : null}</div>
      : b.status === "OPEN" && b.bookings ? <span className="text-[12px] text-warn">{b.bookings} booking{b.bookings > 1 ? "s" : ""} to move</span> : <span className="text-faint">—</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: b } }) => <OpsBadge status={b.status} context="breakdown" /> },
  ], []);
  const driverCols = React.useMemo<ColumnDef<Driver, unknown>[]>(() => [
    { accessorKey: "name", header: "Driver", cell: ({ row: { original: d } }) => <div><p className="font-medium text-ink">{d.name}</p><p className="text-[11.5px] text-faint">{d.phone ?? ""}</p></div> },
    { accessorKey: "licenceNo", header: "Licence", cell: ({ row: { original: d } }) => <span className="font-mono text-[12.5px] text-muted">{d.licenceNo}{d.licenceClass ? ` · class ${d.licenceClass}` : ""}</span> },
    { accessorKey: "licenceUntil", header: "Valid until", cell: ({ row: { original: d } }) => <span className={d.licenceUntil < today() ? "text-bad" : "text-muted"}>{date(d.licenceUntil)}</span> },
    { id: "now", header: "Now", cell: ({ row: { original: d } }) => d.active ? <OpsBadge status={d.onTrip ? "DEPARTED" : "AVAILABLE"} /> : <OpsBadge status="RETIRED" /> },
    { id: "edit", header: "", cell: ({ row: { original: d } }) => manage ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${d.name}`} onClick={() => setDriver(d)}><Pencil /></Button> : null },
  ], [manage]);

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Fleet"
        actions={manage ? <>{tab === "drivers" ? <Button variant="primary" onClick={() => setDriver("new")}><Plus />Add a driver</Button> : <Button variant="primary" onClick={() => setTruck("new")}><Plus />Add a truck</Button>}</> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-5">
        <Tile label="Available" value={s?.available ?? "—"} tone="good" />
        <Tile label="Broken down" value={s?.brokenDown ?? "—"} tone={s?.brokenDown ? "bad" : undefined} />
        <Tile label="Out on a trip" value={s?.onTrip ?? "—"} />
        <Tile label="In maintenance" value={s?.maintenance ?? "—"} tone={s?.maintenance ? "warn" : undefined} />
        <Tile label="Booked today" value={s?.bookedToday ?? "—"} />
      </div>
      {s?.expiring.length ? (
        <Card className="mb-5">
          <CardHeader title="Papers and services due" />
          <ul className="divide-y divide-border border-t border-border">
            {s.expiring.map((e) => (
              <li key={`${e.kind}-${e.id}-${e.document}`} className="flex flex-wrap items-center justify-between gap-2 px-5 py-2.5 text-[13px]">
                <span><span className={e.kind === "TRUCK" ? "font-mono font-semibold text-ink" : "font-medium text-ink"}>{e.label}</span> · {e.document}</span>
                <span className={e.expires < today() ? "font-medium text-bad" : "text-warn"}>{e.expires < today() ? "Expired" : "Expires"} {date(e.expires)}</span>
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
      <Segmented className="mb-4" value={tab} onChange={(v) => setTab(v === "trucks" ? null : v)} options={[{ value: "trucks", label: "Trucks", count: vehicles.data?.length }, { value: "drivers", label: "Drivers", count: drivers.data?.length }, { value: "breakdowns", label: "Breakdowns", count: openBreakdowns || undefined }]} />
      <Card>
        {tab === "breakdowns"
          ? <DataTable columns={breakdownCols} data={breakdowns.data} loading={breakdowns.isLoading} getRowId={(b) => b.id} onRowClick={(b) => setBreakdown(b.id)} empty={<p className="py-10 text-center text-muted">No breakdowns reported</p>} />
          : tab === "drivers"
          ? <DataTable columns={driverCols} data={drivers.data} loading={drivers.isLoading} getRowId={(d) => d.id} paginate={false} />
          : <DataTable columns={truckCols} data={vehicles.data} loading={vehicles.isLoading} getRowId={(v) => v.id} paginate={false} empty={<p className="flex items-center justify-center gap-2 py-10 text-muted"><Truck className="size-4" />No trucks yet</p>} />}
      </Card>
      <TruckDialog value={truck} onClose={() => setTruck(null)} />
      <DriverDialog value={driver} onClose={() => setDriver(null)} />
      <ReportBreakdownDialog truck={broke} onClose={() => setBroke(null)} onReported={(d) => setBreakdown(d.breakdown.id)} />
      <TruckHistoryDialog truck={history} onClose={() => setHistory(null)} onOpenBreakdown={(id) => setBreakdown(id)} />
      <BreakdownSheet id={breakdown} onClose={() => setBreakdown(null)} />
    </>
  );
}

function TruckDialog({ value, onClose }: { value: Vehicle | "new" | null; onClose: () => void }) {
  const v = value && value !== "new" ? value : null;
  const blank = { regNo: "", kind: "TIPPER", makeModel: "", capacityT: "", status: "AVAILABLE", roadworthyUntil: "", insuranceUntil: "", storedTareKg: "", notes: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(v ? { regNo: v.regNo, kind: v.kind, makeModel: v.makeModel ?? "", capacityT: String(toNumber(v.capacityT)), status: v.status, roadworthyUntil: v.roadworthyUntil ?? "",
      insuranceUntil: v.insuranceUntil ?? "", storedTareKg: v.storedTareKg ? String(toNumber(v.storedTareKg)) : "", notes: v.notes ?? "" } : blank);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(v ? `${OPS}/fleet/vehicles/${v.id}` : `${OPS}/fleet/vehicles`, {
    method: v ? "PATCH" : "POST",
    body: { ...f, makeModel: f.makeModel || null, roadworthyUntil: f.roadworthyUntil || null, insuranceUntil: f.insuranceUntil || null,
      storedTareKg: f.storedTareKg || null, notes: f.notes || null, version: v?.version ?? null },
  }), { success: v ? "Truck saved" : "Truck added", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={v ? `Edit ${v.regNo}` : "Add a truck"} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!f.regNo.trim() || !toNumber(f.capacityT)} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Registration"><Input value={f.regNo} onChange={(e) => setF({ ...f, regNo: e.target.value.toUpperCase() })} placeholder="GR 4410-24" maxLength={20} className="font-mono" /></Field>
        <Field label="Kind"><NativeSelect value={f.kind} onChange={set("kind")}><option value="TIPPER">Tipper (raw materials)</option><option value="FLATBED">Flatbed (bagged cement)</option><option value="TANKER">Tanker (bulk cement)</option></NativeSelect></Field>
        <Field label="Make and model"><Input value={f.makeModel} onChange={set("makeModel")} maxLength={80} /></Field>
        <Field label="Capacity (tonnes)"><Input inputMode="decimal" value={f.capacityT} onChange={(e) => setF({ ...f, capacityT: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Roadworthy until"><Input type="date" value={f.roadworthyUntil} onChange={set("roadworthyUntil")} /></Field>
        <Field label="Insured until"><Input type="date" value={f.insuranceUntil} onChange={set("insuranceUntil")} /></Field>
        <Field label="Empty weight (kg)" hint="Updated each time the truck is weighed empty"><Input inputMode="decimal" value={f.storedTareKg} onChange={(e) => setF({ ...f, storedTareKg: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Status" hint={f.status === "BROKEN_DOWN" ? "Changes when the breakdown is resolved" : undefined}>{f.status === "BROKEN_DOWN"
          ? <NativeSelect value="BROKEN_DOWN" disabled><option value="BROKEN_DOWN">Broken down</option></NativeSelect>
          : <NativeSelect value={f.status} onChange={set("status")}><option value="AVAILABLE">Available</option><option value="MAINTENANCE">In maintenance</option><option value="RETIRED">Retired</option></NativeSelect>}</Field>
      </div>
      <Field label="Notes (optional)" className="mt-4"><Textarea rows={2} value={f.notes} onChange={set("notes")} maxLength={500} /></Field>
    </Dialog>
  );
}

function DriverDialog({ value, onClose }: { value: Driver | "new" | null; onClose: () => void }) {
  const d = value && value !== "new" ? value : null;
  const blank = { name: "", phone: "", licenceNo: "", licenceClass: "", licenceUntil: "", active: "yes" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(d ? { name: d.name, phone: d.phone ?? "", licenceNo: d.licenceNo, licenceClass: d.licenceClass ?? "", licenceUntil: d.licenceUntil, active: d.active ? "yes" : "no" } : blank);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(d ? `${OPS}/fleet/drivers/${d.id}` : `${OPS}/fleet/drivers`, {
    method: d ? "PATCH" : "POST",
    body: { name: f.name, phone: f.phone || null, licenceNo: f.licenceNo, licenceClass: f.licenceClass || null, licenceUntil: f.licenceUntil || null, active: f.active === "yes", version: d?.version ?? null },
  }), { success: d ? "Driver saved" : "Driver added", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={d ? `Edit ${d.name}` : "Add a driver"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!f.name.trim() || !f.licenceNo.trim() || !f.licenceUntil} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input value={f.name} onChange={set("name")} maxLength={120} /></Field>
        <Field label="Phone"><Input value={f.phone} onChange={set("phone")} inputMode="tel" maxLength={20} placeholder="024 412 3456" /></Field>
        <Field label="Licence number"><Input value={f.licenceNo} onChange={(e) => setF({ ...f, licenceNo: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
        <Field label="Licence class"><Input value={f.licenceClass} onChange={(e) => setF({ ...f, licenceClass: e.target.value.toUpperCase() })} maxLength={10} placeholder="E" /></Field>
        <Field label="Licence valid until"><Input type="date" value={f.licenceUntil} onChange={set("licenceUntil")} /></Field>
        <Field label="Drives for the company"><NativeSelect value={f.active} onChange={set("active")}><option value="yes">Yes</option><option value="no">No longer</option></NativeSelect></Field>
      </div>
    </Dialog>
  );
}
