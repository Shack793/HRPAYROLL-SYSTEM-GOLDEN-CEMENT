"use client";

import { Button, Card, number, PageHeader, Skeleton } from "@pms/ui";
import * as React from "react";
import { DateRange, Section, today, Toolbar } from "@/components/toolbar";
import { download, useApi } from "@/lib/api";
import { CORR, type Summary } from "@/lib/correspondence";

function Metric({ label, value, hint, tone }: { label: string; value: React.ReactNode; hint?: string; tone?: "warn" | "bad" | "good" }) {
  return (
    <Card className="p-4">
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={`mt-1 text-[24px] font-semibold leading-tight tabular ${tone === "bad" ? "text-bad" : tone === "warn" ? "text-warn" : tone === "good" ? "text-good" : "text-ink"}`}>{value}</p>
      {hint ? <p className="mt-1 text-[12px] text-faint">{hint}</p> : null}
    </Card>
  );
}

function Pairs({ rows }: { rows: [string, number][] }) {
  return (
    <div className="overflow-hidden rounded-xl border border-border bg-surface">
      <table className="w-full text-[13px]">
        <tbody>
          {rows.map(([label, value]) => (
            <tr key={label} className="border-b border-border last:border-0">
              <td className="px-3 py-2 text-muted">{label}</td>
              <td className="px-3 py-2 text-right font-medium tabular text-ink">{number(value)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export default function CorrespondenceReports() {
  const first = today().slice(0, 8) + "01";
  const [from, setFrom] = React.useState(first);
  const [to, setTo] = React.useState(today());
  const s = useApi<Summary>(`${CORR}/reports/summary`, { from, to });
  const d = s.data;
  return (
    <>
      <PageHeader eyebrow="Correspondence" title="Correspondence reports" description="Volumes, turnaround times, overdue letters and staff workload for the period." />
      <Toolbar>
        <DateRange from={from} to={to} onChange={(a, b) => { setFrom(a); setTo(b); }} />
        <Button variant="primary" disabled={!d} onClick={() => download(`${CORR}/reports/export`, { from, to })}>Export to Excel</Button>
      </Toolbar>
      {s.isLoading || !d ? <Skeleton className="h-96" /> : (
        <div className="grid gap-6">
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            <Metric label="Incoming letters" value={number(d.incoming.total)} hint={`${number(d.incoming.closed)} closed`} />
            <Metric label="Outgoing letters" value={number(d.outgoing.total)} hint={`${number(d.outgoing.dispatched)} dispatched · ${number(d.outgoing.closed)} closed`} />
            <Metric label="Overdue letters" value={number(d.overdueLetters)} hint={`${number(d.overdueRoutes)} overdue staff routes`} tone={d.overdueLetters || d.overdueRoutes ? "bad" : "good"} />
            <Metric label="Average turnaround" value={`${d.avgMinuteDays == null ? "—" : d.avgMinuteDays.toFixed(1)} / ${d.avgResponseDays == null ? "—" : d.avgResponseDays.toFixed(1)} d`} hint="To minute / to first response" />
          </div>

          <div className="grid gap-4 lg:grid-cols-2">
            <Section title="Incoming by status">
              <Pairs rows={[
                ["Received", d.incoming.received], ["Pending GM review", d.incoming.pendingGmReview],
                ["Returned to secretary", d.incoming.returnedToSecretary], ["Minuted", d.incoming.minuted],
                ["Forwarded for action", d.incoming.forwardedForAction], ["Forwarded for information", d.incoming.forwardedForInformation],
                ["Under review", d.incoming.underReview], ["Response submitted", d.incoming.responseSubmitted],
                ["Action completed", d.incoming.actionCompleted], ["Closed", d.incoming.closed],
              ]} />
            </Section>
            <Section title="Outgoing by status">
              <Pairs rows={[
                ["Draft", d.outgoing.draft], ["Pending approval", d.outgoing.pendingApproval], ["Returned", d.outgoing.returned],
                ["Approved", d.outgoing.approved], ["Dispatched", d.outgoing.dispatched], ["Closed", d.outgoing.closed],
              ]} />
            </Section>
          </div>

          <Section title="Letters by category">
            <div className="overflow-x-auto rounded-xl border border-border bg-surface">
              <table className="w-full text-[13px]">
                <thead>
                  <tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                    <th className="px-3 py-2">Category</th>
                    <th className="px-3 py-2 text-right">Incoming</th>
                    <th className="px-3 py-2 text-right">Outgoing</th>
                    <th className="px-3 py-2 text-right">Total</th>
                  </tr>
                </thead>
                <tbody>
                  {!d.byCategory.length ? (
                    <tr><td colSpan={4} className="px-3 py-6 text-center text-muted">No letters in this period.</td></tr>
                  ) : d.byCategory.map((c) => (
                    <tr key={c.category} className="border-b border-border last:border-0">
                      <td className="px-3 py-2 font-medium text-ink">{c.category}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(c.incoming)}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(c.outgoing)}</td>
                      <td className="px-3 py-2 text-right tabular font-semibold text-ink">{number(c.total)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Section>

          <Section title="Workload by staff">
            <div className="overflow-x-auto rounded-xl border border-border bg-surface">
              <table className="w-full text-[13px]">
                <thead>
                  <tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                    <th className="px-3 py-2">Staff</th>
                    <th className="px-3 py-2 text-right">Assigned</th>
                    <th className="px-3 py-2 text-right">Pending</th>
                    <th className="px-3 py-2 text-right">Under review</th>
                    <th className="px-3 py-2 text-right">Responded</th>
                    <th className="px-3 py-2 text-right">Completed</th>
                    <th className="px-3 py-2 text-right">Overdue</th>
                  </tr>
                </thead>
                <tbody>
                  {!d.byStaff.length ? (
                    <tr><td colSpan={7} className="px-3 py-6 text-center text-muted">No letters have been routed in this period.</td></tr>
                  ) : d.byStaff.map((r) => (
                    <tr key={r.staffId} className="border-b border-border last:border-0">
                      <td className="px-3 py-2 font-medium text-ink">{r.staffName}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(r.assigned)}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(r.pending)}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(r.underReview)}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(r.responseSubmitted)}</td>
                      <td className="px-3 py-2 text-right tabular text-ink">{number(r.completed)}</td>
                      <td className={`px-3 py-2 text-right tabular ${r.overdue ? "font-semibold text-bad" : "text-muted"}`}>{number(r.overdue)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Section>
        </div>
      )}
    </>
  );
}
