"use client";

import { Badge, Button, Card, dateTime, Dialog, Field, Input, Textarea, time } from "@pms/ui";
import { AlertTriangle, ArrowLeft, Camera, CheckCircle2, Clock, Fuel as FuelIcon, LocateFixed, Navigation, PackageCheck, RotateCcw, Wrench } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { FleetMap, MAP_COLORS, type MapLine, type MapPin } from "@/components/fleet/fleet-map";
import { RouteChooser } from "@/components/fleet/route-chooser";
import { useDriverSharing } from "@/components/fleet/sharing";
import { LoadList, TripTimeline } from "@/components/fleet/trip-timeline";
import { OpsBadge } from "@/components/operations/bits";
import { EvidencePhotos, IncidentKindField } from "@/components/operations/breakdowns";
import { api, useAction, useApi } from "@/lib/api";
import { ago, arrival, clock, DRIVER, type DriverTrip, type GoogleWay, googleMapsUrl, km, type LatLng, minutes, ROUTE_STATUS, shrinkPhoto } from "@/lib/fleet";
import { decimalInput, type IncidentKind, PURPOSE, tonnesOf } from "@/lib/operations";

const invalidate = ["/api/v1/driver"];

/** One of the driver's trips on their phone: the route and when they'll arrive, the truck's location, the load or the delivery, and help. */
export default function DriverTripPage() {
  const { id } = useParams<{ id: string }>();
  const data = useApi<DriverTrip>(`${DRIVER}/trips/${id}`, undefined, { refetchInterval: 20_000 });
  const t = data.data?.trip;
  const all = useDriverSharing();
  // The phone shares for one trip at a time: the one out now, or one leaving within the hour.
  const sharing = all?.trip?.id === id ? all : null;
  const [form, setForm] = React.useState<null | "loaded" | "delivered" | "errand" | "breakdown">(null);
  const out = t?.status === "DEPARTED";
  // When the truck gets there: from where the phone is, once out and sharing; otherwise from the departure and the route's time.
  const live = out ? sharing?.eta ?? null : null;
  // Loaded at the supplier, or the cement handed over: the way now leads back to the plant.
  const homeward = !!t && out && (live?.homeward ?? ((data.data?.loads ?? []).some((l) => l.status === "LOADED") || !!t.deliveredAt));
  // The points that keep Google Maps on the approved route, there or back to the plant.
  const approvedId = data.data?.route.current?.status === "APPROVED" ? data.data.route.current.id : null;
  const way = useApi<GoogleWay>(approvedId ? `${DRIVER}/trips/${id}/route/google` : null, approvedId ? { back: homeward, route: approvedId } : undefined);
  if (data.error) return <p className="p-6 text-muted">{data.error.problem.detail ?? "This trip can't be found."}</p>;
  if (!t) return <p className="p-6 text-muted">Loading…</p>;
  const route = data.data!.route;
  const approved = route.current?.status === "APPROVED" ? route.current : null;
  const here = sharing?.here ?? null;
  const lines: MapLine[] = [
    ...(route.current ? [{ id: "route", points: route.current.path, color: approved ? MAP_COLORS.route : MAP_COLORS.chosen, weight: 6 }] : []),
    ...(sharing && sharing.trail.length > 1 ? [{ id: "trail", points: sharing.trail, color: MAP_COLORS.trail, weight: 4 }] : []),
  ];
  const pins: MapPin[] = [
    ...(route.plant ? [{ id: "plant", at: [route.plant.lat, route.plant.lng] as LatLng, kind: "plant" as const, label: route.plant.name }] : []),
    ...(route.destination ? [{ id: "dest", at: [route.destination.lat, route.destination.lng] as LatLng, kind: "end" as const, label: route.destination.name }] : []),
    ...(here ? [{ id: "me", at: here, kind: "truck" as const, label: t.vehicleReg, alert: sharing?.offRoute }] : []),
  ];
  const going = t.purpose === "RAW_MATERIAL_PICKUP" ? `${t.supplierName ?? ""}${t.pickupLocation ? `, ${t.pickupLocation}` : ""}`
    : t.purpose === "FINISHED_PRODUCT_DELIVERY" ? `${t.customerName ?? ""}${t.destination ? `, ${t.destination}` : ""}` : t.destination ?? "";
  const google = approved && (t.status === "SCHEDULED" || out || t.status === "BETWEEN_TRIPS")
    ? googleMapsUrl(approved.path, { navigate: true, from: here, back: homeward,
      points: way.data?.tripRouteId === approved.id && way.data.back === homeward ? way.data.points : null }) : null;
  const planned = route.current && (t.status === "SCHEDULED" || (out && !live))
    ? arrival(t.status === "SCHEDULED" ? t.departAt : t.departedAt, route.current.durationMin) : null;
  return (
    <div className="mx-auto grid max-w-xl gap-4 pb-10">
      <Link href="/driver" className="inline-flex items-center gap-1 text-[13px] text-muted"><ArrowLeft className="size-4" />My trips</Link>
      <Card className="grid gap-2 p-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <p className="text-[17px] font-semibold text-ink">{PURPOSE[t.purpose]}</p>
            <p className="font-mono text-[12.5px] text-faint">{t.apptNo} · {t.vehicleReg}</p>
          </div>
          <OpsBadge status={t.status} />
        </div>
        <p className="text-[14px] text-fg">{t.placeName ?? going}</p>
        <p className="text-[13px] text-muted">{t.status === "SCHEDULED" ? `Leave ${dateTime(t.departAt)}` : `Back by ${dateTime(t.returnBy)}`}
          {t.purpose === "RAW_MATERIAL_PICKUP" && t.expectedTonnes ? ` · ${tonnesOf(t.expectedTonnes)}${t.tripsPlanned > 1 ? " a load" : ""}` : ""}</p>
        {live?.etaAt ? (
          <p className="flex items-center gap-1.5 rounded-lg bg-accent/5 px-3 py-2 text-[14px] font-medium text-ink"><Clock className="size-4 text-accent" />
            {live.homeward ? "Back at the plant" : "Arrive"} about {clock(live.etaAt)}<span className="font-normal text-muted"> · {km(live.leftKm)} to go</span></p>
        ) : planned ? (
          <p className="flex items-center gap-1.5 text-[13px] text-muted"><Clock className="size-4" />Arrive about {clock(planned)} on {route.current!.name}</p>
        ) : null}
        {t.tripsPlanned > 1 ? <p className="text-[13px] font-medium text-accent">{t.tripsDone} of {t.tripsPlanned} loads in{t.status === "DEPARTED" ? ` · load ${t.tripsDone + 1} on the road` : ""}</p> : null}
        {t.dischargeNo ? <p className="text-[12.5px] text-muted">For discharge {t.dischargeNo}</p> : null}
        {t.note ? <p className="text-[12.5px] text-muted">{t.note}</p> : null}
      </Card>

      {route.editable && route.current?.status !== "APPROVED" ? (
        <Card className="p-4">
          <p className="mb-3 text-[15px] font-semibold text-ink">{route.current ? "Your route" : "Choose your route"}</p>
          <RouteChooser options={route} base={`${DRIVER}/trips/${id}`} compact onSent={() => data.refetch()} leaveAt={t.status === "SCHEDULED" ? t.departAt : null} />
          {route.required ? <p className="mt-3 text-[12.5px] text-muted">The gate lets the truck out once a supervisor or the appointments office approves the route.</p> : null}
        </Card>
      ) : (
        <Card className="grid gap-3 p-4">
          <div className="flex items-center justify-between gap-2">
            <p className="text-[15px] font-semibold text-ink">{route.current?.name ?? "No route"}</p>
            {route.current ? <Badge tone={ROUTE_STATUS[route.current.status][1]}>{ROUTE_STATUS[route.current.status][0]}</Badge> : null}
          </div>
          {route.current ? <p className="text-[12.5px] text-muted">{km(route.current.distanceKm)} · about {minutes(route.current.durationMin)}</p> : null}
          <FleetMap lines={lines} pins={pins} fitKey={`${route.current?.id ?? ""}-${!!here}`} follow={here ? "me" : null} height={300} label="Your route" />
          {google ? (
            <a href={google} target="_blank" rel="noopener noreferrer"
              className="inline-flex h-11 items-center justify-center gap-2 rounded-lg bg-accent text-[15px] font-semibold text-accent-fg hover:bg-accent-hover">
              <Navigation className="size-4" />{homeward ? "Back to the plant in Google Maps" : "Start in Google Maps"}
            </a>
          ) : null}
          {route.editable && approved ? <p className="text-[12.5px] text-muted">Need another road? Choose again: the new one needs approval before you leave.</p> : null}
          {route.editable && approved ? <details><summary className="cursor-pointer text-[13px] font-medium text-accent">Choose another route</summary>
            <div className="mt-3"><RouteChooser options={route} base={`${DRIVER}/trips/${id}`} compact onSent={() => data.refetch()}
              leaveAt={t.status === "SCHEDULED" ? t.departAt : null} /></div></details> : null}
        </Card>
      )}

      {sharing ? (
        <Card className="grid gap-3 p-4">
          <div className="flex items-center justify-between gap-3">
            <div>
              <p className="text-[15px] font-semibold text-ink">The truck's location</p>
              <p className="text-[12.5px] text-muted">{sharing.on ? `Shared with the office while the trip is out · sent ${ago(sharing.lastSent)}${sharing.accuracy ? ` · ±${Math.round(sharing.accuracy)} m` : ""}`
                : "Shared by itself once the truck leaves, until the trip ends."}</p>
            </div>
            {!sharing.on ? <Button variant="primary" onClick={() => sharing.start()}><LocateFixed />Share now</Button>
              : sharing.error ? <Button onClick={() => sharing.retry()}><RotateCcw />Try again</Button> : null}
          </div>
          {sharing.error ? <p className="flex items-center gap-1.5 text-[13px] text-warn"><AlertTriangle className="size-4" />{sharing.error}</p> : null}
          {sharing.offRoute ? <p className="flex items-center gap-1.5 rounded-lg bg-bad/5 px-3 py-2 text-[13px] font-medium text-bad"><AlertTriangle className="size-4" />
            You are {sharing.offRouteM ? `${(sharing.offRouteM / 1000).toFixed(1)} km` : ""} off the approved route. The office can see it.</p> : null}
          {sharing.on ? <p className="text-[12px] text-faint">Keep these pages open and the phone charged. The screen stays on while sharing.</p>
            : <p className="text-[12px] text-faint">Once shared, it stays on until the trip ends.</p>}
        </Card>
      ) : null}

      {(out || t.status === "BETWEEN_TRIPS") ? (
        <Card className="grid gap-2 p-4">
          {out && t.purpose === "RAW_MATERIAL_PICKUP" ? <Button variant="primary" onClick={() => setForm("loaded")}><PackageCheck />Loaded at the supplier</Button> : null}
          {out && t.purpose === "FINISHED_PRODUCT_DELIVERY" && !t.deliveredAt ? <Button variant="primary" onClick={() => setForm("delivered")}><CheckCircle2 />Cement delivered</Button> : null}
          {out && t.purpose === "FINISHED_PRODUCT_DELIVERY" && t.deliveredAt ? <p className="text-[13px] text-good">Delivered {time(t.deliveredAt)}, received by {t.receivedBy}. Drive back to the plant.</p> : null}
          {out && t.purpose === "OTHER" ? <Button variant="primary" onClick={() => setForm("errand")}><CheckCircle2 />Errand done</Button> : null}
          <Link href={`/driver/fuel?truck=${t.vehicleId}&trip=${t.id}`} className="inline-flex h-10 items-center justify-center gap-2 rounded-lg border border-border text-[14px] font-medium hover:bg-surface-2"><FuelIcon className="size-4" />Ask for fuel</Link>
          <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setForm("breakdown")}><Wrench />Report an incident with the truck</Button>
        </Card>
      ) : t.status === "SCHEDULED" ? (
        <Card className="grid gap-2 p-4">
          <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setForm("breakdown")}><Wrench />Report an incident with the truck</Button>
        </Card>
      ) : null}

      {t.purpose === "RAW_MATERIAL_PICKUP" ? <Card className="p-4"><p className="mb-3 text-[15px] font-semibold text-ink">Loads</p><LoadList loads={data.data!.loads} planned={t.tripsPlanned} /></Card> : null}
      <Card className="p-4"><p className="mb-3 text-[15px] font-semibold text-ink">Timeline</p><TripTimeline events={data.data!.events} /></Card>

      <DriverForm tripId={id} form={form} here={here} onClose={() => setForm(null)} onDone={() => { setForm(null); data.refetch(); }} />
    </div>
  );
}

