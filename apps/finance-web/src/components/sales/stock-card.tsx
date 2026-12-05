"use client";

import { Button, Card, CardHeader, cn, Skeleton, toNumber } from "@pms/ui";
import { ChevronDown, ChevronRight } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { useApi } from "@/lib/api";
import { qty, shortDay, STATUS_META, STOCK_LEVEL, type OrderStatus, type StockHold, type StockPosition } from "@/lib/sales";

/**
 * Finished cement for the sales team: in the store, held by approved orders, free to promise. With {@code holds},
 * a product opens to the approved orders holding its stock (sales managers and executives).
 */
export function CementStockCard({ holds = false, className }: { holds?: boolean; className?: string }) {
  const stock = useApi<StockPosition[]>("/api/v1/sales/stock");
  const [open, setOpen] = React.useState<string | null>(null);
  return (
    <Card className={className}>
      <CardHeader title="Cement stock" description="In the store, held by approved orders, and free to promise" />
      {!stock.data ? (
        <div className="grid gap-2 px-5 pb-5"><Skeleton className="h-10" /><Skeleton className="h-10" /></div>
      ) : stock.data.length === 0 ? (
        <p className="px-5 pb-5 text-[13px] text-muted">The store isn&apos;t counting finished cement yet: once production output or an opening count is recorded, stock shows here.</p>
      ) : (
        <ul className="grid gap-2 px-5 pb-5">
          {stock.data.map((s) => {
            const level = STOCK_LEVEL[s.level];
            const heldShare = toNumber(s.onHand) > 0 ? Math.min(100, (toNumber(s.held) / toNumber(s.onHand)) * 100) : toNumber(s.held) > 0 ? 100 : 0;
            const expanded = open === s.sku;
            return (
              <li key={s.sku} className="grid gap-2 rounded-lg border border-border p-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="flex min-w-0 items-center gap-1.5">
                    {holds ? (
                      <Button size="icon-sm" variant="ghost" aria-label={expanded ? `Hide orders holding ${s.name}` : `Show orders holding ${s.name}`}
                        aria-expanded={expanded} onClick={() => setOpen(expanded ? null : s.sku)}>{expanded ? <ChevronDown /> : <ChevronRight />}</Button>
                    ) : null}
                    <span className="truncate text-[13.5px] font-medium text-ink">{s.name}</span>
                  </span>
                  <span className={cn("rounded-full border px-2 py-0.5 text-[11.5px] font-medium", level.tone)}>{level.label}</span>
                </div>
                <div className="h-1.5 overflow-hidden rounded-full bg-surface-3" aria-hidden>
                  <div className={cn("h-full rounded-full", s.level === "OUT" ? "bg-bad" : s.level === "LIMITED" ? "bg-warn" : "bg-good")} style={{ width: `${heldShare}%` }} />
                </div>
                <dl className="grid grid-cols-3 gap-2 text-[12.5px]">
                  <div><dt className="text-faint">In the store</dt><dd className="tabular font-medium text-fg">{qty(s.onHand, s.uom)}</dd></div>
                  <div><dt className="text-faint">Held by orders</dt><dd className="tabular font-medium text-fg">{qty(s.held, s.uom)}</dd></div>
                  <div><dt className="text-faint">Free</dt><dd className={cn("tabular font-semibold", toNumber(s.free) <= 0 ? "text-bad" : "text-ink")}>
                    {toNumber(s.free) < 0 ? `${qty(-toNumber(s.free), s.uom)} oversold` : qty(s.free, s.uom)}
                    {s.uom === "BAG" ? <span className="ml-1 font-normal text-faint">({qty(s.freeTonnes, "TONNE")})</span> : null}
                  </dd></div>
                </dl>
                {expanded ? <Holds sku={s.sku} /> : null}
              </li>
            );
          })}
        </ul>
      )}
    </Card>
  );
}

function Holds({ sku }: { sku: string }) {
  const holds = useApi<StockHold[]>(`/api/v1/sales/stock/${encodeURIComponent(sku)}/holds`);
  if (!holds.data) return <Skeleton className="h-8" />;
  if (holds.data.length === 0) return <p className="text-[12.5px] text-muted">No approved order holds this product.</p>;
  return (
    <ul className="grid gap-1 border-t border-border pt-2 text-[12.5px]">
      {holds.data.map((h) => (
        <li key={h.orderId} className="flex flex-wrap items-baseline justify-between gap-2">
          <Link href={`/sales/orders/${h.orderId}`} className="font-medium text-accent hover:underline">{h.orderNo}</Link>
          <span className="min-w-0 flex-1 truncate text-muted">{h.customerName} · {STATUS_META[h.status as OrderStatus]?.label ?? h.status}{h.scheduledDate ? ` · ${shortDay(h.scheduledDate)}` : ""}</span>
          <span className="tabular text-fg">{qty(h.tonnes, "TONNE")}</span>
        </li>
      ))}
    </ul>
  );
}
