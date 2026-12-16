"use client";

import * as React from "react";
import { Button, Dialog, Field, Input, toast } from "@pms/ui";
import { ShieldOff } from "lucide-react";
import { authenticatorRequest } from "@/lib/authenticator";

export function AuthenticatorDisable({ open, digits = 6, walletProtected, mfaRequired, onClose, onDisabled }: {
  open: boolean; digits?: number; walletProtected: boolean; mfaRequired: boolean; onClose: () => void; onDisabled: () => void;
}) {
  const [code, setCode] = React.useState("");
  const [error, setError] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const input = React.useRef<HTMLInputElement>(null);
  React.useEffect(() => { if (open) { setCode(""); setError(""); } }, [open]);

  const disable = async (event: React.FormEvent) => {
    event.preventDefault();
    if (busy || code.length !== digits) return;
    setBusy(true); setError("");
    try {
      await authenticatorRequest("disable", "POST", { code });
      setCode("");
      toast.success("Authenticator turned off");
      onDisabled();
    } catch (e) {
      setError(e instanceof Error ? e.message : "The authenticator could not be turned off. Try again.");
      setCode(""); input.current?.focus();
    } finally { setBusy(false); }
  };

  return <Dialog open={open} onOpenChange={(next) => !next && !busy && onClose()} title="Turn off authenticator?" className="max-w-xl"
    footer={<><Button variant="ghost" disabled={busy} onClick={onClose}>Cancel</Button>
      <Button variant="danger" type="submit" form="authenticator-disable" disabled={code.length !== digits} loading={busy}><ShieldOff />Turn off authenticator</Button></>}>
    <form id="authenticator-disable" onSubmit={disable} className="topup">
      <p className="text-sm text-fg">This removes all authenticator apps connected to your account. Your password and any passkeys stay in place.</p>
      {walletProtected ? <p className="text-sm text-muted">Payments from your wallet still require two-factor confirmation. You may need to set up an authenticator again before paying.</p> : null}
      {mfaRequired ? <p className="text-sm text-muted">Your organisation requires two-factor sign-in. You may be asked to set up an authenticator again at your next sign-in.</p> : null}
      <Field label={`${digits}-digit code`} hint="Enter the current code from your authenticator app to confirm.">
        <Input ref={input} autoFocus value={code} inputMode="numeric" autoComplete="one-time-code" maxLength={digits} disabled={busy}
          onChange={(event) => { setCode(event.target.value.replace(/\D/g, "").slice(0, digits)); setError(""); }}
          aria-invalid={!!error} aria-describedby={error ? "authenticator-disable-error" : undefined} className="text-center font-mono text-2xl tracking-[.35em]" />
      </Field>
      <p className="text-xs text-muted">Lost access to your authenticator? Ask your administrator to reset it.</p>
      {error ? <p id="authenticator-disable-error" role="alert" className="rounded-lg bg-danger-soft p-3 text-sm text-danger">{error}</p> : null}
    </form>
  </Dialog>;
}
