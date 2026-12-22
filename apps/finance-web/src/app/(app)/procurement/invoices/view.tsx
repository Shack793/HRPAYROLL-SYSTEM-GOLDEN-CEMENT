// Invoices: supplier invoices waiting to be recorded against what was delivered, the three-way match in words, and the bill each one became.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, money, PageHeader, Segmented, Sheet, toNumber } from "@pms/ui";
import { Download } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { useCan } from "@/lib/me";
import { decimalInput } from "@/lib/operations";
import { amountIn, BILL_STATUS, type Invoice, type InvoiceList, label, matchInvoice, PROC, quantityText, type Settings, type Summary, type ToInvoice } from "@/lib/procurement";
import { ConfirmDialog } from "@/components/operations/bits";
import { Block, FilesBlock, Muted, Text, uploadFiles } from "../parts";

const TABS = { record: ["To record", "TO_RECORD"], recorded: ["Recorded", "RECORDED"], hold: ["On hold", "ON_HOLD"] } as const;
type Tab = keyof typeof TABS;

const fmt = (n: number, o: { symbol: boolean }) => money(n, { symbol: o.symbol });
const worth = (o: ToInvoice) => o.lines.reduce((s, l) => s + toNumber(l.accepted) * toNumber(l.unitPrice), 0);

function BillBadge({ i }: { i: Invoice }) {
  if (i.status === "ON_HOLD") return <Badge tone="warn">On hold</Badge>;
  return i.billStatus ? <Badge tone={label(BILL_STATUS, i.billStatus)[1]}>{i.billStatusWords ?? label(BILL_STATUS, i.billStatus)[0]}</Badge> : <span className="text-faint">—</span>;
}

export default function Invoices() {
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("record"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const current = (tab in TABS ? tab : "record") as Tab;
  const list = useApi<InvoiceList>(`${PROC}/invoices`, { view: TABS[current][1] }, { keepPrevious: true });
  const summary = useApi<Summary>(`${PROC}/summary`);
  const toRecord = list.data?.toRecord ?? [];
  const recorded = list.data?.recorded ?? [];
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Invoices" description="Record each supplier invoice against the order and what was accepted. A matching invoice creates one linked Finance bill. Follow its approval, credits and settlement here." />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "record" ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0], count: k === "record" ? summary.data?.toInvoice || undefined : undefined }))} />
      {current === "record" && list.data && !toRecord.length ? <div className="mb-4 grid gap-2 rounded-xl border border-border bg-surface-2 p-4 text-[13px]" role="status">
        <p className="font-medium text-ink">An issued PO appears here after a delivery has been accepted.</p>
        <p className="text-muted">Store items and services are received in Procurement → Receiving. Raw-material loads arrive after both weighbridge weights are complete and the ticket is linked to the PO.</p>
        <p className="text-muted">Deliveries already invoiced are under Recorded. A partially delivered PO can be invoiced for the accepted quantity.</p>
        <button type="button" className="justify-self-start font-medium text-accent hover:underline" onClick={() => setTab("recorded")}>View recorded invoices →</button>
      </div> : null}
      {current === "record" ? (
        <MiniTable rows={list.data ? toRecord : undefined} empty={list.isLoading ? "Loading…" : "No deliveries are waiting for an invoice."} pageSize={25} cols={[
          { h: "Order", sort: (o) => o.poNo, c: (o) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(o.orderId)}>{o.poNo}</button> },
          { h: "Supplier", sort: (o) => o.supplierName, c: (o) => o.supplierName },
          { h: "Deliveries", right: true, sort: (o) => o.lines.length, c: (o) => o.lines.length },
          { h: "Accepted, at the order price", right: true, sort: (o) => worth(o), c: (o) => amountIn(worth(o), o.currency, fmt) },
        ]} />
      ) : (
        <MiniTable rows={list.data ? recorded : undefined} empty={list.isLoading ? "Loading…" : "No invoices recorded yet."} pageSize={25} cols={[
          { h: "Invoice", sort: (i) => i.createdAt, c: (i) => (
            <button type="button" className="text-left" onClick={() => setOpenId(i.id)}>
              <span className="block font-mono text-accent hover:underline">{i.invoiceNo}</span><span className="text-[11.5px] text-faint">{date(i.invoiceDate)}</span>
            </button>) },
          { h: "Order", sort: (i) => i.poNo, c: (i) => <span>{i.poNo}<span className="block text-[11.5px] text-faint">{i.supplierName}</span></span> },
          { h: "Total", right: true, sort: (i) => toNumber(i.printedTotal), c: (i) => amountIn(i.printedTotal, i.currency, fmt) },
          { h: "Bill", sort: (i) => i.billNo, c: (i) => <span>{i.billNo ?? "—"}<span className="block"><BillBadge i={i} /></span></span> },
        ]} />
      )}
      {current === "record" ? <PendingSheet id={openId} rows={toRecord} onClose={() => setOpenId(null)} /> : <RecordedSheet id={openId} rows={recorded} onClose={() => setOpenId(null)} />}
    </>
  );
}

