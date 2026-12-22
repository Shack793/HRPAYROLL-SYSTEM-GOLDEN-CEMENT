"use client";

import {
  Badge, Button, Card, CardHeader, type ColumnDef, DataTable, dateTime, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, relative,
  Segmented, Skeleton, Textarea, toNumber,
} from "@pms/ui";
import { ClipboardList, PackagePlus, Pencil, Plus, SlidersHorizontal, Truck, Warehouse as WarehouseIcon } from "lucide-react";
import { SalesReturns } from "@/components/operations/sales-returns";
import Link from "next/link";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { WeightBar } from "@/components/fleet/bulk-booking";
import { TruckSearch, useTruckSearch, WarehouseLoading } from "@/components/operations/warehouse-loading";
import { OffloadDesk } from "@/components/operations/offload-desk";
import { ConfirmDialog, DecideDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { OutcomeBadge, TicketSheet } from "@/components/operations/ticket-sheet";
import { today } from "@/components/toolbar";
import { AdjustmentCard, CountSheet } from "@/components/operations/stock";
import { DateRange, MiniTable, Toolbar } from "@/components/toolbar";
import { api, newKey, type Paged, useAction, useApi } from "@/lib/api";
import { BULK_KIND, BULK_STATUS, type BulkBooking, bulkJob } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { truckMatches } from "@/lib/warehouse";
import {
  type Adjustment, type Count, decimalInput, type InventorySummary, type Item, ITEM_KIND, type ItemKind, kg, LOCATION, type Location, MOVEMENT_KIND,
  type Movement, OPS, qty, REASON, signedQty, type Ticket, tonnesOf, tooShort, UNIT, type WeighbridgeSummary,
} from "@/lib/operations";

const STORE_TABS = [
  { value: "stock", label: "Stock" }, { value: "movements", label: "Movements" }, { value: "adjustments", label: "Adjustments" },
  { value: "counts", label: "Counts" },
];
const invalidate = ["/api/v1/operations"];

/** What a location holds, by kind of item: the stores hold their own kinds, production holds what was issued. */
function fitsLocation(i: Item, location: Location) {
  return location === "FINISHED_GOODS" ? i.kind === "FINISHED_GOOD" : i.kind !== "FINISHED_GOOD";
}
function balanceAt(i: Item, location: Location) {
  return location === "RAW_MATERIALS" ? i.inWarehouse : location === "PRODUCTION" ? i.inProduction : i.inStore;
}

/** The stock ledger: raw materials and sacks in the store, material on the mill floor, cement made and waiting to go. */
export default function Warehouse() {
  const can = useCan();
  // Each officer works their own store: raw materials and sacks, or finished cement. Oversight sees both.
  const all = can("OPERATIONS_OVERSIGHT");
  const raw = can("RAW_MATERIALS_MANAGE") || all;
  const fg = can("FINISHED_GOODS_MANAGE") || all;
  const tabs = [
    ...(raw ? [{ value: "receiving", label: "Receiving" }] : []),
    // Loading: cement onto trucks against their slips (finished goods), raw material loaded for the store (raw materials).
    { value: "loading", label: "Loading" },
    // Returns: undamaged cement a customer brought back, approved as a credit note, waiting to go back into stock.
    ...(fg ? [{ value: "returns", label: "Returns" }] : []),
    ...STORE_TABS,
    ...(raw ? [{ value: "stores", label: "Stores" }] : []),
    ...(all ? [{ value: "materials", label: "Materials" }] : []),
  ];
  // Each officer starts on their own daily work: the raw materials officer at receiving, the finished goods officer at loading.
  const first = raw && !all ? "receiving" : fg && !all ? "loading" : "stock";
  const [tabParam, setTab] = useQueryState("tab", parseAsString.withDefault(first));
  const tab = tabs.some((t) => t.value === tabParam) ? tabParam : first;
  const [dialog, setDialog] = React.useState<null | "packaging" | "adjustment" | "count">(null);
  const summary = useApi<InventorySummary>(`${OPS}/inventory/summary`, undefined, { refetchInterval: 60_000 });
  const bridge = useApi<WeighbridgeSummary>(raw ? `${OPS}/weighbridge/summary` : null, undefined, { refetchInterval: 30_000 });
  const handles = can("RAW_MATERIALS_MANAGE") || can("FINISHED_GOODS_MANAGE");
  const s = summary.data;
  const waiting = (s?.pendingAdjustments ?? 0) + (s?.pendingCounts ?? 0);
  const fgItems = (s?.items ?? []).filter((i) => i.kind === "FINISHED_GOOD");
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Warehouse"
        actions={<>
          {can("RAW_MATERIALS_MANAGE") ? <Button onClick={() => setDialog("packaging")}><PackagePlus />Receive packaging</Button> : null}
          {handles ? <Button onClick={() => setDialog("adjustment")}><SlidersHorizontal />Request an adjustment</Button> : null}
          {handles ? <Button variant="primary" onClick={() => setDialog("count")}><ClipboardList />Submit a stock count</Button> : null}
        </>} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        {raw ? <>
          <Tile label="Material in today" value={bridge.data ? `${(Number(bridge.data.today.received_kg) / 1000).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t` : "—"} />
          <Tile label="Below reorder level" value={s?.belowReorder.length ?? "—"} tone={s?.belowReorder.length ? "warn" : undefined} />
          <Tile label="Received today" value={s?.receivedToday.length ?? "—"} />
        </> : <>
          {fgItems.map((i) => <Tile key={i.id} label={i.name.replace(/^Cement /, "")} value={qty(i.inStore, i.uom)} tone={toNumber(i.inStore) < 0 ? "bad" : undefined} />).slice(0, 2)}
          <Tile label="Dispatched today" value={s?.dispatchedToday.length ?? "—"} />
        </>}
        <Tile label="Waiting for the supervisor" value={s ? waiting : "—"} tone={waiting ? "warn" : undefined} />
      </div>
      <BulkInProgress raw={raw} fg={fg} />
      <div className="mb-4 max-w-full overflow-x-auto"><Segmented value={tab} onChange={(v) => setTab(v === first ? null : v)} options={tabs} /></div>
      {tab === "receiving" ? <Receiving /> : tab === "loading" ? <WarehouseLoading raw={raw} fg={fg} /> : tab === "returns" ? <SalesReturns /> : tab === "stock" ? <Stock summary={s} raw={raw} fg={fg} /> : tab === "movements" ? <Movements items={s?.items ?? []} fallback={raw && !fg ? "RAW_MATERIALS" : fg && !raw ? "FINISHED_GOODS" : ""} />
        : tab === "adjustments" ? <Adjustments /> : tab === "counts" ? <Counts /> : tab === "stores" ? <Stores /> : <Materials />}
      <PackagingDialog open={dialog === "packaging"} onClose={() => setDialog(null)} items={s?.items ?? []} />
      <AdjustmentDialog open={dialog === "adjustment"} onClose={() => setDialog(null)} items={s?.items ?? []} />
      <CountDialog open={dialog === "count"} onClose={() => setDialog(null)} items={s?.items ?? []} />
    </>
  );
}

