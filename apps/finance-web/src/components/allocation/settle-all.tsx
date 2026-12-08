"use client";

import { Badge, Button, cn, EmptyState, money, Sheet, Skeleton, toNumber, number } from "@pms/ui";
import { Check, ChevronDown, CircleAlert, ListChecks } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";

type PlanRow = {
  customerId: string; code: string; name: string; available: string; applying: string; closes: number; overdueCleared: string;
  skippedClaims: number; releases: { id: string; orderNo: string; total: string }[];
  lines: { invoiceId: string; invoiceNo: string; amount: string; closes: boolean }[];
};
type Plan = { customers: PlanRow[]; total: string; closes: number };
type Result = { results: { customerId: string; ok: boolean; batchNo?: string; applied?: string; error?: string }[]; applied: string; settled: number; failed: number };

/** Every distributor's credit to their oldest invoices, reviewed in one table and confirmed once. */
export function SettleAll({ open, onOpenChange }: { open: boolean; onOpenChange: (v: boolean) => void }) {
  const plan = useApi<Plan>(open ? "/api/v1/allocation/settle-all" : null);
  const [off, setOff] = React.useState<Set<string>>(new Set());
  const [expanded, setExpanded] = React.useState<string | null>(null);
  const [result, setResult] = React.useState<Result | null>(null);
  React.useEffect(() => { if (open) { setOff(new Set()); setResult(null); } }, [open]);

  const rows = plan.data?.customers ?? [];
  const chosen = rows.filter((r) => !off.has(r.customerId));
  const total = chosen.reduce((s, r) => s + toNumber(r.applying), 0);
  const invoices = chosen.reduce((s, r) => s + r.lines.length, 0);
  const releases = chosen.reduce((s, r) => s + r.releases.length, 0);

  const go = useAction(() => api<Result>("/api/v1/allocation/settle-all", {
    body: { plans: chosen.map((r) => ({ customerId: r.customerId, lines: r.lines.map((l) => ({ invoiceId: l.invoiceId, amount: l.amount, sourceReceiptId: null })) })) },
  }), {
    invalidate: ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing", "/api/v1/credit", "/api/v1/customers", "/api/v1/sales"],
    success: (r) => `Applied ${money(r.applied)} for ${number(r.settled)} distributor${r.settled === 1 ? "" : "s"}${r.failed ? ` · ${r.failed} not done` : ""}`,
    onSuccess: setResult,
  });
  const nameOf = (id: string) => rows.find((r) => r.customerId === id)?.name ?? id;

  return (
    <Sheet open={open} onOpenChange={onOpenChange} width="max-w-3xl" title="Settle all suggested"
      subtitle="Each distributor's free credit to their oldest invoices, skipping invoices under a claim. Money held for loading is left alone."
      actions={!result ? <Button variant="primary" disabled={!chosen.length || go.isPending} loading={go.isPending} onClick={() => go.mutate(undefined)}>Apply {money(total)}</Button> : null}>
      {plan.isLoading ? <div className="grid gap-2">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-14" />)}</div> : null}
      {plan.data && !rows.length ? <EmptyState icon={<Check />} title="Nothing to settle" description="Every distributor's free credit is already applied." /> : null}

      {result ? (
        <div className="grid gap-2">
          <div className="mb-2 rounded-xl border border-good/30 bg-good-soft px-4 py-3 text-[13.5px] text-good">
            {money(result.applied)} applied for {number(result.settled)} distributor{result.settled === 1 ? "" : "s"}. Each gets a payment advice.
          </div>
          {result.results.map((r) => (
            <div key={r.customerId} className="flex items-center justify-between gap-3 rounded-lg border border-border px-3 py-2 text-[13px]">
              <span className="truncate text-fg">{nameOf(r.customerId)}</span>
              {r.ok ? <span className="font-mono text-[12px] text-muted">{r.batchNo} · {money(r.applied)}</span> : <span className="flex items-center gap-1.5 text-bad"><CircleAlert className="size-4" />{r.error}</span>}
            </div>
          ))}
        </div>
      ) : rows.length ? (
        <>
          <div className="mb-4 grid grid-cols-3 gap-3">
            {[["Applying", money(total)], ["Invoices", String(invoices)], ["Orders it releases", String(releases)]].map(([k, v]) => (
              <div key={k} className="rounded-xl border border-border bg-surface px-4 py-3"><p className="text-[11.5px] text-muted">{k}</p><p className="text-[17px] font-semibold tabular text-ink">{v}</p></div>
            ))}
          </div>
          <div className="mb-2 flex items-center justify-between text-[12.5px] text-muted">
            <span>{chosen.length} of {rows.length} distributors</span>
            <button type="button" className="font-semibold text-accent" onClick={() => setOff(off.size ? new Set() : new Set(rows.map((r) => r.customerId)))}>{off.size ? "Choose all" : "Clear all"}</button>
          </div>
          <div className="grid gap-1.5">
            {rows.map((r) => {
              const on = !off.has(r.customerId);
              const isOpen = expanded === r.customerId;
              return (
                <div key={r.customerId} className={cn("rounded-xl border transition-colors", on ? "border-border bg-surface" : "border-dashed border-border bg-surface-2 opacity-60")}>
                  <div className="flex items-center gap-3 px-3 py-2.5">
                    <button type="button" role="checkbox" aria-checked={on} aria-label={`Include ${r.name}`}
                      onClick={() => setOff((s) => { const n = new Set(s); if (n.has(r.customerId)) n.delete(r.customerId); else n.add(r.customerId); return n; })}
                      className={cn("grid size-5 shrink-0 place-items-center rounded border", on ? "border-accent bg-accent text-white" : "border-border-strong")}>
                      {on ? <Check className="size-3.5" strokeWidth={3} /> : null}
                    </button>
                    <button type="button" className="min-w-0 flex-1 text-left" onClick={() => setExpanded(isOpen ? null : r.customerId)}>
                      <span className="block truncate text-[13.5px] font-medium text-fg">{r.name} <span className="font-mono text-[11.5px] text-faint">{r.code}</span></span>
                      <span className="flex flex-wrap gap-1.5 pt-0.5">
                        <span className="text-[12px] text-muted">{r.lines.length} invoice{r.lines.length === 1 ? "" : "s"} · {r.closes} in full</span>
                        {toNumber(r.overdueCleared) > 0 ? <Badge tone="bad" dot={false}>{money(r.overdueCleared)} overdue cleared</Badge> : null}
                        {r.releases.length ? <Badge tone="good">Releases {r.releases.map((o) => o.orderNo).join(", ")}</Badge> : null}
                        {r.skippedClaims ? <Badge tone="warn" dot={false}>{r.skippedClaims} under claim skipped</Badge> : null}
                      </span>
                    </button>
                    <span className="text-right">
                      <span className="block text-[13.5px] font-semibold tabular text-fg">{money(r.applying)}</span>
                      <span className="block text-[11px] text-faint tabular">of {money(r.available)} free</span>
                    </span>
                    <ChevronDown className={cn("size-4 text-faint transition-transform", isOpen && "rotate-180")} />
                  </div>
                  {isOpen ? (
                    <div className="border-t border-border px-11 py-2">
                      {r.lines.map((l) => (
                        <div key={l.invoiceId} className="flex items-center justify-between py-1 text-[12.5px]">
                          <span className="font-mono text-fg">{l.invoiceNo}</span>
                          <span className="tabular text-muted">{money(l.amount)} {l.closes ? <Badge tone="good" dot={false} className="ml-1">in full</Badge> : null}</span>
                        </div>
                      ))}
                    </div>
                  ) : null}
                </div>
              );
            })}
          </div>
        </>
      ) : null}
      {!rows.length && !plan.isLoading && !plan.data ? <EmptyState icon={<ListChecks />} title="Loading the plan" /> : null}
    </Sheet>
  );
}
