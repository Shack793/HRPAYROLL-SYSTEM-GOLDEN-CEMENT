// Production planned from confirmed sales orders, the material issued and used, the recipes behind it, and lab feedback for the mill.
"use client";

import { Button, Card, type ColumnDef, DataTable, date, EmptyState, PageHeader, Segmented, Skeleton, toNumber } from "@pms/ui";
import { ClipboardList, Factory, Plus } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OpsBadge, Tile } from "@/components/operations/bits";
import { BoqEditor, BoqSheet, OrderSheet, PlanDialog } from "@/components/operations/production";
import { useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Boq, type Demand, type Item, OPS, type ProductionOrder, type ProductionSummary, qty, tonnesOf, UNIT } from "@/lib/operations";
import { LabFeedback } from "@/components/operations/lab-feedback";
import { MillTests } from "@/components/operations/mill-tests";

const TABS = [{ value: "orders", label: "Production orders" }, { value: "demand", label: "Confirmed orders to plan" }, { value: "boqs", label: "Bills of quantities" }];
const STATUSES = [
  { value: "OPEN", label: "Open" }, { value: "PLANNED", label: "Planned" }, { value: "IN_PROGRESS", label: "In production" },
  { value: "CLOSING", label: "Loss to approve" }, { value: "CLOSED", label: "Closed" }, { value: "CANCELLED", label: "Cancelled" }, { value: "ALL", label: "All" },
];

export default function Production() {
  const can = useCan();
  const planner = can("FINISHED_GOODS_MANAGE") || can("OPERATIONS_OVERSIGHT");
  const tabs = TABS.filter((t) => t.value === "orders" || (t.value === "demand" ? planner : planner || can("BOQ_EDIT")));
  const [tabParam, setTab] = useQueryState("tab", parseAsString.withDefault("orders"));
  const tab = tabs.some((t) => t.value === tabParam) ? tabParam : "orders";
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [plan, setPlan] = React.useState<{ sku?: string } | null>(null);
  const summary = useApi<ProductionSummary>(`${OPS}/production/summary`, undefined, { refetchInterval: 60_000 });
  const s = summary.data;
  const madeTonnes = s?.madeToday.reduce((sum, m) => sum + toNumber(m.tonnes), 0) ?? 0;
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Production"
        actions={can("FINISHED_GOODS_MANAGE") ? <Button variant="primary" onClick={() => setPlan({})}><Plus />Plan production</Button> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="In production" value={s?.in_progress ?? "—"} />
        <Tile label="Made today" value={tonnesOf(madeTonnes)} />
        {planner ? <Tile label="Confirmed orders to plan" value={tonnesOf(s?.toPlanTonnes ?? 0)} tone={toNumber(s?.toPlanTonnes) > 0 ? "warn" : undefined} />
          : <Tile label="Waiting for material" value={s?.planned ?? "—"} tone={s?.planned ? "warn" : undefined} />}
        <Tile label="Waiting for the supervisor" value={(s?.closing ?? 0) + (s?.pendingBoqs ?? 0)} />
      </div>
      <div className="mb-5 grid gap-5"><LabFeedback /><MillTests /></div>
      {tabs.length > 1 ? (
        <div className="-mx-1 mb-4 overflow-x-auto px-1 pb-0.5">
          <Segmented className="min-w-max" value={tab} onChange={(v) => setTab(v === "orders" ? null : v)} options={tabs} />
        </div>
      ) : null}
      {tab === "orders" ? <Orders onOpen={setOpen} /> : tab === "demand" ? <DemandList onPlan={(sku) => setPlan({ sku })} /> : <Boqs />}
      <OrderSheet id={open} onClose={() => setOpen(null)} />
      <PlanDialog value={plan} onClose={() => setPlan(null)} onPlanned={(o) => { setTab(null); setOpen(o.id); }} />
    </>
  );
}

function Orders({ onOpen }: { onOpen: (id: string) => void }) {
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("OPEN"));
  const list = useApi<ProductionOrder[]>(`${OPS}/production/orders`, { status }, { keepPrevious: true });
  const cols = React.useMemo<ColumnDef<ProductionOrder, unknown>[]>(() => [
    { accessorKey: "prodNo", header: "Order", cell: ({ row: { original: o } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{o.prodNo}</p><p className="text-[11.5px] text-faint">{o.note ?? ""}</p></div> },
    { accessorKey: "productName", header: "Product", cell: ({ row: { original: o } }) => <span className="text-fg">{o.productName}</span> },
    { accessorKey: "plannedFor", header: "For", cell: ({ row: { original: o } }) => <span className="text-muted">{date(o.plannedFor)}</span> },
    { accessorKey: "plannedTonnes", header: "Planned", meta: { align: "right" }, cell: ({ row: { original: o } }) => <span className="tabular">{tonnesOf(o.plannedTonnes)}</span> },
    { accessorKey: "outputQty", header: "Made", meta: { align: "right" }, cell: ({ row: { original: o } }) => <div className="text-right"><p className="font-semibold tabular">{qty(o.outputQty, o.uom)}</p>{o.uom === "BAG" ? <p className="text-[11.5px] tabular text-faint">{tonnesOf(o.outputTonnes)}</p> : null}</div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: o } }) => <OpsBadge status={o.status} /> },
  ], []);
  return (
    <>
      <div className="-mx-1 mb-4 overflow-x-auto px-1 pb-0.5">
        <Segmented className="min-w-max" value={status} onChange={(v) => setStatus(v === "OPEN" ? null : v)} options={STATUSES} />
      </div>
      <Card><DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(o) => o.id} onRowClick={(o) => onOpen(o.id)}
        empty={<EmptyState icon={<Factory />} title="No production orders in this view" />} /></Card>
    </>
  );
}

