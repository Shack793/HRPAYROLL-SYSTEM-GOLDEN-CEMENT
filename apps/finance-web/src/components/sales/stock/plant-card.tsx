"use client";

import { Badge, Button, cn, money, relative, Sparkline, toNumber } from "@pms/ui";
import { CalendarClock, ClipboardCheck, Factory, History, Tag, TriangleAlert } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { Silo, type SiloStock } from "@/components/portal/stock/silo";
import type { CompanyProduct } from "@/lib/company-stock";
import { dayWords, perUnit, qty } from "@/lib/stock";

/**
 * One of the plant's products, drawn like a distributor's: the silo, what is free and what paid orders have set aside,
 * what orders not paid yet want (shown, never taken off), how fast it leaves against how fast the plant makes it, and
 * the distributors' price. Read only: the warehouse keeps the record.
 */
export function PlantCard({ p, index, onRecord, onOrders }: { p: CompanyProduct; index: number; onRecord: () => void; onOrders: (paid: boolean) => void }) {
  const inStore = toNumber(p.inStore), free = toNumber(p.free), aside = toNumber(p.setAside), short = toNumber(p.short);
  const unpaid = toNumber(p.unpaid), approval = toNumber(p.awaitingApproval), payment = toNumber(p.awaitingPayment);
  const perDay = toNumber(p.perDay), madePerDay = toNumber(p.madePerDay), madeWeek = toNumber(p.madeWeek);
  const daily = p.daily.map(toNumber);
  const out = p.level === "OUT", low = p.level !== "OK";
  const price = p.price != null ? toNumber(p.price) : null;
  const days = p.daysLeft;
  const urgent = days != null && days <= 5;
  const reorder = p.reorderLevel != null ? toNumber(p.reorderLevel) : null;
  const tonnesNote = p.uom === "BAG" && p.kgPerUnit ? `${(inStore * toNumber(p.kgPerUnit) / 1000).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t` : null;
  const silo: SiloStock = { name: p.name, uom: p.uom, inStock: p.inStore, setAside: p.setAside, perTruck: p.perTruck, short: p.short, low, alertBelow: p.reorderLevel };
  const round = (n: number) => Math.round(n * 10) / 10;

  return (
    <article className={cn("stock-card", low && !out && "is-low", out && "is-out")} style={{ "--i": index } as React.CSSProperties} aria-label={p.name}>
      <header className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex-1">
          <div className="flex min-h-6 flex-wrap items-center gap-x-2.5 gap-y-1">
            <p className="portal-eyebrow">{p.category === "CEMENT_BULK" ? "Bulk" : "Bagged"}</p>
            {short > 0 ? <Badge tone="bad">Short {qty(short, p.uom)}</Badge> : out ? <Badge tone="bad">None free</Badge> : low ? <Badge tone="warn">Running low</Badge> : null}
          </div>
          <h3 className="mt-1 text-pretty text-[16px] font-semibold leading-snug tracking-[-0.02em] text-ink">{p.name}</h3>
        </div>
        {p.lastMoveAt ? <span className="shrink-0 pt-0.5 text-[11.5px] text-faint" title="Last change in the store">Moved {relative(p.lastMoveAt)}</span> : null}
      </header>

      <div className="flex items-center gap-5">
        <Silo p={silo} size={124} where="in the plant's store" />
        <div className="grid min-w-0 flex-1 gap-3">
          <div>
            <p className="text-[12px] text-muted">In the store</p>
            <p className="text-[28px] font-semibold leading-tight tracking-[-0.035em] text-ink tabular">{qty(inStore, p.uom)}</p>
            {tonnesNote ? <p className="text-[11.5px] text-faint">{tonnesNote}</p> : null}
          </div>
          <dl className="grid gap-1.5 text-[12.5px]">
            <Row swatch="bg-good" label="Free to sell" value={qty(free, p.uom)} strong />
            <Row swatch="stock-swatch-aside" label="For paid orders" value={qty(aside, p.uom)}
              hint={p.paidOrders ? `${p.paidOrders} order${p.paidOrders === 1 ? "" : "s"} to load` : undefined} onHint={p.paidOrders ? () => onOrders(true) : undefined} />
            {unpaid ? <Row swatch="stock-swatch-unpaid" label="Ordered, not paid" value={qty(unpaid, p.uom)} muted onHint={() => onOrders(false)}
              hint={[approval ? `${qty(approval, p.uom)} to approve` : "", payment ? `${qty(payment, p.uom)} to be paid` : ""].filter(Boolean).join(" · ")} /> : null}
          </dl>
        </div>
      </div>

      <div className="grid gap-2 rounded-2xl bg-surface-2 p-3.5">
        <div className="flex items-start gap-2">
          <CalendarClock className={cn("mt-px size-4 shrink-0", urgent ? "text-bad" : "text-accent-ink")} />
          <div className="flex min-w-0 flex-1 flex-wrap items-baseline justify-between gap-x-3 gap-y-0.5 text-[12.5px]">
            {perDay > 0
              ? days != null && days <= 0 ? <p className="font-medium text-bad">Nothing free: paid orders have it all</p>
                : days != null && days > 90 ? <p className="font-medium text-fg">Free stock lasts <b>more than 3 months</b> at this pace</p>
                : <p className="font-medium text-fg">Free stock lasts about <b className={cn("tabular", urgent && "text-bad")}>{days} day{days === 1 ? "" : "s"}</b>{p.runsOutOn ? <span className="font-normal text-muted"> · until {inSentence(dayWords(p.runsOutOn))}</span> : null}</p>
              : <p className="text-muted">Nothing loaded out in the last 30 days</p>}
            {perDay > 0 ? <span className="text-[11.5px] text-faint tabular">{qty(round(perDay), p.uom)} loaded a day</span> : null}
          </div>
        </div>
        {daily.some((d) => d > 0) ? <Sparkline data={daily} height={34} tone={urgent ? "warn" : "accent"} format={(v) => `${qty(v, p.uom)} loaded`}
          labels={daily.map((_, i) => dayWords(new Date(Date.now() - (13 - i) * 86_400_000).toISOString()))} /> : null}
        <p className="flex items-center gap-2 border-t border-border/70 pt-2 text-[12px] text-muted">
          <Factory className="size-3.5 shrink-0 text-accent-ink" />
          {madePerDay > 0 || madeWeek > 0
            ? <span>The plant makes about <b className="font-medium tabular text-fg">{qty(round(madePerDay), p.uom)}</b> a day · <span className="tabular">{qty(round(madeWeek), p.uom)}</span> this week</span>
            : <span>Nothing made in the last 30 days</span>}
        </p>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1.5 text-[12.5px]">
        {price != null ? (
          <p className="flex flex-wrap items-center gap-1.5 text-fg"><Tag className="size-3.5 text-accent-ink" />
            <span><b className="tabular">{money(price)}</b> {perUnit(p.uom)}</span>
            <span className="text-[11.5px] text-faint">to distributors, before VAT</span>
          </p>
        ) : <p className="flex items-center gap-1.5 text-warn"><Tag className="size-3.5" />No distributor price</p>}
        {price != null && inStore > 0 ? <span className="text-[11.5px] text-faint">Worth {money(price * inStore, { decimals: false })}</span> : null}
      </div>

      {short > 0 ? (
        <Warning tone="bad">Paid orders need <b>{qty(short, p.uom)}</b> more than the store has. The plant must make it before they can all load.</Warning>
      ) : low && reorder != null ? (
        <Warning tone="warn">Free stock is below the warning level of <b>{qty(reorder, p.uom)}</b>. Tell production before it runs out.</Warning>
      ) : null}

      <footer className="stock-card-actions">
        <Button size="sm" onClick={onRecord}><History />History</Button>
        {approval ? <Button size="sm" variant="ghost" asChild><Link href="/sales/approvals"><ClipboardCheck />Approvals</Link></Button> : null}
      </footer>
    </article>
  );
}