/* ------------------------------------------------------------------ bulk in progress */

/**
 * Bulk bookings under way for this store: a vessel's discharge trucked in (raw materials) or a large order trucked out
 * (finished cement), with the collective weight their trucks have brought over the weighbridge so far.
 */
function BulkInProgress({ raw, fg }: { raw: boolean; fg: boolean }) {
  const list = useApi<BulkBooking[]>(`${OPS}/bulk-bookings`, { state: "ACTIVE" }, { refetchInterval: 60_000 });
  const rows = (list.data ?? []).filter((b) => (b.purpose === "RAW_MATERIAL_PICKUP" ? raw : fg));
  if (!rows.length) return null;
  const sum = (purpose: BulkBooking["purpose"]) => rows.filter((b) => b.purpose === purpose).reduce((s, b) => s + toNumber(b.tonnes), 0);
  const inT = sum("RAW_MATERIAL_PICKUP");
  const outT = sum("FINISHED_PRODUCT_DELIVERY");
  return (
    <Card className="mb-5 p-4">
      <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
        <p className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Bulk in progress</p>
        <p className="text-[12.5px] text-muted tabular">
          {[raw && inT ? `${tonnesOf(inT)} in` : null, fg && outT ? `${tonnesOf(outT)} out` : null].filter(Boolean).join(" · ") || "Nothing weighed yet"} by their trucks so far ·{" "}
          <Link href="/operations/bulk" className="text-accent hover:underline">every bulk booking</Link></p>
      </div>
      <MiniTable rows={rows} pageSize={5} cols={[
        { h: "Bulk booking", sort: (b) => b.bulkNo, c: (b) => <div><Link href={`/operations/bulk/${b.id}`} className="font-mono text-[12.5px] text-accent hover:underline">{b.bulkNo}</Link>
          <p className="text-[11.5px] text-faint">{BULK_KIND[b.purpose]}</p></div> },
        { h: "Vessel or order", sort: (b) => bulkJob(b), c: (b) => <span>{bulkJob(b)}<span className="block text-[11.5px] text-faint">{b.supplierName ?? b.dischargeNo ?? ""}</span></span> },
        { h: "Product", sort: (b) => b.itemName, c: (b) => b.itemName ?? "—" },
        { h: "Trucks", right: true, sort: (b) => b.active, c: (b) => `${b.active} on it` },
        { h: "Loads", right: true, sort: (b) => b.loadsDone, c: (b) => `${b.loadsDone} of ${b.loadsPlanned}` },
        { h: "Collective weight", right: true, sort: (b) => toNumber(b.tonnes), c: (b) => <div className="min-w-32"><p className="font-semibold text-ink">{tonnesOf(b.tonnes)}</p>
          {b.expectedTonnes ? <><WeightBar tonnes={b.tonnes} expected={b.expectedTonnes} className="mt-1" /><p className="text-[11.5px] text-faint">of {tonnesOf(b.expectedTonnes)}</p></> : null}</div> },
        { h: "Status", sort: (b) => b.status, c: (b) => <Badge tone={BULK_STATUS[b.status][1]}>{BULK_STATUS[b.status][0]}</Badge> },
      ]} />
    </Card>
  );
}

/* ------------------------------------------------------------------ receiving */

