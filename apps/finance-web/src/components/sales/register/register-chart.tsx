"use client";

import { cn, compactMoney, money, number, toNumber } from "@pms/ui";
import * as React from "react";
import { shortDay } from "@/lib/sales";
import type { Bucket } from "@/lib/sales-register";

export type Metric = "tonnes" | "value" | "sales";

const fmt = (m: Metric, v: number, compact = false) =>
  m === "value" ? (compact ? compactMoney(v) : money(v, { decimals: false })) : m === "tonnes" ? `${v.toLocaleString("en-GH", { maximumFractionDigits: compact ? 0 : 1 })} t` : number(v);
const hourLabel = (h: number) => `${String(h).padStart(2, "0")}:00`;

/**
 * Sales over the period: hour by hour for one day (with an average day as a dashed line), day by day or week by week
 * for longer. Hover for the figures; click an hour to narrow the list to it, or a day to open that day.
 */
export function RegisterChart({ buckets, average, hourly, weekly, metric, selectedHour, nowHour, onPickHour, onPickDay }: {
  buckets: Bucket[]; average?: Bucket[]; hourly: boolean; weekly: boolean; metric: Metric; selectedHour: number | null;
  nowHour: number | null; onPickHour: (h: number | null) => void; onPickDay: (day: string) => void;
}) {
  const [hover, setHover] = React.useState<number | null>(null);
  const val = (b: Bucket) => toNumber(metric === "sales" ? b.sales : metric === "tonnes" ? b.tonnes : b.value);
  const data = buckets.map(val);
  const avg = average?.map(val);
  const max = Math.max(1, ...data, ...(avg ?? []));
  const nice = niceCeil(max);
  const n = buckets.length;
  const label = (i: number) => {
    const b = buckets[i];
    if (hourly) return `${hourLabel(Number(b.bucket))}–${hourLabel((Number(b.bucket) + 1) % 24)}`;
    return weekly ? `Week of ${shortDay(String(b.bucket))}` : shortDay(String(b.bucket));
  };
  const tick = (i: number) => {
    if (hourly) return i % 3 === 0 ? hourLabel(i) : "";
    const every = Math.max(1, Math.ceil(n / 8));
    return i % every === 0 || i === n - 1 ? shortDay(String(buckets[i].bucket)).replace(/^\w+\s/, "") : "";
  };
  const linePoints = avg ? avg.map((v, i) => `${((i + 0.5) / n) * 100},${100 - (v / nice) * 100}`).join(" ") : "";
  const h = hover !== null ? buckets[hover] : null;

  return (
    <div className="register-chart">
      <div className="register-chart-plot" onPointerLeave={() => setHover(null)}>
        <div className="register-chart-grid" aria-hidden>
          {[1, 0.5, 0].map((g) => (
            <div key={g} className="register-chart-gridline" style={{ bottom: `${g * 100}%` }}>
              <span>{g ? fmt(metric, nice * g, true) : ""}</span>
            </div>
          ))}
        </div>
        <div className="register-chart-bars">
          {buckets.map((b, i) => {
            const v = data[i];
            const dim = hourly && selectedHour !== null && Number(b.bucket) !== selectedHour;
            const future = hourly && nowHour !== null && Number(b.bucket) > nowHour;
            const picked = hourly && selectedHour === Number(b.bucket);
            return (
              <button key={String(b.bucket)} type="button" className={cn("register-chart-col", picked && "is-picked")}
                onPointerEnter={() => setHover(i)} onFocus={() => setHover(i)} onBlur={() => setHover(null)}
                onClick={() => (hourly ? onPickHour(picked ? null : Number(b.bucket)) : onPickDay(String(b.bucket)))}
                aria-label={`${label(i)}: ${number(toNumber(b.sales))} sales, ${fmt("tonnes", toNumber(b.tonnes))}, ${fmt("value", toNumber(b.value))}`}
                disabled={future && !v}>
                {hourly && nowHour === Number(b.bucket) ? <span className="register-chart-now" aria-hidden><i>Now</i></span> : null}
                <span className={cn("register-chart-bar", dim && "is-dim", hover === i && "is-hover", !v && "is-empty")}
                  style={{ height: v ? `max(3px, ${(v / nice) * 100}%)` : 0 }} />
              </button>
            );
          })}
        </div>
        {avg ? (
          <svg className="register-chart-line" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden>
            <polyline points={linePoints} fill="none" stroke="currentColor" strokeWidth="2" strokeDasharray="5 4" vectorEffect="non-scaling-stroke" strokeLinejoin="round" />
          </svg>
        ) : null}
        {h && hover !== null ? (
          <div className="register-chart-tip" style={{ left: `${((hover + 0.5) / n) * 100}%` }} role="status">
            <p className="register-chart-tip-title">{label(hover)}</p>
            <p><b>{number(toNumber(h.sales))}</b> {toNumber(h.sales) === 1 ? "sale" : "sales"} · {fmt("tonnes", toNumber(h.tonnes))}</p>
            <p className="register-chart-tip-value">{money(h.value, { decimals: false })}</p>
            {avg && average ? <p className="register-chart-tip-avg">Average day: {fmt(metric, avg[hover])}</p> : null}
            <p className="register-chart-tip-hint">{hourly ? (selectedHour === Number(h.bucket) ? "Click to show the whole day" : "Click to list this hour") : "Click to open this day"}</p>
          </div>
        ) : null}
      </div>
      <div className="register-chart-ticks" aria-hidden>
        {buckets.map((b, i) => <span key={String(b.bucket)}>{tick(i)}</span>)}
      </div>
      {avg ? (
        <div className="register-chart-legend">
          <span><i className="register-swatch-bar" />This day</span>
          <span><i className="register-swatch-line" />Average day, last 28 days</span>
        </div>
      ) : null}
    </div>
  );
}

function niceCeil(v: number): number {
  if (v <= 1) return 1;
  const p = 10 ** Math.floor(Math.log10(v));
  const f = v / p;
  return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10) * p;
}

/** Where the sales went: one dimension at a time, each row a filter. */
export function Breakdown({ groups, active, onPick, format }: {
  groups: { key: string; label: string; sales: number; tonnes: string; value: string }[];
  active: string; onPick: (key: string) => void; format: (key: string, label: string) => string;
}) {
  const total = groups.reduce((s, g) => s + toNumber(g.value), 0) || 1;
  if (!groups.length) return <p className="px-1 py-8 text-center text-[13px] text-muted">No sales in this period.</p>;
  return (
    <ul className="grid gap-1">
      {groups.map((g, i) => {
        const share = (toNumber(g.value) / total) * 100;
        const on = active === g.key;
        return (
          <li key={g.key}>
            <button type="button" onClick={() => onPick(on ? "" : g.key)} className={cn("register-break-row", on && "is-on", active && !on && "is-off")}
              aria-pressed={on} style={{ animationDelay: `${i * 40}ms` }}>
              <span className="register-break-top">
                <span className="truncate font-medium text-fg">{format(g.key, g.label)}</span>
                <span className="tabular text-[12px] text-muted">{toNumber(g.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 0 })} t · {number(g.sales)}</span>
                <span className="w-[86px] text-right font-semibold tabular text-ink">{compactMoney(g.value)}</span>
              </span>
              <span className="register-break-track"><span className="register-break-fill" style={{ width: `${Math.max(1.5, share)}%` }} /></span>
            </button>
          </li>
        );
      })}
    </ul>
  );
}
