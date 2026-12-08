"use client";

import { Button, Card, CardHeader, type ColumnDef, DataTable, dateTime, EmptyState, money, NativeSelect, PageHeader, toNumber } from "@pms/ui";
import { Fuel as FuelIcon, Plus } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FuelBadge, FuelLogDialog, FuelRequestDialog, FuelSheet, truckOptions } from "@/components/fleet/fuel";
import { Tile } from "@/components/operations/bits";
import { Toolbar } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import type { Fuel, FuelSummary } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { OPS, type Vehicle } from "@/lib/operations";

const litres = (v: string | null) => (v ? `${toNumber(v).toLocaleString("en-GH", { maximumFractionDigits: 1 })} L` : "—");

/** Fuel for the company's trucks: asked for, approved by someone else, issued at the pump; and what each truck uses. */
export default function FuelPage() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("OPEN"));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [asking, setAsking] = React.useState(false);
  const [log, setLog] = React.useState<{ id: string; regNo: string } | null>(null);
  const summary = useApi<FuelSummary>(`${OPS}/fleet/fuel/summary`, undefined, { refetchInterval: 60_000 });
  const list = useApi<Fuel[]>(`${OPS}/fleet/fuel`, { status: status === "ALL" ? undefined : status }, { keepPrevious: true, refetchInterval: 60_000 });
  const vehicles = useApi<Vehicle[]>(`${OPS}/fleet/vehicles`);
  const current = open ? list.data?.find((f) => f.id === open) ?? null : null;
  const s = summary.data;
  const cols = React.useMemo<ColumnDef<Fuel, unknown>[]>(() => [
    { accessorKey: "requestNo", header: "Request", cell: ({ row: { original: f } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{f.requestNo}</p><p className="text-[11.5px] text-faint">{dateTime(f.requestedAt)}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck · driver", cell: ({ row: { original: f } }) => <div><p className="font-mono text-[13px] font-semibold text-ink">{f.vehicleReg}</p><p className="text-[11.5px] text-faint">{f.driverName ?? "—"}{f.apptNo ? ` · ${f.apptNo}` : ""}</p></div> },
    { id: "litres", header: "Litres", meta: { align: "right" }, cell: ({ row: { original: f } }) => <div className="text-right tabular"><p className="text-fg">{litres(f.issuedLitres ?? f.approvedLitres ?? f.litres)}</p>
      <p className="text-[11.5px] text-faint">{f.issuedLitres ? "issued" : f.approvedLitres ? "approved" : "asked"}</p></div> },
    { id: "cost", header: "Cost", meta: { align: "right" }, cell: ({ row: { original: f } }) => <span className="block text-right tabular text-muted">{f.amount ? money(f.amount) : "—"}</span> },
    { id: "for", header: "For", cell: ({ row: { original: f } }) => <span className="text-muted">{f.reason}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: f } }) => <FuelBadge status={f.status} /> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Fleet" title="Fuel" description="Asked for by a driver or the appointments office, approved by someone else, then issued at the pump."
        actions={can("FUEL_REQUEST") ? <Button variant="primary" onClick={() => setAsking(true)}><Plus />Ask for fuel</Button> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="Waiting for approval" value={s?.pending ?? "—"} tone={s?.pending ? "warn" : undefined} />
        <Tile label="Approved, at the pump" value={s?.approved ?? "—"} />
        <Tile label="Litres this month" value={s ? litres(s.litres) : "—"} sub={s ? `Last month ${litres(s.last_litres)}` : undefined} />
        <Tile label="Cost this month" value={s ? money(s.amount) : "—"} sub={s ? `Last month ${money(s.last_amount)}` : undefined} />
      </div>
      <Toolbar>
        <NativeSelect value={status} onChange={(e) => setStatus(e.target.value === "OPEN" ? null : e.target.value)} className="h-9 w-56" aria-label="Status">
          <option value="OPEN">Waiting or approved</option><option value="PENDING">Waiting for approval</option><option value="APPROVED">Approved, at the pump</option>
          <option value="ISSUED">Issued</option><option value="REJECTED">Not approved</option><option value="CANCELLED">Withdrawn</option><option value="ALL">All</option>
        </NativeSelect>
      </Toolbar>
      <div className="grid gap-5 xl:grid-cols-[1fr_340px]">
        <Card>
          <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(f) => f.id} onRowClick={(f) => setOpen(f.id)}
            empty={<EmptyState icon={<FuelIcon />} title="No fuel requests here" />} />
        </Card>
        <Card>
          <CardHeader title="By truck this month" description="Open a truck for its fuel log and kilometres per litre." />
          <ul className="divide-y divide-border border-t border-border">
            {(s?.byTruck ?? []).map((t) => (
              <li key={t.id}>
                <button type="button" className="flex w-full items-center justify-between gap-3 px-5 py-2.5 text-left text-[13px] hover:bg-surface-2" onClick={() => setLog({ id: t.id, regNo: t.reg_no })}>
                  <span><span className="font-mono font-semibold text-ink">{t.reg_no}</span><span className="block text-[11.5px] text-faint">{t.fills} fill{t.fills === 1 ? "" : "s"}</span></span>
                  <span className="text-right tabular"><span className="block text-fg">{litres(t.litres)}</span><span className="text-[11.5px] text-faint">{money(t.amount)}</span></span>
                </button>
              </li>
            ))}
            {s && !s.byTruck.length ? <li className="px-5 py-6 text-center text-[13px] text-muted">No fuel issued this month.</li> : null}
          </ul>
          <div className="border-t border-border p-3">
            <NativeSelect value="" onChange={(e) => { const v = vehicles.data?.find((x) => x.id === e.target.value); if (v) setLog({ id: v.id, regNo: v.regNo }); }} aria-label="Fuel log of a truck">
              <option value="">Fuel log of another truck…</option>{(vehicles.data ?? []).map((v) => <option key={v.id} value={v.id}>{v.regNo}</option>)}
            </NativeSelect>
          </div>
        </Card>
      </div>
      <FuelRequestDialog open={asking} onClose={() => setAsking(false)} endpoint={`${OPS}/fleet/fuel`} trucks={truckOptions(vehicles.data)} />
      <FuelSheet request={current} onClose={() => setOpen(null)} />
      <FuelLogDialog truck={log} onClose={() => setLog(null)} />
    </>
  );
}
