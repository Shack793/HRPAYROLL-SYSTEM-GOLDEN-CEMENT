// The fleet register: trucks (on hold, back in service), drivers and their records, and truck incidents with photos and an Excel download.
"use client";

import { Badge, Button, Card, CardHeader, type ColumnDef, DataTable, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import { AlertTriangle, Download, Fuel as FuelIcon, History, Pause, Pencil, Play, Plus, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FuelBadge, FuelLogDialog } from "@/components/fleet/fuel";
import { ConfirmDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { BreakdownSheet, ReportBreakdownDialog, TruckHistoryDialog } from "@/components/operations/breakdowns";
import { DateRange, Facts, MiniTable, Toolbar, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { DRIVER_EVENT, DRIVER_STATUS, type DriverEventKind, type DriverProfile, type DriverSignIn, km } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { type Breakdown, decimalInput, type Driver, type FleetSummary, INCIDENT_KIND, kg, OPS, PURPOSE, TRUCK_KIND, type Vehicle } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** The company's trucks and drivers, with the papers that keep them on the road, fuel, and each driver's record. */
export default function Fleet() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("trucks"));
  const [truck, setTruck] = React.useState<Vehicle | "new" | null>(null);
  const [driver, setDriver] = React.useState<Driver | "new" | null>(null);
  const [broke, setBroke] = React.useState<Vehicle | null>(null);
  const [history, setHistory] = React.useState<Vehicle | null>(null);
  const [fuelLog, setFuelLog] = React.useState<Vehicle | null>(null);
  const [profile, setProfile] = useQueryState("driver", parseAsString);
  const [breakdown, setBreakdown] = useQueryState("breakdown", parseAsString);
  const summary = useApi<FleetSummary>(`${OPS}/fleet/summary`);
  const vehicles = useApi<Vehicle[]>(`${OPS}/fleet/vehicles`);
  const drivers = useApi<Driver[]>(`${OPS}/fleet/drivers`);
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const breakdowns = useApi<Breakdown[]>(`${OPS}/fleet/breakdowns`, { from: from || undefined, to: to || undefined }, { keepPrevious: true });
  const [hold, setHold] = React.useState<Vehicle | null>(null);
  const [release, setRelease] = React.useState<Vehicle | null>(null);
  const holdIt = useAction((x: { id: string; reason: string }) => api(`${OPS}/fleet/vehicles/${x.id}/hold`, { body: { reason: x.reason } }), { success: "Truck on hold", invalidate });
  const releaseIt = useAction((id: string) => api(`${OPS}/fleet/vehicles/${id}/release`, { body: {} }), { success: "Truck back in service", invalidate });
  const manage = can("FLEET_MANAGE");
  const report = manage || can("APPOINTMENTS_MANAGE");
  const seeProfiles = manage || can("APPOINTMENTS_MANAGE") || can("OPERATIONS_OVERSIGHT");
  const seeFuel = can("FLEET_APPROVE") || can("FUEL_ISSUE") || can("FUEL_REQUEST") || can("FLEET_TRACK");
  const s = summary.data;
  const openBreakdowns = breakdowns.data?.filter((b) => b.status === "OPEN").length;

  const truckCols = React.useMemo<ColumnDef<Vehicle, unknown>[]>(() => [
    { accessorKey: "regNo", header: "Truck", cell: ({ row: { original: v } }) => <div><p className="font-mono text-[13px] font-semibold text-ink">{v.regNo}</p><p className="text-[11.5px] text-faint">{v.fleetNo}{v.makeModel ? ` · ${v.makeModel}` : ""}</p></div> },
    { accessorKey: "kind", header: "Kind", cell: ({ row: { original: v } }) => <span className="text-muted">{TRUCK_KIND[v.kind]} · {toNumber(v.capacityT)} t</span> },
    { id: "fuel", header: "Fuel · odometer", cell: ({ row: { original: v } }) => <div><p className="text-muted">{v.fuelType === "PETROL" ? "Petrol" : "Diesel"}{v.tankLitres ? ` · ${toNumber(v.tankLitres)} L tank` : ""}</p>
      {v.odometerKm != null ? <p className="text-[11.5px] text-faint">{v.odometerKm.toLocaleString("en-GH")} km{v.odometerAt ? ` · ${date(v.odometerAt)}` : ""}</p> : null}</div> },
    { accessorKey: "storedTareKg", header: "Empty weight", meta: { align: "right" }, cell: ({ row: { original: v } }) => <div className="text-right"><p className="tabular">{kg(v.storedTareKg)}</p>{v.storedTareAt ? <p className="text-[11.5px] text-faint">{date(v.storedTareAt)}</p> : null}</div> },
    { id: "papers", header: "Roadworthy · insurance", cell: ({ row: { original: v } }) => <span className="text-muted">{date(v.roadworthyUntil)} · {date(v.insuranceUntil)}</span> },
    { id: "now", header: "Now", cell: ({ row: { original: v } }) => <div><OpsBadge status={v.status === "BROKEN_DOWN" || v.status === "ON_HOLD" ? v.status : v.onTrip ? "DEPARTED" : v.betweenLoads ? "BETWEEN_TRIPS" : v.status} />
      {v.status === "ON_HOLD" && v.holdReason ? <p className="mt-1 max-w-[260px] text-[11.5px] text-warn">{v.holdReason}{v.bookings ? ` · ${v.bookings} booking${v.bookings > 1 ? "s" : ""} need another truck` : ""}</p> : null}
      {v.openBreakdownId ? <button type="button" className="mt-1 block font-mono text-[11.5px] text-accent hover:underline" onClick={() => setBreakdown(v.openBreakdownId)}>{v.openBreakdown}</button>
        : v.onTrip || v.betweenLoads ? <p className="mt-1 font-mono text-[11.5px] text-faint">{v.onTrip ?? v.betweenLoads}</p>
        : v.nextBooking ? <p className="mt-1 text-[11.5px] text-faint">Next: {dateTime(v.nextBooking)}</p> : null}</div> },
    { id: "edit", header: "", cell: ({ row: { original: v } }) => <div className="flex justify-end gap-1">
      {report && v.status !== "RETIRED" && !v.openBreakdownId ? <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setBroke(v)}><AlertTriangle />Incident</Button> : null}
      {report && (v.status === "AVAILABLE" || v.status === "MAINTENANCE") ? <Button size="sm" variant="ghost" onClick={() => setHold(v)}><Pause />Put on hold</Button> : null}
      {report && v.status === "ON_HOLD" && !v.openBreakdownId ? <Button size="sm" variant="ghost" onClick={() => setRelease(v)}><Play />Back in service</Button> : null}
      {seeFuel ? <Button size="icon-sm" variant="ghost" aria-label={`${v.regNo} fuel log`} title="Fuel log" onClick={() => setFuelLog(v)}><FuelIcon /></Button> : null}
      <Button size="icon-sm" variant="ghost" aria-label={`${v.regNo} history`} title="Breakdowns and services" onClick={() => setHistory(v)}><History /></Button>
      {manage ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${v.regNo}`} onClick={() => setTruck(v)}><Pencil /></Button> : null}
    </div> },
  ], [manage, report, seeFuel, setBreakdown, setHold, setRelease]);
  const breakdownCols = React.useMemo<ColumnDef<Breakdown, unknown>[]>(() => [
    { accessorKey: "breakdownNo", header: "Incident", cell: ({ row: { original: b } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{b.breakdownNo}</p>
      <p className="text-[11.5px] text-faint">{INCIDENT_KIND[b.kind] ?? b.kind} · {dateTime(b.occurredAt)}{b.photos ? ` · ${b.photos} photo${b.photos > 1 ? "s" : ""}` : ""}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: b } }) => <span className="whitespace-nowrap font-mono text-[13px] font-semibold text-ink">{b.vehicleReg}</span> },
    { id: "what", header: "Where · what", cell: ({ row: { original: b } }) => <div><p className="text-fg">{b.location}</p><p className="text-[11.5px] text-faint">{b.description}</p></div> },
    { id: "trip", header: "Trip", cell: ({ row: { original: b } }) => b.tripNo ? <div><p className="font-mono text-[12.5px] text-muted">{b.tripNo}</p>{b.reliefNo ? <p className="text-[11.5px] text-good">Relief {b.reliefNo} · {b.reliefReg}</p> : (b.tripStatus === "DEPARTED" || b.tripStatus === "BETWEEN_TRIPS") && b.status === "OPEN" ? <p className="text-[11.5px] text-warn">Needs a relief truck</p> : null}</div>
      : b.status === "OPEN" && b.bookings ? <span className="text-[12px] text-warn">{b.bookings} booking{b.bookings > 1 ? "s" : ""} to move</span> : <span className="text-faint">—</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: b } }) => <OpsBadge status={b.status} context="breakdown" /> },
  ], []);
  const driverCols = React.useMemo<ColumnDef<Driver, unknown>[]>(() => [
    { accessorKey: "name", header: "Driver", cell: ({ row: { original: d } }) => <div><p className="font-medium text-ink">{d.name}</p><p className="text-[11.5px] text-faint">{[d.staffNo, d.phone].filter(Boolean).join(" · ")}</p></div> },
    { accessorKey: "licenceNo", header: "Licence", cell: ({ row: { original: d } }) => <div><p className="font-mono text-[12.5px] text-muted">{d.licenceNo}{d.licenceClass ? ` · class ${d.licenceClass}` : ""}</p>
      <p className={d.licenceUntil < today() ? "text-[11.5px] font-medium text-bad" : "text-[11.5px] text-faint"}>{d.licenceUntil < today() ? "Expired" : "Valid until"} {date(d.licenceUntil)}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: d } }) => <div><Badge tone={DRIVER_STATUS[d.status][1]}>{DRIVER_STATUS[d.status][0]}</Badge>
      {d.status !== "ACTIVE" && (d.statusReason || d.statusUntil) ? <p className="mt-1 max-w-[220px] truncate text-[11.5px] text-faint" title={d.statusReason ?? undefined}>{d.statusUntil ? `Until ${date(d.statusUntil)}` : ""}{d.statusUntil && d.statusReason ? " · " : ""}{d.statusReason ?? ""}</p> : null}</div> },
    { id: "signIn", header: "Phone sign-in", cell: ({ row: { original: d } }) => d.userName ? <span className="text-muted">{d.userName}</span> : <span className="text-faint">Not linked</span> },
    { id: "truck", header: "Usual truck", cell: ({ row: { original: d } }) => d.defaultVehicleReg ? <span className="font-mono text-[12.5px] text-muted">{d.defaultVehicleReg}</span> : <span className="text-faint">—</span> },
    { id: "now", header: "Now", cell: ({ row: { original: d } }) => d.status !== "ACTIVE" ? <span className="text-faint">—</span> : <div><OpsBadge status={d.onTrip ? "DEPARTED" : "AVAILABLE"} />
      {d.onTrip ? <p className="mt-1 font-mono text-[11.5px] text-faint">{d.onTrip}</p> : d.nextBooking ? <p className="mt-1 text-[11.5px] text-faint">Next: {dateTime(d.nextBooking)}</p> : null}</div> },
    { id: "edit", header: "", cell: ({ row: { original: d } }) => manage ? <div className="flex justify-end"><Button size="icon-sm" variant="ghost" aria-label={`Edit ${d.name}`} onClick={(e) => { e.stopPropagation(); setDriver(d); }}><Pencil /></Button></div> : null },
  ], [manage]);

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Fleet"
        actions={manage ? <>{tab === "drivers" ? <Button variant="primary" onClick={() => setDriver("new")}><Plus />Add a driver</Button> : <Button variant="primary" onClick={() => setTruck("new")}><Plus />Add a truck</Button>}</> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
        <Tile label="Available" value={s?.available ?? "—"} tone="good" />
        <Tile label="Out on a trip" value={s?.onTrip ?? "—"} sub={s?.betweenLoads ? `${s.betweenLoads} back between loads` : undefined} />
        <Tile label="Broken down" value={s?.brokenDown ?? "—"} tone={s?.brokenDown ? "bad" : undefined} />
        <Tile label="In maintenance" value={s?.maintenance ?? "—"} tone={s?.maintenance ? "warn" : undefined} />
        <Tile label="Booked today" value={s?.bookedToday ?? "—"} />
        <Tile label="Drivers away" value={s?.driversAway ?? "—"} sub="On leave or suspended" tone={s?.driversAway ? "warn" : undefined} />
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
      <Segmented className="mb-4" value={tab} onChange={(v) => setTab(v === "trucks" ? null : v)} options={[{ value: "trucks", label: "Trucks", count: vehicles.data?.length }, { value: "drivers", label: "Drivers", count: drivers.data?.length }, { value: "breakdowns", label: "Incidents", count: openBreakdowns || undefined }]} />
      {tab === "breakdowns" ? (
        <Toolbar>
          <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} />
          <Button className="ml-auto" onClick={() => download(`${OPS}/fleet/breakdowns/export`, { from: from || undefined, to: to || undefined })}><Download />Excel</Button>
        </Toolbar>
      ) : null}
      <Card>
        {tab === "breakdowns"
          ? <DataTable columns={breakdownCols} data={breakdowns.data} loading={breakdowns.isLoading} getRowId={(b) => b.id} onRowClick={(b) => setBreakdown(b.id)} empty={<p className="py-10 text-center text-muted">No breakdowns reported</p>} />
          : tab === "drivers"
          ? <DataTable columns={driverCols} data={drivers.data} loading={drivers.isLoading} getRowId={(d) => d.id} paginate={false} onRowClick={seeProfiles ? (d) => setProfile(d.id) : undefined} />
          : <DataTable columns={truckCols} data={vehicles.data} loading={vehicles.isLoading} getRowId={(v) => v.id} paginate={false} empty={<p className="flex items-center justify-center gap-2 py-10 text-muted"><Truck className="size-4" />No trucks yet</p>} />}
      </Card>
      <TruckDialog value={truck} onClose={() => setTruck(null)} />
      <DriverDialog value={driver} vehicles={vehicles.data} onClose={() => setDriver(null)} />
      <DriverSheet id={seeProfiles ? profile : null} manage={manage} onClose={() => setProfile(null)} onEdit={(d) => setDriver(d)} />
      <ReportBreakdownDialog truck={broke} onClose={() => setBroke(null)} onReported={(d) => setBreakdown(d.breakdown.id)} />
      <TruckHistoryDialog truck={history} onClose={() => setHistory(null)} onOpenBreakdown={(id) => setBreakdown(id)} />
      <FuelLogDialog truck={fuelLog} onClose={() => setFuelLog(null)} />
      <BreakdownSheet id={breakdown} onClose={() => setBreakdown(null)} />
      <ConfirmDialog open={!!hold} onClose={() => setHold(null)} title={`Put ${hold?.regNo ?? ""} on hold`} action="Put on hold" note="required" noteLabel="Why"
        description="It takes no bookings and can't leave until it is back in service. Bookings it already has show that another truck must take them."
        onConfirm={(reason) => holdIt.mutateAsync({ id: hold!.id, reason })} />
      <ConfirmDialog open={!!release} onClose={() => setRelease(null)} title={`${release?.regNo ?? ""} back in service`} action="Back in service"
        description={release?.holdReason ? `On hold: ${release.holdReason}` : undefined} onConfirm={() => releaseIt.mutateAsync(release!.id)} />
    </>
  );
}

function TruckDialog({ value, onClose }: { value: Vehicle | "new" | null; onClose: () => void }) {
  const v = value && value !== "new" ? value : null;
  const blank = { regNo: "", kind: "TIPPER", makeModel: "", capacityT: "", status: "AVAILABLE", roadworthyUntil: "", insuranceUntil: "", storedTareKg: "", notes: "",
    fuelType: "DIESEL", tankLitres: "", odometerKm: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(v ? { regNo: v.regNo, kind: v.kind, makeModel: v.makeModel ?? "", capacityT: String(toNumber(v.capacityT)), status: v.status, roadworthyUntil: v.roadworthyUntil ?? "",
      insuranceUntil: v.insuranceUntil ?? "", storedTareKg: v.storedTareKg ? String(toNumber(v.storedTareKg)) : "", notes: v.notes ?? "",
      fuelType: v.fuelType ?? "DIESEL", tankLitres: v.tankLitres ? String(toNumber(v.tankLitres)) : "", odometerKm: v.odometerKm != null ? String(v.odometerKm) : "" } : blank);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(v ? `${OPS}/fleet/vehicles/${v.id}` : `${OPS}/fleet/vehicles`, {
    method: v ? "PATCH" : "POST",
    body: { ...f, makeModel: f.makeModel || null, roadworthyUntil: f.roadworthyUntil || null, insuranceUntil: f.insuranceUntil || null,
      storedTareKg: f.storedTareKg || null, notes: f.notes || null, tankLitres: f.tankLitres || null, odometerKm: f.odometerKm ? Number(f.odometerKm) : null,
      version: v?.version ?? null },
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
        <Field label="Fuel"><NativeSelect value={f.fuelType} onChange={set("fuelType")}><option value="DIESEL">Diesel</option><option value="PETROL">Petrol</option></NativeSelect></Field>
        <Field label="Tank (litres)" hint="Fuel asked for can't be more than the tank holds"><Input inputMode="decimal" value={f.tankLitres} onChange={(e) => setF({ ...f, tankLitres: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Odometer (km)" hint={v?.odometerAt ? `Last read ${date(v.odometerAt)}; fuel issued updates it` : "Fuel issued updates it"}>
          <Input inputMode="numeric" value={f.odometerKm} onChange={(e) => setF({ ...f, odometerKm: e.target.value.replace(/\D/g, "") })} className="text-right tabular" /></Field>
        <Field label="Empty weight (kg)" hint="Updated each time the truck is weighed empty"><Input inputMode="decimal" value={f.storedTareKg} onChange={(e) => setF({ ...f, storedTareKg: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Roadworthy until"><Input type="date" value={f.roadworthyUntil} onChange={set("roadworthyUntil")} /></Field>
        <Field label="Insured until"><Input type="date" value={f.insuranceUntil} onChange={set("insuranceUntil")} /></Field>
        <Field label="Status" hint={f.status === "BROKEN_DOWN" ? "Changes when the breakdown is resolved" : f.status === "ON_HOLD" ? "Use Back in service in the list" : undefined}>{f.status === "BROKEN_DOWN"
          ? <NativeSelect value="BROKEN_DOWN" disabled><option value="BROKEN_DOWN">Broken down</option></NativeSelect>
          : f.status === "ON_HOLD" ? <NativeSelect value="ON_HOLD" disabled><option value="ON_HOLD">On hold</option></NativeSelect>
          : <NativeSelect value={f.status} onChange={set("status")}><option value="AVAILABLE">Available</option><option value="MAINTENANCE">In maintenance</option><option value="RETIRED">Retired</option></NativeSelect>}</Field>
      </div>
      <Field label="Notes (optional)" className="mt-4"><Textarea rows={2} value={f.notes} onChange={set("notes")} maxLength={500} /></Field>
    </Dialog>
  );
}

function DriverDialog({ value, vehicles, onClose }: { value: Driver | "new" | null; vehicles: Vehicle[] | undefined; onClose: () => void }) {
  const d = value && value !== "new" ? value : null;
  const blank = { name: "", phone: "", licenceNo: "", licenceClass: "", licenceUntil: "", status: "ACTIVE", statusReason: "", statusUntil: "", staffNo: "",
    nationalId: "", address: "", emergencyName: "", emergencyPhone: "", hiredOn: "", medicalUntil: "", defaultVehicleId: "", notes: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(d ? { name: d.name, phone: d.phone ?? "", licenceNo: d.licenceNo, licenceClass: d.licenceClass ?? "", licenceUntil: d.licenceUntil, status: d.status,
      statusReason: d.statusReason ?? "", statusUntil: d.statusUntil ?? "", staffNo: d.staffNo ?? "", nationalId: d.nationalId ?? "", address: d.address ?? "",
      emergencyName: d.emergencyName ?? "", emergencyPhone: d.emergencyPhone ?? "", hiredOn: d.hiredOn ?? "", medicalUntil: d.medicalUntil ?? "",
      defaultVehicleId: d.defaultVehicleId ?? "", notes: d.notes ?? "" } : blank);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const away = f.status === "ON_LEAVE" || f.status === "SUSPENDED";
  const save = useAction(() => api(d ? `${OPS}/fleet/drivers/${d.id}` : `${OPS}/fleet/drivers`, {
    method: d ? "PATCH" : "POST",
    body: { name: f.name, phone: f.phone || null, licenceNo: f.licenceNo, licenceClass: f.licenceClass || null, licenceUntil: f.licenceUntil || null,
      status: f.status, statusReason: f.status === "ACTIVE" ? null : f.statusReason || null, statusUntil: away ? f.statusUntil || null : null,
      staffNo: f.staffNo || null, nationalId: f.nationalId || null, address: f.address || null, emergencyName: f.emergencyName || null,
      emergencyPhone: f.emergencyPhone || null, hiredOn: f.hiredOn || null, medicalUntil: f.medicalUntil || null, defaultVehicleId: f.defaultVehicleId || null,
      notes: f.notes || null, version: d?.version ?? null },
  }), { success: d ? "Driver saved" : "Driver added", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const ok = !!f.name.trim() && !!f.licenceNo.trim() && !!f.licenceUntil && (!away || f.statusReason.trim().length >= 3);
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={d ? `Edit ${d.name}` : "Add a driver"} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!ok} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name"><Input value={f.name} onChange={set("name")} maxLength={120} /></Field>
        <Field label="Staff number (optional)"><Input value={f.staffNo} onChange={(e) => setF({ ...f, staffNo: e.target.value.toUpperCase() })} maxLength={30} className="font-mono" /></Field>
        <Field label="Phone"><Input value={f.phone} onChange={set("phone")} inputMode="tel" maxLength={20} placeholder="024 412 3456" /></Field>
        <Field label="Ghana Card number (optional)"><Input value={f.nationalId} onChange={(e) => setF({ ...f, nationalId: e.target.value.toUpperCase() })} maxLength={30} className="font-mono" placeholder="GHA-000000000-0" /></Field>
        <Field label="Licence number"><Input value={f.licenceNo} onChange={(e) => setF({ ...f, licenceNo: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
        <Field label="Licence class"><Input value={f.licenceClass} onChange={(e) => setF({ ...f, licenceClass: e.target.value.toUpperCase() })} maxLength={10} placeholder="E" /></Field>
        <Field label="Licence valid until"><Input type="date" value={f.licenceUntil} onChange={set("licenceUntil")} /></Field>
        <Field label="Medical certificate until (optional)"><Input type="date" value={f.medicalUntil} onChange={set("medicalUntil")} /></Field>
        <Field label="Hired on (optional)"><Input type="date" value={f.hiredOn} onChange={set("hiredOn")} max={today()} /></Field>
        <Field label="Usual truck (optional)">
          <NativeSelect value={f.defaultVehicleId} onChange={set("defaultVehicleId")}>
            <option value="">None</option>
            {(vehicles ?? []).filter((v) => v.status !== "RETIRED" || v.id === f.defaultVehicleId).map((v) => <option key={v.id} value={v.id}>{v.regNo} · {v.fleetNo}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Status" hint={d && f.status !== d.status && f.status !== "ACTIVE" ? "Not while the driver is out or booked on a trip" : undefined}>
          <NativeSelect value={f.status} onChange={set("status")}>
            {(Object.keys(DRIVER_STATUS) as Driver["status"][]).map((k) => <option key={k} value={k}>{DRIVER_STATUS[k][0]}</option>)}
          </NativeSelect>
        </Field>
        {away ? <Field label={f.status === "ON_LEAVE" ? "Back on (optional)" : "Suspended until (optional)"}><Input type="date" value={f.statusUntil} onChange={set("statusUntil")} min={today()} /></Field> : <div className="hidden sm:block" />}
        {f.status !== "ACTIVE" ? <Field label={away ? "Why" : "Note (optional)"} className="sm:col-span-2"><Input value={f.statusReason} onChange={set("statusReason")} maxLength={300} /></Field> : null}
        <Field label="Address (optional)" className="sm:col-span-2"><Input value={f.address} onChange={set("address")} maxLength={300} /></Field>
        <Field label="Emergency contact (optional)"><Input value={f.emergencyName} onChange={set("emergencyName")} maxLength={120} /></Field>
        <Field label="Their phone"><Input value={f.emergencyPhone} onChange={set("emergencyPhone")} inputMode="tel" maxLength={20} /></Field>
      </div>
      <Field label="Notes (optional)" className="mt-4"><Textarea rows={2} value={f.notes} onChange={set("notes")} maxLength={1000} /></Field>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ a driver's record */

function DriverSheet({ id, manage, onClose, onEdit }: { id: string | null; manage: boolean; onClose: () => void; onEdit: (d: Driver) => void }) {
  const p = useApi<DriverProfile>(id ? `${OPS}/fleet/drivers/${id}/profile` : null);
  const [logging, setLogging] = React.useState(false);
  const [linking, setLinking] = React.useState(false);
  const data = p.data && p.data.driver.id === id ? p.data : null;
  const d = data?.driver;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={d?.name ?? "Driver"}
      subtitle={d ? [d.staffNo, d.phone, d.defaultVehicleReg ? `usual truck ${d.defaultVehicleReg}` : null].filter(Boolean).join(" · ") : undefined}
      actions={d ? <Badge tone={DRIVER_STATUS[d.status][1]}>{DRIVER_STATUS[d.status][0]}</Badge> : null}>
      {!data || !d ? <p className="text-muted">Loading…</p> : (
        <div className="grid gap-6">
          {d.status !== "ACTIVE" && d.statusReason ? <p className="rounded-lg bg-warn/10 px-3 py-2 text-[13px] text-fg">{DRIVER_STATUS[d.status][0]}{d.statusUntil ? ` until ${date(d.statusUntil)}` : ""}: {d.statusReason}</p> : null}
          <div className="grid grid-cols-3 gap-3 sm:grid-cols-6">
            <Tile label="Trips" value={data.stats.trips} />
            <Tile label="Deliveries" value={data.stats.deliveries} />
            <Tile label="Loads" value={data.stats.loads} />
            <Tile label="Tracked" value={km(toNumber(data.stats.tracked_km))} />
            <Tile label="Off route" value={data.stats.off_route} tone={data.stats.off_route ? "warn" : undefined} />
            <Tile label="Incidents" value={data.stats.incidents} tone={data.stats.incidents ? "bad" : undefined} />
          </div>
          <Facts cols={3} items={[
            ["Licence", `${d.licenceNo}${d.licenceClass ? ` · class ${d.licenceClass}` : ""}`],
            ["Licence valid until", <span key="l" className={d.licenceUntil < today() ? "font-medium text-bad" : undefined}>{date(d.licenceUntil)}</span>],
            ["Medical certificate", d.medicalUntil ? <span key="m" className={d.medicalUntil < today() ? "font-medium text-bad" : undefined}>Until {date(d.medicalUntil)}</span> : "—"],
            ["Hired", d.hiredOn ? date(d.hiredOn) : "—"], ["Ghana Card", d.nationalId ?? "—"], ["Address", d.address ?? "—"],
            ["Emergency contact", d.emergencyName ? `${d.emergencyName}${d.emergencyPhone ? `, ${d.emergencyPhone}` : ""}` : "—"],
            ["Phone sign-in", d.userName ?? "Not linked: the driver can't use the trip pages yet"],
            ["Now", d.onTrip ? `Out on ${d.onTrip}` : d.nextBooking ? `Next trip ${dateTime(d.nextBooking)}` : "No trip booked"],
          ]} />
          {d.notes ? <p className="text-[13px] text-muted">{d.notes}</p> : null}
          {manage ? (
            <div className="flex flex-wrap gap-2">
              <Button onClick={() => onEdit(d)}><Pencil />Edit</Button>
              <Button onClick={() => setLinking(true)}>{d.userName ? "Change the phone sign-in" : "Link a phone sign-in"}</Button>
              <Button onClick={() => setLogging(true)}><Plus />Add to the log</Button>
            </div>
          ) : null}

          <section>
            <h3 className="mb-2 text-[13px] font-semibold text-ink">Log</h3>
            {!data.events.length ? <p className="text-[13px] text-faint">Nothing recorded yet.</p> : (
              <ul className="divide-y divide-border rounded-xl border border-border">
                {data.events.map((e) => (
                  <li key={e.id} className="grid gap-1 px-4 py-3">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge tone={DRIVER_EVENT[e.kind][1]}>{DRIVER_EVENT[e.kind][0]}</Badge>
                      <span className="text-[13.5px] font-medium text-ink">{e.title}</span>
                      <span className="ml-auto text-[12px] text-faint">{date(e.happenedOn)}{e.apptNo ? ` · ${e.apptNo}` : ""}</span>
                    </div>
                    {e.detail ? <p className="text-[13px] text-muted">{e.detail}</p> : null}
                    <p className="text-[11.5px] text-faint">Recorded by {e.recordedName}</p>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <section>
            <h3 className="mb-2 text-[13px] font-semibold text-ink">Trips lately</h3>
            <MiniTable rows={data.trips} empty="No trips yet." cols={[
              { h: "Trip", c: (t) => <div><p className="font-mono text-[12.5px] text-ink">{t.apptNo}</p><p className="text-[11.5px] text-faint">{PURPOSE[t.purpose]}</p></div> },
              { h: "When", c: (t) => dateTime(t.departedAt ?? t.departAt) },
              { h: "Truck", c: (t) => <span className="font-mono text-[12.5px]">{t.vehicleReg}</span> },
              { h: "Loads", right: true, c: (t) => t.tripsPlanned > 1 ? `${t.tripsDone} of ${t.tripsPlanned}` : "—" },
              { h: "Status", c: (t) => <OpsBadge status={t.status} /> },
            ]} />
          </section>

          <section>
            <h3 className="mb-2 text-[13px] font-semibold text-ink">Fuel asked for</h3>
            <MiniTable rows={data.fuel} empty="No fuel asked for." cols={[
              { h: "Request", c: (r) => <div><p className="font-mono text-[12.5px] text-ink">{r.requestNo}</p><p className="text-[11.5px] text-faint">{date(r.requestedAt)}</p></div> },
              { h: "Truck", c: (r) => <span className="font-mono text-[12.5px]">{r.vehicleReg}</span> },
              { h: "Litres", right: true, c: (r) => `${toNumber(r.issuedLitres ?? r.approvedLitres ?? r.litres)} L` },
              { h: "Status", c: (r) => <FuelBadge status={r.status} /> },
            ]} />
          </section>

          <section>
            <h3 className="mb-2 text-[13px] font-semibold text-ink">Breakdowns on their trips</h3>
            <MiniTable rows={data.breakdowns} empty="None." cols={[
              { h: "Breakdown", c: (b) => <div><p className="font-mono text-[12.5px] text-ink">{b.breakdown_no}</p><p className="text-[11.5px] text-faint">{dateTime(b.occurred_at)}</p></div> },
              { h: "Truck", c: (b) => <span className="font-mono text-[12.5px]">{b.vehicle_reg}</span> },
              { h: "Where · what", c: (b) => <div><p className="text-fg">{b.location}</p><p className="text-[11.5px] text-faint">{b.description}</p></div> },
              { h: "Status", c: (b) => <OpsBadge status={b.status} context="breakdown" /> },
            ]} />
          </section>
          <LogDialog driver={logging ? d : null} trips={data.trips} onClose={() => setLogging(false)} />
          <SignInDialog driver={linking ? d : null} onClose={() => setLinking(false)} />
        </div>
      )}
    </Sheet>
  );
}

function LogDialog({ driver, trips, onClose }: { driver: Driver | null; trips: DriverProfile["trips"]; onClose: () => void }) {
  const blank = { kind: "NOTE", happenedOn: today(), title: "", detail: "", appointmentId: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => { if (driver) setF({ ...blank, happenedOn: today() }); }, [driver]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(`${OPS}/fleet/drivers/${driver!.id}/events`, {
    body: { kind: f.kind, happenedOn: f.happenedOn || null, title: f.title, detail: f.detail || null, appointmentId: f.appointmentId || null },
  }), { success: "Added to the log", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const kinds = (Object.keys(DRIVER_EVENT) as DriverEventKind[]).filter((k) => k !== "STATUS");
  return (
    <Dialog open={!!driver} onOpenChange={(o) => !o && onClose()} title={driver ? `Add to ${driver.name}'s log` : "Add to the log"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={f.title.trim().length < 3} onClick={() => save.mutate(undefined)}>Add</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="What"><NativeSelect value={f.kind} onChange={set("kind")}>{kinds.map((k) => <option key={k} value={k}>{DRIVER_EVENT[k][0]}</option>)}</NativeSelect></Field>
        <Field label="When"><Input type="date" value={f.happenedOn} onChange={set("happenedOn")} max={today()} /></Field>
        <Field label="In a few words" className="sm:col-span-2"><Input value={f.title} onChange={set("title")} maxLength={200} placeholder="Defensive driving course passed" /></Field>
        <Field label="On a trip (optional)" className="sm:col-span-2">
          <NativeSelect value={f.appointmentId} onChange={set("appointmentId")}>
            <option value="">None</option>
            {trips.map((t) => <option key={t.id} value={t.id}>{t.apptNo} · {PURPOSE[t.purpose]} · {date(t.departAt)}</option>)}
          </NativeSelect>
        </Field>
      </div>
      <Field label="Detail (optional)" className="mt-4"><Textarea rows={3} value={f.detail} onChange={set("detail")} maxLength={2000} /></Field>
    </Dialog>
  );
}

function SignInDialog({ driver, onClose }: { driver: Driver | null; onClose: () => void }) {
  const signIns = useApi<DriverSignIn[]>(driver ? `${OPS}/fleet/driver-sign-ins` : null);
  const [userId, setUserId] = React.useState("");
  React.useEffect(() => { if (driver) setUserId(driver.userId ?? ""); }, [driver]);
  const save = useAction(() => api(`${OPS}/fleet/drivers/${driver!.id}/sign-in`, { method: "PUT", body: { userId: userId || null } }),
    { success: userId ? "Sign-in linked" : "Sign-in removed", invalidate, onSuccess: onClose });
  const free = (signIns.data ?? []).filter((s) => !s.driver || s.id === driver?.userId);
  return (
    <Dialog open={!!driver} onOpenChange={(o) => !o && onClose()} title="Phone sign-in"
      description="The sign-in the driver uses on their phone to see their trips, choose routes and share the truck's location. It needs the Driver role in Manage Staff."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={userId === (driver?.userId ?? "")} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <Field label="Sign-in" hint={signIns.data && !free.length ? "No sign-in with the Driver role is free. Give the role in Manage Staff first." : undefined}>
        <NativeSelect value={userId} onChange={(e) => setUserId(e.target.value)}>
          <option value="">None</option>
          {free.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.username})</option>)}
        </NativeSelect>
      </Field>
    </Dialog>
  );
}
