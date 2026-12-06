"use client";
import { Button, Dialog, Field, Input, NativeSelect, Sheet, Textarea, toNumber } from "@pms/ui";
import * as React from "react";
import { FilePreviews, uploadEvidence } from "@/components/portal/claim-media";
import { api, useAction } from "@/lib/api";
import { BILLING, TERMS, type BillingOverview, type BillingSettings, type RetailerInvoice, type RetailerPayment, type Terms, type TradeAccount } from "@/lib/retailer-billing";
import { accraToday } from "@/lib/stock";

const REFRESH=[BILLING,"/api/v1/portal/retailer-orders"];

export function PaymentDialog({ open, onClose, owner, accounts, invoices, retailer, invoice }: {
  open:boolean; onClose:()=>void; owner:boolean; accounts:TradeAccount[]; invoices:RetailerInvoice[]; retailer?:string; invoice?:RetailerInvoice;
}) {
  const [who,setWho]=React.useState(retailer??"");const [invoiceId,setInvoice]=React.useState(invoice?.id??"");const [amount,setAmount]=React.useState("");
  const [method,setMethod]=React.useState("BANK");const [reference,setReference]=React.useState("");const [day,setDay]=React.useState(accraToday());const [note,setNote]=React.useState("");
  const [files,setFiles]=React.useState<File[]>([]);const [progress,setProgress]=React.useState(0);
  const saved=React.useRef<string|null>(null);const uploaded=React.useRef(0);const key=React.useRef("");
  React.useEffect(()=>{if(open){setWho(retailer??invoice?.retailer_id??"");setInvoice(invoice?.id??"");setAmount(invoice?String(toNumber(invoice.balance)):"");setMethod("BANK");setReference("");setDay(accraToday());setNote("");setFiles([]);saved.current=null;uploaded.current=0;key.current=crypto.randomUUID();setProgress(0);}},[open,retailer,invoice?.id]);
  const list=invoices.filter(i=>i.status!=="VOID"&&toNumber(i.balance)>0&&(!who||i.retailer_id===who));
  const submit=useAction(async()=>{
    if(!saved.current){const p=await api<{id:string}>(`${BILLING}/payments`,{body:{retailerId:who||undefined,invoiceId:invoiceId||null,amount,method,reference:reference.trim()||null,paidOn:day,note:note.trim()||null,requestKey:key.current}});saved.current=p.id;}
    for(let i=uploaded.current;i<files.length;i++){const form=new FormData();form.set("file",files[i]!);await uploadEvidence(`${BILLING}/payments/${saved.current}/files`,form,setProgress);uploaded.current=i+1;}
    if(owner&&method==="CASH")await api(`${BILLING}/payments/${saved.current}/decision`,{body:{approve:true,note:"Cash received in person"}});
    return saved.current;
  },{success:owner&&method==="CASH"?"Cash received. Your retailer's receipt is ready.":"Payment reported. A receipt follows once your distributor confirms it.",invalidate:REFRESH,onSuccess:onClose});
  const disabled=submit.isPending||!!saved.current;
  return <Dialog open={open} onOpenChange={v=>!v&&!submit.isPending&&onClose()} title={owner?"Record a retailer payment":"Report your payment"} description="The money goes directly to the distributor. A reported transfer is checked before it counts as paid."
    footer={<><Button variant="ghost" disabled={submit.isPending} onClick={onClose}>Close</Button><Button variant="primary" loading={submit.isPending} disabled={(!saved.current&&(toNumber(amount)<=0||(!who&&owner)||(method!=="CASH"&&reference.trim().length<3)||!day))} onClick={()=>submit.mutate(undefined)}>{saved.current?"Retry remaining upload":owner&&method==="CASH"?"Record cash received":"Report payment"}</Button></>}>
    <div className="grid gap-4">
      {owner?<Field label="Retailer"><NativeSelect value={who} disabled={disabled} onChange={e=>{setWho(e.target.value);setInvoice("");}}><option value="">Choose a retailer</option>{accounts.map(a=><option value={a.retailer_id} key={a.id}>{a.name} · {a.account_no}</option>)}</NativeSelect></Field>:null}
      <Field label="Apply to invoice"><NativeSelect value={invoiceId} disabled={disabled} onChange={e=>{setInvoice(e.target.value);const i=list.find(x=>x.id===e.target.value);if(i)setAmount(String(toNumber(i.balance)));}}><option value="">Keep as account credit</option>{list.map(i=><option key={i.id} value={i.id}>{i.invoice_no} · GHS {toNumber(i.balance).toFixed(2)} due</option>)}</NativeSelect></Field>
      <div className="grid grid-cols-2 gap-3"><Field label="Amount (GHS)"><Input type="number" min="0.01" step="0.01" value={amount} disabled={disabled} onChange={e=>setAmount(e.target.value)} /></Field><Field label="Paid on"><Input type="date" value={day} max={accraToday()} disabled={disabled} onChange={e=>setDay(e.target.value)} /></Field></div>
      <Field label="Payment method"><NativeSelect value={method} disabled={disabled} onChange={e=>setMethod(e.target.value)}><option value="BANK">Bank transfer</option><option value="MOMO">Mobile money</option>{owner?<option value="CASH">Cash received in person</option>:null}</NativeSelect></Field>
      <Field label={method==="CASH"?"Reference (optional)":"Transaction reference"}><Input value={reference} disabled={disabled} maxLength={120} onChange={e=>setReference(e.target.value)} placeholder="Reference from your bank or mobile money message" /></Field>
      <Field label="Note (optional)"><Textarea rows={2} value={note} disabled={disabled} maxLength={500} onChange={e=>setNote(e.target.value)} /></Field>
      <Field label="Payment evidence (optional)" hint="Up to 5 JPEG, PNG or PDF files, 5 MB each."><Input type="file" multiple accept="image/jpeg,image/png,application/pdf" disabled={disabled} onChange={e=>setFiles(Array.from(e.target.files??[]).slice(0,5))} /></Field>
      <FilePreviews files={files} />
      {submit.isPending&&files.length?<progress className="h-2 w-full" aria-label="Evidence upload" value={progress} max={100} />:null}
      {saved.current&&!submit.isPending?<p className="rounded-xl bg-warn-soft p-3 text-sm text-warn">Your payment report is saved. Retry to finish uploading the evidence; this will not create another payment.</p>:null}
    </div>
  </Dialog>;
}

