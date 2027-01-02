"use client";
import { AmountHero, ContextNote, FinanceJourney, FormSection, PayablesHeader, ReferenceTitle } from "@/components/payables/presentation";
import { BillDocuments, type BillDocument } from "@/components/payables/bill-documents";
import { FilesBlock } from "../../../procurement/parts";
import type { Invoice } from "@/lib/procurement";
import { Can } from "@/components/can";

import type { Account, TaxCode } from "@pms/api-client";
import {
  Badge, Button, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, money, NativeSelect, Segmented, Sheet,
  Skeleton, StatCard, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import { Banknote, CheckCheck, CircleAlert, FileCheck2, Plus, ScrollText, Send, ShieldCheck, Trash2, Truck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, Section, today, Toolbar, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { useVoucherWindow, VoucherList, type VoucherRow } from "@/components/payables/vouchers";
import type { Supplier } from "@/lib/types";

type Bill = {
  files?: BillDocument[]; supplier_checks?: { code: string; level: string; message: string }[];
  id: string; bill_no: string; supplier_invoice_no: string; supplier_id: string; supplier_name: string; bill_date: string; due_date: string; currency: string;
  fx_rate: string; subtotal: string; tax_total: string; total: string; wht_amount: string; paid_total: string; balance?: string; base_total?: string;
  credited_total?: string; hold_reason?: string; release_ref?: string; void_reason?: string;
  debit_notes?: { note_no: string; supplier_credit_ref: string; total: string; status: string }[];
  advances_available?: { id: string; advance_no: string; open_amount: string }[];
  advance_applications?: { advance_no: string; amount: string }[];
  landed?: { grn_no: string; method: string; base_amount: string; to_stock?: string; to_cost_of_sales?: string }[];
  status: string; match_status: string; match_notes: string | null; po_ref: string | null; created_name: string; created_at: string; days_overdue?: number;
  /** Set while a truck on the bill's purchase order isn't offloaded and confirmed: no approval or payment until it clears. */
  waiting_for_trucks?: string | null; waiting_since?: string | null;
  approval_request_id?: string | null; in_open_run?: boolean; credit_pending?: boolean; approved_name?: string | null; approved_at?: string | null; wht_rate?: string; notes?: string | null; relief_licence_no?: string | null; posted_entry_id?: string | null;
  lines?: { line_no: number; description: string; account_code: string; grn_no: string | null; sku: string | null; quantity: string; unit_price: string; net_amount: string; tax_code: string; tax_amount: string; withhold?: boolean; ppv?: string; fx_difference?: string; landed_method?: string }[];
  taxes?: { component: string; rate: string; amount: string }[];
  payments?: { run_id?: string; run_no?: string; run_status?: string; run_date?: string; status?: string; payout_ref?: string; amount?: string; net_amount?: string; paid_at?: string }[];
};

const MATCH: Record<string, { label: string; tone: "good" | "warn" | "neutral" | "bad" }> = {
  MATCHED: { label: "Matches GRN", tone: "good" }, VARIANCE: { label: "Differs from GRN", tone: "warn" }, NO_GRN: { label: "No GRN found", tone: "bad" }, NOT_REQUIRED: { label: "No match needed", tone: "neutral" },
};

export default function BillsPage() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [supplier, setSupplier] = useQueryState("supplier", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open");
  const [creating, setCreating] = React.useState(false);
  const suppliers = useApi<Supplier[]>("/api/v1/payables/suppliers");
  const bills = useApi<Bill[]>("/api/v1/payables/bills", { status, supplierId: supplier });

  const columns = React.useMemo<ColumnDef<Bill, unknown>[]>(() => [
    { accessorKey: "bill_no", header: "Bill", cell: ({ row: { original: b } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{b.bill_no}</p><p className="font-mono text-[11.5px] text-faint">{b.supplier_invoice_no}</p></div> },
    { accessorKey: "supplier_name", header: "Supplier", cell: ({ row: { original: b } }) => <span className="font-medium text-fg">{b.supplier_name}</span> },
    { accessorKey: "due_date", header: "Due", cell: ({ row: { original: b } }) => <span className={(b.days_overdue ?? 0) > 0 && toNumber(b.balance) > 0 ? "font-medium text-bad" : "text-muted"}>{date(b.due_date)}</span> },
    { accessorKey: "match_status", header: "Three-way match", cell: ({ row: { original: b } }) => { const m = MATCH[b.match_status] ?? MATCH.NOT_REQUIRED; return <span title={b.match_notes ?? ""}><Badge tone={m.tone}>{m.label}</Badge></span>; } },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: b } }) => <div className="grid justify-items-start gap-1"><StatusBadge status={b.status} />{b.waiting_for_trucks ? <span title={b.waiting_for_trucks}><Badge tone="warn"><Truck className="size-3" />Waiting for trucks</Badge></span> : null}</div> },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: b } }) => (
      <div className="text-right"><p className="tabular">{b.currency} {money(b.total, { symbol: false })}</p>{b.currency !== "GHS" ? <p className="text-[11.5px] text-faint tabular">{money(b.base_total)}</p> : null}</div>
    ) },
    { accessorKey: "balance", header: "To pay", meta: { align: "right" }, cell: ({ row: { original: b } }) => <span className="font-semibold tabular">{b.currency} {money(b.balance, { symbol: false })}</span>, sortingFn: (a, b) => toNumber(a.original.balance) - toNumber(b.original.balance) },
  ], []);

  return (
    <div className="ap-workspace">
      <PayablesHeader title="Supplier bills" icon={ScrollText} description="From a matched receipt to a settled account. Every bill, exception and payment in one place."
        actions={can("PAYABLES_EDIT") ? <><Link href="/finance/payables/purchase-invoices" className="text-sm font-medium text-accent">From a purchase order</Link><Button variant="primary" onClick={() => setCreating(true)}><Plus />Enter a bill</Button></> : null} />
      <div className="ap-metrics">
        <StatCard label="Open balance · GHS equivalent" money value={bills.isLoading ? null : (bills.data ?? []).filter(b => ["POSTED", "PART_PAID"].includes(b.status)).reduce((n, b) => n + toNumber(b.balance) * toNumber(b.fx_rate || 1), 0)} sub="Posted bills in this view" />
        <StatCard label="On hold" value={bills.isLoading ? null : (bills.data ?? []).filter(b => b.status === "ON_HOLD").length} tone="warn" sub="Resolve the difference before approval" />
        <StatCard label="Awaiting approval" value={bills.isLoading ? null : (bills.data ?? []).filter(b => b.status === "PENDING_APPROVAL").length} sub="With the finance manager" />
      </div>
      <Toolbar className="ap-toolbar">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Bill, their invoice, supplier or PO" />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "All" }, { value: "DRAFT", label: "Drafts" }, { value: "ON_HOLD", label: "On hold" }, { value: "VOID", label: "Void" }, { value: "PENDING_APPROVAL", label: "Awaiting approval" }, { value: "POSTED", label: "To pay" }, { value: "PART_PAID", label: "Part paid" }, { value: "PAID", label: "Paid" },
        ]} />
        <NativeSelect value={supplier} onChange={(e) => setSupplier(e.target.value || null)} className="h-9 w-64" aria-label="Supplier">
          <option value="">Every supplier</option>{(suppliers.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
        </NativeSelect>
      </Toolbar>
      <div className="ap-panel ap-table"><DataTable columns={columns} data={(bills.data ?? []).filter((b) => matchesQuery(q, b.bill_no, b.supplier_invoice_no, b.supplier_name, b.po_ref))} loading={bills.isLoading} onRowClick={(b) => setOpen(b.id)} getRowId={(b) => b.id}
        empty={<EmptyState icon={<ScrollText />} title="No bills here" />}
        footer={bills.data?.length ? <div className="text-right text-[13px]">GH₵ equivalent to pay <span className="font-semibold tabular">{money(bills.data.reduce((s, b) => s + toNumber(b.balance) * toNumber(b.fx_rate || 1), 0))}</span></div> : null} /></div>
      <BillSheet id={open} onClose={() => setOpen(null)} />
      <Can any={["PAYABLES_EDIT"]}><BillDialog open={creating} onClose={() => setCreating(false)} suppliers={suppliers.data ?? []} onCreated={(id) => setOpen(id)} /></Can>
    </div>
  );
}

function BillSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const [action, setAction] = React.useState<string | null>(null);
  React.useEffect(() => setAction(null), [id]);
  const { data: b } = useApi<Bill>(id ? `/api/v1/payables/bills/${id}` : null);
  const source = useApi<Invoice | null>(id ? `/api/v1/procurement/invoices/by-bill/${id}` : null);
  const vouchers = useApi<VoucherRow[]>(id ? `/api/v1/payables/bills/${id}/vouchers` : null);
  const win = useVoucherWindow((vouchers.data ?? []).map((v) => `voucher:${v.id}`));
  const submit = useAction(() => api(`/api/v1/payables/bills/${id}/submit`, { method: "POST" }), { success: "Sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"] });
  const m = b ? MATCH[b.match_status] ?? MATCH.NOT_REQUIRED : null;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" className="ap-sheet op-detail-sheet"
      title={b ? <ReferenceTitle kind="Supplier bill" reference={b.bill_no} /> : "Bill"}
      subtitle={b ? `${b.supplier_name} · their invoice ${b.supplier_invoice_no}` : null}
      actions={<>{b ? <StatusBadge status={b.status} /> : null}{b?.status === "DRAFT" && !b.waiting_for_trucks && can("PAYABLES_EDIT") ? <Button size="sm" variant="primary" loading={submit.isPending} onClick={() => submit.mutate(undefined)}><Send />Submit for approval</Button> : null}</>}>
      {!b ? <Skeleton className="h-64" /> : (
        <div className="ap-detail">
          <AmountHero label={b.status === "VOID" || b.status === "REJECTED" ? "Bill total" : "Remaining to pay"} amount={<>{b.currency} {money(b.status === "VOID" || b.status === "REJECTED" ? b.total : Math.max(0, toNumber(b.total) - toNumber(b.paid_total) - toNumber(b.credited_total)), { symbol: false })}</>} icon={Banknote}
            caption={<>{b.supplier_name} · invoice {b.supplier_invoice_no}</>}
            progress={toNumber(b.total) > 0 ? (toNumber(b.paid_total) + toNumber(b.credited_total)) / toNumber(b.total) * 100 : 0}
            stats={[{ label: "Invoice total", value: `${b.currency} ${money(b.total, { symbol: false })}` }, { label: "Paid / applied", value: money(b.paid_total, { symbol: false }) }, { label: "Credited", value: money(b.credited_total, { symbol: false }) }]} />
          {source.data ? <ContextNote title="Procurement source" icon={FileCheck2}><Link className="text-accent hover:underline" href={`/finance/payables/purchase-invoices?tab=recorded&open=${source.data.id}`}>{source.data.poNo} · invoice {source.data.invoiceNo}</Link>{source.data.deliveryAppointments?.map(a => <Link key={a.id} className="mt-2 block text-accent hover:underline" href={`/procurement/delivery-appointments?open=${a.id}`}>{a.appointmentNo} · {a.vehicleReg} · {a.ticketNo ?? a.grnNo}</Link>)}<FilesBlock subjectType="INVOICE" subjectId={source.data.id} files={undefined} manage={false} /></ContextNote> : null}
          <FinanceJourney steps={["Captured", "Matched", "Approval", "Settlement"]} current={b.status === "ON_HOLD" ? 1 : b.status === "DRAFT" ? 1 : b.status === "PENDING_APPROVAL" ? 2 : b.status === "PAID" ? 4 : ["POSTED", "PART_PAID"].includes(b.status) ? 3 : 0} held={b.status === "ON_HOLD"} />
          {b.waiting_for_trucks ? <ContextNote title="Waiting for trucks" tone="warn" icon={Truck}><p>{b.waiting_for_trucks}</p><p className="mt-1.5">{b.status === "DRAFT" ? "It goes to the finance manager by itself once every truck is in." : "No approval or payment until every truck is in."}</p></ContextNote> : null}
          {b.status === "ON_HOLD" ? <ContextNote title="Resolve the matching difference" tone="warn" icon={CircleAlert}>
            <p>{b.hold_reason ?? b.match_notes}</p><div className="mt-3 flex flex-wrap gap-2">
              {can("PAYABLES_EDIT") ? <><Button size="sm" onClick={() => setAction("void")}>Corrected invoice</Button><Button size="sm" onClick={() => setAction("release-credit-note")}>Supplier credit note</Button></> : null}
              {can("PAYABLES_MANAGE") ? <Button size="sm" onClick={() => setAction("release")}>Accept PO amendment</Button> : null}
            </div></ContextNote> : b.status === "PENDING_APPROVAL" ? <ContextNote title="With the finance manager" icon={ShieldCheck}>The bill posts to the ledger once approved.{b.approval_request_id ? <Link className="mt-2 block font-medium text-accent hover:underline" href={`/finance/approvals?open=${b.approval_request_id}`}>Open approval request →</Link> : null}</ContextNote> : ["POSTED", "PART_PAID"].includes(b.status) ? <SettlementNote b={b} /> : b.status === "VOID" ? <ContextNote title="Voided for a corrected invoice" tone="neutral">{b.void_reason}{source.data ? <Link className="mt-2 block font-medium text-accent hover:underline" href={`/finance/payables/purchase-invoices?tab=recorded&open=${source.data.id}`}>Release deliveries for a corrected invoice →</Link> : null}</ContextNote> : b.status === "REJECTED" ? <ContextNote title="Bill rejected" tone="bad">Review the approval decision before entering a replacement.{source.data ? <Link className="mt-2 block font-medium text-accent hover:underline" href={`/finance/payables/purchase-invoices?tab=recorded&open=${source.data.id}`}>Release deliveries for a corrected invoice →</Link> : null}</ContextNote> : b.status === "PAID" ? <ContextNote title="Account settled" icon={CheckCheck} tone="good">Payments and credits cover this supplier invoice.</ContextNote> : <ContextNote title="Review, then send for approval" icon={FileCheck2}>Check the invoice lines, receipt references and tax treatment before submitting.</ContextNote>}
          {m && b.match_status !== "NOT_REQUIRED" && b.status !== "ON_HOLD" ? <div className="flex items-center gap-2 px-1 text-[12px] text-muted"><FileCheck2 className="size-4 text-accent" />{m.label}{b.match_notes ? ` · ${b.match_notes}` : ""}</div> : null}
          {b.status === "DRAFT" && can("PAYABLES_EDIT") ? <Button className="justify-self-start" variant="ghost" onClick={() => setAction("void")}><Trash2 />Void draft</Button> : null}
          {b.release_ref ? <p className="text-sm text-muted">Hold resolved: {b.release_ref}</p> : null}
          <Facts items={[["Bill date", date(b.bill_date)], ["Due", date(b.due_date)], ["PO", b.po_ref ?? "—"], ...(b.relief_licence_no ? [["Relief licence", b.relief_licence_no] as [string, string]] : []), ["Withholding", `${b.currency} ${money(b.wht_amount, { symbol: false })}`], ["Entered by", b.created_name], ["Approved by", b.approved_name ? `${b.approved_name}, ${dateTime(b.approved_at)}` : "—"], ["Ledger", b.posted_entry_id ? <Link key="l" href={`/finance/ledger/journals?open=${b.posted_entry_id}`} className="text-accent hover:underline">View entry</Link> : "Not posted"]]} />
          {!!b.supplier_checks?.length ? <ContextNote title="Supplier details to review" tone="warn" icon={CircleAlert}><ul className="grid gap-1">{b.supplier_checks.map(w => <li key={w.code}>{w.message}</li>)}</ul></ContextNote> : null}
          <BillDocuments billId={b.id} status={b.status} files={b.files} />
          <Section title="Lines">
            <MiniTable rows={b.lines} cols={[
              { h: "Description", c: (l) => <div><p>{l.description}</p>{l.grn_no ? <p className="font-mono text-[11.5px] text-faint">{l.grn_no}</p> : null}</div> },
              { h: "Account", c: (l) => <span className="font-mono text-[12px]">{l.account_code}</span> },
              { h: "Qty", right: true, c: (l) => toNumber(l.quantity).toLocaleString("en-GH") },
              { h: "Price", right: true, c: (l) => money(l.unit_price, { symbol: false }) },
              { h: "Net", right: true, c: (l) => money(l.net_amount, { symbol: false }) },
              { h: "WHT", c: (l) => l.withhold === false ? "Excluded" : "Applies" },
              { h: "PPV (GHS)", right: true, c: (l) => money(l.ppv) },
              { h: "FX (GHS)", right: true, c: (l) => money(l.fx_difference) },
              { h: "Tax", right: true, c: (l) => <span title={l.tax_code}>{money(l.tax_amount, { symbol: false })}</span> },
            ]} />
            <div className="ml-auto grid w-full max-w-xs gap-1.5 text-[13px]">
              <div className="flex justify-between"><span className="text-muted">Net</span><span className="tabular">{money(b.subtotal, { symbol: false })}</span></div>
              {(b.taxes ?? []).map((t) => <div key={t.component} className="flex justify-between text-muted"><span>{t.component} {toNumber(t.rate).toFixed(1)}% (input)</span><span className="tabular">{money(t.amount, { symbol: false })}</span></div>)}
              <div className="flex justify-between border-t border-border pt-2 text-[15px] font-semibold text-ink"><span>Total</span><span className="tabular">{b.currency} {money(b.total, { symbol: false })}</span></div>
            </div>
          </Section>
          {b.landed?.length ? <Section title="Landed cost allocations"><MiniTable rows={b.landed} cols={[{ h: "GRN", c: (l) => l.grn_no }, { h: "Basis", c: (l) => l.method }, { h: "Total (GHS)", right: true, c: (l) => money(l.base_amount) }, { h: "To inventory", right: true, c: (l) => l.to_stock == null ? "At posting" : money(l.to_stock) }, { h: "To cost of sales", right: true, c: (l) => l.to_cost_of_sales == null ? "At posting" : money(l.to_cost_of_sales) }]} /></Section> : null}
          <Section title="Supplier credit notes" actions={can("PAYABLES_EDIT") && ["POSTED", "PART_PAID"].includes(b.status) ? <Button size="sm" onClick={() => setAction("debit-notes")}>Record credit note</Button> : null}>
            <MiniTable rows={b.debit_notes} cols={[{ h: "Note", c: (n) => n.note_no }, { h: "Reference", c: (n) => n.supplier_credit_ref }, { h: "Status", c: (n) => <StatusBadge status={n.status} /> }, { h: "Total", right: true, c: (n) => money(n.total, { symbol: false }) }]} />
          </Section>
          <Section title="Advances applied" actions={can("PAYABLES_EDIT") && ["POSTED", "PART_PAID"].includes(b.status) && !!b.advances_available?.length ? <Button size="sm" onClick={() => setAction("apply-advance")}>Apply advance</Button> : null}>
            <MiniTable rows={b.advance_applications} cols={[{ h: "Advance", c: (a) => a.advance_no }, { h: "Applied", right: true, c: (a) => money(a.amount, { symbol: false }) }]} />
          </Section>
          {vouchers.data?.length ? <Section title="Payment vouchers"><VoucherList rows={vouchers.data} onDetails={win.open} /></Section> : null}
          {b.notes ? <Section title="Notes"><p className="text-[13.5px]">{b.notes}</p></Section> : null}
        </div>
      )}
      {win.element}
      {b ? <BillAction key={`${id}-${action}`} bill={b} action={action} onClose={() => setAction(null)} /> : null}
    </Sheet>
  );
}

