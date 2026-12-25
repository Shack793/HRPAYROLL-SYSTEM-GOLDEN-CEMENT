"use client";

import { Badge, Button, Card, CardHeader, date, dateTime, Meter, MiniBars, PageHeader, toNumber } from "@pms/ui";
import { ArrowLeft, CalendarCheck, Pause, Play, Plus } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { DischargeActions, type DischargePick, StatusSteps } from "@/components/fleet/discharge";
import { vesselLine } from "@/components/fleet/vessel";
import { ConfirmDialog, OpsBadge } from "@/components/operations/bits";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useApi } from "@/lib/api";
import { type DischargeDetail, DISCHARGE_STATUS, LOAD_HOW, SUPPLY } from "@/lib/fleet";
import { useCan, useMe } from "@/lib/me";
import { kg, tonnesOf } from "@/lib/operations";

/** One bulk discharge: what arrived against what was expected, its loads day by day, and the trucks booked for it. */
export default function DischargePage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const me = useMe();
  const detail = useApi<DischargeDetail>(`${SUPPLY}/discharges/${id}`, undefined, { refetchInterval: 30_000 });
  const [pick, setPick] = React.useState<DischargePick>(null);
  const [removing, setRemoving] = React.useState<string | null>(null);
  const d = detail.data?.discharge;
  if (!d) return <p className="p-6 text-muted">{detail.isError ? "This discharge can't be found." : "Loading…"}</p>;
  const manage = can("SUPPLY_MANAGE");
  // The appointments officer runs the trucks for it: they change, hold, resume and complete it too.
  const run = manage || can("APPOINTMENTS_MANAGE");
  const pause = run || can("OPERATIONS_APPROVE");
  const live = d.status === "OPEN" || d.status === "ON_HOLD";
  const vessel = vesselLine(d);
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
          {live && run && !d.loads && !d.bookings ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("cancel")}>Cancel</Button> : null}
          {live && manage ? <Button onClick={() => setPick("add")}><Plus />Add loads</Button> : null}
          {live && run ? <Button onClick={() => setPick("change")}>Change</Button> : null}
          {d.status === "OPEN" && pause ? <Button onClick={() => setPick("hold")}><Pause />Put on hold</Button> : null}
          {d.status === "ON_HOLD" && pause ? <Button onClick={() => setPick("resume")}><Play />Resume</Button> : null}
          {live && run ? <Button variant="primary" onClick={() => setPick("finish")}>Complete and compare</Button> : null}
          {d.status === "AWAITING_SIGN_OFF" && can("OPERATIONS_APPROVE") && d.finishedBy !== me.id ? <Button variant="primary" onClick={() => setPick("signoff")}>Sign off the difference</Button> : null}
          {d.status === "AWAITING_SIGN_OFF" && (manage || can("OPERATIONS_APPROVE")) ? <Button onClick={() => setPick("reopen")}>Send back</Button> : null}
        </div>} />
      <StatusSteps status={d.status} />
      {d.status === "ON_HOLD" ? <p className="mb-4 rounded-lg border border-warn/30 bg-warn/5 px-3 py-2 text-[13px] text-warn">
        On hold{d.heldName ? ` by ${d.heldName}` : ""}{d.heldAt ? `, ${dateTime(d.heldAt)}` : ""}{d.holdReason ? `: ${d.holdReason.replace(/[.\s]+$/, "")}` : ""}. No truck goes out for it until it resumes; loads already on the road still count.</p> : null}
      <div className="mb-5 grid gap-5 xl:grid-cols-[1fr_380px]">
        <Card className="grid gap-4 p-5">
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <Figure label="Expected" value={tonnesOf(d.expectedTonnes)} />
            <Figure label={d.finalTonnes ? "Arrived" : "Arrived so far"} value={tonnesOf(received)} />
            <Figure label="Difference" value={`${toNumber(variance) > 0 ? "+" : ""}${tonnesOf(variance)}`} sub={`${toNumber(pct) > 0 ? "+" : ""}${toNumber(pct).toFixed(2)}%`}
              tone={live ? undefined : within ? "good" : "bad"} />
            <Figure label="Tolerance" value={`±${toNumber(d.tolerancePct).toFixed(2)}%`} />
          </div>
          <Meter value={Math.min(100, toNumber(d.progressPct))} />
          <p className={`text-[13px] ${live ? "text-muted" : within ? "text-good" : "text-warn"}`}>
            {live ? `${tonnesOf(d.remainingTonnes)} still to come. So far: ${d.comparison}` : `${d.dischargeNo} ${d.comparison.charAt(0).toLowerCase()}${d.comparison.slice(1)}`}
          </p>
          <Facts cols={4} items={[
            ["Loads", `${d.loads}${d.averageLoadTonnes ? ` · ${tonnesOf(d.averageLoadTonnes)} each on average` : ""}`], ["Trucks", d.trucks], ["Today", `${d.todayLoads} loads · ${tonnesOf(d.todayTonnes)}`],
            ["Last load", d.lastLoadAt ? dateTime(d.lastLoadAt) : "—"], ["Starts", date(d.startsOn)], ["Due to finish", d.dueBy ? date(d.dueBy) : "—"],
            ["Opened by", `${d.createdName}, ${date(d.createdAt)}`], ["Trucks booked now", d.bookings],
          ]} />
          {vessel ? <Facts cols={4} items={[["Vessel", d.vesselName ?? "—"], ["Voyage", d.voyageNo ?? "—"], ["Bill of lading", d.billOfLading ?? "—"],
            ["Port and berth", d.portBerth ?? "—"], ["Arrived", d.vesselArrivedOn ? date(d.vesselArrivedOn) : "—"]]} /> : null}
          {d.finishedAt ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[13px]">Completed by {d.finishedName}, {dateTime(d.finishedAt)}{d.finishNote ? `: ${d.finishNote}` : ""}</p> : null}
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
          { h: "Weighing", sort: (l) => l.weighedAt, c: (l) => <div><p className="font-mono text-[12.5px] text-ink">{l.ticketNo}</p><p className="text-[11.5px] text-faint">{dateTime(l.weighedAt)}</p></div> },
          { h: "Truck", sort: (l) => l.vehicleReg, c: (l) => <div><p className="font-mono">{l.vehicleReg}</p><p className="text-[11.5px] text-faint">{l.companyTruck ? `Company${l.apptNo ? `, ${l.apptNo}` : ""}` : "Haulier"}</p></div> },
          { h: "Driver", sort: (l) => l.driverName, c: (l) => l.driverName ?? <span className="text-faint">—</span> },
          { h: "Waybill", right: true, sort: (l) => toNumber(l.waybillKg), c: (l) => <div><p>{kg(l.waybillKg)}</p><p className="text-[11.5px] text-faint">{l.waybillNo ?? ""}</p></div> },
          { h: "Net", right: true, sort: (l) => toNumber(l.netKg), c: (l) => <span className={l.voidedAt ? "text-faint line-through" : "font-medium text-ink"}>{kg(l.netKg)}</span> },
          { h: "Against waybill", right: true, c: (l) => l.waybillKg && l.netKg ? <span className={Math.abs(toNumber(l.netKg) - toNumber(l.waybillKg)) / toNumber(l.waybillKg) > 0.005 ? "text-warn" : "text-muted"}>
            {toNumber(l.netKg) - toNumber(l.waybillKg) > 0 ? "+" : ""}{kg(toNumber(l.netKg) - toNumber(l.waybillKg))}</span> : "—" },
          { h: "Joined", c: (l) => <span className="text-[12px] text-muted">{l.voidedAt ? "Weighing voided: not counted" : LOAD_HOW[l.how ?? ""] ?? "—"}</span> },
          { h: "", c: (l) => live && manage ? <Button size="sm" variant="ghost" onClick={() => setRemoving(l.ticketId)}>Take off</Button> : null },
        ]} />
      </Card>
      <Card className="p-4">
        <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Company trucks booked for it</p>
        <MiniTable rows={detail.data?.bookings} empty="No company truck booked for it." cols={[
          { h: "Booking", sort: (b) => b.apptNo, c: (b) => <Link className="font-mono text-[12.5px] text-accent hover:underline" href={`/operations/appointments?open=${b.id}`}>{b.apptNo}</Link> },
          { h: "Truck", sort: (b) => b.vehicleReg, c: (b) => <span className="font-mono">{b.vehicleReg}</span> },
          { h: "Driver", sort: (b) => b.driverName, c: (b) => b.driverName },
          { h: "Loads", right: true, sort: (b) => b.tripsDone, c: (b) => `${b.tripsDone} of ${b.tripsPlanned}` },
          { h: "Hours", sort: (b) => b.departAt, c: (b) => <span className="text-[12px] text-muted">{dateTime(b.departAt)} to {dateTime(b.returnBy)}</span> },
          { h: "Status", sort: (b) => b.status, c: (b) => <OpsBadge status={b.status} /> },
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
