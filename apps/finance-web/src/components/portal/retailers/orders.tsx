"use client";

import { Badge, Button, cn, Dialog, Field, money, relative, Textarea, toNumber, number } from "@pms/ui";
import { Ban, Check, CheckCheck, CircleDot, Clock3, HandHelping, MapPin, PackageCheck, Store, Truck, X } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { tint } from "@/components/portal/team/model";
import { api, useAction } from "@/lib/api";
import { type Check as StockCheck, dayWords, initials, qty, type RetailerLine, type RetailerOrder, type RetailerOrderDetail, type Standing, statusOf } from "@/lib/stock";

const REFRESH = ["/api/v1/portal"];

/* ================================================================== the order's progress */

/** The payment step, where the order has one: paid, on credit, being checked, or still to pay. */
export type PayStage = { label: string; done: boolean; note: string };

type Stage = { label: string; done?: boolean; now?: boolean; bad?: boolean; when?: string | null; wait?: string; note?: string };

/**
 * Placed → approved → (paid →) collected (or delivered), drawn as a track that fills as the order moves. A declined or
 * cancelled order stops where it stopped, in red. Payment comes before the bags go, so its step sits before the last.
 */
export function Tracker({ o, owner, distributor, pay = null }: { o: RetailerOrder; owner: boolean; distributor?: string; pay?: PayStage | null }) {
  const stopped = o.status === "DECLINED" || o.status === "CANCELLED";
  const last = o.handover === "DELIVER" ? "Delivered" : "Collected";
  const paidUp = !pay || pay.done;
  const stages: Stage[] = stopped
    ? [
      { label: "Placed", done: true, when: o.created_at },
      { label: o.status === "DECLINED" ? "Declined" : "Cancelled", bad: true, when: o.status === "DECLINED" ? o.decided_at : o.cancelled_at },
    ]
    : [
      { label: "Placed", done: true, when: o.created_at },
      { label: "Approved", done: o.status !== "WAITING", now: o.status === "WAITING", when: o.decided_at, wait: owner ? "Your turn" : `Waiting for ${distributor ?? "them"}` },
      ...(pay ? [{ label: pay.label, done: pay.done, now: !pay.done && o.status !== "WAITING", note: pay.note }] : []),
      { label: last, done: o.status === "DELIVERED", now: o.status === "APPROVED" && paidUp, when: o.delivered_at,
        wait: o.handover === "DELIVER" ? (owner ? "Deliver it" : "On its way soon") : owner ? "Hand it over" : "Ready to collect" },
    ];
  const lastDone = stages.reduce((m, s, i) => (s.done || s.bad ? i : m), 0);
  const progress = lastDone / Math.max(1, stages.length - 1);
  return (
    <div className={cn("ro-track", stopped && "is-stopped")} style={{ "--n": stages.length, "--p": progress } as React.CSSProperties} aria-label={`Progress: ${statusOf(o.status, o.handover, owner, distributor).label}`}>
      {stages.map((s, i) => (
        <div key={s.label} className={cn("ro-step", s.done && "is-done", s.now && "is-now", s.bad && "is-bad")}>
          <span className="ro-step-dot">{s.bad ? <X /> : s.done ? <Check /> : s.now ? <CircleDot /> : <Clock3 />}</span>
          <b>{s.label}</b>
          <small>{s.note ?? (s.when && (s.done || s.bad) ? relative(s.when) : s.now && s.wait ? s.wait : i === stages.length - 1 && !s.done ? "Next" : "")}</small>
        </div>
      ))}
    </div>
  );
}

/* ================================================================== what the store says */

/** Each line against the store: enough free, after what other paid orders have set aside? Unpaid orders take nothing. */
export function StoreChecks({ checks, lines }: { checks?: StockCheck[]; lines: RetailerLine[] }) {
  if (!checks?.length) return null;
  return (
    <div className="grid gap-1.5">
      {checks.map((c) => {
        const l = lines.find((x) => x.sku === c.sku);
        const room = toNumber(c.inStore) - toNumber(c.promised);
        return (
          <div key={c.sku} className={cn("ro-check", !c.enough && "is-short")}>
            <span className="flex min-w-0 items-center gap-1.5">{c.enough ? <PackageCheck className="size-3.5 shrink-0" /> : <Ban className="size-3.5 shrink-0" />}
              <span className="truncate">{l?.description ?? c.sku}</span></span>
            <span className="shrink-0 tabular">{c.enough ? `${qty(c.leftAfter, l?.uom)} left after` : `Only ${qty(Math.max(0, room), l?.uom)} free`}</span>
          </div>
        );
      })}
    </div>
  );
}

