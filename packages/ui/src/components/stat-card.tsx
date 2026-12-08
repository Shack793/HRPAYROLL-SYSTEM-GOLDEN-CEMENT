"use client";

import NumberFlow from "@number-flow/react";
import { ArrowDownRight, ArrowUpRight } from "lucide-react";
import * as React from "react";
import { cn } from "../lib/cn";
import { Meter, Sparkline } from "./charts";

type Tone = "bad" | "good" | "warn" | "violet";

const TONE: Record<Tone, string> = { bad: "text-bad", good: "text-good", warn: "text-warn", violet: "text-violet" };

/**
 * The one figure card, used on every dashboard and list page: a label, a big exact value, and one line
 * that explains it (a distributor account's "Owes GH₵ 2,877,240.06 · GH₵ 270,108.00 overdue").
 *
 * The digits roll up when the card first shows and roll to every new value; the card glows once when a
 * live update changes it. Extras appear only when they carry data: a limit bar with its percentage, a
 * change pill against a named period, a sparkline. A card with `href` + `onNavigate` (or `onClick`) lifts
 * on hover, works from the keyboard, and can show as the filter currently applied (`active`).
 */
export function StatCard({
  label, value, money = false, prefix, suffix, decimals, tone, sub, meter,
  delta, deltaLabel, upIsGood = true, trend, trendLabels, trendFormat,
  href, onNavigate, onClick, active, footer, className,
}: {
  label: React.ReactNode;
  /** A number rolls; text (e.g. "Prepaid") shows as it is; null shows a dash. */
  value: number | string | null | undefined;
  /** Ghana cedis to the pesewa: "GH₵ 2,877,240.06". */
  money?: boolean;
  prefix?: string;
  suffix?: string;
  decimals?: number;
  /** Colours the value: bad (owed, over limit), good, warn, violet (money held for the customer). */
  tone?: Tone;
  sub?: React.ReactNode;
  /** A percentage used (credit limit, target): drawn as a bar with the figure beside it. */
  meter?: number | null;
  delta?: number | null;
  deltaLabel?: string;
  upIsGood?: boolean;
  trend?: number[];
  trendLabels?: string[];
  trendFormat?: (v: number) => string;
  href?: string;
  onNavigate?: (href: string) => void;
  onClick?: () => void;
  active?: boolean;
  footer?: React.ReactNode;
  className?: string;
}) {
  const ref = React.useRef<HTMLDivElement>(null);
  const numeric = typeof value === "number" && Number.isFinite(value) ? value : null;
  // Start from zero and roll to the real figure once the card is on screen.
  const [shown, setShown] = React.useState(0);
  React.useEffect(() => {
    if (numeric === null) return;
    const frame = requestAnimationFrame(() => setShown(numeric));
    return () => cancelAnimationFrame(frame);
  }, [numeric]);

  const previous = React.useRef(numeric);
  const [glow, setGlow] = React.useState(false);
  React.useEffect(() => {
    if (previous.current === numeric) return;
    previous.current = numeric;
    setGlow(false);
    const start = requestAnimationFrame(() => setGlow(true));
    const stop = setTimeout(() => setGlow(false), 1200);
    return () => {
      cancelAnimationFrame(start);
      clearTimeout(stop);
    };
  }, [numeric]);

  const onMove = (e: React.PointerEvent) => {
    const r = ref.current?.getBoundingClientRect();
    if (!r || !ref.current) return;
    ref.current.style.setProperty("--mx", `${e.clientX - r.left}px`);
    ref.current.style.setProperty("--my", `${e.clientY - r.top}px`);
  };

  const go = onClick ?? (href && onNavigate ? () => onNavigate(href) : undefined);
  const up = (delta ?? 0) >= 0;
  const good = up === upIsGood;
  const places = decimals ?? (money ? 2 : 0);
  const negative = numeric !== null && numeric < 0;
  const lead = money ? `${negative ? "−" : ""}GH₵ ` : prefix ? `${negative ? "−" : ""}${prefix} ` : negative ? "−" : undefined;
  const tail = suffix ? (/^[\s%]/.test(suffix) ? suffix.replace(/^ /, " ") : ` ${suffix}`) : undefined;

  return (
    <div
      ref={ref}
      onPointerMove={onMove}
      onClick={go}
      role={go ? (onClick ? "button" : "link") : undefined}
      tabIndex={go ? 0 : undefined}
      aria-pressed={onClick && active !== undefined ? active : undefined}
      onKeyDown={go ? (e) => { if (e.key === "Enter" || (onClick && e.key === " ")) { e.preventDefault(); go(); } } : undefined}
      className={cn(
        "stat-card spotlight grid min-w-0 content-start gap-1.5 rounded-xl border border-border bg-surface p-4 shadow-card",
        "transition-[transform,border-color,box-shadow] duration-200",
        go && "cursor-pointer hover:-translate-y-0.5 hover:border-border-strong",
        active && "border-accent ring-2 ring-accent/25",
        glow && "glow-once",
        className,
      )}
    >
      <div className="flex items-start justify-between gap-2">
        <p className="min-w-0 text-[13px] font-medium text-muted">{label}</p>
        {delta !== undefined && delta !== null ? (
          <span className={cn("inline-flex shrink-0 items-center gap-0.5 rounded-full px-1.5 py-0.5 text-[11.5px] font-semibold tabular",
            good ? "bg-good-soft text-good" : "bg-bad-soft text-bad")} title={deltaLabel}>
            {up ? <ArrowUpRight className="size-3" /> : <ArrowDownRight className="size-3" />}
            {Math.abs(delta) >= 1000 ? `${Math.round(delta / 100 + 1)}×` : `${Math.abs(delta).toFixed(1)}%`}
          </span>
        ) : null}
      </div>
      <div className={cn("stat-value min-w-0 font-semibold leading-tight tracking-[-0.02em] tabular", tone ? TONE[tone] : "text-ink")}>
        {numeric !== null ? (
          <NumberFlow
            value={Math.abs(shown)}
            prefix={lead}
            suffix={tail}
            format={{ minimumFractionDigits: places, maximumFractionDigits: places }}
            locales="en-GH"
            willChange
          />
        ) : (
          <span>{value === null || value === undefined || value === "" ? "—" : value}</span>
        )}
      </div>
      {meter !== undefined ? <Meter value={meter} showLabel className="mt-0.5" /> : null}
      {sub ? <div className="min-w-0 text-[12.5px] text-muted">{sub}</div> : null}
      {trend && trend.length > 1 ? <Sparkline data={trend} labels={trendLabels} format={trendFormat} className="mt-1" /> : null}
      {footer}
      {deltaLabel && delta !== undefined && delta !== null ? <div className="text-[11.5px] text-faint">{deltaLabel}</div> : null}
    </div>
  );
}

/** The row of figure cards at the top of a page: one column on phones, two on tablets, `cols` on wide screens. */
export function StatGrid({ cols = 4, className, children }: { cols?: 2 | 3 | 4 | 5; className?: string; children: React.ReactNode }) {
  const wide = { 2: "lg:grid-cols-2", 3: "lg:grid-cols-3", 4: "xl:grid-cols-4", 5: "lg:grid-cols-3 xl:grid-cols-5" }[cols];
  return <div className={cn("grid gap-4 sm:grid-cols-2", wide, className)}>{children}</div>;
}
