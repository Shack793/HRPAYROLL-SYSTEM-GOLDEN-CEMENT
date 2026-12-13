"use client";

import { Button, Dialog, Field, Input, Textarea, toNumber, dateTime } from "@pms/ui";
import * as React from "react";
import { NO_VESSEL, VesselFields, vesselBody } from "@/components/fleet/vessel";
import { Figures } from "@/components/operations/bits";
import { MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type DischargeDetail, SUPPLY, type Unmatched } from "@/lib/fleet";
import { decimalInput, kg, tonnesOf } from "@/lib/operations";

const invalidate = ["/api/v1/supply", "/api/v1/operations"];

export type DischargePick = null | "finish" | "signoff" | "reopen" | "cancel" | "change" | "add" | "hold" | "resume";

/** In progress, on hold, completed: where the discharge is, step by step. */
export function StatusSteps({ status }: { status: DischargeDetail["discharge"]["status"] }) {
  if (status === "CANCELLED") return null;
  const at = status === "OPEN" ? 0 : status === "ON_HOLD" ? 1 : 2;
  const steps = ["In progress", "On hold", status === "AWAITING_SIGN_OFF" ? "Waiting for sign-off" : "Completed"];
  return (
    <ol className="mb-4 flex flex-wrap items-center gap-2 text-[12.5px]" aria-label="Discharge status">
      {steps.map((label, i) => (
        <li key={label} className="flex items-center gap-2" aria-current={i === at ? "step" : undefined}>
          {i ? <span className="h-px w-6 bg-border" aria-hidden /> : null}
          <span className={`rounded-full border px-2.5 py-0.5 ${i === at ? (i === 1 ? "border-warn/40 bg-warn/10 font-semibold text-warn" : i === 2 ? "border-good/40 bg-good/10 font-semibold text-good"
            : "border-accent/40 bg-accent/10 font-semibold text-accent") : "border-border text-faint"}`}>{label}</span>
        </li>
      ))}
    </ol>
  );
}

