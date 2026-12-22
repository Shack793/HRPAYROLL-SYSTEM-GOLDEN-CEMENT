// Marking an order as delivered: the one dialog procurement uses for goods and for work done, and the plain list of what an order has had.
"use client";

import { Button, Dialog, Field, Input, NativeSelect, toNumber } from "@pms/ui";
import * as React from "react";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { decimalInput } from "@/lib/operations";
import { type Order, type OrderLine, PROC, quantityText, type ReceiptDraft, receiptProblem, UNIT } from "@/lib/procurement";
import { DELIVERY_API, type SupplierDelivery } from "@/lib/supplier-deliveries";
import { invalidate } from "./parts";

export const toDeliver = (o: Order) => (o.lines ?? []).filter((l) => l.receiveMethod !== "WEIGHBRIDGE" && toNumber(l.remaining) > 0);

export function MarkDelivered({ order, onClose }: { order: Order; onClose: () => void }) {
  const lines = toDeliver(order);
  const [appointmentId, setAppointmentId] = React.useState("");
  const appointments = useApi<SupplierDelivery[]>(DELIVERY_API, { orderId: order.id });
  const arrived = (appointments.data ?? []).filter(a => a.status === "ARRIVED" && a.receiveMethod === "STORE");
  const [deliveryNote, setDeliveryNote] = React.useState("");
  const [on, setOn] = React.useState(today());
  const [refused, setRefused] = React.useState(false);
  const [rows, setRows] = React.useState<ReceiptDraft[]>(() => lines.map((l) => ({ orderLineId: l.id, received: String(toNumber(l.remaining)), rejected: "", reason: "", remaining: toNumber(l.remaining), description: l.description })));
  const send = useAction(() => api<Order>(`${PROC}/orders/${order.id}/receipts`, { method: "POST", body: {
    deliveryAppointmentId: appointmentId || null, deliveryNote: deliveryNote.trim() || undefined, receivedOn: on,
    lines: rows.filter((r) => Number(r.received) > 0).map((r) => ({ orderLineId: r.orderLineId, received: Number(r.received), rejected: refused ? Number(r.rejected) || 0 : 0, rejectReason: refused ? r.reason.trim() || undefined : undefined })),
  } }), {
    success: (out) => {
      const left = (out.lines ?? []).filter((l) => toNumber(l.remaining) > 0).length;
      return left ? `Part delivered: ${left} still to come` : "Marked as delivered";
    },
    invalidate: [PROC, "/api/v1/operations"], onSuccess: onClose,
  });
  const set = (i: number, patch: Partial<ReceiptDraft>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const checked = refused ? rows : rows.map((r) => ({ ...r, rejected: "", reason: "" }));
  const problem = receiptProblem(checked);
  const first = today(-30);
  const ok = !problem && on >= first && on <= today();
  const unit = (l: OrderLine | undefined) => (l ? UNIT[l.unit] ?? l.unit : "");
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Mark as delivered" description={`${order.poNo}: ${order.supplierName}`} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Mark as delivered</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        {arrived.length ? <Field label="Arrived supplier truck" className="sm:col-span-2"><NativeSelect value={appointmentId} onChange={e => {
          setAppointmentId(e.target.value); const a = arrived.find(x => x.id === e.target.value);
          setRows(lines.map(l => ({ orderLineId: l.id, received: a ? (l.id === a.orderLineId ? String(toNumber(a.expectedQuantity)) : "0") : String(toNumber(l.remaining)), rejected: "", reason: "", remaining: toNumber(l.remaining), description: l.description })));
        }}><option value="">Service / non-truck receipt — no appointment</option>{arrived.map(a => <option key={a.id} value={a.id}>{a.appointmentNo} · {a.vehicleReg} · {a.description}</option>)}</NativeSelect></Field> : null}
        <Field label="Delivery note no. (optional)"><Input value={deliveryNote} maxLength={60} onChange={(e) => setDeliveryNote(e.target.value)} /></Field>
        <Field label="Date" error={on >= first && on <= today() ? undefined : "In the last 30 days."}><Input type="date" value={on} min={first} max={today()} onChange={(e) => setOn(e.target.value)} /></Field>
        <div className="grid gap-2 sm:col-span-2">
          {rows.map((r, i) => {
            const line = lines[i];
            const service = line?.receiveMethod === "SERVICE";
            const over = Number(r.received) - (refused ? Number(r.rejected) || 0 : 0) > r.remaining + 1e-9;
            return (
              <div key={r.orderLineId} className="grid gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-3">
                <p className="break-words text-[13px] text-ink sm:col-span-3">{r.description}<span className="ml-2 text-faint">{quantityText(r.remaining)} {unit(line)} still to come</span></p>
                <Field label={service ? "Done" : "Delivered"} error={over ? `Only ${quantityText(r.remaining)} still to come.` : undefined}>
                  <Input inputMode="decimal" value={r.received} className="text-right tabular" onChange={(e) => set(i, { received: decimalInput(e.target.value).slice(0, 11) })} />
                </Field>
                {refused ? <>
                  <Field label="Not accepted" error={Number(r.rejected) > Number(r.received) ? "More than delivered." : undefined}>
                    <Input inputMode="decimal" value={r.rejected} className="text-right tabular" onChange={(e) => set(i, { rejected: decimalInput(e.target.value).slice(0, 11) })} />
                  </Field>
                  <Field label="Why" error={Number(r.rejected) > 0 && !r.reason.trim() ? "Say why." : undefined}>
                    <Input value={r.reason} maxLength={200} onChange={(e) => set(i, { reason: e.target.value })} />
                  </Field>
                </> : null}
              </div>
            );
          })}
        </div>
        <label className="flex items-center gap-2 text-[14px] text-ink sm:col-span-2"><input type="checkbox" checked={refused} onChange={(e) => setRefused(e.target.checked)} />Some items were not accepted</label>
        {rows.some((r) => Number(r.received) > 0) ? null : <p className="text-[12.5px] text-muted sm:col-span-2">{problem}</p>}
      </div>
    </Dialog>
  );
}