function DemandList({ onPlan }: { onPlan: (sku: string) => void }) {
  const can = useCan();
  const demand = useApi<Demand[]>(`${OPS}/production/demand`);
  if (!demand.data) return <Skeleton className="h-48" />;
  if (!demand.data.length) return <Card><EmptyState icon={<ClipboardList />} title="Every confirmed order is planned" /></Card>;
  return (
    <Card>
      <div className="overflow-x-auto">
        <table className="w-full text-[13px]">
          <thead className="border-b border-border bg-surface-2 text-left text-[12px] text-muted">
            <tr><th className="px-5 py-2 font-medium">Sales order</th><th className="px-3 py-2 font-medium">Product</th><th className="px-3 py-2 font-medium">Loading day</th>
              <th className="px-3 py-2 text-right font-medium">Ordered</th><th className="px-3 py-2 text-right font-medium">Planned</th><th className="px-3 py-2 text-right font-medium">To plan</th><th className="px-5 py-2" /></tr>
          </thead>
          <tbody className="divide-y divide-border">
            {demand.data.map((d) => (
              <tr key={`${d.salesOrderId}-${d.sku}`}>
                <td className="px-5 py-2.5"><p className="font-mono text-[12.5px] font-medium text-ink">{d.orderNo}</p><p className="text-[11.5px] text-faint">{d.customerName}</p></td>
                <td className="px-3 py-2.5 text-fg">{d.description}</td>
                <td className="px-3 py-2.5 text-muted">{d.scheduledDate ? date(d.scheduledDate) : "—"}</td>
                <td className="px-3 py-2.5 text-right tabular">{tonnesOf(d.tonnes)}</td>
                <td className="px-3 py-2.5 text-right tabular text-muted">{tonnesOf(d.planned)}</td>
                <td className="px-3 py-2.5 text-right font-semibold tabular">{tonnesOf(d.remaining)}</td>
                <td className="px-5 py-2.5 text-right">{can("FINISHED_GOODS_MANAGE") ? <Button size="sm" onClick={() => onPlan(d.sku)}>Plan</Button> : null}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Card>
  );
}

function Boqs() {
  const can = useCan();
  const boqs = useApi<Boq[]>(`${OPS}/production/boqs`);
  const items = useApi<Item[]>(`${OPS}/inventory/items`);
  const [open, setOpen] = React.useState<Boq | null>(null);
  const [edit, setEdit] = React.useState<{ boq: Boq | null; asNew: boolean } | null>(null);
  const bySku = new Map<string, Boq[]>();
  for (const b of boqs.data ?? []) bySku.set(b.productSku, [...(bySku.get(b.productSku) ?? []), b]);
  return (
    <>
      {can("BOQ_EDIT") ? <div className="mb-4 flex justify-end"><Button onClick={() => setEdit({ boq: null, asNew: true })}><Plus />New bill of quantities</Button></div> : null}
      {!boqs.data ? <Skeleton className="h-48" /> : !boqs.data.length ? <Card><EmptyState icon={<ClipboardList />} title="No bills of quantities yet" /></Card> : (
        <div className="grid gap-4 lg:grid-cols-2">
          {[...bySku.entries()].map(([sku, list]) => (
            <Card key={sku} className="p-4">
              <p className="mb-3 font-semibold text-ink">{list[0].productName}</p>
              <ul className="grid gap-2">
                {list.map((b) => (
                  <li key={b.id}>
                    <button type="button" onClick={() => setOpen(b)} className="grid w-full gap-1 rounded-lg border border-border px-3 py-2 text-left hover:border-border-strong">
                      <span className="flex items-center justify-between gap-2"><span className="text-[13px] font-medium text-fg">Version {b.version}</span><OpsBadge status={b.status} /></span>
                      <span className="text-[12px] text-muted">{b.lines.map((l) => `${l.itemName} ${toNumber(l.qtyPerTonne)} ${UNIT[l.uom]}`).join(" · ")}</span>
                    </button>
                  </li>
                ))}
              </ul>
            </Card>
          ))}
        </div>
      )}
      <BoqSheet boq={open} onClose={() => setOpen(null)} onEdit={(b, asNew) => { setOpen(null); setEdit({ boq: b, asNew }); }} />
      <BoqEditor value={edit} onClose={() => setEdit(null)} items={items.data ?? []} />
    </>
  );
}
