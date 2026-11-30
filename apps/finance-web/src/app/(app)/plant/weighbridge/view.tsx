"use client";

import { Button, Card, type ColumnDef, DataTable, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, relative, Segmented, toNumber } from "@pms/ui";
import { Flag, Plus, Scale } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Figures, OpsBadge, Tile } from "@/components/operations/bits";
import { TicketSheet } from "@/components/operations/ticket-sheet";
import { DateRange, SearchBox, Toolbar, today } from "@/components/toolbar";
import { api, newKey, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { decimalInput, type Item, kg, OPS, type Supplier, TICKET_KIND, type Ticket, type VehicleLookup, type WeighbridgeSummary } from "@/lib/operations";

const STATUSES = [
  { value: "IN_PROGRESS", label: "In progress" }, { value: "AWAITING_OFFLOAD", label: "Waiting for offload" }, { value: "HELD", label: "Held" },
  { value: "COMPLETED", label: "Completed" }, { value: "CANCELLED", label: "Cancelled" }, { value: "ALL", label: "All" },
];

/** Trucks bringing raw materials in: company trips weighed out and back, supplier trucks weighed in and out. */
export default function Weighbridge() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("IN_PROGRESS"));
  const [kind, setKind] = useQueryState("kind", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(today(-30)));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [weighing, setWeighing] = React.useState(false);
  const summary = useApi<WeighbridgeSummary>(`${OPS}/weighbridge/summary`, undefined, { refetchInterval: 30_000 });
  const tickets = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, {
    status: status === "ALL" ? undefined : status, kind: kind || undefined, q: q || undefined,
    from: status === "IN_PROGRESS" ? undefined : from, to: status === "IN_PROGRESS" ? undefined : to,
  }, { refetchInterval: 30_000, keepPrevious: true });
  const s = summary.data;
  const receivedKg = s?.receivedToday.reduce((sum, r) => sum + toNumber(r.kg), 0) ?? 0;

  const cols = React.useMemo<ColumnDef<Ticket, unknown>[]>(() => [
    { accessorKey: "ticketNo", header: "Ticket", cell: ({ row: { original: t } }) => <div><p className="font-mono text-[12.5px] font-medium text-ink">{t.ticketNo}</p><p className="text-[11.5px] text-faint">{relative(t.firstAt)}</p></div> },
    { accessorKey: "vehicleReg", header: "Truck", cell: ({ row: { original: t } }) => <div><p className="font-mono text-[13px] font-semibold text-ink">{t.vehicleReg}</p><p className="text-[11.5px] text-faint">{TICKET_KIND[t.kind]}{t.apptNo ? ` · ${t.apptNo}` : ""}</p></div> },
    { accessorKey: "itemName", header: "Material", cell: ({ row: { original: t } }) => <div><p className="text-fg">{t.itemName}</p><p className="text-[11.5px] text-faint">{t.supplierName}{t.waybillNo ? ` · ${t.waybillNo}` : ""}</p></div> },
    { accessorKey: "firstKg", header: "First", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular">{kg(t.firstKg)}</span> },
    { accessorKey: "secondKg", header: "Second", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular text-muted">{kg(t.secondKg)}</span> },
    { accessorKey: "netKg", header: "Net", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="font-semibold tabular">{kg(t.netKg)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: t } }) => <div className="flex items-center gap-1.5"><OpsBadge status={t.status} context={t.kind === "FLEET_PICKUP" ? "trip" : undefined} />{t.flag && !t.flagClosedAt ? <Flag className="size-3.5 text-warn" aria-label="Flagged" /> : null}</div> },
  ], []);

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Weighbridge" description="Raw materials coming in: weighed, offloaded into the store, and weighed again."
        actions={can("WEIGHBRIDGE_RECORD") ? <Button variant="primary" onClick={() => setWeighing(true)}><Plus />First weighing</Button> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="On site or out" value={s?.open ?? "—"} sub="Waiting for the second weighing" />
        <Tile label="Waiting for offload" value={s?.awaiting_offload ?? "—"} tone={s?.awaiting_offload ? "warn" : undefined} sub="The store confirms what came off" />
        <Tile label="Held" value={s?.held ?? "—"} tone={s?.held ? "bad" : undefined} sub="For the operations supervisor" />
        <Tile label="Received today" value={kg(receivedKg)} sub={s?.receivedToday.map((r) => `${r.name} ${r.trucks}`).join(" · ") || "No trucks yet"} />
      </div>
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Ticket, truck, supplier, waybill" />
        <Segmented value={status} onChange={(v) => setStatus(v === "IN_PROGRESS" ? null : v)} options={STATUSES} />
        <NativeSelect value={kind} onChange={(e) => setKind(e.target.value || null)} className="h-9 w-48" aria-label="Kind">
          <option value="">Every kind</option><option value="FLEET_PICKUP">Company trips</option><option value="SUPPLIER_DELIVERY">Supplier deliveries</option>
        </NativeSelect>
        {status !== "IN_PROGRESS" ? <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); }} /> : null}
      </Toolbar>
      <Card>
        <DataTable columns={cols} data={tickets.data} loading={tickets.isLoading} getRowId={(t) => t.id} onRowClick={(t) => setOpen(t.id)}
          empty={<EmptyState icon={<Scale />} title={status === "IN_PROGRESS" ? "No trucks at the weighbridge" : "No tickets in this view"} />} />
      </Card>
      <TicketSheet id={open} onClose={() => setOpen(null)} />
      <FirstWeighing open={weighing} onClose={() => setWeighing(false)} onOpened={(t) => setOpen(t.id)} />
    </>
  );
}

