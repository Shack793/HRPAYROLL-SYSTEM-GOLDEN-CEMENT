"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, Dialog, EmptyState, Field, Input, NativeSelect, Segmented, Sheet, Skeleton, time, dateTime } from "@pms/ui";
import { CircleCheck, Clock, DoorOpen, LogOut, Plus, Scale, ScanLine, Search, ShieldAlert, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Figures, OpsBadge } from "@/components/operations/bits";
import { SlipSearch } from "@/components/operations/slip-search";
import { OutcomeBadge } from "@/components/operations/ticket-sheet";
import { OperationsHero, OperationsMetric, OperationsNav, OperationsError, RefreshStatus, TruckJourney } from "@/components/operations/workspace";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  BRIDGE, bridgeFor, GATE_PURPOSE, type GatePass, type GateSlipCheck, type GateExitCheck, kg, OPERATION, OPS, type Outcome, qty, tonnesOf, type UnrecordedTruck,
} from "@/lib/operations";
import { toNumber } from "@pms/ui";

const invalidate = ["/api/v1/operations"];

/** "1 h 05 min" on site. */
function onSiteFor(minutes: number): string {
  if (minutes < 1) return "Just in";
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return h ? `${h} h ${String(m).padStart(2, "0")} min` : `${m} min`;
}

/** Whether the truck may leave now, and if not, why not. */
function exitState(p: GatePass): { ready: boolean; why: string } {
  if (p.status === "LEFT") return { ready: false, why: "Left" };
  return { ready: p.mayExit === true, why: p.exitReason ?? "Waiting for live gate clearance" };
}

