"use client";

import { Badge, Button, Dialog, Field, Input, money, relative, Textarea, toNumber } from "@pms/ui";
import { BadgePercent } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import type { OrderDetail } from "@/lib/sales";

type PriceLine = { sku: string; description: string; quantity: string; uom: string; listPrice: string; price: string };
type SpecialPrice = {
  request: null | {
    id: string; status: "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED"; reason: string; lines: PriceLine[];
    net_before: string; net_after: string; discount: string; requested_name: string; requested_at: string;
    decided_name: string | null; decided_at: string | null; decision_note: string | null; request_no: string | null;
    signatures: number; approvals_required: number | null; signers: string[];
  };
  canAsk: boolean;
  approvedId: string | null;
};

const per = (uom: string) => (uom === "BAG" ? "bag" : "t");

/**
 * A price below the list for one order (item 10). A sales officer asks, the sales manager reviews and the finance manager
 * approves; when the sales manager asks, it goes straight to the finance manager.
 */
export function SpecialPricePanel({ orderId, lines }: { orderId: string; lines: OrderDetail["lines"] }) {
  const q = useApi<SpecialPrice>(`/api/v1/sales/orders/${orderId}/special-price`);
  const [asking, setAsking] = React.useState(false);
  const withdraw = useAction(() => api(`/api/v1/sales/orders/${orderId}/special-price/withdraw`, { method: "POST" }), {
    success: "Special price request withdrawn", invalidate: ["/api/v1/sales", "/api/v1/approvals"],
  });
  const r = q.data?.request;
  if (!q.data || (!r && !q.data.canAsk)) return null;
  const showRequest = r && (r.status === "PENDING" || r.status === "APPROVED" || (r.status === "REJECTED" && !q.data.approvedId));

  return (
    <div className="grid gap-2 rounded-xl border border-border bg-surface-2 p-3.5">
      <div className="flex flex-wrap items-center gap-2">
        <BadgePercent className="size-4 text-accent" />
        <p className="text-[13.5px] font-semibold text-fg">Special price</p>
        {showRequest ? <Badge tone={r.status === "APPROVED" ? "good" : r.status === "PENDING" ? "warn" : "bad"} dot={false}>
          {r.status === "APPROVED" ? "Approved" : r.status === "PENDING" ? "Waiting for approval" : "Not approved"}
        </Badge> : null}
        <div className="ml-auto flex gap-2">
          {r?.status === "PENDING" ? <Button size="sm" variant="ghost" loading={withdraw.isPending} onClick={() => withdraw.mutate(undefined)}>Withdraw</Button> : null}
          {q.data.canAsk ? <Button size="sm" onClick={() => setAsking(true)}>{r?.status === "APPROVED" ? "Ask again" : "Ask for a special price"}</Button> : null}
        </div>
      </div>
      {showRequest ? (
        <div className="grid gap-1 text-[12.5px]">
          {r.lines.map((l) => (
            <p key={l.sku} className="text-fg">{l.description}: <span className="font-semibold tabular">{money(l.price)}</span>
              <span className="text-faint"> /{per(l.uom)}, list {money(l.listPrice)}</span></p>
          ))}
          <p className="text-muted">Discount {money(r.discount)} before tax · {r.reason}</p>
          <p className="text-faint">
            {r.request_no ? `${r.request_no} · ` : ""}asked by {r.requested_name} {relative(r.requested_at)}
            {r.status === "PENDING"
              ? (r.signers.length ? ` · signed by ${r.signers.join(", ")}` : r.approvals_required === 2 ? " · sales manager, then finance manager" : " · finance manager")
              : r.decided_name ? ` · ${r.status === "APPROVED" ? "approved" : "decided"} by ${r.decided_name}${r.decision_note ? `: ${r.decision_note}` : ""}` : ""}
          </p>
        </div>
      ) : null}
      <AskDialog open={asking} onClose={() => setAsking(false)} orderId={orderId} lines={lines} />
    </div>
  );
}

function AskDialog({ open, onClose, orderId, lines }: { open: boolean; onClose: () => void; orderId: string; lines: OrderDetail["lines"] }) {
  const products = lines.filter((l) => l.kind === "PRODUCT");
  const [prices, setPrices] = React.useState<Record<string, string>>({});
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (open) { setPrices({}); setReason(""); } }, [open]);
  const asked = products.filter((l) => toNumber(prices[l.sku]) > 0);
  const before = products.reduce((s, l) => s + toNumber(l.net), 0);
  const after = products.reduce((s, l) => s + (toNumber(prices[l.sku]) > 0 ? toNumber(prices[l.sku]) * toNumber(l.quantity) : toNumber(l.net)), 0);
  const bad = asked.some((l) => toNumber(prices[l.sku]) >= toNumber(l.listPrice || l.unitPrice));
  const m = useAction(() => api(`/api/v1/sales/orders/${orderId}/special-price`, {
    body: { reason, lines: asked.map((l) => ({ sku: l.sku, price: prices[l.sku] })) },
  }), { success: "Special price sent for approval", invalidate: ["/api/v1/sales", "/api/v1/approvals"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Ask for a special price"
      description="Prices before tax. The finance manager approves it before the order is approved."
      footer={<><Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" loading={m.isPending} disabled={!asked.length || bad || reason.trim().length < 5} onClick={() => m.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4">
        {products.map((l) => {
          const list = toNumber(l.listPrice || l.unitPrice);
          const over = toNumber(prices[l.sku]) >= list && toNumber(prices[l.sku]) > 0;
          return (
            <Field key={l.sku} label={`${l.description} · ${toNumber(l.quantity).toLocaleString("en-GH")} ${l.uom === "BAG" ? "bags" : "t"} · list ${money(list)} /${per(l.uom)}`}
              error={over ? `Must be below ${money(list)}` : undefined}>
              <Input inputMode="decimal" value={prices[l.sku] ?? ""} placeholder={`Leave empty to keep ${money(l.unitPrice)}`} className="tabular"
                onChange={(e) => setPrices((p) => ({ ...p, [l.sku]: e.target.value.replace(/[^0-9.]/g, "") }))} />
            </Field>
          );
        })}
        {asked.length && !bad ? (
          <div className="flex justify-between rounded-lg border border-border bg-surface-2 px-3 py-2 text-[13px]">
            <span className="text-muted">Order before tax: {money(before)} → <span className="font-semibold text-fg">{money(after)}</span></span>
            <span className="font-semibold tabular text-fg">−{money(before - after)}</span>
          </div>
        ) : null}
        <Field label="Why this customer"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} rows={3}
          placeholder="e.g. 3,000 bags a month for the Kasoa road project; matching a competitor's quote" /></Field>
      </div>
    </Dialog>
  );
}
