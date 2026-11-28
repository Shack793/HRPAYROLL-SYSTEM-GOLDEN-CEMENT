"use client";

import { Badge, Button, Card, CardHeader, cn, compactMoney, Meter, MiniBars, money, PageHeader, pctChange, relative, Ring, SegmentedBar, Skeleton, StatCard, toNumber } from "@pms/ui";
import { ArrowRight, Ban, ClipboardCheck, Gauge, Phone, Scale, Truck, Warehouse } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useApi } from "@/lib/api";
import { type OrderStatus, type QueueItem, shortDay, STATUS_META, waited } from "@/lib/sales";

type Overview = {
  today: string;
  kpis: {
    waiting: number; oldest_waiting: string | null; late: number; approved_today: number; credit_holds: number; credit_hold_value: string;
    month_tonnes: string; month_value: string; last_month_same_days_tonnes: string; month_target: string; today_tonnes: string; today_trucks: number;
    held_trucks: number; open_claims: number; applications_waiting: number; active_distributors: number; distributors: number; avg_decision_minutes: string | null;
  };
  daily: { day: string; tonnes: string; value: string }[];
  pipeline: { status: OrderStatus; orders: number; tonnes: string; value: string }[];
  topDistributors: { id: string; name: string; code: string; tonnes: string; value: string; orders: number }[];
  capacity: { date: string; booked: number; capacity: number; waiting: number }[];
  team: { officer_id: string; officer_name: string; target: string | null; tonnes: string; value: string; orders: number; distributors: number; active: number; activities: number }[];
  quiet: { id: string; name: string; code: string; phone: string | null; officer_name: string | null; last_order_at: string; days_quiet: number }[];
  queue: QueueItem[];
};

const PIPE: { status: OrderStatus; color: string }[] = [
  { status: "SUBMITTED", color: "var(--warn)" }, { status: "RETURNED", color: "var(--violet)" }, { status: "CREDIT_HOLD", color: "var(--bad)" },
  { status: "CONFIRMED", color: "var(--good)" }, { status: "LOADING", color: "var(--chart-1)" }, { status: "DISPATCHED", color: "var(--chart-2)" },
];

