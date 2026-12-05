"use client";

import { Button, Dialog, Field, Textarea } from "@pms/ui";
import { CheckCheck, X } from "lucide-react";
import * as React from "react";
import { api, useAction } from "@/lib/api";
import type { OrderView } from "@/lib/sales";

export type Approval = {
  order: OrderView;
  lines: { sku: string; description: string; quantity: string; uom: string; tonnes: string; net: string }[];
  standing: Standing;
  datePassed: boolean;
};

export type Standing = {
  needsApproval: boolean; limitUnit: "TONNES" | "GHS" | null; monthlyLimit: string | null; tonnes: string; value: string | null;
  orders: number; percent: number | null; remaining: string | null;
};

export type Approvals = { pending: Approval[]; decided: OrderView[] };

const INVALIDATE = ["/api/v1/portal"];
const REASONS = ["Too much for this week", "Wrong product", "Choose another day", "Talk to me first"];

/** The owner's two answers to a retailer's order: approve it (it goes to Golden Cement as theirs) or decline it with a reason. */
export function ReviewActions({ order, size = "sm", onDone, datePassed = false }: {
  order: Pick<OrderView, "id" | "orderNo" | "createdName">; size?: "sm" | "md"; onDone?: () => void; datePassed?: boolean;
}) {
  const [declining, setDeclining] = React.useState(false);
  const first = (order.createdName ?? "").split(" ")[0] || "the retailer";
  const approve = useAction(() => api(`/api/v1/portal/retailers/approvals/${order.id}/approve`, { method: "POST", body: {} }), {
    success: `${order.orderNo} approved: it's with Golden Cement now`, invalidate: INVALIDATE, onSuccess: () => onDone?.(),
  });
  return (
    <>
      <div className="flex flex-wrap gap-2">
        <Button size={size} variant="ghost" className="text-bad hover:text-bad" onClick={() => setDeclining(true)}><X />Decline</Button>
        <Button size={size} variant="primary" loading={approve.isPending} disabled={datePassed}
          title={datePassed ? "The date has passed: decline it so they can choose a new one" : undefined}
          onClick={() => approve.mutate(undefined)}><CheckCheck />Approve</Button>
      </div>
      <DeclineDialog open={declining} orderId={order.id} orderNo={order.orderNo} who={first}
        onClose={() => setDeclining(false)} onDone={() => { setDeclining(false); onDone?.(); }} />
    </>
  );
}

function DeclineDialog({ open, orderId, orderNo, who, onClose, onDone }: {
  open: boolean; orderId: string; orderNo: string; who: string; onClose: () => void; onDone: () => void;
}) {
  const [note, setNote] = React.useState("");
  React.useEffect(() => { if (open) setNote(""); }, [open]);
  const decline = useAction(() => api(`/api/v1/portal/retailers/approvals/${orderId}/decline`, { method: "POST", body: { note } }), {
    success: `${orderNo} declined. ${who} can change it and send it again.`, invalidate: INVALIDATE, onSuccess: onDone,
  });
  const ready = note.trim().length >= 3;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Decline ${orderNo}?`}
      description={`It goes back to ${who} with your reason. They can change it and send it again, or cancel it.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="danger" disabled={!ready} loading={decline.isPending} onClick={() => decline.mutate(undefined)}><X />Decline</Button></>}>
      <div className="grid gap-3">
        <div className="flex flex-wrap gap-1.5">
          {REASONS.map((r) => (
            <button key={r} type="button" onClick={() => setNote(r)}
              className="rounded-full border border-border bg-surface px-2.5 py-1 text-[12px] text-muted transition hover:border-accent hover:text-fg aria-pressed:border-accent aria-pressed:bg-accent-soft aria-pressed:text-accent-ink"
              aria-pressed={note === r}>{r}</button>
          ))}
        </div>
        <Field label="Why" hint={`${who} sees this on the order.`}>
          <Textarea rows={3} value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} placeholder="Say what to change" />
        </Field>
      </div>
    </Dialog>
  );
}

/** "12 of 40 t this month" for a retailer's monthly limit, or what they have ordered when there is none. */
export function limitText(s: Standing, money: (v: string) => string): string {
  if (!s.limitUnit || s.monthlyLimit == null) return `${trim(s.tonnes)} t this month · no limit`;
  if (s.limitUnit === "TONNES") return `${trim(s.tonnes)} of ${trim(s.monthlyLimit)} t this month`;
  return s.value != null ? `${money(s.value)} of ${money(s.monthlyLimit)} this month` : `${s.percent ?? 0}% of the monthly limit`;
}

export const trim = (v: string | number | null | undefined) => {
  const n = Number(v ?? 0);
  return Number.isInteger(n) ? n.toLocaleString("en-GH") : n.toLocaleString("en-GH", { maximumFractionDigits: 2 });
};
