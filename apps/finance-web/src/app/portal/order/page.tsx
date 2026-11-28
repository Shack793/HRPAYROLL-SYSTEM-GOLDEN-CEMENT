"use client";

import { EmptyState, PageHeader, Skeleton } from "@pms/ui";
import { useSearchParams } from "next/navigation";
import { OrderForm } from "@/components/sales/order-form";
import { useApi } from "@/lib/api";
import { useMe } from "@/lib/me";
import type { OrderDetail, Position } from "@/lib/sales";

/** Place an order (or change one, or order the same again). */
export default function PortalOrder() {
  const params = useSearchParams();
  const edit = params.get("edit");
  const from = params.get("from");
  const home = useApi<{ position: Position; access: string }>("/api/v1/portal/home");
  const editing = useApi<OrderDetail>(edit ? `/api/v1/portal/orders/${edit}` : null);
  const copying = useApi<OrderDetail>(from ? `/api/v1/portal/orders/${from}` : null);
  const me = useMe();
  const waiting = !home.data || (edit && !editing.data) || (from && !copying.data);
  if (home.data && !["OWNER", "BUYER"].includes(home.data.access)) return <EmptyState title="Ordering is managed by your buying team" />;
  return (
    <>
      <PageHeader eyebrow="Order" title={edit ? `Change ${editing.data?.order.orderNo ?? "order"}` : from ? "Order again" : "Place an order"}
        description={edit ? "Change what you need; the order goes back to our sales manager." : "Choose by the truckload, pick your day, and send it for approval."} />
      {waiting ? <div className="grid gap-4 lg:grid-cols-[1fr_360px]"><Skeleton className="h-[520px]" /><Skeleton className="h-80" /></div> : (
        <OrderForm key={edit ?? from ?? "new"} mode="portal" customerId={me.customerId ?? null} edit={editing.data ?? null} from={copying.data ?? null}
          accountType={home.data?.position.accountType ?? null} position={home.data?.position ?? null} />
      )}
    </>
  );
}
