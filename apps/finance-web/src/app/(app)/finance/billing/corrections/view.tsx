"use client";
import { Can } from "@/components/can";

import type { InvoiceList } from "@pms/api-client";
import {
  Button, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, PAYMENT_METHODS,
  paymentMethod, Segmented, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import { HandCoins, Plus, RotateCcw, Search, Undo2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { CreditNoteDialog, WriteOffDialog } from "@/components/invoice-sheet";
import { MoneyInput, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Row = Record<string, string | null>;
type Tab = "credit-notes" | "write-offs" | "refunds";

const linkStop = (e: React.MouseEvent) => e.stopPropagation();
const CN_KIND: Record<string, string> = { PARTIAL: "Part credit", FULL: "Whole invoice", VOID: "Void", RETURN: "Return to stock", REBATE: "Volume rebate" };

export default function CorrectionsPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("credit-notes"));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [pick, setPick] = React.useState<null | "credit" | "writeoff">(null);
  const [invoice, setInvoice] = React.useState<{ id: string; invoiceNo: string | null; balance: string; total: string } | null>(null);
  const [dialog, setDialog] = React.useState<null | "credit" | "writeoff" | "refund">(null);
  const [payout, setPayout] = React.useState<Row | null>(null);
  const list = useApi<Paged<Row>>(`/api/v1/receivables/${tab}`, { status, size: 100 });

  const columns = React.useMemo<ColumnDef<Row, unknown>[]>(() => {
    const who: ColumnDef<Row, unknown> = { id: "who", header: "Requested", cell: ({ row: { original: r } }) => (
      <div><p className="text-fg">{r.requested_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.requested_at ?? r.created_at)}</p></div>
    ) };
    const decided: ColumnDef<Row, unknown> = { id: "decided", header: "Decided", cell: ({ row: { original: r } }) => r.decided_name
      ? <div><p className="text-fg">{r.decided_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.decided_at)}</p></div>
      : <Link href="/finance/approvals" onClick={linkStop} className="text-[12.5px] text-accent hover:underline">Awaiting approval</Link> };
    const customer: ColumnDef<Row, unknown> = { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: r } }) => (
      <Link textOnly href={`/finance/customers/${r.customer_id}`} onClick={linkStop} className="font-medium text-fg hover:text-accent">{r.customer_name}</Link>
    ) };
    const inv: ColumnDef<Row, unknown> = { accessorKey: "invoice_no", header: "Invoice", cell: ({ row: { original: r } }) => (
      <Link textOnly href={`/finance/billing/invoices?open=${r.invoice_id}`} onClick={linkStop} className="font-mono text-[12.5px] text-accent hover:underline">{r.invoice_no}</Link>
    ) };
    const reason: ColumnDef<Row, unknown> = { accessorKey: "reason", header: "Reason", cell: ({ row: { original: r } }) => <p className="max-w-[320px] truncate text-muted" title={r.reason ?? ""}>{r.reason}</p> };
    const st: ColumnDef<Row, unknown> = { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => <StatusBadge status={r.status} /> };
    if (tab === "credit-notes") return [
      { accessorKey: "cn_no", header: "Credit note", cell: ({ row: { original: r } }) => (
        <div><p className="font-mono text-[12.5px] font-medium text-ink">{r.cn_no ?? "—"}</p><p className="text-[11.5px] text-faint">{CN_KIND[r.kind ?? ""] ?? r.kind}</p></div>
      ) },
      customer,
      { accessorKey: "invoice_no", header: "Invoice", cell: ({ row: { original: r } }) => r.invoice_no
        ? <Link textOnly href={`/finance/billing/invoices?open=${r.invoice_id}`} onClick={linkStop} className="font-mono text-[12.5px] text-accent hover:underline">{r.invoice_no}</Link>
        : <span className="text-[12.5px] text-muted">{r.kind === "REBATE" ? "Volume rebate" : "—"}</span> },
      reason, who, decided,
      { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => (
        <div className="grid justify-items-start gap-1"><StatusBadge status={r.status} />
          {r.kind === "RETURN" && r.return_status ? <span className="text-[11.5px] text-faint">{r.return_status === "RECEIVED" ? "Back in store" : "Awaiting the warehouse"}</span> : null}
        </div>
      ) },
      { accessorKey: "total", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
        <div className="text-right"><p className="font-semibold tabular">{money(r.total)}</p>
          <p className="text-[11.5px] text-faint tabular">{toNumber(r.to_account) > 0 ? `${money(r.to_account)} to account` : `tax ${money(r.tax_amount)}`}</p></div>
      ) },
    ];
    if (tab === "write-offs") return [
      { accessorKey: "write_off_no", header: "Write-off", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.write_off_no ?? "—"}</span> },
      customer, inv, reason, who, decided, st,
      { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="font-semibold tabular">{money(r.amount)}</span> },
    ];
    return [
      { accessorKey: "refund_no", header: "Refund", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.refund_no ?? "—"}</span> },
      customer,
      { id: "payee", header: "Pay to", cell: ({ row: { original: r } }) => <div><p className="text-fg">{r.payee_name}</p><p className="text-[11.5px] text-faint">{paymentMethod(r.method)} · {r.payee_account}</p></div> },
      reason, who, decided,
      { id: "paid", header: "Paid out", cell: ({ row: { original: r } }) => r.paid_at ? <div><p className="font-mono text-[12px]">{r.payout_ref}</p><p className="text-[11.5px] text-faint">{date(r.paid_at)}</p></div>
        : r.status === "APPROVED" && can("RECEIPTS_RECORD") ? <Button size="sm" onClick={(e) => { e.stopPropagation(); setPayout(r); }}>Mark paid</Button> : <StatusBadge status={r.status} /> },
      { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="font-semibold tabular">{money(r.amount)}</span> },
    ];
  }, [tab, can]);

  return (
    <>
      <PageHeader title="Corrections"
        actions={<div className="flex gap-2">
          {can("REFUND_REQUEST") ? <Button onClick={() => setDialog("refund")}><HandCoins />Refund</Button> : null}
          {can("WRITE_OFF_REQUEST") ? <Button onClick={() => setPick("writeoff")}><RotateCcw />Write-off</Button> : null}
          {can("CREDIT_NOTE_REQUEST") ? <Button variant="primary" onClick={() => setPick("credit")}><Plus />Credit note</Button> : null}
        </div>} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Number, distributor, invoice or reason" />
        <Segmented value={tab as Tab} onChange={(v) => { setTab(v); setStatus(null); }} options={[
          { value: "credit-notes", label: "Credit notes" }, { value: "write-offs", label: "Write-offs" }, { value: "refunds", label: "Refunds" },
        ]} />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "All" }, { value: "REQUESTED", label: "Awaiting approval" }, { value: "APPROVED", label: "Approved" }, { value: "REJECTED", label: "Rejected" },
        ]} />
      </div>
      <DataTable columns={columns} data={(list.data?.items ?? []).filter((r) => matchesQuery(q, r.cn_no, CN_KIND[r.kind ?? ""], r.write_off_no, r.refund_no, r.customer_name, r.invoice_no, r.reason, r.requested_name, r.payee_name))} loading={list.isLoading} getRowId={(r) => r.id!}
        empty={<EmptyState icon={<Undo2 />} title="Nothing here" />}
        footer={list.data?.items.length ? <div className="text-right text-[13px]">Total <span className="font-semibold tabular">{money(list.data.items.reduce((s, r) => s + toNumber(r.total ?? r.amount), 0))}</span></div> : null} />

      <InvoiceFinder open={pick !== null} title={pick === "credit" ? "Credit note: which invoice?" : "Write-off: which invoice?"}
        onClose={() => setPick(null)} onPick={(i) => { setInvoice(i); setDialog(pick); setPick(null); }} />
      {invoice ? <>
        <Can any={["CREDIT_NOTE_REQUEST"]}><CreditNoteDialog open={dialog === "credit"} onClose={() => setDialog(null)} invoice={invoice} /></Can>
        <Can any={["WRITE_OFF_REQUEST"]}><WriteOffDialog open={dialog === "writeoff"} onClose={() => setDialog(null)} invoice={invoice} /></Can>
      </> : null}
      <RefundDialog open={dialog === "refund"} onClose={() => setDialog(null)} />
      <PayoutDialog refund={payout} onClose={() => setPayout(null)} />
    </>
  );
}

