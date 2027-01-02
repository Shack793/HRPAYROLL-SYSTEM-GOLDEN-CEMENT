"use client";

import Link from "next/link";
import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";
import { MailWarning } from "lucide-react";
import { dateTime } from "@pms/ui";
import { useApi } from "@/lib/api";
import { useLiveEvents } from "@/lib/live";

type Health = { failing: boolean; waiting: number; lastError: string | null; since: string | null };
const HEALTH = "/api/v1/notifications/health";

/** E-mail has been failing for 15 minutes: shown above every page to the people who look after Settings. */
export function MailHealthBanner() {
  const qc = useQueryClient();
  const health = useApi<Health>(HEALTH, undefined, { refetchInterval: 120_000 });
  useLiveEvents(React.useCallback((event) => {
    if (event === "email.health") void qc.invalidateQueries({ queryKey: [HEALTH] });
  }, [qc]));
  const h = health.data;
  if (!h?.failing) return null;
  return (
    <div role="alert" className="mx-auto mt-4 flex w-[95%] flex-wrap items-center gap-3 rounded-xl border border-bad/40 bg-bad/10 px-4 py-3 text-[13px] text-ink">
      <MailWarning className="size-5 shrink-0 text-bad" aria-hidden />
      <span className="min-w-0 flex-1">
        <strong>E-mail isn&apos;t going out.</strong> {h.waiting} {h.waiting === 1 ? "message is" : "messages are"} waiting
        {h.since ? ` since ${dateTime(h.since)}` : ""}.{h.lastError ? <span className="block text-[12px] text-muted [overflow-wrap:anywhere]">{h.lastError}</span> : null}
      </span>
      <Link href="/finance/settings?tab=outbox&state=PENDING" className="font-semibold text-accent underline-offset-2 hover:underline">Open the email log</Link>
    </div>
  );
}
