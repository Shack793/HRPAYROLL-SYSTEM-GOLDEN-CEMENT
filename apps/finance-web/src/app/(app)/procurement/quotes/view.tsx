// Quotes: the suppliers asked for each requisition, the quotes that came in side by side, and awarding one to make the order.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, money, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { useCan } from "@/lib/me";
import { decimalInput, tooShort } from "@/lib/operations";
import {
  amountIn, awardNeedsReason, awardReasonWhy, decimalBad, label, type Options, type Order, PROC, type Quote, QUOTE_REQUEST_STATUS, type QuoteRequest, QUOTE_STATUS,
  quantityWithUnit, SCORE_BAND, type Supplier,
} from "@/lib/procurement";
import { Block, FilesBlock, initialTerms, invalidate, Muted, SupplierPicker, type Terms, TermsFields, termsBody, termsProblem, uploadFiles, useOptions, useSuppliers } from "../parts";

const TABS = { open: ["Waiting for quotes", "OPEN"], awarded: ["Awarded", "AWARDED"], cancelled: ["Cancelled", "CANCELLED"], all: ["All", ""] } as const;
type Tab = keyof typeof TABS;

const fmt = (n: number, o: { symbol: boolean }) => money(n, { symbol: o.symbol });
const priceIn = (x: Quote, lineId: string) => {
  const found = x.prices?.find((y) => y.requisitionLineId === lineId)?.unitPrice;
  return found === undefined ? undefined : toNumber(found);
};
const rate = (x: Quote) => (toNumber(x.total) ? toNumber(x.totalGhs) / toNumber(x.total) : 1);

function StatusBadge({ status }: { status: QuoteRequest["status"] }) {
  const [text, tone] = label(QUOTE_REQUEST_STATUS, status);
  return <Badge tone={tone}>{text}</Badge>;
}