/* ------------------------------------------------------------------ what the driver reports */

function DriverForm({ tripId, form, here, onClose, onDone }: {
  tripId: string; form: null | "loaded" | "delivered" | "errand" | "breakdown"; here: LatLng | null; onClose: () => void; onDone: () => void;
}) {
  const [f, setF] = React.useState({ a: "", b: "", c: "", d: "" });
  const [photo, setPhoto] = React.useState<string | null>(null);
  const [photoError, setPhotoError] = React.useState<string | null>(null);
  const [kind, setKind] = React.useState<IncidentKind>("BREAKDOWN");
  const [photos, setPhotos] = React.useState<string[]>([]);
  React.useEffect(() => { if (form) { setF({ a: "", b: "", c: "", d: "" }); setPhoto(null); setPhotoError(null); setKind("BREAKDOWN"); setPhotos([]); } }, [form]);
  const where = here ? { lat: here[0], lng: here[1] } : { lat: null, lng: null };
  const act = useAction(() => form === "loaded" ? api(`${DRIVER}/trips/${tripId}/loaded`, { body: { waybillNo: f.a || null, waybillTonnes: f.b || null, note: f.c || null, ...where } })
    : form === "delivered" ? api(`${DRIVER}/trips/${tripId}/delivered`, { body: { receivedBy: f.a, receiverPhone: f.b || null, note: f.c || null, photo, ...where } })
    : form === "errand" ? api(`${DRIVER}/trips/${tripId}/errand-done`, { body: { note: f.c || null, ...where } })
    : api(`${DRIVER}/trips/${tripId}/breakdown`, { body: { kind, location: f.a, description: f.c, odometerKm: f.d ? Number(f.d) : null, photos, ...where } }),
  { success: form === "loaded" ? "Load noted" : form === "delivered" ? "Delivery confirmed" : form === "errand" ? "Errand done" : "Incident reported: the office is told", invalidate, onSuccess: onDone });
  const ok = form === "delivered" ? f.a.trim().length >= 2 : form === "breakdown" ? f.a.trim().length >= 2 && f.c.trim().length >= 3 : true;
  const titles = { loaded: "Loaded at the supplier", delivered: "Cement delivered", errand: "Errand done", breakdown: "Report an incident with the truck" };
  return (
    <Dialog open={!!form} onOpenChange={(o) => !o && onClose()} title={form ? titles[form] : ""}
      description={here ? "Your location goes with it." : "Start sharing the location to send where you are with it."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant={form === "breakdown" ? "danger" : "primary"} disabled={!ok} loading={act.isPending}
        onClick={() => act.mutate(undefined)}>{form === "breakdown" ? "Report" : "Confirm"}</Button></>}>
      <div className="grid gap-4">
        {form === "loaded" ? <>
          <Field label="Waybill number"><Input value={f.a} onChange={(e) => setF({ ...f, a: e.target.value })} maxLength={60} /></Field>
          <Field label="Tonnes on the waybill"><Input inputMode="decimal" value={f.b} onChange={(e) => setF({ ...f, b: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        </> : null}
        {form === "delivered" ? <>
          <Field label="Received by"><Input value={f.a} onChange={(e) => setF({ ...f, a: e.target.value })} maxLength={120} placeholder="Name of the person who took the cement" /></Field>
          <Field label="Their phone (optional)"><Input inputMode="tel" value={f.b} onChange={(e) => setF({ ...f, b: e.target.value })} maxLength={20} /></Field>
          <Field label="Photo of the signed waybill (optional)" hint={photoError ?? undefined}>
            <label className="flex h-10 cursor-pointer items-center justify-center gap-2 rounded-lg border border-dashed border-border text-[13.5px] text-muted hover:bg-surface-2">
              <Camera className="size-4" />{photo ? "Photo taken: take another" : "Take a photo"}
              <input type="file" accept="image/*" capture="environment" className="sr-only" onChange={async (e) => {
                const file = e.target.files?.[0];
                if (!file) return;
                try { setPhoto(await shrinkPhoto(file)); setPhotoError(null); } catch (err) { setPhotoError(err instanceof Error ? err.message : "That photo can't be used."); }
              }} />
            </label>
          </Field>
          {/* eslint-disable-next-line @next/next/no-img-element */}
          {photo ? <img src={photo} alt="The signed waybill" className="max-h-48 rounded-lg border border-border object-contain" /> : null}
        </> : null}
        {form === "breakdown" ? <>
          <IncidentKindField value={kind} onChange={setKind} />
          <Field label="Where"><Input value={f.a} onChange={(e) => setF({ ...f, a: e.target.value })} maxLength={200} placeholder="Tema motorway, near the toll" /></Field>
          <Field label="Odometer (km, optional)"><Input inputMode="numeric" value={f.d} onChange={(e) => setF({ ...f, d: e.target.value.replace(/\D/g, "") })} className="text-right tabular" /></Field>
        </> : null}
        <Field label={form === "breakdown" ? "What went wrong" : "Note (optional)"}><Textarea rows={3} value={f.c} onChange={(e) => setF({ ...f, c: e.target.value })} maxLength={form === "breakdown" ? 1000 : 500} /></Field>
        {form === "breakdown" ? <EvidencePhotos value={photos} onChange={setPhotos} /> : null}
      </div>
    </Dialog>
  );
}
