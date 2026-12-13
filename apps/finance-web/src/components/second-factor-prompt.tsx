"use client";

import { Button, Dialog, Spinner } from "@pms/ui";
import { KeyRound, ShieldCheck, Smartphone } from "lucide-react";
import * as React from "react";
import { api } from "@/lib/api";
import {
  purposeOf, registerSecondFactorHost, SECOND_FACTOR_CHANNEL, secondFactorUrl, type SecondFactorAsk, type SecondFactorStatus,
} from "@/lib/second-factor";

type Stage = "ask" | "waiting" | "missed";

/**
 * "Confirm it's you": shown when wallet money would move without a fresh 2FA code. The code is entered on Keycloak's
 * page in a small window (a new tab on a phone), which says so over a BroadcastChannel when done; coming back to this
 * tab checks too. Once confirmed, the request that was refused is sent again by itself. Mounted once, in the shell.
 */
export function SecondFactorPrompt({ portal }: { portal: boolean }) {
  const [ask, setAsk] = React.useState<SecondFactorAsk | null>(null);
  const [stage, setStage] = React.useState<Stage>("ask");
  const [status, setStatus] = React.useState<SecondFactorStatus | null>(null);
  const pending = React.useRef<SecondFactorAsk | null>(null);

  const finish = React.useCallback((confirmed: boolean) => {
    const current = pending.current;
    pending.current = null;
    setAsk(null);
    setStage("ask");
    current?.resolve(confirmed);
  }, []);

  React.useEffect(() => registerSecondFactorHost((next) => {
    pending.current?.resolve(false); // a second ask replaces the first
    pending.current = next;
    setStage("ask");
    setAsk(next);
  }), []);

  // What they have set up, so a first-timer is told they'll set up an authenticator app.
  React.useEffect(() => {
    if (!ask || !portal) return;
    let live = true;
    api<SecondFactorStatus>("/api/v1/portal/second-factor").then((s) => live && setStatus(s)).catch(() => undefined);
    return () => { live = false; };
  }, [ask, portal]);

  /** Has the code been entered? On the portal the API says until when it counts; elsewhere the window's word is taken. */
  const check = React.useCallback(async (announced: boolean) => {
    if (!pending.current) return;
    if (!portal) {
      if (announced) finish(true);
      return;
    }
    try {
      const s = await api<SecondFactorStatus>("/api/v1/portal/second-factor");
      setStatus(s);
      if (s.confirmedUntil && new Date(s.confirmedUntil).getTime() > Date.now()) finish(true);
      else if (announced) setStage("missed");
    } catch {
      if (announced) setStage("missed");
    }
  }, [finish, portal]);

  // While the code window is open: its message, this tab coming back into view, and a slow look in case neither arrives.
  React.useEffect(() => {
    if (stage !== "waiting") return;
    let channel: BroadcastChannel | null = null;
    try {
      channel = new BroadcastChannel(SECOND_FACTOR_CHANNEL);
      channel.onmessage = (e) => { if (e.data?.type === "confirmed") void check(true); };
    } catch {
      channel = null;
    }
    const onFocus = () => { if (document.visibilityState === "visible") void check(false); };
    window.addEventListener("focus", onFocus);
    document.addEventListener("visibilitychange", onFocus);
    const timer = window.setInterval(() => void check(false), 4000);
    return () => {
      channel?.close();
      window.removeEventListener("focus", onFocus);
      document.removeEventListener("visibilitychange", onFocus);
      window.clearInterval(timer);
    };
  }, [stage, check]);

  const openCode = () => {
    const w = 480, h = 720;
    const left = Math.round(window.screenX + Math.max(0, (window.outerWidth - w) / 2));
    const top = Math.round(window.screenY + Math.max(0, (window.outerHeight - h) / 3));
    const opened = window.open(secondFactorUrl("/confirmed"), "pms-second-factor", `popup=yes,width=${w},height=${h},left=${left},top=${top}`);
    if (!opened) {
      // Pop-ups blocked: confirm in this window instead and come back here; the person then taps again.
      window.location.href = secondFactorUrl(window.location.pathname + window.location.search);
      return;
    }
    setStage("waiting");
  };

  const purpose = purposeOf(ask?.detail);
  const firstTime = status?.authenticator === false && !status.passkeys;
  const minutes = status?.minutes ?? 15;

  return (
    <Dialog open={!!ask} onOpenChange={(open) => !open && finish(false)} title="Confirm it's you" className="max-w-md"
      footer={stage === "waiting"
        ? <Button variant="ghost" onClick={() => finish(false)}>Cancel</Button>
        : <><Button variant="ghost" onClick={() => finish(false)}>Cancel</Button>
          <Button variant="primary" onClick={openCode}><KeyRound />{firstTime ? "Set up and confirm" : "Enter code"}</Button></>}>
      <div className="grid gap-4" data-second-factor={stage}>
        <div className="flex items-start gap-3.5">
          <span className="grid size-11 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent-ink [&_svg]:size-5">
            {stage === "waiting" ? <Spinner /> : <ShieldCheck />}
          </span>
          <div className="grid gap-1">
            <p className="text-[14.5px] font-semibold leading-snug text-ink">
              {stage === "waiting" ? "Enter your code in the window that opened"
                : stage === "missed" ? "Not confirmed yet"
                : purpose ? `Enter your authenticator code to ${purpose}` : ask?.detail ?? "Enter your authenticator code"}
            </p>
            <p className="text-[13px] text-muted">
              {stage === "waiting" ? <>Not there? <button type="button" className="font-medium text-accent-ink underline-offset-2 hover:underline" onClick={openCode}>Open it again</button></>
                : stage === "missed" ? "The code wasn't entered. Try again."
                : `One code covers ${minutes} minutes.`}
            </p>
          </div>
        </div>
        {firstTime && stage !== "waiting" ? (
          <div className="flex items-start gap-3 rounded-xl border border-border bg-surface-2 px-3.5 py-3 text-[13px] text-fg [&_svg]:mt-0.5 [&_svg]:size-4 [&_svg]:shrink-0 [&_svg]:text-faint">
            <Smartphone />
            <p>First time: you&apos;ll set up an authenticator app, such as Google or Microsoft Authenticator.</p>
          </div>
        ) : null}
      </div>
    </Dialog>
  );
}
