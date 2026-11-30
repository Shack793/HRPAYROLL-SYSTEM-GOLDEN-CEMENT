"use client";

import { Badge, Button, Card, CardHeader, cn, compactMoney, date, EmptyState, MiniBars, money, relative, Ring, Skeleton, toNumber } from "@pms/ui";
import { CalendarCheck, Check, ClipboardCheck, HandCoins, MessageSquarePlus, PackagePlus, Phone, Truck, UserPlus } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { ActivityDialog } from "@/components/sales/activity-dialog";
import { OrderBadge, SlipBadge } from "@/components/sales/bits";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useMe } from "@/lib/me";
import { type OrderView, qty, shortDay, type SlipView, truckCount } from "@/lib/sales";

type Day = {
  today: string; name: string;
  kpis: { distributors: number; month_tonnes: string; month_value: string; month_target: string | null; waiting: number; credit_holds: number; to_send: number; loading: number; follow_ups: number };
  needsYou: OrderView[];
  loadingToday: SlipView[];
  followUps: { id: string; customer_id: string; customer_name: string; kind: string; note: string; due_on: string | null }[];
  callList: { id: string; name: string; code: string; phone: string | null; last_order_at: string; days_quiet: number }[];
  recent: OrderView[];
  daily: { day: string; tonnes: string }[];
};
type StandIn = { id: string; deputy_id: string; deputy_name: string; from_date: string; until_date: string; active: boolean };

