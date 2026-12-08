"use client";

import { Button, compactMoney, Skeleton, toNumber, number } from "@pms/ui";
import { Store } from "lucide-react";
import Link from "next/link";
import { useApi } from "@/lib/api";
import type { StockOverview } from "@/lib/stock";
import { ApprovalsPanel } from "./approvals";

type Activity = { retailers: { active: number; total: number }; pending: number; to_hand_over: number; month: { orders: number; tonnes: string; value: string }; priced: boolean };

export function RetailerActivity() {
  const activity = useApi<Activity>("/api/v1/portal/retailers/activity", undefined, { refetchInterval: 30_000 });
  const stock = useApi<StockOverview>("/api/v1/portal/stock", undefined, { refetchInterval: 30_000 });
  if (activity.error) return null;
  if (!activity.data) return <Skeleton className="h-56 rounded-2xl" />;
  const a = activity.data;
  return <div className="grid gap-5">
    <section className="portal-panel">
      <div className="portal-section-head"><div><p className="portal-eyebrow">Your business</p><h2>Your store and retailers</h2><p>Retailers buy from your stock. Their orders stay with you.</p></div><Button asChild><Link href="/portal/stock"><Store />Stock</Link></Button></div>
      <dl className="grid grid-cols-2 gap-3 lg:grid-cols-4">{[
        ["Retailers", `${a.retailers.active} active`],
        ["Ordered this month", `${toNumber(a.month.tonnes).toLocaleString("en-GH")} t · ${number(a.month.orders)} orders`],
        ["Retailer sales value", compactMoney(a.month.value)],
        ["Store", stock.data ? `${toNumber(stock.data.totals.free).toLocaleString("en-GH")} t free · ${stock.data.totals.low} low` : "Loading stock…"],
      ].map(([label,value]) => <div key={label} className="rounded-xl border border-border p-3"><dt className="text-xs text-muted">{label}</dt><dd className="mt-1 text-sm font-semibold text-ink">{value}</dd></div>)}</dl>
      <div className="mt-4 flex flex-wrap gap-4 text-sm text-accent-ink"><Link href="/portal/retailer-orders">{a.pending} waiting · {a.to_hand_over} to hand over →</Link><Link href="/portal/team">Manage retailers →</Link><Link href="/portal/retailer-billing">Retailer accounts & payments →</Link></div>
    </section>
    <ApprovalsPanel />
  </div>;
}
