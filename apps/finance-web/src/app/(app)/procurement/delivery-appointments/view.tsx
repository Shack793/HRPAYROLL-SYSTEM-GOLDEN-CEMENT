"use client";
import * as React from "react";
import { Badge, Button, dateTime, Dialog, Field, Input, NativeSelect, Sheet, StatCard, toNumber } from "@pms/ui";
import { CalendarClock, Download, Plus, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import { PayablesHeader, ContextNote, FormSection, FinanceJourney } from "@/components/payables/presentation";
import { AccessLink as Link } from "@/components/access-link";
import { Facts, MiniTable, SearchBox, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Order, PROC, quantityText } from "@/lib/procurement";
import { DELIVERY_API, DELIVERY_STATUS, type SupplierDelivery } from "@/lib/supplier-deliveries";

const invalidate = [PROC, "/api/v1/operations"];
export default function SupplierDeliveries() {
  const can = useCan();
  const [open, setOpen] = useQueryState("open");
  const [order] = useQueryState("order");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [booking, setBooking] = React.useState(!!order && can("PROCUREMENT_MANAGE"));
  const list = useApi<SupplierDelivery[]>(DELIVERY_API, { q }, { refetchInterval: 15_000 });
  const one = useApi<SupplierDelivery>(open ? `${DELIVERY_API}/${open}` : null, undefined, { refetchInterval: 15_000 });
  return <div className="ap-workspace">
    <PayablesHeader eyebrow="Procurement / Supplier arrivals" title="Supplier deliveries" icon={CalendarClock} description="Book the truck against its purchase order before arrival. One reference connects the supplier, gate, receipt and Finance."
      actions={can("PROCUREMENT_MANAGE") ? <Button variant="primary" onClick={() => setBooking(true)}><Plus />Book supplier delivery</Button> : null} />
    <div className="ap-metrics">
      <StatCard label="Expected trucks" value={list.data?.filter(a => a.status === "SCHEDULED").length ?? null} sub="Scheduled supplier arrivals" />
      <StatCard label="On site" value={list.data?.filter(a => ["ARRIVED", "RECEIVED"].includes(a.status)).length ?? null} sub="Received or awaiting receipt" />
      <StatCard label="Arrival exceptions" value={list.data?.filter(a => a.status === "AWAITING_EXCEPTION").length ?? null} tone="warn" sub="GM or operations supervisor review" />
    </div>
    <Toolbar><SearchBox value={q} onChange={v => setQ(v || null)} placeholder="Appointment, truck, PO or supplier" /></Toolbar>
    <div className="ap-panel ap-table"><MiniTable rows={list.data} empty="No supplier deliveries booked. Open an issued purchase order and book its delivery before the truck arrives." cols={[
      { h: "Appointment / truck", c: a => <button className="text-left" onClick={() => setOpen(a.id)}><span className="block font-mono text-accent">{a.appointmentNo}</span><strong>{a.vehicleReg}</strong></button> },
      { h: "Purchase order / supplier", c: a => <span>{a.poNo}<span className="block text-xs text-muted">{a.supplierName}</span></span> },
      { h: "Expected delivery", c: a => <span>{a.description}<span className="block text-xs text-muted">{quantityText(a.expectedQuantity)} {a.unit.toLowerCase()} · {a.receiveMethod.toLowerCase()}</span></span> },
      { h: "Arrival window", c: a => <span>{dateTime(a.arrivalFrom)}<span className="block text-xs text-muted">until {dateTime(a.arrivalTo)}</span></span> },
      { h: "Status", c: a => <Badge tone={a.status === "AWAITING_EXCEPTION" ? "warn" : a.status === "REFUSED" ? "bad" : a.status === "COMPLETED" ? "good" : "neutral"}>{DELIVERY_STATUS[a.status] ?? a.status}</Badge> },
    ]} /></div>
    <ContextNote title="An appointment is the arrival clearance" icon={Truck}>Gate staff scan its QR or search the truck registration. Unscheduled or out-of-window arrivals require a recorded exception approved by a different GM or operations supervisor. Accepted receipts then appear in Finance → Purchase invoices.</ContextNote>
    <Sheet open={!!open} onOpenChange={v => !v && setOpen(null)} title={one.data?.appointmentNo ?? "Supplier delivery"}>
      {one.data ? <DeliveryDetail a={one.data} /> : <p>Loading appointment…</p>}
    </Sheet>
    {booking ? <BookingDialog initialOrder={order} onClose={() => setBooking(false)} onCreated={a => { setBooking(false); setOpen(a.id); }} /> : null}
  </div>;
}
function DeliveryDetail({ a }: { a: SupplierDelivery }) {
  const can = useCan();
  const [action, setAction] = React.useState<string | null>(null);
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { setAction(null); setReason(""); }, [a.id]);
  const send = useAction((name: string) => api(`${DELIVERY_API}/${a.id}/${name}`, { method: "POST", body: { reason } }), { success: "Supplier appointment updated", invalidate, onSuccess: () => setAction(null) });
  const active = ["SCHEDULED", "AWAITING_EXCEPTION"].includes(a.status);
  return <div className="grid gap-5">
    <FinanceJourney steps={["Booked", "Gate entry", "Receipt", "Gate exit"]} current={a.status === "COMPLETED" ? 4 : a.status === "RECEIVED" ? 3 : a.status === "ARRIVED" ? 2 : 1} held={["AWAITING_EXCEPTION", "VOIDED", "CANCELLED", "REFUSED"].includes(a.status)} />
    <div className="flex flex-wrap gap-2"><Badge tone={a.status === "AWAITING_EXCEPTION" ? "warn" : a.status === "REFUSED" ? "bad" : "neutral"}>{DELIVERY_STATUS[a.status]}</Badge>
      <Button onClick={() => download(`${DELIVERY_API}/${a.id}/pass.pdf`)}><Download />Appointment QR / PDF</Button>
      {can("GATE_RECORD") ? <Link className="text-sm text-accent" href={`/operations/gate?arrival=${a.appointmentNo}`}>Check at gate →</Link> : null}
    </div>
    <Facts cols={2} items={[["Truck", a.vehicleReg], ["Driver", `${a.driverName} · ${a.driverPhone}`], ["Purchase order", can("PROCUREMENT_VIEW") ? <Link key="po" href={`/procurement/orders?open=${a.orderId}`}>{a.poNo}</Link> : a.poNo], ["Supplier", a.supplierName], ["Material", a.description], ["Expected", `${quantityText(a.expectedQuantity)} ${a.unit.toLowerCase()}`], ...(a.gateCountedQuantity ? [["Counted at the gate", `${quantityText(a.gateCountedQuantity)} ${a.unit.toLowerCase()}${a.gateCountedName ? ` · ${a.gateCountedName}` : ""}`] as [string, string]] : []), ["Arrival from", dateTime(a.arrivalFrom)], ["Arrival until", dateTime(a.arrivalTo)], ["Receiving", a.receiveMethod], ["Received quantity", a.receivedQuantity == null ? "Not received" : quantityText(a.receivedQuantity)]]} />
    {a.exceptionReason ? <ContextNote title={a.exceptionApproved ? "Arrival exception approved" : "Arrival exception"} tone="warn">{a.exceptionReason}{a.exceptionApprovedByName ? <p className="mt-2">Approved by {a.exceptionApprovedByName} · {a.exceptionApprovedAt ? dateTime(a.exceptionApprovedAt) : ""}. Arrival authorization is valid for 24 hours.</p> : null}</ContextNote> : null}
    {a.cancellationReason ? <ContextNote title="Appointment cancelled" tone="neutral">{a.cancellationReason}</ContextNote> : null}
    {a.refusalReason ? <ContextNote title="Load refused at the warehouse" tone="bad">{a.refusalReason}{a.refusedAt ? <p className="mt-2">Refused {dateTime(a.refusedAt)}. The truck left with its load: book the next one.</p> : null}</ContextNote> : null}
    {a.ticketId ? <Link className="text-sm text-accent" href={`/operations/weighbridge?open=${a.ticketId}`}>Open weighbridge ticket →</Link> : null}
    {a.status === "ARRIVED" && a.receiveMethod === "STORE" ? <Link className="text-sm text-accent" href={`/procurement/orders?open=${a.orderId}`}>Record this store delivery on the PO →</Link> : null}
    <div className="flex flex-wrap gap-2">
      {can("PROCUREMENT_MANAGE") && a.status === "SCHEDULED" ? <Button onClick={() => setAction("request-exception")}>Request arrival exception</Button> : null}
      {can("PROCUREMENT_MANAGE") && active ? <Button onClick={() => setAction("cancel")}>Cancel appointment</Button> : null}
      {(can("PROCUREMENT_APPROVE") || can("OPERATIONS_APPROVE")) && a.status === "AWAITING_EXCEPTION" ? <Button variant="primary" loading={send.isPending} onClick={() => send.mutate("approve-exception")}>Approve arrival exception</Button> : null}
    </div>
    {action ? <Dialog open onOpenChange={() => setAction(null)} title={action === "cancel" ? "Cancel appointment" : "Request arrival exception"} description="Keep a clear reason in the appointment history. A supervisor must approve an arrival exception before entry."
      footer={<><Button onClick={() => setAction(null)}>Back</Button><Button variant="primary" disabled={!reason.trim()} loading={send.isPending} onClick={() => send.mutate(action)}>Confirm</Button></>}><Field label="Reason"><Input value={reason} maxLength={500} onChange={e => setReason(e.target.value)} /></Field></Dialog> : null}
  </div>;
}
function localTime(date: Date) { return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16); }
function BookingDialog({ initialOrder, onClose, onCreated }: { initialOrder: string | null; onClose: () => void; onCreated: (a: SupplierDelivery) => void }) {
  const [orderId, setOrderId] = React.useState(initialOrder ?? "");
  const [lineId, setLineId] = React.useState("");
  const [plate, setPlate] = React.useState(""); const [driver, setDriver] = React.useState(""); const [phone, setPhone] = React.useState("");
  const [qty, setQty] = React.useState(""); const [from, setFrom] = React.useState(localTime(new Date(Date.now() + 3600_000))); const [to, setTo] = React.useState(localTime(new Date(Date.now() + 3 * 3600_000)));
  const [exception, setException] = React.useState("");
  const orders = useApi<Order[]>(`${PROC}/orders`, { view: "OPEN" });
  const po = useApi<Order>(orderId ? `${PROC}/orders/${orderId}` : null);
  const lines = (po.data?.lines ?? []).filter(l => l.receiveMethod !== "SERVICE" && toNumber(l.remaining) > 0);
  const line = lines.find(l => l.id === lineId);
  React.useEffect(() => { setLineId(""); setQty(""); }, [orderId]);
  const submit = useAction(() => api<SupplierDelivery>(DELIVERY_API, { body: { orderId, orderLineId: lineId, vehicleReg: plate, driverName: driver, driverPhone: phone,
    expectedQuantity: Number(qty), arrivalFrom: new Date(from).toISOString(), arrivalTo: new Date(to).toISOString(), exceptionReason: exception.trim() || null } }),
  { success: "Supplier delivery booked", invalidate, onSuccess: onCreated });
  const valid = orderId && lineId && /^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$/.test(plate.trim()) && driver.trim() && /^\+?[0-9 ()-]{7,24}$/.test(phone) && Number(qty) > 0 && Number(qty) <= toNumber(line?.remaining) && Date.parse(to) > Date.parse(from);
  return <Dialog open onOpenChange={v => !v && onClose()} title="Book supplier delivery" description="Reserve a quantity on an issued PO, identify the truck and driver, and schedule its gate arrival." className="max-w-3xl"
    footer={<><Button onClick={onClose}>Back</Button><Button variant="primary" disabled={!valid} loading={submit.isPending} onClick={() => submit.mutate(undefined)}>Book delivery</Button></>}>
    <div className="grid gap-5">
      <FormSection number="01" title="Purchase order and delivery"><div className="grid gap-4 sm:grid-cols-2">
        <Field label="Issued purchase order"><NativeSelect value={orderId} onChange={e => setOrderId(e.target.value)}><option value="">Choose PO…</option>{(orders.data ?? []).filter(o => ["ISSUED", "PART_RECEIVED"].includes(o.status)).map(o => <option key={o.id} value={o.id}>{o.poNo} · {o.supplierName}</option>)}</NativeSelect></Field>
        <Field label="PO line"><NativeSelect value={lineId} onChange={e => { setLineId(e.target.value); setQty(""); }}><option value="">Choose item…</option>{lines.map(l => <option key={l.id} value={l.id}>{l.description} · {quantityText(l.remaining)} {l.unit} remaining</option>)}</NativeSelect></Field>
        <Field label={`Expected quantity (${line?.unit ?? "PO unit"})`}><Input value={qty} type="number" min="0.001" step="0.001" max={line?.remaining} onChange={e => setQty(e.target.value)} /></Field>
        <p className="self-center text-sm text-muted">{po.data?.supplierName} {line ? `· ${line.receiveMethod.toLowerCase()} receiving` : ""}</p>
      </div></FormSection>
      <FormSection number="02" title="Truck, driver and arrival window"><div className="grid gap-4 sm:grid-cols-2">
        <Field label="Truck registration"><Input value={plate} maxLength={20} placeholder="GR 4410-24" onChange={e => setPlate(e.target.value.toUpperCase())} /></Field>
        <Field label="Driver name"><Input value={driver} maxLength={120} onChange={e => setDriver(e.target.value)} /></Field>
        <Field label="Driver phone"><Input value={phone} maxLength={24} onChange={e => setPhone(e.target.value)} /></Field>
        <Field label="Arrival from (local time)"><Input type="datetime-local" value={from} onChange={e => setFrom(e.target.value)} /></Field>
        <Field label="Arrival until (local time)"><Input type="datetime-local" value={to} onChange={e => setTo(e.target.value)} /></Field>
        <Field label="Unscheduled / exceptional arrival reason (optional)"><Input value={exception} maxLength={500} onChange={e => setException(e.target.value)} /></Field>
      </div></FormSection>
      <p className="text-sm text-muted">Existing bookings reserve their quantities. Exceptional arrivals wait for GM or operations supervisor approval. Gate admission has a 30-minute tolerance around the scheduled window.</p>
    </div>
  </Dialog>;
}
