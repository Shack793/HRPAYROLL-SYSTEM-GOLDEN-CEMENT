"use client";

import { Button, cn, compactMoney, money, toast, toNumber, Tooltip, number } from "@pms/ui";
import { ArrowRight, Check, Clock3, Lock, MoonStar, Sparkles, TriangleAlert } from "lucide-react";
import { api, download, useAction } from "@/lib/api";
import { useCan } from "@/lib/me";

export type Reason = { kind: string; tone: "good" | "bad" | "warn" | "violet" | "neutral" | "accent"; text: string; amount: string | null };
export type QueueRow = {
  id: string; code: string; name: string; accountType: string; region: string | null; credit: string; held: string; available: string;
  openBalance: string; overdue: string; oldestOverdueDays: number; openInvoices: number; applies: string; closes: number; overdueCleared: string;
  creditDays: number; releases: { id: string; orderNo: string; total: string }[]; releasesValue: string;
  competing: { id: string; orderNo: string; total: string }[]; autoApply: boolean; reasons: Reason[]; score: number;
  lines?: { invoiceId: string; invoiceNo: string; amount: string; closes: boolean }[]; skippedClaims?: number;
};

export const ALLOCATION_INVALIDATE = ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing", "/api/v1/credit", "/api/v1/customers", "/api/v1/sales"];

const plural = (n: number, one: string, many = `${one}s`) => `${number(n)} ${n === 1 ? one : many}`;

/** What applying the suggested split does, in one plain line. */
export function outcomeLine(r: QueueRow): { text: string; tone: "good" | "accent" } {
  const parts: string[] = [];
  if (r.releases.length) parts.push(`Frees ${r.releases[0].orderNo}${r.releases.length > 1 ? ` +${r.releases.length - 1}` : ""}`);
  const touched = r.lines?.length ?? 0;
  if (r.closes > 0) parts.push(`Pays ${plural(r.closes, "invoice")} in full${touched > r.closes ? ` + part of 1` : ""}`);
  else if (toNumber(r.applies) > 0) parts.push("Part-pays the oldest invoice");
  if (toNumber(r.overdueCleared) > 0) parts.push(`cuts overdue by ${compactMoney(r.overdueCleared)}`);
  return { text: parts.join(" · ") || "Nothing to pay yet", tone: r.releases.length ? "good" : "accent" };
}

/**
 * The distributors with money to apply. Each row says what the suggested split does and applies it in one click
 * (with undo); Review opens the workbench to change it.
 */
export function Worklist({ rows, selected, ranked, onReview, onApplied }: {
  rows: QueueRow[];
  selected: string | null;
  ranked: boolean;
  onReview: (id: string) => void;
  onApplied?: (id: string) => void;
}) {
  return (
    <ol className="grid gap-1.5" aria-label="Distributors with money to apply">
      {rows.map((r, idx) => (
        <WorkRow key={r.id} r={r} rank={ranked ? idx + 1 : null} on={selected === r.id} onReview={() => onReview(r.id)} onApplied={() => onApplied?.(r.id)} />
      ))}
    </ol>
  );
}

