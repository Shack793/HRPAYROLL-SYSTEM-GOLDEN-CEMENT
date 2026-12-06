"use client";

import { Button, relative } from "@pms/ui";
import { ArrowUpRight, PackageCheck, Truck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { api, useAction } from "@/lib/api";
import { qty, type Arriving } from "@/lib/stock";

/**
 * Golden Cement trucks that have left the plant for this distributor. Confirming receipt puts the bags in the store,
 * where retailers can order them.
 */
export function ArrivingPanel({ items }: { items: Arriving[] }) {
  const [busy, setBusy] = React.useState<string | null>(null);
  const confirm = useAction((o: Arriving) => api(`/api/v1/portal/orders/${o.id}/received`, { method: "POST" }), {
    success: (_, o) => `${o.order_no} received: ${o.lines.map((l) => qty(l.quantity, l.uom)).join(" and ")} added to your stock`,
    invalidate: ["/api/v1/portal"],
    onSuccess: () => setBusy(null),
  });
  if (!items.length) return null;
  return (
    <section className="portal-panel stock-arriving" aria-label="On the way from Golden Cement">
      <div className="portal-section-head">
        <div>
          <p className="portal-eyebrow">From Golden Cement</p>
          <h2>On the way to you</h2>
          <p>Confirm each delivery when it arrives: its bags go into your stock.</p>
        </div>
      </div>
      <ul className="grid gap-3">
        {items.map((o) => {
          const all = o.gone >= o.trucks;
          return (
            <li key={o.id} className="stock-arrival">
              <span className="stock-arrival-truck" aria-hidden><Truck /></span>
              <div className="min-w-0 flex-1">
                <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[13.5px] font-semibold text-ink">
                  {o.lines.map((l) => `${qty(l.quantity, l.uom)} ${l.name ?? l.sku}`).join(" · ")}
                </p>
                <p className="text-[12px] text-muted">
                  <Link href={`/portal/orders/${o.id}`} className="font-mono text-fg hover:underline">{o.order_no}</Link>
                  {" · "}{all ? (o.trucks === 1 ? "The truck has left" : `All ${o.trucks} trucks have left`) : `${o.gone} of ${o.trucks} trucks have left`}
                  {o.dispatched_at ? ` · ${relative(o.dispatched_at)}` : ""}
                </p>
              </div>
              {o.status === "DISPATCHED" ? (
                <Button size="sm" variant="primary" loading={busy === o.id && confirm.isPending} onClick={() => { setBusy(o.id); confirm.mutate(o); }}>
                  <PackageCheck />Confirm receipt
                </Button>
              ) : (
                <Button size="sm" variant="ghost" asChild><Link href={`/portal/orders/${o.id}`}>Follow<ArrowUpRight /></Link></Button>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}
