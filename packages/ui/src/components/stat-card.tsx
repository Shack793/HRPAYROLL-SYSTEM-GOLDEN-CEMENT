"use client";

import NumberFlow from "@number-flow/react";
import { ArrowDownRight, ArrowUpRight, ChevronRight } from "lucide-react";
import * as React from "react";
import { cn } from "../lib/cn";
import { Sparkline } from "./charts";

/**
 * A live figure. Digits roll to each new value, the card glows once when it changes, a sparkline
 * shows the day so far, and the delta compares with a named period (colour = direction × whether up
 * is good). The whole card is a link to the records behind the number.
 */
export function StatCard({
  label, value, prefix, suffix, decimals = 0, delta, deltaLabel, upIsGood = true, sub, trend, trendLabels, trendFormat,
  href, footer, icon, className, onNavigate,
}: {
  label: string;
  value: number;
  prefix?: string;
  suffix?: string;
  decimals?: number;
  delta?: number | null;
  deltaLabel?: string;
  upIsGood?: boolean;
  sub?: React.ReactNode;
  trend?: number[];
  trendLabels?: string[];
  trendFormat?: (v: number) => string;
  href?: string;
  footer?: React.ReactNode;
  icon?: React.ReactNode;
  className?: string;
  onNavigate?: (href: string) => void;
}) {
  const ref = React.useRef<HTMLDivElement>(null);
  const previous = React.useRef(value);
  const [glow, setGlow] = React.useState(false);

  React.useEffect(() => {
    if (previous.current === value) return;
    previous.current = value;
    setGlow(false);
    const start = requestAnimationFrame(() => setGlow(true));
    const stop = setTimeout(() => setGlow(false), 1200);
    return () => {
      cancelAnimationFrame(start);
      clearTimeout(stop);
    };
  }, [value]);

  const onMove = (e: React.PointerEvent) => {
    const r = ref.current?.getBoundingClientRect();
    if (!r || !ref.current) return;
    ref.current.style.setProperty("--mx", `${e.clientX - r.left}px`);
    ref.current.style.setProperty("--my", `${e.clientY - r.top}px`);
  };

  const up = (delta ?? 0) >= 0;
  const good = up === upIsGood;
  const clickable = Boolean(href && onNavigate);

  return (
    <div
      ref={ref}
      onPointerMove={onMove}
      onClick={clickable ? () => onNavigate?.(href!) : undefined}
      role={clickable ? "link" : undefined}
      tabIndex={clickable ? 0 : undefined}
      data-updated={glow || undefined}
      onKeyDown={clickable ? (e) => e.key === "Enter" && onNavigate?.(href!) : undefined}
      className={cn(
        "premium-stat spotlight group flex flex-col gap-2 rounded-xl border border-border bg-surface p-4 shadow-card transition-[transform,border-color] duration-200",
        clickable && "cursor-pointer hover:-translate-y-0.5 hover:border-border-strong",
        className,
      )}
    >
      <div className="stat-heading flex items-center justify-between gap-2">
        <span className="flex items-center gap-2 text-[13px] font-medium text-muted">
          {icon ? <span className="stat-icon grid size-8 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent [&_svg]:size-4">{icon}</span> : null}
          {label}
        </span>
        {delta !== undefined && delta !== null ? (
          <span className={cn("inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5 text-[11.5px] font-semibold tabular",
            good ? "bg-good-soft text-good" : "bg-bad-soft text-bad")} title={deltaLabel}>
            {up ? <ArrowUpRight className="size-3" /> : <ArrowDownRight className="size-3" />}
            {Math.abs(delta) >= 1000 ? `${Math.round(delta / 100 + 1)}×` : `${Math.abs(delta).toFixed(1)}%`}
          </span>
        ) : null}
      </div>
      <div className="stat-value flex items-baseline gap-1.5 text-ink">
        {prefix ? <span className="text-[15px] font-semibold text-muted">{prefix}</span> : null}
        <NumberFlow
          value={value}
          format={{ minimumFractionDigits: decimals, maximumFractionDigits: decimals }}
          locales="en-GH"
          className="text-[28px] font-semibold leading-none tracking-[-0.02em] tabular"
          willChange
        />
        {suffix ? <span className="text-[15px] font-semibold text-muted">{suffix}</span> : null}
      </div>
      {sub ? <div className="min-h-[18px] text-[12.5px] text-muted">{sub}</div> : null}
      {trend && trend.length > 1 ? (
        <Sparkline data={trend} labels={trendLabels} format={trendFormat} className="stat-chart mt-1" />
      ) : null}
      {footer}
      {deltaLabel && delta !== undefined && delta !== null ? <div className="text-[11.5px] text-faint">{deltaLabel}</div> : null}
      {clickable ? <ChevronRight aria-hidden className="stat-open size-3.5 text-accent" /> : null}
    </div>
  );
}
