"use client";

import { Button, EmptyState, NativeSelect, PageHeader, Segmented, Skeleton } from "@pms/ui";
import { ArrowUpRight, CheckCheck, ClipboardList, Hourglass, Store, Truck } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MyOrders, SortSwitch } from "@/components/portal/retailers/my-orders";
import { OrderCard } from "@/components/portal/retailers/orders";
import { SearchBox } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { useRetailer } from "@/lib/me";
import type { Board, RetailerOrderList } from "@/lib/stock";

/**
 * Retailer orders. The distributor sees a board (waiting for them, to hand over, done lately) and every order; a retailer
 * sees their own orders and where each one is. Golden Cement never sees these: they come out of the distributor's stock.
 */
export default function RetailerOrders() {
  const retailer = useRetailer();
  return retailer ? <MyOrders /> : <OwnerOrders />;
}

/* ================================================================== the distributor */

function OwnerOrders() {
  const [mode, setMode] = useQueryState("mode", parseAsString.withDefault("list"));
  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Your business" title="Retailer orders"
        description="Orders your retailers place from your stock. Approve them, hand them over, and the bags leave your stock."
        actions={<Button asChild><Link href="/portal/stock"><Store />Your stock<ArrowUpRight /></Link></Button>} />
      <Segmented value={mode} onChange={(v) => void setMode(v === "list" ? null : v)} options={[{ value: "list", label: "Every order" }, { value: "board", label: "Board" }]} className="w-fit" />
      {mode === "board" ? <OwnerBoard /> : <OwnerList />}
    </div>
  );
}

function OwnerBoard() {
  const board = useApi<Board>("/api/v1/portal/retailer-orders/board", undefined, { refetchInterval: 15_000 });
  if (board.error) return <EmptyState title="The board couldn't be loaded" description={board.error.message} action={<Button onClick={() => void board.refetch()}>Try again</Button>} />;
  if (!board.data) return <div className="ro-board">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-80 rounded-[22px]" />)}</div>;
  const b = board.data;
  const cols = [
    { key: "waiting", title: "Waiting for you", icon: <Hourglass className="size-4 text-warn" />, items: b.waiting, empty: "Nothing waiting. New orders land here." },
    { key: "approved", title: "To hand over", icon: <Truck className="size-4 text-accent-ink" />, items: b.approved, empty: "Nothing to hand over." },
    { key: "done", title: "Done lately", icon: <CheckCheck className="size-4 text-good" />, items: b.done, empty: "Handed over, declined and cancelled orders show here for 30 days." },
  ];
  return (
    <div className="ro-board">
      {cols.map((c) => (
        <section key={c.key} className="ro-col" aria-label={c.title}>
          <div className="ro-col-head"><h3>{c.icon}{c.title}<span className="tabular">{c.items.length}</span></h3></div>
          {c.items.length ? c.items.map((o, i) => <OrderCard key={o.id} o={o} owner i={i} actions={c.key !== "done"} />)
            : <p className="rounded-2xl border border-dashed border-border px-4 py-8 text-center text-[12.5px] text-muted">{c.empty}</p>}
        </section>
      ))}
    </div>
  );
}

const VIEWS = [
  { value: "OPEN", label: "Open", key: "open" },
  { value: "WAITING", label: "Waiting", key: "waiting" },
  { value: "APPROVED", label: "To hand over", key: "approved" },
  { value: "DELIVERED", label: "Handed over", key: "delivered" },
  { value: "CLOSED", label: "Declined or cancelled", key: "closed" },
  { value: "ALL", label: "All", key: "total" },
] as const;

function OwnerList() {
  const [view, setView] = useQueryState("view", parseAsString.withDefault("ALL"));
  const [who, setWho] = useQueryState("retailer", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [sort, setSort] = useQueryState("sort", parseAsString.withDefault("newest"));
  const list = useApi<RetailerOrderList>("/api/v1/portal/retailer-orders", { view, retailer: who || undefined, q: q || undefined, sort: sort === "oldest" ? "oldest" : "newest" }, { keepPrevious: true, refetchInterval: 30_000 });
  const c = list.data?.counts;
  const count = (k: (typeof VIEWS)[number]["key"]) => !c ? undefined : k === "open" ? c.waiting + c.approved : c[k];
  return (
    <section className="grid gap-4">
      <div className="flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => void setQ(v || null)} placeholder="Order number or retailer" />
        <NativeSelect aria-label="Retailer" value={who} onChange={(e) => void setWho(e.target.value || null)} className="w-auto min-w-[180px]">
          <option value="">Every retailer</option>
          {list.data?.retailers?.map((r) => <option key={r.id} value={r.id}>{r.name} · {r.orders}</option>)}
        </NativeSelect>
      </div>
      <div className="mo-toolbar">
        <div className="mo-tabs"><Segmented value={view} onChange={(v) => void setView(v === "ALL" ? null : v)} options={VIEWS.map((v) => ({ value: v.value, label: v.label, count: count(v.key) }))} /></div>
        <SortSwitch value={sort} onChange={(v) => void setSort(v === "newest" ? null : v)} />
      </div>
      {!list.data ? <div className="portal-truck-grid">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-48 rounded-2xl" />)}</div>
        : list.data.items.length ? <div className="portal-truck-grid">{list.data.items.map((o, i) => <OrderCard key={o.id} o={o} owner i={i} />)}</div>
          : <EmptyState icon={<ClipboardList />} title={q || who ? "No orders match" : "No retailer orders here"} />}
    </section>
  );
}
