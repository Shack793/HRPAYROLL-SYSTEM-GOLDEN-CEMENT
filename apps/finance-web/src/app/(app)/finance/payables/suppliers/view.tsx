"use client";
import { AmountHero, ContextNote, FormSection, PayablesHeader, ReferenceTitle } from "@/components/payables/presentation";
import { Can } from "@/components/can";

import {
  Badge, Button, cn, type ColumnDef, DataTable, date, Dialog, EmptyState, Field, humanize, Input, money, NativeSelect, Sheet,
  StatCard, StatusBadge, Textarea, toNumber, dateTime,
} from "@pms/ui";
import { Building, FileCheck2, Globe, Lock, Pencil, Plus, ShieldCheck, Upload } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, SearchBox, Section, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import type { Supplier } from "@/lib/types";

type Bill = { id: string; bill_no: string; supplier_invoice_no: string; bill_date: string; due_date: string; currency: string; total: string; balance: string; status: string; days_overdue: number };
type Grn = {
  id: string; grn_no: string; po_ref: string | null; received_on: string; currency: string; txn_total: string; base_total: string; billed: boolean;
  lines: string; ticket_no: string | null; voided_at: string | null; void_reason: string | null; valued: boolean;
};

/** What a goods-received note holds, e.g. "25.4 t": weighbridge notes carry tonnes and no price until the supplier's bill arrives. */
function received(g: Grn): string | null {
  try {
    const lines = JSON.parse(g.lines) as { quantity: number | string; uom: string }[];
    if (!lines.length || lines.some((l) => l.uom !== lines[0].uom)) return null;
    const total = lines.reduce((s, l) => s + toNumber(l.quantity), 0);
    return lines[0].uom === "TONNE" ? `${total.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t` : `${total.toLocaleString("en-GH")} ${lines[0].uom.toLowerCase()}`;
  } catch {
    return null;
  }
}

const CATEGORIES = ["RAW_MATERIAL", "ENERGY", "PACKAGING", "SERVICES", "LOGISTICS", "SPARES", "OTHER"];
const WHT = [{ v: "GOODS", l: "Goods (3%)" }, { v: "SERVICES", l: "Services (7.5%)" }, { v: "WORKS", l: "Works (5%)" }];

/** What is withheld from this supplier's payments, in words. */
function withholding(s: Supplier): string {
  if (s.wht_exempt && !s.wht_exemption_expired) return s.wht_exempt_expires_on ? `Exempt until ${date(s.wht_exempt_expires_on)}` : "Exempt";
  if (s.wht_rate_override != null) return `${humanize(s.wht_type)}, ${Number(s.wht_rate_override)}% for this supplier`;
  if (!s.resident) return s.wht_type === "GOODS" ? "None on imported goods" : `${humanize(s.wht_type)}, 20% non-resident`;
  return humanize(s.wht_type);
}

