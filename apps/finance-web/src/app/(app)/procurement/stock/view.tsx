// Stock and production: raw materials, packaging and spares against their reorder levels, and what the planned production still needs.
"use client";

import { Badge, date, PageHeader, Segmented, toNumber } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import { MiniTable, Section } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { label, PLAN_STATUS, PROC, type ProductionPlan, quantityText, type StockItem, UNIT, words } from "@/lib/procurement";

const TABS = { raw: ["Raw materials", "RAW_MATERIAL"], packaging: ["Packaging", "PACKAGING"], plan: ["Production plan", ""] } as const;
type Tab = keyof typeof TABS;

const qty = (n: string | number, unit: string) => `${quantityText(n)} ${words(UNIT, unit)}`;
const raise = (item: string, amount: number, source: "REORDER" | "STOCK_PLAN") => `/procurement/requisitions?new=1&item=${item}${amount > 0 ? `&qty=${Math.ceil(amount * 1000) / 1000}` : ""}&source=${source}`;

export default function Stock() {
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("raw"));
  const current = (tab in TABS ? tab : "raw") as Tab;
  const stock = useApi<StockItem[]>(current === "plan" ? null : `${PROC}/stock`, undefined, { keepPrevious: true, refetchInterval: 60_000 });
  const plan = useApi<ProductionPlan>(current === "plan" ? `${PROC}/production-plan` : null, undefined, { keepPrevious: true, refetchInterval: 60_000 });
  const rows = stock.data?.filter((i) => i.kind === TABS[current][1]);
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Stock and production" description="What is in stock against its reorder level, and what the planned production still needs. Finished cement is not shown." />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "raw" ? null : v)} options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0] }))} />
      {current === "plan" ? (
        <div className="grid gap-6">
          <Section title="Planned production">
            <MiniTable rows={plan.data?.plans} empty={plan.isLoading ? "Loading…" : "No production is planned."} pageSize={25} cols={[
              { h: "Number", sort: (p) => p.prodNo, c: (p) => <span className="font-mono">{p.prodNo}</span> },
              { h: "Cement", sort: (p) => p.cement, c: (p) => <span className="block min-w-36">{p.cement}</span> },
              { h: "Planned for", sort: (p) => p.plannedFor, c: (p) => <span className="whitespace-nowrap">{date(p.plannedFor)}</span> },
              { h: "Quantity", right: true, sort: (p) => toNumber(p.plannedTonnes), c: (p) => qty(p.plannedTonnes, "TONNE") },
              { h: "Status", sort: (p) => p.status, c: (p) => <Badge tone={label(PLAN_STATUS, p.status)[1]}>{p.statusWords}</Badge> },
            ]} />
          </Section>
          <Section title="Materials the plan needs">
            <MiniTable rows={plan.data?.materials} empty={plan.isLoading ? "Loading…" : "The planned production needs no more materials."} pageSize={25} cols={[
              { h: "Material", sort: (m) => m.name, c: (m) => <span className="block min-w-36">{m.name}<span className="block font-mono text-[11.5px] text-faint">{m.code}</span></span> },
              { h: "Needed", right: true, sort: (m) => toNumber(m.needed), c: (m) => qty(m.needed, m.uom) },
              { h: "In stock", right: true, sort: (m) => toNumber(m.inStock), c: (m) => qty(m.inStock, m.uom) },
              { h: "Short", right: true, sort: (m) => toNumber(m.shortBy), c: (m) => toNumber(m.shortBy) > 0 ? <span>{qty(m.shortBy, m.uom)}<span className="block"><Badge tone="bad">Short</Badge></span></span> : <Badge tone="good">Enough</Badge> },
              { h: "", c: (m) => toNumber(m.shortBy) > 0 ? <Link className="whitespace-nowrap text-accent hover:underline" aria-label={`Raise a requisition for ${m.name}`} href={raise(m.itemId, toNumber(m.shortBy), "STOCK_PLAN")}>Raise a requisition</Link> : null },
            ]} />
          </Section>
        </div>
      ) : (
        <MiniTable rows={rows} empty={stock.isLoading ? "Loading…" : "Nothing is kept here."} pageSize={25} cols={[
          { h: "Item", sort: (i) => i.name, c: (i) => <span className="block min-w-36">{i.name}<span className="block font-mono text-[11.5px] text-faint">{i.code}</span></span> },
          { h: "In stock", right: true, sort: (i) => toNumber(i.inStock), c: (i) => <span>{qty(i.inStock, i.uom)}{toNumber(i.inProduction) > 0 && i.inProduction !== null ? <span className="block text-[11.5px] text-faint">{qty(i.inProduction, i.uom)} at production</span> : null}</span> },
          { h: "Reorder level", right: true, sort: (i) => (i.reorderLevel === null ? null : toNumber(i.reorderLevel)), c: (i) => i.reorderLevel === null ? "—" : qty(i.reorderLevel, i.uom) },
          { h: "Status", c: (i) => i.belowReorder || i.critical ? (
            <div className="flex flex-wrap gap-1">{i.belowReorder ? <Badge tone="bad">Below reorder level</Badge> : null}{i.critical ? <Badge tone="warn">Critical</Badge> : null}</div>) : <span className="text-faint">—</span> },
          { h: "", c: (i) => i.belowReorder ? <Link className="whitespace-nowrap text-accent hover:underline" aria-label={`Raise a requisition for ${i.name}`} href={raise(i.id, toNumber(i.reorderLevel) - toNumber(i.inStock), "REORDER")}>Raise a requisition</Link> : null },
        ]} />
      )}
    </>
  );
}
