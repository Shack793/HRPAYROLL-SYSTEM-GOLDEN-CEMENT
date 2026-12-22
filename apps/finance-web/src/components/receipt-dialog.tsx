"use client";

import type { CustomerView } from "@pms/api-client";
import { Button, cn, date, Dialog, Field, Input, money, PAYMENT_METHODS, Segmented, Textarea, toNumber } from "@pms/ui";
import { CircleCheck } from "lucide-react";
import { useRouter } from "next/navigation";
import * as React from "react";
import { api, newKey, useAction, useApi } from "@/lib/api";
import { CustomerPicker, type PickedCustomer } from "./customer-picker";
import { MoneyInput } from "./toolbar";

type OpenItems = {
  invoices: { id: string; invoiceNo: string; invoiceDate: string; dueDate: string; total: string; balance: string; status: string; daysOverdue: number }[];
  openTotal: string;
  credit: string;
};
type Result = { receiptId: string; receiptNo: string; settled: string; applied: string; unapplied: string; duplicate: boolean };

const REF_HINT: Record<string, string> = {
  CASH: "Optional for cash",
  BANK_TRANSFER: "Bank transaction or FT reference",
  CHEQUE: "Cheque number",
  MTN_MOMO: "MoMo transaction ID",
  TELECEL_CASH: "Telecel Cash transaction ID",
  AT_MONEY: "AT Money transaction ID",
  CARD: "Card terminal approval code",
};

/**
 * Records money received. Applies it oldest first unless the cashier picks invoices; anything left
 * over waits on the account as credit. Withholding certificates are captured where the customer is an agent.
 */
