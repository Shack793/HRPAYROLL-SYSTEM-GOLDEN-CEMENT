"use client";

import { cn, money, toNumber } from "@pms/ui";
import { Section } from "@/components/toolbar";
import type { SlipView, SoldSoFar as Sold } from "@/lib/sales";

/**
 * What has been sold of an order so far. Each truck is invoiced as it leaves the gate (a Golden Cement truck once its delivery
 * is confirmed), so the order is sold truck by truck: trucks still to come are in neither the accounts nor sales.
 */
export function SoldSoFar({ sold, slips }: { sold: Sold; slips: SlipView[] }) {
  const trucks = Math.max(sold.trucks, 0);
  if (!trucks) return null;
  const invoiced = toNumber(sold.invoiced);
  const total = toNumber(sold.total);
  const all = sold.trucksInvoiced >= trucks;
  const share = total > 0 ? Math.min(100, Math.round((invoiced / total) * 100)) : 0;
  const open = slips.filter((s) => s.status !== "CANCELLED");
  const cancelled = slips.length - open.length;
  // One segment per truck, in truck order: filled once it is invoiced, half-lit while it is weighed out and waiting at the gate.
  const segments = (open.length ? open : Array.from({ length: trucks }, () => null)).map((s, i) => ({
    key: s?.id ?? `t${i}`,
    state: s?.invoiceId ? "sold" : s && s.status === "DISPATCHED" ? "out" : "waiting",
    label: s ? `Truck ${i + 1}${s.vehicleReg ? ` · ${s.vehicleReg}` : ""}` : `Truck ${i + 1}`,
  }));
  const paid = sold.paid != null ? toNumber(sold.paid) : null;
  const held = sold.held != null ? toNumber(sold.held) : 0;
  const returned = sold.returned != null ? toNumber(sold.returned) : 0;
  const figures = 2 + (all ? 0 : 1) + (returned > 0 ? 1 : 0);

  return (
    <Section title="Sold so far">
      <div className="grid gap-4 rounded-xl border border-border bg-surface p-4" data-testid="sold-so-far">
        <div className="flex flex-wrap items-end justify-between gap-x-6 gap-y-1">
          <p className="text-[13px] text-muted">
            <span className="text-[22px] font-semibold tracking-tight text-fg tabular">{money(invoiced)}</span>
            <span className="ml-1.5">{all ? "sold" : `of ${money(total)}`}</span>
          </p>
          <p className={cn("text-[12.5px] font-medium tabular", all ? "text-good" : "text-muted")}>
            {all ? `All ${trucks === 1 ? "invoiced" : `${trucks} trucks invoiced`}` : `${sold.trucksInvoiced} of ${trucks} trucks invoiced · ${share}%`}
            {cancelled ? <span className="text-muted">{` · ${cancelled} cancelled`}</span> : null}
          </p>
        </div>

        <ol className="flex gap-1.5" aria-label="Trucks invoiced">
          {segments.map((s) => (
            <li key={s.key} title={`${s.label}: ${s.state === "sold" ? "invoiced" : s.state === "out" ? "weighed out, invoiced as it leaves" : "to come"}`}
              className={cn("h-2 flex-1 rounded-full transition-colors duration-500",
                s.state === "sold" ? "bg-accent" : s.state === "out" ? "bg-accent/40" : "bg-surface-3")} />
          ))}
        </ol>

        {paid != null ? (
          <dl className={cn("grid gap-3 border-t border-border pt-3 text-[12px]",
            figures === 4 ? "grid-cols-2 sm:grid-cols-4" : figures === 3 ? "grid-cols-3" : "grid-cols-2")}>
            <Figure label="Paid" value={money(paid)} />
            <Figure label="Used by invoices" value={money(Math.min(invoiced, paid))} />
            {all ? null : <Figure label="Held for trucks to come" value={money(held)} />}
            {returned > 0 ? <Figure label="Back to the wallet" value={money(returned)} /> : null}
          </dl>
        ) : (
          <dl className="grid grid-cols-2 gap-3 border-t border-border pt-3 text-[12px]">
            <Figure label="Billed to the account" value={money(invoiced)} />
            <Figure label="Still to invoice" value={money(Math.max(0, total - invoiced))} />
          </dl>
        )}
      </div>
    </Section>
  );
}

function Figure({ label, value }: { label: string; value: string }) {
  return (
    <div className="grid gap-0.5">
      <dt className="text-muted">{label}</dt>
      <dd className="font-semibold text-fg tabular">{value}</dd>
    </div>
  );
}
