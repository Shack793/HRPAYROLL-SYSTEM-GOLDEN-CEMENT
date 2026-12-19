// Receiving: orders waiting for their delivery, where procurement marks what arrived, and the loads that came over the weighbridge.
"use client";

import { Button, date, Dialog, Field, NativeSelect, PageHeader, Segmented, Sheet, toNumber } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Order, PROC, quantityText, quantityWithUnit, type ReceivingView } from "@/lib/procurement";
import { MarkDelivered, toDeliver } from "../delivery";
import { Block, FilesBlock, invalidate, Muted, OrderBadge, ReceiptList } from "../parts";

const TABS = { toDeliver: "To be delivered", delivered: "Delivered", weighbridge: "Weighbridge" } as const;
const deliveredOn = (o: Order) => (o.receipts ?? []).filter((r) => !r.voided).map((r) => r.receivedOn).sort().pop() ?? null;
type Tab = keyof typeof TABS;

export default function Receiving() {
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("toDeliver"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const current = (tab in TABS ? tab : "toDeliver") as Tab;
  const q = useApi<ReceivingView>(`${PROC}/receiving`, undefined, { refetchInterval: 60_000 });
  const rows = q.data?.[current];
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Receiving" description="Mark what suppliers have delivered. Loads that come over the weighbridge are added by themselves." />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "toDeliver" ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k], count: k === "delivered" ? undefined : q.data?.[k].length || undefined }))} />
      <MiniTable rows={rows} empty={q.isLoading ? "Loading…" : current === "delivered" ? "Nothing has been delivered yet." : "Nothing is waiting to be delivered."} pageSize={25} cols={[
        { h: "Order", sort: (o) => o.deliverBy, c: (o) => (
          <button type="button" className="text-left" onClick={() => setOpenId(o.id)}>
            <span className="block font-mono text-accent hover:underline">{o.poNo}</span><span className="text-[11.5px] text-faint">{o.reqNo}</span>
          </button>) },
        { h: "Supplier", sort: (o) => o.supplierName, c: (o) => <span className="block min-w-36">{o.supplierName}<span className="block text-[11.5px] text-faint">{o.title}</span></span> },
        current === "delivered"
          ? { h: "Delivered on", sort: (o) => deliveredOn(o), c: (o) => <span className="whitespace-nowrap">{deliveredOn(o) ? date(deliveredOn(o)) : "—"}</span> }
          : { h: "Expected", sort: (o) => o.deliverBy, c: (o) => <span className="whitespace-nowrap">{date(o.deliverBy)}</span> },
        { h: "Status", sort: (o) => o.status, c: (o) => <OrderBadge status={o.status} late={o.late} /> },
      ]} />
      {current === "weighbridge" && q.data?.tickets.length ? (
        <Block title="Weighbridge loads not on an order">
          <MiniTable rows={q.data.tickets} pageSize={10} cols={[
            { h: "Ticket", sort: (t) => t.ticketNo, c: (t) => <span className="font-mono">{t.ticketNo}</span> },
            { h: "Supplier", sort: (t) => t.supplierName, c: (t) => t.supplierName },
            { h: "Material", c: (t) => t.material },
            { h: "Tonnes", right: true, sort: (t) => toNumber(t.tonnes), c: (t) => quantityText(t.tonnes) },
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
  const manage = can("PROCUREMENT_MANAGE");
  const q = useApi<Order>(id ? `${PROC}/orders/${id}` : null);
  const o = q.data;
  const [mode, setMode] = React.useState<"deliver" | "link" | null>(null);
  const bridge = tab === "weighbridge";
  const lines = (o?.lines ?? []).filter((l) => tab === "delivered" || (l.receiveMethod === "WEIGHBRIDGE") === bridge);
  const delivering = o?.status === "ISSUED" || o?.status === "PART_RECEIVED";
  const loose = tickets.filter((t) => t.supplierId === o?.supplierId);
  const refused = lines.some((l) => toNumber(l.rejected) > 0);
  return (
    <Sheet open={!!id} onOpenChange={(x) => !x && onClose()} title={o ? `${o.poNo}: ${o.supplierName}` : "Order"} actions={o ? <OrderBadge status={o.status} late={o.late} /> : undefined}>
      {!o ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <div className="mb-5 flex flex-wrap items-center gap-2">
            {delivering && manage && !bridge && toDeliver(o).length ? <Button variant="primary" onClick={() => setMode("deliver")}>Mark as delivered</Button> : null}
            {delivering && manage && bridge ? <Button variant="primary" disabled={!loose.length} onClick={() => setMode("link")}>Link a ticket</Button> : null}
            {delivering && manage && bridge && !loose.length ? <span className="text-[12px] text-muted">No loose ticket from this supplier.</span> : null}
          </div>
          <Facts cols={2} items={[["Requisition", o.reqNo], ["Expected by", date(o.deliverBy)], ["Deliver to", o.deliverySite]]} />
          <Block title="What is ordered">
            <MiniTable rows={lines} pageSize={30} empty="Nothing on this order is delivered this way." cols={[
              { h: "Item", c: (l) => <span className="block min-w-36">{l.description}</span> },
              { h: "Ordered", right: true, c: (l) => quantityWithUnit(l.quantity, l.unit) },
              { h: "Delivered", right: true, c: (l) => quantityWithUnit(l.received, l.unit) },
              ...(refused ? [{ h: "Not accepted", right: true, c: (l: (typeof lines)[number]) => quantityWithUnit(l.rejected, l.unit) }] : []),
              { h: "Still to come", right: true, c: (l) => quantityWithUnit(l.remaining, l.unit) },
            ]} />
            {!bridge && (o.lines ?? []).some((l) => l.receiveMethod === "WEIGHBRIDGE") ? <Muted>Some items come in through the weighbridge and are added by themselves.</Muted> : null}
          </Block>
          <Block title="Deliveries"><ReceiptList receipts={(o.receipts ?? []).filter((r) => !r.voided)} lines={o.lines} /></Block>
          <FilesBlock subjectType="ORDER" subjectId={o.id} files={undefined} manage={false} />
          {mode === "deliver" ? <MarkDelivered order={o} onClose={() => setMode(null)} /> : null}
          {mode === "link" ? <LinkDialog order={o} tickets={loose} onClose={() => setMode(null)} /> : null}
        </div>
      )}
    </Sheet>
  );
}

function LinkDialog({ order, tickets, onClose }: { order: Order; tickets: ReceivingView["tickets"]; onClose: () => void }) {
  const [id, setId] = React.useState("");
  const send = useAction(() => api(`${PROC}/orders/${order.id}/tickets`, { method: "POST", body: { ticketId: id } }), { success: "Ticket linked to the order", invalidate, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Link a ticket" description={`${order.poNo}: ${order.supplierName}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!id} loading={send.isPending} onClick={() => send.mutate(undefined)}>Link</Button></>}>
      <Field label="Weighbridge ticket" hint="The load counts as delivered. The lab's decision decides what is accepted.">
        <NativeSelect value={id} onChange={(e) => setId(e.target.value)}>
          <option value="">Choose…</option>
          {tickets.map((t) => <option key={t.ticketId} value={t.ticketId}>{t.ticketNo}, {t.material}, {quantityText(t.tonnes)} t, {date(t.receivedOn)}</option>)}
        </NativeSelect>
      </Field>
    </Dialog>
  );
}
