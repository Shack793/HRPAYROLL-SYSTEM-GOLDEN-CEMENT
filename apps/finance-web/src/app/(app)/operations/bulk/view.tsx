"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, dateTime, EmptyState, NativeSelect, PageHeader, Segmented, toNumber } from "@pms/ui";
import { Boxes, Plus } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { WeightBar } from "@/components/fleet/bulk-booking";
import { Tile } from "@/components/operations/bits";
import { matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { BULK_KIND, BULK_STATUS, type BulkBooking, bulkJob } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { OPS, tonnesOf } from "@/lib/operations";

/**
 * Bulk bookings: several trucks booked at once for a vessel's discharge or a large order. Each row adds up what its trucks
 * brought over the weighbridge (the collective weight) against what the discharge or the order expects.
 */
export default function BulkBookings() {
  const can = useCan();
  const router = useRouter();
  const [state, setState] = useQueryState("state", parseAsString.withDefault("ACTIVE"));
  const [kind, setKind] = useQueryState("kind", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const list = useApi<BulkBooking[]>(`${OPS}/bulk-bookings`, { state: "ALL" }, { keepPrevious: true, refetchInterval: 60_000 });
  const all = list.data ?? [];
  const live = all.filter((b) => b.status === "IN_PROGRESS" || b.status === "ON_HOLD");
  const rows = (state === "ACTIVE" ? live : state === "DONE" ? all.filter((b) => b.status === "COMPLETED" || b.status === "CANCELLED") : all)
    .filter((b) => (!kind || b.purpose === kind) && matchesQuery(q, b.bulkNo, b.dischargeNo, b.vesselName, b.voyageNo, b.billOfLading, b.supplierName,
      b.itemName, b.orderNo, b.customerName, b.source));
  const cols = React.useMemo<ColumnDef<BulkBooking, unknown>[]>(() => [
    { accessorKey: "bulkNo", header: "Bulk booking", cell: ({ row: { original: b } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{b.bulkNo}</p>
      <p className="text-[11.5px] text-faint">{BULK_KIND[b.purpose]}</p></div> },
    { id: "job", accessorFn: (b) => bulkJob(b).toLowerCase(), header: "Vessel or order", cell: ({ row: { original: b } }) => <div><p className="text-fg">{bulkJob(b)}</p>
      <p className="text-[11.5px] text-faint">{b.purpose === "RAW_MATERIAL_PICKUP" ? [b.dischargeNo, b.billOfLading ? `BL ${b.billOfLading}` : null].filter(Boolean).join(" · ") : b.itemName}</p></div> },
    { id: "product", accessorFn: (b) => (b.itemName ?? "").toLowerCase(), header: "Product", cell: ({ row: { original: b } }) => b.itemName ?? <span className="text-faint">—</span> },
    { id: "party", accessorFn: (b) => (b.supplierName ?? b.customerName ?? "").toLowerCase(), header: "Supplier · customer",
      cell: ({ row: { original: b } }) => b.supplierName ?? b.customerName ?? "—" },
    { id: "trucks", accessorFn: (b) => b.bookings - b.cancelled, header: "Trucks", meta: { align: "right" }, cell: ({ row: { original: b } }) => <div className="text-right tabular">
      <p className="text-fg">{b.bookings - b.cancelled}</p><p className="text-[11.5px] text-faint">{b.active} on it · {b.completed} done</p></div> },
    { accessorKey: "loadsDone", header: "Loads", meta: { align: "right" }, cell: ({ row: { original: b } }) => <span className="tabular">{b.loadsDone} of {b.loadsPlanned}</span> },
    { id: "tonnes", accessorFn: (b) => toNumber(b.tonnes), header: "Collective weight", meta: { align: "right" }, cell: ({ row: { original: b } }) => (
      <div className="min-w-32 text-right tabular"><p className="font-semibold text-ink">{tonnesOf(b.tonnes)}</p>
        {b.expectedTonnes ? <><WeightBar tonnes={b.tonnes} expected={b.expectedTonnes} className="mt-1" />
          <p className="text-[11.5px] text-faint">of {tonnesOf(b.expectedTonnes)}</p></> : null}</div>) },
    { accessorKey: "departAt", header: "Leaves · back by", cell: ({ row: { original: b } }) => <div><p className="text-fg">{dateTime(b.departAt)}</p><p className="text-[11.5px] text-faint">{dateTime(b.returnBy)}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: b } }) => <Badge tone={BULK_STATUS[b.status][1]}>{BULK_STATUS[b.status][0]}</Badge> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Bulk bookings"
        description="Several trucks booked at once for a vessel's discharge or a large order. Their weight adds up as they come over the weighbridge."
        actions={can("APPOINTMENTS_MANAGE") ? <Button asChild variant="primary"><Link href="/operations/appointments?bulk=1"><Plus />Book trucks in bulk</Link></Button> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="In progress" value={list.data ? live.filter((b) => b.status === "IN_PROGRESS").length : "—"} />
        <Tile label="On hold" value={list.data ? live.filter((b) => b.status === "ON_HOLD").length : "—"} tone={live.some((b) => b.status === "ON_HOLD") ? "warn" : undefined} />
        <Tile label="Trucks on them now" value={list.data ? live.reduce((s, b) => s + b.active, 0) : "—"} />
        <Tile label="Weighed in so far" value={list.data ? tonnesOf(live.reduce((s, b) => s + toNumber(b.tonnes), 0)) : "—"} sub="Bulk bookings in progress or on hold" />
      </div>
      <Toolbar>
        <Segmented value={state} onChange={(v) => setState(v === "ACTIVE" ? null : v)} options={[
          { value: "ACTIVE", label: "In progress", count: live.length }, { value: "DONE", label: "Done" }, { value: "ALL", label: "All" },
        ]} />
        <NativeSelect value={kind} onChange={(e) => setKind(e.target.value || null)} className="h-9 w-48" aria-label="Raw material or finished product">
          <option value="">Raw and finished</option><option value="RAW_MATERIAL_PICKUP">Raw material</option><option value="FINISHED_PRODUCT_DELIVERY">Finished product</option>
        </NativeSelect>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Bulk no., vessel, BL, supplier, order…" className="w-72" />
      </Toolbar>
      <Card>
        <DataTable columns={cols} data={rows} loading={list.isLoading} getRowId={(b) => b.id} onRowClick={(b) => router.push(`/operations/bulk/${b.id}`)}
          empty={<EmptyState icon={<Boxes />} title={state === "ACTIVE" ? "No bulk booking in progress" : "No bulk booking"} />} />
      </Card>
    </>
  );
}
