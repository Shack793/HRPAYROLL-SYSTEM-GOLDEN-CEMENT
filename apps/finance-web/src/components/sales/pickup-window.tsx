"use client";

import { cn, dateTime } from "@pms/ui";
import { Ban, Hourglass, Timer, Truck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import type { OrderView, SlipView } from "@/lib/sales";

const HOUR = 3_600_000;

/** "Tema Depot Distributors'" and "Ho Traders'", but "Kofi Mensah's". */
export const whose = (name: string) => name.endsWith("s") ? `${name}'` : `${name}'s`;

/** "1 day 6 h", "5 h 20 min", "12 min": what is left of the window. */
export function timeLeft(ms: number): string {
  const min = Math.max(1, Math.ceil(ms / 60_000));
  const d = Math.floor(min / 1440), h = Math.floor((min % 1440) / 60), m = min % 60;
  if (d) return `${d} day${d === 1 ? "" : "s"}${h ? ` ${h} h` : ""}`;
  if (h) return `${h} h${m ? ` ${m} min` : ""}`;
  return `${m} min`;
}

type State = "open" | "due" | "cancelled" | "part";

/** Where the order is against its 48-hour collection window; null once it no longer matters (collected in time, cancelled by hand). */
export function pickupState(o: Pick<OrderView, "status" | "pickupDeadline" | "pickupExpiredAt">, now: number): State | null {
  if (!o.pickupDeadline) return null;
  if (o.pickupExpiredAt) return o.status === "CANCELLED" ? "cancelled" : "part";
  if (["CANCELLED", "REJECTED", "DISPATCHED", "DELIVERED", "CLOSED"].includes(o.status)) return null;
  return now >= Date.parse(o.pickupDeadline) ? "due" : "open";
}

/**
 * The 48-hour collection window of a paid order: the time left while it runs, then what happened when it ran out, the order
 * cancelled (nothing collected) or the rest of it (some trucks collected). Its money goes back to the distributor's wallet.
 */
export function PickupWindow({ order: o, slips, portal, retailer }: {
  order: OrderView; slips: SlipView[]; portal: boolean; retailer: boolean;
}) {
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(t);
  }, []);
  const state = pickupState(o, now);
  if (!state || !o.pickupDeadline) return null;

  const due = Date.parse(o.pickupDeadline);
  const start = o.fullyPaidAt ? Date.parse(o.fullyPaidAt) : due - 48 * HOUR;
  // The distributor is told what to do; staff (the sales manager, officers) are told what the distributor has to do.
  const staff = !portal;
  const wallet = portal && !retailer ? "your wallet" : portal ? "your distributor's wallet" : `${whose(o.customerName)} wallet`;
  const walletLink = portal && !retailer ? <> <Link href="/portal/wallet" className="font-semibold text-accent-ink underline underline-offset-2 hover:no-underline">Open wallet</Link></> : null;
  const trucks = slips.filter((s) => s.status !== "CANCELLED");
  const gone = trucks.filter((s) => s.status === "DISPATCHED").length;
  const used = Math.min(1, Math.max(0, (now - start) / Math.max(1, due - start)));
  const urgent = state === "open" && due - now <= 12 * HOUR;

  const view = {
    open: {
      icon: <Timer />, tone: urgent ? "warn" : "accent",
      title: staff ? `To be collected by ${dateTime(o.pickupDeadline)}` : `Collect by ${dateTime(o.pickupDeadline)}`,
      chip: `${timeLeft(due - now)} left`,
      body: staff
        ? <>{o.customerName} has until then. Anything not collected is cancelled, and its money goes back to their wallet.</>
        : <>Anything not collected by then is cancelled, and its money goes back to {wallet}.{walletLink}</>,
    },
    due: {
      icon: <Hourglass />, tone: "warn",
      title: "Collection time is up",
      chip: `Ended ${dateTime(o.pickupDeadline)}`,
      body: <>Trucks already at the plant still load. The rest is being cancelled, and its money goes back to {wallet}.</>,
    },
    cancelled: {
      icon: <Ban />, tone: "bad",
      title: "Order cancelled: not collected in time",
      chip: dateTime(o.pickupExpiredAt),
      body: staff
        ? <>{o.customerName} collected nothing by {dateTime(o.pickupDeadline)}, so the order was cancelled. Its money is back in their wallet.</>
        : <>Nothing was collected by {dateTime(o.pickupDeadline)}, so the order was cancelled. Its money is back in {wallet} for another order.{walletLink}</>,
    },
    part: {
      icon: <Truck />, tone: "neutral",
      title: "Collection time ran out",
      chip: dateTime(o.pickupExpiredAt),
      body: <>{gone ? `${gone} ${gone === 1 ? "truck was" : "trucks were"} collected by ${dateTime(o.pickupDeadline)}. ` : ""}The rest of the order was cancelled, and its money is back in {wallet}.{walletLink}</>,
    },
  }[state];

  return (
    <section aria-label="Collection deadline" className={cn("rounded-2xl border p-4 sm:p-5",
      view.tone === "bad" ? "border-bad/30 bg-bad-soft/70" : view.tone === "warn" ? "border-warn/35 bg-warn-soft/70" : view.tone === "accent" ? "border-accent/25 bg-accent-soft/50" : "border-border bg-surface-2")}>
      <div className="flex items-start gap-3.5">
        <span className={cn("grid size-10 shrink-0 place-items-center rounded-xl [&_svg]:size-5",
          view.tone === "bad" ? "bg-bad/12 text-bad" : view.tone === "warn" ? "bg-warn/15 text-warn" : view.tone === "accent" ? "bg-accent/12 text-accent-ink" : "bg-surface-3 text-muted")}>{view.icon}</span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1.5">
            <p className="text-[15px] font-semibold text-ink">{view.title}</p>
            <span className={cn("rounded-full px-2.5 py-0.5 text-[12px] font-semibold tabular",
              view.tone === "bad" ? "bg-bad/12 text-bad" : view.tone === "warn" ? "bg-warn/15 text-warn" : view.tone === "accent" ? "bg-accent/12 text-accent-ink" : "bg-surface-3 text-muted")}>{view.chip}</span>
          </div>
          <p className="mt-1 text-[13px] leading-relaxed text-fg/80">{view.body}</p>
          {state === "open" ? (
            <div className="mt-3 grid gap-1.5">
              <div className="h-1.5 overflow-hidden rounded-full bg-surface-3" role="progressbar" aria-label="Collection time used"
                aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(used * 100)}>
                <span className={cn("block h-full rounded-full transition-[width] duration-700", urgent ? "bg-warn" : "bg-accent")} style={{ width: `${used * 100}%` }} />
              </div>
              {trucks.length > 1 ? <p className="text-[12px] text-muted">{gone} of {trucks.length} trucks collected</p> : null}
            </div>
          ) : null}
        </div>
      </div>
    </section>
  );
}