/** Material trucks over the weighbridge: those to offload now, confirmed into a bay or refused, and what came in. A load goes into the store once offloaded and weighed empty. */
function Receiving() {
  const [open, setOpen] = useQueryState("ticket", parseAsString);
  const [truck, setTruck] = useTruckSearch();
  const list = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { operation: "RECEIPT", from: today(-2), to: today() }, { refetchInterval: 30_000 });
  const rows = React.useMemo(() => (list.data ?? []).filter((t) => !t.voidedAt && truckMatches(t.vehicleReg, truck)), [list.data, truck]);
  const cols = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [
    { accessorKey: "ticketNo", header: "Weighing", cell: ({ row: { original: t } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{t.ticketNo}</p><p className="text-[11.5px] text-faint">{relative(t.weighedAt)} · {t.source === "MANUAL" ? "by hand" : "scale"}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: t } }) => <div><p className="font-mono font-medium text-ink">{t.vehicleReg}</p><p className="text-[11.5px] text-faint">{t.supplierName ?? (t.apptNo ? `Company trip ${t.apptNo}` : "Supplier to match")}</p></div> },
    { accessorKey: "material", header: "Material", cell: ({ row: { original: t } }) => <div><p className="text-fg">{t.material ?? "—"}</p>{t.waybillNo ? <p className="text-[11.5px] text-faint">Waybill {t.waybillNo}</p> : null}</div> },
    { accessorKey: "netKg", header: "Weighed", meta: { align: "right" }, cell: ({ row: { original: t } }) => <div className="text-right"><p className="font-semibold tabular">{t.netKg ? kg(t.netKg) : kg(t.grossKg ?? t.tareKg)}</p><p className="text-[11.5px] text-faint">{t.netKg ? "net" : t.refusedAt ? "loaded, refused" : t.offloadedAt ? "loaded, offloaded" : "loaded, to offload"}</p></div> },
    { accessorKey: "outcome", header: "Status", cell: ({ row: { original: t } }) => <OutcomeBadge t={t} /> },
  ], []);
  return (
    <>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <p className="text-[13px] text-muted">Material trucks over the weighbridge in the last two days. A load goes into the store once offloaded and weighed empty.</p>
        <TruckSearch value={truck} onChange={setTruck} />
      </div>
      <div className="mb-6"><OffloadDesk truck={truck} onTicket={setOpen} /></div>
      <h2 className="mb-3 text-[15px] font-semibold text-ink">Material trucks</h2>
      <Card>
        <DataTable columns={cols} data={list.data ? rows : undefined} loading={list.isLoading} getRowId={(t) => t.id} onRowClick={(t) => setOpen(t.id)}
          empty={<EmptyState icon={<Truck />} title={truck ? `No material truck matching “${truck}” in the last two days` : "No material trucks in the last two days"} />} />
      </Card>
      <TicketSheet id={open} onClose={() => setOpen(null)} />
    </>
  );
}

/* ------------------------------------------------------------------ stock */

function Stock({ summary, raw, fg }: { summary: InventorySummary | undefined; raw: boolean; fg: boolean }) {
  if (!summary) return <Skeleton className="h-72" />;
  const below = new Set(summary.belowReorder);
  const groups: { title: string; kinds: ItemKind[] }[] = [
    ...(raw ? [{ title: "Raw materials and packaging", kinds: ["RAW_MATERIAL", "PACKAGING"] as ItemKind[] }] : []),
    ...(fg ? [{ title: "Finished goods", kinds: ["FINISHED_GOOD"] as ItemKind[] }] : []),
  ];
  return (
    <div className="grid gap-5">
      {groups.map((g) => {
        const rows = summary.items.filter((i) => g.kinds.includes(i.kind));
        const fg = g.kinds.includes("FINISHED_GOOD");
        return (
          <Card key={g.title}>
            <CardHeader title={g.title} />
            <div className="overflow-x-auto">
              <table className="w-full text-[13px]">
                <thead className="border-y border-border bg-surface-2 text-left text-[12px] text-muted">
                  <tr>
                    <th className="px-5 py-2 font-medium">Material</th>
                    {fg ? <th className="px-3 py-2 text-right font-medium">In the store</th> : <><th className="px-3 py-2 text-right font-medium">In the store</th><th className="px-3 py-2 text-right font-medium">In production</th></>}
                    <th className="px-3 py-2 text-right font-medium">Reorder level</th><th className="px-5 py-2 font-medium">Last movement</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {rows.map((i) => (
                    <tr key={i.id}>
                      <td className="px-5 py-2.5"><p className="font-medium text-ink">{i.name}</p><p className="font-mono text-[11.5px] text-faint">{i.code}</p></td>
                      {fg ? (
                        <td className={`px-3 py-2.5 text-right font-semibold tabular ${toNumber(i.inStore) < 0 ? "text-bad" : "text-ink"}`}>{qty(i.inStore, i.uom)}</td>
                      ) : <>
                        <td className="px-3 py-2.5 text-right font-semibold tabular text-ink">{qty(i.inWarehouse, i.uom)}{below.has(i.code) ? <Badge tone="warn" className="ml-2">Reorder</Badge> : null}</td>
                        <td className="px-3 py-2.5 text-right tabular text-muted">{qty(i.inProduction, i.uom)}</td>
                      </>}
                      <td className="px-3 py-2.5 text-right tabular text-muted">{i.reorderLevel ? qty(i.reorderLevel, i.uom) : "—"}</td>
                      <td className="px-5 py-2.5 text-muted">{relative(i.lastMovement)}</td>
                    </tr>
                  ))}
                  {!rows.length ? <tr><td colSpan={5} className="px-5 py-8 text-center text-muted">No materials set up.</td></tr> : null}
                </tbody>
              </table>
            </div>
          </Card>
        );
      })}
      {fg && summary.unrecordedOutput.length ? (
        <p className="rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad">
          More was dispatched than recorded as made for {summary.unrecordedOutput.join(", ")}. Record the production output.
        </p>
      ) : null}
      {fg && summary.dispatchedToday.length ? (
        <Card className="p-4"><p className="mb-2 text-[13px] font-semibold text-ink">Dispatched today</p>
          <ul className="grid gap-1 text-[13px]">{summary.dispatchedToday.map((d) => <li key={d.code} className="flex justify-between"><span>{d.name}</span><span className="tabular">{qty(d.quantity, d.uom)}</span></li>)}</ul>
        </Card>
      ) : null}
    </div>
  );
}

/* ------------------------------------------------------------------ movements */