export default function Quotes() {
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("open"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const current = (tab in TABS ? tab : "open") as Tab;
  const list = useApi<QuoteRequest[]>(`${PROC}/quote-requests`, { status: TABS[current][1] || undefined }, { keepPrevious: true });
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Quotes" description="Write down each supplier's quote as you get it, compare them side by side and award one." />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "open" ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0] }))} />
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No quote requests here."} pageSize={25} cols={[
        { h: "Number", sort: (r) => r.createdAt, c: (r) => (
          <button type="button" className="text-left" onClick={() => setOpenId(r.id)}>
            <span className="block font-mono text-accent hover:underline">{r.rfqNo}</span><span className="text-[11.5px] text-faint">{date(r.createdAt)}</span>
          </button>) },
        { h: "Requisition", sort: (r) => r.reqNo, c: (r) => <span className="block min-w-40">{r.title}<span className="block font-mono text-[11.5px] text-faint">{r.reqNo}</span></span> },
        { h: "Quotes wanted by", sort: (r) => r.closesOn, c: (r) => <span className="whitespace-nowrap">{date(r.closesOn)}</span> },
        { h: "Quotes in", right: true, sort: (r) => r.quotesIn, c: (r) => r.quotesIn },
        { h: "Status", sort: (r) => r.status, c: (r) => <StatusBadge status={r.status} /> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
    </>
  );
}

type Mode = { m: "suppliers" | "cancel" } | { m: "record"; quote: Quote } | { m: "award"; quote: Quote };

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const manage = can("PROCUREMENT_MANAGE");
  const options = useOptions(!!id);
  const q = useApi<QuoteRequest>(id ? `${PROC}/quote-requests/${id}` : null);
  const r = q.data;
  const [mode, setMode] = React.useState<Mode | null>(null);
  const cancel = useAction((note: string) => api(`${PROC}/quote-requests/${id}/cancel`, { method: "POST", body: { note } }), { success: "Quote request cancelled", invalidate });
  const open = r?.status === "OPEN";
  const quotes = r?.quotes ?? [];
  const received = quotes.filter((x) => x.status === "RECEIVED");
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={r ? `${r.rfqNo}: ${r.title}` : "Quote request"} actions={r ? <StatusBadge status={r.status} /> : undefined} width="max-w-4xl">
      {!r ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          {manage && open ? (
            <div className="mb-5 flex flex-wrap items-center gap-2">
              <Button variant="ghost" onClick={() => setMode({ m: "suppliers" })}>Add suppliers</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode({ m: "cancel" })}>Cancel request</Button>
            </div>
          ) : null}
          <Facts cols={2} items={[
            ["Requisition", <Link key="r" className="font-mono text-accent hover:underline" href={`/procurement/requisitions?open=${r.requisitionId}`}>{r.reqNo}</Link>],
            ["Quotes wanted by", date(r.closesOn)], ["Opened by", `${r.createdName ?? "—"}, ${dateTime(r.createdAt)}`],
            ["Quotes in", `${r.quotesIn} of ${quotes.length}`],
            ["Note", r.note || "—"],
          ]} />
          {r.status === "AWARDED" ? <p className="mt-4 break-words text-[13px] text-ink"><span className="font-medium">Awarded to {quotes.find((x) => x.supplierId === r.awardedSupplierId)?.supplierName ?? "a supplier"}.</span>{r.awardReason ? ` Reason: ${r.awardReason}` : ""}</p> : null}
          <Block title="Quotes side by side">
            <MiniTable rows={quotes} pageSize={20} empty="No suppliers asked." cols={[
              { h: "Supplier", sort: (x) => x.supplierName, c: (x) => <span className="block min-w-36">{x.supplierName}</span> },
              { h: "Status", sort: (x) => x.status, c: (x) => <Badge tone={label(QUOTE_STATUS, x.status)[1]}>{label(QUOTE_STATUS, x.status)[0]}</Badge> },
              { h: "Total", right: true, sort: (x) => (x.totalGhs === null ? null : toNumber(x.totalGhs)), c: (x) => x.status !== "RECEIVED" ? "—" : (
                <span>{amountIn(x.total, x.currency, fmt)}{x.currency && x.currency !== "GHS" ? <span className="block text-[11.5px] text-faint">{money(x.totalGhs)}</span> : null}
                  {x.lowest && received.length > 1 ? <span className="block"><Badge tone="good">Lowest</Badge></span> : null}</span>) },
              { h: "Delivery", right: true, sort: (x) => x.deliveryDays, c: (x) => x.deliveryDays === null ? "—" : `${x.deliveryDays} day${x.deliveryDays === 1 ? "" : "s"}` },
              { h: "Terms", c: (x) => <span className="block min-w-28">{x.paymentTerms ?? "—"}{x.validUntil ? <span className="block text-[11.5px] text-faint">valid to {date(x.validUntil)}</span> : null}</span> },
              { h: "Score", sort: (x) => x.score?.score, c: (x) => x.score?.enough && x.score.band ? <Badge tone={SCORE_BAND[x.score.band][1]}>{SCORE_BAND[x.score.band][0]} {x.score.score}</Badge> : <span className="text-[12px] text-faint">Not enough history</span> },
              { h: "", c: (x) => manage && open ? (
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" variant="ghost" onClick={() => setMode({ m: "record", quote: x })}>{x.status === "REQUESTED" ? "Record quote" : "Change"}</Button>
                  {x.status === "RECEIVED" ? <Button size="sm" variant="primary" onClick={() => setMode({ m: "award", quote: x })}>Award</Button> : null}
                </div>) : null },
            ]} />
            {quotes.some((x) => x.note) ? <ul className="grid gap-1 text-[12px] text-muted">{quotes.filter((x) => x.note).map((x) => <li key={x.id} className="break-words">{x.supplierName}: {x.note}</li>)}</ul> : null}
          </Block>
          {received.length ? (
            <Block title="Price of each item">
              <MiniTable rows={r.lines ?? []} pageSize={30} foot={["Total", ...received.map((x) => amountIn(x.total, x.currency, fmt))]} cols={[
                { h: "Item", c: (l) => <span className="block min-w-36">{l.description}<span className="block text-[11.5px] text-faint">{quantityWithUnit(l.quantity, l.unit)}</span></span> },
                ...received.map((x) => ({ h: <span className="inline-block max-w-36 whitespace-normal">{x.supplierName}</span>, right: true, c: (l: { id: string }) => {
                  const p = priceIn(x, l.id);
                  if (p === undefined) return "—";
                  const cheapest = received.length > 1 && received.every((y) => (priceIn(y, l.id) ?? Infinity) * rate(y) >= p * rate(x));
                  return <span>{amountIn(p, x.currency, fmt)}{cheapest ? <span className="block"><Badge tone="good">Lowest</Badge></span> : null}</span>;
                } })),
              ]} />
              {received.length > 1 ? <p className="text-[12.5px] text-muted">Lowest in total: {received.filter((x) => x.lowest).map((x) => x.supplierName).join(", ")}, compared in cedis.</p> : null}
            </Block>
          ) : <Block title="Price of each item"><Muted>No quotes in yet.</Muted></Block>}
          {received.map((x) => <FilesBlock key={x.id} title={`Files: ${x.supplierName}`} subjectType="QUOTE" subjectId={x.id} files={undefined} manage={manage && open} />)}
          <Dialogs mode={mode} r={r} options={options.data} onClose={() => setMode(null)} cancel={(note) => cancel.mutateAsync(note)} />
        </div>
      )}
    </Sheet>
  );
}

