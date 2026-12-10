"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, money, NativeSelect, Sheet, Textarea, toNumber } from "@pms/ui";
import { Camera } from "lucide-react";
import * as React from "react";
import { Figures } from "@/components/operations/bits";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { FUEL_STATUS, type Fill, type Fuel, shrinkPhoto } from "@/lib/fleet";
import { useCan, useMe } from "@/lib/me";
import { decimalInput, OPS, type Vehicle } from "@/lib/operations";

const invalidate = ["/api/v1/operations", "/api/v1/driver"];

export function FuelBadge({ status }: { status: Fuel["status"] }) {
  return <Badge tone={FUEL_STATUS[status][1]}>{FUEL_STATUS[status][0]}</Badge>;
}

function litres(v: string | number | null | undefined) {
  return v === null || v === undefined || v === "" ? "—" : `${toNumber(v).toLocaleString("en-GH", { maximumFractionDigits: 1 })} L`;
}

function odometer(v: number | null | undefined) {
  return v === null || v === undefined ? "—" : `${v.toLocaleString("en-GH")} km`;
}

/**
 * Fuel asked for a truck. From the office ({@code endpoint} OPS/fleet/fuel) for any truck; from the driver's phone
 * ({@code endpoint} /api/v1/driver/fuel) for the trucks they drive, with a photo of the odometer ({@code photoRequired}).
 */
