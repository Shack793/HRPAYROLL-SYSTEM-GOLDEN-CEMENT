"use client";

import { Badge, Button, type ColumnDef, DataTable, date, Dialog, Field, Input, money, NativeSelect, PageHeader, relative, Segmented, Textarea } from "@pms/ui";
import { Check, Paperclip, Receipt, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";

type Notice = {
  id: string; order_id: string; order_no: string; customer_id: string; customer_name: string; customer_code: string; amount: string; method: string;
  reference: string; paid_on: string; status: "NEW" | "CONFIRMED" | "NOT_FOUND" | "REVERSED"; raised_name: string; has_slip: boolean; created_at: string;
  receipt_id: string | null; receipt_no: string | null; verified_amount: string | null; checked_name: string | null; check_note: string | null;
};
type Decision = { id: string; status: "CONFIRMED" | "NOT_FOUND"; verifiedAmount?: string; receiptMethod?: string; note?: string };
type Result = { status: string; receipt_no: string | null; order_status: string; credit_message: string | null };

export default function PaymentNotices() {
  const [tracking, setTracking] = React.useState("");
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("NEW"));
  const list = useApi<Notice[]>("/api/v1/sales/payment-notices", { status }, { refetchInterval: 30_000 });
  const [review, setReview] = React.useState<{ notice: Notice; found: boolean } | null>(null);
  const [amount,setAmount] = React.useState("");
  const [method,setMethod] = React.useState("");
  const [note,setNote] = React.useState("");
  const mark = useAction((a: Decision) => api<Result>(`/api/v1/sales/payment-notices/${a.id}`, { body: a }), {
    success: (r) => r.status === "NOT_FOUND" ? "Distributor notified: payment not found" : r.order_status === "CONFIRMED" ? `${r.receipt_no}: order confirmed` : `${r.receipt_no}: payment verified`,
    invalidate: ["/api/v1/sales","/api/v1/receivables","/api/v1/portal","/api/v1/customers","/api/v1/wallets"], onSuccess: () => setReview(null),
  });
  function open(n:Notice,found:boolean){setReview({notice:n,found});setAmount(n.amount);setMethod(n.method==="MOMO"?"":"BANK_TRANSFER");setNote("");}
  const cols = React.useMemo<ColumnDef<Notice, unknown>[]>(() => [
    { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: n } }) => <div><p className="font-medium text-fg">{n.customer_name}</p><p className="text-[11.5px] text-faint">{n.customer_code} · {n.order_no}</p></div> },
    { accessorKey: "amount", header: "Reported", meta: { align: "right" }, cell: ({ row: { original: n } }) => <div className="text-right"><span className="font-semibold tabular">{money(n.amount)}</span>{n.verified_amount ? <p className="text-xs text-muted">Verified {money(n.verified_amount)}</p>:null}</div> },
    { accessorKey: "method", header: "Payment", cell: ({ row: { original: n } }) => <div><p>{n.method === "MOMO" ? "Mobile money" : n.method === "BANK_DEPOSIT" ? "Bank deposit" : "Bank transfer"}</p><p className="break-all font-mono text-[11.5px] text-faint">{n.reference}</p></div> },
    { accessorKey: "paid_on", header: "Paid on", cell: ({ row: { original: n } }) => <div><p>{date(n.paid_on)}</p><p className="text-[11.5px] text-faint">Reported {relative(n.created_at)} · {n.raised_name}</p></div> },
    { id: "slip", header: "Evidence", cell: ({ row: { original: n } }) => n.has_slip ? <a href={`/api/bff/api/v1/sales/payment-notices/${n.id}/slip`} target="_blank" rel="noopener" className="inline-flex items-center gap-1 text-[12.5px] text-accent hover:underline"><Paperclip className="size-3.5" />View slip</a> : <span className="text-faint">—</span> },
    { id: "act", header: "Verification", cell: ({ row: { original: n } }) => n.receipt_id ? <div className="grid justify-items-end gap-1"><Badge tone={n.status==="REVERSED"?"bad":"good"}>{n.status==="REVERSED"?"Reversed":"Verified"}</Badge><Link className="inline-flex items-center gap-1 text-xs text-accent hover:underline" href={`/receivables/receipts?open=${n.receipt_id}`}><Receipt className="size-3.5" />{n.receipt_no}</Link>{n.checked_name?<span className="text-xs text-muted">{n.checked_name}</span>:null}</div> : <div className="flex flex-wrap justify-end gap-1.5"><Button size="sm" variant="primary" disabled={mark.isPending} onClick={() => open(n,true)}><Check />{n.status==="CONFIRMED"?"Complete verification":n.status==="NOT_FOUND"?"Check again":"Confirm"}</Button>{n.status!=="NOT_FOUND"?<Button size="sm" variant="ghost" disabled={mark.isPending} onClick={() => open(n,false)}><X />Not found</Button>:<span className="text-xs text-muted">{n.check_note??"Not found"}</span>}</div> },
  ], [mark.isPending]);
  const invalid = !review || (review.found ? !method || !Number.isFinite(Number(amount)) || Number(amount)<=0 || (Number(amount)!==Number(review.notice.amount)&&!note.trim()) : !note.trim());
  return <>
    <PageHeader eyebrow="Receivables" title="Payment notices" />
    <Segmented className="mb-4" value={status} onChange={setStatus} options={[{ value: "NEW", label: "To check" }, { value: "CONFIRMED", label: "Confirmed" }, { value: "NOT_FOUND", label: "Not found" }, { value: "REVERSED", label: "Reversed" }, { value: "ALL", label: "All" }]} />
    <Field label="Track payment" className="mb-4"><Input value={tracking} onChange={e => setTracking(e.target.value)} placeholder="Payment reference, receipt number or order" /></Field>
    <DataTable columns={cols} data={list.data?.filter(n => `${n.reference} ${n.receipt_no ?? ""} ${n.order_no}`.toLowerCase().includes(tracking.trim().toLowerCase()))} loading={list.isLoading} getRowId={(n) => n.id} empty="No payment notices here." />
    <Dialog open={!!review} onOpenChange={o=>!o&&!mark.isPending&&setReview(null)} title={review?.found?"Verify payment":"Payment not found"}
      description={review?.found?"Confirm against the bank or provider statement. An existing matching receipt will be reused.":"Tell the distributor what needs checking."}
      footer={<><Button disabled={mark.isPending} onClick={()=>setReview(null)}>Cancel</Button><Button variant="primary" disabled={invalid} loading={mark.isPending} onClick={()=>review&&mark.mutate({id:review.notice.id,status:review.found?"CONFIRMED":"NOT_FOUND",verifiedAmount:review.found?amount:undefined,receiptMethod:review.found?method:undefined,note:note.trim()||undefined})}>{review?.found?"Verify & post receipt":"Notify distributor"}</Button></>}>
      {review?<div className="grid gap-4"><div className="rounded-xl border border-border bg-surface-2 p-4"><p className="font-semibold">{review.notice.customer_name}</p><p className="text-sm text-muted">{review.notice.order_no} · {money(review.notice.amount)} reported</p><p className="break-all font-mono text-xs">{review.notice.reference}</p></div>
        {review.found?<><Field label="Amount received"><Input type="number" min="0.01" step="0.01" value={amount} onChange={e=>setAmount(e.target.value)} disabled={mark.isPending} /></Field><Field label="Received through"><NativeSelect value={method} onChange={e=>setMethod(e.target.value)} disabled={mark.isPending}>{review.notice.method==="MOMO"?<><option value="">Choose provider</option><option value="MTN_MOMO">MTN MoMo</option><option value="TELECEL_CASH">Telecel Cash</option><option value="AT_MONEY">AT Money</option></>:<option value="BANK_TRANSFER">Bank transfer / deposit</option>}</NativeSelect></Field></>:null}
        <Field label={review.found?"Verification note":"Reason"}><Textarea maxLength={1000} value={note} onChange={e=>setNote(e.target.value)} disabled={mark.isPending} /></Field>
      </div>:null}
    </Dialog>
  </>;
}
