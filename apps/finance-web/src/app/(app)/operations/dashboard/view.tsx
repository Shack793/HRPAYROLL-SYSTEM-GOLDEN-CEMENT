"use client";

import { Button, Card, CardHeader, relative, Skeleton, time } from "@pms/ui";
import { ArrowRight, BookCheck, ClipboardCheck, DoorOpen, PackageCheck, PencilLine, Scale } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { WeighbridgeStats, useWeighbridgeSummary } from "@/components/operations/live-stats";
import { ScaleConnection } from "@/components/operations/scale-connection";
import { OutcomeBadge, party, SourceBadge, TicketSheet } from "@/components/operations/ticket-sheet";
import { OperationsHero } from "@/components/operations/workspace";
import { today } from "@/components/toolbar";
import { canAccessPage } from "@/lib/access";
import { useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";
import { kg, OPERATION, OPS, type Ticket } from "@/lib/operations";

/** The weighbridge operator's dashboard: today live, the scale connection, what needs a hand and the latest tickets. */
export default function WeighbridgeDashboard() {
  const can = useCan();
  const me = useMe();
  const router = useRouter();
  const [open, setOpen] = React.useState<string | null>(null);
  const summary = useWeighbridgeSummary();
  const latest = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { from: today(-1), to: today() }, { refetchInterval: 15_000 });
  const attention = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { outcome: "ATTENTION", from: today(-7), to: today() }, { refetchInterval: 20_000 });
  const review = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { review: "PENDING", from: today(-30), to: today() }, { refetchInterval: 20_000 });
  const needs = [...(attention.data ?? []), ...(review.data ?? []).filter((t) => !t.voidedAt)]
    .filter((t, i, all) => all.findIndex((x) => x.id === t.id) === i).slice(0, 8);
  const steps = [
    { href: "/operations/gate", label: "Gate", step: "01 · Arrive", icon: <DoorOpen /> },
    { href: "/operations/weighbridge", label: "Weighbridge", step: "02 · Weigh", icon: <Scale /> },
    { href: "/operations/loading", label: "Loading bay", step: "03 · Load", icon: <PackageCheck /> },
    { href: "/operations/manual-entry", label: "Manual entry", step: "04 · By hand", icon: <PencilLine /> },
    { href: "/operations/register", label: "Daily register", step: "05 · Reconcile", icon: <BookCheck /> },
  ].filter((s) => canAccessPage(me, s.href));

  return (
    <div className="grid gap-6">
      <OperationsHero title="Weighbridge">
        <Link href="/operations/register" className="inline-flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-3 text-[13px] font-semibold text-accent hover:bg-accent-soft">
          Daily register<ArrowRight className="size-4" />
        </Link>
        {can("WEIGHBRIDGE_RECORD") ? <Button variant="primary" onClick={() => router.push("/operations/manual-entry")}><PencilLine />Manual entry</Button> : null}
      </OperationsHero>

      {steps.length > 1 ? <div className="workflow-strip" aria-label="Weighbridge shortcuts">
        {steps.map((s) => <Link key={s.href} href={s.href} className="workflow-step">{s.icon}<span><small>{s.step}</small><strong>{s.label}</strong></span><ArrowRight className="ml-auto opacity-40" /></Link>)}
      </div> : null}

      <WeighbridgeStats summary={summary.data} />

      <ScaleConnection onTicket={(id) => setOpen(id)} />

      <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.25fr)]">
        <Card>
          <CardHeader title="Needs a hand"
            actions={can("OPERATIONS_APPROVE") || can("WEIGHBRIDGE_RECORD") ? <Link href="/operations/manual-records?review=PENDING" className="text-[12.5px] font-medium text-accent hover:underline">Manual records</Link> : null} />
          {!attention.data || !review.data ? <div className="p-5"><Skeleton className="h-40" /></div> : !needs.length ? (
            <p className="flex items-center justify-center gap-2 border-t border-border px-5 py-10 text-[13px] text-muted"><ClipboardCheck className="size-4 text-good" />Nothing is waiting.</p>
          ) : (
            <ul className="divide-y divide-border border-t border-border">
              {needs.map((t) => (
                <li key={t.id}>
                  <button onClick={() => setOpen(t.id)} className="flex w-full items-center justify-between gap-3 px-5 py-3 text-left hover:bg-surface-2">
                    <span className="min-w-0">
                      <span className="flex items-center gap-2"><span className="font-mono text-[12.5px] font-semibold text-ink">{t.ticketNo}</span><SourceBadge t={t} /></span>
                      <span className="block truncate text-[12.5px] text-muted">{t.vehicleReg} · {party(t)}{t.outcomeNote && t.outcome !== "DISPATCHED" && t.outcome !== "RECEIVED" ? ` · ${t.outcomeNote}` : ""}</span>
                    </span>
                    {t.reviewStatus === "PENDING" && !["UNMATCHED", "NOT_CLEARED", "SALES_HOLD"].includes(t.outcome)
                      ? <span className="shrink-0 rounded-full bg-warn-soft px-2 py-0.5 text-[11.5px] font-medium text-warn">Awaiting review</span>
                      : <OutcomeBadge t={t} />}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card>
          <CardHeader title="Latest tickets"
            actions={<Link href="/operations/weighbridge" className="text-[12.5px] font-medium text-accent hover:underline">All tickets</Link>} />
          {!latest.data ? <div className="p-5"><Skeleton className="h-40" /></div> : !latest.data.length ? (
            <p className="border-t border-border px-5 py-10 text-center text-[13px] text-muted">No tickets yet today.</p>
          ) : (
            <ul className="divide-y divide-border border-t border-border">
              {latest.data.slice(0, 8).map((t) => (
                <li key={t.id}>
                  <button onClick={() => setOpen(t.id)} className="grid w-full grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-4 px-5 py-3 text-left hover:bg-surface-2">
                    <span className="min-w-0">
                      <span className="flex items-center gap-2">
                        <span className={`font-mono text-[13px] font-semibold text-ink ${t.voidedAt ? "line-through opacity-60" : ""}`}>{t.vehicleReg}</span>
                        <span className="text-[11.5px] text-faint">{OPERATION[t.operation]} · {time(t.weighedAt)}</span>
                      </span>
                      <span className="block truncate text-[12.5px] text-muted">{party(t)} · {t.ticketNo}</span>
                    </span>
                    <span className="text-right"><span className="block font-semibold tabular text-ink">{kg(t.netKg ?? t.grossKg ?? t.tareKg)}</span>
                      <span className="block text-[11px] text-faint">{t.netKg ? "net" : "one weight"} · {relative(t.createdAt)}</span></span>
                    <OutcomeBadge t={t} />
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
      <TicketSheet id={open} onClose={() => setOpen(null)} />
    </div>
  );
}
