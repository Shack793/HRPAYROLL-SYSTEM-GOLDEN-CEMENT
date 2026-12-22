"use client";

import type { ItemView } from "@pms/api-client";
import {
  Badge, Button, type ColumnDef, compactMoney, DataTable, date, EmptyState, humanize, money, PageHeader, relative, Segmented, StatCard,
  StatusBadge, tonnes, toNumber, number } from "@pms/ui";
import { ListChecks, Truck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsBoolean, parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SearchBox, Toolbar } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Summary = { unbilled: number; unbilled_value: string; price_errors: number; on_draft: number; customers: number; oldest: string | null; unbilled_tonnes: string };

export default function UnbilledPage() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("UNBILLED"));
  const [problems, setProblems] = useQueryState("problems", parseAsBoolean.withDefault(false));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const summary = useApi<Summary>("/api/v1/billing/items/summary");
  const list = useApi<Paged<ItemView>>("/api/v1/billing/items", { status, q, priceErrors: problems || undefined, page, size }, { keepPrevious: true });
  const s = summary.data;
  // A truck whose invoice failed at dispatch waits at the gate: invoiced here once the cause is fixed, it can leave.
  const invoiceNow = useAction((slipNo: string) => api<{ invoiceNo?: string }>(`/api/v1/billing/deliveries/${encodeURIComponent(slipNo)}/invoice`, { method: "POST" }),
    { success: (r) => `Invoiced${r.invoiceNo ? ` as ${r.invoiceNo}` : ""}: the gate can let the truck out`, invalidate: ["/api/v1/billing"] });
  const mayIssue = can("INVOICE_ISSUE");

  const columns = React.useMemo<ColumnDef<ItemView, unknown>[]>(() => [
    { accessorKey: "sourceRef", header: "Delivery", cell: ({ row: { original: r } }) => (
      <div><p className="font-mono text-[12.5px] font-medium text-ink">{r.sourceRef}</p>
        <p className="text-[11.5px] text-faint">{r.vehicle ?? "—"}{r.weighbridgeTicket ? ` · ${r.weighbridgeTicket}` : ""}</p></div>
    ) },
    { accessorKey: "customerName", header: "Distributor", cell: ({ row: { original: r } }) => (
      <div className="min-w-0"><Link textOnly href={`/finance/customers/${r.customerId}`} onClick={(e) => e.stopPropagation()} className="block truncate font-medium text-fg hover:text-accent">{r.customerName}</Link>
        <p className="text-[11.5px] text-faint">{r.customerCode} · {humanize(r.accountType)}</p></div>
    ) },
    { accessorKey: "productName", header: "Product", cell: ({ row: { original: r } }) => <span className="text-muted">{r.productName ?? r.sku}</span> },
    { accessorKey: "quantity", header: "Quantity", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <div className="text-right tabular"><p>{toNumber(r.quantity).toLocaleString("en-GH")} {r.uom?.toLowerCase()}</p>{r.tonnes ? <p className="text-[11.5px] text-faint">{tonnes(r.tonnes, true)}</p> : null}</div>
    ) },
    { accessorKey: "deliveryDate", header: "Delivered", cell: ({ row: { original: r } }) => <div><p className="text-muted">{date(r.deliveryDate)}</p><p className="text-[11.5px] text-faint">received {relative(r.receivedAt)}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => r.priceError
      ? <span title={r.priceError}><Badge tone="bad">No price</Badge></span>
      : r.invoiceNo ? <Link textOnly href={`/finance/billing/invoices?open=${r.invoiceId}`} onClick={(e) => e.stopPropagation()} className="font-mono text-[12px] text-accent hover:underline">{r.invoiceNo}</Link>
      : <StatusBadge status={r.status} /> },
    { accessorKey: "estimatedTotal", header: "Estimate", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="font-medium tabular">{r.priceError ? "—" : money(r.estimatedTotal)}</span> },
    { id: "act", header: "", cell: ({ row: { original: r } }) => r.sourceType === "LOADING_SLIP" && r.status === "UNBILLED" && mayIssue ? (
      <div className="text-right">
        <Button size="sm" variant="primary" loading={invoiceNow.isPending && invoiceNow.variables === r.sourceRef}
          onClick={(e) => { e.stopPropagation(); invoiceNow.mutate(r.sourceRef!); }}>Invoice now</Button>
        <p className="mt-1 text-[11px] text-warn">Truck waits at the gate</p>
      </div>
    ) : null },
  ], [invoiceNow, mayIssue]);

  return (
    <>
      <PageHeader title="Unbilled deliveries"
        actions={can("BILLING_RUN") ? <Button variant="primary" asChild><Link href="/finance/billing/runs?new=1"><ListChecks />Start billing run</Link></Button> : null} />

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Waiting to be billed" money value={toNumber(s?.unbilled_value)} sub={s ? `${number(s.unbilled)} deliveries · ${tonnes(s.unbilled_tonnes)}` : " "} />
        <StatCard label="Distributors" value={s?.customers ?? 0} sub="with deliveries to bill" />
        <StatCard label="Oldest delivery" value={s?.oldest ? Math.max(0, Math.floor((Date.now() - new Date(s.oldest).getTime()) / 86_400_000)) : 0} suffix="days"
          sub={s?.oldest ? `since ${date(s.oldest)}` : "Nothing waiting"} />
        <StatCard label="Price problems" value={s?.price_errors ?? 0}
          sub={s?.price_errors ? <span className="text-bad">No price in force; fix in Prices and tax</span> : "Every delivery has a price"}
          href="#" onNavigate={() => { setProblems(true); setPage(0); }} />
      </div>

      <Toolbar>
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Delivery note, truck, weighing or distributor" />
        <Segmented value={status} onChange={(v) => { setStatus(v); setPage(0); }} options={[
          { value: "UNBILLED", label: "Unbilled", count: s?.unbilled }, { value: "ON_DRAFT", label: "On a draft", count: s?.on_draft }, { value: "INVOICED", label: "Invoiced" },
        ]} />
        <button type="button" onClick={() => { setProblems(!problems || null); setPage(0); }}
          className={`h-9 rounded-lg border px-3 text-[13px] font-medium ${problems ? "border-bad/40 bg-bad-soft text-bad" : "border-border bg-surface text-muted hover:text-fg"}`}>
          Price problems only
        </button>
        {s && s.unbilled > 0 ? <span className="ml-auto text-[12.5px] text-muted">About {compactMoney(s.unbilled_value)} to invoice</span> : null}
      </Toolbar>

      <DataTable columns={columns} data={list.data?.items} loading={list.isLoading} getRowId={(r) => r.id!}
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage}
        empty={<EmptyState icon={<Truck />} title={status === "UNBILLED" ? "Everything delivered has been billed" : "Nothing here"} />} />
    </>
  );
}
