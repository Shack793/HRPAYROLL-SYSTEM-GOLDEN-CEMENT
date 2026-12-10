"use client";

import { Badge, Button, Card, CardHeader, Dialog, Skeleton } from "@pms/ui";
import { ShieldCheck, ShieldOff } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";

export type PortalSignIn = {
  id: string; username: string; name: string; email: string | null; enabled: boolean; retailer: boolean;
  secondFactors: { authenticator: boolean; passkeys: number } | null;
};

const initials = (name: string) => name.split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
const hasTwoFactor = (s: PortalSignIn) => !!s.secondFactors && (s.secondFactors.authenticator || s.secondFactors.passkeys > 0);

/**
 * Who signs in to the portal for this distributor and whether each has 2FA. The sales manager resets someone's 2FA
 * after a lost or new phone: their authenticator and passkeys go, they set up a new one when next asked, and are emailed.
 */
export function PortalSignIns({ customerId, canReset }: { customerId: string; canReset: boolean }) {
  const path = `/api/v1/sales/distributors/${customerId}/sign-ins`;
  const q = useApi<PortalSignIn[]>(path);
  const [target, setTarget] = React.useState<PortalSignIn | null>(null);
  const last = React.useRef(target);
  if (target) last.current = target;
  const t = target ?? last.current;
  const reset = useAction((s: PortalSignIn) => api(`${path}/${s.id}/reset-second-factor`, { body: {} }), {
    success: (_, s) => `${s.name}'s 2FA was reset. We emailed them.`,
    invalidate: [path],
    onSuccess: () => setTarget(null),
  });

  return (
    <Card className="overflow-hidden">
      <CardHeader title="Portal sign-ins" />
      {q.error ? (
        <p className="px-5 pb-5 text-[13px] text-muted">Sign-ins can&apos;t be read right now.</p>
      ) : !q.data ? (
        <div className="grid gap-2 px-5 pb-5"><Skeleton className="h-11" /><Skeleton className="h-11" /></div>
      ) : !q.data.length ? (
        <p className="px-5 pb-5 text-[13px] text-muted">No portal sign-ins yet.</p>
      ) : (
        <ul className="divide-y divide-border border-t border-border">
          {q.data.map((s) => {
            const on = hasTwoFactor(s);
            const how = s.secondFactors ? [s.secondFactors.authenticator ? "authenticator" : null,
              s.secondFactors.passkeys ? `${s.secondFactors.passkeys} passkey${s.secondFactors.passkeys === 1 ? "" : "s"}` : null].filter(Boolean).join(", ") : "";
            return (
              <li key={s.id} className="flex items-center gap-3 px-5 py-3" data-sign-in={s.username}>
                <span className="grid size-9 shrink-0 place-items-center rounded-full bg-surface-3 text-[12.5px] font-semibold text-fg">{initials(s.name)}</span>
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[13.5px] font-medium text-ink">
                    <span className="truncate">{s.name}</span>
                    <Badge tone={s.retailer ? "neutral" : "accent"} dot={false}>{s.retailer ? "Retailer" : "Owner"}</Badge>
                    {!s.enabled ? <Badge tone="warn" dot={false}>Suspended</Badge> : null}
                  </p>
                  <p className="truncate text-[12.5px] text-muted">{s.email ?? s.username}</p>
                </div>
                <div className="flex shrink-0 items-center gap-2">
                  {on ? <span title={how}><Badge tone="good"><ShieldCheck className="size-3" />2FA on</Badge></span>
                    : <Badge tone="neutral" dot={false}>No 2FA</Badge>}
                  {canReset && on ? <Button size="sm" variant="ghost" onClick={() => setTarget(s)}>Reset</Button> : null}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <Dialog open={!!target} onOpenChange={(open) => !open && setTarget(null)} title={t ? `Reset ${t.name}'s 2FA?` : "Reset 2FA?"} className="max-w-md"
        footer={<><Button variant="ghost" onClick={() => setTarget(null)}>Cancel</Button>
          <Button variant="danger" loading={reset.isPending} onClick={() => t && reset.mutate(t)}><ShieldOff />Reset 2FA</Button></>}>
        <div className="grid gap-2 text-[13.5px] text-fg">
          <p>Their authenticator app and passkeys are removed. They set up a new one the next time they pay from the wallet or send an order.</p>
          <p className="text-muted">Only after a call from them: we email them that it was reset.</p>
        </div>
      </Dialog>
    </Card>
  );
}
