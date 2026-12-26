"use client";

import { Badge, Button, Card, cn, type ColumnDef, DataTable, Dialog, EmptyState, Field, Input, NativeSelect, Segmented, Skeleton, time, dateTime } from "@pms/ui";
import { Check, CircleCheck, Clock, DoorOpen, FileText, LogOut, Package, Plus, ScanLine, Search, ShieldAlert, Truck, UserRound, Wrench } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import Link from "next/link";
import { DELIVERY_API, DELIVERY_STATUS, arrivalAllowed, gateCount, type SupplierDelivery } from "@/lib/supplier-deliveries";
import { Figures, OpsBadge } from "@/components/operations/bits";
import { exitState, GateSheet, LONG_STAY, onSiteFor, Plate } from "@/components/operations/gate-sheet";
import { SlipSearch } from "@/components/operations/slip-search";
import { OutcomeBadge } from "@/components/operations/ticket-sheet";
import { OperationsHero, OperationsMetric, OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import { MessageMenu } from "@/components/chat/drawer";
import { slipChats } from "@/lib/chat";
import {
  BRIDGE, GATE_PURPOSE, type GatePass, type GateSlipCheck, type GateVehicleCheck, type GateExitCheck, kg, OPERATION, OPS, type Outcome, qty, type UnrecordedTruck,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** The gate: cement trucks in on their loading slip and out with their invoice; every other vehicle in and out. */
export default function Gate() {
  const can = useCan();
  const record = can("GATE_RECORD");
  const [view, setView] = useQueryState("view", parseAsString.withDefault("ON_SITE"));
  const [arrival] = useQueryState("arrival");
  const [search, setSearch] = React.useState("");
  const [focus, setFocus] = React.useState("ALL");
  const [selected, setSelected] = React.useState<GatePass | null>(null);
  const [dayDate, setDayDate] = React.useState(today());
  const [other, setOther] = React.useState(false);
  const [leaving, setLeaving] = React.useState<GatePass | null>(null);
  // A truck weighed in before the gate recorded it: its plate goes into Arrival clearance, or a delivery into Other vehicle in.
  const [prefill, setPrefill] = React.useState<{ ref: string; n: number } | null>(null);
  React.useEffect(() => { if (arrival) setPrefill({ ref: arrival, n: Date.now() }); }, [arrival]);
  const [otherFor, setOtherFor] = React.useState<UnrecordedTruck | null>(null);
  const unrecorded = useApi<UnrecordedTruck[]>(record ? `${OPS}/gate/unrecorded` : null, undefined, { refetchInterval: 15_000 });
  const onSite = useApi<GatePass[]>(`${OPS}/gate/on-site`, undefined, { refetchInterval: 10_000 });
  const day = useApi<GatePass[]>(`${OPS}/gate/passes`, { date: dayDate }, { refetchInterval: 10_000 });
  const sourceRows = view === "ON_SITE" ? onSite.data : day.data;
  const rows = sourceRows?.filter(p => {
    const found = [p.vehicleReg,p.party,p.driverName,p.passNo,p.slipNo,p.orderNo,p.ticketNo,p.exitRef].some(v => v?.toLowerCase().includes(search.trim().toLowerCase()));
    const matches = focus === "ALL" || (focus === "READY" && exitState(p).ready) || (focus === "DELAYED" && p.status === "ON_SITE" && p.minutesOnSite > LONG_STAY)
      || (focus === "HELD" && (p.slipStatus === "HELD" || p.ticketStatus === "SALES_HOLD" || p.ticketStatus === "UNMATCHED")) || (focus === "CEMENT" && p.purpose === "CEMENT_DISPATCH");
    return found && matches;
  });
  const inspected = selected ? [...(onSite.data ?? []), ...(day.data ?? [])].find(p => p.id === selected.id) ?? selected : null;
  const here = onSite.data ?? [];
  const cement = here.filter((p) => p.purpose === "CEMENT_DISPATCH").length;
  const ready = here.filter((p) => exitState(p).ready).length;
  const arrivals = (day.data ?? []).filter(p => p.enteredAt.slice(0, 10) === dayDate).length;
  // Suppliers seen at the gate today, offered as the guard types one in.
  const suppliers = React.useMemo(() => [...new Set([...here, ...(day.data ?? [])].filter((p) => p.purpose === "SUPPLIER_DELIVERY" && p.party).map((p) => p.party!))].sort(), [here, day.data]);

  const cols = React.useMemo<ColumnDef<GatePass, unknown>[]>(() => [
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: p } }) => (
      <div><p className="font-mono text-[13px] font-semibold text-ink">{p.vehicleReg}</p><p className="text-[11.5px] text-faint">{p.driverName ?? "Driver not recorded"}</p></div>
    ) },
    { accessorKey: "purpose", header: "Here for", cell: ({ row: { original: p } }) => (
      <div><p className="text-fg">{p.purpose === "CEMENT_DISPATCH" ? p.party : p.party ?? GATE_PURPOSE[p.purpose]}</p>
        <p className="text-[11.5px] text-faint">{p.purpose === "CEMENT_DISPATCH" ? p.brokeDownAt ? `Slip ${p.slipNo} back with the distributor` : `Slip ${p.slipNo} · ${p.orderNo}` : p.note ?? GATE_PURPOSE[p.purpose]}</p></div>
    ) },
    { accessorKey: "ticketNo", header: "Weighbridge", cell: ({ row: { original: p } }) => (
      <div className="flex flex-col items-start gap-1">
        {p.brokeDownAt ? <Badge tone="bad">Broke down</Badge> : p.purpose === "CEMENT_DISPATCH" && p.slipStatus ? <OpsBadge status={p.slipStatus} context="slip" /> : p.ticketStatus ? (p.ticketStatus === "ONE_WEIGHT" ? p.purpose === "SUPPLIER_DELIVERY" && p.grossKg && !p.tareKg
          ? p.offloadedAt ? <Badge tone="good">Offloaded: weigh empty</Badge> : <Badge tone="warn">At the warehouse</Badge>
          : <Badge tone="warn">Weighed once</Badge> : <OutcomeBadge t={{ outcome: p.ticketStatus as Outcome, voidedAt: null }} />) : <span className="text-[12px] text-faint">Not weighed</span>}
        {p.ticketNo ? <span className="font-mono text-[11.5px] text-faint">{p.ticketNo}</span> : null}
        {p.netKg ? <span className="text-[11.5px] text-muted">net <span className="font-semibold tabular text-ink">{kg(p.netKg)}</span></span>
          : p.tareKg || p.grossKg ? <span className="text-[11.5px] text-muted">{p.tareKg ? "empty" : "loaded"} <span className="font-semibold tabular text-ink">{kg(p.tareKg ?? p.grossKg)}</span></span> : null}
        {p.tareNote ? <Badge tone="warn" dot={false}>Tare off</Badge> : null}
      </div>
    ) },
    { accessorKey: "enteredAt", header: "In", cell: ({ row: { original: p } }) => (
      <div><p className="tabular text-fg">{view === "ON_SITE" ? time(p.enteredAt) : dateTime(p.enteredAt)}</p><p className="text-[11.5px] text-faint">{p.passNo}</p></div>
    ) },
    { accessorKey: "minutesOnSite", header: view === "ON_SITE" ? "On site" : "Out", cell: ({ row: { original: p } }) => p.status === "LEFT"
      ? <div><p className="tabular text-fg">{p.exitedAt ? time(p.exitedAt) : "—"}</p><p className="text-[11.5px] text-faint">{p.exitRef ?? "No document"}</p></div>
      : <span className={`tabular ${p.minutesOnSite > LONG_STAY ? "font-medium text-warn" : "text-fg"}`}>{onSiteFor(p.minutesOnSite)}</span> },
    { id: "action", header: "", meta: { align: "right" }, cell: ({ row: { original: p } }) => {
      if (p.status === "LEFT") return <OpsBadge status="LEFT" />;
      const s = exitState(p);
      return record && s.ready
        ? <Button size="sm" variant={p.purpose === "CEMENT_DISPATCH" ? "primary" : "secondary"} onClick={(e) => { e.stopPropagation(); setLeaving(p); }}><LogOut />Let out</Button>
        : <span className="text-[12px] text-faint">{s.why}</span>;
    } },
  ], [record, view]);

  return (
    <div className="ops-workspace">
      <OperationsHero title="Gate">
        {record ? <><Button variant="primary" onClick={() => document.getElementById("slip-scan")?.focus()}><Truck />Check a truck</Button>
          <Button onClick={() => setOther(true)}><Plus />Other vehicle in</Button></> : null}
      </OperationsHero>
      <OperationsNav />
      <div className="ops-metrics">
        <OperationsMetric label="On site now" value={onSite.data ? here.length : "—"} onClick={() => { setView(null); setFocus("ALL"); }} />
        <OperationsMetric label="Ready for exit" value={onSite.data ? ready : "—"} tone="good" onClick={() => { setView(null); setFocus("READY"); }} />
        <OperationsMetric label="Arrivals" value={day.data ? arrivals : "—"} onClick={() => { setView("TODAY"); setFocus("ALL"); }} />
        <OperationsMetric label="Long stays" value={onSite.data ? here.filter(p => p.minutesOnSite > LONG_STAY).length : "—"} tone={here.some(p => p.minutesOnSite > LONG_STAY) ? "warn" : "default"} onClick={() => { setView(null); setFocus("DELAYED"); }} />
      </div>
      {onSite.error ? <OperationsError message={onSite.error.message} retry={() => onSite.refetch()} /> : null}
      <Link href="/procurement/delivery-appointments" className="mb-4 inline-flex text-sm font-medium text-accent">Expected supplier deliveries →</Link>
      {record ? <ArrivalClearance onLetOut={setLeaving} prefill={prefill} /> : null}
      {record && unrecorded.data?.length ? <Unrecorded trucks={unrecorded.data} onRecord={(t) => {
        if (t.slip_no) { setPrefill({ ref: t.vehicle_reg, n: Date.now() }); document.getElementById("slip-scan")?.scrollIntoView({ behavior: "smooth", block: "center" }); }
        else { setOtherFor(t); setOther(true); }
      }} /> : null}
      <section className="ops-panel" id="vehicle-control">
      <div className="ops-section-heading mb-5"><div><h2>Vehicle control</h2></div>
        <RefreshStatus updatedAt={onSite.dataUpdatedAt} refreshing={onSite.isFetching || day.isFetching} onRefresh={() => { onSite.refetch(); day.refetch(); }} />
      </div>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={view} onChange={(v) => { setView(v === "ON_SITE" ? null : v); setFocus("ALL"); }}
          options={[{ value: "ON_SITE", label: "On site now", count: here.length }, { value: "TODAY", label: "Gate history", count: day.data?.length }]} />
        <div className="flex w-full flex-wrap gap-2 sm:w-auto"><div className="relative min-w-0 flex-1"><Search className="pointer-events-none absolute left-3 top-3 size-4 text-faint" /><Input value={search} onChange={e => setSearch(e.target.value)} placeholder="Truck, driver, slip or customer" aria-label="Search gate vehicles" className="pl-9 sm:w-64" /></div>
          {view !== "ON_SITE" ? <Input type="date" value={dayDate} max={today()} onChange={e => setDayDate(e.target.value || today())} aria-label="Gate history date" className="w-40" /> : null}</div>
      </div>
      <div className="ops-filter-chips mb-5">{[["ALL","All vehicles"],["READY","Ready for exit"],["CEMENT","Cement"],["HELD","Held"],["DELAYED","Long stays"]].map(([value,label]) => <button key={value} aria-pressed={focus === value} onClick={() => setFocus(value)}>{label}</button>)}</div>
      {day.error && view !== "ON_SITE" ? <OperationsError message={day.error.message} retry={() => day.refetch()} /> : null}
      <Card>
        <DataTable columns={cols} data={rows} loading={view === "ON_SITE" ? onSite.isLoading : day.isLoading} getRowId={(p) => p.id} onRowClick={setSelected}
          empty={<EmptyState icon={<DoorOpen />} title={search || focus !== "ALL" ? "No vehicles match this view" : view === "ON_SITE" ? "The gate is clear" : "No gate movements on this date"} />} />
      </Card>
      </section>
      <GateSheet pass={inspected} siblings={rows ?? []} record={record} onClose={() => setSelected(null)} onNavigate={setSelected} onExit={p => { setSelected(null); setLeaving(p); }} />
      <OtherEntry open={other} late={otherFor} onSite={here} suppliers={suppliers} onClose={() => { setOther(false); setOtherFor(null); }} />
      <LetOut pass={leaving} onClose={() => setLeaving(null)} />
    </div>
  );
}