function PendingSheet({ id, rows, onClose }: { id: string | null; rows: ToInvoice[]; onClose: () => void }) {
  const can = useCan();
  const o = rows.find((r) => r.orderId === id);
  const [recording, setRecording] = React.useState(false);
  return (
    <Sheet open={!!id} onOpenChange={(x) => !x && onClose()} title={o ? `${o.poNo}: ${o.supplierName}` : "Order"} actions={o ? <Badge tone="warn">Invoice to record</Badge> : undefined}>
      {!o ? <p className="text-[13px] text-muted">Not found. It may have been recorded.</p> : (
        <div>
          <div className="mb-5 flex flex-wrap items-center gap-2">
            {can("PAYABLES_EDIT") ? <Button variant="primary" onClick={() => setRecording(true)}>Record invoice</Button> : <span className="text-[12px] text-muted">The finance officer records invoices.</span>}
            {can("PROCUREMENT_VIEW") ? <Link className="font-mono text-[13px] text-accent hover:underline" href={`/procurement/orders?open=${o.orderId}`}>Open the order</Link>
              : <Button variant="ghost" onClick={() => download(`${PROC}/orders/${o.orderId}/pdf`)}><Download />Order PDF</Button>}
          </div>
          <Block title="Deliveries not yet invoiced" className="mt-0">
            <MiniTable rows={o.lines} pageSize={30} cols={[
              { h: "Delivery", c: (l) => <span>{l.grnNo}<span className="block text-[11.5px] text-faint">{l.ticketNo ? `Ticket ${l.ticketNo}, ` : ""}{date(l.receivedOn)}</span></span> },
              { h: "Item", c: (l) => <span className="block min-w-36">{l.description}</span> },
              { h: "Accepted", right: true, c: (l) => quantityText(l.accepted) },
              { h: "Order price", right: true, c: (l) => money(l.unitPrice, { symbol: false }) },
            ]} />
          </Block>
          {recording ? <RecordDialog order={o} onClose={() => setRecording(false)} /> : null}
        </div>
      )}
    </Sheet>
  );
}

