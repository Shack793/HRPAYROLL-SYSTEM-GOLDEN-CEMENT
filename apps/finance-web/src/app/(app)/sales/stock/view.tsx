"use client";

import { Button, EmptyState, PageHeader, Segmented, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { ArrowRight, PackageOpen, TriangleAlert, Warehouse } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { parseAsString, parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { SILO_KEY } from "@/components/portal/stock/silo";
import { PlantCard } from "@/components/sales/stock/plant-card";
import { PlantOrders } from "@/components/sales/stock/plant-orders";
import { PlantRecord } from "@/components/sales/stock/plant-record";
import { SearchBox } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { type CompanyOrder, type CompanyProduct, type CompanyStockOverview, tonnes } from "@/lib/company-stock";

const LABEL: Record<string, string> = { free: "Free", aside: "Paid orders" };
const KEY = SILO_KEY.filter((k) => k.key in LABEL).map((k) => ({ ...k, label: LABEL[k.key]! }));

/**
 * All of Golden Cement's finished cement, for the sales manager: what is in the plant's store, what paid orders have set
 * aside, what is free to sell, and what orders not paid yet want. Unpaid orders take nothing: whoever pays first gets it.
 */
export default function SalesStock() {
  const data = useApi<CompanyStockOverview>("/api/v1/sales/stock/overview", undefined, { refetchInterval: 30_000 });
  const [orders, setOrders] = useQueryState("orders", parseAsStringLiteral(["paid", "unpaid"] as const).withDefault("paid"));
  const [recordSku, setRecordSku] = React.useState("");
  const [recordOpen, setRecordOpen] = React.useState(false);
  const [show, setShow] = React.useState<"stocked" | "all">("stocked");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  // Arriving from a stock key (?orders=…) opens on the orders once they load.
  const jump = React.useRef(useSearchParams().has("orders"));

  const products = React.useMemo(() => data.data?.products ?? [], [data.data]);
  const stocked = React.useMemo(() => products.filter(isStocked), [products]);
  const needle = q.trim().toLowerCase();
  const shown = React.useMemo(() => (show === "stocked" && stocked.length ? stocked : products)
    .filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.sku.toLowerCase().includes(needle)), [products, stocked, show, needle]);
  /** A search narrows the orders too, to those for a product it finds. */
  const ofSearch = React.useMemo(() => {
    if (!needle) return (list: CompanyOrder[]) => list;
    const skus = new Set(products.filter((p) => p.name.toLowerCase().includes(needle) || p.sku.toLowerCase().includes(needle)).map((p) => p.sku));
    return (list: CompanyOrder[]) => list.filter((o) => o.lines.some((l) => skus.has(l.sku)));
  }, [products, needle]);
  React.useEffect(() => {
    if (!data.data || !jump.current) return;
    jump.current = false;
    requestAnimationFrame(() => document.getElementById("stock-orders")?.scrollIntoView({ behavior: "smooth", block: "start" }));
  }, [data.data]);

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
        actions={<Button asChild><Link href="/sales/plan"><Warehouse />Loading plan</Link></Button>} />

      {!d ? (
        <div className="grid gap-4"><div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">{[1, 2, 3, 4, 5].map((i) => <Skeleton key={i} className="h-32 rounded-2xl" />)}</div>
          <div className="stock-grid">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-[460px] rounded-[22px]" />)}</div></div>
      ) : (
        <>
          <StatGrid cols={5}>
            <StatCard label="In the store" {...t(d.totals.tonnes)}
              sub={`Made ${tonnes(d.totals.madeToday)} · loaded ${tonnes(d.totals.leftToday)} today`} />
            <StatCard label="Free to sell" {...t(d.totals.free)} tone="good" />
            <StatCard label="For paid orders" {...t(d.totals.setAside)} onClick={() => toOrders(true)} active={orders === "paid" && !!d.paid.length}
              sub={`${d.paid.length} order${d.paid.length === 1 ? "" : "s"} to load`} />
            <StatCard label="Not paid yet" {...t(d.totals.unpaid)} tone={d.unpaid.length ? "warn" : undefined} onClick={() => toOrders(false)} active={orders === "unpaid"}
              sub={`${d.unpaid.length} order${d.unpaid.length === 1 ? "" : "s"}`} />
            <StatCard label="Worth" value={Math.round(toNumber(d.totals.value))} prefix="GH₵ " decimals={0} className="col-span-full sm:col-span-1" sub="Distributor prices, before VAT" />
          </StatGrid>

          {low.length ? <LowStrip low={low} /> : null}

          <PlantOrders paid={ofSearch(d.paid)} unpaid={ofSearch(d.unpaid)} show={orders} onShow={setOrders} />

          <section aria-label="Products" className="grid gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <SearchBox value={q} onChange={setQ} placeholder="Product" />
                <Segmented value={show} onChange={setShow} options={[{ value: "stocked", label: "In the store", count: stocked.length }, { value: "all", label: "Every product", count: products.length }]} />
              </div>
              <ul className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11.5px] text-muted" aria-label="Key">
                {KEY.map((k) => <li key={k.key} className="flex items-center gap-1.5"><span className={`size-2.5 rounded-[3px] ${k.className}`} aria-hidden />{k.label}</li>)}
                <li className="flex items-center gap-1.5"><span className="stock-swatch-unpaid size-2.5 rounded-[3px]" aria-hidden />Not paid yet</li>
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
        {short.length ? <p className="text-[12.5px] text-muted">Paid orders need more than the store has.</p> : null}
      </div>
      <Button size="sm" asChild><Link href="/sales/plan"><Warehouse />Loading plan<ArrowRight /></Link></Button>
    </section>
  );
}
