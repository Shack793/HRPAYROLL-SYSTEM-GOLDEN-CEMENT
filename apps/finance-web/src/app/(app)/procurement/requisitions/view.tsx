// Requisitions: raise one, follow it to the general manager's decision, and see it through to quotes or an order.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, money, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, SearchBox, Toolbar, matchesQuery, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { addYears, decimalInput, tooShort } from "@/lib/operations";
import {
  CATEGORY, decimalBad, DEPARTMENT, ITEM_CATEGORY, liveOrders, lineTotal, PROC, type QuoteRequest, quantityText, type Requisition, type RequisitionInput, requisitionTotal, SOURCE_TYPE,
  type SourceType, type Summary, UNIT, URGENCY, label,
} from "@/lib/procurement";
import { Block, FilesBlock, invalidate, Muted, RequisitionBadge, SendBack, Text, useOptions } from "../parts";
import { DirectOrderDialog, QuoteRequestDialog } from "./buying";

const TABS = { mine: ["Mine", "MINE"], approve: ["Waiting for the GM", "TO_APPROVE"], buy: ["To buy", "TO_BUY"], all: ["All", "ALL"] } as const;
type Tab = keyof typeof TABS;

export default function Requisitions() {
  const can = useCan();
  const approve = can("PROCUREMENT_APPROVE");
  const buyer = can("PROCUREMENT_VIEW");
  const first: Tab = approve ? "approve" : can("PROCUREMENT_MANAGE") ? "buy" : "mine";
  const tabs = (Object.keys(TABS) as Tab[]).filter((k) => k === "mine" || (k === "approve" && approve) || (buyer && k !== "approve"));
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault(first));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const current = (tabs.includes(tab as Tab) ? tab : first) as Tab;
  const [q, setQ] = React.useState("");
  const [department, setDepartment] = React.useState("");
  const list = useApi<Requisition[]>(`${PROC}/requisitions`, { view: TABS[current][1] }, { keepPrevious: true });
  const summary = useApi<Summary>(`${PROC}/summary`);
  const counts: Partial<Record<Tab, number | undefined>> = { approve: summary.data?.toApprove || undefined, buy: summary.data?.toBuy || undefined, mine: summary.data?.mineReturned || undefined };
  const rows = list.data?.filter((r) => (!department || r.department === department) && matchesQuery(q, r.reqNo, r.title, r.requesterName));
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Requisitions" description="Ask for what the plant needs. The general manager approves, then procurement buys."
        actions={<Button variant="primary" onClick={() => setCreate("1")}>New requisition</Button>} />
      {tabs.length > 1 ? (
        <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === first ? null : v)}
          options={tabs.map((k) => ({ value: k, label: TABS[k][0], count: counts[k] }))} />
      ) : null}
      {current !== "mine" ? (
        <Toolbar>
          <SearchBox value={q} onChange={setQ} placeholder="Search number, title or person…" label="Search requisitions" />
          <NativeSelect value={department} onChange={(e) => setDepartment(e.target.value)} className="h-9 w-full sm:w-56" aria-label="Department">
            <option value="">All departments</option>
            {Object.keys(DEPARTMENT).map((k) => <option key={k} value={k}>{DEPARTMENT[k]}</option>)}
          </NativeSelect>
        </Toolbar>
      ) : null}
      <MiniTable rows={rows} empty={list.isLoading ? "Loading…" : "No requisitions here."} pageSize={25} cols={[
        { h: "Number", sort: (r) => r.createdAt, c: (r) => (
          <button type="button" className="text-left" onClick={() => setOpenId(r.id)}>
            <span className="block font-mono text-accent hover:underline">{r.reqNo}</span><span className="text-[11.5px] text-faint">{date(r.createdAt)}</span>
          </button>) },
        { h: "What", sort: (r) => r.title, c: (r) => <span className="block min-w-40">{r.title}<span className="block text-[11.5px] text-faint">{r.categoryName}</span></span> },
        { h: "Department", sort: (r) => r.departmentName, c: (r) => <span>{r.departmentName}<span className="block text-[11.5px] text-faint">{r.requesterName}</span></span> },
        { h: "Needed by", sort: (r) => r.neededBy, c: (r) => <span className="whitespace-nowrap">{date(r.neededBy)}{r.urgency === "URGENT" ? <span className="block"><Badge tone="bad">Urgent</Badge></span> : null}</span> },
        { h: "Estimate", right: true, sort: (r) => toNumber(r.estimatedTotal), c: (r) => money(r.estimatedTotal) },
        { h: "Status", sort: (r) => r.status, c: (r) => <RequisitionBadge status={r.status} /> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <RequisitionDialog open={create === "1"} onClose={() => setCreate(null)} />
    </>
  );
}

type Mode = "approve" | "return" | "reject" | "cancel" | "edit" | "quotes" | "order";

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const options = useOptions(!!id);
  const q = useApi<Requisition>(id ? `${PROC}/requisitions/${id}` : null);
  const r = q.data;
  const [mode, setMode] = React.useState<Mode | null>(null);
  const quote = useApi<QuoteRequest>(r?.quoteRequestId && can("PROCUREMENT_VIEW") ? `${PROC}/quote-requests/${r.quoteRequestId}` : null);
  const decide = useAction(({ m, note }: { m: "approve" | "return" | "reject" | "cancel"; note: string }) => api(`${PROC}/requisitions/${id}/${m}`, { method: "POST", body: { note } }),
    { success: (_, x) => ({ approve: "Requisition approved", return: "Returned for changes", reject: "Requisition rejected", cancel: "Requisition cancelled" })[x.m], invalidate });
  const live = liveOrders(r?.orders).length > 0;
  const quoting = quote.data?.status === "OPEN";
  const idle = !live && !quoting;
  const decider = !!r && can("PROCUREMENT_APPROVE") && r.status === "SUBMITTED";
  const buyer = !!r && can("PROCUREMENT_MANAGE") && r.status === "APPROVED" && idle;
  const canCancel = !!r && idle && ((r.mine && ["SUBMITTED", "RETURNED", "APPROVED"].includes(r.status)) || (can("PROCUREMENT_MANAGE") && r.status === "APPROVED"));
  const b = r?.budget;
  const overBudget = !!b?.overBudget;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={r ? `${r.reqNo}: ${r.title}` : "Requisition"} actions={r ? <RequisitionBadge status={r.status} /> : undefined}>
      {!r ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <div className="mb-5 flex flex-wrap items-center gap-2">
            {decider && !r.mine ? <>
              <Button variant="primary" onClick={() => setMode("approve")}>Approve</Button>
              <Button variant="ghost" onClick={() => setMode("return")}>Return for changes</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("reject")}>Reject</Button>
            </> : null}
            {decider && r.mine ? <span className="text-[12px] text-muted">You raised this, so another general manager decides it.</span> : null}
            {r.mine && r.status === "RETURNED" ? <Button variant="primary" onClick={() => setMode("edit")}>Change and send again</Button> : null}
            {buyer ? <>
              <Button variant="primary" onClick={() => setMode("quotes")}>Get quotes</Button>
              <Button variant="ghost" onClick={() => setMode("order")}>Order directly</Button>
            </> : null}
            {canCancel ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("cancel")}>Cancel requisition</Button> : null}
          </div>
          <SendBack requisition={r} />
          <Facts cols={2} items={[
            ["Department", r.departmentName], ["Category", r.categoryName],
            ["Needed by", date(r.neededBy)], ["Urgency", <Badge key="u" tone={label(URGENCY, r.urgency)[1]}>{label(URGENCY, r.urgency)[0]}</Badge>],
            ["Raised by", `${r.requesterName}, ${dateTime(r.createdAt)}`], ["Estimated total", money(r.estimatedTotal)],
            ["Came from", r.sourceType && r.sourceType !== "OTHER" ? `${SOURCE_TYPE[r.sourceType]}${r.sourceRef ? `, ${r.sourceRef}` : ""}` : "—"],
            [r.status === "REJECTED" ? "Rejected by" : "Decided by", r.decidedName ? `${r.decidedName}, ${dateTime(r.decidedAt)}` : "—"],
          ]} />
          <div className="mt-5 grid gap-4">
            <Text label="Why it is needed" value={r.reason} />
            {r.decisionNote && r.status !== "RETURNED" ? <Text label="Note from the general manager" value={r.decisionNote} /> : null}
            {r.cancelReason ? <Text label="Why it was cancelled" value={r.cancelReason} /> : null}
          </div>
          <Block title="Items">
            <MiniTable rows={r.lines ?? []} pageSize={30} foot={["Total", "", "", money(r.estimatedTotal)]} cols={[
              { h: "Item", c: (l) => <span className="block min-w-40">{l.description}{l.itemCode ? <span className="block font-mono text-[11.5px] text-faint">{l.itemCode}</span> : null}</span> },
              { h: "Quantity", right: true, c: (l) => `${quantityText(l.quantity)} ${UNIT[l.unit] ?? l.unit}` },
              { h: "Estimate each", right: true, c: (l) => money(l.estUnitPrice) },
              { h: "Estimate", right: true, c: (l) => money(l.estimatedAmount) },
            ]} />
          </Block>
          {b ? (
            <Block title={`Budget ${b.year}, before VAT`}>
              {toNumber(b.budget) > 0 ? (
                <Facts cols={4} items={[["Budget", money(b.budget)], ["Already committed", money(b.committed)], ["This request", money(b.thisRequest)],
                  ["Left after it", <span key="l" className={b.overBudget ? "text-bad" : undefined}>{money(b.remaining)}{b.overBudget ? " (over budget)" : ""}</span>]]} />
              ) : <Muted>No budget is set for {b.departmentName} this year.</Muted>}
            </Block>
          ) : null}
          {can("PROCUREMENT_VIEW") && (r.quoteRequestId || r.orders?.length) ? (
            <Block title="Buying">
              <div className="flex flex-wrap gap-x-5 gap-y-1 text-[13px]">
                {r.quoteRequestId ? <Link className="font-mono text-accent hover:underline" href={`/procurement/quotes?open=${r.quoteRequestId}`}>{quote.data?.rfqNo ?? "Quote request"}</Link> : null}
                {(r.orders ?? []).map((o) => <span key={o.id}><Link className="font-mono text-accent hover:underline" href={`/procurement/orders?open=${o.id}`}>{o.poNo}</Link> <span className="text-faint">{o.statusWords}</span></span>)}
              </div>
            </Block>
          ) : null}
          <FilesBlock subjectType="REQUISITION" subjectId={r.id} files={undefined} manage={r.mine || can("PROCUREMENT_MANAGE")} />
          <ConfirmDialog open={mode === "approve"} onClose={() => setMode(null)} title="Approve requisition" description={`${r.reqNo}: ${r.title}`}
            figures={b && toNumber(b.budget) > 0 ? [["Budget before VAT", money(b.budget)], ["Already committed", money(b.committed)], ["This request", money(b.thisRequest)], ["Left after it", money(b.remaining)]] : undefined}
            action="Approve" note={overBudget ? "required" : "optional"} noteLabel={overBudget ? "Why it goes over budget" : "Note"} noteMin={1} noteMax={1000}
            onConfirm={(note) => decide.mutateAsync({ m: "approve", note })} />
          <ConfirmDialog open={mode === "return" || mode === "reject"} onClose={() => setMode(null)} title={mode === "reject" ? "Reject requisition" : "Return for changes"}
            description={`${r.reqNo}: ${r.title}`} action={mode === "reject" ? "Reject" : "Return"} danger={mode === "reject"} note="required"
            noteLabel={mode === "reject" ? "Why it is rejected" : "What must change"} noteMin={3} noteMax={500}
            onConfirm={(note) => decide.mutateAsync({ m: mode === "reject" ? "reject" : "return", note })} />
          <ConfirmDialog open={mode === "cancel"} onClose={() => setMode(null)} title="Cancel requisition" description={`${r.reqNo}: ${r.title}`} action="Cancel requisition" danger
            note="required" noteLabel="Why it is cancelled" noteMin={3} noteMax={500} onConfirm={(note) => decide.mutateAsync({ m: "cancel", note })} />
          {mode === "edit" ? <RequisitionDialog open onClose={() => setMode(null)} initial={r} /> : null}
          {mode === "quotes" ? <QuoteRequestDialog r={r} options={options.data} onClose={() => setMode(null)} /> : null}
          {mode === "order" ? <DirectOrderDialog r={r} options={options.data} onClose={() => setMode(null)} /> : null}
        </div>
      )}
    </Sheet>
  );
}