function RecordedSheet({ id, rows, onClose }: { id: string | null; rows: Invoice[]; onClose: () => void }) {
  const can = useCan();
  const i = rows.find((r) => r.id === id);
  const [releasing, setReleasing] = React.useState(false);
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { setReleasing(false); setReason(""); }, [id]);
  const release = useAction(() => api(`${PROC}/invoices/${id}/release-deliveries`, { method: "POST", body: { reason } }), {
    success: "Deliveries released. Record the corrected invoice from To record.", invalidate: [PROC, "/api/v1/payables"],
    onSuccess: () => setReleasing(false),
  });
  const [rejecting, setRejecting] = React.useState(false);
  const reject = useAction((note: string) => api(`${PROC}/invoices/${id}/reject`, { method: "POST", body: { note } }), { success: "Invoice rejected", invalidate: [PROC] });
  const again = useAction(() => api<Invoice>(`${PROC}/invoices/${id}/recheck`, { method: "POST" }),
    { success: (out) => (out.status !== "RECORDED" ? "Still on hold: it does not match yet." : out.billStatus === "PENDING_APPROVAL" ? "Invoice recorded. The bill is waiting for Finance approval." : "Invoice recorded. The bill is posted and ready to pay."), invalidate: [PROC, "/api/v1/payables"] });
  return (
    <Sheet open={!!id} onOpenChange={(x) => !x && onClose()} title={i ? `${i.invoiceNo}: ${i.supplierName}` : "Invoice"} actions={i ? <BillBadge i={i} /> : undefined}>
      {!i ? <p className="text-[13px] text-muted">Not found.</p> : (
        <div>
          {i.status === "ON_HOLD" && can("PAYABLES_EDIT") ? (
            <div className="mb-5 flex flex-wrap items-center gap-2">
              <Button variant="primary" loading={again.isPending} onClick={() => again.mutate(undefined)}>Check again</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setRejecting(true)}>Reject</Button>
            </div>
          ) : null}
          {i.status === "ON_HOLD" ? <div className="mb-5"><Text label="Why it is on hold" value={i.holdReasons} /></div> : null}
          {i.supersededAt ? <p className="mb-4 rounded-xl border border-border bg-surface-2 p-4 text-sm text-muted">Deliveries released for a replacement invoice. This original invoice and its documents are retained. {i.supersededReason}</p>
            : can("PAYABLES_EDIT") && ["REJECTED", "VOID"].includes(i.billStatus ?? "") ? <div className="mb-4 rounded-xl border border-border p-4"><p className="mb-3 text-sm text-muted">The Finance bill is {i.billStatus?.toLowerCase()}. Release its deliveries to record a corrected supplier invoice.</p><Button onClick={() => setReleasing(true)}>Release deliveries for replacement</Button></div> : null}
          {releasing ? <Dialog open onOpenChange={setReleasing} title="Release deliveries for replacement" description="The original invoice, bill and documents stay in the audit history. Its deliveries will be available for a corrected invoice."
            footer={<><Button onClick={() => setReleasing(false)}>Back</Button><Button variant="primary" disabled={!reason.trim()} loading={release.isPending} onClick={() => release.mutate(undefined)}>Release deliveries</Button></>}><Field label="Reason"><Input value={reason} maxLength={500} onChange={e => setReason(e.target.value)} /></Field></Dialog> : null}
          <Facts cols={2} items={[
            ["Order", can("PROCUREMENT_VIEW") ? <Link key="o" className="font-mono text-accent hover:underline" href={`/procurement/orders?open=${i.orderId}`}>{i.poNo}</Link> : i.poNo],
            ["Invoice date", date(i.invoiceDate)], ["Printed total", amountIn(i.printedTotal, i.currency, fmt)],
            ["Net and VAT", `${money(i.netTotal, { symbol: false })} and ${money(i.vatTotal, { symbol: false })}`],
            ["Bill", i.billId && (can("PAYABLES_EDIT") || can("PAYABLES_MANAGE")) ? <Link key="bill" className="font-mono text-accent hover:underline" href={`/finance/payables/bills?open=${i.billId}`}>{i.billNo}</Link> : i.billNo ?? "—"], ["State", <BillBadge key="b" i={i} />],
            ["Bill paid", i.billTotal === null ? "—" : `${money(i.billPaid ?? 0)} of ${money(i.billTotal)}`], ["Credits applied", amountIn(i.billCredited ?? 0, i.currency, fmt)], ["Remaining to pay", amountIn(i.billBalance ?? 0, i.currency, fmt)], ["Payment due", i.billDueDate ? date(i.billDueDate) : "—"],
            ["Recorded by", `${i.createdName ?? "—"}, ${dateTime(i.createdAt)}`],
          ]} />
          {i.status === "ON_HOLD" ? null : <div className="mt-5"><Text label="How it was matched" value={i.matchNote} /></div>}
          {i.deliveryAppointments?.length ? <Block title="Booked supplier deliveries"><MiniTable rows={i.deliveryAppointments} cols={[
            { h: "Appointment", c: a => <Link className="font-mono text-accent hover:underline" href={`/procurement/delivery-appointments?open=${a.id}`}>{a.appointmentNo}</Link> },
            { h: "Truck", c: a => a.vehicleReg }, { h: "Receiving", c: a => a.ticketNo ?? a.grnNo },
          ]} /></Block> : null}
          <FilesBlock subjectType="INVOICE" subjectId={i.id} files={undefined} manage={can("PAYABLES_EDIT")} />
          <ConfirmDialog open={rejecting} onClose={() => setRejecting(false)} title="Reject invoice" description={`${i.invoiceNo}: ${i.supplierName}. Its deliveries can be invoiced again.`} action="Reject" danger note="required"
            noteLabel="Why it is rejected, for example the supplier is to send a corrected invoice or credit note" noteMin={3} noteMax={500}
            onConfirm={(note) => reject.mutateAsync(note)} />
        </div>
      )}
    </Sheet>
  );
}