function Warning({ tone, children }: { tone: "bad" | "warn"; children: React.ReactNode }) {
  return (
    <p className={cn("flex items-start gap-2.5 rounded-[14px] border px-3.5 py-2.5 text-[12.5px] leading-snug [&_b]:font-semibold [&_b]:tabular",
      tone === "bad" ? "border-bad/25 bg-bad-soft text-bad" : "border-warn/25 bg-warn-soft text-warn")} role="note">
      <TriangleAlert className="mt-px size-4 shrink-0" /><span>{children}</span>
    </p>
  );
}

function Row({ swatch, label, value, hint, onHint, strong, muted }: {
  swatch: string; label: string; value: string; hint?: string; onHint?: () => void; strong?: boolean; muted?: boolean;
}) {
  return (
    <div className="flex items-start justify-between gap-3">
      <dt className="min-w-0 text-muted">
        <span className="flex items-center gap-2"><span className={cn("size-2.5 shrink-0 rounded-[3px]", swatch)} aria-hidden />{label}</span>
        {hint ? onHint
          ? <button type="button" onClick={onHint} className="block pl-[18px] text-left text-[11.5px] leading-snug text-faint hover:text-accent-ink hover:underline">{hint}</button>
          : <span className="block pl-[18px] text-[11.5px] leading-snug text-faint">{hint}</span> : null}
      </dt>
      <dd className={cn("shrink-0 tabular", strong ? "font-semibold text-good" : muted ? "text-muted" : "text-fg")}>{value}</dd>
    </div>
  );
}

/** "Today", "Tomorrow" and "Yesterday" read in lower case inside a sentence. */
function inSentence(day: string) {
  return /^(Today|Tomorrow|Yesterday)$/.test(day) ? day.toLowerCase() : day;
}
