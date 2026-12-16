// Stock planning: the cement forecast from dispatches and open orders, what production needs, and when to order raw materials and packaging.
"use client";

import { Badge, Button, cn, type ColumnDef, DataTable, EmptyState, PageHeader, Segmented, toNumber } from "@pms/ui";
import { Boxes, Factory, Settings2, TriangleAlert } from "lucide-react";
import { parseAsString, parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { OperationsError } from "@/components/operations/workspace";
import { Section } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  accuracyText, amount, arrivalsLine, daysText, forecastRange, HORIZONS, MATERIAL_STATUS, type MaterialPlan, methodLine, needText, orderByText, orderSub, orderTone,
  type Plan, PLANNING, plural, PRODUCT_STATE, type ProductPlan, runsOutText, STATE_ORDER, STATUS_ORDER, tonnesText, urgentFirst, usedByText,
} from "@/lib/planning";
import { HowItWorks, MaterialSheet, ProductSheet, SettingsDialog, Sub } from "./parts";

const RANGES = HORIZONS.map((d) => ({ value: d, label: `Next ${d} days` }));

const PRODUCT_COLUMNS: ColumnDef<ProductPlan, unknown>[] = [
  { id: "product", header: "Product", accessorFn: (p) => p.name,
    cell: ({ row: { original: p } }) => <div className="min-w-44"><p className="font-medium text-ink">{p.name}</p><Sub>{methodLine(p)}</Sub></div> },
  { id: "stock", header: "In store", meta: { align: "right" }, accessorFn: (p) => toNumber(p.onHandTonnes),
    cell: ({ row: { original: p } }) => <div><p className="font-semibold text-ink">{amount(p.onHand, p.uom)}</p>{p.uom === "BAG" ? <Sub>{tonnesText(p.onHandTonnes)}</Sub> : null}</div> },
  { id: "forecast", header: "Forecast", meta: { align: "right" }, accessorFn: (p) => toNumber(p.forecastTonnes),
    cell: ({ row: { original: p } }) => p.method === "NONE" ? <span className="text-faint">—</span>
      : <div><p className="font-semibold text-ink">{tonnesText(p.forecastTonnes)}</p><Sub>{forecastRange(p.lowTonnes, p.highTonnes)}</Sub></div> },
  { id: "orders", header: "Confirmed orders", meta: { align: "right" }, accessorFn: (p) => toNumber(p.committedTonnes),
    cell: ({ row: { original: p } }) => <div><p className="font-semibold text-ink">{tonnesText(p.committedTonnes)}</p><Sub>{plural(p.committedOrders, "order")}</Sub>
      {toNumber(p.likelyTonnes) > 0 ? <Sub>+{tonnesText(p.likelyTonnes)} awaiting approval or payment</Sub> : null}</div> },
  { id: "cover", header: "Cover", meta: { align: "right" }, accessorFn: (p) => (p.coverDays === null ? Infinity : toNumber(p.coverDays)),
    cell: ({ row: { original: p } }) => daysText(p.coverDays) },
  { id: "runsOut", header: "Runs out", accessorFn: (p) => p.runsOutOn ?? "9999-12-31",
    cell: ({ row: { original: p } }) => <span className="whitespace-nowrap">{runsOutText(p.runsOutOn)}</span> },
  { id: "suggested", header: "Suggest producing", meta: { align: "right" }, accessorFn: (p) => toNumber(p.suggestedTonnes),
    cell: ({ row: { original: p } }) => toNumber(p.suggestedTonnes) > 0 ? <span className="font-semibold text-ink">{tonnesText(p.suggestedTonnes)}</span>
      : <span className="text-muted">Nothing extra</span> },
  { id: "state", header: "State", accessorFn: (p) => STATE_ORDER.indexOf(p.state),
    cell: ({ row: { original: p } }) => <Badge tone={PRODUCT_STATE[p.state][1]}>{PRODUCT_STATE[p.state][0]}</Badge> },
];

function materialColumns(today: string): ColumnDef<MaterialPlan, unknown>[] {
  return [
    { id: "material", header: "Material", accessorFn: (m) => m.name,
      cell: ({ row: { original: m } }) => <div className="min-w-52"><p className="font-medium text-ink">{m.name}</p><Sub>{usedByText(m)}</Sub></div> },
    { id: "stock", header: "In stock", meta: { align: "right" }, accessorFn: (m) => toNumber(m.onHand),
      cell: ({ row: { original: m } }) => <div><p className="font-semibold text-ink">{amount(m.onHand, m.uom)}</p>
        <Sub>{amount(m.inWarehouse, m.uom)} warehouse · {amount(m.inProduction, m.uom)} production</Sub></div> },
    { id: "coming", header: "On the way", meta: { align: "right" }, accessorFn: (m) => toNumber(m.expected),
      cell: ({ row: { original: m } }) => <div><p className="font-semibold text-ink">{m.arrivals.length ? amount(m.expected, m.uom) : "—"}</p><Sub>{arrivalsLine(m.arrivals)}</Sub></div> },
    { id: "need", header: "Daily need", meta: { align: "right" }, accessorFn: (m) => toNumber(m.dailyNeed),
      cell: ({ row: { original: m } }) => <div><p className="font-semibold text-ink">{toNumber(m.dailyNeed) > 0 ? `${amount(m.dailyNeed, m.uom)} a day` : "—"}</p><Sub>{needText(m)}</Sub></div> },
    { id: "cover", header: "Cover", meta: { align: "right" }, accessorFn: (m) => (m.coverDays === null ? Infinity : toNumber(m.coverDays)),
      cell: ({ row: { original: m } }) => daysText(m.coverDays) },
    { id: "reorder", header: "Reorder point", meta: { align: "right" }, accessorFn: (m) => toNumber(m.reorderPoint),
      cell: ({ row: { original: m } }) => <div><p className="font-semibold text-ink">{amount(m.reorderPoint, m.uom)}</p>
        <Sub>suggested {amount(m.suggestedReorderPoint, m.uom)} · {m.reorderLevel === null ? "none set" : `set ${amount(m.reorderLevel, m.uom)}`}</Sub></div> },
    { id: "orderBy", header: "Order by", accessorFn: (m) => (m.status === "NO_NEED" ? "9999-12-31" : m.orderBy ?? "9999-12-30"),
      cell: ({ row: { original: m } }) => <span className="whitespace-nowrap">{orderByText(m, today)}</span> },
    { id: "order", header: "Suggested order", meta: { align: "right" }, accessorFn: (m) => toNumber(m.suggestedOrder),
      cell: ({ row: { original: m } }) => toNumber(m.suggestedOrder) > 0 ? <span className="font-semibold text-ink">{amount(m.suggestedOrder, m.uom)}</span>
        : m.status === "SHORT" ? <span className="font-medium text-bad">Bring a delivery forward</span> : <span className="text-faint">—</span> },
    { id: "status", header: "Status", accessorFn: (m) => STATUS_ORDER.indexOf(m.status),
      cell: ({ row: { original: m } }) => <Badge tone={MATERIAL_STATUS[m.status][1]}>{MATERIAL_STATUS[m.status][0]}</Badge> },
  ];
}

