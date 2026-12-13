"use client";

import { Badge, Button, cn, EmptyState, money, PageHeader, relative, Segmented, Skeleton, toNumber } from "@pms/ui";
import { ArrowDownUp, ArrowRight, CalendarDays, ClipboardList, FileText, Hourglass, MessageSquareText, PackagePlus, RotateCcw, Store, Truck, Wallet } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SupplierStrip } from "@/components/portal/shop/shop";
import { type PayStage, Tracker } from "@/components/portal/retailers/orders";
import { useApi } from "@/lib/api";
import { BILLING, type BillingOverview, INVOICE_STATUS, type RetailerInvoice } from "@/lib/retailer-billing";
import { accraToday, dayWords, qty, type RetailerOrder, type RetailerOrderList, type Shop, statusOf } from "@/lib/stock";

const MINE = [
  { value: "OPEN", label: "In progress" },
  { value: "DELIVERED", label: "Received" },
  { value: "CLOSED", label: "Declined or cancelled" },
  { value: "ALL", label: "All" },
] as const;

const owns = (name: string) => (/s$/i.test(name) ? `${name}'` : `${name}'s`);
const invoicePage = (i: RetailerInvoice) => `/portal/retailer-billing/invoices/${i.id}`;
/** "today" / "yesterday" / "Thu 18 Dec", for the middle of a sentence. */
const inSentence = (iso: string) => { const w = dayWords(iso); return /^(Today|Tomorrow|Yesterday)$/.test(w) ? w.toLowerCase() : w; };

/** Where the money stands on an order: payment comes before the bags go, except on approved credit. */
export function payStage(o: RetailerOrder, inv: RetailerInvoice | null | undefined, checking: boolean, owner = false): PayStage | null {
  if (o.status === "DECLINED" || o.status === "CANCELLED") return null;
  if (!inv || inv.status === "VOID") {
    if (o.status === "WAITING") return { label: "Payment", done: false, note: "After approval" };
    return o.status === "DELIVERED" ? null : { label: "Payment", done: false, note: owner ? "Not recorded yet" : "Pay them first" };
  }
  const balance = toNumber(inv.balance);
  if (inv.terms === "CREDIT") return { label: "On credit", done: true, note: balance > 0 ? `Due ${dayWords(inv.due_date)}` : "Paid in full" };
  if (balance <= 0) return { label: "Paid", done: true, note: "Paid in full" };
  if (checking) return { label: "Payment", done: false, note: owner ? "To confirm" : "Being checked" };
  return { label: "Payment", done: false, note: inv.payment_status === "PART_PAID" ? "Part paid" : "Not paid yet" };
}

