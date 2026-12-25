"use client";

import { Badge, Button, Card, cn, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, Menu, NativeSelect, number, PageHeader, relative, Segmented, Sheet, Textarea, time, toNumber } from "@pms/ui";
import {
  CalendarCheck, Check, ChevronLeft, ChevronRight, CircleCheck, CircleX, Clock, Copy, DoorOpen, Download, Ellipsis, ExternalLink, FileText, Flag, Fuel, LogOut, type LucideIcon,
  MapPin, Navigation, Package, Pencil, Phone, Plus, Printer, Repeat, Route as RouteIcon, Scale, ShieldAlert, Truck, UserRound, Wrench,
} from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { useBulkBooking } from "@/components/fleet/bulk-booking";
import { FleetMap, MAP_COLORS } from "@/components/fleet/fleet-map";
import { RouteChooser } from "@/components/fleet/route-chooser";
import { HistoryFold } from "@/components/history-fold";
import { ConfirmDialog, DecideButtons, DecideDialog } from "@/components/operations/bits";
import { ReplaceTruckDialog } from "@/components/operations/breakdowns";
import { NextStep, Plate, Ref, type Step } from "@/components/operations/gate-sheet";
import { copy, Kbd, useArrived, useCountUp } from "@/components/operations/ticket-sheet";
import { JourneyRoad, RecordIssues } from "@/components/operations/journey-road";
import { appointmentJourney, appointmentState, chronologyIssues, durationText, pickupProgress, type JourneyStop } from "@/lib/vehicle-progress";
import { canAccessPage } from "@/lib/access";
import { OperationsError } from "@/components/operations/workspace";
import { DateRange, Toolbar, today } from "@/components/toolbar";
import { api, download, url, useAction, useApi } from "@/lib/api";
import { arrival, type BulkBooking, clock, eventTone, type GoogleWay, googleMapsUrl, km, type LatLng, LOAD_STATUS, minutes, ROUTE_STATUS, type RouteOptions, TRIP_EVENT, type TripEvent, type TripLoad } from "@/lib/fleet";
import { useCan, useMe } from "@/lib/me";
import {
  type Appointment, type AppointmentOptions, decimalInput, type Driver, isoFromLocal, localFromIso, OPS, PURPOSE, type Purpose, tonnesOf, TRUCK_KIND, type TruckChange,
  type Vehicle,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

function what(a: Appointment) {
  if (a.purpose === "RAW_MATERIAL_PICKUP") {
    return `${a.itemCode ?? ""} ${a.expectedTonnes ? tonnesOf(a.expectedTonnes) : ""}${a.tripsPlanned > 1 ? ` × ${a.tripsPlanned} loads` : ""} from ${a.supplierName ?? ""}`.trim();
  }
  if (a.purpose === "FINISHED_PRODUCT_DELIVERY") return `${a.orderNo ?? ""} for ${a.customerName ?? ""}`;
  if (a.purpose === "RAW_MATERIAL_DUMPING") return `${a.disposalNo ?? ""}: ${a.itemCode ?? ""} ${a.expectedTonnes ? tonnesOf(a.expectedTonnes) : ""} to ${a.destination ?? ""}`.trim();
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
  const span = (Date.parse(to) - Date.parse(from)) / 86_400_000;
  const rangeOk = all || !(span < 0 || span > 370);
  const list = useApi<Appointment[]>(rangeOk ? `${OPS}/appointments` : null, { from: from || undefined, to: to || undefined, all: all || undefined, status: status || undefined, purpose: purpose || undefined },
    { keepPrevious: true, refetchInterval: 60_000 });
  const one = useApi<Appointment>(open ? `${OPS}/appointments/${open}` : null, undefined, { refetchInterval: 30_000 });
  const current = open ? one.data ?? list.data?.find((a) => a.id === open) ?? null : null;
  const cols = React.useMemo<ColumnDef<Appointment, unknown>[]>(() => [
    { accessorKey: "apptNo", header: "Booking", cell: ({ row: { original: a } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{a.apptNo}</p>
      <p className="text-[11.5px] text-faint">{PURPOSE[a.purpose]}{a.bulkNo ? <> · <Link href={`/operations/bulk/${a.bulkId}`} onClick={(e) => e.stopPropagation()} className="font-mono text-accent hover:underline">{a.bulkNo}</Link></> : null}</p></div> },
    { accessorKey: "departAt", header: "Leaves · back by", cell: ({ row: { original: a } }) => <div><p className="text-fg">{dateTime(a.departAt)}</p><p className="text-[11.5px] text-faint">{dateTime(a.returnBy)}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: a } }) => <div><p className="font-mono text-[13px] font-semibold text-ink">{a.vehicleReg}</p>
      {a.status === "SCHEDULED" && a.vehicleStatus !== "AVAILABLE" ? <p className="text-[11.5px] font-medium text-warn">{a.vehicleStatus === "ON_HOLD" ? "On hold" : "Not available"}: change the truck</p>
        : a.truckChanges > 0 ? <p className="text-[11.5px] text-faint">Truck changed</p> : null}</div> },
    { accessorKey: "driverName", header: "Driver", cell: ({ row: { original: a } }) => <span className="text-fg">{a.driverName}</span> },
    // Sorts by the material (raw-material pickups start with it), the order or the destination.
    { id: "what", accessorFn: (a) => what(a).toLowerCase(), header: "What", cell: ({ row: { original: a } }) => <div><p className="text-muted">{what(a)}</p>
      <p className="flex flex-wrap gap-x-2 text-[11.5px] text-faint">{a.tripsPlanned > 1 ? <span className="font-medium text-accent">Loads received: {a.tripsDone} of {a.tripsPlanned}</span> : null}
        {a.routeStatus ? <span>Route {ROUTE_STATUS[a.routeStatus][0].toLowerCase()}</span> : a.status === "SCHEDULED" ? <span className="text-warn">No route yet</span> : null}
        {a.dischargeNo ? <span>{a.dischargeNo}</span> : null}</p></div> },
    { accessorKey: "loadBags", header: "Bags", meta: { align: "right" }, sortUndefined: "last",
      cell: ({ row: { original: a } }) => <span className="tabular text-fg">{a.loadBags != null ? number(a.loadBags) : "—"}</span> },
    { id: "loadTonnes", accessorFn: (a) => (a.loadTonnes == null ? undefined : toNumber(a.loadTonnes)), header: "Tonnes", meta: { align: "right" }, sortUndefined: "last",
      cell: ({ row: { original: a } }) => <span className="tabular font-medium text-ink">{a.loadTonnes != null ? tonnesOf(a.loadTonnes) : "—"}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: a } }) => <Badge tone={appointmentState(a).overdue ? "warn" : a.status === "COMPLETED" ? "good" : "neutral"}>{appointmentState(a).label}{appointmentState(a).overdue ? " · Overdue" : ""}</Badge> },
  ], []);
  return (
    <>
      <div className="mb-4 rounded-xl border border-border bg-surface-2 p-4 text-sm text-muted">This page schedules company truck trips. <Link className="font-medium text-accent hover:underline" href="/procurement/delivery-appointments">Book and check incoming supplier deliveries →</Link></div>
      <PageHeader eyebrow="Plant operations" title="Truck appointments"
        actions={<>
          <Button disabled={!rangeOk || all} onClick={() => download(`${OPS}/appointments/export`, { from: from || undefined, to: to || undefined, status: status || undefined, purpose: purpose || undefined })}><Download />Excel</Button>
          {can("APPOINTMENTS_MANAGE") ? <Button variant="primary" onClick={() => setBook("new")}><Plus />Book a truck</Button> : null}
        </>} />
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
        <DataTable columns={cols} data={rangeOk ? list.data : []} loading={rangeOk && list.isLoading} getRowId={(a) => a.id} onRowClick={(a) => setOpen(a.id)}
          empty={!rangeOk ? <EmptyState icon={<CalendarCheck />} title="Choose a date range of up to a year" />
            : list.error ? <EmptyState icon={<CalendarCheck />} title="The bookings could not be loaded" description={list.error.message} />
            : <EmptyState icon={<CalendarCheck />} title={all ? "No trucks booked" : "No bookings in these dates"} />} />
      </Card>
      <AppointmentSheet appointment={current} siblings={list.data ?? []} onNavigate={(a) => setOpen(a.id)} onClose={() => setOpen(null)} onChange={(a) => { setOpen(null); setBook(a); }} />
      <BookingDialog value={book} dischargeId={bookFor} startBulk={!!bulkFor} onClose={() => { setBook(null); if (bookFor) setBookFor(null); if (bulkFor) setBulkFor(null); }} onBooked={(a) => setOpen(a.id)}
        onBulkBooked={(b) => router.push(`/operations/bulk/${b.id}`)} />
    </>
  );
}

