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
  const home = useApi<{ position: Position | null; access: string; retailer?: boolean; needsApproval?: boolean; distributor?: string; pricesVisible?: boolean }>("/api/v1/portal/home");
  const editing = useApi<OrderDetail>(edit ? `/api/v1/portal/orders/${edit}` : null);
  const copying = useApi<OrderDetail>(from ? `/api/v1/portal/orders/${from}` : null);
  const me = useMe();
  const waiting = !home.data || (edit && !editing.data) || (from && !copying.data);
  if (home.data && !["OWNER", "BUYER"].includes(home.data.access)) return <EmptyState title="Ordering is managed by your buying team" />;
  const retailer = home.data?.retailer
    ? { needsApproval: home.data.needsApproval !== false, distributor: home.data.distributor ?? "your distributor", pricesVisible: !!home.data.pricesVisible }
    : null;
  return (
    <>
      <PageHeader eyebrow={retailer ? `Order through ${retailer.distributor}` : "Order"} title={edit ? `Change ${editing.data?.order.orderNo ?? "order"}` : from ? "Order again" : "Place an order"} />
      {waiting ? <div className="grid gap-4 lg:grid-cols-[1fr_360px]"><Skeleton className="h-[520px]" /><Skeleton className="h-80" /></div> : (
        <OrderForm key={edit ?? from ?? "new"} mode="portal" customerId={me.customerId ?? null} edit={editing.data ?? null} from={copying.data ?? null}
          accountType={home.data?.position?.accountType ?? null} position={home.data?.position ?? null} retailer={retailer} />
      )}
    </>
  );
}
