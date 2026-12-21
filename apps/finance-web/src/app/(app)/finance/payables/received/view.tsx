"use client";

import * as React from "react";
import { Button, DataTable, Dialog, Field, Input, money, NativeSelect, PageHeader, type ColumnDef } from "@pms/ui";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Grn = { id: string; grn_no: string; supplier_name: string; received_on: string; lines: string; valued: boolean; grni_open: string; age_days: number; returned_quantity: string; voided_at: string | null };
type Return = { id: string; grn_no: string; return_no: string; quantity: string; base_amount: string; reason: string };
type Ppv = { open: string; closes: { id: string; ppv_total: string; to_inventory: string; to_cost_of_sales: string; closed_at: string }[]; lines: { bill_no: string; supplier_name: string; ppv: string; fx_difference: string }[] };
function lines(g: Grn | null): { sku?: string; description: string; quantity: string | number }[] { try { return JSON.parse(g?.lines ?? "[]"); } catch { return []; } }

export default function ReceivedPage() {
  const can = useCan();
  const [returning, setReturning] = React.useState<Grn | null>(null);
  const [sku, setSku] = React.useState("");
  const [quantity, setQuantity] = React.useState("");
  const [reason, setReason] = React.useState("");
  const [period, setPeriod] = React.useState(today().slice(0, 7));
  const [percent, setPercent] = React.useState("0");
  const [closing, setClosing] = React.useState(false);
  const grns = useApi<Grn[]>("/api/v1/payables/goods-received");
  const returned = useApi<Return[]>("/api/v1/payables/goods-returned");
  const ppv = useApi<Ppv>("/api/v1/payables/ppv", { period });
  const back = useAction(() => api(`/api/v1/payables/goods-received/${encodeURIComponent(returning?.grn_no ?? "")}/return`, { body: { sku: sku || null, quantity, reason } }), {
    success: "Return recorded", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => setReturning(null),
  });
  const close = useAction(() => api("/api/v1/payables/ppv/close", { body: { period, inventoryPercent: percent } }), {
    success: "Purchase price variance closed", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => setClosing(false),
  });
  const columns: ColumnDef<Grn, unknown>[] = [
    { accessorKey: "grn_no", header: "Receipt" }, { accessorKey: "supplier_name", header: "Supplier" }, { accessorKey: "received_on", header: "Received" },
    { accessorKey: "age_days", header: "Days" }, { accessorKey: "grni_open", header: "GRNI open (GHS)", cell: ({ row: { original: g } }) => money(g.grni_open) },
    { id: "valuation", header: "Valuation", cell: ({ row: { original: g } }) => g.voided_at ? "Voided" : g.valued ? "Valued" : "Unpriced" },
    { id: "return", header: "", cell: ({ row: { original: g } }) => !g.voided_at && can("PAYABLES_EDIT") ? <Button size="sm" onClick={() => { setReturning(g); setSku(""); setQuantity(""); setReason(""); }}>Record return</Button> : null },
  ];
  return <>
    <PageHeader title="Goods received" />
    <p className="mb-4 text-sm text-muted">Finance receipt register. Returns are limited to quantities not yet billed. Unpriced receipts carry no GRNI value.</p>
    {grns.error ? <p role="alert">{grns.error.message}</p> : null}
    <DataTable columns={columns} data={grns.data ?? []} loading={grns.isLoading} getRowId={(g) => g.id} />
    <Section title="Goods returned"><MiniTable rows={returned.data} cols={[
      { h: "Return", c: (r) => r.return_no }, { h: "GRN", c: (r) => r.grn_no }, { h: "Quantity", c: (r) => r.quantity },
      { h: "Value (GHS)", right: true, c: (r) => money(r.base_amount) }, { h: "Reason", c: (r) => r.reason },
    ]} /></Section>
    <Section title="Month-end purchase price variance">
      <div className="flex flex-wrap items-end gap-4">
        <Field label="Month"><Input type="month" value={period} onChange={(e) => e.target.value && setPeriod(e.target.value)} /></Field>
        <p className="pb-2">Open variance: <strong>{money(ppv.data?.open)}</strong></p>
        {can("PAYABLES_MANAGE") ? <Button disabled={!Number(ppv.data?.open)} onClick={() => setClosing(true)}>Close variance</Button> : null}
      </div>
      {ppv.error ? <p role="alert">{ppv.error.message}</p> : null}
      <MiniTable rows={ppv.data?.lines} cols={[{ h: "Bill", c: (l) => l.bill_no }, { h: "Supplier", c: (l) => l.supplier_name }, { h: "Price variance", right: true, c: (l) => money(l.ppv) }, { h: "FX difference", right: true, c: (l) => money(l.fx_difference) }]} />
      <MiniTable rows={ppv.data?.closes} cols={[{ h: "Closed", c: (c) => c.closed_at }, { h: "Variance", c: (c) => money(c.ppv_total) }, { h: "Inventory", c: (c) => money(c.to_inventory) }, { h: "Cost of sales", c: (c) => money(c.to_cost_of_sales) }]} />
    </Section>
    <Dialog open={!!returning} onOpenChange={(o) => !o && setReturning(null)} title={`Return goods: ${returning?.grn_no ?? ""}`} footer={<><Button onClick={() => setReturning(null)}>Cancel</Button><Button variant="primary" disabled={!(Number(quantity) > 0) || reason.trim().length < 3} loading={back.isPending} onClick={() => back.mutate(undefined)}>Record return</Button></>}>
      <div className="grid gap-4">
        <Field label="Receipt line"><NativeSelect value={sku} onChange={(e) => setSku(e.target.value)}><option value="">Choose material (required for multi-line receipts)</option>{lines(returning).filter((l) => l.sku).map((l) => <option key={l.sku} value={l.sku}>{l.description} ({l.quantity})</option>)}</NativeSelect></Field>
        <Field label="Quantity"><Input type="number" min="0.001" step="0.001" value={quantity} onChange={(e) => setQuantity(e.target.value)} /></Field>
        <Field label="Reason"><Input value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </div>
    </Dialog>
    <Dialog open={closing} onOpenChange={setClosing} title={`Close variance for ${period}`} description="Choose the portion attributable to goods still in stock. The remainder posts to cost of sales at month end." footer={<><Button onClick={() => setClosing(false)}>Cancel</Button><Button variant="primary" loading={close.isPending} disabled={percent === "" || Number(percent) < 0 || Number(percent) > 100} onClick={() => close.mutate(undefined)}>Post close</Button></>}>
      <Field label="Still in inventory (%)"><Input type="number" min="0" max="100" value={percent} onChange={(e) => setPercent(e.target.value)} /></Field>
    </Dialog>
  </>;
}
