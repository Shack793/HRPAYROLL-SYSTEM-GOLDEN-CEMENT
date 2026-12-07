"use client";
import { Badge,Button,EmptyState,date,money,PageHeader,Skeleton,toNumber, number } from "@pms/ui";
import { ArrowDownToLine,ArrowLeft,ArrowRight,CheckCheck,FileText,Plus } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import * as React from "react";
import { PaymentDialog } from "@/components/portal/billing/forms";
import { PayDistributor } from "@/components/portal/billing/identity";
import { PaymentList,PaymentReview } from "@/components/portal/billing/payments";
import { useApi,url } from "@/lib/api";
import { BILLING,INVOICE_STATUS,TERMS,type BillingOverview,type InvoiceDetail,type RetailerPayment } from "@/lib/retailer-billing";
import { qty } from "@/lib/stock";

export default function RetailerInvoicePage() {
  const {id}=useParams<{id:string}>();const q=useApi<InvoiceDetail>(`${BILLING}/invoices/${id}`,undefined,{refetchInterval:15_000});
  const accounts=useApi<BillingOverview>(q.data?.owner?BILLING:null,{retailer:q.data?.invoice.retailer_id});
  const [pay,setPay]=React.useState(false);const [review,setReview]=React.useState<RetailerPayment|null>(null);
  if(q.error)return <EmptyState title="This invoice couldn't be loaded" description={q.error.message} action={<Button asChild><Link href="/portal/retailer-billing">My account</Link></Button>}/>;
  if(!q.data)return <div className="grid gap-4"><Skeleton className="h-40 rounded-3xl"/><Skeleton className="h-96 rounded-3xl"/></div>;
  const d=q.data,i=d.invoice;const paid=toNumber(i.paid),credited=toNumber(i.credited),total=toNumber(i.total),balance=toNumber(i.balance);
  const percentage=total?Math.min(100,((paid+credited)/total)*100):0;
  const deposit=i.terms==="DEPOSIT"?(total-credited)*toNumber(i.deposit_percent)/100:0;
  return <div className="portal-lounge">
    <Link href={`/portal/retailer-billing${d.owner?`?retailer=${encodeURIComponent(i.retailer_id)}`:""}`} className="inline-flex items-center gap-2 text-sm text-muted"><ArrowLeft className="size-4"/>Account book</Link>
    <PageHeader eyebrow="Distributor-issued sales invoice" title={i.invoice_no} description={`${d.seller.name} → ${d.buyer.name}`}
      actions={<><Button asChild><a href={url(`${BILLING}/invoices/${id}/pdf`)} target="_blank" rel="noopener"><ArrowDownToLine/>Invoice PDF</a></Button>{i.status!=="VOID"&&balance>0?<Button variant="primary" onClick={()=>setPay(true)}><Plus/>{d.owner?"Record payment":"Report payment"}</Button>:null}</>}/>
    <div className="trade-main-grid"><div className="grid content-start gap-5">
      <section className="trade-invoice-paper">
        <div className="flex flex-wrap items-start justify-between gap-4 border-b border-accent/30 pb-5"><div><p className="portal-eyebrow">Seller & payment recipient</p><h2 className="mt-1 text-2xl font-semibold tracking-tight">{d.seller.name}</h2><p className="mt-2 text-xs text-muted">{d.seller.address}</p><p className="text-xs text-muted">{d.seller.phone} {d.seller.email}</p></div><span className="trade-document-mark"><FileText/></span></div>
        <div className="trade-invoice-buyer"><p className="portal-eyebrow">Bill to</p><h3 className="text-lg font-semibold">{d.buyer.name}</h3><p className="mt-1 text-sm text-accent-ink">Official retailer of <strong>{d.seller.name}</strong></p><p className="mt-2 font-mono text-xs text-muted">{d.buyer.account_no}</p></div>
        <dl className="mb-5 grid grid-cols-2 gap-4 text-sm sm:grid-cols-3"><div><dt className="text-xs text-muted">Invoice date</dt><dd className="mt-1 font-medium">{date(i.invoice_date)}</dd></div><div><dt className="text-xs text-muted">Due date</dt><dd className={`mt-1 font-medium ${i.overdue?"text-bad":""}`}>{date(i.due_date)}</dd></div><div><dt className="text-xs text-muted">Order</dt><dd className="mt-1"><Link href={`/portal/retailer-orders/${i.order_id}`} className="font-mono text-xs text-accent-ink">{i.order_no} →</Link></dd></div></dl>
        <div className="hidden overflow-x-auto sm:block"><table className="trade-table"><thead><tr><th>Product</th><th>Quantity</th><th>Unit price</th><th>Amount</th></tr></thead><tbody>{d.lines.map((l,n)=><tr key={n}><td className="font-medium">{l.description}</td><td>{qty(l.quantity,l.uom)}</td><td>{money(l.unit_price)}</td><td className="font-semibold">{money(l.amount)}</td></tr>)}</tbody></table></div>
        <div className="grid gap-3 sm:hidden">{d.lines.map((l,n)=><div key={n} className="rounded-xl border border-border p-3"><p className="text-sm font-semibold">{l.description}</p><div className="mt-2 flex justify-between gap-3 text-sm"><span className="text-muted">{qty(l.quantity,l.uom)}</span><strong className="tabular">{money(l.amount)}</strong></div><p className="mt-1 text-xs text-muted">{money(l.unit_price)} per {l.uom === "BAG" ? "bag" : "tonne"}</p></div>)}</div>
        <div className="trade-invoice-total"><span>Invoice total</span><strong>{money(i.total)}</strong></div>
        <p className="mt-4 text-xs text-muted">Issued by {d.seller.name}. Prices and terms shown are the agreed values at issue. Payment instructions in the panel alongside reflect the distributor's current details.</p>
      </section>
      <section className="portal-panel"><div className="portal-section-head"><div><h2>Payments on this invoice</h2><p>Reported transfers appear here immediately; only confirmed money reduces the balance.</p></div></div><PaymentList payments={d.payments} onOpen={setReview}/></section>
    </div><div className="grid content-start gap-5">
      <section className="portal-panel grid gap-4"><div className="flex items-center justify-between"><p className="portal-eyebrow">Payment progress</p><Badge tone={i.overdue?"bad":INVOICE_STATUS[i.payment_status].tone}>{i.overdue?"Overdue":INVOICE_STATUS[i.payment_status].label}</Badge></div><div><p className="text-xs text-muted">Balance due</p><p className="mt-1 text-4xl font-semibold tracking-tight tabular">{money(i.balance)}</p></div><div role="progressbar" aria-label="Invoice settlement" aria-valuemin={0} aria-valuemax={100} aria-valuenow={percentage} className="h-2 overflow-hidden rounded-full bg-surface-3"><div className="h-full rounded-full bg-good transition-[width] duration-500" style={{width:`${percentage}%`}}/></div>
      <dl className="grid gap-2 text-sm"><div className="flex justify-between"><dt className="text-muted">Confirmed payments</dt><dd className="font-semibold text-good">{money(i.paid)}</dd></div><div className="flex justify-between"><dt className="text-muted">Credit notes</dt><dd>{money(i.credited)}</dd></div></dl>
      <div className="rounded-xl bg-surface-2 p-3"><h3 className="text-sm font-semibold">{TERMS[i.terms].label}</h3><p className="mt-1 text-xs text-muted">{TERMS[i.terms].description}</p>{deposit>0?<p className="mt-2 text-xs font-medium text-accent-ink">Deposit: {money(deposit)} · {paid>=deposit?"Deposit covered":"Deposit needed"}</p>:null}</div>
      {i.payment_status==="PAID"?<p className="flex items-center gap-2 text-sm text-good"><CheckCheck className="size-4"/>This invoice is settled.</p>:null}
      <Button asChild variant="ghost"><Link href={`/portal/retailer-orders/${i.order_id}`}>Follow the order<ArrowRight/></Link></Button></section>
      <PayDistributor seller={d.instructions} reference={i.invoice_no}/>
    </div></div>
    <PaymentDialog open={pay} onClose={()=>setPay(false)} owner={d.owner} accounts={accounts.data?.accounts??[]} invoices={[i]} retailer={i.retailer_id} invoice={i}/>
    <PaymentReview payment={review?d.payments.find(p=>p.id===review.id)??review:null} onClose={()=>setReview(null)} owner={d.owner}/>
  </div>;
}
