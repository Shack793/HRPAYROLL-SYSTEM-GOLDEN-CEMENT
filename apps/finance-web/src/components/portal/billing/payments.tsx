"use client";
import { Badge, Button, Dialog, EmptyState, Field, Input, money, NativeSelect, relative, Sheet, Textarea, date } from "@pms/ui";
import { ArrowDownToLine, CheckCheck, FileText, Paperclip, Undo2 } from "lucide-react";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { api, url, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { BILLING, PAYMENT_STATUS, type BillingRequest, type RetailerPayment } from "@/lib/retailer-billing";

export function PaymentList({payments,onOpen}:{payments:RetailerPayment[];onOpen:(p:RetailerPayment)=>void}) {
  if(!payments.length)return <EmptyState icon={<FileText />} title="No payments here yet" description="Reported transfers and recorded cash payments appear here." />;
  return <div className="grid gap-2">{payments.map(p=><button key={p.id} onClick={()=>onOpen(p)} className="trade-payment-row text-left">
    <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent">{p.status==="CONFIRMED"?<CheckCheck className="size-5"/>:<FileText className="size-5"/>}</span>
    <span className="min-w-0 flex-1"><span className="block truncate text-sm font-semibold text-ink">{p.retailer_name}</span><span className="block break-all font-mono text-[11px] text-muted">{p.receipt_no??p.payment_no}</span><span className="text-xs text-muted">{p.method} · {p.reference??"Cash collection"}{p.files?` · ${p.files} attachment${p.files===1?"":"s"}`:""}</span></span>
    <span className="flex flex-col items-end gap-1"><strong className="text-sm tabular text-ink">{money(p.amount)}</strong><Badge tone={PAYMENT_STATUS[p.status].tone}>{PAYMENT_STATUS[p.status].label}</Badge></span>
  </button>)}</div>;
}

export function PaymentReview({payment,onClose,owner,onAllocate}:{payment:RetailerPayment|null;onClose:()=>void;owner:boolean;onAllocate?:(p:RetailerPayment)=>void}) {
  const [checked,setChecked]=React.useState(false);const [note,setNote]=React.useState("");const [more,setMore]=React.useState<File[]>([]);
  React.useEffect(()=>{setChecked(false);setNote("");setMore([]);},[payment?.id]);
  const files=useApi<{id:string;filename:string;content_type:string}[]>(payment?`${BILLING}/payments/${payment.id}/files`:null);
  const decide=useAction((approve:boolean)=>api(`${BILLING}/payments/${payment!.id}/decision`,{body:{approve,note:note.trim()||null}}),{success:(_r,approve)=>approve?"Payment confirmed. Receipt ready.":"Payment was not confirmed. The retailer can see your reason.",invalidate:[BILLING,"/api/v1/portal/retailer-orders"],onSuccess:onClose});
  const upload=useAction(async()=>{for(const file of more){const body=new FormData();body.set("file",file);await api(`${BILLING}/payments/${payment!.id}/files`,{body});}},{success:"Evidence attached.",invalidate:[BILLING],onSuccess:()=>setMore([])});
  const p=payment;
  return <Sheet open={!!p} onOpenChange={v=>!v&&onClose()} title={p?.receipt_no??p?.payment_no??"Payment"} subtitle={p?.retailer_name} width="max-w-xl">
    {p?<div className="grid gap-5">
      <div className="rounded-2xl border border-border bg-surface-2 p-5"><Badge tone={PAYMENT_STATUS[p.status].tone}>{PAYMENT_STATUS[p.status].label}</Badge><p className="mt-3 text-3xl font-semibold tabular tracking-tight">{money(p.amount)}</p><p className="mt-1 text-sm text-muted">{p.method} · {p.reference??"Cash collection"}</p></div>
      <dl className="grid grid-cols-2 gap-4 text-sm"><div><dt className="text-xs text-muted">Payment date</dt><dd>{date(p.paid_on)}</dd></div><div><dt className="text-xs text-muted">Reported by</dt><dd>{p.reported_name}</dd></div><div><dt className="text-xs text-muted">Retailer account</dt><dd className="font-mono text-xs">{p.account_no}</dd></div><div><dt className="text-xs text-muted">Recorded</dt><dd>{relative(p.created_at)}</dd></div></dl>
      {p.note?<p className="rounded-xl bg-surface-2 p-3 text-sm">{p.note}</p>:null}
      <section><h3 className="mb-2 flex items-center gap-2 text-sm font-semibold"><Paperclip className="size-4"/>Payment evidence</h3>{files.data?.length?<div className="grid gap-2">{files.data.map(f=><a className="flex items-center gap-2 rounded-xl border border-border p-3 text-sm text-accent-ink" key={f.id} href={url(`${BILLING}/payments/${p.id}/files/${f.id}`)} target="_blank" rel="noopener"><ArrowDownToLine className="size-4"/>{f.filename}</a>)}</div>:<p className="text-sm text-muted">No attachments supplied.</p>}</section>
      {p.status==="REPORTED"&&files.data&&files.data.length<EVIDENCE_RULES.max?<section className="grid gap-3"><FileDrop label="Add evidence" files={more} onChange={setMore} rules={{...EVIDENCE_RULES,max:EVIDENCE_RULES.max-files.data.length}} busy={upload.isPending} compact title="Add photos or PDFs of the payment" />{more.length?<Button loading={upload.isPending} onClick={()=>upload.mutate(undefined)}>Attach {more.length===1?"1 file":`${more.length} files`}</Button>:null}</section>:null}
      {owner&&p.status==="REPORTED"?<div className="grid gap-4 border-t border-border pt-4"><label className="flex gap-2 rounded-xl bg-accent-soft p-3 text-sm"><input className="mt-1 accent-[var(--accent)]" type="checkbox" checked={checked} onChange={e=>setChecked(e.target.checked)} />I have checked my bank or mobile money account, or received this cash, and verified this exact payment.</label><Field label="Review note / reason if not confirmed"><Textarea rows={2} value={note} maxLength={500} onChange={e=>setNote(e.target.value)}/></Field><div className="flex flex-wrap gap-2"><Button variant="primary" loading={decide.isPending} disabled={!checked||upload.isPending} onClick={()=>decide.mutate(true)}><CheckCheck/>Confirm received</Button><Button disabled={note.trim().length<3||decide.isPending} onClick={()=>decide.mutate(false)}>Not received</Button></div></div>:null}
      {p.confirmed_name?<p className="text-xs text-muted">Checked by {p.confirmed_name}{p.confirmed_at?` · ${relative(p.confirmed_at)}`:""}</p>:null}
      {p.decision_note?<p className="rounded-xl bg-warn-soft p-3 text-sm text-warn">{p.decision_note}</p>:null}
      {["CONFIRMED","REVERSED"].includes(p.status)?<Button asChild><a href={url(`${BILLING}/payments/${p.id}/receipt.pdf`)} target="_blank" rel="noopener"><ArrowDownToLine/>Download receipt</a></Button>:null}
      {owner&&p.status==="CONFIRMED"&&onAllocate?<Button onClick={()=>onAllocate(p)}>Allocate unused payment credit</Button>:null}
    </div>:null}
  </Sheet>;
}

export function RequestList({requests,owner,me}:{requests:BillingRequest[];owner:boolean;me:string}) {
  if(!requests.length)return <EmptyState icon={<Undo2/>} title="No adjustments here" description="Credit notes, refund payouts and payment reversals keep their complete approval history here."/>;
  return <div className="grid gap-3">{requests.map(r=><RequestCard key={r.id} r={r} owner={owner} me={me}/>)}</div>;
}
function RequestCard({r,owner,me}:{r:BillingRequest;owner:boolean;me:string}) {
  const [ask,setAsk]=React.useState<"APPROVE"|"REJECT"|"SETTLE"|null>(null);const [note,setNote]=React.useState("");const [method,setMethod]=React.useState("BANK");const [checked,setChecked]=React.useState(false);
  const decide=useAction(()=>ask==="SETTLE"?api(`${BILLING}/requests/${r.id}/settle`,{body:{method,reference:note}}):api(`${BILLING}/requests/${r.id}/decision`,{body:{approve:ask==="APPROVE",note:note||null}}),{success:ask==="SETTLE"?"Refund payout recorded.":"Review saved.",invalidate:[BILLING,"/api/v1/portal/retailer-orders"],onSuccess:()=>{setAsk(null);setNote("");setChecked(false);}});
  const label=r.kind==="CREDIT_NOTE"?"Credit note":r.kind==="REFUND"?"Refund":"Payment reversal";
  return <article className="rounded-2xl border border-border bg-surface p-4"><div className="flex flex-wrap items-start justify-between gap-2"><div><h3 className="text-sm font-semibold">{label} · {r.retailer_name}</h3><p className="mt-1 text-xs text-muted">Requested by {r.requested_name} · {relative(r.created_at)}</p></div><div className="text-right"><strong className="block text-base tabular">{money(r.amount)}</strong><Badge tone={r.status==="PENDING"?"warn":r.status==="REJECTED"?"bad":"good"}>{r.status==="PENDING"?"Awaiting another owner":r.kind==="REFUND"&&r.status==="APPROVED"?"Approved · payout needed":r.status==="SETTLED"?"Refund paid":r.status}</Badge></div></div>
    <p className="my-3 text-sm text-muted">{r.reason}</p>{r.decision_note?<p className="mb-3 text-xs text-muted">Review: {r.decision_note}</p>:null}{r.decided_name?<p className="mb-3 text-xs text-muted">Reviewed by {r.decided_name}</p>:null}
    {r.settlement_reference?<p className="mb-3 text-xs text-muted">Paid by {r.settlement_method} · {r.settlement_reference}</p>:null}
    <div className="flex flex-wrap gap-2">{owner&&r.status==="PENDING"?(me===r.requested_by?<p className="text-xs text-muted">Another account owner must review your request. Ask Golden Cement's sales team if your business needs an additional owner.</p>:<><Button size="sm" variant="primary" onClick={()=>setAsk("APPROVE")}>Approve</Button><Button size="sm" onClick={()=>setAsk("REJECT")}>Reject</Button></>):null}
    {owner&&r.kind==="REFUND"&&r.status==="APPROVED"?<Button size="sm" variant="primary" onClick={()=>setAsk("SETTLE")}>Record refund payout</Button>:null}
    {r.document_no&&(r.kind!=="REFUND"&&r.status==="APPROVED"||r.status==="SETTLED")?<Button size="sm" asChild><a href={url(`${BILLING}/requests/${r.id}/pdf`)} target="_blank" rel="noopener"><ArrowDownToLine/>{r.document_no}</a></Button>:null}</div>
    <Dialog open={!!ask} onOpenChange={v=>!v&&setAsk(null)} title={ask==="SETTLE"?"Record the refund payout":`${ask==="APPROVE"?"Approve":"Reject"} this ${label.toLowerCase()}?`}
      description={ask==="SETTLE"?"Return the money outside the portal, then record the actual payout here.":`You are reviewing ${money(r.amount)} for ${r.retailer_name}.`}
      footer={<Button variant="primary" loading={decide.isPending} disabled={ask==="REJECT"&&note.trim().length<3||ask==="SETTLE"&&(!checked||note.trim().length<3)} onClick={()=>decide.mutate(undefined)}>{ask==="SETTLE"?"Mark refund paid":ask==="APPROVE"?"Approve adjustment":"Reject request"}</Button>}>
      <div className="grid gap-4">{ask==="SETTLE"?<><Field label="Payout method"><NativeSelect value={method} onChange={e=>setMethod(e.target.value)}><option value="BANK">Bank transfer</option><option value="MOMO">Mobile money</option><option value="CASH">Cash</option></NativeSelect></Field><label className="flex gap-2 text-sm"><input type="checkbox" checked={checked} onChange={e=>setChecked(e.target.checked)}/>I have returned this money to the retailer.</label></>:null}
      <Field label={ask==="SETTLE"?"Payout reference":ask==="REJECT"?"Reason":"Review note (optional)"}><Textarea rows={2} value={note} maxLength={ask==="SETTLE"?120:500} onChange={e=>setNote(e.target.value)}/></Field></div>
    </Dialog>
  </article>;
}
