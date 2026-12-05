"use client";

import { Badge, Card, cn, compactMoney, EmptyState, money, relative, Skeleton, toNumber } from "@pms/ui";
import { CalendarX2, CheckCheck, Clock3, Factory, MessageSquareText, Truck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { initials, tint } from "@/components/portal/team/model";
import { useApi } from "@/lib/api";
import { shortDay, truckCount } from "@/lib/sales";
import { type Approvals, limitText, ReviewActions, trim } from "./review";

/**
 * Every retailer order waiting for the owner, with what's in it, what it's worth, how it sits against the retailer's
 * monthly limit, and the two answers. Below: what was decided in the last 30 days.
 */
export function ApprovalsPanel({ id, person }: { id?: string; person?: string | null }) {
  const approvals = useApi<Approvals>("/api/v1/portal/retailers/approvals", undefined, { refetchInterval: 30_000 });
  if (approvals.error) return null;
  if (!approvals.data) return <Skeleton className="h-40 rounded-2xl" />;
  const pending = approvals.data.pending.filter((a) => !person || a.order.createdBy === person);
  const decided = approvals.data.decided.filter((o) => !person || o.createdBy === person);
  return (
    <Card id={id} className="scroll-mt-28 overflow-hidden">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-5 py-3.5">
        <div>
          <h2 className="flex items-center gap-2 text-[15px] font-semibold text-ink"><Clock3 className="size-4 text-warn" />Waiting for your approval</h2>
          <p className="text-[12.5px] text-muted">Golden Cement sees an order once you approve it. Decline with a reason and they can change it and send it again.</p>
        </div>
        {pending.length ? <Badge tone="warn">{pending.length} waiting</Badge> : <Badge tone="good">All caught up</Badge>}
      </div>
      {!pending.length ? (
        <EmptyState icon={<CheckCheck />} title="Nothing waiting" description="New retailer orders that need your approval show up here." className="py-8" />
      ) : (
        <ul className="divide-y divide-border">
          {pending.map((a) => {
            const o = a.order;
            const over = a.standing.percent != null && a.standing.percent >= 100;
            return (
              <li key={o.id} className="grid gap-3 px-5 py-4 md:grid-cols-[minmax(0,1fr)_auto] md:items-center">
                <div className="flex min-w-0 gap-3">
                  <span className={cn("grid size-10 shrink-0 place-items-center rounded-full text-[13px] font-semibold", tint(o.createdBy ?? o.id))}>{initials(o.createdName ?? "?")}</span>
                  <div className="min-w-0 flex-1">
                    <p className="flex flex-wrap items-baseline gap-x-2 text-[14px]">
                      <span className="font-semibold text-ink">{o.createdName}</span>
                      <Link href={`/portal/orders/${o.id}`} className="font-mono text-[12.5px] text-accent-ink hover:underline">{o.orderNo}</Link>
                      <span className="text-[12px] text-faint">sent {relative(o.reviewRequestedAt ?? o.updatedAt)}</span>
                    </p>
                    <p className="mt-0.5 text-[13px] text-fg">
                      {a.lines.map((l) => `${trim(l.quantity)} ${l.uom === "BAG" ? "bags" : "t"} ${l.description}`).join(" · ")}
                    </p>
                    <p className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12.5px] text-muted">
                      <span className="tabular">{trim(o.tonnes)} t · {truckCount(o.trucks)}</span>
                      <span className="inline-flex items-center gap-1">{o.collection === "DELIVERY" ? <Truck className="size-3.5" /> : <Factory className="size-3.5" />}
                        {o.collection === "DELIVERY" ? `Delivery to ${o.siteName ?? "their site"}` : "Pickup at Tsopoli"} · {shortDay(o.requestedDate)}</span>
                      <span className={cn("tabular", over && "font-semibold text-bad")}>{limitText(a.standing, (v) => compactMoney(v))}</span>
                    </p>
                    {a.datePassed ? (
                      <p className="mt-1.5 inline-flex items-center gap-1.5 rounded-md bg-bad-soft px-2 py-1 text-[12px] text-bad"><CalendarX2 className="size-3.5" />The day they chose has passed: decline it so they can pick a new one.</p>
                    ) : null}
                    {o.notes ? <p className="mt-1.5 flex items-start gap-1.5 text-[12.5px] text-muted"><MessageSquareText className="mt-0.5 size-3.5 shrink-0" />“{o.notes}”</p> : null}
                  </div>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3 md:justify-end">
                  <span className="text-right">
                    <span className="block text-[16px] font-semibold tabular text-ink">{money(o.total, { decimals: false })}</span>
                    <span className="block text-[11.5px] text-faint">on your account</span>
                  </span>
                  <ReviewActions order={o} datePassed={a.datePassed} />
                </div>
              </li>
            );
          })}
        </ul>
      )}
      {decided.length ? (
        <details className="group border-t border-border">
          <summary className="flex cursor-pointer list-none items-center justify-between px-5 py-3 text-[12.5px] font-semibold text-muted hover:text-fg">
            Decided in the last 30 days ({decided.length})<span className="text-faint transition-transform group-open:rotate-90">›</span>
          </summary>
          <ul className="divide-y divide-border border-t border-border">
            {decided.map((o) => (
              <li key={o.id}>
                <Link href={`/portal/orders/${o.id}`} className="flex flex-wrap items-center gap-x-3 gap-y-1 px-5 py-2.5 text-[13px] hover:bg-surface-2">
                  <span className="font-mono text-[12.5px] text-fg">{o.orderNo}</span>
                  <span className="text-muted">{o.createdName}</span>
                  <Badge tone={o.reviewStatus === "APPROVED" ? "good" : "bad"}>{o.reviewStatus === "APPROVED" ? "Approved" : "Declined"}</Badge>
                  {o.reviewStatus === "DECLINED" && o.reviewNote ? <span className="min-w-0 truncate text-[12px] text-faint">“{o.reviewNote}”</span> : null}
                  <span className="ml-auto tabular text-muted">{trim(o.tonnes)} t{toNumber(o.total) ? ` · ${compactMoney(o.total)}` : ""}</span>
                  <span className="w-24 text-right text-[12px] text-faint">{relative(o.reviewedAt)}</span>
                </Link>
              </li>
            ))}
          </ul>
        </details>
      ) : null}
    </Card>
  );
}
