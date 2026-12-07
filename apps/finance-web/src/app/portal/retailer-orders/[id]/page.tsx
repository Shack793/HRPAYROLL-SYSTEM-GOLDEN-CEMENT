"use client";

import { Badge, Button, cn, dateTime, EmptyState, Meter, money, Skeleton, toNumber, number } from "@pms/ui";
import { ArrowLeft, Ban, Check, CheckCheck, CircleDot, Mail, MapPin, MessageSquareText, Phone, RotateCcw, Store, Truck, X } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { limitWords, OrderActions, StoreChecks, Tracker } from "@/components/portal/retailers/orders";
import { OrderBilling } from "@/components/portal/billing/order-billing";
import { payStage } from "@/components/portal/retailers/my-orders";
import { useApi } from "@/lib/api";
import { dayWords, perUnit, qty, type RetailerOrderDetail, statusOf, type Step } from "@/lib/stock";
import { HistoryFold } from "@/components/history-fold";

const STEP: Record<Step["kind"], { label: string; icon: React.ReactNode; tone: string }> = {
  PLACED: { label: "Placed", icon: <CircleDot />, tone: "bg-accent-soft text-accent-ink" },
  APPROVED: { label: "Approved", icon: <Check />, tone: "bg-good-soft text-good" },
  DECLINED: { label: "Declined", icon: <X />, tone: "bg-bad-soft text-bad" },
  COLLECTED: { label: "Collected", icon: <CheckCheck />, tone: "bg-good-soft text-good" },
  DELIVERED: { label: "Delivered", icon: <Truck />, tone: "bg-good-soft text-good" },
  CANCELLED: { label: "Cancelled", icon: <Ban />, tone: "bg-surface-3 text-muted" },
};