export function BillingSettingsSheet({ open,onClose,settings }: {open:boolean;onClose:()=>void;settings:BillingSettings}) {
  const [form,setForm]=React.useState<Record<string,string>>({});const [confirmed,setConfirmed]=React.useState(false);
  const wasOpen=React.useRef(false);
  React.useEffect(()=>{if(open&&!wasOpen.current){setForm(Object.fromEntries(Object.entries(settings).map(([k,v])=>[k,String(v??"")])));setConfirmed(false);}wasOpen.current=open;},[open,settings]);
  const set=(k:string,v:string)=>setForm(f=>({...f,[k]:v}));
  const save=useAction(()=>api(`${BILLING}/settings`,{method:"PUT",body:{tradingName:form.trading_name,address:form.address,phone:form.phone,email:form.email,bankName:form.bank_name,bankAccount:form.bank_account,bankHolder:form.bank_holder,momoNetwork:form.momo_network,momoNumber:form.momo_number,momoHolder:form.momo_holder,paymentNote:form.payment_note,defaultTerms:form.default_terms,depositPercent:form.deposit_percent,creditDays:Number(form.credit_days),confirmDestinations:confirmed}}),{success:"Billing details saved. Issued documents keep their original details.",invalidate:REFRESH,onSuccess:onClose});
  const fields=[['trading_name','Trading name'],['address','Business address'],['phone','Phone'],['email','Email'],['bank_name','Bank name'],['bank_account','Bank account number'],['bank_holder','Bank account holder'],['momo_network','Mobile money network'],['momo_number','Mobile money number'],['momo_holder','Mobile money registered name']] as const;
  return <Sheet open={open} onOpenChange={v=>!v&&onClose()} title="Your retailer billing details" subtitle="Your business name, where retailers pay you, and the terms for future invoices." width="max-w-xl"><div className="grid gap-4">
    {fields.map(([key,label])=><Field key={key} label={label}><Input value={form[key]??""} maxLength={key==="address"?400:160} onChange={e=>set(key,e.target.value)} /></Field>)}
    <Field label="Payment instructions"><Textarea rows={2} value={form.payment_note??""} maxLength={500} onChange={e=>set("payment_note",e.target.value)} /></Field>
    <label className="flex items-start gap-2 rounded-xl border border-border p-3 text-sm"><input type="checkbox" checked={confirmed} onChange={e=>setConfirmed(e.target.checked)} className="mt-1 accent-[var(--accent)]" />I confirm that these bank and mobile money destinations belong to my business and the recipient names are correct.</label>
    <Field label="Default terms"><NativeSelect value={form.default_terms??"PREPAID"} onChange={e=>set("default_terms",e.target.value)}>{Object.entries(TERMS).map(([key,t])=><option key={key} value={key}>{t.label}</option>)}</NativeSelect></Field>
    <div className="grid grid-cols-2 gap-3"><Field label="Deposit (%)"><Input type="number" min="0.01" max="100" step="0.01" value={form.deposit_percent??"30"} onChange={e=>set("deposit_percent",e.target.value)} /></Field><Field label="Credit days"><Input type="number" min="0" max="90" value={form.credit_days??"7"} onChange={e=>set("credit_days",e.target.value)} /></Field></div>
    <p className="text-xs text-muted">Credit also requires an individual retailer credit limit. These terms apply to future invoices; issued invoices retain their agreed terms.</p>
    <Button variant="primary" loading={save.isPending} disabled={!!(form.bank_account||form.momo_number)&&!confirmed} onClick={()=>save.mutate(undefined)}>Save billing details</Button>
  </div></Sheet>;
}

