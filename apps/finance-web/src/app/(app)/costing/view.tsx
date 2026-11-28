"use client";
import { Can } from "@/components/can";

import {
  Badge, Button, Card, CardHeader, cn, compactMoney, Dialog, Field, humanize, Input, money, NativeSelect, PageHeader, Segmented, Skeleton,
  StatCard, tonnes, toNumber,
} from "@pms/ui";
import { Factory, Percent, Plus, Scale, Trash2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, MiniTable, monthStart, today, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Margins = {
  from: string; to: string; invoicesMissingCosts: number;
  byProduct: { sku: string; product_name: string; category: string; tonnes: string; revenue: string; cost: string; margin: string; margin_pct: string; revenue_per_tonne: string; cost_per_tonne: string }[];
  byCustomer: { id: string; code: string; name: string; segment: string; tonnes: string; revenue: string; cost: string; margin: string; margin_pct: string }[];
};
type Std = { period: string; sku: string; product_name: string; tonnes: string; total_cost: string; cost_per_tonne: string; components: string; computed_at: string };
type Input_ = { id: string; period: string; sku: string; input_type: string; description: string; quantity: string; uom: string; amount: string; source_ref: string; created_by: string };

const COMPONENT_COLOR: Record<string, string> = { MATERIAL: "var(--chart-1)", ENERGY: "var(--chart-3)", PACKAGING: "var(--chart-5)", LABOUR: "var(--chart-2)", OVERHEAD: "var(--chart-4)" };

export default function CostingPage() {
  const can = useCan();
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(monthStart()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [view, setView] = useQueryState("view", parseAsString.withDefault("product"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [entering, setEntering] = React.useState(false);
  const margins = useApi<Margins>("/api/v1/costing/margins", { from, to }, { keepPrevious: true });
  const std = useApi<Std[]>("/api/v1/costing/standard-costs");
  const m = margins.data;
  const totals = (m?.byProduct ?? []).reduce((s, p) => ({ t: s.t + toNumber(p.tonnes), r: s.r + toNumber(p.revenue), c: s.c + toNumber(p.cost) }), { t: 0, r: 0, c: 0 });
  const period = (std.data ?? []).map((s) => s.period).sort().at(-1);
  const latest = (std.data ?? []).filter((s) => s.period === period);

  return (
    <>
      <PageHeader title="Production costing"
        actions={<div className="flex items-center gap-2">
          <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} />
          {can("COSTING_EDIT") ? <Button variant="primary" onClick={() => setEntering(true)}><Plus />Production report</Button> : null}
        </div>} />
      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Tonnes sold" icon={<Scale />} value={totals.t} decimals={1} suffix="t" sub={`${m?.byProduct.length ?? 0} products`} />
        <StatCard label="Revenue" icon={<Factory />} prefix="GH₵" value={totals.r} sub={totals.t ? `${money(totals.r / totals.t)} per tonne` : " "} />
        <StatCard label="Cost of sales" icon={<Factory />} prefix="GH₵" value={totals.c} sub={totals.t ? `${money(totals.c / totals.t)} per tonne` : " "} />
        <StatCard label="Gross margin" icon={<Percent />} value={totals.r ? ((totals.r - totals.c) / totals.r) * 100 : 0} decimals={1} suffix="%"
          sub={m?.invoicesMissingCosts ? <span className="text-warn">{m.invoicesMissingCosts} invoices have no standard cost yet</span> : `${compactMoney(totals.r - totals.c)} contribution`} />
      </div>

      <div className="grid gap-4 xl:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader title="Margin" actions={<Segmented value={view} onChange={setView} options={[{ value: "product", label: "By product" }, { value: "customer", label: "By customer" }]} />} />
          <div className="px-4 pb-3"><SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder={view === "product" ? "Product or SKU" : "Distributor, code or segment"} className="sm:w-full" /></div>
          <div className="px-4 pb-4">
            {!m ? <Skeleton className="h-64" /> : view === "product" ? (
              <MiniTable rows={m.byProduct.filter((p) => matchesQuery(q, p.product_name, p.sku, p.category))} cols={[
                { h: "Product", c: (p) => <div><p className="font-medium">{p.product_name}</p><p className="font-mono text-[11px] text-faint">{p.sku}</p></div> },
                { h: "Tonnes", right: true, c: (p) => tonnes(p.tonnes) },
                { h: "Sold at /t", right: true, c: (p) => money(p.revenue_per_tonne, { decimals: false }) },
                { h: "Cost /t", right: true, c: (p) => money(p.cost_per_tonne, { decimals: false }) },
                { h: "Margin", right: true, c: (p) => <MarginCell pct={p.margin_pct} value={p.margin} /> },
              ]} />
            ) : (
              <MiniTable rows={m.byCustomer.filter((c) => matchesQuery(q, c.name, c.code, c.segment))} cols={[
                { h: "Customer", c: (c) => <Link textOnly href={`/customers/${c.id}`} className="font-medium hover:text-accent">{c.name}</Link> },
                { h: "Segment", c: (c) => <span className="text-muted">{humanize(c.segment)}</span> },
                { h: "Tonnes", right: true, c: (c) => tonnes(c.tonnes) },
                { h: "Revenue", right: true, c: (c) => compactMoney(c.revenue) },
                { h: "Margin", right: true, c: (c) => <MarginCell pct={c.margin_pct} value={c.margin} /> },
              ]} />
            )}
          </div>
        </Card>
        <Card>
          <CardHeader title="Standard cost per tonne" description={period ? `From production reports for ${period}` : "No production reported yet"} />
          <div className="grid gap-4 px-5 pb-5">
            {latest.map((s) => {
              const comps = Object.entries(JSON.parse(s.components || "{}") as Record<string, string>).map(([k, v]) => ({ k, v: toNumber(v) }));
              const total = comps.reduce((x, c) => x + c.v, 0) || 1;
              return (
                <div key={s.sku} className="grid gap-1.5">
                  <div className="flex items-baseline justify-between gap-3 text-[13px]"><span className="truncate font-medium text-fg">{s.product_name}</span><span className="font-semibold tabular text-ink">{money(s.cost_per_tonne)}</span></div>
                  <div className="flex h-2 gap-[2px] overflow-hidden rounded-full">{comps.map((c) => <span key={c.k} title={`${humanize(c.k)} ${money(c.v)}/t`} style={{ flexGrow: c.v / total, background: COMPONENT_COLOR[c.k] ?? "var(--faint)" }} />)}</div>
                  <p className="text-[11.5px] text-faint">{tonnes(s.tonnes)} produced · {comps.map((c) => `${humanize(c.k)} ${Math.round((c.v / total) * 100)}%`).join(" · ")}</p>
                </div>
              );
            })}
            <div className="flex flex-wrap gap-3 border-t border-border pt-3 text-[11.5px] text-muted">
              {Object.entries(COMPONENT_COLOR).map(([k, c]) => <span key={k} className="flex items-center gap-1.5"><span className="size-2 rounded-[2px]" style={{ background: c }} />{humanize(k)}</span>)}
            </div>
          </div>
        </Card>
      </div>
      {period ? <Inputs period={period} /> : null}
      <Can any={["COSTING_EDIT"]}><ProductionDialog open={entering} onClose={() => setEntering(false)} /></Can>
    </>
  );
}

function MarginCell({ pct, value }: { pct: string; value: string }) {
  const p = toNumber(pct);
  return (
    <div className="flex items-center justify-end gap-2">
      <span className="tabular text-muted">{compactMoney(value)}</span>
      <Badge tone={p >= 40 ? "good" : p >= 20 ? "warn" : "bad"} dot={false}>{p.toFixed(1)}%</Badge>
    </div>
  );
}

function Inputs({ period }: { period: string }) {
  const { data } = useApi<Input_[]>("/api/v1/costing/inputs", { period });
  const [q, setQ] = React.useState("");
  return (
    <Card className="mt-4">
      <CardHeader title={`Production inputs, ${period}`} />
      <div className="px-4 pb-4">
        <div className="pb-3"><SearchBox value={q} onChange={setQ} placeholder="Product, input or who reported it" className="sm:w-full" /></div>
        <MiniTable rows={(data ?? []).filter((i) => matchesQuery(q, i.sku, i.description, i.input_type, i.created_by, i.source_ref))} cols={[
          { h: "Product", c: (i) => <span className="font-mono text-[12px]">{i.sku}</span> },
          { h: "Input", c: (i) => <div className="flex items-center gap-2"><span className="size-2 rounded-[2px]" style={{ background: COMPONENT_COLOR[i.input_type] }} />{i.description}</div> },
          { h: "Quantity", right: true, c: (i) => `${toNumber(i.quantity).toLocaleString("en-GH")} ${i.uom.toLowerCase()}` },
          { h: "Reported by", c: (i) => <span className="text-muted">{i.created_by}</span> },
          { h: "Cost", right: true, c: (i) => <span className="font-medium">{money(i.amount)}</span> },
        ]} />
      </div>
    </Card>
  );
}

type InputRow = { type: string; description: string; quantity: string; uom: string; amount: string };

function ProductionDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const products = useApi<{ sku: string; name: string; category: string }[]>(open ? "/api/v1/pricing/products" : null);
  const [period, setPeriod] = React.useState(today().slice(0, 7));
  const [sku, setSku] = React.useState("");
  const [tonnesMade, setTonnes] = React.useState("");
  const [ref, setRef] = React.useState("");
  const [rows, setRows] = React.useState<InputRow[]>([
    { type: "MATERIAL", description: "Clinker", quantity: "", uom: "TONNE", amount: "" },
    { type: "MATERIAL", description: "Gypsum", quantity: "", uom: "TONNE", amount: "" },
    { type: "ENERGY", description: "Electricity, grinding", quantity: "", uom: "KWH", amount: "" },
    { type: "PACKAGING", description: "Paper sacks", quantity: "", uom: "EACH", amount: "" },
  ]);
  const total = rows.reduce((s, r) => s + toNumber(r.amount), 0);
  const set = (i: number, k: keyof InputRow, v: string) => setRows((rs) => rs.map((r, j) => (j === i ? { ...r, [k]: v } : r)));
  const m = useAction(() => api("/api/v1/costing/production", {
    body: { period, sku, tonnesProduced: tonnesMade, sourceRef: ref || `UI-${period}-${sku}`, inputs: rows.filter((r) => toNumber(r.amount) > 0).map((r) => ({ ...r, quantity: r.quantity || null })) },
  }), { success: "Production recorded; standard cost updated", invalidate: ["/api/v1/costing"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-3xl" title="Production report"
      footer={<><span className="mr-auto self-center text-[13px] text-muted">{toNumber(tonnesMade) > 0 ? <>Cost per tonne <span className="font-semibold text-fg tabular">{money(total / toNumber(tonnesMade))}</span></> : null}</span>
        <Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!sku || toNumber(tonnesMade) <= 0 || total <= 0} loading={m.isPending} onClick={() => m.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-4">
          <Field label="Month"><Input type="month" value={period} onChange={(e) => setPeriod(e.target.value)} /></Field>
          <Field label="Product" className="sm:col-span-2"><NativeSelect value={sku} onChange={(e) => setSku(e.target.value)}><option value="">Choose…</option>
            {(products.data ?? []).filter((p) => p.category.startsWith("CEMENT")).map((p) => <option key={p.sku} value={p.sku}>{p.name}</option>)}</NativeSelect></Field>
          <Field label="Tonnes produced"><Input value={tonnesMade} inputMode="decimal" onChange={(e) => setTonnes(e.target.value)} className="text-right tabular" /></Field>
        </div>
        <div className="overflow-x-auto rounded-xl border border-border">
          <table className="w-full min-w-[620px] text-[13px]">
            <thead><tr className="bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint"><th className="px-2 py-2">Type</th><th className="px-2 py-2">Input</th><th className="px-2 py-2 text-right">Quantity</th><th className="px-2 py-2">Unit</th><th className="px-2 py-2 text-right">Cost (GH₵)</th><th /></tr></thead>
            <tbody>{rows.map((r, i) => (
              <tr key={i} className="border-t border-border">
                <td className="p-1.5"><select value={r.type} onChange={(e) => set(i, "type", e.target.value)} className="h-8 rounded-md border border-border bg-surface px-2 text-[12.5px]">{Object.keys(COMPONENT_COLOR).map((k) => <option key={k} value={k}>{humanize(k)}</option>)}</select></td>
                <td className="p-1.5"><Input value={r.description} onChange={(e) => set(i, "description", e.target.value)} className="h-8" /></td>
                <td className="p-1.5"><Input value={r.quantity} inputMode="decimal" onChange={(e) => set(i, "quantity", e.target.value)} className="h-8 w-28 text-right tabular" /></td>
                <td className="p-1.5"><Input value={r.uom} onChange={(e) => set(i, "uom", e.target.value.toUpperCase())} className="h-8 w-20" /></td>
                <td className="p-1.5"><Input value={r.amount} inputMode="decimal" onChange={(e) => set(i, "amount", e.target.value)} className="h-8 w-32 text-right tabular" /></td>
                <td className="p-1.5"><button type="button" aria-label="Remove" onClick={() => setRows((rs) => rs.filter((_, j) => j !== i))} className="rounded p-1 text-faint hover:text-bad"><Trash2 className="size-3.5" /></button></td>
              </tr>
            ))}</tbody>
          </table>
          <button type="button" onClick={() => setRows((rs) => [...rs, { type: "OVERHEAD", description: "", quantity: "", uom: "", amount: "" }])} className="flex w-full items-center gap-1.5 border-t border-border px-3 py-2 text-[12.5px] font-medium text-accent hover:bg-surface-2"><Plus className="size-3.5" />Add input</button>
        </div>
        <Field label="Reference"><Input value={ref} onChange={(e) => setRef(e.target.value)} className={cn("font-mono")} /></Field>
      </div>
    </Dialog>
  );
}

