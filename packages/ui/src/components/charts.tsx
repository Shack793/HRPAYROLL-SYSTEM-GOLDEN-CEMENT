"use client";

import * as React from "react";
import { cn } from "../lib/cn";

/* ------------------------------------------------------------------ Sparkline
 * History in the quiet hue, the latest segment and point in the accent, an area fill, and a hover
 * crosshair with the value. Measures its own width so strokes stay crisp at any size.
 */
export function Sparkline({ data, labels, format = (v) => String(v), height = 44, className, tone = "accent" }: {
  data: number[]; labels?: string[]; format?: (v: number) => string; height?: number; className?: string;
  tone?: "accent" | "good" | "warn";
}) {
  const ref = React.useRef<HTMLDivElement>(null);
  const [width, setWidth] = React.useState(240);
  const [hover, setHover] = React.useState<number | null>(null);
  const id = React.useId().replace(/:/g, "");

  React.useEffect(() => {
    if (!ref.current) return;
    const ro = new ResizeObserver(([e]) => setWidth(Math.max(80, e.contentRect.width)));
    ro.observe(ref.current);
    return () => ro.disconnect();
  }, []);

  if (data.length < 2) {
    return <div ref={ref} style={{ height }} className={cn("relative", className)} />;
  }
  const pad = 5;
  const max = Math.max(...data, 1) * 1.08;
  const min = Math.min(0, ...data);
  const x = (i: number) => pad + (i * (width - 2 * pad)) / (data.length - 1);
  const y = (v: number) => height - pad - ((v - min) / (max - min || 1)) * (height - 2 * pad);
  const points = data.map((v, i) => [x(i), y(v)] as const);
  const line = points.map(([px, py], i) => `${i ? "L" : "M"}${px.toFixed(1)} ${py.toFixed(1)}`).join(" ");
  const area = `${line} L${x(data.length - 1).toFixed(1)} ${height - pad} L${x(0).toFixed(1)} ${height - pad} Z`;
  const last = points[points.length - 1];
  const prev = points[points.length - 2];
  const stroke = tone === "good" ? "var(--good)" : tone === "warn" ? "var(--warn)" : "var(--accent)";
  const len = Math.round(width * 1.6);

  const onMove = (e: React.PointerEvent) => {
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    const i = Math.round(((e.clientX - r.left - pad) / (r.width - 2 * pad)) * (data.length - 1));
    setHover(Math.max(0, Math.min(data.length - 1, i)));
  };

  return (
    <div ref={ref} className={cn("relative", className)} onPointerMove={onMove} onPointerLeave={() => setHover(null)}>
      <svg width={width} height={height} viewBox={`0 0 ${width} ${height}`} className="block overflow-visible" aria-hidden>
        <defs>
          <linearGradient id={`g${id}`} x1="0" x2="0" y1="0" y2="1">
            <stop offset="0%" stopColor={stroke} stopOpacity="0.18" />
            <stop offset="100%" stopColor={stroke} stopOpacity="0" />
          </linearGradient>
        </defs>
        <line x1={pad} x2={width - pad} y1={height - pad} y2={height - pad} stroke="var(--border)" />
        <path d={area} fill={`url(#g${id})`} />
        <path d={line} fill="none" stroke="var(--spark)" strokeWidth={2} strokeLinejoin="round" strokeLinecap="round"
          className="draw-line" style={{ ["--len" as string]: len }} />
        <path d={`M${prev[0]} ${prev[1]} L${last[0]} ${last[1]}`} fill="none" stroke={stroke} strokeWidth={2.25} strokeLinecap="round" />
        <circle cx={last[0]} cy={last[1]} r={7} fill={stroke} opacity={0.15} className="animate-ping-soft" style={{ transformOrigin: `${last[0]}px ${last[1]}px` }} />
        <circle cx={last[0]} cy={last[1]} r={3.6} fill={stroke} stroke="var(--surface)" strokeWidth={2} />
        {hover !== null ? (
          <>
            <line x1={x(hover)} x2={x(hover)} y1={pad} y2={height - pad} stroke="var(--border-strong)" />
            <circle cx={x(hover)} cy={y(data[hover])} r={3.5} fill="var(--surface)" stroke={stroke} strokeWidth={2} />
          </>
        ) : null}
      </svg>
      {hover !== null ? (
        <div className="pointer-events-none absolute bottom-full mb-1 -translate-x-1/2 whitespace-nowrap rounded-md bg-ink px-2 py-1 text-[11.5px] font-medium text-bg tabular shadow-pop"
          style={{ left: `${(x(hover) / width) * 100}%` }}>
          {labels?.[hover] ? `${labels[hover]} · ` : ""}{format(data[hover])}
        </div>
      ) : null}
    </div>
  );
}

