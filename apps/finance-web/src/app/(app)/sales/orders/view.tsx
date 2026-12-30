"use client";

import { Button, type ColumnDef, compactMoney, DataTable, money, NativeSelect, PageHeader, Segmented, StatCard, StatGrid, toNumber, number } from "@pms/ui";
import { PackagePlus, X } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OrderBadge } from "@/components/sales/bits";
import { DateRange, SearchBox } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type OrderView, paidButHeld, shortDay, truckCount } from "@/lib/sales";

type Summary = {
  byStatus: { status: string; orders: number; tonnes: string; value: string }[];
  deliveredThisMonth: { orders: number; tonnes: string; value: string };
};

export default function SalesOrders() {
  const router = useRouter();
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("ACTIVE"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [scope, setScope] = useQueryState("scope", parseAsString.withDefault("ALL"));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [payBy, setPayBy] = useQueryState("payment", parseAsString.withDefault("ALL"));
  const [collection, setCollection] = useQueryState("collection", parseAsString.withDefault("ALL"));
  const filtered = !!q || !!from || !!to || payBy !== "ALL" || collection !== "ALL";
  const clear = () => { setQ(null); setFrom(null); setTo(null); setPayBy(null); setCollection(null); setPage(null); };
  const [size, setSize] = React.useState(25);
  const manager = can("SALES_APPROVE");
  const list = useApi<Paged<OrderView>>("/api/v1/sales/orders", { status, q: q || undefined, from: from || undefined, to: to || undefined, payment: payBy === "ALL" ? undefined : payBy, collection: collection === "ALL" ? undefined : collection, scope: manager ? scope : undefined, page, size }, { keepPrevious: true, refetchInterval: 60_000 });
  const summary = useApi<Summary>("/api/v1/sales/orders/summary", { scope: manager ? scope : undefined }, { keepPrevious: true, refetchInterval: 60_000 });
  const of = (...statuses: string[]) => {
    const rows = (summary.data?.byStatus ?? []).filter((r) => statuses.includes(r.status));
    return { orders: rows.reduce((n, r) => n + Number(r.orders), 0), value: rows.reduce((n, r) => n + toNumber(r.value), 0), tonnes: rows.reduce((n, r) => n + toNumber(r.tonnes), 0) };
  };
  const waiting = of("SUBMITTED");
  const payment = of("CREDIT_HOLD");
  const confirmed = of("CONFIRMED");
  const loading = of("LOADING", "DISPATCHED");
  const delivered = summary.data?.deliveredThisMonth;
  const pick = (v: string) => { setStatus(status === v ? "ACTIVE" : v); setPage(null); };
  const cols = React.useMemo<ColumnDef<OrderView, unknown>[]>(() => [
    { accessorKey: "orderNo", header: "Order", cell: ({ row: { original: o } }) => <div><p className="font-mono text-[12.5px] font-medium text-fg">{o.orderNo}</p><p className="text-[11.5px] text-faint">{o.channel === "OFFICER" ? `Taken by ${o.createdName}` : "Portal"}</p></div> },
    { accessorKey: "customerName", header: "Distributor", cell: ({ row: { original: o } }) => <div className="min-w-0"><p className="truncate font-medium text-fg">{o.customerName}</p><p className="text-[11.5px] text-faint">{o.customerCode}{o.officerName ? ` · ${o.officerName}` : ""}</p></div> },
    { id: "day", header: "Day", cell: ({ row: { original: o } }) => <div><p className="font-medium text-fg">{shortDay(o.scheduledDate ?? o.requestedDate)}</p><p className="text-[11.5px] text-faint">{o.collection === "DELIVERY" ? "Delivery" : "Pickup"}{o.loadingPoint ? ` · point ${o.loadingPoint}` : ""}</p></div> },
    { id: "load", header: "Load", cell: ({ row: { original: o } }) => <span className="text-muted">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)}</span> },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: o } }) => <span className="font-semibold tabular">{money(o.total)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: o } }) => <OrderBadge status={o.status} paidHeld={paidButHeld(o)} /> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Sales" title="Orders"
        actions={can("SALES_ORDERS") ? <Button variant="primary" asChild><Link href="/sales/orders/new"><PackagePlus />Take an order</Link></Button> : null} />
      <StatGrid className="mb-5">
        <StatCard label="Waiting for approval" value={summary.data ? waiting.orders : null} tone={waiting.orders ? "warn" : undefined} onClick={() => pick("SUBMITTED")} active={status === "SUBMITTED"}
          sub={waiting.orders ? `${compactMoney(waiting.value)} · ${waiting.tonnes.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t` : "Nothing waiting"} />
        <StatCard label="Waiting for payment" value={summary.data ? payment.orders : null} tone={payment.orders ? "bad" : undefined} onClick={() => pick("CREDIT_HOLD")} active={status === "CREDIT_HOLD"}
          sub={payment.orders ? `${compactMoney(payment.value)} to be paid or covered` : "Nothing held for payment"} />
        <StatCard label="Confirmed, to load" value={summary.data ? confirmed.orders : null} onClick={() => pick("CONFIRMED")} active={status === "CONFIRMED"}
          sub={`${confirmed.tonnes.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t · ${loading.orders} at the plant now`} />
        <StatCard label="Delivered this month" value={delivered ? toNumber(delivered.tonnes) : null} suffix="t" onClick={() => pick("DELIVERED")} active={status === "DELIVERED"}
          sub={delivered ? `${number(delivered.orders)} order${Number(delivered.orders) === 1 ? "" : "s"} · ${compactMoney(delivered.value)}` : undefined} />
      </StatGrid>
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(null); }} placeholder="Order, distributor, officer, site or truck" />
        <Segmented value={status} onChange={(v) => { setStatus(v); setPage(null); }} options={[
          { value: "ACTIVE", label: "In progress" }, { value: "SUBMITTED", label: "Waiting" }, { value: "CREDIT_HOLD", label: "Payment" },
          { value: "CONFIRMED", label: "Confirmed" }, { value: "LOADING", label: "Loading" }, { value: "DELIVERED", label: "Delivered" }, { value: "ALL", label: "All" },
        ]} />
        {manager ? <Segmented value={scope} onChange={(v) => { setScope(v); setPage(null); }} options={[{ value: "ALL", label: "Everyone's" }, { value: "MINE", label: "Mine" }]} /> : null}
      </div>
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <span className="text-[13px] text-muted">Day</span>
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(null); }} />
        <NativeSelect aria-label="Payment" value={payBy} onChange={(e) => { setPayBy(e.target.value === "ALL" ? null : e.target.value); setPage(null); }} className="h-9 w-auto">
          <option value="ALL">All payments</option><option value="BANK">Bank</option><option value="MOMO">Mobile money</option>
          <option value="WALLET">Wallet</option><option value="CREDIT">Credit</option><option value="CASH">Cash</option>
        </NativeSelect>
        <NativeSelect aria-label="Pickup or delivery" value={collection} onChange={(e) => { setCollection(e.target.value === "ALL" ? null : e.target.value); setPage(null); }} className="h-9 w-auto">
          <option value="ALL">Pickup and delivery</option><option value="PICKUP">Pickup</option><option value="DELIVERY">Delivery</option>
        </NativeSelect>
        {filtered ? <Button variant="ghost" size="sm" onClick={clear}><X />Clear</Button> : null}
        {filtered && list.data ? <span className="text-[13px] text-muted">{number(list.data.total)} order{list.data.total === 1 ? "" : "s"}</span> : null}
      </div>
      <DataTable columns={cols} data={list.data?.items} loading={list.isLoading} getRowId={(o) => o.id} onRowClick={(o) => router.push(`/sales/orders/${o.id}`)}
        rowClassName={(o) => (o.status === "CREDIT_HOLD" ? "bg-bad-soft/20" : o.status === "SUBMITTED" ? "bg-warn-soft/20" : undefined)}
        page={page} pageSize={size} total={list.data?.total} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(null); }} empty="No orders match." />
    </>
  );
}
