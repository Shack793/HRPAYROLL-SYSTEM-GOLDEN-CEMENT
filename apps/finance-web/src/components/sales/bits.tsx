"use client";

import { Badge, cn, relative } from "@pms/ui";
import { ArrowRight, Check as CheckIcon, CircleAlert, OctagonX, PencilLine } from "lucide-react";
import * as React from "react";
import { type Amendment, type Check, CHECK_LABEL, type OrderStatus, SLIP_META, type SlipStatus, STATUS_META, STEPS, stepOf } from "@/lib/sales";

export function OrderBadge({ status, portal = false, className, review, paidHeld = false }: { status: OrderStatus; portal?: boolean; className?: string; review?: string | null; paidHeld?: boolean }) {
  if (paidHeld && status === "CREDIT_HOLD") return <Badge tone="warn" className={className}>{portal ? "Paid: with Accounts" : "Paid, account on hold"}</Badge>;
  // A retailer's order the distributor hasn't approved yet is a draft to everyone else; say where it is.
  if (portal && ["DRAFT", "RETURNED"].includes(status) && review === "PENDING") return <Badge tone="warn" className={className}>Waiting for approval</Badge>;
  if (portal && status === "DRAFT" && review === "DECLINED") return <Badge tone="bad" className={className}>Declined</Badge>;
  const m = STATUS_META[status] ?? { label: status, tone: "neutral" as const };
  return <Badge tone={m.tone} className={className}>{portal && m.portal ? m.portal : m.label}</Badge>;
}

/** A slip's place on the way out. Dispatched is weighed out; it has left the plant, and is invoiced, once the gate let it out. */
export function SlipBadge({ status, left }: { status: SlipStatus; left?: string | null }) {
  const m = status === "DISPATCHED" && left === null ? { label: "Weighed out", tone: "accent" as const } : SLIP_META[status] ?? { label: status, tone: "neutral" as const };
  return <Badge tone={m.tone}>{m.label}</Badge>;
}

/** Where an order is on its way from "sent" to "delivered". */
export function Progress({ status, className }: { status: OrderStatus; className?: string }) {
  const at = stepOf(status);
  if (at === null) {
    return <p className={cn("text-[13px] text-muted", className)}>{status === "REJECTED" ? "This order was not accepted." : "This order was cancelled."}</p>;
  }
  const held = status === "CREDIT_HOLD";
  const back = status === "RETURNED";
  return (
    <ol className={cn("grid grid-cols-6 gap-1.5", className)} aria-label="Order progress">
      {STEPS.map((s, i) => {
        const done = i < at || (i === at && ["DELIVERED", "CLOSED"].includes(status));
        const current = i === at && !done;
        return (
          <li key={s.label} className="grid gap-1.5" aria-current={current ? "step" : undefined}>
            <span className={cn("h-1.5 rounded-full transition-colors",
              done ? "bg-accent" : current ? (held ? "bg-bad" : back ? "bg-violet" : "bg-accent/45") : "bg-surface-3")} />
            <span className={cn("truncate text-[11.5px] font-medium", done || current ? "text-fg" : "text-faint")}>
              {current && held ? "Payment" : current && back ? "Changes" : s.label}
            </span>
          </li>
        );
      })}
    </ol>
  );
}

const LEVEL = {
  ok: { icon: <CheckIcon />, cls: "bg-good-soft text-good" },
  warn: { icon: <CircleAlert />, cls: "bg-warn-soft text-warn" },
  stop: { icon: <OctagonX />, cls: "bg-bad-soft text-bad" },
};

