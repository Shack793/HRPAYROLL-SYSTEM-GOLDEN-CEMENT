"use client";

import { compactMoney, money, Segmented, tonnes } from "@pms/ui";
import * as React from "react";
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";

type Day = { day: string; billed: string; collected: string; tonnes: string };

const dayLabel = (d: string) => new Date(`${d.slice(0, 10)}T12:00:00Z`).toLocaleDateString("en-GB", { day: "numeric", month: "short", timeZone: "UTC" });

/** Thirty days of billing against collections (one money axis), or tonnes dispatched (its own chart). */
export function DailyChart({ data }: { data: Day[] }) {
  const [view, setView] = React.useState<"money" | "tonnes">("money");
  const rows = data.map((d) => ({ day: dayLabel(d.day), billed: Number(d.billed), collected: Number(d.collected), tonnes: Number(d.tonnes) }));
  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-4 text-[12.5px] text-muted">
          {view === "money" ? (
            <>
              <Legend color="var(--chart-1)" label="Billed" />
              <Legend color="var(--chart-2)" label="Collected" />
            </>
          ) : (
            <Legend color="var(--chart-4)" label="Tonnes dispatched" />
          )}
        </div>
        <Segmented value={view} onChange={setView} options={[{ value: "money", label: "Money" }, { value: "tonnes", label: "Tonnes" }]} />
      </div>
      <div className="h-[240px] w-full">
        <ResponsiveContainer width="100%" height="100%">
          <BarChart data={rows} barGap={2} barCategoryGap="22%" margin={{ top: 8, right: 4, left: 4, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--border)" />
            <XAxis dataKey="day" tickLine={false} axisLine={false} interval="preserveStartEnd" minTickGap={24}
              tick={{ fill: "var(--faint)", fontSize: 11 }} />
            <YAxis tickLine={false} axisLine={false} width={56} tick={{ fill: "var(--faint)", fontSize: 11 }}
              tickFormatter={(v: number) => (view === "money" ? compactMoney(v, false) : `${Math.round(v).toLocaleString("en-GH")} t`)} />
            <Tooltip cursor={{ fill: "var(--surface-3)", opacity: 0.6 }} content={<ChartTip view={view} />} />
            {view === "money" ? (
              <>
                <Bar dataKey="billed" fill="var(--chart-1)" radius={[4, 4, 0, 0]} maxBarSize={14} animationDuration={900} />
                <Bar dataKey="collected" fill="var(--chart-2)" radius={[4, 4, 0, 0]} maxBarSize={14} animationDuration={900} />
              </>
            ) : (
              <Bar dataKey="tonnes" fill="var(--chart-4)" radius={[4, 4, 0, 0]} maxBarSize={20} animationDuration={900} />
            )}
          </BarChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
}

function Legend({ color, label }: { color: string; label: string }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <span className="size-2.5 rounded-[3px]" style={{ background: color }} />
      {label}
    </span>
  );
}

function ChartTip({ active, payload, label, view }: { active?: boolean; payload?: { dataKey: string; value: number; color: string }[]; label?: string; view: string }) {
  if (!active || !payload?.length) return null;
  return (
    <div className="rounded-lg border border-border bg-surface px-3 py-2 text-[12px] shadow-pop">
      <p className="mb-1 font-semibold text-ink">{label}</p>
      {payload.map((p) => (
        <p key={p.dataKey} className="flex items-center gap-2 tabular text-muted">
          <span className="size-2 rounded-[2px]" style={{ background: p.color }} />
          <span className="capitalize">{p.dataKey}</span>
          <span className="ml-auto pl-4 font-medium text-fg">{view === "money" ? money(p.value) : tonnes(p.value)}</span>
        </p>
      ))}
    </div>
  );
}
