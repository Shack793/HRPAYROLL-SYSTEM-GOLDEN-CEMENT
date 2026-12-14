"use client";

import { Button, cn, dateTime, relative, Sheet, time, toast, toNumber } from "@pms/ui";
import {
  Check, ChevronLeft, ChevronRight, Copy, DoorOpen, ExternalLink, Factory, FileText, LogOut, type LucideIcon, Package, Phone, Scale, ShieldAlert, Timer, Truck, UserRound,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { OpsBadge } from "@/components/operations/bits";
import { copy, Gauge, Kbd, TicketSheet, useArrived, useCountUp } from "@/components/operations/ticket-sheet";
import { TruckArt } from "@/components/portal/widgets";
import { canAccessPage } from "@/lib/access";
import { url, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import { MessageMenu } from "@/components/chat/drawer";
import { slipChats } from "@/lib/chat";
import { BRIDGE, bridgeFor, GATE_PURPOSE, type GatePass, type GateSlipCheck, kg, type LoadingSlip, OPS, qty, tonnesOf } from "@/lib/operations";

/** Past this long on site a vehicle is a long stay. */
export const LONG_STAY = 180;

/** "1 h 05 min" on site. */
export function onSiteFor(minutes: number): string {
  if (minutes < 1) return "Just in";
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return h ? `${h} h ${String(m).padStart(2, "0")} min` : `${m} min`;
}

/** Whether the vehicle may leave now, and if not, why not. */
export function exitState(p: GatePass): { ready: boolean; why: string } {
  if (p.status === "LEFT") return { ready: false, why: "Left" };
  return { ready: p.mayExit === true, why: p.exitReason ?? "Waiting for live gate clearance" };
}

const heldAt = (p: GatePass) => p.slipStatus === "HELD" || p.ticketStatus === "SALES_HOLD" || p.ticketStatus === "UNMATCHED";
/** Exit refusals nobody at the gate can wait out: someone has to put the record right first. */
const STOPPED: Record<string, string> = {
  WRONG_LOADING_SLIP: "Weighbridge to resolve", TICKET_NOT_CLEARED: "Weighbridge to resolve", TICKET_REJECTED: "Weighbridge to resolve",
  LOAD_NOT_CLEARED: "Weighbridge to resolve", SLIP_MISSING: "Sales to resolve",
};

/* ------------------------------------------------------------------ the sheet */

/**
 * One vehicle at the gate: where it is on its visit and what comes next, its time on site, its weights against the slip,
 * its papers, and what happened so far. Refreshes with the board; ← → step through the list it was opened from.
 */
export function GateSheet({ pass: p, siblings, record, onClose, onNavigate, onExit }: {
  pass: GatePass | null; siblings: GatePass[]; record: boolean; onClose: () => void; onNavigate: (p: GatePass) => void; onExit: (p: GatePass) => void;
}) {
  const can = useCan();
  const me = useMe();
  const [ticketOpen, setTicketOpen] = React.useState(false);
  const lookup = useApi<GateSlipCheck>(p?.slipNo ? `${OPS}/gate/check` : null, { ref: p?.slipNo ?? "" }, { refetchInterval: p?.status === "ON_SITE" ? 10_000 : undefined });
  const slip = p && lookup.data?.slip.id === p.slipId ? lookup.data.slip : undefined;
  const minutes = useMinutesOnSite(p);

  const at = p ? siblings.findIndex((x) => x.id === p.id) : -1;
  const prev = at > 0 ? siblings[at - 1] : null;
  const next = at >= 0 && at < siblings.length - 1 ? siblings[at + 1] : null;
  const exit = p ? exitState(p) : null;
  const mayLetOut = !!p && record && !!exit?.ready;
  const step = p ? nextFor(p, slip) : null;
  const flash = useMovedOn(p, step);

  // ← → move through the list, L lets out, C copies the pass number; never while typing or with the ticket open.
  React.useEffect(() => {
    if (!p || ticketOpen) return;
    const key = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement | null;
      if (e.metaKey || e.ctrlKey || e.altKey || (el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName)))) return;
      if (e.key === "ArrowLeft" && prev) { e.preventDefault(); onNavigate(prev); }
      else if (e.key === "ArrowRight" && next) { e.preventDefault(); onNavigate(next); }
      else if (e.key.toLowerCase() === "c") { e.preventDefault(); copy(p.passNo, "Pass number"); }
      else if (e.key.toLowerCase() === "l" && mayLetOut) { e.preventDefault(); onExit(p); }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [p, ticketOpen, prev, next, mayLetOut, onNavigate, onExit]);

  const ticketReader = can("WEIGHBRIDGE_RECORD") || can("RAW_MATERIALS_MANAGE") || can("OPERATIONS_OVERSIGHT");
  const orderHref = slip && canAccessPage(me, "/sales/orders") ? `/sales/orders/${slip.orderId}` : null;
  const live = p?.status === "ON_SITE";

  return (
    <Sheet open={!!p} onOpenChange={(o) => !o && onClose()} width="max-w-2xl"
      title={p ? <Plate reg={p.vehicleReg} /> : "Gate pass"}
      subtitle={p ? <span className="flex flex-wrap items-center gap-x-1.5"><span className="font-mono">{p.passNo}</span><span aria-hidden className="text-faint">·</span>{GATE_PURPOSE[p.purpose]}</span> : undefined}
      actions={p ? (
        <div className="flex items-center gap-2">
          {p.slipId ? <MessageMenu options={slipChats(p.slipId, me.roles, "GATE")} /> : null}
          {live ? <span className={cn("hidden items-center gap-1.5 text-[11px] font-medium sm:inline-flex", lookup.isFetching ? "text-accent" : "text-faint")} title="Refreshes every few seconds">
            <span className="tk-live" style={{ color: "var(--accent)" }} />Live</span> : null}
          <span className={cn("rounded-full", flash && "tk-flash")}><OpsBadge status={p.status} /></span>
          {siblings.length > 1 && at >= 0 ? (
            <span className="ml-1 flex items-center rounded-lg border border-border">
              <button type="button" disabled={!prev} onClick={() => prev && onNavigate(prev)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Previous vehicle"><ChevronLeft className="size-4" /></button>
              <span className="hidden px-1 text-[11px] tabular text-faint sm:inline">{at + 1}/{siblings.length}</span>
              <button type="button" disabled={!next} onClick={() => next && onNavigate(next)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Next vehicle"><ChevronRight className="size-4" /></button>
            </span>
          ) : null}
        </div>
      ) : null}>
      {p && step && exit ? (
        <div key={p.id} className="grid grid-cols-1 gap-4">
          <Hero p={p} slip={slip} minutes={minutes} />
          <NextStep step={step} flash={flash} action={mayLetOut ? <Button variant="primary" className="max-sm:hidden" onClick={() => onExit(p)}><LogOut />Let out<Kbd>L</Kbd></Button> : null} />

          <div style={{ "--i": 2 } as React.CSSProperties} className="tk-rise flex flex-wrap gap-2">
            {p.slipId && can("SALES_VIEW") ? <a className="gt-action" href={url(`/api/v1/sales/slips/${p.slipId}/pdf`)} target="_blank" rel="noopener"><FileText />Loading slip</a> : null}
            {p.ticketId && ticketReader ? <button type="button" className="gt-action" onClick={() => setTicketOpen(true)}><Scale />Weighing</button> : null}
            {orderHref ? <Link className="gt-action" href={orderHref}><ExternalLink />Order</Link> : null}
            {slip?.driverPhone ? <a className="gt-action" href={`tel:${slip.driverPhone.replace(/\s/g, "")}`}><Phone />Call driver</a> : null}
            <button type="button" className="gt-action" onClick={() => copy(p.passNo, "Pass number")}><Copy />Pass number<Kbd>C</Kbd></button>
          </div>

          {p.purpose !== "OTHER" ? <Weights p={p} onTicket={p.ticketId && ticketReader ? () => setTicketOpen(true) : undefined} /> : null}
          <Details p={p} slip={slip} orderHref={orderHref} />
          {p.note ? <p style={{ "--i": 5 } as React.CSSProperties} className="tk-rise rounded-xl bg-surface-2 px-4 py-3 text-[13px] text-muted">{p.note}</p> : null}
          <Happened p={p} slip={slip} />

          {mayLetOut ? (
            <div className="sticky -bottom-5 z-10 -mx-6 border-t border-border bg-surface/95 px-6 py-3 backdrop-blur sm:hidden">
              <Button variant="primary" className="w-full" onClick={() => onExit(p)}><LogOut />Let out</Button>
            </div>
          ) : null}
          {p.ticketId && ticketReader ? <TicketSheet id={ticketOpen ? p.ticketId : null} onClose={() => setTicketOpen(false)} /> : null}
        </div>
      ) : null}
    </Sheet>
  );
}

/** The registration as it reads on the truck. */
export function Plate({ reg }: { reg: string }) {
  return (
    <span className="gt-plate">
      <span className="gt-plate-flag" aria-hidden><i />GH</span>
      <span className="gt-plate-reg font-mono">{reg}</span>
    </span>
  );
}

/* ------------------------------------------------------------------ live helpers */

/** Minutes on site, kept current between refreshes; a vehicle that left keeps its whole stay. */
function useMinutesOnSite(p: GatePass | null) {
  const [now, setNow] = React.useState(() => Date.now());
  const onSite = p?.status === "ON_SITE";
  React.useEffect(() => {
    if (!onSite) return;
    const t = setInterval(() => setNow(Date.now()), 15_000);
    return () => clearInterval(t);
  }, [onSite]);
  if (!p) return 0;
  const end = p.status === "LEFT" && p.exitedAt ? Date.parse(p.exitedAt) : now;
  const counted = Math.floor((end - Date.parse(p.enteredAt)) / 60_000);
  return Number.isFinite(counted) && counted >= 0 ? counted : p.minutesOnSite;
}

/** True for a moment when the open vehicle moves on (weighed, loaded, cleared, left), with a short toast. */
function useMovedOn(p: GatePass | null, step: Step | null) {
  const [flash, setFlash] = React.useState(false);
  const last = React.useRef("");
  const sig = p ? [p.id, p.status, p.slipStatus, p.ticketStatus, p.tareKg, p.grossKg, p.mayExit].join("|") : "";
  React.useEffect(() => {
    const before = last.current;
    last.current = sig;
    if (!before || !sig || before === sig || before.split("|")[0] !== sig.split("|")[0]) return;
    setFlash(true);
    if (p && step) toast.message(`${p.vehicleReg} · ${step.title}`);
    const t = setTimeout(() => setFlash(false), 1400);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sig]);
  return flash;
}

/* ------------------------------------------------------------------ where it is */

type Stop = { label: string; at: string | null; done: boolean; sub?: string | null };

/** The visit's stops in order. A stop is done once a later one is. */
function stopsFor(p: GatePass, s?: LoadingSlip): Stop[] {
  const left = p.status === "LEFT";
  const list: Stop[] = p.purpose === "CEMENT_DISPATCH" ? (() => {
    const st = p.slipStatus ?? s?.status ?? "";
    const loaded = !!s?.loadedAt || ["LOADED", "DISPATCHED"].includes(st) || !!p.grossKg;
    return [
      { label: "Admitted", at: p.enteredAt, done: true },
      { label: "Weighed in", at: p.tareAt ?? s?.weighedInAt ?? null, done: !!p.tareKg || st === "WEIGHED_IN", sub: p.tareKg ? kg(p.tareKg) : null },
      { label: "Loaded", at: s?.loadedAt ?? null, done: loaded, sub: p.loadingPoint ? `Point ${p.loadingPoint}` : null },
      { label: "Weighed out", at: p.grossAt ?? null, done: st === "DISPATCHED", sub: p.grossKg ? kg(p.grossKg) : null },
      { label: "Left", at: p.exitedAt, done: left },
    ];
  })() : p.purpose === "SUPPLIER_DELIVERY" ? [
    { label: "Admitted", at: p.enteredAt, done: true },
    { label: "Weighed loaded", at: p.grossAt ?? null, done: !!p.grossKg, sub: p.grossKg ? kg(p.grossKg) : null },
    { label: "Weighed empty", at: p.tareAt ?? null, done: !!p.tareKg, sub: p.tareKg ? kg(p.tareKg) : null },
    { label: "Left", at: p.exitedAt, done: left },
  ] : [
    { label: "Admitted", at: p.enteredAt, done: true },
    { label: "Left", at: p.exitedAt, done: left },
  ];
  for (let i = list.length - 2; i >= 0; i--) if (list[i + 1].done) list[i] = { ...list[i], done: true };
  return list;
}

function Hero({ p, slip, minutes }: { p: GatePass; slip?: LoadingSlip; minutes: number }) {
  const driver = slip?.driverName ?? p.driverName;
  const load = slip ? `${qty(slip.bagsLoaded ?? slip.quantity, slip.uom)} · ${slip.product}` : null;
  return (
    <section style={{ "--i": 0 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="The vehicle">
      <div className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <p className="text-[10.5px] font-semibold uppercase tracking-[.14em] text-faint">{GATE_PURPOSE[p.purpose]}</p>
          <h2 className="mt-1.5 truncate text-[21px] font-semibold tracking-tight text-ink">{p.party ?? p.vehicleReg}</h2>
          <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12.5px] text-muted">
            <span className="inline-flex items-center gap-1.5"><UserRound className="size-3.5 text-faint" />{driver ?? "Driver not recorded"}</span>
            {slip?.driverPhone ? <a href={`tel:${slip.driverPhone.replace(/\s/g, "")}`} className="inline-flex items-center gap-1 text-accent-ink hover:underline"><Phone className="size-3" />{slip.driverPhone}</a> : null}
          </div>
          {load || p.loadingPoint ? (
            <div className="mt-3 flex flex-wrap gap-1.5">
              {load ? <span className="gt-chip"><Package className="size-3 shrink-0" /><span className="truncate">{load}</span></span> : null}
              {p.loadingPoint ? <span className="gt-chip"><Factory className="size-3 shrink-0" />Point {p.loadingPoint}</span> : null}
            </div>
          ) : null}
        </div>
        <StayRing minutes={minutes} left={p.status === "LEFT"} />
      </div>
      <Road p={p} stops={stopsFor(p, slip)} bulk={slip?.uom === "TONNE"} />
    </section>
  );
}

/** Time on site against the long-stay mark: gold, amber near it, amber and full past it. */
function StayRing({ minutes, left }: { minutes: number; left: boolean }) {
  const pct = Math.min(1, minutes / LONG_STAY);
  const arrived = useArrived("ring");
  const long = minutes >= LONG_STAY;
  const stroke = long || minutes >= LONG_STAY * 0.8 ? "var(--warn)" : "var(--accent)";
  const c = 2 * Math.PI * 34;
  const h = Math.floor(minutes / 60);
  return (
    <div className="gt-ring" role="img" aria-label={`${onSiteFor(minutes)} on site${long ? ", a long stay" : ""}`}>
      <svg viewBox="0 0 80 80" aria-hidden>
        <circle cx="40" cy="40" r="34" fill="none" strokeWidth="6" className="gt-ring-track" />
        <circle cx="40" cy="40" r="34" fill="none" strokeWidth="6" strokeLinecap="round" className="gt-ring-fill"
          stroke={stroke} strokeDasharray={c} strokeDashoffset={arrived ? c * (1 - Math.max(pct, 0.02)) : c} opacity={left ? 0.55 : 1} />
      </svg>
      <span className="gt-ring-text">
        <strong>{minutes < 1 ? "0" : h ? `${h}:${String(minutes % 60).padStart(2, "0")}` : minutes}</strong>
        <small className={cn(long && !left && "font-semibold text-warn")}>{long && !left ? "long stay" : h ? "h on site" : "min on site"}</small>
      </span>
    </div>
  );
}

/** "12m", "1h 05m": the time between two stops, short enough to sit under a stop. */
function gap(minutes: number): string {
  const h = Math.floor(minutes / 60);
  return h ? `${h}h ${String(minutes % 60).padStart(2, "0")}m` : `${minutes}m`;
}

/** The visit as a road: the truck drives towards its next stop; each stop reached shows when, and how long since the last. */
function Road({ p, stops, bulk }: { p: GatePass; stops: Stop[]; bulk: boolean }) {
  const arrived = useArrived(p.id);
  const now = stops.findIndex((s) => !s.done);
  const held = heldAt(p) && p.status === "ON_SITE";
  const last = stops.length - 1;
  const pos = now < 0 ? 1 : Math.max(0, (now - 0.5) / last);
  return (
    <div className="gt-road" aria-label="Where the vehicle is">
      <div className="gt-road-track" aria-hidden />
      <div className="gt-road-fill" aria-hidden style={{ width: arrived ? `${pos * 100}%` : 0 }} />
      <div className={cn("gt-road-truck", p.status === "ON_SITE" && !held && "is-live", held && "is-held")} aria-hidden style={{ left: arrived ? `${pos * 100}%` : 0 }}>
        <TruckArt bulk={bulk} />
      </div>
      <ol>
        {stops.map((s, i) => {
          const state = s.done ? "done" : i === now ? (held ? "held" : "now") : "next";
          const before = i > 0 ? stops[i - 1].at : null;
          const took = s.done && s.at && before ? Math.round((Date.parse(s.at) - Date.parse(before)) / 60_000) : null;
          return (
            <li key={s.label} aria-current={state === "now" || state === "held" ? "step" : undefined}>
              <span className="gt-stop" data-state={state}>{s.done ? <Check /> : i + 1}</span>
              <span className={cn("gt-stop-label", state === "held" ? "text-bad" : state === "next" ? "text-faint" : "text-ink")}>{state === "held" ? "Held" : s.label}</span>
              {s.done && s.at ? <span className="gt-stop-time">{time(s.at)}{took !== null && took >= 1 ? <em> +{gap(took)}</em> : null}</span> : null}
              {s.sub ? <span className="gt-stop-time">{s.sub}</span> : null}
            </li>
          );
        })}
      </ol>
    </div>
  );
}

/* ------------------------------------------------------------------ what comes next */

export type Step = { tone: "info" | "good" | "bad" | "neutral"; icon: LucideIcon; eyebrow: string; title: string; sub?: string | null };

function nextFor(p: GatePass, s?: LoadingSlip): Step {
  const ex = exitState(p);
  if (p.status === "LEFT") return {
    tone: "neutral", icon: DoorOpen, eyebrow: "Done", title: `Left at ${p.exitedAt ? time(p.exitedAt) : "—"}`,
    sub: [p.exitRef ? `With ${p.exitRef}` : "No document", p.exitedName ? `by ${p.exitedName}` : null].filter(Boolean).join(" · "),
  };
  if (ex.ready) return { tone: "good", icon: DoorOpen, eyebrow: "Now", title: "Ready to leave", sub: ex.why };
  if (heldAt(p)) return {
    tone: "bad", icon: ShieldAlert, eyebrow: "Held",
    title: p.slipStatus === "HELD" || p.ticketStatus === "SALES_HOLD" ? "Sales manager to resolve" : "Weighbridge to resolve", sub: s?.holdReason ?? ex.why,
  };
  if (p.exitCode && STOPPED[p.exitCode]) return { tone: "bad", icon: ShieldAlert, eyebrow: "Stopped", title: STOPPED[p.exitCode], sub: ex.why };
  if (p.exitCode === "DOCUMENT_NOT_READY") return { tone: "info", icon: FileText, eyebrow: "Next", title: "Waybill to print", sub: ex.why };
  if (p.purpose === "CEMENT_DISPATCH") {
    const st = p.slipStatus ?? s?.status;
    if (!p.tareKg && (!st || st === "ISSUED")) return { tone: "info", icon: Scale, eyebrow: "Next stop", title: BRIDGE[bridgeFor("DISPATCH", "tare")], sub: "Weigh empty" };
    if (st === "WEIGHED_IN") return { tone: "info", icon: Factory, eyebrow: "Next stop", title: p.loadingPoint ? `Loading point ${p.loadingPoint}` : "Loading bay", sub: "Loading" };
    if (st === "LOADED") return { tone: "info", icon: Scale, eyebrow: "Next stop", title: BRIDGE[bridgeFor("DISPATCH", "gross")], sub: "Weigh loaded" };
    return { tone: "info", icon: DoorOpen, eyebrow: "Next stop", title: "Exit gate", sub: ex.why };
  }
  if (p.purpose === "SUPPLIER_DELIVERY") {
    if (!p.grossKg) return { tone: "info", icon: Scale, eyebrow: "Next stop", title: BRIDGE[bridgeFor("RECEIPT", "gross")], sub: "Weigh loaded" };
    if (!p.tareKg) return { tone: "info", icon: Factory, eyebrow: "Next stop", title: "Offload", sub: `Then weigh empty at the ${BRIDGE[bridgeFor("RECEIPT", "tare")].toLowerCase()}` };
    return { tone: "info", icon: DoorOpen, eyebrow: "Next stop", title: "Exit gate", sub: ex.why };
  }
  return { tone: "info", icon: Timer, eyebrow: "On site", title: "Exit gate", sub: ex.why };
}

export function NextStep({ step, flash, action }: { step: Step; flash: boolean; action: React.ReactNode }) {
  const Icon = step.icon;
  return (
    <section style={{ "--i": 1 } as React.CSSProperties} className={cn("tk-rise gt-next", `gt-next-${step.tone}`, flash && "tk-flash")} aria-live="polite" aria-label="What comes next">
      <span className="gt-next-icon"><Icon /></span>
      <div className="min-w-0 flex-1">
        <p className="gt-next-eyebrow">{step.tone === "info" ? <span className="tk-live" /> : null}{step.eyebrow}</p>
        <p className="gt-next-title">{step.title}</p>
        {step.sub ? <p className="gt-next-sub">{step.sub}</p> : null}
      </div>
      {action}
    </section>
  );
}

/* ------------------------------------------------------------------ the weights */

/** This visit at the two bridges: the net counted up against the slip, the bar of empty and cement, and each weighing. */
function Weights({ p, onTicket }: { p: GatePass; onTicket?: () => void }) {
  const op = p.purpose === "CEMENT_DISPATCH" ? "DISPATCH" as const : "RECEIPT" as const;
  const order: ("tare" | "gross")[] = op === "DISPATCH" ? ["tare", "gross"] : ["gross", "tare"];
  const gross = p.grossKg ? toNumber(p.grossKg) : null;
  const tare = p.tareKg ? toNumber(p.tareKg) : null;
  const net = p.netKg ? toNumber(p.netKg) : null;
  const expected = op === "DISPATCH" && p.expectedKg ? toNumber(p.expectedKg) : null;
  const shownNet = useCountUp(net);
  const arrived = useArrived(`${p.id}:${gross}:${tare}`);
  const full = gross ?? (tare !== null ? tare + (expected ?? tare) : 1);
  const tarePct = tare !== null ? (tare / full) * 100 : 0;
  const netPct = net !== null ? (net / full) * 100 : 0;
  const waiting = net === null;
  return (
    <section style={{ "--i": 3 } as React.CSSProperties} className="tk-rise tk-card grid gap-4 p-4 sm:p-5" aria-label="Weighbridge">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="flex items-center gap-2 text-[13px] font-semibold text-ink"><Scale className="size-4 text-accent" />Weighbridge</p>
        {p.ticketNo ? onTicket
          ? <button type="button" onClick={onTicket} className="inline-flex items-center gap-1 font-mono text-[11.5px] text-accent-ink hover:underline">{p.ticketNo}<ChevronRight className="size-3" /></button>
          : <span className="font-mono text-[11.5px] text-faint">{p.ticketNo}</span> : null}
      </div>
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12px] font-medium text-muted">Net, {op === "DISPATCH" ? "cement" : "material"}</p>
          <p className="text-[32px] font-semibold leading-none tracking-tight tabular text-ink">
            {shownNet !== null ? <>{Math.round(shownNet).toLocaleString("en-GH")}<span className="ml-1.5 text-[14px] font-medium text-muted">kg</span></> : <span className="text-faint">—</span>}
          </p>
          <p className="mt-1.5 text-[12px] text-faint">
            {net !== null ? tonnesOf(net / 1000) : gross || tare ? "Waiting for the second weight" : "Not weighed yet"}
            {expected ? ` · slip ${tonnesOf(expected / 1000)}` : ""}
          </p>
        </div>
        {expected && net !== null ? <Gauge net={net} expected={expected} against="the slip" /> : null}
      </div>
      <div className="tk-bar" role="img" aria-label={`Empty ${kg(tare)}, net ${kg(net)}, loaded ${kg(gross)}`}>
        {tare !== null ? <span className="tk-seg tk-seg-tare" style={{ width: arrived ? `${tarePct}%` : 0 }} /> : null}
        {waiting
          ? <span className="tk-seg tk-seg-wait" style={{ width: arrived ? `${100 - tarePct}%` : 0, transitionDelay: "150ms" }} />
          : <span className="tk-seg tk-seg-net" style={{ width: arrived ? `${netPct}%` : 0, transitionDelay: "150ms" }} />}
      </div>
      <ol className="grid gap-1.5 sm:grid-cols-2" aria-label="Weighings">
        {order.map((w) => {
          const value = w === "gross" ? p.grossKg : p.tareKg;
          const when = w === "gross" ? p.grossAt : p.tareAt;
          const said = w === "gross" ? p.grossBridge : p.tareBridge;
          const bridge = said ? BRIDGE[said] : BRIDGE[bridgeFor(op, w)];
          return (
            <li key={w} className={cn("flex items-center gap-3 rounded-xl px-3 py-2.5", value ? "bg-surface-2" : "border border-dashed border-border")}>
              <span className={cn("grid size-7 shrink-0 place-items-center rounded-full [&_svg]:size-3.5", value ? "bg-accent-soft text-accent-ink" : "bg-surface-3 text-faint")}>{value ? <Check /> : <Scale />}</span>
              <span className="min-w-0 flex-1">
                <span className="block text-[11.5px] text-muted">{bridge} · {w === "gross" ? "loaded" : "empty"}</span>
                <span className="block text-[14px] font-semibold tabular text-ink">{value ? kg(value) : <span className="text-[12.5px] font-normal text-faint">Waiting</span>}</span>
              </span>
              {when ? <span className="font-mono text-[11px] text-faint">{time(when)}</span> : null}
            </li>
          );
        })}
      </ol>
      {p.tareNote ? <p className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-[12.5px] text-warn"><ShieldAlert className="mt-0.5 size-4 shrink-0" />{p.tareNote}</p> : null}
    </section>
  );
}

/* ------------------------------------------------------------------ the papers */

export function Ref({ value, what, href }: { value: string; what: string; href?: string | null }) {
  return (
    <span className="tk-copyable inline-flex items-center gap-1">
      {href ? <Link href={href} className="font-mono text-accent-ink hover:underline">{value}</Link> : <span className="font-mono">{value}</span>}
      <button type="button" onClick={() => copy(value, what)} className="tk-copy grid size-6 place-items-center rounded text-faint hover:bg-surface-3 hover:text-ink" aria-label={`Copy ${what.toLowerCase()}`}><Copy className="size-3" /></button>
    </span>
  );
}

function Details({ p, slip, orderHref }: { p: GatePass; slip?: LoadingSlip; orderHref: string | null }) {
  const rows: [string, React.ReactNode][] = [
    ...(p.purpose === "CEMENT_DISPATCH" ? [
      ["Loading slip", p.slipNo ? <Ref key="s" value={p.slipNo} what="Slip number" /> : null],
      ["Order", p.orderNo ? <Ref key="o" value={p.orderNo} what="Order number" href={orderHref} /> : null],
      ["Invoice", slip?.invoiceNo ? <Ref key="i" value={slip.invoiceNo} what="Invoice number" /> : null],
    ] as [string, React.ReactNode][] : [["Here for", p.party ?? GATE_PURPOSE[p.purpose]]] as [string, React.ReactNode][]),
    ["Weighing", p.ticketNo ? <Ref key="t" value={p.ticketNo} what="Weighing number" /> : null],
    ["Admitted", <span key="a">{time(p.enteredAt)}<span className="font-normal text-muted"> · {p.enteredName}</span></span>],
    ["Left", p.exitedAt ? <span key="l">{time(p.exitedAt)}{p.exitedName ? <span className="font-normal text-muted"> · {p.exitedName}</span> : null}</span> : null],
    ["Exit document", p.exitRef && p.exitRef !== slip?.invoiceNo ? <Ref key="x" value={p.exitRef} what="Document number" /> : null],
  ];
  const shown = rows.filter(([, v]) => v !== null && v !== undefined && v !== "");
  return (
    <section style={{ "--i": 4 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="Papers">
      <dl className="grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-3">
        {shown.map(([k, v]) => (
          <div key={k} className="min-w-0">
            <dt className="text-[11.5px] text-muted">{k}</dt>
            <dd className="mt-0.5 break-words text-[13.5px] font-medium text-ink">{v}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

/* ------------------------------------------------------------------ what happened */

function Happened({ p, slip }: { p: GatePass; slip?: LoadingSlip }) {
  const op = p.purpose === "CEMENT_DISPATCH" ? "DISPATCH" as const : "RECEIPT" as const;
  const bridge = (w: "tare" | "gross") => BRIDGE[(w === "gross" ? p.grossBridge : p.tareBridge) ?? bridgeFor(op, w)].toLowerCase();
  const events = ([
    { at: p.enteredAt, text: `Admitted by ${p.enteredName}`, icon: DoorOpen },
    p.tareKg && p.tareAt ? { at: p.tareAt, text: `Weighed empty at the ${bridge("tare")}: ${kg(p.tareKg)}`, icon: Scale } : null,
    slip?.loadedAt ? { at: slip.loadedAt, text: `Loaded${p.loadingPoint ? ` at point ${p.loadingPoint}` : ""}${slip.bagsLoaded ? `: ${qty(slip.bagsLoaded, slip.uom)}` : ""}`, icon: Factory } : null,
    p.grossKg && p.grossAt ? { at: p.grossAt, text: `Weighed loaded at the ${bridge("gross")}: ${kg(p.grossKg)}`, icon: Scale } : null,
    slip?.dispatchedAt ? { at: slip.dispatchedAt, text: `Dispatched${slip.invoiceNo ? ` · ${slip.invoiceNo}` : ""}`, icon: Truck } : null,
    p.exitedAt ? { at: p.exitedAt, text: `Left${p.exitRef ? ` with ${p.exitRef}` : ""}${p.exitedName ? `, by ${p.exitedName}` : ""}`, icon: LogOut } : null,
  ].filter(Boolean) as { at: string; text: string; icon: LucideIcon }[]).sort((a, b) => Date.parse(b.at) - Date.parse(a.at));
  return (
    <HistoryFold style={{ "--i": 6 } as React.CSSProperties} className="tk-rise" noun="event" count={events.length} latest={events[0] ? { text: events[0].text, at: events[0].at } : null}>
      <ol className="tk-history relative grid gap-3.5 pl-7">
        <span className="absolute bottom-2 left-[11px] top-2 w-px bg-border" aria-hidden />
        {events.map((e, i) => {
          const Icon = e.icon;
          return (
            <li key={`${e.at}:${e.text}`} style={{ "--i": i } as React.CSSProperties} className="relative">
              <span className="absolute -left-7 top-0 grid size-[23px] place-items-center rounded-full border border-border bg-surface text-accent [&_svg]:size-3"><Icon /></span>
              <p className="text-[13px] text-fg">{e.text}</p>
              <p className="text-[11.5px] text-faint" title={dateTime(e.at)}>{time(e.at)} · {relative(e.at)}</p>
            </li>
          );
        })}
      </ol>
    </HistoryFold>
  );
}