/** A sales officer's day: what needs them, today's trucks, follow-ups and who to call. */
export default function MyDay() {
  const me = useMe();
  const { data } = useApi<Day>("/api/v1/sales/my-day", undefined, { refetchInterval: 60_000 });
  const standIns = useApi<StandIn[]>("/api/v1/sales/stand-ins");
  const [log, setLog] = React.useState<{ id: string; name: string } | null>(null);
  const done = useAction((id: string) => api(`/api/v1/sales/activities/${id}/done`, { body: {} }), { success: "Done", invalidate: ["/api/v1/sales"] });
  if (!data) return <div className="grid gap-4"><Skeleton className="h-24" /><div className="grid gap-4 md:grid-cols-4">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-28" />)}</div><Skeleton className="h-72" /></div>;
  const k = data.kpis;
  const target = toNumber(k.month_target);
  const pct = target ? Math.round((toNumber(k.month_tonnes) / target) * 100) : 0;
  const mine = (standIns.data ?? []).filter((s) => s.deputy_id === me.id);
  const activeStandIn = mine.find((s) => s.active);
  const nextStandIn = mine.find((s) => !s.active && s.from_date > today());
  const first = (me.name ?? "").split(/\s+/)[0];

  return (
    <>
      <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">My day · {shortDay(data.today)}</p>
          <h1 className="mt-1 text-[26px] font-semibold leading-tight text-ink">Hello{first ? `, ${first}` : ""}</h1>
          <p className="mt-1 text-[14px] text-muted">{k.distributors} distributors · {data.needsYou.length ? `${data.needsYou.length} need${data.needsYou.length === 1 ? "s" : ""} you` : "nothing waiting on you"} · {data.loadingToday.length} trucks loading today</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button asChild><Link href="/sales/applications?new=1"><UserPlus />New distributor</Link></Button>
          <Button variant="primary" asChild><Link href="/sales/orders/new"><PackagePlus />Take an order</Link></Button>
        </div>
      </div>

      {activeStandIn ? (
        <Link href="/sales/approvals" className="mb-5 flex items-center gap-3 rounded-xl border border-accent/35 bg-accent-soft px-4 py-3 text-[13.5px] text-fg hover:border-accent">
          <ClipboardCheck className="size-4 text-accent" /><span className="flex-1">You're standing in for the sales manager until {date(activeStandIn.until_date)}. Orders waiting for approval are yours to decide.</span><span className="font-semibold text-accent">Open approvals</span>
        </Link>
      ) : nextStandIn ? (
        <p className="mb-5 rounded-xl border border-border bg-surface-2 px-4 py-3 text-[13px] text-muted">You'll stand in for the sales manager from {date(nextStandIn.from_date)} to {date(nextStandIn.until_date)}.</p>
      ) : null}

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-5">
        <div className="premium-card flex items-center gap-4 rounded-xl border border-border bg-surface p-5 shadow-card">
          <Ring value={Math.min(100, pct)} size={70} tone={pct >= 100 ? "good" : pct >= 70 ? "accent" : "warn"}><span className="text-[14px] font-semibold tabular">{target ? `${pct}%` : "—"}</span></Ring>
          <div><p className="text-[12.5px] font-medium text-muted">Your month</p><p className="text-[21px] font-semibold tabular text-ink">{toNumber(k.month_tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</p>
            <p className="text-[12px] text-faint">{target ? `of ${target.toLocaleString("en-GH")} t target` : "No target set"} · {compactMoney(k.month_value)}</p></div>
        </div>
        <Kpi icon={<ClipboardCheck />} label="With the sales manager" value={k.waiting} sub="Your distributors' orders" href="/sales/orders?status=SUBMITTED" />
        <Kpi icon={<HandCoins />} label="Waiting for payment" value={k.credit_holds} sub="Approved, money not in yet" tone={k.credit_holds ? "bad" : undefined} href="/sales/orders?status=CREDIT_HOLD" />
        <Kpi icon={<Truck />} label="To send for loading" value={k.to_send} sub={k.loading ? `${k.loading} sent: mark loaded when done` : "Confirmed orders"} tone={k.to_send ? "warn" : undefined} href="/sales/orders?status=CONFIRMED" />
        <Kpi icon={<CalendarCheck />} label="Follow-ups due" value={k.follow_ups} sub="Calls and visits you planned" tone={k.follow_ups ? "warn" : undefined} />
      </div>

      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <div className="grid gap-6">
          <Card>
            <CardHeader title="Needs you" description="Payment to chase, orders sent back, orders to send for loading or mark loaded" />
            {!data.needsYou.length ? <EmptyState icon={<Check />} title="All clear" description="Nothing is waiting on you right now." className="py-10" /> : (
              <ul className="divide-y divide-border border-t border-border">
                {data.needsYou.map((o) => (
                  <li key={o.id}>
                    <Link href={`/sales/orders/${o.id}`} className="flex flex-wrap items-center gap-3 px-5 py-3.5 hover:bg-surface-2">
                      <div className="min-w-0 flex-1">
                        <p className="truncate font-medium text-fg">{o.customerName}</p>
                        <p className="truncate text-[12.5px] text-muted">{o.status === "CREDIT_HOLD" ? o.creditMessage : o.status === "RETURNED" ? o.decisionNote : o.status === "DRAFT" ? "Your draft: finish and send it" : o.status === "CONFIRMED" ? `Send for loading · ${shortDay(o.scheduledDate)}` : o.status === "LOADING" ? "Mark as loaded once the trucks are loaded" : `Add trucks for ${shortDay(o.scheduledDate)}`}</p>
                      </div>
                      <span className="text-right"><OrderBadge status={o.status} /><span className="mt-1 block font-mono text-[11.5px] text-faint">{o.orderNo} · {compactMoney(o.total)}</span></span>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </Card>

          <Card>
            <CardHeader title="Loading today" description="Your distributors' trucks at the plant" actions={<Link href="/sales/plan" className="text-[13px] font-medium text-accent hover:underline">Loading plan</Link>} />
            {!data.loadingToday.length ? <EmptyState icon={<Truck />} title="No trucks today" className="py-10" /> : (
              <ul className="divide-y divide-border border-t border-border">
                {data.loadingToday.map((s) => (
                  <li key={s.id} className="flex flex-wrap items-center gap-3 px-5 py-3">
                    <span className="w-28 font-mono text-[13.5px] font-semibold text-ink">{s.vehicleReg ?? "—"}</span>
                    <span className="min-w-0 flex-1"><span className="block truncate text-[13px] font-medium text-fg">{s.customerName}</span><span className="text-[12px] text-muted">{qty(s.quantity, s.uom)}{s.loadingPoint ? ` · point ${s.loadingPoint}` : ""} · {s.orderNo}</span></span>
                    <SlipBadge status={s.status} />
                  </li>
                ))}
              </ul>
            )}
          </Card>

          <Card>
            <CardHeader title="Recent orders" />
            <ul className="divide-y divide-border border-t border-border">
              {data.recent.map((o) => (
                <li key={o.id}>
                  <Link href={`/sales/orders/${o.id}`} className="flex items-center gap-3 px-5 py-3 hover:bg-surface-2">
                    <span className="min-w-0 flex-1"><span className="block truncate text-[13.5px] font-medium text-fg">{o.customerName}</span><span className="text-[12px] text-faint">{o.orderNo} · {shortDay(o.scheduledDate ?? o.requestedDate)} · {truckCount(o.trucks)}</span></span>
                    <span className="text-right text-[13px] font-semibold tabular text-ink">{money(o.total, { decimals: false })}</span>
                    <OrderBadge status={o.status} />
                  </Link>
                </li>
              ))}
            </ul>
          </Card>
        </div>

        <div className="grid gap-6">
          <Card className="p-5">
            <div className="mb-3 flex items-baseline justify-between"><h3 className="text-[15px] font-semibold text-ink">Your tonnes this month</h3><span className="text-[12px] text-faint">by day</span></div>
            <MiniBars data={data.daily.map((d) => toNumber(d.tonnes))} labels={data.daily.map((d) => shortDay(d.day))} format={(v) => `${v.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t`} height={120} />
          </Card>
          <Card>
            <CardHeader title="Follow-ups" description="Calls and visits you planned" />
            {!data.followUps.length ? <p className="px-5 pb-5 text-[13px] text-muted">Nothing planned. Log a call with a due date to be reminded.</p> : (
              <ul className="grid gap-2 px-5 pb-5">
                {data.followUps.map((f) => (
                  <li key={f.id} className="flex items-start gap-3 rounded-lg border border-border p-3">
                    <div className="min-w-0 flex-1">
                      <p className="text-[13px] font-medium text-fg"><Link href={`/sales/distributors/${f.customer_id}`} className="hover:text-accent">{f.customer_name}</Link> · {f.kind === "VISIT" ? "Visit" : f.kind === "CALL" ? "Call" : "Note"}</p>
                      <p className="text-[12.5px] text-muted">{f.note}</p>
                      {f.due_on ? <p className={cn("mt-0.5 text-[11.5px]", f.due_on <= data.today ? "font-semibold text-warn" : "text-faint")}>Due {shortDay(f.due_on)}</p> : null}
                    </div>
                    <Button size="sm" variant="ghost" onClick={() => done.mutate(f.id)}><Check />Done</Button>
                  </li>
                ))}
              </ul>
            )}
          </Card>
          <Card>
            <CardHeader title="Worth a call" description="Your distributors who haven't ordered in 3 weeks" />
            {!data.callList.length ? <p className="px-5 pb-5 text-[13px] text-muted">Everyone has ordered recently.</p> : (
              <ul className="grid gap-1 px-3 pb-4">
                {data.callList.map((c) => (
                  <li key={c.id} className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-surface-2">
                    <span className="min-w-0 flex-1"><Link href={`/sales/distributors/${c.id}`} className="block truncate text-[13.5px] font-medium text-fg hover:text-accent">{c.name}</Link>
                      <span className="text-[11.5px] text-faint">Last order {relative(c.last_order_at)}{c.phone ? ` · ${c.phone}` : ""}</span></span>
                    <Badge tone={c.days_quiet > 30 ? "bad" : "warn"} dot={false}>{c.days_quiet} d</Badge>
                    <Button size="icon-sm" variant="ghost" aria-label={`Log a call with ${c.name}`} onClick={() => setLog({ id: c.id, name: c.name })}><MessageSquarePlus /></Button>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>
      <ActivityDialog target={log} onClose={() => setLog(null)} />
    </>
  );
}

function Kpi({ icon, label, value, sub, tone, href }: { icon: React.ReactNode; label: string; value: number; sub: string; tone?: "bad" | "warn"; href?: string }) {
  const body = (
    <>
      <div className="flex items-center justify-between"><p className="text-[12.5px] font-medium text-muted">{label}</p><span className="text-faint [&_svg]:size-4">{icon}</span></div>
      <p className={cn("mt-1 text-[26px] font-semibold tabular text-ink", tone === "bad" && value && "text-bad", tone === "warn" && value && "text-warn")}>{value}</p>
      <p className="text-[12px] text-faint">{sub}</p>
    </>
  );
  return href ? <Link href={href} className="premium-card rounded-xl border border-border bg-surface p-5 shadow-card hover:border-border-strong">{body}</Link>
    : <div className="premium-card rounded-xl border border-border bg-surface p-5 shadow-card">{body}</div>;
}
