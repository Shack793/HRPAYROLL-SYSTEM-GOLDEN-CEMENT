"use client";
import { Can } from "@/components/can";

import {
  Badge, Button, cn, type ColumnDef, DataTable, date, Dialog, EmptyState, Field, humanize, Input, money, NativeSelect, PageHeader, Sheet,
  StatCard, StatusBadge, toNumber,
} from "@pms/ui";
import { Building, Globe, Pencil, Plus } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MiniTable, SearchBox, Section, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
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
const WHT = [{ v: "GOODS", l: "Goods (3%)" }, { v: "SERVICES", l: "Services (7.5%)" }, { v: "WORKS", l: "Works (5%)" }, { v: "EXEMPT", l: "Exempt" }];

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
    { accessorKey: "wht_type", header: "WHT", cell: ({ row: { original: s } }) => <span className="text-muted">{s.resident ? humanize(s.wht_type) : s.wht_type === "EXEMPT" ? "Exempt" : "20% non-resident"}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: s } }) => <StatusBadge status={s.status} /> },
    { accessorKey: "balance", header: "We owe", meta: { align: "right" }, cell: ({ row: { original: s } }) => (
      <div className="text-right"><p className="font-semibold tabular">{money(s.balance)}</p>{toNumber(s.overdue) > 0 ? <p className="text-[11.5px] text-bad tabular">{money(s.overdue)} overdue</p> : null}</div>
    ), sortingFn: (a, b) => toNumber(a.original.balance) - toNumber(b.original.balance) },
  ], []);

  return (
    <>
      <PageHeader title="Suppliers"
        actions={can("PAYABLES_EDIT") ? <Button variant="primary" onClick={() => setForm({})}><Plus />New supplier</Button> : null} />
      <div className="mb-6 grid gap-4 sm:grid-cols-3">
        <StatCard label="Owed to suppliers" money value={rows.reduce((s, r) => s + toNumber(r.balance), 0)} sub={`${rows.filter((r) => toNumber(r.balance) > 0).length} suppliers with open bills`} />
        <StatCard label="Overdue" money value={rows.reduce((s, r) => s + toNumber(r.overdue), 0)} sub="Past the agreed terms" />
        <StatCard label="Foreign currency" value={rows.filter((r) => r.currency !== "GHS").length} sub="suppliers billed in USD or EUR" />
      </div>
      <Toolbar><SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name, code or TIN" /></Toolbar>
      <DataTable columns={columns} data={rows} loading={list.isLoading} onRowClick={(s) => setOpen(s.id)} getRowId={(s) => s.id}
        empty={<EmptyState icon={<Building />} title="No suppliers yet" />} />
      <SupplierSheet id={open} onClose={() => setOpen(null)} onEdit={(s) => setForm({ supplier: s })} />
      <Can any={["PAYABLES_EDIT"]}><SupplierForm open={!!form} supplier={form?.supplier} onClose={() => setForm(null)} /></Can>
    </>
  );
}