/** One retailer order, for the distributor (with what the store has) or the retailer (with how to reach the distributor). */
export default function RetailerOrderPage() {
  const { id } = useParams<{ id: string }>();
  const q = useApi<RetailerOrderDetail>(`/api/v1/portal/retailer-orders/${id}`, undefined, { refetchInterval: 15_000 });
  if (q.error) return <EmptyState title={q.error.status === 404 ? "This order isn't here" : "The order couldn't be loaded"} description={q.error.message}
    action={<Button asChild><Link href="/portal/retailer-orders">All orders</Link></Button>} />;
  if (!q.data) return <div className="grid gap-4"><Skeleton className="h-36 rounded-[22px]" /><div className="portal-two-column"><Skeleton className="h-96 rounded-[22px]" /><Skeleton className="h-72 rounded-[22px]" /></div></div>;
  const d = q.data, o = d.order, owner = d.owner;
  const st = statusOf(o.status, o.handover, owner, d.distributor.name);
  const short = d.checks?.some((c) => !c.enough) && (o.status === "WAITING" || o.status === "APPROVED");
  const s = d.standing;

  return (
    <div className="portal-lounge">
      <div>
        <Link href="/portal/retailer-orders" className="mb-3 inline-flex items-center gap-1.5 text-[12.5px] text-muted hover:text-fg"><ArrowLeft className="size-3.5" />{owner ? "Retailer orders" : "My orders"}</Link>
        <section className="portal-panel grid gap-6">
          <div className="flex flex-wrap items-start justify-between gap-4">
            <div className="min-w-0">
              <p className="portal-eyebrow">{owner ? `From ${o.retailer_name}` : `Ordered from ${d.distributor.name}`}</p>
              <h1 className="mt-1 flex flex-wrap items-center gap-3 text-[26px] font-semibold tracking-[-0.03em] text-ink"><span className="font-mono">{o.order_no}</span><Badge tone={st.tone}>{st.label}</Badge></h1>
              <p className="mt-1 text-[13px] text-muted">Placed {dateTime(o.created_at)} · wanted {dayWords(o.wanted_on).toLowerCase()}</p>
            </div>
            <div className="flex flex-wrap gap-2">
              <OrderActions o={o} can={d.can} owner={owner} blocked={!!short} />
              {d.can.orderAgain && o.status !== "WAITING" ? <Button asChild><Link href={`/portal/order?again=${o.id}`}><RotateCcw />Order again</Link></Button> : null}
            </div>
          </div>
          <Tracker o={o} owner={owner} distributor={d.distributor.name} pay={payStage(o, d.invoice, false, owner)} />
        </section>
      </div>

      <OrderBilling detail={d} />
      <div className="portal-two-column">
        <section className="portal-panel grid gap-5" aria-label="What was ordered">
          <div className="portal-section-head !mb-0"><div><h2>What&apos;s in it</h2><p>{toNumber(o.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 2 })} t in all</p></div></div>
          <ul className="grid gap-2">
            {o.lines.map((l) => (
              <li key={l.sku} className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-border bg-surface-2 px-4 py-3">
                <div className="min-w-0">
                  <p className="text-[14px] font-semibold text-ink">{l.description}</p>
                  <p className="text-[12px] text-muted">{l.unit_price != null ? `${money(l.unit_price)} ${perUnit(l.uom)}` : "Price from your distributor"}</p>
                </div>
                <div className="text-right">
                  <p className="text-[16px] font-semibold tabular text-ink">{qty(l.quantity, l.uom)}</p>
                  {l.amount != null ? <p className="text-[12.5px] tabular text-muted">{money(l.amount)}</p> : null}
                </div>
              </li>
            ))}
          </ul>
          {o.total != null ? <div className="flex items-baseline justify-between border-t border-dashed border-border pt-3"><span className="text-[13px] text-muted">Total</span><span className="text-[24px] font-semibold tracking-[-0.03em] tabular text-ink">{money(o.total)}</span></div> : null}
          <div className="grid gap-2 text-[13px]">
            <p className="flex items-start gap-2 text-fg">{o.handover === "DELIVER" ? <MapPin className="mt-0.5 size-4 shrink-0 text-accent-ink" /> : <Store className="mt-0.5 size-4 shrink-0 text-accent-ink" />}
              {o.handover === "DELIVER" ? <>Deliver to <b>{o.deliver_to}</b></> : owner ? `${o.retailer_name} collects it from your store` : `You collect it from ${d.distributor.name}'s store`}</p>
            {o.note ? <p className="flex items-start gap-2 text-muted"><MessageSquareText className="mt-0.5 size-4 shrink-0" />“{o.note}”</p> : null}
          </div>
          {o.status === "DECLINED" && o.decision_note ? <Reason tone="bad" title={`${owner ? "You" : d.distributor.name} declined it`} text={o.decision_note} /> : null}
          {o.status === "CANCELLED" ? <Reason tone="neutral" title={`Cancelled by ${o.cancelled_name ?? "—"}`} text={o.cancel_note} /> : null}
        </section>

        <div className="grid gap-5">
          {owner && (o.status === "WAITING" || o.status === "APPROVED") && d.checks?.length ? (
            <section className="portal-panel grid gap-3" aria-label="Your store">
              <div className="portal-section-head !mb-0"><div><h2>Your store</h2><p>{short ? "Not enough for this order right now." : "Enough for this order, after the others you've approved."}</p></div>
                <Link href="/portal/stock" className="text-xs text-accent-ink">Stock →</Link></div>
              <StoreChecks checks={d.checks} lines={o.lines} />
            </section>
          ) : null}
          {owner && s && limitWords(s) ? (
            <section className="portal-panel grid gap-2" aria-label="Their limit">
              <h2 className="text-[15px] font-semibold text-ink">{o.retailer_name}&apos;s limit</h2>
              <Meter value={s.percent} />
              <p className="text-[12.5px] text-muted">{limitWords(s)} · {number(s.orders)} order{s.orders === 1 ? "" : "s"}</p>
            </section>
          ) : null}
          {!owner ? (
            <section className="portal-panel grid gap-3" aria-label="Your distributor">
              <h2 className="text-[15px] font-semibold text-ink">{d.distributor.name}</h2>
              <p className="text-[12.5px] text-muted">You pay them directly. Call them about anything on this order.</p>
              <div className="flex flex-wrap gap-2">
                {d.distributor.phone ? <Button asChild><a href={`tel:${d.distributor.phone}`}><Phone />{d.distributor.phone}</a></Button> : null}
                {d.distributor.email ? <Button variant="ghost" asChild><a href={`mailto:${d.distributor.email}`}><Mail />Email</a></Button> : null}
              </div>
            </section>
          ) : null}
          <HistoryFold title="What happened" count={d.steps.length}
            latest={d.steps.length ? { text: STEP[d.steps[d.steps.length - 1].kind].label, at: d.steps[d.steps.length - 1].at } : null}>
            <ol className="relative grid gap-4 before:absolute before:bottom-3 before:left-[15px] before:top-3 before:w-px before:bg-border">
              {d.steps.map((x, i) => {
                const k = STEP[x.kind];
                return (
                  <li key={i} className="relative flex gap-3">
                    <span className={cn("z-[1] grid size-8 shrink-0 place-items-center rounded-full [&_svg]:size-4", k.tone)}>{k.icon}</span>
                    <div className="min-w-0 pt-1">
                      <p className="text-[13px] font-semibold text-ink">{k.label}{x.by ? <span className="font-normal text-muted"> by {x.by}</span> : null}</p>
                      <p className="text-[11.5px] text-faint">{dateTime(x.at)}</p>
                      {x.note && x.kind !== "PLACED" ? <p className="mt-1 text-[12.5px] text-muted">“{x.note}”</p> : null}
                    </div>
                  </li>
                );
              })}
            </ol>
          </HistoryFold>
        </div>
      </div>
    </div>
  );
}

function Reason({ tone, title, text }: { tone: "bad" | "neutral"; title: string; text: string | null }) {
  return (
    <div className={cn("rounded-2xl border px-4 py-3", tone === "bad" ? "border-bad/30 bg-bad-soft" : "border-border bg-surface-2")}>
      <p className={cn("text-[13px] font-semibold", tone === "bad" ? "text-bad" : "text-fg")}>{title}</p>
      {text ? <p className="mt-0.5 text-[13px] text-fg">“{text}”</p> : null}
    </div>
  );
}