export function TermsDialog({account,onClose,defaultTerms}:{account:TradeAccount|null;onClose:()=>void;defaultTerms:Terms}) {
  const [terms,setTerms]=React.useState<Terms>("PREPAID");const [limit,setLimit]=React.useState("0");
  React.useEffect(()=>{if(account){setTerms(account.terms??defaultTerms);setLimit(String(account.credit_limit));}},[account,defaultTerms]);
  const save=useAction(()=>api(`${BILLING}/accounts/${encodeURIComponent(account!.retailer_id)}/terms`,{method:"PUT",body:{terms,creditLimit:limit}}),{success:"Future invoices will use these terms.",invalidate:REFRESH,onSuccess:onClose});
  return <Dialog open={!!account} onOpenChange={v=>!v&&onClose()} title={`Payment terms for ${account?.name??"retailer"}`} footer={<Button variant="primary" loading={save.isPending} disabled={terms==="CREDIT"&&toNumber(limit)<=0} onClick={()=>save.mutate(undefined)}>Save payment terms</Button>}><div className="grid gap-4">
    <Field label="Payment terms"><NativeSelect value={terms} onChange={e=>setTerms(e.target.value as Terms)}>{Object.entries(TERMS).map(([k,t])=><option key={k} value={k}>{t.label}</option>)}</NativeSelect></Field><p className="text-sm text-muted">{TERMS[terms].description}</p>
    <Field label="Credit limit (GHS)"><Input type="number" min="0" step="0.01" value={limit} onChange={e=>setLimit(e.target.value)} /></Field>
    <p className="text-xs text-muted">This is separate from the monthly ordering limit. An overdue invoice blocks further credit handovers.</p>
  </div></Dialog>;
}

