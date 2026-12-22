// Purchase orders: the list by stage, each order's lines, deliveries and invoices, and approving, issuing and closing them.
"use client";

import { Badge, Button, date, dateTime, money, PageHeader, Segmented, Sheet, toNumber } from "@pms/ui";
import { Download } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, matchesQuery, MiniTable, SearchBox, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { amountIn, BILL_STATUS, CATEGORY, DEPARTMENT, label, type Order, type OrderLine as Line, PROC, quantityText, quantityWithUnit, type Summary } from "@/lib/procurement";
import { MarkDelivered, toDeliver } from "../delivery";
import { Block, FilesBlock, invalidate, Muted, OrderBadge, ReceiptList, Text } from "../parts";

const TABS = { approve: ["Waiting for the GM", "TO_APPROVE"], open: ["Open", "OPEN"], late: ["Late", "LATE"], delivered: ["Delivered", "DELIVERED"], all: ["All", "ALL"] } as const;
type Tab = keyof typeof TABS;

const fmt = (n: number, o: { symbol: boolean }) => money(n, { symbol: o.symbol });

export default function Orders() {
  const can = useCan();
  const first: Tab = can("PROCUREMENT_APPROVE") ? "approve" : "open";
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault(first));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [q, setQ] = React.useState("");
  const current = (tab in TABS ? tab : first) as Tab;
  const list = useApi<Order[]>(`${PROC}/orders`, { view: TABS[current][1] }, { keepPrevious: true });
  const summary = useApi<Summary>(`${PROC}/summary`);
  const counts: Partial<Record<Tab, number | undefined>> = { approve: current === "approve" ? list.data?.length || undefined : undefined, late: summary.data?.late || undefined };
  const rows = list.data?.filter((o) => matchesQuery(q, o.poNo, o.supplierName, o.title, o.reqNo));
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Purchase orders" description="Orders to suppliers: what was ordered, what has arrived and what has been invoiced."
        actions={can("PROCUREMENT_VIEW") ? <Button variant="ghost" onClick={() => download(`${PROC}/report.csv`)}><Download />Orders register (CSV)</Button> : null} />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === first ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0], count: counts[k] }))} />
      <Toolbar><SearchBox value={q} onChange={setQ} placeholder="Search order, supplier or item…" label="Search orders" /></Toolbar>
      <MiniTable rows={rows} empty={list.isLoading ? "Loading…" : "No orders here."} pageSize={25} cols={[
        { h: "Number", sort: (o) => o.createdAt, c: (o) => (
          <button type="button" className="text-left" onClick={() => setOpenId(o.id)}>
            <span className="block font-mono text-accent hover:underline">{o.poNo}</span><span className="text-[11.5px] text-faint">{date(o.createdAt)}</span>
          </button>) },
        { h: "Supplier", sort: (o) => o.supplierName, c: (o) => <span className="block min-w-36">{o.supplierName}<span className="block text-[11.5px] text-faint">{o.title}</span></span> },
        { h: "Deliver by", sort: (o) => o.deliverBy, c: (o) => <span className="whitespace-nowrap">{date(o.deliverBy)}</span> },
        { h: "Total", right: true, sort: (o) => toNumber(o.totalGhs), c: (o) => <span>{amountIn(o.total, o.currency, fmt)}{o.currency !== "GHS" ? <span className="block text-[11.5px] text-faint">{money(o.totalGhs)}</span> : null}</span> },
        { h: "Status", sort: (o) => o.status, c: (o) => <OrderBadge status={o.status} late={o.late} /> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
    </>
  );
}

type Mode = "approve" | "reject" | "issue" | "cancel" | "close";

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const manage = can("PROCUREMENT_MANAGE");
  const q = useApi<Order>(id ? `${PROC}/orders/${id}` : null);
  const o = q.data;
  const [mode, setMode] = React.useState<Mode | "deliver" | null>(null);
  const act = useAction(({ m, note }: { m: Mode; note?: string }) => api(`${PROC}/orders/${id}/${m}`, { method: "POST", body: note === undefined ? undefined : { note } }),
    { success: (_, x) => ({ approve: "Order approved", reject: "Order rejected", issue: "Order issued", cancel: "Order cancelled", close: "Order closed" })[x.m], invalidate });
  const receipts = (o?.receipts ?? []).filter((r) => !r.voided);
  const refused = (o?.lines ?? []).some((l) => toNumber(l.rejected) > 0);
  const waiting = o?.status === "AWAITING_APPROVAL";
  return (
    <Sheet open={!!id} onOpenChange={(x) => !x && onClose()} title={o ? `${o.poNo}: ${o.supplierName}` : "Purchase order"} actions={o ? <OrderBadge status={o.status} late={o.late} /> : undefined} width="max-w-3xl">
      {!o ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <div className="mb-5 flex flex-wrap items-center gap-2">
            {waiting && can("PROCUREMENT_APPROVE") ? <>
              <Button variant="primary" onClick={() => setMode("approve")}>Approve</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("reject")}>Reject</Button>
            </> : null}
            {manage && o.status === "APPROVED" ? <Button variant="primary" onClick={() => setMode("issue")}>Issue order</Button> : null}
            {manage && o.status !== undefined && (o.status === "ISSUED" || o.status === "PART_RECEIVED") && toDeliver(o).length ? <Button variant="primary" onClick={() => setMode("deliver")}>Mark as delivered</Button> : null}
            {manage && ["ISSUED", "PART_RECEIVED"].includes(o.status) ? <Link className="inline-flex items-center rounded-lg border border-border px-3 py-2 text-sm font-medium text-accent" href={`/procurement/delivery-appointments?order=${o.id}`}>Book supplier delivery</Link> : null}
            {o.pdfReady ? <Button variant="ghost" onClick={() => download(`${PROC}/orders/${o.id}/pdf`)}><Download />PDF</Button> : null}
            {manage && o.status === "PART_RECEIVED" ? <Button variant="ghost" onClick={() => setMode("close")}>Close short</Button> : null}
            {manage && ["AWAITING_APPROVAL", "APPROVED", "ISSUED"].includes(o.status) && !receipts.length ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("cancel")}>Cancel order</Button> : null}
          </div>
          {waiting ? <p className="mb-4 text-[13px] text-muted">The total is more than the approved estimate of {money(o.estimateGhs)} by more than the allowed margin, so the general manager approves it.</p> : null}
          <Facts cols={2} items={[
            ["Requisition", <Link key="r" className="font-mono text-accent hover:underline" href={`/procurement/requisitions?open=${o.requisitionId}`}>{o.reqNo}</Link>],
            ["Department and kind", `${DEPARTMENT[o.department] ?? o.department}, ${CATEGORY[o.category] ?? o.category}`],
            ["Total", `${amountIn(o.total, o.currency, fmt)}${o.currency !== "GHS" ? ` (${money(o.totalGhs)} at ${toNumber(o.fxRate)})` : ""}`],
            ["Approved estimate", money(o.estimateGhs)], ["Deliver by", date(o.deliverBy)], ["Deliver to", o.deliverySite],
            ["Payment terms", `${o.paymentTermsDays} days${toNumber(o.advancePct) > 0 ? `, advance ${quantityText(o.advancePct)}%` : ""}`], ["Incoterm", o.incoterm ?? "—"],
            ["Made by", `${o.createdName ?? "—"}, ${dateTime(o.createdAt)}`],
            ["Issued", o.issuedAt ? dateTime(o.issuedAt) : "Not yet"],
          ]} />
          <div className="mt-5 grid gap-4">
            {o.directReason ? <Text label="Why one supplier, without quotes" value={o.directReason} /> : null}
            {o.awardReason ? <Text label="Why this quote was chosen" value={o.awardReason} /> : null}
            {o.decidedName ? <Text label={o.status === "REJECTED" ? "Rejected by the general manager" : "Decided by the general manager"} value={`${o.decidedName}, ${dateTime(o.decidedAt)}${o.decisionNote ? `: ${o.decisionNote}` : ""}`} /> : null}
            {o.cancelReason ? <Text label="Why it was cancelled" value={o.cancelReason} /> : null}
            {o.closeReason ? <Text label="Why the rest is no longer expected" value={o.closeReason} /> : null}
            {o.terms ? <Text label="Other terms" value={o.terms} /> : null}
          </div>
          <Block title="Items">
            <MiniTable rows={o.lines ?? []} pageSize={30} foot={["Subtotal", ...Array(refused ? 5 : 4).fill(""), money(o.subtotal, { symbol: false })]} cols={[
              { h: "Item", c: (l) => <span className="block min-w-36">{l.description}</span> },
              { h: "Ordered", right: true, c: (l) => quantityWithUnit(l.quantity, l.unit) },
              { h: "Delivered", right: true, c: (l) => quantityWithUnit(l.received, l.unit) },
              ...(refused ? [{ h: "Not accepted", right: true, c: (l: Line) => quantityWithUnit(l.rejected, l.unit) }] : []),
              { h: "Still to come", right: true, c: (l) => quantityWithUnit(l.remaining, l.unit) },
              { h: "Price each", right: true, c: (l) => money(l.unitPrice, { symbol: false }) },
              { h: `Amount (${o.currency})`, right: true, c: (l) => money(l.net, { symbol: false }) },
            ]} />
            {(o.lines ?? []).some((l) => l.receiveMethod === "WEIGHBRIDGE") ? <p className="text-[12.5px] text-muted">Loads that come over the weighbridge are added by themselves.</p> : null}
            {toNumber(o.vatAmount) > 0 ? <p className="text-right text-[12.5px] text-muted">VAT and levies at {quantityText(o.vatRate)}%: {money(o.vatAmount, { symbol: false })}. Total {money(o.total, { symbol: false })} {o.currency}.</p> : null}
          </Block>
          <Block title="Deliveries">
            <ReceiptList receipts={receipts} lines={o.lines} />
          </Block>
          <Block title="Invoices">
            {o.invoices?.length ? (
              <MiniTable rows={o.invoices} pageSize={10} cols={[
                { h: "Invoice", c: (i) => <span>{i.invoiceNo}<span className="block text-[11.5px] text-faint">{date(i.invoiceDate)}</span></span> },
                { h: "Total", right: true, c: (i) => amountIn(i.printedTotal, i.currency, fmt) },
                { h: "Bill", c: (i) => i.billNo ? <span>{i.billNo}<span className="block">{i.billStatus ? <Badge tone={label(BILL_STATUS, i.billStatus)[1]}>{i.billStatusWords ?? label(BILL_STATUS, i.billStatus)[0]}</Badge> : null}</span></span> : "—" },
                { h: "Paid", right: true, c: (i) => i.billTotal === null ? "—" : `${money(i.billPaid ?? 0)} of ${money(i.billTotal)}` },
              ]} />
            ) : <Muted>No invoice recorded yet.</Muted>}
          </Block>
          {mode === "deliver" ? <MarkDelivered order={o} onClose={() => setMode(null)} /> : null}
          <FilesBlock subjectType="ORDER" subjectId={o.id} files={undefined} manage={manage} />
          <ConfirmDialog open={mode === "approve"} onClose={() => setMode(null)} title="Approve order" description={`${o.poNo}: ${amountIn(o.total, o.currency, fmt)} to ${o.supplierName}`}
            figures={[["Total in cedis", money(o.totalGhs)], ["Approved estimate", money(o.estimateGhs)]]} action="Approve" note="optional" noteMin={1} noteMax={500}
            onConfirm={(note) => act.mutateAsync({ m: "approve", note })} />
          <ConfirmDialog open={mode === "reject"} onClose={() => setMode(null)} title="Reject order" description={`${o.poNo}: ${o.supplierName}`} action="Reject" danger note="required"
            noteLabel="Why it is rejected" noteMin={3} noteMax={500} onConfirm={(note) => act.mutateAsync({ m: "reject", note })} />
          <ConfirmDialog open={mode === "issue"} onClose={() => setMode(null)} title="Issue order" description={`${o.poNo} becomes a PDF with a verification code. Print or download it, then take it or give it to ${o.supplierName}.`}
            action="Issue" onConfirm={() => act.mutateAsync({ m: "issue" })} />
          <ConfirmDialog open={mode === "cancel"} onClose={() => setMode(null)} title="Cancel order" description={`${o.poNo}: ${o.supplierName}`} action="Cancel order" danger note="required"
            noteLabel="Why it is cancelled" noteMin={3} noteMax={500} onConfirm={(note) => act.mutateAsync({ m: "cancel", note })} />
          <ConfirmDialog open={mode === "close"} onClose={() => setMode(null)} title="Close short" description="What is still to arrive is no longer expected." action="Close order" note="required"
            noteLabel="Why the rest is no longer expected" noteMin={3} noteMax={500} onConfirm={(note) => act.mutateAsync({ m: "close", note })} />
        </div>
      )}
    </Sheet>
  );
}