function InvoiceFinder({ open, title, onClose, onPick }: {
  open: boolean; title: string; onClose: () => void; onPick: (i: { id: string; invoiceNo: string | null; balance: string; total: string }) => void;
}) {
  const [q, setQ] = React.useState("");
  const d = React.useDeferredValue(q);
  const res = useApi<InvoiceList>(open ? "/api/v1/billing/invoices" : null, { q: d, size: 8 }, { keepPrevious: true });
  const items = (res.data?.items ?? []).filter((i) => i.status === "ISSUED" || i.status === "PART_PAID");
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={title} description="Only issued invoices with a balance can be corrected.">
      <div className="grid gap-3">
        <div className="relative">
          <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
          <Input autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Invoice number or distributor" className="pl-9" />
        </div>
        <div className="grid gap-1">
          {items.map((i) => (
            <button key={i.id} type="button" onClick={() => onPick({ id: i.id!, invoiceNo: i.invoiceNo ?? null, balance: String(i.balance), total: String(i.total) })}
              className="flex items-center gap-3 rounded-lg px-2.5 py-2 text-left text-[13px] hover:bg-surface-3">
              <span className="w-36 font-mono text-[12px] text-ink">{i.invoiceNo}</span>
              <span className="min-w-0 flex-1 truncate">{i.customerName}</span>
              <span className="tabular text-muted">{money(i.balance)}</span>
            </button>
          ))}
          {!items.length ? <p className="py-6 text-center text-[13px] text-muted">{res.isFetching ? "Searching…" : "No open invoice matches."}</p> : null}
        </div>
      </div>
    </Dialog>
  );
}

function RefundDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [customer, setCustomer] = React.useState<PickedCustomer | null>(null);
  const [amount, setAmount] = React.useState("");
  const [method, setMethod] = React.useState("MTN_MOMO");
  const [payee, setPayee] = React.useState("");
  const [account, setAccount] = React.useState("");
  const [reason, setReason] = React.useState("");
  const credit = useApi<{ credit: string }>(customer ? `/api/v1/receivables/customers/${customer.id}/open-items` : null);
  const m = useAction(() => api("/api/v1/receivables/refunds", { body: { customerId: customer?.id, amount, method, payeeName: payee || customer?.name, payeeAccount: account, reason } }), {
    success: "Refund sent for approval", invalidate: ["/api/v1/receivables", "/api/v1/approvals"],
    onSuccess: () => { onClose(); setCustomer(null); setAmount(""); setReason(""); setAccount(""); setPayee(""); },
  });
  const available = toNumber(credit.data?.credit);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Refund a distributor"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending}
        disabled={!customer || toNumber(amount) <= 0 || toNumber(amount) > available + 0.001 || !account.trim() || reason.trim().length < 5} onClick={() => m.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4">
        <Field label="Distributor"><CustomerPicker value={customer} onChange={setCustomer} autoFocus /></Field>
        {customer ? <p className="-mt-2 text-[12.5px] text-muted">Credit available to refund: <span className="font-semibold text-fg tabular">{money(available)}</span></p> : null}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Amount"><MoneyInput id="rf-amount" value={amount} onChange={setAmount} /></Field>
          <Field label="Pay by"><NativeSelect value={method} onChange={(e) => setMethod(e.target.value)}>
            {PAYMENT_METHODS.filter((p) => p.value !== "CARD").map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}
          </NativeSelect></Field>
          <Field label="Pay to"><Input value={payee} onChange={(e) => setPayee(e.target.value)} placeholder={customer?.name ?? "Name"} /></Field>
          <Field label={method.includes("MOMO") || method.includes("CASH") || method === "AT_MONEY" ? "Wallet number" : "Bank account"}>
            <Input value={account} onChange={(e) => setAccount(e.target.value)} className="font-mono" placeholder={method === "BANK_TRANSFER" ? "Bank, branch and account" : "+233 …"} />
          </Field>
        </div>
        <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Distributor closing its yard; refund the unused prepaid balance" /></Field>
      </div>
    </Dialog>
  );
}

function PayoutDialog({ refund, onClose }: { refund: Row | null; onClose: () => void }) {
  const [ref, setRef] = React.useState("");
  const m = useAction(() => api(`/api/v1/receivables/refunds/${refund?.id}/mark-paid`, { body: { payoutRef: ref, method: refund?.method } }), {
    success: "Refund marked as paid and posted", invalidate: ["/api/v1/receivables"], onSuccess: () => { onClose(); setRef(""); },
  });
  return (
    <Dialog open={!!refund} onOpenChange={(o) => !o && onClose()} title={`Paid ${money(refund?.amount)} to ${refund?.payee_name ?? ""}?`}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!ref.trim()} loading={m.isPending} onClick={() => m.mutate(undefined)}>Mark paid</Button></>}>
      <Field label="Payout reference"><Input autoFocus value={ref} onChange={(e) => setRef(e.target.value)} className="font-mono" /></Field>
    </Dialog>
  );
}
