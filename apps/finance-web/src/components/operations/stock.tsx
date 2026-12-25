"use client";

import { dateTime, relative, Sheet, toNumber } from "@pms/ui";
import * as React from "react";
import { DecideButtons, DecideDialog, OpsBadge } from "@/components/operations/bits";
import { api, useAction } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Adjustment, type Count, LOCATION, OPS, qty, REASON, signedQty } from "@/lib/operations";

export function AdjustmentCard({ a, onDecide }: { a: Adjustment; onDecide?: (v: "approve" | "decline") => void }) {
  return (
    <article className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div><p className="font-semibold text-ink">{a.itemName} · <span className={toNumber(a.quantity) < 0 ? "text-bad" : "text-good"}>{signedQty(a.quantity, a.uom)}</span></p>
          <p className="text-[12px] text-faint"><span className="font-mono">{a.adjNo}</span> · {LOCATION[a.location]} · {REASON[a.reason] ?? a.reason}</p></div>
        <OpsBadge status={a.status} />
      </div>
      <p className="text-[13px] text-fg">{a.note}</p>
      <p className="text-[12px] text-muted">Asked by {a.requestedName}, {relative(a.requestedAt)}{a.decidedAt ? ` · ${a.decidedName}${a.decisionNote ? `: ${a.decisionNote}` : ""}` : ""}</p>
      {a.status === "PENDING" ? <p className="text-[12px] text-warn">Finance and the general manager both sign{a.signedBy ? `: signed by ${a.signedBy}` : ""}</p> : null}
      {onDecide ? <DecideButtons onPick={onDecide} /> : null}
    </article>
  );
}

export function CountSheet({ count, onClose }: { count: Count | null; onClose: () => void }) {
  const can = useCan();
  const [decide, setDecide] = React.useState<"approve" | "decline" | null>(null);
  const act = useAction((x: { approve: boolean; note: string }) => api(`${OPS}/inventory/counts/${count!.id}/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (o, x) => !x.approve ? "Count rejected" : (o as Count).status === "SUBMITTED" ? "Signed: finance signs next" : "Approved: the ledger now matches the count",
      invalidate: ["/api/v1/operations"], onSuccess: onClose });
  return (
    <Sheet open={!!count} onOpenChange={(o) => !o && onClose()} title={count ? <span className="font-mono">{count.countNo}</span> : "Count"}
      subtitle={count ? `${LOCATION[count.location]} · counted by ${count.countedName}, ${dateTime(count.countedAt)}` : undefined}
      actions={count ? <OpsBadge status={count.status} context="count" /> : null}>
      {count ? (
        <div className="grid gap-4">
          {count.note ? <p className="text-[13px] text-fg">{count.note}</p> : null}
          <div className="overflow-hidden rounded-xl border border-border">
            <table className="w-full text-[13px]">
              <thead className="bg-surface-2 text-left text-[12px] text-muted"><tr><th className="px-3 py-2 font-medium">Material</th><th className="px-3 py-2 text-right font-medium">Ledger</th><th className="px-3 py-2 text-right font-medium">Counted</th><th className="px-3 py-2 text-right font-medium">Difference</th></tr></thead>
              <tbody className="divide-y divide-border">
                {count.lines.map((l) => (
                  <tr key={l.itemId}><td className="px-3 py-2">{l.itemName}</td><td className="px-3 py-2 text-right tabular text-muted">{qty(l.systemQty, l.uom)}</td>
                    <td className="px-3 py-2 text-right tabular">{qty(l.countedQty, l.uom)}</td>
                    <td className={`px-3 py-2 text-right font-semibold tabular ${toNumber(l.variance) < 0 ? "text-bad" : toNumber(l.variance) > 0 ? "text-good" : "text-muted"}`}>{toNumber(l.variance) ? signedQty(l.variance, l.uom) : "—"}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
          {count.decidedAt ? <p className="text-[12.5px] text-muted">{count.decidedName}, {dateTime(count.decidedAt)}{count.decisionNote ? `: ${count.decisionNote}` : ""}</p> : null}
          {count.status === "SUBMITTED" ? <p className="text-[12.5px] text-warn">Finance and the general manager both sign{count.signedBy ? `: signed by ${count.signedBy}` : ""}</p> : null}
          {count.status === "SUBMITTED" && can("STOCK_APPROVE") && !count.signedByMe ? <DecideButtons size="md" onPick={setDecide} /> : null}
        </div>
      ) : null}
      <DecideDialog value={decide} onClose={() => setDecide(null)} what={count?.countNo ?? ""}
        figures={count ? [["Items counted", count.lines.length], ["Different from the ledger", count.lines.filter((l) => toNumber(l.variance) !== 0).length]] : undefined}
        onDecide={(approve, note) => act.mutateAsync({ approve, note })} />
    </Sheet>
  );
}
