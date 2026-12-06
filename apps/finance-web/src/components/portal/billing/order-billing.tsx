"use client";
import { Badge,Button,money } from "@pms/ui";
import { FileText,ArrowRight } from "lucide-react";
import Link from "next/link";
import { api,useAction } from "@/lib/api";
import { BILLING,TERMS,INVOICE_STATUS } from "@/lib/retailer-billing";
import type { RetailerOrderDetail } from "@/lib/stock";

export function OrderBilling({detail:d}:{detail:RetailerOrderDetail}) {
  const issue=useAction(()=>api(`${BILLING}/orders/${d.order.id}/invoice`,{body:{}}),{success:"Retailer invoice issued.",invalidate:[BILLING,"/api/v1/portal/retailer-orders"]});
  const i=d.invoice;
  if(!i)return d.owner&&["APPROVED","DELIVERED"].includes(d.order.status)?<section className="portal-panel flex flex-wrap items-center gap-3"><FileText className="size-5 text-accent"/><p className="min-w-0 flex-1 text-sm text-muted">This earlier order has no retailer invoice yet.</p><Button loading={issue.isPending} onClick={()=>issue.mutate(undefined)}>Issue invoice</Button></section>:null;
  return <section className="portal-panel flex flex-wrap items-center gap-4" aria-label="Order invoice and payment"><span className="grid size-11 place-items-center rounded-xl bg-accent-soft text-accent"><FileText className="size-5"/></span><div className="min-w-0 flex-1"><div className="flex flex-wrap items-center gap-2"><p className="break-all font-mono text-sm font-semibold">{i.invoice_no}</p><Badge tone={INVOICE_STATUS[i.payment_status].tone}>{INVOICE_STATUS[i.payment_status].label}</Badge></div><p className="mt-1 text-xs text-muted">{TERMS[i.terms].label} · {money(i.paid)} confirmed · {money(i.balance)} remaining</p>{d.payment&&!d.payment.ready&&i.status!=="VOID"?<p className="mt-1 text-xs text-warn">{d.payment.reason}</p>:null}</div><Button variant={i.payment_status==="PAID"?"secondary":"primary"} asChild><Link href={`/portal/retailer-billing/invoices/${i.id}`}>{d.owner?"Invoice & payments":"View invoice & pay"}<ArrowRight/></Link></Button></section>;
}
