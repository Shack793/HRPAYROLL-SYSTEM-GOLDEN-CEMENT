"use client";

import { Badge, Card, cn, relative, Segmented, Skeleton, time, toNumber, type Tone } from "@pms/ui";
import { ArrowDownToLine, ArrowRight, ArrowUpFromLine, DoorOpen, PencilLine, Radio, Scale } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { canAccessPage } from "@/lib/access";
import { useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import {
  BRIDGE, type Bridge, bridgeFor, type BridgesBoard, type BridgeWeighing, GATE_PURPOSE, type GatePass, kg, OPS, type Ticket, tonnesOf,
} from "@/lib/operations";

/** Where a truck weighed once is now, in the weighbridge's words. */
const STAGE: Record<string, [string, Tone]> = {
  LOADING: ["Loading", "accent"], READY: ["Loaded: weigh it out", "good"], HELD: ["Held for the sales manager", "bad"],
  OFFLOADING: ["Offloading", "accent"], OUT_TO_COLLECT: ["Out to collect", "neutral"], UNMATCHED: ["Slip to match", "warn"],
  DISPATCHED: ["Dispatched", "good"], ISSUED: ["Weighed in", "accent"],
};

type Waiting =
  | { kind: "pass"; key: string; pass: GatePass }
  | { kind: "ticket"; key: string; ticket: Ticket; stage: string; loadingPoint: number | null; expectedKg: string | null };

/**
 * The entry and exit weighbridges side by side, SmartPort-style: who each bridge is waiting for and what each weighed. The entry
 * bridge waits for trucks the gate let in; the exit bridge for trucks already weighed once, with that weight on screen so the
 * net is known the moment the second comes in. Either lane can be watched alone at that bridge's screen.
 */
export function BridgesBoardCard({ onTicket }: { onTicket: (id: string) => void }) {
  const can = useCan();
  const me = useMe();
  const [focus, setFocus] = useQueryState("bridge", parseAsString.withDefault(""));
  const board = useApi<BridgesBoard>(`${OPS}/weighbridge/bridges`, undefined, { refetchInterval: 10_000, keepPrevious: true });
  const d = board.data;

  const lanes = React.useMemo(() => {
    const waiting: Record<Bridge, Waiting[]> = { ENTRY: [], EXIT: [] };
    const recent: Record<Bridge, BridgeWeighing[]> = { ENTRY: [], EXIT: [] };
    if (!d) return null;
    for (const p of d.toWeighIn) waiting.ENTRY.push({ kind: "pass", key: p.id, pass: p });
    for (const w of d.toWeighOut) {
      waiting[w.bridge].push({ kind: "ticket", key: w.ticket.id, ticket: w.ticket, stage: w.stage, loadingPoint: w.slip?.loadingPoint ?? null,
        expectedKg: w.slip ? String(toNumber(w.slip.tonnes) * 1000) : w.ticket.expectedKg });
    }
    // Ready to weigh out first, then the longest waiting.
    waiting.EXIT.sort((a, b) => Number(b.kind === "ticket" && b.stage === "READY") - Number(a.kind === "ticket" && a.stage === "READY"));
    for (const r of d.recent) recent[r.bridge ?? bridgeFor(r.operation, r.kind === "GROSS" ? "gross" : "tare")].push(r);
    return { waiting, recent };
  }, [d]);

  const shown: Bridge[] = focus === "ENTRY" ? ["ENTRY"] : focus === "EXIT" ? ["EXIT"] : ["ENTRY", "EXIT"];
  const gate = canAccessPage(me, "/operations/gate");
  return (
    <Card role="region" className="mb-5 overflow-hidden" aria-label="Entry and exit bridges">
      <div className="flex flex-wrap items-center justify-between gap-3 px-5 pb-3 pt-4">
        <div className="min-w-0">
          <h3 className="flex items-center gap-2 text-[15px] font-semibold leading-tight text-ink"><Scale className="size-4 text-accent" />The two bridges</h3>
          <p className="mt-0.5 text-[12.5px] text-muted">Empty in at the entry bridge, loaded out at the exit bridge; deliveries the other way round.</p>
        </div>
        <Segmented value={focus || "BOTH"} onChange={(v) => setFocus(v === "BOTH" ? null : v)}
          options={[{ value: "BOTH", label: "Both" }, { value: "ENTRY", label: "Entry bridge", count: lanes?.waiting.ENTRY.length },
            { value: "EXIT", label: "Exit bridge", count: lanes?.waiting.EXIT.length }]} />
      </div>
      {d && d.unrecorded > 0 ? (
        <p className="mx-5 mb-3 flex flex-wrap items-center gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-[12.5px] text-warn">
          <DoorOpen className="size-4 shrink-0" />
          <span><span className="font-semibold tabular">{d.unrecorded}</span> {d.unrecorded === 1 ? "truck was" : "trucks were"} weighed in with no gate record of coming in. The gate records {d.unrecorded === 1 ? "it" : "them"} late.</span>
          {gate ? <Link href="/operations/gate" className="ml-auto inline-flex items-center gap-1 font-semibold hover:underline">Gate<ArrowRight className="size-3.5" /></Link> : null}
        </p>
      ) : null}
      {!lanes ? <div className="grid gap-4 px-5 pb-5 md:grid-cols-2"><Skeleton className="h-56 rounded-xl" /><Skeleton className="h-56 rounded-xl" /></div> : (
        <div className={cn("grid gap-px border-t border-border bg-border", shown.length === 2 && "md:grid-cols-2")}>
          {shown.map((b) => (
            <Lane key={b} bridge={b} scale={b === "ENTRY" ? d!.scales.entry : d!.scales.exit} waiting={lanes.waiting[b]} recent={lanes.recent[b]}
              byHand={can("WEIGHBRIDGE_RECORD")} onTicket={onTicket} wide={shown.length === 1} />
          ))}
        </div>
      )}
    </Card>
  );
}

function Lane({ bridge, scale, waiting, recent, byHand, onTicket, wide }: {
  bridge: Bridge; scale: string; waiting: Waiting[]; recent: BridgeWeighing[]; byHand: boolean; onTicket: (id: string) => void; wide: boolean;
}) {
  const last = recent[0];
  return (
    <section className="grid content-start gap-3 bg-surface p-4 sm:p-5" aria-label={BRIDGE[bridge]}>
      <header className="flex flex-wrap items-center gap-2">
        <span className={cn("grid size-8 place-items-center rounded-lg [&_svg]:size-4", bridge === "ENTRY" ? "bg-accent-soft text-accent-ink" : "bg-good-soft text-good")}>
          {bridge === "ENTRY" ? <ArrowDownToLine /> : <ArrowUpFromLine />}
        </span>
        <div className="min-w-0">
          <p className="text-[14px] font-semibold text-ink">{BRIDGE[bridge]}</p>
          <p className="truncate text-[11.5px] text-faint">{bridge === "ENTRY" ? "Empty cement trucks · loaded deliveries" : "Loaded cement trucks · emptied deliveries"}{scale ? ` · ${scale}` : ""}</p>
        </div>
        <span className="ml-auto text-[11.5px] text-faint">{last ? `Last weighing ${relative(last.at)}` : "Nothing weighed in the last 12 hours"}</span>
      </header>

      <div>
        <p className="mb-1.5 text-[11px] font-semibold uppercase tracking-[0.08em] text-faint">Waiting · {waiting.length}</p>
        {!waiting.length ? (
          <p className="rounded-xl border border-dashed border-border px-3 py-4 text-center text-[12.5px] text-muted">No truck waiting for this bridge.</p>
        ) : (
          <ul className={cn("grid gap-1.5", wide && "lg:grid-cols-2")}>
            {waiting.slice(0, wide ? 24 : 8).map((w) => <WaitingRow key={w.key} w={w} bridge={bridge} byHand={byHand} onTicket={onTicket} />)}
            {waiting.length > (wide ? 24 : 8) ? <li className="px-1 text-[12px] text-faint">and {waiting.length - (wide ? 24 : 8)} more</li> : null}
          </ul>
        )}
      </div>

      <div>
        <p className="mb-1.5 text-[11px] font-semibold uppercase tracking-[0.08em] text-faint">Weighed here</p>
        {!recent.length ? <p className="px-1 text-[12.5px] text-muted">Nothing in the last 12 hours.</p> : (
          <ul className="grid gap-1">
            {recent.slice(0, wide ? 12 : 5).map((r) => (
              <li key={`${r.id}:${r.kind}`}>
                <button type="button" onClick={() => onTicket(r.id)} className="flex w-full flex-wrap items-center gap-x-2.5 gap-y-0.5 rounded-lg px-2 py-1.5 text-left text-[12.5px] hover:bg-surface-2">
                  <span className="w-11 shrink-0 tabular text-faint">{time(r.at)}</span>
                  <span className="font-mono font-semibold text-ink">{r.vehicle_reg}</span>
                  <span className="text-muted">{r.kind === "GROSS" ? "loaded" : "empty"} <span className="font-semibold tabular text-ink">{kg(r.kg)}</span></span>
                  {r.source === "MANUAL" ? <PencilLine className="size-3 text-warn" aria-label="Logged by hand" /> : <Radio className="size-3 text-accent" aria-label="From the scale" />}
                  {r.net_kg ? <span className="text-muted">· net <span className="font-medium tabular text-ink">{kg(r.net_kg)}</span></span> : null}
                  {r.note ? <Badge tone="warn" dot={false}>Tare off</Badge> : null}
                  <span className="ml-auto truncate font-mono text-[11px] text-faint">{(r.operation === "DISPATCH") === (r.kind === "GROSS") && r.second_ticket_no ? r.second_ticket_no : r.ticket_no}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  );
}

function WaitingRow({ w, bridge, byHand, onTicket }: { w: Waiting; bridge: Bridge; byHand: boolean; onTicket: (id: string) => void }) {
  const manual = (reg: string) => `/operations/manual-entry?reg=${encodeURIComponent(reg)}&bridge=${bridge}`;
  if (w.kind === "pass") {
    const p = w.pass;
    return (
      <li className="flex flex-wrap items-center gap-x-2.5 gap-y-1 rounded-xl bg-surface-2 px-3 py-2 text-[12.5px]">
        <span className="font-mono text-[13px] font-semibold text-ink">{p.vehicleReg}</span>
        <span className="min-w-0 truncate text-muted">{p.party ?? GATE_PURPOSE[p.purpose]}{p.slipNo ? <span className="font-mono text-faint"> · {p.slipNo}</span> : null}</span>
        <span className="ml-auto flex items-center gap-2">
          <span className="text-[11.5px] text-faint" title={`In through the gate on ${p.passNo}`}>in {relative(p.enteredAt)}</span>
          {byHand ? <Link href={manual(p.vehicleReg)} className="rounded-md px-1.5 py-0.5 text-[11.5px] font-medium text-accent-ink hover:bg-accent-soft">By hand</Link> : null}
        </span>
      </li>
    );
  }
  const t = w.ticket;
  const first = t.tareKg ?? t.grossKg;
  const [label, tone] = STAGE[w.stage] ?? [w.stage.toLowerCase().replace(/_/g, " "), "neutral" as Tone];
  return (
    <li className="flex items-stretch gap-1 rounded-xl bg-surface-2 text-[12.5px]">
      <button type="button" onClick={() => onTicket(t.id)} className="flex min-w-0 flex-1 flex-wrap items-center gap-x-2.5 gap-y-1 rounded-xl px-3 py-2 text-left hover:bg-surface-3">
        <span className="font-mono text-[13px] font-semibold text-ink">{t.vehicleReg}</span>
        <Badge tone={tone} dot={false}>{label}{w.stage === "LOADING" && w.loadingPoint ? ` at point ${w.loadingPoint}` : ""}</Badge>
        <span className="min-w-0 truncate text-muted">{t.customerName ?? t.supplierName ?? ""}</span>
        <span className="ml-auto text-right text-[11.5px] text-faint">
          {t.tareKg ? "empty" : "loaded"} <span className="font-semibold tabular text-ink">{kg(first)}</span>
          {w.expectedKg && t.operation === "DISPATCH" ? <> · expects {tonnesOf(toNumber(w.expectedKg) / 1000)}</> : null}
          {t.tareNote ? <span className="ml-1 font-medium text-warn">· tare off</span> : null}
        </span>
      </button>
      {byHand ? <Link href={manual(t.vehicleReg)} className="grid place-items-center rounded-xl px-2 text-[11.5px] font-medium text-accent-ink hover:bg-accent-soft">By hand</Link> : null}
    </li>
  );
}
