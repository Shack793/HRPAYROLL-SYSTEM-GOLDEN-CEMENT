"use client";

import { Badge, Card, date, money, Sheet, Skeleton, StatusBadge, toNumber, tonnes } from "@pms/ui";
import { ArrowUpRight, FileText } from "lucide-react";
import * as React from "react";
import Link from "next/link";
import { type OrderView } from "@/lib/sales";
import { parseAsStringLiteral, useQueryState } from "nuqs";
import { type AccountInvoice, type AccountReceipt, type AccountStatement, type AccountSummary, AccountView } from "@/components/account-view";
import { MiniTable } from "@/components/toolbar";
import { DistributorExpenses } from "@/components/portal/expenses";
import { PortalInsights } from "@/components/portal/insights";
import { useApi } from "@/lib/api";
import { financePath } from "@/lib/paths";

type PortalInvoice = {
  id: string; invoice_no: string; invoice_date: string; due_date: string; subtotal: string; tax_total: string; total: string; balance: string; status: string;
  document_id: string | null; evat_reference: string | null;
  lines: { description: string; quantity: string; uom: string; tonnes: string | null; unit_price: string; net_amount: string; tax_amount: string; line_total: string; source_ref: string; delivery_date: string }[];
  taxes: { component: string; rate: string; amount: string }[];
  payments: { receipt_no?: string; amount: string; received_at?: string; kind?: string }[];
};

const doc = (id: string) => financePath(`/api/bff/api/v1/portal/documents/${id}`);

export default function PortalAccount() {
  const [tab, setTab] = useQueryState("tab", parseAsStringLiteral(["invoices", "payments", "statement"] as const).withDefault("invoices"));
  const home = useApi<{ monthly: {month:string;tonnes:string;value:string}[] }>("/api/v1/portal/home");
  const summary = useApi<AccountSummary>("/api/v1/portal/summary");
  const invoices = useApi<AccountInvoice[]>("/api/v1/portal/invoices");
  const proformas = useApi<OrderView[]>("/api/v1/portal/proformas",undefined,{refetchInterval:30_000});
  const receipts = useApi<AccountReceipt[]>("/api/v1/portal/receipts");
  const statement = useApi<AccountStatement>("/api/v1/portal/statement");
  const [open, setOpen] = React.useState<string | null>(null);

  if (!summary.data) return <div className="grid gap-4"><Skeleton className="h-36" /><Skeleton className="h-40" /><Skeleton className="h-72" /></div>;
  return (
    <>
      <h1 className="mb-1 text-[24px] font-semibold">{summary.data.customer.name}</h1>
      <p className="mb-6 text-[13.5px] text-muted">Distributor {summary.data.customer.code} · invoices, payments and your statement</p>
      {home.data ? <div className="mb-6"><PortalInsights monthly={home.data.monthly} /></div> : null}
      {tab === "invoices" ? <Card className="mb-6 p-5"><div className="mb-4 flex flex-wrap items-center justify-between gap-2"><h2 className="text-base font-semibold">Order pro-forma invoices</h2><Badge tone="accent" dot={false}>{proformas.data?.length ?? 0} orders</Badge></div>
        {proformas.isLoading?<Skeleton className="h-24"/>:proformas.data?.length?<div className="max-h-[420px] overflow-auto"><MiniTable rows={proformas.data} cols={[
          {h:"Order",c:o=><Link className="font-mono text-sm text-accent hover:underline" href={`/portal/orders/${o.id}`}>{o.orderNo}</Link>},
          {h:"Total",right:true,c:o=>money(o.total)},
          {h:"Status",c:o=><StatusBadge status={o.status}/>},
          {h:"Documents",c:o=><div className="flex flex-wrap items-center gap-3"><a className="inline-flex items-center gap-1 whitespace-nowrap text-xs font-medium text-accent hover:underline" href={financePath(`/api/bff/api/v1/portal/orders/${o.id}/pdf`)} target="_blank" rel="noopener"><FileText className="size-3.5"/>Pro-forma PDF</a><Link className="inline-flex items-center gap-1 whitespace-nowrap text-xs text-muted hover:text-accent" href={`/portal/orders/${o.id}`}>View order<ArrowUpRight className="size-3.5"/></Link></div>},
        ]}/></div>:<p className="text-sm text-muted">Your pro-forma invoice appears here when you submit an order.</p>}
      </Card>:null}
      <AccountView showPurchasesChart={false} summary={summary.data} invoices={invoices.data ?? []} receipts={receipts.data ?? []} statement={statement.data}
        activeTab={tab} onTabChange={setTab} docBase={financePath("/api/bff/api/v1/portal/documents/")} statementPdf={financePath("/api/bff/api/v1/portal/statement.pdf")} onInvoice={setOpen} />
      <DistributorExpenses />
      <InvoiceDetail id={open} onClose={() => setOpen(null)} />
    </>
  );
}

function InvoiceDetail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const { data: i } = useApi<PortalInvoice>(id ? `/api/v1/portal/invoices/${id}` : null);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? <span className="flex items-center gap-2.5">{i.invoice_no} <StatusBadge status={i.status} /></span> : "Invoice"}
      subtitle={i ? `Dated ${date(i.invoice_date)} · due ${date(i.due_date)}` : null}
      actions={i?.document_id ? <a href={doc(i.document_id)} target="_blank" rel="noopener" className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border bg-surface px-3 text-[13px] font-medium hover:border-border-strong"><FileText className="size-4" />PDF</a> : null}>
      {!i ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          <div className="rounded-xl border border-border bg-surface p-4 shadow-card">
            <p className="text-[12px] text-muted">{toNumber(i.balance) > 0 ? "To pay" : "Paid"}</p>
            <p className="text-[28px] font-semibold tabular text-ink">{money(toNumber(i.balance) > 0 ? i.balance : i.total)}</p>
            {i.evat_reference ? <p className="text-[12px] text-muted">GRA E-VAT {i.evat_reference}</p> : null}
          </div>
          <MiniTable rows={i.lines} cols={[
            { h: "Delivery", c: (l) => <div><p className="font-mono text-[12px]">{l.source_ref}</p><p className="text-[11.5px] text-faint">{date(l.delivery_date)}</p></div> },
            { h: "Product", c: (l) => l.description },
            { h: "Quantity", right: true, c: (l) => <span>{toNumber(l.quantity).toLocaleString("en-GH")} {l.uom.toLowerCase()}{l.tonnes ? <span className="block text-[11.5px] text-faint">{tonnes(l.tonnes, true)}</span> : null}</span> },
            { h: "Total", right: true, c: (l) => money(l.line_total) },
          ]} />
          <div className="ml-auto grid w-full max-w-xs gap-1.5 text-[13px]">
            <div className="flex justify-between"><span className="text-muted">Before tax</span><span className="tabular">{money(i.subtotal)}</span></div>
            {i.taxes.map((t) => <div key={t.component} className="flex justify-between text-muted"><span>{t.component} {toNumber(t.rate)}%</span><span className="tabular">{money(t.amount)}</span></div>)}
            <div className="flex justify-between border-t border-border pt-2 text-[15px] font-semibold text-ink"><span>Total</span><span className="tabular">{money(i.total)}</span></div>
          </div>
        </div>
      )}
    </Sheet>
  );
}