/** Trucks the weighbridge weighed coming in that the gate has no record of: the gate records each one's entry late. */
function Unrecorded({ trucks, onRecord }: { trucks: UnrecordedTruck[]; onRecord: (t: UnrecordedTruck) => void }) {
  return (
    <Card role="region" className="overflow-hidden border-warn/40" aria-label="Weighed in with no gate record">
      <div className="flex flex-wrap items-center gap-2 border-b border-warn/25 bg-warn-soft px-5 py-3 text-warn">
        <Clock className="size-4" />
        <p className="text-[13.5px] font-semibold">Weighed in with no gate record · {trucks.length}</p>
        <p className="text-[12.5px] opacity-90">Check each truck is on site, then record its entry.</p>
      </div>
      <ul className="divide-y divide-border">
        {trucks.map((t) => (
          <li key={t.id} className="flex flex-wrap items-center gap-x-4 gap-y-1 px-5 py-3 text-[13px]">
            <span className="font-mono text-[14px] font-semibold text-ink">{t.vehicle_reg}</span>
            <span className="min-w-0 text-muted">{t.party ?? OPERATION[t.operation]}{t.slip_no ? <span className="font-mono text-faint"> · {t.slip_no}</span> : null}</span>
            <span className="text-[12px] text-faint">weighed {time(t.weighed_at)}{t.bridge ? ` at the ${BRIDGE[t.bridge].toLowerCase()}` : ""} · {t.ticket_no}</span>
            <Button size="sm" className="ml-auto" onClick={() => onRecord(t)}><DoorOpen />Record entry</Button>
          </li>
        ))}
      </ul>
    </Card>
  );
}

