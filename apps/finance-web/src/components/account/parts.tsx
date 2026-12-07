"use client";

import { cn, dateTime, SegmentedBar } from "@pms/ui";
import { ChevronLeft } from "lucide-react";
import * as React from "react";
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { AccessLink as Link } from "@/components/access-link";
import { HistoryFold } from "@/components/history-fold";

/*
 * The pieces of an account page, shared by the finance office's distributor account, the sales distributor page and the
 * distributor's own account: a header, a row of figure cards (StatCard), a twelve-month chart beside a breakdown, and the
 * records table beside the latest activity. Rows open a side sheet; cards and breakdown rows filter the table.
 */

/** Two columns on wide screens: the main panel and a narrower side panel. */
export const SPLIT = "grid gap-4 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]";

export function AccountHeader({ back, code, title, badges, subtitle, meta, children }: {
  back?: { href: string; label: string };
  /** The small mono line above the name: account code, TIN. */
  code?: React.ReactNode;
  title: React.ReactNode;
  badges?: React.ReactNode;
  subtitle?: React.ReactNode;
  /** A quieter line under the subtitle (phone, email, address). */
  meta?: React.ReactNode;
  /** The page's actions, right-aligned. */
  children?: React.ReactNode;
}) {
  return (
    <div>
      {back ? (
        <Link href={back.href} className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg"><ChevronLeft className="size-4" />{back.label}</Link>
      ) : null}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          {code ? <p className="mb-1 font-mono text-[12px] text-faint">{code}</p> : null}
          <h1 className="flex flex-wrap items-center gap-2.5 text-[26px] font-semibold leading-tight text-ink">{title}{badges}</h1>
          {subtitle ? <p className="mt-1 text-[13.5px] text-muted">{subtitle}</p> : null}
          {meta ? <p className="mt-0.5 flex flex-wrap gap-x-3 text-[12.5px] text-faint">{meta}</p> : null}
        </div>
        {children ? <div className="flex flex-wrap gap-2">{children}</div> : null}
      </div>
    </div>
  );
}

/** Twelve calendar months ending this month (Ghana time), as "YYYY-MM". */
export function lastTwelveMonths(): string[] {
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Accra", year: "numeric", month: "2-digit" }).formatToParts(new Date());
  const y = Number(parts.find((p) => p.type === "year")?.value);
  const m = Number(parts.find((p) => p.type === "month")?.value);
  return Array.from({ length: 12 }, (_, i) => new Date(Date.UTC(y, m - 12 + i, 1)).toISOString().slice(0, 7));
}

export const monthName = (month: string, long = false) =>
  new Date(`${month}-15T12:00:00Z`).toLocaleDateString("en-GB", long ? { month: "long", year: "numeric" } : { month: "short" });

export type Series = { key: string; label: string; color: string };

/**
 * Bars by month: one or two series side by side on one axis, with a legend when there are two and a tooltip that
 * also lists the `extra` figures of the month. Clicking a month calls `onMonth` (filter the table to it).
 */
