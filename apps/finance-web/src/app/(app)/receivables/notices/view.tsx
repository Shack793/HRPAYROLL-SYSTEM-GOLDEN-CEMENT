"use client";

import { Badge, Button, type ColumnDef, DataTable, date, money, PageHeader, relative, Segmented } from "@pms/ui";
import { Check, Paperclip, Receipt, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { financePath } from "@/lib/paths";

type Notice = {
  id: string; order_id: string; order_no: string; customer_id: string; customer_name: string; customer_code: string; amount: string; method: string;
  reference: string; paid_on: string; status: "NEW" | "CONFIRMED" | "NOT_FOUND"; raised_name: string; has_slip: boolean; created_at: string;
};

/** Payments distributors say they made: find them on the statement, record the receipt, and mark the notice. */
export default function PaymentNotices() {
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("NEW"));
  const list = useApi<Notice[]>("/api/v1/sales/payment-notices", { status }, { refetchInterval: 60_000 });
  const mark = useAction((a: { id: string; status: "CONFIRMED" | "NOT_FOUND" }) => api(`/api/v1/sales/payment-notices/${a.id}`, { body: { status: a.status } }),
    { success: (_o, a) => a.status === "CONFIRMED" ? "Marked found" : "Marked not found", invalidate: ["/api/v1/sales"] });
  const cols = React.useMemo<ColumnDef<Notice, unknown>[]>(() => [
    { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: n } }) => <div><Link href={`/customers/${n.customer_id}`} className="font-medium text-fg hover:text-accent">{n.customer_name}</Link><p className="text-[11.5px] text-faint">{n.customer_code} · order <span className="font-mono">{n.order_no}</span></p></div> },
    { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: n } }) => <span className="font-semibold tabular">{money(n.amount)}</span> },
    { accessorKey: "method", header: "How", cell: ({ row: { original: n } }) => <div><p>{n.method === "MOMO" ? "Mobile money" : n.method === "BANK_DEPOSIT" ? "Bank deposit" : "Bank transfer"}</p><p className="font-mono text-[11.5px] text-faint">{n.reference}</p></div> },
    { accessorKey: "paid_on", header: "Paid on", cell: ({ row: { original: n } }) => <div><p>{date(n.paid_on)}</p><p className="text-[11.5px] text-faint">told us {relative(n.created_at)} · {n.raised_name}</p></div> },
    { id: "slip", header: "Slip", cell: ({ row: { original: n } }) => n.has_slip ? <a href={financePath(`/api/bff/api/v1/sales/payment-notices/${n.id}/slip`)} target="_blank" rel="noopener" className="inline-flex items-center gap-1 text-[12.5px] text-accent hover:underline"><Paperclip className="size-3.5" />View</a> : <span className="text-faint">—</span> },
    { id: "act", header: "", cell: ({ row: { original: n } }) => n.status === "NEW" ? (
      <div className="flex justify-end gap-1.5">
        <Button size="sm" asChild><Link href="/receivables/receipts?new=1"><Receipt />Record</Link></Button>
        <Button size="sm" variant="primary" onClick={() => mark.mutate({ id: n.id, status: "CONFIRMED" })}><Check />Found</Button>
        <Button size="sm" variant="ghost" onClick={() => mark.mutate({ id: n.id, status: "NOT_FOUND" })}><X />Not found</Button>
      </div>
    ) : <div className="text-right"><Badge tone={n.status === "CONFIRMED" ? "good" : "bad"}>{n.status === "CONFIRMED" ? "Found" : "Not found"}</Badge></div> },
  ], [mark]);
  return (
    <>
      <PageHeader eyebrow="Receivables" title="Payment notices" description="Distributors tell us when they've paid by bank or mobile money. Find the money, record the receipt, then mark the notice: held orders confirm themselves once the receipt is posted." />
      <Segmented className="mb-4" value={status} onChange={setStatus} options={[{ value: "NEW", label: "To check" }, { value: "CONFIRMED", label: "Found" }, { value: "NOT_FOUND", label: "Not found" }, { value: "ALL", label: "All" }]} />
      <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(n) => n.id} empty="No payment notices here." />
    </>
  );
}
