"use client";

import * as React from "react";
import { Button, Dialog, Input, Spinner } from "@pms/ui";
import { Check, Copy, ShieldCheck, Smartphone } from "lucide-react";
import { authenticatorRequest, EnrollmentError, type Enrollment, type AuthenticatorStatus } from "@/lib/authenticator";

type Stage = "loading" | "connect" | "verify" | "complete" | "error";

export function AuthenticatorSetup({ open, onClose, onComplete, continueLabel = "Done" }: {
  open: boolean; onClose: () => void; onComplete: () => void; continueLabel?: string;
}) {
  const [stage, setStage] = React.useState<Stage>("loading");
  const [enrollment, setEnrollment] = React.useState<Enrollment | null>(null);
  const [code, setCode] = React.useState("");
  const [name, setName] = React.useState("");
  const [error, setError] = React.useState("");
  const [errorCode, setErrorCode] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [manual, setManual] = React.useState(false);
  const [copied, setCopied] = React.useState(false);
  const [expires, setExpires] = React.useState(0);
  const [expired, setExpired] = React.useState(false);
  const generation = React.useRef(0);

  const begin = React.useCallback(async () => {
    const current = ++generation.current;
    setStage("loading"); setEnrollment(null); setCode(""); setName(""); setError(""); setErrorCode(""); setManual(false); setCopied(false); setExpired(false);
    try {
      const next = await authenticatorRequest<Enrollment>("begin", "POST", {});
      if (current !== generation.current) return;
      setEnrollment(next); setExpires(Date.now() + next.expiresIn * 1000); setStage("connect");
    } catch (e) {
      if (current !== generation.current) return;
      setError(e instanceof Error ? e.message : "Setup could not be started. Try again.");
      setErrorCode(e instanceof EnrollmentError ? e.code : "UNAVAILABLE"); setStage("error");
    }
  }, []);

  React.useEffect(() => {
    if (open) void begin();
    return () => { generation.current++; };
  }, [open, begin]);

  React.useEffect(() => {
    if (!open || !enrollment || stage === "complete") return;
    const timer = window.setInterval(() => {
      if (Date.now() >= expires) { setExpired(true); setEnrollment(null); setCode(""); setError("This setup has expired. Start again for a new QR code."); setErrorCode("SETUP_EXPIRED"); setStage("error"); }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [open, enrollment, expires, stage]);

  const close = () => {
    if (busy) return;
    generation.current++;
    setEnrollment(null); setCode("");
    // Also invalidate pending setup at Keycloak. Credentials already verified are never removed.
    if (stage !== "complete") void authenticatorRequest("", "DELETE").catch(() => undefined);
    onClose();
  };

  const verify = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!enrollment || busy || code.length !== enrollment.digits) return;
    const current = generation.current;
    setBusy(true); setError("");
    try {
      await authenticatorRequest("verify", "POST", { id: enrollment.id, code, name });
      if (current !== generation.current) return;
      setEnrollment(null); setCode(""); setStage("complete");
    } catch (e) {
      if (current !== generation.current) return;
      setError(e instanceof Error ? e.message : "Verification failed. Try again.");
      if (e instanceof EnrollmentError && ["SETUP_EXPIRED", "REAUTH_REQUIRED", "SIGNED_OUT"].includes(e.code)) {
        setEnrollment(null); setErrorCode(e.code); setStage("error");
      }
    } finally { setBusy(false); }
  };

  const reauthenticate = async () => {
    const status = await authenticatorRequest<AuthenticatorStatus>().catch(() => null);
    const returnTo = new URL(window.location.href);
    returnTo.searchParams.set("setupAuthenticator", "1");
    window.location.href = `/api/auth/login?reauth=${status?.enabled ? "2" : "1"}&returnTo=${encodeURIComponent(returnTo.pathname + returnTo.search)}`;
  };

  return <Dialog open={open} onOpenChange={(next) => !next && close()} title={stage === "complete" ? "Two-factor authentication enabled" : "Set up your authenticator"}
    className="max-w-xl"
    footer={stage === "complete" ? <Button variant="primary" onClick={onComplete}><Check />{continueLabel}</Button>
      : <><Button variant="ghost" disabled={busy} onClick={close}>Cancel</Button>
        {stage === "connect" ? <Button variant="primary" onClick={() => { setStage("verify"); setError(""); }}>I&apos;ve added it</Button> : null}
        {stage === "verify" ? <Button variant="primary" disabled={code.length !== enrollment?.digits} loading={busy} type="submit" form="authenticator-verify">Verify and enable</Button> : null}
      </>}>
    <div className="topup">
      {stage === "loading" ? <p role="status" className="flex items-center justify-center gap-3 py-12 text-muted"><Spinner />Preparing your secure setup…</p> : null}
      {stage === "connect" && enrollment ? <section className="topup-step" aria-labelledby="authenticator-connect">
        <h3 id="authenticator-connect" className="topup-step-title"><span aria-hidden>1</span>Connect your authenticator</h3>
        <p className="text-sm text-muted">In your authenticator app, choose <b>Add account</b> and scan this QR code.</p>
        {/* The QR is generated inside Keycloak, never sent to an external image service. */}
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src={enrollment.qr} alt="Scan this QR code with your authenticator app" width={220} height={220} className="mx-auto rounded-xl border border-border bg-white p-2" />
        <button type="button" onClick={() => setManual(!manual)} className="text-sm font-medium text-accent-ink underline">{manual ? "Hide setup key" : "Can’t scan? Enter a setup key"}</button>
        {manual ? <div className="topup-payto">
          <div className="min-w-0 flex-1">
          <p className="topup-payto-label">Setup key</p>
          <p className="text-sm text-muted">Choose a time-based account and enter this key. Codes have {enrollment.digits} digits and change every {enrollment.period} seconds.</p>
          <code className="topup-payto-value block select-all">{enrollment.secret}</code>
          </div>
          <Button size="sm" variant="ghost" onClick={async () => { try { await navigator.clipboard.writeText(enrollment.secret); setCopied(true); } catch { setError("Copy is unavailable. Select the key and copy it manually."); } }}><Copy />{copied ? "Copied" : "Copy setup key"}</Button>
        </div> : null}
        <details className="text-sm text-muted"><summary className="cursor-pointer">Need an authenticator app?</summary><p className="mt-2">Google Authenticator, Microsoft Authenticator and other apps supporting time-based codes work. On this phone, use the setup key above.</p></details>
      </section> : null}
      {stage === "verify" && enrollment ? <form id="authenticator-verify" onSubmit={verify} className="topup-step" aria-labelledby="authenticator-verify-title">
        <h3 id="authenticator-verify-title" className="topup-step-title"><span aria-hidden>2</span>Verify your code</h3>
        <label className="grid gap-2 text-sm font-medium">{enrollment.digits}-digit code
          <Input autoFocus inputMode="numeric" autoComplete="one-time-code" value={code} maxLength={enrollment.digits} aria-invalid={!!error} aria-describedby={error ? "authenticator-error" : undefined}
            onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, enrollment.digits))} className="text-center font-mono text-2xl tracking-[.35em]" />
        </label>
        <p className="text-sm text-muted">Enter the current code shown for Golden Cement in your app.</p>
        <label className="grid gap-2 text-sm font-medium">Device name <span className="text-xs font-normal text-muted">Optional</span>
          <Input value={name} onChange={(e) => setName(e.target.value)} maxLength={60} placeholder="e.g. My phone" autoComplete="off" />
        </label>
        <button type="button" disabled={busy} className="justify-self-start text-sm text-accent-ink underline" onClick={() => { setStage("connect"); setError(""); }}>Back to QR code</button>
      </form> : null}
      {error ? <p id="authenticator-error" role="alert" className="rounded-lg bg-danger-soft p-3 text-sm text-danger">{error}</p> : null}
      {stage === "error" ? <Button variant="primary" onClick={errorCode === "REAUTH_REQUIRED" || errorCode === "SIGNED_OUT" ? reauthenticate : () => void begin()}>
        {errorCode === "REAUTH_REQUIRED" || errorCode === "SIGNED_OUT" ? "Confirm sign-in and continue" : expired || errorCode === "SETUP_EXPIRED" ? "Start again" : "Try again"}
      </Button> : null}
      {stage === "complete" ? <div role="status" className="grid justify-items-center gap-4 py-4 text-center">
        <ShieldCheck className="size-12 text-good" />
        <p className="text-sm text-fg">You can now use codes from this authenticator when asked to confirm it&apos;s you.</p>
        <div className="topup-payto text-left text-sm text-muted"><Smartphone className="size-5 shrink-0" /><p>Keep your authenticator backed up or add a second device from your profile. If you lose access, contact your administrator to reset your sign-in methods.</p></div>
      </div> : null}
    </div>
  </Dialog>;
}
