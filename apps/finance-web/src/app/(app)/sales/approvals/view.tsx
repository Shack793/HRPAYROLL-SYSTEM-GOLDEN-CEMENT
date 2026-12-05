"use client";

import { Badge, Button, Card, cn, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, Skeleton, Textarea, toNumber } from "@pms/ui";
import { CheckCheck, ClipboardCheck, Clock, Factory, MapPin, Truck, Undo2, UserRound, X } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import * as React from "react";
import { Checks } from "@/components/sales/bits";
import { NoteDialog } from "@/components/sales/order-detail";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Decision, type QueueItem, qty, shortDay, truckCount, waited } from "@/lib/sales";

/** The sales manager's queue: newest first, each order with the facts that matter, decided in one or two clicks. */
export default function ApprovalsView() {
  const can = useCan();
  const params = useSearchParams();
  const focus = params.get("order");
  const queue = useApi<QueueItem[]>("/api/v1/sales/approvals", undefined, { refetchInterval: 30_000 });
  const [selected, setSelected] = React.useState<Set<string>>(new Set());
  const [approving, setApproving] = React.useState<QueueItem | null>(null);
  const [note, setNote] = React.useState<{ item: QueueItem; kind: "return" | "reject" } | null>(null);
  const [results, setResults] = React.useState<{ orderNo?: string; status: string; message?: string | null }[] | null>(null);
  const invalidate = ["/api/v1/sales"];
  const decide = useAction((a: { id: string; kind: "return" | "reject"; note: string }) => api(`/api/v1/sales/orders/${a.id}/${a.kind}`, { body: { note: a.note } }),
    { success: (_o, a) => a.kind === "return" ? "Sent back to the distributor" : "Order rejected", invalidate });
  const many = useAction((ids: string[]) => api<{ orderNo?: string; status: string; message?: string | null }[]>("/api/v1/sales/orders/approve-many", { body: { ids } }),
    { invalidate, onSuccess: (r) => { setResults(r); setSelected(new Set()); } });

  React.useEffect(() => {
    if (!focus) return;
    document.getElementById(`q-${focus}`)?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, [focus, queue.data]);

  const items = queue.data ?? [];
  const clear = items.filter((i) => i.clear && !i.ownOrder);
  const late = items.filter((i) => i.late).length;
  const value = items.reduce((s, i) => s + toNumber(i.order.total), 0);
  const tonnes = items.reduce((s, i) => s + toNumber(i.order.tonnes), 0);
  const trucks = items.reduce((s, i) => s + i.order.trucks, 0);
  const standIn = !can("SALES_APPROVE");

  return (
    <>
      <PageHeader eyebrow="Sales" title="Order approvals"
        actions={clear.length ? (
          <Button variant="primary" loading={many.isPending} disabled={!selected.size} onClick={() => many.mutate([...selected])}>
            <CheckCheck />Approve {selected.size ? selected.size : ""} selected
          </Button>
        ) : null} />

      {standIn ? (
        <div className="mb-5 flex items-center gap-3 rounded-xl border border-accent/30 bg-accent-soft px-4 py-3 text-[13.5px] text-fg">
          <UserRound className="size-4 text-accent" />You see this queue on the days you stand in for the sales manager. Orders you took yourself go to someone else.
        </div>
      ) : null}

      <div className="mb-6 grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <Strip label="Waiting" value={String(items.length)} sub={late ? `${late} over 2 hours` : "None waiting long"} tone={late ? "bad" : undefined} />
        <Strip label="Value" value={money(value, { decimals: false })} sub={`${tonnes.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t · ${truckCount(trucks)}`} />
        <Strip label="All checks clear" value={String(clear.length)} sub="Can be approved together" tone={clear.length ? "good" : undefined} />
        <Strip label="Need a closer look" value={String(items.length - clear.length)} sub="Money, size, capacity or price" tone={items.length - clear.length ? "warn" : undefined} />
      </div>

      {clear.length > 1 ? (
        <div className="mb-3 flex items-center gap-3 text-[13px]">
          <label className="inline-flex cursor-pointer items-center gap-2 font-medium text-fg">
            <input type="checkbox" className="size-4 accent-[var(--accent)]" checked={selected.size === clear.length && clear.length > 0}
              onChange={(e) => setSelected(e.target.checked ? new Set(clear.map((c) => c.order.id)) : new Set())} />
            Select all {clear.length} with clear checks
          </label>
        </div>
      ) : null}

      {queue.isLoading ? <div className="grid gap-3"><Skeleton className="h-44" /><Skeleton className="h-44" /></div> : !items.length ? (
        <Card><EmptyState icon={<ClipboardCheck />} title="Nothing waiting" /></Card>
      ) : (
        <div className="grid gap-3">
          {items.map((i) => (
            <QueueCard key={i.order.id} item={i} focused={focus === i.order.id}
              selected={selected.has(i.order.id)} onSelect={(v) => setSelected((s) => { const n = new Set(s); if (v) n.add(i.order.id); else n.delete(i.order.id); return n; })}
              onApprove={() => setApproving(i)} onReturn={() => setNote({ item: i, kind: "return" })} onReject={() => setNote({ item: i, kind: "reject" })} />
          ))}
        </div>
      )}

      <QuickApprove item={approving} onClose={() => setApproving(null)} />
      <NoteDialog open={!!note} onClose={() => setNote(null)}
        title={note?.kind === "return" ? `Send ${note.item.order.orderNo} back` : `Reject ${note?.item.order.orderNo ?? ""}`}
        label={note?.kind === "return" ? "What should change?" : "Why is it rejected?"} action={note?.kind === "return" ? "Send back" : "Reject order"} danger={note?.kind === "reject"}
        placeholder={note?.kind === "return" ? "For example: tomorrow is full, split it over two days" : "The distributor sees this note"}
        onSubmit={(text) => decide.mutateAsync({ id: note!.item.order.id, kind: note!.kind, note: text })} />
      <Dialog open={!!results} onOpenChange={(o) => !o && setResults(null)} title="Approved" footer={<Button variant="primary" onClick={() => setResults(null)}>Done</Button>}>
        <ul className="grid gap-2 text-[13px]">
          {(results ?? []).map((r, n) => (
            <li key={n} className="flex items-start justify-between gap-3">
              <span className="font-mono">{r.orderNo ?? "—"}</span>
              <span className="text-right">{r.status === "CONFIRMED" ? <Badge tone="good">Confirmed</Badge> : r.status === "CREDIT_HOLD" ? <Badge tone="bad">Waiting for payment</Badge>
                : r.status === "FAILED" || r.message ? <span className="text-warn">{r.message}</span> : <Badge>{r.status}</Badge>}</span>
            </li>
          ))}
        </ul>
      </Dialog>
    </>
  );
}

function Strip({ label, value, sub, tone }: { label: string; value: string; sub: string; tone?: "good" | "warn" | "bad" }) {
  return (
    <div className="rounded-xl border border-border bg-surface px-4 py-3.5 shadow-card">
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={cn("text-[22px] font-semibold tabular text-ink", tone === "bad" && "text-bad", tone === "warn" && "text-warn", tone === "good" && "text-good")}>{value}</p>
      <p className="text-[12px] text-faint">{sub}</p>
    </div>
  );
}

function QueueCard({ item: i, focused, selected, onSelect, onApprove, onReturn, onReject }: {
  item: QueueItem; focused: boolean; selected: boolean; onSelect: (v: boolean) => void; onApprove: () => void; onReturn: () => void; onReject: () => void;
}) {
  const o = i.order;
  const stops = i.checks.filter((c) => c.level === "stop").length;
  return (
    <article id={`q-${o.id}`} className={cn("premium-card grid gap-4 rounded-xl border bg-surface p-5 shadow-card lg:grid-cols-[minmax(0,1.1fr)_minmax(0,1fr)_auto]",
      focused ? "border-accent ring-2 ring-accent/25" : stops ? "border-bad/30" : "border-border")}>
      <div className="flex min-w-0 gap-3">
        {i.clear && !i.ownOrder ? (
          <input type="checkbox" aria-label={`Select ${o.orderNo}`} className="mt-1.5 size-4 shrink-0 accent-[var(--accent)]" checked={selected} onChange={(e) => onSelect(e.target.checked)} />
        ) : <span className="w-4 shrink-0" />}
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <Link href={`/sales/orders/${o.id}`} className="font-mono text-[13px] font-semibold text-ink hover:text-accent">{o.orderNo}</Link>
            <Badge tone={i.late ? "bad" : "neutral"} dot={false}><Clock className="mr-0.5 size-3" />{waited(i.waitingMinutes)}</Badge>
            {o.channel === "OFFICER" ? <Badge tone="violet" dot={false}>By {o.createdName}</Badge> : <Badge tone="accent" dot={false}>Portal</Badge>}
            {i.ownOrder ? <Badge tone="warn" dot={false}>You took this order</Badge> : null}
          </div>
          <Link href={`/sales/distributors/${o.customerId}`} className="mt-1 block truncate text-[16px] font-semibold text-ink hover:text-accent">{o.customerName}</Link>
          <Link href={`/sales/intelligence?customer=${o.customerId}`} className="mt-2 inline-block text-xs font-semibold text-accent-ink hover:underline">Relationship & service history →</Link>
          <p className="text-[12.5px] text-muted">{o.customerCode} · {o.accountType === "ACCOUNT" ? "credit account" : o.accountType.toLowerCase()}{o.officerName ? ` · ${o.officerName}` : ""}</p>
          <ul className="mt-3 grid gap-1 text-[13px]">
            {i.lines.filter((l) => l.kind === "PRODUCT").map((l) => <li key={l.sku} className="flex justify-between gap-3"><span className="truncate text-fg">{l.description}</span><span className="shrink-0 tabular text-muted">{qty(l.quantity, l.uom)}</span></li>)}
          </ul>
          <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-[12.5px] text-muted">
            <span className="inline-flex items-center gap-1.5">{o.collection === "DELIVERY" ? <MapPin className="size-3.5" /> : <Factory className="size-3.5" />}{o.collection === "DELIVERY" ? `Deliver ${shortDay(o.requestedDate)} · ${o.siteName ?? ""}` : `Pickup ${shortDay(o.requestedDate)}`}</span>
            <span className="inline-flex items-center gap-1.5"><Truck className="size-3.5" />{truckCount(o.trucks)} · {toNumber(o.tonnes).toLocaleString("en-GH")} t</span>
          </div>
          {o.notes ? <p className="mt-2 rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-fg">“{o.notes}”</p> : null}
        </div>
      </div>
      <div className="min-w-0 lg:border-l lg:border-border lg:pl-5"><Checks checks={i.checks} compact /></div>
      <div className="flex flex-col items-stretch justify-between gap-3 lg:w-48 lg:items-end">
        <div className="lg:text-right"><p className="text-[12px] text-muted">Total</p><p className="text-[22px] font-semibold tabular text-ink">{money(o.total)}</p></div>
        {i.ownOrder ? <p className="text-[12px] text-muted lg:text-right">Someone else decides this one.</p> : (
          <div className="grid gap-2 lg:w-full">
            <Button variant="primary" onClick={onApprove}><CheckCheck />Approve</Button>
            <div className="grid grid-cols-2 gap-2">
              <Button size="sm" onClick={onReturn}><Undo2 />Return</Button>
              <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={onReject}><X />Reject</Button>
            </div>
          </div>
        )}
      </div>
    </article>
  );
}

function QuickApprove({ item, onClose }: { item: QueueItem | null; onClose: () => void }) {
  const o = item?.order;
  const [day, setDay] = React.useState("");
  const [point, setPoint] = React.useState("");
  const [note, setNote] = React.useState("");
  const [repriced, setRepriced] = React.useState<string | null>(null);
  const [stockReason, setStockReason] = React.useState("");
  React.useEffect(() => { if (o) { setDay(o.requestedDate < today() ? today() : o.requestedDate); setPoint(""); setNote(""); setStockReason(""); setRepriced(null); } }, [o]);
  const bagged = item?.lines.some((l) => l.kind === "PRODUCT" && l.uom === "BAG");
  // Free stock, with production in progress due in time, doesn't cover the order: approving needs a reason, kept on the
  // order's history.
  const stockShort = !!item?.checks.some((c) => c.key === "stock" && c.level === "warn");
  const approve = useAction(() => api<Decision>(`/api/v1/sales/orders/${o!.id}/approve`, { body: { note: note || null, scheduledDate: day, loadingPoint: point ? Number(point) : null, stockReason: stockReason.trim() || null } }), {
    success: (d) => d.repriced ? "Prices changed: check the new total" : d.order.status === "CONFIRMED" ? `${d.order.orderNo} confirmed: loading slips issued` : `${d.order.orderNo} approved: waiting for payment or credit`,
    invalidate: ["/api/v1/sales"],
    onSuccess: (d) => { if (d.repriced) setRepriced(d.message); else onClose(); },
  });
  // A collection day moved before the production that covered the order makes the API ask for the reason too.
  const short = stockShort || approve.error?.problem.code === "STOCK_SHORT";
  React.useEffect(() => { approve.reset(); }, [o?.id]); // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <Dialog open={!!item} onOpenChange={(v) => !v && onClose()} title={o ? `Approve ${o.orderNo}` : "Approve"} description={o ? `${o.customerName} · ${money(o.total)} · ${truckCount(o.trucks)}` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={approve.isPending} disabled={short && stockReason.trim().length < 5} onClick={() => approve.mutate(undefined)}><CheckCheck />{repriced ? "Approve at the new price" : short ? "Approve short of stock" : "Approve"}</Button></>}>
      {o && item ? (
        <div className="grid gap-4">
          {repriced ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[13px] text-warn">{repriced}</p> : null}
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label={o.collection === "DELIVERY" ? "Delivery day" : "Pickup day"} hint={day !== o.requestedDate ? `They asked for ${shortDay(o.requestedDate)}` : "As asked"}>
              <Input type="date" value={day} min={today()} onChange={(e) => setDay(e.target.value)} />
            </Field>
            {bagged ? (
              <Field label="Loading point" hint="Left empty: the quietest point that day">
                <NativeSelect value={point} onChange={(e) => setPoint(e.target.value)}><option value="">Quietest</option>{[1, 2, 3, 4].map((p) => <option key={p} value={p}>Point {p}</option>)}</NativeSelect>
              </Field>
            ) : null}
          </div>
          <Checks checks={item.checks} compact />
          {short ? (
            <Field label="Why approve although free stock doesn't cover it?" hint="Kept on the order's history; production sees the shortfall">
              <Textarea rows={2} value={stockReason} onChange={(e) => setStockReason(e.target.value)} placeholder="For example: kiln 2 output covers it before the pickup day" />
            </Field>
          ) : null}
          <Field label="Note to the distributor (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
        </div>
      ) : null}
    </Dialog>
  );
}