type OpenGrn = { id: string; grn_no: string; received_on: string; lines: string; billed: boolean; voided_at: string | null; ticket_no: string | null };
function grnLines(g: OpenGrn): { description: string; sku?: string; quantity: string | number; uom: string }[] {
  try { return JSON.parse(g.lines); } catch { return []; }
}

type LineForm = { description: string; accountCode: string; grnNo: string; sku: string; quantity: string; unitPrice: string; taxCode: string; withhold: boolean; landedMethod: string; landedGrns: string };
const blankLine = (account = ""): LineForm => ({ description: "", accountCode: account, grnNo: "", sku: "", quantity: "1", unitPrice: "", taxCode: "STD", withhold: true, landedMethod: "", landedGrns: "" });

function BillDialog({ open, onClose, suppliers, onCreated }: { open: boolean; onClose: () => void; suppliers: Supplier[]; onCreated: (id: string) => void }) {
  const [supplierId, setSupplierId] = React.useState("");
  const [ref, setRef] = React.useState("");
  const [billDate, setBillDate] = React.useState(today());
  const [fx, setFx] = React.useState("");
  const [po, setPo] = React.useState("");
  const [notes, setNotes] = React.useState("");
  const [licence, setLicence] = React.useState("");
  const [lines, setLines] = React.useState<LineForm[]>([blankLine()]);
  const taxes = useApi<TaxCode[]>(open ? "/api/v1/pricing/tax-codes" : null);
  const accounts = useApi<Account[]>(open ? "/api/v1/ledger/accounts" : null);
  const s = suppliers.find((x) => x.id === supplierId);
  const received = useApi<OpenGrn[]>(open && supplierId ? "/api/v1/payables/goods-received" : null, { supplierId });
  const openGrns = (received.data ?? []).filter((g) => !g.voided_at);
  /** Picking a GRN fills in what was received, so the bill is matched against what the weighbridge or the store counted. */
  const pickGrn = (i: number, v: string) => {
    const g = openGrns.find((x) => x.grn_no === v.trim());
    const got = g ? grnLines(g) : [];
    setLines((ls) => ls.map((l, j) => j !== i ? l : !got.length ? { ...l, grnNo: v } : {
      ...l, grnNo: v, sku: got.length === 1 ? got[0].sku ?? "" : "", quantity: String(got.reduce((sum, x) => sum + toNumber(x.quantity), 0)), description: l.description || got[0].description,
    }));
  };
  React.useEffect(() => { if (s) setLines((ls) => ls.map((l) => ({ ...l, accountCode: l.accountCode || s.default_expense_account || "" , taxCode: s.vat_registered ? l.taxCode : "EXEMPT" }))); }, [s]);
  const net = lines.reduce((sum, l) => sum + toNumber(l.quantity) * toNumber(l.unitPrice), 0);
  /** Import relief lines carry no VAT or levies, so the bill keeps the GRA licence they rely on. */
  const relieved = lines.some((l) => l.taxCode === "RELIEF");
  const set = (i: number, k: keyof LineForm, v: string | boolean) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, [k]: v } : l)));

  const create = (submit: boolean) => api<{ id: string; status: string }>("/api/v1/payables/bills", {
    body: {
      supplierId, supplierInvoiceNo: ref, billDate, dueDate: null, currency: s?.currency ?? "GHS", fxRate: s && s.currency !== "GHS" ? fx : null, poRef: po || null, notes: notes || null,
      reliefLicenceNo: relieved ? licence.trim() || null : null,
      lines: lines.filter((l) => l.description && toNumber(l.unitPrice) > 0).map((l) => ({ description: l.description, accountCode: l.accountCode, grnNo: l.landedMethod ? null : l.grnNo || null, sku: l.sku || null, quantity: l.quantity, unitPrice: l.unitPrice, taxCode: l.taxCode, withhold: l.withhold, landedMethod: l.landedMethod || null, landedGrnNos: l.landedMethod ? l.landedGrns.split(",").map((x) => x.trim()).filter(Boolean) : [] })),
    },
  }).then(async (b) => { if (submit && b.status === "DRAFT") await api(`/api/v1/payables/bills/${b.id}/submit`, { method: "POST" }); return b; });
  const save = useAction((submit: boolean) => create(submit), {
    success: (b, submit) => b.status === "ON_HOLD" ? "Bill saved on hold: resolve the matching difference" : submit ? "Bill entered and sent for approval" : "Bill saved as draft", invalidate: ["/api/v1/payables", "/api/v1/approvals"],
    onSuccess: (b) => { onClose(); onCreated(b.id); setLines([blankLine()]); setRef(""); setPo(""); setNotes(""); setLicence(""); },
  });
  const valid = supplierId && ref.trim() && lines.some((l) => l.description && toNumber(l.unitPrice) > 0 && l.accountCode) && (!s || s.currency === "GHS" || toNumber(fx) > 0) && (!relieved || licence.trim().length >= 3);
  const postable = (accounts.data ?? []).filter((a) => a.isActive && !a.isControl && (a.type === "EXPENSE" || a.type === "ASSET"));

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="ap-modal max-w-5xl" title="Enter a supplier bill" description="Capture the invoice, match the receipt and prepare it for approval."
      footer={<>
        <span className="mr-auto self-center text-[13px] text-muted">Net <span className="font-semibold text-fg tabular">{s?.currency ?? "GHS"} {money(net, { symbol: false })}</span> before tax</span>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!valid} loading={save.isPending && save.variables === false} onClick={() => save.mutate(false)}>Save draft</Button>
        <Button variant="primary" disabled={!valid} loading={save.isPending && save.variables === true} onClick={() => save.mutate(true)}><Send />Save and submit</Button>
      </>}>
      <div className="grid gap-5">
        <FormSection number="01" title="Invoice details" description="The supplier’s reference, invoice date and purchase order."><div className="grid gap-4 sm:grid-cols-4">
          <Field label="Supplier" className="sm:col-span-2"><NativeSelect value={supplierId} onChange={(e) => setSupplierId(e.target.value)} autoFocus>
            <option value="">Choose…</option>{suppliers.filter((x) => x.status === "ACTIVE").map((x) => <option key={x.id} value={x.id}>{x.name} ({x.currency})</option>)}
          </NativeSelect></Field>
          <Field label="Their invoice no."><Input value={ref} onChange={(e) => setRef(e.target.value)} className="font-mono" /></Field>
          <Field label="Bill date"><Input type="date" value={billDate} onChange={(e) => setBillDate(e.target.value)} /></Field>
          {s && s.currency !== "GHS" ? <Field label={`GH₵ per ${s.currency}`}><Input value={fx} inputMode="decimal" onChange={(e) => setFx(e.target.value)} placeholder="e.g. 11.6018" /></Field> : null}
          <Field label="PO reference"><Input value={po} onChange={(e) => setPo(e.target.value)} className="font-mono" /></Field>
          {relieved ? <Field label="GRA relief licence no."><Input value={licence} onChange={(e) => setLicence(e.target.value)} className="font-mono" /></Field> : null}
        </div>
        </FormSection>
        {!!s?.checks?.length ? <ContextNote title="Supplier details to review" tone="warn" icon={CircleAlert}><ul className="grid gap-1">{s.checks.map(w => <li key={w.code}>{w.message}</li>)}</ul></ContextNote> : null}
        {openGrns.length ? (
          <datalist id="open-grns">
            {openGrns.map((g) => { const got = grnLines(g); const q = got.reduce((sum, x) => sum + toNumber(x.quantity), 0);
              return <option key={g.id} value={g.grn_no}>{`${got[0]?.uom === "TONNE" ? `${q.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t` : q.toLocaleString("en-GH")} received ${date(g.received_on)}${g.ticket_no ? " · weighbridge" : ""}`}</option>; })}
          </datalist>
        ) : null}
        <FormSection number="02" title="Invoice lines" description="Give each cost room to be reviewed. Receipt matching and allocations are available on every line.">
          <div className="grid gap-4">{lines.map((l, i) => <div key={i} className="ap-bill-line">
            <div className="ap-bill-line-heading"><span className="ap-eyebrow">Line {String(i + 1).padStart(2, "0")}</span><div className="ml-auto flex items-center gap-3"><span className="text-[13px] font-semibold tabular text-ink">{s?.currency ?? "GHS"} {money(toNumber(l.quantity) * toNumber(l.unitPrice), { symbol: false })}</span><Button size="icon-sm" variant="ghost" aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1} onClick={() => setLines(ls => ls.filter((_, j) => j !== i))}><Trash2 /></Button></div></div>
            <div className="grid gap-4 p-4 sm:grid-cols-2">
              <Field label="Description"><Input value={l.description} onChange={e => set(i, "description", e.target.value)} placeholder="What the supplier has invoiced" /></Field>
              <Field label="Account"><NativeSelect value={l.accountCode} onChange={e => set(i, "accountCode", e.target.value)}><option value="">Choose account…</option>{postable.map(a => <option key={a.code} value={a.code}>{a.code} · {a.name}</option>)}</NativeSelect></Field>
              <div className="grid gap-4 sm:col-span-2 sm:grid-cols-3">
                <Field label="Quantity"><Input value={l.quantity} inputMode="decimal" onChange={e => set(i, "quantity", e.target.value)} className="text-right tabular" /></Field>
                <Field label={`Unit price (${s?.currency ?? "GHS"})`}><Input value={l.unitPrice} inputMode="decimal" placeholder="0.00" onChange={e => set(i, "unitPrice", e.target.value)} className="text-right tabular" /></Field>
                <Field label="Tax code"><NativeSelect value={l.taxCode} onChange={e => set(i, "taxCode", e.target.value)}>{(taxes.data ?? []).map(t => <option key={t.code} value={t.code}>{t.code}</option>)}</NativeSelect></Field>
              </div>
              <label className="ap-withhold sm:col-span-2"><input aria-label={`Withhold on line ${i + 1}`} type="checkbox" checked={l.withhold} onChange={e => set(i, "withhold", e.target.checked)} /><span><strong>Apply withholding to this line</strong><small>Clear for duties or other amounts excluded from withholding.</small></span></label>
              <details className="ap-line-options sm:col-span-2" open={!!l.grnNo || !!l.landedMethod}><summary>Receipt matching &amp; landed cost<span className="text-faint">Optional details</span></summary><div className="grid gap-4 p-4 sm:grid-cols-2">
                <Field label="Goods received note"><Input value={l.grnNo} list={openGrns.length ? "open-grns" : undefined} onChange={e => pickGrn(i, e.target.value)} placeholder="Pick or enter a GRN" className="font-mono" disabled={!!l.landedMethod} /></Field>
                <Field label="Material code"><Input aria-label={`Material code for line ${i + 1}`} value={l.sku} onChange={e => set(i, "sku", e.target.value)} placeholder="From the receipt" className="font-mono" disabled={!!l.landedMethod} /></Field>
                <Field label="Landed cost basis"><NativeSelect aria-label={`Landed cost basis for line ${i + 1}`} value={l.landedMethod} onChange={e => set(i, "landedMethod", e.target.value)}><option value="">No allocation</option><option value="VALUE">By receipt value</option><option value="WEIGHT">By weight / tonnage</option><option value="QUANTITY">By quantity</option></NativeSelect></Field>
                {l.landedMethod ? <Field label="Allocate over receipts"><Input aria-label={`Landed cost receipts for line ${i + 1}`} placeholder="GRN-001, GRN-002" value={l.landedGrns} onChange={e => set(i, "landedGrns", e.target.value)} /></Field> : null}
              </div></details>
            </div>
          </div>)}</div>
          <Button className="justify-self-start" onClick={() => setLines(ls => [...ls, blankLine(s?.default_expense_account ?? "")])}><Plus />Add another line</Button>
        </FormSection>
        <Field label="Notes"><Textarea rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function BillAction({ bill, action, onClose }: { bill: Bill; action: string | null; onClose: () => void }) {
  const [reference, setReference] = React.useState("");
  const [reason, setReason] = React.useState("");
  const [amount, setAmount] = React.useState("");
  const [advanceId, setAdvanceId] = React.useState("");
  const credit = action === "debit-notes" || action === "release-credit-note";
  const titles: Record<string, string> = { void: "Void bill for a corrected invoice", release: "Accept a PO amendment", "release-credit-note": "Release with supplier credit note", "debit-notes": "Record supplier credit note", "apply-advance": "Apply supplier advance" };
  const apply = action === "apply-advance";
  const body = apply ? { advanceId, amount } : credit ? { supplierCreditRef: reference, netAmount: amount, reason, accountCode: null } : action === "release" ? { poAmendmentRef: reference, note: reason } : { reason };
  const save = useAction(() => api(`/api/v1/payables/bills/${bill.id}/${action}`, { body }), {
    success: credit && action === "debit-notes" ? "Credit note sent for approval" : "Bill updated", invalidate: ["/api/v1/payables", "/api/v1/approvals", "/api/v1/ledger"], onSuccess: onClose,
  });
  const valid = apply ? !!advanceId && Number(amount) > 0 : reason.trim().length >= 3 && (action === "void" || !!reference.trim()) && (!credit || Number(amount) > 0);
  return <Dialog className="ap-modal" description={apply ? "Offset an open bill with a paid advance." : credit ? "Keep the supplier’s adjustment linked to the original invoice." : "Record the supporting reference and reason for the audit trail."} open={!!action} onOpenChange={(o) => !o && onClose()} title={titles[action ?? ""] ?? "Bill action"} footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>Confirm</Button></>}>
    <div className="grid gap-4"><ContextNote title={bill.bill_no} icon={ScrollText}>{bill.supplier_name} · {bill.currency} {money(bill.total, { symbol: false })}</ContextNote>
      {apply ? <Field label="Paid advance"><NativeSelect value={advanceId} onChange={(e) => setAdvanceId(e.target.value)}><option value="">Choose…</option>{bill.advances_available?.map((a) => <option key={a.id} value={a.id}>{a.advance_no} · {bill.currency} {money(a.open_amount, { symbol: false })} open</option>)}</NativeSelect></Field> : action !== "void" ? <Field label={credit ? "Supplier credit note reference" : "PO amendment reference"}><Input value={reference} onChange={(e) => setReference(e.target.value)} /></Field> : null}
      {credit || apply ? <Field label={`${credit ? "Net credit before tax" : "Amount to apply"} (${bill.currency})`}><Input type="number" min="0.01" step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} /></Field> : null}
      {!apply ? <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} /></Field> : <p className="text-sm text-muted">The final payment must still cover withholding tax. Advances cannot be applied while a bill is in an open payment run.</p>}
    </div>
  </Dialog>;
}

