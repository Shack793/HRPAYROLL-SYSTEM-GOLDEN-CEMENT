"use client";

import { Button, cn, Dialog, Field, Input, money, toNumber } from "@pms/ui";
import { Building2, Check, Copy, Plus, Smartphone } from "lucide-react";
import * as React from "react";
import { useGroupedField } from "@/components/grouped-field";
import { FilePreviews, uploadEvidence } from "@/components/portal/claim-media";
import { today } from "@/components/toolbar";
import { useAction } from "@/lib/api";
import type { WalletPayTo } from "@/lib/sales";

type Method = "BANK_TRANSFER" | "MOMO";

const METHODS: { id: Method; label: string; hint: string; icon: React.ReactNode }[] = [
  { id: "BANK_TRANSFER", label: "Bank transfer or deposit", hint: "At the bank or by internet banking", icon: <Building2 /> },
  { id: "MOMO", label: "Mobile money", hint: "From your phone", icon: <Smartphone /> },
];

/**
 * Adding money to the wallet: the distributor pays Golden Cement by bank or mobile money, then tells us here with the
 * reference and proof. The cashier checks it like any payment; once found, it lands in the wallet for the next order.
 */
export function TopUpDialog({ open, onClose, payTo }: { open: boolean; onClose: () => void; payTo?: WalletPayTo | null }) {
  const [amount, setAmount] = React.useState("");
  const [method, setMethod] = React.useState<Method>("BANK_TRANSFER");
  const [ref, setRef] = React.useState("");
  const [paidOn, setPaidOn] = React.useState(today());
  const [file, setFile] = React.useState<File | null>(null);
  const [progress, setProgress] = React.useState(0);
  const files = React.useMemo(() => (file ? [file] : []), [file]);
  const amountField = useGroupedField(amount, setAmount);
  React.useEffect(() => { if (open) { setAmount(""); setRef(""); setFile(null); setPaidOn(today()); setProgress(0); } }, [open]);

  const value = toNumber(amount);
  const details = (method === "MOMO" ? payTo?.momo : payTo?.bank)?.trim() ?? "";
  const save = useAction(() => {
    const fd = new FormData();
    fd.append("amount", String(value));
    fd.append("method", method);
    fd.append("reference", ref.trim());
    fd.append("paidOn", paidOn);
    if (file) fd.append("file", file);
    return uploadEvidence("/api/v1/portal/wallet/top-ups", fd, setProgress);
  }, { success: () => `Thank you. The cashier will check your ${money(value)} and add it to your wallet`, invalidate: ["/api/v1/portal"], onSuccess: onClose });

  const missing = value <= 0 ? "Enter the amount you paid" : !ref.trim() ? "Enter the reference" : !file ? "Attach your proof of payment" : null;

  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} className="max-w-xl" title="Top up your wallet"
      description="Pay Golden Cement by bank or mobile money, then tell us here. The cashier checks it and adds it to your wallet."
      footer={<>
        {missing && !save.isPending ? <p className="mr-auto self-center text-[12px] text-faint">{missing}</p> : null}
        <Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!!missing} loading={save.isPending} onClick={() => save.mutate(undefined)}><Plus />Send top-up</Button>
      </>}>
      <div className="topup">
        <section className="topup-step" aria-labelledby="topup-pay">
          <h3 id="topup-pay" className="topup-step-title"><span aria-hidden>1</span>Pay Golden Cement</h3>
          <div className="topup-methods" role="radiogroup" aria-label="How you paid">
            {METHODS.map((m) => (
              <button key={m.id} type="button" role="radio" aria-checked={method === m.id} onClick={() => setMethod(m.id)} className={cn("topup-method", method === m.id && "is-on")}>
                <span className="topup-method-icon" aria-hidden>{m.icon}</span>
                <span className="min-w-0"><span className="topup-method-label">{m.label}</span><span className="topup-method-hint">{m.hint}</span></span>
              </button>
            ))}
          </div>
          <PayTo method={method} details={details} />
        </section>

        <section className="topup-step" aria-labelledby="topup-tell">
          <h3 id="topup-tell" className="topup-step-title"><span aria-hidden>2</span>Tell us what you paid</h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Amount paid (GH₵)"><Input {...amountField} placeholder="0.00" aria-describedby="topup-amount-note" /></Field>
            <Field label="Paid on"><Input type="date" value={paidOn} min={today(-30)} max={today()} onChange={(e) => setPaidOn(e.target.value)} /></Field>
            <Field label="Reference" hint={method === "MOMO" ? "The transaction ID in the MoMo message" : "From the bank slip or transfer"} className="sm:col-span-2">
              <Input value={ref} maxLength={200} onChange={(e) => setRef(e.target.value)} />
            </Field>
            <Field label="Proof of payment" hint="A photo or PDF of the slip or the MoMo message" className="sm:col-span-2">
              <Input type="file" disabled={save.isPending} accept="image/jpeg,image/png,image/webp,image/heic,application/pdf" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
            </Field>
            {files.length || save.isPending ? (
              <div className="sm:col-span-2">
                <FilePreviews files={files} />
                {save.isPending ? <p role="status" className="text-xs text-muted">Sending · {progress}%<progress aria-label="Top-up upload" className="mt-2 h-1.5 w-full" value={progress} max={100} /></p> : null}
              </div>
            ) : null}
          </div>
          <p id="topup-amount-note" className="topup-note">
            {value > 0 ? <>Once the cashier finds it, <b className="tabular">{money(value)}</b> is added to your wallet and pays for your next order.</>
              : "Once the cashier finds your payment, it's added to your wallet and pays for your next order."}
          </p>
        </section>
      </div>
    </Dialog>
  );
}

/** Golden Cement's account for the chosen method, with a copy button; or who to ask when finance hasn't set it. */
function PayTo({ method, details }: { method: Method; details: string }) {
  const [copied, setCopied] = React.useState(false);
  React.useEffect(() => { setCopied(false); }, [method, details]);
  React.useEffect(() => { if (!copied) return; const t = setTimeout(() => setCopied(false), 1800); return () => clearTimeout(t); }, [copied]);
  if (!details) {
    return <p className="topup-payto is-missing">Ask your sales officer for Golden Cement&apos;s {method === "MOMO" ? "mobile money number" : "bank account"}.</p>;
  }
  return (
    <div className="topup-payto">
      <div className="min-w-0 flex-1">
        <p className="topup-payto-label">{method === "MOMO" ? "Send mobile money to" : "Pay into"}</p>
        <p className="topup-payto-value">{details}</p>
      </div>
      <Button size="sm" variant="ghost" aria-label={copied ? "Copied" : "Copy the account details"}
        onClick={() => { void navigator.clipboard?.writeText(details).then(() => setCopied(true)).catch(() => undefined); }}>
        {copied ? <Check /> : <Copy />}{copied ? "Copied" : "Copy"}
      </Button>
    </div>
  );
}