export default function SuppliersPage() {
  const can = useCan();
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open");
  const [form, setForm] = React.useState<null | { supplier?: Supplier }>(null);
  const list = useApi<Supplier[]>("/api/v1/payables/suppliers", { q });
  const rows = list.data ?? [];

  const columns = React.useMemo<ColumnDef<Supplier, unknown>[]>(() => [
    { accessorKey: "name", header: "Supplier", cell: ({ row: { original: s } }) => (
      <div className="min-w-0"><p className="truncate font-medium text-fg">{s.name}</p><p className="text-[11.5px] text-faint">{s.code}{s.tin ? ` · ${s.tin}` : ""}</p></div>
    ) },
    { accessorKey: "category", header: "Supplies", cell: ({ row: { original: s } }) => <span className="text-muted">{humanize(s.category)}</span> },
    { id: "where", header: "Terms", cell: ({ row: { original: s } }) => (
      <div className="flex flex-wrap items-center gap-1.5"><Badge tone={s.currency === "GHS" ? "neutral" : "violet"} dot={false}>{s.currency}</Badge>
        <span className="text-[12.5px] text-muted">{s.terms_days} days</span>{!s.resident ? <Badge tone="accent" dot={false}><Globe className="size-3" />Non-resident</Badge> : null}</div>
    ) },
    { accessorKey: "wht_type", header: "WHT", cell: ({ row: { original: s } }) => s.wht_exempt && s.wht_exemption_expired
      ? <Badge tone="warn">Exemption expired</Badge> : <span className="text-muted">{withholding(s)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: s } }) => <StatusBadge status={s.status} /> },
    { accessorKey: "balance", header: "We owe", meta: { align: "right" }, cell: ({ row: { original: s } }) => (
      <div className="text-right"><p className="font-semibold tabular">{money(s.balance)}</p>{toNumber(s.overdue) > 0 ? <p className="text-[11.5px] text-bad tabular">{money(s.overdue)} overdue</p> : null}</div>
    ), sortingFn: (a, b) => toNumber(a.original.balance) - toNumber(b.original.balance) },
  ], []);

  return (
    <div className="ap-workspace">
      <PayablesHeader title="Suppliers" icon={Building} description="The people behind your supply chain. Accounts, payment details and tax confidence at a glance."
        actions={can("PAYABLES_EDIT") || can("PAYABLES_MANAGE") ? <Button variant="primary" onClick={() => setForm({})}><Plus />New supplier</Button> : null} />
      <div className="ap-metrics">
        <StatCard label="Owed to suppliers" money value={rows.reduce((s, r) => s + toNumber(r.balance), 0)} sub={`${rows.filter((r) => toNumber(r.balance) > 0).length} suppliers with open bills`} />
        <StatCard label="Overdue" money value={rows.reduce((s, r) => s + toNumber(r.overdue), 0)} sub="Past the agreed terms" />
        <StatCard label="Foreign currency" value={rows.filter((r) => r.currency !== "GHS").length} sub="suppliers billed in USD or EUR" />
      </div>
      <Toolbar className="ap-toolbar"><SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name, code or TIN" /></Toolbar>
      <div className="ap-panel ap-table"><DataTable columns={columns} data={rows} loading={list.isLoading} onRowClick={(s) => setOpen(s.id)} getRowId={(s) => s.id}
        empty={<EmptyState icon={<Building />} title="No suppliers yet" />} /></div>
      <SupplierSheet id={open} onClose={() => setOpen(null)} onEdit={(s) => setForm({ supplier: s })} />
      <Can any={["PAYABLES_EDIT", "PAYABLES_MANAGE"]}><SupplierForm open={!!form} supplier={form?.supplier} onClose={() => setForm(null)} /></Can>
    </div>
  );
}