export function limitWords(s?: Standing | null): string | null {
  if (!s || s.monthlyLimit == null || s.percent == null) return null;
  const used = s.limitUnit === "GHS" ? money(s.value ?? 0, { decimals: false }) : `${toNumber(s.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 1 })} t`;
  const of = s.limitUnit === "GHS" ? money(s.monthlyLimit, { decimals: false }) : `${toNumber(s.monthlyLimit).toLocaleString("en-GH")} t`;
  return `${used} of ${of} this month`;
}

/* ================================================================== the card */

/** One retailer order on the board or in a list. */
export function OrderCard({ o, owner, i = 0, distributor, actions = true }: { o: RetailerOrder; owner: boolean; i?: number; distributor?: string; actions?: boolean }) {
  const st = statusOf(o.status, o.handover, owner, distributor);
  const short = o.checks?.some((c) => !c.enough);
  return (
    <article className={cn("ro-card", short && o.status !== "DELIVERED" && "is-short")} style={{ "--i": i } as React.CSSProperties} aria-label={o.order_no}>
      <Link href={`/portal/retailer-orders/${o.id}`} className="grid gap-2.5">
        <div className="flex items-start gap-2.5">
          {owner ? <span className={cn("ro-avatar", tint(o.retailer_id))}>{initials(o.retailer_name)}</span> : null}
          <div className="min-w-0 flex-1">
            <p className="truncate text-[13.5px] font-semibold text-ink">{owner ? o.retailer_name : o.lines.map((l) => l.description).join(", ")}</p>
            <p className="font-mono text-[11.5px] text-muted">{o.order_no} · {relative(o.created_at)}</p>
          </div>
          <Badge tone={st.tone}>{st.label}</Badge>
        </div>
        <p className="text-[12.5px] text-fg">{o.lines.map((l) => `${qty(l.quantity, l.uom)}${owner ? ` ${l.description}` : ""}`).join(" · ")}</p>
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[11.5px] text-muted">
          <span className="flex items-center gap-1">{o.handover === "DELIVER" ? <Truck className="size-3.5" /> : <Store className="size-3.5" />}
            {o.handover === "DELIVER" ? `Deliver · ${o.deliver_to}` : "Collect"}</span>
          <span className={cn("flex items-center gap-1", (o.date_passed || o.due) && o.status !== "DELIVERED" && "font-semibold text-warn")}><Clock3 className="size-3.5" />{dayWords(o.wanted_on)}</span>
          {o.total != null ? <span className="ml-auto font-semibold text-ink tabular">{money(o.total)}</span> : null}
        </div>
        {o.note ? <p className="line-clamp-2 rounded-lg bg-surface-2 px-2.5 py-1.5 text-[12px] italic text-muted">“{o.note}”</p> : null}
      </Link>
      {owner && o.status !== "DELIVERED" ? <StoreChecks checks={o.checks} lines={o.lines} /> : null}
      {owner && o.standing && o.status === "WAITING" && limitWords(o.standing) ? <p className="text-[11.5px] text-faint">{limitWords(o.standing)}</p> : null}
      {actions && owner && (o.status === "WAITING" || o.status === "APPROVED") ? (
        <OrderActions o={o} can={{ approve: o.status === "WAITING", decline: o.status === "WAITING", handOver: true, cancel: o.status === "APPROVED", orderAgain: false }} owner compact blocked={!!short} />
      ) : null}
    </article>
  );
}

/* ================================================================== actions */

const DECLINE_REASONS = ["That product has run out", "Over your limit this month", "We can't deliver there", "Call me about this order"];

