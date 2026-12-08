"use client";

import { Badge, Card, money, Skeleton, StatusBadge } from "@pms/ui";
import { ArrowUpRight, FileText } from "lucide-react";
import Link from "next/link";
import { MiniTable } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import type { OrderView } from "@/lib/sales";

/** Approval changes the order's pro-forma into its payment invoice. */
export function ProformaInvoices() {
  const proformas = useApi<OrderView[]>("/api/v1/portal/proformas", undefined, { refetchInterval: 30_000 });
  return (
    <Card className="p-5">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-base font-semibold">Order invoices and pro-formas</h2>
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
                <a className="inline-flex items-center gap-1 whitespace-nowrap text-xs font-medium text-accent hover:underline" href={`/api/bff/api/v1/portal/orders/${o.id}/pdf`} target="_blank" rel="noopener"><FileText className="size-3.5" />{o.status === "CANCELLED" ? "Order PDF" : ["APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED"].includes(o.status) ? "Invoice PDF" : "Pro-forma PDF"}</a>
                <Link className="inline-flex items-center gap-1 whitespace-nowrap text-xs text-muted hover:text-accent" href={`/portal/orders/${o.id}`}>View order<ArrowUpRight className="size-3.5" /></Link>
              </div>
            ) },
          ]} />
        </div>
      ) : <p className="text-sm text-muted">Submit an order to see its pro-forma here. After sales manager approval, download the invoice to pay.</p>}
    </Card>
  );
}