function SupplierSheet({ id, onClose, onEdit }: { id: string | null; onClose: () => void; onEdit: (s: Supplier) => void }) {
  const can = useCan();
  const s = useApi<Supplier>(id ? `/api/v1/payables/suppliers/${id}` : null);
  const bills = useApi<Bill[]>(id ? "/api/v1/payables/bills" : null, { supplierId: id });
  const grns = useApi<Grn[]>(id ? "/api/v1/payables/goods-received" : null, { supplierId: id });
  const d = s.data;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" className="ap-sheet op-detail-sheet" title={d ? <ReferenceTitle kind="Supplier account" reference={d.code} /> : "Supplier"}
      subtitle={d ? `${d.name} · ${humanize(d.category)}` : null}
      actions={d && (can("PAYABLES_EDIT") || can("PAYABLES_MANAGE")) ? <Button size="sm" onClick={() => onEdit(d)}><Pencil />Edit</Button> : null}>
      {d ? (
        <div className="ap-detail">
          <AmountHero label="Outstanding to supplier" amount={money(d.balance)} caption={d.name} icon={Building} stats={[{ label: "Overdue", value: money(d.overdue) }, { label: "Currency", value: d.currency }, { label: "Agreed terms", value: `${d.terms_days} days` }]} />
          <ContextNote title={d.wht_exemption_expired ? "Exemption needs attention" : "Supplier tax profile"} icon={ShieldCheck} tone={d.wht_exemption_expired ? "warn" : "accent"}>{withholding(d)} · {toNumber(d.wht_rate_now).toLocaleString("en-GH")}% current withholding</ContextNote>
          <dl className="grid gap-x-6 gap-y-3 rounded-xl border border-border bg-surface p-4 text-[13.5px] sm:grid-cols-3">
            {[["TIN", d.tin], ["Pays to", d.bank_name ? `${d.bank_name} · ${d.bank_account}` : d.momo_number ?? "—"], ["Withholding", `${withholding(d)} · ${toNumber(d.wht_rate_now).toLocaleString("en-GH")}% now`],
              ["VAT registered", d.vat_registered ? "Yes" : "No"], ["Phone", d.phone], ["Email", d.email], ["Address", d.address], ["Default account", d.default_expense_account]].map(([k, v]) => (
              <div key={String(k)}><dt className="text-[12px] text-muted">{k}</dt><dd className="font-medium text-fg">{v || "—"}</dd></div>
            ))}
          </dl>
          {d.pendingBankChange ? <ContextNote title="New bank details waiting for approval" tone="warn" icon={ShieldCheck}>
            <p><span className="font-medium">{[d.pendingBankChange.new_bank_name, d.pendingBankChange.new_bank_account].filter(Boolean).join(" · ") || "No bank account"}{d.pendingBankChange.new_momo_number ? ` · MoMo ${d.pendingBankChange.new_momo_number}` : ""}</span>, asked by {d.pendingBankChange.requested_name} {dateTime(d.pendingBankChange.requested_at)}.</p>
            <p className="mt-1">“{d.pendingBankChange.reason}” Payments go to the details on file until the finance manager or general manager approves.</p>
            {d.pendingBankChange.approval_request_id ? <Link className="mt-2 inline-block text-accent hover:underline" href={`/finance/approvals?open=${d.pendingBankChange.approval_request_id}`}>Open the approval request →</Link> : null}
          </ContextNote> : null}
          <p className="px-1 text-[12px] text-muted"><ShieldCheck className="mr-1 inline size-3.5 text-accent" />{d.bank_checked_name ? `Bank details approved by ${d.bank_checked_name}, ${date(d.bank_checked_at)}` : "Bank details as given when the supplier was added"}</p>
          {d.wht_exempt ? <Exemption s={d} /> : null}
          {toNumber(d.advances_open) > 0 ? (
            <p className="rounded-lg bg-accent-soft/50 px-3 py-2 text-[13px] text-fg">{d.currency} {money(d.advances_open, { symbol: false })} paid in advance is still to apply to bills.{" "}
              <Link href={`/finance/payables/advances?supplier=${d.id}`} className="font-medium text-accent hover:underline">Advances</Link></p>
          ) : null}
          <Section title="Bills" actions={<Link href={`/finance/payables/bills?supplier=${d.id}`} className="text-[12.5px] font-medium text-accent hover:underline">Open in Bills</Link>}>
            <MiniTable rows={bills.data} cols={[
              { h: "Bill", c: (b) => <Link textOnly href={`/finance/payables/bills?open=${b.id}`} className="font-mono text-[12.5px] text-accent hover:underline">{b.bill_no}</Link> },
              { h: "Their ref", c: (b) => <span className="font-mono text-[12px]">{b.supplier_invoice_no}</span> },
              { h: "Due", c: (b) => <span className={b.days_overdue > 0 && toNumber(b.balance) > 0 ? "text-bad" : "text-muted"}>{date(b.due_date)}</span> },
              { h: "Status", c: (b) => <StatusBadge status={b.status} /> },
              { h: "Total", right: true, c: (b) => `${b.currency} ${money(b.total, { symbol: false })}` },
              { h: "Balance", right: true, c: (b) => <span className="font-medium">{b.currency} {money(b.balance, { symbol: false })}</span> },
            ]} />
          </Section>
          <Section title="Goods received">
            <MiniTable rows={grns.data} empty="Nothing received from this supplier yet." cols={[
              { h: "GRN", c: (g) => <div><p className={cn("font-mono text-[12.5px]", g.voided_at && "text-faint line-through")}>{g.grn_no}</p>{g.ticket_no ? <p className="text-[11.5px] text-faint">Weighbridge</p> : null}</div> },
              { h: "PO", c: (g) => <span className="font-mono text-[12px] text-muted">{g.po_ref ?? "—"}</span> },
              { h: "Received", c: (g) => <div><p>{date(g.received_on)}</p>{received(g) ? <p className="text-[11.5px] tabular text-muted">{received(g)}</p> : null}</div> },
              { h: "Billed", c: (g) => g.voided_at ? <span title={g.void_reason ?? undefined}><Badge tone="bad">Weighing voided</Badge></span>
                : g.billed ? <Badge tone="good">Billed</Badge> : <Badge tone="warn">Waiting for bill</Badge> },
              { h: "Value", right: true, c: (g) => !g.valued && toNumber(g.txn_total) === 0 ? <span className="text-[12.5px] text-muted">Priced on the bill</span>
                : <div><p>{g.currency} {money(g.txn_total, { symbol: false })}</p>{g.currency !== "GHS" ? <p className="text-[11.5px] text-faint">{money(g.base_total)}</p> : null}</div> },
            ]} />
          </Section>
        </div>
      ) : null}
    </Sheet>
  );
}

