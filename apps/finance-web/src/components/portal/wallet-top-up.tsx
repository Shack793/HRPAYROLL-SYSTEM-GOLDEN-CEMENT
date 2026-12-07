"use client";

import { Button, cn, Dialog, Field, Input, money, toNumber } from "@pms/ui";
import { Building2, Check, Copy, FileText, Plus, RefreshCw, Smartphone, Trash2, UploadCloud } from "lucide-react";
import * as React from "react";
import { useGroupedField } from "@/components/grouped-field";
import { uploadEvidence } from "@/components/portal/claim-media";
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
            <Field label="Amount paid (GH₵)"><Input {...amountField} placeholder="0.00" /></Field>
            <Field label="Paid on"><Input type="date" value={paidOn} min={today(-30)} max={today()} onChange={(e) => setPaidOn(e.target.value)} /></Field>
            <Field label="Reference" hint={method === "MOMO" ? "The transaction ID in the MoMo message" : "From the bank slip or transfer"} className="sm:col-span-2">
              <Input value={ref} maxLength={200} onChange={(e) => setRef(e.target.value)} />
            </Field>
            <div className="sm:col-span-2">
              <ProofDrop file={file} onFile={setFile} busy={save.isPending} progress={progress} method={method} />
            </div>
          </div>
        </section>
      </div>
    </Dialog>
  );
}

/** Golden Cement's account for the chosen method, as an admin set it in Settings → Company, with a copy button. */
function PayTo({ method, details }: { method: Method; details: string }) {
  const [copied, setCopied] = React.useState(false);
  React.useEffect(() => { setCopied(false); }, [method, details]);
  React.useEffect(() => { if (!copied) return; const t = setTimeout(() => setCopied(false), 1800); return () => clearTimeout(t); }, [copied]);
  if (!details) return null;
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

/* ------------------------------------------------------------------ the proof */

const PROOF_TYPES = ["image/jpeg", "image/png", "image/webp", "image/heic", "application/pdf"];
const PROOF_MAX = 5 * 1024 * 1024;
const PREVIEWABLE = ["image/jpeg", "image/png", "image/webp"];

const fileSize = (bytes: number) => bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
const fileKind = (f: File) => f.type === "application/pdf" ? "PDF" : f.type.replace("image/", "").toUpperCase();

/**
 * The proof of payment: a drop zone to tap or drop a photo or PDF into, then a card with a preview of what was chosen,
 * its size, and buttons to replace or remove it. Checks type and size here so a wrong file is caught before sending.
 */
function ProofDrop({ file, onFile, busy, progress, method }: { file: File | null; onFile: (f: File | null) => void; busy: boolean; progress: number; method: Method }) {
  const input = React.useRef<HTMLInputElement>(null);
  const [over, setOver] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [preview, setPreview] = React.useState<string | null>(null);
  React.useEffect(() => {
    if (!file || !PREVIEWABLE.includes(file.type)) { setPreview(null); return; }
    const u = URL.createObjectURL(file);
    setPreview(u);
    return () => URL.revokeObjectURL(u);
  }, [file]);
  React.useEffect(() => { if (!file) setError(null); }, [file]);

  const take = (f: File | undefined | null) => {
    if (!f) return;
    if (!PROOF_TYPES.includes(f.type)) { setError("Choose a photo (JPG, PNG, WebP, HEIC) or a PDF."); return; }
    if (f.size > PROOF_MAX) { setError(`That file is ${fileSize(f.size)}. Choose one up to 5 MB.`); return; }
    if (!f.size) { setError("That file is empty. Choose another one."); return; }
    setError(null);
    onFile(f);
  };
  const choose = () => input.current?.click();
  const what = method === "MOMO" ? "the MoMo message" : "the bank slip or transfer";

  return (
    <div className="proof">
      <p className="proof-label" id="proof-label">Proof of payment</p>
      <input ref={input} type="file" className="sr-only" tabIndex={-1} aria-hidden accept={PROOF_TYPES.join(",")} disabled={busy}
        onChange={(e) => { take(e.target.files?.[0]); e.target.value = ""; }} />
      {file ? (
        <div className={cn("proof-card", busy && "is-busy")}>
          <span className="proof-thumb" aria-hidden>
            {preview ? <img src={preview} alt="" /> : <span className="proof-thumb-doc"><FileText /><b>{fileKind(file)}</b></span>}
          </span>
          <div className="min-w-0 flex-1">
            <p className="proof-name" title={file.name}>{file.name}</p>
            <p className="proof-meta">{fileKind(file)} · {fileSize(file.size)}</p>
            {busy ? (
              <div className="proof-progress" role="progressbar" aria-label="Sending your proof" aria-valuenow={progress} aria-valuemin={0} aria-valuemax={100}>
                <span style={{ width: `${progress}%` }} />
              </div>
            ) : <p className="proof-ok"><Check aria-hidden />Ready to send</p>}
          </div>
          {busy ? <span className="proof-percent tabular">{progress}%</span> : (
            <div className="proof-actions">
              <Button size="sm" variant="ghost" onClick={choose}><RefreshCw />Replace</Button>
              <Button size="icon-sm" variant="ghost" aria-label="Remove the file" onClick={() => onFile(null)}><Trash2 /></Button>
            </div>
          )}
        </div>
      ) : (
        <button type="button" aria-labelledby="proof-label proof-hint" aria-describedby={error ? "proof-error" : undefined} disabled={busy}
          className={cn("proof-drop", over && "is-over", error && "is-bad")} onClick={choose}
          onDragOver={(e) => { e.preventDefault(); setOver(true); }} onDragLeave={() => setOver(false)}
          onDrop={(e) => { e.preventDefault(); setOver(false); take(e.dataTransfer.files?.[0]); }}>
          <span className="proof-drop-icon" aria-hidden><UploadCloud /></span>
          <span className="proof-drop-title">{over ? "Drop it here" : <>Add a photo or PDF of {what}</>}</span>
          <span className="proof-drop-hint" id="proof-hint">Tap to choose a file, or drag it here</span>
          <span className="proof-drop-types" aria-hidden><i>JPG</i><i>PNG</i><i>HEIC</i><i>PDF</i><em>up to 5 MB</em></span>
        </button>
      )}
      {error ? <p className="proof-error" id="proof-error" role="alert">{error}</p> : null}
    </div>
  );
}
