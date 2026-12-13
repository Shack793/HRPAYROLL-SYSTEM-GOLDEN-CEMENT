"use client";

import { Button, Dialog, Input, Spinner } from "@pms/ui";
import { KeyRound, ShieldCheck, Smartphone } from "lucide-react";
import * as React from "react";
import { api } from "@/lib/api";
import { authenticatorRequest, EnrollmentError, type AuthenticatorStatus } from "@/lib/authenticator";
import { purposeOf, registerSecondFactorHost, type SecondFactorAsk, type SecondFactorStatus } from "@/lib/second-factor";
import { AuthenticatorSetup } from "@/components/authenticator-setup";

/** Wallet confirmation stays on the current page. Keycloak verifies the code; the API verifies its signed proof. */
export function SecondFactorPrompt({ portal }: { portal: boolean }) {
  const [setupOpen, setSetupOpen] = React.useState(false);
  const [ask, setAsk] = React.useState<SecondFactorAsk | null>(null);
  const [status, setStatus] = React.useState<SecondFactorStatus | null>(null);
  const [digits, setDigits] = React.useState(6);
  const [code, setCode] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [loading, setLoading] = React.useState(false);
  const [error, setError] = React.useState("");
  const [help, setHelp] = React.useState("");
  const pending = React.useRef<SecondFactorAsk | null>(null);
  const input = React.useRef<HTMLInputElement>(null);

  const finish = React.useCallback((confirmed: boolean) => {
    const current = pending.current;
    pending.current = null;
    setAsk(null); setCode(""); setError(""); setHelp(""); setSetupOpen(false);
    current?.resolve(confirmed);
  }, []);

  React.useEffect(() => registerSecondFactorHost((next) => {
    pending.current?.resolve(false);
    pending.current = next;
    setCode(""); setError(""); setHelp(""); setStatus(null); setAsk(next);
  }), []);

  React.useEffect(() => {
    if (!ask) return;
    let live = true;
    setLoading(true);
    Promise.all([
      portal ? api<SecondFactorStatus>("/api/v1/portal/second-factor") : Promise.resolve(null),
      authenticatorRequest<AuthenticatorStatus>(),
    ]).then(([next, authenticator]) => {
      if (!live) return;
      setStatus(next ? { ...next, authenticator: authenticator.enabled } : null);
      setDigits(authenticator.digits ?? 6);
    }).catch(() => { if (live) setError("The sign-in service could not be reached. Try entering your code again shortly."); })
      .finally(() => { if (live) setLoading(false); });
    return () => { live = false; };
  }, [ask, portal]);

  const confirm = async (event: React.FormEvent) => {
    event.preventDefault();
    if (busy || loading || code.length !== digits) return;
    setBusy(true); setError("");
    try {
      await authenticatorRequest("confirm", "POST", { code });
      const current = portal ? await api<SecondFactorStatus>("/api/v1/portal/second-factor") : null;
      if (portal && (!current?.confirmedUntil || new Date(current.confirmedUntil).getTime() <= Date.now())) {
        setError("Your confirmation could not be checked. Wait for a new code and try again.");
        return;
      }
      finish(true); // useAction retries the original order/payment, with its form and files intact.
    } catch (e) {
      setError(e instanceof Error ? e.message : "That code could not be verified. Try again.");
      if (e instanceof EnrollmentError && e.code === "AUTHENTICATOR_REQUIRED") {
        setStatus((previous) => previous ? { ...previous, authenticator: false } : previous);
      }
      setCode(""); input.current?.focus();
    } finally { setBusy(false); }
  };

  const firstTime = status?.authenticator === false;
  const purpose = purposeOf(ask?.detail);

  return <>
    <AuthenticatorSetup open={setupOpen} onClose={() => setSetupOpen(false)} continueLabel="Continue to code entry" onComplete={() => {
      setSetupOpen(false);
      setStatus((previous) => previous ? { ...previous, authenticator: true } : previous);
      setHelp("Your authenticator is ready. Wait for a new code in the app, then enter it here.");
    }} />
    <Dialog open={!!ask && !setupOpen} onOpenChange={(open) => !open && !busy && finish(false)} title="Confirm it's you" className="max-w-xl"
      footer={<><Button variant="ghost" disabled={busy} onClick={() => finish(false)}>Cancel</Button>
        {firstTime ? <Button variant="primary" onClick={() => setSetupOpen(true)}><Smartphone />Set up authenticator</Button>
          : <Button variant="primary" type="submit" form="wallet-code-confirmation" disabled={loading || code.length !== digits} loading={busy}><KeyRound />Verify and continue</Button>}
      </>}>
      <div className="topup">
        <div className="flex items-start gap-3">
          <ShieldCheck className="mt-0.5 size-5 shrink-0 text-accent-ink" />
          <p className="text-sm text-fg">{purpose ? `Enter your authenticator code to ${purpose}.` : "Enter your authenticator code to continue."}</p>
        </div>
        {loading ? <p role="status" className="flex items-center gap-2 text-sm text-muted"><Spinner />Checking your authenticator…</p>
          : firstTime ? <p className="text-sm text-muted">Set up an authenticator app to protect payments from your wallet.</p>
          : <form id="wallet-code-confirmation" onSubmit={confirm} className="topup-step">
            <label className="grid gap-2 text-sm font-medium" htmlFor="wallet-confirmation-code">{digits}-digit code</label>
            <Input ref={input} id="wallet-confirmation-code" autoFocus value={code} inputMode="numeric" autoComplete="one-time-code" maxLength={digits}
              disabled={busy} onChange={(event) => { setCode(event.target.value.replace(/\D/g, "").slice(0, digits)); setError(""); }}
              aria-invalid={!!error} aria-describedby={error ? "wallet-code-error" : "wallet-code-help"} className="text-center font-mono text-2xl tracking-[.35em]" />
            <p id="wallet-code-help" className="text-sm text-muted">{help || `Use the current code in your authenticator app. One confirmation covers ${status?.minutes ?? 15} minutes.`}</p>
          </form>}
        {error ? <p id="wallet-code-error" role="alert" className="rounded-lg bg-danger-soft p-3 text-sm text-danger">{error}</p> : null}
      </div>
    </Dialog>
  </>;
}