function Movements({ items, fallback }: { items: Item[]; fallback: string }) {
  const [itemId, setItemId] = useQueryState("item", parseAsString.withDefault(""));
  const [location, setLocation] = useQueryState("location", parseAsString.withDefault(fallback));
  const [kind, setKind] = useQueryState("kind", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const list = useApi<Paged<Movement>>(`${OPS}/inventory/movements`, {
    itemId: itemId || undefined, location: location || undefined, kind: kind || undefined, from: from || undefined, to: to || undefined, page, size,
  }, { keepPrevious: true });
  const reset = () => setPage(null);
  const cols = React.useMemo<ColumnDef<Movement, unknown>[]>(() => [
    { accessorKey: "occurredAt", header: "When", cell: ({ row: { original: m } }) => <span className="text-muted">{dateTime(m.occurredAt)}</span> },
    { accessorKey: "itemName", header: "Material", cell: ({ row: { original: m } }) => <span className="text-fg">{m.itemName}</span> },
    { accessorKey: "location", header: "Where", cell: ({ row: { original: m } }) => <span className="text-muted">{LOCATION[m.location]}</span> },
    { accessorKey: "kind", header: "Movement", cell: ({ row: { original: m } }) => <div><p className="text-fg">{MOVEMENT_KIND[m.kind] ?? m.kind}</p>{m.sourceRef ? <p className="font-mono text-[11.5px] text-faint">{m.sourceRef}</p> : null}</div> },
    { accessorKey: "quantity", header: "Quantity", meta: { align: "right" }, cell: ({ row: { original: m } }) => <span className={`font-semibold tabular ${toNumber(m.quantity) < 0 ? "text-bad" : "text-good"}`}>{signedQty(m.quantity, m.uom)}</span> },
    { accessorKey: "balanceAfter", header: "Balance", meta: { align: "right" }, cell: ({ row: { original: m } }) => <span className="tabular">{qty(m.balanceAfter, m.uom)}</span> },
    { accessorKey: "actorName", header: "By", cell: ({ row: { original: m } }) => <div><p className="text-muted">{m.actorName}</p>{m.note ? <p className="max-w-[280px] truncate text-[11.5px] text-faint" title={m.note}>{m.note}</p> : null}</div> },
  ], []);
  return (
    <>
      <Toolbar>
        <NativeSelect value={itemId} onChange={(e) => { setItemId(e.target.value || null); reset(); }} className="h-9 w-56" aria-label="Material">
          <option value="">Every material</option>{items.map((i) => <option key={i.id} value={i.id}>{i.name}</option>)}
        </NativeSelect>
        <NativeSelect value={location} onChange={(e) => { setLocation(e.target.value || null); reset(); }} className="h-9 w-48" aria-label="Location">
          <option value="">Every location</option>{Object.entries(LOCATION).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </NativeSelect>
        <NativeSelect value={kind} onChange={(e) => { setKind(e.target.value || null); reset(); }} className="h-9 w-48" aria-label="Movement">
          <option value="">Every movement</option>{Object.entries(MOVEMENT_KIND).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </NativeSelect>
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); reset(); }} />
      </Toolbar>
      <Card>
        <DataTable columns={cols} data={list.data?.items} loading={list.isLoading} getRowId={(m) => String(m.id)} dense
          page={page} pageSize={size} total={list.data?.total ?? 0} onPageChange={setPage} onPageSizeChange={(n) => { setSize(n === 25 ? null : n); reset(); }}
          empty={<EmptyState icon={<WarehouseIcon />} title="No movements in this view" />} />
      </Card>
    </>
  );
}

/* ------------------------------------------------------------------ adjustments */

