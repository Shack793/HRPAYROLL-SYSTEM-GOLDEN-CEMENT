"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import { CalendarCheck, Navigation, Plus } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { useBulkBooking } from "@/components/fleet/bulk-booking";
import { FleetMap, MAP_COLORS } from "@/components/fleet/fleet-map";
import { RouteChooser } from "@/components/fleet/route-chooser";
import { LoadList, TripTimeline } from "@/components/fleet/trip-timeline";
import { ConfirmDialog, DecideButtons, DecideDialog, OpsBadge } from "@/components/operations/bits";
import { ReplaceTruckDialog } from "@/components/operations/breakdowns";
import { OperationsError } from "@/components/operations/workspace";
import { DateRange, Facts, Toolbar, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { arrival, type BulkBooking, clock, type GoogleWay, googleMapsUrl, km, type LatLng, minutes, ROUTE_STATUS, type RouteOptions, type TripEvent, type TripLoad } from "@/lib/fleet";
import { useCan, useMe } from "@/lib/me";
import {
  type Appointment, type AppointmentOptions, decimalInput, type Driver, isoFromLocal, localFromIso, OPS, PURPOSE, type Purpose, tonnesOf, TRUCK_KIND,
  type Vehicle,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

function what(a: Appointment) {
  if (a.purpose === "RAW_MATERIAL_PICKUP") {
    return `${a.itemCode ?? ""} ${a.expectedTonnes ? tonnesOf(a.expectedTonnes) : ""}${a.tripsPlanned > 1 ? ` × ${a.tripsPlanned} loads` : ""} from ${a.supplierName ?? ""}`.trim();
  }
  if (a.purpose === "FINISHED_PRODUCT_DELIVERY") return `${a.orderNo ?? ""} for ${a.customerName ?? ""}`;
  return a.destination ?? "";
}

/**
 * Company trucks booked out: raw-material pickups (out and back through the weighbridge, several loads on one booking when
 * it says so) and deliveries to customers, each with its route, its loads, its timeline and the delivery's proof.
 */
export default function Appointments() {
  const can = useCan();
  const router = useRouter();
  // The weighbridge and the gate see every truck with a booking, whatever its date; the appointments desk works in dates.
  const desk = !can("APPOINTMENTS_MANAGE") && !can("OPERATIONS_OVERSIGHT") && !can("FLEET_MANAGE");
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(desk ? "" : today(-7)));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(desk ? "" : today(30)));
  const all = !from && !to;
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [purpose, setPurpose] = useQueryState("purpose", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [book, setBook] = React.useState<Appointment | "new" | null>(null);
  // Supply's "Book a truck" on a discharge: a pickup for it, filled in.
  const [bookFor, setBookFor] = useQueryState("book", parseAsString);
  // Bulk bookings' "Book trucks in bulk": the booking, in bulk.
  const [bulkFor, setBulkFor] = useQueryState("bulk", parseAsString);
  React.useEffect(() => { if (bookFor || bulkFor) setBook("new"); }, [bookFor, bulkFor]);
  const list = useApi<Appointment[]>(`${OPS}/appointments`, { from: from || undefined, to: to || undefined, all: all || undefined, status: status || undefined, purpose: purpose || undefined },
    { keepPrevious: true, refetchInterval: 60_000 });
  const one = useApi<Appointment>(open ? `${OPS}/appointments/${open}` : null);
  const current = open ? one.data ?? list.data?.find((a) => a.id === open) ?? null : null;
  const cols = React.useMemo<ColumnDef<Appointment, unknown>[]>(() => [
    { accessorKey: "apptNo", header: "Booking", cell: ({ row: { original: a } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{a.apptNo}</p>
      <p className="text-[11.5px] text-faint">{PURPOSE[a.purpose]}{a.bulkNo ? <> · <Link href={`/operations/bulk/${a.bulkId}`} onClick={(e) => e.stopPropagation()} className="font-mono text-accent hover:underline">{a.bulkNo}</Link></> : null}</p></div> },
    { accessorKey: "departAt", header: "Leaves · back by", cell: ({ row: { original: a } }) => <div><p className="text-fg">{dateTime(a.departAt)}</p><p className="text-[11.5px] text-faint">{dateTime(a.returnBy)}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: a } }) => <span className="font-mono text-[13px] font-semibold text-ink">{a.vehicleReg}</span> },
    { accessorKey: "driverName", header: "Driver", cell: ({ row: { original: a } }) => <span className="text-fg">{a.driverName}</span> },
    // Sorts by the material (raw-material pickups start with it), the order or the destination.
    { id: "what", accessorFn: (a) => what(a).toLowerCase(), header: "What", cell: ({ row: { original: a } }) => <div><p className="text-muted">{what(a)}</p>
      <p className="flex flex-wrap gap-x-2 text-[11.5px] text-faint">{a.tripsPlanned > 1 ? <span className="font-medium text-accent">{a.tripsDone} of {a.tripsPlanned} loads in</span> : null}
        {a.routeStatus ? <span>Route {ROUTE_STATUS[a.routeStatus][0].toLowerCase()}</span> : a.status === "SCHEDULED" ? <span className="text-warn">No route yet</span> : null}
        {a.dischargeNo ? <span>{a.dischargeNo}</span> : null}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: a } }) => <OpsBadge status={a.status} /> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Truck appointments"
        actions={can("APPOINTMENTS_MANAGE") ? <Button variant="primary" onClick={() => setBook("new")}><Plus />Book a truck</Button> : null} />
      <Toolbar>
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} />
        <NativeSelect value={purpose} onChange={(e) => setPurpose(e.target.value || null)} className="h-9 w-52" aria-label="Purpose">
          <option value="">Every purpose</option>{Object.entries(PURPOSE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </NativeSelect>
        <NativeSelect value={status} onChange={(e) => setStatus(e.target.value || null)} className="h-9 w-44" aria-label="Status">
          <option value="">Every status</option>
          {["SCHEDULED", "DEPARTED", "BETWEEN_TRIPS", "RETURNED", "COMPLETED", "REPLACED", "CANCELLED"].map((s) => <option key={s} value={s}>{{ SCHEDULED: "Booked", DEPARTED: "Out", BETWEEN_TRIPS: "Between loads", RETURNED: "Back", COMPLETED: "Completed", REPLACED: "Taken over", CANCELLED: "Cancelled" }[s]}</option>)}
        </NativeSelect>
      </Toolbar>
      {list.error ? <OperationsError message={list.error.message} retry={() => list.refetch()} /> : null}
      <Card>
        <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(a) => a.id} onRowClick={(a) => setOpen(a.id)}
          empty={<EmptyState icon={<CalendarCheck />} title={all ? "No trucks booked" : "No bookings in these dates"} />} />
      </Card>
      <AppointmentSheet appointment={current} onClose={() => setOpen(null)} onChange={(a) => { setOpen(null); setBook(a); }} />
      <BookingDialog value={book} dischargeId={bookFor} startBulk={!!bulkFor} onClose={() => { setBook(null); if (bookFor) setBookFor(null); if (bulkFor) setBulkFor(null); }} onBooked={(a) => setOpen(a.id)}
        onBulkBooked={(b) => router.push(`/operations/bulk/${b.id}`)} />
    </>
  );
}