function WorkRow({ r, rank, on, onReview, onApplied }: { r: QueueRow; rank: number | null; on: boolean; onReview: () => void; onApplied: () => void }) {
  const can = useCan();
  const line = outcomeLine(r);
  const lines = r.lines ?? [];
  const waiting = r.competing[0];
  const quick = can("ALLOCATE") && lines.length > 0 && !waiting;

  const undo = useAction((batchId: string) => api<{ batchNo: string }>(`/api/v1/allocation/batches/${batchId}/undo`, {
    body: { reason: "Undone straight after applying" },
  }), { invalidate: ALLOCATION_INVALIDATE, success: (x) => `${x.batchNo} undone: the money is back on account` });

  const apply = useAction(() => api<{ batchId: string; batchNo: string; applied: string; invoices: number; creditLeft: string }>(`/api/v1/allocation/customers/${r.id}/apply`, {
    body: { strategy: "OLDEST", lines: lines.map((l) => ({ invoiceId: l.invoiceId, amount: l.amount, sourceReceiptId: null })) },
  }), {
    invalidate: ALLOCATION_INVALIDATE,
    onSuccess: (x) => {
      toast.success(`${r.name}: ${money(x.applied)} applied to ${plural(x.invoices, "invoice")}`, {
        description: `${x.batchNo} · ${money(x.creditLeft)} left on account`,
        duration: 20_000,
        action: { label: "Undo", onClick: () => undo.mutate(x.batchId) },
        cancel: { label: "Advice PDF", onClick: () => download(`/api/v1/allocation/batches/${x.batchId}/pdf`) },
      });
      onApplied();
    },
  });

  return (
    <li>
      <div
        role="button" tabIndex={0} aria-current={on ? "true" : undefined}
        onClick={(e) => { if (!(e.target as HTMLElement).closest("button")) onReview(); }}
        onKeyDown={(e) => { if (e.key === "Enter" && e.target === e.currentTarget) onReview(); }}
        className={cn(
          "alloc-row group relative grid cursor-pointer gap-2 rounded-2xl border px-3.5 py-3 text-left outline-none transition-all duration-200",
          on ? "border-accent/50 bg-accent-soft/60 shadow-[0_0_0_3px_var(--accent-soft)]" : "border-transparent hover:border-border hover:bg-surface-2/70 focus-visible:border-accent/40",
        )}>
        <div className="grid grid-cols-[auto_minmax(0,1fr)_auto] items-start gap-x-3">
          <span className={cn("mt-0.5 grid size-7 place-items-center rounded-full text-[11.5px] font-semibold tabular transition-colors",
            on ? "bg-accent text-white" : "bg-surface-3 text-muted group-hover:bg-accent-soft group-hover:text-accent-ink")}>
            {rank ?? <Sparkles className="size-3.5" />}
          </span>
          <span className="min-w-0">
            <span className="flex items-center gap-1.5">
              <span className="truncate text-[14px] font-semibold text-fg">{r.name}</span>
              {r.autoApply ? <Tooltip content="Applied every night at 02:00"><MoonStar className="size-3.5 shrink-0 text-violet" aria-label="Applied every night" /></Tooltip> : null}
            </span>
            <span className="flex flex-wrap items-center gap-x-1.5 text-[11.5px] text-faint">
              <span className="font-mono">{r.code}</span>
              {r.creditDays > 0 ? (
                <span className={cn("inline-flex items-center gap-1", r.creditDays >= 7 ? "text-warn" : "")}>
                  · <Clock3 className="size-3" />{r.creditDays === 1 ? "1 day" : `${r.creditDays} days`} waiting
                </span>
              ) : null}
            </span>
          </span>
          <span className="text-right">
            <span className="block text-[15px] font-semibold tabular text-violet">{compactMoney(r.available)}</span>
            {toNumber(r.held) > 0 ? (
              <Tooltip content="Kept for trucks being loaded. Never used here.">
                <span className="inline-flex items-center gap-1 text-[10.5px] text-faint tabular"><Lock className="size-2.5" />{compactMoney(r.held)} held</span>
              </Tooltip>
            ) : <span className="block text-[10.5px] text-faint">to apply</span>}
          </span>
        </div>

        <p className={cn("ml-10 flex items-start gap-1.5 text-[12.5px] leading-snug", line.tone === "good" ? "text-good" : "text-fg/80")}>
          <Check className={cn("mt-0.5 size-3.5 shrink-0", line.tone === "good" ? "text-good" : "text-accent")} strokeWidth={2.5} />
          <span>{line.text}</span>
        </p>
        {waiting ? (
          <p className="ml-10 flex items-start gap-1.5 text-[12px] leading-snug text-violet">
            <TriangleAlert className="mt-0.5 size-3.5 shrink-0" />
            <span>{waiting.orderNo} is waiting for this money. Review first.</span>
          </p>
        ) : null}
        {r.skippedClaims ? <p className="ml-10 text-[11.5px] text-faint">{plural(r.skippedClaims, "invoice")} under a claim left out</p> : null}

        <div className="ml-10 flex items-center gap-2">
          {quick ? (
            <Button size="sm" variant="primary" loading={apply.isPending} disabled={apply.isPending || apply.isSuccess} onClick={() => apply.mutate(undefined)}
              aria-label={`Apply the suggested ${money(r.applies)} for ${r.name}`}>
              {apply.isSuccess ? <><Check />Applied</> : <>Apply {compactMoney(r.applies)}</>}
            </Button>
          ) : null}
          <Button size="sm" variant={quick ? "ghost" : "secondary"} onClick={onReview}>Review<ArrowRight /></Button>
        </div>
      </div>
    </li>
  );
}
