"use client";

import { Button, Card, cn, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, relative, Segmented, Skeleton, StatCard, StatGrid, time, toNumber } from "@pms/ui";
import { Check, ChevronRight, Info, PackageCheck, Scale, Truck, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { useGroupedField } from "@/components/grouped-field";
import { HistoryFold } from "@/components/history-fold";
import { OpsBadge } from "@/components/operations/bits";
import { OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { matchesQuery, SearchBox, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type BayLane, kg, type LoadingBoard, type LoadingSlip, OPS, qty } from "@/lib/operations";

type BayTruck = BayLane["trucks"][number];
type Stage = "all" | "loading" | "loaded" | "coming" | "held" | "gone";

/** Where a truck is on the bay, by its slip. */
const STAGE_OF: Record<string, Exclude<Stage, "all">> = {
  WEIGHED_IN: "loading", LOADED: "loaded", ISSUED: "coming", HELD: "held", DISPATCHED: "gone", CANCELLED: "gone",
};
/** What needs a hand first: trucks on the bay, then loaded ones, held ones, those still to come, and the ones gone. */
const ORDER: Record<string, number> = { WEIGHED_IN: 0, LOADED: 1, HELD: 2, ISSUED: 3, DISPATCHED: 4, CANCELLED: 5 };
const plate = (v: string | null | undefined) => (v ?? "").replace(/[\s-]/g, "").toUpperCase();

/** Does the truck match what was typed or scanned: the slip (its number, or the QR on it), the truck, the order, the customer? */
function matches(t: BayTruck, q: string): boolean {
  const text = q.trim();
  if (!text) return true;
  const token = text.match(/\/verify\/([A-Za-z0-9_-]{16,128})\/?$/)?.[1];
  if (token) return t.slip.token === token;
  const p = plate(text);
  return matchesQuery(text, t.slip.slipNo, t.slip.orderNo, t.slip.customerName, t.slip.driverName, t.slip.product, t.ticket?.ticket_no)
    || t.slip.token === text || (p.length >= 2 && plate(t.slip.vehicleReg).includes(p));
}

/** The loading bay: the day's cement trucks by loading point and the bulk spouts. Packing marks each truck loaded for the exit bridge. */
export default function LoadingBay() {
  const can = useCan();
  const [date, setDate] = useQueryState("date", parseAsString.withDefault(today()));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [stage, setStage] = useQueryState("stage", parseAsString.withDefault("all"));
  const [point, setPoint] = useQueryState("point", parseAsString.withDefault(""));
  const [sku, setSku] = useQueryState("product", parseAsString.withDefault(""));
  const [openId, setOpenId] = React.useState<string | null>(null);
  const board = useApi<LoadingBoard>(`${OPS}/loading-bay`, { date }, { refetchInterval: 10_000, keepPrevious: true });
  const b = board.data;
  const all = React.useMemo(() => b?.lanes.flatMap((l) => l.trucks) ?? [], [b]);
  const count = (s: Exclude<Stage, "all">) => all.filter((t) => STAGE_OF[t.slip.status] === s).length;
  // Packing or the weighbridge marks a truck loaded, when the weighbridge dispatches the loads.
  const canLoad = (can("FINISHED_GOODS_MANAGE") || can("WEIGHBRIDGE_RECORD")) && !!b?.weighbridgeDispatch;
  const opened = openId ? all.find((t) => t.slip.id === openId) ?? null : null;
  const openedLane = openId ? b?.lanes.find((l) => l.trucks.some((t) => t.slip.id === openId))?.label : undefined;
  const products = React.useMemo(() => [...new Map(all.map((t) => [t.slip.sku, t.slip.product])).entries()], [all]);

  // The search and the point and product filters set what is counted; the stage then narrows what is shown.
  const lanes = (b?.lanes ?? []).filter((l) => !point || (point === "bulk" ? l.point === null : String(l.point) === point));
  const found = (t: BayTruck) => matches(t, q) && (!sku || t.slip.sku === sku);
  const inStage = (t: BayTruck) => stage === "all" || STAGE_OF[t.slip.status] === stage;
  const pool = lanes.flatMap((l) => l.trucks).filter(found);
  const stageCount = (s: Stage) => (s === "all" ? pool.length : pool.filter((t) => STAGE_OF[t.slip.status] === s).length);
  const filtered = !!q || stage !== "all" || !!point || !!sku;
  const shown = lanes.map((l) => ({ lane: l, trucks: l.trucks.filter((t) => found(t) && inStage(t)) }))
    .filter((x) => !filtered || x.trucks.length);
  const reset = () => { void setQ(null); void setStage(null); void setPoint(null); void setSku(null); };
  const pick = (s: Stage) => void setStage(stage === s || s === "all" ? null : s);
  // A slip typed or scanned in full picks out its truck.
  const exact = q.trim() ? pool.filter((t) => t.slip.slipNo.toUpperCase() === q.trim().toUpperCase() || q.includes(t.slip.token)).map((t) => t.slip.id) : [];

  return (
    <div className="ops-workspace">
      <PageHeader eyebrow="Plant operations" title="Loading bay" />
      <OperationsNav />

      <div className="ops-section-heading">
        <div><h2>Loading points</h2></div>
        <div className="flex flex-wrap items-center gap-2">
          <Input type="date" value={date} onChange={(e) => void setDate(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" />
          <RefreshStatus updatedAt={board.dataUpdatedAt} refreshing={board.isFetching} onRefresh={() => board.refetch()} />
        </div>
      </div>
      {board.error ? <OperationsError message={board.error.message} retry={() => board.refetch()} /> : null}
      {b && !b.weighbridgeDispatch ? (
        <p className="mb-5 flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-[13px] text-warn">
          <Info className="mt-0.5 size-4 shrink-0" />Weighbridge dispatch is off: sales marks orders loaded.
        </p>
      ) : null}

      <StatGrid cols={5} className="mb-5 grid-cols-2 gap-3 sm:gap-4">
        <StatCard label="Loading" value={b ? count("loading") : null} onClick={() => pick("loading")} active={stage === "loading"} />
        <StatCard label="Loaded" value={b ? count("loaded") : null} sub="To the exit bridge" onClick={() => pick("loaded")} active={stage === "loaded"} />
        <StatCard label="To come" value={b ? count("coming") : null} onClick={() => pick("coming")} active={stage === "coming"} />
        <StatCard label="Held" value={b ? count("held") : null} tone={b && count("held") ? "bad" : undefined} onClick={() => pick("held")} active={stage === "held"} />
        <StatCard label="Gone" value={b ? count("gone") : null} onClick={() => pick("gone")} active={stage === "gone"} />
      </StatGrid>

      <div className="mb-4 grid gap-2.5 lg:flex lg:flex-wrap lg:items-center">
        <SearchBox value={q} onChange={(v) => void setQ(v || null)} placeholder="Slip, truck, customer or order" className="sm:w-full lg:w-72" />
        <div className="-mx-1 overflow-x-auto px-1 pb-0.5">
          <Segmented<Stage> value={stage as Stage} onChange={pick} className="min-w-max" options={[
            { value: "all", label: "All", count: stageCount("all") }, { value: "loading", label: "Loading", count: stageCount("loading") },
            { value: "loaded", label: "Loaded", count: stageCount("loaded") }, { value: "coming", label: "To come", count: stageCount("coming") },
            { value: "held", label: "Held", count: stageCount("held") }, { value: "gone", label: "Gone", count: stageCount("gone") },
          ]} />
        </div>
        <div className="grid grid-cols-2 gap-2.5 sm:flex sm:flex-wrap sm:items-center">
          <NativeSelect aria-label="Loading point" value={point} onChange={(e) => void setPoint(e.target.value || null)} className="sm:w-[170px]">
            <option value="">All points</option>
            {(b?.lanes ?? []).map((l) => <option key={l.label} value={l.point === null ? "bulk" : String(l.point)}>{l.label}</option>)}
          </NativeSelect>
          {products.length > 1 ? (
            <NativeSelect aria-label="Product" value={sku} onChange={(e) => void setSku(e.target.value || null)} className="truncate sm:w-[190px]">
              <option value="">All products</option>
              {products.map(([k, name]) => <option key={k} value={k}>{name}</option>)}
            </NativeSelect>
          ) : null}
          {filtered ? <Button size="sm" variant="ghost" onClick={reset} className="col-span-2 sm:col-span-1"><X />Clear</Button> : null}
        </div>
      </div>

      {!b ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3"><Skeleton className="h-72" /><Skeleton className="h-72" /><Skeleton className="h-72" /></div>
      ) : !shown.length ? (
        <Card><EmptyState icon={<Truck />} title={q ? `No truck matches "${q}"` : "No truck matches"} action={<Button onClick={reset}>Clear filters</Button>} /></Card>
      ) : (
        <div className="grid items-start gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4">
          {shown.map(({ lane, trucks }) => (
            <Lane key={lane.label} lane={lane} trucks={trucks} canLoad={canLoad} onOpen={setOpenId} exact={exact} foldGone={stage !== "gone" && !q} />
          ))}
        </div>
      )}
      <TruckSheet truck={opened} lane={openedLane} canLoad={canLoad} canWeigh={can("WEIGHBRIDGE_RECORD")} onClose={() => setOpenId(null)} />
    </div>
  );
}

function Lane({ lane, trucks: list, canLoad, onOpen, exact, foldGone }: {
  lane: BayLane; trucks: BayTruck[]; canLoad: boolean; onOpen: (id: string) => void; exact: string[]; foldGone: boolean;
}) {
  const trucks = [...list].sort((a, b) => (ORDER[a.slip.status] ?? 9) - (ORDER[b.slip.status] ?? 9));
  const live = trucks.filter((t) => !["DISPATCHED", "CANCELLED"].includes(t.slip.status));
  const gone = trucks.filter((t) => ["DISPATCHED", "CANCELLED"].includes(t.slip.status));
  const busy = lane.trucks.filter((t) => t.slip.status === "WEIGHED_IN" || t.slip.status === "LOADED").length;
  const done = lane.trucks.filter((t) => t.slip.status === "DISPATCHED").length;
  const total = lane.trucks.filter((t) => t.slip.status !== "CANCELLED").length;
  const card = (t: BayTruck) => <TruckCard key={t.slip.id} truck={t} canLoad={canLoad} onOpen={onOpen} found={exact.includes(t.slip.id)} />;
  return (
    <Card className="flex min-w-0 flex-col overflow-hidden">
      <div className="grid gap-2.5 border-b border-border px-4 pb-3 pt-3.5">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2.5">
            <span className={cn("grid size-8 shrink-0 place-items-center rounded-lg text-[13px] font-bold",
              lane.point ? "bg-accent text-white" : "bg-ink text-surface")}>{lane.point ?? "B"}</span>
            <div className="min-w-0">
              <p className="truncate text-[14px] font-semibold text-ink">{lane.label}</p>
              <p className="text-[11.5px] text-muted">{busy ? <span className="font-medium text-accent-ink">{busy} on the bay · </span> : null}{done}/{total} gone</p>
            </div>
          </div>
          {busy ? <span className="bay-live" aria-label="Loading now" /> : null}
        </div>
        <div className="h-1.5 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${done} of ${total} trucks gone`}>
          <div className="h-full rounded-full bg-accent transition-[width] duration-700" style={{ width: `${total ? (done * 100) / total : 0}%` }} />
        </div>
      </div>
      {!trucks.length ? (
        <p className="flex flex-1 items-center justify-center gap-2 px-4 py-10 text-[12.5px] text-faint"><Truck className="size-4" />No trucks here</p>
      ) : (
        <div className="grid gap-2.5 p-3">
          {live.length ? <ul className="grid gap-2.5">{live.map(card)}</ul> : null}
          {gone.length && foldGone ? (
            <HistoryFold variant="bare" title="Gone" count={gone.length} noun="truck">
              <ul className="grid gap-2.5 pt-1">{gone.map(card)}</ul>
            </HistoryFold>
          ) : gone.length ? <ul className="grid gap-2.5">{gone.map(card)}</ul> : null}
        </div>
      )}
    </Card>
  );
}

/** A truck's way through the bay: weighed in empty, loaded here, weighed out at the exit bridge. */
const STEPS = ["Weighed in", "Loaded", "Weighed out"] as const;
function stepOf(status: string): number {
  return status === "DISPATCHED" ? 3 : status === "LOADED" || status === "HELD" ? 2 : status === "WEIGHED_IN" ? 1 : 0;
}


/** The loaded weight to show: the exit bridge's once logged, else what the bay noted. */
function weights(s: LoadingSlip, ticket: BayTruck["ticket"]) {
  const tare = ticket?.first_kg ?? s.tareKg;
  const logged = s.grossKg ?? ticket?.gross_kg ?? null;
  const gross = logged ?? ticket?.bay_gross_kg ?? null;
  const net = s.netKg ? toNumber(s.netKg) : gross && tare ? toNumber(gross) - toNumber(tare) : null;
  return { tare, gross, net, fromBay: !logged && !!gross };
}

/** A truck on the bay. Once it has its empty weight it opens, to mark it loaded and see its weights. */
function TruckCard({ truck: { slip: s, ticket }, canLoad, onOpen, found }: { truck: BayTruck; canLoad: boolean; onOpen: (id: string) => void; found: boolean }) {
  const done = s.status === "DISPATCHED" || s.status === "CANCELLED";
  const now = s.status === "WEIGHED_IN";
  const step = stepOf(s.status);
  const w = weights(s, ticket);
  const openable = !!w.tare;
  return (
    <li className={cn("group relative grid gap-2.5 rounded-xl border bg-surface p-3 text-[12.5px] transition-[box-shadow,border-color,transform]",
      found ? "border-accent shadow-[0_0_0_3px_var(--color-accent-soft)]"
        : now ? "border-accent/40 shadow-[0_0_0_3px_var(--color-accent-soft)]" : s.status === "LOADED" ? "border-violet/40" : s.status === "HELD" ? "border-bad/40" : "border-border",
      done && "bg-surface-2/60",
      openable && "hover:-translate-y-px hover:border-accent/60 hover:shadow-card has-[>button:focus-visible]:ring-2 has-[>button:focus-visible]:ring-accent/40")}>
      {openable ? <button type="button" onClick={() => onOpen(s.id)} className="absolute inset-0 z-[1] cursor-pointer rounded-xl outline-none"
        aria-label={`Open ${s.vehicleReg ?? s.slipNo}`} aria-haspopup="dialog" /> : null}
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="truncate font-mono text-[15px] font-semibold tracking-wide text-ink">{s.vehicleReg ?? "Truck not named"}</p>
          <p className="truncate text-muted">{s.customerName}</p>
        </div>
        <OpsBadge status={s.status} context="slip" className="shrink-0" />
      </div>

      <p className="text-fg"><span className="font-semibold tabular">{qty(s.bagsLoaded ?? s.quantity, s.uom)}</span> <span className="text-muted">{s.product}</span></p>

      {s.status !== "CANCELLED" ? <Steps step={step} status={s.status} /> : null}

      <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5 text-[11.5px]">
        <dt className="text-faint">Slip</dt><dd className="truncate text-right font-mono text-fg">{s.slipNo}</dd>
        {ticket ? <><dt className="text-faint">Ticket</dt><dd className="truncate text-right font-mono text-fg">{ticket.ticket_no}</dd></> : null}
        {w.tare ? <><dt className="text-faint">Empty</dt><dd className="text-right tabular text-fg">{kg(w.tare)}</dd></> : null}
        {w.gross ? <><dt className="text-faint">Gross</dt><dd className="text-right tabular text-fg">{w.fromBay ? <span className="mr-1.5 text-[10.5px] text-faint">bay</span> : null}{kg(w.gross)}</dd></> : null}
        {w.net !== null ? <><dt className="text-faint">Net</dt><dd className="text-right font-semibold tabular text-fg">{kg(w.net)}</dd></> : null}
        <dt className="text-faint">Driver</dt><dd className="truncate text-right text-fg">{s.driverName ?? "—"}</dd>
      </dl>

      {s.status === "HELD" && s.holdReason ? <p className="rounded-lg bg-bad-soft px-2 py-1.5 text-[11.5px] text-bad">{s.holdReason}</p> : null}
      {now || s.status === "LOADED" || openable ? (
        <div className="flex items-center justify-between gap-2">
          {now ? (
            <p className="flex min-w-0 items-center gap-2 text-[11.5px] font-medium text-accent-ink"><span className="bay-live" aria-hidden="true" />
              <span className="truncate">Loading{ticket ? ` · in ${relative(ticket.first_at)}` : ""}</span></p>
          ) : s.status === "LOADED" ? (
            <p className="flex min-w-0 items-center gap-2 rounded-lg bg-violet-soft px-2.5 py-1.5 text-[11.5px] font-medium text-violet">
              <PackageCheck className="size-3.5 shrink-0" /><span className="truncate">Loaded{s.loadedAt ? ` ${relative(s.loadedAt)}` : ""} · to the exit bridge</span></p>
          ) : <span />}
          {openable ? (
            now && canLoad
              ? <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-accent px-2.5 py-1 text-[11.5px] font-semibold text-accent-fg shadow-sm transition group-hover:bg-accent-hover" aria-hidden="true">Mark loaded<ChevronRight className="size-3.5" /></span>
              : <span className="inline-flex shrink-0 items-center gap-0.5 text-[11.5px] font-medium text-faint transition group-hover:text-accent-ink" aria-hidden="true">Open<ChevronRight className="size-3.5" /></span>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}

function Steps({ step, status, at }: { step: number; status: string; at?: (string | null | undefined)[] }) {
  return (
    <ol className={cn("grid grid-cols-3", at ? "gap-2.5" : "gap-1")} aria-label={`${STEPS[Math.max(0, step - 1)] ?? "Expected"}`}>
      {STEPS.map((label, i) => {
        const reached = i < step;
        const current = i === step && status === "WEIGHED_IN";
        return (
          <li key={label} className="grid min-w-0 gap-1">
            <span className={cn(at ? "h-1.5" : "h-1", "rounded-full", reached ? (status === "HELD" && i === 1 ? "bg-bad" : "bg-accent") : current ? "truck-track-live bg-accent/40" : "bg-surface-3")} />
            <span className={cn("truncate", at ? "text-[12px]" : "text-[10.5px]", reached ? "font-medium text-fg" : current ? "font-medium text-accent-ink" : "text-faint")}>{label}</span>
            {at ? <span className="truncate text-[11px] tabular text-faint">{at[i] ? `${time(at[i])} · ${relative(at[i]!)}` : current ? "Now" : "—"}</span> : null}
          </li>
        );
      })}
    </ol>
  );
}

/**
 * A truck opened from the bay: where it is, what it carries, and its weights. On the bay it is marked loaded here, with the
 * bags put on it and, when known, its loaded weight; the net follows. The exit bridge then weighs it out from that weight.
 */
function TruckSheet({ truck, lane, canLoad, canWeigh, onClose }: {
  truck: BayTruck | null; lane?: string; canLoad: boolean; canWeigh: boolean; onClose: () => void;
}) {
  const s = truck?.slip ?? null;
  const ticket = truck?.ticket ?? null;
  const [bags, setBags] = React.useState("");
  const [gross, setGross] = React.useState("");
  React.useEffect(() => {
    if (!s) return;
    setBags(String(toNumber(s.bagsLoaded ?? s.quantity)));
    setGross(ticket?.bay_gross_kg ? String(toNumber(ticket.bay_gross_kg)) : "");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s?.id]);
  const grossField = useGroupedField(gross, setGross, 1);
  const save = useAction((body: { bags?: string | null; grossKg?: string | null }) => api<LoadingSlip>(`${OPS}/loading-bay/slips/${s!.id}/loaded`, { body }),
    { success: (x, body) => `${x.vehicleReg}: ${body.bags !== undefined ? "loaded" : "loaded weight noted"}${body.grossKg ? `, ${kg(body.grossKg)}` : ""}`, invalidate: ["/api/v1/operations"] });
  if (!s) return null;

  const onBay = s.status === "WEIGHED_IN";
  const loaded = s.status === "LOADED";
  const w = weights(s, ticket);
  const tare = toNumber(w.tare);
  const logged = s.grossKg ?? ticket?.gross_kg ?? null;
  const editable = canLoad && (onBay || loaded) && !logged;
  const bagged = s.uom === "BAG";
  const max = toNumber(s.quantity);
  const n = toNumber(bags);
  const bagsOk = !bagged || !onBay || (Number.isInteger(n) && n > 0 && n <= max);
  const perUnit = max > 0 ? (toNumber(s.tonnes) * 1000) / max : 0;
  const expectedNet = (bagged ? (onBay ? n : toNumber(s.bagsLoaded ?? s.quantity)) : max) * perUnit;
  const g = toNumber(gross);
  const grossNow = editable ? (gross ? g : null) : w.gross ? toNumber(w.gross) : null;
  const net = logged && s.netKg ? toNumber(s.netKg) : grossNow !== null && tare ? grossNow - tare : null;
  const grossError = editable && gross ? (g < 500 || g > 150000 ? "Between 500 and 150,000 kg." : g <= tare ? `More than the empty weight of ${kg(tare)}.` : "") : "";
  const noted = ticket?.bay_gross_kg ? toNumber(ticket.bay_gross_kg) : null;
  const changed = loaded && editable && !!gross && noted !== g;
  const busy = save.isPending;
  const diff = net !== null && expectedNet > 0 ? net - expectedNet : null;
  const weighOut = `/operations/manual-entry?reg=${encodeURIComponent(s.vehicleReg ?? "")}&bridge=EXIT`;

  return (
    <Dialog open onOpenChange={(o) => !o && !busy && onClose()} className="max-w-xl"
      title={<span className="flex flex-wrap items-center gap-2.5"><span className="font-mono tracking-wide">{s.vehicleReg ?? "Truck not named"}</span><OpsBadge status={s.status} context="slip" /></span>}
      description={`${s.customerName}${lane ? ` · ${lane}` : ""}`}
      footer={<>
        <Button variant="ghost" onClick={onClose} disabled={busy}>Close</Button>
        {onBay && editable ? (
          <Button variant="primary" loading={busy} disabled={!bagsOk || !!grossError}
            onClick={() => save.mutate({ bags: bagged ? bags : null, grossKg: gross || null })}><Check />Mark as loaded</Button>
        ) : null}
        {changed ? <Button loading={busy} disabled={!!grossError} onClick={() => save.mutate({ grossKg: gross })}>Save weight</Button> : null}
        {loaded && canWeigh && s.vehicleReg ? (
          <Button variant={changed ? "secondary" : "primary"} asChild><Link href={weighOut}><Scale />Weigh out</Link></Button>
        ) : null}
      </>}>
      <div className="grid gap-5">
        <Steps step={stepOf(s.status)} status={s.status} at={[s.weighedInAt ?? ticket?.first_at, s.loadedAt, s.dispatchedAt]} />

        <div className="grid gap-3 rounded-xl border border-border bg-surface-2/60 p-3.5">
          <p className="text-[14.5px] text-fg"><span className="font-semibold tabular">{qty(s.bagsLoaded ?? s.quantity, s.uom)}</span> <span className="text-muted">{s.product}</span></p>
          <dl className="grid grid-cols-2 gap-x-4 gap-y-2 text-[12.5px] sm:grid-cols-4">
            <Fact label="Slip" mono>{s.slipNo}</Fact>
            <Fact label="Order" mono>{s.orderNo}</Fact>
            <Fact label="Ticket" mono>{ticket?.ticket_no ?? "—"}</Fact>
            <Fact label="Driver">{s.driverName ?? "—"}{s.driverPhone ? <span className="block text-[11.5px] text-faint">{s.driverPhone}</span> : null}</Fact>
          </dl>
        </div>

        {onBay && editable && bagged ? (
          <Field label="Bags put on the truck" hint={n < max && n > 0 ? `${max - n} short of the slip: the customer is billed for ${n}.` : "Whole bags, up to the slip."}>
            <Input inputMode="numeric" autoFocus value={bags} onChange={(e) => setBags(e.target.value.replace(/[^0-9]/g, ""))} className="text-right tabular sm:max-w-[220px]" aria-label="Bags put on the truck" />
          </Field>
        ) : null}
        <div className="grid gap-3 sm:grid-cols-3">
          <WeightTile label="Empty" value={w.tare ? kg(w.tare) : "—"} note="Entry bridge" />
          {editable ? (
            <Field label={<span className="flex items-center gap-1.5">Gross<span className="text-[11px] font-normal text-faint">optional</span></span>} error={grossError || undefined}
              hint={grossError ? undefined : loaded && noted !== null && !changed ? "Noted by the bay" : expectedNet > 0 ? `About ${kg(Math.round(tare + expectedNet))}` : undefined}>
              <Input aria-label="Gross, kg" {...grossField} placeholder="0" autoFocus={onBay && !bagged}
                className="h-12 rounded-xl text-right text-[18px] font-semibold tabular" />
            </Field>
          ) : (
            <WeightTile label="Gross" value={w.gross ? kg(w.gross) : "—"} note={logged ? "Exit bridge" : w.gross ? "Noted by the bay" : "At the exit bridge"} pending={!w.gross} />
          )}
          <WeightTile label="Net" value={net !== null && net > 0 ? kg(net) : "—"} strong pending={net === null}
            note={diff !== null && net! > 0 ? `${diff === 0 ? "As expected" : `${diff > 0 ? "+" : "−"}${kg(Math.abs(Math.round(diff)))} on ${kg(Math.round(expectedNet))}`}` : expectedNet > 0 ? `Expected ${kg(Math.round(expectedNet))}` : "Gross less empty"} />
        </div>

        {s.status === "HELD" && s.holdReason ? <p className="rounded-xl bg-bad-soft px-3 py-2.5 text-[12.5px] text-bad">{s.holdReason}</p> : null}
        {loaded && !logged ? (
          <p className="flex items-start gap-2 rounded-xl border border-violet/30 bg-violet-soft px-3 py-2.5 text-[12.5px] text-violet">
            <PackageCheck className="mt-0.5 size-4 shrink-0" />
            <span>To the exit bridge: Manual entry brings up {s.vehicleReg}{w.gross ? ` with ${kg(w.gross)}` : ""}, ready to log.</span>
          </p>
        ) : null}
      </div>
    </Dialog>
  );
}

function Fact({ label, mono, children }: { label: string; mono?: boolean; children: React.ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-[11px] text-faint">{label}</dt>
      <dd className={cn("truncate text-fg", mono && "font-mono text-[12px]")}>{children}</dd>
    </div>
  );
}

function WeightTile({ label, value, note, strong, pending }: { label: string; value: string; note: string; strong?: boolean; pending?: boolean }) {
  return (
    <div className={cn("grid content-start gap-1 rounded-xl border p-3", strong && !pending ? "border-accent/30 bg-accent-soft/60" : "border-border bg-surface", pending && "border-dashed")}>
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={cn("text-[18px] font-semibold leading-tight tabular", pending ? "text-faint" : "text-ink")}>{value}</p>
      <p className="truncate text-[11px] text-faint">{note}</p>
    </div>
  );
}
