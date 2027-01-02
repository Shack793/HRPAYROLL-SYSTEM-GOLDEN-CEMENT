"use client";

import { Badge, Button, Card, CardHeader, compactMoney, EmptyState, humanize, money, Pagination, pctChange, Segmented, Skeleton, StatCard, StatGrid, toNumber, usePaged } from "@pms/ui";
import { MapPin, MessageSquarePlus, NotebookPen, PackagePlus, Phone } from "lucide-react";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { AccountHeader, ActivityList, type ActivityItem, Breakdown, FilterNote, lastTwelveMonths, MonthlyChart, SPLIT } from "@/components/account/parts";
import { ActivityDialog } from "@/components/sales/activity-dialog";
import { OrderBadge } from "@/components/sales/bits";
import { FleetAndSites } from "@/components/sales/fleet";
import { PortalSignIns } from "@/components/sales/portal-sign-ins";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type OrderStatus, type OrderView, type Position, shortDay, truckCount } from "@/lib/sales";
import { BouncedEmail } from "@/components/bounced-email";

type Profile = {
  customer: { id: string; code: string; name: string; tin: string | null; segment: string; accountType: string; termsDays: number; creditLimit: string; status: string; email: string | null; phone: string | null; address: string | null; region: string | null };
  position: Position;
  assignment: { officer_id: string; officer_name: string; territory: string | null; assigned_at: string } | null;
  team: { user_id: string; name: string; email: string; access: string; active: boolean }[];
  activities: { id: string; officer_name: string; kind: string; note: string; due_on: string | null; done: boolean; created_at: string }[];
  orders: OrderView[];
  monthly: { month: string; tonnes: string; value: string; orders: number }[];
  stages?: { status: OrderStatus; orders: number; tonnes: string; value: string }[];
  lastMonthToDateTonnes?: string | number;
};

/** Where an order is, grouped the way a sales officer talks about it. */
const STAGES: { key: string; label: string; statuses: OrderStatus[]; color: string }[] = [
  { key: "waiting", label: "Waiting for approval", statuses: ["SUBMITTED", "RETURNED"], color: "var(--chart-1)" },
  { key: "payment", label: "Waiting for payment", statuses: ["APPROVED", "CREDIT_HOLD"], color: "var(--chart-3)" },
  { key: "moving", label: "Confirmed or loading", statuses: ["CONFIRMED", "LOADING", "DISPATCHED"], color: "var(--chart-4)" },
  { key: "delivered", label: "Delivered", statuses: ["DELIVERED", "CLOSED"], color: "var(--chart-5)" },
  { key: "stopped", label: "Rejected or cancelled", statuses: ["REJECTED", "CANCELLED"], color: "var(--chart-2)" },
];
const OPEN: OrderStatus[] = ["SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED"];