function FirstWeighing({ open, onClose, onOpened }: { open: boolean; onClose: () => void; onOpened: (t: Ticket) => void }) {
  const [reg, setReg] = React.useState("");
  const [checked, setChecked] = React.useState("");
  const [loaded, setLoaded] = React.useState(false);
  const [f, setF] = React.useState({ supplierId: "", itemCode: "", waybillNo: "", waybillKg: "", driverName: "", driverPhone: "", weightKg: "" });
  const [ref, setRef] = React.useState("");
  React.useEffect(() => {
    if (!open) return;
    setReg(""); setChecked(""); setLoaded(false); setRef(newKey());
    setF({ supplierId: "", itemCode: "", waybillNo: "", waybillKg: "", driverName: "", driverPhone: "", weightKg: "" });
  }, [open]);
  React.useEffect(() => {
    const t = setTimeout(() => setChecked(reg.trim().length >= 4 ? reg.trim() : ""), 350);
    return () => clearTimeout(t);
  }, [reg]);
  const lookup = useApi<VehicleLookup>(open && checked ? `${OPS}/weighbridge/vehicle` : null, { reg: checked });
  const company = lookup.data?.companyTruck;
  const busy = lookup.data?.inProgress;
  const supplierMode = !!lookup.data && !company && !busy;
  const suppliers = useApi<Supplier[]>(open && supplierMode ? `${OPS}/weighbridge/suppliers` : null);
  const items = useApi<Item[]>(open ? `${OPS}/inventory/items` : null);
  const raw = (items.data ?? []).filter((i) => i.kind === "RAW_MATERIAL" && i.active);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF((x) => ({ ...x, [k]: e.target.value }));
  const save = useAction(() => api<Ticket>(`${OPS}/weighbridge/tickets`, { body: {
    kind: company ? "FLEET_PICKUP" : "SUPPLIER_DELIVERY", vehicleReg: reg.trim(), appointmentId: null,
    supplierId: company ? null : f.supplierId, itemCode: company ? null : f.itemCode, waybillNo: company ? null : f.waybillNo || null,
    waybillKg: company ? null : f.waybillKg || null, driverName: company ? null : f.driverName || null, driverPhone: company ? null : f.driverPhone || null,
    weightKg: f.weightKg, at: null, clientRef: ref, loadedArrival: !!company && loaded,
  } }), { success: (t) => `${t.ticketNo} opened`, invalidate: ["/api/v1/operations"], onSuccess: (t) => { onClose(); onOpened(t); } });
  const ok = !!lookup.data && !busy && toNumber(f.weightKg) > 0 && (company ? true : !!f.supplierId && !!f.itemCode);

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="First weighing" className="max-w-2xl"
      description="Type the registration as on the plate. Company trucks are matched to their booked pickup."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record first weighing</Button></>}>
      <div className="grid gap-4">
        <Field label="Truck registration"><Input autoFocus value={reg} onChange={(e) => setReg(e.target.value.toUpperCase())} placeholder="GR 4410-24" className="font-mono" maxLength={20} /></Field>
        {busy ? (
          <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warn/30 bg-warn-soft px-3 py-2 text-[13px] text-warn">
            <span>{busy.vehicleReg} already has {busy.ticketNo} in progress. Record its second weighing there.</span>
            <Button size="sm" onClick={() => { onClose(); onOpened(busy); }}>Open {busy.ticketNo}</Button>
          </div>
        ) : null}
        {company ? (
          <>
            <p className="rounded-lg bg-surface-2 px-3 py-2 text-[13px] text-fg">Company truck {company.fleetNo} · {company.kind.toLowerCase()} · {toNumber(company.capacityT)} t
              {company.storedTareKg ? ` · stored empty weight ${kg(company.storedTareKg)}` : ""}</p>
            <Field label="This weighing">
              <NativeSelect value={loaded ? "loaded" : "empty"} onChange={(e) => setLoaded(e.target.value === "loaded")}>
                <option value="empty">Leaving empty for a booked pickup</option>
                <option value="loaded">Back loaded, with no departure weight (uses the stored empty weight)</option>
              </NativeSelect>
            </Field>
            {loaded ? <p className="text-[12.5px] text-warn">The ticket is held for the operations supervisor because the empty weight was not taken on this trip.</p> : null}
          </>
        ) : null}
        {supplierMode ? (
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Supplier" error={suppliers.error ? "The supplier list could not be loaded." : undefined}>
              <NativeSelect value={f.supplierId} onChange={set("supplierId")}>
                <option value="">Choose…</option>
                {(suppliers.data ?? []).filter((x) => x.category === "RAW_MATERIAL").map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
              </NativeSelect>
            </Field>
            <Field label="Material">
              <NativeSelect value={f.itemCode} onChange={set("itemCode")}>
                <option value="">Choose…</option>
                {raw.map((i) => <option key={i.id} value={i.code}>{i.name}</option>)}
              </NativeSelect>
            </Field>
            <Field label="Waybill number"><Input value={f.waybillNo} onChange={set("waybillNo")} maxLength={60} /></Field>
            <Field label="Waybill weight (kg)"><Input inputMode="decimal" value={f.waybillKg} onChange={(e) => setF((x) => ({ ...x, waybillKg: decimalInput(e.target.value) }))} className="text-right tabular" /></Field>
            <Field label="Driver"><Input value={f.driverName} onChange={set("driverName")} maxLength={120} /></Field>
            <Field label="Driver's phone"><Input value={f.driverPhone} onChange={set("driverPhone")} maxLength={20} inputMode="tel" /></Field>
          </div>
        ) : null}
        {lookup.data && !busy ? (
          <>
            <Field label={company ? (loaded ? "Weight, loaded (kg)" : "Weight, empty (kg)") : "Weight, loaded (kg)"} hint="A typed weight is checked by the operations supervisor before stock is updated.">
              <Input inputMode="decimal" value={f.weightKg} onChange={(e) => setF((x) => ({ ...x, weightKg: decimalInput(e.target.value) }))} className="text-right tabular" />
            </Field>
            <Figures rows={[["Truck", reg.trim()], ["Kind", company ? "Company trip" : "Supplier delivery"], ["Weight", f.weightKg ? kg(f.weightKg) : "—"]]} />
          </>
        ) : null}
      </div>
    </Dialog>
  );
}