/** The sales manager's view of the business: what's waiting, how the month is going, the plant's next days and the team. */
export default function SalesOverview() {
  const router = useRouter();
  const { data } = useApi<Overview>("/api/v1/sales/overview", undefined, { refetchInterval: 60_000 });
  if (!data) return <div className="grid gap-4"><Skeleton className="h-20" /><div className="grid gap-4 md:grid-cols-4">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-32" />)}</div><Skeleton className="h-80" /></div>;
  const k = data.kpis;
  const target = toNumber(k.month_target);
  const mtd = toNumber(k.month_tonnes);
  const pct = target ? Math.round((mtd / target) * 100) : 0;
  const pipeTotal = data.pipeline.reduce((s, p) => s + p.orders, 0);
  const daily = data.daily.map((d) => toNumber(d.tonnes));
  const labels = data.daily.map((d) => shortDay(d.day));

  return (
    <>
      <PageHeader eyebrow="Sales" title="Sales overview" description={`Orders, tonnes and the plant's next days · ${shortDay(data.today)}`}
        actions={<><Button asChild><Link href="/sales/plan"><Warehouse />Loading plan</Link></Button><Button variant="primary" asChild><Link href="/sales/approvals"><ClipboardCheck />Approvals{k.waiting ? ` · ${k.waiting}` : ""}</Link></Button></>} />

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Waiting for you" icon={<ClipboardCheck />} value={k.waiting} href="/sales/approvals" onNavigate={router.push}
          sub={k.waiting ? <span className={k.late ? "text-bad" : undefined}>{k.late ? `${k.late} over 2 hours · ` : ""}oldest {k.oldest_waiting ? relative(k.oldest_waiting) : "—"}</span> : "Queue is clear"} />
        <div className="premium-card flex items-center gap-4 rounded-xl border border-border bg-surface p-5 shadow-card">
          <Ring value={Math.min(100, pct)} size={74} tone={pct >= 100 ? "good" : pct >= 70 ? "accent" : "warn"}><span className="text-[15px] font-semibold tabular">{pct}%</span></Ring>
          <div className="min-w-0">
            <p className="text-[12.5px] font-medium text-muted">Month so far</p>
            <p className="text-[22px] font-semibold tabular text-ink">{mtd.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</p>
            <p className="text-[12px] text-faint">of {target.toLocaleString("en-GH")} t target · {compactMoney(k.month_value)}</p>
          </div>
        </div>
        <StatCard label="Loading today" icon={<Truck />} value={k.today_trucks} suffix=" trucks" href="/sales/plan" onNavigate={router.push}
          sub={`${toNumber(k.today_tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t${k.held_trucks ? ` · ${k.held_trucks} held at the weighbridge` : ""}`} />
        <StatCard label="Waiting for payment" icon={<Ban />} value={k.credit_holds} href="/sales/orders?status=CREDIT_HOLD" onNavigate={router.push}
          sub={k.credit_holds ? `${money(k.credit_hold_value, { decimals: false })} approved, not yet covered` : "No approved order is stuck"} />
      </div>

      <div className="mb-6 grid items-start gap-6 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader title="Tonnes sold, last 30 days" description={(() => {
            const d = pctChange(mtd, k.last_month_same_days_tonnes);
            return d === null ? "Approved orders by pickup or delivery day" : `${d >= 0 ? "Up" : "Down"} ${Math.abs(Math.round(d))}% on the same days last month`;
          })()} />
          <div className="px-5 pb-5"><MiniBars data={daily} labels={labels} format={(v) => `${v.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t`} height={180} /></div>
        </Card>
        <Card>
          <CardHeader title="Orders in progress" description={`${pipeTotal} orders between sent and delivered`} />
          <div className="grid gap-4 px-5 pb-5">
            <SegmentedBar height={10} parts={PIPE.map((p) => ({ label: STATUS_META[p.status].label, value: data.pipeline.find((x) => x.status === p.status)?.orders ?? 0, color: p.color }))} />
            <ul className="grid gap-2 text-[13px]">
              {PIPE.map((p) => {
                const row = data.pipeline.find((x) => x.status === p.status);
                return (
                  <li key={p.status}>
                    <Link href={`/sales/orders?status=${p.status}`} className="flex items-center gap-2.5 rounded-lg px-1.5 py-1 hover:bg-surface-2">
                      <span className="size-2.5 rounded-sm" style={{ background: p.color }} aria-hidden />
                      <span className="flex-1 text-fg">{STATUS_META[p.status].label}</span>
                      <span className="tabular text-muted">{toNumber(row?.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</span>
                      <span className="w-8 text-right font-semibold tabular text-ink">{row?.orders ?? 0}</span>
                    </Link>
                  </li>
                );
              })}
            </ul>
          </div>
        </Card>
      </div>

      <div className="mb-6 grid items-start gap-6 xl:grid-cols-2">
        <Card>
          <CardHeader title="The plant's next 7 days" description="Trucks booked against what the four loading points can take" actions={<Link href="/sales/plan" className="text-[13px] font-medium text-accent hover:underline">Plan</Link>} />
          <ul className="grid gap-2.5 px-5 pb-5">
            {data.capacity.map((d) => {
              const used = d.capacity ? (d.booked / d.capacity) * 100 : 0;
              const asked = d.capacity ? (d.waiting / d.capacity) * 100 : 0;
              return (
                <li key={d.date} className="grid grid-cols-[88px_minmax(0,1fr)_92px] items-center gap-3 text-[13px]">
                  <span className="font-medium text-fg">{shortDay(d.date)}</span>
                  <span className="flex h-2.5 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${d.booked} booked, ${d.waiting} waiting, of ${d.capacity}`}>
                    <span className={cn("h-full", used >= 100 ? "bg-bad" : used >= 80 ? "bg-warn" : "bg-accent")} style={{ width: `${Math.min(100, used)}%` }} />
                    <span className="h-full bg-warn/45" style={{ width: `${Math.max(0, Math.min(100 - used, asked))}%` }} />
                  </span>
                  <span className="text-right tabular text-muted">{d.booked}{d.waiting ? <span className="text-warn"> +{d.waiting}</span> : null} / {d.capacity}</span>
                </li>
              );
            })}
          </ul>
        </Card>
        <Card>
          <CardHeader title="The team this month" description="Tonnes against each officer's target" actions={<Link href="/sales/team" className="text-[13px] font-medium text-accent hover:underline">Team and targets</Link>} />
          <ul className="grid gap-3 px-5 pb-5">
            {data.team.map((t) => {
              const tg = toNumber(t.target);
              return (
                <li key={t.officer_id} className="grid gap-1.5">
                  <div className="flex items-baseline justify-between gap-3 text-[13px]">
                    <span className="font-medium text-fg">{t.officer_name}</span>
                    <span className="tabular text-muted"><span className="font-semibold text-ink">{toNumber(t.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</span>{tg ? ` of ${tg.toLocaleString("en-GH")}` : ""}</span>
                  </div>
                  <Meter value={tg ? Math.min(100, (toNumber(t.tonnes) / tg) * 100) : null} />
                  <p className="text-[11.5px] text-faint">{t.active} of {t.distributors} distributors ordered · {t.orders} orders · {t.activities} calls and visits</p>
                </li>
              );
            })}
            {!data.team.length ? <p className="text-[13px] text-muted">Assign distributors to officers to see this.</p> : null}
          </ul>
        </Card>
      </div>

      <div className="grid items-start gap-6 xl:grid-cols-3">
        <Card className="xl:col-span-1">
          <CardHeader title="Top distributors" description="This month, by tonnes" />
          <ol className="grid gap-1 px-3 pb-4">
            {data.topDistributors.map((d, n) => (
              <li key={d.id}>
                <Link href={`/sales/distributors/${d.id}`} className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-surface-2">
                  <span className="w-5 text-center text-[12px] font-semibold text-faint tabular">{n + 1}</span>
                  <span className="min-w-0 flex-1"><span className="block truncate text-[13.5px] font-medium text-fg">{d.name}</span><span className="text-[11.5px] text-faint">{d.orders} orders · {compactMoney(d.value)}</span></span>
                  <span className="text-[13px] font-semibold tabular text-ink">{toNumber(d.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</span>
                </Link>
              </li>
            ))}
          </ol>
        </Card>
        <Card>
          <CardHeader title="Gone quiet" description="Ordered before, nothing in 30 days" />
          <ul className="grid gap-1 px-3 pb-4">
            {data.quiet.map((d) => (
              <li key={d.id}>
                <Link href={`/sales/distributors/${d.id}`} className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-surface-2">
                  <span className="min-w-0 flex-1"><span className="block truncate text-[13.5px] font-medium text-fg">{d.name}</span><span className="text-[11.5px] text-faint">{d.officer_name ?? "No officer"}{d.phone ? ` · ${d.phone}` : ""}</span></span>
                  <Badge tone={d.days_quiet > 45 ? "bad" : "warn"} dot={false}>{d.days_quiet} days</Badge>
                </Link>
              </li>
            ))}
            {!data.quiet.length ? <li className="px-2 py-6 text-center text-[13px] text-muted"><Phone className="mx-auto mb-2 size-5 text-faint" />Every distributor has ordered this month.</li> : null}
          </ul>
        </Card>
        <Card>
          <CardHeader title="Next in the queue" actions={<Link href="/sales/approvals" className="inline-flex items-center gap-1 text-[13px] font-medium text-accent hover:underline">All<ArrowRight className="size-3.5" /></Link>} />
          <ul className="grid gap-1 px-3 pb-4">
            {data.queue.map((q) => (
              <li key={q.order.id}>
                <Link href={`/sales/approvals?order=${q.order.id}`} className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-surface-2">
                  <span className="min-w-0 flex-1"><span className="block truncate text-[13.5px] font-medium text-fg">{q.order.customerName}</span><span className="text-[11.5px] text-faint">{q.order.orderNo} · {waited(q.waitingMinutes)}</span></span>
                  <span className="text-right"><span className="block text-[13px] font-semibold tabular text-ink">{compactMoney(q.order.total)}</span>{q.clear ? <span className="text-[11px] text-good">Clear</span> : <span className="text-[11px] text-warn">Look closer</span>}</span>
                </Link>
              </li>
            ))}
            {!data.queue.length ? <li className="px-2 py-6 text-center text-[13px] text-muted"><Scale className="mx-auto mb-2 size-5 text-faint" />Nothing waiting.</li> : null}
          </ul>
          <div className="mx-5 mb-5 grid grid-cols-3 gap-2 border-t border-border pt-4 text-center text-[12px] text-muted">
            <div><p className="text-[17px] font-semibold tabular text-ink">{k.approved_today}</p>approved today</div>
            <div><p className="text-[17px] font-semibold tabular text-ink">{k.avg_decision_minutes ? waited(Math.round(toNumber(k.avg_decision_minutes))) : "—"}</p>average wait</div>
            <div><p className="text-[17px] font-semibold tabular text-ink">{k.active_distributors}/{k.distributors}</p>ordering</div>
          </div>
        </Card>
      </div>
      <p className="mt-6 flex items-center gap-2 text-[12px] text-faint"><Gauge className="size-3.5" />Sold means approved and confirmed or beyond, counted on the pickup or delivery day.</p>
    </>
  );
}