export default function DistributorPage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const router = useRouter();
  const [tab, setTab] = useQueryState("view", parseAsStringLiteral(["orders", "fleet"] as const).withDefault("orders"));
  const [unit, setUnit] = React.useState<"tonnes" | "value">("tonnes");
  const [stage, setStage] = React.useState<string | null>(null);
  const { data, error } = useApi<Profile>(`/api/v1/sales/distributors/${id}`);
  const [log, setLog] = React.useState(false);
  const statuses = stage === "open" ? OPEN : STAGES.find((s) => s.key === stage)?.statuses;
  const shown = React.useMemo(() => (data?.orders ?? []).filter((o) => !statuses || statuses.includes(o.status)), [data?.orders, statuses]);
  const orders = usePaged(shown, 10);
  const table = React.useRef<HTMLDivElement>(null);
  const pick = (k: string | null) => {
    setStage(k);
    if (k) { setTab("orders"); requestAnimationFrame(() => table.current?.scrollIntoView({ behavior: "smooth", block: "nearest" })); }
  };

  if (error) return <EmptyState title="Not available" />;
  if (!data) return <div className="grid gap-4"><Skeleton className="h-24" /><Skeleton className="h-28" /><Skeleton className="h-80" /></div>;
  const c = data.customer;
  const p = data.position;
  const prepaid = p.accountType !== "ACCOUNT";
  const months = lastTwelveMonths().map((m) => {
    const row = data.monthly.find((x) => x.month === m);
    return { month: m, tonnes: toNumber(row?.tonnes), value: toNumber(row?.value), orders: row?.orders ?? 0 };
  });
  const thisMonth = months[11];
  const lastMonth = months[10];
  const soFarLastMonth = data.lastMonthToDateTonnes != null ? toNumber(data.lastMonthToDateTonnes) : lastMonth.tonnes;
  const stages = data.stages ?? [];
  const count = (list: OrderStatus[]) => stages.filter((s) => list.includes(s.status)).reduce((n, s) => n + Number(s.orders), 0);
  const openValue = stages.filter((s) => OPEN.includes(s.status)).reduce((n, s) => n + toNumber(s.value), 0);
  const limit = toNumber(p.limit);
  const activity: ActivityItem[] = data.activities.map((a) => ({
    key: a.id, at: a.created_at, by: a.officer_name,
    icon: a.kind === "VISIT" ? <MapPin /> : a.kind === "CALL" ? <Phone /> : <NotebookPen />,
    tone: a.done ? "accent" : "warn",
    title: <><span className="font-medium">{a.kind === "VISIT" ? "Visit" : a.kind === "CALL" ? "Call" : "Note"}</span>{!a.done && a.due_on ? <span className="text-warn"> · follow up {shortDay(a.due_on)}</span> : null} <span className="text-muted">{a.note}</span></>,
  }));

  return (
    <div className="grid gap-6">
      <AccountHeader back={{ href: "/sales/distributors", label: "Distributors" }} code={`${c.code}${c.tin ? ` · TIN ${c.tin}` : ""}`} title={c.name}
        badges={<>
          <Badge tone={prepaid ? "violet" : "accent"} dot={false}>{prepaid ? humanize(p.accountType) : `On credit · ${c.termsDays} days`}</Badge>
          <Badge tone={c.status === "ACTIVE" ? "good" : "bad"}>{humanize(c.status)}</Badge>
          {p.onHold ? <Badge tone="bad">Credit hold</Badge> : null}
        </>}
        subtitle={`${humanize(c.segment)} · ${c.region ?? "—"}${data.assignment ? ` · ${data.assignment.officer_name}` : " · no sales officer yet"}`}
        meta={c.phone || c.email || c.address ? <>{c.phone ? <span className="inline-flex items-center gap-1"><Phone className="size-3" />{c.phone}</span> : null}{c.email ? <span>{c.email}</span> : null}{c.address ? <span>{c.address}</span> : null}</> : null}>
        {can("SALES_ORDERS") ? <Button onClick={() => setLog(true)}><MessageSquarePlus />Log a call or visit</Button> : null}
        {can("SALES_ORDERS") ? <Button variant="primary" asChild><Link href={`/sales/orders/new?customer=${c.id}`}><PackagePlus />Take an order</Link></Button> : null}
      </AccountHeader>
      <BouncedEmail email={c.email} />

      <StatGrid>
        {prepaid ? (
          <StatCard label="Paid in, ready to use" value={Math.max(0, toNumber(p.available))} money tone={toNumber(p.available) > 0 ? "good" : "bad"}
            sub={`${money(p.reserved)} set aside for trucks being loaded`} />
        ) : (
          <StatCard label="Credit available" value={toNumber(p.available)} money tone={toNumber(p.available) < 0 ? "bad" : undefined}
            meter={limit > 0 ? (toNumber(p.exposure) / limit) * 100 : null}
            sub={`${money(p.exposure, { decimals: false })} used of ${money(p.limit, { decimals: false })}`} />
        )}
        <StatCard label="Overdue" value={toNumber(p.overdue)} money tone={toNumber(p.overdue) > 0 ? "bad" : undefined}
          sub={toNumber(p.overdue) > 0 ? <span className="text-bad">oldest {p.oldestOverdueDays} day{p.oldestOverdueDays === 1 ? "" : "s"} past due</span> : "Nothing overdue"} />
        <StatCard label="Tonnes this month" value={thisMonth.tonnes} suffix="t" decimals={thisMonth.tonnes % 1 ? 1 : 0}
          delta={soFarLastMonth > 0 ? pctChange(thisMonth.tonnes, soFarLastMonth) : null} deltaLabel="vs this point last month"
          sub={`${compactMoney(thisMonth.value)} so far · last month ${lastMonth.tonnes.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t`} />
        <StatCard label="Open orders" value={count(OPEN)} onClick={count(OPEN) ? () => pick(stage === "open" ? null : "open") : undefined} active={stage === "open"}
          sub={count(OPEN) ? `${money(openValue, { decimals: false })} in progress` : "Nothing in progress"} />
      </StatGrid>

      <div className={SPLIT}>
        <Card>
          <CardHeader title="Twelve months"
            actions={<Segmented value={unit} onChange={setUnit} options={[{ value: "tonnes", label: "Tonnes" }, { value: "value", label: "Value" }]} />} />
          <MonthlyChart rows={months} series={[{ key: unit, label: unit === "tonnes" ? "Tonnes" : "Value", color: "var(--chart-1)" }]}
            format={unit === "tonnes" ? (v) => `${v.toLocaleString("en-GH")} t` : (v) => money(v)}
            axisFormat={unit === "tonnes" ? (v) => `${v.toLocaleString("en-GH")} t` : (v) => compactMoney(v, false)}
            extra={[{ key: unit === "tonnes" ? "value" : "tonnes", label: unit === "tonnes" ? "Value" : "Tonnes", format: unit === "tonnes" ? (v) => money(v) : (v) => `${v.toLocaleString("en-GH")} t` }, { key: "orders", label: "Orders", format: String }]} />
        </Card>
        <Card>
          <CardHeader title="Orders by stage" />
          {stages.length ? (
            <Breakdown parts={STAGES.map((s) => ({ key: s.key, label: s.label, color: s.color, value: count(s.statuses) }))}
              format={(v) => `${v.toLocaleString("en-GH")} order${v === 1 ? "" : "s"}`} onPick={pick} picked={stage} />
          ) : <p className="px-5 pb-5 text-[13px] text-muted">No orders yet.</p>}
        </Card>
      </div>

      <div className={SPLIT}>
        <div ref={table} className="grid min-w-0 scroll-mt-20 content-start gap-3">
          <Segmented className="w-fit" value={tab} onChange={setTab} options={[{ value: "orders", label: "Orders", count: data.orders.length }, { value: "fleet", label: "Trucks and sites" }]} />
          {tab === "orders" ? (
            <Card className="overflow-hidden">
              <CardHeader title={stage ? "Orders" : "Latest orders"} actions={<Link href={`/sales/orders?status=ALL&q=${encodeURIComponent(c.code)}`} className="text-[12.5px] font-medium text-accent hover:underline">All orders</Link>} />
              {stage ? (
                <FilterNote onClear={() => setStage(null)}>
                  {shown.length} order{shown.length === 1 ? "" : "s"} {stage === "open" ? "in progress" : STAGES.find((s) => s.key === stage)?.label.toLowerCase()}{data.orders.length >= 100 ? " among the latest 100" : ""}
                </FilterNote>
              ) : null}
              {!shown.length ? <EmptyState title={data.orders.length ? "No order at this stage" : "No orders yet"} className="py-10" /> : (
                <>
                  <ul className="divide-y divide-border border-t border-border">
                    {orders.rows.map((o) => (
                      <li key={o.id}>
                        <button type="button" onClick={() => router.push(`/sales/orders/${o.id}`)} className="grid w-full grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-1.5 px-5 py-3 text-left hover:bg-surface-2 sm:grid-cols-[minmax(0,1fr)_auto_auto]">
                          <span className="min-w-0">
                            <span className="block font-mono text-[12.5px] font-medium text-fg">{o.orderNo}</span>
                            <span className="block truncate text-[12px] text-muted">{shortDay(o.scheduledDate ?? o.requestedDate)} · {toNumber(o.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t · {truckCount(o.trucks)} · {o.collection === "DELIVERY" ? "delivery" : "pickup"}{o.channel === "OFFICER" ? ` · by ${o.createdName}` : ""}</span>
                          </span>
                          <span className="text-right text-[13px] font-semibold tabular text-ink">{money(o.total, { decimals: false })}</span>
                          <span className="col-span-2 sm:col-span-1 sm:text-right"><OrderBadge status={o.status} /></span>
                        </button>
                      </li>
                    ))}
                  </ul>
                  <Pagination {...orders.pager} />
                </>
              )}
            </Card>
          ) : (
            <FleetAndSites base={`/api/v1/sales/distributors/${c.id}`} canEdit={can("SALES_ORDERS")} />
          )}
        </div>
        <div className="grid min-w-0 content-start gap-4">
          <ActivityList title="Calls, visits and notes" items={activity} empty="Nothing logged yet."
            actions={can("SALES_ORDERS") ? <Button size="sm" onClick={() => setLog(true)}><MessageSquarePlus />Log</Button> : null} />
          <PortalSignIns customerId={c.id} distributor={c.name} canManage={can("SALES_APPROVE")} />
        </div>
      </div>
      <ActivityDialog target={log ? { id: c.id, name: c.name } : null} onClose={() => setLog(false)} />
    </div>
  );
}
