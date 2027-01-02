"use client";
import { AmountHero, ContextNote, FinanceJourney, FormSection, PayablesHeader, ReferenceTitle } from "@/components/payables/presentation";
import { AccessLink as Link } from "@/components/access-link";
import { Can } from "@/components/can";

import {
  Badge, Button, cn, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, money, Sheet, Skeleton, StatCard, StatusBadge,
  toNumber, Segmented, number } from "@pms/ui";
import { Banknote, CircleCheck, ClipboardCheck, Download, FileText, Layers, Plus, Send, ShieldCheck, Truck } from "lucide-react";
import { useQueryState, parseAsString } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, Section, today, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { DownloadAllVouchers, useVoucherWindow, VoucherButtons, VoucherList, type VoucherRow } from "@/components/payables/vouchers";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Run = { approval_request_id?: string | null; cancellation_reason?: string | null; warnings?: { code: string; message: string }[]; id: string; run_no: string; run_date: string; status: string; total: string; wht_total: string; net_total: string; approved_name: string | null; approved_at: string | null; created_name: string; created_at: string; items: number | Item[]; paid_items?: number };
type Item = { id: string; bill_id: string; supplier_id: string; supplier_name: string; bill_no: string; supplier_invoice_no: string; due_date: string; currency: string; amount: string; wht_amount: string; net_amount: string; status: string; payout_ref: string | null; paid_at: string | null };
type Bill = { in_open_run?: boolean; credit_pending?: boolean; waiting_for_trucks?: string | null; id: string; bill_no: string; supplier_name: string; due_date: string; currency: string; supplier_id: string; balance: string; fx_rate: string; days_overdue: number; status: string };

export default function PaymentRunsPage() {
  const can = useCan();
  const [open, setOpen] = useQueryState("open");
  const [creating, setCreating] = React.useState(false);
  const runs = useApi<Run[]>("/api/v1/payables/runs");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const rows = (runs.data ?? []).filter((r) => (!status || r.status === status) && matchesQuery(q, r.run_no, r.created_name, r.approved_name, r.run_date));

  const columns = React.useMemo<ColumnDef<Run, unknown>[]>(() => [
    { accessorKey: "run_no", header: "Run", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.run_no}</span> },
    { accessorKey: "run_date", header: "Pay on", cell: ({ row: { original: r } }) => <span className="text-muted">{date(r.run_date)}</span> },
    { id: "items", header: "Bills", cell: ({ row: { original: r } }) => <span className="tabular">{r.paid_items ?? 0} of {typeof r.items === "number" ? r.items : r.items.length} paid</span> },
    { accessorKey: "created_name", header: "Prepared by", cell: ({ row: { original: r } }) => <div><p>{r.created_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.created_at)}</p></div> },
    { accessorKey: "approved_name", header: "Approved by", cell: ({ row: { original: r } }) => r.approved_name ? <div><p>{r.approved_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.approved_at)}</p></div> : <span className="text-faint">—</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => <StatusBadge status={r.status} /> },
    { accessorKey: "net_total", header: "Net to pay", meta: { align: "right" }, cell: ({ row: { original: r } }) => <div className="text-right"><p className="font-semibold tabular">{money(r.net_total)}</p><p className="text-[11.5px] text-faint tabular">WHT {money(r.wht_total)}</p></div> },
  ], []);

  return (
    <div className="ap-workspace">
      <PayablesHeader title="Payment runs" icon={ClipboardCheck} description="Prepare with confidence. Approve together. Settle every supplier with a clear reference."
        actions={can("PAYMENT_RUN") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />New payment run</Button> : null} />
      <div className="ap-metrics"><StatCard label="Awaiting signatures" value={runs.isLoading ? null : (runs.data ?? []).filter(r => r.status === "PENDING_APPROVAL").length} sub="Finance manager and executive approval" /><StatCard label="Ready for payment" value={runs.isLoading ? null : (runs.data ?? []).filter(r => ["APPROVED", "PROCESSING"].includes(r.status)).length} sub="Approved runs to settle" /><StatCard label="Completed runs" value={runs.isLoading ? null : (runs.data ?? []).filter(r => r.status === "COMPLETED").length} tone="good" sub="All supplier payments confirmed" /></div>
      <Toolbar className="ap-toolbar">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Run number or who prepared it" />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "All" }, { value: "DRAFT", label: "Drafts" }, { value: "PENDING_APPROVAL", label: "Awaiting approval" },
          { value: "APPROVED", label: "To pay" }, { value: "PROCESSING", label: "Part paid" }, { value: "COMPLETED", label: "Completed" }, { value: "REJECTED", label: "Rejected" }, { value: "CANCELLED", label: "Cancelled" },
        ]} />
      </Toolbar>
      <div className="ap-panel ap-table"><DataTable columns={columns} data={rows} loading={runs.isLoading} onRowClick={(r) => setOpen(r.id)} getRowId={(r) => r.id}
        empty={<EmptyState icon={<ClipboardCheck />} title="No payment runs yet" />} /></div>
      <RunSheet id={open} onClose={() => setOpen(null)} />
      <Can any={["PAYMENT_RUN"]}><NewRun open={creating} onClose={() => setCreating(false)} onCreated={setOpen} /></Can>
    </div>
  );
}

