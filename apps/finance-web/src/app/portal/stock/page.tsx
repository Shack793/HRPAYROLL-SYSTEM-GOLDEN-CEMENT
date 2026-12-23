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
import { tonnes } from "@/lib/company-stock";
import { useRetailer } from "@/lib/me";
import type { CatalogItem } from "@/lib/sales";
import { dayWords, type StockOverview, type StockProduct } from "@/lib/stock";

const LABEL: Record<string, string> = { free: "Free", keep: "Kept back", aside: "Paid orders", way: "On the way" };
const KEY = SILO_KEY.map((k) => ({ ...k, label: LABEL[k.key] ?? k.label }));

/**
 * The distributor's stock, laid out like the sales manager's: what is in the store, what is free, what paid retailer
 * orders have set aside, and what orders not paid yet want (shown, never taken off). Deliveries on the way show above.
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
  const unpaidOrders = d ? d.orders.waiting + Math.max(0, d.orders.approved - d.orders.paid) : 0;
  const t = (v: string | number) => ({ value: toNumber(v), suffix: " t", decimals: toNumber(v) % 1 && toNumber(v) < 100 ? 1 : 0 });
  const toRecord = (sku: string) => { setRecordSku(sku); setRecordOpen(true); requestAnimationFrame(() => document.getElementById("record")?.scrollIntoView({ behavior: "smooth", block: "start" })); };

  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Your business" title="Stock"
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
            <StatCard label="In store" {...t(d.totals.tonnes)}
              sub={toNumber(d.totals.onTheWay) ? `+${tonnes(d.totals.onTheWay)} on the way` : d.lastCount ? `Counted ${inSentence(dayWords(d.lastCount))}` : undefined} />
            <StatCard label="Free to sell" {...t(d.totals.free)} tone="good" />
            <StatCard label="For paid orders" {...t(d.totals.setAside)} href="/portal/retailer-orders" onNavigate={(h) => router.push(h)}
              sub={`${d.orders.paid} order${d.orders.paid === 1 ? "" : "s"}`} />
            <StatCard label="Not paid yet" {...t(d.totals.unpaid)} tone={d.orders.waiting ? "warn" : undefined} href="/portal/retailer-orders" onNavigate={(h) => router.push(h)}
              sub={`${unpaidOrders} order${unpaidOrders === 1 ? "" : "s"}`} />
            <StatCard label="Worth" value={Math.round(toNumber(d.totals.value))} prefix="GH₵ " decimals={0} className="col-span-full sm:col-span-1"
              sub={priced < stocked.length ? `${stocked.length - priced} without a price` : "At your prices"} />
          </StatGrid>

          {low.length ? <LowStrip low={low} /> : null}
          <ArrivingPanel items={d.arriving} />

          <section aria-label="Products" className="grid gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <SearchBox value={q} onChange={setQ} placeholder="Product" />
                <Segmented value={show} onChange={setShow} options={[{ value: "stocked", label: "In store", count: stocked.length }, { value: "all", label: "Every product", count: products.length }]} />
              </div>
              <ul className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11.5px] text-muted" aria-label="Key">
                {KEY.map((k) => <li key={k.key} className="flex items-center gap-1.5"><span className={`size-2.5 rounded-[3px] ${k.className}`} aria-hidden />{k.label}</li>)}
                <li className="flex items-center gap-1.5"><span className="stock-swatch-unpaid size-2.5 rounded-[3px]" aria-hidden />Not paid yet</li>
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
      </div>
      <div className="flex flex-wrap gap-2">
        {low.slice(0, 3).map((p) => (
          <Button key={p.sku} size="sm" asChild>
            <Link href={`/portal/order?sku=${encodeURIComponent(p.sku)}&${p.reorder ? `qty=${p.reorder.quantity}` : "trucks=1"}`}><Truck />Order {p.name.replace(/^Cement\s+/i, "")}<ArrowRight /></Link>
          </Button>
        ))}
      </div>
    </section>
  );
}

const FLOW = [
  { icon: <Truck />, title: "Golden Cement delivers" },
  { icon: <PackageCheck />, title: "You confirm receipt" },
  { icon: <Store />, title: "Your store" },
  { icon: <Users />, title: "Retailers order" },
  { icon: <ClipboardCheck />, title: "You hand it over" },
];

/** Before the first count: how stock works, and the one step that starts it. */
function FirstCount({ onCount, arriving }: { onCount: () => void; arriving: number }) {
  return (
    <section className="portal-panel stock-first">
      <div className="grid gap-2 text-center">
        <h2 className="text-[24px] font-semibold tracking-[-0.03em] text-ink">Count what&apos;s in your store today</h2>
      </div>
      <ol className="stock-flow" aria-label="How your stock works">
        {FLOW.map((f, i) => (
          <li key={f.title} style={{ "--i": i } as React.CSSProperties}>
            <span className="stock-flow-icon">{f.icon}</span>
            <b>{f.title}</b>
          </li>
        ))}
      </ol>
      <div className="flex flex-col items-center gap-2">
        <Button variant="primary" size="lg" onClick={onCount}><ClipboardCheck />Count my stock<Kbd>C</Kbd></Button>
        <p className="text-[12px] text-faint">{arriving ? `${arriving} on the way: added when you confirm receipt.` : "One number per product."}</p>
      </div>
    </section>
  );
}

/** "Today", "Tomorrow" and "Yesterday" read in lower case inside a sentence. */
function inSentence(day: string) {
  return /^(Today|Tomorrow|Yesterday)$/.test(day) ? day.toLowerCase() : day;
}
