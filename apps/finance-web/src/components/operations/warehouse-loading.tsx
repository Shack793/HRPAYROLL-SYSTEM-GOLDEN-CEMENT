"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, date, dateTime, EmptyState, Field, Input, Sheet, Skeleton, time, toNumber } from "@pms/ui";
import { Camera, FileText, Info, PackageCheck, Pencil, Truck, Undo2 } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { AccessLink } from "@/components/access-link";
import { ConfirmDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { Facts, SearchBox, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { shrinkPhoto } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { type BayTruck, kg, type LoadingBoard, type LoadingSlip, OPS, qty, tonnesOf } from "@/lib/operations";
import {
  type CementLoad, COLLECTION, type RawLoad, rawLoadKey, RAW_LOAD_STATUS, siteLine, truckMatches, type WarehouseLoadingBoard,
} from "@/lib/warehouse";

const LOADING = `${OPS}/inventory/loading`;

/** The truck number searched for on the warehouse's truck lists (receiving and loading), kept in the address across the tabs. */
export function useTruckSearch() {
  return useQueryState("truck", parseAsString.withDefault(""));
}

/** Finds a truck by its number however it is typed: case, spaces and dashes don't matter. */
export function TruckSearch({ value, onChange }: { value: string; onChange: (v: string | null) => void }) {
  return <SearchBox value={value} onChange={(v) => onChange(v || null)} placeholder="Search by truck number" className="sm:w-64" />;
}

/** How many of the section's trucks the search found, beside its title while a truck number is typed. */
function Found({ shown, of, typed }: { shown: number; of: number; typed: string }) {
  return typed ? <span className="ml-2 text-[13px] font-normal text-muted tabular">{shown} of {of} truck{of === 1 ? "" : "s"}</span> : null;
}

/**
 * Loading at the warehouse. The finished goods officer: the day's cement trucks on their loading slips, each with where the
 * cement goes, and the bags confirmed on each truck at the bay. The raw materials officer: trucks loaded for the store, company
 * trucks at the source and suppliers' own at the gate, each with the supplier's waybill. Oversight sees both. A row opens the
 * truck's loading slip; the search finds a truck by its number.
 */
export function WarehouseLoading({ raw, fg }: { raw: boolean; fg: boolean }) {
  const [day, setDay] = useQueryState("day", parseAsString.withDefault(today()));
  const [truck, setTruck] = useTruckSearch();
  const board = useApi<WarehouseLoadingBoard>(LOADING, { date: day }, { refetchInterval: 15_000, keepPrevious: true });
  const b = board.data;
  return (
    <div className="grid gap-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-[13px] text-muted">{fg && raw ? "Cement loaded onto trucks against their slips, and raw material loaded for the store."
          : fg ? "Cement loaded onto trucks against their loading slips, and where each load goes." : "Raw material loaded for the store, each truck with the supplier's waybill."}</p>
        <div className="flex w-full flex-wrap items-center gap-2.5 sm:w-auto">
          <TruckSearch value={truck} onChange={setTruck} />
          <Input type="date" value={day} onChange={(e) => setDay(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" />
        </div>
      </div>
      {!b ? <Skeleton className="h-72" /> : <>
        {fg && b.cement ? <CementSection board={b} day={day} truck={truck} /> : null}
        {raw && b.raw ? <RawSection loads={b.raw} truck={truck} /> : null}
      </>}
    </div>
  );
}

/* ------------------------------------------------------------------ cement */

const POINT = (s: LoadingSlip) => (s.uom === "BAG" && s.loadingPoint ? `Point ${s.loadingPoint}` : s.uom === "BAG" ? "Point not set" : "Bulk spout");

/**
 * Where a truck stands at the bay, from the loading bay's own board, so the warehouse and the bay follow one rule. With the
 * weighbridge, a truck loads once weighed in empty; without it, once the gate has let it in and nothing holds it.
 */
function useBayTrucks(day: string) {
  const bay = useApi<LoadingBoard>(`${OPS}/loading-bay`, { date: day }, { refetchInterval: 15_000, keepPrevious: true });
  return React.useMemo(() => new Map((bay.data?.lanes ?? []).flatMap((l) => l.trucks).map((t) => [t.slip.id, t] as const)), [bay.data]);
}
const OPEN = ["ISSUED", "WEIGHED_IN"];
const inAtGate = (t: BayTruck | undefined) => t?.pass?.status === "ON_SITE";

/** The slip's status as the warehouse sees it: without the weighbridge, in at the gate is on the bay, and loaded goes to the gate. */
function SlipStatus({ slip, bay, weighbridge }: { slip: LoadingSlip; bay?: BayTruck; weighbridge: boolean }) {
  if (!weighbridge && OPEN.includes(slip.status) && inAtGate(bay)) return <Badge tone="accent">On the bay</Badge>;
  if (!weighbridge && slip.status === "LOADED") return <Badge tone="violet">Loaded, to the gate</Badge>;
  return <OpsBadge status={slip.status} context="slip" />;
}

function CementSection({ board, day, truck }: { board: WarehouseLoadingBoard; day: string; truck: string }) {
  const can = useCan();
  const weighbridge = board.weighbridgeDispatch;
  const bay = useBayTrucks(day);
  // The server lists trucks on the bay first by their weighing; without the weighbridge, those the gate let in come first.
  const loads = React.useMemo(() => {
    const all = board.cement ?? [];
    if (weighbridge) return all;
    const rank = (l: CementLoad) => (OPEN.includes(l.slip.status) && inAtGate(bay.get(l.slip.id)) ? 0 : 1);
    return [...all].sort((a, b) => rank(a) - rank(b));
  }, [board.cement, weighbridge, bay]);
  const shown = React.useMemo(() => loads.filter((l) => truckMatches(l.slip.vehicleReg, truck)), [loads, truck]);
  const [open, setOpen] = useQueryState("slip", parseAsString);
  const [confirming, setConfirming] = React.useState<LoadingSlip | null>(null);
  const [undoing, setUndoing] = React.useState<LoadingSlip | null>(null);
  const current = loads.find((l) => l.slip.id === open) ?? null;
  const count = (...statuses: string[]) => loads.filter((l) => statuses.includes(l.slip.status)).length;
  // Packing confirms the bags on a truck at the bay, with or without the weighbridge.
  const confirm = can("FINISHED_GOODS_MANAGE");
  const loadable = React.useCallback((s: LoadingSlip) => bay.get(s.id)?.loadable ?? (weighbridge && s.status === "WEIGHED_IN"), [bay, weighbridge]);
  // Without the weighbridge a truck is on the bay once the gate lets it in; until then it is still to come.
  const onBay = weighbridge ? count("WEIGHED_IN") : loads.filter((l) => OPEN.includes(l.slip.status) && inAtGate(bay.get(l.slip.id))).length;
  const toCome = weighbridge ? count("ISSUED") : loads.filter((l) => OPEN.includes(l.slip.status) && !inAtGate(bay.get(l.slip.id))).length;
  const cols = React.useMemo<ColumnDef<CementLoad, unknown>[]>(() => [
    { id: "truck", accessorFn: (l) => (l.slip.vehicleReg ?? "").toLowerCase(), header: "Truck", cell: ({ row: { original: l } }) => <div>
      <p className="whitespace-nowrap font-mono font-semibold text-ink">{l.slip.vehicleReg ?? "Truck not named"}</p>
      <p className="text-[11.5px] text-faint">{l.slip.driverName ?? "—"}{l.slip.driverPhone ? ` · ${l.slip.driverPhone}` : ""}</p></div> },
    { id: "distributor", accessorFn: (l) => l.slip.customerName.toLowerCase(), header: "Distributor", cell: ({ row: { original: l } }) => <div>
      <p className="text-fg">{l.slip.customerName}</p>
      <p className="text-[11.5px] text-faint">{[l.slip.customerCode, l.distribution?.phone].filter(Boolean).join(" · ") || "—"}</p></div> },
    { id: "order", accessorFn: (l) => l.slip.orderNo, header: "Order · destination", cell: ({ row: { original: l } }) => <div>
      <p className="font-mono text-[12.5px] text-fg">{l.slip.orderNo}</p>
      <p className="text-[11.5px] text-faint">{COLLECTION[l.slip.collection]}{l.slip.collection === "DELIVERY" && siteLine(l.distribution) ? `: ${siteLine(l.distribution)}` : ""}</p></div> },
    { id: "load", accessorFn: (l) => l.slip.product.toLowerCase(), header: "Load", cell: ({ row: { original: l } }) => <div>
      <p><span className="font-medium tabular text-ink">{qty(l.slip.bagsLoaded ?? l.slip.quantity, l.slip.uom)}</span> {l.slip.product}</p>
      <p className="text-[11.5px] text-faint">{POINT(l.slip)} · truck {l.slip.truckSeq}</p></div> },
    { id: "slip", accessorFn: (l) => l.slip.slipNo, header: "Slip", cell: ({ row: { original: l } }) => {
      const why = OPEN.includes(l.slip.status) && !loadable(l.slip) ? bay.get(l.slip.id)?.blocked : null;
      return <div className="grid justify-items-start gap-1">
        <span className="font-mono text-[12px] text-muted">{l.slip.slipNo}</span><SlipStatus slip={l.slip} bay={bay.get(l.slip.id)} weighbridge={weighbridge} />
        {why ? <span className="max-w-56 text-[11.5px] text-warn">{why}</span> : null}</div>;
    } },
    { id: "weighbridge", accessorFn: (l) => toNumber(l.weighing?.netKg ?? l.weighing?.tareKg), header: "Weighbridge", meta: { align: "right" },
      cell: ({ row: { original: l } }) => l.weighing ? <div>{l.weighing.netKg ? <>{kg(l.weighing.netKg)}<p className="text-[11.5px] text-faint">net</p></>
        : <>{kg(l.weighing.tareKg)}<p className="text-[11.5px] text-faint">empty</p></>}</div> : <span className="text-faint">—</span> },
    // The bay's own action: confirming the bags is not opening the slip, so the click stops at the button.
    { id: "loaded", header: "", enableSorting: false, cell: ({ row: { original: l } }) => confirm && loadable(l.slip)
      ? <Button size="sm" onClick={(e) => { e.stopPropagation(); setConfirming(l.slip); }}><PackageCheck />Loaded</Button> : null },
  ], [confirm, loadable, bay, weighbridge]);
  return (
    <section className="grid gap-4" aria-label="Cement loading">
      <h2 className="text-[15px] font-semibold text-ink">Cement loading<Found shown={shown.length} of={loads.length} typed={truck} /></h2>
      {!weighbridge ? (
        <p className="flex items-start gap-2 rounded-xl border border-accent/25 bg-accent-soft/60 px-4 py-3 text-[13px] text-accent-ink" data-testid="warehouse-mode">
          <Info className="mt-0.5 size-4 shrink-0" />No weighbridge: confirm the bags on trucks the gate let in. The gate bills them as they leave.</p>
      ) : null}
      {board.products?.length ? (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {board.products.map((p) => (
            <Card key={p.sku} className={`p-4 ${p.isShort ? "border-warn/50" : ""}`}>
              <p className="text-[13px] font-semibold text-ink">{p.product}</p>
              <div className="mt-2 grid grid-cols-3 gap-2 text-[12px] tabular">
                <div><p className="text-muted">Still to load</p><p className="text-[15px] font-semibold text-ink">{qty(p.toLoad, p.uom)}</p><p className="text-faint">{tonnesOf(p.toLoadTonnes)}</p></div>
                <div><p className="text-muted">Loaded</p><p className="text-[15px] font-semibold text-ink">{qty(p.loaded, p.uom)}</p><p className="text-faint">{tonnesOf(p.loadedTonnes)}</p></div>
                <div><p className="text-muted">In the store</p><p className={`text-[15px] font-semibold ${p.isShort ? "text-warn" : "text-ink"}`}>{p.inStore === null ? "—" : qty(p.inStore, p.uom)}</p>
                  {p.isShort ? <p className="text-warn">Short of what is to load</p> : null}</div>
              </div>
            </Card>
          ))}
        </div>
      ) : null}
      <div className="grid grid-cols-2 gap-3 md:grid-cols-5">
        <Tile label="On the bay" value={onBay} sub={weighbridge ? "Weighed empty, loading" : "In at the gate, loading"} />
        <Tile label="Loaded" value={count("LOADED")} sub={weighbridge ? "Waiting for the weigh-out" : "Waiting for the gate"} />
        <Tile label="Still to come" value={toCome} />
        <Tile label="Held" value={count("HELD")} tone={count("HELD") ? "warn" : undefined} />
        <Tile label="Gone" value={count("DISPATCHED")} />
      </div>
      <Card>
        <DataTable columns={cols} data={shown} getRowId={(l) => l.slip.id} onRowClick={(l) => setOpen(l.slip.id)} pageSize={15}
          empty={<EmptyState icon={<Truck />} title={truck ? `No cement truck matching “${truck}” this day` : "No cement truck on a loading slip this day"} />} />
      </Card>
      <CementSheet load={current} bay={current ? bay.get(current.slip.id) : undefined} weighbridge={weighbridge} loadable={current ? loadable(current.slip) : false}
        onClose={() => setOpen(null)} onConfirm={confirm ? setConfirming : undefined} onUndo={confirm ? setUndoing : undefined} />
      <ConfirmLoading slip={confirming} weighbridge={weighbridge} onClose={() => setConfirming(null)} />
      <UndoLoading slip={undoing} onClose={() => setUndoing(null)} />
    </section>
  );
}

function CementSheet({ load: l, bay, weighbridge, loadable, onClose, onConfirm, onUndo }: {
  load: CementLoad | null; bay?: BayTruck; weighbridge: boolean; loadable: boolean; onClose: () => void;
  onConfirm?: (s: LoadingSlip) => void; onUndo?: (s: LoadingSlip) => void;
}) {
  const s = l?.slip;
  const d = l?.distribution;
  const w = l?.weighing;
  const pass = bay?.pass;
  return (
    <Sheet open={!!l} onOpenChange={(o) => !o && onClose()} title={s ? <span className="font-mono">{s.slipNo}</span> : "Loading slip"}
      subtitle={s ? `${s.vehicleReg ?? "Truck not named"} · ${s.customerName}` : undefined} actions={s ? <SlipStatus slip={s} bay={bay} weighbridge={weighbridge} /> : null}>
      {s ? (
        <div className="grid gap-5">
          <div className="flex flex-wrap gap-2">
            {l!.slipPrinted ? <Button asChild><a href={`/api/bff${LOADING}/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText />Printed loading slip</a></Button>
              : <span className="text-[12.5px] text-muted">The slip has not been printed yet: sales prints it for the driver.</span>}
            {onConfirm && loadable ? <Button variant="primary" onClick={() => onConfirm(s)}><PackageCheck />Confirm loading</Button> : null}
            {/* Until the truck leaves, packing can correct the count or take the load back. */}
            {onConfirm && s.status === "LOADED" && s.uom === "BAG" ? <Button onClick={() => onConfirm(s)}><Pencil />Change count</Button> : null}
            {onUndo && s.status === "LOADED" ? <Button variant="ghost" onClick={() => onUndo(s)}><Undo2 />Undo loading</Button> : null}
          </div>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Loading slip</h3>
            <Facts cols={3} items={[
              ["Slip", <span key="s" className="font-mono">{s.slipNo}</span>], ["Order", <span key="o" className="font-mono">{s.orderNo}</span>],
              ["Truck on the order", `${s.truckSeq} of ${d?.orderTrucks ?? "?"}`],
              ["Product", s.product], ["On the slip", `${qty(s.quantity, s.uom)} (${tonnesOf(s.tonnes)})`],
              ["Loaded", s.loadedAt ? [qty(s.bagsLoaded ?? s.quantity, s.uom), s.loadedBy, time(s.loadedAt)].filter(Boolean).join(" · ") : "Not yet"],
              ["Loading point", POINT(s)], ["Day", s.scheduledDate ? date(s.scheduledDate) : "—"], ["Truck", s.vehicleReg ?? "—"],
              ["Driver", s.driverName ?? "—"], ["Driver's phone", s.driverPhone ? <a key="p" href={`tel:${s.driverPhone}`} className="text-accent hover:underline">{s.driverPhone}</a> : "—"],
              ["Company truck", l!.apptNo ? <AccessLink textOnly key="a" href={`/operations/appointments?open=${l!.appointmentId}`} className="font-mono text-accent hover:underline">{l!.apptNo}</AccessLink> : "No: the distributor's"],
              ["Gate", pass ? `${pass.pass_no} · in ${time(pass.entered_at)}${pass.exited_at ? `, out ${time(pass.exited_at)}` : ""}` : "Not in yet"],
            ]} />
            {s.status === "HELD" && s.holdReason ? <p className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">Held: {s.holdReason}</p> : null}
            {OPEN.includes(s.status) && !loadable && bay?.blocked ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[13px] text-warn">{bay.blocked}</p> : null}
            {l!.photoAt ? (
              <figure className="grid gap-1.5">
                <figcaption className="text-[12px] font-semibold uppercase tracking-[0.06em] text-faint">Loaded truck · {l!.photoBy}, {time(l!.photoAt)}</figcaption>
                <a href={`/api/bff${LOADING}/slips/${s.id}/photo`} target="_blank" rel="noopener" className="w-fit">
                  <img src={`/api/bff${LOADING}/slips/${s.id}/photo`} alt={`The loaded truck ${s.vehicleReg ?? s.slipNo}`}
                    className="max-h-56 rounded-lg border border-border object-contain" />
                </a>
              </figure>
            ) : s.loadedAt ? <p className="text-[12.5px] text-faint">No photo was taken when it was loaded.</p> : null}
          </section>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Distribution</h3>
            <Facts cols={3} items={[
              ["Distributor", `${s.customerName}${s.customerCode ? ` (${s.customerCode})` : ""}`], ["Kind", d?.segment ? d.segment.charAt(0) + d.segment.slice(1).toLowerCase().replace("_", " ") : "—"],
              ["Phone", d?.phone ? <a key="ph" href={`tel:${d.phone}`} className="text-accent hover:underline">{d.phone}</a> : "—"],
              ["Email", d?.email ?? "—"], ["Region", d?.region ?? "—"], ["Address", d?.address ?? "—"],
              ["Collection", COLLECTION[s.collection]], ["Site", d?.siteName ?? (s.collection === "PICKUP" ? "Collected at the plant" : "—")],
              ["Site address", [d?.siteAddress, d?.digitalAddress].filter(Boolean).join(" · ") || "—"],
              ["Zone", d?.zone ?? "—"], ["Site phone", d?.sitePhone ? <a key="sp" href={`tel:${d.sitePhone}`} className="text-accent hover:underline">{d.sitePhone}</a> : "—"],
              ["The order", d ? `${tonnesOf(d.orderTonnes)} on ${d.orderTrucks} truck${d.orderTrucks === 1 ? "" : "s"}` : "—"],
              ...(d?.pickupDeadline ? [["Collect by", dateTime(d.pickupDeadline)]] as [string, React.ReactNode][] : []),
            ]} />
            {d?.orderNotes ? <p className="text-[13px] text-muted">{d.orderNotes}</p> : null}
          </section>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Weighbridge</h3>
            {w ? <Facts cols={3} items={[
              ["Weighing", <span key="t" className="font-mono">{w.ticketNo}</span>], ["Empty", w.tareKg ? `${kg(w.tareKg)}${w.tareAt ? `, ${time(w.tareAt)}` : ""}` : "—"],
              ["Loaded", w.grossKg ? `${kg(w.grossKg)}${w.grossAt ? `, ${time(w.grossAt)}` : ""}` : "Not yet"],
              ["Net", w.netKg ? kg(w.netKg) : "—"], ["Expected", kg(toNumber(s.tonnes) * 1000)], ["Invoice", s.invoiceNo ?? "—"],
            ]} /> : weighbridge ? <p className="text-[13px] text-muted">Not weighed yet: the truck is weighed empty before it loads.</p>
              : <p className="text-[13px] text-muted">No weighbridge: the gate bills the slip&apos;s weight as the truck leaves{s.invoiceNo ? `, on ${s.invoiceNo}` : ""}.</p>}
            {w?.outcomeNote ? <p className="text-[13px] text-muted">{w.outcomeNote}</p> : null}
          </section>
        </div>
      ) : null}
    </Sheet>
  );
}

/**
 * Packing confirms the bags put on a truck on the bay: the slip's count, or fewer for a short load (the customer pays for
 * those). On a truck already loaded it corrects the count, until the truck leaves.
 */
function ConfirmLoading({ slip, weighbridge, onClose }: { slip: LoadingSlip | null; weighbridge: boolean; onClose: () => void }) {
  const [bags, setBags] = React.useState("");
  const [photo, setPhoto] = React.useState<string | null>(null);
  const [photoError, setPhotoError] = React.useState<string | null>(null);
  const again = slip?.status === "LOADED";
  React.useEffect(() => {
    if (!slip) return;
    setBags(String(toNumber(slip.bagsLoaded ?? slip.quantity)));
    setPhoto(null);
    setPhotoError(null);
  }, [slip]);
  const save = useAction(() => api<LoadingSlip>(`${OPS}/loading-bay/slips/${slip!.id}/loaded`,
    { body: { bags: slip!.uom === "BAG" ? bags : null, ...(again ? {} : { photo }) } }),
    { success: (s) => `${s.vehicleReg}: ${again ? "count now " : ""}${qty(s.bagsLoaded ?? s.quantity, s.uom)}${again ? "" : " loaded"}`, invalidate: ["/api/v1/operations"] });
  if (!slip) return null;
  const bagged = slip.uom === "BAG";
  const n = toNumber(bags);
  const max = toNumber(slip.quantity);
  const ok = (again || !!photo) && (!bagged || (Number.isInteger(n) && n > 0 && n <= max)) && !(again && n === toNumber(slip.bagsLoaded ?? slip.quantity));
  return (
    <ConfirmDialog open={!!slip} onClose={onClose} title={`${again ? "Change count" : "Loaded"}: ${slip.vehicleReg ?? slip.slipNo}`} action={again ? "Save count" : "Confirm loading"} disabled={!ok}
      figures={[["Distributor", slip.customerName], ["On the slip", `${qty(slip.quantity, slip.uom)} ${slip.product}`], ["Slip", slip.slipNo], ["Loading point", POINT(slip)]]}
      onConfirm={() => save.mutateAsync(undefined)}>
      {bagged ? (
        <Field label="Bags put on the truck" hint={n < max && n > 0 ? `${max - n} short of the slip: the customer is billed for ${n}.` : "Whole bags, up to the slip."}>
          <Input inputMode="numeric" autoFocus value={bags} onChange={(e) => setBags(e.target.value.replace(/[^0-9]/g, ""))} className="text-right tabular" />
        </Field>
      ) : <p className="text-[13px] text-muted">{weighbridge ? "Bulk: the weighbridge measures what went on at the weigh-out." : "Bulk: billed at the slip's tonnes as it leaves."}</p>}
      {again ? null : <>
        <Field label="Photo of the loaded truck" hint={photoError ?? "The whole truck and its load, clear and in focus."}>
          <label className="flex h-10 cursor-pointer items-center justify-center gap-2 rounded-lg border border-dashed border-border text-[13.5px] text-muted hover:bg-surface-2">
            <Camera className="size-4" />{photo ? "Photo taken: take another" : "Take a photo of the loaded truck"}
            <input type="file" accept="image/*" capture="environment" className="sr-only" aria-label="Photo of the loaded truck" onChange={async (e) => {
              const file = e.target.files?.[0];
              if (!file) return;
              try { setPhoto(await shrinkPhoto(file)); setPhotoError(null); } catch (err) { setPhotoError(err instanceof Error ? err.message : "That photo can't be used."); }
            }} />
          </label>
        </Field>
        {photo ? <img src={photo} alt="The loaded truck" className="max-h-44 rounded-lg border border-border object-contain" /> : null}
      </>}
    </ConfirmDialog>
  );
}

/** Takes a load back before the truck leaves: the truck waits to be loaded again. */
function UndoLoading({ slip, onClose }: { slip: LoadingSlip | null; onClose: () => void }) {
  const undo = useAction((reason: string) => api<LoadingSlip>(`${OPS}/loading-bay/slips/${slip!.id}/undo`, { body: { reason: reason || null } }),
    { success: (s) => `${s.vehicleReg ?? s.slipNo}: loading undone`, invalidate: ["/api/v1/operations"] });
  if (!slip) return null;
  return (
    <ConfirmDialog open={!!slip} onClose={onClose} title={`Undo loading: ${slip.vehicleReg ?? slip.slipNo}`} action="Undo loading" danger
      description="The truck waits to be loaded again." note="optional" noteLabel="Why"
      figures={[["Slip", slip.slipNo], ["Loaded", qty(slip.bagsLoaded ?? slip.quantity, slip.uom)], ["By", slip.loadedBy ?? "—"]]}
      onConfirm={(reason) => undo.mutateAsync(reason)} />
  );
}

/* ------------------------------------------------------------------ raw material */

/** A raw load's stages in the order a truck goes through them, for sorting by status. */
const STAGES = Object.keys(RAW_LOAD_STATUS) as RawLoad["status"][];

function RawSection({ loads, truck }: { loads: RawLoad[]; truck: string }) {
  const [open, setOpen] = useQueryState("load", parseAsString);
  const shown = React.useMemo(() => loads.filter((l) => truckMatches(l.vehicleReg, truck)), [loads, truck]);
  const current = loads.find((l) => rawLoadKey(l) === open) ?? null;
  const count = (status: RawLoad["status"]) => loads.filter((l) => l.status === status).length;
  const onTheWay = loads.filter((l) => l.status === "ON_THE_WAY").reduce((s, l) => s + toNumber(l.waybillTonnes), 0);
  const received = loads.filter((l) => l.status === "RECEIVED").reduce((s, l) => s + toNumber(l.receivedTonnes), 0);
  const cols = React.useMemo<ColumnDef<RawLoad, unknown>[]>(() => [
    { id: "truck", accessorFn: (l) => l.vehicleReg.toLowerCase(), header: "Truck", cell: ({ row: { original: l } }) => <div>
      <p className="font-mono font-semibold text-ink">{l.vehicleReg}</p>
      <p className="text-[11.5px] text-faint">{l.driverName ?? "—"}{l.driverPhone ? ` · ${l.driverPhone}` : ""}</p></div> },
    { id: "material", accessorFn: (l) => (l.material ?? "").toLowerCase(), header: "Supplier · material", cell: ({ row: { original: l } }) => <div>
      <p className="text-fg">{l.material ?? "—"}</p><p className="text-[11.5px] text-faint">{l.supplierName ?? "—"}</p></div> },
    { id: "waybill", accessorFn: (l) => l.waybillNo ?? "", header: "Waybill (loading slip)", cell: ({ row: { original: l } }) => l.waybillNo || l.waybillTonnes ? <div>
      <p className="font-mono text-[12.5px] text-fg">{l.waybillNo ?? "No number"}</p>
      <p className="text-[11.5px] text-faint">{l.waybillTonnes ? tonnesOf(l.waybillTonnes) : ""}{l.loadedAt ? ` · loaded ${time(l.loadedAt)}` : ""}{l.loadingPlace ? ` at ${l.loadingPlace}` : ""}</p></div>
      : <span className="text-[12px] text-faint">{l.status === "GOING_TO_LOAD" ? "Not loaded yet" : "None taken"}</span> },
    { id: "for", accessorFn: (l) => l.dischargeNo ?? l.bulkNo ?? l.apptNo ?? l.passNo ?? "", header: "For", cell: ({ row: { original: l } }) => <div className="text-[12.5px]">
      {l.kind === "COMPANY_TRUCK" ? <><p>{l.vesselName ?? l.dischargeNo ?? "Pickup"}{l.billOfLading ? <span className="text-faint"> · BL {l.billOfLading}</span> : null}</p>
        <p className="text-[11.5px] text-faint">{[l.apptNo, l.tripsPlanned > 1 ? `load ${l.tripNo} of ${l.tripsPlanned}` : null, l.bulkNo].filter(Boolean).join(" · ")}</p></>
        : <><p>Supplier's truck</p><p className="text-[11.5px] text-faint">Gate pass {l.passNo}</p></>}</div> },
    { id: "status", accessorFn: (l) => STAGES.indexOf(l.status), sortDescFirst: false, header: "Status",
      cell: ({ row: { original: l } }) => <Badge tone={RAW_LOAD_STATUS[l.status][1]}>{RAW_LOAD_STATUS[l.status][0]}</Badge> },
    { id: "weighbridge", accessorFn: (l) => toNumber(l.receivedTonnes ?? l.grossTonnes), header: "Weighbridge", meta: { align: "right" },
      cell: ({ row: { original: l } }) => <Weighed load={l} /> },
  ], []);
  return (
    <section className="grid gap-4" aria-label="Raw material loads">
      <h2 className="text-[15px] font-semibold text-ink">Raw material loads<Found shown={shown.length} of={loads.length} typed={truck} /></h2>
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="Going for a load" value={count("GOING_TO_LOAD")} sub="Company trucks" />
        <Tile label="Loaded, on the way" value={count("ON_THE_WAY")} sub={onTheWay ? `${tonnesOf(onTheWay)} on the waybills` : undefined} />
        <Tile label="At the plant" value={count("AT_THE_PLANT")} sub="In at the gate, weighing and offloading" tone={count("AT_THE_PLANT") ? "warn" : undefined} />
        <Tile label="Received" value={count("RECEIVED")} sub={received ? `${tonnesOf(received)} weighed` : undefined} />
      </div>
      <Card>
        <DataTable columns={cols} data={shown} getRowId={rawLoadKey} onRowClick={(l) => setOpen(rawLoadKey(l))} pageSize={15}
          empty={<EmptyState icon={<Truck />} title={truck ? `No truck matching “${truck}” this day` : "No truck loaded for the store this day"} />} />
      </Card>
      <RawSheet load={current} onClose={() => setOpen(null)} />
    </section>
  );
}

/** The bridge's figure: received (net) against the waybill once both weights are in, the loaded weight before that. */
function Weighed({ load: l }: { load: RawLoad }) {
  if (l.receivedTonnes) {
    const diff = l.waybillTonnes ? toNumber(l.receivedTonnes) - toNumber(l.waybillTonnes) : null;
    return <span className="tabular">{tonnesOf(l.receivedTonnes)}
      {diff !== null ? <span className={`block text-[11.5px] ${Math.abs(diff) > toNumber(l.waybillTonnes) * 0.005 ? "text-warn" : "text-faint"}`}>
        {diff > 0 ? "+" : ""}{tonnesOf(diff)} on the waybill</span> : <span className="block text-[11.5px] text-faint">net</span>}</span>;
  }
  if (l.grossTonnes) return <span className="tabular">{tonnesOf(l.grossTonnes)}<span className="block text-[11.5px] text-faint">loaded, offloading</span></span>;
  return <span className="text-faint">—</span>;
}

function RawSheet({ load: l, onClose }: { load: RawLoad | null; onClose: () => void }) {
  return (
    <Sheet open={!!l} onOpenChange={(o) => !o && onClose()} title={l ? <span className="font-mono">{l.vehicleReg}</span> : "Load"}
      subtitle={l ? `${l.material ?? "Raw material"} from ${l.supplierName ?? "the supplier"}` : undefined}
      actions={l ? <Badge tone={RAW_LOAD_STATUS[l.status][1]}>{RAW_LOAD_STATUS[l.status][0]}</Badge> : null}>
      {l ? (
        <div className="grid gap-5">
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Loading slip (the supplier's waybill)</h3>
            <Facts cols={3} items={[
              ["Waybill", l.waybillNo ?? "—"], ["On the waybill", l.waybillTonnes ? tonnesOf(l.waybillTonnes) : "—"],
              ["Loaded", l.loadedAt ? dateTime(l.loadedAt) : l.kind === "SUPPLIER_TRUCK" ? "At the supplier" : "Not yet"],
              ["Loaded at", l.loadingPlace ?? (l.kind === "SUPPLIER_TRUCK" ? "The supplier's" : "—")], ["Supplier", l.supplierName ?? "—"], ["Material", l.material ?? "—"],
            ]} />
          </section>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Truck and trip</h3>
            <Facts cols={3} items={[
              ["Truck", <span key="t" className="font-mono">{l.vehicleReg}</span>], ["Driver", l.driverName ?? "—"],
              ["Driver's phone", l.driverPhone ? <a key="p" href={`tel:${l.driverPhone}`} className="text-accent hover:underline">{l.driverPhone}</a> : "—"],
              ...(l.kind === "COMPANY_TRUCK" ? [
                ["Booking", l.apptNo ? <AccessLink textOnly key="a" href={`/operations/appointments?open=${l.appointmentId}`} className="font-mono text-accent hover:underline">{l.apptNo}</AccessLink> : "—"],
                ["Load", `${l.tripNo} of ${l.tripsPlanned}`], ["Left the plant", l.departedAt ? dateTime(l.departedAt) : "—"],
                ["Discharge", l.dischargeId ? <AccessLink textOnly key="d" href={`/operations/supply/${l.dischargeId}`} className="font-mono text-accent hover:underline">{l.dischargeNo}</AccessLink> : "—"],
                ["Vessel", [l.vesselName, l.billOfLading ? `BL ${l.billOfLading}` : null].filter(Boolean).join(" · ") || "—"],
                ["Bulk booking", l.bulkId ? <AccessLink textOnly key="b" href={`/operations/bulk/${l.bulkId}`} className="font-mono text-accent hover:underline">{l.bulkNo}</AccessLink> : "—"],
              ] as [string, React.ReactNode][] : [
                ["Gate pass", l.passNo ?? "—"], ["In at the gate", l.arrivedAt ? dateTime(l.arrivedAt) : "—"], ["Left", l.leftAt ? dateTime(l.leftAt) : "Still here"],
              ] as [string, React.ReactNode][]),
            ]} />
          </section>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Weighbridge</h3>
            {l.ticketNo || l.grossTonnes ? <Facts cols={3} items={[
              ["Weighing", l.ticketNo ?? "—"], ["Loaded", l.grossTonnes ? tonnesOf(l.grossTonnes) : "—"], ["Empty", l.tareTonnes ? tonnesOf(l.tareTonnes) : "Not yet"],
              ["Received", l.receivedTonnes ? tonnesOf(l.receivedTonnes) : "—"],
              ["Against the waybill", l.receivedTonnes && l.waybillTonnes ? `${toNumber(l.receivedTonnes) - toNumber(l.waybillTonnes) > 0 ? "+" : ""}${tonnesOf(toNumber(l.receivedTonnes) - toNumber(l.waybillTonnes))}` : "—"],
              ["Weighed", l.weighedAt ? dateTime(l.weighedAt) : "—"],
            ]} /> : <p className="flex items-center gap-2 text-[13px] text-muted"><Truck className="size-4" />Not weighed yet.</p>}
          </section>
          {l.note ? <p className="text-[13px] text-muted">{l.note}</p> : null}
        </div>
      ) : null}
    </Sheet>
  );
}