/** A retailer's own orders, each with where it is, what is owed on it, and what to do next. */
export function MyOrders() {
  const [view, setView] = useQueryState("view", parseAsString.withDefault("OPEN"));
  const [sort, setSort] = useQueryState("sort", parseAsString.withDefault("newest"));
  const list = useApi<RetailerOrderList>("/api/v1/portal/retailer-orders", { view, sort: sort === "oldest" ? "oldest" : "newest" }, { keepPrevious: true, refetchInterval: 20_000 });
  const shop = useApi<Shop>("/api/v1/portal/shop");
  const billing = useApi<BillingOverview>(BILLING, undefined, { refetchInterval: 30_000 });
  const mine = useApi<{ earlier: number }>("/api/v1/portal/retailer/home");
  const distributor = shop.data?.distributor.name ?? "your distributor";
  const c = list.data?.counts;
  const count = (v: string) => !c ? undefined : v === "OPEN" ? c.waiting + c.approved : v === "DELIVERED" ? c.delivered : v === "CLOSED" ? c.closed : c.total;

  const invoices = React.useMemo(() => new Map((billing.data?.invoices ?? []).filter((i) => i.status !== "VOID").map((i) => [i.order_id, i])), [billing.data]);
  const checking = React.useMemo(() => new Set((billing.data?.payments ?? []).filter((p) => p.status === "REPORTED" && p.invoice_id).map((p) => p.invoice_id!)), [billing.data]);
  // What they still have to pay before the bags can go (credit is paid by its due date instead).
  const due = [...invoices.values()].filter((i) => i.terms !== "CREDIT" && toNumber(i.balance) > 0 && !checking.has(i.id));
  const dueTotal = due.reduce((s, i) => s + toNumber(i.balance), 0);

  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Your orders" title="My orders"
        actions={<Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />Order cement</Link></Button>} />

      {shop.data ? (
        <SupplierStrip distributor={shop.data.distributor} terms={shop.data.paymentTerms}>
          {checking.size ? <Link className="shop-chip" href="/portal/retailer-billing"><Hourglass />{checking.size} payment{checking.size === 1 ? "" : "s"} being checked</Link> : null}
        </SupplierStrip>
      ) : <Skeleton className="h-[88px] rounded-[22px]" />}

      {due.length ? (
        <section className="mo-due" aria-label="To pay">
          <span className="mo-due-icon" aria-hidden><Wallet /></span>
          <div className="mo-due-text">
            <p className="text-[15px] font-semibold text-ink"><span className="tabular">{money(dueTotal)}</span> to pay on {due.length} order{due.length === 1 ? "" : "s"}</p>
            <p className="text-[12.5px] text-muted">Pay {distributor} first. They hand over your cement once the payment is confirmed.</p>
          </div>
          <Button variant="primary" asChild><Link href={due.length === 1 ? invoicePage(due[0]!) : "/portal/retailer-billing"}>Pay now<ArrowRight /></Link></Button>
        </section>
      ) : null}

      <div className="mo-toolbar">
        <div className="mo-tabs"><Segmented value={view} onChange={(v) => void setView(v === "OPEN" ? null : v)} options={MINE.map((m) => ({ value: m.value, label: m.label, count: count(m.value) }))} /></div>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
          {mine.data?.earlier ? <Link href="/portal/orders?earlier=1" className="shrink-0 text-[12.5px] text-accent-ink hover:underline">Earlier orders ({mine.data.earlier}) →</Link> : null}
          <SortSwitch value={sort} onChange={(v) => void setSort(v === "newest" ? null : v)} />
        </div>
      </div>

      {!list.data ? <div className="grid gap-3">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-[150px] rounded-[20px]" />)}</div>
        : list.data.items.length ? (
          <div className="mo-list">
            {list.data.items.map((o, i) => {
              const inv = invoices.get(o.id) ?? null;
              return <Row key={o.id} o={o} i={i} distributor={distributor} inv={inv} checking={!!inv && checking.has(inv.id)} />;
            })}
          </div>
        ) : (
          <EmptyState icon={<ClipboardList />} title={view === "OPEN" ? "No orders in progress" : "Nothing here yet"}
            description={`Order from ${owns(distributor)} stock and follow it here.`}
            action={<Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />Order cement</Link></Button>} />
        )}
    </div>
  );
}