function SupplierSheet({ id, onClose, onEdit }: { id: string | null; onClose: () => void; onEdit: (s: Supplier) => void }) {
  const can = useCan();
  const s = useApi<Supplier>(id ? `/api/v1/payables/suppliers/${id}` : null);
  const bills = useApi<Bill[]>(id ? "/api/v1/payables/bills" : null, { supplierId: id });
  const grns = useApi<Grn[]>(id ? "/api/v1/payables/goods-received" : null, { supplierId: id });
  const d = s.data;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={d?.name ?? "Supplier"}
      subtitle={d ? `${d.code} · ${humanize(d.category)} · ${d.currency} · ${d.terms_days} days` : null}
      actions={d && can("PAYABLES_EDIT") ? <Button size="sm" onClick={() => onEdit(d)}><Pencil />Edit</Button> : null}>
      {d ? (
        <div className="grid gap-6">
          <dl className="grid gap-x-6 gap-y-3 rounded-xl border border-border bg-surface p-4 text-[13.5px] sm:grid-cols-3">
            {[["TIN", d.tin], ["Pays to", d.bank_name ? `${d.bank_name} · ${d.bank_account}` : d.momo_number ?? "—"], ["Withholding", d.resident ? humanize(d.wht_type) : "Non-resident, 20%"],
              ["VAT registered", d.vat_registered ? "Yes" : "No"], ["Phone", d.phone], ["Email", d.email], ["Address", d.address], ["Default account", d.default_expense_account]].map(([k, v]) => (
              <div key={String(k)}><dt className="text-[12px] text-muted">{k}</dt><dd className="font-medium text-fg">{v || "—"}</dd></div>
            ))}
          </dl>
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

function SupplierForm({ open, onClose, supplier }: { open: boolean; onClose: () => void; supplier?: Supplier }) {
  const blank = { name: "", tin: "", category: "RAW_MATERIAL", currency: "GHS", termsDays: "30", whtType: "GOODS", resident: true, vatRegistered: true, email: "", phone: "+233 ", address: "", bankName: "", bankAccount: "", momoNumber: "", defaultExpenseAccount: "", status: "ACTIVE" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!open) return;
    setF(supplier ? {
      name: supplier.name, tin: supplier.tin ?? "", category: supplier.category, currency: supplier.currency, termsDays: String(supplier.terms_days), whtType: supplier.wht_type,
      resident: supplier.resident, vatRegistered: supplier.vat_registered, email: supplier.email ?? "", phone: supplier.phone ?? "", address: supplier.address ?? "",
      bankName: supplier.bank_name ?? "", bankAccount: supplier.bank_account ?? "", momoNumber: supplier.momo_number ?? "", defaultExpenseAccount: supplier.default_expense_account ?? "", status: supplier.status,
    } : blank);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, supplier]);
  const set = (k: keyof typeof blank) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.type === "checkbox" ? (e.target as HTMLInputElement).checked : e.target.value });
  const body = { ...f, termsDays: Number(f.termsDays), tin: f.tin || null, email: f.email || null, phone: f.phone.trim() === "+233" ? null : f.phone, address: f.address || null, bankName: f.bankName || null, bankAccount: f.bankAccount || null, momoNumber: f.momoNumber || null, defaultExpenseAccount: f.defaultExpenseAccount || null };
  const m = useAction(() => supplier ? api(`/api/v1/payables/suppliers/${supplier.id}`, { method: "PATCH", body }) : api("/api/v1/payables/suppliers", { body }), {
    success: supplier ? "Supplier saved" : "Supplier added", invalidate: ["/api/v1/payables"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl" title={supplier ? `Edit ${supplier.name}` : "New supplier"}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={f.name.trim().length < 2} loading={m.isPending} onClick={() => m.mutate(undefined)}>{supplier ? "Save" : "Add supplier"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input autoFocus value={f.name} onChange={set("name")} /></Field>
        <Field label="TIN"><Input value={f.tin} onChange={set("tin")} className="font-mono" /></Field>
        <Field label="Supplies"><NativeSelect value={f.category} onChange={set("category")}>{CATEGORIES.map((c) => <option key={c} value={c}>{humanize(c)}</option>)}</NativeSelect></Field>
        <Field label="Bills in"><NativeSelect value={f.currency} onChange={set("currency")}><option>GHS</option><option>USD</option><option>EUR</option><option>GBP</option></NativeSelect></Field>
        <Field label="Terms (days)"><Input type="number" min={0} value={f.termsDays} onChange={set("termsDays")} /></Field>
        <Field label="Withholding tax"><NativeSelect value={f.whtType} onChange={set("whtType")}>{WHT.map((w) => <option key={w.v} value={w.v}>{w.l}</option>)}</NativeSelect></Field>
        <Field label="Default expense or stock account"><Input value={f.defaultExpenseAccount} onChange={set("defaultExpenseAccount")} className="font-mono" placeholder="1200" /></Field>
        <Field label="Bank"><Input value={f.bankName} onChange={set("bankName")} /></Field>
        <Field label="Account number"><Input value={f.bankAccount} onChange={set("bankAccount")} className="font-mono" /></Field>
        <Field label="Mobile money number"><Input value={f.momoNumber} onChange={set("momoNumber")} /></Field>
        <Field label="Phone"><Input value={f.phone} onChange={set("phone")} /></Field>
        <Field label="Email"><Input type="email" value={f.email} onChange={set("email")} /></Field>
        <Field label="Address"><Input value={f.address} onChange={set("address")} /></Field>
        <div className="flex flex-wrap gap-5 sm:col-span-2">
          <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={f.resident} onChange={set("resident")} className="size-4 accent-[var(--accent)]" />Resident in Ghana</label>
          <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={f.vatRegistered} onChange={set("vatRegistered")} className="size-4 accent-[var(--accent)]" />VAT registered (input VAT claimable)</label>
        </div>
        {supplier ? <Field label="Status"><NativeSelect value={f.status} onChange={set("status")}><option value="ACTIVE">Active</option><option value="BLOCKED">Blocked</option><option value="CLOSED">Closed</option></NativeSelect></Field> : null}
      </div>
    </Dialog>
  );
}
