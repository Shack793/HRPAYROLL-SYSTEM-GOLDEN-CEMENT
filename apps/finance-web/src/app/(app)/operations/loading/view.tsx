"use client";

import { Badge, Button, Card, cn, Dialog, EmptyState, Input, NativeSelect, PageHeader, relative, Segmented, Skeleton, time, toast, toNumber } from "@pms/ui";
import type { Tone } from "@pms/ui";
import { Check, ChevronRight, Info, Lock, Minus, PackageCheck, Plus, ScanLine, TriangleAlert, Truck, Type, Undo2, Volume2, VolumeX, X } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { matchesQuery, SearchBox, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import { MessageMenu } from "@/components/chat/drawer";
import { arrivalChime, slipChats } from "@/lib/chat";
import { type BayLane, type BayTruck, kg, type LoadingBoard, type LoadingSlip, OPS, qty } from "@/lib/operations";

type Stage = "all" | "bay" | "loaded" | "coming" | "held" | "gone";
type Live = Exclude<Stage, "all">;

/** Past this long on the bay, a truck's time turns amber. */
const BAY_TARGET_MIN = 30;
const SOUND_KEY = "pms-bay-sound";
const LARGE_KEY = "pms-bay-large";

/** Where a truck is: on the bay (weighed in, or let in at the gate), loaded, still to come, held, or gone. */
function stageOf(t: BayTruck): Live {
  const s = t.slip.status;
  if (s === "DISPATCHED" || s === "CANCELLED") return "gone";
  if (s === "HELD") return "held";
  if (s === "LOADED") return "loaded";
  if (s === "WEIGHED_IN" || t.pass?.status === "ON_SITE") return "bay";
  return "coming";
}
/** What needs a hand first: trucks ready to load, then the rest on the bay, loaded ones, held ones, those to come, the ones gone. */
const ORDER: Record<Live, number> = { bay: 0, loaded: 2, held: 3, coming: 4, gone: 5 };
/** May the bay mark it loaded now. An older API says nothing: then a truck weighed in empty, with the weighbridge dispatching. */
const loadableOf = (t: BayTruck, weighbridge: boolean) => t.loadable ?? (weighbridge && t.slip.status === "WEIGHED_IN");
/** When it reached the bay: as the API says, else its empty weigh-in. */
const sinceOf = (t: BayTruck) => t.onBaySince ?? t.slip.weighedInAt ?? t.ticket?.first_at ?? null;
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
/** The one truck a full slip number, token or scanned QR names. */
function exactly(t: BayTruck, q: string): boolean {
  const text = q.trim();
  if (!text) return false;
  const token = text.match(/\/verify\/([A-Za-z0-9_-]{16,128})\/?$/)?.[1];
  return t.slip.slipNo.toUpperCase() === text.toUpperCase() || t.slip.token === (token ?? text);
}

/** A setting kept on this computer: the bay's sound and its large text. */
function useStored(key: string, initial: boolean): [boolean, (v: boolean) => void] {
  const [value, setValue] = React.useState(initial);
  React.useEffect(() => {
    const v = window.localStorage.getItem(key);
    if (v !== null) setValue(v === "1");
  }, [key]);
  return [value, (v: boolean) => { setValue(v); window.localStorage.setItem(key, v ? "1" : "0"); }];
}

function usePhone(): boolean {
  const [phone, setPhone] = React.useState(false);
  React.useEffect(() => {
    const m = window.matchMedia("(max-width: 639px)");
    const on = () => setPhone(m.matches);
    on();
    m.addEventListener("change", on);
    return () => m.removeEventListener("change", on);
  }, []);
  return phone;
}

/** The time now, moving on every half minute: for "on the bay 14 min". */
function useNow(): number {
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(t);
  }, []);
  return now;
}

const minutesSince = (at: string | null | undefined, now: number) => (at ? Math.max(0, Math.floor((now - new Date(at).getTime()) / 60_000)) : null);
const duration = (min: number) => (min < 60 ? `${min} min` : `${Math.floor(min / 60)} h ${String(min % 60).padStart(2, "0")}`);

/**
 * The loading bay: the day's cement trucks by loading point and the bulk spouts. The bay marks each truck loaded by hand:
 * after its empty weigh-in when the weighbridge dispatches, otherwise once the gate has let it in (the gate then bills it
 * as it leaves). Until then the count can be corrected, or the loading undone.
 */
