"use client";

import { Button, Card, dateTime, Dialog, EmptyState, Field, PageHeader, Textarea, toNumber } from "@pms/ui";
import { ArrowLeft, Fuel as FuelIcon, Plus } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import * as React from "react";
import { FuelBadge, FuelRequestDialog } from "@/components/fleet/fuel";
import { api, useAction, useApi } from "@/lib/api";
import { DRIVER, type DriverHome, type DriverTruck, type Fuel } from "@/lib/fleet";

function litres(v: string | null | undefined) {
  return v ? `${toNumber(v).toLocaleString("en-GH", { maximumFractionDigits: 1 })} L` : "—";
}

/** The driver's fuel on their phone: ask for fuel for a truck they drive, see where each request stands, withdraw one not yet issued. */
export default function DriverFuel() {
  const params = useSearchParams();
  const home = useApi<DriverHome>(`${DRIVER}/me`, undefined, { refetchInterval: 30_000 });
  const trucks = useApi<DriverTruck[]>(`${DRIVER}/trucks`);
  const preset = { vehicleId: params.get("truck") ?? undefined, appointmentId: params.get("trip") ?? undefined };
  const [asking, setAsking] = React.useState(!!preset.vehicleId);
  const [withdrawing, setWithdrawing] = React.useState<Fuel | null>(null);
  if (home.error?.problem.code === "NOT_LINKED") {
    return <><PageHeader eyebrow="Driver" title="Fuel" /><Card className="p-5 text-[14px] text-fg">{home.error.problem.detail}</Card></>;
  }
  const fuel = home.data?.fuel ?? [];
  const options = (trucks.data ?? []).map((t) => ({ id: t.id, label: `${t.reg_no} · ${t.fleet_no}`, odometerKm: t.odometer_km, tankLitres: t.tank_litres }));
  return (
    <div className="mx-auto max-w-xl">
      <Link href={preset.appointmentId ? `/driver/trips/${preset.appointmentId}` : "/driver"} className="mb-2 inline-flex items-center gap-1 text-[13px] text-muted">
        <ArrowLeft className="size-4" />{preset.appointmentId ? "Back to the trip" : "My trips"}
      </Link>
      <PageHeader eyebrow="Driver" title="Fuel" description="Ask for fuel, wait for the approval, then fill up at the pump."
        actions={<Button variant="primary" disabled={!options.length} onClick={() => setAsking(true)}><Plus />Ask for fuel</Button>} />
      {!home.data ? <p className="text-muted">Loading…</p> : !fuel.length ? (
        <Card><EmptyState icon={<FuelIcon />} title="No fuel asked for yet" description={options.length ? "Ask when the truck needs it." : "No truck is booked for you, so there is none to ask fuel for."} /></Card>
      ) : (
        <div className="grid gap-2.5">
          {fuel.map((r) => (
            <Card key={r.id} className="grid gap-1.5 p-4">
              <div className="flex items-start justify-between gap-3">
                <div>
                  <p className="text-[15px] font-semibold text-ink">{litres(r.approvedLitres ?? r.litres)} · {r.vehicleReg}</p>
                  <p className="font-mono text-[12px] text-faint">{r.requestNo}{r.apptNo ? ` · ${r.apptNo}` : ""}</p>
                </div>
                <FuelBadge status={r.status} />
              </div>
              <p className="text-[13px] text-fg">{r.reason}</p>
              <p className="text-[12.5px] text-muted">Asked {dateTime(r.requestedAt)} at {r.odometerKm.toLocaleString("en-GH")} km{r.station ? ` · ${r.station}` : ""}
                {r.odometerPhoto ? <> · <a className="font-medium text-accent" href={`/api/bff${DRIVER}/fuel/${r.id}/odometer-photo`} target="_blank" rel="noopener">odometer photo</a></> : null}</p>
              {r.status === "APPROVED" ? <p className="text-[13px] font-medium text-accent">Approved by {r.decidedName}{r.approvedLitres !== r.litres ? `: ${litres(r.approvedLitres)} of ${litres(r.litres)}` : ""}. Go to the pump.</p> : null}
              {r.status === "REJECTED" ? <p className="text-[13px] text-bad">Not approved by {r.decidedName}: {r.decisionNote}</p> : null}
              {r.status === "ISSUED" ? <p className="text-[13px] text-good">{litres(r.issuedLitres)} put in {dateTime(r.issuedAt)}{r.receiptNo ? `, receipt ${r.receiptNo}` : ""}</p> : null}
              {r.status === "CANCELLED" ? <p className="text-[12.5px] text-muted">Withdrawn: {r.cancelReason}</p> : null}
              {r.status === "PENDING" || r.status === "APPROVED" ? (
                <div><Button variant="ghost" size="sm" onClick={() => setWithdrawing(r)}>Withdraw</Button></div>
              ) : null}
            </Card>
          ))}
        </div>
      )}
      <FuelRequestDialog open={asking} onClose={() => setAsking(false)} endpoint={`${DRIVER}/fuel`} trucks={options} preset={preset} photoRequired />
      <Withdraw request={withdrawing} onClose={() => setWithdrawing(null)} />
    </div>
  );
}

function Withdraw({ request, onClose }: { request: Fuel | null; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (request) setReason(""); }, [request]);
  const act = useAction(() => api(`${DRIVER}/fuel/${request!.id}/cancel`, { body: { reason } }),
    { success: "Request withdrawn", invalidate: ["/api/v1/driver", "/api/v1/operations"], onSuccess: onClose });
  return (
    <Dialog open={!!request} onOpenChange={(o) => !o && onClose()} title={request ? `Withdraw ${request.requestNo}` : "Withdraw"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="danger" disabled={reason.trim().length < 3} loading={act.isPending}
        onClick={() => act.mutate(undefined)}>Withdraw</Button></>}>
      <Field label="Why"><Textarea rows={2} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} placeholder="Filled up at the depot instead" /></Field>
    </Dialog>
  );
}
