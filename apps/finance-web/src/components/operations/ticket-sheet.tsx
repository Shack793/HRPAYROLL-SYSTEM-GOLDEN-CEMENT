"use client";

import { Badge, Button, cn, dateTime, Dialog, Field, Input, NativeSelect, relative, Sheet, Skeleton, time, toast, toNumber } from "@pms/ui";
import {
  ArrowDownToLine, ArrowUpFromLine, Ban, Camera, Check, ChevronLeft, ChevronRight, CircleCheck, ClipboardCheck, Copy, DoorOpen, ExternalLink, FileText, Link2, PackageCheck,
  PencilLine, Phone, Printer, Radio, Receipt, Scale, ShieldCheck, Sparkles, Truck, TriangleAlert, Undo2, X,
} from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { createPortal } from "react-dom";
import { ConfirmDialog } from "@/components/operations/bits";
import { canAccessPage } from "@/lib/access";
import { api, url, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import {
  BRIDGE, bridgeFor, type Item, kg, OPERATION, OPS, OUTCOME, REVIEW, type SlipLookup, type Supplier, type Ticket, type TicketDetail, type TicketHistory, tonnesOf,
} from "@/lib/operations";
import { WaybillDialog } from "@/components/operations/waybill-dialog";

const invalidate = ["/api/v1/operations"];
/** The plant's weight tolerance against the slip (sales) and the waybill (operations), as set in Settings. */
const TOLERANCE_PCT = 0.5;

export function OutcomeBadge({ t }: { t: Pick<Ticket, "outcome" | "voidedAt"> }) {
  if (t.voidedAt) return <Badge tone="neutral">Voided</Badge>;
  const [label, tone] = OUTCOME[t.outcome];
  return <Badge tone={tone}>{label}</Badge>;
}

export function SourceBadge({ t }: { t: Pick<Ticket, "source"> & Partial<Pick<Ticket, "reviewStatus">> }) {
  return t.source === "SCALE" && t.reviewStatus
    ? <span className="inline-flex items-center gap-1 text-[11.5px] font-medium text-warn" title="One weight came from the scale, the other was logged by hand"><PencilLine className="size-3" />Scale + manual</span>
    : t.source === "SCALE"
    ? <span className="inline-flex items-center gap-1 text-[11.5px] font-medium text-accent-ink"><Radio className="size-3" />Scale</span>
    : <span className="inline-flex items-center gap-1 text-[11.5px] font-medium text-warn"><PencilLine className="size-3" />Manual</span>;
}

/** Which weight of a scale ticket was logged by hand (one bridge down), if one was. */
function handWeight(t: Ticket): "gross" | "tare" | null {
  if (t.source !== "SCALE" || !t.reviewStatus) return null;
  return t.grossSource === "MANUAL" ? "gross" : t.tareSource === "MANUAL" ? "tare" : null;
}

/** Who the ticket was for: the customer on a cement dispatch, the supplier (or company trip) on a receipt. */
export function party(t: Ticket): string {
  if (t.operation === "DISPATCH") return t.customerName ?? "Loading slip to match";
  return t.supplierName ?? (t.apptNo ? `Company trip ${t.apptNo}` : "Supplier to match");
}

/* ------------------------------------------------------------------ motion helpers */

function useReducedMotion() {
  const [reduced, setReduced] = React.useState(false);
  React.useEffect(() => {
    const q = window.matchMedia("(prefers-reduced-motion: reduce)");
    setReduced(q.matches);
    const on = () => setReduced(q.matches);
    q.addEventListener("change", on);
    return () => q.removeEventListener("change", on);
  }, []);
  return reduced;
}

/** A number that counts up to its value, easing out, whenever the value changes. */
function useCountUp(value: number | null, ms = 900) {
  const reduced = useReducedMotion();
  const [shown, setShown] = React.useState(0);
  const from = React.useRef(0);
  React.useEffect(() => {
    if (value === null) return;
    if (reduced) { setShown(value); from.current = value; return; }
    const start = performance.now();
    const a = from.current;
    let frame = 0;
    const step = (now: number) => {
      const p = Math.min(1, (now - start) / ms);
      const e = 1 - Math.pow(1 - p, 3);
      setShown(a + (value - a) * e);
      if (p < 1) frame = requestAnimationFrame(step); else from.current = value;
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [value, ms, reduced]);
  return value === null ? null : shown;
}

/** True one frame after mount, so widths and angles animate in from zero. */
function useArrived(key: string) {
  const [arrived, setArrived] = React.useState(false);
  React.useEffect(() => {
    setArrived(false);
    const f = requestAnimationFrame(() => requestAnimationFrame(() => setArrived(true)));
    return () => cancelAnimationFrame(f);
  }, [key]);
  return arrived;
}

function copy(text: string, what: string) {
  void navigator.clipboard?.writeText(text).then(() => toast.success(`${what} copied`), () => toast.error("Copy isn't available here"));
}

/* ------------------------------------------------------------------ the sheet */

/**
 * One weighbridge ticket: where the truck is on its journey, its weights against the slip or waybill, what it was for, the
 * manual entry's evidence and review, its live history, and what the reader may do next. Refreshes itself while open.
 * With {@code siblings}, ← and → move through the list it was opened from.
 */
export function TicketSheet({ id, onClose, siblings, onNavigate }: {
  id: string | null; onClose: () => void; siblings?: string[]; onNavigate?: (id: string) => void;
}) {
  const can = useCan();
  const me = useMe();
  const router = useRouter();
  const [viewId, setViewId] = React.useState<string | null>(id);
  React.useEffect(() => setViewId(id), [id]);
  const detail = useApi<TicketDetail>(viewId ? `${OPS}/weighbridge/tickets/${viewId}` : null, undefined, { refetchInterval: viewId ? 8_000 : undefined });
  const [step, setStep] = React.useState<null | "approve" | "reject" | "void" | "match" | "waybill">(null);
  const [printing, setPrinting] = React.useState(false);
  const [photo, setPhoto] = React.useState(false);
  const [flash, setFlash] = React.useState(false);
  const t = detail.data?.ticket?.id === viewId ? detail.data.ticket : undefined;
  const lastOutcome = React.useRef<string | null>(null);

  // A ticket that moves on while you watch (the second weight arrives, sales releases it) flashes once.
  React.useEffect(() => {
    if (!t) return;
    const key = `${t.id}:${t.outcome}:${t.voidedAt ?? ""}:${t.reviewStatus ?? ""}`;
    if (lastOutcome.current && lastOutcome.current.split(":")[0] === t.id && lastOutcome.current !== key) {
      setFlash(true);
      toast.message(`${t.ticketNo}: ${t.voidedAt ? "voided" : OUTCOME[t.outcome][0].toLowerCase()}`);
      const timer = setTimeout(() => setFlash(false), 1200);
      lastOutcome.current = key;
      return () => clearTimeout(timer);
    }
    lastOutcome.current = key;
  }, [t]);

  const go = React.useCallback((next: string) => { setViewId(next); onNavigate?.(next); }, [onNavigate]);
  const at = siblings && viewId ? siblings.indexOf(viewId) : -1;
  const prev = at > 0 ? siblings![at - 1] : null;
  const next = at >= 0 && at < siblings!.length - 1 ? siblings![at + 1] : null;

  const review = useAction((x: { decision: "APPROVED" | "REJECTED"; note: string }) =>
    api<{ results: { ok: boolean; error?: string }[] }>(`${OPS}/weighbridge/manual/review`, { body: { ids: [viewId], decision: x.decision, note: x.note || null } }),
  { success: (r, x) => r.results[0]?.ok ? (x.decision === "APPROVED" ? "Entry approved" : "Entry rejected") : r.results[0]?.error ?? "Not reviewed", invalidate });
  const voidIt = useAction((reason: string) => api<Ticket>(`${OPS}/weighbridge/tickets/${viewId}/void`, { body: { reason } }), { success: (v) => `${v.ticketNo} voided`, invalidate });

  // Logged by hand, whole or one weighing of it: reviewed, corrected and voided the same way.
  const manual = !!t && (t.source === "MANUAL" || !!t.reviewStatus);
  const live = !!t && !t.voidedAt;
  const own = !!t && t.operatorId === me.id;
  const mayReview = live && manual && can("OPERATIONS_APPROVE") && !own && t!.reviewStatus !== "APPROVED";
  const mayWithdraw = live && manual && ((own && t!.reviewStatus === "PENDING") || can("OPERATIONS_APPROVE"));
  const dispatched = !!t && (t.outcome === "DISPATCHED" || t.outcome === "SALES_HOLD");
  const mayMatch = live && can("WEIGHBRIDGE_RECORD") && ["UNMATCHED", "NOT_CLEARED", "RECORDED"].includes(t!.outcome) && !!(t!.grossKg || t!.tareKg)
    && !(t!.outcome === "RECORDED" && (t!.slipId || t!.itemId));

  React.useEffect(() => {
    if (!printing) return;
    const done = () => setPrinting(false);
    window.addEventListener("afterprint", done);
    const timer = setTimeout(() => window.print(), 60);
    return () => { clearTimeout(timer); window.removeEventListener("afterprint", done); };
  }, [printing]);

  // ← → move through the list, P prints, C copies the number, A approves; never while typing or in a dialog.
  React.useEffect(() => {
    if (!viewId || step || photo) return;
    const key = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement | null;
      if (e.metaKey || e.ctrlKey || e.altKey || (el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName)))) return;
      if (e.key === "ArrowLeft" && prev) { e.preventDefault(); go(prev); }
      else if (e.key === "ArrowRight" && next) { e.preventDefault(); go(next); }
      else if (e.key.toLowerCase() === "p" && t) { e.preventDefault(); setPrinting(true); }
      else if (e.key.toLowerCase() === "c" && t) { e.preventDefault(); copy(t.ticketNo, "Ticket number"); }
      else if (e.key.toLowerCase() === "a" && mayReview) { e.preventDefault(); setStep("approve"); }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [viewId, step, photo, prev, next, t, mayReview, go]);

  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl"
      title={t ? (
        <span className="tk-copyable inline-flex items-center gap-2">
          <span className={cn("font-mono", t.voidedAt && "line-through decoration-2")}>{t.ticketNo}</span>
          <button type="button" onClick={() => copy(t.ticketNo, "Ticket number")} className="tk-copy grid size-7 place-items-center rounded-md text-faint hover:bg-surface-3 hover:text-ink" aria-label="Copy the ticket number"><Copy className="size-3.5" /></button>
        </span>
      ) : "Ticket"}
      subtitle={t ? <span className="flex flex-wrap items-center gap-x-1.5 gap-y-0.5">
        {t.operation === "DISPATCH" ? <ArrowUpFromLine className="size-3.5" /> : <ArrowDownToLine className="size-3.5" />}
        <span>{OPERATION[t.operation]}</span><span aria-hidden className="text-faint">·</span>
        <span className="font-mono">{t.vehicleReg}</span><span aria-hidden className="text-faint">·</span>
        <span className="truncate">{party(t)}</span></span> : undefined}
      actions={t ? (
        <div className="flex items-center gap-2">
          <span className={cn("hidden items-center gap-1.5 text-[11px] font-medium sm:inline-flex", detail.isFetching ? "text-accent" : "text-faint")} title="Refreshes every few seconds">
            <span className={cn("tk-live", !live && "opacity-40")} style={{ color: "var(--accent)" }} />Live
          </span>
          <SourceBadge t={t} />
          <span className={cn("rounded-full", flash && "tk-flash")}><OutcomeBadge t={t} /></span>
          {siblings?.length ? (
            <span className="ml-1 flex items-center rounded-lg border border-border">
              <button type="button" disabled={!prev} onClick={() => prev && go(prev)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Previous ticket"><ChevronLeft className="size-4" /></button>
              <span className="px-1 text-[11px] tabular text-faint">{at + 1}/{siblings.length}</span>
              <button type="button" disabled={!next} onClick={() => next && go(next)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30" aria-label="Next ticket"><ChevronRight className="size-4" /></button>
            </span>
          ) : null}
        </div>
      ) : null}>
      {!t ? <SheetSkeleton /> : (
        <div key={t.id} className="grid gap-4">
          {t.voidedAt ? (
            <Notice i={0} tone="neutral" icon={<Ban />}>
              Voided by {t.voidedName} on {dateTime(t.voidedAt)}: {t.voidReason}
              {detail.data?.correctedBy ? <> · replaced by <TicketLink t={detail.data.correctedBy} onOpen={go} /></> : null}
            </Notice>
          ) : t.outcomeNote && ["UNMATCHED", "NOT_CLEARED", "SALES_HOLD", "RECORDED", "RELOADED"].includes(t.outcome) ? (
            <Notice i={0} tone={t.outcome === "RECORDED" || t.outcome === "RELOADED" ? "neutral" : t.outcome === "UNMATCHED" ? "warn" : "bad"} icon={<TriangleAlert />}>
              {t.outcomeNote}{t.outcome === "SALES_HOLD" ? " The sales manager releases the truck as weighed or sends it back to reload; this ticket follows." : ""}
            </Notice>
          ) : null}
          {!t.voidedAt && t.gateNote && !t.gatePassId ? (
            <Notice i={0} tone="warn" icon={<DoorOpen />}>{t.gateNote} The gate records its entry late from its board.</Notice>
          ) : null}
          {!t.voidedAt && t.tareNote ? <Notice i={0} tone="warn" icon={<Scale />}>{t.tareNote} Noted only: the ticket went ahead.</Notice> : null}

          <Journey t={t} />
          <ScaleCard t={t} flash={flash} />
          {t.operation === "DISPATCH" && t.slipNo && !t.voidedAt && (t.outcome === "NOT_CLEARED" || t.outcome === "WEIGHED_IN") ? <SlipClearance slipNo={t.slipNo} /> : null}
          <Details t={t} />
          {manual ? <ManualPanel t={t} detail={detail.data!} onPhoto={() => setPhoto(true)} onOpen={go} /> : null}
          <History items={detail.data!.history} />

          <div className="sticky -bottom-5 z-10 -mx-6 mt-2 flex flex-wrap items-center gap-2 border-t border-border bg-surface/95 px-6 py-3 backdrop-blur">
            {mayReview ? <>
              <Button variant="primary" onClick={() => setStep("approve")}><Check />Approve<Kbd>A</Kbd></Button>
              {t.reviewStatus !== "REJECTED" ? <Button onClick={() => setStep("reject")}><X />Reject</Button> : null}
            </> : null}
            {mayMatch ? <Button variant={mayReview ? "secondary" : "primary"} onClick={() => setStep("match")}><Link2 />{t.outcome === "NOT_CLEARED" ? "Try again" : "Match"}</Button> : null}
            {mayWithdraw ? <Button onClick={() => { onClose(); router.push(`/operations/manual-entry?correct=${encodeURIComponent(t.ticketNo)}`); }}><Undo2 />Correct</Button> : null}
            {mayWithdraw && !dispatched ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setStep("void")}><Ban />Void</Button> : null}
            <span className="flex-1" />
            <Button variant="ghost" onClick={() => copy(`${window.location.origin}/operations/weighbridge?ticket=${t.id}`, "Link")}><Link2 />Copy link</Button>
            <Button onClick={() => setPrinting(true)}><Printer />Print<Kbd>P</Kbd></Button>{t.grossKg && t.tareKg && t.netKg && toNumber(t.netKg) > 0 && !t.voidedAt && t.reviewStatus !== "REJECTED" && (t.operation !== "DISPATCH" || t.outcome === "DISPATCHED")
              ? <Button onClick={() => setStep("waybill")}><FileText />Waybill</Button> : null}
          </div>
        </div>
      )}

      {t ? <>
        <ConfirmDialog open={step === "approve"} onClose={() => setStep(null)} title={`Approve ${t.ticketNo}`}
          description={`${t.operatorName} logged it by hand: ${t.reason}.`} figures={[["Truck", t.vehicleReg], ["Net", kg(t.netKg)], ["For", party(t)]]}
          action="Approve" note="optional" onConfirm={(note) => review.mutateAsync({ decision: "APPROVED", note })} />
        <ConfirmDialog open={step === "reject"} onClose={() => setStep(null)} title={`Reject ${t.ticketNo}`}
          description="The entry stays on record as not accepted. Correct or void it once you know what happened." action="Reject" danger note="required"
          noteLabel="Why" onConfirm={(note) => review.mutateAsync({ decision: "REJECTED", note })} />
        <ConfirmDialog open={step === "void"} onClose={() => setStep(null)} title={`Void ${t.ticketNo}`}
          description={t.outcome === "RECEIVED" ? "The ticket stays, struck through, and its material comes out of the store again." : "The ticket stays on record, struck through."}
          action="Void ticket" danger note="required" noteLabel="Reason" onConfirm={(reason) => voidIt.mutateAsync(reason)} />
        <MatchDialog ticket={t} open={step === "match"} onClose={() => setStep(null)} />
        <WaybillDialog ticket={t} open={step === "waybill"} onClose={() => setStep(null)} />
        {t.hasPhoto ? (
          <Dialog open={photo} onOpenChange={setPhoto} title={`Evidence for ${t.ticketNo}`} description={`${t.reason} · logged by ${t.operatorName}, ${dateTime(t.createdAt)}`} className="max-w-4xl">
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img src={url(`${OPS}/weighbridge/tickets/${t.id}/photo`)} alt={`Evidence for ${t.ticketNo}`} className="max-h-[70vh] w-full rounded-xl object-contain" />
          </Dialog>
        ) : null}
      </> : null}
      {printing && t ? createPortal(<PrintTicket t={t} />, document.body) : null}
    </Sheet>
  );
}

function Kbd({ children }: { children: React.ReactNode }) {
  return <kbd className="ml-1 hidden rounded border border-current/30 px-1 text-[10px] font-medium opacity-60 sm:inline">{children}</kbd>;
}

function Notice({ i, tone, icon, children }: { i: number; tone: "neutral" | "warn" | "bad"; icon: React.ReactNode; children: React.ReactNode }) {
  return (
    <div style={{ "--i": i } as React.CSSProperties} className={cn("tk-rise flex items-start gap-2.5 rounded-xl border px-3.5 py-2.5 text-[13px] [&>svg]:mt-0.5 [&>svg]:size-4 [&>svg]:shrink-0",
      tone === "neutral" ? "border-border bg-surface-2 text-muted" : tone === "warn" ? "border-warn/30 bg-warn-soft text-warn" : "border-bad/30 bg-bad-soft text-bad")}>
      {icon}<span>{children}</span>
    </div>
  );
}

function TicketLink({ t, onOpen }: { t: Ticket; onOpen: (id: string) => void }) {
  return <button type="button" onClick={() => onOpen(t.id)} className="font-mono font-medium text-accent-ink underline decoration-dotted underline-offset-2 hover:decoration-solid">{t.ticketNo}</button>;
}

/* ------------------------------------------------------------------ the journey */

type Step = { label: string; sub?: string | null; state: "done" | "now" | "next" | "held"; icon: React.ReactNode };

function journey(t: Ticket): Step[] {
  const s = (label: string, done: boolean, icon: React.ReactNode, sub?: string | null, held = false): Step => ({ label, sub, icon, state: held ? "held" : done ? "done" : "next" });
  const steps = t.operation === "DISPATCH" ? [
    s(t.outcome === "NOT_CLEARED" ? "Not cleared" : "Released", !!t.slipNo && !["NOT_CLEARED", "UNMATCHED"].includes(t.outcome), <ShieldCheck />, t.slipNo, t.outcome === "NOT_CLEARED"),
    s("Weighed in", !!t.tareKg, <Scale />, t.tareKg ? kg(t.tareKg) : null),
    s(t.outcome === "SALES_HOLD" ? "Held for sales" : t.outcome === "RELOADED" ? "Sent back" : "Weighed out", !!t.grossKg && !["SALES_HOLD", "RELOADED"].includes(t.outcome), <Truck />,
      t.grossKg ? kg(t.grossKg) : null, t.outcome === "SALES_HOLD"),
    s("Dispatched", t.outcome === "DISPATCHED", <PackageCheck />, t.dispatchedAt ? time(t.dispatchedAt) : null),
    s("Invoiced", !!t.invoiceNo, <Receipt />, t.invoiceNo),
  ] : [
    s("Weighed loaded", !!t.grossKg, <Truck />, t.grossKg ? kg(t.grossKg) : null),
    s("Offloaded, weighed empty", !!t.tareKg, <Scale />, t.tareKg ? kg(t.tareKg) : null),
    s(t.outcome === "UNMATCHED" ? "To match" : "Matched", !!t.itemId && (!!t.supplierId || !!t.appointmentId), <Link2 />, t.supplierName ?? t.apptNo, t.outcome === "UNMATCHED"),
    s("In the store", t.outcome === "RECEIVED", <PackageCheck />, t.receivedKg ? tonnesOf(toNumber(t.receivedKg) / 1000) : null),
  ];
  const first = steps.findIndex((x) => x.state === "next");
  if (first >= 0 && !t.voidedAt) steps[first] = { ...steps[first], state: "now" };
  return steps;
}

function Journey({ t }: { t: Ticket }) {
  const steps = journey(t);
  const arrived = useArrived(`${t.id}:${t.outcome}`);
  const reached = steps.reduce((n, x, i) => (x.state === "done" || x.state === "held" ? i : n), 0);
  const pct = steps.length > 1 ? (reached / (steps.length - 1)) * 100 : 0;
  return (
    <section style={{ "--i": 1 } as React.CSSProperties} className={cn("tk-rise tk-card px-4 py-4 sm:px-5", t.voidedAt && "opacity-60")} aria-label="Where the truck is">
      <div className="relative mx-10 sm:mx-12">
        <div className="absolute inset-x-0 top-[15px] h-[3px] rounded bg-surface-3" />
        <div className="absolute top-[15px] h-[3px]" style={{ left: 0, right: 0 }}>
          <div className="tk-step-line" style={{ width: arrived ? `${pct}%` : 0, top: 0, transform: "none" }} />
        </div>
        <ol className="relative flex justify-between">
          {steps.map((x, i) => (
            <li key={x.label} className="flex w-0 flex-col items-center">
              <span className="tk-step-dot [&_svg]:size-3.5" data-state={x.state} style={{ "--i": i } as React.CSSProperties}>{x.state === "done" ? <Check className="size-3.5" /> : x.icon}</span>
              <span className={cn("mt-2 w-24 text-center text-[11.5px] font-medium leading-tight sm:w-28", x.state === "held" ? "text-bad" : x.state === "next" ? "text-faint" : "text-ink")}>{x.label}</span>
              {x.sub ? <span className="mt-0.5 w-24 truncate text-center font-mono text-[10.5px] text-faint sm:w-28">{x.sub}</span> : null}
            </li>
          ))}
        </ol>
      </div>
    </section>
  );
}

/* ------------------------------------------------------------------ the weights */

function ScaleCard({ t, flash }: { t: Ticket; flash: boolean }) {
  const gross = t.grossKg ? toNumber(t.grossKg) : null;
  const tare = t.tareKg ? toNumber(t.tareKg) : null;
  const net = t.netKg ? toNumber(t.netKg) : null;
  const expected = t.operation === "DISPATCH" ? (t.expectedKg ? toNumber(t.expectedKg) : null) : t.waybillKg ? toNumber(t.waybillKg) : null;
  const shownNet = useCountUp(net);
  const shownGross = useCountUp(gross);
  const shownTare = useCountUp(tare);
  const arrived = useArrived(`${t.id}:${gross}:${tare}`);
  const [hover, setHover] = React.useState<null | "tare" | "net" | "wait">(null);
  // The bar's full length is the loaded weight, or an estimate of it while a weight is still to come.
  const full = gross ?? (tare !== null ? tare + (expected ?? tare * 2) : 1);
  const tarePct = tare !== null ? (tare / full) * 100 : 0;
  const netPct = net !== null ? (net / full) * 100 : gross !== null && tare === null ? 100 : 0;
  const waitPct = net === null ? 100 - tarePct - (gross !== null && tare === null ? 0 : 0) : 0;
  const spot = (e: React.PointerEvent<HTMLElement>) => {
    const r = e.currentTarget.getBoundingClientRect();
    e.currentTarget.style.setProperty("--mx", `${e.clientX - r.left}px`);
    e.currentTarget.style.setProperty("--my", `${e.clientY - r.top}px`);
  };
  return (
    <section style={{ "--i": 2 } as React.CSSProperties} onPointerMove={spot}
      className={cn("tk-rise tk-card spotlight grid gap-4 p-4 sm:p-5", flash && "tk-flash", t.voidedAt && "opacity-70")} aria-label="Weights">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12px] font-medium text-muted">Net weight</p>
          <p className={cn("text-[38px] font-semibold leading-none tracking-tight tabular text-ink", t.voidedAt && "line-through decoration-2")}>
            {shownNet !== null ? <>{Math.round(shownNet).toLocaleString("en-GH")}<span className="ml-1.5 text-[16px] font-medium text-muted">kg</span></> : <span className="text-faint">—</span>}
          </p>
          <p className="mt-1.5 text-[12.5px] text-faint">{net !== null ? `${tonnesOf(net / 1000)} · ` : ""}{net === null ? (gross || tare ? "Waiting for the second weight" : "No weight yet") : `weighed ${dateTime(t.weighedAt)}`}</p>
        </div>
        {expected && net !== null ? <Gauge net={net} expected={expected} against={t.operation === "DISPATCH" ? "the slip" : "the waybill"} /> : null}
      </div>

      <div className="grid gap-2" onPointerLeave={() => setHover(null)}>
        <div className="tk-bar" role="img" aria-label={`Tare ${kg(tare)}, net ${kg(net)}, gross ${kg(gross)}`}>
          {tare !== null ? <span className={cn("tk-seg tk-seg-tare", hover && hover !== "tare" && "opacity-40")} style={{ width: arrived ? `${tarePct}%` : 0 }} onPointerEnter={() => setHover("tare")} /> : null}
          {net !== null || (gross !== null && tare === null)
            ? <span className={cn("tk-seg tk-seg-net", hover && hover !== "net" && "opacity-40")} style={{ width: arrived ? `${netPct}%` : 0, transitionDelay: "150ms" }} onPointerEnter={() => setHover("net")} />
            : <span className={cn("tk-seg tk-seg-wait", hover && hover !== "wait" && "opacity-40")} style={{ width: arrived ? `${waitPct}%` : 0, transitionDelay: "150ms" }} onPointerEnter={() => setHover("wait")} />}
        </div>
        <div className="grid grid-cols-3 gap-2 text-[12px]">
          <Legend active={hover === "tare"} onEnter={() => setHover("tare")} swatch="tk-seg-tare" label="Tare (empty)" value={shownTare} />
          <Legend active={hover === "net"} onEnter={() => setHover("net")} swatch="tk-seg-net" label="Net" value={shownNet} center />
          <Legend active={false} onEnter={() => setHover(null)} swatch="" label="Gross (loaded)" value={shownGross} right />
        </div>
      </div>
      <Weighings t={t} />
      <p className="flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-border pt-3 text-[12px] text-faint">
        {t.source === "SCALE" ? <><Radio className="size-3.5 text-accent" />Sent by the weighbridge software{t.scaleName ? ` (${t.scaleName})` : ""} · status {t.status.toLowerCase()}</>
          : <><PencilLine className="size-3.5 text-warn" />Logged by hand by {t.operatorName}</>}
        {t.gatePassNo ? <span className="inline-flex items-center gap-1"><DoorOpen className="size-3.5" />Gate pass <span className="font-mono">{t.gatePassNo}</span>{t.gatePassStatus === "LEFT" ? ", left" : ", on site"}</span> : null}
        <span className="ml-auto">{relative(t.createdAt)}</span>
      </p>
    </section>
  );
}

/**
 * The ticket's two weighings in the order the truck took them: the entry bridge first, the exit bridge as it leaves. Each says
 * its bridge, when, who, and whether the scale sent it or it was logged by hand; the second carries the exit bridge's own
 * ticket number when its software numbered it apart. A weight still to come says where it will be taken.
 */
function Weighings({ t }: { t: Ticket }) {
  const order: ("tare" | "gross")[] = t.operation === "DISPATCH" ? ["tare", "gross"] : ["gross", "tare"];
  const rows = order.map((w, i) => {
    const value = w === "gross" ? t.grossKg : t.tareKg;
    const said = w === "gross" ? t.grossBridge : t.tareBridge;
    const source = (w === "gross" ? t.grossSource : t.tareSource) ?? (value ? t.source : null);
    return {
      w, value, source, second: i === 1,
      bridge: said ? BRIDGE[said] : value ? "Weighbridge" : BRIDGE[bridgeFor(t.operation, w)],
      at: (w === "gross" ? t.grossAt : t.tareAt) ?? (value ? t.weighedAt : null),
      by: w === "gross" ? t.grossBy : t.tareBy,
    };
  });
  return (
    <ol className="grid gap-1.5" aria-label="Weighings">
      {rows.map((r) => (
        <li key={r.w} className={cn("flex flex-wrap items-center gap-x-3 gap-y-1 rounded-xl px-3 py-2 text-[12.5px]", r.value ? "bg-surface-2" : "border border-dashed border-border")}>
          <span className={cn("grid size-6 shrink-0 place-items-center rounded-full [&_svg]:size-3.5", !r.value ? "bg-surface-3 text-faint" : r.source === "MANUAL" ? "bg-warn-soft text-warn" : "bg-accent-soft text-accent-ink")}>
            {!r.value ? <Scale /> : r.source === "MANUAL" ? <PencilLine /> : <Radio />}
          </span>
          <span className="min-w-[8.5rem] font-medium text-ink">{r.bridge}<span className="font-normal text-muted"> · {r.w === "gross" ? "loaded" : "empty"}</span></span>
          {r.value ? <>
            <span className="font-semibold tabular text-ink">{kg(r.value)}</span>
            <span className="text-faint">{r.at ? time(r.at) : ""}{r.by ? ` · ${r.by}` : ""}{r.source === "MANUAL" ? " · by hand" : ""}</span>
            {r.second && t.secondTicketNo ? <span className="ml-auto inline-flex items-center gap-1 text-faint">its ticket <span className="font-mono text-muted">{t.secondTicketNo}</span></span> : null}
          </> : <span className="text-faint">{t.voidedAt ? "Not weighed" : `Waiting: weighed ${r.w === "gross" ? "loaded" : "empty"} at the ${r.bridge.toLowerCase()}`}</span>}
        </li>
      ))}
    </ol>
  );
}

function Legend({ active, onEnter, swatch, label, value, center, right }: {
  active: boolean; onEnter: () => void; swatch: string; label: string; value: number | null; center?: boolean; right?: boolean;
}) {
  return (
    <div onPointerEnter={onEnter} className={cn("rounded-lg px-2 py-1.5 transition-colors", active && "bg-surface-2", center && "text-center", right && "text-right")}>
      <span className={cn("flex items-center gap-1.5 text-muted", center && "justify-center", right && "justify-end")}>
        {swatch ? <span className={cn("inline-block size-2.5 rounded-sm", swatch)} /> : <span className="inline-block size-2.5 rounded-sm border border-border-strong" />}{label}
      </span>
      <span className="text-[15px] font-semibold tabular text-ink">{value !== null ? `${Math.round(value).toLocaleString("en-GH")} kg` : "—"}</span>
    </div>
  );
}

/** How far the net weight is from what it should be: the needle swings within ±3%, the green band is the tolerance. */
function Gauge({ net, expected, against }: { net: number; expected: number; against: string }) {
  const dev = ((net - expected) / expected) * 100;
  const clamped = Math.max(-3, Math.min(3, dev));
  const arrived = useArrived(`${net}:${expected}`);
  const angle = arrived ? (clamped / 3) * 80 : -80;
  const inside = Math.abs(dev) <= TOLERANCE_PCT;
  const band = (TOLERANCE_PCT / 3) * 80;
  const arc = (from: number, to: number) => {
    const p = (a: number) => [60 + 46 * Math.sin((a * Math.PI) / 180), 56 - 46 * Math.cos((a * Math.PI) / 180)];
    const [x1, y1] = p(from), [x2, y2] = p(to);
    return `M ${x1} ${y1} A 46 46 0 0 1 ${x2} ${y2}`;
  };
  return (
    <div className="flex items-center gap-3">
      <svg viewBox="0 0 120 64" className="h-16 w-[120px]" role="img" aria-label={`${dev >= 0 ? "+" : ""}${dev.toFixed(2)}% against ${against}`}>
        <path d={arc(-80, 80)} fill="none" stroke="var(--surface-3)" strokeWidth="9" strokeLinecap="round" />
        <path d={arc(-band, band)} fill="none" stroke="var(--good)" strokeOpacity=".55" strokeWidth="9" />
        <g className="tk-gauge-needle" style={{ transform: `rotate(${angle}deg)`, transformOrigin: "60px 56px" }}>
          <line x1="60" y1="56" x2="60" y2="16" stroke={inside ? "var(--good)" : "var(--bad)"} strokeWidth="2.5" strokeLinecap="round" />
        </g>
        <circle cx="60" cy="56" r="4.5" fill="var(--ink)" />
      </svg>
      <div className="text-right">
        <p className={cn("text-[15px] font-semibold tabular", inside ? "text-good" : "text-bad")}>{dev >= 0 ? "+" : ""}{dev.toFixed(2)}%</p>
        <p className="text-[11.5px] text-muted">{Math.abs(net - expected) < 1 ? `exactly ${against}` : `${kg(Math.abs(net - expected))} ${net > expected ? "over" : "under"} ${against}`}</p>
        <p className="text-[11px] text-faint">{inside ? `within ±${TOLERANCE_PCT}%` : `outside ±${TOLERANCE_PCT}%`}</p>
      </div>
    </div>
  );
}

/* ------------------------------------------------------------------ what it was for */

/** Whether sales has cleared the truck's load, for a truck waiting at the weighbridge or refused there. No money: only yes or no, and why. */
function SlipClearance({ slipNo }: { slipNo: string }) {
  const q = useApi<SlipLookup>(`${OPS}/weighbridge/slip`, { ref: slipNo }, { refetchInterval: 15_000 });
  const g = q.data?.gate;
  if (!g) return null;
  return g.mayEnter ? (
    <p className="flex items-center gap-2 rounded-xl border border-good/30 bg-good-soft px-3 py-2.5 text-[13px] font-medium text-good">
      <CircleCheck className="size-4 shrink-0" />Cleared to load. Sales has released this truck.
    </p>
  ) : (
    <div className="flex items-start gap-2 rounded-xl border border-bad/30 bg-bad-soft px-3 py-2.5 text-[13px] text-bad">
      <Ban className="mt-0.5 size-4 shrink-0" />
      <div><p className="font-semibold">Don&apos;t load</p>{g.problems.map((p) => <p key={p}>{p}</p>)}</div>
    </div>
  );
}

function Details({ t }: { t: Ticket }) {
  const me = useMe();
  const orders = canAccessPage(me, "/sales/orders");
  const rows: [string, React.ReactNode, React.ReactNode?][] = t.operation === "DISPATCH" ? [
    ["Customer", t.customerName],
    ["Order", t.orderNo ? <Ref key="o" value={t.orderNo} what="Order number" href={orders ? `/sales/orders?q=${encodeURIComponent(t.orderNo)}` : undefined} /> : null],
    ["Loading slip", t.slipNo ? <Ref key="s" value={t.slipNo} what="Slip number" /> : null],
    ["Product", t.product],
    ["Expected net", t.expectedKg ? `${kg(t.expectedKg)} · ${tonnesOf(toNumber(t.expectedKg) / 1000)}` : null],
    ["Dispatched", t.dispatchedAt ? dateTime(t.dispatchedAt) : null],
    ["Invoice", t.invoiceNo ? <Ref key="i" value={t.invoiceNo} what="Invoice number" /> : t.dispatchedAt ? "Being issued by billing" : null],
    ["Driver", <Driver key="d" t={t} />],
    ["Driver's licence", t.driverLicence],
    ["Trailer", t.trailerNo],
    ["Seals", t.sealNos],
  ] : [
    [t.apptNo ? "Company trip" : "Supplier", t.apptNo ? <span key="a"><Ref value={t.apptNo} what="Appointment" />{t.supplierName ? <span className="text-muted"> · from {t.supplierName}</span> : null}</span> : t.supplierName],
    ["Material", t.material],
    ["Waybill", t.waybillNo ? <span key="w"><Ref value={t.waybillNo} what="Waybill number" />{t.waybillKg ? <span className="text-muted"> · {kg(t.waybillKg)}</span> : null}</span> : null],
    ["Received into the store", t.receivedKg ? `${kg(t.receivedKg)} · ${tonnesOf(toNumber(t.receivedKg) / 1000)}` : null],
    ["Driver", <Driver key="d" t={t} />],
    ["Driver's licence", t.driverLicence],
    ["Trailer", t.trailerNo],
  ];
  const shown = rows.filter(([, v]) => v !== null && v !== undefined && v !== "");
  return (
    <section style={{ "--i": 3 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="What the ticket was for">
      <h3 className="mb-3 flex items-center gap-2 text-[13px] font-semibold text-ink">{t.operation === "DISPATCH" ? <ArrowUpFromLine className="size-4 text-accent" /> : <ArrowDownToLine className="size-4 text-accent" />}
        {t.operation === "DISPATCH" ? "Cement out" : "Material in"}</h3>
      <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2 lg:grid-cols-3">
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

function Ref({ value, what, href }: { value: string; what: string; href?: string }) {
  return (
    <span className="tk-copyable inline-flex items-center gap-1">
      {href ? <Link href={href} className="font-mono text-accent-ink hover:underline">{value}</Link> : <span className="font-mono">{value}</span>}
      {href ? <ExternalLink className="size-3 text-faint" /> : null}
      <button type="button" onClick={() => copy(value, what)} className="tk-copy grid size-6 place-items-center rounded text-faint hover:bg-surface-3 hover:text-ink" aria-label={`Copy ${what.toLowerCase()}`}><Copy className="size-3" /></button>
    </span>
  );
}

function Driver({ t }: { t: Ticket }) {
  if (!t.driverName && !t.driverPhone) return null;
  return (
    <span className="inline-flex flex-wrap items-center gap-x-2">
      {t.driverName}
      {t.driverPhone ? <a href={`tel:${t.driverPhone.replace(/\s/g, "")}`} className="inline-flex items-center gap-1 text-[12.5px] font-normal text-accent-ink hover:underline"><Phone className="size-3" />{t.driverPhone}</a> : null}
    </span>
  );
}

/* ------------------------------------------------------------------ manual entry */

function ManualPanel({ t, detail, onPhoto, onOpen }: { t: Ticket; detail: TicketDetail; onPhoto: () => void; onOpen: (id: string) => void }) {
  const [label, tone] = t.reviewStatus ? REVIEW[t.reviewStatus] : ["", "neutral" as const];
  const hand = handWeight(t);
  return (
    <section style={{ "--i": 4 } as React.CSSProperties} className="tk-rise tk-card grid gap-4 border-warn/25 bg-warn-soft/30 p-4 sm:p-5" aria-label="Manual entry">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="flex items-center gap-2 text-[13px] font-semibold text-ink"><PencilLine className="size-4 text-warn" />
          {hand ? `${hand === "gross" ? "Loaded" : "Empty"} weight logged by hand` : "Logged by hand"}</h3>
        {t.reviewStatus && !t.voidedAt ? <Badge tone={tone}>{label}</Badge> : null}
      </div>
      <div className="grid gap-4 sm:grid-cols-[1fr_auto]">
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
          <div><dt className="text-[11.5px] text-muted">Why</dt><dd className="mt-0.5 text-[13.5px] font-medium text-ink">{t.reason}</dd></div>
          <div><dt className="text-[11.5px] text-muted">Logged by</dt><dd className="mt-0.5 text-[13.5px] font-medium text-ink">{t.operatorName} <span className="font-normal text-faint">· {relative(t.createdAt)}</span></dd></div>
          {t.supervisor ? <div><dt className="text-[11.5px] text-muted">Authorised by</dt><dd className="mt-0.5 text-[13.5px] font-medium text-ink">{t.supervisor}</dd></div> : null}
          <div><dt className="text-[11.5px] text-muted">Review</dt><dd className="mt-0.5 text-[13.5px] font-medium text-ink">
            {t.reviewedAt ? <>{t.reviewedName} <span className="font-normal text-faint">· {relative(t.reviewedAt)}</span>{t.reviewNote ? <span className="block text-[12.5px] font-normal text-muted">“{t.reviewNote}”</span> : null}</> : <span className="text-warn">Waiting for the supervisor</span>}
          </dd></div>
          {detail.corrects ? <div><dt className="text-[11.5px] text-muted">Corrects</dt><dd className="mt-0.5 text-[13.5px]"><TicketLink t={detail.corrects} onOpen={onOpen} /></dd></div> : null}
          {t.duplicateAck ? <div className="sm:col-span-2"><dt className="text-[11.5px] text-muted">Duplicate warning</dt><dd className="mt-0.5 text-[13px] text-warn">Logged past a possible-duplicate warning: check Manual records.</dd></div> : null}
        </dl>
        {t.hasPhoto ? (
          <button type="button" onClick={onPhoto} className="group grid w-full justify-items-center gap-1.5 rounded-xl border border-border bg-surface p-2 sm:w-36" aria-label="View the evidence photo">
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img src={url(`${OPS}/weighbridge/tickets/${t.id}/photo`)} alt="" className="tk-photo h-24 w-full rounded-lg object-cover" />
            <span className="flex items-center gap-1 text-[11.5px] font-medium text-accent-ink group-hover:underline"><Camera className="size-3.5" />Evidence</span>
          </button>
        ) : null}
      </div>
    </section>
  );
}

/* ------------------------------------------------------------------ history */

const ACTION: Record<string, [React.ReactNode, string]> = {
  create: [<Sparkles key="c" />, "text-accent"], weight: [<Scale key="w" />, "text-accent"], status: [<Radio key="s" />, "text-faint"],
  dispatch: [<PackageCheck key="d" />, "text-good"], receive: [<ArrowDownToLine key="r" />, "text-good"], approve: [<ClipboardCheck key="a" />, "text-good"],
  reject: [<X key="x" />, "text-bad"], void: [<Ban key="v" />, "text-bad"], correct: [<Undo2 key="co" />, "text-warn"], match: [<Link2 key="m" />, "text-accent"],
  outcome: [<FileText key="o" />, "text-muted"],
};

function History({ items }: { items: TicketHistory[] }) {
  const [all, setAll] = React.useState(false);
  const list = [...items].reverse();
  const shown = all ? list : list.slice(0, 6);
  return (
    <section style={{ "--i": 5 } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label="History">
      <h3 className="mb-3 flex items-center justify-between text-[13px] font-semibold text-ink">History<span className="text-[11.5px] font-normal text-faint">{items.length} {items.length === 1 ? "event" : "events"} · newest first</span></h3>
      <ol className="tk-history relative grid gap-3.5 pl-7">
        <span className="absolute bottom-2 left-[11px] top-2 w-px bg-border" aria-hidden />
        {shown.map((h, i) => {
          const [icon, color] = ACTION[h.action] ?? [<FileText key="f" />, "text-muted"];
          return (
            <li key={h.id} style={{ "--i": i } as React.CSSProperties} className="relative">
              <span className={cn("absolute -left-7 top-0 grid size-[23px] place-items-center rounded-full border border-border bg-surface [&_svg]:size-3", color)}>{icon}</span>
              <p className="text-[13px] text-fg">{h.message ?? h.action}</p>
              <p className="text-[11.5px] text-faint" title={dateTime(h.at)}>{h.actor_name ?? "System"} · {relative(h.at)}</p>
            </li>
          );
        })}
      </ol>
      {list.length > 6 ? <button type="button" onClick={() => setAll((x) => !x)} className="mt-3 text-[12.5px] font-medium text-accent-ink hover:underline">{all ? "Show fewer" : `Show all ${list.length}`}</button> : null}
    </section>
  );
}

function SheetSkeleton() {
  return (
    <div className="grid gap-4" aria-busy>
      <Skeleton className="h-24 rounded-2xl" />
      <Skeleton className="h-44 rounded-2xl" />
      <Skeleton className="h-32 rounded-2xl" />
      <Skeleton className="h-40 rounded-2xl" />
    </div>
  );
}

/* ------------------------------------------------------------------ matching */

/** Name what a ticket was for when the scale didn't say, or try again once sales has cleared the truck. */
function MatchDialog({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const [slip, setSlip] = React.useState("");
  const [supplierId, setSupplierId] = React.useState("");
  const [itemCode, setItemCode] = React.useState("");
  React.useEffect(() => { if (open) { setSlip(ticket.slipNo ?? ""); setSupplierId(ticket.supplierId ?? ""); setItemCode(""); } }, [open, ticket]);
  const receipt = ticket.operation === "RECEIPT";
  const suppliers = useApi<Supplier[]>(open && receipt ? `${OPS}/weighbridge/suppliers` : null);
  const items = useApi<Item[]>(open && receipt ? `${OPS}/inventory/items` : null);
  const save = useAction(() => api<Ticket>(`${OPS}/weighbridge/tickets/${ticket.id}/match`, { body: receipt
    ? { supplierId: supplierId || null, itemCode: itemCode || null } : { loadingSlipRef: slip.trim() || null } }),
  { success: (t) => `${t.ticketNo}: ${OUTCOME[t.outcome][0].toLowerCase()}`, invalidate });
  return (
    <ConfirmDialog open={open} onClose={onClose} title={ticket.outcome === "NOT_CLEARED" ? `Try ${ticket.ticketNo} again` : `Match ${ticket.ticketNo}`}
      description={ticket.outcome === "NOT_CLEARED" ? "Once sales has released the truck, the ticket weighs it in or dispatches it." : receipt
        ? "Name the supplier and the material: the net weight then goes into the store." : "Scan or type the driver's loading slip: the ticket then moves it along."}
      action={ticket.outcome === "NOT_CLEARED" ? "Try again" : "Match"} onConfirm={() => save.mutateAsync(undefined)}
      disabled={receipt ? !(supplierId || ticket.supplierId) || !(itemCode || ticket.itemId) : !slip.trim()}>
      {receipt ? (
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Supplier">
            <NativeSelect value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
              <option value="">Choose…</option>
              {(suppliers.data ?? []).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
            </NativeSelect>
          </Field>
          <Field label="Material">
            <NativeSelect value={itemCode} onChange={(e) => setItemCode(e.target.value)}>
              <option value="">{ticket.material ?? "Choose…"}</option>
              {(items.data ?? []).filter((i) => i.kind === "RAW_MATERIAL" && i.active).map((i) => <option key={i.id} value={i.code}>{i.name}</option>)}
            </NativeSelect>
          </Field>
        </div>
      ) : (
        <Field label="Loading slip"><Input value={slip} onChange={(e) => setSlip(e.target.value)} placeholder="LS-2026-…" className="font-mono" autoFocus /></Field>
      )}
    </ConfirmDialog>
  );
}

/* ------------------------------------------------------------------ the printed ticket */

/** The printed weighbridge ticket the driver carries: Golden Cement, the truck, the weights, the signature lines. */
function PrintTicket({ t }: { t: Ticket }) {
  return (
    <div className="print-ticket" aria-hidden>
      <header>
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src="/brand/golden-cement-logo.webp" alt="" />
        <div><strong>Golden Cement Ghana Ltd.</strong><span>Tsopoli plant · Weighbridge ticket</span></div>
        <div className="print-ticket-no"><span>{t.source === "MANUAL" ? "Manual entry" : "Weighbridge"}</span><strong>{t.ticketNo}</strong>{t.secondTicketNo ? <span>Exit bridge {t.secondTicketNo}</span> : null}</div>
      </header>
      <dl>
        <div><dt>Date</dt><dd>{dateTime(t.weighedAt)}</dd></div>
        <div><dt>Truck</dt><dd>{t.vehicleReg}</dd></div>
        <div><dt>{t.operation === "DISPATCH" ? "Customer" : "Supplier"}</dt><dd>{party(t)}</dd></div>
        <div><dt>{t.operation === "DISPATCH" ? "Product" : "Material"}</dt><dd>{t.operation === "DISPATCH" ? t.product : t.material}</dd></div>
        {t.slipNo ? <div><dt>Loading slip · order</dt><dd>{t.slipNo} · {t.orderNo}</dd></div> : null}
        {t.waybillNo ? <div><dt>Waybill</dt><dd>{t.waybillNo}</dd></div> : null}
        <div><dt>Driver</dt><dd>{t.driverName ?? "—"}</dd></div>
        {t.invoiceNo ? <div><dt>Invoice</dt><dd>{t.invoiceNo}</dd></div> : null}
      </dl>
      <table>
        <tbody>
          <tr><th>Gross{t.grossBridge ? ` · ${BRIDGE[t.grossBridge].toLowerCase()}${t.grossAt ? `, ${time(t.grossAt)}` : ""}` : ""}</th><td>{kg(t.grossKg)}</td></tr>
          <tr><th>Tare{t.tareBridge ? ` · ${BRIDGE[t.tareBridge].toLowerCase()}${t.tareAt ? `, ${time(t.tareAt)}` : ""}` : ""}</th><td>{kg(t.tareKg)}</td></tr>
          <tr className="net"><th>Net</th><td>{kg(t.netKg)}</td></tr>
        </tbody>
      </table>
      {t.reviewStatus ? <p className="note">{handWeight(t) ? `${handWeight(t) === "gross" ? "Loaded" : "Empty"} weight logged` : "Logged"} by hand by {t.operatorName}: {t.reason}{t.supervisor ? `, authorised by ${t.supervisor}` : ""}.</p> : null}
      <footer><span>Weighbridge operator</span><span>Driver</span><span>Printed {time(new Date().toISOString())}</span></footer>
      <p className="mark"><ShieldCheck className="size-3" /> Recorded weights never change. <FileText className="size-3" /> {t.ticketNo}</p>
    </div>
  );
}