/** The gate: cement trucks in on their loading slip and out with their invoice; every other vehicle in and out. */
export default function Gate() {
  const can = useCan();
  const record = can("GATE_RECORD");
  const [view, setView] = useQueryState("view", parseAsString.withDefault("ON_SITE"));
  const [search, setSearch] = React.useState("");
  const [focus, setFocus] = React.useState("ALL");
  const [selected, setSelected] = React.useState<GatePass | null>(null);
  const [dayDate, setDayDate] = React.useState(today());
  const [other, setOther] = React.useState(false);
  const [leaving, setLeaving] = React.useState<GatePass | null>(null);
  // A truck weighed in before the gate recorded it: its slip goes into Arrival clearance, or a delivery into Other vehicle in.
  const [prefill, setPrefill] = React.useState<{ ref: string; n: number } | null>(null);
  const [otherFor, setOtherFor] = React.useState<UnrecordedTruck | null>(null);
  const unrecorded = useApi<UnrecordedTruck[]>(record ? `${OPS}/gate/unrecorded` : null, undefined, { refetchInterval: 15_000 });
  const onSite = useApi<GatePass[]>(`${OPS}/gate/on-site`, undefined, { refetchInterval: 10_000 });
  const day = useApi<GatePass[]>(`${OPS}/gate/passes`, { date: dayDate }, { refetchInterval: 10_000 });
  const sourceRows = view === "ON_SITE" ? onSite.data : day.data;
  const rows = sourceRows?.filter(p => {
    const found = [p.vehicleReg,p.party,p.driverName,p.passNo,p.slipNo,p.orderNo,p.ticketNo,p.exitRef].some(v => v?.toLowerCase().includes(search.trim().toLowerCase()));
    const matches = focus === "ALL" || (focus === "READY" && exitState(p).ready) || (focus === "DELAYED" && p.status === "ON_SITE" && p.minutesOnSite > 180)
      || (focus === "HELD" && (p.slipStatus === "HELD" || p.ticketStatus === "SALES_HOLD" || p.ticketStatus === "UNMATCHED")) || (focus === "CEMENT" && p.purpose === "CEMENT_DISPATCH");
    return found && matches;
  });
  const inspected = selected ? [...(onSite.data ?? []), ...(day.data ?? [])].find(p => p.id === selected.id) ?? selected : null;
  const here = onSite.data ?? [];
  const cement = here.filter((p) => p.purpose === "CEMENT_DISPATCH").length;
  const ready = here.filter((p) => exitState(p).ready).length;
  const arrivals = (day.data ?? []).filter(p => p.enteredAt.slice(0, 10) === dayDate).length;

  const cols = React.useMemo<ColumnDef<GatePass, unknown>[]>(() => [
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: p } }) => (
      <div><p className="font-mono text-[13px] font-semibold text-ink">{p.vehicleReg}</p><p className="text-[11.5px] text-faint">{p.driverName ?? "Driver not recorded"}</p></div>
    ) },
    { accessorKey: "purpose", header: "Here for", cell: ({ row: { original: p } }) => (
      <div><p className="text-fg">{p.purpose === "CEMENT_DISPATCH" ? p.party : p.party ?? GATE_PURPOSE[p.purpose]}</p>
        <p className="text-[11.5px] text-faint">{p.purpose === "CEMENT_DISPATCH" ? `Slip ${p.slipNo} · ${p.orderNo}` : p.note ?? GATE_PURPOSE[p.purpose]}</p></div>
    ) },
    { accessorKey: "ticketNo", header: "Weighbridge", cell: ({ row: { original: p } }) => (
      <div className="flex flex-col items-start gap-1">
        {p.purpose === "CEMENT_DISPATCH" && p.slipStatus ? <OpsBadge status={p.slipStatus} context="slip" /> : p.ticketStatus ? (p.ticketStatus === "ONE_WEIGHT" ? <Badge tone="warn">Weighed once</Badge> : <OutcomeBadge t={{ outcome: p.ticketStatus as Outcome, voidedAt: null }} />) : <span className="text-[12px] text-faint">Not weighed</span>}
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
      : <span className={`tabular ${p.minutesOnSite > 180 ? "font-medium text-warn" : "text-fg"}`}>{onSiteFor(p.minutesOnSite)}</span> },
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
        {record ? <><Button variant="primary" onClick={() => document.getElementById("slip-scan")?.focus()}><ScanLine />Scan loading slip</Button>
          <Button onClick={() => setOther(true)}><Plus />Other vehicle in</Button></> : null}
      </OperationsHero>
      <OperationsNav />
      <div className="ops-metrics">
        <OperationsMetric label="On site now" value={onSite.data ? here.length : "—"} onClick={() => { setView(null); setFocus("ALL"); }} />
        <OperationsMetric label="Ready for exit" value={onSite.data ? ready : "—"} tone="good" onClick={() => { setView(null); setFocus("READY"); }} />
        <OperationsMetric label="Arrivals" value={day.data ? arrivals : "—"} onClick={() => { setView("TODAY"); setFocus("ALL"); }} />
        <OperationsMetric label="Long stays" value={onSite.data ? here.filter(p => p.minutesOnSite > 180).length : "—"} tone={here.some(p => p.minutesOnSite > 180) ? "warn" : "default"} onClick={() => { setView(null); setFocus("DELAYED"); }} />
      </div>
      {onSite.error ? <OperationsError message={onSite.error.message} retry={() => onSite.refetch()} /> : null}
      {record ? <SlipScanner onLetOut={setLeaving} prefill={prefill} /> : null}
      {record && unrecorded.data?.length ? <Unrecorded trucks={unrecorded.data} onRecord={(t) => {
        if (t.slip_no) { setPrefill({ ref: t.slip_no, n: Date.now() }); document.getElementById("slip-scan")?.scrollIntoView({ behavior: "smooth", block: "center" }); }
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
      <GatePassDetails pass={inspected} record={record} onClose={() => setSelected(null)} onExit={p => { setSelected(null); setLeaving(p); }} />
      <OtherEntry open={other} late={otherFor} onClose={() => { setOther(false); setOtherFor(null); }} />
      <LetOut pass={leaving} onClose={() => setLeaving(null)} />
    </div>
  );
}

function GatePassDetails({ pass, record, onClose, onExit }: { pass: GatePass | null; record: boolean; onClose: () => void; onExit: (p: GatePass) => void }) {
  const stage = !pass ? 0 : pass.status === "LEFT" ? 5 : pass.slipStatus === "DISPATCHED" || pass.ticketStatus === "RECEIVED" || pass.ticketStatus === "DISPATCHED" ? 4 : pass.slipStatus === "LOADED" ? 3 : pass.slipStatus === "WEIGHED_IN" ? 2 : 1;
  const held = pass?.slipStatus === "HELD" || pass?.ticketStatus === "SALES_HOLD" || pass?.ticketStatus === "UNMATCHED";
  return <Sheet open={!!pass} onOpenChange={v => !v && onClose()} title={pass?.vehicleReg ?? "Gate pass"} subtitle={pass?.passNo} width="max-w-2xl" actions={pass ? <OpsBadge status={pass.status} /> : null}>
    {pass ? <div className="grid gap-5">
      <div className="rounded-2xl border border-border bg-surface p-5"><p className="text-[11px] uppercase tracking-wider text-faint">{GATE_PURPOSE[pass.purpose]}</p><h2 className="mt-2 text-xl font-semibold text-ink">{pass.party ?? pass.vehicleReg}</h2>
        {pass.purpose === "CEMENT_DISPATCH" ? <TruckJourney stage={stage} held={held}
          notes={[time(pass.enteredAt), pass.tareKg ? kg(pass.tareKg) : null, pass.loadingPoint ? `Point ${pass.loadingPoint}` : null, pass.grossKg ? kg(pass.grossKg) : null, pass.exitedAt ? time(pass.exitedAt) : null]} /> : null}
        <p className={`mt-3 text-sm ${held ? "text-bad" : "text-muted"}`}>{pass.status === "LEFT" ? "Exit recorded and gate pass closed." : exitState(pass).why}</p>
      </div>
      {pass.purpose !== "OTHER" ? <PassWeights pass={pass} /> : null}
      <Figures rows={[["Registration",pass.vehicleReg],["Driver",pass.driverName],["Loading slip",pass.slipNo],["Order",pass.orderNo],["Weighbridge ticket",pass.ticketNo],["Entered",dateTime(pass.enteredAt)],["Admitted by",pass.enteredName],["Time on site",onSiteFor(pass.minutesOnSite)]]} />
      {pass.status === "LEFT" ? <Figures rows={[["Exited",pass.exitedAt ? dateTime(pass.exitedAt) : null],["Recorded by",pass.exitedName],["Exit document",pass.exitRef]]} /> : null}
      {pass.note ? <div className="rounded-xl bg-surface-2 p-4 text-sm text-muted">{pass.note}</div> : null}
      {record && exitState(pass).ready ? <Button variant="primary" onClick={() => onExit(pass)}><LogOut />Check documents & record exit</Button> : null}
    </div> : null}
  </Sheet>;
}

/**
 * This visit at the two weighbridges: the empty and loaded weights in the order the truck takes them, each with its bridge and
 * time, the net between them against the slip, and a note when the empty weight is far from the truck's usual one.
 */
function PassWeights({ pass }: { pass: GatePass }) {
  const op = pass.purpose === "CEMENT_DISPATCH" ? "DISPATCH" as const : "RECEIPT" as const;
  const order: ("tare" | "gross")[] = op === "DISPATCH" ? ["tare", "gross"] : ["gross", "tare"];
  const net = pass.netKg ? toNumber(pass.netKg) : null;
  const expected = op === "DISPATCH" && pass.expectedKg ? toNumber(pass.expectedKg) : null;
  return (
    <section className="grid gap-2 rounded-2xl border border-border bg-surface p-4" aria-label="Weighbridge">
      <p className="flex items-center gap-2 text-[13px] font-semibold text-ink"><Scale className="size-4 text-accent" />Weighbridge
        {pass.ticketNo ? <span className="font-mono text-[11.5px] font-normal text-faint">{pass.ticketNo}</span> : null}</p>
      <div className="grid gap-2 sm:grid-cols-3">
        {order.map((w) => {
          const value = w === "gross" ? pass.grossKg : pass.tareKg;
          const at = w === "gross" ? pass.grossAt : pass.tareAt;
          const said = w === "gross" ? pass.grossBridge : pass.tareBridge;
          const bridge = said ? BRIDGE[said] : value ? "Weighbridge" : BRIDGE[bridgeFor(op, w)];
          return (
            <div key={w} className={value ? "rounded-xl bg-surface-2 px-3 py-2" : "rounded-xl border border-dashed border-border px-3 py-2"}>
              <p className="text-[11px] text-muted">{bridge} · {w === "gross" ? "loaded" : "empty"}</p>
              <p className="text-[15px] font-semibold tabular text-ink">{value ? kg(value) : <span className="text-[12.5px] font-normal text-faint">Not yet</span>}</p>
              {at ? <p className="text-[11px] text-faint">{time(at)}</p> : null}
            </div>
          );
        })}
        <div className="rounded-xl bg-accent-soft px-3 py-2">
          <p className="text-[11px] text-accent-ink">Net, {op === "DISPATCH" ? "cement" : "material"}</p>
          <p className="text-[15px] font-semibold tabular text-ink">{net !== null ? kg(net) : "—"}</p>
          {expected ? <p className="text-[11px] text-muted">slip {tonnesOf(expected / 1000)}{net !== null ? ` · ${net >= expected ? "+" : "−"}${kg(Math.abs(net - expected))}` : ""}</p> : null}
        </div>
      </div>
      {pass.tareNote ? <p className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-[12.5px] text-warn"><ShieldAlert className="mt-0.5 size-4 shrink-0" />{pass.tareNote}</p> : null}
    </section>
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

/**
 * Scan or type the driver's loading slip: the gate sees at once whether the truck may come in. Typing part of the slip, order,
 * truck or customer drops down the matching slips, as at Manual Entry; picking one checks it straight away.
 */
function SlipScanner({ onLetOut, prefill }: { onLetOut: (p: GatePass) => void; prefill: { ref: string; n: number } | null }) {
  const [ref, setRef] = React.useState("");
  const [checked, setChecked] = React.useState("");
  const [listOpen, setListOpen] = React.useState(false);
  const input = React.useRef<HTMLInputElement>(null);
  React.useEffect(() => {
    if (!prefill) return;
    setRef(prefill.ref); setChecked(prefill.ref);
    input.current?.focus({ preventScroll: true });
  }, [prefill]);
  React.useEffect(() => {
    // A slip picked from the list or sent with Enter is checked at once; typing waits for a pause. A short entry kept by Enter stays checked.
    const t = setTimeout(() => setChecked((c) => {
      const r = ref.trim();
      return r.length >= 6 || r === c ? r : "";
    }), 300);
    return () => clearTimeout(t);
  }, [ref]);
  const check = useApi<GateSlipCheck>(checked ? `${OPS}/gate/check` : null, { ref: checked }, { refetchInterval: 10_000 });
  const admit = useAction((r: string) => api<GatePass>(`${OPS}/gate/cement`, { body: { ref: r } }), {
    success: (p) => `${p.vehicleReg} is in (${p.passNo})`, invalidate,
    onSuccess: () => { setRef(""); setChecked(""); requestAnimationFrame(() => input.current?.focus()); },
  });
  const c = check.data;
  const slip = c?.slip;
  const inside = c?.pass && c.pass.status === "ON_SITE" ? c.pass : null;
  const choosing = (
    <div className="flex h-full min-h-[96px] items-center gap-3 rounded-xl border border-dashed border-border bg-surface-2 px-4 text-[13px] text-muted">
      <Search className="size-5 text-faint" />Choose the slip from the list, or finish typing its number.
    </div>
  );

  return (
    <Card className="overflow-hidden !rounded-[22px]">
      <div className="grid gap-4 p-5 lg:grid-cols-[minmax(0,380px)_minmax(0,1fr)] lg:items-start">
        <div className="grid gap-2">
          <label htmlFor="slip-scan" className="flex items-center gap-2 text-[13.5px] font-semibold text-ink"><ScanLine className="size-4 text-accent" />Arrival clearance</label>
          <SlipSearch kind="gate" id="slip-scan" inputRef={input} autoFocus openOnFocus={false} maxLength={512} disabled={admit.isPending}
            value={ref} onChange={setRef} onPick={(m) => { setRef(m.slip.slipNo); setChecked(m.slip.slipNo); }} onEnter={(v) => setChecked(v.trim())}
            onOpenChange={setListOpen} placeholder="Scan the QR on the slip, or type LS-2026-…" className="h-11" />
          <p className="text-[12px] text-muted">Type part of the slip, order, truck or customer to pick from the list.</p>
        </div>
        <div aria-live="polite">
          {!checked ? listOpen && ref.trim() ? choosing : (
            <div className="flex h-full min-h-[96px] items-center gap-3 rounded-xl border border-dashed border-border bg-surface-2 px-4 text-[13px] text-muted">
              <Truck className="size-5 text-faint" />Waiting for a loading slip.
            </div>
          ) : checked !== ref.trim() || check.isLoading ? <Skeleton className="h-[96px]" /> : check.error ? check.error.status === 404 && listOpen ? choosing : (
            <Verdict tone="bad" title={check.error.status === 404 ? `No loading slip ${checked}` : "The slip could not be checked"}
              lines={[check.error.status === 404 ? "Check the number on the driver's slip, or ask sales." : check.error.message]} />
          ) : slip && c ? (
            <div className="grid gap-3">
              {inside ? (
                <Verdict tone="info" title={`${inside.vehicleReg} is already inside`} lines={[`Came in at ${time(inside.enteredAt)} on ${inside.passNo}.`]}
                  action={exitState(inside).ready ? <Button variant="primary" onClick={() => onLetOut(inside)}><LogOut />Let out</Button> : <span className="text-[12.5px] text-muted">{exitState(inside).why}</span>} />
              ) : c.pass ? (
                <Verdict tone="neutral" title={`${c.pass.vehicleReg} has already been in and out`} lines={[`Left at ${c.pass.exitedAt ? time(c.pass.exitedAt) : "—"} with ${c.pass.exitRef ?? "no document"}.`]} />
              ) : c.late ? (
                <Verdict tone="info" title={`Record ${slip.vehicleReg ?? "the truck"} coming in`}
                  lines={[`Weighed in at ${time(c.late.weighedAt)}${c.late.bridge ? ` at the ${BRIDGE[c.late.bridge].toLowerCase()}` : ""} on ${c.late.ticketNo}, before the gate recorded it.`,
                    `Check the plate reads ${slip.vehicleReg} and the truck is on site.`]}
                  action={<Button variant="primary" loading={admit.isPending} onClick={() => admit.mutate(slip.slipNo)}><DoorOpen />Record entry</Button>} />
              ) : c.gate.mayEnter ? (
                <Verdict tone="good" title={`Let ${slip.vehicleReg} in`} lines={[`Check the plate reads ${slip.vehicleReg} and the driver is ${slip.driverName ?? "on the slip"}.`]}
                  action={<Button variant="primary" loading={admit.isPending} onClick={() => admit.mutate(slip.slipNo)}><DoorOpen />Let in</Button>} />
              ) : (
                <Verdict tone="bad" title={`Keep ${slip.vehicleReg ?? "the truck"} out`} lines={c.gate.problems} />
              )}
              <Figures rows={[
                ["Customer", slip.customerName], ["Order · slip", `${slip.orderNo} · ${slip.slipNo}`],
                ["Load", `${qty(slip.quantity, slip.uom)} ${slip.product}`], ["Truck · driver", `${slip.vehicleReg ?? "Not named"} · ${slip.driverName ?? "—"}`],
              ]} />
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

/** A supplier's truck or any other vehicle: recorded with why it is here. */
function OtherEntry({ open, late, onClose }: { open: boolean; late?: UnrecordedTruck | null; onClose: () => void }) {
  const [f, setF] = React.useState({ purpose: "SUPPLIER_DELIVERY", vehicleReg: "", party: "", driverName: "", note: "" });
  React.useEffect(() => {
    if (open) setF({ purpose: "SUPPLIER_DELIVERY", vehicleReg: late?.vehicle_reg ?? "", party: late?.party ?? "", driverName: "",
      note: late ? `Recorded late: weighed in at ${time(late.weighed_at)} on ${late.ticket_no}.` : "" });
  }, [open, late]);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF((x) => ({ ...x, [k]: e.target.value }));
  const save = useAction(() => api<GatePass>(`${OPS}/gate/other`, { body: {
    purpose: f.purpose, vehicleReg: f.vehicleReg.trim(), party: f.party.trim() || null, driverName: f.driverName.trim() || null, note: f.note.trim() || null,
  } }), { success: (p) => `${p.vehicleReg} is in (${p.passNo})`, invalidate, onSuccess: onClose });
  const supplier = f.purpose === "SUPPLIER_DELIVERY";
  const ok = f.vehicleReg.trim().length >= 3 && (supplier ? f.party.trim().length >= 2 : f.note.trim().length >= 3);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={late ? `Record ${late.vehicle_reg} coming in` : "Other vehicle in"}
      description={late ? "Weighed in before the gate recorded it. Check the truck is on site." : "Cement trucks come in on their loading slip instead."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}><DoorOpen />Let in</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Here for">
          <NativeSelect value={f.purpose} onChange={set("purpose")}>
            <option value="SUPPLIER_DELIVERY">Supplier delivery (raw materials)</option>
            <option value="OTHER">Something else (fuel, repairs, a visitor)</option>
          </NativeSelect>
        </Field>
        <Field label="Registration"><Input value={f.vehicleReg} onChange={(e) => setF((x) => ({ ...x, vehicleReg: e.target.value.toUpperCase() }))} placeholder="GR 4410-24" className="font-mono" maxLength={20} /></Field>
        <Field label={supplier ? "Supplier" : "From (optional)"}><Input value={f.party} onChange={set("party")} maxLength={120} /></Field>
        <Field label="Driver (optional)"><Input value={f.driverName} onChange={set("driverName")} maxLength={120} /></Field>
        <Field label={supplier ? "Note (optional)" : "Why it is here"} className="sm:col-span-2"><Input value={f.note} onChange={set("note")} maxLength={300} placeholder={supplier ? "Waybill number, load" : "Fuel delivery, crane hire, visitor for the plant manager"} /></Field>
      </div>
    </Dialog>
  );
}

/** Out: a dispatched cement truck after its invoice is checked; any other once it is weighed out. */
function LetOut({ pass, onClose }: { pass: GatePass | null; onClose: () => void }) {
  const [ref, setRef] = React.useState("");
  React.useEffect(() => { if (pass) setRef(""); }, [pass]);
  const cement = pass?.purpose === "CEMENT_DISPATCH";
  const exit = useApi<GateExitCheck>(pass ? `${OPS}/gate/passes/${pass.id}/exit-check` : null, undefined, { refetchInterval: 5_000 });
  const dispatched = exit.data?.documentRequired === true;
  const check = useApi<GateSlipCheck>(pass && cement ? `${OPS}/gate/check` : null, { ref: pass?.slipNo ?? "" });
  const save = useAction(() => api<GatePass>(`${OPS}/gate/passes/${pass!.id}/exit`, { body: { reference: ref.trim() || null } }),
    { success: (p) => `${p.vehicleReg} has left`, invalidate, onSuccess: onClose });
  const slip = check.data?.slip;
  const ok = exit.data?.mayExit === true && (!dispatched || ref.trim().length >= 2);
  return (
    <Dialog open={!!pass} onOpenChange={(o) => !o && onClose()} title={pass ? `Let ${pass.vehicleReg} out` : "Let out"}
      description={dispatched ? "Check the truck, driver and load against the invoice or issued waybill. Enter its number or scan its QR." : "Record the vehicle leaving."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}><LogOut />Let out</Button></>}>
      {pass ? (
        <div className="grid gap-4">
          {exit.error ? <OperationsError message={exit.error.message} retry={() => exit.refetch()} /> : !exit.data ? <Skeleton className="h-12" /> : !exit.data.mayExit ? <p role="alert" className="rounded-xl bg-warn-soft p-3 text-sm text-warn">{exit.data.reason}</p> : null}
          <Figures rows={cement ? [
            ["Customer", pass.party], ["Slip", pass.slipNo], ["Load", slip ? `${qty(slip.bagsLoaded ?? slip.quantity, slip.uom)} ${slip.product}` : "—"],
            ["Invoice on record", exit.data?.invoiceNo ?? "Being issued by billing"], ["Issued waybills", exit.data?.waybills.join(", ") || "No waybill printed yet"], ["On site", onSiteFor(pass.minutesOnSite)],
          ] : [["Here for", pass.party ?? GATE_PURPOSE[pass.purpose]], ["Weighbridge", pass.ticketNo ?? "Not weighed"], ["On site", onSiteFor(pass.minutesOnSite)]]} />
          <Field label={dispatched ? "Invoice or issued waybill number / QR" : "Document (optional)"} hint={dispatched ? "As printed on the driver's copy." : undefined}>
            <Input autoFocus value={ref} onChange={(e) => setRef(e.target.value)} maxLength={512} className="font-mono" />
          </Field>
        </div>
      ) : null}
    </Dialog>
  );
}
