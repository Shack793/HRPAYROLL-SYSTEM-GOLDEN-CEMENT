"use client";

import { MailX, RotateCcw } from "lucide-react";
import { Button, dateTime } from "@pms/ui";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Bounced = { address: string; reason: string; bouncedAt: string };

/**
 * E-mail to this address came back ("no such mailbox"): nothing more is sent to it until it's corrected or allowed
 * again. Shown on the customer's and distributor's pages so sales can ask for the right address.
 */
export function BouncedEmail({ email }: { email: string | null | undefined }) {
  const can = useCan();
  const address = email?.trim() || null;
  const check = useApi<Bounced | undefined>(address ? "/api/v1/notifications/bounced/check" : null, { email: address ?? "" });
  const allow = useAction(() => api("/api/v1/notifications/bounced/clear", { body: { address } }),
    { success: "E-mail to this address is allowed again", invalidate: ["/api/v1/notifications"] });
  const b = check.data;
  if (!b) return null;
  return (
    <div role="status" className="flex flex-wrap items-center gap-3 rounded-xl border border-bad/40 bg-bad/10 px-4 py-3 text-[13px]">
      <MailX className="size-5 shrink-0 text-bad" aria-hidden />
      <span className="min-w-0 flex-1">
        <strong className="text-ink">E-mail address not working.</strong> E-mail to {b.address} bounced on {dateTime(b.bouncedAt)}, so
        invoices and receipts aren&apos;t being e-mailed. Ask for the right address and correct it.
        <span className="block text-[12px] text-muted [overflow-wrap:anywhere]">{b.reason}</span>
      </span>
      {can("CUSTOMERS_EDIT") || can("SETTINGS_EDIT") ? (
        <Button size="sm" variant="ghost" loading={allow.isPending} onClick={() => allow.mutate(undefined)}><RotateCcw />Allow again</Button>
      ) : null}
    </div>
  );
}
