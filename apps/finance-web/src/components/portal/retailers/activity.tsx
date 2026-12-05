"use client";

import { Badge, Button, compactMoney, money, relative, Skeleton, toNumber } from "@pms/ui";
import { ArrowRight, Clock3, Store, UserPlus } from "lucide-react";
import Link from "next/link";
import { useApi } from "@/lib/api";
import { type OrderView, shortDay, truckCount } from "@/lib/sales";
import { initials, tint } from "@/components/portal/team/model";
import { type Approvals, limitText, ReviewActions, trim } from "./review";

type Activity = {
  retailers: { active: number; total: number };
  pending: number;
  month: { orders: number; tonnes: string; value: string };
  top: { user_id: string; name: string; orders: number; tonnes: string; value: string }[];
  recent: OrderView[];
  showPrices: boolean;
};

/** The distributor's home: their retailers' orders waiting for approval, and what they ordered this month. */
export function RetailerActivity() {
  const activity = useApi<Activity>("/api/v1/portal/retailers/activity", undefined, { refetchInterval: 30_000 });
  const approvals = useApi<Approvals>("/api/v1/portal/retailers/approvals", undefined, { refetchInterval: 30_000 });
  if (activity.error) return null;
  if (!activity.data) return <Skeleton className="h-64 rounded-2xl" />;
  const a = activity.data;
  const pending = approvals.data?.pending ?? [];
  if (!a.retailers.total) {
    return (
      <section className="portal-panel flex flex-wrap items-center gap-4" aria-label="Your retailers">
        <span className="grid size-11 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent"><Store className="size-5" /></span>
        <div className="min-w-0 flex-1">
          <p className="text-[15px] font-semibold text-ink">Let your retailers order through you</p>
          <p className="text-[13px] text-muted">Add the shops you supply. Their orders come to you to approve before Golden Cement sees them, and they never see your account.</p>
        </div>
        <Button variant="primary" asChild><Link href="/portal/team?add=1"><UserPlus />Add a retailer</Link></Button>
      </section>
    );
  }
  const most = Math.max(1, ...a.top.map((t) => toNumber(t.tonnes)));
  return (
    <section className="portal-panel" aria-label="Your retailers">
      <div className="portal-section-head">
        <div><p className="portal-eyebrow">Your retailers</p><h2>{pending.length ? `${pending.length} order${pending.length === 1 ? "" : "s"} waiting for you` : "What your retailers ordered this month"}</h2></div>
        <Link href="/portal/team" className="text-xs text-accent-ink">Manage retailers →</Link>
      </div>

      {pending.length ? (
        <ul className="mb-5 grid gap-2.5">
          {pending.slice(0, 3).map((p) => (
            <li key={p.order.id} className="flex flex-wrap items-center gap-3 rounded-xl border border-warn/30 bg-warn-soft/60 p-3">
              <span className={`grid size-9 shrink-0 place-items-center rounded-full text-[12px] font-semibold ${tint(p.order.createdBy)}`}>{initials(p.order.createdName)}</span>
              <Link href={`/portal/orders/${p.order.id}`} className="min-w-0 flex-1">
                <p className="truncate text-[13.5px] font-semibold text-ink">{p.order.createdName} <span className="font-mono text-[12px] font-normal text-muted">· {p.order.orderNo}</span></p>
                <p className="truncate text-[12.5px] text-muted">
                  {p.lines.map((l) => `${trim(l.quantity)} ${l.uom === "BAG" ? "bags" : "t"}`).join(", ")} · {trim(p.order.tonnes)} t · {truckCount(p.order.trucks)} · {p.order.collection === "DELIVERY" ? "delivery" : "pickup"} {shortDay(p.order.requestedDate)}
                </p>
                <p className="flex items-center gap-1 text-[11.5px] text-faint"><Clock3 className="size-3" />Sent {relative(p.order.reviewRequestedAt ?? p.order.updatedAt)} · {limitText(p.standing, (v) => compactMoney(v))}</p>
              </Link>
              <span className="hidden text-right text-[14px] font-semibold tabular text-ink sm:block">{money(p.order.total, { decimals: false })}</span>
              <ReviewActions order={p.order} datePassed={p.datePassed} />
            </li>
          ))}
          {pending.length > 3 ? <li><Link href="/portal/team?show=approvals" className="text-[12.5px] font-semibold text-accent-ink">All {pending.length} waiting →</Link></li> : null}
        </ul>
      ) : null}

      <dl className="mb-5 grid grid-cols-2 gap-2 sm:grid-cols-4">
        {[
          { k: "Retailers", v: `${a.retailers.active}`, s: a.retailers.total > a.retailers.active ? `${a.retailers.total - a.retailers.active} suspended` : "all active" },
          { k: "Orders this month", v: `${a.month.orders}`, s: a.pending ? `${a.pending} waiting for you` : "none waiting" },
          { k: "Tonnes this month", v: `${trim(a.month.tonnes)} t`, s: "sent or approved" },
          { k: "Value this month", v: compactMoney(a.month.value), s: a.showPrices ? "they see prices" : "prices hidden from them" },
        ].map((m) => (
          <div key={m.k} className="min-w-0 rounded-xl border border-border bg-surface p-3">
            <dt className="truncate text-[11.5px] text-muted">{m.k}</dt>
            <dd className="mt-0.5 truncate text-[18px] font-semibold tabular text-ink">{m.v}</dd>
            <dd className="truncate text-[11.5px] text-faint">{m.s}</dd>
          </div>
        ))}
      </dl>

      {a.top.length ? (
        <>
          <p className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Most this month</p>
          <ol className="grid gap-2">
            {a.top.map((t) => (
              <li key={t.user_id}>
                <Link href={`/portal/team?person=${t.user_id}`} className="group grid grid-cols-[28px_minmax(0,1fr)_auto] items-center gap-3 rounded-lg px-1 py-1 hover:bg-surface-2">
                  <span className={`grid size-7 place-items-center rounded-full text-[11px] font-semibold ${tint(t.user_id)}`}>{initials(t.name)}</span>
                  <span className="min-w-0">
                    <span className="flex justify-between gap-2 text-[13px]"><span className="truncate font-medium text-fg">{t.name}</span><span className="shrink-0 tabular text-muted">{trim(t.tonnes)} t · {t.orders} order{t.orders === 1 ? "" : "s"}</span></span>
                    <span className="mt-1 block h-1.5 overflow-hidden rounded-full bg-surface-3"><span className="block h-full rounded-full bg-accent" style={{ width: `${Math.max(4, (toNumber(t.tonnes) / most) * 100)}%` }} /></span>
                  </span>
                  <ArrowRight className="size-3.5 text-faint opacity-0 transition group-hover:opacity-100" />
                </Link>
              </li>
            ))}
          </ol>
        </>
      ) : (
        <p className="rounded-xl border border-dashed border-border px-3 py-4 text-center text-[12.5px] text-muted">
          No retailer orders yet this month. <Badge tone="neutral" dot={false}>{a.retailers.active} ready to order</Badge>
        </p>
      )}
    </section>
  );
}
