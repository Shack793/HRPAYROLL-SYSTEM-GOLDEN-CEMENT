"use client";

import { Badge, Button, cn, money, Sparkline, toNumber } from "@pms/ui";
import { ArrowRight, CalendarClock, History, PackagePlus, Settings2, SlidersHorizontal, Tag, Truck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import type { CatalogItem } from "@/lib/sales";
import { dayWords, perUnit, qty, type StockProduct } from "@/lib/stock";
import { Silo } from "./silo";

/**
 * One product in the store: the silo, what is free and what paid orders have set aside (unpaid orders are shown but take
 * nothing), how fast it goes and when it would run out, the owner's price against Golden Cement's, and the reorder that
 * would cover the next two weeks.
 */
export function ProductCard({ p, gc, index, onSettings, onAdjust, onRecord }: {
  p: StockProduct; gc?: CatalogItem; index: number;
  onSettings: () => void; onAdjust: () => void; onRecord: () => void;
}) {
  const inStock = toNumber(p.inStock), free = toNumber(p.free), aside = toNumber(p.setAside), keep = toNumber(p.keepBack);
  const way = toNumber(p.onTheWay), short = toNumber(p.short), perDay = toNumber(p.perDay), unpaid = toNumber(p.unpaid);
  const daily = p.daily.map(toNumber);
  const out = inStock <= 0;
  const price = p.price != null ? toNumber(p.price) : null;
  const gcPrice = gc ? toNumber(gc.unitPrice) * (1 + toNumber(gc.taxRate)) : null;
  const margin = price != null && gcPrice ? price - gcPrice : null;
  const days = p.daysLeft;
  const urgent = days != null && days <= 5;
  const tonnesNote = p.uom === "BAG" && p.kgPerUnit ? `${(inStock * toNumber(p.kgPerUnit) / 1000).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t` : null;

  return (
    <article className={cn("stock-card", p.low && "is-low", out && "is-out")} style={{ "--i": index } as React.CSSProperties} aria-label={p.name}>
      <header className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex-1">
          <div className="flex min-h-6 flex-wrap items-center gap-x-2.5 gap-y-1">
            <p className="portal-eyebrow">{p.category === "CEMENT_BULK" ? "Bulk" : "Bagged"}</p>
            {out ? <Badge tone="bad">Out of stock</Badge> : short > 0 ? <Badge tone="bad">Short {qty(short, p.uom)}</Badge> : p.low ? <Badge tone="warn">Running low</Badge> : null}
          </div>
          <h3 className="mt-1 text-pretty text-[16px] font-semibold leading-snug tracking-[-0.02em] text-ink">{p.name}</h3>
        </div>
        <Button variant="ghost" size="icon-sm" className="-mr-1.5 -mt-0.5 shrink-0" aria-label={`Settings for ${p.name}`} onClick={onSettings}><Settings2 /></Button>
      </header>

      <div className="flex items-center gap-5">
        <Silo p={p} size={124} />
        <div className="grid min-w-0 flex-1 gap-3">
          <div>
            <p className="text-[12px] text-muted">In your store</p>
            <p className="text-[28px] font-semibold leading-tight tracking-[-0.035em] text-ink tabular">{qty(inStock, p.uom)}</p>
            {tonnesNote ? <p className="text-[11.5px] text-faint">{tonnesNote}</p> : null}
          </div>
          <dl className="grid gap-1.5 text-[12.5px]">
            <Row swatch="bg-good" label="Free to sell" value={qty(free, p.uom)} strong />
            <Row swatch="stock-swatch-aside" label="For paid orders" value={qty(aside, p.uom)} />
            {unpaid ? <Row swatch="stock-swatch-unpaid" label="Ordered, not paid" value={qty(unpaid, p.uom)} muted
              hint={[toNumber(p.waiting) ? `${qty(p.waiting, p.uom)} to approve` : "", toNumber(p.approved) ? `${qty(p.approved, p.uom)} to be paid` : ""].filter(Boolean).join(" · ")} /> : null}
            {keep ? <Row swatch="bg-violet" label="Kept back" value={qty(keep, p.uom)} /> : null}
            {way ? <Row swatch="stock-swatch-way" label="On the way" value={`+${qty(way, p.uom)}`} /> : null}
          </dl>
        </div>
      </div>

      <div className="grid gap-2 rounded-2xl bg-surface-2 p-3.5">
        <div className="flex items-start gap-2">
          <CalendarClock className={cn("mt-px size-4 shrink-0", urgent ? "text-bad" : "text-accent-ink")} />
          <div className="flex min-w-0 flex-1 flex-wrap items-baseline justify-between gap-x-3 gap-y-0.5 text-[12.5px]">
            {perDay > 0
              ? days != null && days <= 0 ? <p className="font-medium text-bad">Everything left is promised</p>
                : <p className="font-medium text-fg">Lasts about <b className={cn("tabular", urgent && "text-bad")}>{days} day{days === 1 ? "" : "s"}</b>{p.runsOutOn ? <span className="font-normal text-muted"> · until {inSentence(dayWords(p.runsOutOn))}</span> : null}</p>
              : <p className="text-muted">No sales in the last 30 days</p>}
            {perDay > 0 ? <span className="text-[11.5px] text-faint tabular">{qty(Math.round(perDay * 10) / 10, p.uom)} a day</span> : null}
          </div>
        </div>
        {daily.some((d) => d > 0) ? <Sparkline data={daily} height={34} tone={urgent ? "warn" : "accent"} format={(v) => qty(v, p.uom)}
          labels={daily.map((_, i) => dayWords(new Date(Date.now() - (13 - i) * 86_400_000).toISOString()))} /> : null}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1.5 text-[12.5px]">
        {price != null ? (
          <p className="flex flex-wrap items-center gap-1.5 text-fg"><Tag className="size-3.5 text-accent-ink" />
            <span><b className="tabular">{money(price)}</b> {perUnit(p.uom)}</span>
            {margin != null ? <span className={cn("rounded-full px-2 py-0.5 text-[11px] font-semibold tabular", margin >= 0 ? "bg-good-soft text-good" : "bg-bad-soft text-bad")}>
              {margin >= 0 ? "+" : "−"}{money(Math.abs(margin))} on Golden Cement</span> : null}
          </p>
        ) : (
          <button type="button" onClick={onSettings} className="flex items-center gap-1.5 text-warn hover:underline"><Tag className="size-3.5" />No price set: retailers see none</button>
        )}
        <span className="text-[11.5px] text-faint">{p.countedAt ? `Counted ${inSentence(dayWords(p.countedAt))}` : "Not counted yet"}</span>
      </div>

      {p.reorder ? (
        <Link href={`/portal/order?sku=${encodeURIComponent(p.sku)}&trucks=${p.reorder.trucks}`} className="stock-reorder group">
          <Truck className="size-4 shrink-0" />
          <span className="min-w-0 flex-1"><b>Order {p.reorder.trucks} truck{p.reorder.trucks === 1 ? "" : "s"}</b> ({qty(p.reorder.quantity, p.uom)}) to cover the next two weeks</span>
          <ArrowRight className="size-4 shrink-0 transition-transform group-hover:translate-x-0.5" />
        </Link>
      ) : null}

      <footer className="stock-card-actions">
        <Button size="sm" onClick={onAdjust}><SlidersHorizontal />Record a change</Button>
        <Button size="sm" variant="ghost" onClick={onRecord}><History />History</Button>
        {!p.reorder ? <Button size="sm" variant="ghost" asChild><Link href={`/portal/order?sku=${encodeURIComponent(p.sku)}&trucks=1`}><PackagePlus />Buy more</Link></Button> : null}
      </footer>
    </article>
  );
}

function Row({ swatch, label, value, hint, strong, muted }: { swatch: string; label: string; value: string; hint?: string; strong?: boolean; muted?: boolean }) {
  return (
    <div className="flex items-start justify-between gap-3">
      <dt className="min-w-0 text-muted">
        <span className="flex items-center gap-2"><span className={cn("size-2.5 shrink-0 rounded-[3px]", swatch)} aria-hidden />{label}</span>
        {hint ? <span className="block pl-[18px] text-[11.5px] leading-snug text-faint">{hint}</span> : null}
      </dt>
      <dd className={cn("shrink-0 tabular", strong ? "font-semibold text-good" : muted ? "text-muted" : "text-fg")}>{value}</dd>
    </div>
  );
}

/** "Today", "Yesterday" and "Tomorrow" read in lower case inside a sentence. */
function inSentence(day: string) {
  return /^(Today|Tomorrow|Yesterday)$/.test(day) ? day.toLowerCase() : day;
}
