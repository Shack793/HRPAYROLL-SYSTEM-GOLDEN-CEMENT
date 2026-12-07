"use client";

import { Button, type ColumnDef, DataTable, EmptyState, money, PageHeader, Segmented, toNumber, number } from "@pms/ui";
import { LayoutGrid, List, PackagePlus } from "lucide-react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import RetailerOrders from "../retailer-orders/page";
import { ProformaInvoices } from "@/components/portal/proformas";
import { OrderBadge, Progress } from "@/components/sales/bits";
import { SearchBox } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { useRetailer } from "@/lib/me";
import { type OrderView, priced, shortDay, truckCount } from "@/lib/sales";

export default function PortalOrders() {
  const retailer = useRetailer();
  const search = useSearchParams();
  return retailer && search.get("earlier") !== "1" ? <RetailerOrders /> : <EarlierOrders />;
}

function EarlierOrders() {
  const router = useRouter();
  const [view,setView]=React.useState<"cards"|"table">("cards");
  const home=useApi<{access:string}>("/api/v1/portal/home");
  const canOrder=["OWNER","BUYER"].includes(home.data?.access ?? "");
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("ACTIVE"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = React.useState(15);
  const list = useApi<Paged<OrderView>>("/api/v1/portal/orders", { status, q: q || undefined, page, size }, { keepPrevious: true });
  const retailer = useRetailer();
  // Retailers see prices only when their distributor shows them: the API then leaves the totals out.
  const showMoney = !retailer || (list.data?.items ?? []).some(priced);
  const cols = React.useMemo<ColumnDef<OrderView, unknown>[]>(() => [
    { accessorKey: "orderNo", header: "Order", cell: ({ row: { original: o } }) => <div><p className="font-mono text-[12.5px] font-medium text-fg">{o.orderNo}</p><p className="text-[11.5px] text-faint">{o.channel === "OFFICER" ? `By ${o.createdName}` : o.createdName}</p></div> },
    { id: "day", header: "Day", cell: ({ row: { original: o } }) => <div><p className="font-medium text-fg">{shortDay(o.scheduledDate ?? o.requestedDate)}</p><p className="text-[11.5px] text-faint">{o.collection === "DELIVERY" ? `Delivery · ${o.siteName ?? ""}` : "Pickup"}</p></div> },
    { id: "load", header: "Load", cell: ({ row: { original: o } }) => <span className="text-muted">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)}</span> },
    ...(showMoney ? [{ accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: o } }) => <span className="font-semibold tabular">{priced(o) ? money(o.total) : "—"}</span> } as ColumnDef<OrderView, unknown>] : []),
    { accessorKey: "status", header: "Status", cell: ({ row: { original: o } }) => <OrderBadge status={o.status} review={o.reviewStatus} portal /> },
  ], [showMoney]);
  return (
    <>
      <PageHeader title={retailer ? "Earlier orders" : "Orders"}
        description={retailer ? "Everything you've ordered through your distributor, and where each one is." : undefined}
        actions={canOrder ? <Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />{retailer ? "Order cement" : "Place an order"}</Link></Button> : null} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(null); }} placeholder="Order number" />
        <Segmented value={status} onChange={(v) => { setStatus(v); setPage(null); }} options={[
          { value: "ACTIVE", label: "In progress" }, { value: "DRAFT", label: "Drafts" }, { value: "DELIVERED", label: "Delivered" }, { value: "ALL", label: "All" },
        ]} />
      </div>
      <div className="mb-4 flex justify-end gap-1"><Button aria-label="Card view" variant={view==='cards'?'primary':'secondary'} size="sm" onClick={()=>setView('cards')}><LayoutGrid />Cards</Button><Button aria-label="Table view" variant={view==='table'?'primary':'secondary'} size="sm" onClick={()=>setView('table')}><List />Table</Button></div>
      {view==='cards' ? <><div className="portal-truck-grid portal-enter">{list.data?.items.map(o=><Link className="portal-truck" key={o.id} href={`/portal/orders/${o.id}`}><div className="flex flex-wrap justify-between gap-2"><strong className="font-mono text-sm text-ink">{o.orderNo}</strong><OrderBadge status={o.status} review={o.reviewStatus} portal /></div><p className="text-sm font-semibold text-ink">{shortDay(o.scheduledDate??o.requestedDate)}</p><p className="text-xs text-muted">{o.collection==='DELIVERY'?`Delivery · ${o.siteName??''}`:'Pickup at Tsopoli'} · {truckCount(o.trucks)}</p>{priced(o) ? <p className="text-2xl font-semibold text-ink tabular">{money(o.total)}</p> : <p className="text-2xl font-semibold text-ink tabular">{toNumber(o.tonnes).toLocaleString("en-GH")} t</p>}<Progress status={o.status} /></Link>)}</div>{!list.isLoading && !list.data?.items.length ? <EmptyState title="No orders in this view" /> : null}<div className="mt-5 flex items-center justify-between gap-3 text-xs text-muted"><Button disabled={page===0} onClick={()=>setPage(page-1)}>Previous</Button><span>Page {page+1} · {number(list.data?.total??0)} orders</span><Button disabled={!list.data || (page+1)*size>=list.data.total} onClick={()=>setPage(page+1)}>Next</Button></div></> : <DataTable columns={cols} data={list.data?.items} loading={list.isLoading} getRowId={(o) => o.id} onRowClick={(o) => router.push(`/portal/orders/${o.id}`)}
        page={page} pageSize={size} total={list.data?.total} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(null); }}
        empty="No orders here yet." />}
      {showMoney ? <div className="mt-6"><ProformaInvoices /></div> : null}
    </>
  );
}
