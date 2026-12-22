"use client";

import { Badge, Button, Card, CardHeader, cn, toNumber } from "@pms/ui";
import { ArrowRight, ArrowUpRight, Warehouse } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { qty, type StockLine } from "@/lib/sales";

type Key = "store" | "paid" | "unpaid";

const LEVEL: Record<StockLine["level"], { label: string; tone: "good" | "warn" | "bad" }> = {
  OK: { label: "Enough stock", tone: "good" },
  LOW: { label: "Running low", tone: "warn" },
  OUT: { label: "None free", tone: "bad" },
};

/** The key: each number keeps one colour, in the bar and beside the number (green, red, blue; see globals.css). */
const KEYS: { key: Key; label: string }[] = [
  { key: "store", label: "In store" },
  { key: "paid", label: "Paid orders" },
  { key: "unpaid", label: "Not paid yet" },
];

/**
 * Stock beside the approvals queue. Each product's bar is its store: paid orders take the red part and the green is
 * what no paid order is on. The sales manager's bar stops there. A sales officer's also shows, in blue, what orders not
 * paid yet want (they take nothing until paid), so they know which of their distributors to chase.
 * Hovering a key lights its part of the bar; a key opens the Stock page on that product.
 */
export function StockNow({ lines, link, unpaid = false }: { lines: StockLine[]; link: boolean; unpaid?: boolean }) {
  return (
    <Card className="mb-6">
      <CardHeader title={<span className="inline-flex items-center gap-2"><Warehouse className="size-4 text-accent" />Stock</span>}
        actions={link ? <Button size="sm" variant="ghost" asChild><Link href="/sales/stock">All stock<ArrowRight /></Link></Button> : undefined} />
      <div className="grid overflow-hidden rounded-b-xl border-t border-border sm:grid-cols-2 xl:grid-cols-3">
        {lines.map((l, i) => <StockTile key={l.sku} line={l} index={i} link={link} unpaid={unpaid} />)}
      </div>
    </Card>
  );
}

