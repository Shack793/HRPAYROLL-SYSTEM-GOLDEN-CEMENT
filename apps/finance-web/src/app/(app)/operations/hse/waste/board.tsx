// Waste weighing board: trucks taking industrial and office waste off site, booked by logistics, weighed at the weighbridge, recorded and seen by HSE.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, Segmented, Sheet, Textarea } from "@pms/ui";
import { Download } from "lucide-react";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { Facts, MiniTable, today, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { HSE, label, type LoadView, plain, plural, WASTE_STATUS, WASTE_TYPE, wasteTotals } from "@/lib/hse";
import { useCan } from "@/lib/me";
import { decimalInput, decimalOk } from "@/lib/operations";
import { invalidate } from "../parts";

const WASTE = `${HSE}/waste-loads`;
const PLATE = /^[A-Z0-9][A-Z0-9 -]{1,19}$/;

export type WasteMode = "book" | "record";
type Truck = { id: string; regNo: string; fleetNo: string; status: string };

export function WasteActions({ onAdd }: { onAdd: (mode: WasteMode) => void }) {
  const can = useCan();
  return (
    <>
      {can("HSE_MANAGE") ? <Button variant={can("APPOINTMENTS_MANAGE") ? "ghost" : "primary"} onClick={() => onAdd("record")}>Record a load</Button> : null}
      {can("APPOINTMENTS_MANAGE") ? <Button variant="primary" onClick={() => onAdd("book")}>Book a truck</Button> : null}
    </>
  );
}

export function WasteBoard({ adding, onAdding }: { adding: WasteMode | null; onAdding: (mode: WasteMode | null) => void }) {
  const can = useCan();
  const [show, setShow] = React.useState<"OPEN" | "ALL">(can("WEIGHBRIDGE_RECORD") ? "OPEN" : "ALL");
  const [days, setDays] = React.useState("30");
  const [openId, setOpenId] = React.useState<string | null>(null);
  const [weigh, setWeigh] = React.useState<{ load: LoadView; step: "in" | "out" } | null>(null);
  const [cancelling, setCancelling] = React.useState<LoadView | null>(null);
  const from = today(-Number(days));
  const to = today(60);
  const q = useApi<LoadView[]>(WASTE, { from, to }, { keepPrevious: true });
  const all = q.data ?? [];
  const open = all.filter((l) => l.status === "BOOKED" || l.status === "WEIGHED_IN");
  const rows = show === "OPEN" ? open : all;
  const totals = wasteTotals(all);
  const opened = all.find((l) => l.id === openId) ?? null;
  return (
    <>
      <div className="mb-4 grid gap-3 sm:grid-cols-3">
        <Tile label="Industrial waste taken off site" value={`${plain(totals.INDUSTRIAL.kg)} kg`} sub={plural(totals.INDUSTRIAL.loads, "load")} />
        <Tile label="Office waste taken off site" value={`${plain(totals.OFFICE.kg)} kg`} sub={plural(totals.OFFICE.loads, "load")} />
        <Tile label="Trucks still to weigh" value={open.length} tone={open.length > 0 ? "warn" : undefined} sub="Booked or weighed in empty" />
      </div>
      <Toolbar>
        <Segmented value={show} onChange={setShow} options={[{ value: "OPEN", label: "To weigh", count: open.length }, { value: "ALL", label: "All loads" }]} />
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-48" aria-label="Period">
          <option value="30">Last 30 days</option><option value="90">Last 90 days</option><option value="365">Last 12 months</option>
        </NativeSelect>
        <Button variant="ghost" className="ml-auto" onClick={() => download(`${WASTE}/export`, { from, to })}><Download className="size-4" />Excel</Button>
      </Toolbar>
      <MiniTable rows={rows} pageSize={25} empty={q.isLoading ? "Loading…" : show === "OPEN" ? "No trucks waiting to be weighed." : "No waste loads in this period."} cols={[
        { h: "Load", sort: (l) => l.onDate, c: (l) => (
          <span className="whitespace-nowrap">
            <button type="button" className="text-left font-mono text-accent hover:underline" onClick={() => setOpenId(l.id)}>{l.loadNo}</button>
            <span className="block text-[11.5px] text-faint">{date(l.onDate)}</span>
          </span>
        ) },
        { h: "Waste", sort: (l) => l.wasteType, c: (l) => <span>{label(WASTE_TYPE, l.wasteType)}<span className="block max-w-[260px] truncate text-[11.5px] text-faint">{l.description}</span></span> },
        { h: "Truck", sort: (l) => l.vehicleReg, c: (l) => <span className="whitespace-nowrap">{l.vehicleReg}<span className="block text-[11.5px] text-faint">{l.contractor ?? "Golden Cement"}</span></span> },
        { h: "Taken to", sort: (l) => l.destination, c: (l) => l.destination },
        { h: "Status", sort: (l) => l.status, c: (l) => <Badge tone={WASTE_STATUS[l.status]?.[1] ?? "neutral"}>{WASTE_STATUS[l.status]?.[0] ?? l.status}</Badge> },
        { h: "Net", right: true, sort: (l) => (l.netKg === null ? null : Number(l.netKg)), c: (l) => (l.netKg === null ? "—" : `${plain(l.netKg)} kg`) },
        { h: "", c: (l) => <RowAction load={l} onWeigh={(step) => setWeigh({ load: l, step })} onCancel={() => setCancelling(l)} /> },
      ]} />
      <LoadDialog mode={adding} onClose={() => onAdding(null)} />
      <WeighDialog target={weigh} onClose={() => setWeigh(null)} />
      <CancelDialog load={cancelling} onClose={() => setCancelling(null)} />
      <LoadSheet load={opened} onClose={() => setOpenId(null)} />
    </>
  );
}

function RowAction({ load, onWeigh, onCancel }: { load: LoadView; onWeigh: (step: "in" | "out") => void; onCancel: () => void }) {
  const can = useCan();
  if (load.status === "BOOKED" && can("WEIGHBRIDGE_RECORD")) return <Button size="sm" variant="primary" onClick={() => onWeigh("in")}>Weigh in</Button>;
  if (load.status === "WEIGHED_IN" && can("WEIGHBRIDGE_RECORD")) return <Button size="sm" variant="primary" onClick={() => onWeigh("out")}>Weigh out</Button>;
  if (load.status === "BOOKED" && can("APPOINTMENTS_MANAGE")) return <Button size="sm" variant="ghost" onClick={onCancel}>Cancel</Button>;
  return null;
}

const BLANK = { wasteType: "INDUSTRIAL", description: "", onDate: "", truckOwner: "CONTRACTOR", vehicleId: "", vehicleReg: "", contractor: "", driverName: "", destination: "", netKg: "", note: "" };

function LoadDialog({ mode, onClose }: { mode: WasteMode | null; onClose: () => void }) {
  const [f, setF] = React.useState(BLANK);
  const record = mode === "record";
  React.useEffect(() => { if (mode) setF({ ...BLANK, onDate: today() }); }, [mode]);
  const trucks = useApi<Truck[]>(mode && f.truckOwner === "COMPANY" ? `${WASTE}/trucks` : null);
  const company = f.truckOwner === "COMPANY";
  const plate = f.vehicleReg.trim().toUpperCase().replace(/\s+/g, " ");
  const min = record ? today(-90) : today();
  const max = record ? today() : today(60);
  const dateOk = !!f.onDate && f.onDate >= min && f.onDate <= max;
  const truckOk = company ? !!f.vehicleId : f.contractor.trim().length >= 2 && PLATE.test(plate);
  const netOk = !record || decimalOk(f.netKg, 0.1, 80_000, 1);
  const ok = f.description.trim().length >= 2 && dateOk && truckOk && f.destination.trim().length >= 2 && netOk;
  const save = useAction(() => api(record ? `${WASTE}/recorded` : WASTE, { body: {
    wasteType: f.wasteType, description: f.description.trim(), onDate: f.onDate, truckOwner: f.truckOwner,
    vehicleId: company ? f.vehicleId : undefined, vehicleReg: company ? undefined : plate, contractor: company ? undefined : f.contractor.trim(),
    driverName: f.driverName.trim() || undefined, destination: f.destination.trim(), netKg: record ? f.netKg : undefined, note: f.note.trim() || undefined,
  } }), { success: record ? "Load recorded" : "Truck booked", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!mode} onOpenChange={(o) => !o && onClose()} title={record ? "Record a waste load" : "Book a truck for waste"}
      description={record ? "For a load weighed somewhere else, with the weight on its ticket." : "The weighbridge weighs it in empty and out loaded."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{record ? "Record" : "Book"}</Button></>}>
      <div className="grid gap-4">
        <Field label="Waste"><Segmented className="justify-self-start" value={f.wasteType} onChange={(v) => setF({ ...f, wasteType: v })} options={[{ value: "INDUSTRIAL", label: "Industrial" }, { value: "OFFICE", label: "Office" }]} /></Field>
        <Field label="What is going out"><Input value={f.description} maxLength={300} placeholder="Spent refractory bricks, kiln dust bags…" onChange={(e) => setF({ ...f, description: e.target.value })} /></Field>
        <Field label={record ? "Date it went out" : "Date"} error={f.onDate && !dateOk ? (record ? "In the last 90 days." : "Today or in the next 60 days.") : undefined}>
          <Input type="date" value={f.onDate} min={min} max={max} onChange={(e) => setF({ ...f, onDate: e.target.value })} />
        </Field>
        <Field label="Truck"><Segmented className="justify-self-start" value={f.truckOwner} onChange={(v) => setF({ ...f, truckOwner: v, vehicleId: "" })} options={[{ value: "CONTRACTOR", label: "Waste contractor's" }, { value: "COMPANY", label: "Company truck" }]} /></Field>
        {company ? (
          <Field label="Company truck" hint={record ? undefined : "Only trucks available now can be booked."}>
            <NativeSelect value={f.vehicleId} onChange={(e) => setF({ ...f, vehicleId: e.target.value })}>
              <option value="">{trucks.isLoading ? "Loading…" : "Choose…"}</option>
              {(trucks.data ?? []).map((t) => <option key={t.id} value={t.id} disabled={!record && t.status !== "AVAILABLE"}>{t.regNo} · {t.fleetNo}{t.status === "AVAILABLE" ? "" : ` (${t.status.toLowerCase().replace("_", " ")})`}</option>)}
            </NativeSelect>
          </Field>
        ) : (
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Waste contractor"><Input value={f.contractor} maxLength={160} onChange={(e) => setF({ ...f, contractor: e.target.value })} /></Field>
            <Field label="Number plate" error={f.vehicleReg && !PLATE.test(plate) ? "Letters, digits, spaces and dashes." : undefined}>
              <Input value={f.vehicleReg} maxLength={20} className="uppercase" onChange={(e) => setF({ ...f, vehicleReg: e.target.value })} />
            </Field>
          </div>
        )}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Driver (optional)"><Input value={f.driverName} maxLength={120} onChange={(e) => setF({ ...f, driverName: e.target.value })} /></Field>
          <Field label="Taken to"><Input value={f.destination} maxLength={160} placeholder="Landfill, recycler…" onChange={(e) => setF({ ...f, destination: e.target.value })} /></Field>
        </div>
        {record ? (
          <Field label="Net weight (kg)" error={f.netKg && !netOk ? "Above 0 and up to 80,000, with up to 1 decimal." : undefined}>
            <Input inputMode="decimal" value={f.netKg} className="text-right tabular" onChange={(e) => setF({ ...f, netKg: decimalInput(e.target.value) })} />
          </Field>
        ) : null}
        <Field label="Note (optional)"><Textarea rows={2} value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function WeighDialog({ target, onClose }: { target: { load: LoadView; step: "in" | "out" } | null; onClose: () => void }) {
  const [kg, setKg] = React.useState("");
  React.useEffect(() => { if (target) setKg(""); }, [target]);
  const out = target?.step === "out";
  const tare = Number(target?.load.tareKg ?? 0);
  const valueOk = decimalOk(kg, 100, 80_000, 1) && (!out || Number(kg) > tare);
  const save = useAction(() => api(`${WASTE}/${target!.load.id}/${out ? "weigh-out" : "weigh-in"}`, { body: { kg } }),
    { success: out ? "Weighed out" : "Weighed in", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!target} onOpenChange={(o) => !o && onClose()} title={out ? "Weigh out loaded" : "Weigh in empty"}
      description={target ? `${target.load.loadNo} · ${target.load.vehicleReg} · ${label(WASTE_TYPE, target.load.wasteType)} waste` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!valueOk} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save weight</Button></>}>
      <div className="grid gap-4">
        {out ? <Facts cols={2} items={[["Empty weight", `${plain(target?.load.tareKg)} kg`], ["Net", valueOk ? `${plain(Number(kg) - tare)} kg` : "—"]]} /> : null}
        <Field label={out ? "Loaded weight (kg)" : "Empty weight (kg)"}
          error={kg && !valueOk ? (out && decimalOk(kg, 100, 80_000, 1) ? "More than the empty weight." : "From 100 to 80,000, with up to 1 decimal.") : undefined}>
          <Input inputMode="decimal" autoFocus value={kg} className="text-right tabular" onChange={(e) => setKg(decimalInput(e.target.value))} />
        </Field>
      </div>
    </Dialog>
  );
}

function CancelDialog({ load, onClose }: { load: LoadView | null; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (load) setReason(""); }, [load]);
  const save = useAction(() => api(`${WASTE}/${load!.id}/cancel`, { body: { reason: reason.trim() } }), { success: "Booking cancelled", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!load} onOpenChange={(o) => !o && onClose()} title="Cancel the booking" description={load ? `${load.loadNo} · ${load.vehicleReg}` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!reason.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Cancel booking</Button></>}>
      <Field label="Why"><Textarea rows={2} value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></Field>
    </Dialog>
  );
}

function LoadSheet({ load, onClose }: { load: LoadView | null; onClose: () => void }) {
  return (
    <Sheet open={!!load} onOpenChange={(o) => !o && onClose()} title={load ? `${label(WASTE_TYPE, load.wasteType)} waste` : "Waste load"}
      subtitle={load ? `${load.loadNo}, ${date(load.onDate)}` : undefined}>
      {load ? (
        <div className="grid gap-6">
          <Facts cols={2} items={[
            ["What", load.description], ["Status", <Badge tone={WASTE_STATUS[load.status]?.[1] ?? "neutral"}>{WASTE_STATUS[load.status]?.[0] ?? load.status}</Badge>],
            ["Truck", load.vehicleReg], ["Truck of", load.contractor ?? "Golden Cement"], ["Driver", load.driverName ?? "—"], ["Taken to", load.destination],
            ["Empty weight", load.tareKg === null ? "—" : `${plain(load.tareKg)} kg`], ["Loaded weight", load.grossKg === null ? "—" : `${plain(load.grossKg)} kg`],
            ["Net weight", load.netKg === null ? "—" : `${plain(load.netKg)} kg`], ["Booked by", `${load.bookedName}, ${dateTime(load.bookedAt)}`],
            ...(load.weighedInAt ? [["Weighed in", `${load.weighedInName}, ${dateTime(load.weighedInAt)}`] as [string, string]] : []),
            ...(load.weighedOutAt ? [["Weighed out", `${load.weighedOutName}, ${dateTime(load.weighedOutAt)}`] as [string, string]] : []),
          ]} />
          {load.note ? <p className="whitespace-pre-line text-[13.5px] text-muted">{load.note}</p> : null}
          {load.cancelReason ? <p className="text-[13.5px] text-muted">Cancelled: {load.cancelReason}</p> : null}
        </div>
      ) : null}
    </Sheet>
  );
}
