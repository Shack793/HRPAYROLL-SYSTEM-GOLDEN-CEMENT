"use client";

import * as React from "react";
import { Boxes, CornerUpLeft, FileClock, PackageCheck, Scale, ShieldCheck, TrendingUp } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import { AmountHero, ContextNote, FormSection, PayablesHeader, PayablesPanel, ReferenceTitle } from "@/components/payables/presentation";
import { AccessLink as Link } from "@/components/access-link";
import { Badge, Button, DataTable, date, Dialog, EmptyState, Field, Input, money, NativeSelect, Sheet, StatCard, Textarea, toNumber, type ColumnDef } from "@pms/ui";
import { MiniTable, SearchBox, Section, matchesQuery, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Grn = { id: string; grn_no: string; supplier_name: string; received_on: string; lines: string; valued: boolean; grni_open: string; age_days: number; returned_quantity: string; voided_at: string | null };
type Return = { id: string; grn_no: string; return_no: string; quantity: string; base_amount: string; reason: string };
type Ppv = { open: string; closes: { id: string; ppv_total: string; to_inventory: string; to_cost_of_sales: string; closed_at: string }[]; lines: { bill_no: string; supplier_name: string; ppv: string; fx_difference: string }[] };
function lines(g: Grn | null): { sku?: string; description: string; quantity: string | number; uom?: string; unitCost?: string }[] { try { return JSON.parse(g?.lines ?? "[]"); } catch { return []; } }

export default function ReceivedPage() {
  const can = useCan();
  const [open, setOpen] = useQueryState("open");
  const [q, setQ] = React.useState("");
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
    { accessorKey: "grn_no", header: "Receipt", cell: ({ row: { original: g } }) => <div><p className="font-mono text-[12px] font-semibold text-ink">{g.grn_no}</p><p className="mt-1 text-[11.5px] text-faint">{date(g.received_on)}</p></div> }, { accessorKey: "supplier_name", header: "Supplier", cell: ({ row: { original: g } }) => <span className="font-medium">{g.supplier_name}</span> },
    { accessorKey: "age_days", header: "Age", cell: ({ row: { original: g } }) => <span className={g.age_days > 30 && toNumber(g.grni_open) > 0 ? "font-medium text-warn" : "text-muted"}>{g.age_days} days</span> }, { accessorKey: "grni_open", header: "GRNI open (GHS)", cell: ({ row: { original: g } }) => <span className={toNumber(g.grni_open) < -1 ? "font-semibold tabular text-bad" : "font-semibold tabular text-ink"}>{money(g.grni_open)}</span> },
    { id: "valuation", header: "Valuation", cell: ({ row: { original: g } }) => g.voided_at ? <Badge tone="neutral">Voided</Badge> : g.valued ? <Badge tone="good">Valued</Badge> : <Badge tone="warn">Unpriced</Badge> },
    { id: "return", header: "", cell: ({ row: { original: g } }) => !g.voided_at && can("PAYABLES_EDIT") ? <Button size="sm" onClick={(e) => { e.stopPropagation(); setReturning(g); setSku(""); setQuantity(""); setReason(""); }}>Record return</Button> : null },
  ];
  const selected = (grns.data ?? []).find(g => g.id === open) ?? null;
  const sumOpen = (grns.data ?? []).reduce((sum, g) => sum + toNumber(g.grni_open), 0);
  return <div className="ap-workspace">
    <PayablesHeader title="Goods received" icon={PackageCheck} description="Follow received goods through invoice matching, returns and month-end reconciliation." />
    <div className="ap-metrics">
      <StatCard label="Received, not invoiced" money value={grns.isLoading ? null : sumOpen} sub="Open GRNI in the receipt register" />
      <StatCard label="Over 30 days" value={grns.isLoading ? null : (grns.data ?? []).filter(g => g.age_days > 30 && toNumber(g.grni_open) > 0).length} tone="warn" sub="Receipts to follow up with suppliers" />
      <StatCard label="Awaiting valuation" value={grns.isLoading ? null : (grns.data ?? []).filter(g => !g.valued && !g.voided_at).length} sub="Unpriced receipts · no GRNI value yet" />
    </div>
    <PayablesPanel title="Receipt register" description="Open a receipt to see its quantities, value and recorded returns." icon={Boxes} actions={<SearchBox value={q} onChange={setQ} placeholder="GRN or supplier" />}>
      {grns.error ? <ContextNote title="Could not load receipts" tone="bad">{grns.error.message}</ContextNote> : null}
      <div className="ap-table"><DataTable columns={columns} data={(grns.data ?? []).filter(g => matchesQuery(q, g.grn_no, g.supplier_name))} loading={grns.isLoading} getRowId={g => g.id} onRowClick={g => setOpen(g.id)} empty={<EmptyState icon={<PackageCheck />} title="No goods received yet" description="Receipts handed over to finance appear here for matching." />} /></div>
    </PayablesPanel>
    <div className="ap-split"><div className="ap-stack">
      <PayablesPanel title="Month-end purchase price variance" description="Review the difference between receipt cost and the approved invoice." icon={TrendingUp} actions={<Input className="w-44" aria-label="Variance month" type="month" value={period} onChange={e => e.target.value && setPeriod(e.target.value)} />}>
        <div className="grid gap-5"><AmountHero label="Open price variance" amount={ppv.isLoading ? "—" : money(ppv.data?.open)} caption={`For ${new Date(`${period}-01T12:00:00`).toLocaleDateString("en-GB", { month: "long", year: "numeric" })}`} icon={Scale} />
        {ppv.error ? <ContextNote title="Could not load variance" tone="bad">{ppv.error.message}</ContextNote> : null}
        <MiniTable rows={ppv.data?.lines} empty="No purchase price variances in this month." cols={[{ h: "Bill", c: l => <span className="font-mono text-[12px]">{l.bill_no}</span> }, { h: "Supplier", c: l => l.supplier_name }, { h: "Price variance", right: true, c: l => money(l.ppv) }, { h: "FX difference", right: true, c: l => money(l.fx_difference) }]} />
        {can("PAYABLES_MANAGE") ? <Button variant="primary" className="justify-self-start" disabled={!Number(ppv.data?.open)} onClick={() => setClosing(true)}><Scale />Close variance</Button> : null}
        {!!ppv.data?.closes.length ? <Section title="Close history"><MiniTable rows={ppv.data.closes} cols={[{ h: "Closed", c: c => date(c.closed_at) }, { h: "Variance", right: true, c: c => money(c.ppv_total) }, { h: "Inventory", right: true, c: c => money(c.to_inventory) }, { h: "Cost of sales", right: true, c: c => money(c.to_cost_of_sales) }]} /></Section> : null}</div>
      </PayablesPanel>
    </div><aside className="ap-stack">
      <ContextNote title="A clean month-end" icon={ShieldCheck}>Review old GRNI, resolve held bills and close price variances before closing the period.</ContextNote>
      <div className="ap-side-note"><FileClock /><h3>Follow the accrual</h3><p>A valued receipt creates GRNI. Posting the matched invoice clears it and creates the supplier payable.</p><Link href="/finance/reports/grni-ageing" className="gt-action mt-4">Open GRNI ageing</Link></div>
      <div className="ap-side-note"><CornerUpLeft /><h3>Returning goods?</h3><p>Only quantities not yet billed can be returned here. For invoiced goods, record a supplier credit note against the bill.</p></div>
    </aside></div>
    <PayablesPanel title="Goods returned" description="The reason, quantity and accounting value behind every return." icon={CornerUpLeft}>
      <MiniTable rows={returned.data} empty="No returns have been recorded." cols={[{ h: "Return", c: r => <span className="font-mono text-[12px]">{r.return_no}</span> }, { h: "GRN", c: r => r.grn_no }, { h: "Quantity", right: true, c: r => toNumber(r.quantity).toLocaleString("en-GH") }, { h: "Value (GHS)", right: true, c: r => money(r.base_amount) }, { h: "Reason", c: r => r.reason }]} />
    </PayablesPanel>
    <Sheet open={!!selected} onOpenChange={o => !o && setOpen(null)} width="max-w-2xl" className="ap-sheet op-detail-sheet" title={selected ? <ReferenceTitle kind="Goods received note" reference={selected.grn_no} /> : "Receipt"} subtitle={selected?.supplier_name} actions={selected ? <Badge tone={selected.voided_at ? "neutral" : selected.valued ? "good" : "warn"}>{selected.voided_at ? "Voided" : selected.valued ? "Valued" : "Unpriced"}</Badge> : null}>
      {selected ? <div className="ap-detail"><AmountHero label="Not yet invoiced" amount={money(selected.grni_open)} caption={selected.supplier_name} icon={PackageCheck} stats={[{ label: "Received", value: date(selected.received_on) }, { label: "Receipt age", value: `${selected.age_days} days` }, { label: "Returned", value: toNumber(selected.returned_quantity).toLocaleString("en-GH") }]} />
        <ContextNote title={selected.voided_at ? "Receipt voided" : !selected.valued ? "Cost will be established on the invoice" : toNumber(selected.grni_open) < -1 ? "Receipt needs reconciliation" : toNumber(selected.grni_open) > 0 ? "Waiting for the supplier invoice" : "Receipt accrual cleared"} tone={selected.voided_at ? "neutral" : !selected.valued || toNumber(selected.grni_open) < -1 || selected.age_days > 30 && toNumber(selected.grni_open) > 0 ? "warn" : toNumber(selected.grni_open) > 0 ? "accent" : "good"} icon={FileClock}>{!selected.valued ? "This receipt carries quantities without a financial GRNI accrual." : toNumber(selected.grni_open) < -1 ? "The receipt has been cleared for more than its recorded cost. Review the linked bills and GRNI tie-out." : "Matched, posted bills clear the receipt value from GRNI."}</ContextNote>
        <Section title="What was received"><MiniTable rows={lines(selected)} cols={[{ h: "Material", c: l => <div><p className="font-medium">{l.description}</p><p className="font-mono text-[11px] text-faint">{l.sku}</p></div> }, { h: "Quantity", right: true, c: l => `${toNumber(l.quantity).toLocaleString("en-GH")} ${l.uom ?? ""}` }, { h: "Unit cost", right: true, c: l => money(l.unitCost, { symbol: false }) }]} /></Section>
        <Section title="Returns on this receipt"><MiniTable rows={(returned.data ?? []).filter(r => r.grn_no === selected.grn_no)} empty="No returns on this receipt." cols={[{ h: "Return", c: r => r.return_no }, { h: "Quantity", right: true, c: r => r.quantity }, { h: "Reason", c: r => r.reason }]} /></Section>
        {!selected.voided_at && can("PAYABLES_EDIT") ? <Button className="justify-self-start" onClick={() => { setReturning(selected); setSku(""); setQuantity(""); setReason(""); }}><CornerUpLeft />Record return</Button> : null}
      </div> : null}
    </Sheet>
    <Dialog className="ap-modal max-w-xl" description="Record goods sent back before they were invoiced." open={!!returning} onOpenChange={(o) => !o && setReturning(null)} title={`Return goods: ${returning?.grn_no ?? ""}`} footer={<><Button onClick={() => setReturning(null)}>Cancel</Button><Button variant="primary" disabled={!(Number(quantity) > 0) || reason.trim().length < 3} loading={back.isPending} onClick={() => back.mutate(undefined)}>Record return</Button></>}>
      <div className="grid gap-5"><ContextNote title={returning?.supplier_name ?? "Supplier return"} icon={CornerUpLeft}>Only unbilled quantities are available to return.</ContextNote><FormSection title="Return details">
        <Field label="Receipt line"><NativeSelect value={sku} onChange={(e) => setSku(e.target.value)}><option value="">Choose material (required for multi-line receipts)</option>{lines(returning).filter((l) => l.sku).map((l) => <option key={l.sku} value={l.sku}>{l.description} ({l.quantity})</option>)}</NativeSelect></Field>
        <Field label="Quantity"><Input type="number" min="0.001" step="0.001" value={quantity} onChange={(e) => setQuantity(e.target.value)} /></Field>
        <Field label="Reason"><Textarea rows={3} value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </FormSection></div>
    </Dialog>
    <Dialog className="ap-modal" open={closing} onOpenChange={setClosing} title={`Close variance for ${period}`} description="Choose the portion attributable to goods still in stock. The remainder posts to cost of sales at month end." footer={<><Button onClick={() => setClosing(false)}>Cancel</Button><Button variant="primary" loading={close.isPending} disabled={percent === "" || Number(percent) < 0 || Number(percent) > 100} onClick={() => close.mutate(undefined)}>Post close</Button></>}>
      <div className="grid gap-5"><AmountHero label="Variance to close" amount={money(ppv.data?.open)} caption={period} icon={Scale} /><FormSection title="Allocate the variance"><Field label="Still in inventory (%)"><Input type="number" min="0" max="100" value={percent} onChange={(e) => setPercent(e.target.value)} /></Field><dl className="grid gap-3 rounded-xl bg-surface-2 p-4 text-[13px]"><div className="flex justify-between gap-3"><dt className="text-muted">To inventory</dt><dd className="font-semibold tabular">{money(toNumber(ppv.data?.open) * toNumber(percent) / 100)}</dd></div><div className="flex justify-between gap-3"><dt className="text-muted">To cost of sales</dt><dd className="font-semibold tabular">{money(toNumber(ppv.data?.open) * (1 - toNumber(percent) / 100))}</dd></div></dl></FormSection></div>
    </Dialog>
  </div>;
}