function RecordDialog({ order, onClose }: { order: ToInvoice; onClose: () => void }) {
  const settings = useApi<Settings>(`${PROC}/settings`);
  const tolerance = toNumber(settings.data?.priceTolerancePct ?? 2);
  const [chosen, setChosen] = React.useState<string[]>(() => order.lines.map((l) => l.receiptLineId));
  const [prices, setPrices] = React.useState<Record<string, string>>({});
  const [no, setNo] = React.useState("");
  const [on, setOn] = React.useState(today());
  const [printed, setPrinted] = React.useState("");
  const [files, setFiles] = React.useState<File[]>([]);
  const lines = order.lines.filter((l) => chosen.includes(l.receiptLineId));
  const items = [...new Map(lines.map((l) => [l.orderLineId, l])).values()];
  const match = matchInvoice(lines.map((l) => ({ orderLineId: l.orderLineId, description: l.description, accepted: toNumber(l.accepted), poPrice: toNumber(l.unitPrice) })), prices, toNumber(order.vatRate), Number(printed) || 0, tolerance);
  const send = useAction(async () => {
    const invoiceId = crypto.randomUUID();
    await uploadFiles("INVOICE", invoiceId, files);
    return api<Invoice>(`${PROC}/orders/${order.orderId}/invoices`, { method: "POST", body: {
      invoiceNo: no.trim(), invoiceDate: on, printedTotal: Number(printed), receiptLineIds: chosen, invoiceId,
      prices: items.filter((l) => prices[l.orderLineId]).map((l) => ({ orderLineId: l.orderLineId, unitPrice: Number(prices[l.orderLineId]) })),
    } });
  }, { success: (out) => (out.status === "ON_HOLD" ? "Saved on hold: it does not match the order. See the On hold tab." : out.billStatus === "PENDING_APPROVAL" ? "Invoice recorded. The bill is waiting for Finance approval." : "Invoice recorded. The bill is posted and ready to pay."), invalidate: [PROC, "/api/v1/payables"], onSuccess: onClose });
  const toggle = (id: string) => setChosen(chosen.includes(id) ? chosen.filter((x) => x !== id) : [...chosen, id]);
  const ok = !!no.trim() && on <= today() && Number(printed) > 0 && lines.length > 0 && files.length > 0;
  return (
    <Dialog open onOpenChange={(x) => !x && onClose()} title="Record invoice" description={`${order.poNo}: ${order.supplierName}`} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <div className="grid gap-1.5 sm:col-span-2">
          <p className="text-[13px] font-medium text-fg">Deliveries this invoice covers</p>
          <ul className="grid gap-1 rounded-lg border border-border bg-surface p-1.5">
            {order.lines.map((l) => (
              <li key={l.receiptLineId}>
                <label className="flex cursor-pointer items-start gap-2.5 rounded-md px-2 py-1.5 text-[13px] text-ink hover:bg-surface-2">
                  <input type="checkbox" className="mt-0.5" checked={chosen.includes(l.receiptLineId)} onChange={() => toggle(l.receiptLineId)} />
                  <span className="min-w-0 break-words">{l.grnNo}: {l.description}, {quantityText(l.accepted)} accepted<span className="block text-[11.5px] text-faint">{date(l.receivedOn)}</span></span>
                </label>
              </li>
            ))}
          </ul>
        </div>
        <Field label="Supplier's invoice number"><Input value={no} maxLength={60} onChange={(e) => setNo(e.target.value)} /></Field>
        <Field label="Invoice date" error={on > today() ? "Not after today." : undefined}><Input type="date" value={on} max={today()} onChange={(e) => setOn(e.target.value)} /></Field>
        <div className="grid gap-2 sm:col-span-2">
          <p className="text-[13px] font-medium text-fg">Price on the invoice</p>
          {items.map((l) => (
            <div key={l.orderLineId} className="grid items-end gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-[1fr_150px]">
              <p className="break-words text-[13px] text-ink">{l.description}<span className="block text-[11.5px] text-faint">Order price {money(l.unitPrice, { symbol: false })}</span></p>
              <Field label={`Price each (${order.currency})`}><Input inputMode="decimal" value={prices[l.orderLineId] ?? ""} placeholder={String(toNumber(l.unitPrice))} className="text-right tabular"
                onChange={(e) => setPrices({ ...prices, [l.orderLineId]: decimalInput(e.target.value).slice(0, 14) })} /></Field>
            </div>
          ))}
        </div>
        <Field label={`Total printed on the invoice, with VAT (${order.currency})`} className="sm:col-span-2"><Input inputMode="decimal" value={printed} className="text-right tabular" onChange={(e) => setPrinted(decimalInput(e.target.value).slice(0, 14))} /></Field>
        <div className="grid gap-1 rounded-xl border border-border bg-surface-2 p-3 text-[13px] sm:col-span-2" aria-live="polite">
          <p className="font-medium text-ink">Does it match?</p>
          <p className="text-muted">Accepted at your prices {amountIn(match.net, order.currency, fmt)}, plus VAT and levies {amountIn(match.vat, order.currency, fmt)}, makes {amountIn(match.total, order.currency, fmt)}.</p>
          {!Number(printed) ? <Muted>Enter the printed total to check it.</Muted> : match.problems.length ? (
            <ul className="list-disc pl-5 text-bad">{match.problems.map((p) => <li key={p}>Does not match: {p}</li>)}</ul>
          ) : <p className="font-medium text-good">Matches: the price, the quantities accepted and the total agree with the order.</p>}
        </div>
        <div className="sm:col-span-2"><FileDrop label="A scan or photo of the supplier's invoice" files={files} onChange={setFiles} rules={EVIDENCE_RULES} compact busy={send.isPending} /></div>
      </div>
    </Dialog>
  );
}
