"use client";

import { Card, CardHeader, money, PageHeader, Segmented, Skeleton, StatCard, tonnes, toNumber } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, MiniTable, matchesQuery, monthStart, SearchBox, today } from "@/components/toolbar";
import { useApi } from "@/lib/api";

type Measures = {
  tonnes: string; bags: string; gross_revenue: string; credits: string; revenue: string; cost: string; margin: string;
  margin_pct: string | null; revenue_per_tonne: string | null; cost_per_tonne: string | null; profit_per_tonne: string | null; profit_per_bag: string | null;
};
type Margins = {
  from: string; to: string; invoicesMissingCosts: number; rebates: string;
  byProduct: (Measures & { sku: string; product_name: string; category: string })[];
  byCustomer: (Measures & { id: string; code: string; name: string; segment: string | null })[];
};
type OnHand = { sku: string; product_name: string; tonnes: string; value: string; average_cost_per_tonne: string | null; standard_cost_per_tonne: string | null };

const pct = (v: string | null) => (v == null ? "—" : `${toNumber(v).toLocaleString("en-GH", { minimumFractionDigits: 1, maximumFractionDigits: 1 })}%`);
const per = (v: string | null) => (v == null ? "—" : money(v));
const bags = (v: string) => (toNumber(v) ? toNumber(v).toLocaleString("en-GH") : "—");

/**
 * Profit per bag and per tonne (item 15) for finance, the sales manager, the general manager and the executive: cement
 * only, after credit notes, at the weighted average cost each invoice took. Haulage and volume rebates are left out.
 */
export function ProfitabilityView() {
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(monthStart()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [view, setView] = useQueryState("view", parseAsString.withDefault("product"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const margins = useApi<Margins>("/api/v1/costing/margins", { from, to }, { keepPrevious: true });
  const onHand = useApi<OnHand[]>("/api/v1/costing/on-hand");
  const m = margins.data;
  const t = (m?.byProduct ?? []).reduce((s, p) => ({
    tonnes: s.tonnes + toNumber(p.tonnes), bags: s.bags + toNumber(p.bags), revenue: s.revenue + toNumber(p.revenue),
    cost: s.cost + toNumber(p.cost), margin: s.margin + toNumber(p.margin),
  }), { tonnes: 0, bags: 0, revenue: 0, cost: 0, margin: 0 });

  const measureCols = <R extends Measures>() => [
    { h: "Tonnes", right: true, c: (r: R) => tonnes(r.tonnes), sort: (r: R) => toNumber(r.tonnes) },
    { h: "Bags", right: true, c: (r: R) => bags(r.bags), sort: (r: R) => toNumber(r.bags) },
    { h: "Sales", right: true, c: (r: R) => <span title={toNumber(r.credits) ? `${money(r.gross_revenue)} invoiced, ${money(r.credits)} credited` : undefined}>{money(r.revenue)}</span>, sort: (r: R) => toNumber(r.revenue) },
    { h: "Cost of sales", right: true, c: (r: R) => money(r.cost), sort: (r: R) => toNumber(r.cost) },
    { h: "Gross profit", right: true, c: (r: R) => <span className={toNumber(r.margin) < 0 ? "text-bad" : "font-medium"}>{money(r.margin)}</span>, sort: (r: R) => toNumber(r.margin) },
    { h: "Margin", right: true, c: (r: R) => pct(r.margin_pct), sort: (r: R) => toNumber(r.margin_pct) },
    { h: "A tonne", right: true, c: (r: R) => per(r.profit_per_tonne), sort: (r: R) => toNumber(r.profit_per_tonne) },
    { h: "A bag", right: true, c: (r: R) => <span className="font-semibold">{per(r.profit_per_bag)}</span>, sort: (r: R) => toNumber(r.profit_per_bag) },
  ];

  return (
    <>
      <PageHeader title="Profitability" actions={<DateRange from={from} to={to} onChange={(f, t2) => { setFrom(f || null); setTo(t2 || null); }} />} />
      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Cement sold" value={t.tonnes} decimals={1} suffix="t" sub={t.bags ? `${t.bags.toLocaleString("en-GH")} bags` : " "} />
        <StatCard label="Sales" money value={t.revenue} sub={t.tonnes ? `${money(t.revenue / t.tonnes)} a tonne` : " "} />
        <StatCard label="Gross profit" money value={t.margin} sub={t.revenue ? `${pct(String((t.margin / t.revenue) * 100))} margin` : " "} tone={t.margin < 0 ? "bad" : undefined} />
        <StatCard label="Profit a bag" value={t.bags ? t.margin / t.bags : null} money
          sub={t.tonnes ? `${money(t.margin / t.tonnes)} a tonne` : " "} />
      </div>
      {m && (m.invoicesMissingCosts > 0 || toNumber(m.rebates) > 0) ? (
        <p className="mb-4 text-[12.5px] text-muted">
          {m.invoicesMissingCosts > 0 ? <span className="text-warn">{m.invoicesMissingCosts} invoice{m.invoicesMissingCosts === 1 ? " has" : "s have"} no cost yet. </span> : null}
          {toNumber(m.rebates) > 0 ? `Volume rebates of ${money(m.rebates)} in the period are not included.` : null}
        </p>
      ) : null}

      <Card className="mb-5">
        <CardHeader title="Gross profit" actions={<Segmented value={view} onChange={setView} options={[{ value: "product", label: "By product" }, { value: "customer", label: "By customer" }]} />} />
        {view === "customer" ? <div className="px-4 pb-3"><SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Distributor, code or segment" className="sm:w-full" /></div> : null}
        <div className="px-4 pb-4">
          {!m ? <Skeleton className="h-64" /> : view === "product" ? (
            <MiniTable rows={m.byProduct} empty="No cement sold in these dates." cols={[
              { h: "Product", c: (p) => <div><p className="font-medium">{p.product_name}</p><p className="text-[11.5px] text-faint">{p.sku}</p></div> },
              ...measureCols<Margins["byProduct"][number]>(),
            ]} />
          ) : (
            <MiniTable rows={m.byCustomer.filter((c) => matchesQuery(q, c.name, c.code, c.segment))} empty="No cement sold in these dates." pageSize={15} cols={[
              { h: "Distributor", c: (c) => <div><p className="font-medium">{c.name}</p><p className="text-[11.5px] text-faint">{c.code}</p></div> },
              ...measureCols<Margins["byCustomer"][number]>(),
            ]} />
          )}
        </div>
      </Card>

      <Card>
        <CardHeader title="Cement in the store at cost" />
        <div className="px-4 pb-4">
          {!onHand.data ? <Skeleton className="h-32" /> : (
            <MiniTable rows={onHand.data.filter((o) => toNumber(o.tonnes) > 0)} empty="No production reported yet." cols={[
              { h: "Product", c: (o) => o.product_name ?? o.sku },
              { h: "On hand", right: true, c: (o) => tonnes(o.tonnes) },
              { h: "Value", right: true, c: (o) => money(o.value) },
              { h: "Average a tonne", right: true, c: (o) => <span className="font-medium">{per(o.average_cost_per_tonne)}</span> },
              { h: "Standard a tonne", right: true, c: (o) => per(o.standard_cost_per_tonne) },
            ]} />
          )}
        </div>
      </Card>
    </>
  );
}
