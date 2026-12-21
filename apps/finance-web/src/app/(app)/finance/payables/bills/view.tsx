"use client";
import { Can } from "@/components/can";

import type { Account, TaxCode } from "@pms/api-client";
import {
  Badge, Button, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, Segmented, Sheet,
  Skeleton, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import { Plus, ScrollText, Send, Trash2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, Section, today, Toolbar, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import type { Supplier } from "@/lib/types";

type Bill = {
  id: string; bill_no: string; supplier_invoice_no: string; supplier_id: string; supplier_name: string; bill_date: string; due_date: string; currency: string;
  fx_rate: string; subtotal: string; tax_total: string; total: string; wht_amount: string; paid_total: string; balance?: string; base_total?: string;
  credited_total?: string; hold_reason?: string; release_ref?: string; void_reason?: string;
  debit_notes?: { note_no: string; supplier_credit_ref: string; total: string; status: string }[];
  advances_available?: { id: string; advance_no: string; open_amount: string }[];
  advance_applications?: { advance_no: string; amount: string }[];
  landed?: { grn_no: string; method: string; base_amount: string }[];
  status: string; match_status: string; match_notes: string | null; po_ref: string | null; created_name: string; created_at: string; days_overdue?: number;
  approved_name?: string | null; approved_at?: string | null; wht_rate?: string; notes?: string | null; posted_entry_id?: string | null;
  lines?: { line_no: number; description: string; account_code: string; grn_no: string | null; sku: string | null; quantity: string; unit_price: string; net_amount: string; tax_code: string; tax_amount: string; withhold?: boolean; ppv?: string; fx_difference?: string; landed_method?: string }[];
  taxes?: { component: string; rate: string; amount: string }[];
  payments?: { run_no?: string; payout_ref?: string; amount?: string; paid_at?: string }[];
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
    { accessorKey: "status", header: "Status", cell: ({ row: { original: b } }) => <StatusBadge status={b.status} /> },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: b } }) => (
      <div className="text-right"><p className="tabular">{b.currency} {money(b.total, { symbol: false })}</p>{b.currency !== "GHS" ? <p className="text-[11.5px] text-faint tabular">{money(b.base_total)}</p> : null}</div>
    ) },
    { accessorKey: "balance", header: "To pay", meta: { align: "right" }, cell: ({ row: { original: b } }) => <span className="font-semibold tabular">{b.currency} {money(b.balance, { symbol: false })}</span>, sortingFn: (a, b) => toNumber(a.original.balance) - toNumber(b.original.balance) },
  ], []);

  return (
    <>
      <PageHeader title="Supplier bills"
        actions={can("PAYABLES_EDIT") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />Enter a bill</Button> : null} />
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Bill, their invoice, supplier or PO" />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "All" }, { value: "DRAFT", label: "Drafts" }, { value: "ON_HOLD", label: "On hold" }, { value: "VOID", label: "Void" }, { value: "PENDING_APPROVAL", label: "Awaiting approval" }, { value: "POSTED", label: "To pay" }, { value: "PART_PAID", label: "Part paid" }, { value: "PAID", label: "Paid" },
        ]} />
        <NativeSelect value={supplier} onChange={(e) => setSupplier(e.target.value || null)} className="h-9 w-64" aria-label="Supplier">
          <option value="">Every supplier</option>{(suppliers.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
        </NativeSelect>
      </Toolbar>
      <DataTable columns={columns} data={(bills.data ?? []).filter((b) => matchesQuery(q, b.bill_no, b.supplier_invoice_no, b.supplier_name, b.po_ref))} loading={bills.isLoading} onRowClick={(b) => setOpen(b.id)} getRowId={(b) => b.id}
        empty={<EmptyState icon={<ScrollText />} title="No bills here" />}
        footer={bills.data?.length ? <div className="text-right text-[13px]">GH₵ equivalent to pay <span className="font-semibold tabular">{money(bills.data.reduce((s, b) => s + toNumber(b.balance) * toNumber(b.fx_rate || 1), 0))}</span></div> : null} />
      <BillSheet id={open} onClose={() => setOpen(null)} />
      <Can any={["PAYABLES_EDIT"]}><BillDialog open={creating} onClose={() => setCreating(false)} suppliers={suppliers.data ?? []} onCreated={(id) => setOpen(id)} /></Can>
    </>
  );
}

function BillSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const [action, setAction] = React.useState<string | null>(null);
  React.useEffect(() => setAction(null), [id]);
  const { data: b } = useApi<Bill>(id ? `/api/v1/payables/bills/${id}` : null);
  const submit = useAction(() => api(`/api/v1/payables/bills/${id}/submit`, { method: "POST" }), { success: "Sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"] });
  const m = b ? MATCH[b.match_status] ?? MATCH.NOT_REQUIRED : null;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl"
      title={b ? <span className="flex items-center gap-2.5">{b.bill_no} <StatusBadge status={b.status} /></span> : "Bill"}
      subtitle={b ? `${b.supplier_name} · their invoice ${b.supplier_invoice_no}` : null}
      actions={b?.status === "DRAFT" && can("PAYABLES_EDIT") ? <Button size="sm" variant="primary" loading={submit.isPending} onClick={() => submit.mutate(undefined)}><Send />Submit for approval</Button> : null}>
      {!b ? <Skeleton className="h-64" /> : (
        <div className="grid gap-6">
          <div className="rounded-xl border border-border bg-surface p-4 shadow-card">
            <p className="text-[12px] text-muted">To pay</p>
            <p className="text-[28px] font-semibold tabular text-ink">{b.currency} {money(Math.max(0, toNumber(b.total) - toNumber(b.paid_total) - toNumber(b.credited_total)), { symbol: false })}</p>
            <p className="text-[13px] text-muted">of {b.currency} {money(b.total, { symbol: false })}{b.currency !== "GHS" ? ` at ${toNumber(b.fx_rate).toFixed(4)} GH₵ per ${b.currency}` : ""} · WHT {money(b.wht_amount, { symbol: false })} withheld on payment</p>
          </div>
          {m && b.match_status !== "NOT_REQUIRED" ? <div className={`rounded-lg px-3 py-2 text-[13px] ${m.tone === "good" ? "bg-good-soft text-good" : m.tone === "warn" ? "bg-warn-soft text-warn" : "bg-bad-soft text-bad"}`}>{m.label}{b.match_notes ? `: ${b.match_notes}` : ""}</div> : null}
          {b.status === "ON_HOLD" ? <Section title="Bill on hold"><p className="rounded-lg bg-warn-soft p-3 text-sm">{b.hold_reason ?? b.match_notes}</p><div className="flex flex-wrap gap-2">
            {can("PAYABLES_EDIT") ? <><Button onClick={() => setAction("void")}>Void for corrected invoice</Button><Button onClick={() => setAction("release-credit-note")}>Record supplier credit note</Button></> : null}
            {can("PAYABLES_MANAGE") ? <Button onClick={() => setAction("release")}>Accept PO amendment</Button> : null}
          </div></Section> : null}
          {b.status === "DRAFT" && can("PAYABLES_EDIT") ? <Button onClick={() => setAction("void")}>Void draft</Button> : null}
          {b.release_ref ? <p className="text-sm text-muted">Hold resolved: {b.release_ref}</p> : null}
          {b.void_reason ? <p className="text-sm text-muted">Voided: {b.void_reason}</p> : null}
          <Facts items={[["Bill date", date(b.bill_date)], ["Due", date(b.due_date)], ["PO", b.po_ref ?? "—"], ["Entered by", b.created_name], ["Approved by", b.approved_name ? `${b.approved_name}, ${dateTime(b.approved_at)}` : "—"], ["Ledger", b.posted_entry_id ? <Link key="l" href={`/finance/ledger/journals?open=${b.posted_entry_id}`} className="text-accent hover:underline">View entry</Link> : "Not posted"]]} />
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
          {b.landed?.length ? <Section title="Landed cost allocations"><MiniTable rows={b.landed} cols={[{ h: "GRN", c: (l) => l.grn_no }, { h: "Basis", c: (l) => l.method }, { h: "Inventory cost (GHS)", right: true, c: (l) => money(l.base_amount) }]} /></Section> : null}
          <Section title="Supplier credit notes" actions={can("PAYABLES_EDIT") && ["POSTED", "PART_PAID"].includes(b.status) ? <Button size="sm" onClick={() => setAction("debit-notes")}>Record credit note</Button> : null}>
            <MiniTable rows={b.debit_notes} cols={[{ h: "Note", c: (n) => n.note_no }, { h: "Reference", c: (n) => n.supplier_credit_ref }, { h: "Status", c: (n) => <StatusBadge status={n.status} /> }, { h: "Total", right: true, c: (n) => money(n.total, { symbol: false }) }]} />
          </Section>
          <Section title="Advances applied" actions={can("PAYABLES_EDIT") && ["POSTED", "PART_PAID"].includes(b.status) && !!b.advances_available?.length ? <Button size="sm" onClick={() => setAction("apply-advance")}>Apply advance</Button> : null}>
            <MiniTable rows={b.advance_applications} cols={[{ h: "Advance", c: (a) => a.advance_no }, { h: "Applied", right: true, c: (a) => money(a.amount, { symbol: false }) }]} />
          </Section>
          {b.notes ? <Section title="Notes"><p className="text-[13.5px]">{b.notes}</p></Section> : null}
        </div>
      )}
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
  const set = (i: number, k: keyof LineForm, v: string | boolean) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, [k]: v } : l)));

  const create = (submit: boolean) => api<{ id: string; status: string }>("/api/v1/payables/bills", {
    body: {
      supplierId, supplierInvoiceNo: ref, billDate, dueDate: null, currency: s?.currency ?? "GHS", fxRate: s && s.currency !== "GHS" ? fx : null, poRef: po || null, notes: notes || null,
      lines: lines.filter((l) => l.description && toNumber(l.unitPrice) > 0).map((l) => ({ description: l.description, accountCode: l.accountCode, grnNo: l.landedMethod ? null : l.grnNo || null, sku: l.sku || null, quantity: l.quantity, unitPrice: l.unitPrice, taxCode: l.taxCode, withhold: l.withhold, landedMethod: l.landedMethod || null, landedGrnNos: l.landedMethod ? l.landedGrns.split(",").map((x) => x.trim()).filter(Boolean) : [] })),
    },
  }).then(async (b) => { if (submit && b.status === "DRAFT") await api(`/api/v1/payables/bills/${b.id}/submit`, { method: "POST" }); return b; });
  const save = useAction((submit: boolean) => create(submit), {
    success: (b, submit) => b.status === "ON_HOLD" ? "Bill saved on hold: resolve the matching difference" : submit ? "Bill entered and sent for approval" : "Bill saved as draft", invalidate: ["/api/v1/payables", "/api/v1/approvals"],
    onSuccess: (b) => { onClose(); onCreated(b.id); setLines([blankLine()]); setRef(""); setPo(""); setNotes(""); },
  });
  const valid = supplierId && ref.trim() && lines.some((l) => l.description && toNumber(l.unitPrice) > 0 && l.accountCode) && (!s || s.currency === "GHS" || toNumber(fx) > 0);
  const postable = (accounts.data ?? []).filter((a) => a.isActive && !a.isControl && (a.type === "EXPENSE" || a.type === "ASSET"));

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-4xl" title="Enter a supplier bill"
      footer={<>
        <span className="mr-auto self-center text-[13px] text-muted">Net <span className="font-semibold text-fg tabular">{s?.currency ?? "GHS"} {money(net, { symbol: false })}</span> before tax</span>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!valid} loading={save.isPending && save.variables === false} onClick={() => save.mutate(false)}>Save draft</Button>
        <Button variant="primary" disabled={!valid} loading={save.isPending && save.variables === true} onClick={() => save.mutate(true)}><Send />Save and submit</Button>
      </>}>
      <div className="grid gap-5">
        <div className="grid gap-4 sm:grid-cols-4">
          <Field label="Supplier" className="sm:col-span-2"><NativeSelect value={supplierId} onChange={(e) => setSupplierId(e.target.value)} autoFocus>
            <option value="">Choose…</option>{suppliers.filter((x) => x.status === "ACTIVE").map((x) => <option key={x.id} value={x.id}>{x.name} ({x.currency})</option>)}
          </NativeSelect></Field>
          <Field label="Their invoice no."><Input value={ref} onChange={(e) => setRef(e.target.value)} className="font-mono" /></Field>
          <Field label="Bill date"><Input type="date" value={billDate} onChange={(e) => setBillDate(e.target.value)} /></Field>
          {s && s.currency !== "GHS" ? <Field label={`GH₵ per ${s.currency}`}><Input value={fx} inputMode="decimal" onChange={(e) => setFx(e.target.value)} placeholder="e.g. 11.6018" /></Field> : null}
          <Field label="PO reference"><Input value={po} onChange={(e) => setPo(e.target.value)} className="font-mono" /></Field>
        </div>
        {openGrns.length ? (
          <datalist id="open-grns">
            {openGrns.map((g) => { const got = grnLines(g); const q = got.reduce((sum, x) => sum + toNumber(x.quantity), 0);
              return <option key={g.id} value={g.grn_no}>{`${got[0]?.uom === "TONNE" ? `${q.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t` : q.toLocaleString("en-GH")} received ${date(g.received_on)}${g.ticket_no ? " · weighbridge" : ""}`}</option>; })}
          </datalist>
        ) : null}
        <div className="overflow-x-auto rounded-xl border border-border">
          <table className="w-full min-w-[760px] text-[13px]">
            <thead><tr className="bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
              <th className="px-2 py-2">Description</th><th className="px-2 py-2">Account</th><th className="px-2 py-2">GRN / material</th><th className="px-2 py-2 text-right">Qty</th><th className="px-2 py-2 text-right">Unit price</th><th className="px-2 py-2">Tax</th><th className="px-2 py-2">WHT</th><th className="px-2 py-2">Landed cost</th><th className="px-2 py-2 text-right">Net</th><th />
            </tr></thead>
            <tbody>
              {lines.map((l, i) => (
                <tr key={i} className="border-t border-border">
                  <td className="p-1.5"><Input value={l.description} onChange={(e) => set(i, "description", e.target.value)} className="h-8" placeholder="Gypsum, 950 t" /></td>
                  <td className="p-1.5"><select value={l.accountCode} onChange={(e) => set(i, "accountCode", e.target.value)} className="h-8 w-40 rounded-md border border-border bg-surface px-2 text-[12.5px]">
                    <option value="">—</option>{postable.map((a) => <option key={a.code} value={a.code}>{a.code} {a.name}</option>)}
                  </select></td>
                  <td className="p-1.5"><Input value={l.grnNo} list={openGrns.length ? "open-grns" : undefined} onChange={(e) => pickGrn(i, e.target.value)} className="h-8 w-36 font-mono text-[12px]" placeholder={openGrns.length ? "Pick or type" : undefined} /><Input aria-label={`Material code for line ${i + 1}`} value={l.sku} onChange={(e) => set(i, "sku", e.target.value)} placeholder="Material code" className="mt-1 h-8 w-36" /></td>
                  <td className="p-1.5"><Input value={l.quantity} inputMode="decimal" onChange={(e) => set(i, "quantity", e.target.value)} className="h-8 w-20 text-right tabular" /></td>
                  <td className="p-1.5"><Input value={l.unitPrice} inputMode="decimal" onChange={(e) => set(i, "unitPrice", e.target.value)} className="h-8 w-28 text-right tabular" /></td>
                  <td className="p-1.5"><select value={l.taxCode} onChange={(e) => set(i, "taxCode", e.target.value)} className="h-8 rounded-md border border-border bg-surface px-2 text-[12.5px]">
                    {(taxes.data ?? []).map((t) => <option key={t.code} value={t.code}>{t.code}</option>)}
                  </select></td>
                  <td className="p-1.5"><input aria-label={`Withhold on line ${i + 1}`} type="checkbox" checked={l.withhold} onChange={(e) => set(i, "withhold", e.target.checked)} /></td>
                  <td className="p-1.5"><NativeSelect aria-label={`Landed cost basis for line ${i + 1}`} value={l.landedMethod} onChange={(e) => set(i, "landedMethod", e.target.value)}><option value="">None</option><option value="VALUE">Value</option><option value="WEIGHT">Weight</option><option value="QUANTITY">Quantity</option></NativeSelect>{l.landedMethod ? <Input aria-label={`Landed cost receipts for line ${i + 1}`} placeholder="GRN numbers, comma separated" value={l.landedGrns} onChange={(e) => set(i, "landedGrns", e.target.value)} /> : null}</td>
                  <td className="p-1.5 text-right tabular">{money(toNumber(l.quantity) * toNumber(l.unitPrice), { symbol: false })}</td>
                  <td className="p-1.5"><button type="button" aria-label="Remove line" disabled={lines.length === 1} onClick={() => setLines((ls) => ls.filter((_, j) => j !== i))} className="rounded p-1 text-faint hover:text-bad disabled:opacity-30"><Trash2 className="size-3.5" /></button></td>
                </tr>
              ))}
            </tbody>
          </table>
          <button type="button" onClick={() => setLines((ls) => [...ls, blankLine(s?.default_expense_account ?? "")])} className="flex w-full items-center gap-1.5 border-t border-border px-3 py-2 text-[12.5px] font-medium text-accent hover:bg-surface-2"><Plus className="size-3.5" />Add line</button>
        </div>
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
  return <Dialog open={!!action} onOpenChange={(o) => !o && onClose()} title={titles[action ?? ""] ?? "Bill action"} footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>Confirm</Button></>}>
    <div className="grid gap-4">
      {apply ? <Field label="Paid advance"><NativeSelect value={advanceId} onChange={(e) => setAdvanceId(e.target.value)}><option value="">Choose…</option>{bill.advances_available?.map((a) => <option key={a.id} value={a.id}>{a.advance_no} · {bill.currency} {money(a.open_amount, { symbol: false })} open</option>)}</NativeSelect></Field> : action !== "void" ? <Field label={credit ? "Supplier credit note reference" : "PO amendment reference"}><Input value={reference} onChange={(e) => setReference(e.target.value)} /></Field> : null}
      {credit || apply ? <Field label={`${credit ? "Net credit before tax" : "Amount to apply"} (${bill.currency})`}><Input type="number" min="0.01" step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} /></Field> : null}
      {!apply ? <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} /></Field> : <p className="text-sm text-muted">The final payment must still cover withholding tax. Advances cannot be applied while a bill is in an open payment run.</p>}
    </div>
  </Dialog>;
}
