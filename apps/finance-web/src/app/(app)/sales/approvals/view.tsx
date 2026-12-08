"use client";

import { Badge, Button, Card, CardHeader, cn, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, Skeleton, StatCard, StatGrid, Textarea, toNumber } from "@pms/ui";
import { CheckCheck, ClipboardCheck, Clock, Factory, MapPin, Truck, Undo2, UserRound, Warehouse, X } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import * as React from "react";
import { ChangesSinceApproval, Checks } from "@/components/sales/bits";
import { NoteDialog } from "@/components/sales/order-detail";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Decision, type QueueItem, qty, shortDay, type StockLine, truckCount, waited } from "@/lib/sales";

/** The sales manager's queue: newest first, each order with the facts that matter, decided in one or two clicks. */
export default function ApprovalsView() {
  const can = useCan();
  const params = useSearchParams();
  const focus = params.get("order");
  const queue = useApi<QueueItem[]>("/api/v1/sales/approvals", undefined, { refetchInterval: 30_000 });
  const stock = useApi<StockLine[]>("/api/v1/sales/stock", undefined, { refetchInterval: 60_000 });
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
  const [show, setShow] = React.useState<null | "late" | "clear" | "review">(null);
  const shown = show === "late" ? items.filter((i) => i.late) : show === "clear" ? clear : show === "review" ? items.filter((i) => !(i.clear && !i.ownOrder)) : items;
  const pick = (k: "late" | "clear" | "review") => setShow(show === k ? null : k);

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

      <StatGrid className="mb-6">
        <StatCard label="Waiting" value={queue.data ? items.length : null} tone={late ? "bad" : undefined} onClick={late ? () => pick("late") : undefined} active={show === "late"}
          sub={late ? <span className="text-bad">{late} waiting over 2 hours</span> : "None waiting long"} />
        <StatCard label="Value" value={queue.data ? value : null} money sub={`${tonnes.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t · ${truckCount(trucks)}`} />
        <StatCard label="All checks clear" value={queue.data ? clear.length : null} tone={clear.length ? "good" : undefined} onClick={() => pick("clear")} active={show === "clear"}
          sub="Can be approved together" />
        <StatCard label="Need a closer look" value={queue.data ? items.length - clear.length : null} tone={items.length - clear.length ? "warn" : undefined}
          onClick={() => pick("review")} active={show === "review"} sub="Money, stock, size, capacity or price" />
      </StatGrid>

      {stock.data?.length ? <StockNow lines={stock.data} /> : null}
      {show ? (
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
          <span className="min-w-0 flex-1">{shown.length} order{shown.length === 1 ? "" : "s"} {show === "late" ? "waiting over 2 hours" : show === "clear" ? "with every check clear" : "that need a closer look"}</span>
          <button type="button" onClick={() => setShow(null)} className="font-semibold hover:underline">Show all</button>
        </div>
      ) : null}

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
          {shown.map((i) => (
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

const LEVEL: Record<StockLine["level"], { label: string; tone: "good" | "warn" | "bad"; bar: string }> = {
  OK: { label: "Enough stock", tone: "good", bar: "bg-good" },
  LOW: { label: "Running low", tone: "warn", bar: "bg-warn" },
  OUT: { label: "None free", tone: "bad", bar: "bg-bad" },
};

/** Stock beside the queue: what is in the store, what orders have claimed (approved or waiting), and what is still free. */
function StockNow({ lines }: { lines: StockLine[] }) {
  return (
    <Card className="mb-6">
      <CardHeader title={<span className="inline-flex items-center gap-2"><Warehouse className="size-4 text-accent" />Cement in the store</span>}
        description="Free stock is the cement in the store that no order has claimed yet: it goes down as soon as an order is placed. You can still approve an order that needs more than this. The plant will make the extra." />
      <div className="grid gap-px overflow-hidden rounded-b-xl border-t border-border bg-border sm:grid-cols-2 xl:grid-cols-3">
        {lines.map((l) => <StockTile key={l.sku} line={l} />)}
      </div>
    </Card>
  );
}

function StockTile({ line: l }: { line: StockLine }) {
  const inStore = Math.max(0, toNumber(l.inStore));
  const promised = toNumber(l.promised);
  const free = toNumber(l.free);
  const waiting = toNumber(l.waiting);
  const lv = LEVEL[l.level];
  const amount = (n: number) => l.uom === "TONNE" ? `${n.toLocaleString("en-GH", { maximumFractionDigits: 1 })} t` : qty(Math.round(n), l.uom);
  const promisedShare = inStore > 0 ? Math.min(1, promised / inStore) : 1;
  const waitingShare = inStore > 0 ? Math.min(1 - promisedShare, waiting / inStore) : 0;
  return (
    <div className="grid content-start gap-3 bg-surface px-5 py-4">
      <div className="flex items-start justify-between gap-3">
        <p className="min-w-0 truncate text-[13.5px] font-semibold text-ink" title={l.name}>{l.name}</p>
        <Badge tone={lv.tone}>{lv.label}</Badge>
      </div>
      <div>
        <p className="text-[24px] font-semibold leading-none tabular text-ink">{amount(Math.max(0, free))}<span className="ml-1.5 text-[13px] font-medium text-muted">free</span></p>
        {free < 0 ? <p className="mt-1 text-[12.5px] text-bad">Orders need {amount(-free)} more than the store has</p> : null}
      </div>
      <div className="flex h-2 gap-0.5" role="img" aria-label={`${amount(inStore)} in the store: ${amount(Math.min(promised, inStore))} set aside for approved orders, ${amount(Math.min(waiting, Math.max(0, inStore - promised)))} held for orders awaiting approval, ${amount(Math.max(0, free))} free`}>
        {inStore === 0 ? <span className="h-full flex-1 rounded-full bg-surface-3" /> : <>
          {promisedShare > 0 ? <span className="h-full rounded-full bg-muted/35" style={{ width: `${promisedShare * 100}%` }} /> : null}
          {waitingShare > 0 ? <span className="h-full rounded-full bg-warn/45" style={{ width: `${waitingShare * 100}%` }} /> : null}
          {promisedShare + waitingShare < 1 ? <span className={cn("h-full flex-1 rounded-full", lv.bar)} /> : null}
        </>}
      </div>
      <dl className="grid grid-cols-3 gap-3 text-[12px]">
        <div className="flex flex-col justify-between gap-0.5"><dt className="leading-snug text-faint">Total in the store</dt><dd className="font-medium tabular text-fg">{amount(toNumber(l.inStore))}</dd></div>
        <div className="flex flex-col justify-between gap-0.5"><dt className="leading-snug text-faint">Set aside for approved orders</dt><dd className="font-medium tabular text-fg">{amount(promised)}</dd></div>
        <div className="flex flex-col justify-between gap-0.5"><dt className="leading-snug text-faint">Held for orders awaiting approval</dt><dd className="font-medium tabular text-fg">{amount(waiting)}</dd></div>
      </dl>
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
            {i.amendment ? <Badge tone="warn" dot={false}>Changed after approval</Badge> : null}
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
          {i.amendment ? <ChangesSinceApproval amendment={i.amendment} compact className="mt-3" title="What changed since you approved it" /> : null}
        </div>
      </div>
      <div className="min-w-0 lg:border-l lg:border-border lg:pl-5"><Checks checks={i.checks} compact /></div>
      <div className="flex flex-col items-stretch justify-between gap-3 lg:w-48 lg:items-end">
        <div className="lg:text-right"><p className="text-[12px] text-muted">Total</p><p className="text-[22px] font-semibold tabular text-ink">{money(o.total)}</p></div>
        {i.ownOrder ? <p className="text-[12px] text-muted lg:text-right">Someone else decides this one.</p> : (
          <div className="grid gap-2 lg:w-full">
            <Button variant="primary" onClick={onApprove}><CheckCheck />{i.amendment ? "Approve again" : "Approve"}</Button>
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
  React.useEffect(() => { if (o) { setDay(o.requestedDate < today() ? today() : o.requestedDate); setPoint(""); setNote(""); setRepriced(null); } }, [o]);
  const bagged = item?.lines.some((l) => l.kind === "PRODUCT" && l.uom === "BAG");
  const approve = useAction(() => api<Decision>(`/api/v1/sales/orders/${o!.id}/approve`, { body: { note: note || null, scheduledDate: day, loadingPoint: point ? Number(point) : null } }), {
    success: (d) => d.repriced ? "Prices changed: check the new total" : d.order.status === "CONFIRMED" ? `${d.order.orderNo} confirmed: loading slips issued` : `${d.order.orderNo} approved: waiting for payment or credit`,
    invalidate: ["/api/v1/sales"],
    onSuccess: (d) => { if (d.repriced) setRepriced(d.message); else onClose(); },
  });
  return (
    <Dialog open={!!item} onOpenChange={(v) => !v && onClose()} title={o ? `${item?.amendment ? "Approve the changed" : "Approve"} ${o.orderNo}` : "Approve"} description={o ? `${o.customerName} · ${money(o.total)} · ${truckCount(o.trucks)}` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={approve.isPending} onClick={() => approve.mutate(undefined)}><CheckCheck />{repriced ? "Approve at the new price" : item?.amendment ? "Approve with these changes" : "Approve"}</Button></>}>
      {o && item ? (
        <div className="grid gap-4">
          {repriced ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[13px] text-warn">{repriced}</p> : null}
          {item.amendment ? <ChangesSinceApproval amendment={item.amendment} compact title="What changed since you approved it"
            note="Approving issues new loading slips for the order as it is now. Not happy with the changes? Return it to the distributor or reject it." /> : null}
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
          <Field label="Note to the distributor (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
        </div>
      ) : null}
    </Dialog>
  );
}
