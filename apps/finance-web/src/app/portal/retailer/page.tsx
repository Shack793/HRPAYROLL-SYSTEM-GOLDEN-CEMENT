"use client";

import { Button, cn, EmptyState, money, relative, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { ArrowRight, CalendarDays, CircleAlert, Clock3, Mail, PackageCheck, PackagePlus, Pencil, Phone, ShieldCheck, Store, Truck, Undo2 } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { DashboardHero, HeroLink } from "@/components/dashboard-hero";
import { TruckBoard } from "@/components/portal/widgets";
import { limitText, type Standing, trim } from "@/components/portal/retailers/review";
import { OrderBadge, Progress } from "@/components/sales/bits";
import { useApi } from "@/lib/api";
import { useMe, useRetailer } from "@/lib/me";
import { type OrderView, priced, shortDay, truckCount } from "@/lib/sales";

type Home = {
  name: string;
  distributor: { name: string; code: string; phone: string | null; email: string | null };
  owner: { name: string; email: string } | null;
  pricesVisible: boolean;
  standing: Standing;
  counts: { waiting: number; declined: number; drafts: number; returned: number; in_progress: number; on_the_way: number; delivered_month: number };
  needsYou: OrderView[];
  waiting: OrderView[];
  active: OrderView[];
  recent: OrderView[];
  drafts: OrderView[];
  monthly: { month: string; tonnes: string; orders: number }[];
  lastOrder: { id: string; order_no: string } | null;
};

/** A retailer's home: their own orders through their distributor, what waits for the distributor, and their trucks. */
export default function RetailerHome() {
  const me = useMe();
  const retailer = useRetailer();
  const router = useRouter();
  React.useEffect(() => { if (!retailer) router.replace("/portal"); }, [retailer, router]);
  const q = useApi<Home>(retailer ? "/api/v1/portal/retailer/home" : null, undefined, { refetchInterval: 20_000 });
  const greeting = useGreeting();

  if (!retailer) return <Skeleton className="h-72 rounded-2xl" />;
  if (q.error) return <EmptyState icon={<CircleAlert />} title="Your home is unavailable right now" description={q.error.message} action={<Button onClick={() => q.refetch()}>Try again</Button>} />;
  if (!q.data) return <div className="portal-lounge"><Skeleton className="h-48 rounded-3xl" /><div className="grid grid-cols-2 gap-3 xl:grid-cols-4">{[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-32 rounded-2xl" />)}</div><Skeleton className="h-80" /></div>;

  const h = q.data;
  const d = h.distributor.name;
  const s = h.standing;
  const limited = !!s.limitUnit && s.percent != null;
  const first = (me.name ?? h.name ?? "").split(" ")[0] || "there";
  return (
    <div className="portal-lounge">
      <div className="portal-enter">
        <DashboardHero title="Your orders"
          description={<>{greeting}, {first} · ordering through <strong className="font-semibold text-ink">{d}</strong> · {h.counts.in_progress + h.counts.on_the_way ? `${h.counts.in_progress + h.counts.on_the_way} order${h.counts.in_progress + h.counts.on_the_way === 1 ? "" : "s"} on the way to you` : "nothing on the way yet"}{h.counts.waiting ? ` · ${h.counts.waiting} waiting for ${d}` : ""}</>}>
          <HeroLink href="/portal/tracking">Your deliveries</HeroLink>
          {h.lastOrder ? <HeroLink href={`/portal/order?from=${h.lastOrder.id}`}>Order again</HeroLink> : null}
          <Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />Order cement</Link></Button>
        </DashboardHero>
      </div>

      <div className="portal-enter flex flex-wrap items-start gap-3 rounded-2xl border border-accent/20 bg-accent-soft/60 p-4 text-[13px]">
        <ShieldCheck className="mt-0.5 size-4 shrink-0 text-accent" />
        <p className="min-w-0 flex-1 text-muted">
          {s.needsApproval
            ? <>Your orders go to <strong className="text-ink">{d}</strong> first. Once they approve, Golden Cement prepares them and you follow every truck here.</>
            : <>Your orders go straight to Golden Cement on <strong className="text-ink">{d}</strong>’s account. You follow every truck here.</>}
          {!h.pricesVisible ? " Prices are agreed with your distributor." : null}
        </p>
        {limited ? <span className="shrink-0 rounded-full bg-surface px-2.5 py-1 text-[12px] font-semibold text-ink">{limitText(s, (v) => money(v, { decimals: false }))}</span> : null}
      </div>

      <StatGrid className="portal-enter grid-cols-2 gap-3 sm:gap-4">
        <StatCard label={`Waiting for ${short(d)}`} value={h.counts.waiting} tone={h.counts.waiting ? "warn" : undefined}
          sub={h.counts.waiting ? "They approve before Golden Cement sees it" : s.needsApproval ? "Nothing waiting" : "Your orders don't need approval"}
          href="/portal/orders?status=DRAFT" onNavigate={router.push} />
        <StatCard label="On the way" value={h.counts.in_progress + h.counts.on_the_way}
          sub={h.counts.on_the_way ? `${h.counts.on_the_way} left the plant` : "Approved and being prepared"} href="/portal/orders?status=ACTIVE" onNavigate={router.push} />
        <StatCard label="This month" value={toNumber(s.tonnes)} suffix=" t" decimals={toNumber(s.tonnes) % 1 ? 1 : 0}
          meter={limited ? s.percent : null} tone={limited && (s.percent ?? 0) >= 90 ? "warn" : undefined}
          sub={limited ? limitText(s, (v) => money(v, { decimals: false })) : `${s.orders} order${s.orders === 1 ? "" : "s"} placed`}
          trend={trend(h.monthly)} trendLabels={trendLabels(h.monthly)} trendFormat={(v) => `${trim(v)} t`} />
        <StatCard label="Delivered this month" value={h.counts.delivered_month} tone={h.counts.delivered_month ? "good" : undefined}
          sub={h.counts.declined ? `${h.counts.declined} declined: change and resend` : "Delivered and received"} href="/portal/orders?status=ALL" onNavigate={router.push} />
      </StatGrid>

      {h.needsYou.length || h.drafts.length ? (
        <section className="portal-enter">
          <div className="portal-section-head"><div><h2>Your next move</h2><p>Things only you can do</p></div></div>
          <div className="portal-attention">
            {h.needsYou.map((o) => {
              const k = nextMove(o);
              return (
                <Link key={o.id} href={`/portal/orders/${o.id}`}>
                  {k.icon}
                  <span className="min-w-0"><strong>{k.title}</strong><small className="block truncate">{o.orderNo} · {k.detail}</small></span>
                  <ArrowRight className="ml-auto" />
                </Link>
              );
            })}
            {h.drafts.map((o) => (
              <Link key={o.id} href={`/portal/order?edit=${o.id}`}>
                <Pencil />
                <span className="min-w-0"><strong>Finish your draft</strong><small className="block truncate">{o.orderNo} · started {relative(o.createdAt)}</small></span>
                <ArrowRight className="ml-auto" />
              </Link>
            ))}
          </div>
        </section>
      ) : null}

      {h.waiting.length ? (
        <section className="portal-panel portal-enter" aria-label={`Waiting for ${d}`}>
          <div className="portal-section-head"><div><p className="portal-eyebrow">With {d}</p><h2>Waiting for approval</h2></div></div>
          <ul className="grid gap-2.5">
            {h.waiting.map((o) => (
              <li key={o.id}>
                <Link href={`/portal/orders/${o.id}`} className="flex flex-wrap items-center gap-3 rounded-xl border border-warn/30 bg-warn-soft/50 p-3 hover:border-warn/60">
                  <Clock3 className="size-4 shrink-0 text-warn" />
                  <span className="min-w-[12rem] flex-1">
                    <span className="block font-mono text-[12.5px] font-semibold text-ink">{o.orderNo}</span>
                    <span className="block text-[12.5px] text-muted">{trim(o.tonnes)} t · {truckCount(o.trucks)} · {o.collection === "DELIVERY" ? `delivery to ${o.siteName ?? "your site"}` : "pickup at Tsopoli"} {shortDay(o.requestedDate)}</span>
                  </span>
                  <span className="flex items-center gap-3 max-sm:w-full max-sm:justify-between max-sm:pl-7">
                    <span className="text-[12px] text-faint">sent {relative(o.reviewRequestedAt ?? o.updatedAt)}</span>
                    <OrderBadge status={o.status} review={o.reviewStatus} portal />
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      <div className="portal-two-column portal-enter">
        <section className="portal-panel" aria-label="Your orders on the way">
          <div className="portal-section-head"><div><p className="portal-eyebrow">On the way</p><h2>Your next collections & deliveries</h2></div><Link href="/portal/orders" className="text-xs text-accent-ink">All my orders →</Link></div>
          {!h.active.length ? (
            <EmptyState icon={<CalendarDays />} title="Nothing on the way yet" description={s.needsApproval ? `Order cement and ${d} approves it.` : "Order cement and Golden Cement prepares it."}
              action={<Button asChild variant="primary"><Link href="/portal/order"><PackagePlus />Order cement</Link></Button>} />
          ) : h.active.map((o) => (
            <Link className="portal-order-card" key={o.id} href={`/portal/orders/${o.id}`}>
              <div className="flex flex-wrap items-center justify-between gap-2"><strong className="text-sm text-ink">{shortDay(o.scheduledDate ?? o.requestedDate)}</strong><OrderBadge status={o.status} portal /></div>
              <p className="mt-2 text-xs text-muted">{o.orderNo} · {trim(o.tonnes)} t · {truckCount(o.trucks)} · {o.collection === "DELIVERY" ? o.siteName : "Collect at Tsopoli"}{priced(o) ? ` · ${money(o.total)}` : ""}</p>
              <div className="mt-4"><Progress status={o.status} /></div>
            </Link>
          ))}
        </section>
        <div className="grid content-start gap-5">
          <MonthlyTonnes monthly={h.monthly} />
          <section className="portal-panel" aria-label="Your distributor">
            <div className="portal-section-head"><div><p className="portal-eyebrow">Your distributor</p><h2>{d}</h2></div></div>
            <ul className="grid gap-2.5 text-[13px]">
              {h.owner ? <li className="flex items-center gap-2.5"><Store className="size-4 text-accent" /><span>{h.owner.name}<span className="block text-[12px] text-muted">Approves your orders</span></span></li> : null}
              {h.distributor.phone ? <li><a href={`tel:${h.distributor.phone}`} className="flex items-center gap-2.5 hover:text-accent"><Phone className="size-4 text-accent" />{h.distributor.phone}</a></li> : null}
              {h.distributor.email || h.owner?.email ? <li><a href={`mailto:${h.distributor.email ?? h.owner?.email}`} className="flex items-center gap-2.5 break-all hover:text-accent"><Mail className="size-4 shrink-0 text-accent" />{h.distributor.email ?? h.owner?.email}</a></li> : null}
            </ul>
          </section>
        </div>
      </div>

      <div className="portal-enter"><TruckBoard compact /></div>

      {h.recent.length ? (
        <section className="portal-panel portal-enter" aria-label="Your recent orders">
          <div className="portal-section-head"><div><h2>Recent orders</h2><p>Everything you’ve sent</p></div><Link href="/portal/orders?status=ALL" className="text-xs text-accent-ink">See all →</Link></div>
          <ul className="divide-y divide-border">
            {h.recent.map((o) => (
              <li key={o.id}>
                <Link href={`/portal/orders/${o.id}`} className="flex flex-wrap items-center gap-3 py-2.5 text-[13px] hover:text-accent">
                  <span className="font-mono text-[12.5px] text-fg">{o.orderNo}</span>
                  <OrderBadge status={o.status} review={o.reviewStatus} portal />
                  <span className="text-muted">{trim(o.tonnes)} t · {shortDay(o.scheduledDate ?? o.requestedDate)}</span>
                  <span className="ml-auto tabular text-faint">{priced(o) ? money(o.total) : relative(o.createdAt)}</span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
    </div>
  );
}

function nextMove(o: OrderView): { title: string; detail: string; icon: React.ReactNode } {
  if (o.status === "DRAFT" && o.reviewStatus === "DECLINED") return { title: `Declined by ${o.reviewedName ?? "your distributor"}`, detail: o.reviewNote ?? "Change it and send it again", icon: <Undo2 /> };
  if (o.status === "RETURNED") return { title: "Changes requested", detail: o.decisionNote ?? "Change it and send it again", icon: <Pencil /> };
  if (o.status === "DISPATCHED") return { title: "Confirm your delivery", detail: "Tell us it arrived, or report a problem", icon: <PackageCheck /> };
  return { title: "Add your trucks", detail: "Name the trucks and drivers collecting it", icon: <Truck /> };
}

/** Tonnes per month for the last six months, the same window as the distributor's insights. */
function MonthlyTonnes({ monthly }: { monthly: Home["monthly"] }) {
  const months = sixMonths(monthly);
  const max = Math.max(1, ...months.map((m) => toNumber(m.tonnes)));
  const total = months.reduce((a, m) => a + toNumber(m.tonnes), 0);
  return (
    <section className="portal-panel" aria-label="Your last six months">
      <div className="portal-section-head"><div><p className="portal-eyebrow">Six months</p><h2>{trim(total)} t delivered or on the way</h2></div></div>
      <ol className="grid h-36 grid-cols-6 items-end gap-2" aria-label="Tonnes each month">
        {months.map((m, i) => {
          const v = toNumber(m.tonnes);
          return (
            <li key={m.month} className="group relative flex h-full flex-col justify-end gap-1.5 text-center" title={`${label(m.month)}: ${trim(v)} t, ${m.orders} order${m.orders === 1 ? "" : "s"}`}>
              <span className="text-[11px] tabular text-muted opacity-0 transition group-hover:opacity-100">{trim(v)}</span>
              <span className={cn("mx-auto w-full max-w-9 rounded-t-[4px]", i === 5 ? "bg-accent" : "bg-accent/35")} style={{ height: `${Math.max(v ? 6 : 2, (v / max) * 100)}%` }} />
              <span className="text-[11px] text-faint">{label(m.month)}</span>
            </li>
          );
        })}
      </ol>
    </section>
  );
}

function sixMonths(monthly: Home["monthly"]) {
  const y = Number(new Intl.DateTimeFormat("en", { timeZone: "Africa/Accra", year: "numeric" }).format(new Date()));
  const m = Number(new Intl.DateTimeFormat("en", { timeZone: "Africa/Accra", month: "numeric" }).format(new Date()));
  return Array.from({ length: 6 }, (_, i) => {
    const key = new Date(Date.UTC(y, m - 6 + i, 1)).toISOString().slice(0, 7);
    return monthly.find((x) => x.month === key) ?? { month: key, tonnes: "0", orders: 0 };
  });
}
const trend = (monthly: Home["monthly"]) => sixMonths(monthly).map((m) => toNumber(m.tonnes));
const trendLabels = (monthly: Home["monthly"]) => sixMonths(monthly).map((m) => label(m.month));
const label = (month: string) => new Date(`${month}-01T00:00:00Z`).toLocaleDateString("en-GB", { month: "short", timeZone: "UTC" });
const short = (name: string) => name.length > 22 ? `${name.slice(0, 20)}…` : name;

function useGreeting() {
  const [g, setG] = React.useState("Welcome back");
  React.useEffect(() => {
    const update = () => {
      const h = Number(new Intl.DateTimeFormat("en-GB", { timeZone: "Africa/Accra", hour: "numeric", hourCycle: "h23" }).format(new Date()));
      setG(h < 12 ? "Good morning" : h < 17 ? "Good afternoon" : "Good evening");
    };
    update();
    const id = setInterval(update, 60_000);
    return () => clearInterval(id);
  }, []);
  return g;
}
