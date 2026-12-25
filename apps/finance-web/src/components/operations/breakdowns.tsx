// Truck incidents (breakdowns, accidents, tyres and others, with photos), the trucks that take over, and getting a truck back into service.
"use client";

import { Button, cn, date, dateTime, Dialog, Field, Input, money, NativeSelect, Sheet, Textarea, toNumber } from "@pms/ui";
import { AlertTriangle, History, PackagePlus, Plus, Truck, Wrench, X } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { OpsBadge } from "@/components/operations/bits";
import { Facts, today } from "@/components/toolbar";
import { api, url, useAction, useApi } from "@/lib/api";
import { shrinkPhoto } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import {
  type Appointment, type Breakdown, type BreakdownDetail, type Candidate, decimalInput, INCIDENT_KIND, type IncidentKind, isoFromLocal, localFromIso, OPS, PURPOSE,
  type ReplacementOptions, SERVICE_KIND, type ServiceKind, tonnesOf, type TruckHistory, type Vehicle,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** What a booking is for, in a few words. */
function errand(a: { purpose: Appointment["purpose"] | null; orderNo?: string | null; customerName?: string | null; destination?: string | null }) {
  if (a.purpose === "FINISHED_PRODUCT_DELIVERY") return `${a.orderNo ?? ""} for ${a.customerName ?? ""}`.trim();
  return a.purpose ? PURPOSE[a.purpose] : "";
}

/* ------------------------------------------------------------------ reporting */

/** The truck broke down: where, what went wrong, and (if it was out) its trip is linked for a relief truck. */
export function EvidencePhotos({ value, onChange, className }: { value: string[]; onChange: (v: string[]) => void; className?: string }) {
  const [error, setError] = React.useState<string | null>(null);
  return (
    <Field label="Photos (optional, up to 3)" hint="The damage, the scene, the police report" error={error ?? undefined} className={className}>
      <div className="grid gap-2">
        <Input type="file" accept="image/*" capture="environment" disabled={value.length >= 3} aria-label="Add a photo" onChange={async (e) => {
          const file = e.target.files?.[0];
          e.target.value = "";
          if (!file) return;
          try {
            setError(null);
            onChange([...value, await shrinkPhoto(file)]);
          } catch (x) {
            setError(x instanceof Error ? x.message : "That file isn't a picture.");
          }
        }} />
        {value.length ? (
          <div className="flex flex-wrap gap-2">
            {value.map((p, i) => (
              <div key={i} className="relative">
                <img src={p} alt={`Photo ${i + 1}`} className="size-20 rounded-lg border border-border object-cover" />
                <button type="button" aria-label={`Remove photo ${i + 1}`} onClick={() => onChange(value.filter((_, j) => j !== i))}
                  className="absolute -right-1.5 -top-1.5 grid size-6 place-items-center rounded-full border border-border bg-surface text-muted shadow-sm hover:text-fg"><X className="size-3.5" /></button>
              </div>
            ))}
          </div>
        ) : null}
      </div>
    </Field>
  );
}

export function IncidentKindField({ value, onChange }: { value: IncidentKind; onChange: (v: IncidentKind) => void }) {
  return (
    <Field label="What happened" hint={value === "BREAKDOWN" ? "The truck stops until it is repaired" : "The truck goes on hold until the incident is resolved"}>
      <NativeSelect value={value} onChange={(e) => onChange(e.target.value as IncidentKind)}>
        {(Object.keys(INCIDENT_KIND) as IncidentKind[]).map((k) => <option key={k} value={k}>{INCIDENT_KIND[k]}</option>)}
      </NativeSelect>
    </Field>
  );
}

export function ReportBreakdownDialog({ truck, onClose, onReported }: { truck: Vehicle | null; onClose: () => void; onReported: (d: BreakdownDetail) => void }) {
  const blank = { kind: "BREAKDOWN" as IncidentKind, location: "", description: "", occurredAt: "", odometerKm: "", photos: [] as string[] };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => { if (truck) setF(blank); }, [truck]); // eslint-disable-line react-hooks/exhaustive-deps
  const report = useAction(() => api<BreakdownDetail>(`${OPS}/fleet/vehicles/${truck?.id}/breakdowns`, {
    body: { kind: f.kind, location: f.location, description: f.description, occurredAt: isoFromLocal(f.occurredAt), odometerKm: f.odometerKm ? Number(f.odometerKm) : null, photos: f.photos },
  }), { success: "Incident reported", invalidate, onSuccess: (d) => { onClose(); onReported(d); } });
  const set = (k: "location" | "description" | "occurredAt") => (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={!!truck} onOpenChange={(o) => !o && onClose()} title={truck ? `${truck.regNo}: report an incident` : "Report an incident"}
      description={f.kind === "BREAKDOWN" ? "The truck stops taking bookings and can't leave until the breakdown is resolved."
        : "The truck goes on hold: it takes no bookings and can't leave until the incident is resolved."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={report.isPending} disabled={f.location.trim().length < 2 || f.description.trim().length < 3} onClick={() => report.mutate(undefined)}>Report</Button></>}>
      {truck?.onTrip ? <p className="mb-4 flex items-start gap-2 rounded-lg border border-warn/30 bg-warn/5 p-3 text-[13px] text-fg"><AlertTriangle className="mt-0.5 size-4 shrink-0 text-warn" />It is out on {truck.onTrip}: next you can send a relief truck to take over the trip.</p> : null}
      <div className="grid gap-4 sm:grid-cols-2">
        <IncidentKindField value={f.kind} onChange={(kind) => setF({ ...f, kind })} />
        <Field label="Where"><Input value={f.location} onChange={set("location")} maxLength={200} placeholder="Kasoa toll booth, the yard, …" /></Field>
        <Field label="What went wrong" className="sm:col-span-2"><Textarea rows={3} value={f.description} onChange={set("description")} maxLength={1000} placeholder="Burst tyre, gearbox, a scrape at the gate, …" /></Field>
        <Field label="When" hint="Leave empty for now"><Input type="datetime-local" value={f.occurredAt} onChange={set("occurredAt")} /></Field>
        <Field label="Odometer (km, optional)"><Input inputMode="numeric" value={f.odometerKm} onChange={(e) => setF({ ...f, odometerKm: e.target.value.replace(/\D/g, "").slice(0, 7) })} className="text-right tabular" /></Field>
        <EvidencePhotos className="sm:col-span-2" value={f.photos} onChange={(photos) => setF({ ...f, photos })} />
      </div>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ a breakdown */

/** One breakdown: the trip it hit, the bookings that need another truck, and getting the truck back into service. */
export function BreakdownSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const one = useApi<BreakdownDetail>(id ? `${OPS}/fleet/breakdowns/${id}` : null);
  const [relief, setRelief] = React.useState(false);
  const [replace, setReplace] = React.useState<Appointment | null>(null);
  const [resolve, setResolve] = React.useState(false);
  const b = one.data?.breakdown;
  const bookings = one.data?.bookings ?? [];
  const open = b?.status === "OPEN";
  const dispatch = can("APPOINTMENTS_MANAGE");
  return (
    <>
      <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={b ? <span className="font-mono">{b.breakdownNo}</span> : "Incident"}
        subtitle={b ? `${b.vehicleReg} · ${b.fleetNo}` : undefined} actions={b ? <OpsBadge status={b.status} context="breakdown" /> : null}>
        {b ? (
          <div className="grid gap-5">
            <Facts cols={2} items={[
              ["Truck", <span key="t" className="font-mono">{b.vehicleReg}</span>], ["What happened", INCIDENT_KIND[b.kind] ?? b.kind], ["When", dateTime(b.occurredAt)],
              ["Where", b.location], ["Odometer", b.odometerKm != null ? `${b.odometerKm.toLocaleString()} km` : null],
            ]} />
            <p className="text-[13.5px] text-fg">{b.description}</p>
            {b.photos > 0 ? (
              <div className="flex flex-wrap gap-2" aria-label="Photos">
                {Array.from({ length: b.photos }, (_, i) => (
                  <a key={i} href={url(`${OPS}/fleet/breakdowns/${b.id}/photos/${i + 1}`)} target="_blank" rel="noopener" className="block">
                    <img src={url(`${OPS}/fleet/breakdowns/${b.id}/photos/${i + 1}`)} alt={`Photo ${i + 1} of ${b.breakdownNo}`} className="size-24 rounded-lg border border-border object-cover" />
                  </a>
                ))}
              </div>
            ) : null}
            <p className="text-[12px] text-faint">Reported by {b.reportedName}, {dateTime(b.createdAt)}</p>

            {b.appointmentId ? (
              <section className="grid gap-2 rounded-xl border border-border p-4">
                <p className="text-[12px] font-medium text-muted">The trip it was on</p>
                <p className="text-[13.5px]"><span className="font-mono font-medium text-ink">{b.tripNo}</span> · {errand({ purpose: b.tripPurpose, orderNo: b.tripOrderNo, customerName: b.tripCustomer })}{b.tripDestination ? ` · to ${b.tripDestination}` : ""}</p>
                {b.reliefNo
                  ? <p className="flex items-center gap-2 text-[13px] text-fg"><Truck className="size-4 text-good" />Taken over by <span className="font-mono font-medium">{b.reliefNo}</span> · <span className="font-mono">{b.reliefReg}</span> {b.reliefStatus ? <OpsBadge status={b.reliefStatus} /> : null}</p>
                  : b.tripStatus === "DEPARTED" && open
                    ? <div className="flex flex-wrap items-center justify-between gap-2"><p className="text-[13px] text-warn">The load is still on the broken-down truck.</p>{dispatch ? <Button variant="primary" onClick={() => setRelief(true)}>Send a relief truck</Button> : null}</div>
                    : <p className="text-[13px] text-muted">Trip {b.tripStatus ? <OpsBadge status={b.tripStatus} /> : null}</p>}
              </section>
            ) : null}

            {open ? (
              <section className="grid gap-2">
                <p className="text-[12px] font-medium text-muted">{bookings.length ? `Bookings that need another truck (${bookings.length})` : "No bookings waiting on this truck."}</p>
                {bookings.map((a) => (
                  <div key={a.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border px-4 py-3">
                    <div><p className="font-mono text-[12.5px] font-medium text-ink">{a.apptNo}</p><p className="text-[12px] text-faint">{dateTime(a.departAt)} · {errand(a)}</p></div>
                    {dispatch ? <Button size="sm" onClick={() => setReplace(a)}>Replace truck</Button> : null}
                  </div>
                ))}
              </section>
            ) : (
              <Facts cols={2} items={[
                ["Resolved", b.resolvedAt ? `${dateTime(b.resolvedAt)} by ${b.resolvedName ?? ""}` : null], ["Truck went", b.returnedStatus ? <OpsBadge key="s" status={b.returnedStatus} /> : null],
                ["What was done", b.resolution], ["Repair cost", b.repairCost ? money(b.repairCost) : null],
              ]} />
            )}

            {open ? (
              <div className="flex flex-wrap gap-2 border-t border-border pt-4">
                {can("FLEET_MANAGE") ? <Button variant="primary" onClick={() => setResolve(true)}><Wrench />Truck repaired</Button> : null}
                <Button asChild><Link href={`/procurement/requisitions?new=1&source=BREAKDOWN&ref=${encodeURIComponent(b.breakdownNo)}`}><PackagePlus />Request parts</Link></Button>
              </div>
            ) : null}
          </div>
        ) : <p className="text-muted">{one.error?.message ?? "Loading…"}</p>}
      </Sheet>
      {b ? <>
        <ReliefDialog breakdown={relief ? b : null} onClose={() => setRelief(false)} />
        <ReplaceTruckDialog appointment={replace} onClose={() => setReplace(null)} />
        <ResolveDialog breakdown={resolve ? b : null} onClose={() => setResolve(false)} />
      </> : null}
    </>
  );
}

/* ------------------------------------------------------------------ choosing the truck that takes over */

function CandidatePicker({ label, items, value, onChange, kind }: {
  label: string; items: Candidate[] | undefined; value: string; onChange: (id: string) => void; kind: "truck" | "driver";
}) {
  return (
    <fieldset className="grid gap-1.5">
      <legend className="mb-1 text-[12.5px] font-medium text-fg">{label}</legend>
      {!items ? <p className="text-[13px] text-muted">Loading…</p> : !items.length ? <p className="text-[13px] text-muted">None registered.</p> : null}
      <div className="grid max-h-64 gap-1.5 overflow-y-auto pr-1">
        {items?.map((c) => (
          <button key={c.id} type="button" disabled={!c.fits} onClick={() => onChange(c.id)}
            className={cn("flex items-center justify-between gap-3 rounded-lg border px-3 py-2 text-left text-[13px] transition-colors",
              value === c.id ? "border-accent bg-accent/5" : "border-border hover:bg-surface-2", !c.fits && "cursor-not-allowed opacity-60 hover:bg-transparent")}>
            <span><span className={cn("text-ink", kind === "truck" ? "font-mono font-semibold" : "font-medium")}>{c.label}</span>
              <span className="block text-[11.5px] text-faint">{c.detail}</span></span>
            <span className="text-right text-[12px]">
              {c.capacityT ? <span className="block tabular text-muted">{toNumber(c.capacityT)} t</span> : null}
              {c.reason ? <span className="block text-bad">{c.reason}</span> : null}
            </span>
          </button>
        ))}
      </div>
    </fieldset>
  );
}

/** Another truck (and if chosen another driver) for a booking that hasn't left; the old pass stops working. */
export function ReplaceTruckDialog({ appointment: a, onClose }: { appointment: Appointment | null; onClose: () => void }) {
  const options = useApi<ReplacementOptions>(a ? `${OPS}/appointments/${a.id}/replacements` : null);
  const [truck, setTruck] = React.useState("");
  const [driver, setDriver] = React.useState("");
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (a) { setTruck(""); setDriver(""); setReason(""); } }, [a]);
  const o = options.data;
  const save = useAction(() => api(`${OPS}/appointments/${a?.id}/replace-truck`, { body: { vehicleId: truck, driverId: driver || null, reason } }),
    { success: "Truck replaced: print the new pass", invalidate, onSuccess: onClose });
  const keeps = o?.drivers.find((d) => d.id === a?.driverId);
  return (
    <Dialog open={!!a} onOpenChange={(v) => !v && onClose()} title={a ? `Replace ${a.vehicleReg} on ${a.apptNo}` : "Replace truck"} className="max-w-2xl"
      description={o?.departAt ? `Leaves ${dateTime(o.departAt)}, back by ${dateTime(o.returnBy)}${o.loadTonnes ? ` · load ${tonnesOf(o.loadTonnes)}` : ""}. The pass printed for the old truck stops working.` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!truck || reason.trim().length < 3} onClick={() => save.mutate(undefined)}>Replace truck</Button></>}>
      {o?.mode === "NONE" ? <p className="text-[13px] text-muted">This booking can no longer change truck.</p> : (
        <div className="grid gap-4">
          <CandidatePicker label="Truck that takes over" kind="truck" items={o?.trucks} value={truck} onChange={setTruck} />
          <Field label="Driver">
            <NativeSelect value={driver} onChange={(e) => setDriver(e.target.value)}>
              <option value="">{a?.driverName ?? "The same driver"}{keeps && !keeps.fits ? ` (${keeps.reason})` : " (same driver)"}</option>
              {o?.drivers.filter((d) => d.fits && d.id !== a?.driverId).map((d) => <option key={d.id} value={d.id}>{d.label}</option>)}
            </NativeSelect>
          </Field>
          <Field label="Why"><Input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} placeholder="Broke down: gearbox" /></Field>
        </div>
      )}
    </Dialog>
  );
}

