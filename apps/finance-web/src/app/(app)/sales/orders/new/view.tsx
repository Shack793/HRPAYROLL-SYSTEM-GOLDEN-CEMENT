"use client";

import { PageHeader, Skeleton } from "@pms/ui";
import { useRouter, useSearchParams } from "next/navigation";
import { OrderForm } from "@/components/sales/order-form";
import { useApi } from "@/lib/api";
import type { OrderDetail, Position } from "@/lib/sales";

type Row = { id: string; name: string; code: string; account_type: string };

/** A sales officer (or the manager) takes an order for a distributor, by phone or on a visit. */
export default function NewSalesOrder() {
  const router = useRouter();
  const params = useSearchParams();
  const edit = params.get("edit");
  const from = params.get("from");
  const editing = useApi<OrderDetail>(edit ? `/api/v1/sales/orders/${edit}` : null);
  const copying = useApi<OrderDetail>(from ? `/api/v1/sales/orders/${from}` : null);
  const seed = editing.data ?? copying.data;
  const customerId = params.get("customer") ?? seed?.order.customerId ?? null;
  const list = useApi<Row[]>("/api/v1/sales/distributors");
  const dist = useApi<{ position: Position; customer: { accountType: string } }>(customerId ? `/api/v1/sales/distributors/${customerId}` : null);
  const waiting = !list.data || (edit && !editing.data) || (from && !copying.data) || (customerId && !dist.data);
  const pick = (id: string) => {
    const q = new URLSearchParams(params.toString());
    q.set("customer", id);
    router.replace(`/sales/orders/new?${q.toString()}`);
  };
  return (
    <>
      <PageHeader eyebrow="Sales" title={edit ? `Change ${editing.data?.order.orderNo ?? "order"}` : "Take an order"}
        description={edit ? "Changes go back to the sales manager for approval." : "For a distributor who phoned or met you. It goes to the sales manager like any portal order."} />
      {waiting ? <Skeleton className="h-[480px]" /> : (
        <OrderForm key={`${customerId}-${edit ?? from ?? "new"}`} mode="staff" customerId={customerId} edit={editing.data ?? null} from={copying.data ?? null}
          accountType={dist.data?.customer.accountType ?? null} position={dist.data?.position ?? null}
          customers={(list.data ?? []).map((c) => ({ id: c.id, name: c.name, code: c.code }))} onCustomerChange={pick} />
      )}
    </>
  );
}
