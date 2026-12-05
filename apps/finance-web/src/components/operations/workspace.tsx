"use client";

import { Button, cn, relative, Skeleton, StatCard } from "@pms/ui";
import { Check, ChevronRight, RefreshCw, type LucideIcon } from "lucide-react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { CommandClock } from "@/components/command-clock";
import { useCan } from "@/lib/me";

/**
 * The page hero, as on the Command centre: today's date, the page's name, its main actions and Ghana time.
 * {@code eyebrow}, {@code description} and {@code gate} are accepted for older callers; the date leads.
 */
export function OperationsHero({ title, children }: {
  title: string; eyebrow?: string; description?: string; children?: ReactNode; gate?: boolean;
}) {
  const today = new Date().toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "Africa/Accra" });
  return <div className="overview-hero flex flex-wrap items-end justify-between gap-4">
    <div>
      <p className="mb-1 text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{today}</p>
      <h1 className="text-[28px] font-semibold leading-tight">{title}</h1>
    </div>
    <div className="ml-auto flex flex-wrap items-center justify-end gap-4 max-sm:w-full max-sm:justify-start">
      {children ? <div className="flex flex-wrap gap-2">{children}</div> : null}
      <CommandClock />
    </div>
  </div>;
}

export function OperationsNav() {
  const can = useCan();
  const pathname = usePathname();
  const pages = [
    { href: "/plant/gate", title: "Gate", permission: "GATE_RECORD" },
    { href: "/plant/weighbridge", title: "Weighbridge", permission: "WEIGHBRIDGE_RECORD" },
    { href: "/plant/manual-entry", title: "Manual entry", permission: "WEIGHBRIDGE_RECORD" },
    { href: "/plant/loading", title: "Loading bay", permission: "FINISHED_GOODS_MANAGE" },
    { href: "/plant/register", title: "Daily register", permission: "WEIGHBRIDGE_RECORD" },
  ].filter(p => can(p.permission) || can("OPERATIONS_OVERSIGHT") || (p.href === "/plant/loading" && can("WEIGHBRIDGE_RECORD")));
  return <nav className="ops-nav" aria-label="Plant workflow">{pages.map((p, i) => <Link key={p.href} href={p.href} aria-current={pathname === p.href ? "page" : undefined}><span>{String(i + 1).padStart(2, "0")}</span>{p.title}<ChevronRight /></Link>)}</nav>;
}

export function OperationsMetric({ label, value, icon: Icon, tone = "default", onClick }: {
  label: string; value: ReactNode; detail?: string; icon: LucideIcon; tone?: "default" | "good" | "warn" | "bad"; onClick?: () => void;
}) {
  if (typeof value !== "number") return <Skeleton className="min-h-32 rounded-[18px]" aria-label={`${label} loading`} />;
  return <StatCard label={label} value={value} icon={<Icon />} className={`ops-stat-${tone}`}
    href={onClick ? "#vehicle-control" : undefined} onNavigate={onClick ? () => onClick() : undefined} />;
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

export function TruckJourney({ stage, held = false }: { stage: number; held?: boolean }) {
  return <ol className={cn("ops-journey", held && "ops-journey-held")} aria-label="Truck journey">
    {["Admitted", "Weighed in", "Loaded", "Weighed out", "Gate exit"].map((s, i) => <li key={s} data-complete={i < stage} data-current={i === stage}>
      <span>{i < stage ? <Check /> : i + 1}</span><p>{s}</p>
    </li>)}
  </ol>;
}
