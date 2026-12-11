"use client";

import { pctChange, Skeleton, StatCard as BaseStatCard, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import type * as React from "react";
import { canAccessPage } from "@/lib/access";
import { useApi } from "@/lib/api";
import { useMe } from "@/lib/me";
import { OPS, type WeighbridgeSummary } from "@/lib/operations";

/** A stat card that links only where the reader may go, as on the Command centre. */
function StatCard(props: React.ComponentProps<typeof BaseStatCard>) {
  const me = useMe();
  const permitted = !!props.href && canAccessPage(me, props.href);
  return <BaseStatCard {...props} href={permitted ? props.href : undefined} onNavigate={permitted ? props.onNavigate : undefined} />;
}

/** The hours of today so far, in Ghana time, for the sparklines. */
function hoursSoFar(s: WeighbridgeSummary) {
  const now = Number(new Date().toLocaleString("en-GB", { hour: "2-digit", hour12: false, timeZone: "Africa/Accra" }));
  const first = Math.min(6, s.hours.findIndex((h) => toNumber(h.tickets) > 0) === -1 ? 6 : s.hours.findIndex((h) => toNumber(h.tickets) > 0));
  return s.hours.filter((h) => h.hour >= first && h.hour <= now);
}

export function useWeighbridgeSummary() {
  return useApi<WeighbridgeSummary>(`${OPS}/weighbridge/summary`, undefined, { refetchInterval: 15_000 });
}

/**
 * Today at the weighbridge, live: tickets, cement out, material in, and the weighings logged by hand.
 * With `onPick` (the weighbridge page) the first three cards filter that page's weighings instead of opening another page.
 */
export function WeighbridgeStats({ summary, onPick, active }: {
  summary: WeighbridgeSummary | undefined;
  onPick?: (operation: "ALL" | "DISPATCH" | "RECEIPT") => void;
  active?: string;
}) {
  const router = useRouter();
  const go = (href: string) => router.push(href);
  if (!summary) {
    return <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-[168px] rounded-xl" />)}</div>;
  }
  const t = summary.today, y = summary.yesterday;
  const hours = hoursSoFar(summary);
  const labels = hours.map((h) => `${String(h.hour).padStart(2, "0")}:00`);
  const outT = toNumber(t.dispatched_kg) / 1000, inT = toNumber(t.received_kg) / 1000;
  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      <StatCard label="Weighings today" value={toNumber(t.tickets)}
        delta={pctChange(t.tickets, y.tickets)} deltaLabel="vs this time yesterday"
        trend={hours.map((h) => toNumber(h.tickets))} trendLabels={labels} trendFormat={(v) => `${v} weighing${v === 1 ? "" : "s"}`}
        {...(onPick ? { onClick: () => onPick("ALL"), active: active === "ALL" } : { href: "/operations/weighbridge", onNavigate: go })} />
      <StatCard label="Cement out" value={outT} decimals={1} suffix="t"
        delta={pctChange(t.dispatched_kg, y.dispatched_kg)} deltaLabel="vs this time yesterday"
        trend={hours.map((h) => toNumber(h.dispatched_kg) / 1000)} trendLabels={labels} trendFormat={(v) => `${v.toLocaleString("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 })} t`}
        {...(onPick ? { onClick: () => onPick("DISPATCH"), active: active === "DISPATCH" } : { href: "/operations/register", onNavigate: go })} />
      <StatCard label="Material in" value={inT} decimals={1} suffix="t"
        delta={pctChange(t.received_kg, y.received_kg)} deltaLabel="vs this time yesterday"
        trend={hours.map((h) => toNumber(h.received_kg) / 1000)} trendLabels={labels} trendFormat={(v) => `${v.toLocaleString("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 })} t`}
        {...(onPick ? { onClick: () => onPick("RECEIPT"), active: active === "RECEIPT" } : { href: "/operations/register", onNavigate: go })} />
      <StatCard label="Logged by hand today" value={toNumber(t.manual)} upIsGood={false}
        delta={pctChange(t.manual, y.manual)} deltaLabel="vs this time yesterday"
        trend={hours.map((h) => toNumber(h.manual))} trendLabels={labels} trendFormat={(v) => `${v} by hand`}
        href="/operations/manual-records" onNavigate={go} />
    </div>
  );
}