/** A relief truck takes over the trip a broken-down truck was out on, with the same load and destination. */
function ReliefDialog({ breakdown: b, onClose }: { breakdown: Breakdown | null; onClose: () => void }) {
  const options = useApi<ReplacementOptions>(b?.appointmentId ? `${OPS}/appointments/${b.appointmentId}/replacements` : null);
  const [truck, setTruck] = React.useState("");
  const [driver, setDriver] = React.useState("");
  const [returnBy, setReturnBy] = React.useState("");
  const [note, setNote] = React.useState("");
  const o = options.data;
  React.useEffect(() => { if (b) { setTruck(""); setDriver(""); setNote(""); setReturnBy(""); } }, [b]);
  React.useEffect(() => { if (o?.returnBy && !returnBy) setReturnBy(localFromIso(o.returnBy)); }, [o?.returnBy]); // eslint-disable-line react-hooks/exhaustive-deps
  const send = useAction(() => api(`${OPS}/fleet/breakdowns/${b?.id}/relief`, { body: { vehicleId: truck, driverId: driver, returnBy: isoFromLocal(returnBy), note: note || null } }),
    { success: "Relief truck booked: print its pass", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!b} onOpenChange={(v) => !v && onClose()} title={b ? `Relief for ${b.tripNo}` : "Relief truck"} className="max-w-2xl"
      description={b ? `${b.vehicleReg} broke down at ${b.location}.${o?.loadTonnes ? ` The relief truck takes on ${tonnesOf(o.loadTonnes)}` : ""}${b.tripDestination ? ` to ${b.tripDestination}` : ""}.` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={send.isPending} disabled={!truck || !driver || !returnBy} onClick={() => send.mutate(undefined)}>Send relief truck</Button></>}>
      {o?.mode === "NONE" ? <p className="text-[13px] text-muted">This trip is no longer out on the road.</p> : (
        <div className="grid gap-4">
          <CandidatePicker label="Relief truck" kind="truck" items={o?.trucks} value={truck} onChange={setTruck} />
          <CandidatePicker label="Driver" kind="driver" items={o?.drivers} value={driver} onChange={setDriver} />
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Back by"><Input type="datetime-local" value={returnBy} onChange={(e) => setReturnBy(e.target.value)} /></Field>
            <Field label="Note (optional)"><Input value={note} onChange={(e) => setNote(e.target.value)} maxLength={300} placeholder="Meet at the toll booth" /></Field>
          </div>
        </div>
      )}
    </Dialog>
  );
}

