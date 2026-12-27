"use client";

import { Badge, Card, money, Skeleton, StatusBadge } from "@pms/ui";
import { ArrowUpRight } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { MiniTable } from "@/components/toolbar";
import { OrderDocument, type InvoiceLink } from "@/components/sales/order-document";
import { useApi } from "@/lib/api";
import type { OrderView } from "@/lib/sales";

type ProformaInvoice = { orderId: string; invoiceId: string; invoiceNo: string; invoiceDate: string };

/** Each order's document: its pro-forma after approval, then its tax invoice once a truck is invoiced. */
export function ProformaInvoices() {
  const proformas = useApi<OrderView[]>("/api/v1/portal/proformas", undefined, { refetchInterval: 30_000 });
  const issued = useApi<ProformaInvoice[]>("/api/v1/portal/proformas/invoices", undefined, { refetchInterval: 30_000 });
  const byOrder = React.useMemo(() => {
    const m = new Map<string, InvoiceLink[]>();
    for (const i of issued.data ?? []) m.set(i.orderId, [...(m.get(i.orderId) ?? []), { id: i.invoiceId, invoiceNo: i.invoiceNo, invoiceDate: i.invoiceDate }]);
    return m;
  }, [issued.data]);
  return (
    <Card className="p-5">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-base font-semibold">Order documents</h2>
        <Badge tone="accent" dot={false}>{proformas.data?.length ?? 0} orders</Badge>
      </div>
      {proformas.isLoading ? <Skeleton className="h-24" /> : proformas.data?.length ? (
        <div className="max-h-[420px] overflow-auto">
          <MiniTable rows={proformas.data} cols={[
            { h: "Order", c: (o) => <Link className="font-mono text-sm text-accent hover:underline" href={`/portal/orders/${o.id}`}>{o.orderNo}</Link> },
            { h: "Total", right: true, c: (o) => money(o.total) },
            { h: "Status", c: (o) => <StatusBadge status={o.status} /> },
            { h: "Documents", c: (o) => (
              <div className="flex flex-wrap items-center gap-3">
                <OrderDocument variant="link" base="/api/v1/portal" orderId={o.id} invoices={byOrder.get(o.id) ?? []}
                  proforma={{ href: `/api/bff/api/v1/portal/orders/${o.id}/pdf`, label: o.status === "CANCELLED" ? "Order PDF" : "Pro-forma PDF" }} />
                <Link className="inline-flex items-center gap-1 whitespace-nowrap text-xs text-muted hover:text-accent" href={`/portal/orders/${o.id}`}>View order<ArrowUpRight className="size-3.5" /></Link>
              </div>
            ) },
          ]} />
        </div>
      ) : <p className="text-sm text-muted">Your pro-forma appears here once Sales approves your order. Issued invoices also appear here.</p>}
    </Card>
  );
}