export function ReceiptDialog({ open, onClose, customerId, invoiceId, invoicePayment = false }: { open: boolean; onClose: () => void; customerId?: string | null; invoiceId?: string | null; invoicePayment?: boolean }) {
  const router = useRouter();
  const [customer, setCustomer] = React.useState<PickedCustomer | null>(null);
  const [method, setMethod] = React.useState("BANK_TRANSFER");
  const [amount, setAmount] = React.useState("");
  const [reference, setReference] = React.useState("");
  const [payer, setPayer] = React.useState("");
  const [receivedAt, setReceivedAt] = React.useState("");
  const [wht, setWht] = React.useState("");
  const [whtCert, setWhtCert] = React.useState("");
  const [vatwh, setVatwh] = React.useState("");
  const [vatwhCert, setVatwhCert] = React.useState("");
  const [note, setNote] = React.useState("");
  // While Golden Cement's own withholding exemption is valid, customers don't withhold tax.
  const exemptions = useApi<{ certificate_no: string; valid_to: string; state: string }[]>(open ? "/api/v1/tax/wht-exemptions" : null);
  const exempt = (exemptions.data ?? []).find((x) => x.state === "VALID");
  const [mode, setMode] = React.useState<"oldest" | "choose">("oldest");
  const [split, setSplit] = React.useState<Record<string, string>>({});
  const [paymentId, setPaymentId] = React.useState(newKey());
  const [done, setDone] = React.useState<Result | null>(null);

  const initial = useApi<CustomerView>(open && customerId && !customer ? `/api/v1/customers/${customerId}` : null);
  React.useEffect(() => {
    if (initial.data && !customer) setCustomer({ id: initial.data.id!, name: initial.data.name!, code: initial.data.code!, accountType: initial.data.accountType });
  }, [initial.data, customer]);

  const detail = useApi<CustomerView>(customer ? `/api/v1/customers/${customer.id}` : null);
  const items = useApi<OpenItems>(customer ? `/api/v1/receivables/customers/${customer.id}/open-items` : null);

  React.useEffect(() => {
    if (!open) return;
    setPaymentId(newKey());
    setDone(null);
    const now = new Date();
    setReceivedAt(new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 16));
  }, [open]);

  React.useEffect(() => {
    if (invoiceId && items.data) {
      const inv = items.data.invoices.find((i) => i.id === invoiceId);
      if (inv) {
        setMode("choose");
        setSplit({ [inv.id]: toNumber(inv.balance).toFixed(2) });
        if (!amount) setAmount(toNumber(inv.balance).toFixed(2));
      }
    }
    // only when the open items arrive
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [invoiceId, items.data]);

  const reset = () => {
    setCustomer(null); setAmount(""); setReference(""); setPayer(""); setWht(""); setWhtCert(""); setVatwh(""); setVatwhCert("");
    setNote(""); setMode("oldest"); setSplit({}); setDone(null);
  };
  const close = () => { reset(); onClose(); };

  const settled = toNumber(amount) + toNumber(wht) + toNumber(vatwh);
  const allocated = Object.values(split).reduce((s, v) => s + toNumber(v), 0);
  const c = detail.data;
  const targetInvoice = items.data?.invoices.find(i => i.id === invoiceId);

  const record = useAction(() => api<Result>("/api/v1/receivables/receipts", {
    body: {
      customerId: customer?.id, method, amount: toNumber(amount).toFixed(2),
      whtAmount: wht && !exempt ? toNumber(wht).toFixed(2) : null, whtCertificateNo: exempt ? null : whtCert || null,
      vatWithheldAmount: vatwh ? toNumber(vatwh).toFixed(2) : null, vatWithholdingCertificateNo: vatwhCert || null,
      reference: reference || null, payerName: payer || customer?.name, receivedAt: receivedAt ? new Date(receivedAt).toISOString() : null,
      paymentId: `ui-${paymentId}`, note: note || null,
      allocations: invoicePayment
        ? [{ invoiceId, amount: toNumber(targetInvoice?.balance).toFixed(2) }]
        : mode === "choose" ? Object.entries(split).filter(([, v]) => toNumber(v) > 0).map(([invoiceId, v]) => ({ invoiceId, amount: toNumber(v).toFixed(2) })) : [],
    },
  }), { invalidate: ["/api/v1/receivables", "/api/v1/billing", "/api/v1/customers", "/api/v1/command-centre", "/api/v1/wallets"], onSuccess: (r) => setDone(r) });

  const valid = customer && toNumber(amount) > 0 && (method === "CASH" || reference.trim()) && (mode === "oldest" || allocated <= settled + 0.001)
    && (exempt || !toNumber(wht) || whtCert.trim()) && (!toNumber(vatwh) || vatwhCert.trim())
    && (!invoicePayment || (targetInvoice && Math.abs(settled - toNumber(targetInvoice.balance)) < 0.005));

  if (done) {
    return (
      <Dialog open={open} onOpenChange={(o) => !o && close()} title={done.duplicate ? "Already recorded" : invoicePayment ? "Invoice paid" : "Receipt recorded"}
        footer={invoicePayment ? <Button variant="primary" onClick={close}>Done</Button> : <>
          <Button onClick={() => { reset(); setPaymentId(newKey()); }}>Record another</Button>
          <Button variant="primary" onClick={() => { const id = done.receiptId; close(); router.push(`/finance/receivables/receipts?open=${id}`); }}>Open receipt</Button>
        </>}>
        <div className="grid justify-items-center gap-3 py-2 text-center">
          <span className="grid size-12 place-items-center rounded-full bg-good-soft text-good"><CircleCheck className="size-6" /></span>
          <p className="font-mono text-[13px] text-muted">{done.receiptNo}</p>
          <p className="text-[26px] font-semibold text-ink tabular">{money(done.settled)}</p>
          <p className="max-w-sm text-[13.5px] text-muted">
            {money(done.applied)} applied to invoices{toNumber(done.unapplied) > 0 ? `; ${money(done.unapplied)} held on the account as credit` : ""}.
            {done.duplicate ? " This payment had been recorded before, so nothing new was posted." : ""}
          </p>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog open={open} onOpenChange={(o) => !o && close()} title={invoicePayment ? "Mark invoice as paid" : "Record a receipt"} className="max-w-2xl"
      footer={<>
        <span className="mr-auto self-center text-[12.5px] text-muted">{settled > 0 ? <>Settles <span className="font-semibold text-fg tabular">{money(settled)}</span></> : null}</span>
        <Button onClick={close}>Cancel</Button>
        <Button variant="primary" disabled={!valid} loading={record.isPending} onClick={() => record.mutate(undefined)}>{invoicePayment ? "Mark as Paid" : "Record receipt"}</Button>
      </>}>
      <div className="grid gap-5">
        {invoicePayment ? <div className="rounded-xl border border-border bg-accent-soft p-4">
          <p className="font-mono text-[13px] font-semibold text-ink">{targetInvoice?.invoiceNo ?? "Loading invoice…"}</p>
          <p className="mt-1 break-words text-[13px] text-muted">{customer?.name}</p>
          {targetInvoice ? <p className="mt-3 text-[18px] font-semibold text-ink tabular">{money(targetInvoice.balance)} outstanding</p> : null}
        </div> : <Field label="Distributor"><CustomerPicker value={customer} onChange={(v) => { setCustomer(v); setSplit({}); }} autoFocus={!customerId} /></Field>}
        {!invoicePayment && items.data && customer ? (
          <p className="-mt-3 text-[12.5px] text-muted">
            Owes <span className="font-semibold text-fg tabular">{money(items.data.openTotal)}</span> on {items.data.invoices.length} invoice{items.data.invoices.length === 1 ? "" : "s"}
            {toNumber(items.data.credit) > 0 ? <> · <span className="text-good">{money(items.data.credit)} credit on account</span></> : null}
          </p>
        ) : null}

        <Field label="How it was paid">
          <div className="flex flex-wrap gap-1.5">
            {PAYMENT_METHODS.map((m) => (
              <button key={m.value} type="button" onClick={() => setMethod(m.value)}
                className={cn("h-8 rounded-full border px-3 text-[12.5px] font-medium transition-colors",
                  method === m.value ? "border-accent bg-accent-soft text-accent-ink" : "border-border bg-surface text-muted hover:border-border-strong hover:text-fg")}>
                {m.label}
              </button>
            ))}
          </div>
        </Field>

        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Amount received"><MoneyInput id="rc-amount" value={amount} onChange={setAmount} /></Field>
          <Field label="Payment reference number"><Input placeholder={REF_HINT[method]} value={reference} onChange={(e) => setReference(e.target.value)} className="font-mono" /></Field>
          <Field label="Received"><Input type="datetime-local" value={receivedAt} onChange={(e) => setReceivedAt(e.target.value)} /></Field>
          <Field label="Paid by"><Input value={payer} onChange={(e) => setPayer(e.target.value)} placeholder={customer?.name ?? ""} /></Field>
        </div>

        {c?.whtAgent || c?.vatWithholdingAgent ? (
          <div className="grid gap-4 rounded-xl border border-border bg-surface-2 p-4">
            <p className="text-[13px] text-muted"><span className="font-medium text-fg">{c.name}</span> · Tax withholding</p>
            {c.whtAgent && exempt ? (
              <p className="text-[13px] text-fg">Golden Cement is exempt from withholding tax until {date(exempt.valid_to)} (certificate <span className="font-mono">{exempt.certificate_no}</span>): receive the full amount.</p>
            ) : c.whtAgent ? (
              <div className="grid gap-4 sm:grid-cols-2">
                <Field label="Withholding tax deducted" hint={<button type="button" className="text-accent hover:underline" onClick={() => setWht((toNumber(amount) * 0.025 / 0.975).toFixed(2))}>Work out 3% on goods</button>}>
                  <MoneyInput id="rc-wht" value={wht} onChange={setWht} />
                </Field>
                <Field label="WHT certificate number"><Input value={whtCert} onChange={(e) => setWhtCert(e.target.value)} className="font-mono" /></Field>
              </div>
            ) : null}
            {c.vatWithholdingAgent ? (
              <div className="grid gap-4 sm:grid-cols-2">
                <Field label="VAT withheld (7%)"><MoneyInput id="rc-vatwh" value={vatwh} onChange={setVatwh} /></Field>
                <Field label="VAT credit certificate number"><Input value={vatwhCert} onChange={(e) => setVatwhCert(e.target.value)} className="font-mono" /></Field>
              </div>
            ) : null}
          </div>
        ) : null}

        {invoicePayment && targetInvoice && Math.abs(settled - toNumber(targetInvoice.balance)) >= 0.005 ? <p className="text-[12.5px] text-warn">Payment and withholding must total {money(targetInvoice.balance)}.</p> : null}
        {!invoicePayment && customer && items.data?.invoices.length ? (
          <div className="grid gap-3">
            <div className="flex items-center justify-between gap-3">
              <span className="text-[13px] font-medium text-fg">Apply to</span>
              <Segmented value={mode} onChange={setMode} options={[{ value: "oldest", label: "Oldest first" }, { value: "choose", label: "Choose invoices" }]} />
            </div>
            {mode === "choose" ? (
              <div className="max-h-64 overflow-y-auto rounded-xl border border-border scrollbar-thin">
                {items.data.invoices.map((i) => {
                  const on = split[i.id] !== undefined;
                  return (
                    <label key={i.id} className={cn("flex items-center gap-3 border-b border-border px-3 py-2 text-[13px] last:border-0", on && "bg-accent-soft/40")}>
                      <input type="checkbox" checked={on} className="size-4 accent-[var(--accent)]"
                        onChange={(e) => setSplit((s) => {
                          const n = { ...s };
                          if (e.target.checked) n[i.id] = Math.min(toNumber(i.balance), Math.max(0, settled - allocated)).toFixed(2);
                          else delete n[i.id];
                          return n;
                        })} />
                      <span className="w-36 font-mono text-[12px]">{i.invoiceNo}</span>
                      <span className={cn("flex-1 text-[12px]", i.daysOverdue > 0 ? "text-bad" : "text-muted")}>due {date(i.dueDate)}{i.daysOverdue > 0 ? ` · ${i.daysOverdue}d late` : ""}</span>
                      <span className="w-28 text-right tabular text-muted">{money(i.balance)}</span>
                      <input disabled={!on} value={split[i.id] ?? ""} inputMode="decimal"
                        onChange={(e) => setSplit((s) => ({ ...s, [i.id]: e.target.value.replace(/[^0-9.]/g, "") }))}
                        className="h-8 w-28 rounded-md border border-border bg-surface px-2 text-right tabular outline-none focus:border-accent disabled:opacity-40" />
                    </label>
                  );
                })}
              </div>
            ) : (
              <p className="rounded-lg bg-surface-2 px-3 py-2.5 text-[12.5px] text-muted">Oldest invoices first · Excess stays as credit</p>
            )}
            {mode === "choose" ? (
              <p className={cn("text-right text-[12.5px]", allocated > settled + 0.001 ? "text-bad" : "text-muted")}>
                Allocated <span className="font-semibold tabular">{money(allocated)}</span> of {money(settled)}
                {allocated > settled + 0.001 ? " · more than was received" : settled - allocated > 0.004 ? ` · ${money(settled - allocated)} left as credit` : ""}
              </p>
            ) : null}
          </div>
        ) : null}

        <Field label="Note"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Optional" /></Field>
      </div>
    </Dialog>
  );
}