/** The withholding exemption: its certificate, its expiry (withholding starts again by itself after it), and the file on record. */
function Exemption({ s }: { s: Supplier }) {
  const can = useCan();
  const input = React.useRef<HTMLInputElement>(null);
  const upload = useAction((file: File) => { const fd = new FormData(); fd.append("file", file, file.name); return api(`/api/v1/payables/suppliers/${s.id}/wht-certificate`, { body: fd }); },
    { success: "Certificate saved", invalidate: ["/api/v1/payables/suppliers"] });
  const cert = s.wht_certificate;
  const soon = !s.wht_exemption_expired && s.wht_exempt_expires_on && (new Date(s.wht_exempt_expires_on).getTime() - Date.now()) / 86_400_000 < 30;
  return <section className="ap-certificate">
    <div className="flex flex-wrap items-start justify-between gap-3"><div><p className="ap-eyebrow">Tax documentation</p><h3 className="mt-2 text-[14px] font-semibold text-ink">Withholding exemption</h3></div><Badge tone={s.wht_exemption_expired || soon ? "warn" : "good"}>{s.wht_exemption_expired ? "Expired" : soon ? "Expires soon" : "Current exemption"}</Badge></div>
    <Facts cols={2} items={[["Certificate number", s.wht_exempt_cert_no ?? "Not recorded"], ["Valid until", s.wht_exempt_expires_on ? date(s.wht_exempt_expires_on) : "No expiry recorded"]]} />
    {s.wht_exemption_expired ? <p className="text-[12px] leading-relaxed text-warn">This exemption has expired. Withholding applies again to new bills outside its validity.</p> : null}
    {cert ? <div className="ap-file-card"><span className="ap-panel-icon"><FileCheck2 /></span><div className="min-w-0 flex-1"><p className="break-words text-[12.5px] font-medium text-ink">{cert.file_name}</p><p className="mt-1 text-[11px] text-muted">Uploaded {date(cert.uploaded_at)} · {cert.uploaded_name}</p></div><Button size="sm" onClick={() => download(`/api/v1/payables/suppliers/${s.id}/wht-certificate/${cert.id}`)}>View certificate</Button></div> : <ContextNote title="No certificate attached" icon={FileCheck2} tone="warn">Keep the supporting GRA document with this tax profile.</ContextNote>}
    {can("PAYABLES_MANAGE") ? <><input ref={input} type="file" accept="application/pdf,image/jpeg,image/png" className="hidden" onChange={e => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} /><div className="flex flex-wrap items-center justify-between gap-3"><span className="text-[11px] text-faint">PDF, JPEG or PNG · up to 3 MB</span><Button size="sm" loading={upload.isPending} onClick={() => input.current?.click()}><Upload />{cert ? "Replace certificate" : "Upload certificate"}</Button></div></> : null}
  </section>;

}