/* ------------------------------------------------------------------ Segmented bar (one whole split into parts) */

export function SegmentedBar({ parts, height = 8, className, label }: {
  parts: { label: string; value: number; color: string }[]; height?: number; className?: string; label?: string;
}) {
  const total = parts.reduce((s, p) => s + Math.max(0, p.value), 0) || 1;
  return (
    <div className={cn("flex w-full gap-[2px]", className)} style={{ height }} role="img"
      aria-label={label ?? parts.map((p) => `${p.label} ${Math.round((p.value / total) * 100)}%`).join(", ")}>
      {parts.filter((p) => p.value > 0).map((p) => (
        <span key={p.label} title={p.label} className="block h-full rounded-full transition-[flex-grow] duration-700 ease-out-expo"
          style={{ flexGrow: p.value / total, background: p.color, minWidth: 3 }} />
      ))}
    </div>
  );
}

/* ------------------------------------------------------------------ Ring (a single proportion) */

export function Ring({ value, size = 64, stroke = 7, tone = "accent", children }: {
  value: number; size?: number; stroke?: number; tone?: "accent" | "good" | "warn" | "bad"; children?: React.ReactNode;
}) {
  const r = (size - stroke) / 2;
  const c = 2 * Math.PI * r;
  const v = Math.max(0, Math.min(100, value));
  const color = { accent: "var(--accent)", good: "var(--good)", warn: "var(--warn)", bad: "var(--bad)" }[tone];
  return (
    <div className="relative inline-grid place-items-center" style={{ width: size, height: size }}>
      <svg width={size} height={size} className="-rotate-90" aria-hidden>
        <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke="var(--surface-3)" strokeWidth={stroke} />
        <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke={color} strokeWidth={stroke} strokeLinecap="round"
          strokeDasharray={c} strokeDashoffset={c - (v / 100) * c} style={{ transition: "stroke-dashoffset 1s cubic-bezier(.16,1,.3,1)" }} />
      </svg>
      <div className="absolute inset-0 grid place-items-center">{children}</div>
    </div>
  );
}

/* ------------------------------------------------------------------ Meter (credit used against the limit) */

export function Meter({ value, className, showLabel = false }: { value: number | null | undefined; className?: string; showLabel?: boolean }) {
  const v = value ?? 0;
  const color = v >= 100 ? "var(--bad)" : v >= 80 ? "var(--warn)" : "var(--accent)";
  const track = v >= 100 ? "var(--bad-soft)" : v >= 80 ? "var(--warn-soft)" : "var(--accent-soft)";
  return (
    <div className={cn("flex items-center gap-2", className)}>
      <div className="h-1.5 flex-1 overflow-hidden rounded-full" style={{ background: track }}>
        <div className="h-full rounded-full transition-[width] duration-700" style={{ width: `${Math.min(100, v)}%`, background: color }} />
      </div>
      {showLabel ? <span className="w-12 text-right text-[12px] tabular text-muted">{value == null ? "—" : `${Math.round(v).toLocaleString("en-GH")}%`}</span> : null}
    </div>
  );
}

/* ------------------------------------------------------------------ Bars (a small column chart, one series) */

export function MiniBars({ data, labels, format = String, height = 120, color = "var(--chart-1)", highlightLast = true }: {
  data: number[]; labels?: string[]; format?: (v: number) => string; height?: number; color?: string; highlightLast?: boolean;
}) {
  const [hover, setHover] = React.useState<number | null>(null);
  const max = Math.max(...data, 1);
  return (
    <div className="relative">
      <div className="flex items-end gap-[3px]" style={{ height }} onPointerLeave={() => setHover(null)}>
        {data.map((v, i) => (
          <div key={i} className="flex h-full flex-1 items-end" onPointerEnter={() => setHover(i)}>
            <div className="w-full rounded-t-[4px] transition-[height,opacity] duration-500"
              style={{
                height: `${Math.max(2, (v / max) * 100)}%`,
                background: color,
                opacity: hover === null ? (highlightLast && i !== data.length - 1 ? 0.55 : 1) : hover === i ? 1 : 0.35,
              }} />
          </div>
        ))}
      </div>
      {hover !== null ? (
        <div className="pointer-events-none absolute -top-8 -translate-x-1/2 whitespace-nowrap rounded-md bg-ink px-2 py-1 text-[11.5px] font-medium text-bg tabular shadow-pop"
          style={{ left: `${((hover + 0.5) / data.length) * 100}%` }}>
          {labels?.[hover] ? `${labels[hover]} · ` : ""}{format(data[hover])}
        </div>
      ) : null}
    </div>
  );
}
