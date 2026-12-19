// Receiving: orders waiting for goods or work, counting a delivery into the store, confirming a service, and the weighbridge loads.
"use client";

import { Button, date, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { useCan } from "@/lib/me";
import { decimalInput } from "@/lib/operations";
import { type Order, type OrderLine, PROC, type ReceiptDraft, receiptProblem, type ReceivingView, RECEIVE_METHOD, UNIT } from "@/lib/procurement";
import { Block, FilesBlock, invalidate, Muted, OrderBadge, ReceiptList, uploadFiles } from "../parts";

const TABS = { stores: "Deliveries to the store", services: "Work to confirm", weighbridge: "Weighbridge loads" } as const;
type Tab = keyof typeof TABS;

export default function Receiving() {
  const can = useCan();
  const store = can("RAW_MATERIALS_MANAGE") || can("WAREHOUSE_RECEIVE");
  const bridge = can("PROCUREMENT_VIEW") || can("RAW_MATERIALS_MANAGE");
  const tabs = (Object.keys(TABS) as Tab[]).filter((k) => (k === "stores" ? store || can("PROCUREMENT_VIEW") : k === "services" ? true : bridge));
  const first = tabs[0];
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault(first));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const current = (tabs.includes(tab as Tab) ? tab : first) as Tab;
  const q = useApi<ReceivingView>(`${PROC}/receiving`, undefined, { refetchInterval: 60_000 });
  const rows = q.data?.[current];
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Receiving" description="Count in what suppliers deliver, confirm the work they did, and see the loads that came over the weighbridge." />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === first ? null : v)}
        options={tabs.map((k) => ({ value: k, label: TABS[k], count: q.data?.[k].length || undefined }))} />
      <MiniTable rows={rows} empty={q.isLoading ? "Loading…" : current === "services" ? "No work is waiting for you to confirm." : "Nothing is waiting to be delivered."} pageSize={25} cols={[
        { h: "Order", sort: (o) => o.deliverBy, c: (o) => (
          <button type="button" className="text-left" onClick={() => setOpenId(o.id)}>
            <span className="block font-mono text-accent hover:underline">{o.poNo}</span><span className="text-[11.5px] text-faint">{o.reqNo}</span>
          </button>) },
        { h: "Supplier", sort: (o) => o.supplierName, c: (o) => <span className="block min-w-36">{o.supplierName}<span className="block text-[11.5px] text-faint">{o.title}</span></span> },
        { h: "Expected", sort: (o) => o.deliverBy, c: (o) => <span className="whitespace-nowrap">{date(o.deliverBy)}</span> },
        { h: "Status", sort: (o) => o.status, c: (o) => <OrderBadge status={o.status} late={o.late} /> },
      ]} />
      {current === "weighbridge" && q.data?.tickets.length ? (
        <Block title="Weighbridge loads not on an order">
          <MiniTable rows={q.data.tickets} pageSize={10} cols={[
            { h: "Ticket", sort: (t) => t.ticketNo, c: (t) => <span className="font-mono">{t.ticketNo}</span> },
            { h: "Supplier", sort: (t) => t.supplierName, c: (t) => t.supplierName },
            { h: "Material", c: (t) => t.material },
            { h: "Tonnes", right: true, sort: (t) => t.tonnes, c: (t) => t.tonnes },
            { h: "Weighed", sort: (t) => t.receivedOn, c: (t) => date(t.receivedOn) },
          ]} />
          <Muted>Open the supplier's order and choose "Link a ticket" to put a load on it.</Muted>
        </Block>
      ) : null}
      <Detail id={openId} tab={current} tickets={q.data?.tickets ?? []} onClose={() => setOpenId(null)} />
    </>
  );
}