export default function Planning() {
  const can = useCan();
  const approve = can("OPERATIONS_APPROVE");
  const [days, setDays] = useQueryState("days", parseAsStringLiteral(HORIZONS).withDefault("14"));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [editing, setEditing] = React.useState(false);
  const plan = useApi<Plan>(PLANNING, { days }, { keepPrevious: true });
  const p = plan.data;
  const products = React.useMemo(() => (p ? urgentFirst(p.products, (x) => STATE_ORDER.indexOf(x.state)) : undefined), [p]);
  const materials = React.useMemo(() => (p ? urgentFirst(p.materials, (x) => STATUS_ORDER.indexOf(x.status)) : undefined), [p]);
  const materialCols = React.useMemo(() => materialColumns(p?.today ?? ""), [p?.today]);
  const t = p?.totals;
  const accuracy = p ? accuracyText(p.accuracy) : null;
  return (
    <>
      <PageHeader eyebrow="Warehouse" title="Stock planning"
        description="Cement forecast from past dispatches and open orders, what production needs, and when to order raw materials."
        actions={<>
          <div className="max-w-full overflow-x-auto">
            <Segmented className="min-w-max" value={days} onChange={(v) => setDays(v === "14" ? null : v)} options={RANGES} />
          </div>
          {approve ? <Button onClick={() => setEditing(true)}><Settings2 />Planning settings</Button> : null}
        </>} />
      {plan.error ? <OperationsError message={plan.error.message} retry={() => plan.refetch()} /> : null}
      {plan.error && !p ? null : (
        <div className={cn("grid grid-cols-1 gap-6", plan.isPlaceholderData && "opacity-60")} aria-busy={plan.isFetching}>
          <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
            <Tile label="Cement forecast" value={t ? tonnesText(t.forecastTonnes) : "—"}
              sub={t ? `likely between ${tonnesText(t.lowTonnes)} and ${tonnesText(t.highTonnes)}` : undefined} />
            <Tile label="Confirmed orders" value={t ? tonnesText(t.committedTonnes) : "—"} sub="not yet loaded" />
            <Tile label="Materials to order" value={t ? t.orderNow : "—"} tone={t ? orderTone(t) : undefined} sub={t ? orderSub(t) : undefined} />
            <Tile label="Forecast accuracy" value={p ? accuracy ?? "Being measured" : "—"}
              sub={p ? (accuracy && p.accuracy ? `${plural(p.accuracy.forecasts, "forecast")} compared` : "A forecast is kept every night") : undefined} />
          </div>
          {p?.notes.length ? (
            <div role="note" className="flex gap-3 rounded-xl border border-border bg-surface-2 px-4 py-3 text-[13px] text-muted">
              <TriangleAlert className="mt-0.5 size-4 shrink-0 text-warn" aria-hidden />
              <ul className="grid gap-1">{p.notes.map((n, i) => <li key={i}>{n}</li>)}</ul>
            </div>
          ) : null}
          <Section title="Cement">
            <DataTable columns={PRODUCT_COLUMNS} data={products} loading={!p} getRowId={(r) => r.itemId} onRowClick={(r) => setOpen(r.itemId)} paginate={false}
              empty={<EmptyState icon={<Factory />} title="No cement products" description="Cement shows here once it is set up as a finished good in the warehouse." />} />
          </Section>
          <Section title="Raw materials and packaging">
            <DataTable columns={materialCols} data={materials} loading={!p} getRowId={(r) => r.itemId} onRowClick={(r) => setOpen(r.itemId)} paginate={false}
              empty={<EmptyState icon={<Boxes />} title="No raw materials or packaging" description="Materials show here once they are set up in the warehouse." />} />
          </Section>
          {p ? <HowItWorks settings={p.settings} /> : null}
        </div>
      )}
      <ProductSheet product={p?.products.find((x) => x.itemId === open) ?? null} plan={p} onClose={() => setOpen(null)} />
      <MaterialSheet material={p?.materials.find((x) => x.itemId === open) ?? null} plan={p} approve={approve} onClose={() => setOpen(null)} />
      {approve ? <SettingsDialog open={editing} onClose={() => setEditing(false)} /> : null}
    </>
  );
}