/** When a truck left: the time if it was today, else the day and time. */
function leftAt(at: string | null) {
  if (!at) return "earlier";
  return new Date(at).toDateString() === new Date().toDateString() ? `at ${time(at)}` : dateTime(at);
}

/**
 * Arrival clearance by vehicle number: the guard types the plate (spaces and dashes don't matter) or picks the truck from the list,
 * and sees the slip it is here for and whether it may come in. A truck back on a new slip comes in on that one: its last slip is used
 * and never offered again. A truck with more than one open slip comes in on the first, unless the driver hands over another.
 */
function ArrivalClearance({ onLetOut, prefill }: { onLetOut: (p: GatePass) => void; prefill: { ref: string; n: number } | null }) {
  const me = useMe();
  const [reg, setReg] = React.useState("");
  const [checked, setChecked] = React.useState("");
  // The slip the driver hands over, when the truck has more than one open: picked from its other slips, for that truck only.
  const [handed, setHanded] = React.useState<{ reg: string; slipNo: string } | null>(null);
  const [listOpen, setListOpen] = React.useState(false);
  const input = React.useRef<HTMLInputElement>(null);
  React.useEffect(() => {
    if (!prefill) return;
    setReg(prefill.ref); setChecked(prefill.ref);
    input.current?.focus({ preventScroll: true });
  }, [prefill]);
  React.useEffect(() => {
    // A truck picked from the list or sent with Enter is checked at once; typing waits for a pause. A short entry kept by Enter stays checked.
    const t = setTimeout(() => setChecked((c) => {
      const r = reg.trim();
      return r.replace(/[\s-]/g, "").length >= 6 || r === c ? r : "";
    }), 300);
    return () => clearTimeout(t);
  }, [reg]);
  const slipNo = handed && handed.reg === checked ? handed.slipNo : null;
  const check = useApi<GateVehicleCheck>(checked ? `${OPS}/gate/vehicle` : null, { reg: checked, slip: slipNo }, { refetchInterval: 10_000 });
  const admit = useAction((r: string) => api<GatePass>(`${OPS}/gate/cement`, { body: { ref: r } }), {
    success: (p) => `${p.vehicleReg} is in (${p.passNo})`, invalidate,
    onSuccess: () => { setReg(""); setChecked(""); setHanded(null); requestAnimationFrame(() => input.current?.focus()); },
  });
  const [counted, setCounted] = React.useState("");
  React.useEffect(() => setCounted(""), [checked]);
  const supplierAdmit = useAction((a: SupplierDelivery) => api<GatePass>(`${OPS}/gate/other`, { body: {
    purpose: "SUPPLIER_DELIVERY", vehicleReg: a.vehicleReg, party: a.supplierName, driverName: a.driverName, deliveryAppointmentId: a.id,
    countedQuantity: gateCount(a, counted).value,
  } }), { success: p => `${p.vehicleReg} admitted on its supplier appointment`, invalidate, onSuccess: () => { setReg(""); setChecked(""); setCounted(""); } });
  const v = check.data;
  const slip = v?.slip;
  const inside = v?.inside ?? null;
  // Back on a new slip: when it last left, and on which slip.
  const back = v?.lastTrip && slip && v.lastTrip.slipId !== slip.id ? v.lastTrip : null;
  const choosing = (
    <div className="flex h-full min-h-[96px] items-center gap-3 rounded-xl border border-dashed border-border bg-surface-2 px-4 text-[13px] text-muted">
      <Search className="size-5 text-faint" />Choose the truck from the list, or finish typing its number.
    </div>
  );

  return (
    <Card className="overflow-hidden !rounded-[22px]">
      <div className="grid gap-4 p-5 lg:grid-cols-[minmax(0,380px)_minmax(0,1fr)] lg:items-start">
        <div className="grid gap-2">
          <label htmlFor="slip-scan" className="flex items-center gap-2 text-[13.5px] font-semibold text-ink"><Truck className="size-4 text-accent" />Arrival clearance</label>
          <SlipSearch kind="gate" by="vehicle" id="slip-scan" inputRef={input} autoFocus openOnFocus={false} maxLength={512} disabled={admit.isPending}
            value={reg} onChange={setReg} onPick={(m) => { const r = m.slip.vehicleReg ?? m.slip.slipNo; setReg(r); setChecked(r); }} onEnter={(t) => setChecked(t.trim())}
            onOpenChange={setListOpen} placeholder="Vehicle number, e.g. GR 4521-22" className="h-11 uppercase placeholder:normal-case" />
          <p className="text-[12px] text-muted">Spaces and dashes don&apos;t matter.</p>
        </div>
        <div aria-live="polite">
          {!checked ? listOpen && reg.trim() ? choosing : (
            <div className="flex h-full min-h-[96px] items-center gap-3 rounded-xl border border-dashed border-border bg-surface-2 px-4 text-[13px] text-muted">
              <Truck className="size-5 text-faint" />Waiting for a truck.
            </div>
          ) : checked !== reg.trim() || check.isLoading ? <Skeleton className="h-[96px]" /> : check.error ? listOpen ? choosing : (
            <Verdict tone="bad" title={check.error.status === 422 ? "Check the vehicle number" : "The truck could not be checked"} lines={[check.error.message]} />
          ) : v?.deliveryAppointment && !inside ? (
            <div className="grid gap-3 rounded-xl border border-border bg-surface-2 p-4">
              <div className="flex flex-wrap items-center gap-2"><Badge tone={arrivalAllowed(v.deliveryAppointment) ? "good" : "warn"}>{DELIVERY_STATUS[v.deliveryAppointment.status]}</Badge><strong className="font-mono">{v.deliveryAppointment.appointmentNo} · {v.deliveryAppointment.vehicleReg}</strong></div>
              <p className="text-sm">{v.deliveryAppointment.poNo} · {v.deliveryAppointment.supplierName}</p>
              <p className="text-sm text-muted">{v.deliveryAppointment.description} · {v.deliveryAppointment.expectedQuantity} {v.deliveryAppointment.unit}</p>
              <p className="text-sm text-muted">Driver: {v.deliveryAppointment.driverName} · {v.deliveryAppointment.driverPhone}</p>
              <p className="text-xs text-muted">{dateTime(v.deliveryAppointment.arrivalFrom)} – {dateTime(v.deliveryAppointment.arrivalTo)}</p>
              <p className="text-xs text-muted">Verify the plate and driver identity against this booking before admission.</p>
              {arrivalAllowed(v.deliveryAppointment) && v.deliveryAppointment.receiveMethod === "STORE" ? <CountField booking={v.deliveryAppointment} value={counted} onChange={setCounted} /> : null}
              {arrivalAllowed(v.deliveryAppointment) ? <Button variant="primary" disabled={!gateCount(v.deliveryAppointment, counted).ok} loading={supplierAdmit.isPending} onClick={() => supplierAdmit.mutate(v.deliveryAppointment!)}><DoorOpen />Confirm truck and let in</Button>
                : <p className="text-sm text-warn">This appointment is not cleared for arrival now. Ask Procurement to resolve its status or obtain an approved arrival exception.</p>}
            </div>
          ) : v && !slip && !inside ? listOpen && !v.lastTrip ? choosing : (
            <Verdict tone="bad" title={`No loading slip for ${v.vehicleReg}`}
              lines={[...(v.lastTrip ? [`Last left ${leftAt(v.lastTrip.exitedAt)}${v.lastTrip.slipNo ? ` on ${v.lastTrip.slipNo}` : ""}.`] : []),
                "For a supplier delivery, book an issued PO in Supplier deliveries first. Cement trucks need a sales loading slip; visitors use Other vehicle in."]} />
          ) : v ? (
            <div className="grid gap-3">
              {inside ? (
                <Verdict tone="info" title={`${inside.vehicleReg} is already inside`}
                  lines={[`Came in at ${time(inside.enteredAt)} on ${inside.passNo}${inside.slipNo ? `, slip ${inside.slipNo}` : `: ${inside.party ?? GATE_PURPOSE[inside.purpose]}`}.`]}
                  action={exitState(inside).ready ? <Button variant="primary" onClick={() => onLetOut(inside)}><LogOut />Let out</Button> : <span className="text-[12.5px] text-muted">{exitState(inside).why}</span>} />
              ) : !slip ? null : v.pass ? (
                <Verdict tone="neutral" title={`${v.pass.vehicleReg} has already been in and out on ${slip.slipNo}`} lines={[`Left at ${v.pass.exitedAt ? time(v.pass.exitedAt) : "—"} with ${v.pass.exitRef ?? "no document"}.`]} />
              ) : v.late ? (
                <Verdict tone="info" title={`Record ${slip.vehicleReg ?? v.vehicleReg} coming in`}
                  lines={[`Weighed in at ${time(v.late.weighedAt)}${v.late.bridge ? ` at the ${BRIDGE[v.late.bridge].toLowerCase()}` : ""} on ${v.late.ticketNo}, before the gate recorded it.`,
                    "Check the truck is on site."]}
                  action={<Button variant="primary" loading={admit.isPending} onClick={() => admit.mutate(slip.slipNo)}><DoorOpen />Record entry</Button>} />
              ) : v.gate?.mayEnter ? (
                <Verdict tone="good" title={`Let ${slip.vehicleReg ?? v.vehicleReg} in`}
                  lines={[`Check the driver is ${slip.driverName ?? "on the slip"} and has slip ${slip.slipNo}.`,
                    ...(back ? [`Back again: left ${leftAt(back.exitedAt)}${back.slipNo ? ` on ${back.slipNo}` : ""}.`] : [])]}
                  action={<Button variant="primary" loading={admit.isPending} onClick={() => admit.mutate(slip.slipNo)}><DoorOpen />Let in</Button>} />
              ) : (
                <Verdict tone="bad" title={`Keep ${slip.vehicleReg ?? v.vehicleReg} out`} lines={v.gate?.problems ?? []} />
              )}
              {slip ? <Figures rows={[
                ["Customer", slip.customerName], ["Order · slip", `${slip.orderNo} · ${slip.slipNo}`],
                ["Load", `${qty(slip.quantity, slip.uom)} ${slip.product}`], ["Driver", slip.driverName ?? "—"],
                ...(back ? [["Last trip", `${back.slipNo ?? back.passNo} · left ${leftAt(back.exitedAt)}`] as [string, string]] : []),
              ]} /> : null}
              {slip ? <div className="flex justify-end"><MessageMenu label="Message about this truck" options={slipChats(slip.id, me.roles, "GATE")} /></div> : null}
              {!inside && v.others.length ? (
                <div className="flex flex-wrap items-center gap-2 text-[12.5px]" role="group" aria-label="Other slips for this truck">
                  <span className="text-muted">Other slips:</span>
                  {v.others.map((o) => (
                    <button key={o.id} type="button" onClick={() => setHanded({ reg: checked, slipNo: o.slipNo })} aria-label={`Use ${o.slipNo} instead`}
                      className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface px-2.5 py-1 text-fg transition-colors hover:border-accent hover:bg-accent-soft">
                      <FileText className="size-3.5 text-faint" /><span className="font-mono">{o.slipNo}</span><span className="text-muted">· {o.customerName} · {qty(o.quantity, o.uom)}</span>
                    </button>
                  ))}
                </div>
              ) : null}
            </div>
          ) : null}
        </div>
      </div>
    </Card>
  );
}