function StockTile({ line: l, index, link, unpaid: showUnpaid }: { line: StockLine; index: number; link: boolean; unpaid: boolean }) {
  const [hot, setHot] = React.useState<Key | null>(null);
  const inStore = Math.max(0, toNumber(l.inStore));
  const paid = Math.max(0, toNumber(l.promised));
  const unpaid = showUnpaid ? Math.max(0, toNumber(l.waiting)) : 0;
  const keys = showUnpaid ? KEYS : KEYS.filter((k) => k.key !== "unpaid");
  const free = toNumber(l.free);
  const lv = LEVEL[l.level];
  const amount = (n: number) => l.uom === "TONNE" ? `${n.toLocaleString("en-GH", { maximumFractionDigits: 1 })} t` : qty(Math.round(n), l.uom);

  // The bar is the store, left to right: paid orders, then what unpaid orders want (officers only), then what no order is on.
  const taken = Math.min(paid, inStore);
  const wanted = Math.min(unpaid, inStore - taken);
  const open = inStore - taken - wanted;
  const size: Record<Key, number> = { paid: taken, unpaid: wanted, store: open };
  const start: Record<Key, number> = { paid: 0, unpaid: taken, store: taken + wanted };
  const value: Record<Key, number> = { store: inStore, paid, unpaid };
  const share = (n: number) => inStore > 0 ? n / inStore : 0;
  const pct = (n: number) => { const p = share(n) * 100; return p > 0 && p < 1 ? "under 1%" : `${Math.round(p)}%`; };
  const note: Record<Key, string> = {
    store: inStore === 0 ? "Nothing in the store" : open === inStore ? "No paid order on it" : `${amount(open)} with no paid order on it`,
    paid: paid === 0 ? "No paid order" : paid > inStore ? `${amount(paid - inStore)} more than the store has` : `${pct(paid)} of the store`,
    unpaid: unpaid === 0 ? "No unpaid order" : unpaid > Math.max(0, free) ? `${amount(unpaid - Math.max(0, free))} more than is free · takes nothing until paid` : "Takes nothing until paid",
  };
  const centre = hot ? (inStore > 0 && size[hot] > 0 ? share(start[hot] + size[hot] / 2) * 100 : hot === "store" ? 50 : share(start[hot]) * 100) : 50;
  const href = (k: Key) => `/sales/stock?q=${encodeURIComponent(l.name)}${k === "store" ? "" : `&orders=${k}`}`;
  const lit = hot && size[hot] > 0 ? hot : null;

  return (
    <div className="stock-now-tile grid content-start gap-3.5 bg-surface px-5 py-4" style={{ "--i": index } as React.CSSProperties}>
      <div className="flex items-start justify-between gap-3">
        <p className="line-clamp-2 min-w-0 text-[13.5px] sm:min-h-[2.75em] font-semibold leading-snug text-ink" title={l.name}>{l.name}</p>
        <Badge tone={lv.tone} className="shrink-0">{lv.label}</Badge>
      </div>

      <div>
        <p className="text-[24px] font-semibold leading-none tracking-[-0.02em] text-ink">{amount(Math.max(0, free))}<span className="ml-1.5 text-[13px] font-medium tracking-normal text-muted">free</span></p>
        {free < 0 ? <p className="mt-1 text-[12.5px] text-bad">Paid orders need {amount(-free)} more</p> : null}
      </div>

      <div className="relative" onMouseLeave={() => setHot(null)}>
        <div className="stock-bar" data-hot={lit ?? undefined} role="img"
          aria-label={`${amount(inStore)} in store: ${amount(paid)} for paid orders, ${showUnpaid ? `${amount(unpaid)} not paid yet (takes nothing until paid), ` : ""}${amount(open)} with no ${showUnpaid ? "" : "paid "}order on it`}>
          {inStore === 0 ? <span className="stock-bar-empty" /> : (["paid", "unpaid", "store"] as Key[]).map((k) => size[k] > 0 ? (
            <span key={k} className={cn("stock-bar-part", `key-${k}`, lit === k && "is-hot")} style={{ flexGrow: size[k] }}
              onMouseEnter={() => setHot(k)} onClick={() => setHot(hot === k ? null : k)} />
          ) : null)}
        </div>
        {hot ? <Tip k={hot} label={keys.find((x) => x.key === hot)!.label} value={amount(value[hot])} note={note[hot]} at={centre} /> : null}
      </div>

      <ul className={cn("-mx-2 grid gap-1", showUnpaid ? "grid-cols-3" : "grid-cols-2")} aria-label={`${l.name}: key`}>
        {keys.map(({ key: k, label }) => {
          const body = <>
            <span className="flex min-w-0 items-center gap-1.5 whitespace-nowrap text-[12px] leading-tight text-faint">
              <span className={cn("stock-key-swatch", `key-${k}`)} aria-hidden /><span className="min-w-0 truncate">{label}</span>
            </span>
            {link ? <ArrowUpRight className="stock-key-go absolute right-1.5 top-1.5 size-3" aria-hidden /> : null}
            <span className="mt-1 block text-[13.5px] font-semibold tabular text-fg">{amount(value[k])}</span>
          </>;
          const props = {
            className: cn("stock-key", `key-${k}`, hot === k && "is-hot"),
            onMouseEnter: () => setHot(k), onMouseLeave: () => setHot(null), onFocus: () => setHot(k), onBlur: () => setHot(null),
            title: k === "unpaid" ? "Waiting for approval or payment: takes nothing until paid" : undefined,
          };
          return (
            <li key={k} className="min-w-0">
              {link ? <Link href={href(k)} {...props}>{body}</Link> : <button type="button" {...props}>{body}</button>}
            </li>
          );
        })}
      </ul>
    </div>
  );
}

/** The bar's tooltip: name, amount and a short note, pinned over the lit part and kept inside the tile. */
function Tip({ k, label, value, note, at }: { k: Key; label: string; value: string; note: string; at: number }) {
  const side = at < 30 ? "start" : at > 70 ? "end" : "middle";
  return (
    <div className="stock-tip" data-side={side} style={{ left: `${at}%` }} role="tooltip" aria-hidden>
      <span className="flex items-center gap-1.5 text-[12px] font-medium">
        <span className={cn("stock-key-swatch", `key-${k}`)} />{label}<b className="ml-1 font-semibold tabular">{value}</b>
      </span>
      <span className="mt-0.5 block text-[11px] opacity-75">{note}</span>
    </div>
  );
}