function NewRun({ open, onClose, onCreated }: { open: boolean; onClose: () => void; onCreated: (id: string) => void }) {
  const [runDate, setRunDate] = React.useState(today(1));
  const [dueBy, setDueBy] = React.useState(today(14));
  const [picked, setPicked] = React.useState<Set<string>>(new Set());
  const bills = useApi<Bill[]>(open ? "/api/v1/payables/bills" : null);
  const advances = useApi<{ supplier_id: string; currency: string; open_amount: string; supplier_name: string }[]>(open ? "/api/v1/payables/advances" : null, { status: "PAID" });
  const payable = (bills.data ?? []).filter((b) => (b.status === "POSTED" || b.status === "PART_PAID") && toNumber(b.balance) > 0 && !b.in_open_run && !b.credit_pending && !b.waiting_for_trucks);
  const waiting = (bills.data ?? []).filter((b) => (b.status === "POSTED" || b.status === "PART_PAID") && toNumber(b.balance) > 0 && !!b.waiting_for_trucks);
  React.useEffect(() => { if (open) setPicked(new Set(payable.filter((b) => b.due_date.slice(0, 10) <= dueBy).map((b) => b.id))); /* eslint-disable-next-line react-hooks/exhaustive-deps */ }, [open, dueBy, bills.data]);
  const base = payable.filter((b) => picked.has(b.id)).reduce((s, b) => s + toNumber(b.balance) * toNumber(b.fx_rate || 1), 0);
  const m = useAction(() => api<{ id: string }>("/api/v1/payables/runs", { body: { runDate, dueBy, billIds: [...picked] } }), {
    success: "Payment run prepared", invalidate: ["/api/v1/payables"], onSuccess: (r) => { onClose(); onCreated(r.id); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="ap-modal max-w-4xl" title="New payment run" description="Choose the bills, review the total and prepare the batch for two signatures."
      footer={<><span className="mr-auto self-center text-[13px] text-muted">{number(picked.size)} bills · about <span className="font-semibold text-fg tabular">{money(base)}</span> before WHT</span>
        <Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!picked.size} loading={m.isPending} onClick={() => m.mutate(undefined)}>Prepare run</Button></>}>
      <div className="grid gap-4">
        {(advances.data ?? []).filter(a => toNumber(a.open_amount) > 0 && payable.some(b => picked.has(b.id) && b.supplier_id === a.supplier_id && b.currency === a.currency)).map((a,i) => <ContextNote key={i} title={`${a.supplier_name} has an unapplied advance`} tone="warn" icon={Banknote}>{a.currency} {money(a.open_amount, { symbol: false })} is still available. Review it before preparing the run.</ContextNote>)}
        <FormSection number="01" title="Payment schedule"><div className="grid gap-4 sm:grid-cols-2">
          <Field label="Pay on"><Input type="date" value={runDate} min={today()} onChange={(e) => setRunDate(e.target.value)} /></Field>
          <Field label="Include bills due by"><Input type="date" value={dueBy} onChange={(e) => setDueBy(e.target.value)} /></Field>
        </div>
        </FormSection><FormSection number="02" title="Select supplier bills" description="Posted bills with an outstanding balance are available here. Bills in another active run or awaiting a supplier credit approval become available once that is resolved."><div className="max-h-[360px] overflow-y-auto rounded-xl border border-border scrollbar-thin">
          {payable.map((b) => (
            <label key={b.id} className={cn("flex items-center gap-3 border-b border-border px-3 py-2.5 text-[13px] last:border-0", picked.has(b.id) && "bg-accent-soft/35")}>
              <input type="checkbox" checked={picked.has(b.id)} onChange={(e) => setPicked((s) => { const n = new Set(s); if (e.target.checked) n.add(b.id); else n.delete(b.id); return n; })} className="size-4 accent-[var(--accent)]" />
              <span className="w-32 font-mono text-[12px]">{b.bill_no}</span>
              <span className="min-w-0 flex-1 truncate">{b.supplier_name}</span>
              <span className={b.days_overdue > 0 ? "text-bad" : "text-muted"}>due {date(b.due_date)}</span>
              <span className="w-40 text-right font-medium tabular">{b.currency} {money(b.balance, { symbol: false })}</span>
            </label>
          ))}
          {!payable.length ? <p className="py-8 text-center text-[13px] text-muted">No approved bills are waiting to be paid.</p> : null}
        </div></FormSection>{waiting.length ? <ContextNote title={`${waiting.length} bill${waiting.length === 1 ? "" : "s"} waiting for trucks`} tone="warn" icon={Truck}>{waiting.map((b) => <p key={b.id}><span className="font-mono">{b.bill_no}</span>: {b.waiting_for_trucks}</p>)}</ContextNote> : null}<ContextNote title="Two people, one approved run" icon={ShieldCheck}>The finance manager and executive sign the run before supplier payments can be confirmed.</ContextNote>
      </div>
    </Dialog>
  );
}

function RunSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const { data: r } = useApi<Run>(id ? `/api/v1/payables/runs/${id}` : null);
  const [paying, setPaying] = React.useState<Item | null>(null);
  const [cancelling, setCancelling] = React.useState(false);
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { setPaying(null); setCancelling(false); setReason(""); }, [id]);
  const cancel = useAction(() => api(`/api/v1/payables/runs/${id}/cancel`, { method: "POST", body: { reason } }), {
    success: "Draft run cancelled. Its bills are available again.", invalidate: ["/api/v1/payables"], onSuccess: () => setCancelling(false),
  });
  const submit = useAction(() => api(`/api/v1/payables/runs/${id}/submit`, { method: "POST" }), { success: "Sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"] });
  const items = Array.isArray(r?.items) ? r.items : [];
  const payable = r && (r.status === "APPROVED" || r.status === "PROCESSING");
  const vouchers = useApi<VoucherRow[]>(r ? `/api/v1/payables/runs/${r.id}/vouchers` : null);
  const bySupplier = React.useMemo(() => new Map((vouchers.data ?? []).map((v) => [v.supplier_id, v])), [vouchers.data]);
  const win = useVoucherWindow((vouchers.data ?? []).map((v) => `voucher:${v.id}`));
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" className="ap-sheet op-detail-sheet"
      title={r ? <ReferenceTitle kind="Supplier payment run" reference={r.run_no} /> : "Payment run"}
      subtitle={r ? `Pay on ${date(r.run_date)} · prepared by ${r.created_name}` : null}
      actions={<>{r ? <StatusBadge status={r.status} /> : null}{r?.status === "DRAFT" && can("PAYMENT_RUN") ? <Button size="sm" variant="primary" loading={submit.isPending} onClick={() => submit.mutate(undefined)}><Send />Submit for approval</Button> : null}{r?.status === "DRAFT" && can("PAYMENT_RUN") ? <Button size="sm" onClick={() => setCancelling(true)}>Cancel draft</Button> : null}{r && (vouchers.data?.length ?? 0) > 0 ? <a className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border bg-surface px-2.5 text-[12.5px] font-semibold text-fg hover:border-accent hover:text-accent-ink" href={`/api/bff/api/v1/payables/runs/${r.id}/vouchers.pdf`} target="_blank" rel="noreferrer"><FileText className="size-3.5" />Payment vouchers</a> : null}</>}>
      {!r ? <Skeleton className="h-64" /> : (
        <div className="ap-detail">
          <AmountHero label="Net payment total" amount={money(r.net_total)} caption={`Scheduled for ${date(r.run_date)}`} icon={Banknote} progress={items.length ? items.filter(i => i.status === "PAID").length / items.length * 100 : 0} progressLabel="bills paid" stats={[{ label: "Gross bills", value: money(r.total) }, { label: "Withholding", value: money(r.wht_total) }, { label: "Supplier bills", value: items.length }]} />
          <FinanceJourney steps={["Prepared", "Signatures", "Payment", "Completed"]} current={r.status === "DRAFT" ? 1 : r.status === "PENDING_APPROVAL" ? 1 : r.status === "COMPLETED" ? 4 : r.status === "REJECTED" ? 1 : 2} held={r.status === "REJECTED"} />
          <ContextNote title={payable ? "Approved — ready to pay suppliers" : r.status === "COMPLETED" ? "Every payment confirmed" : r.status === "DRAFT" ? "Review the batch before submitting" : r.status === "CANCELLED" ? "Payment run cancelled" : r.status === "REJECTED" ? "Payment run rejected" : "Waiting for both signatures"} tone={payable || r.status === "COMPLETED" ? "good" : r.status === "REJECTED" ? "bad" : "accent"} icon={ShieldCheck}>{payable ? `Approved by ${r.approved_name}. Confirm each actual transfer with its bank reference.` : r.status === "COMPLETED" ? "Payments and withholding are recorded in the ledger." : ["CANCELLED", "REJECTED"].includes(r.status) ? "No further payments can be made from this run. Review its bills before preparing a replacement." : "The finance manager and executive must sign before payments are released."}</ContextNote>
          {!!r.warnings?.length ? <ContextNote title="Review unapplied supplier advances" tone="warn" icon={Banknote}><ul className="grid gap-1">{r.warnings.map((w,i) => <li key={i}>{w.message}</li>)}</ul></ContextNote> : null}
          {r.status === "PENDING_APPROVAL" && r.approval_request_id ? <Link className="text-sm font-medium text-accent hover:underline" href={`/finance/approvals?open=${r.approval_request_id}`}>Open approval request →</Link> : null}
          {r.status === "CANCELLED" ? <ContextNote title="Draft cancelled" tone="neutral">{r.cancellation_reason} Its bills can be included in a new run.</ContextNote> : null}
          <Facts items={[["Prepared by", r.created_name], ["Pay on", date(r.run_date)], ["Approved by", r.approved_name ?? "Awaiting approval"]]} />
          <Section title="Payment vouchers" actions={(vouchers.data?.length ?? 0) > 1 ? <DownloadAllVouchers runId={r.id} /> : null}>
            {!payable && r.status !== "COMPLETED" && !["CANCELLED", "REJECTED"].includes(r.status) ? <p className="mb-2 text-[12.5px] text-warn">Not an authority to pay until the run is approved.</p> : null}
            <VoucherList rows={vouchers.data ?? []} loading={vouchers.isLoading} empty="No supplier in this run." onDetails={win.open} />
          </Section>
          <Section title="Payments in this run">
          <MiniTable rows={items} cols={[
            { h: "Supplier", c: (i) => <div><p className="font-medium">{i.supplier_name}</p><p className="font-mono text-[11.5px] text-faint">{i.bill_no} · {i.supplier_invoice_no}</p></div> },
            { h: "Due", c: (i) => <span className="text-muted">{date(i.due_date)}</span> },
            { h: "WHT", right: true, c: (i) => money(i.wht_amount, { symbol: false }) },
            { h: "Net", right: true, c: (i) => <span className="font-medium">{i.currency} {money(i.net_amount, { symbol: false })}</span> },
            { h: "Voucher", c: (i) => { const v = bySupplier.get(i.supplier_id); return v ? <VoucherButtons v={v} pack={false} compact /> : <span className="text-faint">—</span>; } },
            { h: "", c: (i) => i.status === "PAID" ? <span className="inline-flex items-center gap-1 text-[12.5px] text-good"><CircleCheck className="size-4" /><span className="font-mono">{i.payout_ref}</span></span>
              : payable && can("PAYMENT_RUN") ? <Button size="sm" variant="soft" onClick={() => setPaying(i)}>Mark paid</Button> : <Badge tone="neutral">{i.status === "PENDING" ? "To pay" : i.status}</Badge> },
          ]} /></Section>
        </div>
      )}
      {cancelling ? <Dialog open onOpenChange={setCancelling} title="Cancel draft payment run" description="This releases its bills for a new run and keeps this batch in the audit history."
        footer={<><Button onClick={() => setCancelling(false)}>Back</Button><Button variant="primary" disabled={!reason.trim()} loading={cancel.isPending} onClick={() => cancel.mutate(undefined)}>Cancel draft</Button></>}><Field label="Reason"><Input value={reason} maxLength={500} onChange={e => setReason(e.target.value)} /></Field></Dialog> : null}
      <Can any={["PAYMENT_RUN"]}><PayDialog item={paying} onClose={() => setPaying(null)} /></Can>
      {win.element}
    </Sheet>
  );
}

