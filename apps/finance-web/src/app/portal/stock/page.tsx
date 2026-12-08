"use client";

import { Button, EmptyState, Kbd, PageHeader, Segmented, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { ArrowRight, ClipboardCheck, PackageCheck, PackageOpen, SlidersHorizontal, Store, TriangleAlert, Truck, Users } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { AdjustDialog, CountSheet, SettingsSheet } from "@/components/portal/stock/actions";
import { ArrivingPanel } from "@/components/portal/stock/arriving";
import { ProductCard } from "@/components/portal/stock/product-card";
import { StockRecord } from "@/components/portal/stock/record";
import { SILO_KEY } from "@/components/portal/stock/silo";
import { SearchBox } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { useRetailer } from "@/lib/me";
import type { CatalogItem } from "@/lib/sales";
import { dayWords, type StockOverview, type StockProduct } from "@/lib/stock";

/**
 * The distributor's stock: everything in their store, what paid retailer orders have set aside, what is free for
 * retailers to order, and what is on its way from Golden Cement. Unpaid orders are shown but take nothing.
 */
export default function PortalStock() {
  const router = useRouter();
  const retailer = useRetailer();
  React.useEffect(() => { if (retailer) router.replace("/portal/retailer"); }, [retailer, router]);
  const data = useApi<StockOverview>(retailer ? null : "/api/v1/portal/stock", undefined, { refetchInterval: 20_000 });
  const catalog = useApi<CatalogItem[]>(retailer ? null : "/api/v1/portal/catalog");
  const [count, setCount] = React.useState(false);
  const [adjust, setAdjust] = React.useState<{ sku: string | null } | null>(null);
  const [settings, setSettings] = React.useState<string | null>(null);
  const [recordSku, setRecordSku] = React.useState("");
  const [recordOpen, setRecordOpen] = React.useState(false);
  const [show, setShow] = React.useState<"stocked" | "all">("stocked");
  const [q, setQ] = React.useState("");

  // C counts, R records a change: the two things done most.
  React.useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null;
      if (e.metaKey || e.ctrlKey || e.altKey || t?.closest("input, textarea, select, [contenteditable], [role=dialog]")) return;
      if (e.key === "c") { e.preventDefault(); setCount(true); }
      if (e.key === "r" && data.data?.started) { e.preventDefault(); setAdjust({ sku: null }); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [data.data?.started]);

  const gc = React.useMemo(() => new Map((catalog.data ?? []).map((c) => [c.sku, c])), [catalog.data]);
  const products = React.useMemo(() => data.data?.products ?? [], [data.data]);
  const stocked = products.filter((p) => p.stocked);
  const shown = React.useMemo(() => {
    const needle = q.trim().toLowerCase();
    return (show === "stocked" && stocked.length ? stocked : products).filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.sku.toLowerCase().includes(needle));
  }, [products, stocked, show, q]);

  if (retailer) return <Skeleton className="h-72 rounded-2xl" />;
  if (data.error) return <EmptyState title="Your stock couldn't be loaded" description={data.error.message} action={<Button onClick={() => void data.refetch()}>Try again</Button>} />;
  const d = data.data;
  const low = products.filter((p) => p.low || toNumber(p.short) > 0);
  const priced = stocked.filter((p) => p.price != null).length;
  const toRecord = (sku: string) => { setRecordSku(sku); setRecordOpen(true); requestAnimationFrame(() => document.getElementById("record")?.scrollIntoView({ behavior: "smooth", block: "start" })); };

  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Your business" title="Stock"
        description="Everything in your store. A retailer's bags are set aside only once they pay, so whoever pays first gets them. Retailers order from what's free, and every bag in and out is kept on record."
        actions={d?.started ? <>
          <Button onClick={() => setAdjust({ sku: null })}><SlidersHorizontal />Record a change<Kbd>R</Kbd></Button>
          <Button variant="primary" onClick={() => setCount(true)}><ClipboardCheck />Count stock<Kbd>C</Kbd></Button>
        </> : null} />

      {!d ? (
        <div className="grid gap-4"><div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">{[1, 2, 3, 4, 5].map((i) => <Skeleton key={i} className="h-32 rounded-2xl" />)}</div>
          <div className="stock-grid">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-[440px] rounded-[22px]" />)}</div></div>
      ) : !d.started ? (
        <>
          <FirstCount onCount={() => setCount(true)} arriving={d.arriving.length} />
          <ArrivingPanel items={d.arriving} />
        </>
      ) : (
        <>
          <StatGrid cols={5}>
            <StatCard label="In your store" value={toNumber(d.totals.tonnes)} suffix=" t" decimals={toNumber(d.totals.tonnes) % 1 ? 1 : 0}
              sub={`${stocked.length} product${stocked.length === 1 ? "" : "s"}${d.lastCount ? ` · counted ${dayWords(d.lastCount).toLowerCase()}` : ""}`} />
            <StatCard label="Free to sell" value={toNumber(d.totals.free)} suffix=" t" decimals={toNumber(d.totals.free) % 1 ? 1 : 0} tone="good" sub="Retailers can order this now" />
            <StatCard label="Set aside for paid orders" value={toNumber(d.totals.setAside)} suffix=" t" decimals={toNumber(d.totals.setAside) % 1 ? 1 : 0}
              tone={d.orders.waiting ? "warn" : undefined} href="/portal/retailer-orders" onNavigate={(h) => router.push(h)}
              sub={`${d.orders.paid} paid · ${d.orders.waiting + Math.max(0, d.orders.approved - d.orders.paid)} not paid yet${toNumber(d.totals.unpaid) ? ` (${toNumber(d.totals.unpaid).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t)` : ""}`} />
            <StatCard label="On the way" value={toNumber(d.totals.onTheWay)} suffix=" t" decimals={toNumber(d.totals.onTheWay) % 1 ? 1 : 0}
              sub={d.arriving.length ? `${d.arriving.length} deliver${d.arriving.length === 1 ? "y" : "ies"} from Golden Cement` : "Nothing on the way"} />
            <StatCard label="Worth at your prices" value={toNumber(d.totals.value)} money className="col-span-full sm:col-span-1"
              sub={priced < stocked.length ? `${stocked.length - priced} product${stocked.length - priced === 1 ? "" : "s"} without a price` : "Every product priced"} />
          </StatGrid>

          {low.length ? <LowStrip low={low} /> : null}
          <ArrivingPanel items={d.arriving} />

          <section aria-label="Products" className="grid gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <SearchBox value={q} onChange={setQ} placeholder="Product" />
                <Segmented value={show} onChange={setShow} options={[{ value: "stocked", label: "In your store", count: stocked.length }, { value: "all", label: "Every product", count: products.length }]} />
              </div>
              <ul className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11.5px] text-muted" aria-label="Key">
                {SILO_KEY.map((k) => <li key={k.key} className="flex items-center gap-1.5"><span className={`size-2.5 rounded-[3px] ${k.className}`} aria-hidden />{k.label}</li>)}
                <li className="flex items-center gap-1.5"><span className="stock-swatch-unpaid size-2.5 rounded-[3px]" aria-hidden />Ordered, not paid (takes nothing)</li>
                <li className="flex items-center gap-1.5"><span className="h-0 w-3.5 border-t-[1.5px] border-dashed border-warn" aria-hidden />Warning level</li>
              </ul>
            </div>
            {shown.length ? (
              <div className="stock-grid">
                {shown.map((p, i) => <ProductCard key={p.sku} p={p} gc={gc.get(p.sku)} index={i}
                  onSettings={() => setSettings(p.sku)} onAdjust={() => setAdjust({ sku: p.sku })} onRecord={() => toRecord(p.sku)} />)}
              </div>
            ) : <EmptyState icon={<PackageOpen />} title={q ? `No product matches “${q}”` : "No products yet"} />}
          </section>

          <StockRecord products={products} sku={recordSku} onSku={setRecordSku} open={recordOpen} onOpenChange={setRecordOpen} />
        </>
      )}

      {d ? <>
        <CountSheet open={count} onOpenChange={setCount} products={products} first={!d.started} />
        <AdjustDialog open={!!adjust} onOpenChange={(o) => !o && setAdjust(null)} products={products} sku={adjust?.sku} />
        <SettingsSheet p={products.find((p) => p.sku === settings) ?? null} gc={settings ? gc.get(settings) : undefined} onOpenChange={(o) => !o && setSettings(null)} />
      </> : null}
    </div>
  );
}

