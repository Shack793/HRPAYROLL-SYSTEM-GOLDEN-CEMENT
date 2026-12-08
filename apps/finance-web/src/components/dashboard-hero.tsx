import { ArrowRight } from "lucide-react";
import Link from "next/link";
import type { ReactNode } from "react";
import { CommandClock } from "@/components/command-clock";

/**
 * The hero at the top of a dashboard, the same everywhere (Command centre, weighbridge, sales, distributor portal):
 * today's date, the page's name, an optional line of context, the page's main actions and Ghana time.
 * Dashboards only: work pages (lists, forms, records) open with their plain page header.
 */
export function DashboardHero({ title, description, children }: { title: ReactNode; description?: ReactNode; children?: ReactNode }) {
  const today = new Date().toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "Africa/Accra" });
  return (
    <div className="overview-hero flex flex-wrap items-end justify-between gap-4">
      <div className="min-w-0">
        <p className="mb-1 text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{today}</p>
        <h1 className="text-[28px] font-semibold leading-tight">{title}</h1>
        {description ? <p className="mt-2 max-w-2xl text-[13.5px] text-muted">{description}</p> : null}
      </div>
      <div className="ml-auto flex flex-wrap items-center justify-end gap-4 max-sm:w-full max-sm:justify-start">
        {children ? <div className="flex flex-wrap gap-2">{children}</div> : null}
        <CommandClock />
      </div>
    </div>
  );
}

/** The hero's quieter action: a gold link with an arrow, beside the main button ("Daily register →"). */
export function HeroLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <Link href={href} className="inline-flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-3 text-[13px] font-semibold text-accent hover:bg-accent-soft">
      {children}<ArrowRight className="size-4" />
    </Link>
  );
}