function Dialogs({ mode, r, options, onClose, cancel }: { mode: Mode | null; r: QuoteRequest; options: Options | undefined; onClose: () => void; cancel: (note: string) => Promise<unknown> }) {
  return (
    <>
      <ConfirmDialog open={mode?.m === "cancel"} onClose={onClose} title="Cancel quote request" description={`${r.rfqNo}: ${r.title}`} action="Cancel request" danger note="required"
        noteLabel="Why it is cancelled" noteMin={3} noteMax={500} onConfirm={(note) => cancel(note)} />
      {mode?.m === "suppliers" ? <SuppliersDialog r={r} onClose={onClose} /> : null}
      {mode?.m === "record" ? <RecordDialog r={r} quote={mode.quote} onClose={onClose} /> : null}
      {mode?.m === "award" ? <AwardDialog r={r} quote={mode.quote} options={options} onClose={onClose} /> : null}
    </>
  );
}

function SuppliersDialog({ r, onClose }: { r: QuoteRequest; onClose: () => void }) {
  const suppliers = useSuppliers(true);
  const [ids, setIds] = React.useState<string[]>([]);
  const send = useAction(() => api(`${PROC}/quote-requests/${r.id}/suppliers`, { method: "POST", body: { supplierIds: ids } }), { success: "Suppliers added", invalidate, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Add suppliers" description={r.rfqNo}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ids.length} loading={send.isPending} onClick={() => send.mutate(undefined)}>Add</Button></>}>
      <SupplierPicker suppliers={suppliers.data as Supplier[] | undefined} selected={ids} onChange={setIds} exclude={(r.quotes ?? []).map((x) => x.supplierId)} />
    </Dialog>
  );
}

function RecordDialog({ r, quote, onClose }: { r: QuoteRequest; quote: Quote; onClose: () => void }) {
  const lines = r.lines ?? [];
  const [declined, setDeclined] = React.useState(quote.status === "DECLINED");
  const [f, setF] = React.useState(() => ({
    currency: quote.currency ?? "GHS", deliveryDays: quote.deliveryDays === null ? "" : String(quote.deliveryDays), terms: quote.paymentTerms ?? "", validUntil: quote.validUntil ?? "", note: quote.note ?? "",
    prices: Object.fromEntries(lines.map((l) => [l.id, String(toNumber(quote.prices?.find((p) => p.requisitionLineId === l.id)?.unitPrice) || "")])) as Record<string, string>,
  }));
  const [files, setFiles] = React.useState<File[]>([]);
  const send = useAction(async () => {
    if (!declined && files.length) await uploadFiles("QUOTE", quote.id, files);
    return api(`${PROC}/quote-requests/${r.id}/quotes/${quote.supplierId}`, { method: "PUT", body: declined ? { declined: true, note: f.note.trim() || undefined } : {
      declined: false, currency: f.currency, deliveryDays: Number(f.deliveryDays), paymentTerms: f.terms.trim() || undefined, validUntil: f.validUntil || undefined, note: f.note.trim() || undefined,
      prices: lines.map((l) => ({ requisitionLineId: l.id, unitPrice: Number(f.prices[l.id]) })),
    } });
  }, { success: declined ? "Marked as declined" : "Quote recorded", invalidate, onSuccess: onClose });
  const first = today();
  const validOk = !f.validUntil || (f.validUntil >= first && f.validUntil <= today(730));
  const ok = declined || ((quote.status === "RECEIVED" || files.length > 0) && lines.every((l) => !decimalBad(f.prices[l.id] ?? "", 4)) && f.deliveryDays !== "" && Number(f.deliveryDays) <= 365 && validOk);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title={`Quote from ${quote.supplierName}`} description={r.rfqNo} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>{declined ? "Record as declined" : "Save quote"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <label className="flex items-center gap-2 text-[14px] text-ink sm:col-span-2"><input type="checkbox" checked={declined} onChange={(e) => setDeclined(e.target.checked)} />This supplier declined to quote</label>
        {declined ? null : <>
          <div className="grid gap-2 sm:col-span-2">
            <p className="text-[13px] font-medium text-fg">Price of each item</p>
            {lines.map((l) => (
              <div key={l.id} className="grid items-end gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-[1fr_150px]">
                <p className="break-words text-[13px] text-ink">{l.description}<span className="block text-[11.5px] text-faint">{quantityWithUnit(l.quantity, l.unit)}</span></p>
                <Field label={`Price each (${f.currency})`}><Input inputMode="decimal" value={f.prices[l.id] ?? ""} className="text-right tabular"
                  onChange={(e) => setF({ ...f, prices: { ...f.prices, [l.id]: decimalInput(e.target.value).slice(0, 14) } })} /></Field>
              </div>
            ))}
          </div>
          <Field label="Currency"><NativeSelect value={f.currency} onChange={(e) => setF({ ...f, currency: e.target.value })}>{["GHS", "USD", "EUR"].map((c) => <option key={c} value={c}>{c}</option>)}</NativeSelect></Field>
          <Field label="Delivery takes (days)"><Input inputMode="numeric" value={f.deliveryDays} className="text-right tabular" onChange={(e) => setF({ ...f, deliveryDays: e.target.value.replace(/\D/g, "").slice(0, 3) })} /></Field>
          <Field label="Payment terms (optional)"><Input value={f.terms} maxLength={120} onChange={(e) => setF({ ...f, terms: e.target.value })} /></Field>
          <Field label="Quote valid until (optional)" error={validOk ? undefined : "From today."}><Input type="date" value={f.validUntil} min={first} onChange={(e) => setF({ ...f, validUntil: e.target.value })} /></Field>
        </>}
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
        {declined ? null : <div className="sm:col-span-2"><FileDrop label={quote.status === "RECEIVED" ? "The supplier's quote document (add another if it changed)" : "The supplier's quote document: a scan, photo or the email saved as PDF"} files={files} onChange={setFiles} rules={EVIDENCE_RULES} compact busy={send.isPending} /></div>}
      </div>
    </Dialog>
  );
}

function AwardDialog({ r, quote, options, onClose }: { r: QuoteRequest; quote: Quote; options: Options | undefined; onClose: () => void }) {
  const router = useRouter();
  const lines = r.lines ?? [];
  const prices = Object.fromEntries((quote.prices ?? []).map((p) => [p.requisitionLineId, toNumber(p.unitPrice)]));
  const [t, setT] = React.useState<Terms>(() => ({ ...initialTerms(lines, options?.defaultSite ?? "Golden Cement factory, Tsopoli", prices, quote.currency ?? "GHS"), supplierId: quote.supplierId,
    deliverBy: quote.deliveryDays === null ? "" : new Date(Date.now() + quote.deliveryDays * 86_400_000).toLocaleDateString("en-CA", { timeZone: "Africa/Accra" }) }));
  const why = awardReasonWhy(r, quote);
  const needed = awardNeedsReason(r, quote);
  const send = useAction(() => api<Order>(`${PROC}/quote-requests/${r.id}/award`, { method: "POST", body: { supplierId: quote.supplierId, reason: t.reason.trim() || undefined, terms: termsBody(t, false) } }),
    { success: "Quote awarded and order made", invalidate, onSuccess: (o) => { onClose(); router.push(`/procurement/orders?open=${o.id}`); } });
  const problem = termsProblem(t, false);
  const ok = !problem && (!needed || t.reason.trim().length >= 3);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title={`Award to ${quote.supplierName}`} description={`${r.rfqNo}: ${amountIn(quote.total, quote.currency, fmt)}`} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Award and make the order</Button></>}>
      <div className="grid gap-4">
        <Field label={needed ? "Why this supplier" : "Why this supplier (optional)"} error={needed ? tooShort(t.reason, 3) : undefined} hint={why ?? undefined}>
          <Textarea rows={2} value={t.reason} maxLength={500} onChange={(e) => setT({ ...t, reason: e.target.value })} />
        </Field>
        <TermsFields t={t} setT={setT} options={options} priceEditable={false} methods={[]} />
      </div>
    </Dialog>
  );
}