export function MonthlyChart({ rows, series, format, axisFormat, extra = [], onMonth, picked, height = 250, labelOf = (m) => monthName(m), titleOf = (m) => monthName(m, true), clickHint = "Click to show this month", whole = false }: {
  /** One row a bar group: `month` is its key ("2026-11", or any bucket such as an hour when labelOf/titleOf say how to show it). */
  rows: ({ month: string } & Record<string, number | string>)[];
  series: Series[];
  format: (v: number) => string;
  axisFormat?: (v: number) => string;
  extra?: { key: string; label: string; format: (v: number) => string }[];
  onMonth?: (month: string) => void;
  picked?: string | null;
  height?: number;
  labelOf?: (key: string) => string;
  titleOf?: (key: string) => string;
  clickHint?: string;
  /** Counts: keep the axis to whole numbers. */
  whole?: boolean;
}) {
  const data = rows.map((r) => ({ ...r, m: labelOf(r.month) }));
  return (
    <div className="grid gap-2 px-3 pb-4">
      {series.length > 1 ? (
        <div className="flex flex-wrap gap-4 px-2 text-[12px] text-muted">
          {series.map((s) => <span key={s.key} className="inline-flex items-center gap-1.5"><span className="size-2.5 rounded-[3px]" style={{ background: s.color }} />{s.label}</span>)}
        </div>
      ) : null}
      <div style={{ height }}>
        <ResponsiveContainer width="100%" height="100%">
          <BarChart data={data} barGap={2} margin={{ top: 8, right: 8, left: 4, bottom: 0 }}
            onClick={onMonth ? (s) => { const i = s?.activeTooltipIndex; const row = typeof i === "number" ? data[i] : data[Number(i)]; if (row) onMonth(row.month); } : undefined}
            style={onMonth ? { cursor: "pointer" } : undefined}>
            <CartesianGrid vertical={false} stroke="var(--border)" />
            <XAxis dataKey="m" tickLine={false} axisLine={false} tick={{ fill: "var(--faint)", fontSize: 11 }} />
            <YAxis allowDecimals={!whole} tickLine={false} axisLine={false} width={52} tick={{ fill: "var(--faint)", fontSize: 11 }} tickFormatter={axisFormat ?? format} />
            <Tooltip cursor={{ fill: "var(--surface-3)", opacity: 0.6 }} content={({ active, payload }) => {
              const row = payload?.[0]?.payload as ({ month: string } & Record<string, number | string>) | undefined;
              if (!active || !row) return null;
              return (
                <div className="rounded-lg border border-border bg-surface px-3 py-2 text-[12px] shadow-pop">
                  <p className="mb-1 font-semibold text-ink">{titleOf(row.month)}</p>
                  {series.map((s) => (
                    <p key={s.key} className="flex items-center gap-1.5 tabular text-muted">
                      <span className="size-2 rounded-[2px]" style={{ background: s.color }} />{s.label} <span className="font-medium text-fg">{format(Number(row[s.key]) || 0)}</span>
                    </p>
                  ))}
                  {extra.map((x) => <p key={x.key} className="tabular text-muted">{x.label} <span className="font-medium text-fg">{x.format(Number(row[x.key]) || 0)}</span></p>)}
                  {onMonth ? <p className="mt-1 text-[11px] text-faint">{clickHint}</p> : null}
                </div>
              );
            }} />
            {series.map((s) => (
              <Bar key={s.key} dataKey={s.key} fill={s.color} radius={[4, 4, 0, 0]} maxBarSize={18}
                fillOpacity={1} isAnimationActive={false}
                shape={picked ? (props: unknown) => {
                  const p = props as { x: number; y: number; width: number; height: number; payload: { month: string } };
                  return <rect x={p.x} y={p.y} width={p.width} height={Math.max(0, p.height)} rx={4} fill={s.color} opacity={p.payload.month === picked ? 1 : 0.35} />;
                } : undefined} />
            ))}
          </BarChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
}

export type Part = { key: string; label: string; value: number; color: string; note?: React.ReactNode };

/** A share bar and its legend: each row the part's colour, name and amount. Rows filter the table when `onPick` is given. */
export function Breakdown({ parts, format, onPick, picked, children }: {
  parts: Part[];
  format: (v: number) => string;
  onPick?: (key: string | null) => void;
  picked?: string | null;
  children?: React.ReactNode;
}) {
  return (
    <div className="grid gap-3 px-5 pb-5">
      <SegmentedBar parts={parts} height={10} />
      <div className="grid gap-0.5">
        {parts.map((a) => {
          const on = picked === a.key;
          const body = (
            <>
              <span className="size-2.5 shrink-0 rounded-[3px]" style={{ background: a.color }} />
              <span className="min-w-0 flex-1 text-muted">{a.label}{a.note ? <span className="ml-1.5 text-[12px] text-faint">{a.note}</span> : null}</span>
              <span className="font-semibold tabular text-ink">{format(a.value)}</span>
            </>
          );
          return onPick ? (
            <button key={a.key} type="button" aria-pressed={on} onClick={() => onPick(on ? null : a.key)}
              className={cn("-mx-2 flex items-center gap-3 rounded-lg px-2 py-1.5 text-left text-[13.5px] transition-colors hover:bg-surface-2",
                on && "bg-accent-soft ring-1 ring-accent/30")}>{body}</button>
          ) : <div key={a.key} className="flex items-center gap-3 py-1.5 text-[13.5px]">{body}</div>;
        })}
      </div>
      {children}
    </div>
  );
}

const CHIP = {
  accent: "bg-accent-soft text-accent-ink", good: "bg-good-soft text-good", violet: "bg-violet-soft text-violet",
  warn: "bg-warn-soft text-warn", bad: "bg-bad-soft text-bad",
} as const;

export type ActivityItem = {
  key: string;
  icon: React.ReactNode;
  tone: keyof typeof CHIP;
  title: React.ReactNode;
  at: string;
  /** Shown after the time ("Ama Owusu"). */
  by?: React.ReactNode;
  amount?: React.ReactNode;
  onClick?: () => void;
};

/** The latest things that happened on the account, newest first, each with a coloured chip for its kind; folded until opened. */
export function ActivityList({ title = "Recent activity", items, empty = "Nothing yet.", actions, limit = 20 }: {
  title?: React.ReactNode;
  items: ActivityItem[];
  empty?: React.ReactNode;
  actions?: React.ReactNode;
  limit?: number;
}) {
  const first = items[0];
  return (
    <HistoryFold className="self-start" title={title} actions={actions} count={Math.min(items.length, limit)} noun="entry"
      empty={typeof empty === "string" ? empty : undefined}
      latest={first ? { text: typeof first.title === "string" ? first.title : "", at: first.at } : null}>
      <ol className="-mx-2 -my-1 grid max-h-[360px] overflow-y-auto scrollbar-thin">
        {items.slice(0, limit).map((t) => {
          const inner = (
            <>
              <span className={cn("grid size-7 shrink-0 place-items-center rounded-lg [&_svg]:size-3.5", CHIP[t.tone])}>{t.icon}</span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-[13px] text-fg">{t.title}</span>
                <span className="block text-[11.5px] text-faint">{dateTime(t.at)}{t.by ? <> · {t.by}</> : null}</span>
              </span>
              {t.amount ? <span className="shrink-0 text-[13px] font-medium tabular">{t.amount}</span> : null}
            </>
          );
          return (
            <li key={t.key}>
              {t.onClick ? (
                <button type="button" onClick={t.onClick} className="flex w-full items-center gap-3 rounded-lg px-2 py-2 text-left hover:bg-surface-2">{inner}</button>
              ) : <div className="flex items-center gap-3 rounded-lg px-2 py-2">{inner}</div>}
            </li>
          );
        })}
      </ol>
    </HistoryFold>
  );
}

/** A small "Showing X · Clear" line above a table when a card, a month or a breakdown row filters it. */
export function FilterNote({ children, onClear }: { children: React.ReactNode; onClear: () => void }) {
  return (
    <div className="mx-5 mb-2 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
      <span className="min-w-0 flex-1">{children}</span>
      <button type="button" onClick={onClear} className="font-semibold hover:underline">Show all</button>
    </div>
  );
}