/** The facts the sales manager weighs before approving. */
export function Checks({ checks, compact = false }: { checks: Check[]; compact?: boolean }) {
  return (
    <ul className={cn("grid", compact ? "gap-1" : "gap-2")}>
      {checks.map((c) => (
        <li key={c.key + c.text} className="flex items-start gap-2.5">
          <span className={cn("mt-0.5 grid size-5 shrink-0 place-items-center rounded-full [&_svg]:size-3", LEVEL[c.level].cls)}>{LEVEL[c.level].icon}</span>
          <span className={cn("min-w-0 leading-snug", compact ? "text-[12.5px]" : "text-[13px]")}>
            <span className="font-semibold text-fg">{CHECK_LABEL[c.key] ?? (c.key.startsWith("stock-") ? "Stock" : c.key)}</span>
            <span className="text-muted"> · {c.text}</span>
          </span>
        </li>
      ))}
    </ul>
  );
}

/**
 * An approved order changed afterwards: who changed it and when, and each change against what the sales manager approved,
 * the approved value struck through beside the new one.
 */
export function ChangesSinceApproval({ amendment: a, title = "Changed after approval", note, compact = false, className }: {
  amendment: Amendment; title?: string; note?: React.ReactNode; compact?: boolean; className?: string;
}) {
  return (
    <section aria-label={title} className={cn("rounded-xl border border-warn/35 bg-warn-soft/60", compact ? "p-3" : "p-4", className)}>
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span className="grid size-6 shrink-0 place-items-center rounded-full bg-warn/15 text-warn [&_svg]:size-3.5"><PencilLine /></span>
        <p className={cn("font-semibold text-ink", compact ? "text-[12.5px]" : "text-[13.5px]")}>{title}</p>
        {a.by || a.at ? <p className="text-[12px] text-muted">{[a.by, a.at ? relative(a.at) : null].filter(Boolean).join(" · ")}</p> : null}
      </div>
      {note ? <p className={cn("mt-1.5 text-muted", compact ? "text-[12px]" : "text-[12.5px]")}>{note}</p> : null}
      {a.changes.length ? <ChangeRows changes={a.changes} compact={compact} className="mt-2.5" />
        : <p className="mt-2 text-[12.5px] text-muted">Saved again with nothing changed.</p>}
    </section>
  );
}

/** A labelled number in a quiet tile. */
export function Tile({ label, value, sub, tone, className }: {
  label: string; value: React.ReactNode; sub?: React.ReactNode; tone?: "good" | "warn" | "bad"; className?: string;
}) {
  return (
    <div className={cn("rounded-xl border border-border bg-surface p-4 shadow-card", className)}>
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={cn("mt-1 text-[22px] font-semibold leading-tight tabular text-ink",
        tone === "good" && "text-good", tone === "warn" && "text-warn", tone === "bad" && "text-bad")}>{value}</p>
      {sub ? <p className="mt-1 text-[12px] text-faint">{sub}</p> : null}
    </div>
  );
}

/**
 * What changed on an order, one line each: what, what it was (struck through), what it is now. Stacked (what above its values)
 * for a narrow column.
 */
export function ChangeRows({ changes, compact = false, stacked = false, className }: {
  changes: { what: string; before: string; after: string }[]; compact?: boolean; stacked?: boolean; className?: string;
}) {
  return (
    <ul className={cn("grid", compact ? "gap-1" : "gap-1.5", className)}>
      {changes.map((c, i) => (
        <li key={`${c.what}-${i}`} className={cn("grid items-baseline gap-x-3 gap-y-0.5", !stacked && "sm:grid-cols-[minmax(0,180px)_minmax(0,1fr)]", compact ? "text-[12.5px]" : "text-[13px]")}>
          <span className="min-w-0 break-words font-medium text-fg">{c.what}</span>
          <span className="flex min-w-0 flex-wrap items-baseline gap-x-1.5">
            <span className="text-faint line-through decoration-faint/60" aria-label={`was ${c.before}`}>{c.before}</span>
            <ArrowRight className="size-3 shrink-0 self-center text-warn" aria-hidden />
            <span className="font-semibold text-ink" aria-label={`now ${c.after}`}>{c.after}</span>
          </span>
        </li>
      ))}
    </ul>
  );
}
