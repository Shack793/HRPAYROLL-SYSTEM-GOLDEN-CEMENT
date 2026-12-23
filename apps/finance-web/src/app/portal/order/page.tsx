"use client";

import { EmptyState, PageHeader, Skeleton } from "@pms/ui";
import { useSearchParams } from "next/navigation";
import * as React from "react";
import { RetailerShop } from "@/components/portal/shop/shop";
import { OrderForm } from "@/components/sales/order-form";
import { useApi } from "@/lib/api";
import { useMe, useRetailer } from "@/lib/me";
import type { OrderDetail, Position } from "@/lib/sales";

/**
 * Place an order. A retailer orders from their distributor's stock (the shop); the distributor orders from Golden
 * Cement (or changes an order, or orders the same again, or reorders from the stock page with ?sku=&trucks=).
 */
export default function PortalOrder() {
  const retailer = useRetailer();
  return retailer ? <RetailerShop /> : <GoldenCementOrder />;
}

function GoldenCementOrder() {
  const params = useSearchParams();
  const edit = params.get("edit");
  const from = params.get("from");
  const sku = params.get("sku");
  // ?sku=&qty= (bags or tonnes) from the stock page; older links say ?trucks=.
  const qty = Number(params.get("qty"));
  const trucks = Number(params.get("trucks"));
  const start = React.useMemo(() => {
    if (!sku) return null;
    if (Number.isFinite(qty) && qty > 0) return { [sku]: { quantity: Math.min(qty, 200000) } };
    return { [sku]: { trucks: Number.isFinite(trucks) && trucks > 0 ? Math.min(trucks, 20) : 1 } };
  }, [sku, qty, trucks]);
  const home = useApi<{ position: Position | null; access: string }>("/api/v1/portal/home");
  const editing = useApi<OrderDetail>(edit ? `/api/v1/portal/orders/${edit}` : null);
  const copying = useApi<OrderDetail>(from ? `/api/v1/portal/orders/${from}` : null);
  const me = useMe();
  const waiting = !home.data || (edit && !editing.data) || (from && !copying.data);
  if (home.data && !["OWNER", "BUYER"].includes(home.data.access)) return <EmptyState title="Ordering is managed by your buying team" />;
  return (
    <>
      <PageHeader eyebrow={sku ? "Restock" : "Order"} title={edit ? `Change ${editing.data?.order.orderNo ?? "order"}` : from ? "Order again" : "Place an order"} />
      {waiting ? <div className="grid gap-4 lg:grid-cols-[1fr_360px]"><Skeleton className="h-[520px]" /><Skeleton className="h-80" /></div> : (
        <OrderForm key={edit ?? from ?? sku ?? "new"} mode="portal" customerId={me.customerId ?? null} edit={editing.data ?? null} from={copying.data ?? null} start={start}
          accountType={home.data?.position?.accountType ?? null} position={home.data?.position ?? null} />
      )}
    </>
  );
}