/** Where a posted bill's settlement stands: not yet in a payment run, or in one waiting for its signatures or its payment. */
function SettlementNote({ b }: { b: Bill }) {
  const open = (b.payments ?? []).find((p) => p.status !== "PAID" && ["DRAFT", "PENDING_APPROVAL", "APPROVED", "PROCESSING"].includes(p.run_status ?? ""));
  if (!open) return <ContextNote title="Ready for settlement" icon={Banknote} tone="good">Apply a paid supplier advance or include this bill in a payment run.<Link className="mt-2 block font-medium text-accent hover:underline" href="/finance/payables/runs">Open payment runs →</Link></ContextNote>;
  const net = `${b.currency} ${money(open.net_amount, { symbol: false })}`;
  const [title, text] = open.run_status === "DRAFT" ? [`In draft payment run ${open.run_no}`, "Submit the run for its two signatures."]
    : open.run_status === "PENDING_APPROVAL" ? [`In payment run ${open.run_no}, awaiting signatures`, "The finance manager and the second signatory approve it before anything is paid."]
    : [`Approved in payment run ${open.run_no}: not paid yet`, `Make the transfer of ${net}${open.run_date ? ` (due to be paid ${date(open.run_date)})` : ""}, then press Mark paid on its line with the bank reference. The bill shows Paid after that.`];
  return <ContextNote title={title} icon={Banknote} tone={open.run_status === "APPROVED" || open.run_status === "PROCESSING" ? "warn" : "neutral"}>{text}
    <Link className="mt-2 block font-medium text-accent hover:underline" href={`/finance/payables/runs?open=${open.run_id}`}>Open {open.run_no} →</Link></ContextNote>;
}