function Verdict({ tone, title, lines, action }: { tone: "good" | "bad" | "info" | "neutral"; title: string; lines: string[]; action?: React.ReactNode }) {
  const styles = {
    good: "border-good/30 bg-good-soft text-good", bad: "border-bad/30 bg-bad-soft text-bad", info: "border-accent/30 bg-accent-soft text-accent-ink",
    neutral: "border-border bg-surface-2 text-fg",
  }[tone];
  const Icon = tone === "bad" ? ShieldAlert : tone === "good" ? CircleCheck : DoorOpen;
  return (
    <div className={`flex flex-wrap items-center justify-between gap-3 rounded-xl border px-4 py-3 ${styles}`}>
      <div className="flex min-w-0 items-start gap-3">
        <Icon className="mt-0.5 size-5 shrink-0" />
        <div className="min-w-0">
          <p className="text-[14px] font-semibold">{title}</p>
          {lines.map((l) => <p key={l} className="text-[12.5px] opacity-90">{l}</p>)}
        </div>
      </div>
      {action}
    </div>
  );
}

/** A supplier's truck or any other vehicle: recorded with why it is here. A vehicle already inside is caught as the plate is typed. */
function OtherEntry({ open, late, onSite, suppliers, onClose }: {
  open: boolean; late?: UnrecordedTruck | null; onSite: GatePass[]; suppliers: string[]; onClose: () => void;
}) {
  const [f, setF] = React.useState({ purpose: "SUPPLIER_DELIVERY", vehicleReg: "", party: "", driverName: "", note: "", deliveryAppointmentId: "", counted: "" });
  React.useEffect(() => {
    if (open) setF({ purpose: "SUPPLIER_DELIVERY", vehicleReg: late?.vehicle_reg ?? "", party: late?.party ?? "", driverName: "", deliveryAppointmentId: "", counted: "",
      note: late ? `Recorded late: weighed in at ${time(late.weighed_at)} on ${late.ticket_no}.` : "" });
  }, [open, late]);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF((x) => ({ ...x, [k]: e.target.value }));
  const save = useAction(() => api<GatePass>(`${OPS}/gate/other`, { body: {
    deliveryAppointmentId: f.deliveryAppointmentId || null, purpose: f.purpose, vehicleReg: f.vehicleReg.trim(), party: f.party.trim() || null, driverName: f.driverName.trim() || null, note: f.note.trim() || null,
    countedQuantity: supplier && selectedAppointment ? gateCount(selectedAppointment, f.counted).value : null,
  } }), { success: (p) => `${p.vehicleReg} is in (${p.passNo})`, invalidate, onSuccess: onClose });
  const supplier = f.purpose === "SUPPLIER_DELIVERY";
  const appointments = useApi<SupplierDelivery[]>(open && supplier ? DELIVERY_API : null, { q: f.vehicleReg });
  const choices = (appointments.data ?? []).filter(a => ["SCHEDULED", "AWAITING_EXCEPTION"].includes(a.status) && (!f.vehicleReg || regKey(a.vehicleReg) === regKey(f.vehicleReg)));
  const selectedAppointment = choices.find(a => a.id === f.deliveryAppointmentId);
  const reg = f.vehicleReg.trim();
  const inside = reg.length >= 3 ? onSite.find((p) => regKey(p.vehicleReg) === regKey(reg)) : undefined;
  const plateOk = /^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$/.test(reg);
  const ok = plateOk && !inside && (supplier ? !!selectedAppointment && arrivalAllowed(selectedAppointment) && gateCount(selectedAppointment, f.counted).ok : f.note.trim().length >= 3);
  const regId = React.useId();
  const listId = React.useId();
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={late ? `Record ${late.vehicle_reg} coming in` : "Other vehicle in"}
      description={late ? "Weighed in before the gate recorded it." : "Cement trucks come in on their loading slip."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}><DoorOpen />Let in</Button></>}>
      <div className="grid gap-5">
        {late ? <p className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2.5 text-[12.5px] text-warn"><Clock className="mt-0.5 size-4 shrink-0" />
          Weighed {time(late.weighed_at)}{late.bridge ? ` at the ${BRIDGE[late.bridge].toLowerCase()}` : ""} · {late.ticket_no}. Check it is on site.</p> : null}
        <div role="radiogroup" aria-label="Here for" className="grid gap-2 sm:grid-cols-2">
          {([["SUPPLIER_DELIVERY", "Supplier delivery", "Supplier goods", Truck], ["OTHER", "Something else", "Visitors and repairs", Wrench]] as const).map(([value, label, sub, Icon]) => (
            <button key={value} type="button" role="radio" aria-checked={f.purpose === value} className="gt-choice" onClick={() => setF((x) => ({ ...x, purpose: value }))}>
              <span className="gt-choice-icon"><Icon /></span>
              <span className="min-w-0 text-left"><b>{label}</b><small>{sub}</small></span>
              <span className="gt-choice-tick" aria-hidden><Check /></span>
            </button>
          ))}
        </div>
        <div className="grid gap-1.5">
          <label htmlFor={regId} className="text-[13px] font-medium text-fg">Registration</label>
          <div className={cn("gt-plate-input", inside && "is-bad")}>
            <span className="gt-plate-flag" aria-hidden><i />GH</span>
            <input id={regId} value={f.vehicleReg} onChange={(e) => setF((x) => ({ ...x, vehicleReg: e.target.value.toUpperCase(), deliveryAppointmentId: "" }))} placeholder="GR 4410-24" maxLength={20}
              autoComplete="off" spellCheck={false} autoFocus={!late} aria-invalid={!!inside} />
          </div>
          {inside ? <p role="alert" className="flex items-center gap-1.5 text-[12.5px] text-bad"><ShieldAlert className="size-3.5" />Already inside on {inside.passNo}. Record it out first.</p>
            : reg && !plateOk && reg.length >= 3 ? <p className="text-[12.5px] text-warn">As on the plate, for example GR 4410-24.</p> : null}
        </div>
        {supplier ? <Field label="Delivery appointment"><NativeSelect value={f.deliveryAppointmentId} onChange={e => { const a = choices.find(x => x.id === e.target.value); setF(x => ({ ...x, deliveryAppointmentId: e.target.value, party: a?.supplierName ?? "", driverName: a?.driverName ?? "", counted: "" })); }}><option value="">Choose the truck's booked arrival…</option>{choices.map(a => <option key={a.id} value={a.id}>{a.appointmentNo} · {a.poNo} · {DELIVERY_STATUS[a.status]}</option>)}</NativeSelect><span className="text-xs text-muted">No booking? Procurement must schedule this delivery and obtain approval for an unscheduled arrival.</span></Field> : null}
        {supplier && selectedAppointment?.receiveMethod === "STORE" ? <CountField booking={selectedAppointment} value={f.counted} onChange={(v) => setF((x) => ({ ...x, counted: v }))} /> : null}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label={supplier ? "Supplier" : "From (optional)"}><Input readOnly={supplier} value={f.party} onChange={set("party")} maxLength={120} list={supplier ? listId : undefined} autoComplete="off" /></Field>
          <Field label="Driver (optional)"><Input readOnly={supplier} value={f.driverName} onChange={set("driverName")} maxLength={120} /></Field>
          <Field label={supplier ? "Note (optional)" : "Why it is here"} className="sm:col-span-2"><Input value={f.note} onChange={set("note")} maxLength={300} placeholder={supplier ? "Waybill number, load" : "Maintenance visit, crane hire, visitor"} /></Field>
        </div>
        {supplier && suppliers.length ? <datalist id={listId}>{suppliers.map((s) => <option key={s} value={s} />)}</datalist> : null}
      </div>
    </Dialog>
  );
}

