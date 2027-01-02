"use client";

import * as React from "react";
import { Banknote, ChevronRight, CircleCheck, FileText, HandCoins, Landmark, Layers, Plus, ShieldCheck, Undo2 } from "lucide-react";
import { Button, DataTable, date, Dialog, EmptyState, Field, Input, money, NativeSelect, Segmented, Sheet, Skeleton, StatCard, StatusBadge, Textarea, toNumber, type ColumnDef } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import { AccessLink as Link } from "@/components/access-link";
import { AmountHero, ContextNote, FinanceJourney, FormSection, PayablesHeader, ReferenceTitle } from "@/components/payables/presentation";
import { Facts, MiniTable, SearchBox, Section, matchesQuery } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { useVoucherWindow, VoucherList, type VoucherRow } from "@/components/payables/vouchers";
import type { Supplier } from "@/lib/types";

type Advance = { id: string; advance_no: string; supplier_name: string; currency: string; amount: string; open_amount: string; applied_total: string; status: string; purpose: string; paid_ref?: string; po_ref?: string; approved_name?: string; created_name?: string; created_at?: string; paid_at?: string; applications?: { bill_id: string; bill_no: string; amount: string; applied_at: string }[] };
type Credit = { id: string; note_no: string; supplier_name: string; bill_id: string; bill_no: string; supplier_credit_ref: string; currency: string; total: string; status: string; reason?: string; note_date?: string; created_name?: string; net_amount?: string; tax_amount?: string; approved_name?: string };

