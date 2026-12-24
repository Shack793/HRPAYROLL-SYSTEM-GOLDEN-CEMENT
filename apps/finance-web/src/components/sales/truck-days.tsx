"use client";

import { cn, NativeSelect, Segmented } from "@pms/ui";
import { CalendarDays, Lock } from "lucide-react";
import * as React from "react";
import { type Day, type LoadDay, shortDay } from "@/lib/sales";

/** How many days after the first truck the last may come, unless the server says otherwise. */
export const DEFAULT_TRUCK_DAY_SPREAD = 7;

/** One truck that needs a day: which product load it is, what it carries, and whether it can still move. */
export type DaySlot = { key: string; sku: string; index: number; label: string; detail?: string; fixed?: string | null };

export const slotKey = (sku: string, index: number) => `${sku}:${index}`;

/** "YYYY-MM-DD" moved by whole days. */
export function addDays(day: string, n: number): string {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T12:00:00Z`) - Date.parse(`${from}T12:00:00Z`)) / 86_400_000);
}

/** "Mon 28 Dec", or "Mon 28 – Wed 30 Dec" when the trucks come over several days. */
export function daysRange(days: string[]): string {
  const sorted = [...new Set(days.filter(Boolean))].sort();
  if (!sorted.length) return "—";
  if (sorted.length === 1) return shortDay(sorted[0]);
  return `${shortDay(sorted[0])} – ${shortDay(sorted[sorted.length - 1])}`;
}

/** Why these days can't be used, in the server's words: a day in the past, or the trucks spread too far apart. */
export function dayProblem(days: string[], spread: number, from: string, changed: string[] = days): string | null {
  const set = days.filter(Boolean).sort();
  if (!set.length) return null;
  if (changed.some((d) => d && d < from)) return "Choose collection days from today on.";
  if (daysBetween(set[0], set[set.length - 1]) > spread) return `The trucks on one order come within ${spread} days of the first truck.`;
  return null;
}

/** The days an order's trucks come, keyed by slot, from what the API sent. */
export function dayMap(loadDays: LoadDay[] | undefined): Record<string, string> {
  return Object.fromEntries((loadDays ?? []).map((d) => [slotKey(d.sku, d.loadIndex), d.day]));
}

/** True when the trucks don't all come on one day. */
export function spreadOut(loadDays: LoadDay[] | undefined): boolean {
  return new Set((loadDays ?? []).map((d) => d.day)).size > 1;
}

/** Same day for all trucks, or a day for each. */
export function DayModeSwitch({ perTruck, onChange, className }: { perTruck: boolean; onChange: (perTruck: boolean) => void; className?: string }) {
  return (
    <Segmented className={className} value={perTruck ? "EACH" : "ONE"} onChange={(v) => onChange(v === "EACH")} options={[
      { value: "ONE", label: "Same day for all trucks" },
      { value: "EACH", label: "A day for each truck" },
    ]} />
  );
}

/**
 * A day for each truck. Days come from {@code options} (with how busy the plant is, when known); a truck already at the plant
 * keeps its day. Under the list: when the trucks come, and what's wrong with the days, if anything.
 */
export function TruckDayRows({ slots, values, onChange, options, spread, from, problem }: {
  slots: DaySlot[];
  values: Record<string, string>;
  onChange: (key: string, day: string) => void;
  options: { date: string; level?: Day["level"] }[];
  spread: number;
  from: string;
  problem?: string | null;
}) {
  const chosen = slots.map((s) => values[s.key]).filter(Boolean);
  return (
    <div className="grid gap-2.5">
      <ul className="grid gap-2" aria-label="Collection day for each truck">
        {slots.map((s) => {
          const value = values[s.key] ?? "";
          const inList = options.some((o) => o.date === value);
          return (
            <li key={s.key} className={cn("grid items-center gap-2 rounded-xl border bg-surface px-3.5 py-2.5 sm:grid-cols-[minmax(0,1fr)_220px]",
              s.fixed ? "border-border bg-surface-2" : "border-border")}>
              <div className="min-w-0">
                <p className="text-[13px] font-semibold text-ink">{s.label}</p>
                {s.detail ? <p className="truncate text-[12px] text-muted">{s.detail}</p> : null}
              </div>
              {s.fixed ? (
                <p className="flex items-center gap-1.5 text-[12.5px] text-muted"><Lock className="size-3.5 shrink-0" />{shortDay(value)} · {s.fixed}</p>
              ) : (
                <NativeSelect aria-label={`Collection day for ${s.label}`} value={value} onChange={(e) => onChange(s.key, e.target.value)}>
                  {value && !inList ? <option value={value}>{shortDay(value)}{value < from ? " (passed)" : ""}</option> : null}
                  {options.map((o) => (
                    <option key={o.date} value={o.date}>{shortDay(o.date)}{o.level && o.level !== "open" ? ` · ${o.level}` : ""}</option>
                  ))}
                </NativeSelect>
              )}
            </li>
          );
        })}
      </ul>
      {problem ? <p role="alert" className="text-[12.5px] text-bad">{problem}</p> : chosen.length ? (
        <p className="flex items-center gap-1.5 text-[12px] text-muted"><CalendarDays className="size-3.5 shrink-0" />
          {new Set(chosen).size > 1 ? `Trucks come ${daysRange(chosen)}.` : `All trucks come ${shortDay(chosen[0])}.`} Up to {spread} days apart.</p>
      ) : null}
    </div>
  );
}

/** The next {@code count} days from {@code from}, for a day list. */
export function nextDays(from: string, count: number): { date: string }[] {
  return Array.from({ length: count }, (_, i) => ({ date: addDays(from, i) }));
}
