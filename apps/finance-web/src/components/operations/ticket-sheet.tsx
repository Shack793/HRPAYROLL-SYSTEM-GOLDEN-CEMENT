"use client";

import { Button, dateTime, Field, Input, Sheet, Skeleton, Textarea, toNumber } from "@pms/ui";
import { Flag, TriangleAlert } from "lucide-react";
import * as React from "react";
import { ConfirmDialog, DecideButtons, DecideDialog, OpsBadge } from "@/components/operations/bits";
import { Facts } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { decimalInput, kg, OPS, TICKET_KIND, type Ticket, type TicketDetail, tonnesOf } from "@/lib/operations";

const IN_PROGRESS = ["OPEN", "HELD", "AWAITING_OFFLOAD"];

/** Net weight once both weighings are in: a supplier truck leaves lighter, a company truck comes back heavier. */
export function netFrom(t: Ticket, second: number): number {
  return t.kind === "SUPPLIER_DELIVERY" ? toNumber(t.firstKg) - second : second - toNumber(t.firstKg);
}

type Step = null | "second" | "offload" | "flag" | "correction" | "approve" | "cancel";

/** One weighbridge ticket: both weighings, the offload, any flag and corrections, and what the reader may do next. */
export function TicketSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const detail = useApi<TicketDetail>(id ? `${OPS}/weighbridge/tickets/${id}` : null);
  const [pick, setPick] = React.useState<Step>(null);
  const [decide, setDecide] = React.useState<{ id: string; v: "approve" | "decline" } | null>(null);
  const t = detail.data?.ticket;
  const base = `${OPS}/weighbridge/tickets/${id}`;
  const invalidate = ["/api/v1/operations"];

  const offload = useAction((note: string) => api(`${base}/offload`, { body: { note: note || null } }), { success: "Offload confirmed", invalidate });
  const closeFlag = useAction((note: string) => api(`${base}/flag/close`, { body: { note } }), { success: "Flag closed", invalidate });
  const approve = useAction((note: string) => api(`${base}/approve`, { body: { note: note || null } }), { success: "Ticket approved", invalidate });
  const cancel = useAction((note: string) => api(`${base}/cancel`, { body: { note } }), { success: "Ticket cancelled", invalidate });
  const decideCorrection = useAction((a: { id: string; approve: boolean; note: string }) =>
    api(`${OPS}/weighbridge/corrections/${a.id}/decide`, { body: { approve: a.approve, note: a.note || null } }),
  { success: (_o, a) => a.approve ? "Correction approved: stock updated" : "Correction declined", invalidate });

  const inProgress = !!t && IN_PROGRESS.includes(t.status);
  const canOffload = !!t && can("RAW_MATERIALS_MANAGE") && inProgress && !t.offloadBy && !(t.kind === "FLEET_PICKUP" && !t.netKg);
  const pendingCorrection = detail.data?.corrections.some((c) => c.status === "PENDING");
  const correction = detail.data?.corrections.find((c) => c.id === decide?.id);

  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl"
      title={t ? <span className="font-mono">{t.ticketNo}</span> : "Ticket"}
      subtitle={t ? `${TICKET_KIND[t.kind]} · ${t.vehicleReg} · ${t.itemName}` : undefined}
      actions={t ? <OpsBadge status={t.status} context={t.kind === "FLEET_PICKUP" ? "trip" : undefined} /> : null}>
      {!t ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          {t.holdReason && t.status === "HELD" ? (
            <p className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad"><TriangleAlert className="mt-0.5 size-4 shrink-0" />{t.holdReason}</p>
          ) : null}
          {t.flag ? (
            <div className="rounded-lg border border-warn/30 bg-warn-soft px-3 py-2 text-[13px] text-warn">
              <p className="flex items-start gap-2"><Flag className="mt-0.5 size-4 shrink-0" />{t.flag}</p>
              {t.flagClosedAt ? <p className="mt-1 text-[12px] text-muted">Closed by {t.flagClosedName} on {dateTime(t.flagClosedAt)}{t.flagNote ? `: ${t.flagNote}` : ""}</p> : null}
            </div>
          ) : null}

          <Facts cols={3} items={[
            ["Truck", <span key="r" className="font-mono">{t.vehicleReg}</span>],
            ["Driver", t.driverName ? `${t.driverName}${t.driverPhone ? ` · ${t.driverPhone}` : ""}` : null],
            [t.kind === "FLEET_PICKUP" ? "Collected from" : "Supplier", t.supplierName],
            ["Material", t.itemName],
            [t.kind === "FLEET_PICKUP" ? "Appointment" : "Waybill", t.kind === "FLEET_PICKUP" ? t.apptNo : t.waybillNo ? `${t.waybillNo}${t.waybillKg ? ` · ${kg(t.waybillKg)}` : ""}` : null],
            ["Received into stock", t.receivedKg ? `${kg(t.receivedKg)} (${tonnesOf(toNumber(t.receivedKg) / 1000)})` : null],
          ]} />

          <section className="grid gap-2">
            <h3 className="text-[13px] font-semibold text-ink">Weighings</h3>
            <div className="overflow-hidden rounded-xl border border-border">
              <table className="w-full text-[13px]">
                <thead className="bg-surface-2 text-left text-[12px] text-muted">
                  <tr><th className="px-3 py-2 font-medium">Weighing</th><th className="px-3 py-2 text-right font-medium">Weight</th><th className="px-3 py-2 font-medium">When</th><th className="px-3 py-2 font-medium">Taken by</th></tr>
                </thead>
                <tbody className="divide-y divide-border">
                  <tr>
                    <td className="px-3 py-2">{t.kind === "FLEET_PICKUP" ? (t.tareSource === "STORED" ? "Loaded on return" : "Empty, leaving") : "Loaded, arriving"}</td>
                    <td className="px-3 py-2 text-right font-semibold tabular">{kg(t.firstKg)}</td>
                    <td className="px-3 py-2 text-muted">{dateTime(t.firstAt)}{t.firstSource === "MANUAL" ? " · typed" : ""}</td>
                    <td className="px-3 py-2 text-muted">{t.firstName}</td>
                  </tr>
                  {t.secondKg ? (
                    <tr>
                      <td className="px-3 py-2">{t.kind === "FLEET_PICKUP" ? "Loaded, back" : "Empty, leaving"}</td>
                      <td className="px-3 py-2 text-right font-semibold tabular">{kg(t.secondKg)}</td>
                      <td className="px-3 py-2 text-muted">{dateTime(t.secondAt)}{t.secondSource === "MANUAL" ? " · typed" : ""}</td>
                      <td className="px-3 py-2 text-muted">{t.secondName}</td>
                    </tr>
                  ) : t.tareSource === "STORED" ? (
                    <tr><td className="px-3 py-2">Stored empty weight</td><td className="px-3 py-2 text-right font-semibold tabular">{kg(t.tareKg)}</td><td className="px-3 py-2 text-muted" colSpan={2}>From the fleet register</td></tr>
                  ) : (
                    <tr><td className="px-3 py-2 text-muted" colSpan={4}>{t.kind === "FLEET_PICKUP" ? "Out collecting. Weighed again when it comes back loaded." : "On site. Weighed again empty on the way out."}</td></tr>
                  )}
                </tbody>
                {t.netKg ? (
                  <tfoot className="bg-surface-2 text-[13px]">
                    <tr><td className="px-3 py-2 font-medium">Gross {kg(t.grossKg)} − tare {kg(t.tareKg)}</td><td className="px-3 py-2 text-right font-semibold tabular text-ink">{kg(t.netKg)}</td><td className="px-3 py-2 text-muted" colSpan={2}>net, {tonnesOf(toNumber(t.netKg) / 1000)}</td></tr>
                  </tfoot>
                ) : null}
              </table>
            </div>
            {t.waybillDiffKg ? (
              <p className={t.waybillAlert ? "text-[12.5px] font-medium text-bad" : "text-[12.5px] text-muted"}>
                {toNumber(t.waybillDiffKg) === 0 ? "Matches the waybill." : `${kg(Math.abs(toNumber(t.waybillDiffKg)))} ${toNumber(t.waybillDiffKg) > 0 ? "more" : "less"} than the waybill (${String(t.waybillDiffPct).replace(/^-/, "")}%)${t.waybillAlert ? ", outside the tolerance" : ""}.`}
              </p>
            ) : null}
          </section>

          <Facts cols={3} items={[
            ["Offload", t.offloadAt ? `${t.offloadName}, ${dateTime(t.offloadAt)}` : "Not confirmed yet"],
            ["Offload note", t.offloadNote],
            [t.cancelledAt ? "Cancelled" : "Approved", t.cancelledAt ? `${t.cancelledName}, ${dateTime(t.cancelledAt)}: ${t.cancelReason}` : t.approvedAt ? `${t.approvedName}, ${dateTime(t.approvedAt)}` : null],
          ]} />

          {detail.data?.corrections.length ? (
            <section className="grid gap-2">
              <h3 className="text-[13px] font-semibold text-ink">Corrections</h3>
              <ul className="grid gap-2">
                {detail.data.corrections.map((c) => (
                  <li key={c.id} className="grid gap-1 rounded-xl border border-border bg-surface p-3 text-[13px]">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="font-semibold tabular text-ink">{kg(c.fromKg)} → {kg(c.toKg)}</span><OpsBadge status={c.status} />
                    </div>
                    <p className="text-fg">{c.reason}</p>
                    <p className="text-[12px] text-muted">Asked by {c.requestedName}, {dateTime(c.requestedAt)}{c.decidedAt ? ` · ${c.decidedName}, ${dateTime(c.decidedAt)}${c.decisionNote ? `: ${c.decisionNote}` : ""}` : ""}</p>
                    {c.status === "PENDING" && can("OPERATIONS_APPROVE") ? <DecideButtons onPick={(v) => setDecide({ id: c.id, v })} /> : null}
                  </li>
                ))}
              </ul>
            </section>
          ) : null}

          <div className="flex flex-wrap gap-2 border-t border-border pt-4">
            {can("WEIGHBRIDGE_RECORD") && t.status === "OPEN" ? <Button variant="primary" onClick={() => setPick("second")}>Record the second weighing</Button> : null}
            {canOffload ? <Button variant="primary" onClick={() => setPick("offload")}>Confirm the offload</Button> : null}
            {can("OPERATIONS_APPROVE") && t.status === "HELD" ? <Button variant="primary" onClick={() => setPick("approve")}>Approve</Button> : null}
            {t.flag && !t.flagClosedAt && (can("RAW_MATERIALS_MANAGE") || can("OPERATIONS_APPROVE")) ? <Button onClick={() => setPick("flag")}>Close the flag</Button> : null}
            {can("RAW_MATERIALS_MANAGE") && t.status === "COMPLETED" && !pendingCorrection ? <Button onClick={() => setPick("correction")}>Ask for a correction</Button> : null}
            {can("OPERATIONS_APPROVE") && inProgress ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("cancel")}>Cancel the ticket</Button> : null}
          </div>
        </div>
      )}

      {t ? <>
        <SecondWeighing ticket={t} open={pick === "second"} onClose={() => setPick(null)} />
        <ConfirmDialog open={pick === "offload"} onClose={() => setPick(null)} title={`Confirm the offload of ${t.vehicleReg}`}
          description={t.status === "OPEN" ? "The truck is weighed empty on the way out; the stock goes in then." : t.status === "HELD" ? "Stock goes in once the supervisor approves the ticket." : "The net weight goes into the raw-material store."}
          figures={[["Material", t.itemName], ["Net weight", t.netKg ? `${kg(t.netKg)} (${tonnesOf(toNumber(t.netKg) / 1000)})` : "After the second weighing"]]}
          action="Confirm offload" note="optional" placeholder="Where it was offloaded, its condition" onConfirm={(note) => offload.mutateAsync(note)} />
        <ConfirmDialog open={pick === "flag"} onClose={() => setPick(null)} title="Close the flag" description={t.flag ?? undefined}
          action="Close flag" note="required" noteLabel="What was found" onConfirm={(note) => closeFlag.mutateAsync(note)} />
        <ConfirmDialog open={pick === "approve"} onClose={() => setPick(null)} title={`Approve ${t.ticketNo}`} description={t.holdReason ?? undefined}
          figures={[["Gross", kg(t.grossKg)], ["Tare", kg(t.tareKg)], ["Net", kg(t.netKg)], ["Waybill", t.waybillKg ? kg(t.waybillKg) : "—"]]}
          action="Approve" note="optional" onConfirm={(note) => approve.mutateAsync(note)} />
        <ConfirmDialog open={pick === "cancel"} onClose={() => setPick(null)} title={`Cancel ${t.ticketNo}`}
          description="Nothing goes into stock. A company trip goes back to booked." action="Cancel ticket" danger note="required" noteLabel="Reason"
          onConfirm={(note) => cancel.mutateAsync(note)} />
        <CorrectionDialog ticket={t} open={pick === "correction"} onClose={() => setPick(null)} />
        <DecideDialog value={decide?.v ?? null} onClose={() => setDecide(null)} what="the correction"
          figures={correction ? [["Received", kg(correction.fromKg)], ["Corrected to", kg(correction.toKg)], ["Difference", kg(toNumber(correction.toKg) - toNumber(correction.fromKg))]] : undefined}
          onDecide={(ok, note) => decideCorrection.mutateAsync({ id: decide!.id, approve: ok, note })}>
          {correction ? <p className="text-[13px] text-fg">{correction.reason}</p> : null}
        </DecideDialog>
      </> : null}
    </Sheet>
  );
}

