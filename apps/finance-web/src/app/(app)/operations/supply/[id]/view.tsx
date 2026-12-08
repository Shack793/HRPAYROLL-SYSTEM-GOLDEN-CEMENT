"use client";

import { Badge, Button, Card, CardHeader, date, dateTime, Dialog, Field, Input, Meter, MiniBars, PageHeader, Textarea, toNumber } from "@pms/ui";
import { ArrowLeft, CalendarCheck, Plus } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { ConfirmDialog, Figures, OpsBadge } from "@/components/operations/bits";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type DischargeDetail, DISCHARGE_STATUS, LOAD_HOW, SUPPLY, type Unmatched } from "@/lib/fleet";
import { useCan, useMe } from "@/lib/me";
import { decimalInput, kg, tonnesOf } from "@/lib/operations";

const invalidate = ["/api/v1/supply", "/api/v1/operations"];

/** One bulk discharge: what arrived against what was expected, its loads day by day, and the trucks booked for it. */
export default function DischargePage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const me = useMe();
  const detail = useApi<DischargeDetail>(`${SUPPLY}/discharges/${id}`, undefined, { refetchInterval: 30_000 });
  const [pick, setPick] = React.useState<null | "finish" | "signoff" | "reopen" | "cancel" | "change" | "add">(null);
  const [removing, setRemoving] = React.useState<string | null>(null);
  const d = detail.data?.discharge;
  if (!d) return <p className="p-6 text-muted">{detail.isError ? "This discharge can't be found." : "Loading…"}</p>;
  const manage = can("SUPPLY_MANAGE");
  const received = d.finalTonnes ?? d.receivedTonnes;
  const variance = d.varianceTonnes ?? d.nowVarianceTonnes;
  const pct = d.variancePct ?? d.nowVariancePct;
  const within = d.withinTolerance ?? d.nowWithin;
  const days = detail.data?.days ?? [];
  return (
    <>
      <Link href="/operations/supply" className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg"><ArrowLeft className="size-4" />Bulk discharges</Link>
      <PageHeader eyebrow={<span className="font-mono">{d.dischargeNo}</span>} title={`${d.itemName} from ${d.supplierName}`} description={`${d.source}${d.reference ? ` · ${d.reference}` : ""}`}
        actions={<div className="flex flex-wrap items-center gap-2">
          <Badge tone={DISCHARGE_STATUS[d.status][1]}>{DISCHARGE_STATUS[d.status][0]}</Badge>
          {d.status === "OPEN" && can("APPOINTMENTS_MANAGE") ? <Link href={`/operations/appointments?book=${d.id}`} className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-border px-3 text-[13px] font-medium hover:bg-surface-2"><CalendarCheck className="size-4" />Book a truck for it</Link> : null}
          {d.status === "OPEN" && manage ? <>
            {!d.loads && !d.bookings ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("cancel")}>Cancel</Button> : null}
            <Button onClick={() => setPick("add")}><Plus />Add loads</Button>
            <Button onClick={() => setPick("change")}>Change</Button>
            <Button variant="primary" onClick={() => setPick("finish")}>Finish and compare</Button>
          </> : null}
          {d.status === "AWAITING_SIGN_OFF" && can("OPERATIONS_APPROVE") && d.finishedBy !== me.id ? <Button variant="primary" onClick={() => setPick("signoff")}>Sign off the difference</Button> : null}
          {d.status === "AWAITING_SIGN_OFF" && (manage || can("OPERATIONS_APPROVE")) ? <Button onClick={() => setPick("reopen")}>Send back</Button> : null}
        </div>} />
      <div className="mb-5 grid gap-5 xl:grid-cols-[1fr_380px]">
        <Card className="grid gap-4 p-5">
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <Figure label="Expected" value={tonnesOf(d.expectedTonnes)} />
            <Figure label={d.finalTonnes ? "Arrived" : "Arrived so far"} value={tonnesOf(received)} />
            <Figure label="Difference" value={`${toNumber(variance) > 0 ? "+" : ""}${tonnesOf(variance)}`} sub={`${toNumber(pct) > 0 ? "+" : ""}${toNumber(pct).toFixed(2)}%`}
              tone={d.status === "OPEN" ? undefined : within ? "good" : "bad"} />
            <Figure label="Tolerance" value={`±${toNumber(d.tolerancePct).toFixed(2)}%`} />
          </div>
          <Meter value={Math.min(100, toNumber(d.progressPct))} />
          <p className={`text-[13px] ${d.status === "OPEN" ? "text-muted" : within ? "text-good" : "text-warn"}`}>
            {d.status === "OPEN" ? `${tonnesOf(d.remainingTonnes)} still to come. So far: ${d.comparison}` : `${d.dischargeNo} ${d.comparison.charAt(0).toLowerCase()}${d.comparison.slice(1)}`}
          </p>
          <Facts cols={4} items={[
            ["Loads", `${d.loads}${d.averageLoadTonnes ? ` · ${tonnesOf(d.averageLoadTonnes)} each on average` : ""}`], ["Trucks", d.trucks], ["Today", `${d.todayLoads} loads · ${tonnesOf(d.todayTonnes)}`],
            ["Last load", d.lastLoadAt ? dateTime(d.lastLoadAt) : "—"], ["Starts", date(d.startsOn)], ["Due to finish", d.dueBy ? date(d.dueBy) : "—"],
            ["Opened by", `${d.createdName}, ${date(d.createdAt)}`], ["Trucks booked now", d.bookings],
          ]} />
          {d.finishedAt ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[13px]">Finished by {d.finishedName}, {dateTime(d.finishedAt)}{d.finishNote ? `: ${d.finishNote}` : ""}</p> : null}
          {d.signedAt ? <p className="rounded-lg bg-good/5 px-3 py-2 text-[13px] text-good">Difference signed off by {d.signedName}, {dateTime(d.signedAt)}: {d.signNote}</p> : null}
          {d.cancelledAt ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[13px]">Cancelled by {d.cancelledName}, {dateTime(d.cancelledAt)}: {d.cancelReason}</p> : null}
          {d.note ? <p className="text-[13px] text-muted">{d.note}</p> : null}
        </Card>
        <Card>
          <CardHeader title="Tonnes day by day" />
          <div className="px-5 pb-5">{days.length ? <MiniBars data={days.map((x) => toNumber(x.tonnes))} labels={days.map((x) => date(x.day))} format={(v) => tonnesOf(v)} height={160} />
            : <p className="text-[13px] text-muted">No load yet.</p>}</div>
        </Card>
      </div>
      <Card className="mb-5 p-4">
        <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Loads ({detail.data?.loads.length ?? 0})</p>
        <MiniTable rows={detail.data?.loads} pageSize={25} empty="No load yet." cols={[
          { h: "Ticket", c: (l) => <div><p className="font-mono text-[12.5px] text-ink">{l.ticketNo}</p><p className="text-[11.5px] text-faint">{dateTime(l.weighedAt)}</p></div> },
          { h: "Truck", c: (l) => <div><p className="font-mono">{l.vehicleReg}</p><p className="text-[11.5px] text-faint">{l.companyTruck ? `Company${l.apptNo ? `, ${l.apptNo}` : ""}` : "Haulier"}{l.driverName ? ` · ${l.driverName}` : ""}</p></div> },
          { h: "Waybill", right: true, c: (l) => <div><p>{kg(l.waybillKg)}</p><p className="text-[11.5px] text-faint">{l.waybillNo ?? ""}</p></div> },
          { h: "Net", right: true, c: (l) => <span className={l.voidedAt ? "text-faint line-through" : "font-medium text-ink"}>{kg(l.netKg)}</span> },
          { h: "Against waybill", right: true, c: (l) => l.waybillKg && l.netKg ? <span className={Math.abs(toNumber(l.netKg) - toNumber(l.waybillKg)) / toNumber(l.waybillKg) > 0.005 ? "text-warn" : "text-muted"}>
            {toNumber(l.netKg) - toNumber(l.waybillKg) > 0 ? "+" : ""}{kg(toNumber(l.netKg) - toNumber(l.waybillKg))}</span> : "—" },
          { h: "Joined", c: (l) => <span className="text-[12px] text-muted">{l.voidedAt ? "Ticket voided: not counted" : LOAD_HOW[l.how ?? ""] ?? "—"}</span> },
          { h: "", c: (l) => d.status === "OPEN" && manage ? <Button size="sm" variant="ghost" onClick={() => setRemoving(l.ticketId)}>Take off</Button> : null },
        ]} />
      </Card>
      <Card className="p-4">
        <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Company trucks booked for it</p>
        <MiniTable rows={detail.data?.bookings} empty="No company truck booked for it." cols={[
          { h: "Booking", c: (b) => <Link className="font-mono text-[12.5px] text-accent hover:underline" href={`/operations/appointments?open=${b.id}`}>{b.apptNo}</Link> },
          { h: "Truck · driver", c: (b) => <span><span className="font-mono">{b.vehicleReg}</span><span className="block text-[11.5px] text-faint">{b.driverName}</span></span> },
          { h: "Loads", right: true, c: (b) => `${b.tripsDone} of ${b.tripsPlanned}` },
          { h: "Hours", c: (b) => <span className="text-[12px] text-muted">{dateTime(b.departAt)} to {dateTime(b.returnBy)}</span> },
          { h: "Status", c: (b) => <OpsBadge status={b.status} /> },
        ]} />
      </Card>
      <DischargeActions detail={detail.data!} pick={pick} onClose={() => setPick(null)} />
      <ConfirmDialog open={!!removing} onClose={() => setRemoving(null)} title="Take the load off this discharge" action="Take off" danger note="required" noteLabel="Why"
        onConfirm={(reason) => api(`${SUPPLY}/discharges/${d.id}/loads/${removing}/remove`, { body: { reason } }).then(() => detail.refetch())} />
    </>
  );
}

function Figure({ label, value, sub, tone }: { label: string; value: React.ReactNode; sub?: string; tone?: "good" | "bad" }) {
  return (
    <div>
      <p className="text-[12px] text-muted">{label}</p>
      <p className={`text-[20px] font-semibold tabular ${tone === "good" ? "text-good" : tone === "bad" ? "text-bad" : "text-ink"}`}>{value}</p>
      {sub ? <p className={`text-[12px] tabular ${tone === "good" ? "text-good" : tone === "bad" ? "text-bad" : "text-faint"}`}>{sub}</p> : null}
    </div>
  );
}

function DischargeActions({ detail, pick, onClose }: { detail: DischargeDetail; pick: null | "finish" | "signoff" | "reopen" | "cancel" | "change" | "add"; onClose: () => void }) {
  const d = detail.discharge;
  const base = `${SUPPLY}/discharges/${d.id}`;
  const [note, setNote] = React.useState("");
  const [f, setF] = React.useState({ expectedTonnes: "", tolerancePct: "", source: "", reference: "", dueBy: "" });
  const [chosen, setChosen] = React.useState<string[]>([]);
  const unmatched = useApi<Unmatched[]>(pick === "add" ? `${SUPPLY}/unmatched` : null, { days: 60 });
  const mine = (unmatched.data ?? []).filter((u) => u.load.itemId === d.itemId);
  React.useEffect(() => {
    setNote("");
    setChosen([]);
    setF({ expectedTonnes: String(toNumber(d.expectedTonnes)), tolerancePct: String(toNumber(d.tolerancePct)), source: d.source, reference: d.reference ?? "", dueBy: d.dueBy ?? "" });
  }, [pick]); // eslint-disable-line react-hooks/exhaustive-deps
  const act = useAction(() => pick === "finish" ? api(`${base}/finish`, { body: { note: note || null } })
    : pick === "signoff" ? api(`${base}/sign-off`, { body: { note } })
    : pick === "reopen" ? api(`${base}/reopen`, { body: { reason: note } })
    : pick === "cancel" ? api(`${base}/cancel`, { body: { reason: note } })
    : pick === "add" ? api(`${base}/loads`, { body: { ticketIds: chosen } })
    : api(base, { method: "PATCH", body: { expectedTonnes: f.expectedTonnes, tolerancePct: f.tolerancePct, source: f.source, reference: f.reference || null, dueBy: f.dueBy || null, version: d.version } }),
  { success: pick === "finish" ? "Discharge finished" : pick === "signoff" ? "Difference signed off" : pick === "reopen" ? "Discharge open again" : pick === "cancel" ? "Discharge cancelled"
    : pick === "add" ? "Loads added" : "Discharge changed", invalidate, onSuccess: onClose });
  const needsNote = pick === "finish" ? !d.nowWithin : pick !== "change" && pick !== "add";
  const ok = pick === "add" ? chosen.length > 0 : pick === "change" ? toNumber(f.expectedTonnes) > 0 : !needsNote || note.trim().length >= (pick === "finish" ? 5 : 3);
  const titles = { finish: "Finish and compare", signoff: "Sign off the difference", reopen: "Send the discharge back", cancel: "Cancel the discharge", change: "Change the discharge", add: "Add loads" };
  return (
    <Dialog open={!!pick} onOpenChange={(o) => !o && onClose()} title={pick ? titles[pick] : ""} className={pick === "add" ? "max-w-3xl" : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant={pick === "cancel" ? "danger" : "primary"} disabled={!ok} loading={act.isPending} onClick={() => act.mutate(undefined)}>
          {pick === "finish" ? "Finish" : pick === "signoff" ? "Sign off" : pick === "reopen" ? "Send back" : pick === "cancel" ? "Cancel discharge" : pick === "add" ? `Add ${chosen.length || ""} load${chosen.length === 1 ? "" : "s"}` : "Save"}</Button></>}>
      <div className="grid gap-4">
        {pick === "finish" || pick === "signoff" ? <Figures rows={[["Expected", tonnesOf(d.expectedTonnes)], ["Arrived", tonnesOf(d.receivedTonnes)], ["Loads", d.loads],
          ["Difference", `${tonnesOf(d.nowVarianceTonnes)} (${toNumber(d.nowVariancePct).toFixed(2)}%)`], ["Tolerance", `±${toNumber(d.tolerancePct).toFixed(2)}%`]]} /> : null}
        {pick === "finish" ? <p className={`text-[13px] ${d.nowWithin ? "text-good" : "text-warn"}`}>{d.nowWithin ? "Within the tolerance: the discharge is finished."
          : "Beyond the tolerance: say what happened. The operations supervisor signs off the difference."}</p> : null}
        {pick === "change" ? (
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Tonnes expected"><Input inputMode="decimal" value={f.expectedTonnes} onChange={(e) => setF({ ...f, expectedTonnes: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
            <Field label="Tolerance (%)"><Input inputMode="decimal" value={f.tolerancePct} onChange={(e) => setF({ ...f, tolerancePct: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
            <Field label="Where it comes from" className="sm:col-span-2"><Input value={f.source} onChange={(e) => setF({ ...f, source: e.target.value })} maxLength={200} /></Field>
            <Field label="Reference"><Input value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} maxLength={80} /></Field>
            <Field label="Due to finish"><Input type="date" value={f.dueBy} onChange={(e) => setF({ ...f, dueBy: e.target.value })} /></Field>
          </div>
        ) : null}
        {pick === "add" ? (
          <MiniTable rows={mine} pageSize={25} empty={unmatched.isLoading ? "Loading…" : `No ${d.itemName} received lately is on no discharge.`} cols={[
            { h: "", c: (u) => <input type="checkbox" aria-label={`Add ${u.load.ticketNo}`} checked={chosen.includes(u.load.ticketId)}
              onChange={(e) => setChosen(e.target.checked ? [...chosen, u.load.ticketId] : chosen.filter((x) => x !== u.load.ticketId))} /> },
            { h: "Ticket", c: (u) => <span className="font-mono text-[12.5px]">{u.load.ticketNo}</span> },
            { h: "Weighed", c: (u) => dateTime(u.load.weighedAt) },
            { h: "Truck", c: (u) => <span className="font-mono">{u.load.vehicleReg}</span> },
            { h: "Supplier", c: (u) => u.load.supplierName ?? "—" },
            { h: "Net", right: true, c: (u) => kg(u.load.netKg) },
          ]} />
        ) : null}
        {pick !== "change" && pick !== "add" ? (
          <Field label={pick === "finish" ? (d.nowWithin ? "Note (optional)" : "What happened") : pick === "signoff" ? "Why the difference is accepted" : "Why"}>
            <Textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} maxLength={1000} />
          </Field>
        ) : null}
      </div>
    </Dialog>
  );
}