/**
 * One booking, laid out like the gate's vehicle sheet: who the truck is for and where the trip stands on its road, what
 * comes next (with the desk's next step on it), its loads, its route, its papers and what happened. Refreshes while open;
 * ← → step through the list it was opened from.
 */
function AppointmentSheet({ appointment: a, siblings, onNavigate, onClose, onChange }: {
  appointment: Appointment | null; siblings: Appointment[]; onNavigate: (a: Appointment) => void; onClose: () => void; onChange: (a: Appointment) => void;
}) {
  const can = useCan();
  const me = useMe();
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
  const live = !!a && ["SCHEDULED", "DEPARTED", "BETWEEN_TRIPS", "RETURNED"].includes(a.status);
  const loads = useApi<TripLoad[]>(a && a.purpose === "RAW_MATERIAL_PICKUP" ? `${base}/loads` : null, undefined, { refetchInterval: live ? 30_000 : undefined });
  const timeline = useApi<TripEvent[]>(a ? `${base}/timeline` : null, undefined, { refetchInterval: live ? 30_000 : undefined });
  const pickupLoads = a ? loadsOf(a, loads.data) : undefined;
  const manage = can("APPOINTMENTS_MANAGE");
  // Pickups and errands are let out here; a delivery leaves on its loading slip, and a pickup comes back on its weighbridge receipt.
  // A relief truck for a delivery leaves empty to meet the broken-down truck. Deliveries and errands are marked back here.
  const relief = !!a?.replacesId;
  const leaves = !!a && (a.purpose !== "FINISHED_PRODUCT_DELIVERY" || relief);
  const returns = !!a && a.purpose !== "RAW_MATERIAL_PICKUP";
  const onTheRoad = !!a && (a.status === "DEPARTED" || a.status === "BETWEEN_TRIPS");

  const at = a ? siblings.findIndex((x) => x.id === a.id) : -1;
  const prev = at > 0 ? siblings[at - 1] : null;
  const next = at >= 0 && at < siblings.length - 1 ? siblings[at + 1] : null;
  const dialogOpen = !!pick || extend || deliver || !!replace || !!scan;

  // ← → move through the list, C copies the booking number; never while typing or with a dialog open.
  React.useEffect(() => {
    if (!a || dialogOpen) return;
    const key = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement | null;
      if (e.metaKey || e.ctrlKey || e.altKey || (el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName)))) return;
      if (e.key === "ArrowLeft" && prev) { e.preventDefault(); onNavigate(prev); }
      else if (e.key === "ArrowRight" && next) { e.preventDefault(); onNavigate(next); }
      else if (e.key.toLowerCase() === "c") { e.preventDefault(); copy(a.apptNo, "Booking number"); }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [a, dialogOpen, prev, next, onNavigate]);

  // The desk's next step sits on the "what comes next" card; the rest are in the menu.
  const primary = !a || !manage ? null
    : leaves && a.status === "SCHEDULED" ? <Button variant="primary" onClick={() => setPick("depart")}><LogOut />Truck has left</Button>
      : leaves && a.status === "BETWEEN_TRIPS" ? <Button variant="primary" onClick={() => setPick("depart")}><LogOut />Out for load {a.tripsDone + 1}</Button>
        : a.purpose === "FINISHED_PRODUCT_DELIVERY" && a.status === "DEPARTED" && !a.deliveredAt ? <Button variant="primary" onClick={() => setDeliver(true)}><CircleCheck />Confirm the delivery</Button>
          : returns && a.status === "DEPARTED" ? <Button variant="primary" onClick={() => setPick("arrive")}><DoorOpen />Truck is back</Button> : null;
  const more = !a || !manage ? [] : [
    ...(returns && a.status === "DEPARTED" && a.purpose === "FINISHED_PRODUCT_DELIVERY" && !a.deliveredAt ? [{ label: "Truck is back", icon: <DoorOpen />, onSelect: () => setPick("arrive") }] : []),
    ...(a.purpose === "RAW_MATERIAL_PICKUP" && onTheRoad ? [{ label: "More loads or time", icon: <Plus />, onSelect: () => setExtend(true) }] : []),
    ...(a.status === "BETWEEN_TRIPS" ? [{ label: "Finish early", icon: <Flag />, onSelect: () => setPick("finish") }] : []),
    ...(a.status === "SCHEDULED" && !relief ? [{ label: "Change", icon: <Pencil />, onSelect: () => onChange(a) }] : []),
    ...(a.status === "SCHEDULED" ? [{ label: "Replace truck", icon: <Repeat />, onSelect: () => setReplace(a) }] : []),
    ...(a.status === "SCHEDULED" ? ["separator" as const, { label: "Cancel booking", icon: <CircleX />, danger: true, onSelect: () => setPick("cancel") }] : []),
  ];
  const orderHref = a?.orderId && canAccessPage(me, "/sales/orders") ? `/sales/orders/${a.orderId}` : null;
  const bulkHref = a?.bulkId && canAccessPage(me, "/operations/bulk") ? `/operations/bulk/${a.bulkId}` : null;

  return (
    <><Dialog open={!!scan} onOpenChange={o=>!o&&setScan(null)} title="Appointment gate pass" footer={<><Button onClick={()=>setScan(null)}>Close</Button>{(can("GATE_RECORD") || can("APPOINTMENTS_MANAGE")) ? <Button variant="primary" disabled={!pass.data?.valid || usePass.isPending} onClick={()=>usePass.mutate(undefined)}>Confirm truck and use QR</Button>:null}</>}>{pass.data ? <div className="grid gap-3"><p className="font-semibold">{pass.data.appointment.vehicleReg} · {pass.data.direction}</p><p>{pass.data.appointment.driverName} · {pass.data.appointment.apptNo}</p><p>{pass.data.message}</p></div>:<p>{pass.error?.message ?? "Checking appointment…"}</p>}</Dialog>
    <Sheet open={!!a} onOpenChange={(o) => !o && onClose()} width="max-w-2xl" className="op-detail-sheet"
      title={a ? <Plate reg={a.vehicleReg} /> : "Booking"}
      subtitle={a ? <span className="flex flex-wrap items-center gap-x-1.5"><span className="font-mono">{a.apptNo}</span><span aria-hidden className="text-faint">·</span>{PURPOSE[a.purpose]}</span> : undefined}
      actions={a ? (
        <div className="flex items-center gap-2">
          {onTheRoad ? <span className="hidden items-center gap-1.5 text-[11px] font-medium text-faint sm:inline-flex" title="Refreshes while the truck is out">
            <span className="tk-live" style={{ color: "var(--accent)" }} />Live</span> : null}
          <Badge tone={appointmentState(a).overdue ? "warn" : a.status === "COMPLETED" ? "good" : "neutral"}>{appointmentState(a).label}{appointmentState(a).overdue ? " · Overdue" : ""}</Badge>
          {siblings.length > 1 && at >= 0 ? (
            <span className="ml-1 flex items-center rounded-lg border border-border">
              <button type="button" disabled={!prev} onClick={() => prev && onNavigate(prev)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Previous booking"><ChevronLeft className="size-4" /></button>
              <span className="hidden px-1 text-[11px] tabular text-faint sm:inline">{at + 1}/{siblings.length}</span>
              <button type="button" disabled={!next} onClick={() => next && onNavigate(next)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Next booking"><ChevronRight className="size-4" /></button>
            </span>
          ) : null}
          <Menu trigger={<Button size="icon-sm" variant="ghost" aria-label="More actions"><Ellipsis /></Button>} items={more} />
        </div>
      ) : null}>
      {a ? (
        <div key={a.id} className="grid grid-cols-1 gap-4">
          <BookingHero a={a} loads={pickupLoads} />
          <RecordIssues issues={chronologyIssues(appointmentJourney(a, pickupLoads))} />
          <NextStep step={nextFor(a, pickupLoads)} flash={false} action={primary} />

          <div style={{ "--i": 2 } as React.CSSProperties} className="tk-rise flex flex-wrap gap-2">
            <a className="gt-action" href={url(`${OPS}/appointments/${a.id}/pass.pdf`)} target="_blank" rel="noopener"><Printer />QR passes</a>
            {a.driverPhone ? <a className="gt-action" href={`tel:${a.driverPhone.replace(/\s/g, "")}`}><Phone />Call driver</a> : null}
            {onTheRoad && fleetEyes ? <Link className="gt-action" href={`/operations/tracking?trip=${a.id}`}><Navigation />Follow on the map</Link> : null}
            {orderHref ? <Link className="gt-action" href={orderHref}><ExternalLink />Order</Link> : null}
            {bulkHref ? <Link className="gt-action" href={bulkHref}><ExternalLink />Bulk booking</Link> : null}
            <button type="button" className="gt-action" onClick={() => copy(a.apptNo, "Booking number")}><Copy />Booking number<Kbd>C</Kbd></button>
          </div>

          {a.status === "SCHEDULED" && a.vehicleStatus !== "AVAILABLE" ? (
            <p className="rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-[13px] text-warn" role="status">
              {a.vehicleReg} is {a.vehicleStatus === "ON_HOLD" ? "on hold" : a.vehicleStatus === "BROKEN_DOWN" ? "broken down" : a.vehicleStatus.toLowerCase().replace("_", " ")}
              {a.holdReason ? `: ${a.holdReason.replace(/[.\s]+$/, "")}` : ""}. Use Replace truck so another truck takes this booking.
            </p>
          ) : null}
          {a.purpose === "RAW_MATERIAL_PICKUP" ? <Loads a={a} loads={pickupLoads} /> : null}
          {a.deliveredAt ? <Delivered a={a} /> : null}
          {a.truckChanges > 0 ? <TruckChanges id={a.id} /> : null}
          {fleetEyes ? <TripRoute appointment={a} /> : null}
          <Papers a={a} orderHref={orderHref} bulkHref={bulkHref} />
          {a.note || a.finishedNote ? (
            <div style={{ "--i": 6 } as React.CSSProperties} className="tk-rise grid gap-1 rounded-xl bg-surface-2 px-4 py-3 text-[13px] text-muted">
              {a.note ? <p>{a.note}</p> : null}
              {a.finishedNote ? <p>Finished early: {a.finishedNote}</p> : null}
            </div>
          ) : null}
          <Happened a={a} events={timeline.data} />

          {primary ? (
            <div className="sticky -bottom-5 z-10 -mx-6 border-t border-border bg-surface/95 px-6 py-3 backdrop-blur sm:hidden [&>button]:w-full">{primary}</div>
          ) : null}
        </div>
      ) : null}
      {a ? <>
        <ConfirmDialog open={pick === "cancel"} onClose={() => setPick(null)} title={`Cancel ${a.apptNo}`} action="Cancel booking" danger note="required" noteLabel="Reason" onConfirm={(r) => cancel.mutateAsync(r)} />
        <ConfirmDialog open={pick === "depart"} onClose={() => setPick(null)} title={a.status === "BETWEEN_TRIPS" ? `${a.vehicleReg} is out for load ${a.tripsDone + 1}` : `${a.vehicleReg} has left`}
          figures={[["Truck", a.vehicleReg], ["Driver", a.driverName], ["Scheduled return", dateTime(a.returnBy)], ...(a.tripsPlanned > 1 ? [["Loads", `${a.tripsDone} of ${a.tripsPlanned} in`]] as [string, string][] : [])]}
          action="Mark as left" onConfirm={() => depart.mutateAsync(undefined)} />
        <ConfirmDialog open={pick === "finish"} onClose={() => setPick(null)} title={`Finish ${a.apptNo} after ${a.tripsDone} load${a.tripsDone === 1 ? "" : "s"}`}
          description={`${a.tripsPlanned} were booked. The truck stays at the plant and the booking is completed.`} action="Finish" note="required" noteLabel="Why it ends early"
          onConfirm={(r) => finish.mutateAsync(r)} />
        <ExtendDialog appointment={extend ? a : null} onClose={() => setExtend(false)} />
        <DeliveredDialog appointment={deliver ? a : null} onClose={() => setDeliver(false)} />
        <ConfirmDialog open={pick === "arrive"} onClose={() => setPick(null)} title={`${a.vehicleReg} is back`} action="Mark as back" onConfirm={() => arrive.mutateAsync(undefined)} />
        <ReplaceTruckDialog appointment={replace} onClose={() => setReplace(null)} />
      </> : null}
    </Sheet></>
  );
}

/**
 * A pickup's loads. A single-load pickup weighed in before loads were kept one by one has none on record, only its
 * weighing: it counts as its one load in.
 */
function loadsOf(a: Appointment, loads?: TripLoad[]): TripLoad[] | undefined {
  if (loads === undefined || loads.length || a.tripsDone || !a.tripRef || !(a.returnedAt || a.status === "COMPLETED")) return loads;
  return [{ id: "weighing", tripNo: 1, status: "IN", departedAt: a.departedAt, loadedAt: null, waybillNo: null, waybillTonnes: null,
    returnedAt: a.returnedAt ?? a.completedAt, ticketNo: a.tripRef, netTonnes: null, note: null }];
}

/** Loads weighed in. */
function loadsIn(a: Appointment, loads?: TripLoad[]): number {
  return Math.max(a.tripsDone, (loads ?? []).filter((l) => l.status === "IN").length);
}

/** Who or where the truck goes for: the supplier, the customer, or the place. */
function partyOf(a: Appointment): string {
  if (a.purpose === "RAW_MATERIAL_PICKUP") return a.supplierName ?? a.placeName ?? a.vehicleReg;
  if (a.purpose === "FINISHED_PRODUCT_DELIVERY") return a.customerName ?? a.placeName ?? a.vehicleReg;
  return a.placeName ?? a.destination ?? a.vehicleReg;
}

function BookingHero({ a, loads }: { a: Appointment; loads?: TripLoad[] }) {
  const place = a.placeName ?? (a.purpose === "RAW_MATERIAL_PICKUP" ? a.pickupLocation : a.destination);
  const material = a.purpose === "RAW_MATERIAL_PICKUP" && a.itemCode
    ? `${a.itemCode}${a.expectedTonnes ? ` · Planned: ${tonnesOf(a.expectedTonnes)} per load` : ""}` : null;
  return (
    <section style={{ "--i": 0 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="The booking">
      <div className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <p className="text-[10.5px] font-semibold uppercase tracking-[.14em] text-faint">{PURPOSE[a.purpose]}{a.orderNo ? ` · ${a.orderNo}` : ""}</p>
          <h2 className="mt-1.5 break-words text-[21px] font-semibold tracking-tight text-ink">{partyOf(a)}</h2>
          <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12.5px] text-muted">
            <span className="inline-flex items-center gap-1.5"><UserRound className="size-3.5 text-faint" />{a.driverName}</span>
            {a.driverPhone ? <a href={`tel:${a.driverPhone.replace(/\s/g, "")}`} className="inline-flex items-center gap-1 text-accent-ink hover:underline"><Phone className="size-3" />{a.driverPhone}</a> : null}
          </div>
          <div className="mt-3 flex flex-wrap gap-1.5">
            {material ? <span className="gt-chip"><Package className="size-3 shrink-0" /><span className="whitespace-normal break-words">{material}</span></span> : null}
            {place ? <span className="gt-chip"><MapPin className="size-3 shrink-0" /><span className="whitespace-normal break-words">{place}</span></span> : null}
            <span className="gt-chip"><Truck className="size-3 shrink-0" />{TRUCK_KIND[a.vehicleKind as Vehicle["kind"]] ?? a.vehicleKind} · Capacity: {toNumber(a.capacityT)} t</span>
          </div>
        </div>
        <TripRing a={a} loads={loads} />
      </div>
      {a.purpose === "RAW_MATERIAL_PICKUP" && loads === undefined ? <p className="mt-4 text-[12px] text-muted" role="status">Loading current-load details…</p> : <TripRoad a={a} loads={loads} stops={stopsFor(a, loads)} />}
    </section>
  );
}

/** Loads in against loads booked for a pickup; for any other trip, its time out against the time allowed. */
function TripRing({ a, loads }: { a: Appointment; loads?: TripLoad[] }) {
  const arrived = useArrived(`ring:${a.id}`);
  const c = 2 * Math.PI * 34;
  const ended = ["CANCELLED", "REPLACED"].includes(a.status);
  let pct: number, big: string, small: string, late = false;
  if (a.purpose === "RAW_MATERIAL_PICKUP") {
    const done = loadsIn(a, loads);
    pct = Math.min(1, done / Math.max(1, a.tripsPlanned));
    big = `${done}/${a.tripsPlanned}`;
    small = "loads received";
  } else if (!a.departedAt) {
    pct = 0;
    big = time(a.departAt);
    late = !ended && Date.now() > Date.parse(a.departAt);
    small = ended ? "was to leave" : "leaves";
  } else {
    const start = Date.parse(a.departedAt);
    const end = a.returnedAt ? Date.parse(a.returnedAt) : a.completedAt ? Date.parse(a.completedAt) : Date.now();
    const minutes = Math.max(0, Math.round((end - start) / 60_000));
    const allowed = Math.max(1, Date.parse(a.returnBy) - start);
    pct = Math.min(1, (end - start) / allowed);
    late = !a.returnedAt && end > Date.parse(a.returnBy);
    big = minutes >= 1440 ? `${Math.floor(minutes / 1440)}d ${Math.floor(minutes % 1440 / 60)}h` : durationText(minutes);
    small = a.returnedAt ? "trip time" : "time away";
  }
  const stroke = late ? "var(--warn)" : "var(--accent)";
  return (
    <div className="gt-ring" role="img" aria-label={`${big} ${small}${late ? ", late back" : ""}`}>
      <svg viewBox="0 0 80 80" aria-hidden>
        <circle cx="40" cy="40" r="34" fill="none" strokeWidth="6" className="gt-ring-track" />
        <circle cx="40" cy="40" r="34" fill="none" strokeWidth="6" strokeLinecap="round" className="gt-ring-fill"
          stroke={stroke} strokeDasharray={c} strokeDashoffset={arrived ? c * (1 - Math.max(pct, 0.02)) : c} opacity={ended ? 0.45 : 1} />
      </svg>
      <span className="gt-ring-text">
        <strong>{big}</strong>
        <small className={late ? "font-semibold text-warn" : undefined}>{late ? (a.departedAt ? "late back" : "late") : small}</small>
      </span>
    </div>
  );
}

type TripStop = JourneyStop;
const stopsFor = appointmentJourney;

function TripRoad({ a, stops, loads }: { a: Appointment; stops: TripStop[]; loads?: TripLoad[] }) {
  const pickup = a.purpose === "RAW_MATERIAL_PICKUP";
  const progress = pickupProgress(a, loads);
  const loadNo = progress.number;
  return <JourneyRoad id={`road:${a.id}:${loadNo}`} stops={stops} moving={a.status === "DEPARTED"}
    kind={a.vehicleKind} title={pickup ? a.status === "COMPLETED" ? `Booking completed · ${progress.done} of ${a.tripsPlanned} loads received` : `Current load ${loadNo} of ${a.tripsPlanned}` : "This trip"} />;
}

/** What comes next for the booking, in the gate's words. */
function nextFor(a: Appointment, loads?: TripLoad[]): Step {
  const back = a.returnedAt ?? a.completedAt;
  const backBy = `Back by ${dateTime(a.returnBy)}`;
  switch (a.status) {
    case "CANCELLED": return { tone: "bad", icon: CircleX, eyebrow: "Cancelled", title: a.cancelledAt ? `Cancelled ${dateTime(a.cancelledAt)}` : "Cancelled", sub: a.cancelReason };
    case "REPLACED": return { tone: "neutral", icon: Repeat, eyebrow: "Taken over", title: a.relievedBy ? `Taken over by ${a.relievedBy}` : "Another truck took it over", sub: a.replacedAt ? dateTime(a.replacedAt) : null };
    case "COMPLETED": return { tone: "neutral", icon: CircleCheck, eyebrow: "Done", title: a.completedAt ? `Completed ${dateTime(a.completedAt)}` : back ? `Completed ${dateTime(back)}` : "Completed",
      sub: a.purpose === "RAW_MATERIAL_PICKUP" ? `Loads received: ${loadsIn(a, loads)} of ${a.tripsPlanned}`
        : a.finishedNote ? `Finished early: ${a.finishedNote}` : null };
    case "RETURNED": return { tone: "good", icon: DoorOpen, eyebrow: "Back", title: back ? `Back at ${time(back)}` : "Back at the plant", sub: back ? date(back) : null };
    case "BETWEEN_TRIPS": return { tone: "info", icon: Truck, eyebrow: "Awaiting departure", title: `Next: load ${pickupProgress(a, loads).number} of ${a.tripsPlanned}`, sub: `Loads received: ${a.tripsDone} of ${a.tripsPlanned} · ${backBy}` };
    case "DEPARTED": {
      const late = Date.now() > Date.parse(a.returnBy);
      if (a.purpose === "RAW_MATERIAL_PICKUP") return { tone: late ? "bad" : "info", icon: Scale, eyebrow: late ? "Late back" : "On the road",
        title: pickupProgress(a, loads).current?.status === "LOADED" ? "Return to the plant for weigh-in" : `Collect load ${pickupProgress(a, loads).number} of ${a.tripsPlanned}`, sub: `${pickupProgress(a, loads).current?.status === "LOADED" ? "Loading recorded" : `Driver to record loading at ${a.supplierName ?? a.placeName ?? "the supplier"}`} · ${backBy}` };
      if (a.purpose === "FINISHED_PRODUCT_DELIVERY" && a.deliveredAt) return { tone: "good", icon: CircleCheck, eyebrow: "Delivered", title: `Delivered at ${time(a.deliveredAt)}`, sub: backBy };
      return { tone: late ? "bad" : "info", icon: Truck, eyebrow: late ? "Late back" : "On the road",
        title: a.purpose === "FINISHED_PRODUCT_DELIVERY" ? `Delivering to ${a.placeName ?? a.destination ?? a.customerName ?? "the customer"}` : `Going to ${a.placeName ?? a.destination ?? "the destination"}`, sub: backBy };
    }
    default: {
      const overdue = Date.now() > Date.parse(a.departAt);
      const route = a.routeStatus === "APPROVED" ? `Route approved${a.routeName ? ` · ${a.routeName}` : ""}` : a.routeStatus === "PROPOSED" ? "Fleet supervisor to approve the route" : "Fleet team to assign a route";
      return { tone: overdue ? "info" : "neutral", icon: Clock, eyebrow: overdue ? `Departure overdue by ${appointmentState(a).delay}` : "Awaiting departure",
        title: `Scheduled departure: ${dateTime(a.departAt)}`,
        sub: a.purpose === "FINISHED_PRODUCT_DELIVERY" && !a.replacesId ? `Leaves on its loading slip · ${route}` : route };
    }
  }
}

/** A pickup's loads, as the gate shows weights: tonnes in against tonnes booked, a bar of the loads, and each load. */
function Loads({ a, loads }: { a: Appointment; loads?: TripLoad[] }) {
  const weighed = (loads ?? []).filter((l) => l.status === "IN");
  const inT = weighed.reduce((s, l) => s + toNumber(l.netTonnes), 0);
  const progress = pickupProgress(a, loads);
  const known = progress.weightKnown;
  const done = loadsIn(a, loads);
  const expected = a.expectedTonnes ? toNumber(a.expectedTonnes) * a.tripsPlanned : null;
  const shown = useCountUp(inT);
  const arrived = useArrived(`loads:${a.id}:${a.tripsDone}`);
  const slots = Array.from({ length: Math.max(a.tripsPlanned, loads?.length ?? 0) }, (_, i) => loads?.find((l) => l.tripNo === i + 1) ?? null);
  return (
    <section style={{ "--i": 3 } as React.CSSProperties} className="tk-rise tk-card grid gap-4 p-4 sm:p-5" aria-label="Loads">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="flex items-center gap-2 text-[13px] font-semibold text-ink"><Scale className="size-4 text-accent" />Loads</p>
        <span className="text-[11.5px] tabular text-faint">Loads received: {done} of {a.tripsPlanned}</span>
      </div>
      <div>
          <p className="text-[12px] font-medium text-muted">Received weight · {a.itemCode ?? "material"}</p>
          <p className="text-[32px] font-semibold leading-none tracking-tight tabular text-ink">
            {known ? <>{(shown ?? 0).toLocaleString("en-GH", { maximumFractionDigits: 2 })}<span className="ml-1.5 text-[14px] font-medium text-muted">t</span></> : <span className="text-[17px] font-medium text-muted">{loads === undefined ? "Loading received weights…" : done === 0 ? "Awaiting weigh-in" : "Some received weights are not recorded"}</span>}
          </p>
          <p className="mt-1.5 text-[12px] text-faint">{expected ? `Planned total: ${tonnesOf(String(expected))} · ${tonnesOf(a.expectedTonnes!)} per load` : "Planned weight not recorded"}</p>
          {!known && progress.weightsRecorded > 0 ? <p className="mt-1 text-[12px] text-muted">Recorded so far: {tonnesOf(String(progress.tonnes))} from {progress.weightsRecorded} of {done} received loads</p> : null}
        </div>
      <div className="flex h-2 gap-[3px]" role="img" aria-label={`Loads received: ${done} of ${a.tripsPlanned}`}>
        {slots.map((l, i) => (
          <span key={i} className="h-full flex-1 overflow-hidden rounded-full bg-surface-3">
            <span className="block h-full rounded-full transition-[width] duration-700" style={{ width: arrived && l ? "100%" : 0, transitionDelay: `${i * 80}ms`,
              background: l?.status === "IN" ? "var(--accent)" : l?.status === "ABANDONED" ? "var(--faint)" : "color-mix(in srgb,var(--accent) 35%,transparent)" }} />
          </span>
        ))}
      </div>
      <ol className="grid gap-1.5" aria-label="Each load">
        {slots.map((l, i) => (
          <li key={i} className={cn("flex items-center gap-3 rounded-xl px-3 py-2.5", l ? "bg-surface-2" : "border border-dashed border-border")}>
            <span className={cn("grid size-7 shrink-0 place-items-center rounded-full [&_svg]:size-3.5", l?.status === "IN" ? "bg-accent-soft text-accent-ink" : l ? "bg-surface-3 text-muted" : "bg-surface-3 text-faint")}>
              {l?.status === "IN" ? <Check /> : l ? <Truck /> : <Scale />}</span>
            <span className="min-w-0 flex-1">
              <span className="block text-[11.5px] text-muted">Load {i + 1}{l ? ` · ${LOAD_STATUS[l.status][0].toLowerCase()}` : ""}{l?.waybillNo ? ` · waybill ${l.waybillNo}` : ""}</span>
              <span className="block text-[14px] font-semibold tabular text-ink">{l?.netTonnes ? tonnesOf(l.netTonnes)
                : <span className="text-[12.5px] font-normal text-faint">{!l ? "Awaiting departure" : l.status === "IN" ? "Weight on its weighing" : l.status === "ABANDONED" ? "Taken over" : "On the way"}</span>}</span>
              {l?.ticketNo ? <span className="block font-mono text-[11px] text-faint">{l.ticketNo}</span> : null}
              {l?.note ? <span className="block text-[11.5px] text-faint">{l.note}</span> : null}
            </span>
            {l?.returnedAt ?? l?.loadedAt ?? l?.departedAt ? <span className="font-mono text-[11px] text-faint">{dateTime((l.returnedAt ?? l.loadedAt ?? l.departedAt)!)}</span> : null}
          </li>
        ))}
      </ol>
    </section>
  );
}

/** The delivery's proof, from the driver's phone. */
function Delivered({ a }: { a: Appointment }) {
  return (
    <section style={{ "--i": 3 } as React.CSSProperties} className="tk-rise tk-card grid gap-2 p-4 sm:p-5" aria-label="Delivery">
      <p className="flex items-center gap-2 text-[13px] font-semibold text-ink"><CircleCheck className="size-4 text-good" />Delivered {dateTime(a.deliveredAt)}</p>
      <p className="text-[13px] text-fg">Received by {a.receivedBy}{a.receiverPhone ? ` · ${a.receiverPhone}` : ""}</p>
      {a.deliveryNote ? <p className="text-[12.5px] text-muted">{a.deliveryNote}</p> : null}
      <div className="flex flex-wrap gap-2 pt-1">
        {a.deliveryPhoto ? <a className="gt-action" href={url(`${OPS}/appointments/${a.id}/delivery-photo`)} target="_blank" rel="noopener"><FileText />Signed waybill</a> : null}
        {a.deliveredLat != null && a.deliveredLng != null ? <a className="gt-action" href={`https://www.google.com/maps?q=${a.deliveredLat},${a.deliveredLng}`} target="_blank" rel="noopener noreferrer"><MapPin />Where it was delivered</a> : null}
      </div>
    </section>
  );
}

function TruckChanges({ id }: { id: string }) {
  const list = useApi<TruckChange[]>(`${OPS}/appointments/${id}/truck-changes`);
  return (
    <section className="tk-card p-4 sm:p-5" aria-label="Truck changes">
      <h3 className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Truck changed</h3>
      <ol className="grid gap-2.5">
        {(list.data ?? []).map((c) => (
          <li key={c.id} className="text-[13px]">
            <p className="font-medium text-ink"><span className="font-mono">{c.fromReg}</span> ({c.fromDriver}) → <span className="font-mono">{c.toReg}</span> ({c.toDriver})</p>
            <p className="text-muted">{c.reason} · {c.changedName}, {dateTime(c.changedAt)}</p>
          </li>
        ))}
      </ol>
    </section>
  );
}

/** The booking's papers and times; only what is known. */
function Papers({ a, orderHref, bulkHref }: { a: Appointment; orderHref: string | null; bulkHref: string | null }) {
  const rows: [string, React.ReactNode][] = [
    ["Booking", <Ref key="b" value={a.apptNo} what="Booking number" />],
    ...(a.purpose === "RAW_MATERIAL_PICKUP" ? [
      ["Collecting", a.itemCode ? `${a.itemCode} from ${a.supplierName ?? "the supplier"}` : null],
      ["Planned per load", a.expectedTonnes ? tonnesOf(a.expectedTonnes) : null],
      ["Pickup place", a.placeName ?? a.pickupLocation],
      ["Discharge", a.dischargeNo ? <Ref key="d" value={a.dischargeNo} what="Discharge number" /> : null],
      ["Weighing", a.tripRef ? <Ref key="w" value={a.tripRef} what="Weighing number" /> : null],
    ] as [string, React.ReactNode][] : a.purpose === "FINISHED_PRODUCT_DELIVERY" ? [
      ["Order", a.orderNo ? <Ref key="o" value={a.orderNo} what="Order number" href={orderHref} /> : null],
      ["Deliver to", a.placeName ?? a.destination],
    ] as [string, React.ReactNode][] : a.purpose === "RAW_MATERIAL_DUMPING" ? [
      ["Dumping", a.disposalNo ? <Ref key="p" value={a.disposalNo} what="Dumping number" /> : null],
      ["Taking out", a.itemCode && a.expectedTonnes ? `${a.itemCode}, ${tonnesOf(a.expectedTonnes)}` : null],
      ["Dump site", a.placeName ?? a.destination],
    ] as [string, React.ReactNode][] : [["Going to", a.placeName ?? a.destination]] as [string, React.ReactNode][]),
    ["Bulk booking", a.bulkNo ? <Ref key="k" value={a.bulkNo} what="Bulk booking number" href={bulkHref} /> : null],
    ["Scheduled departure", dateTime(a.departAt)],
    ["Scheduled return", dateTime(a.returnBy)],
    ["Departed", a.departedAt ? dateTime(a.departedAt) : null],
    ["Back", a.returnedAt ? dateTime(a.returnedAt) : null],
    ["Truck", `${a.fleetNo ? `${a.fleetNo} · ` : ""}${TRUCK_KIND[a.vehicleKind as Vehicle["kind"]] ?? a.vehicleKind} · ${toNumber(a.capacityT)} t`],
    ["Takes over", a.replacesNo ? `${a.replacesNo} (broken down)` : null],
    ["Taken over by", a.relievedBy ? `${a.relievedBy}${a.replacedAt ? `, ${dateTime(a.replacedAt)}` : ""}` : null],
    ["Booked", <span key="by">{date(a.createdAt)}<span className="font-normal text-muted"> · {a.createdName}</span></span>],
  ];
  const shown = rows.filter(([, v]) => v !== null && v !== undefined && v !== "");
  return (
    <section style={{ "--i": 5 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="Papers">
      <dl className="grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-3">
        {shown.map(([k, v]) => (
          <div key={k} className="min-w-0">
            <dt className="text-[11.5px] text-muted">{k}</dt>
            <dd className="mt-0.5 break-words text-[13.5px] font-medium text-ink">{v}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

const EVENT_ICON: Record<string, LucideIcon> = {
  ROUTE_PROPOSED: RouteIcon, ROUTE_APPROVED: RouteIcon, ROUTE_REJECTED: RouteIcon, ROUTE_WITHDRAWN: RouteIcon, TRACKING_STARTED: MapPin,
  OFF_ROUTE: ShieldAlert, LEFT_WITHOUT_ROUTE: ShieldAlert, TRUCK_CHANGED: Repeat, BACK_ON_ROUTE: Navigation, LOADED: Package, DELIVERED: CircleCheck, ERRAND_DONE: CircleCheck,
  TRIP_OUT: LogOut, TRIP_IN: Scale, FINISHED: Flag, FUEL: Fuel, BREAKDOWN: Wrench, NOTE: FileText,
};
const EVENT_TONE: Record<string, string> = { bad: "text-bad", good: "text-good", warn: "text-warn", neutral: "text-accent" };

/** What happened on the trip, newest first, folded until opened. */
function Happened({ a, events }: { a: Appointment; events?: TripEvent[] }) {
  const list = [
    ...(events ?? []).map((e) => ({ key: e.id, at: e.at, title: TRIP_EVENT[e.kind] ?? e.kind, detail: e.detail, who: e.actorName, icon: EVENT_ICON[e.kind] ?? Clock, tone: eventTone(e.kind) as string })),
    { key: "booked", at: a.createdAt, title: "Booked", detail: null as string | null, who: a.createdName as string | null, icon: CalendarCheck, tone: "neutral" },
  ].sort((x, y) => Date.parse(y.at) - Date.parse(x.at));
  return (
    <HistoryFold style={{ "--i": 7 } as React.CSSProperties} className="tk-rise" noun="event" count={list.length} latest={{ text: list[0].title, at: list[0].at }}>
      <ol className="tk-history relative grid gap-3.5 pl-7">
        <span className="absolute bottom-2 left-[11px] top-2 w-px bg-border" aria-hidden />
        {list.map((e, i) => {
          const Icon = e.icon;
          return (
            <li key={e.key} style={{ "--i": i } as React.CSSProperties} className="relative">
              <span className={cn("absolute -left-7 top-0 grid size-[23px] place-items-center rounded-full border border-border bg-surface [&_svg]:size-3", EVENT_TONE[e.tone] ?? "text-accent")}><Icon /></span>
              <p className="text-[13px] text-fg">{e.title}{e.who ? <span className="text-muted"> · {e.who}</span> : null}</p>
              {e.detail ? <p className="text-[12.5px] text-muted">{e.detail}</p> : null}
              <p className="text-[11.5px] text-faint" title={dateTime(e.at)}>{dateTime(e.at)} · {relative(e.at)}</p>
            </li>
          );
        })}
      </ol>
    </HistoryFold>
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
    <section style={{ "--i": 4 } as React.CSSProperties} className="tk-rise tk-card grid gap-3 p-4 sm:p-5" aria-label="Route">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="flex items-center gap-2 text-[13px] font-semibold text-ink"><RouteIcon className="size-4 text-accent" />Route</p>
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
    tripsPlanned: "1", placeId: "", dischargeId: "", disposalId: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setBulk(!!startBulk && value === "new");
    setF(editing ? {
      purpose: editing.purpose, vehicleId: editing.vehicleId, driverId: editing.driverId, departAt: localFromIso(editing.departAt), returnBy: localFromIso(editing.returnBy),
      supplierId: editing.supplierId ?? "", itemCode: editing.itemCode ?? "", expectedTonnes: editing.expectedTonnes ? String(toNumber(editing.expectedTonnes)) : "",
      pickupLocation: editing.pickupLocation ?? "", orderId: editing.orderId ?? "", destination: editing.destination ?? "", note: editing.note ?? "",
      tripsPlanned: String(editing.tripsPlanned), placeId: editing.placeId ?? "", dischargeId: editing.dischargeId ?? "", disposalId: editing.disposalId ?? "",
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
      orderId: f.purpose === "FINISHED_PRODUCT_DELIVERY" ? f.orderId || null : null,
      destination: f.purpose === "RAW_MATERIAL_PICKUP" || f.purpose === "RAW_MATERIAL_DUMPING" ? null : f.destination || null,
      note: f.note || null, version: editing?.version ?? null,
      tripsPlanned: f.purpose === "RAW_MATERIAL_PICKUP" ? Number(f.tripsPlanned) || 1 : 1, placeId: f.placeId || null,
      dischargeId: f.purpose === "RAW_MATERIAL_PICKUP" ? f.dischargeId || null : null,
      disposalId: f.purpose === "RAW_MATERIAL_DUMPING" ? f.disposalId || null : null,
    },
  }), { success: (a) => editing ? `${a.apptNo} changed` : `${a.apptNo} booked`, invalidate, onSuccess: (a) => { onClose(); onBooked(a); } });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const several = f.purpose === "RAW_MATERIAL_PICKUP" && Number(f.tripsPlanned) > 1;
  const many = useBulkBooking({ active: !!value && !editing && bulk, dischargeId: f.dischargeId || dischargeId, purpose: f.purpose, onBooked: onBulkBooked, onClose });
  const ok = !!f.vehicleId && !!f.driverId && !!f.departAt && !!f.returnBy
    && (f.purpose !== "RAW_MATERIAL_PICKUP" || (!!f.supplierId && !!f.itemCode && toNumber(f.expectedTonnes) > 0 && Number(f.tripsPlanned) >= 1 && Number(f.tripsPlanned) <= 60))
    && (f.purpose !== "FINISHED_PRODUCT_DELIVERY" || !!f.orderId) && (f.purpose !== "OTHER" || f.destination.trim().length > 2)
    && (f.purpose !== "RAW_MATERIAL_DUMPING" || !!f.disposalId);
  const dumpings = options.data?.dumpings ?? [];
  const dumping = dumpings.find((d) => d.id === f.disposalId);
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
        {f.purpose === "RAW_MATERIAL_DUMPING" ? (
          <Field label="Signed dumping" className="sm:col-span-2" hint={dumping ? `${dumping.itemName}, ${tonnesOf(dumping.quantity)}, to ${dumping.dumpSite}: the tonnes come off stock when the truck leaves`
            : editing ? undefined : dumpings.length ? "Signed by finance and the general manager, waiting for a truck" : "No signed dumping is waiting for a truck"}>
            <NativeSelect value={f.disposalId} onChange={set("disposalId")} disabled={!!editing}>
              <option value="">{editing ? editing.disposalNo : "Choose…"}</option>
              {dumpings.map((d) => <option key={d.id} value={d.id}>{d.disposalNo} · {d.itemName} {tonnesOf(d.quantity)} · to {d.dumpSite}</option>)}
            </NativeSelect>
          </Field>
        ) : null}
        {f.purpose === "FINISHED_PRODUCT_DELIVERY" ? <>
          <Field label="Confirmed order" className="sm:col-span-2">
            <NativeSelect value={f.orderId} onChange={(e) => { const o = options.data?.orders.find((x) => x.id === e.target.value); setF({ ...f, orderId: e.target.value, destination: o?.site_address ?? f.destination }); }}>
              <option value="">Choose…</option>
              {(options.data?.orders ?? []).map((o) => <option key={o.id} value={o.id}>{o.order_no} · {o.customer_name} · {tonnesOf(o.tonnes)}{o.bulk ? " bulk" : ""} · {o.booked}/{o.trucks} trucks booked</option>)}
            </NativeSelect>
          </Field>
          {order?.bulk ? <p className="text-[12.5px] text-muted sm:col-span-2">Bulk cement: book a tanker.</p> : null}
        </> : null}
        {f.purpose === "OTHER" || f.purpose === "FINISHED_PRODUCT_DELIVERY" ? <Field label={f.purpose === "OTHER" ? "Going to" : "Deliver to"} className="sm:col-span-2"><Input value={f.destination} onChange={set("destination")} maxLength={300} /></Field> : null}
        {f.purpose !== "RAW_MATERIAL_PICKUP" ? <Field label="Place on the map (optional)" className="sm:col-span-2" hint="Its saved routes are offered to the driver">
          <NativeSelect value={f.placeId} onChange={set("placeId")}><option value="">None</option>{places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect>
        </Field> : null}
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} onChange={set("note")} maxLength={500} /></Field>
      </div>}
    </Dialog>
  );
}