/* ------------------------------------------------------------------ repaired */

function ResolveDialog({ breakdown: b, onClose }: { breakdown: Breakdown | null; onClose: () => void }) {
  const blank = { resolution: "", returnTo: "AVAILABLE", repairCost: "", workshop: "", odometerKm: "", nextServiceDue: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => { if (b) setF(blank); }, [b]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(`${OPS}/fleet/breakdowns/${b?.id}/resolve`, {
    body: { resolution: f.resolution, returnTo: f.returnTo, repairCost: f.repairCost || null, workshop: f.workshop || null,
      odometerKm: f.odometerKm ? Number(f.odometerKm) : null, nextServiceDue: f.nextServiceDue || null },
  }), { success: "Breakdown resolved", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={!!b} onOpenChange={(v) => !v && onClose()} title={b ? `${b.vehicleReg} repaired` : "Repaired"}
      description="Closes the breakdown and records the repair in the truck's service log."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={f.resolution.trim().length < 3} onClick={() => save.mutate(undefined)}>Close breakdown</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="What was done" className="sm:col-span-2"><Textarea rows={3} value={f.resolution} onChange={set("resolution")} maxLength={1000} placeholder="Tyre and rim replaced at the roadside" /></Field>
        <Field label="The truck goes"><NativeSelect value={f.returnTo} onChange={set("returnTo")}><option value="AVAILABLE">Back in service</option><option value="MAINTENANCE">To maintenance</option><option value="RETIRED">Retired (written off)</option></NativeSelect></Field>
        <Field label="Repair cost (GHS, optional)"><Input inputMode="decimal" value={f.repairCost} onChange={(e) => setF({ ...f, repairCost: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Workshop (optional)"><Input value={f.workshop} onChange={set("workshop")} maxLength={120} /></Field>
        <Field label="Odometer (km, optional)"><Input inputMode="numeric" value={f.odometerKm} onChange={(e) => setF({ ...f, odometerKm: e.target.value.replace(/\D/g, "").slice(0, 7) })} className="text-right tabular" /></Field>
        <Field label="Next service due (optional)"><Input type="date" min={today(1)} value={f.nextServiceDue} onChange={set("nextServiceDue")} /></Field>
      </div>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ a truck's history */

/** A truck's breakdowns and service log, and recording a service, repair, tyres or inspection. */
export function TruckHistoryDialog({ truck, onClose, onOpenBreakdown }: { truck: Vehicle | null; onClose: () => void; onOpenBreakdown: (id: string) => void }) {
  const can = useCan();
  const history = useApi<TruckHistory>(truck ? `${OPS}/fleet/vehicles/${truck.id}/history` : null);
  const [adding, setAdding] = React.useState(false);
  const h = history.data;
  return (
    <>
      <Dialog open={!!truck && !adding} onOpenChange={(o) => !o && onClose()} title={truck ? `${truck.regNo} history` : "History"} className="max-w-3xl"
        description={truck?.serviceDue ? `Next service due ${date(truck.serviceDue)}` : undefined}
        footer={<><Button variant="ghost" onClick={onClose}>Close</Button>{can("FLEET_MANAGE") ? <Button variant="primary" onClick={() => setAdding(true)}><Plus />Record a service</Button> : null}</>}>
        {!h ? <p className="text-muted">{history.error?.message ?? "Loading…"}</p> : (
          <div className="grid gap-5">
            <section>
              <p className="mb-2 text-[12px] font-medium text-muted">Breakdowns</p>
              {h.breakdowns.length ? (
                <ul className="divide-y divide-border rounded-xl border border-border">
                  {h.breakdowns.map((b) => (
                    <li key={b.id}><button type="button" className="flex w-full items-center justify-between gap-3 px-4 py-2.5 text-left text-[13px] hover:bg-surface-2" onClick={() => { onClose(); onOpenBreakdown(b.id); }}>
                      <span><span className="font-mono font-medium text-ink">{b.breakdownNo}</span> · {date(b.occurredAt)} · {b.location}<span className="block text-[12px] text-faint">{b.description}</span></span>
                      <OpsBadge status={b.status} context="breakdown" />
                    </button></li>
                  ))}
                </ul>
              ) : <p className="text-[13px] text-muted">No breakdowns.</p>}
            </section>
            <section>
              <p className="mb-2 text-[12px] font-medium text-muted">Service log</p>
              {h.services.length ? (
                <ul className="divide-y divide-border rounded-xl border border-border">
                  {h.services.map((s) => (
                    <li key={s.id} className="flex flex-wrap items-start justify-between gap-3 px-4 py-2.5 text-[13px]">
                      <span><span className="font-medium text-ink">{SERVICE_KIND[s.kind]}</span> · {date(s.doneOn)}{s.workshop ? ` · ${s.workshop}` : ""}{s.odometerKm != null ? ` · ${s.odometerKm.toLocaleString()} km` : ""}
                        <span className="block text-[12px] text-faint">{s.description}</span></span>
                      <span className="text-right text-[12px]">{s.cost ? <span className="block tabular text-fg">{money(s.cost)}</span> : null}{s.nextDueOn ? <span className={cn("block", s.nextDueOn < today() ? "text-bad" : "text-muted")}>Next due {date(s.nextDueOn)}</span> : null}</span>
                    </li>
                  ))}
                </ul>
              ) : <p className="flex items-center gap-2 text-[13px] text-muted"><History className="size-4" />Nothing recorded yet.</p>}
            </section>
          </div>
        )}
      </Dialog>
      <ServiceDialog truck={adding ? truck : null} onClose={() => setAdding(false)} />
    </>
  );
}

function ServiceDialog({ truck, onClose }: { truck: Vehicle | null; onClose: () => void }) {
  const blank = { kind: "SERVICE" as ServiceKind, doneOn: today(), description: "", workshop: "", cost: "", odometerKm: "", nextDueOn: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => { if (truck) setF({ ...blank, doneOn: today() }); }, [truck]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(`${OPS}/fleet/vehicles/${truck?.id}/services`, {
    body: { kind: f.kind, doneOn: f.doneOn || null, description: f.description, workshop: f.workshop || null, cost: f.cost || null,
      odometerKm: f.odometerKm ? Number(f.odometerKm) : null, nextDueOn: f.nextDueOn || null },
  }), { success: "Recorded", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={!!truck} onOpenChange={(o) => !o && onClose()} title={truck ? `Record work on ${truck.regNo}` : "Record work"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={f.description.trim().length < 3 || !f.doneOn} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Kind"><NativeSelect value={f.kind} onChange={set("kind")}>{Object.entries(SERVICE_KIND).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
        <Field label="Done on"><Input type="date" max={today()} value={f.doneOn} onChange={set("doneOn")} /></Field>
        <Field label="What was done" className="sm:col-span-2"><Textarea rows={3} value={f.description} onChange={set("description")} maxLength={1000} placeholder="Oil and filters changed, brakes checked" /></Field>
        <Field label="Workshop (optional)"><Input value={f.workshop} onChange={set("workshop")} maxLength={120} /></Field>
        <Field label="Cost (GHS, optional)"><Input inputMode="decimal" value={f.cost} onChange={(e) => setF({ ...f, cost: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Odometer (km, optional)"><Input inputMode="numeric" value={f.odometerKm} onChange={(e) => setF({ ...f, odometerKm: e.target.value.replace(/\D/g, "").slice(0, 7) })} className="text-right tabular" /></Field>
        <Field label="Next service due (optional)"><Input type="date" min={f.doneOn || today()} value={f.nextDueOn} onChange={set("nextDueOn")} /></Field>
      </div>
    </Dialog>
  );
}