function Detail({ id, tab, tickets, onClose }: { id: string | null; tab: Tab; tickets: ReceivingView["tickets"]; onClose: () => void }) {
  const can = useCan();
  const q = useApi<Order>(id ? `${PROC}/orders/${id}` : null);
  const o = q.data;
  const [mode, setMode] = React.useState<"receive" | "link" | null>(null);
  const method = tab === "stores" ? "STORE" : tab === "services" ? "SERVICE" : "WEIGHBRIDGE";
  const todo = (o?.lines ?? []).filter((l) => l.receiveMethod === method && l.remaining > 0);
  const delivering = o?.status === "ISSUED" || o?.status === "PART_RECEIVED";
  const mayCount = method === "STORE" ? can("RAW_MATERIALS_MANAGE") || can("WAREHOUSE_RECEIVE") : method === "SERVICE";
  const mayLink = can("PROCUREMENT_MANAGE") || can("RAW_MATERIALS_MANAGE");
  const loose = tickets.filter((t) => t.supplierId === o?.supplierId);
  return (
    <Sheet open={!!id} onOpenChange={(x) => !x && onClose()} title={o ? `${o.poNo}: ${o.supplierName}` : "Order"} actions={o ? <OrderBadge status={o.status} late={o.late} /> : undefined}>
      {!o ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <div className="mb-5 flex flex-wrap items-center gap-2">
            {delivering && mayCount && todo.length && method !== "WEIGHBRIDGE" ? <Button variant="primary" onClick={() => setMode("receive")}>{method === "SERVICE" ? "Confirm work done" : "Receive goods"}</Button> : null}
            {delivering && mayLink && method === "WEIGHBRIDGE" ? <Button variant="primary" disabled={!loose.length} onClick={() => setMode("link")}>Link a ticket</Button> : null}
            {delivering && method === "WEIGHBRIDGE" && !loose.length ? <span className="text-[12px] text-muted">No loose ticket from this supplier.</span> : null}
            {can("PROCUREMENT_VIEW") ? <Link className="font-mono text-[13px] text-accent hover:underline" href={`/procurement/orders?open=${o.id}`}>Open the full order</Link> : null}
          </div>
          <Facts cols={2} items={[
            ["Requisition", o.reqNo], ["Expected by", date(o.deliverBy)], ["Deliver to", o.deliverySite], ["How it is received", RECEIVE_METHOD[method]],
          ]} />
          <Block title="What is ordered">
            <MiniTable rows={(o.lines ?? []).filter((l) => l.receiveMethod === method)} pageSize={30} empty="Nothing on this order is received this way." cols={[
              { h: "Item", c: (l) => <span className="block min-w-36">{l.description}</span> },
              { h: "Ordered", right: true, c: (l) => `${l.quantity} ${UNIT[l.unit] ?? l.unit}` },
              { h: "Accepted", right: true, c: (l) => l.accepted },
              { h: "Rejected", right: true, c: (l) => l.rejected },
              { h: "Still expected", right: true, c: (l) => l.remaining },
            ]} />
          </Block>
          <Block title="Deliveries"><ReceiptList receipts={(o.receipts ?? []).filter((r) => !r.voided)} /></Block>
          <FilesBlock subjectType="ORDER" subjectId={o.id} files={undefined} manage={false} />
          {mode === "receive" ? <ReceiveDialog order={o} lines={todo} service={method === "SERVICE"} onClose={() => setMode(null)} /> : null}
          {mode === "link" ? <LinkDialog order={o} tickets={loose} onClose={() => setMode(null)} /> : null}
        </div>
      )}
    </Sheet>
  );
}