/** Products running low or short, each with its reorder. */
function LowStrip({ low }: { low: StockProduct[] }) {
  return (
    <section className="stock-low" role="status" aria-label="Running low">
      <span className="stock-low-icon" aria-hidden><TriangleAlert /></span>
      <div className="min-w-0 flex-1">
        <p className="text-[13.5px] font-semibold text-ink">{low.length === 1 ? `${low[0]!.name} is running low` : `${low.length} products are running low`}</p>
        <p className="text-[12.5px] text-muted">Retailers can still order what's free. Order from Golden Cement before it runs out.</p>
      </div>
      <div className="flex flex-wrap gap-2">
        {low.slice(0, 3).map((p) => (
          <Button key={p.sku} size="sm" asChild>
            <Link href={`/portal/order?sku=${encodeURIComponent(p.sku)}&trucks=${p.reorder?.trucks ?? 1}`}><Truck />Order {p.name.replace(/^Cement\s+/i, "")}<ArrowRight /></Link>
          </Button>
        ))}
      </div>
    </section>
  );
}

const FLOW = [
  { icon: <Truck />, title: "Golden Cement delivers", text: "Trucks leave the plant for you" },
  { icon: <PackageCheck />, title: "You confirm receipt", text: "The bags go into your stock" },
  { icon: <Store />, title: "Your store", text: "Set your price and what to keep back" },
  { icon: <Users />, title: "Retailers order", text: "Only what's free, at your price" },
  { icon: <ClipboardCheck />, title: "You hand it over", text: "The bags leave your stock" },
];

/** Before the first count: how stock works, and the one step that starts it. */
function FirstCount({ onCount, arriving }: { onCount: () => void; arriving: number }) {
  return (
    <section className="portal-panel stock-first">
      <div className="grid gap-2 text-center">
        <p className="portal-eyebrow">Start your stock record</p>
        <h2 className="text-[24px] font-semibold tracking-[-0.03em] text-ink">Count what&apos;s in your store today</h2>
        <p className="mx-auto max-w-xl text-[13.5px] text-muted">Your retailers order from your stock, not from Golden Cement. Count what you have now, and from then on the record keeps itself.</p>
      </div>
      <ol className="stock-flow" aria-label="How your stock works">
        {FLOW.map((f, i) => (
          <li key={f.title} style={{ "--i": i } as React.CSSProperties}>
            <span className="stock-flow-icon">{f.icon}</span>
            <b>{f.title}</b>
            <small>{f.text}</small>
          </li>
        ))}
      </ol>
      <div className="flex flex-col items-center gap-2">
        <Button variant="primary" size="lg" onClick={onCount}><ClipboardCheck />Count my stock<Kbd>C</Kbd></Button>
        <p className="text-[12px] text-faint">{arriving ? `${arriving} deliver${arriving === 1 ? "y is" : "ies are"} on the way: confirm receipt when it arrives and it's added too.` : "Takes a minute: one number for each product you keep."}</p>
      </div>
    </section>
  );
}