function SecondWeighing({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const [weight, setWeight] = React.useState("");
  React.useEffect(() => { if (open) setWeight(""); }, [open]);
  const save = useAction(() => api(`${OPS}/weighbridge/tickets/${ticket.id}/second`, { body: { weightKg: weight } }),
    { success: "Second weighing recorded", invalidate: ["/api/v1/operations"] });
  const n = toNumber(weight);
  const net = n ? netFrom(ticket, n) : null;
  return (
    <ConfirmDialog open={open} onClose={onClose} title={`Second weighing: ${ticket.vehicleReg}`}
      description={ticket.kind === "FLEET_PICKUP" ? "The truck is back loaded." : "The truck is leaving empty."}
      figures={[["First weighing", kg(ticket.firstKg)], ["Net", net === null ? "—" : net > 0 ? kg(net) : "Check the weight"]]}
      action="Record weighing" disabled={!(n > 0 && net !== null && net > 0)} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label="Weight on the scale (kg)" hint="A typed weight is checked by the operations supervisor before stock is updated.">
        <Input inputMode="decimal" autoFocus value={weight} onChange={(e) => setWeight(decimalInput(e.target.value))} className="text-right tabular" />
      </Field>
    </ConfirmDialog>
  );
}

function CorrectionDialog({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const [toKg, setToKg] = React.useState("");
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (open) { setToKg(""); setReason(""); } }, [open]);
  const save = useAction(() => api(`${OPS}/weighbridge/tickets/${ticket.id}/corrections`, { body: { toKg, reason } }),
    { success: "Correction sent to the supervisor", invalidate: ["/api/v1/operations"] });
  const ok = toNumber(toKg) > 0 && reason.trim().length >= 3;
  return (
    <ConfirmDialog open={open} onClose={onClose} title={`Correct ${ticket.ticketNo}`}
      description="The operations supervisor approves the change before stock moves."
      figures={[["Received now", kg(ticket.receivedKg)], ["Difference", toKg ? kg(toNumber(toKg) - toNumber(ticket.receivedKg)) : "—"]]}
      action="Send for approval" disabled={!ok} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label="Correct weight received (kg)"><Input inputMode="decimal" value={toKg} onChange={(e) => setToKg(decimalInput(e.target.value))} className="text-right tabular" /></Field>
      <Field label="Why"><Textarea rows={3} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} placeholder="For example: part of the load stayed on the truck" /></Field>
    </ConfirmDialog>
  );
}