function Adjustments() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("PENDING"));
  const list = useApi<Adjustment[]>(`${OPS}/inventory/adjustments`, { status: status === "ALL" ? undefined : status });
  const [decide, setDecide] = React.useState<{ a: Adjustment; v: "approve" | "decline" } | null>(null);
  const act = useAction((x: { id: string; approve: boolean; note: string }) => api(`${OPS}/inventory/adjustments/${x.id}/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (_o, x) => x.approve ? "Adjustment approved: stock updated" : "Adjustment declined", invalidate });
  return (
    <>
      <Segmented className="mb-4" value={status} onChange={(v) => setStatus(v === "PENDING" ? null : v)} options={[
        { value: "PENDING", label: "Waiting for approval" }, { value: "APPROVED", label: "Approved" }, { value: "REJECTED", label: "Declined" }, { value: "ALL", label: "All" },
      ]} />
      {!list.data ? <Skeleton className="h-40" /> : !list.data.length ? <Card><EmptyState icon={<SlidersHorizontal />} title="No adjustments here" /></Card> : (
        <div className="grid gap-3 lg:grid-cols-2">
          {list.data.map((a) => <AdjustmentCard key={a.id} a={a} onDecide={can("OPERATIONS_APPROVE") && a.status === "PENDING" ? (v) => setDecide({ a, v }) : undefined} />)}
        </div>
      )}
      <DecideDialog value={decide?.v ?? null} onClose={() => setDecide(null)} what={decide?.a.adjNo ?? ""}
        figures={decide ? [["Material", decide.a.itemName], ["Where", LOCATION[decide.a.location]], ["Change", signedQty(decide.a.quantity, decide.a.uom)], ["Reason", REASON[decide.a.reason] ?? decide.a.reason]] : undefined}
        onDecide={(approve, note) => act.mutateAsync({ id: decide!.a.id, approve, note })}>
        {decide ? <p className="text-[13px] text-fg">{decide.a.note}</p> : null}
      </DecideDialog>
    </>
  );
}

/* ------------------------------------------------------------------ counts */

function Counts() {
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("SUBMITTED"));
  const list = useApi<Count[]>(`${OPS}/inventory/counts`, { status: status === "ALL" ? undefined : status });
  const [open, setOpen] = React.useState<Count | null>(null);
  return (
    <>
      <Segmented className="mb-4" value={status} onChange={(v) => setStatus(v === "SUBMITTED" ? null : v)} options={[
        { value: "SUBMITTED", label: "Waiting for approval" }, { value: "APPROVED", label: "Approved" }, { value: "REJECTED", label: "Declined" }, { value: "ALL", label: "All" },
      ]} />
      {!list.data ? <Skeleton className="h-40" /> : !list.data.length ? <Card><EmptyState icon={<ClipboardList />} title="No counts here" /></Card> : (
        <Card>
          <ul className="divide-y divide-border">
            {list.data.map((c) => {
              const off = c.lines.filter((l) => toNumber(l.variance) !== 0).length;
              return (
                <li key={c.id}>
                  <button type="button" onClick={() => setOpen(c)} className="flex w-full flex-wrap items-center justify-between gap-3 px-5 py-3 text-left hover:bg-surface-2">
                    <div><p className="font-medium text-ink"><span className="font-mono">{c.countNo}</span> · {LOCATION[c.location]}</p>
                      <p className="text-[12px] text-muted">{c.lines.length} items counted, {off} different from the ledger · {c.countedName}, {relative(c.countedAt)}</p></div>
                    <OpsBadge status={c.status} context="count" />
                  </button>
                </li>
              );
            })}
          </ul>
        </Card>
      )}
      <CountSheet count={open} onClose={() => setOpen(null)} />
    </>
  );
}

/* ------------------------------------------------------------------ materials */

function Materials() {
  const can = useCan();
  const items = useApi<Item[]>(`${OPS}/inventory/items`);
  const [edit, setEdit] = React.useState<Item | "new" | null>(null);
  const cols = React.useMemo<ColumnDef<Item, unknown>[]>(() => [
    { accessorKey: "name", header: "Material", cell: ({ row: { original: i } }) => <div><p className="font-medium text-ink">{i.name}</p><p className="font-mono text-[11.5px] text-faint">{i.code}</p></div> },
    { accessorKey: "kind", header: "Kind", cell: ({ row: { original: i } }) => <span className="text-muted">{ITEM_KIND[i.kind]}</span> },
    { accessorKey: "uom", header: "Unit", cell: ({ row: { original: i } }) => <span className="text-muted">{i.uom === "BAG" ? `Bags of ${toNumber(i.kgPerUnit)} kg` : UNIT[i.uom]}</span> },
    { accessorKey: "sku", header: "Sold as", cell: ({ row: { original: i } }) => <span className="font-mono text-[12px] text-muted">{i.sku ?? "—"}</span> },
    { accessorKey: "reorderLevel", header: "Reorder level", meta: { align: "right" }, cell: ({ row: { original: i } }) => <span className="tabular">{i.reorderLevel ? qty(i.reorderLevel, i.uom) : "—"}</span> },
    { accessorKey: "active", header: "", cell: ({ row: { original: i } }) => <div className="flex items-center justify-end gap-2">{i.active ? null : <Badge>Not in use</Badge>}
      {can("OPERATIONS_APPROVE") ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${i.name}`} onClick={(e) => { e.stopPropagation(); setEdit(i); }}><Pencil /></Button> : null}</div> },
  ], [can]);
  return (
    <>
      {can("OPERATIONS_APPROVE") ? <div className="mb-4 flex justify-end"><Button onClick={() => setEdit("new")}><Plus />Add a material</Button></div> : null}
      <Card><DataTable columns={cols} data={items.data?.filter((i) => i.kind !== "SPARE")} loading={items.isLoading} getRowId={(i) => i.id} paginate={false} /></Card>
      <ItemDialog value={edit} onClose={() => setEdit(null)} />
    </>
  );
}