function ReceiveDialog({ order, lines, service, onClose }: { order: Order; lines: OrderLine[]; service: boolean; onClose: () => void }) {
  const [note, setNote] = React.useState("");
  const [deliveryNote, setDeliveryNote] = React.useState("");
  const [on, setOn] = React.useState(today());
  const [files, setFiles] = React.useState<File[]>([]);
  const [rows, setRows] = React.useState<ReceiptDraft[]>(() => lines.map((l) => ({ orderLineId: l.id, received: "", rejected: "", reason: "", remaining: l.remaining, description: l.description })));
  const send = useAction(async () => {
    const out = await api<Order>(`${PROC}/orders/${order.id}/receipts`, { method: "POST", body: {
      deliveryNote: deliveryNote.trim() || undefined, receivedOn: on, note: note.trim() || undefined,
      lines: rows.filter((r) => Number(r.received) > 0).map((r) => ({ orderLineId: r.orderLineId, received: Number(r.received), rejected: service ? 0 : Number(r.rejected) || 0, rejectReason: r.reason.trim() || undefined })),
    } });
    const latest = [...(out.receipts ?? [])].sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0];
    if (files.length && latest) await uploadFiles("RECEIPT", latest.id, files);
    return out;
  }, { success: service ? "Work confirmed" : "Delivery counted in", invalidate: [PROC, "/api/v1/operations"], onSuccess: onClose });
  const set = (i: number, patch: Partial<ReceiptDraft>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const problem = receiptProblem(rows, service);
  const first = today(-30);
  const ok = !problem && on >= first && on <= today() && (service || deliveryNote.trim().length > 0);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title={service ? "Confirm work done" : "Receive goods"} description={`${order.poNo}: ${order.supplierName}`} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>{service ? "Confirm" : "Count in"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label={service ? "Reference (optional)" : "Supplier's delivery note number"}><Input value={deliveryNote} maxLength={60} onChange={(e) => setDeliveryNote(e.target.value)} /></Field>
        <Field label={service ? "Done on" : "Received on"} error={on >= first && on <= today() ? undefined : "In the last 30 days."}><Input type="date" value={on} min={first} max={today()} onChange={(e) => setOn(e.target.value)} /></Field>
        <div className="grid gap-2 sm:col-span-2">
          {rows.map((r, i) => (
            <div key={r.orderLineId} className="grid gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-3">
              <p className="break-words text-[13px] text-ink sm:col-span-3">{r.description}<span className="ml-2 text-faint">{r.remaining} still expected</span></p>
              <Field label={service ? "Quantity done" : "Received"} error={Number(r.received) - (Number(r.rejected) || 0) > r.remaining + 1e-9 ? `More than the ${r.remaining} still expected.` : undefined}><Input inputMode="decimal" value={r.received} className="text-right tabular" onChange={(e) => set(i, { received: decimalInput(e.target.value).slice(0, 11) })} /></Field>
              {service ? null : <>
                <Field label="Of which rejected" error={Number(r.rejected) > Number(r.received) ? "More than received." : undefined}><Input inputMode="decimal" value={r.rejected} className="text-right tabular" onChange={(e) => set(i, { rejected: decimalInput(e.target.value).slice(0, 11) })} /></Field>
                <Field label="Why rejected" error={Number(r.rejected) > 0 && !r.reason.trim() ? "Say why." : undefined}><Input value={r.reason} maxLength={200} onChange={(e) => set(i, { reason: e.target.value })} /></Field>
              </>}
            </div>
          ))}
        </div>
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></Field>
        <div className="sm:col-span-2"><FileDrop label={service ? "A photo or signed note (optional)" : "A photo of the delivery note (optional)"} files={files} onChange={setFiles} rules={EVIDENCE_RULES} compact busy={send.isPending} /></div>
        {rows.some((r) => Number(r.received) > 0) ? null : <p className="text-[12.5px] text-muted sm:col-span-2">{problem}</p>}
      </div>
    </Dialog>
  );
}

function LinkDialog({ order, tickets, onClose }: { order: Order; tickets: ReceivingView["tickets"]; onClose: () => void }) {
  const [id, setId] = React.useState("");
  const send = useAction(() => api(`${PROC}/orders/${order.id}/tickets`, { method: "POST", body: { ticketId: id } }), { success: "Ticket linked to the order", invalidate, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Link a ticket" description={`${order.poNo}: ${order.supplierName}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!id} loading={send.isPending} onClick={() => send.mutate(undefined)}>Link</Button></>}>
      <Field label="Weighbridge ticket" hint="The load counts as received. The lab's decision decides what is accepted.">
        <NativeSelect value={id} onChange={(e) => setId(e.target.value)}>
          <option value="">Choose…</option>
          {tickets.map((t) => <option key={t.ticketId} value={t.ticketId}>{t.ticketNo}, {t.material}, {t.tonnes} t, {date(t.receivedOn)}</option>)}
        </NativeSelect>
      </Field>
    </Dialog>
  );
}
