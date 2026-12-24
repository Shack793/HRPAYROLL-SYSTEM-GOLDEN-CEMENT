"use client";

import { Badge, Button, Card, date, dateTime, PageHeader, toNumber } from "@pms/ui";
import { ArrowLeft, CalendarCheck, Pause, Play, Ship } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { WeightBar } from "@/components/fleet/bulk-booking";
import { DischargeActions, type DischargePick, StatusSteps } from "@/components/fleet/discharge";
import { vesselLine } from "@/components/fleet/vessel";
import { OpsBadge } from "@/components/operations/bits";
import { Facts, MiniTable } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { BULK_KIND, BULK_STATUS, type BulkDetail, type DischargeDetail, DISCHARGE_STATUS, SUPPLY } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { OPS, tonnesOf } from "@/lib/operations";

/**
 * One bulk booking: each truck's booking, every weighing of its trucks, and the collective weight against what is expected.
 * For a vessel's discharge, its status too (in progress, on hold, completed): completing it completes the trucks' bookings.
 */
export default function BulkBookingPage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const detail = useApi<BulkDetail>(`${OPS}/bulk-bookings/${id}`, undefined, { refetchInterval: 30_000 });
  const b = detail.data?.bulk;
  const raw = b?.purpose === "RAW_MATERIAL_PICKUP";
  // Supply's discharge: who may read it, change its status and open its page.
  const reads = can("SUPPLY_MANAGE") || can("OPERATIONS_OVERSIGHT") || can("OPERATIONS_APPROVE") || can("APPOINTMENTS_MANAGE");
  const discharge = useApi<DischargeDetail>(raw && b?.dischargeId && reads ? `${SUPPLY}/discharges/${b.dischargeId}` : null, undefined, { refetchInterval: 30_000 });
  const [pick, setPick] = React.useState<DischargePick>(null);
  const weighed = React.useMemo(() => {
    const by = new Map<string, { loads: number; tonnes: number }>();
    for (const w of detail.data?.weighings ?? []) {
      const t = by.get(w.vehicleReg) ?? { loads: 0, tonnes: 0 };
      by.set(w.vehicleReg, { loads: t.loads + 1, tonnes: t.tonnes + toNumber(w.tonnes) });
    }
    return by;
  }, [detail.data?.weighings]);
  if (!b) return <p className="p-6 text-muted">{detail.isError ? "This bulk booking can't be found." : "Loading…"}</p>;
  const d = discharge.data?.discharge;
  const live = d?.status === "OPEN" || d?.status === "ON_HOLD";
  const run = can("SUPPLY_MANAGE") || can("APPOINTMENTS_MANAGE");
  const pause = run || can("OPERATIONS_APPROVE");
  const supplyPage = can("SUPPLY_MANAGE") || can("OPERATIONS_OVERSIGHT") || can("OPERATIONS_APPROVE") || can("APPOINTMENTS_MANAGE");
  const vessel = vesselLine(b);
  const destination = detail.data?.bookings.find((a) => a.destination)?.destination;
  return (
    <>
      <Link href="/operations/bulk" className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg"><ArrowLeft className="size-4" />Bulk bookings</Link>
      <PageHeader eyebrow={<span className="font-mono">{b.bulkNo} · {BULK_KIND[b.purpose]}</span>}
        title={raw ? `${b.itemName ?? "Raw material"} from ${b.supplierName ?? "the supplier"}` : `${b.orderNo} for ${b.customerName}`}
        description={raw ? vessel ?? b.source ?? undefined : [b.itemName, destination ? `to ${destination}` : null].filter(Boolean).join(" · ") || undefined}
        actions={<div className="flex flex-wrap items-center gap-2">
          <Badge tone={BULK_STATUS[b.status][1]}>{BULK_STATUS[b.status][0]}</Badge>
          {raw && b.dischargeId && supplyPage ? <Button asChild><Link href={`/operations/supply/${b.dischargeId}`}><Ship />{b.dischargeNo}</Link></Button> : null}
          {d?.status === "OPEN" && pause ? <Button onClick={() => setPick("hold")}><Pause />Put on hold</Button> : null}
          {d?.status === "ON_HOLD" && pause ? <Button onClick={() => setPick("resume")}><Play />Resume</Button> : null}
          {live && run ? <Button variant="primary" onClick={() => setPick("finish")}>Complete the discharge</Button> : null}
        </div>} />
      {d ? <StatusSteps status={d.status} /> : null}
      {d?.status === "ON_HOLD" ? <p className="mb-4 rounded-lg border border-warn/30 bg-warn/5 px-3 py-2 text-[13px] text-warn">
        {d.dischargeNo} is on hold{d.holdReason ? `: ${d.holdReason.replace(/[.\s]+$/, "")}` : ""}. No truck goes out for it until it resumes.</p> : null}
      <div className="mb-5 grid gap-5 xl:grid-cols-[1fr_380px]">
        <Card className="grid gap-4 p-5">
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <Figure label="Collective weight" value={tonnesOf(b.tonnes)} sub={`${b.weighings} weighing${b.weighings === 1 ? "" : "s"} of its trucks`} />
            <Figure label={raw ? "On the bill of lading" : "Ordered"} value={b.expectedTonnes ? tonnesOf(b.expectedTonnes) : "—"}
              sub={b.expectedTonnes ? `${Math.round(toNumber(b.tonnes) / Math.max(0.001, toNumber(b.expectedTonnes)) * 100)}% in` : undefined} />
            <Figure label="Loads" value={`${b.loadsDone} of ${b.loadsPlanned}`} sub={raw ? `${b.loadsPerTruck} per truck` : "One delivery per truck"} />
            <Figure label="Trucks" value={b.bookings - b.cancelled} sub={`${b.active} on it · ${b.completed} done${b.cancelled ? ` · ${b.cancelled} cancelled` : ""}`} />
          </div>
          {b.expectedTonnes ? <WeightBar tonnes={b.tonnes} expected={b.expectedTonnes} /> : null}
          {raw && b.dischargeTonnes !== null ? <p className="text-[13px] text-muted">
            The whole discharge, every truck's loads (the supplier's too): {tonnesOf(b.dischargeTonnes)}{b.expectedTonnes ? ` of ${tonnesOf(b.expectedTonnes)}` : ""}.</p> : null}
          <Facts cols={4} items={[
            ["Leave", dateTime(b.departAt)], ["Due back", dateTime(b.returnBy)], ["Last weighing", b.lastWeighedAt ? dateTime(b.lastWeighedAt) : "—"],
            ["Booked by", `${b.createdName}, ${date(b.createdAt)}`],
            ...(raw ? [["Discharge", b.dischargeNo ? `${b.dischargeNo} · ${b.dischargeStatus ? DISCHARGE_STATUS[b.dischargeStatus][0] : ""}` : "—"],
              ["Vessel", b.vesselName ?? "—"], ["Voyage", b.voyageNo ?? "—"], ["Bill of lading", b.billOfLading ?? "—"], ["Port and berth", b.portBerth ?? "—"],
              ["Vessel arrived", b.vesselArrivedOn ? date(b.vesselArrivedOn) : "—"]] as [string, React.ReactNode][]
              : [["Order", `${b.orderNo} · ${b.customerName}`], ["Product", b.itemName ?? "—"], ["Deliver to", destination ?? "—"]] as [string, React.ReactNode][]),
          ]} />
          {b.note ? <p className="text-[13px] text-muted">{b.note}</p> : null}
        </Card>
        <Card className="p-4">
          <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Weight by truck</p>
          <MiniTable rows={(detail.data?.bookings ?? []).filter((a) => a.status !== "CANCELLED" && a.status !== "REPLACED")} empty="No truck." pageSize={15} cols={[
            { h: "Truck", sort: (a) => a.vehicleReg, c: (a) => <span className="font-mono">{a.vehicleReg}</span> },
            { h: "Loads", right: true, sort: (a) => weighed.get(a.vehicleReg)?.loads ?? 0, c: (a) => weighed.get(a.vehicleReg)?.loads ?? 0 },
            { h: "Tonnes", right: true, sort: (a) => weighed.get(a.vehicleReg)?.tonnes ?? 0, c: (a) => <span className="font-medium text-ink">{tonnesOf(weighed.get(a.vehicleReg)?.tonnes ?? 0)}</span> },
          ]} />
        </Card>
      </div>
      <Card className="mb-5 p-4">
        <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Its trucks ({detail.data?.bookings.length ?? 0})</p>
        <MiniTable rows={detail.data?.bookings} pageSize={30} empty="No truck booked." cols={[
          { h: "Booking", sort: (a) => a.apptNo, c: (a) => <Link className="font-mono text-[12.5px] text-accent hover:underline" href={`/operations/appointments?open=${a.id}`}>{a.apptNo}</Link> },
          { h: "Truck", sort: (a) => a.vehicleReg, c: (a) => <span className="font-mono">{a.vehicleReg}</span> },
          { h: "Driver", sort: (a) => a.driverName, c: (a) => <span>{a.driverName}{a.driverPhone ? <span className="block text-[11.5px] text-faint">{a.driverPhone}</span> : null}</span> },
          { h: raw ? "Material" : "Product", sort: (a) => (raw ? a.itemCode : b.itemName) ?? "", c: (a) => (raw ? b.itemName ?? a.itemCode : b.itemName) ?? "—" },
          { h: "Loads", right: true, sort: (a) => a.tripsDone, c: (a) => raw ? `${a.tripsDone} of ${a.tripsPlanned}` : a.deliveredAt || a.status === "COMPLETED" ? "Delivered" : "—" },
          { h: "Left · back", sort: (a) => a.departedAt ?? "", c: (a) => <span className="text-[12px] text-muted">{a.departedAt ? dateTime(a.departedAt) : "Not yet"}{a.returnedAt ? ` · ${dateTime(a.returnedAt)}` : ""}</span> },
          { h: "Status", sort: (a) => a.status, c: (a) => <OpsBadge status={a.status} /> },
        ]} />
        {can("APPOINTMENTS_MANAGE") ? <p className="mt-3 text-[12.5px] text-muted"><CalendarCheck className="mr-1 inline size-3.5" />Each truck's booking is changed, extended or cancelled on its own, from Truck appointments.</p> : null}
      </Card>
      <Card className="p-4">
        <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Weighings ({detail.data?.weighings.length ?? 0})</p>
        <MiniTable rows={detail.data?.weighings} pageSize={25} empty="None of its trucks has been weighed yet." cols={[
          { h: "Weighing", sort: (w) => w.weighedAt, c: (w) => <div><p className="font-mono text-[12.5px] text-ink">{w.ticketNo}</p><p className="text-[11.5px] text-faint">{dateTime(w.weighedAt)}</p></div> },
          { h: "Truck", sort: (w) => w.vehicleReg, c: (w) => <span className="font-mono">{w.vehicleReg}</span> },
          { h: "Driver", sort: (w) => w.driverName, c: (w) => w.driverName ?? <span className="text-faint">—</span> },
          { h: raw ? "Material" : "Product", sort: (w) => w.material, c: (w) => w.material ?? "—" },
          { h: "Booking", sort: (w) => w.apptNo, c: (w) => <span className="font-mono text-[12.5px]">{w.apptNo ?? "—"}</span> },
          { h: "Tonnes", right: true, sort: (w) => toNumber(w.tonnes), c: (w) => <span className="font-medium text-ink">{tonnesOf(w.tonnes)}</span> },
        ]} />
      </Card>
      {discharge.data ? <DischargeActions detail={discharge.data} pick={pick} onClose={() => setPick(null)} /> : null}
    </>
  );
}

function Figure({ label, value, sub }: { label: string; value: React.ReactNode; sub?: string }) {
  return (
    <div>
      <p className="text-[12px] text-muted">{label}</p>
      <p className="text-[20px] font-semibold tabular text-ink">{value}</p>
      {sub ? <p className="text-[12px] tabular text-faint">{sub}</p> : null}
    </div>
  );
}
