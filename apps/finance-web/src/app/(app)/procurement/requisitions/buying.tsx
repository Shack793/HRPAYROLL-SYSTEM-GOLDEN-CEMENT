// The two ways procurement buys an approved requisition: ask suppliers for quotes, or order from one supplier.
"use client";

import { Button, Dialog, Field, Input, money, NativeSelect, Textarea, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import * as React from "react";
import { today } from "@/components/toolbar";
import { api, useAction } from "@/lib/api";
import { tooShort } from "@/lib/operations";
import { type Options, type Order, PROC, type QuoteRequest, type Requisition } from "@/lib/procurement";
import { initialTerms, invalidate, SupplierPicker, type Terms, TermsFields, termsBody, termsProblem, useSuppliers } from "../parts";

export function QuoteRequestDialog({ r, options, onClose }: { r: Requisition; options: Options | undefined; onClose: () => void }) {
  const router = useRouter();
  const suppliers = useSuppliers(true);
  const [ids, setIds] = React.useState<string[]>([]);
  const [closesOn, setClosesOn] = React.useState(today(7));
  const [note, setNote] = React.useState("");
  const first = today();
  const last = today(90);
  const send = useAction(() => api<QuoteRequest>(`${PROC}/requisitions/${r.id}/quote-request`, {
    method: "POST", body: { supplierIds: ids, closesOn, note: note.trim() || undefined },
  }), { success: "Quote request opened", invalidate, onSuccess: (q) => { onClose(); router.push(`/procurement/quotes?open=${q.id}`); } });
  const needed = options && toNumber(r.estimatedTotal) >= toNumber(options.smallPurchaseLimit) ? options.quotesRequired : 1;
  const dayOk = closesOn >= first && closesOn <= last;
  const ok = ids.length >= needed && dayOk;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Open a quote request" description={`${r.reqNo}: ${r.title}`} className="max-w-xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Open request</Button></>}>
      <div className="grid gap-4">
        <p className="text-[12.5px] text-muted">Pick the suppliers you will ask for a price. Record each quote here when you get it, from a visit, a call or paper.</p>
        <SupplierPicker suppliers={suppliers.data} selected={ids} onChange={setIds} />
        {ids.length < needed ? <p className="text-[12.5px] text-warn">This purchase needs quotes from at least {needed} supplier{needed === 1 ? "" : "s"}.</p> : null}
        <Field label="Quotes wanted by" error={dayOk ? undefined : "From today to 90 days ahead."}>
          <Input type="date" value={closesOn} min={first} max={last} onChange={(e) => setClosesOn(e.target.value)} />
        </Field>
        <Field label="Note (optional)"><Textarea rows={2} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

export function DirectOrderDialog({ r, options, onClose }: { r: Requisition; options: Options | undefined; onClose: () => void }) {
  const router = useRouter();
  const suppliers = useSuppliers(true);
  const methods = options?.categories.find((c) => c.code === r.category)?.receive ?? [];
  const [t, setT] = React.useState<Terms>(() => ({ ...initialTerms(r.lines ?? [], options?.defaultSite ?? "Golden Cement factory, Tsopoli"), deliverBy: r.neededBy < today() ? today() : r.neededBy }));
  const reasonNeeded = !!options && toNumber(r.estimatedTotal) >= toNumber(options.smallPurchaseLimit) && r.urgency !== "URGENT";
  const send = useAction(() => api<Order>(`${PROC}/requisitions/${r.id}/order`, {
    method: "POST", body: { supplierId: t.supplierId, reason: t.reason.trim() || undefined, terms: termsBody(t, true) },
  }), { success: "Order placed", invalidate, onSuccess: (o) => { onClose(); router.push(`/procurement/orders?open=${o.id}`); } });
  const problem = termsProblem(t, true);
  const ok = !!t.supplierId && !problem && (!reasonNeeded || t.reason.trim().length >= 3);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Order directly" description={`${r.reqNo}: ${r.title}, estimate ${money(r.estimatedTotal)}`}
      className="max-w-2xl" footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Place order</Button></>}>
      <div className="grid gap-4">
        <Field label="Supplier">
          <NativeSelect value={t.supplierId} onChange={(e) => setT({ ...t, supplierId: e.target.value })}>
            <option value="">Choose…</option>
            {(suppliers.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </NativeSelect>
        </Field>
        <Field label={reasonNeeded ? "Why one supplier" : "Why one supplier (optional)"} error={reasonNeeded ? tooShort(t.reason, 3) : undefined}
          hint={reasonNeeded ? `Over the small-purchase limit: say why no quotes are asked (single source, contract supplier).` : "Small or urgent purchases can be ordered without quotes."}>
          <Textarea rows={2} value={t.reason} maxLength={500} onChange={(e) => setT({ ...t, reason: e.target.value })} />
        </Field>
        <TermsFields t={t} setT={setT} options={options} priceEditable methods={methods} />
        <p className="text-[12.5px] text-muted">The general manager approves the order too if it comes to more than the approved estimate plus the allowed margin.</p>
      </div>
    </Dialog>
  );
}
