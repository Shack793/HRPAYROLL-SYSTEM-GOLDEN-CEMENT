"use client";

import { Button, EmptyState, PageHeader, relative, Segmented, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { ArrowRight, PackageOpen, TriangleAlert, Warehouse } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { SILO_KEY } from "@/components/portal/stock/silo";
import { PlantCard } from "@/components/sales/stock/plant-card";
import { PlantOrders } from "@/components/sales/stock/plant-orders";
import { PlantRecord } from "@/components/sales/stock/plant-record";
import { SearchBox } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { type CompanyProduct, type CompanyStockOverview, tonnes } from "@/lib/company-stock";

const KEY = SILO_KEY.filter((k) => k.key === "free" || k.key === "aside");

/**
 * All of Golden Cement's finished cement, for the sales manager: what is in the plant's store, what paid orders have set
 * aside, what is free to sell, and what orders not paid yet want. Unpaid orders take nothing: whoever pays first gets it.
 */
export default function SalesStock() {
  const data = useApi<CompanyStockOverview>("/api/v1/sales/stock/overview", undefined, { refetchInterval: 30_000 });
  const [orders, setOrders] = React.useState<"paid" | "unpaid">("paid");
  const [recordSku, setRecordSku] = React.useState("");
  const [recordOpen, setRecordOpen] = React.useState(false);
  const [show, setShow] = React.useState<"stocked" | "all">("stocked");
  const [q, setQ] = React.useState("");

  const products = React.useMemo(() => data.data?.products ?? [], [data.data]);
  const stocked = React.useMemo(() => products.filter(isStocked), [products]);
  const shown = React.useMemo(() => {
    const needle = q.trim().toLowerCase();
    return (show === "stocked" && stocked.length ? stocked : products).filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.sku.toLowerCase().includes(needle));
  }, [products, stocked, show, q]);

  if (data.error) return <EmptyState title="The stock couldn't be loaded" description={data.error.message} action={<Button onClick={() => void data.refetch()}>Try again</Button>} />;
  const d = data.data;
  const low = products.filter((p) => p.level !== "OK" || toNumber(p.short) > 0);
  const scrollTo = (id: string) => requestAnimationFrame(() => document.getElementById(id)?.scrollIntoView({ behavior: "smooth", block: "start" }));
  const toOrders = (paid: boolean) => { setOrders(paid ? "paid" : "unpaid"); scrollTo("stock-orders"); };
  const toRecord = (sku: string) => { setRecordSku(sku); setRecordOpen(true); scrollTo("record"); };
  const t = (v: string | number) => ({ value: toNumber(v), suffix: " t", decimals: toNumber(v) % 1 && toNumber(v) < 100 ? 1 : 0 });

  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Sales" title="Stock"
        description="All the finished cement in the plant's store. An order's cement is set aside only once it is paid, so whoever pays first gets it. Distributors buy from what's free."
        actions={<Button asChild><Link href="/sales/plan"><Warehouse />Loading plan</Link></Button>} />

      {!d ? (
        <div className="grid gap-4"><div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">{[1, 2, 3, 4, 5].map((i) => <Skeleton key={i} className="h-32 rounded-2xl" />)}</div>
          <div className="stock-grid">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-[460px] rounded-[22px]" />)}</div></div>
      ) : (
        <>
          <StatGrid cols={5}>
            <StatCard label="In the store" {...t(d.totals.tonnes)}
              sub={`Made ${tonnes(d.totals.madeToday)} · loaded ${tonnes(d.totals.leftToday)} today${d.lastMove ? ` · moved ${relative(d.lastMove)}` : ""}`} />
            <StatCard label="Free to sell" {...t(d.totals.free)} tone="good" sub="Distributors can buy this now" />
            <StatCard label="Set aside for paid orders" {...t(d.totals.setAside)} onClick={() => toOrders(true)} active={orders === "paid" && !!d.paid.length}
              sub={d.paid.length ? `${d.paid.length} paid order${d.paid.length === 1 ? "" : "s"} still to load` : "No paid order waiting to load"} />
            <StatCard label="Ordered, not paid" {...t(d.totals.unpaid)} tone={d.unpaid.length ? "warn" : undefined} onClick={() => toOrders(false)} active={orders === "unpaid"}
              sub={d.unpaid.length ? `${d.unpaid.length} order${d.unpaid.length === 1 ? "" : "s"} · nothing set aside yet` : "Every open order is paid"} />
            <StatCard label="Worth at distributor prices" value={Math.round(toNumber(d.totals.value))} prefix="GH₵ " decimals={0} className="col-span-full sm:col-span-1" sub="What's in the store, before VAT" />
          </StatGrid>

          {low.length ? <LowStrip low={low} /> : null}

          <PlantOrders paid={d.paid} unpaid={d.unpaid} show={orders} onShow={setOrders} />

          <section aria-label="Products" className="grid gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <SearchBox value={q} onChange={setQ} placeholder="Product" />
                <Segmented value={show} onChange={setShow} options={[{ value: "stocked", label: "In the store", count: stocked.length }, { value: "all", label: "Every product", count: products.length }]} />
              </div>
              <ul className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11.5px] text-muted" aria-label="Key">
                {KEY.map((k) => <li key={k.key} className="flex items-center gap-1.5"><span className={`size-2.5 rounded-[3px] ${k.className}`} aria-hidden />{k.label}</li>)}
                <li className="flex items-center gap-1.5"><span className="stock-swatch-unpaid size-2.5 rounded-[3px]" aria-hidden />Ordered, not paid (takes nothing)</li>
                <li className="flex items-center gap-1.5"><span className="h-0 w-3.5 border-t-[1.5px] border-dashed border-warn" aria-hidden />Warning level</li>
              </ul>
            </div>
            {shown.length ? (
              <div className="stock-grid">
                {shown.map((p, i) => <PlantCard key={p.sku} p={p} index={i} onRecord={() => toRecord(p.sku)} onOrders={toOrders} />)}
              </div>
            ) : <EmptyState icon={<PackageOpen />} title={q ? `No product matches “${q}”` : "No finished cement in the store"} />}
          </section>

          <PlantRecord products={products} sku={recordSku} onSku={setRecordSku} open={recordOpen} onOpenChange={setRecordOpen} />
        </>
      )}
    </div>
  );
}

/** In the store, or wanted by an order: the products worth a card by default. */
function isStocked(p: CompanyProduct) {
  return toNumber(p.inStore) > 0 || toNumber(p.setAside) > 0 || toNumber(p.unpaid) > 0;
}

/** Products running low or short of what paid orders need. */
function LowStrip({ low }: { low: CompanyProduct[] }) {
  const short = low.filter((p) => toNumber(p.short) > 0);
  return (
    <section className="stock-low" role="status" aria-label="Running low">
      <span className="stock-low-icon" aria-hidden><TriangleAlert /></span>
      <div className="min-w-0 flex-1">
        <p className="text-[13.5px] font-semibold text-ink">{low.length === 1 ? `${low[0]!.name} is running low` : `${low.length} products are running low`}</p>
        <p className="text-[12.5px] text-muted">{short.length
          ? `Paid orders need more ${short.map((p) => p.name.replace(/^Cement\s+/i, "")).join(" and ")} than the store has: the plant must make it before they can all load.`
          : "Distributors can still buy what's free, and paid orders keep their cement. Tell production before it runs out."}</p>
      </div>
      <Button size="sm" asChild><Link href="/sales/plan"><Warehouse />Loading plan<ArrowRight /></Link></Button>
    </section>
  );
}
