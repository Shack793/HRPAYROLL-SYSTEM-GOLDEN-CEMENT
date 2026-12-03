"use client";

import { cn, date, money, toNumber } from "@pms/ui";
import { Ban, CircleCheck, CreditCard, HandCoins, Hourglass, ReceiptText, ShieldAlert } from "lucide-react";
import * as React from "react";
import type { SlipPayment } from "@/lib/operations";
import { PAYMENT_LABEL } from "@/lib/sales";

const STATE = {
  PAID: { label: "Paid", icon: CircleCheck, pill: "bg-good-soft text-good ring-good/25", ring: "border-good/35", bar: "bg-good", chip: "bg-good-soft text-good" },
  ON_CREDIT: { label: "On credit", icon: CreditCard, pill: "bg-accent-soft text-accent-ink ring-accent/25", ring: "border-accent/35", bar: "bg-accent", chip: "bg-accent-soft text-accent-ink" },
  NOT_PAID: { label: "Not paid", icon: Ban, pill: "bg-bad-soft text-bad ring-bad/25", ring: "border-bad/45", bar: "bg-bad", chip: "bg-bad-soft text-bad" },
  ON_HOLD: { label: "Account on hold", icon: ShieldAlert, pill: "bg-bad-soft text-bad ring-bad/25", ring: "border-bad/45", bar: "bg-bad", chip: "bg-bad-soft text-bad" },
} as const;

/** The money behind a loading slip: paid and verified, waiting for the cashier, or short. A truck loads only when it is cleared. */
export function PaymentCard({ payment: p, className }: { payment: SlipPayment; className?: string }) {
  const s = STATE[p.status] ?? STATE.NOT_PAID;
  const Icon = s.icon;
  const credit = p.method === "CREDIT";
  const needed = toNumber(p.needed);
  const share = credit
    ? (p.creditLimit && toNumber(p.creditLimit) > 0 ? Math.max(0, Math.min(1, toNumber(p.creditAvailable) / toNumber(p.creditLimit))) : 1)
    : needed <= 0 ? 1 : Math.max(0, Math.min(1, toNumber(p.available) / needed));
  const [width, setWidth] = React.useState(0);
  React.useEffect(() => {
    const id = requestAnimationFrame(() => setWidth(share));
    return () => cancelAnimationFrame(id);
  }, [share]);
  const truck = p.truckValue != null ? toNumber(p.truckValue) : null;

  return (
    <section aria-label="Payment" className={cn("pay-card overflow-hidden rounded-2xl border bg-surface shadow-[0_1px_0_rgba(0,0,0,0.02)]", s.ring, className)}>
      <header className="flex items-center justify-between gap-3 px-4 pt-3.5">
        <div className="flex min-w-0 items-center gap-2.5">
          <span className={cn("grid size-9 shrink-0 place-items-center rounded-xl [&_svg]:size-[18px]", s.chip)}><HandCoins /></span>
          <div className="min-w-0">
            <p className="text-[13.5px] font-semibold text-ink">Payment</p>
            <p className="truncate text-[11.5px] text-muted">{PAYMENT_LABEL[p.method] ?? p.method}</p>
          </div>
        </div>
        <span className={cn("pay-pill inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[12px] font-semibold ring-1", s.pill)}>
          <Icon className="size-3.5" />{s.label}
        </span>
      </header>

      <div className="px-4 pt-3">
        <div className="flex items-baseline justify-between gap-2 text-[11.5px]">
          <span className="text-muted">{credit ? "Credit available" : "Cleared for the load"}</span>
          <span className="font-semibold tabular text-fg">{Math.round(share * 100)}%</span>
        </div>
        <div className="mt-1.5 h-2 overflow-hidden rounded-full bg-surface-3" role="presentation">
          <span className={cn("block h-full rounded-full transition-[width] duration-700 ease-out", s.bar)} style={{ width: `${width * 100}%` }} />
        </div>
      </div>

      <dl className="grid grid-cols-2 gap-x-4 gap-y-1.5 px-4 py-3 text-[12.5px]">
        <dt className="text-muted">Order total</dt><dd className="text-right font-medium tabular text-ink">{money(p.orderTotal)}</dd>
        {truck != null ? <><dt className="text-muted">This truck</dt><dd className="text-right font-medium tabular text-ink">{money(truck)}</dd></> : null}
        {truck == null || Math.abs(needed - truck) > 0.01 ? <><dt className="text-muted">Still to load</dt><dd className="text-right tabular text-fg">{money(needed)}</dd></> : null}
        <dt className="text-muted">Paid and verified</dt><dd className={cn("text-right font-semibold tabular", toNumber(p.verified) > 0 ? "text-good" : "text-faint")}>{money(p.verified)}</dd>
        {p.awaitingCount > 0 ? (
          <><dt className="flex items-center gap-1 text-warn"><Hourglass className="size-3" />With the cashier</dt>
            <dd className="text-right tabular text-warn">{money(p.awaiting)}<span className="text-faint"> · {p.awaitingCount}</span></dd></>
        ) : null}
        {credit ? (
          <><dt className="text-muted">Credit available</dt><dd className="text-right tabular text-fg">{p.creditAvailable != null ? money(p.creditAvailable) : "—"}
            {p.creditLimit != null ? <span className="text-faint"> of {money(p.creditLimit, { decimals: false })}</span> : null}</dd></>
        ) : (
          <><dt className="text-muted">Cleared funds</dt><dd className="text-right tabular text-fg">{p.available != null ? money(p.available) : "—"}</dd></>
        )}
        {toNumber(p.shortfall) > 0 ? <><dt className="font-medium text-bad">Short by</dt><dd className="text-right font-semibold tabular text-bad">{money(p.shortfall)}</dd></> : null}
      </dl>

      {p.receipts.length ? (
        <ul className="flex flex-wrap gap-1.5 border-t border-border px-4 py-2.5">
          {p.receipts.slice(-4).map((r) => (
            <li key={r.receiptNo} className="inline-flex items-center gap-1.5 rounded-lg bg-surface-2 px-2 py-1 text-[11.5px] text-muted">
              <ReceiptText className="size-3 text-good" /><span className="font-mono text-fg">{r.receiptNo}</span>
              <span className="tabular">{money(r.amount, { decimals: false })}</span>{r.paidOn ? <span className="text-faint">{date(r.paidOn)}</span> : null}
            </li>
          ))}
        </ul>
      ) : null}

      {!p.cleared ? (
        <p className="flex items-start gap-2 bg-bad px-4 py-2.5 text-[12.5px] font-medium text-bad-fg" role="alert">
          <Ban className="mt-0.5 size-4 shrink-0" />
          <span>{p.status === "ON_HOLD" ? "Account on hold: don't load this truck." : `Don't load this truck: ${money(p.shortfall)} must be verified by the cashier first.`}</span>
        </p>
      ) : null}
    </section>
  );
}