const regKey = (reg: string) => reg.replace(/[^A-Za-z0-9]/g, "").toUpperCase();

/** Goods that aren't raw material: the gate counts what the truck brought before letting it in. */
function CountField({ booking, value, onChange }: { booking: SupplierDelivery; value: string; onChange: (v: string) => void }) {
  const id = React.useId();
  const c = gateCount(booking, value);
  const unit = booking.unit;
  return (
    <div className="grid gap-1.5 rounded-xl border border-accent/25 bg-accent-soft/40 p-3">
      <label htmlFor={id} className="flex items-center gap-2 text-[13px] font-semibold text-fg"><Package className="size-4 text-accent" />Count what it brought</label>
      <div className="flex items-center gap-2">
        <Input id={id} value={value} onChange={(e) => onChange(e.target.value)} inputMode="decimal" autoComplete="off" placeholder={booking.expectedQuantity} className="max-w-[160px] font-mono" aria-invalid={c.over} />
        <span className="text-[13px] text-muted">{unit} · {booking.expectedQuantity} booked</span>
      </div>
      {c.over ? <p role="alert" className="text-[12.5px] text-bad">More than booked. Let in only what was booked and send the rest back.</p>
        : c.value !== null && c.short > 0 ? <p className="text-[12.5px] text-warn">{c.short} {unit} short. It comes in and the shortfall is recorded.</p>
        : c.value !== null ? <p className="text-[12.5px] text-good">Matches the booking.</p>
        : <p className="text-[12.5px] text-muted">Count before letting it in.</p>}
    </div>
  );
}

