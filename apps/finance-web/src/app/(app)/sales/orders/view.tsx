"use client";

import { Button, type ColumnDef, DataTable, money, PageHeader, Segmented, toNumber } from "@pms/ui";
import { PackagePlus } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OrderBadge } from "@/components/sales/bits";
import { SearchBox } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type OrderView, shortDay, truckCount } from "@/lib/sales";

export default function SalesOrders() {
  const router = useRouter();
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("ACTIVE"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [scope, setScope] = useQueryState("scope", parseAsString.withDefault("ALL"));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = React.useState(25);
  const manager = can("SALES_APPROVE");
  const list = useApi<Paged<OrderView>>("/api/v1/sales/orders", { status, q: q || undefined, scope: manager ? scope : undefined, page, size }, { keepPrevious: true, refetchInterval: 60_000 });
  const cols = React.useMemo<ColumnDef<OrderView, unknown>[]>(() => [
    { accessorKey: "orderNo", header: "Order", cell: ({ row: { original: o } }) => <div><p className="font-mono text-[12.5px] font-medium text-fg">{o.orderNo}</p><p className="text-[11.5px] text-faint">{o.channel === "OFFICER" ? `Taken by ${o.createdName}` : "Portal"}</p></div> },
    { accessorKey: "customerName", header: "Distributor", cell: ({ row: { original: o } }) => <div className="min-w-0"><p className="truncate font-medium text-fg">{o.customerName}</p><p className="text-[11.5px] text-faint">{o.customerCode}{o.officerName ? ` · ${o.officerName}` : ""}</p></div> },
    { id: "day", header: "Day", cell: ({ row: { original: o } }) => <div><p className="font-medium text-fg">{shortDay(o.scheduledDate ?? o.requestedDate)}</p><p className="text-[11.5px] text-faint">{o.collection === "DELIVERY" ? "Delivery" : "Pickup"}{o.loadingPoint ? ` · point ${o.loadingPoint}` : ""}</p></div> },
    { id: "load", header: "Load", cell: ({ row: { original: o } }) => <span className="text-muted">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)}</span> },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: o } }) => <span className="font-semibold tabular">{money(o.total)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: o } }) => <OrderBadge status={o.status} /> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Sales" title="Orders" description={manager ? "Every distributor order, from the portal and from the sales team." : "Orders for the distributors you look after."}
        actions={can("SALES_ORDERS") ? <Button variant="primary" asChild><Link href="/sales/orders/new"><PackagePlus />Take an order</Link></Button> : null} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(null); }} placeholder="Order, distributor or code" />
        <Segmented value={status} onChange={(v) => { setStatus(v); setPage(null); }} options={[
          { value: "ACTIVE", label: "In progress" }, { value: "SUBMITTED", label: "Waiting" }, { value: "CREDIT_HOLD", label: "Payment" },
          { value: "CONFIRMED", label: "Confirmed" }, { value: "LOADING", label: "Loading" }, { value: "DELIVERED", label: "Delivered" }, { value: "ALL", label: "All" },
        ]} />
        {manager ? <Segmented value={scope} onChange={(v) => { setScope(v); setPage(null); }} options={[{ value: "ALL", label: "Everyone's" }, { value: "MINE", label: "Mine" }]} /> : null}
      </div>
      <DataTable columns={cols} data={list.data?.items} loading={list.isLoading} getRowId={(o) => o.id} onRowClick={(o) => router.push(`/sales/orders/${o.id}`)}
        rowClassName={(o) => (o.status === "CREDIT_HOLD" ? "bg-bad-soft/20" : o.status === "SUBMITTED" ? "bg-warn-soft/20" : undefined)}
        page={page} pageSize={size} total={list.data?.total} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(null); }} empty="No orders match." />
    </>
  );
}
