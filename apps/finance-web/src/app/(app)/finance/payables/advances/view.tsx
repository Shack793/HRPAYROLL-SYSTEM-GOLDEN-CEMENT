"use client";

import * as React from "react";
import { Button, DataTable, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, StatusBadge, type ColumnDef } from "@pms/ui";
import { MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import type { Supplier } from "@/lib/types";

type Advance = { id: string; advance_no: string; supplier_name: string; currency: string; amount: string; open_amount: string; status: string; purpose: string; paid_ref?: string };
type Credit = { id: string; note_no: string; supplier_name: string; bill_no: string; supplier_credit_ref: string; currency: string; total: string; status: string };

export default function AdvancesPage() {
  const can = useCan();
  const [creating, setCreating] = React.useState(false);
  const [paying, setPaying] = React.useState<Advance | null>(null);
  const [reference, setReference] = React.useState("");
  const [supplierId, setSupplierId] = React.useState("");
  const [amount, setAmount] = React.useState("");
  const [purpose, setPurpose] = React.useState("");
  const [poRef, setPoRef] = React.useState("");
  const suppliers = useApi<Supplier[]>("/api/v1/payables/suppliers");
  const advances = useApi<Advance[]>("/api/v1/payables/advances");
  const credits = useApi<Credit[]>("/api/v1/payables/debit-notes");
  const supplier = suppliers.data?.find((s) => s.id === supplierId);
  const create = useAction(() => api("/api/v1/payables/advances", { body: { supplierId, currency: supplier?.currency, amount, purpose, poRef: poRef || null } }), {
    success: "Advance sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"],
    onSuccess: () => { setCreating(false); setAmount(""); setPurpose(""); setPoRef(""); },
  });
  const pay = useAction(() => api(`/api/v1/payables/advances/${paying?.id}/mark-paid`, { body: { reference } }), {
    success: "Advance payment posted", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => { setPaying(null); setReference(""); },
  });
  const columns: ColumnDef<Advance, unknown>[] = [
    { accessorKey: "advance_no", header: "Advance" }, { accessorKey: "supplier_name", header: "Supplier" },
    { accessorKey: "purpose", header: "Purpose" }, { accessorKey: "status", header: "Status", cell: ({ row: { original: a } }) => <StatusBadge status={a.status} /> },
    { accessorKey: "amount", header: "Amount", cell: ({ row: { original: a } }) => <span>{a.currency} {money(a.amount, { symbol: false })}</span> },
    { accessorKey: "open_amount", header: "Unapplied", cell: ({ row: { original: a } }) => <span>{a.currency} {money(a.open_amount, { symbol: false })}</span> },
    { id: "payment", header: "Payment", cell: ({ row: { original: a } }) => a.status === "APPROVED" && can("PAYMENT_RUN") ? <Button size="sm" onClick={() => { setReference(""); setPaying(a); }}>Mark paid</Button> : <span>{a.paid_ref ?? "—"}</span> },
  ];
  return <>
    <PageHeader title="Advances and credits" actions={can("PAYABLES_EDIT") ? <Button variant="primary" onClick={() => setCreating(true)}>Request advance</Button> : null} />
    <Section title="Supplier advances">
      <p className="text-sm text-muted">Approved advances are paid here, then applied from the supplier bill. Withholding tax remains available for the final payment.</p>
      {advances.error ? <p role="alert">{advances.error.message}</p> : null}
      <DataTable columns={columns} data={advances.data ?? []} loading={advances.isLoading} getRowId={(a) => a.id} empty={<EmptyState title="No supplier advances" />} />
    </Section>
    <Section title="Supplier credit notes (our debit notes)">
      {credits.error ? <p role="alert">{credits.error.message}</p> : null}
      <MiniTable rows={credits.data} cols={[
        { h: "Note", c: (n) => n.note_no }, { h: "Supplier", c: (n) => n.supplier_name }, { h: "Bill", c: (n) => n.bill_no },
        { h: "Supplier reference", c: (n) => n.supplier_credit_ref }, { h: "Status", c: (n) => <StatusBadge status={n.status} /> },
        { h: "Credit", right: true, c: (n) => `${n.currency} ${money(n.total, { symbol: false })}` },
      ]} />
    </Section>
    <Dialog open={creating} onOpenChange={setCreating} title="Request a supplier advance" footer={<><Button onClick={() => setCreating(false)}>Cancel</Button><Button variant="primary" loading={create.isPending} disabled={!supplierId || !(Number(amount) > 0) || purpose.trim().length < 3} onClick={() => create.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4">
        <Field label="Supplier"><NativeSelect value={supplierId} onChange={(e) => setSupplierId(e.target.value)}><option value="">Choose…</option>{(suppliers.data ?? []).filter((s) => s.status === "ACTIVE").map((s) => <option key={s.id} value={s.id}>{s.name} ({s.currency})</option>)}</NativeSelect></Field>
        <Field label={`Amount (${supplier?.currency ?? "GHS"})`}><Input type="number" min="0.01" step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} /></Field>
        <Field label="PO reference"><Input value={poRef} onChange={(e) => setPoRef(e.target.value)} /></Field>
        <Field label="Purpose"><Input value={purpose} onChange={(e) => setPurpose(e.target.value)} /></Field>
      </div>
    </Dialog>
    <Dialog open={!!paying} onOpenChange={(o) => !o && setPaying(null)} title={`Record payment of ${paying?.advance_no ?? "advance"}`} description="Confirm the transfer has been made. This posts the advance to the ledger." footer={<><Button onClick={() => setPaying(null)}>Cancel</Button><Button variant="primary" loading={pay.isPending} disabled={!reference.trim()} onClick={() => pay.mutate(undefined)}>Confirm payment</Button></>}>
      <Field label="Bank or transfer reference"><Input value={reference} onChange={(e) => setReference(e.target.value)} /></Field>
    </Dialog>
  </>;
}
