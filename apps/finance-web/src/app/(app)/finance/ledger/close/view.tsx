"use client";
import { Can } from "@/components/can";

import type { Checklist, Period } from "@pms/api-client";
import { Badge, Button, Card, cn, dateTime, Dialog, EmptyState, Field, money, PageHeader, Skeleton, StatusBadge, Textarea, number } from "@pms/ui";
import { ArrowRight, CalendarCheck, CircleCheck, Lock, LockOpen, RefreshCw, TriangleExclamationPoint } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

const monthName = (p: string) => new Date(`${p}-15T12:00:00Z`).toLocaleDateString("en-GB", { month: "long", year: "numeric" });

export default function ClosePage() {
  const can = useCan();
  const periods = useApi<Period[]>("/api/v1/ledger/periods");
  const [selected, setSelected] = useQueryState("period", parseAsString);
  const list = [...(periods.data ?? [])].sort((a, b) => (b.period ?? "").localeCompare(a.period ?? ""));
  const current = selected ?? list.find((p) => p.status !== "CLOSED")?.period ?? list[0]?.period ?? null;
  const p = list.find((x) => x.period === current);

  return (
    <>
      <PageHeader title="Month close" />
      <div className="grid gap-5 lg:grid-cols-[300px_minmax(0,1fr)]">
        <Card className="h-fit p-2">
          {periods.isLoading ? <Skeleton className="h-40" /> : list.map((x) => (
            <button key={x.period} type="button" onClick={() => setSelected(x.period!)}
              className={cn("flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-left", x.period === current ? "bg-accent-soft" : "hover:bg-surface-2")}>
              <span className={cn("grid size-8 place-items-center rounded-lg [&_svg]:size-4", x.status === "CLOSED" ? "bg-surface-3 text-muted" : x.status === "SOFT_CLOSED" ? "bg-warn-soft text-warn" : "bg-good-soft text-good")}>
                {x.status === "CLOSED" ? <Lock /> : x.status === "SOFT_CLOSED" ? <CalendarCheck /> : <LockOpen />}
              </span>
              <span className="flex-1"><span className="block text-[14px] font-medium text-fg">{monthName(x.period!)}</span><span className="block text-[12px] text-faint">{number(x.entries)} entries</span></span>
              <StatusBadge status={x.status} />
            </button>
          ))}
        </Card>
        {p ? <PeriodPanel key={p.period} p={p} can={can} /> : <Card><EmptyState icon={<CalendarCheck />} title="No periods yet" /></Card>}
      </div>
    </>
  );
}

