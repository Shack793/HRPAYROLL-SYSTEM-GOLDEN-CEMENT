"use client";

import { Badge, Button, Card, date, dateTime, Field, Input, Sheet, Skeleton, time, toNumber } from "@pms/ui";
import { FileText, Info, PackageCheck, Truck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { AccessLink } from "@/components/access-link";
import { ConfirmDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { kg, type LoadingSlip, OPS, qty, tonnesOf } from "@/lib/operations";
import { type CementLoad, COLLECTION, type RawLoad, RAW_LOAD_STATUS, siteLine, type WarehouseLoadingBoard } from "@/lib/warehouse";

const LOADING = `${OPS}/inventory/loading`;

/**
 * Loading at the warehouse. The finished goods officer: the day's cement trucks on their loading slips, each with where the
 * cement goes, and the bags confirmed on each truck at the bay. The raw materials officer: trucks loaded for the store, company
 * trucks at the source and suppliers' own at the gate, each with the supplier's waybill. Oversight sees both.
 */
export function WarehouseLoading({ raw, fg }: { raw: boolean; fg: boolean }) {
  const [day, setDay] = useQueryState("day", parseAsString.withDefault(today()));
  const board = useApi<WarehouseLoadingBoard>(LOADING, { date: day }, { refetchInterval: 15_000, keepPrevious: true });
  const b = board.data;
  return (
    <div className="grid gap-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-[13px] text-muted">{fg && raw ? "Cement loaded onto trucks against their slips, and raw material loaded for the store."
          : fg ? "Cement loaded onto trucks against their loading slips, and where each load goes." : "Raw material loaded for the store, each truck with the supplier's waybill."}</p>
        <Input type="date" value={day} onChange={(e) => setDay(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" />
      </div>
      {!b ? <Skeleton className="h-72" /> : <>
        {fg && b.cement ? <CementSection board={b} /> : null}
        {raw && b.raw ? <RawSection loads={b.raw} /> : null}
      </>}
    </div>
  );
}

/* ------------------------------------------------------------------ cement */

const POINT = (s: LoadingSlip) => (s.uom === "BAG" && s.loadingPoint ? `Point ${s.loadingPoint}` : s.uom === "BAG" ? "Point not set" : "Bulk spout");

function CementSection({ board }: { board: WarehouseLoadingBoard }) {
  const can = useCan();
  const loads = board.cement ?? [];
  const [open, setOpen] = useQueryState("slip", parseAsString);
  const [confirming, setConfirming] = React.useState<LoadingSlip | null>(null);
  const current = loads.find((l) => l.slip.id === open) ?? null;
  const count = (...statuses: string[]) => loads.filter((l) => statuses.includes(l.slip.status)).length;
  const confirm = can("FINISHED_GOODS_MANAGE") && board.weighbridgeDispatch;
  return (
    <section className="grid gap-4" aria-label="Cement loading">
      <h2 className="text-[15px] font-semibold text-ink">Cement loading</h2>
      {!board.weighbridgeDispatch ? (
        <p className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-[13px] text-warn">
          <Info className="mt-0.5 size-4 shrink-0" />Weighbridge dispatch is off: sales marks orders loaded.</p>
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
        <Tile label="On the bay" value={count("WEIGHED_IN")} sub="Weighed empty, loading" />
        <Tile label="Loaded" value={count("LOADED")} sub="Waiting for the weigh-out" />
        <Tile label="Still to come" value={count("ISSUED")} />
        <Tile label="Held" value={count("HELD")} tone={count("HELD") ? "warn" : undefined} />
        <Tile label="Gone" value={count("DISPATCHED")} />
      </div>
      <Card className="p-4">
        <MiniTable rows={loads} pageSize={15} empty="No cement truck on a loading slip this day." cols={[
          { h: "Truck", sort: (l) => l.slip.vehicleReg, c: (l) => <button type="button" onClick={() => setOpen(l.slip.id)} className="text-left">
            <span className="block font-mono font-semibold text-ink hover:text-accent">{l.slip.vehicleReg ?? "Truck not named"}</span>
            <span className="block text-[11.5px] text-faint">{l.slip.driverName ?? "—"}{l.slip.driverPhone ? ` · ${l.slip.driverPhone}` : ""}</span></button> },
          { h: "Distributor", sort: (l) => l.slip.customerName, c: (l) => <span>{l.slip.customerName}
            <span className="block text-[11.5px] text-faint">{[l.slip.customerCode, l.distribution?.phone].filter(Boolean).join(" · ") || "—"}</span></span> },
          { h: "Order · destination", sort: (l) => l.slip.orderNo, c: (l) => <span><span className="font-mono text-[12.5px]">{l.slip.orderNo}</span>
            <span className="block text-[11.5px] text-faint">{COLLECTION[l.slip.collection]}{l.slip.collection === "DELIVERY" && siteLine(l.distribution) ? `: ${siteLine(l.distribution)}` : ""}</span></span> },
          { h: "Load", sort: (l) => l.slip.product, c: (l) => <span><span className="font-medium tabular text-ink">{qty(l.slip.bagsLoaded ?? l.slip.quantity, l.slip.uom)}</span> {l.slip.product}
            <span className="block text-[11.5px] text-faint">{POINT(l.slip)} · truck {l.slip.truckSeq}</span></span> },
          { h: "Slip", sort: (l) => l.slip.status, c: (l) => <span className="grid justify-items-start gap-1"><span className="font-mono text-[12px] text-muted">{l.slip.slipNo}</span>
            <OpsBadge status={l.slip.status} context="slip" /></span> },
          { h: "Weighbridge", right: true, sort: (l) => toNumber(l.weighing?.netKg ?? l.weighing?.tareKg), c: (l) => l.weighing ? <span className="tabular">
            {l.weighing.netKg ? <>{kg(l.weighing.netKg)}<span className="block text-[11.5px] text-faint">net</span></> : <>{kg(l.weighing.tareKg)}<span className="block text-[11.5px] text-faint">empty</span></>}</span>
            : <span className="text-faint">—</span> },
          { h: "", c: (l) => confirm && l.slip.status === "WEIGHED_IN" ? <Button size="sm" onClick={() => setConfirming(l.slip)}><PackageCheck />Loaded</Button> : null },
        ]} />
      </Card>
      <CementSheet load={current} onClose={() => setOpen(null)} onConfirm={confirm ? setConfirming : undefined} />
      <ConfirmLoading slip={confirming} onClose={() => setConfirming(null)} />
    </section>
  );
}

function CementSheet({ load: l, onClose, onConfirm }: { load: CementLoad | null; onClose: () => void; onConfirm?: (s: LoadingSlip) => void }) {
  const s = l?.slip;
  const d = l?.distribution;
  const w = l?.weighing;
  return (
    <Sheet open={!!l} onOpenChange={(o) => !o && onClose()} title={s ? <span className="font-mono">{s.slipNo}</span> : "Loading slip"}
      subtitle={s ? `${s.vehicleReg ?? "Truck not named"} · ${s.customerName}` : undefined} actions={s ? <OpsBadge status={s.status} context="slip" /> : null}>
      {s ? (
        <div className="grid gap-5">
          <div className="flex flex-wrap gap-2">
            {l!.slipPrinted ? <Button asChild><a href={`/api/bff${LOADING}/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText />Printed loading slip</a></Button>
              : <span className="text-[12.5px] text-muted">The slip has not been printed yet: sales prints it for the driver.</span>}
            {onConfirm && s.status === "WEIGHED_IN" ? <Button variant="primary" onClick={() => onConfirm(s)}><PackageCheck />Confirm loading</Button> : null}
          </div>
          <section className="grid gap-2">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Loading slip</h3>
            <Facts cols={3} items={[
              ["Slip", <span key="s" className="font-mono">{s.slipNo}</span>], ["Order", <span key="o" className="font-mono">{s.orderNo}</span>],
              ["Truck on the order", `${s.truckSeq} of ${d?.orderTrucks ?? "?"}`],
              ["Product", s.product], ["On the slip", `${qty(s.quantity, s.uom)} (${tonnesOf(s.tonnes)})`],
              ["Loaded", s.bagsLoaded ? qty(s.bagsLoaded, s.uom) : s.loadedAt ? qty(s.quantity, s.uom) : "Not yet"],
              ["Loading point", POINT(s)], ["Day", s.scheduledDate ? date(s.scheduledDate) : "—"], ["Truck", s.vehicleReg ?? "—"],
              ["Driver", s.driverName ?? "—"], ["Driver's phone", s.driverPhone ? <a key="p" href={`tel:${s.driverPhone}`} className="text-accent hover:underline">{s.driverPhone}</a> : "—"],
              ["Company truck", l!.apptNo ? <AccessLink textOnly key="a" href={`/operations/appointments?open=${l!.appointmentId}`} className="font-mono text-accent hover:underline">{l!.apptNo}</AccessLink> : "No: the distributor's"],
            ]} />
            {s.status === "HELD" && s.holdReason ? <p className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">Held: {s.holdReason}</p> : null}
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
            ]} /> : <p className="text-[13px] text-muted">Not weighed yet: the truck is weighed empty before it loads.</p>}
            {w?.outcomeNote ? <p className="text-[13px] text-muted">{w.outcomeNote}</p> : null}
          </section>
        </div>
      ) : null}
    </Sheet>
  );
}

/** Packing confirms the bags put on a truck on the bay: the slip's count, or fewer for a short load (the customer pays for those). */
function ConfirmLoading({ slip, onClose }: { slip: LoadingSlip | null; onClose: () => void }) {
  const [bags, setBags] = React.useState("");
  React.useEffect(() => { if (slip) setBags(String(toNumber(slip.quantity))); }, [slip]);
  const save = useAction(() => api<LoadingSlip>(`${OPS}/loading-bay/slips/${slip!.id}/loaded`, { body: { bags: slip!.uom === "BAG" ? bags : null } }),
    { success: (s) => `${s.vehicleReg}: ${qty(s.bagsLoaded ?? s.quantity, s.uom)} loaded`, invalidate: ["/api/v1/operations"] });
  if (!slip) return null;
  const bagged = slip.uom === "BAG";
  const n = toNumber(bags);
  const max = toNumber(slip.quantity);
  const ok = !bagged || (Number.isInteger(n) && n > 0 && n <= max);
  return (
    <ConfirmDialog open={!!slip} onClose={onClose} title={`Loaded: ${slip.vehicleReg ?? slip.slipNo}`} action="Confirm loading" disabled={!ok}
      figures={[["Distributor", slip.customerName], ["On the slip", `${qty(slip.quantity, slip.uom)} ${slip.product}`], ["Slip", slip.slipNo], ["Loading point", POINT(slip)]]}
      onConfirm={() => save.mutateAsync(undefined)}>
      {bagged ? (
        <Field label="Bags put on the truck" hint={n < max && n > 0 ? `${max - n} short of the slip: the customer is billed for ${n}.` : "Whole bags, up to the slip."}>
          <Input inputMode="numeric" autoFocus value={bags} onChange={(e) => setBags(e.target.value.replace(/[^0-9]/g, ""))} className="text-right tabular" />
        </Field>
      ) : <p className="text-[13px] text-muted">Bulk: the weighbridge measures what went on at the weigh-out.</p>}
    </ConfirmDialog>
  );
}

/* ------------------------------------------------------------------ raw material */

function RawSection({ loads }: { loads: RawLoad[] }) {
  const [open, setOpen] = React.useState<RawLoad | null>(null);
  const count = (status: RawLoad["status"]) => loads.filter((l) => l.status === status).length;
  const onTheWay = loads.filter((l) => l.status === "ON_THE_WAY").reduce((s, l) => s + toNumber(l.waybillTonnes), 0);
  const received = loads.filter((l) => l.status === "RECEIVED").reduce((s, l) => s + toNumber(l.receivedTonnes), 0);
  return (
    <section className="grid gap-4" aria-label="Raw material loads">
      <h2 className="text-[15px] font-semibold text-ink">Raw material loads</h2>
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="Going for a load" value={count("GOING_TO_LOAD")} sub="Company trucks" />
        <Tile label="Loaded, on the way" value={count("ON_THE_WAY")} sub={onTheWay ? `${tonnesOf(onTheWay)} on the waybills` : undefined} />
        <Tile label="At the plant" value={count("AT_THE_PLANT")} sub="In at the gate, weighing and offloading" tone={count("AT_THE_PLANT") ? "warn" : undefined} />
        <Tile label="Received" value={count("RECEIVED")} sub={received ? `${tonnesOf(received)} weighed` : undefined} />
      </div>
      <Card className="p-4">
        <MiniTable rows={loads} pageSize={15} empty="No truck loaded for the store this day." cols={[
          { h: "Truck", sort: (l) => l.vehicleReg, c: (l) => <button type="button" onClick={() => setOpen(l)} className="text-left">
            <span className="block font-mono font-semibold text-ink hover:text-accent">{l.vehicleReg}</span>
            <span className="block text-[11.5px] text-faint">{l.driverName ?? "—"}{l.driverPhone ? ` · ${l.driverPhone}` : ""}</span></button> },
          { h: "Supplier · material", sort: (l) => l.material, c: (l) => <span>{l.material ?? "—"}<span className="block text-[11.5px] text-faint">{l.supplierName ?? "—"}</span></span> },
          { h: "Waybill (loading slip)", sort: (l) => l.waybillNo, c: (l) => l.waybillNo || l.waybillTonnes ? <span><span className="font-mono text-[12.5px]">{l.waybillNo ?? "No number"}</span>
            <span className="block text-[11.5px] text-faint">{l.waybillTonnes ? tonnesOf(l.waybillTonnes) : ""}{l.loadedAt ? ` · loaded ${time(l.loadedAt)}` : ""}{l.loadingPlace ? ` at ${l.loadingPlace}` : ""}</span></span>
            : <span className="text-[12px] text-faint">{l.status === "GOING_TO_LOAD" ? "Not loaded yet" : "None taken"}</span> },
          { h: "For", sort: (l) => l.dischargeNo ?? l.bulkNo ?? l.apptNo ?? l.passNo, c: (l) => <span className="text-[12.5px]">
            {l.kind === "COMPANY_TRUCK" ? <>{l.vesselName ?? l.dischargeNo ?? "Pickup"}{l.billOfLading ? <span className="text-faint"> · BL {l.billOfLading}</span> : null}
              <span className="block text-[11.5px] text-faint">{[l.apptNo, l.tripsPlanned > 1 ? `load ${l.tripNo} of ${l.tripsPlanned}` : null, l.bulkNo].filter(Boolean).join(" · ")}</span></>
              : <>Supplier's truck<span className="block text-[11.5px] text-faint">Gate pass {l.passNo}</span></>}</span> },
          { h: "Status", sort: (l) => l.status, c: (l) => <Badge tone={RAW_LOAD_STATUS[l.status][1]}>{RAW_LOAD_STATUS[l.status][0]}</Badge> },
          { h: "Weighbridge", right: true, sort: (l) => toNumber(l.receivedTonnes ?? l.grossTonnes), c: (l) => <Weighed load={l} /> },
        ]} />
      </Card>
      <RawSheet load={open} onClose={() => setOpen(null)} />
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