function AppointmentSheet({ appointment: a, onClose, onChange }: { appointment: Appointment | null; onClose: () => void; onChange: (a: Appointment) => void }) {
  const can = useCan();
  const [scan, setScan] = useQueryState("scan", parseAsString);
  const pass = useApi<{appointment:Appointment;direction:string;valid:boolean;message:string}>(scan ? `${OPS}/appointments/scan` : null, {code:scan}, {refetchInterval:5_000});
  const usePass = useAction(() => api(`${OPS}/appointments/scan`,{body:{code:scan}}), {success:"Appointment QR consumed",invalidate});
  const [pick, setPick] = React.useState<null | "cancel" | "depart" | "arrive" | "finish">(null);
  const [extend, setExtend] = React.useState(false);
  const [deliver, setDeliver] = React.useState(false);
  const [replace, setReplace] = React.useState<Appointment | null>(null);
  const base = `${OPS}/appointments/${a?.id}`;
  const cancel = useAction((reason: string) => api(`${base}/cancel`, { body: { reason } }), { success: "Booking cancelled", invalidate });
  const depart = useAction(() => api(`${base}/depart`, { body: {} }), { success: "Truck has left", invalidate });
  const arrive = useAction(() => api(`${base}/arrive`, { body: {} }), { success: "Truck is back", invalidate });
  const finish = useAction((reason: string) => api(`${base}/finish`, { body: { reason } }), { success: "Booking finished", invalidate });
  const fleetEyes = can("APPOINTMENTS_MANAGE") || can("FLEET_APPROVE") || can("FLEET_TRACK") || can("OPERATIONS_OVERSIGHT");
  const loads = useApi<TripLoad[]>(a && a.purpose === "RAW_MATERIAL_PICKUP" ? `${base}/loads` : null);
  const timeline = useApi<TripEvent[]>(a ? `${base}/timeline` : null);
  const manage = can("APPOINTMENTS_MANAGE");
  // Pickups and errands are let out here; a delivery leaves on its loading slip, and a pickup comes back on its weighbridge receipt.
  // A relief truck for a delivery leaves empty to meet the broken-down truck. Deliveries and errands are marked back here.
  const relief = !!a?.replacesId;
  const leaves = !!a && (a.purpose !== "FINISHED_PRODUCT_DELIVERY" || relief);
  const returns = !!a && a.purpose !== "RAW_MATERIAL_PICKUP";
  const onTheRoad = !!a && (a.status === "DEPARTED" || a.status === "BETWEEN_TRIPS");
  return (
    <><Dialog open={!!scan} onOpenChange={o=>!o&&setScan(null)} title="Appointment gate pass" footer={<><Button onClick={()=>setScan(null)}>Close</Button>{(can("GATE_RECORD") || can("APPOINTMENTS_MANAGE")) ? <Button variant="primary" disabled={!pass.data?.valid || usePass.isPending} onClick={()=>usePass.mutate(undefined)}>Confirm truck and use QR</Button>:null}</>}>{pass.data ? <div className="grid gap-3"><p className="font-semibold">{pass.data.appointment.vehicleReg} · {pass.data.direction}</p><p>{pass.data.appointment.driverName} · {pass.data.appointment.apptNo}</p><p>{pass.data.message}</p></div>:<p>{pass.error?.message ?? "Checking appointment…"}</p>}</Dialog>
    <Sheet open={!!a} onOpenChange={(o) => !o && onClose()} title={a ? <span className="font-mono">{a.apptNo}</span> : "Booking"}
      subtitle={a ? `${PURPOSE[a.purpose]} · ${a.vehicleReg} · ${a.driverName}` : undefined} actions={a ? <OpsBadge status={a.status} /> : null}>
      {a ? (
        <div className="grid gap-5"><a className="text-sm font-medium text-accent hover:underline" href={`/api/bff${OPS}/appointments/${a.id}/pass.pdf`} target="_blank" rel="noopener">Print appointment · incoming and outgoing QR passes</a>
          <Facts cols={2} items={[
            ["Leaves", dateTime(a.departAt)], ["Back by", dateTime(a.returnBy)],
            ["Truck", `${a.vehicleReg} · ${TRUCK_KIND[a.vehicleKind as Vehicle["kind"]] ?? a.vehicleKind} · ${toNumber(a.capacityT)} t`], ["Driver", `${a.driverName}${a.driverPhone ? ` · ${a.driverPhone}` : ""}`],
            ...(a.purpose === "RAW_MATERIAL_PICKUP"
              ? [["Collecting", `${a.itemCode} from ${a.supplierName}`], ["Expected", a.expectedTonnes ? `${tonnesOf(a.expectedTonnes)}${a.tripsPlanned > 1 ? " a load" : ""}` : null],
                ["Loads", a.tripsPlanned > 1 ? `${a.tripsDone} of ${a.tripsPlanned} in` : "One"], ["Discharge", a.dischargeNo],
                ["Pickup place", a.placeName ?? a.pickupLocation], ["Weighing", a.tripRef]] as [string, React.ReactNode][]
              : a.purpose === "FINISHED_PRODUCT_DELIVERY"
                ? [["Order", `${a.orderNo} · ${a.customerName}`], ["Deliver to", a.placeName ?? a.destination]] as [string, React.ReactNode][]
                : [["Going to", a.placeName ?? a.destination]] as [string, React.ReactNode][]),
            ...(a.bulkNo ? [["Bulk booking", <Link key="bulk" href={`/operations/bulk/${a.bulkId}`} className="font-mono text-accent hover:underline">{a.bulkNo}</Link>]] as [string, React.ReactNode][] : []),
            ["Left", a.departedAt ? dateTime(a.departedAt) : null], ["Back", a.returnedAt ? dateTime(a.returnedAt) : null],
            ...(a.replacesNo ? [["Takes over", `${a.replacesNo} (broken down)`]] as [string, React.ReactNode][] : []),
            ...(a.relievedBy ? [["Taken over by", `${a.relievedBy}${a.replacedAt ? `, ${dateTime(a.replacedAt)}` : ""}`]] as [string, React.ReactNode][] : []),
          ]} />
          {a.note ? <p className="text-[13px] text-fg">{a.note}</p> : null}
          {a.cancelReason ? <p className="text-[12.5px] text-muted">Cancelled {dateTime(a.cancelledAt)}: {a.cancelReason}</p> : null}
          {a.finishedNote ? <p className="text-[12.5px] text-muted">Finished early: {a.finishedNote}</p> : null}
          {a.deliveredAt ? (
            <div className="grid gap-1 rounded-xl border border-good/30 bg-good/5 p-3 text-[13px]">
              <p className="font-medium text-ink">Delivered {dateTime(a.deliveredAt)} · received by {a.receivedBy}{a.receiverPhone ? `, ${a.receiverPhone}` : ""}</p>
              {a.deliveryNote ? <p className="text-muted">{a.deliveryNote}</p> : null}
              <p className="flex flex-wrap gap-3">
                {a.deliveryPhoto ? <a className="font-medium text-accent hover:underline" href={`/api/bff${OPS}/appointments/${a.id}/delivery-photo`} target="_blank" rel="noopener">Photo of the signed waybill</a> : null}
                {a.deliveredLat != null && a.deliveredLng != null ? <span className="text-faint">Where: {a.deliveredLat.toFixed(5)}, {a.deliveredLng.toFixed(5)}</span> : null}
              </p>
            </div>
          ) : null}
          {fleetEyes ? <TripRoute appointment={a} /> : null}
          {a.purpose === "RAW_MATERIAL_PICKUP" ? <section><p className="mb-2 text-[13px] font-semibold text-ink">Loads</p><LoadList loads={loads.data} planned={a.tripsPlanned} /></section> : null}
          {onTheRoad && fleetEyes ? <Link href={`/operations/tracking?trip=${a.id}`} className="inline-flex items-center gap-1.5 text-[13px] font-medium text-accent hover:underline"><Navigation className="size-4" />Follow on the map</Link> : null}
          <p className="text-[12px] text-faint">Booked by {a.createdName}, {date(a.createdAt)}</p>
          {manage ? (
            <div className="flex flex-wrap gap-2 border-t border-border pt-4">
              {leaves && a.status === "SCHEDULED" ? <Button variant="primary" onClick={() => setPick("depart")}>Truck has left</Button> : null}
              {leaves && a.status === "BETWEEN_TRIPS" ? <Button variant="primary" onClick={() => setPick("depart")}>Out for load {a.tripsDone + 1}</Button> : null}
              {a.purpose === "FINISHED_PRODUCT_DELIVERY" && a.status === "DEPARTED" && !a.deliveredAt ? <Button onClick={() => setDeliver(true)}>Confirm the delivery</Button> : null}
              {returns && a.status === "DEPARTED" ? <Button variant="primary" onClick={() => setPick("arrive")}>Truck is back</Button> : null}
              {a.purpose === "RAW_MATERIAL_PICKUP" && onTheRoad ? <Button onClick={() => setExtend(true)}>More loads or time</Button> : null}
              {a.status === "BETWEEN_TRIPS" ? <Button variant="ghost" onClick={() => setPick("finish")}>Finish early</Button> : null}
              {a.status === "SCHEDULED" && !relief ? <Button onClick={() => onChange(a)}>Change</Button> : null}
              {a.status === "SCHEDULED" ? <Button onClick={() => setReplace(a)}>Replace truck</Button> : null}
              {a.status === "SCHEDULED" ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("cancel")}>Cancel booking</Button> : null}
            </div>
          ) : null}
        </div>
      ) : null}
      {a ? <>
        <ConfirmDialog open={pick === "cancel"} onClose={() => setPick(null)} title={`Cancel ${a.apptNo}`} action="Cancel booking" danger note="required" noteLabel="Reason" onConfirm={(r) => cancel.mutateAsync(r)} />
        <ConfirmDialog open={pick === "depart"} onClose={() => setPick(null)} title={a.status === "BETWEEN_TRIPS" ? `${a.vehicleReg} is out for load ${a.tripsDone + 1}` : `${a.vehicleReg} has left`}
          figures={[["Truck", a.vehicleReg], ["Driver", a.driverName], ["Back by", dateTime(a.returnBy)], ...(a.tripsPlanned > 1 ? [["Loads", `${a.tripsDone} of ${a.tripsPlanned} in`]] as [string, string][] : [])]}
          action="Mark as left" onConfirm={() => depart.mutateAsync(undefined)} />
        <ConfirmDialog open={pick === "finish"} onClose={() => setPick(null)} title={`Finish ${a.apptNo} after ${a.tripsDone} load${a.tripsDone === 1 ? "" : "s"}`}
          description={`${a.tripsPlanned} were booked. The truck stays at the plant and the booking is completed.`} action="Finish" note="required" noteLabel="Why it ends early"
          onConfirm={(r) => finish.mutateAsync(r)} />
        <ExtendDialog appointment={extend ? a : null} onClose={() => setExtend(false)} />
        <DeliveredDialog appointment={deliver ? a : null} onClose={() => setDeliver(false)} />
        <ConfirmDialog open={pick === "arrive"} onClose={() => setPick(null)} title={`${a.vehicleReg} is back`} action="Mark as back" onConfirm={() => arrive.mutateAsync(undefined)} />
        <ReplaceTruckDialog appointment={replace} onClose={() => setReplace(null)} />
      </> : null}
      {a ? <section className="mt-6"><p className="mb-2 text-[13px] font-semibold text-ink">Timeline</p><TripTimeline events={timeline.data} /></section> : null}
    </Sheet></>
  );
}