export function DischargeActions({ detail, pick, onClose }: { detail: DischargeDetail; pick: DischargePick; onClose: () => void }) {
  const d = detail.discharge;
  const base = `${SUPPLY}/discharges/${d.id}`;
  const [note, setNote] = React.useState("");
  const [f, setF] = React.useState({ expectedTonnes: "", tolerancePct: "", source: "", reference: "", dueBy: "", ...NO_VESSEL });
  const [chosen, setChosen] = React.useState<string[]>([]);
  const unmatched = useApi<Unmatched[]>(pick === "add" ? `${SUPPLY}/unmatched` : null, { days: 60 });
  const mine = (unmatched.data ?? []).filter((u) => u.load.itemId === d.itemId);
  React.useEffect(() => {
    setNote("");
    setChosen([]);
    setF({ expectedTonnes: String(toNumber(d.expectedTonnes)), tolerancePct: String(toNumber(d.tolerancePct)), source: d.source, reference: d.reference ?? "", dueBy: d.dueBy ?? "",
      vesselName: d.vesselName ?? "", voyageNo: d.voyageNo ?? "", billOfLading: d.billOfLading ?? "", portBerth: d.portBerth ?? "", vesselArrivedOn: d.vesselArrivedOn ?? "" });
  }, [pick]); // eslint-disable-line react-hooks/exhaustive-deps
  const act = useAction(() => pick === "finish" ? api(`${base}/finish`, { body: { note: note || null } })
    : pick === "signoff" ? api(`${base}/sign-off`, { body: { note } })
    : pick === "reopen" ? api(`${base}/reopen`, { body: { reason: note } })
    : pick === "cancel" ? api(`${base}/cancel`, { body: { reason: note } })
    : pick === "add" ? api(`${base}/loads`, { body: { ticketIds: chosen } })
    : pick === "hold" ? api(`${base}/hold`, { body: { reason: note } })
    : pick === "resume" ? api(`${base}/resume`, { body: {} })
    : api(base, { method: "PATCH", body: { expectedTonnes: f.expectedTonnes, tolerancePct: f.tolerancePct, source: f.source, reference: f.reference || null,
      dueBy: f.dueBy || null, ...vesselBody(f), version: d.version } }),
  { success: pick === "finish" ? "Discharge completed" : pick === "signoff" ? "Difference signed off" : pick === "reopen" ? "Discharge open again" : pick === "cancel" ? "Discharge cancelled"
    : pick === "add" ? "Loads added" : pick === "hold" ? "Discharge on hold" : pick === "resume" ? "Discharge in progress again" : "Discharge changed", invalidate, onSuccess: onClose });
  const needsNote = pick === "finish" ? !d.nowWithin : pick !== "change" && pick !== "add" && pick !== "resume";
  const ok = pick === "add" ? chosen.length > 0 : pick === "change" ? toNumber(f.expectedTonnes) > 0 : !needsNote || note.trim().length >= (pick === "finish" ? 5 : 3);
  const titles = { finish: "Complete and compare", signoff: "Sign off the difference", reopen: "Send the discharge back", cancel: "Cancel the discharge", change: "Change the discharge",
    add: "Add loads", hold: "Put the discharge on hold", resume: "Resume discharging" };
  return (
    <Dialog open={!!pick} onOpenChange={(o) => !o && onClose()} title={pick ? titles[pick] : ""} className={pick === "add" ? "max-w-3xl" : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant={pick === "cancel" ? "danger" : "primary"} disabled={!ok} loading={act.isPending} onClick={() => act.mutate(undefined)}>
          {pick === "finish" ? "Complete" : pick === "signoff" ? "Sign off" : pick === "reopen" ? "Send back" : pick === "cancel" ? "Cancel discharge" : pick === "add" ? `Add ${chosen.length || ""} load${chosen.length === 1 ? "" : "s"}`
            : pick === "hold" ? "Put on hold" : pick === "resume" ? "Resume" : "Save"}</Button></>}>
      <div className="grid gap-4">
        {pick === "finish" || pick === "signoff" ? <Figures rows={[["Expected", tonnesOf(d.expectedTonnes)], ["Arrived", tonnesOf(d.receivedTonnes)], ["Loads", d.loads],
          ["Difference", `${tonnesOf(d.nowVarianceTonnes)} (${toNumber(d.nowVariancePct).toFixed(2)}%)`], ["Tolerance", `±${toNumber(d.tolerancePct).toFixed(2)}%`]]} /> : null}
        {pick === "finish" ? <p className={`text-[13px] ${d.nowWithin ? "text-good" : "text-warn"}`}>{d.nowWithin ? "Within the tolerance: the discharge is completed."
          : "Beyond the tolerance: say what happened. The operations supervisor signs off the difference."}</p> : null}
        {pick === "finish" && d.bookings ? <p className="text-[13px] text-muted">The trucks booked for it are done: a booking between loads is completed, one not yet gone is cancelled.
          A truck still out on a load must be weighed in first.</p> : null}
        {pick === "hold" ? <p className="text-[13px] text-muted">No truck goes out for it until it resumes (the vessel waits on a berth, the weather, the paperwork).
          Trucks already on the road come back, and their loads count.</p> : null}
        {pick === "resume" ? <p className="text-[13px] text-muted">Discharging goes on: the trucks booked for it can go out again.
          {d.holdReason ? ` It was on hold: ${d.holdReason}` : ""}</p> : null}
        {pick === "change" ? (
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Tonnes expected"><Input inputMode="decimal" value={f.expectedTonnes} onChange={(e) => setF({ ...f, expectedTonnes: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
            <Field label="Tolerance (%)"><Input inputMode="decimal" value={f.tolerancePct} onChange={(e) => setF({ ...f, tolerancePct: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
            <Field label="Where it comes from" className="sm:col-span-2"><Input value={f.source} onChange={(e) => setF({ ...f, source: e.target.value })} maxLength={200} /></Field>
            <Field label="Reference"><Input value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} maxLength={80} /></Field>
            <Field label="Due to finish"><Input type="date" value={f.dueBy} onChange={(e) => setF({ ...f, dueBy: e.target.value })} /></Field>
            <VesselFields value={f} onChange={(v) => setF({ ...f, ...v })} />
          </div>
        ) : null}
        {pick === "add" ? (
          <MiniTable rows={mine} pageSize={25} empty={unmatched.isLoading ? "Loading…" : `No ${d.itemName} received lately is on no discharge.`} cols={[
            { h: "", c: (u) => <input type="checkbox" aria-label={`Add ${u.load.ticketNo}`} checked={chosen.includes(u.load.ticketId)}
              onChange={(e) => setChosen(e.target.checked ? [...chosen, u.load.ticketId] : chosen.filter((x) => x !== u.load.ticketId))} /> },
            { h: "Weighing", c: (u) => <span className="font-mono text-[12.5px]">{u.load.ticketNo}</span> },
            { h: "Weighed", c: (u) => dateTime(u.load.weighedAt) },
            { h: "Truck", c: (u) => <span className="font-mono">{u.load.vehicleReg}</span> },
            { h: "Supplier", c: (u) => u.load.supplierName ?? "—" },
            { h: "Net", right: true, c: (u) => kg(u.load.netKg) },
          ]} />
        ) : null}
        {pick !== "change" && pick !== "add" && pick !== "resume" ? (
          <Field label={pick === "finish" ? (d.nowWithin ? "Note (optional)" : "What happened") : pick === "signoff" ? "Why the difference is accepted" : pick === "hold" ? "Why it is on hold" : "Why"}>
            <Textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} maxLength={pick === "hold" ? 300 : 1000} />
          </Field>
        ) : null}
      </div>
    </Dialog>
  );
}
