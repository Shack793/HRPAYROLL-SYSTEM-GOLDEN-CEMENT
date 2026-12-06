"use client";

import { Skeleton } from "@pms/ui";
import { Hourglass, Truck } from "lucide-react";
import Link from "next/link";
import { OrderCard } from "@/components/portal/retailers/orders";
import { useApi } from "@/lib/api";
import type { Board } from "@/lib/stock";

/**
 * Retailers' orders waiting for the owner, and those approved and still to hand over, each with what the store has.
 * They come out of the distributor's stock; Golden Cement never sees them.
 */
export function ApprovalsPanel({ id }: { id?: string }) {
  const board = useApi<Board>("/api/v1/portal/retailer-orders/board", undefined, { refetchInterval: 15_000 });
  if (board.error) return null;
  if (!board.data) return <Skeleton className="h-56 rounded-2xl" />;
  const { waiting, approved } = board.data;
  if (!waiting.length && !approved.length) return null;
  return (
    <section id={id} className="portal-panel scroll-mt-24" aria-label="Retailer orders to deal with">
      <div className="portal-section-head">
        <div>
          <p className="portal-eyebrow">From your stock</p>
          <h2>{waiting.length ? `${waiting.length} order${waiting.length === 1 ? "" : "s"} waiting for you` : `${approved.length} to hand over`}</h2>
          <p>Approve to promise the bags; hand over when they're collected or delivered.</p>
        </div>
        <Link href="/portal/retailer-orders" className="text-xs text-accent-ink">The board →</Link>
      </div>
      {waiting.length ? (
        <>
          <p className="mb-2 flex items-center gap-1.5 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted"><Hourglass className="size-3.5 text-warn" />Waiting for you</p>
          <div className="portal-truck-grid mb-5">{waiting.slice(0, 6).map((o, i) => <OrderCard key={o.id} o={o} owner i={i} />)}</div>
        </>
      ) : null}
      {approved.length ? (
        <>
          <p className="mb-2 flex items-center gap-1.5 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted"><Truck className="size-3.5 text-accent-ink" />To hand over</p>
          <div className="portal-truck-grid">{approved.slice(0, 6).map((o, i) => <OrderCard key={o.id} o={o} owner i={i} />)}</div>
        </>
      ) : null}
    </section>
  );
}