/**
 * The trip's route: the one chosen and where it stands, on the map with its arrival time; approved or sent back here by a
 * supervisor or the appointments office (never by whoever chose it); chosen here for a driver without a phone.
 */
function TripRoute({ appointment: a }: { appointment: Appointment }) {
  const can = useCan();
  const me = useMe();
  const base = `${OPS}/appointments/${a.id}`;
  const options = useApi<RouteOptions>(`${base}/route`, undefined, { refetchInterval: 30_000 });
  // The points that keep Google Maps on the route, the same ones the driver's phone gets.
  const routeId = options.data?.current?.id ?? null;
  const google = useApi<GoogleWay>(routeId ? `${base}/route/google` : null, routeId ? { route: routeId } : undefined);
  const [choosing, setChoosing] = React.useState(false);
  const [deciding, setDeciding] = React.useState<"approve" | "decline" | null>(null);
  const decide = useAction(({ approve, note }: { approve: boolean; note: string }) =>
    api(`${OPS}/fleet/trip-routes/${options.data!.current!.id}/${approve ? "approve" : "reject"}`, { body: { note: note || null } }),
  { success: (_, v) => (v.approve ? "Route approved" : "Route sent back"), invalidate });
  const o = options.data;
  if (!o) return null;
  const r = o.current;
  const plant: LatLng | null = o.plant ? [o.plant.lat, o.plant.lng] : null;
  const dest: LatLng | null = o.destination ? [o.destination.lat, o.destination.lng] : null;
  const leaveAt = a.status === "SCHEDULED" ? a.departAt : null;
  return (
    <section className="grid gap-3 rounded-xl border border-border p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-[13px] font-semibold text-ink">Route</p>
        {r ? <Badge tone={ROUTE_STATUS[r.status][1]}>{ROUTE_STATUS[r.status][0]}</Badge> : <Badge tone={o.required && a.status === "SCHEDULED" ? "warn" : "neutral"}>None chosen</Badge>}
      </div>
      {r ? <>
        <p className="text-[13px]"><span className="font-medium text-ink">{r.name}</span> · {km(r.distanceKm)} · about {minutes(r.durationMin)}
          {a.status === "SCHEDULED" || a.status === "DEPARTED" ? <> · arrives about <span className="font-medium">{clock(arrival(a.status === "DEPARTED" ? a.departedAt : leaveAt, r.durationMin))}</span></> : null}</p>
        <p className="text-[12px] text-muted">Chosen by {r.proposedName}, {dateTime(r.proposedAt)}{r.decidedName ? ` · ${r.status === "APPROVED" ? "approved" : "sent back"} by ${r.decidedName}` : ""}</p>
        <a href={googleMapsUrl(r.path, { points: google.data?.tripRouteId === r.id ? google.data.points : null }) ?? undefined} target="_blank" rel="noopener noreferrer"
          className="inline-flex w-fit items-center gap-1.5 text-[13px] font-medium text-accent hover:underline"><Navigation className="size-4" />Open this route in Google Maps</a>
        {r.proposerNote ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-fg">“{r.proposerNote}”</p> : null}
        <FleetMap height={240} fitKey={r.id} lines={[{ id: "r", points: r.path, color: r.status === "APPROVED" ? MAP_COLORS.route : MAP_COLORS.chosen, weight: 6 }]}
          pins={[...(plant ? [{ id: "plant", at: plant, kind: "plant" as const, label: o.plant!.name }] : []), ...(dest ? [{ id: "dest", at: dest, kind: "end" as const, label: o.destination!.name }] : [])]}
          label={`Route for ${a.apptNo}`} />
      </> : o.required && a.status === "SCHEDULED" ? <p className="text-[12.5px] text-warn">{a.purpose === "FINISHED_PRODUCT_DELIVERY" && !a.replacesId
        ? "The driver chooses the route on their phone. A delivery that leaves without an approved one is flagged."
        : "The truck can't leave until a route is chosen and approved."}</p> : null}
      <div className="flex flex-wrap gap-2">
        {r?.status === "PROPOSED" && can("FLEET_APPROVE") && r.proposedBy !== me.id ? <DecideButtons onPick={setDeciding} /> : null}
        {r?.status === "PROPOSED" && r.proposedBy === me.id ? <span className="text-[12px] text-muted">You chose it: someone else approves it.</span> : null}
        {o.editable && can("APPOINTMENTS_MANAGE") ? <Button size="sm" onClick={() => setChoosing((v) => !v)}>{choosing ? "Close" : r ? "Choose another route" : "Choose the route for the driver"}</Button> : null}
      </div>
      {choosing ? <RouteChooser options={o} base={base} leaveAt={leaveAt} onSent={() => { setChoosing(false); void options.refetch(); }} /> : null}
      <DecideDialog value={deciding} onClose={() => setDeciding(null)} what={`the route for ${a.apptNo}`}
        figures={r ? [["Trip", `${a.apptNo} · ${a.vehicleReg}`], ["Route", r.name], ["Distance", km(r.distanceKm)], ["Chosen by", r.proposedName]] : undefined}
        onDecide={(approve, note) => decide.mutateAsync({ approve, note })} />
    </section>
  );
}

/** More loads, or more time, for a pickup already going back and forth. */
function ExtendDialog({ appointment: a, onClose }: { appointment: Appointment | null; onClose: () => void }) {
  const [f, setF] = React.useState({ trips: "", returnBy: "" });
  React.useEffect(() => { if (a) setF({ trips: String(a.tripsPlanned), returnBy: localFromIso(a.returnBy) }); }, [a]);
  const save = useAction(() => api(`${OPS}/appointments/${a!.id}/extend`, { body: { tripsPlanned: f.trips ? Number(f.trips) : null, returnBy: f.returnBy ? isoFromLocal(f.returnBy) : null } }),
    { success: "Booking extended", invalidate, onSuccess: onClose });
  const ok = !!a && Number(f.trips) >= Math.max(1, a.tripsDone + (a.status === "DEPARTED" ? 1 : 0)) && Number(f.trips) <= 60 && !!f.returnBy;
  return (
    <Dialog open={!!a} onOpenChange={(o) => !o && onClose()} title={a ? `More loads or time for ${a.apptNo}` : "Extend"}
      description="The truck and driver must be free, and their papers valid, until the new time."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Loads in all" hint={a ? `${a.tripsDone} in so far` : undefined}><Input inputMode="numeric" value={f.trips} onChange={(e) => setF({ ...f, trips: e.target.value.replace(/\D/g, "").slice(0, 2) })} className="text-right tabular" /></Field>
        <Field label="Due back by"><Input type="datetime-local" value={f.returnBy} onChange={(e) => setF({ ...f, returnBy: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

/** The office confirms a delivery for a driver who can't (who received the cement). */
function DeliveredDialog({ appointment: a, onClose }: { appointment: Appointment | null; onClose: () => void }) {
  const [f, setF] = React.useState({ receivedBy: "", receiverPhone: "", note: "" });
  React.useEffect(() => { if (a) setF({ receivedBy: "", receiverPhone: "", note: "" }); }, [a]);
  const save = useAction(() => api(`${OPS}/appointments/${a!.id}/delivered`, { body: { receivedBy: f.receivedBy, receiverPhone: f.receiverPhone || null, note: f.note || null } }),
    { success: "Delivery confirmed", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!a} onOpenChange={(o) => !o && onClose()} title={a ? `${a.orderNo ?? a.apptNo} delivered` : "Delivered"}
      description="Usually the driver confirms on their phone, with a photo of the signed waybill."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={f.receivedBy.trim().length < 2} loading={save.isPending} onClick={() => save.mutate(undefined)}>Confirm</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Received by" className="sm:col-span-2"><Input value={f.receivedBy} onChange={(e) => setF({ ...f, receivedBy: e.target.value })} maxLength={120} /></Field>
        <Field label="Their phone (optional)"><Input inputMode="tel" value={f.receiverPhone} onChange={(e) => setF({ ...f, receiverPhone: e.target.value })} maxLength={20} /></Field>
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} /></Field>
      </div>
    </Dialog>
  );
}

function BookingDialog({ value, dischargeId, startBulk, onClose, onBooked, onBulkBooked }: {
  value: Appointment | "new" | null; dischargeId?: string | null; startBulk?: boolean; onClose: () => void; onBooked: (a: Appointment) => void;
  onBulkBooked: (b: BulkBooking) => void;
}) {
  const editing = value && value !== "new" ? value : null;
  // One truck, or a bulk booking: several trucks at once for a vessel's discharge or a large order.
  const [bulk, setBulk] = React.useState(false);
  const options = useApi<AppointmentOptions>(value ? `${OPS}/appointments/options` : null);
  const vehicles = useApi<Vehicle[]>(value ? `${OPS}/fleet/vehicles` : null);
  const drivers = useApi<Driver[]>(value ? `${OPS}/fleet/drivers` : null);
  const blank = { purpose: "RAW_MATERIAL_PICKUP" as Purpose, vehicleId: "", driverId: "", departAt: "", returnBy: "", supplierId: "", itemCode: "", expectedTonnes: "", pickupLocation: "", orderId: "", destination: "", note: "",
    tripsPlanned: "1", placeId: "", dischargeId: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setBulk(!!startBulk && value === "new");
    setF(editing ? {
      purpose: editing.purpose, vehicleId: editing.vehicleId, driverId: editing.driverId, departAt: localFromIso(editing.departAt), returnBy: localFromIso(editing.returnBy),
      supplierId: editing.supplierId ?? "", itemCode: editing.itemCode ?? "", expectedTonnes: editing.expectedTonnes ? String(toNumber(editing.expectedTonnes)) : "",
      pickupLocation: editing.pickupLocation ?? "", orderId: editing.orderId ?? "", destination: editing.destination ?? "", note: editing.note ?? "",
      tripsPlanned: String(editing.tripsPlanned), placeId: editing.placeId ?? "", dischargeId: editing.dischargeId ?? "",
    } : { ...blank, dischargeId: dischargeId ?? "" });
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  // A discharge brings its supplier and material (once the choices are in).
  const discharges = options.data?.discharges ?? [];
  React.useEffect(() => {
    const d = discharges.find((x) => x.id === f.dischargeId);
    if (d && (f.supplierId !== d.supplierId || f.itemCode !== d.itemCode)) setF((v) => ({ ...v, purpose: "RAW_MATERIAL_PICKUP", supplierId: d.supplierId, itemCode: d.itemCode }));
  }, [f.dischargeId, discharges.length]); // eslint-disable-line react-hooks/exhaustive-deps
  const places = (options.data?.places ?? []).filter((p) => p.kind !== "PLANT" && p.active);
  const raw = options.data?.materials ?? [];
  const order = options.data?.orders.find((o) => o.id === f.orderId);
  const trucks = (vehicles.data ?? []).filter((v) => v.status === "AVAILABLE" || v.id === f.vehicleId);
  const truck = trucks.find((v) => v.id === f.vehicleId);
  const save = useAction(() => api<Appointment>(editing ? `${OPS}/appointments/${editing.id}` : `${OPS}/appointments`, {
    method: editing ? "PATCH" : "POST",
    body: {
      purpose: f.purpose, vehicleId: f.vehicleId, driverId: f.driverId, departAt: isoFromLocal(f.departAt), returnBy: isoFromLocal(f.returnBy),
      supplierId: f.purpose === "RAW_MATERIAL_PICKUP" ? f.supplierId || null : null, itemCode: f.purpose === "RAW_MATERIAL_PICKUP" ? f.itemCode || null : null,
      expectedTonnes: f.purpose === "RAW_MATERIAL_PICKUP" ? f.expectedTonnes || null : null, pickupLocation: f.purpose === "RAW_MATERIAL_PICKUP" ? f.pickupLocation || null : null,
      orderId: f.purpose === "FINISHED_PRODUCT_DELIVERY" ? f.orderId || null : null, destination: f.purpose === "RAW_MATERIAL_PICKUP" ? null : f.destination || null,
      note: f.note || null, version: editing?.version ?? null,
      tripsPlanned: f.purpose === "RAW_MATERIAL_PICKUP" ? Number(f.tripsPlanned) || 1 : 1, placeId: f.placeId || null,
      dischargeId: f.purpose === "RAW_MATERIAL_PICKUP" ? f.dischargeId || null : null,
    },
  }), { success: (a) => editing ? `${a.apptNo} changed` : `${a.apptNo} booked`, invalidate, onSuccess: (a) => { onClose(); onBooked(a); } });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const several = f.purpose === "RAW_MATERIAL_PICKUP" && Number(f.tripsPlanned) > 1;
  const many = useBulkBooking({ active: !!value && !editing && bulk, dischargeId: f.dischargeId || dischargeId, purpose: f.purpose, onBooked: onBulkBooked, onClose });
  const ok = !!f.vehicleId && !!f.driverId && !!f.departAt && !!f.returnBy
    && (f.purpose !== "RAW_MATERIAL_PICKUP" || (!!f.supplierId && !!f.itemCode && toNumber(f.expectedTonnes) > 0 && Number(f.tripsPlanned) >= 1 && Number(f.tripsPlanned) <= 60))
    && (f.purpose !== "FINISHED_PRODUCT_DELIVERY" || !!f.orderId) && (f.purpose !== "OTHER" || f.destination.trim().length > 2);
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} className={bulk ? "max-w-3xl" : "max-w-2xl"}
      title={editing ? `Change ${editing.apptNo}` : bulk ? "Book trucks in bulk" : "Book a truck"}
      description={bulk ? "Each truck gets its own booking. The trucks' papers and the drivers' licences must be valid until they are due back."
        : "The truck's papers and the driver's licence must be valid until it is due back."}
      footer={bulk ? many.footer : <><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save changes" : "Book"}</Button></>}>
      {!editing ? <Segmented className="mb-5" value={bulk ? "bulk" : "single"} onChange={(v) => setBulk(v === "bulk")}
        options={[{ value: "single", label: "One truck" }, { value: "bulk", label: "Bulk: several trucks" }]} /> : null}
      {bulk ? many.body : <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Purpose" className="sm:col-span-2">
          <NativeSelect value={f.purpose} onChange={(e) => setF({ ...f, purpose: e.target.value as Purpose })} disabled={!!editing}>
            {Object.entries(PURPOSE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Truck">
          <NativeSelect value={f.vehicleId} onChange={set("vehicleId")}>
            <option value="">Choose…</option>
            {trucks.map((v) => <option key={v.id} value={v.id}>{v.regNo} · {TRUCK_KIND[v.kind]} · {toNumber(v.capacityT)} t</option>)}
          </NativeSelect>
        </Field>
        <Field label="Driver">
          <NativeSelect value={f.driverId} onChange={set("driverId")}>
            <option value="">Choose…</option>
            {(drivers.data ?? []).filter((d) => d.active).map((d) => <option key={d.id} value={d.id}>{d.name} · licence to {date(d.licenceUntil)}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Pickup / departure date & time" hint="This schedule applies only to the selected truck"><Input type="datetime-local" value={f.departAt} onChange={set("departAt")} /></Field>
        <Field label="Due back"><Input type="datetime-local" value={f.returnBy} onChange={set("returnBy")} /></Field>
        {f.purpose === "RAW_MATERIAL_PICKUP" ? <>
          <Field label="For a bulk discharge (optional)" className="sm:col-span-2" hint={f.dischargeId ? "Its supplier and material; every load the truck brings counts towards it" : "Several loads from a ship or quarry: choose its discharge"}>
            <NativeSelect value={f.dischargeId} onChange={set("dischargeId")} disabled={!!editing && editing.status !== "SCHEDULED"}>
              <option value="">None</option>
              {discharges.map((d) => <option key={d.id} value={d.id}>{d.dischargeNo} · {d.itemName} from {d.supplierName} · {tonnesOf(d.receivedTonnes)} of {tonnesOf(d.expectedTonnes)} in{d.status === "ON_HOLD" ? " · on hold" : ""}</option>)}
            </NativeSelect>
          </Field>
          <Field label="Supplier"><NativeSelect value={f.supplierId} onChange={set("supplierId")} disabled={!!f.dischargeId}><option value="">Choose…</option>{(options.data?.suppliers ?? []).filter((s) => s.category === "RAW_MATERIAL").map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</NativeSelect></Field>
          <Field label="Material"><NativeSelect value={f.itemCode} onChange={set("itemCode")} disabled={!!f.dischargeId}><option value="">Choose…</option>{raw.map((i) => <option key={i.code} value={i.code}>{i.name}</option>)}</NativeSelect></Field>
          <Field label="Loads" hint="One booking: the truck goes back and forth this many times, through the gate and the weighbridge each time">
            <Input inputMode="numeric" value={f.tripsPlanned} onChange={(e) => setF({ ...f, tripsPlanned: e.target.value.replace(/\D/g, "").slice(0, 2) })} className="text-right tabular" />
          </Field>
          <Field label={several ? "Expected tonnes per load" : "Expected tonnes"} hint={truck ? `Up to ${toNumber(truck.capacityT)} t on this truck${several && toNumber(f.expectedTonnes) > 0 ? ` · about ${tonnesOf(toNumber(f.expectedTonnes) * Number(f.tripsPlanned))} in all` : ""}` : undefined}>
            <Input inputMode="decimal" value={f.expectedTonnes} onChange={(e) => setF({ ...f, expectedTonnes: decimalInput(e.target.value) })} className="text-right tabular" />
          </Field>
          <Field label="Pickup place on the map (optional)" hint="Its saved routes are offered to the driver">
            <NativeSelect value={f.placeId} onChange={set("placeId")}><option value="">None</option>{places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect>
          </Field>
          <Field label="Pickup place, in words (optional)"><Input value={f.pickupLocation} onChange={set("pickupLocation")} maxLength={200} /></Field>
        </> : null}
        {f.purpose === "FINISHED_PRODUCT_DELIVERY" ? <>
          <Field label="Confirmed order" className="sm:col-span-2">
            <NativeSelect value={f.orderId} onChange={(e) => { const o = options.data?.orders.find((x) => x.id === e.target.value); setF({ ...f, orderId: e.target.value, destination: o?.site_address ?? f.destination }); }}>
              <option value="">Choose…</option>
              {(options.data?.orders ?? []).map((o) => <option key={o.id} value={o.id}>{o.order_no} · {o.customer_name} · {tonnesOf(o.tonnes)}{o.bulk ? " bulk" : ""} · {o.booked}/{o.trucks} trucks booked</option>)}
            </NativeSelect>
          </Field>
          {order?.bulk ? <p className="text-[12.5px] text-muted sm:col-span-2">Bulk cement: book a tanker.</p> : null}
        </> : null}
        {f.purpose !== "RAW_MATERIAL_PICKUP" ? <Field label={f.purpose === "OTHER" ? "Going to" : "Deliver to"} className="sm:col-span-2"><Input value={f.destination} onChange={set("destination")} maxLength={300} /></Field> : null}
        {f.purpose !== "RAW_MATERIAL_PICKUP" ? <Field label="Place on the map (optional)" className="sm:col-span-2" hint="Its saved routes are offered to the driver">
          <NativeSelect value={f.placeId} onChange={set("placeId")}><option value="">None</option>{places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect>
        </Field> : null}
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} onChange={set("note")} maxLength={500} /></Field>
      </div>}
    </Dialog>
  );
}