/** Approve, decline, hand over and cancel, with a reason where the other side needs one. */
export function OrderActions({ o, can, owner, compact = false, blocked = false, onDone }: {
  o: RetailerOrder; can: RetailerOrderDetail["can"]; owner: boolean; compact?: boolean; blocked?: boolean; onDone?: () => void;
}) {
  const [ask, setAsk] = React.useState<null | "decline" | "handOver" | "cancel">(null);
  const [note, setNote] = React.useState("");
  React.useEffect(() => { if (ask) setNote(""); }, [ask]);
  const who = o.retailer_name;
  const deliver = o.handover === "DELIVER";
  const act = useAction(({ path, body }: { path: string; body?: unknown }) => api(`/api/v1/portal/retailer-orders/${o.id}/${path}`, { method: "POST", body }), {
    success: (_, { path }) => path === "approve" ? `Approved. ${who} is told it's ${deliver ? "coming" : "ready to collect"}.`
      : path === "decline" ? `Declined. ${who} is told why.`
        : path === "hand-over" ? `${o.order_no} ${deliver ? "delivered" : "collected"}. The bags have left your stock.`
          : owner ? `Cancelled. ${who} is told why.` : "Cancelled. Your distributor is no longer asked for it.",
    invalidate: REFRESH,
    onSuccess: () => { setAsk(null); onDone?.(); },
  });
  const size = compact ? "sm" : "md";
  const busy = (p: string) => act.isPending && act.variables?.path === p;

  return (
    <>
      <div className={cn("flex flex-wrap gap-2", compact && "border-t border-border pt-2.5")}>
        {can.approve && owner ? <Button size={size} variant="primary" disabled={blocked} loading={busy("approve")} title={blocked ? "Not enough in your store" : undefined}
          onClick={() => act.mutate({ path: "approve" })}><Check />Approve</Button> : null}
        {can.handOver && owner ? <Button size={size} variant={can.approve ? "secondary" : "primary"} disabled={blocked} onClick={() => setAsk("handOver")}>
          {deliver ? <Truck /> : <HandHelping />}{can.approve ? (deliver ? "Delivered now" : "Collected now") : deliver ? "Mark delivered" : "Mark collected"}</Button> : null}
        {can.decline && owner ? <Button size={size} variant="ghost" onClick={() => setAsk("decline")}><X />Decline</Button> : null}
        {can.cancel ? <Button size={size} variant="ghost" onClick={() => setAsk("cancel")}><Ban />Cancel{owner ? "" : " order"}</Button> : null}
      </div>

      <Dialog open={ask === "decline"} onOpenChange={(v) => !v && setAsk(null)} title={`Decline ${o.order_no}?`}
        description={`${who} is told why. Nothing was set aside for this order, so your free stock stays the same.`}
        footer={<><Button variant="ghost" onClick={() => setAsk(null)}>Keep it</Button>
          <Button variant="danger" disabled={note.trim().length < 3} loading={busy("decline")} onClick={() => act.mutate({ path: "decline", body: { note: note.trim() } })}><X />Decline</Button></>}>
        <div className="grid gap-3">
          <div className="flex flex-wrap gap-1.5">{DECLINE_REASONS.map((r) => <button key={r} type="button" onClick={() => setNote(r)}
            className={cn("rounded-full border px-2.5 py-1 text-[12px] transition", note === r ? "border-accent bg-accent-soft text-accent-ink" : "border-border text-muted hover:border-accent")}>{r}</button>)}</div>
          <Field label="Why"><Textarea rows={3} autoFocus value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Tell them, so they can order again" /></Field>
        </div>
      </Dialog>

      <Dialog open={ask === "handOver"} onOpenChange={(v) => !v && setAsk(null)} title={deliver ? `Delivered to ${who}?` : `Collected by ${who}?`}
        description={<>These leave your stock now{deliver && o.deliver_to ? <>, delivered to <b>{o.deliver_to}</b></> : null}. {who} is told.</>}
        footer={<><Button variant="ghost" onClick={() => setAsk(null)}>Not yet</Button>
          <Button variant="primary" loading={busy("hand-over")} onClick={() => act.mutate({ path: "hand-over" })}><CheckCheck />{deliver ? "Yes, delivered" : "Yes, collected"}</Button></>}>
        <ul className="grid gap-1.5">
          {o.lines.map((l) => <li key={l.sku} className="flex items-center justify-between rounded-xl bg-surface-2 px-3 py-2 text-[13px]"><span className="text-fg">{l.description}</span><b className="tabular text-ink">−{qty(l.quantity, l.uom)}</b></li>)}
        </ul>
        {deliver && o.deliver_to ? <p className="mt-3 flex items-center gap-1.5 text-[12.5px] text-muted"><MapPin className="size-3.5" />{o.deliver_to}</p> : null}
      </Dialog>

      <Dialog open={ask === "cancel"} onOpenChange={(v) => !v && setAsk(null)} title={`Cancel ${o.order_no}?`}
        description={owner ? `${who} is told why. If they had paid, their bags are free to sell again.` : "Your distributor is no longer asked for it."}
        footer={<><Button variant="ghost" onClick={() => setAsk(null)}>Keep it</Button>
          <Button variant="danger" disabled={owner && note.trim().length < 3} loading={busy("cancel")} onClick={() => act.mutate({ path: "cancel", body: { note: note.trim() || null } })}><Ban />Cancel it</Button></>}>
        <Field label={owner ? "Why" : "Why (optional)"}><Textarea rows={3} autoFocus value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} /></Field>
      </Dialog>
    </>
  );
}
