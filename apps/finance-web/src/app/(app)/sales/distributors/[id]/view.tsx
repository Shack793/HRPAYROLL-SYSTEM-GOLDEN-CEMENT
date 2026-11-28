"use client";

import { Badge, Button, Card, CardHeader, compactMoney, dateTime, EmptyState, humanize, MiniBars, money, Segmented, Skeleton, toNumber } from "@pms/ui";
import { ArrowLeft, MessageSquarePlus, NotebookPen, PackagePlus, Phone } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { ActivityDialog } from "@/components/sales/activity-dialog";
import { OrderBadge } from "@/components/sales/bits";
import { FleetAndSites } from "@/components/sales/fleet";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type OrderView, type Position, shortDay, truckCount } from "@/lib/sales";

type Profile = {
  customer: { id: string; code: string; name: string; tin: string | null; segment: string; accountType: string; termsDays: number; creditLimit: string; status: string; email: string | null; phone: string | null; address: string | null; region: string | null };
  position: Position;
  assignment: { officer_id: string; officer_name: string; territory: string | null; assigned_at: string } | null;
  team: { user_id: string; name: string; email: string; access: string; active: boolean }[];
  activities: { id: string; officer_name: string; kind: string; note: string; due_on: string | null; done: boolean; created_at: string }[];
  orders: OrderView[];
  monthly: { month: string; tonnes: string; value: string; orders: number }[];
};