function ItemDialog({ value, onClose }: { value: Item | "new" | null; onClose: () => void }) {
  const editing = value && value !== "new" ? value : null;
  const blank = { code: "", name: "", kind: "RAW_MATERIAL" as ItemKind, uom: "BAG", sku: "", kgPerUnit: "50", reorderLevel: "", active: true };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(editing ? { code: editing.code, name: editing.name, kind: editing.kind, uom: editing.uom, sku: editing.sku ?? "", kgPerUnit: editing.kgPerUnit ? String(toNumber(editing.kgPerUnit)) : "50",
      reorderLevel: editing.reorderLevel ? String(toNumber(editing.reorderLevel)) : "", active: editing.active } : blank);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const fg = f.kind === "FINISHED_GOOD";
  const save = useAction(() => api(editing ? `${OPS}/inventory/items/${editing.id}` : `${OPS}/inventory/items`, {
    method: editing ? "PATCH" : "POST",
    body: { code: f.code, name: f.name, kind: f.kind, uom: fg ? f.uom : null, sku: fg ? f.sku : null, kgPerUnit: fg && f.uom === "BAG" ? f.kgPerUnit : null,
      reorderLevel: f.reorderLevel || null, active: f.active },
  }), { success: editing ? "Material saved" : "Material added", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.name}` : "Add a material"}
      description="Code, kind and unit can't change once the material has stock movements."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!f.code.trim() || !f.name.trim() || (fg && !f.sku.trim())} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Code" hint="Capital letters, digits, dots or dashes"><Input value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
        <Field label="Name"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} maxLength={120} /></Field>
        <Field label="Kind">
          <NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as ItemKind })}>
            {Object.entries(ITEM_KIND).filter(([k]) => k !== "SPARE").map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Reorder level" hint={fg ? "In bags or tonnes" : f.kind === "PACKAGING" ? "In pieces" : "In tonnes"}><Input inputMode="decimal" value={f.reorderLevel} onChange={(e) => setF({ ...f, reorderLevel: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        {fg ? <>
          <Field label="Product code it is sold as"><Input value={f.sku} onChange={(e) => setF({ ...f, sku: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
          <Field label="Sold in">
            <NativeSelect value={f.uom} onChange={(e) => setF({ ...f, uom: e.target.value })}><option value="BAG">Bags</option><option value="TONNE">Tonnes (bulk)</option></NativeSelect>
          </Field>
          {f.uom === "BAG" ? <Field label="Bag weight (kg)"><Input inputMode="decimal" value={f.kgPerUnit} onChange={(e) => setF({ ...f, kgPerUnit: decimalInput(e.target.value) })} className="text-right tabular" /></Field> : null}
        </> : null}
        <Field label="In use">
          <NativeSelect value={f.active ? "yes" : "no"} onChange={(e) => setF({ ...f, active: e.target.value === "yes" })}><option value="yes">Yes</option><option value="no">No</option></NativeSelect>
        </Field>
      </div>
    </Dialog>
  );
}

type Spare = { itemId: string; code: string; name: string; uom: string; critical: boolean; reorderLevel: string | null; quantity: string; belowReorder: boolean };
const spareQty = (v: string | number) => toNumber(v).toLocaleString("en-GH", { maximumFractionDigits: 3 });
const SPARE_UNITS: Record<string, string> = { PIECE: "pieces", SET: "sets", LITRE: "litres", KG: "kg", METRE: "metres" };

function Stores() {
  const can = useCan();
  const list = useApi<Spare[]>(`${OPS}/inventory/stores`, undefined, { refetchInterval: 60_000 });
  const [issue, setIssue] = React.useState<Spare | "pick" | null>(null);
  const [edit, setEdit] = React.useState<Spare | "new" | null>(null);
  const issuer = can("RAW_MATERIALS_MANAGE") || can("WAREHOUSE_RECEIVE");
  const manage = can("OPERATIONS_APPROVE");
  const rows = list.data ?? [];
  const cols = React.useMemo<ColumnDef<Spare, unknown>[]>(() => [
    { accessorKey: "name", header: "Spare part", cell: ({ row: { original: i } }) => <div><p className="font-medium text-ink">{i.name}</p><p className="font-mono text-[11.5px] text-faint">{i.code}</p></div> },
    { id: "flags", header: "Status", cell: ({ row: { original: i } }) => <div className="flex flex-wrap gap-1.5">
      {i.critical ? <Badge tone="warn">Critical</Badge> : null}{i.belowReorder ? <Badge tone="bad">Below reorder level</Badge> : null}</div> },
    { accessorKey: "quantity", header: "In stores", meta: { align: "right" }, cell: ({ row: { original: i } }) => <span className="tabular">{spareQty(i.quantity)} {SPARE_UNITS[i.uom] ?? i.uom}</span> },
    { accessorKey: "reorderLevel", header: "Reorder level", meta: { align: "right" }, cell: ({ row: { original: i } }) => <span className="tabular">{i.reorderLevel === null ? "—" : spareQty(i.reorderLevel)}</span> },
    { id: "act", header: "", cell: ({ row: { original: i } }) => {
      const short = i.reorderLevel === null ? 0 : Math.round((toNumber(i.reorderLevel) - toNumber(i.quantity)) * 1000) / 1000;
      return (
        <div className="flex flex-wrap items-center justify-end gap-2">
          {issuer ? <Button size="sm" disabled={toNumber(i.quantity) <= 0} onClick={() => setIssue(i)}>Issue</Button> : null}
          <Button size="sm" variant="ghost" asChild><Link href={`/procurement/requisitions?new=1&item=${i.itemId}${short > 0 ? `&qty=${short}` : ""}&source=REORDER`}>Request more</Link></Button>
          {manage ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${i.name}`} onClick={() => setEdit(i)}><Pencil /></Button> : null}
        </div>
      );
    } },
  ], [issuer, manage]);
  return (
    <>
      <div className="mb-4 flex flex-wrap justify-end gap-2">
        {issuer ? <Button variant="primary" onClick={() => setIssue("pick")}>Issue a spare part</Button> : null}
        {manage ? <Button onClick={() => setEdit("new")}><Plus />Add a spare part</Button> : null}
      </div>
      <Card><DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(i) => i.itemId} paginate={false}
        empty={<p className="py-10 text-center text-muted">No spare parts in the stores yet</p>} /></Card>
      <IssueDialog value={issue} spares={rows} onClose={() => setIssue(null)} />
      <SpareDialog value={edit} onClose={() => setEdit(null)} />
    </>
  );
}