function PayDialog({ item, onClose }: { item: Item | null; onClose: () => void }) {
  const [ref, setRef] = React.useState("");
  const m = useAction(() => api(`/api/v1/payables/runs/items/${item?.id}/mark-paid`, { body: { reference: ref } }), {
    success: "Payment posted", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => { onClose(); setRef(""); },
  });
  return (
    <Dialog className="ap-modal" open={!!item} onOpenChange={(o) => !o && onClose()} title={`Paid ${item?.currency ?? ""} ${money(item?.net_amount, { symbol: false })} to ${item?.supplier_name ?? ""}?`}
      description={item?.currency !== "GHS" ? "Uses today’s exchange rate; differences post as exchange gains or losses." : "Bank or mobile money reference required."}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!ref.trim()} loading={m.isPending} onClick={() => m.mutate(undefined)}>Confirm payment</Button></>}>
      <div className="grid gap-5"><AmountHero label={item?.bill_no ?? "Supplier payment"} amount={`${item?.currency ?? "GHS"} ${money(item?.net_amount, { symbol: false })}`} caption={item?.supplier_name} icon={Banknote} /><Field label="Payment reference number"><Input autoFocus value={ref} onChange={(e) => setRef(e.target.value)} className="font-mono" /></Field></div>
    </Dialog>
  );
}