export default function DistributorPage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const [tab, setTab] = useQueryState("view", parseAsStringLiteral(["orders", "activity", "fleet"] as const).withDefault("orders"));
  const { data, error } = useApi<Profile>(`/api/v1/sales/distributors/${id}`);
  const [log, setLog] = React.useState(false);
  if (error) return <EmptyState title="Not available" description={error.problem.detail ?? "This distributor is looked after by another officer."} />;
  if (!data) return <div className="grid gap-4"><Skeleton className="h-24" /><Skeleton className="h-28" /><Skeleton className="h-80" /></div>;
  const c = data.customer;
  const p = data.position;
  const prepaid = p.accountType !== "ACCOUNT";
  return (
    <>
      <Link href="/sales/distributors" className="mb-2 inline-flex items-center gap-1.5 text-[12.5px] font-medium text-muted hover:text-fg"><ArrowLeft className="size-3.5" />Distributors</Link>
      <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2.5"><h1 className="text-[26px] font-semibold leading-tight text-ink">{c.name}</h1>
            <Badge tone={c.status === "ACTIVE" ? "good" : "bad"}>{humanize(c.status)}</Badge>{p.onHold ? <Badge tone="bad">Credit hold</Badge> : null}</div>
          <p className="mt-1 text-[13.5px] text-muted">{c.code} · {humanize(c.segment)} · {c.region ?? "—"}{data.assignment ? ` · ${data.assignment.officer_name}` : " · no sales officer yet"}</p>
          <p className="mt-0.5 flex flex-wrap gap-x-3 text-[12.5px] text-faint">{c.phone ? <span className="inline-flex items-center gap-1"><Phone className="size-3" />{c.phone}</span> : null}{c.email ? <span>{c.email}</span> : null}{c.address ? <span>{c.address}</span> : null}</p>
        </div>
        <div className="flex gap-2">
          {can("SALES_ORDERS") ? <Button onClick={() => setLog(true)}><MessageSquarePlus />Log a call or visit</Button> : null}
          {can("SALES_ORDERS") ? <Button variant="primary" asChild><Link href={`/sales/orders/new?customer=${c.id}`}><PackagePlus />Take an order</Link></Button> : null}
        </div>
      </div>

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Fig label={prepaid ? "Paid in, ready to use" : "Credit available"} value={money(Math.max(0, toNumber(p.available)))} tone={toNumber(p.available) > 0 ? "good" : "bad"}
          sub={prepaid ? `${money(p.reserved)} set aside` : `${money(p.exposure, { decimals: false })} used of ${money(p.limit, { decimals: false })}`} />
        <Fig label="Overdue" value={money(p.overdue)} tone={toNumber(p.overdue) > 0 ? "bad" : undefined} sub={toNumber(p.overdue) > 0 ? `oldest ${p.oldestOverdueDays} days` : "Nothing overdue"} />
        <Fig label="Terms" value={prepaid ? (p.accountType === "PREPAID" ? "Prepaid" : "Cash") : `${c.termsDays} days`} sub={prepaid ? "Pays before loading" : "Credit account"} />
        <Card className="p-4"><p className="text-[12px] font-medium text-muted">Tonnes by month</p>
          {data.monthly.length ? <MiniBars data={data.monthly.map((m) => toNumber(m.tonnes))} labels={data.monthly.map((m) => m.month)} format={(v) => `${Math.round(v)} t`} height={56} highlightLast /> : <p className="mt-3 text-[12.5px] text-faint">No orders yet</p>}
        </Card>
      </div>

      <Segmented className="mb-4" value={tab} onChange={setTab} options={[
        { value: "orders", label: "Orders", count: data.orders.length }, { value: "activity", label: "Calls and visits", count: data.activities.length }, { value: "fleet", label: "Trucks and sites" },
      ]} />
      {tab === "orders" ? (
        <Card className="overflow-hidden">
          {!data.orders.length ? <EmptyState title="No orders yet" /> : (
            <ul className="divide-y divide-border">
              {data.orders.map((o) => (
                <li key={o.id}>
                  <Link href={`/sales/orders/${o.id}`} className="grid items-center gap-3 px-5 py-3 hover:bg-surface-2 md:grid-cols-[150px_120px_minmax(0,1fr)_130px_150px]">
                    <span className="font-mono text-[12.5px] font-medium text-fg">{o.orderNo}</span>
                    <span className="text-[13px] text-fg">{shortDay(o.scheduledDate ?? o.requestedDate)}</span>
                    <span className="truncate text-[12.5px] text-muted">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)} · {o.collection === "DELIVERY" ? "delivery" : "pickup"}{o.channel === "OFFICER" ? ` · by ${o.createdName}` : ""}</span>
                    <span className="text-right text-[13px] font-semibold tabular text-ink">{compactMoney(o.total)}</span>
                    <span className="md:text-right"><OrderBadge status={o.status} /></span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
      ) : tab === "activity" ? (
        <Card>
          <CardHeader title="Calls, visits and notes" actions={can("SALES_ORDERS") ? <Button size="sm" onClick={() => setLog(true)}><MessageSquarePlus />Log</Button> : null} />
          {!data.activities.length ? <EmptyState icon={<NotebookPen />} title="Nothing logged yet" className="py-10" /> : (
            <ol className="relative mx-5 mb-5 grid gap-4 border-l border-border pl-5">
              {data.activities.map((a) => (
                <li key={a.id} className="relative">
                  <span className={`absolute -left-[25px] top-1 size-2.5 rounded-full ring-4 ring-surface ${a.done ? "bg-accent" : "bg-warn"}`} />
                  <p className="text-[13px] font-medium text-fg">{a.kind === "VISIT" ? "Visit" : a.kind === "CALL" ? "Call" : "Note"}{!a.done && a.due_on ? <span className="text-warn"> · follow up {shortDay(a.due_on)}</span> : null}</p>
                  <p className="text-[13px] text-fg/85">{a.note}</p>
                  <p className="text-[11.5px] text-faint">{a.officer_name} · {dateTime(a.created_at)}</p>
                </li>
              ))}
            </ol>
          )}
        </Card>
      ) : (
        <FleetAndSites base={`/api/v1/sales/distributors/${c.id}`} canEdit={can("SALES_ORDERS")} />
      )}
      <ActivityDialog target={log ? { id: c.id, name: c.name } : null} onClose={() => setLog(false)} />
    </>
  );
}

function Fig({ label, value, sub, tone }: { label: string; value: string; sub?: string; tone?: "good" | "bad" }) {
  return (
    <div className="rounded-xl border border-border bg-surface p-4 shadow-card">
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={`mt-1 text-[22px] font-semibold tabular ${tone === "bad" ? "text-bad" : tone === "good" ? "text-good" : "text-ink"}`}>{value}</p>
      {sub ? <p className="mt-0.5 text-[12px] text-faint">{sub}</p> : null}
    </div>
  );
}