export default function LoadingBay() {
  const can = useCan();
  const phone = usePhone();
  const now = useNow();
  const [date, setDate] = useQueryState("date", parseAsString.withDefault(today()));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [stage, setStage] = useQueryState("stage", parseAsString.withDefault("all"));
  const [point, setPoint] = useQueryState("point", parseAsString.withDefault(""));
  const [sku, setSku] = useQueryState("product", parseAsString.withDefault(""));
  const [openId, setOpenId] = React.useState<string | null>(null);
  const [scanning, setScanning] = React.useState(false);
  const [sound, setSound] = useStored(SOUND_KEY, true);
  const [large, setLarge] = useStored(LARGE_KEY, false);
  const board = useApi<LoadingBoard>(`${OPS}/loading-bay`, { date }, { refetchInterval: 10_000, keepPrevious: true });
  const b = board.data;
  const weighbridge = !!b?.weighbridgeDispatch;
  const all = React.useMemo(() => b?.lanes.flatMap((l) => l.trucks) ?? [], [b]);
  const canLoad = can("FINISHED_GOODS_MANAGE") || can("WEIGHBRIDGE_RECORD");
  const opened = openId ? all.find((t) => t.slip.id === openId) ?? null : null;
  const openedLane = openId ? b?.lanes.find((l) => l.trucks.some((t) => t.slip.id === openId))?.label : undefined;
  const products = React.useMemo(() => [...new Map(all.map((t) => [t.slip.sku, t.slip.product])).entries()], [all]);
  const fresh = useArrivals(all, date === today(), sound);

  // The search and the product filter set what is counted; the stage and the point then narrow what is shown.
  const found = (t: BayTruck) => matches(t, q) && (!sku || t.slip.sku === sku);
  const pool = all.filter(found);
  const count = (s: Stage) => (s === "all" ? pool.length : pool.filter((t) => stageOf(t) === s).length);
  const inStage = (t: BayTruck) => stage === "all" || stageOf(t) === stage;
  const lanes = b?.lanes ?? [];
  const laneKey = (l: BayLane) => (l.point === null ? "bulk" : String(l.point));
  const liveIn = (l: BayLane) => l.trucks.filter((t) => found(t) && inStage(t) && stageOf(t) !== "gone").length;
  // On a phone, one loading point at a time (the first with trucks waiting), unless a search looks across them all.
  const single = phone && !q ? (point || laneKey(lanes.find((l) => liveIn(l) > 0) ?? lanes[0] ?? { point: 1, label: "", trucks: [] })) : point;
  const narrowed = lanes.filter((l) => !single || laneKey(l) === single);
  const filtered = !!q || stage !== "all" || !!sku;
  const shown = narrowed.map((l) => ({ lane: l, trucks: l.trucks.filter((t) => found(t) && inStage(t)) }));
  const busy = shown.filter((x) => x.trucks.length || (phone && !q));
  const free = filtered || phone ? [] : shown.filter((x) => !x.trucks.length).map((x) => x.lane.label);
  const reset = () => { void setQ(null); void setStage(null); void setPoint(null); void setSku(null); };
  const pick = (s: Stage) => void setStage(stage === s || s === "all" ? null : s);
  const exact = q.trim() ? pool.filter((t) => exactly(t, q)).map((t) => t.slip.id) : [];

  // A slip typed in full or scanned opens its truck.
  const submit = (v: string) => {
    const hit = all.filter((t) => exactly(t, v));
    if (hit.length === 1) setOpenId(hit[0].slip.id);
  };

  return (
    <div className={cn("ops-workspace bay-page", large && "bay-large")}>
      <PageHeader eyebrow="Plant operations" title="Loading bay" />
      <OperationsNav />

      <div className="flex flex-wrap items-center gap-2">
        <Input type="date" value={date} onChange={(e) => void setDate(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" />
        <RefreshStatus updatedAt={board.dataUpdatedAt} refreshing={board.isFetching} onRefresh={() => board.refetch()} />
        <span className="ml-auto flex items-center gap-1">
          <Button variant="ghost" size="sm" aria-pressed={sound} onClick={() => setSound(!sound)} aria-label={sound ? "Arrival sound on" : "Arrival sound off"}
            title={sound ? "A soft chime when a truck comes in" : "No chime when a truck comes in"}>
            {sound ? <Volume2 /> : <VolumeX />}<span className="max-sm:sr-only">{sound ? "Sound" : "Muted"}</span>
          </Button>
          <Button variant="ghost" size="sm" aria-pressed={large} onClick={() => setLarge(!large)} title="Larger text, for a bay tablet">
            <Type /><span className="max-sm:sr-only">Large text</span>
          </Button>
        </span>
      </div>

      {board.error ? <OperationsError message={board.error.message} retry={() => board.refetch()} /> : null}
      {b && !weighbridge ? (
        <p className="flex items-start gap-2 rounded-xl border border-accent/25 bg-accent-soft/60 px-4 py-2.5 text-[12.5px] text-accent-ink" data-testid="bay-mode">
          <Info className="mt-0.5 size-4 shrink-0" />No weighbridge: load trucks the gate let in. The gate bills them as they leave.
        </p>
      ) : null}

      <div className="grid gap-3">
        <div className="bay-counts" role="group" aria-label="Trucks by stage">
          {([["all", "All"], ["bay", "On the bay"], ["loaded", weighbridge ? "Loaded · to weigh out" : "Loaded · to the gate"], ["coming", "To come"], ["held", "Held"], ["gone", "Gone"]] as [Stage, string][])
            .map(([s, label]) => (
              <button key={s} type="button" className="bay-count" data-stage={s} aria-pressed={stage === s || (s === "all" && stage === "all")} onClick={() => pick(s)}>
                {s !== "all" ? <span className="bay-count-dot" aria-hidden /> : null}{label}<strong className="tabular">{b ? count(s) : "–"}</strong>
              </button>
            ))}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <SearchBox value={q} onChange={(v) => void setQ(v || null)} onSubmit={submit} placeholder="Slip, truck, customer or order" label="Find a truck"
            className="w-full sm:w-80" />
          <Button variant="secondary" size="sm" className="h-9" onClick={() => setScanning(true)}><ScanLine />Scan slip</Button>
          {!phone ? (
            <NativeSelect aria-label="Loading point" value={point} onChange={(e) => void setPoint(e.target.value || null)} className="w-[170px]">
              <option value="">All points</option>
              {lanes.map((l) => <option key={l.label} value={laneKey(l)}>{l.label}</option>)}
            </NativeSelect>
          ) : null}
          {products.length > 1 ? (
            <NativeSelect aria-label="Product" value={sku} onChange={(e) => void setSku(e.target.value || null)} className="max-w-[190px] truncate">
              <option value="">All products</option>
              {products.map(([k, name]) => <option key={k} value={k}>{name}</option>)}
            </NativeSelect>
          ) : null}
          {filtered || point ? <Button size="sm" variant="ghost" onClick={reset}><X />Clear</Button> : null}
        </div>
        {phone && !q && lanes.length ? (
          <div className="-mx-1 overflow-x-auto px-1 pb-0.5">
            <Segmented<string> value={single} onChange={(v) => void setPoint(v)} className="min-w-max"
              options={lanes.map((l) => ({ value: laneKey(l), label: l.point === null ? "Bulk" : `Point ${l.point}`, count: liveIn(l) }))} />
          </div>
        ) : null}
      </div>

      {!b ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3"><Skeleton className="h-72" /><Skeleton className="h-72" /><Skeleton className="h-72" /></div>
      ) : !busy.length ? (
        <Card><EmptyState icon={<Truck />} title={q ? `No truck matches "${q}"` : filtered ? "No truck matches" : "No trucks today"}
          action={filtered ? <Button onClick={reset}>Clear filters</Button> : undefined} /></Card>
      ) : (
        <div className="bay-lanes grid items-start gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4">
          {busy.map(({ lane, trucks }) => (
            <Lane key={lane.label} lane={lane} trucks={trucks} canLoad={canLoad} weighbridge={weighbridge} now={now} fresh={fresh}
              onOpen={setOpenId} exact={exact} foldGone={stage !== "gone" && !q} />
          ))}
        </div>
      )}
      {free.length ? (
        <p className="bay-free"><span>Free</span>{free.join(" · ")}</p>
      ) : null}

      <TruckSheet truck={opened} lane={openedLane} canLoad={canLoad} weighbridge={weighbridge} tolerance={toNumber(b?.weightTolerance ?? 0.5)}
        onClose={() => setOpenId(null)} />
      <ScanDialog open={scanning} onClose={() => setScanning(false)} onCode={(code) => { setScanning(false); void setQ(code); submit(code); }} />
    </div>
  );
}

/**
 * Trucks that have just come on to the bay, for a few seconds: they glow, and a soft chime sounds (once for a burst).
 * Nothing on the first look at the day: only what arrives while the screen is open.
 */
function useArrivals(all: BayTruck[], todayShown: boolean, sound: boolean): Set<string> {
  const seen = React.useRef<Set<string> | null>(null);
  const [fresh, setFresh] = React.useState<Set<string>>(() => new Set());
  React.useEffect(() => {
    const onBay = all.filter((t) => stageOf(t) === "bay").map((t) => t.slip.id);
    if (!all.length) return;
    if (seen.current === null) {
      seen.current = new Set(onBay);
      return;
    }
    const arrived = onBay.filter((id) => !seen.current!.has(id));
    onBay.forEach((id) => seen.current!.add(id));
    if (!arrived.length || !todayShown) return;
    if (sound) arrivalChime();
    setFresh((f) => new Set([...f, ...arrived]));
    const t = setTimeout(() => setFresh((f) => new Set([...f].filter((id) => !arrived.includes(id)))), 9_000);
    return () => clearTimeout(t);
  }, [all, todayShown, sound]);
  return fresh;
}

function Lane({ lane, trucks: list, canLoad, weighbridge, now, fresh, onOpen, exact, foldGone }: {
  lane: BayLane; trucks: BayTruck[]; canLoad: boolean; weighbridge: boolean; now: number; fresh: Set<string>;
  onOpen: (id: string) => void; exact: string[]; foldGone: boolean;
}) {
  const rank = (t: BayTruck) => ORDER[stageOf(t)] + (stageOf(t) === "bay" && !loadableOf(t, weighbridge) ? 1 : 0);
  const trucks = [...list].sort((a, b) => rank(a) - rank(b));
  const live = trucks.filter((t) => stageOf(t) !== "gone");
  const gone = trucks.filter((t) => stageOf(t) === "gone");
  const onBay = lane.trucks.filter((t) => stageOf(t) === "bay" || stageOf(t) === "loaded").length;
  const done = lane.trucks.filter((t) => t.slip.status === "DISPATCHED").length;
  const total = lane.trucks.filter((t) => t.slip.status !== "CANCELLED").length;
  const card = (t: BayTruck) => <TruckCard key={t.slip.id} truck={t} canLoad={canLoad} weighbridge={weighbridge} now={now}
    fresh={fresh.has(t.slip.id)} onOpen={onOpen} found={exact.includes(t.slip.id)} />;
  return (
    <Card className="flex min-w-0 flex-col overflow-hidden" data-testid="bay-lane" aria-label={lane.label}>
      <div className="grid gap-2.5 border-b border-border px-4 pb-3 pt-3.5">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2.5">
            <span className={cn("grid size-8 shrink-0 place-items-center rounded-lg text-[13px] font-bold",
              lane.point ? "bg-accent text-white" : "bg-ink text-surface")}>{lane.point ?? "B"}</span>
            <div className="min-w-0">
              <h3 className="truncate text-[14px] font-semibold text-ink">{lane.label}</h3>
              <p className="text-[11.5px] text-muted">{onBay ? <span className="font-medium text-accent-ink">{onBay} on the bay · </span> : null}{done}/{total} gone</p>
            </div>
          </div>
          {onBay ? <span className="bay-live" aria-label="Loading now" /> : null}
        </div>
        <div className="h-1.5 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${done} of ${total} trucks gone`}>
          <div className="h-full rounded-full bg-accent transition-[width] duration-700" style={{ width: `${total ? (done * 100) / total : 0}%` }} />
        </div>
      </div>
      {!trucks.length ? (
        <p className="flex items-center justify-center gap-2 px-4 py-8 text-[12.5px] text-faint"><Truck className="size-4" />No trucks here</p>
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

/** The truck's way through: in, loaded here, out. With the weighbridge, in and out are its two weighings. */
function stepsFor(weighbridge: boolean) {
  return weighbridge ? ["Weighed in", "Loaded", "Weighed out"] as const : ["In at the gate", "Loaded", "Left"] as const;
}
function stepOf(t: BayTruck): number {
  const s = t.slip.status;
  if (s === "DISPATCHED") return 3;
  if (s === "LOADED" || s === "HELD") return 2;
  return s === "WEIGHED_IN" || t.pass?.status === "ON_SITE" ? 1 : 0;
}

const BADGE: Record<Live, [string, Tone]> = {
  bay: ["On the bay", "accent"], loaded: ["Loaded", "violet"], coming: ["To come", "neutral"], held: ["Held", "bad"], gone: ["Gone", "neutral"],
};
function BayBadge({ truck, className }: { truck: BayTruck; className?: string }) {
  const [label, tone] = truck.slip.status === "CANCELLED" ? ["Cancelled", "neutral" as Tone] : BADGE[stageOf(truck)];
  return <Badge tone={tone} className={className}>{label}</Badge>;
}

/** The registration as it reads on the truck's plate. */
function Plate({ reg, className }: { reg: string | null; className?: string }) {
  return reg ? <span className={cn("bay-plate", className)}>{reg}</span> : <span className={cn("text-[13px] font-medium text-faint", className)}>Truck not named</span>;
}

/** What is on the truck, net: bags × their weight (the bags given, else those loaded, else the slip's), or the bulk tonnes. */
function loadKg(s: LoadingSlip, bags?: number): number {
  const all = toNumber(s.tonnes) * 1000;
  const q = toNumber(s.quantity);
  return s.uom !== "BAG" || !q ? all : ((bags ?? toNumber(s.bagsLoaded ?? s.quantity)) * all) / q;
}

/** A truck's weights: the loaded weight is the exit bridge's once logged; once loaded, it is the empty weight plus the load. */
function weights(s: LoadingSlip, ticket: BayTruck["ticket"]) {
  const tare = ticket?.first_kg ?? s.tareKg;
  const logged = s.grossKg ?? ticket?.gross_kg ?? null;
  const gross = logged ? toNumber(logged) : s.status === "LOADED" && tare ? toNumber(tare) + loadKg(s) : null;
  const net = s.netKg ? toNumber(s.netKg) : gross !== null && tare ? gross - toNumber(tare) : null;
  return { tare, gross, net, fromBay: !logged && gross !== null };
}

/** Where the truck is with the gate and the bay, in one line and its colour. */
function whereabouts(t: BayTruck, now: number, weighbridge: boolean): { text: string; tone: "good" | "warn" | "violet" | "muted" | "faint" } {
  const s = t.slip;
  if (s.status === "DISPATCHED") {
    const out = t.pass?.exited_at ?? s.dispatchedAt;
    return { text: out ? `${t.pass?.exited_at ? "Left" : "Weighed out"} ${time(out)}${s.invoiceNo ? ` · ${s.invoiceNo}` : ""}` : "Gone", tone: "muted" };
  }
  if (s.status === "CANCELLED") return { text: "Slip cancelled", tone: "muted" };
  if (s.status === "LOADED") {
    const by = s.loadedBy ? ` by ${s.loadedBy.split(" ")[0]}` : "";
    return { text: `Loaded${s.loadedAt ? ` ${time(s.loadedAt)}` : ""}${by} · ${weighbridge ? "to the exit bridge" : "to the gate"}`, tone: "violet" };
  }
  const since = sinceOf(t);
  const min = minutesSince(since, now);
  if (stageOf(t) === "bay" || s.status === "HELD") {
    if (min === null || !since) return { text: "On the bay", tone: "good" };
    return { text: `In ${time(since)} · on the bay ${duration(min)}`, tone: min >= BAY_TARGET_MIN ? "warn" : "good" };
  }
  return { text: weighbridge ? "To weigh in" : "Not in yet", tone: "faint" };
}

/** A truck on the bay: open it to see it whole; ready, it is marked loaded with one press. */
function TruckCard({ truck, canLoad, weighbridge, now, fresh, onOpen, found }: {
  truck: BayTruck; canLoad: boolean; weighbridge: boolean; now: number; fresh: boolean; onOpen: (id: string) => void; found: boolean;
}) {
  const me = useMe();
  const s = truck.slip;
  const stage = stageOf(truck);
  const where = whereabouts(truck, now, weighbridge);
  const loadable = loadableOf(truck, weighbridge);
  const ready = canLoad && loadable;
  const steps = stepsFor(weighbridge);
  const step = stepOf(truck);
  const w = weights(s, truck.ticket);
  return (
    <li className={cn("bay-card group relative grid gap-2.5 rounded-xl border bg-surface p-3 text-[12.5px] transition-[box-shadow,border-color,transform]",
      found ? "border-accent shadow-[0_0_0_3px_var(--color-accent-soft)]"
        : stage === "bay" ? (loadable ? "border-accent/45" : "border-warn/35") : stage === "loaded" ? "border-violet/40" : stage === "held" ? "border-bad/40" : "border-border",
      stage === "gone" && "bg-surface-2/60", fresh && "bay-card-new",
      "hover:-translate-y-px hover:shadow-card has-[>button:focus-visible]:ring-2 has-[>button:focus-visible]:ring-accent/40")}
      data-testid="bay-truck" data-stage={stage} aria-label={`${s.vehicleReg ?? s.slipNo}: ${BADGE[stage][0]}`}>
      <button type="button" onClick={() => onOpen(s.id)} className="absolute inset-0 z-[1] cursor-pointer rounded-xl outline-none"
        aria-label={`Open ${s.vehicleReg ?? s.slipNo}`} aria-haspopup="dialog" />
      <div className="flex items-start justify-between gap-2">
        <div className="grid min-w-0 gap-1">
          <Plate reg={s.vehicleReg} />
          <p className="truncate text-muted">{s.customerName}</p>
        </div>
        <BayBadge truck={truck} className="shrink-0" />
      </div>

      <p className="text-fg"><span className="font-semibold tabular">{qty(s.bagsLoaded ?? s.quantity, s.uom)}</span> <span className="text-muted">{s.product}</span>
        {s.bagsLoaded && toNumber(s.bagsLoaded) < toNumber(s.quantity) ? <span className="ml-1.5 text-[11px] font-medium text-warn">of {toNumber(s.quantity).toLocaleString("en-GH")}</span> : null}</p>

      {s.status !== "CANCELLED" ? <Steps step={step} labels={steps} live={stage === "bay"} /> : null}

      <p className={cn("bay-where", `is-${where.tone}`)}>
        {stage === "bay" ? <span className="bay-live" aria-hidden="true" /> : stage === "loaded" ? <PackageCheck className="size-3.5 shrink-0" /> : null}
        <span className="truncate">{where.text}</span>
      </p>

      <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5 text-[11.5px]">
        <dt className="text-faint">Slip</dt><dd className="truncate text-right font-mono text-fg">{s.slipNo}</dd>
        {truck.ticket ? <><dt className="text-faint">Weighing</dt><dd className="truncate text-right font-mono text-fg">{truck.ticket.ticket_no}</dd></> : null}
        {w.tare ? <><dt className="text-faint">Empty</dt><dd className="text-right tabular text-fg">{kg(w.tare)}</dd></> : null}
        {w.gross ? <><dt className="text-faint">Gross</dt><dd className="text-right tabular text-fg">{w.fromBay ? <span className="mr-1.5 text-[10.5px] text-faint">bay</span> : null}{kg(w.gross)}</dd></> : null}
        {w.net !== null ? <><dt className="text-faint">Net</dt><dd className="text-right font-semibold tabular text-fg">{kg(w.net)}</dd></> : null}
        <dt className="text-faint">Driver</dt><dd className="truncate text-right text-fg">{s.driverName ?? "—"}</dd>
      </dl>

      {stage === "bay" && !loadable && truck.blocked ? (
        <p className="flex items-start gap-1.5 rounded-lg bg-warn-soft px-2 py-1.5 text-[11.5px] text-warn"><TriangleAlert className="mt-0.5 size-3.5 shrink-0" />{truck.blocked}</p>
      ) : null}
      {s.status === "HELD" && s.holdReason ? <p className="rounded-lg bg-bad-soft px-2 py-1.5 text-[11.5px] text-bad">{s.holdReason}</p> : null}

      {ready || (canLoad && stage === "loaded") || stage === "bay" || stage === "loaded" ? (
        <div className="relative z-[2] flex items-center gap-2">
          {ready ? (
            <Button variant="primary" className="bay-load flex-1" onClick={() => onOpen(s.id)}><Check />Mark as loaded</Button>
          ) : canLoad && stage === "loaded" ? (
            <Button variant="secondary" size="sm" className="flex-1" onClick={() => onOpen(s.id)}>Change count</Button>
          ) : <span className="flex-1" />}
          <MessageMenu options={slipChats(s.id, me.roles, "LOADING_BAY")} compact />
        </div>
      ) : (
        <span className="flex items-center justify-end gap-0.5 text-[11.5px] font-medium text-faint transition group-hover:text-accent-ink" aria-hidden="true">Open<ChevronRight className="size-3.5" /></span>
      )}
    </li>
  );
}

function Steps({ step, labels, live, at }: { step: number; labels: readonly string[]; live?: boolean; at?: (string | null | undefined)[] }) {
  return (
    <ol className={cn("grid grid-cols-3", at ? "gap-2.5" : "gap-1")} aria-label={labels[Math.max(0, step - 1)] ?? "Expected"}>
      {labels.map((label, i) => {
        const reached = i < step;
        const current = i === step && live;
        return (
          <li key={label} className="grid min-w-0 gap-1">
            <span className={cn(at ? "h-1.5" : "h-1", "rounded-full", reached ? "bg-accent" : current ? "truck-track-live bg-accent/40" : "bg-surface-3")} />
            <span className={cn("truncate", at ? "text-[12px]" : "text-[10.5px]", reached ? "font-medium text-fg" : current ? "font-medium text-accent-ink" : "text-faint")}>{label}</span>
            {at ? <span className="truncate text-[11px] tabular text-faint">{at[i] ? `${time(at[i])} · ${relative(at[i]!)}` : current ? "Now" : "—"}</span> : null}
          </li>
        );
      })}
    </ol>
  );
}

/**
 * A truck opened from the bay: where it is, what it carries, and the bags put on it. Ready, it is marked loaded here; loaded,
 * its count can be corrected or the loading undone until it leaves. With the weighbridge, its loaded weight follows from its
 * empty weight and the bags, never typed.
 */
function TruckSheet({ truck, lane, canLoad, weighbridge, tolerance, onClose }: {
  truck: BayTruck | null; lane?: string; canLoad: boolean; weighbridge: boolean; tolerance: number; onClose: () => void;
}) {
  const me = useMe();
  const s = truck?.slip ?? null;
  const ticket = truck?.ticket ?? null;
  const [bags, setBags] = React.useState("");
  React.useEffect(() => {
    if (s) setBags(String(toNumber(s.bagsLoaded ?? s.quantity)));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s?.id, s?.status]);
  const undo = useAction((id: string) => api<LoadingSlip>(`${OPS}/loading-bay/slips/${id}/undo`, { body: {} }),
    { success: (x) => `${x.vehicleReg ?? x.slipNo}: loading undone`, invalidate: ["/api/v1/operations"] });
  const save = useAction((body: { id: string; bags: string | null; again: boolean }) =>
    api<LoadingSlip>(`${OPS}/loading-bay/slips/${body.id}/loaded`, { body: { bags: body.bags } }), {
    invalidate: ["/api/v1/operations"],
    onSuccess: (x, input) => {
      const what = `${x.vehicleReg ?? x.slipNo}: ${input.again ? "count now" : "loaded,"} ${qty(x.bagsLoaded ?? x.quantity, x.uom)}`;
      toast.success(what, input.again ? undefined : { action: { label: "Undo", onClick: () => undo.mutate(x.id) }, duration: 10_000 });
      onClose();
    },
  });
  if (!s || !truck) return null;

  const stage = stageOf(truck);
  const loaded = s.status === "LOADED";
  const ready = canLoad && loadableOf(truck, weighbridge);
  const editable = ready || (canLoad && loaded);
  const bagged = s.uom === "BAG";
  const max = toNumber(s.quantity);
  const n = toNumber(bags);
  const bagsOk = !bagged || !editable || (Number.isInteger(n) && n > 0 && n <= max);
  const short = bagged && editable && bagsOk && n < max ? max - n : 0;
  // With the weighbridge, the exit bridge weighs the load against the whole slip: short past the tolerance, sales holds the truck.
  const held = weighbridge && short > 0 && Math.round((short * 100_000) / max) / 1000 > tolerance;
  const unchanged = loaded && (!bagged || toNumber(s.bagsLoaded ?? s.quantity) === n);
  const tare = toNumber(ticket?.first_kg ?? s.tareKg);
  const logged = s.grossKg ?? ticket?.gross_kg ?? null;
  const load = bagsOk ? loadKg(s, bagged && editable ? n : undefined) : 0;
  const gross = logged ? toNumber(logged) : tare && load > 0 ? tare + load : null;
  const net = logged && s.netKg ? toNumber(s.netKg) : gross !== null && tare ? gross - tare : null;
  const perBag = bagged && max ? (toNumber(s.tonnes) * 1000) / max : 0;
  const loadNote = bagged ? `${(editable ? n : toNumber(s.bagsLoaded ?? s.quantity)).toLocaleString("en-GH")} bags × ${perBag.toLocaleString("en-GH")} kg` : `${qty(s.quantity, s.uom)} bulk`;
  const busy = save.isPending || undo.isPending;
  const steps = stepsFor(weighbridge);
  const at = weighbridge ? [s.weighedInAt ?? ticket?.first_at, s.loadedAt, s.dispatchedAt] : [truck.pass?.entered_at, s.loadedAt, truck.pass?.exited_at ?? s.dispatchedAt];
  const set = (v: number) => setBags(String(Math.max(1, Math.min(max, v))));

  return (
    <Dialog open onOpenChange={(o) => !o && !busy && onClose()} className="bay-sheet max-w-xl"
      title={<span className="flex flex-wrap items-center gap-2.5"><Plate reg={s.vehicleReg} /><BayBadge truck={truck} /></span>}
      description={`${s.customerName}${lane ? ` · ${lane}` : ""}`}
      footer={<>
        <MessageMenu options={slipChats(s.id, me.roles, "LOADING_BAY")} className="mr-auto" />
        {canLoad && loaded ? <Button variant="ghost" onClick={() => undo.mutate(s.id, { onSuccess: onClose })} disabled={busy}><Undo2 />Undo loading</Button> : null}
        <Button variant="ghost" onClick={onClose} disabled={busy} className="max-sm:hidden">Close</Button>
        {ready ? (
          <Button variant="primary" loading={save.isPending} disabled={!bagsOk} onClick={() => save.mutate({ id: s.id, bags: bagged ? bags : null, again: false })}><Check />Mark as loaded</Button>
        ) : canLoad && loaded && bagged ? (
          <Button variant="primary" loading={save.isPending} disabled={!bagsOk || unchanged} onClick={() => save.mutate({ id: s.id, bags, again: true })}><Check />Save count</Button>
        ) : null}
      </>}>
      <div className="grid gap-5">
        <Steps step={stepOf(truck)} labels={steps} live={stage === "bay"} at={at} />

        <div className="grid gap-3 rounded-xl border border-border bg-surface-2/60 p-3.5">
          <p className="text-[14.5px] text-fg"><span className="font-semibold tabular">{qty(s.quantity, s.uom)}</span> <span className="text-muted">{s.product}</span></p>
          <dl className="grid grid-cols-2 gap-x-4 gap-y-2 text-[12.5px] sm:grid-cols-4">
            <Fact label="Slip" mono>{s.slipNo}</Fact>
            <Fact label="Order" mono>{s.orderNo}</Fact>
            <Fact label={weighbridge || ticket ? "Weighing" : "Gate pass"} mono>{ticket?.ticket_no ?? truck.pass?.pass_no ?? "—"}</Fact>
            <Fact label="Driver">{s.driverName ?? "—"}{s.driverPhone ? <a href={`tel:${s.driverPhone}`} className="block text-[11.5px] text-accent-ink hover:underline">{s.driverPhone}</a> : null}</Fact>
          </dl>
        </div>

        {stage === "bay" && !ready && truck.blocked ? (
          <p className="flex items-start gap-2 rounded-xl bg-warn-soft px-3 py-2.5 text-[12.5px] text-warn"><TriangleAlert className="mt-0.5 size-4 shrink-0" />{truck.blocked}</p>
        ) : null}

        {editable && bagged ? (
          <div className="grid gap-2">
            <p className="text-[12.5px] font-medium text-fg" id="bay-bags-label">Bags put on the truck</p>
            <div className="flex flex-wrap items-center gap-2">
              <div className="bay-stepper">
                <button type="button" onClick={() => set(n - 1)} disabled={n <= 1 || busy} aria-label="One bag fewer"><Minus /></button>
                <Input inputMode="numeric" value={bags} onChange={(e) => setBags(e.target.value.replace(/[^0-9]/g, ""))} aria-labelledby="bay-bags-label"
                  className="h-11 w-24 rounded-none border-x-0 text-center text-[18px] font-semibold tabular" autoFocus={!loaded} />
                <button type="button" onClick={() => set(n + 1)} disabled={n >= max || busy} aria-label="One bag more"><Plus /></button>
              </div>
              <Button variant={n === max ? "secondary" : "ghost"} size="sm" onClick={() => setBags(String(max))} aria-pressed={n === max}>
                Full load · {max.toLocaleString("en-GH")}
              </Button>
            </div>
            {!bagsOk ? (
              <p className="text-[12px] text-bad" role="alert">Whole bags, 1 to {max.toLocaleString("en-GH")}.</p>
            ) : held ? (
              <p className="flex items-start gap-1.5 text-[12px] text-warn" data-testid="short-load-hold"><TriangleAlert className="mt-[2px] size-3.5 shrink-0" aria-hidden />
                {short.toLocaleString("en-GH")} short of the slip, over the {tolerance}% limit: sales will hold this truck at the exit bridge.</p>
            ) : short ? (
              <p className="text-[12px] font-medium text-warn" data-testid="short-load">{short.toLocaleString("en-GH")} short: billed for {n.toLocaleString("en-GH")}.</p>
            ) : <p className="text-[12px] text-muted">Full load.</p>}
          </div>
        ) : null}

        {weighbridge || tare ? (
          <div className="grid gap-3 sm:grid-cols-3">
            <WeightTile label="Empty" value={tare ? kg(tare) : "—"} note="Entry bridge" />
            <WeightTile label="Gross" value={gross !== null ? kg(gross) : "—"} note={logged ? "Exit bridge" : "Empty + load"} locked={!logged} pending={gross === null} />
            <WeightTile label="Net" value={net !== null && net > 0 ? kg(net) : "—"} strong pending={net === null} note={logged ? "Gross less empty" : loadNote} />
          </div>
        ) : null}

        {s.status === "HELD" && s.holdReason ? <p className="rounded-xl bg-bad-soft px-3 py-2.5 text-[12.5px] text-bad">{s.holdReason}</p> : null}
        {loaded ? (
          <p className="flex items-start gap-2 rounded-xl border border-violet/30 bg-violet-soft px-3 py-2.5 text-[12.5px] text-violet">
            <PackageCheck className="mt-0.5 size-4 shrink-0" />
            <span>{s.loadedBy ? `Loaded by ${s.loadedBy}${s.loadedAt ? ` at ${time(s.loadedAt)}` : ""}. ` : ""}
              {weighbridge ? `Next: the exit bridge weighs it out${gross !== null && !logged ? ` at ${kg(gross)}` : ""}.`
                : `Next: the gate lets it out and bills ${qty(s.bagsLoaded ?? s.quantity, s.uom)}.`}</span>
          </p>
        ) : null}
      </div>
    </Dialog>
  );
}

/**
 * Scan a slip's QR code with the camera, where the browser can read codes; a hand scanner types into the search instead.
 * Finding the slip opens its truck.
 */
function ScanDialog({ open, onClose, onCode }: { open: boolean; onClose: () => void; onCode: (code: string) => void }) {
  const video = React.useRef<HTMLVideoElement>(null);
  const [problem, setProblem] = React.useState<string | null>(null);
  const done = React.useRef(onCode);
  React.useEffect(() => { done.current = onCode; });
  React.useEffect(() => {
    if (!open) return;
    setProblem(null);
    type Detector = { detect: (v: HTMLVideoElement) => Promise<{ rawValue: string }[]> };
    const Ctor = (window as unknown as { BarcodeDetector?: new (o: { formats: string[] }) => Detector }).BarcodeDetector;
    if (!Ctor || !navigator.mediaDevices?.getUserMedia) {
      setProblem("This browser can't read codes with the camera. Use the hand scanner, or type the slip number.");
      return;
    }
    let stream: MediaStream | null = null;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let stopped = false;
    const detector = new Ctor({ formats: ["qr_code"] });
    const look = async () => {
      if (stopped || !video.current) return;
      try {
        const codes = await detector.detect(video.current);
        if (codes[0]?.rawValue) { done.current(codes[0].rawValue); return; }
      } catch { /* not ready yet */ }
      timer = setTimeout(look, 250);
    };
    navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } }).then((s) => {
      if (stopped) { s.getTracks().forEach((t) => t.stop()); return; }
      stream = s;
      if (video.current) { video.current.srcObject = s; void video.current.play().catch(() => undefined); }
      void look();
    }).catch(() => setProblem("The camera isn't available. Allow it for this site, or use the hand scanner."));
    return () => { stopped = true; clearTimeout(timer); stream?.getTracks().forEach((t) => t.stop()); };
  }, [open]);
  if (!open) return null;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Scan a loading slip" description="Hold the slip's QR code in front of the camera." className="bay-sheet">
      {problem ? (
        <p className="flex items-start gap-2 rounded-xl bg-warn-soft px-3 py-2.5 text-[12.5px] text-warn"><Lock className="mt-0.5 size-4 shrink-0" />{problem}</p>
      ) : (
        <div className="bay-scan"><video ref={video} muted playsInline aria-label="Camera" /><span aria-hidden /></div>
      )}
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

function WeightTile({ label, value, note, strong, pending, locked }: { label: string; value: string; note: string; strong?: boolean; pending?: boolean; locked?: boolean }) {
  return (
    <div className={cn("grid content-start gap-1 rounded-xl border p-3", strong && !pending ? "border-accent/30 bg-accent-soft/60" : "border-border bg-surface", pending && "border-dashed")}>
      <p className="flex items-center justify-between gap-2 text-[12px] font-medium text-muted">{label}{locked && !pending ? <Lock className="size-3.5 text-faint" aria-label="Worked out, not typed" /> : null}</p>
      <p className={cn("text-[18px] font-semibold leading-tight tabular", pending ? "text-faint" : "text-ink")}>{value}</p>
      <p className="truncate text-[11px] text-faint">{note}</p>
    </div>
  );
}