export default function AdvancesPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("advances"));
  const [open, setOpen] = useQueryState("open");
  const [supplierFilter] = useQueryState("supplier", parseAsString.withDefault(""));
  const [q, setQ] = React.useState("");
  const [creating, setCreating] = React.useState(false);
  const [paying, setPaying] = React.useState<Advance | null>(null);
  const [reference, setReference] = React.useState("");
  const [supplierId, setSupplierId] = React.useState("");
  const [amount, setAmount] = React.useState("");
  const [purpose, setPurpose] = React.useState("");
  const [poRef, setPoRef] = React.useState("");
  const suppliers = useApi<Supplier[]>("/api/v1/payables/suppliers");
  const advances = useApi<Advance[]>("/api/v1/payables/advances", { supplierId: supplierFilter });
  const credits = useApi<Credit[]>("/api/v1/payables/debit-notes", { supplierId: supplierFilter });
  const supplier = suppliers.data?.find(s => s.id === supplierId);
  const create = useAction(() => api("/api/v1/payables/advances", { body: { supplierId, currency: supplier?.currency, amount, purpose, poRef: poRef || null } }), {
    success: "Advance sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"],
    onSuccess: () => { setCreating(false); setAmount(""); setPurpose(""); setPoRef(""); },
  });
  const pay = useAction(() => api(`/api/v1/payables/advances/${paying?.id}/mark-paid`, { body: { reference } }), {
    success: "Advance payment posted", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => { setPaying(null); setReference(""); },
  });
  const columns: ColumnDef<Advance, unknown>[] = [
    { accessorKey: "advance_no", header: "Advance", cell: ({ row: { original: a } }) => <div><p className="font-mono text-[12px] font-semibold text-ink">{a.advance_no}</p><p className="mt-1 max-w-64 truncate text-[11.5px] text-faint">{a.purpose}</p></div> },
    { accessorKey: "supplier_name", header: "Supplier", cell: ({ row: { original: a } }) => <span className="font-medium">{a.supplier_name}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: a } }) => <StatusBadge status={a.status} /> },
    { accessorKey: "amount", header: "Original", meta: { align: "right" }, cell: ({ row: { original: a } }) => <span className="tabular text-muted">{a.currency} {money(a.amount, { symbol: false })}</span> },
    { accessorKey: "open_amount", header: "Unapplied", meta: { align: "right" }, cell: ({ row: { original: a } }) => <span className="tabular font-semibold text-ink">{a.currency} {money(a.open_amount, { symbol: false })}</span> },
    { id: "payment", header: "", cell: ({ row: { original: a } }) => a.status === "APPROVED" && can("PAYMENT_RUN") ? <Button size="sm" variant="soft" onClick={e => { e.stopPropagation(); setReference(""); setPaying(a); }}><Banknote />Mark paid</Button> : <ChevronRight className="size-4 text-faint" /> },
  ];
  const creditColumns: ColumnDef<Credit, unknown>[] = [
    { accessorKey: "note_no", header: "Credit note", cell: ({ row: { original: n } }) => <div><p className="font-mono text-[12px] font-semibold text-ink">{n.note_no}</p><p className="mt-1 text-[11.5px] text-faint">Their ref {n.supplier_credit_ref}</p></div> },
    { accessorKey: "supplier_name", header: "Supplier" }, { accessorKey: "bill_no", header: "Original bill", cell: ({ row: { original: n } }) => <span className="font-mono text-[12px] text-muted">{n.bill_no}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: n } }) => <StatusBadge status={n.status} /> },
    { accessorKey: "total", header: "Credit amount", meta: { align: "right" }, cell: ({ row: { original: n } }) => <span className="tabular font-semibold text-ink">{n.currency} {money(n.total, { symbol: false })}</span> },
  ];
  const creditTab = tab === "credits";
  return <div className="ap-workspace">
    <PayablesHeader title="Advances and credits" icon={HandCoins} description="Money paid ahead, adjustments received and the balances still to apply." actions={can("PAYABLES_EDIT") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />Request advance</Button> : null} />
    <div className="ap-metrics">
      <StatCard label="Open advances" value={advances.isLoading ? null : (advances.data ?? []).filter(a => a.status === "PAID" && toNumber(a.open_amount) > 0).length} tone="violet" sub="Paid and available to apply to bills" />
      <StatCard label="Awaiting approval" value={advances.isLoading || credits.isLoading ? null : [...(advances.data ?? []), ...(credits.data ?? [])].filter(a => a.status === "PENDING_APPROVAL").length} sub="Advances and credit notes with the manager" />
      <StatCard label="Ready to pay" value={advances.isLoading ? null : (advances.data ?? []).filter(a => a.status === "APPROVED").length} sub="Approved advances awaiting transfer" />
    </div>
    <div className="ap-split"><div className="ap-stack">
      <div className="ap-toolbar"><Segmented value={creditTab ? "credits" : "advances"} onChange={v => { setTab(v); setOpen(null); }} options={[{ value: "advances", label: "Supplier advances", count: advances.data?.length }, { value: "credits", label: "Credit notes", count: credits.data?.length }]} /><SearchBox value={q} onChange={setQ} placeholder="Reference, supplier or purpose" /></div>
      {(creditTab ? credits.error : advances.error) ? <ContextNote title="Could not load records" tone="bad">{(creditTab ? credits.error : advances.error)?.message}</ContextNote> : null}
      <div className="ap-panel ap-table">{creditTab ? <DataTable columns={creditColumns} data={(credits.data ?? []).filter(n => matchesQuery(q, n.note_no, n.supplier_name, n.supplier_credit_ref, n.bill_no))} loading={credits.isLoading} onRowClick={n => setOpen(n.id)} getRowId={n => n.id} empty={<EmptyState icon={<Undo2 />} title="No supplier credit notes" description="Credits recorded against bills will appear here." />} /> : <DataTable columns={columns} data={(advances.data ?? []).filter(a => matchesQuery(q, a.advance_no, a.supplier_name, a.purpose))} loading={advances.isLoading} onRowClick={a => setOpen(a.id)} getRowId={a => a.id} empty={<EmptyState icon={<HandCoins />} title="No supplier advances" description="Request an advance when a supplier needs a deposit before invoicing." />} />}</div>
    </div><aside className="ap-stack">
      <div className="ap-side-note"><ShieldCheck /><h3>A clear approval trail</h3><p>Every advance and supplier credit note goes to the finance manager before it affects settlement.</p><FinanceJourney steps={["Request", "Approve", "Pay", "Apply"]} current={0} /></div>
      <ContextNote title="Keep withholding covered" icon={Landmark}>Advance applications leave the withholding balance available for the final payment.</ContextNote>
      <div className="ap-side-note"><Undo2 /><h3>Recording a credit?</h3><p>Open the original supplier bill to record its credit note. The adjustment stays linked to the invoice it corrects.</p><Link href="/finance/payables/bills" className="mt-4 inline-flex items-center gap-1 text-[12px] font-semibold text-accent-ink">Go to supplier bills<ChevronRight className="size-3.5" /></Link></div>
    </aside></div>
    <AdvanceDetail id={open} credit={creditTab} onClose={() => setOpen(null)} onPay={a => { setReference(""); setPaying(a); }} />
    <Dialog className="ap-modal max-w-xl" open={creating} onOpenChange={setCreating} title="Request a supplier advance" description="A deposit today, ready to offset against a future bill." footer={<><Button onClick={() => setCreating(false)}>Cancel</Button><Button variant="primary" loading={create.isPending} disabled={!supplierId || !(Number(amount) > 0) || purpose.trim().length < 3} onClick={() => create.mutate(undefined)}><ShieldCheck />Send for approval</Button></>}>
      <div className="grid gap-5"><FormSection number="01" title="Supplier and amount"><Field label="Supplier"><NativeSelect value={supplierId} onChange={e => setSupplierId(e.target.value)}><option value="">Choose…</option>{(suppliers.data ?? []).filter(s => s.status === "ACTIVE").map(s => <option key={s.id} value={s.id}>{s.name} ({s.currency})</option>)}</NativeSelect></Field><Field label={`Amount (${supplier?.currency ?? "GHS"})`}><Input className="h-12 text-right text-[22px] font-semibold tabular" type="number" min="0.01" step="0.01" placeholder="0.00" value={amount} onChange={e => setAmount(e.target.value)} /></Field></FormSection>
      <FormSection number="02" title="What the advance covers"><Field label="PO reference"><Input placeholder="Optional purchase order reference" value={poRef} onChange={e => setPoRef(e.target.value)} /></Field><Field label="Purpose"><Textarea rows={3} placeholder="For example, the deposit securing the next packaging order" value={purpose} onChange={e => setPurpose(e.target.value)} /></Field></FormSection><ContextNote title="Finance manager approval" icon={ShieldCheck}>Once approved, record the transfer reference to make the advance available.</ContextNote></div>
    </Dialog>
    <Dialog className="ap-modal" open={!!paying} onOpenChange={o => !o && setPaying(null)} title="Confirm advance payment" description="Record the transfer after the money has been sent." footer={<><Button onClick={() => setPaying(null)}>Cancel</Button><Button variant="primary" loading={pay.isPending} disabled={!reference.trim()} onClick={() => pay.mutate(undefined)}><CircleCheck />Confirm payment</Button></>}>
      <div className="grid gap-5"><AmountHero label={paying?.advance_no ?? "Advance"} amount={`${paying?.currency ?? "GHS"} ${money(paying?.amount, { symbol: false })}`} caption={paying?.supplier_name} icon={Banknote} /><Field label="Bank or transfer reference"><Input value={reference} onChange={e => setReference(e.target.value)} placeholder="The reference on your bank confirmation" /></Field></div>
    </Dialog>
  </div>;
}