function Row({ o, i, distributor, inv, checking }: { o: RetailerOrder; i: number; distributor: string; inv: RetailerInvoice | null; checking: boolean }) {
  const pay = payStage(o, inv, checking);
  const open = o.status === "WAITING" || o.status === "APPROVED";
  const balance = inv ? toNumber(inv.balance) : 0;
  const owing = !!inv && inv.terms !== "CREDIT" && balance > 0 && o.status !== "DECLINED" && o.status !== "CANCELLED";
  const deliver = o.handover === "DELIVER";
  const base = statusOf(o.status, o.handover, false, distributor);
  const st = o.status === "APPROVED" && owing && !checking ? { label: `Approved · pay to ${deliver ? "get it delivered" : "collect"}`, tone: "warn" as const }
    : o.status === "APPROVED" && checking ? { label: "Approved · payment being checked", tone: "accent" as const } : base;
  const late = open && o.wanted_on.slice(0, 10) < accraToday();
  const first = o.lines[0];
  const kg = first?.description.match(/(\d+(?:\.\d+)?)\s*kg/i)?.[1];
  const href = `/portal/retailer-orders/${o.id}`;
  return (
    <article className={cn("mo-row", owing && o.status === "APPROVED" && !checking && "is-due", !open && o.status !== "DELIVERED" && "is-closed")} style={{ "--i": i } as React.CSSProperties} aria-label={o.order_no}>
      <div className="mo-row-top">
        <Link href={href} className="mo-id">
          <span className={cn("shop-bag is-small", first?.uom === "TONNE" && "is-bulk")} aria-hidden><b>{first?.uom === "TONNE" ? "BULK" : kg ? `${kg}KG` : "BAG"}</b></span>
          <span className="min-w-0">
            <span className="flex flex-wrap items-center gap-x-2.5 gap-y-1">
              <b className="mo-qty">{o.lines.map((l) => qty(l.quantity, l.uom)).join(" + ")}</b>
              <Badge tone={st.tone}>{st.label}</Badge>
            </span>
            <span className="mt-1 block truncate text-[12.5px] text-fg">{o.lines.map((l) => l.description).join(", ")}</span>
            <span className="mt-0.5 block text-[11.5px] text-muted"><span className="font-mono">{o.order_no}</span> · placed {relative(o.created_at)}</span>
          </span>
        </Link>
        <div className="mo-track"><Tracker o={o} owner={false} distributor={distributor} pay={pay} /></div>
        <div className="mo-side">
          {o.total != null ? <b className="mo-total">{money(o.total)}</b> : <span className="text-[12px] text-muted">{toNumber(o.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 2 })} t</span>}
          <div className="flex flex-wrap justify-end gap-2">
            {owing && !checking && open ? <Button size="sm" variant="primary" asChild><Link href={invoicePage(inv!)}><Wallet />Pay {money(balance)}</Link></Button> : null}
            {!open ? <Button size="sm" asChild><Link href={`/portal/order?again=${o.id}`}><RotateCcw />Order again</Link></Button> : null}
            <Button size="sm" variant="ghost" asChild><Link href={href} aria-label={`Open ${o.order_no}`}>Details<ArrowRight /></Link></Button>
          </div>
        </div>
      </div>

      <div className="mo-foot">
        <span>{deliver ? <Truck aria-hidden /> : <Store aria-hidden />}{deliver ? <>Deliver to <b>{o.deliver_to}</b></> : <>Collect from <b>{owns(distributor)} store</b></>}</span>
        <span className={cn(late && "is-late")}><CalendarDays aria-hidden />{o.status === "DELIVERED" && o.delivered_at ? <>{deliver ? "Delivered" : "Collected"} <b>{inSentence(o.delivered_at)}</b></> : <>{late ? "Was wanted" : "Wanted"} <b>{inSentence(o.wanted_on)}</b></>}</span>
        {inv ? <Link href={invoicePage(inv)} className="mo-invoice"><FileText aria-hidden /><span className="font-mono">{inv.invoice_no}</span>
          <span className={cn("mo-paid", `is-${inv.overdue ? "bad" : INVOICE_STATUS[inv.payment_status].tone}`)}>{inv.overdue ? "Overdue" : checking ? "Being checked" : INVOICE_STATUS[inv.payment_status].label}</span></Link> : null}
        {o.note ? <span className="min-w-0"><MessageSquareText aria-hidden /><i className="truncate">&ldquo;{o.note}&rdquo;</i></span> : null}
      </div>

      {o.status === "DECLINED" ? <p className="mo-why">{distributor} declined it{o.decision_note ? <>: <b>{o.decision_note}</b></> : "."}</p> : null}
      {o.status === "CANCELLED" ? <p className="mo-why is-neutral">Cancelled{o.cancelled_name ? ` by ${o.cancelled_name}` : ""}{o.cancel_note ? <>: <b>{o.cancel_note}</b></> : "."}</p> : null}
    </article>
  );
}

/** Newest first (the default) or oldest first: the order every order list follows. */
export function SortSwitch({ value, onChange }: { value: string; onChange: (v: "newest" | "oldest") => void }) {
  const current = value === "oldest" ? "oldest" : "newest";
  return (
    <div className="mo-sort" role="radiogroup" aria-label="Sort orders">
      <ArrowDownUp aria-hidden />
      {([["newest", "Newest first"], ["oldest", "Oldest first"]] as const).map(([v, label]) => (
        <button key={v} type="button" role="radio" aria-checked={current === v} onClick={() => onChange(v)}>{label}</button>
      ))}
    </div>
  );
}
