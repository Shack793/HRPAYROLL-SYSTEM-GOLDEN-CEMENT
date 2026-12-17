"use client";

import { Button, cn, NativeSelect, relative, Skeleton, StatCard } from "@pms/ui";
import { ChevronRight, RefreshCw } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import type { ReactNode } from "react";
import { DashboardHero } from "@/components/dashboard-hero";
import { useCan } from "@/lib/me";

/**
 * The plant's dashboard hero: the shared DashboardHero (today's date, the page's name, its main actions, Ghana time).
 * {@code eyebrow}, {@code description} and {@code gate} are accepted for older callers; the date leads.
 */
export function OperationsHero({ title, children }: {
  title: string; eyebrow?: string; description?: string; children?: ReactNode; gate?: boolean;
}) {
  return <DashboardHero title={title}>{children}</DashboardHero>;
}

export function OperationsNav() {
  const can = useCan();
  const pathname = usePathname();
  const pages = [
    { href: "/operations/gate", title: "Gate", permission: "GATE_RECORD" },
    { href: "/operations/weighbridge", title: "Weighbridge", permission: "WEIGHBRIDGE_RECORD" },
    { href: "/operations/manual-entry", title: "Manual entry", permission: "WEIGHBRIDGE_RECORD" },
    { href: "/operations/loading", title: "Loading bay", permission: "FINISHED_GOODS_MANAGE" },
    { href: "/operations/register", title: "Daily register", permission: "WEIGHBRIDGE_RECORD" },
  ].filter(p => can(p.permission) || can("OPERATIONS_OVERSIGHT") || (p.href === "/operations/loading" && can("WEIGHBRIDGE_RECORD")));
  return <>
    <nav className="ops-nav" aria-label="Plant workflow">{pages.map((p, i) => <Link key={p.href} href={p.href} aria-current={pathname === p.href ? "page" : undefined}><span>{String(i + 1).padStart(2, "0")}</span>{p.title}<ChevronRight /></Link>)}</nav>
    <OperationsMenu pages={pages} pathname={pathname} />
  </>;
}

/** On a phone the stations fold into one menu, so the page's own work comes first. */
function OperationsMenu({ pages, pathname }: { pages: { href: string; title: string }[]; pathname: string }) {
  const router = useRouter();
  if (pages.length < 2) return null;
  return <NativeSelect className="ops-nav-menu" aria-label="Plant workflow" value={pages.some((p) => p.href === pathname) ? pathname : ""}
    onChange={(e) => e.target.value && router.push(e.target.value)}>
    {pages.some((p) => p.href === pathname) ? null : <option value="">Go to…</option>}
    {pages.map((p, i) => <option key={p.href} value={p.href}>{String(i + 1).padStart(2, "0")} · {p.title}</option>)}
  </NativeSelect>;
}

export function OperationsMetric({ label, value, tone = "default", onClick }: {
  label: string; value: ReactNode; detail?: string; tone?: "default" | "good" | "warn" | "bad"; onClick?: () => void;
}) {
  if (typeof value !== "number") return <Skeleton className="min-h-28 rounded-xl" aria-label={`${label} loading`} />;
  return <StatCard label={label} value={value} tone={tone === "default" ? undefined : tone} onClick={onClick} />;
}

export function OperationsError({ message, retry }: { message?: string; retry: () => void }) {
  return <div role="alert" className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-bad/30 bg-bad-soft p-4 text-sm text-bad">
    <span>{message ?? "This view could not be refreshed."}</span><Button size="sm" onClick={retry}><RefreshCw />Try again</Button>
  </div>;
}

export function RefreshStatus({ updatedAt, refreshing, onRefresh }: { updatedAt: number; refreshing: boolean; onRefresh: () => void }) {
  return <Button variant="ghost" size="sm" onClick={onRefresh} disabled={refreshing} aria-label="Refresh operations">
    <RefreshCw className={refreshing ? "animate-spin" : ""} /><span className="text-[12px]">{refreshing ? "Refreshing" : updatedAt ? `Updated ${relative(new Date(updatedAt).toISOString())}` : "Refresh"}</span>
  </Button>;
}