function AdvanceDetail({ id, credit, onClose, onPay }: { id: string | null; credit: boolean; onClose: () => void; onPay: (a: Advance) => void }) {
  const can = useCan();
  const a = useApi<Advance>(id && !credit ? `/api/v1/payables/advances/${id}` : null);
  const n = useApi<Credit>(id && credit ? `/api/v1/payables/debit-notes/${id}` : null);
  const record = credit ? n.data : a.data;
  const ref = credit ? n.data?.note_no : a.data?.advance_no;
  const voucher = useApi<VoucherRow>(id && !credit ? `/api/v1/payables/advances/${id}/voucher` : null);
  const win = useVoucherWindow();
  return <Sheet open={!!id} onOpenChange={o => !o && onClose()} width="max-w-2xl" className="ap-sheet op-detail-sheet" title={ref ? <ReferenceTitle kind={credit ? "Supplier credit note" : "Supplier advance"} reference={ref} /> : "Record details"} subtitle={record?.supplier_name} actions={record ? <><StatusBadge status={record.status} />{a.data?.status === "APPROVED" && can("PAYMENT_RUN") ? <Button size="sm" variant="primary" onClick={() => onPay(a.data!)}><Banknote />Mark paid</Button> : null}</> : null}>
    {(credit ? n.error : a.error) ? <ContextNote title="Could not load record" tone="bad">{(credit ? n.error : a.error)?.message}</ContextNote> : !record ? <div className="grid gap-4"><Skeleton className="h-44 rounded-2xl" /><Skeleton className="h-32 rounded-2xl" /></div> : <div className="ap-detail">
      {credit && n.data ? <><AmountHero label="Supplier credit" amount={`${n.data.currency} ${money(n.data.total, { symbol: false })}`} caption={`Against bill ${n.data.bill_no}`} icon={Undo2} stats={[{ label: "Before tax", value: money(n.data.net_amount, { symbol: false }) }, { label: "Tax adjustment", value: money(n.data.tax_amount, { symbol: false }) }, { label: "Reference", value: n.data.supplier_credit_ref }]} /><ContextNote title={n.data.status === "POSTED" ? "Credit posted to the supplier account" : n.data.status === "PENDING_APPROVAL" ? "With the finance manager" : n.data.status === "WAITING_BILL" ? "Waiting for the original bill to post" : "Credit note status"} tone={n.data.status === "POSTED" ? "good" : "neutral"} icon={ShieldCheck}>{n.data.reason}</ContextNote><Facts cols={2} items={[["Supplier reference", n.data.supplier_credit_ref], ["Recorded", date(n.data.note_date)], ["Entered by", n.data.created_name], ["Approved by", n.data.approved_name]]} /><Link href={`/finance/payables/bills?open=${n.data.bill_id}`} className="gt-action justify-self-start">Open original bill<ChevronRight className="size-3.5" /></Link></> : a.data ? <>
      <AmountHero label={a.data.status === "PAID" || a.data.status === "CLOSED" ? "Available to apply" : "Advance requested"} amount={`${a.data.currency} ${money(a.data.status === "PAID" || a.data.status === "CLOSED" ? a.data.open_amount : a.data.amount, { symbol: false })}`} caption={a.data.purpose} icon={HandCoins} progress={toNumber(a.data.amount) ? toNumber(a.data.applied_total) / toNumber(a.data.amount) * 100 : 0} progressLabel="applied" stats={[{ label: "Original advance", value: money(a.data.amount, { symbol: false }) }, { label: "Applied to bills", value: money(a.data.applied_total, { symbol: false }) }, { label: "Currency", value: a.data.currency }]} />
      <FinanceJourney steps={["Requested", "Approved", "Paid", "Applied"]} current={a.data.status === "PENDING_APPROVAL" ? 1 : a.data.status === "APPROVED" ? 2 : a.data.status === "PAID" ? 3 : a.data.status === "CLOSED" ? 4 : 0} held={a.data.status === "REJECTED"} />
      <ContextNote title={a.data.status === "PAID" ? "Apply from a supplier bill" : a.data.status === "APPROVED" ? "Approved and ready for payment" : a.data.status === "CLOSED" ? "Advance fully applied" : a.data.status === "REJECTED" ? "Advance request rejected" : "Awaiting finance manager approval"} icon={a.data.status === "PAID" ? HandCoins : ShieldCheck} tone={a.data.status === "PAID" || a.data.status === "CLOSED" ? "good" : "accent"}>{a.data.status === "PAID" ? "Open a posted bill in the same supplier and currency to use the remaining balance." : a.data.purpose}</ContextNote>
      <Facts cols={2} items={[["PO reference", a.data.po_ref], ["Requested by", a.data.created_name], ["Approved by", a.data.approved_name], ["Transfer reference", a.data.paid_ref], ["Requested", date(a.data.created_at)], ["Paid", date(a.data.paid_at)]]} />
      <Section title="Payment voucher">
        {a.data.status === "PENDING_APPROVAL" ? <p className="mb-2 text-[12.5px] text-warn">Not an authority to pay until the advance is approved.</p> : null}
        <VoucherList rows={voucher.data ? [voucher.data] : []} loading={voucher.isLoading} empty="No voucher for this advance." onDetails={win.open} />
      </Section>
      <Section title="Applied to bills"><MiniTable rows={a.data.applications} empty="This advance has not been applied to a bill yet." cols={[{ h: "Bill", c: r => <Link textOnly href={`/finance/payables/bills?open=${r.bill_id}`} className="font-mono text-accent-ink">{r.bill_no}</Link> }, { h: "Applied", c: r => date(r.applied_at) }, { h: "Amount", right: true, c: r => money(r.amount, { symbol: false }) }]} /></Section></> : null}
    </div>}
    {win.element}
  </Sheet>;
}
