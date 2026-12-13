"use client";

import { cn, toNumber } from "@pms/ui";
import * as React from "react";
import { type Num, qty, type StockProduct } from "@/lib/stock";

/** What the silo draws: a distributor's product, or one of the plant's (which has nothing kept back or on the way). */
export type SiloStock = Pick<StockProduct, "name" | "uom" | "inStock" | "setAside" | "perTruck" | "short" | "low">
  & { keepBack?: Num; onTheWay?: Num; alertBelow?: Num | null };

const TOP = 8, BOTTOM = 124, SPAN = BOTTOM - TOP;
const BODY = "M14 24 Q14 8 40 8 Q66 8 66 24 L66 92 L48 112 L48 124 L32 124 L32 112 L14 92 Z";

/**
 * A product's store drawn as a silo: from the bottom, what is set aside for paid orders, what the owner keeps back, and
 * what is free to sell, with a gentle wave on top. What is on its way from Golden Cement shows as a ghost above, and the
 * warning level as a dashed line.
 */
export function Silo({ p, size = 96, className, where = "in your store" }: { p: SiloStock; size?: number; className?: string; where?: string }) {
  const id = React.useId().replace(/:/g, "");
  const inStock = Math.max(0, toNumber(p.inStock));
  const setAside = Math.min(inStock, Math.max(0, toNumber(p.setAside)));
  const keep = Math.min(inStock - setAside, Math.max(0, toNumber(p.keepBack ?? 0)));
  const free = Math.max(0, inStock - setAside - keep);
  const way = Math.max(0, toNumber(p.onTheWay ?? 0));
  const alert = p.alertBelow != null ? toNumber(p.alertBelow) : null;
  const scale = Math.max(inStock + way, toNumber(p.perTruck), (alert ?? 0) * 1.6, toNumber(p.setAside), 1) * 1.08;
  const h = (v: number) => (v / scale) * SPAN;
  const bands = [
    { key: "aside", v: setAside, fill: `url(#${id}-aside)` },
    { key: "keep", v: keep, fill: "var(--violet)" },
    { key: "free", v: free, fill: `url(#${id}-free)` },
  ];
  let y = BOTTOM;
  const drawn = bands.map((b) => {
    const height = h(b.v);
    y -= height;
    return { ...b, y, height };
  });
  const top = y;
  const out = inStock <= 0;
  const short = toNumber(p.short) > 0;
  const topColor = free > 0 ? "var(--good)" : keep > 0 ? "var(--violet)" : "var(--accent)";

  return (
    <svg viewBox="0 0 80 132" width={size * (80 / 132)} height={size} role="img" className={cn("stock-silo shrink-0 overflow-visible", className)}
      aria-label={`${p.name}: ${qty(inStock, p.uom)} ${where}, ${qty(setAside, p.uom)} set aside for paid orders, ${qty(free, p.uom)} free to sell${way ? `, ${qty(way, p.uom)} on the way` : ""}.`}>
      <defs>
        <clipPath id={`${id}-clip`}><path d={BODY} /></clipPath>
        <linearGradient id={`${id}-free`} x1="0" x2="0" y1="0" y2="1">
          <stop offset="0" stopColor="var(--good)" stopOpacity=".95" /><stop offset="1" stopColor="var(--good)" stopOpacity=".72" />
        </linearGradient>
        <pattern id={`${id}-aside`} width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
          <rect width="6" height="6" fill="var(--accent)" opacity=".85" /><rect width="2.2" height="6" fill="var(--surface)" opacity=".28" />
        </pattern>
        <pattern id={`${id}-way`} width="5" height="5" patternUnits="userSpaceOnUse" patternTransform="rotate(-45)">
          <rect width="1.4" height="5" fill="var(--accent)" opacity=".45" />
        </pattern>
      </defs>
      <path d={BODY} fill="var(--surface-2)" />
      <g clipPath={`url(#${id}-clip)`}>
        <g className="stock-silo-fill">
          {drawn.map((b) => b.height > 0 ? <rect key={b.key} x="0" y={b.y} width="80" height={b.height + 0.6} fill={b.fill} /> : null)}
          {inStock > 0 ? (
            <g transform={`translate(0 ${top})`}>
              <path className="stock-wave" d="M-40 0 Q-30 -3.2 -20 0 T0 0 T20 0 T40 0 T60 0 T80 0 T100 0 T120 0 V4 H-40 Z" fill={topColor} opacity=".55" />
            </g>
          ) : null}
        </g>
        {way > 0 ? <rect className="stock-silo-way" x="0" y={top - h(way)} width="80" height={h(way)} fill={`url(#${id}-way)`} /> : null}
      </g>
      {alert != null && alert > 0 ? (
        <g className={cn("stock-silo-alert", p.low && "is-low")}>
          <line x1="8" x2="72" y1={BOTTOM - h(alert)} y2={BOTTOM - h(alert)} stroke="var(--warn)" strokeWidth="1.4" strokeDasharray="3 2.5" />
          <circle cx="74" cy={BOTTOM - h(alert)} r="2.4" fill="var(--warn)" />
        </g>
      ) : null}
      <path d={BODY} fill="none" stroke={out || short ? "var(--bad)" : "var(--border-strong, var(--faint))"} strokeOpacity={out || short ? 0.8 : 0.45} strokeWidth="1.6" />
      <path d="M22 26 Q22 16 34 14" fill="none" stroke="var(--surface)" strokeOpacity=".7" strokeWidth="2.2" strokeLinecap="round" />
    </svg>
  );
}

/** The colours the silo uses, for legends beside it. */
export const SILO_KEY = [
  { key: "free", label: "Free to sell", className: "bg-good" },
  { key: "keep", label: "Kept back", className: "bg-violet" },
  { key: "aside", label: "Set aside for paid orders", className: "stock-swatch-aside" },
  { key: "way", label: "On the way", className: "stock-swatch-way" },
] as const;