export function CorrectionDialog({open,onClose,data,retailer}:{open:boolean;onClose:()=>void;data:BillingOverview;retailer?:string}) {
  const [who,setWho]=React.useState("");const [kind,setKind]=React.useState("CREDIT_NOTE");const [invoice,setInvoice]=React.useState("");const [payment,setPayment]=React.useState("");const [amount,setAmount]=React.useState("");const [reason,setReason]=React.useState("");
  React.useEffect(()=>{if(open){setWho(retailer??"");setKind("CREDIT_NOTE");setInvoice("");setPayment("");setAmount("");setReason("");}},[open,retailer]);
  const account=data.accounts.find(a=>a.retailer_id===who);
  const invoices=data.invoices.filter(i=>i.retailer_id===who&&i.status!=="VOID"&&toNumber(i.total)>toNumber(i.credited));
  const payments=data.payments.filter(p=>p.account_id===account?.id&&p.status==="CONFIRMED");
  const save=useAction(()=>api(`${BILLING}/requests`,{body:{retailerId:who,kind,invoiceId:invoice||null,paymentId:payment||null,amount,reason}}),{success:"Request sent for another account owner's approval.",invalidate:REFRESH,onSuccess:onClose});
  return <Dialog open={open} onOpenChange={v=>!v&&onClose()} title="Request an account adjustment" description="Another account owner must review this. Original payments and documents remain on record."
    footer={<Button variant="primary" loading={save.isPending} disabled={!who||toNumber(amount)<=0||reason.trim().length<3||(kind==="CREDIT_NOTE"&&!invoice)||(kind==="REVERSAL"&&!payment)} onClick={()=>save.mutate(undefined)}>Send for approval</Button>}>
    <div className="grid gap-4"><Field label="Retailer"><NativeSelect value={who} onChange={e=>{setWho(e.target.value);setInvoice("");setPayment("");}}><option value="">Choose a retailer</option>{data.accounts.map(a=><option key={a.id} value={a.retailer_id}>{a.name}</option>)}</NativeSelect></Field>
    <Field label="Adjustment"><NativeSelect value={kind} onChange={e=>{setKind(e.target.value);setAmount("");}}><option value="CREDIT_NOTE">Credit note</option><option value="REFUND">Refund unused credit</option><option value="REVERSAL">Reverse a payment</option></NativeSelect></Field>
    {kind==="CREDIT_NOTE"?<Field label="Invoice"><NativeSelect value={invoice} onChange={e=>setInvoice(e.target.value)}><option value="">Choose an invoice</option>{invoices.map(i=><option key={i.id} value={i.id}>{i.invoice_no}</option>)}</NativeSelect></Field>:null}
    {kind==="REVERSAL"?<Field label="Payment"><NativeSelect value={payment} onChange={e=>{setPayment(e.target.value);setAmount(String(payments.find(p=>p.id===e.target.value)?.amount??""));}}><option value="">Choose a payment</option>{payments.map(p=><option key={p.id} value={p.id}>{p.receipt_no} · GHS {p.amount}</option>)}</NativeSelect></Field>:null}
    {kind==="REFUND"?<p className="rounded-xl bg-accent-soft p-3 text-sm">Unused credit: GHS {toNumber(account?.advance??0).toFixed(2)}. Approval reserves it. Record the payout separately after returning the money.</p>:null}
    <Field label="Amount (GHS)"><Input type="number" min="0.01" step="0.01" value={amount} disabled={kind==="REVERSAL"} onChange={e=>setAmount(e.target.value)} /></Field>
    <Field label="Reason"><Textarea rows={3} value={reason} maxLength={500} onChange={e=>setReason(e.target.value)} /></Field></div>
  </Dialog>;
}

export function AllocateDialog({payment,onClose,invoices}:{payment:RetailerPayment|null;onClose:()=>void;invoices:RetailerInvoice[]}) {
  const [amounts,setAmounts]=React.useState<Record<string,string>>({});React.useEffect(()=>setAmounts({}),[payment?.id]);
  const rows=invoices.filter(i=>i.account_id===payment?.account_id&&i.status!=="VOID"&&toNumber(i.balance)>0);
  const entries=Object.entries(amounts).filter(([,v])=>toNumber(v)>0);
  const save=useAction(()=>api(`${BILLING}/payments/${payment!.id}/allocations`,{body:{allocations:entries.map(([invoiceId,amount])=>({invoiceId,amount}))}}),{success:"Payment allocated. Invoice balances updated.",invalidate:REFRESH,onSuccess:onClose});
  return <Dialog open={!!payment} onOpenChange={v=>!v&&onClose()} title="Apply payment credit" description="Split unused money from this payment across the retailer's invoices. The server checks available credit and every invoice balance."
    footer={<Button variant="primary" loading={save.isPending} disabled={!entries.length} onClick={()=>save.mutate(undefined)}>Apply allocations</Button>}><div className="grid gap-3">
    {rows.length?rows.map(i=><Field key={i.id} label={`${i.invoice_no} · GHS ${toNumber(i.balance).toFixed(2)} due`}><Input type="number" min="0" max={toNumber(i.balance)} step="0.01" value={amounts[i.id]??""} onChange={e=>setAmounts(a=>({...a,[i.id]:e.target.value}))} /></Field>):<p className="text-sm text-muted">No open invoices. The money stays on the retailer's account.</p>}
  </div></Dialog>;
}
