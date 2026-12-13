"use client";

import { dateTime, Tooltip } from "@pms/ui";
import { ShieldCheck } from "lucide-react";
import * as React from "react";
import { useApi } from "@/lib/api";
import type { SecondFactorStatus } from "@/lib/second-factor";

/** The minute, kept current, for "12 min left". */
function useNow(every = 20_000) {
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), every);
    return () => window.clearInterval(t);
  }, [every]);
  return now;
}

/** The wallet's 2FA status: always protected, and how long the last code still counts. Nothing when 2FA is off. */
export function WalletShield() {
  const q = useApi<SecondFactorStatus>("/api/v1/portal/second-factor", undefined, { refetchInterval: 60_000 });
  const now = useNow();
  const s = q.data;
  if (!s?.required) return null;
  const until = s.confirmedUntil ? new Date(s.confirmedUntil).getTime() : 0;
  const left = Math.ceil((until - now) / 60_000);
  return (
    <Tooltip content={left > 0 ? `Your last code counts until ${dateTime(s.confirmedUntil!)}.` : `Payments from your wallet need your authenticator code. One code covers ${s.minutes} minutes.`}>
      <span className="wallet-shield" data-testid="wallet-shield" tabIndex={0}>
        <ShieldCheck aria-hidden />Protected with 2FA{left > 0 ? <span className="wallet-shield-time">· confirmed, {left} min left</span> : null}
      </span>
    </Tooltip>
  );
}

/** "Verified": this money moved after its owner confirmed with 2FA. */
export function Verified({ at, by }: { at?: string | null; by?: string | null }) {
  if (!at) return null;
  return (
    <Tooltip content={`Confirmed with 2FA${by ? ` by ${by}` : ""}, ${dateTime(at)}`}>
      <span className="wallet-verified" tabIndex={0}><ShieldCheck aria-hidden />Verified</span>
    </Tooltip>
  );
}