type FormLine = { description: string; quantity: string; unit: string; price: string; itemId: string };
type Form = { title: string; department: string; category: string; reason: string; neededBy: string; urgency: string; sourceType: SourceType; sourceRef: string; lines: FormLine[] };

const BLANK_LINE: FormLine = { description: "", quantity: "", unit: "PIECE", price: "", itemId: "" };
const BLANK: Form = { title: "", department: "", category: "", reason: "", neededBy: "", urgency: "NORMAL", sourceType: "OTHER", sourceRef: "", lines: [BLANK_LINE] };
const SOURCES = Object.keys(SOURCE_TYPE);

function RequisitionDialog({ open, onClose, initial }: { open: boolean; onClose: () => void; initial?: Requisition }) {
  const options = useOptions(open);
  const [item, setItem] = useQueryState("item", parseAsString);
  const [qty, setQty] = useQueryState("qty", parseAsString);
  const [source, setSource] = useQueryState("source", parseAsString);
  const [ref, setRef] = useQueryState("ref", parseAsString);
  const [f, setF] = React.useState<Form>(BLANK);
  const kind = ITEM_CATEGORY[f.category];
  const usable = (options.data?.items ?? []).filter((i) => !f.category || i.kind === kind);
  const first = today();
  const last = addYears(first, 1);
  React.useEffect(() => {
    if (!open) return;
    if (initial) {
      setF({
        title: initial.title, department: initial.department, category: initial.category, reason: initial.reason, neededBy: initial.neededBy, urgency: initial.urgency,
        sourceType: initial.sourceType ?? "OTHER", sourceRef: initial.sourceRef ?? "",
        lines: (initial.lines ?? []).map((l) => ({ description: l.description, quantity: String(toNumber(l.quantity)), unit: l.unit, price: String(toNumber(l.estUnitPrice)), itemId: l.itemId ?? "" })),
      });
    } else {
      setF({
        ...BLANK, neededBy: today(7), sourceType: (SOURCES.includes(source ?? "") ? source : "OTHER") as SourceType, sourceRef: (ref ?? "").slice(0, 60),
        lines: [{ ...BLANK_LINE, itemId: item ?? "", quantity: qty && !decimalBad(qty, 3, 1_000_000) ? qty : "" }],
      });
    }
  }, [open, initial, item, qty, source, ref]);
  React.useEffect(() => {
    if (!options.data || initial) return;
    setF((cur) => ({ ...cur, lines: cur.lines.map((l) => {
      const it = l.itemId && !l.description ? options.data!.items.find((x) => x.id === l.itemId) : undefined;
      return it ? { ...l, description: it.name, unit: it.uom in UNIT ? it.uom : l.unit } : l;
    }), category: cur.category || ((): string => { const first = options.data!.items.find((x) => x.id === cur.lines[0]?.itemId); return first ? Object.keys(ITEM_CATEGORY).find((c) => ITEM_CATEGORY[c] === first.kind) ?? "" : ""; })() }));
  }, [options.data, initial]);
  const close = () => { onClose(); if (!initial) { void setItem(null); void setQty(null); void setSource(null); void setRef(null); } };
  const body = (): RequisitionInput => ({
    title: f.title.trim(), department: f.department, category: f.category, reason: f.reason.trim(), neededBy: f.neededBy, urgency: f.urgency, sourceType: f.sourceType,
    sourceRef: f.sourceRef.trim() || undefined,
    lines: f.lines.map((l) => ({ description: l.description.trim(), quantity: Number(l.quantity), unit: l.unit, estUnitPrice: Number(l.price), itemId: l.itemId || undefined })),
  });
  const save = useAction(() => initial ? api(`${PROC}/requisitions/${initial.id}`, { method: "PUT", body: body() }) : api(`${PROC}/requisitions`, { method: "POST", body: body() }),
    { success: initial ? "Requisition sent again" : "Requisition sent to the general manager", invalidate, onSuccess: close });
  const setLine = (i: number, patch: Partial<FormLine>) => setF({ ...f, lines: f.lines.map((l, j) => (j === i ? { ...l, ...patch } : l)) });
  const pick = (i: number, id: string) => {
    const it = usable.find((x) => x.id === id);
    setLine(i, it ? { itemId: id, description: it.name, unit: it.uom in UNIT ? it.uom : f.lines[i].unit } : { itemId: "" });
  };
  const dayOk = f.neededBy >= first && f.neededBy <= last;
  const linesOk = f.lines.length >= 1 && f.lines.length <= 30 && f.lines.every((l) => l.description.trim().length >= 2 && !decimalBad(l.quantity, 3, 1_000_000) && !decimalBad(l.price, 2));
  const ok = f.title.trim().length >= 3 && !!f.department && !!f.category && f.reason.trim().length >= 5 && dayOk && linesOk;
  const total = requisitionTotal(f.lines);
  const from = f.sourceType !== "OTHER" ? `${SOURCE_TYPE[f.sourceType]}${f.sourceRef ? `, ${f.sourceRef}` : ""}` : null;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && close()} title={initial ? `Change ${initial.reqNo}` : "New requisition"} className="max-w-3xl"
      description={from ? `Raised from: ${from}` : "Say what is needed and why. The general manager approves it before anything is bought."}
      footer={<><Button variant="ghost" onClick={close}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{initial ? "Send again" : "Send"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Title" className="sm:col-span-2" error={tooShort(f.title, 3)}><Input value={f.title} maxLength={200} onChange={(e) => setF({ ...f, title: e.target.value })} /></Field>
        <Field label="Department"><NativeSelect value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })}><option value="">Choose…</option>
          {(options.data?.departments ?? Object.entries(DEPARTMENT).map(([code, name]) => ({ code, name }))).map((d) => <option key={d.code} value={d.code}>{d.name}</option>)}</NativeSelect></Field>
        <Field label="What kind of purchase"><NativeSelect value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}><option value="">Choose…</option>
          {(options.data?.categories ?? Object.entries(CATEGORY).map(([code, name]) => ({ code, name }))).map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}</NativeSelect></Field>
        <Field label="Needed by" error={f.neededBy && !dayOk ? "From today to a year ahead." : undefined}>
          <Input type="date" value={f.neededBy} min={first} max={last} onChange={(e) => setF({ ...f, neededBy: e.target.value })} />
        </Field>
        <Field label="How urgent"><NativeSelect value={f.urgency} onChange={(e) => setF({ ...f, urgency: e.target.value })}>
          {Object.keys(URGENCY).map((k) => <option key={k} value={k}>{URGENCY[k][0]}</option>)}</NativeSelect></Field>
        <Field label="Why it is needed" className="sm:col-span-2" error={tooShort(f.reason, 5)}><Textarea rows={3} value={f.reason} maxLength={1000} onChange={(e) => setF({ ...f, reason: e.target.value })} /></Field>
        <div className="grid gap-2 sm:col-span-2">
          <p className="text-[13px] font-medium text-fg">Items</p>
          {f.lines.map((l, i) => (
            <div key={i} className="grid gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-[1fr_100px_120px_120px]">
              <Field label="What" className="sm:col-span-4" error={tooShort(l.description, 2)}><Input value={l.description} maxLength={200} onChange={(e) => setLine(i, { description: e.target.value })} /></Field>
              {usable.length ? (
                <Field label="Stock item (optional)" className="sm:col-span-4"><NativeSelect value={l.itemId} onChange={(e) => pick(i, e.target.value)}><option value="">Not a stock item</option>
                  {usable.map((x) => <option key={x.id} value={x.id}>{x.code} {x.name}</option>)}</NativeSelect></Field>
              ) : null}
              <Field label="Quantity"><Input inputMode="decimal" value={l.quantity} className="text-right tabular" onChange={(e) => setLine(i, { quantity: decimalInput(e.target.value).slice(0, 11) })} /></Field>
              <Field label="Unit"><NativeSelect value={l.unit} onChange={(e) => setLine(i, { unit: e.target.value })}>
                {(options.data?.units ?? Object.keys(UNIT)).map((u) => <option key={u} value={u}>{UNIT[u] ?? u}</option>)}</NativeSelect></Field>
              <Field label="Estimate each (GHS)"><Input inputMode="decimal" value={l.price} className="text-right tabular" onChange={(e) => setLine(i, { price: decimalInput(e.target.value).slice(0, 13) })} /></Field>
              <div className="flex items-end justify-between gap-2 text-[13px] text-muted">
                <span className="tabular">{!decimalBad(l.quantity, 3, 1_000_000) && !decimalBad(l.price, 2) ? money(lineTotal(Number(l.quantity), Number(l.price))) : "—"}</span>
                {f.lines.length > 1 ? <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setF({ ...f, lines: f.lines.filter((_, j) => j !== i) })}>Remove</Button> : null}
              </div>
            </div>
          ))}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <Button size="sm" variant="ghost" disabled={f.lines.length >= 30} onClick={() => setF({ ...f, lines: [...f.lines, BLANK_LINE] })}>Add an item</Button>
            <p className="text-[13px] font-medium text-ink">Estimated total {money(total)}</p>
          </div>
        </div>
      </div>
    </Dialog>
  );
}