function IssueDialog({ value, spares, onClose }: { value: Spare | "pick" | null; spares: Spare[]; onClose: () => void }) {
  const [f, setF] = React.useState({ itemId: "", quantity: "", department: "", note: "" });
  React.useEffect(() => { if (value) setF({ itemId: value === "pick" ? "" : value.itemId, quantity: "", department: "", note: "" }); }, [value]);
  const spare = spares.find((i) => i.itemId === f.itemId);
  const save = useAction(() => api(`${OPS}/inventory/stores/issues`, { body: { itemId: f.itemId, quantity: f.quantity, department: f.department.trim(), note: f.note.trim() || null } }),
    { success: "Spare part issued", invalidate });
  const ok = !!spare && toNumber(f.quantity) > 0 && toNumber(f.quantity) <= toNumber(spare.quantity) && f.department.trim().length >= 2;
  return (
    <ConfirmDialog open={!!value} onClose={onClose} title="Issue a spare part" description="Record what leaves the stores and the department it goes to."
      figures={[["Spare part", spare?.name], ["In the stores after", spare && f.quantity ? spareQty(toNumber(spare.quantity) - toNumber(f.quantity)) : "—"]]}
      action="Issue" disabled={!ok} onConfirm={() => save.mutateAsync(undefined)}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Spare part"><NativeSelect value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}>
          <option value="">Choose</option>{spares.filter((i) => toNumber(i.quantity) > 0).map((i) => <option key={i.itemId} value={i.itemId}>{i.name}</option>)}</NativeSelect></Field>
        <Field label={`Quantity${spare ? ` (${SPARE_UNITS[spare.uom] ?? spare.uom})` : ""}`} error={spare && toNumber(f.quantity) > toNumber(spare.quantity) ? `Only ${spareQty(spare.quantity)} in the stores` : undefined}>
          <Input inputMode="decimal" value={f.quantity} onChange={(e) => setF({ ...f, quantity: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Issued to (department)" className="sm:col-span-2" error={tooShort(f.department, 2)}><Input value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })} maxLength={60} /></Field>
      </div>
      <Field label="Note (optional)"><Textarea rows={2} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} /></Field>
    </ConfirmDialog>
  );
}

function SpareDialog({ value, onClose }: { value: Spare | "new" | null; onClose: () => void }) {
  return value ? <SpareForm key={value === "new" ? "new" : value.itemId} value={value} onClose={onClose} /> : null;
}

function SpareForm({ value, onClose }: { value: Spare | "new"; onClose: () => void }) {
  const editing = value === "new" ? null : value;
  const [f, setF] = React.useState(editing
    ? { code: editing.code, name: editing.name, uom: editing.uom, reorderLevel: editing.reorderLevel === null ? "" : String(editing.reorderLevel), critical: editing.critical }
    : { code: "", name: "", uom: "PIECE", reorderLevel: "", critical: false });
  const codeBad = f.code !== "" && !/^[A-Z0-9][A-Z0-9.-]{1,39}$/.test(f.code);
  const levelBad = f.reorderLevel !== "" && !/^\d+(\.\d{1,3})?$/.test(f.reorderLevel);
  const save = useAction(() => api(editing ? `${OPS}/inventory/items/${editing.itemId}` : `${OPS}/inventory/items`, {
    method: editing ? "PATCH" : "POST",
    body: { code: f.code, name: f.name, kind: "SPARE", uom: f.uom, sku: null, kgPerUnit: null, reorderLevel: f.reorderLevel || null, active: true, critical: f.critical },
  }), { success: editing ? "Spare part saved" : "Spare part added", invalidate, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.name}` : "Add a spare part"}
      description="Code and unit can't change once the part has stock movements."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!f.code.trim() || !f.name.trim() || codeBad || levelBad} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Code" hint="Capital letters, digits, dots or dashes" error={codeBad ? "Use capital letters, digits, dots or dashes, 2 to 40 characters" : undefined}><Input value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
        <Field label="Name"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} maxLength={120} /></Field>
        <Field label="Counted in"><NativeSelect value={f.uom} onChange={(e) => setF({ ...f, uom: e.target.value })}>
          {Object.entries(SPARE_UNITS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
        <Field label="Reorder level" error={levelBad ? "Enter a number with up to 3 decimals" : undefined}><Input inputMode="decimal" value={f.reorderLevel} onChange={(e) => setF({ ...f, reorderLevel: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Critical" hint="Plant stops or is at risk without it"><NativeSelect value={f.critical ? "yes" : "no"} onChange={(e) => setF({ ...f, critical: e.target.value === "yes" })}><option value="no">No</option><option value="yes">Yes</option></NativeSelect></Field>
      </div>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ packaging, adjustments, counts */

function PackagingDialog({ open, onClose, items }: { open: boolean; onClose: () => void; items: Item[] }) {
  const packaging = items.filter((i) => i.kind === "PACKAGING" && i.active);
  const [f, setF] = React.useState({ itemId: "", quantity: "", supplierName: "", deliveryNote: "", note: "" });
  const [id, setId] = React.useState("");
  React.useEffect(() => { if (open) { setF({ itemId: packaging[0]?.id ?? "", quantity: "", supplierName: "", deliveryNote: "", note: "" }); setId(newKey()); } }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const item = packaging.find((i) => i.id === f.itemId);
  const save = useAction(() => api(`${OPS}/inventory/packaging-receipts`, { body: { id, itemId: f.itemId, quantity: f.quantity, supplierName: f.supplierName, deliveryNote: f.deliveryNote || null, note: f.note || null } }),
    { success: "Packaging received into the store", invalidate });
  const ok = !!item && toNumber(f.quantity) > 0 && f.supplierName.trim().length >= 2;
  return (
    <ConfirmDialog open={open} onClose={onClose} title="Receive packaging" description="Sacks and other packaging counted in. Raw materials come in over the weighbridge."
      figures={[["Material", item?.name], ["Quantity", f.quantity ? qty(f.quantity, "PIECE") : "—"], ["In the store after", item && f.quantity ? qty(toNumber(item.inWarehouse) + toNumber(f.quantity), "PIECE") : "—"]]}
      action="Receive" disabled={!ok} onConfirm={() => save.mutateAsync(undefined)}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Material"><NativeSelect value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}>{packaging.map((i) => <option key={i.id} value={i.id}>{i.name}</option>)}</NativeSelect></Field>
        <Field label="Quantity (pieces)"><Input inputMode="numeric" value={f.quantity} onChange={(e) => setF({ ...f, quantity: e.target.value.replace(/\D/g, "") })} className="text-right tabular" /></Field>
        <Field label="Supplier"><Input value={f.supplierName} onChange={(e) => setF({ ...f, supplierName: e.target.value })} maxLength={120} /></Field>
        <Field label="Delivery note"><Input value={f.deliveryNote} onChange={(e) => setF({ ...f, deliveryNote: e.target.value })} maxLength={60} /></Field>
      </div>
      <Field label="Note (optional)"><Textarea rows={2} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} /></Field>
    </ConfirmDialog>
  );
}

function AdjustmentDialog({ open, onClose, items }: { open: boolean; onClose: () => void; items: Item[] }) {
  const can = useCan();
  const locations = (Object.keys(LOCATION) as Location[]).filter((l) => l === "FINISHED_GOODS" ? can("FINISHED_GOODS_MANAGE") : can("RAW_MATERIALS_MANAGE"));
  const [f, setF] = React.useState({ location: "" as Location | "", itemId: "", direction: "-1", quantity: "", reason: "SPILLAGE", note: "" });
  React.useEffect(() => { if (open) setF({ location: locations[0] ?? "", itemId: "", direction: "-1", quantity: "", reason: "SPILLAGE", note: "" }); }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const choices = f.location ? items.filter((i) => i.active && fitsLocation(i, f.location as Location)) : [];
  const item = choices.find((i) => i.id === f.itemId);
  const signed = f.quantity ? String(toNumber(f.quantity) * Number(f.direction)) : "";
  const save = useAction(() => api(`${OPS}/inventory/adjustments`, { body: { itemId: f.itemId, location: f.location, quantity: signed, reason: f.reason, note: f.note } }),
    { success: "Adjustment sent to the supervisor", invalidate });
  const ok = !!item && toNumber(f.quantity) > 0 && f.note.trim().length >= 3;
  return (
    <ConfirmDialog open={open} onClose={onClose} title="Request a stock adjustment" description="The operations supervisor approves it before the stock changes."
      figures={[["Now", item ? qty(balanceAt(item, f.location as Location), item.uom) : "—"], ["Change", item && signed ? signedQty(signed, item.uom) : "—"],
        ["After", item && signed ? qty(toNumber(balanceAt(item, f.location as Location)) + toNumber(signed), item.uom) : "—"]]}
      action="Send for approval" disabled={!ok} onConfirm={() => save.mutateAsync(undefined)}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Where"><NativeSelect value={f.location} onChange={(e) => setF({ ...f, location: e.target.value as Location, itemId: "" })}>{locations.map((l) => <option key={l} value={l}>{LOCATION[l]}</option>)}</NativeSelect></Field>
        <Field label="Material"><NativeSelect value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}><option value="">Choose…</option>{choices.map((i) => <option key={i.id} value={i.id}>{i.name}</option>)}</NativeSelect></Field>
        <Field label="Change"><NativeSelect value={f.direction} onChange={(e) => setF({ ...f, direction: e.target.value })}><option value="-1">Take off</option><option value="1">Add</option></NativeSelect></Field>
        <Field label={`Quantity${item ? ` (${UNIT[item.uom]})` : ""}`}><Input inputMode="decimal" value={f.quantity} onChange={(e) => setF({ ...f, quantity: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Reason"><NativeSelect value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })}>{Object.entries(REASON).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
      </div>
      <Field label="What happened"><Textarea rows={3} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} /></Field>
    </ConfirmDialog>
  );
}

function CountDialog({ open, onClose, items }: { open: boolean; onClose: () => void; items: Item[] }) {
  const can = useCan();
  const locations = (Object.keys(LOCATION) as Location[]).filter((l) => l === "FINISHED_GOODS" ? can("FINISHED_GOODS_MANAGE") : can("RAW_MATERIALS_MANAGE"));
  const [location, setLocation] = React.useState<Location | "">("");
  const [counted, setCounted] = React.useState<Record<string, string>>({});
  const [note, setNote] = React.useState("");
  React.useEffect(() => { if (open) { setLocation(locations[0] ?? ""); setCounted({}); setNote(""); } }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const rows = location ? items.filter((i) => i.active && fitsLocation(i, location)) : [];
  const lines = rows.filter((i) => counted[i.id] !== undefined && counted[i.id] !== "").map((i) => ({ itemId: i.id, countedQty: counted[i.id] }));
  const off = rows.filter((i) => counted[i.id] && toNumber(counted[i.id]) !== toNumber(balanceAt(i, location as Location))).length;
  const save = useAction(() => api(`${OPS}/inventory/counts`, { body: { location, note: note || null, lines } }),
    { success: "Count sent to the supervisor", invalidate });
  return (
    <ConfirmDialog open={open} onClose={onClose} title="Submit a stock count" wide
      description="Enter what you counted; leave a line empty to skip it. The supervisor approves it and the ledger is set to match."
      figures={[["Items counted", lines.length], ["Different from the ledger", off]]}
      action="Send for approval" disabled={!lines.length} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label="Where"><NativeSelect value={location} onChange={(e) => { setLocation(e.target.value as Location); setCounted({}); }}>{locations.map((l) => <option key={l} value={l}>{LOCATION[l]}</option>)}</NativeSelect></Field>
      <div className="overflow-hidden rounded-xl border border-border">
        <table className="w-full text-[13px]">
          <thead className="bg-surface-2 text-left text-[12px] text-muted"><tr><th className="px-3 py-2 font-medium">Material</th><th className="px-3 py-2 text-right font-medium">Ledger</th><th className="w-40 px-3 py-2 text-right font-medium">Counted</th></tr></thead>
          <tbody className="divide-y divide-border">
            {rows.map((i) => (
              <tr key={i.id}><td className="px-3 py-2">{i.name}</td><td className="px-3 py-2 text-right tabular text-muted">{qty(balanceAt(i, location as Location), i.uom)}</td>
                <td className="px-3 py-1.5"><Input inputMode="decimal" aria-label={`${i.name} counted`} value={counted[i.id] ?? ""} onChange={(e) => setCounted({ ...counted, [i.id]: decimalInput(e.target.value) })} className="h-8 text-right tabular" /></td></tr>
            ))}
          </tbody>
        </table>
      </div>
      <Field label="Note (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} /></Field>
    </ConfirmDialog>
  );
}