function SupplierForm({ open, onClose, supplier }: { open: boolean; onClose: () => void; supplier?: Supplier }) {
  const can = useCan();
  const manager = can("PAYABLES_MANAGE");
  // A supplier's tax profile decides what is withheld from every payment: the finance manager sets it. A new supplier may
  // be entered with a withholding type and residence, but only the finance manager records an exemption.
  const taxLocked = !manager && !!supplier;
  const blank = { name: "", tin: "", category: "RAW_MATERIAL", currency: "GHS", termsDays: "30", whtType: "GOODS", resident: true, vatRegistered: true, email: "", phone: "+233 ", address: "", bankName: "", bankAccount: "", momoNumber: "", defaultExpenseAccount: "", status: "ACTIVE",
    whtExempt: false, whtExemptCertNo: "", whtExemptExpiresOn: "", whtRate: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!open) return;
    setF(supplier ? {
      name: supplier.name, tin: supplier.tin ?? "", category: supplier.category, currency: supplier.currency, termsDays: String(supplier.terms_days), whtType: supplier.wht_type,
      resident: supplier.resident, vatRegistered: supplier.vat_registered, email: supplier.email ?? "", phone: supplier.phone ?? "", address: supplier.address ?? "",
      bankName: supplier.bank_name ?? "", bankAccount: supplier.bank_account ?? "", momoNumber: supplier.momo_number ?? "", defaultExpenseAccount: supplier.default_expense_account ?? "", status: supplier.status,
      whtExempt: !!supplier.wht_exempt, whtExemptCertNo: supplier.wht_exempt_cert_no ?? "", whtExemptExpiresOn: supplier.wht_exempt_expires_on ?? "",
      whtRate: supplier.wht_rate_override != null ? String(Number(supplier.wht_rate_override)) : "",
    } : blank);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, supplier]);
  const set = (k: keyof typeof blank) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.type === "checkbox" ? (e.target as HTMLInputElement).checked : e.target.value });
  // The supplier's own withholding rate (blank: its type's rate) is the finance manager's too.
  const tax = taxLocked ? { whtType: null, resident: null, vatRegistered: null, whtExempt: null, whtExemptCertNo: null, whtExemptExpiresOn: null, whtRate: null, whtRateDefault: null }
    : manager ? { whtExempt: f.whtExempt, whtExemptCertNo: f.whtExempt ? f.whtExemptCertNo || null : null, whtExemptExpiresOn: f.whtExempt ? f.whtExemptExpiresOn || null : null,
        whtRate: f.whtRate.trim() ? f.whtRate.trim() : null, whtRateDefault: !f.whtRate.trim() }
    : { whtExempt: null, whtExemptCertNo: null, whtExemptExpiresOn: null, whtRate: null, whtRateDefault: null };
  const body = { ...f, termsDays: Number(f.termsDays), tin: f.tin || null, email: f.email || null, phone: f.phone.trim() === "+233" ? null : f.phone, address: f.address || null, bankName: f.bankName || null, bankAccount: f.bankAccount || null, momoNumber: f.momoNumber || null, defaultExpenseAccount: f.defaultExpenseAccount || null, ...tax };
  const bankChanged = !!supplier && ((f.bankName || "") !== (supplier.bank_name ?? "") || (f.bankAccount || "") !== (supplier.bank_account ?? "") || (f.momoNumber || "") !== (supplier.momo_number ?? ""));
  const [bankReason, setBankReason] = React.useState("");
  React.useEffect(() => { if (open) setBankReason(""); }, [open]);
  const bankLocked = !!supplier?.pendingBankChange;
  const ownRate = f.whtRate.trim() ? Number(f.whtRate) : null;
  const exemptionIncomplete = manager && ((f.whtExempt && (!f.whtExemptCertNo.trim() || !f.whtExemptExpiresOn))
    || (ownRate != null && (!Number.isFinite(ownRate) || ownRate < 0 || ownRate > 30)));
  const m = useAction(() => supplier ? api(`/api/v1/payables/suppliers/${supplier.id}`, { method: "PATCH", body: { ...body, ...(bankChanged ? { bankChangeReason: bankReason.trim() } : { bankName: null, bankAccount: null, momoNumber: null }) } }) : api("/api/v1/payables/suppliers", { body }), {
    success: supplier ? (bankChanged ? "Saved. The new bank details wait for the finance manager's approval." : "Supplier saved") : "Supplier added", invalidate: ["/api/v1/payables", "/api/v1/approvals"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="ap-modal max-w-3xl" description="Keep supplier records complete, with payment and tax details in their own sections." title={supplier ? `Edit ${supplier.name}` : "New supplier"}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={f.name.trim().length < 2 || exemptionIncomplete || (bankChanged && bankReason.trim().length < 5)} loading={m.isPending} onClick={() => m.mutate(undefined)}>{supplier ? "Save" : "Add supplier"}</Button></>}>
      <div className="grid gap-5"><FormSection number="01" title="Supplier identity"><div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input autoFocus value={f.name} onChange={set("name")} /></Field>
        <Field label="TIN"><Input value={f.tin} onChange={set("tin")} className="font-mono" /></Field>
        <Field label="Supplies"><NativeSelect value={f.category} onChange={set("category")}>{CATEGORIES.map((c) => <option key={c} value={c}>{humanize(c)}</option>)}</NativeSelect></Field>
        <Field label="Bills in"><NativeSelect value={f.currency} onChange={set("currency")}><option>GHS</option><option>USD</option><option>EUR</option><option>GBP</option></NativeSelect></Field>
        <Field label="Terms (days)"><Input type="number" min={0} value={f.termsDays} onChange={set("termsDays")} /></Field>
        <Field label="Default expense or stock account"><Input value={f.defaultExpenseAccount} onChange={set("defaultExpenseAccount")} className="font-mono" placeholder="1200" /></Field>
        </div></FormSection><FormSection number="02" title="Payment and contact" description="Where payments go, and who to contact."><div className="grid gap-4 sm:grid-cols-2">
        {bankLocked ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[12.5px] text-warn sm:col-span-2">A change to these bank details is waiting for approval. Approve or reject it before changing them again.</p> : null}
        <Field label="Bank"><Input value={f.bankName} onChange={set("bankName")} disabled={bankLocked} /></Field>
        <Field label="Account number"><Input value={f.bankAccount} onChange={set("bankAccount")} className="font-mono" disabled={bankLocked} /></Field>
        <Field label="Mobile money number"><Input value={f.momoNumber} onChange={set("momoNumber")} disabled={bankLocked} /></Field>
        {bankChanged ? <Field label="Why are the bank details changing?" className="sm:col-span-2" hint="The finance manager or general manager approves the change. Payments go to the old details until then.">
          <Textarea rows={2} value={bankReason} onChange={(e) => setBankReason(e.target.value)} placeholder="e.g. Supplier's signed letter of 2 Jan, confirmed by phone on the number on file" />
        </Field> : null}
        <Field label="Phone"><Input value={f.phone} onChange={set("phone")} /></Field>
        <Field label="Email"><Input type="email" value={f.email} onChange={set("email")} /></Field>
        <Field label="Address"><Input value={f.address} onChange={set("address")} /></Field>
        </div></FormSection><FormSection number="03" title="Tax and compliance" description="Exemptions and tax treatment are maintained by the finance manager."><div className="grid gap-4 sm:grid-cols-2">
        <Field label="Withholding tax"><NativeSelect value={f.whtType} onChange={set("whtType")} disabled={taxLocked}>{WHT.map((w) => <option key={w.v} value={w.v}>{w.l}</option>)}</NativeSelect></Field>
        {manager || supplier?.wht_rate_override != null ? <Field label="Own rate (%)" hint="Blank: the type's rate">
          <Input value={f.whtRate} onChange={set("whtRate")} disabled={!manager} inputMode="decimal" placeholder={WHT.find((w) => w.v === f.whtType)?.l.match(/\(([^)]+)\)/)?.[1] ?? ""} className="tabular" />
        </Field> : null}
        <div className="flex flex-wrap gap-5 sm:col-span-2">
          <label className={cn("flex items-center gap-2 text-[13.5px]", taxLocked && "opacity-60")}><input type="checkbox" checked={f.resident} disabled={taxLocked} onChange={set("resident")} className="size-4 accent-[var(--accent)]" />Resident in Ghana</label>
          <label className={cn("flex items-center gap-2 text-[13.5px]", taxLocked && "opacity-60")}><input type="checkbox" checked={f.vatRegistered} disabled={taxLocked} onChange={set("vatRegistered")} className="size-4 accent-[var(--accent)]" />VAT registered (input VAT claimable)</label>
          {manager ? <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={f.whtExempt} onChange={set("whtExempt")} className="size-4 accent-[var(--accent)]" />Exempt from withholding (GRA certificate)</label> : null}
        </div>
        {manager && f.whtExempt ? <>
          <Field label="Exemption certificate no."><Input value={f.whtExemptCertNo} onChange={set("whtExemptCertNo")} className="font-mono" /></Field>
          <Field label="Certificate expires"><Input type="date" value={f.whtExemptExpiresOn} onChange={set("whtExemptExpiresOn")} /></Field>
        </> : null}
        {taxLocked ? <p className="flex items-center gap-1.5 text-[12.5px] text-muted sm:col-span-2"><Lock className="size-3.5" />The finance manager changes the tax profile: withholding, residence, VAT and exemption.</p> : null}
        {supplier ? <Field label="Status"><NativeSelect value={f.status} onChange={set("status")}><option value="ACTIVE">Active</option><option value="BLOCKED">Blocked</option><option value="CLOSED">Closed</option></NativeSelect></Field> : null}
      </div></FormSection></div>
    </Dialog>
  );
}