export function FuelRequestDialog({ open, onClose, trucks, endpoint, preset, photoRequired }: {
  open: boolean; onClose: () => void; endpoint: string; preset?: { vehicleId?: string; appointmentId?: string }; photoRequired?: boolean;
  trucks: { id: string; label: string; odometerKm: number | null; tankLitres: string | null }[];
}) {
  const blank = { vehicleId: "", litres: "", odometerKm: "", reason: "", station: "" };
  const [f, setF] = React.useState(blank);
  const [photo, setPhoto] = React.useState<string | null>(null);
  const [photoError, setPhotoError] = React.useState<string | null>(null);
  React.useEffect(() => {
    if (!open) return;
    const truck = trucks.find((t) => t.id === preset?.vehicleId) ?? (trucks.length === 1 ? trucks[0] : undefined);
    setF({ ...blank, vehicleId: truck?.id ?? "", odometerKm: truck?.odometerKm ? String(truck.odometerKm) : "" });
    setPhoto(null);
    setPhotoError(null);
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const truck = trucks.find((t) => t.id === f.vehicleId);
  const ask = useAction(() => api<Fuel>(endpoint, {
    body: { vehicleId: f.vehicleId, appointmentId: preset?.appointmentId ?? null, litres: f.litres, odometerKm: f.odometerKm ? Number(f.odometerKm) : null,
      reason: f.reason, station: f.station || null, odometerPhoto: photo },
  }), { success: (r) => `${r.requestNo} sent for approval`, invalidate, onSuccess: onClose });
  const ok = !!f.vehicleId && toNumber(f.litres) > 0 && !!f.odometerKm && f.reason.trim().length >= 3 && (!photoRequired || !!photo);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Ask for fuel" description="Someone else approves it; then it is issued at the pump."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={ask.isPending} onClick={() => ask.mutate(undefined)}>Ask for fuel</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Truck" className="sm:col-span-2">
          <NativeSelect value={f.vehicleId} onChange={(e) => { const t = trucks.find((x) => x.id === e.target.value); setF({ ...f, vehicleId: e.target.value, odometerKm: t?.odometerKm ? String(t.odometerKm) : f.odometerKm }); }}>
            <option value="">Choose…</option>{trucks.map((t) => <option key={t.id} value={t.id}>{t.label}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Litres" hint={truck?.tankLitres ? `The tank holds ${toNumber(truck.tankLitres)} L` : undefined}>
          <Input inputMode="decimal" value={f.litres} onChange={(e) => setF({ ...f, litres: decimalInput(e.target.value) })} className="text-right tabular" />
        </Field>
        <Field label="Odometer now (km)" hint={truck?.odometerKm ? `Last reading ${odometer(truck.odometerKm)}` : undefined}>
          <Input inputMode="numeric" value={f.odometerKm} onChange={(e) => setF({ ...f, odometerKm: e.target.value.replace(/\D/g, "") })} className="text-right tabular" />
        </Field>
        <Field label="What it is for" className="sm:col-span-2"><Input value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} maxLength={500} placeholder="Three port runs today" /></Field>
        <Field label="Fuel station (optional)" className="sm:col-span-2"><Input value={f.station} onChange={(e) => setF({ ...f, station: e.target.value })} maxLength={120} /></Field>
        <Field label={photoRequired ? "Photo of the odometer" : "Photo of the odometer (optional)"} className="sm:col-span-2"
          hint={photoError ?? "The reading must be clear: the approver checks it against the kilometres entered."}>
          <label className="flex h-10 cursor-pointer items-center justify-center gap-2 rounded-lg border border-dashed border-border text-[13.5px] text-muted hover:bg-surface-2">
            <Camera className="size-4" />{photo ? "Photo taken: take another" : "Take a photo of the odometer"}
            <input type="file" accept="image/*" capture="environment" className="sr-only" aria-label="Photo of the odometer" onChange={async (e) => {
              const file = e.target.files?.[0];
              if (!file) return;
              try { setPhoto(await shrinkPhoto(file)); setPhotoError(null); } catch (err) { setPhotoError(err instanceof Error ? err.message : "That photo can't be used."); }
            }} />
          </label>
        </Field>
        {/* eslint-disable-next-line @next/next/no-img-element */}
        {photo ? <img src={photo} alt="The odometer" className="max-h-44 rounded-lg border border-border object-contain sm:col-span-2" /> : null}
      </div>
    </Dialog>
  );
}

/** A fuel request with what can be done with it now: approve or decline (not one's own), issue at the pump, withdraw. */
export function FuelSheet({ request, onClose, cancelEndpoint }: { request: Fuel | null; onClose: () => void; cancelEndpoint?: (id: string) => string }) {
  const can = useCan();
  const me = useMe();
  // Always the request as it stands now: a decision taken here or elsewhere shows at once.
  const fresh = useApi<Fuel>(request ? `${OPS}/fleet/fuel/${request.id}` : null);
  const r = request ? (fresh.data?.id === request.id ? fresh.data : request) : null;
  const [mode, setMode] = React.useState<null | "approve" | "decline" | "issue" | "cancel">(null);
  const own = r?.requestedBy === me.id;
  return (
    <Sheet open={!!r} onOpenChange={(o) => !o && onClose()} title={r ? <span className="font-mono">{r.requestNo}</span> : "Fuel"}
      subtitle={r ? `${r.vehicleReg} · ${litres(r.litres)} asked` : undefined} actions={r ? <FuelBadge status={r.status} /> : null}>
      {r ? (
        <div className="grid gap-5">
          <Facts cols={2} items={[
            ["Truck", `${r.vehicleReg} · ${r.fleetNo}`], ["Driver", r.driverName ?? "—"], ["Trip", r.apptNo ?? "—"], ["Fuel", r.fuelType === "DIESEL" ? "Diesel" : "Petrol"],
            ["Asked", `${litres(r.litres)} at ${odometer(r.odometerKm)}`], ["Asked by", `${r.requestedName}, ${dateTime(r.requestedAt)}`],
            ["For", r.reason], ["Station", r.station ?? "—"],
            ...(r.approvedLitres ? [["Approved", `${litres(r.approvedLitres)} by ${r.decidedName}`]] as [string, React.ReactNode][] : []),
            ...(r.status === "REJECTED" ? [["Not approved", `${r.decidedName}: ${r.decisionNote}`]] as [string, React.ReactNode][] : []),
            ...(r.issuedAt ? [["Issued", `${litres(r.issuedLitres)}${r.amount ? ` · ${money(r.amount)}` : ""}${r.pricePerLitre ? ` (${money(r.pricePerLitre)}/L)` : ""}`],
              ["Pump receipt", r.receiptNo ?? "—"], ["Issued by", `${r.issuedName}, ${dateTime(r.issuedAt)}`]] as [string, React.ReactNode][] : []),
            ...(r.cancelledAt ? [["Withdrawn", `${dateTime(r.cancelledAt)}: ${r.cancelReason}`]] as [string, React.ReactNode][] : []),
          ]} />
          {r.decisionNote && r.status !== "REJECTED" ? <p className="text-[13px] text-muted">Approver's note: {r.decisionNote}</p> : null}
          {r.odometerPhoto ? (
            <figure className="grid gap-1.5">
              <figcaption className="text-[12px] font-semibold uppercase tracking-[0.06em] text-faint">Odometer photo · {odometer(r.odometerKm)} entered</figcaption>
              <a href={`/api/bff${OPS}/fleet/fuel/${r.id}/odometer-photo`} target="_blank" rel="noopener" className="w-fit">
                {/* eslint-disable-next-line @next/next/no-img-element */}
                <img src={`/api/bff${OPS}/fleet/fuel/${r.id}/odometer-photo`} alt={`The odometer of ${r.vehicleReg}`}
                  className="max-h-56 rounded-lg border border-border object-contain" />
              </a>
            </figure>
          ) : <p className="text-[12.5px] text-faint">No photo of the odometer came with this request.</p>}
          <div className="flex flex-wrap gap-2 border-t border-border pt-4">
            {r.status === "PENDING" && can("FLEET_APPROVE") && !own ? <>
              <Button variant="primary" onClick={() => setMode("approve")}>Approve</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("decline")}>Decline</Button>
            </> : null}
            {r.status === "PENDING" && own ? <p className="text-[12.5px] text-muted">Someone else approves fuel you asked for.</p> : null}
            {r.status === "APPROVED" && can("FUEL_ISSUE") ? <Button variant="primary" onClick={() => setMode("issue")}>Record the fuel issued</Button> : null}
            {(r.status === "PENDING" || r.status === "APPROVED") && (own || can("FUEL_ISSUE") || !!cancelEndpoint)
              ? <Button variant="ghost" onClick={() => setMode("cancel")}>Withdraw</Button> : null}
          </div>
          <FuelDecision request={r} mode={mode} onClose={() => setMode(null)} cancelEndpoint={cancelEndpoint} />
        </div>
      ) : null}
    </Sheet>
  );
}

function FuelDecision({ request: r, mode, onClose, cancelEndpoint }: {
  request: Fuel; mode: null | "approve" | "decline" | "issue" | "cancel"; onClose: () => void; cancelEndpoint?: (id: string) => string;
}) {
  const [f, setF] = React.useState({ litres: "", note: "", price: "", amount: "", receipt: "", odometer: "", station: "" });
  React.useEffect(() => {
    if (!mode) return;
    setF({ litres: String(toNumber(mode === "issue" ? r.approvedLitres : r.litres)), note: "", price: "", amount: "", receipt: "", odometer: String(r.odometerKm), station: r.station ?? "" });
  }, [mode]); // eslint-disable-line react-hooks/exhaustive-deps
  const base = `${OPS}/fleet/fuel/${r.id}`;
  const act = useAction(() => mode === "approve" ? api(`${base}/approve`, { body: { approvedLitres: f.litres || null, note: f.note || null } })
    : mode === "decline" ? api(`${base}/reject`, { body: { note: f.note } })
    : mode === "issue" ? api(`${base}/issue`, { body: { litres: f.litres, pricePerLitre: f.price || null, amount: f.amount || null, receiptNo: f.receipt || null,
        odometerKm: f.odometer ? Number(f.odometer) : null, station: f.station || null, note: f.note || null } })
    : api(cancelEndpoint ? cancelEndpoint(r.id) : `${base}/cancel`, { body: { reason: f.note } }),
  { success: mode === "approve" ? "Fuel approved" : mode === "decline" ? "Fuel not approved" : mode === "issue" ? "Fuel issued" : "Request withdrawn", invalidate, onSuccess: onClose });
  const estimate = toNumber(f.price) > 0 && toNumber(f.litres) > 0 ? (toNumber(f.price) * toNumber(f.litres)).toFixed(2) : null;
  const ok = mode === "approve" ? toNumber(f.litres) > 0 : mode === "issue" ? toNumber(f.litres) > 0 : f.note.trim().length >= 3;
  const title = mode === "approve" ? `Approve ${r.requestNo}` : mode === "decline" ? `Decline ${r.requestNo}` : mode === "issue" ? `Fuel issued on ${r.requestNo}` : `Withdraw ${r.requestNo}`;
  return (
    <Dialog open={!!mode} onOpenChange={(o) => !o && onClose()} title={title}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant={mode === "decline" || mode === "cancel" ? "danger" : "primary"} disabled={!ok}
        loading={act.isPending} onClick={() => act.mutate(undefined)}>{mode === "approve" ? "Approve" : mode === "decline" ? "Decline" : mode === "issue" ? "Record" : "Withdraw"}</Button></>}>
      <div className="grid gap-4">
        <Figures rows={[["Truck", r.vehicleReg], ["Asked", litres(r.litres)], ...(r.approvedLitres ? [["Approved", litres(r.approvedLitres)]] as [string, string][] : []),
          ["Odometer when asked", odometer(r.odometerKm)]]} />
        {mode === "approve" || mode === "issue" ? (
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label={mode === "approve" ? "Litres approved" : "Litres put in"}><Input inputMode="decimal" value={f.litres} onChange={(e) => setF({ ...f, litres: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
            {mode === "issue" ? <>
              <Field label="Price per litre (GHS)"><Input inputMode="decimal" value={f.price} onChange={(e) => setF({ ...f, price: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
              <Field label="Amount (GHS)" hint={estimate ? `Litres × price: ${money(estimate)}` : "Or leave it to litres × price"}>
                <Input inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: decimalInput(e.target.value) })} className="text-right tabular" placeholder={estimate ?? ""} /></Field>
              <Field label="Pump receipt number"><Input value={f.receipt} onChange={(e) => setF({ ...f, receipt: e.target.value })} maxLength={60} /></Field>
              <Field label="Odometer at the pump (km)"><Input inputMode="numeric" value={f.odometer} onChange={(e) => setF({ ...f, odometer: e.target.value.replace(/\D/g, "") })} className="text-right tabular" /></Field>
              <Field label="Fuel station"><Input value={f.station} onChange={(e) => setF({ ...f, station: e.target.value })} maxLength={120} /></Field>
            </> : null}
          </div>
        ) : null}
        <Field label={mode === "decline" ? "Reason" : mode === "cancel" ? "Why it is withdrawn" : "Note (optional)"}>
          <Textarea rows={2} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} />
        </Field>
      </div>
    </Dialog>
  );
}

/** A truck's fills: litres, cost, kilometres since the last fill and per litre; far below its usual figure is flagged. */
export function FuelLogDialog({ truck, onClose }: { truck: Pick<Vehicle, "id" | "regNo"> | null; onClose: () => void }) {
  const fills = useApi<Fill[]>(truck ? `${OPS}/fleet/vehicles/${truck.id}/fuel` : null);
  return (
    <Dialog open={!!truck} onOpenChange={(o) => !o && onClose()} title={truck ? `${truck.regNo}: fuel log` : "Fuel log"} className="max-w-3xl"
      footer={<Button variant="ghost" onClick={onClose}>Close</Button>}>
      <MiniTable rows={fills.data} empty="No fuel issued to this truck yet." cols={[
        { h: "Issued", c: (f) => <div><p className="text-fg">{date(f.issuedAt)}</p><p className="font-mono text-[11.5px] text-faint">{f.requestNo}</p></div> },
        { h: "Litres", right: true, c: (f) => litres(f.litres) },
        { h: "Cost", right: true, c: (f) => f.amount ? money(f.amount) : "—" },
        { h: "Odometer", right: true, c: (f) => odometer(f.odometerKm) },
        { h: "km since", right: true, c: (f) => f.kmSince?.toLocaleString("en-GH") ?? "—" },
        { h: "km / L", right: true, c: (f) => f.kmPerLitre ? <span className={f.low ? "font-semibold text-bad" : ""}>{toNumber(f.kmPerLitre).toFixed(2)}{f.low ? " · low" : ""}</span> : "—" },
        { h: "Driver", c: (f) => f.driverName ?? "—" },
      ]} />
    </Dialog>
  );
}

export function truckOptions(vehicles: Vehicle[] | undefined) {
  return (vehicles ?? []).filter((v) => v.status !== "RETIRED").map((v) => ({ id: v.id, label: `${v.regNo} · ${v.fleetNo}`, odometerKm: v.odometerKm, tankLitres: v.tankLitres }));
}