type DocRead = { state: "empty" | "typing" | "invoice" | "waybill" | "slip" | "qr" | "wrong"; doc?: string };

/** What the guard typed or scanned against the truck's invoice, issued waybills or (not invoiced yet) loading slip, as the exit itself checks it. */
function readDocument(typed: string, invoice: string | null, waybills: string[], slipNo: string | null = null): DocRead {
  const t = typed.trim();
  if (!t) return { state: "empty" };
  const up = t.toUpperCase();
  if (invoice && up === invoice.toUpperCase()) return { state: "invoice", doc: invoice };
  if (slipNo && up === slipNo.toUpperCase()) return { state: "slip", doc: slipNo };
  const w = waybills.find((x) => x.toUpperCase() === up);
  if (w) return { state: "waybill", doc: w };
  let path = "";
  try { path = new URL(t).pathname; } catch { /* a typed number */ }
  if (/^\/verify\/[A-Za-z0-9_-]{16,128}\/?$/.test(path) || /^[a-fA-F0-9]{32}$/.test(t)) return { state: "qr" };
  if ([invoice, slipNo, ...waybills].some((x) => x && x.toUpperCase().startsWith(up))) return { state: "typing" };
  return { state: "wrong" };
}

/** Out: a dispatched cement truck once its invoice or waybill matches; any other once it is weighed out. */
function LetOut({ pass, onClose }: { pass: GatePass | null; onClose: () => void }) {
  const [ref, setRef] = React.useState("");
  React.useEffect(() => { if (pass) setRef(""); }, [pass]);
  const cement = pass?.purpose === "CEMENT_DISPATCH";
  // A broken-down truck gave its slip back: it leaves empty, and the slip's details belong to the replacement now.
  const broke = !!pass?.brokeDownAt;
  const exit = useApi<GateExitCheck>(pass ? `${OPS}/gate/passes/${pass.id}/exit-check` : null, undefined, { refetchInterval: 5_000 });
  const dispatched = exit.data?.documentRequired === true;
  const check = useApi<GateSlipCheck>(pass && cement && !broke ? `${OPS}/gate/check` : null, { ref: pass?.slipNo ?? "" });
  const save = useAction(() => api<GatePass>(`${OPS}/gate/passes/${pass!.id}/exit`, { body: { reference: ref.trim() || null } }),
    { success: (p) => `${p.vehicleReg} has left`, invalidate, onSuccess: onClose });
  const slip = check.data?.slip;
  const waybills = exit.data?.waybills ?? [];
  const slipNo = exit.data?.slipNo ?? null;
  const read = dispatched ? readDocument(ref, exit.data?.invoiceNo ?? null, waybills, slipNo) : null;
  const matched = !!read && ["invoice", "waybill", "slip"].includes(read.state);
  const ok = exit.data?.mayExit === true && (!dispatched || matched || read?.state === "qr");
  const inputId = React.useId();
  const driver = slip?.driverName ?? pass?.driverName;
  return (
    <Dialog open={!!pass} onOpenChange={(o) => !o && onClose()} title={pass ? `Let ${pass.vehicleReg} out` : "Let out"}
      description={dispatched ? (slipNo ? "Match the driver's loading slip or waybill. Letting it out issues the invoice." : "Match the driver's invoice or waybill.") : broke ? "Broke down: it leaves empty, towed or repaired." : "Record the vehicle leaving."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}><LogOut />Let out</Button></>}>
      {pass ? (
        <div className="grid gap-5">
          {exit.error ? <OperationsError message={exit.error.message} retry={() => exit.refetch()} />
            : !exit.data ? <Skeleton className="h-12" />
            : !exit.data.mayExit ? <p role="alert" className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2.5 text-[13px] text-warn"><ShieldAlert className="mt-0.5 size-4 shrink-0" />{exit.data.reason}</p> : null}

          <div className="grid gap-2 sm:grid-cols-3">
            <div className="gt-check"><span className="gt-check-label"><Truck />Truck</span><Plate reg={pass.vehicleReg} /></div>
            <div className="gt-check"><span className="gt-check-label"><UserRound />Driver</span><b>{driver ?? "Not recorded"}</b></div>
            <div className="gt-check">
              <span className="gt-check-label"><Package />{cement ? "Load" : "Here for"}</span>
              <b>{broke ? "Empty" : cement ? (slip ? qty(slip.bagsLoaded ?? slip.quantity, slip.uom) : "—") : pass.party ?? GATE_PURPOSE[pass.purpose]}</b>
              {cement && pass.netKg ? <small>{kg(pass.netKg)} net</small> : !cement ? <small>{pass.ticketNo ?? "Not weighed"}</small> : null}
            </div>
          </div>
          <p className="-mt-2 flex flex-wrap gap-x-2 text-[12px] text-faint">
            {cement ? <><span>{pass.party}</span><span aria-hidden>·</span><span className="font-mono">{pass.slipNo}</span><span aria-hidden>·</span></> : null}
            <span>{onSiteFor(pass.minutesOnSite)} on site</span>
          </p>

          {dispatched ? (
            <div className="grid gap-2">
              <p className="text-[12px] font-medium text-muted">On record</p>
              <div className="flex flex-wrap gap-2">
                {slipNo ? <span className={cn("gt-doc", read?.state === "slip" && "is-match")}>{read?.state === "slip" ? <Check /> : <FileText />}<span className="text-muted">Loading slip</span>
                  <span className="font-mono">{slipNo}</span></span>
                : <span className={cn("gt-doc", read?.state === "invoice" && "is-match")}>{read?.state === "invoice" ? <Check /> : <FileText />}<span className="text-muted">Invoice</span>
                  <span className="font-mono">{exit.data?.invoiceNo ?? "being issued"}</span></span>}
                {waybills.map((w) => <span key={w} className={cn("gt-doc", read?.state === "waybill" && read.doc === w && "is-match")}>
                  {read?.state === "waybill" && read.doc === w ? <Check /> : <FileText />}<span className="text-muted">Waybill</span><span className="font-mono">{w}</span></span>)}
              </div>
            </div>
          ) : null}

          <div className="grid gap-1.5">
            <label htmlFor={inputId} className="text-[13px] font-medium text-fg">{dispatched ? (slipNo ? "Loading slip or issued waybill number / QR" : "Invoice or issued waybill number / QR") : "Document (optional)"}</label>
            <div className={cn("gt-scan", matched && "is-good", read?.state === "wrong" && "is-bad")}>
              <ScanLine aria-hidden />
              <input id={inputId} autoFocus value={ref} onChange={(e) => setRef(e.target.value)} maxLength={512} autoComplete="off" spellCheck={false}
                placeholder={dispatched ? (slipNo ? "Scan the QR or type LS-…" : "Scan the QR or type INV-…") : "Optional"} aria-describedby={`${inputId}-read`} />
              {matched ? <CircleCheck className="text-good" aria-hidden /> : null}
            </div>
            <p id={`${inputId}-read`} aria-live="polite" className={cn("min-h-[18px] text-[12.5px]",
              read?.state === "wrong" ? "text-bad" : matched ? "text-good" : read?.state === "qr" ? "text-accent-ink" : "text-muted")}>
              {!read ? null
                : read.state === "invoice" ? "Matches the invoice."
                : read.state === "waybill" ? `Matches waybill ${read.doc}.`
                : read.state === "slip" ? "Matches the loading slip. Its invoice is issued as you let it out."
                : read.state === "qr" ? "QR read: checked as you let out."
                : read.state === "wrong" ? (slipNo ? "Not this truck's loading slip or waybill." : "Not this truck's invoice or waybill.")
                : read.state === "typing" ? "Keep typing…" : "As printed on the driver's copy."}
            </p>
          </div>
        </div>
      ) : null}
    </Dialog>
  );
}
