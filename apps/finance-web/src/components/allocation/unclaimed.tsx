"use client";

import { Badge, Button, Card, cn, compactMoney, date, money, relative } from "@pms/ui";
import { ChevronDown, Landmark, ScanSearch, Smartphone } from "lucide-react";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Unclaimed = {
  bankLines: number; bankAmount: string; bankOldest: string | null; notices: number; noticesAmount: string; noticesOldest: string | null;
  lines: { id: string; line_date: string; description: string | null; reference: string | null; amount: string; status: string; confidence: number | null;
    match_reason: string | null; suggested_customer_id: string | null; suggested_customer_name: string | null; suggested_customer_code: string | null }[];
};

/**
 * Whose money is this? Money in the bank no distributor is matched to yet, and payment notices not yet receipted.
 * Confirming a suggested match makes the receipt; its credit then shows up on the desk to apply.
 */
export function UnclaimedMoney({ onOpenCustomer }: { onOpenCustomer: (id: string) => void }) {
  const { data } = useApi<Unclaimed>("/api/v1/allocation/unclaimed");
  const [open, setOpen] = React.useState(false);
  const can = useCan();
  const confirm = useAction((l: Unclaimed["lines"][number]) => api(`/api/v1/banking/lines/${l.id}/confirm`, { body: { customerId: l.suggested_customer_id } }), {
    invalidate: ["/api/v1/allocation", "/api/v1/banking", "/api/v1/receivables"],
    success: (_, l) => `Receipted ${money(l.amount)} to ${l.suggested_customer_name}`,
    onSuccess: (_, l) => l.suggested_customer_id && onOpenCustomer(l.suggested_customer_id),
  });
  if (!data || (!data.bankLines && !data.notices)) return null;
  return (
    <Card className="mb-5 overflow-hidden">
      <button type="button" onClick={() => setOpen((v) => !v)} className="flex w-full flex-wrap items-center gap-x-5 gap-y-2 px-5 py-3.5 text-left hover:bg-surface-2/60">
        <span className="flex items-center gap-2.5">
          <span className="grid size-8 place-items-center rounded-lg bg-warn-soft text-warn"><ScanSearch className="size-4" /></span>
          <span className="text-[13.5px] font-semibold text-fg">Whose money is this?</span>
        </span>
        {data.bankLines ? (
          <span className="text-[13px] text-muted"><Landmark className="mr-1.5 inline size-4 align-[-3px] text-faint" />
            <span className="font-semibold tabular text-fg">{compactMoney(data.bankAmount)}</span> in {data.bankLines} bank line{data.bankLines === 1 ? "" : "s"} not matched
            {data.bankOldest ? <span className="text-faint"> · oldest {date(data.bankOldest)}</span> : null}</span>
        ) : null}
        {data.notices ? (
          <span className="text-[13px] text-muted"><Smartphone className="mr-1.5 inline size-4 align-[-3px] text-faint" />
            <span className="font-semibold tabular text-fg">{compactMoney(data.noticesAmount)}</span> in {data.notices} payment notice{data.notices === 1 ? "" : "s"} to receipt
            {data.noticesOldest ? <span className="text-faint"> · oldest {relative(data.noticesOldest)}</span> : null}</span>
        ) : null}
        <ChevronDown className={cn("ml-auto size-4 text-faint transition-transform", open && "rotate-180")} />
      </button>
      {open ? (
        <div className="border-t border-border px-5 py-3">
          {data.lines.length ? (
            <div className="grid gap-1">
              {data.lines.map((l) => (
                <div key={l.id} className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-3 rounded-lg px-2 py-2 text-[12.5px] hover:bg-surface-2 sm:grid-cols-[96px_minmax(0,1fr)_120px_auto]">
                  <span className="hidden text-muted sm:block">{date(l.line_date)}</span>
                  <span className="min-w-0">
                    <span className="block truncate text-fg">{l.description ?? l.reference ?? "Bank credit"}</span>
                    {l.suggested_customer_name ? (
                      <span className="block truncate text-faint">Looks like <span className="font-medium text-fg">{l.suggested_customer_name}</span>{l.match_reason ? ` · ${l.match_reason}` : ""}</span>
                    ) : <span className="block text-faint">No likely distributor yet</span>}
                  </span>
                  <span className="text-right font-semibold tabular text-fg">{money(l.amount)}</span>
                  <span className="col-span-2 flex justify-end gap-1.5 sm:col-span-1">
                    {l.suggested_customer_id && can("BANK_RECONCILE") ? (
                      <Button size="sm" variant="soft" loading={confirm.isPending && confirm.variables?.id === l.id} onClick={() => confirm.mutate(l)}>Receipt to {l.suggested_customer_code}</Button>
                    ) : <Link href="/finance/banking" className="inline-flex h-8 items-center rounded-lg border border-border px-3 text-[12.5px] font-medium hover:border-border-strong">Match</Link>}
                  </span>
                </div>
              ))}
            </div>
          ) : null}
          <div className="mt-2 flex flex-wrap gap-3 border-t border-border pt-3 text-[12.5px]">
            <Link href="/finance/banking" className="font-semibold text-accent hover:underline">All bank lines →</Link>
            {data.notices ? <Link href="/finance/receivables/notices" className="font-semibold text-accent hover:underline">Payment notices to receipt <Badge tone="warn" dot={false} className="ml-1">{data.notices}</Badge></Link> : null}
          </div>
        </div>
      ) : null}
    </Card>
  );
}