function PeriodPanel({ p, can }: { p: Period; can: (x: string) => boolean }) {
  const check = useApi<Checklist>(`/api/v1/ledger/periods/${p.period}/checklist`);
  const [dialog, setDialog] = React.useState<null | "close" | "reopen">(null);
  const soft = useAction(() => api(`/api/v1/ledger/periods/${p.period}/soft-close`, { method: "POST" }), {
    success: `${monthName(p.period!)} soft-closed: only finance adjustments can post now`, invalidate: ["/api/v1/ledger"],
  });
  const reval = useAction(() => api<{ bills: number; adjustment: string }>("/api/v1/payables/revaluation", { body: { asAt: p.endsOn } }), {
    success: (r) => r.bills ? `Revalued ${r.bills} foreign currency bills: ${money(r.adjustment)}` : "No foreign currency balances to revalue", invalidate: ["/api/v1/ledger", "/api/v1/payables"],
  });
  const c = check.data;
  const blocking = c?.issues?.filter((i) => i.blocking) ?? [];
  const advisory = c?.issues?.filter((i) => !i.blocking) ?? [];
  const steps = [
    { label: "Open", done: true },
    { label: "Soft-closed", done: p.status === "SOFT_CLOSED" || p.status === "CLOSED" },
    { label: "Closed", done: p.status === "CLOSED" },
  ];

  return (
    <div className="grid gap-4">
      <Card className="p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <p className="text-[12px] text-faint">{p.startsOn} to {p.endsOn} · fiscal {p.fiscalYear}</p>
            <h2 className="text-[22px] font-semibold">{monthName(p.period!)}</h2>
            <ol className="mt-3 flex items-center gap-2 text-[12.5px]">
              {steps.map((s, i) => (
                <li key={s.label} className="flex items-center gap-2">
                  <span className={cn("grid size-5 place-items-center rounded-full text-[11px] font-semibold", s.done ? "bg-good text-good-fg" : "bg-surface-3 text-faint")}>{s.done ? "✓" : i + 1}</span>
                  <span className={s.done ? "font-medium text-fg" : "text-muted"}>{s.label}</span>
                  {i < steps.length - 1 ? <span className="h-px w-8 bg-border" /> : null}
                </li>
              ))}
            </ol>
          </div>
          <div className="flex flex-wrap gap-2">
            {p.status !== "CLOSED" && can("PAYABLES_EDIT") ? <Button onClick={() => reval.mutate(undefined)} loading={reval.isPending}><RefreshCw />Revalue FX</Button> : null}
            {p.status === "OPEN" && can("PERIOD_CLOSE") ? <Button onClick={() => soft.mutate(undefined)} loading={soft.isPending}><CalendarCheck />Soft-close</Button> : null}
            {p.status !== "CLOSED" && can("PERIOD_CLOSE") ? <Button variant="primary" disabled={!c?.canClose} onClick={() => setDialog("close")}><Lock />Close month</Button> : null}
            {p.status === "CLOSED" && can("PERIOD_CLOSE") ? <Button onClick={() => setDialog("reopen")}><LockOpen />Request reopen</Button> : null}
          </div>
        </div>
        {p.closedName ? <p className="mt-3 text-[12.5px] text-muted">Closed by {p.closedName} {dateTime(p.closedAt)}{p.note ? ` · ${p.note}` : ""}</p> : p.softClosedName ? <p className="mt-3 text-[12.5px] text-muted">Soft-closed by {p.softClosedName} {dateTime(p.softClosedAt)}</p> : null}
      </Card>

      {!c ? <Skeleton className="h-48" /> : (
        <>
          <div className={cn("flex items-center gap-2 rounded-xl border px-4 py-3 text-[13.5px]", c.canClose ? "border-good/30 bg-good-soft text-good" : "border-warn/30 bg-warn-soft text-warn")}>
            {c.canClose ? <CircleCheck className="size-4" /> : <TriangleExclamationPoint className="size-4" />}
            {c.canClose ? "Nothing is blocking the close." : `${blocking.length} item${blocking.length === 1 ? "" : "s"} must be cleared before the month can close.`}
            <span className="ml-auto text-[12.5px] text-muted">Debits {money(c.debits)} · credits {money(c.credits)}</span>
          </div>
          <Card>
            <div className="grid divide-y divide-border">
              {[...blocking, ...advisory].map((i) => (
                <div key={i.code} className="flex items-center gap-4 px-5 py-3.5">
                  <span className={cn("grid size-8 shrink-0 place-items-center rounded-lg [&_svg]:size-4", i.blocking ? "bg-bad-soft text-bad" : "bg-warn-soft text-warn")}><TriangleExclamationPoint /></span>
                  <div className="min-w-0 flex-1">
                    <p className="text-[13.5px] font-medium text-fg">{i.message}</p>
                    <p className="text-[12px] text-faint">{i.area} · {i.blocking ? "must be cleared" : "check before closing"}</p>
                  </div>
                  <Badge tone={i.blocking ? "bad" : "warn"} dot={false}>{i.count}</Badge>
                  {i.link ? <Button size="sm" variant="ghost" asChild><Link href={i.link}>Open<ArrowRight /></Link></Button> : null}
                </div>
              ))}
              {!c.issues?.length ? <div className="flex items-center gap-3 px-5 py-6 text-[13.5px] text-good"><CircleCheck className="size-5" />Every check passes: billing, banking, approvals and payables are all clear for this month.</div> : null}
            </div>
          </Card>
        </>
      )}
      <Can any={["PERIOD_CLOSE"]}><CloseDialog open={dialog === "close"} onClose={() => setDialog(null)} period={p.period!} /></Can>
      <Can any={["PERIOD_CLOSE"]}><ReopenDialog open={dialog === "reopen"} onClose={() => setDialog(null)} period={p.period!} /></Can>
    </div>
  );
}

function CloseDialog({ open, onClose, period }: { open: boolean; onClose: () => void; period: string }) {
  const [note, setNote] = React.useState("");
  const m = useAction(() => api(`/api/v1/ledger/periods/${period}/close`, { body: { note: note || null } }), {
    success: `${monthName(period)} is closed`, invalidate: ["/api/v1/ledger"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Close ${monthName(period)}?`} description="Stops all postings dated in this month."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}><Lock />Close month</Button></>}>
      <Field label="Note (optional)"><Textarea value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Reviewed with the auditors; VAT return filed" /></Field>
    </Dialog>
  );
}

function ReopenDialog({ open, onClose, period }: { open: boolean; onClose: () => void; period: string }) {
  const [reason, setReason] = React.useState("");
  const m = useAction(() => api(`/api/v1/ledger/periods/${period}/reopen`, { body: { reason } }), {
    success: "Reopen request sent to the finance manager", invalidate: ["/api/v1/ledger", "/api/v1/approvals"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Reopen ${monthName(period)}?`} description="Existing reports may change. Requires manager approval."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={reason.trim().length < 10} loading={m.isPending} onClick={() => m.mutate(undefined)}>Request reopen</Button></>}>
      <Field label="Why"><Textarea autoFocus value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Supplier bill for October clinker received late; must be accrued in October" /></Field>
    </Dialog>
  );
}
