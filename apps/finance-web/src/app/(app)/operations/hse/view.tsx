// HSE dashboard: safety rates, open work, what needs attention, documents to review, emergency contacts, the monthly KPI tracker, lessons and department actions.
"use client";

import { Badge, Button, Card, date, dateTime, NativeSelect, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { Download } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { ActionMeta, DepartmentActions } from "@/components/operations/hse-actions";
import { EmergencyContacts } from "@/components/operations/emergency-contacts";
import { MiniTable, Section } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { type ActionView, allowedText, barPercent, DEPARTMENT, type DocumentView, HSE, INCIDENT_KIND, type KpiYear, label, monthLabel, type Overview, PAPER, type PermitView, PERMIT_KIND, plain, plural } from "@/lib/hse";
import { useCan, useMe } from "@/lib/me";
import { ActionDecision, CheckDialog, invalidate, LessonList, PermitDecision, type PermitMode, sourceName } from "./parts";

export default function Dashboard() {
  const can = useCan();
  const me = useMe();
  const q = useApi<Overview>(`${HSE}/overview`, undefined, { refetchInterval: 60_000 });
  const documents = useApi<DocumentView[]>(`${HSE}/documents`, { status: "DUE" });
  const [permit, setPermit] = React.useState<{ p: PermitView; mode: PermitMode } | null>(null);
  const [done, setDone] = React.useState<{ a: ActionView; mode: "done" | "cancel" } | null>(null);
  const [check, setCheck] = React.useState<ActionView | null>(null);
  const finish = useAction(({ a, note }: { a: ActionView; note: string }) => api(`${HSE}/actions/${a.id}/done`, { body: { note } }),
    { success: "Action marked done", invalidate });
  const o = q.data;
  const manage = can("HSE_MANAGE");
  const approve = can("HSE_APPROVE");
  const owner = !manage && can("OPERATIONS_APPROVE");
  const maxBar = Math.max(1, ...(o?.trend ?? []).flatMap((t) => [t.incidents, t.near_misses]));
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Safety dashboard"
        description="Safety rates, open work and what needs attention today."
        actions={manage ? (
          <div className="flex flex-wrap gap-2">
            <Button asChild variant="primary"><Link href="/operations/hse/incidents?new=1">Record incident</Link></Button>
            <Button asChild variant="ghost"><Link href="/operations/hse/permits?new=1">Request permit</Link></Button>
            <Button asChild variant="ghost"><Link href="/operations/hse/risks?tab=inspections&new=1">Record inspection</Link></Button>
          </div>
        ) : null} />
      {!o ? <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-24" />)}</div> : (
        <>
          <div className="mb-3 grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
            <Tile label="Days without a lost-time injury" value={o.daysWithoutLti ?? "None recorded"} sub={o.daysWithoutLti === null ? "since records began" : o.lastLtiAt ? `Last one ${date(o.lastLtiAt)}` : undefined} />
            <Tile label="LTIFR (12 months)" value={o.rates.ltifr === null ? "—" : plain(o.rates.ltifr)} sub={o.rates.ltifr === null ? "Enter hours worked" : "per million hours"} />
            <Tile label="TRIFR (12 months)" value={o.rates.trifr === null ? "—" : plain(o.rates.trifr)} sub={o.rates.trifr === null ? "Enter hours worked" : "per million hours"} />
            <Tile label="Open incidents" value={o.incidents.open} sub={plural(o.incidents.new_reports, "new report")} />
            <Tile label="Overdue actions" value={o.actions.overdue} tone={o.actions.overdue > 0 ? "bad" : undefined} sub={`${o.actions.open} open, ${o.actions.escalated} escalated`} />
            <Tile label="Actions to check" value={o.actions.to_verify} tone={o.actions.to_verify > 0 ? "warn" : undefined} sub={`${o.actions.verified_30} checked in 30 days`} />
          </div>
          <div className="mb-6 grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
            <Tile label="Permits live now" value={o.permits.live} sub={`${o.permits.awaiting} waiting for approval`} />
            <Tile label="Inspections this month" value={o.inspections.this_month} sub={plural(o.inspections.failed_items, "failed item")} />
            <Tile label="High risks" value={o.risks.high} tone={o.risks.high > 0 ? "warn" : undefined} sub={`${plural(o.risks.reviews_due, "review")} due`} />
            <Tile label="Outside the limits (30 days)" value={o.environment.exceedances_30} tone={o.environment.exceedances_30 > 0 ? "bad" : undefined} sub={plural(o.environment.readings_30, "reading")} />
            <Tile label="Last drill" value={o.training.last_drill ? date(o.training.last_drill) : "None recorded"} />
            <Link href="/operations/hse/documents?status=DUE" className="block rounded-xl focus-visible:outline-2">
              <Tile label="Documents to review" value={documents.data ? documents.data.length : "—"} tone={documents.data?.some((d) => d.status === "OVERDUE") ? "bad" : documents.data?.length ? "warn" : undefined}
                sub={documents.data?.length ? `${documents.data.filter((d) => d.status === "OVERDUE").length} overdue` : "All up to date"} />
            </Link>
          </div>
          <div className="grid gap-6">
            {owner ? <DepartmentActions title="Actions for your departments" /> : null}
            {o.workStopped.length ? (
              <Section title="Work stopped">
                <MiniTable rows={o.workStopped} cols={[
                  { h: "Number", c: (r) => <Link className="font-mono text-accent hover:underline" href={`/operations/hse/incidents?open=${r.id}`}>{r.incidentNo}</Link> },
                  { h: "What", c: (r) => <span>{label(INCIDENT_KIND, r.kind)}<span className="block text-[11.5px] text-faint">{r.area}{r.department ? `, ${label(DEPARTMENT, r.department)}` : ""}</span></span> },
                  { h: "Stopped", c: (r) => <span className="whitespace-nowrap">{dateTime(r.workStoppedAt)}<span className="block text-[11.5px] text-faint">by {r.workStoppedName ?? "—"}</span></span> },
                  { h: "Which work", c: (r) => r.workStopNote ?? "—" },
                ]} />
              </Section>
            ) : null}
            {o.newReports.length ? (
              <Section title="New reports from staff">
                <MiniTable rows={o.newReports} cols={[
                  { h: "Number", c: (r) => <Link className="font-mono text-accent hover:underline" href={`/operations/hse/incidents?open=${r.id}`}>{r.incidentNo}</Link> },
                  { h: "What", c: (r) => label(INCIDENT_KIND, r.kind) },
                  { h: "Where", c: (r) => r.area },
                  { h: "When", c: (r) => dateTime(r.occurredAt) },
                  { h: "Reported by", c: (r) => r.reportedName ?? "—" },
                ]} />
              </Section>
            ) : null}
            {o.actionsToVerify.length ? (
              <Section title="Actions to check">
                <MiniTable rows={o.actionsToVerify} cols={[
                  { h: "Number", c: (a) => <span className="font-mono">{a.actionNo}</span> },
                  { h: "Action", c: (a) => <div className="min-w-48">{a.title}<span className="block text-[11.5px] text-faint">{sourceName(a)}</span><ActionMeta a={a} /></div> },
                  { h: "Done", c: (a) => <span>{a.doneName ?? "—"}<span className="block whitespace-nowrap text-[11.5px] text-faint">{dateTime(a.doneAt)}</span></span> },
                  { h: "", c: (a) => manage ? (a.doneBy !== me.id ? <Button size="sm" variant="primary" onClick={() => setCheck(a)}>Check it worked</Button>
                    : <span className="text-[12px] text-muted">Someone else checks it</span>) : null },
                ]} />
              </Section>
            ) : null}
            {o.permitsToDecide.length ? (
              <Section title="Permits waiting for approval">
                <MiniTable rows={o.permitsToDecide} cols={[
                  { h: "Number", c: (p) => <Link className="font-mono text-accent hover:underline" href={`/operations/hse/permits?open=${p.id}`}>{p.permitNo}</Link> },
                  { h: "Kind", c: (p) => label(PERMIT_KIND, p.kind) },
                  { h: "Where", c: (p) => p.location },
                  { h: "Valid", c: (p) => `${dateTime(p.validFrom)} to ${dateTime(p.validTo)}` },
                  { h: "Requested by", c: (p) => p.requestedName ?? "—" },
                  { h: "", c: (p) => approve && p.requestedBy !== me.id ? (
                    <div className="flex gap-2">
                      <Button size="sm" variant="primary" onClick={() => setPermit({ p, mode: "approve" })}>Approve</Button>
                      <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setPermit({ p, mode: "reject" })}>Refuse</Button>
                    </div>
                  ) : null },
                ]} />
              </Section>
            ) : null}
            {o.papers?.length ? (
              <Section title="Truck and driver papers">
                <MiniTable rows={o.papers} cols={[
                  { h: "Truck or driver", c: (p) => <span className={p.holderType === "VEHICLE" ? "font-mono" : undefined}>{p.holder}</span> },
                  { h: "Paper", c: (p) => label(PAPER, p.paper) },
                  { h: "Expires", c: (p) => date(p.until) },
                  { h: "", c: (p) => p.daysLeft < 0 ? <Badge tone="bad">Expired</Badge> : <Badge tone="warn">{p.daysLeft === 0 ? "Today" : `${p.daysLeft} day${p.daysLeft === 1 ? "" : "s"} left`}</Badge> },
                ]} />
              </Section>
            ) : null}
            {o.permitsToClose.length ? (
              <Section title="Permits to close">
                <MiniTable rows={o.permitsToClose} cols={[
                  { h: "Number", c: (p) => <Link className="font-mono text-accent hover:underline" href={`/operations/hse/permits?open=${p.id}`}>{p.permitNo}</Link> },
                  { h: "Kind", c: (p) => label(PERMIT_KIND, p.kind) },
                  { h: "Where", c: (p) => p.location },
                  { h: "Ended", c: (p) => dateTime(p.validTo) },
                  { h: "", c: (p) => manage ? <Button size="sm" variant="ghost" onClick={() => setPermit({ p, mode: "close" })}>Close</Button> : null },
                ]} />
              </Section>
            ) : null}
            {o.overdueActions.length ? (
              <Section title="Overdue actions">
                <MiniTable rows={o.overdueActions} cols={[
                  { h: "Number", c: (a) => <span className="font-mono">{a.actionNo}</span> },
                  { h: "Action", c: (a) => (
                    <div className="min-w-48">
                      {a.title}{a.sourceNo ? <span className="block text-[11.5px] text-faint">{a.sourceNo}</span> : null}
                      <ActionMeta a={a} />
                      {a.reworkNote ? <p className="mt-1 text-[12px] text-bad">Sent back by HSE: {a.reworkNote}</p> : null}
                    </div>) },
                  { h: "Owner", c: (a) => a.ownerName },
                  { h: "Due", c: (a) => <Badge tone="bad">{date(a.dueOn)}</Badge> },
                  { h: "", c: (a) => manage ? <Button size="sm" variant="primary" onClick={() => setDone({ a, mode: "done" })}>Mark done</Button> : null },
                ]} />
              </Section>
            ) : null}
            {o.exceedances.length ? (
              <Section title="Readings outside the limits">
                <MiniTable rows={o.exceedances} cols={[
                  { h: "When", c: (e) => dateTime(e.measured_at) },
                  { h: "What", c: (e) => e.label },
                  { h: "Where", c: (e) => e.point },
                  { h: "Value", right: true, c: (e) => `${plain(e.value)} ${e.unit}` },
                  { h: "Allowed", right: true, c: (e) => allowedText(e.limit_min, e.limit_value, e.unit) },
                ]} />
              </Section>
            ) : null}
            {o.lessons.length ? (
              <Section title="Lessons learnt">
                <LessonList lessons={o.lessons} numbers />
              </Section>
            ) : null}
            <Section title="Incidents and near misses, last 6 months">
              <Card className="grid gap-3 p-4">
                <div className="flex gap-4 text-[12px] text-muted">
                  <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-bad" />Incidents</span>
                  <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-warn" />Near misses</span>
                </div>
                {o.trend.map((t) => (
                  <div key={t.month} className="grid grid-cols-[72px_1fr] items-center gap-3 text-[12.5px]">
                    <span className="text-muted">{monthLabel(`${t.month}-01`)}</span>
                    <div className="grid gap-1">
                      <div className="flex items-center gap-2">
                        <div className="h-2.5 rounded-sm bg-bad" style={{ width: `${barPercent(t.incidents, maxBar)}%` }} />
                        <span className="tabular text-ink">{t.incidents}</span>
                      </div>
                      <div className="flex items-center gap-2">
                        <div className="h-2.5 rounded-sm bg-warn" style={{ width: `${barPercent(t.near_misses, maxBar)}%` }} />
                        <span className="tabular text-ink">{t.near_misses}</span>
                      </div>
                    </div>
                  </div>
                ))}
              </Card>
            </Section>
            <EmergencyContacts path={`${HSE}/contacts`} manage={manage} />
            <KpiTracker />
          </div>
        </>
      )}
      <PermitDecision permit={permit?.p ?? null} mode={permit?.mode ?? null} onClose={() => setPermit(null)} />
      <ActionDecision target={done} onClose={() => setDone(null)} onConfirm={(note) => finish.mutateAsync({ a: done!.a, note })} />
      {check ? <CheckDialog action={check} onClose={() => setCheck(null)} /> : null}
    </>
  );
}

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const figure = (v: string | null, percent: boolean) => (v === null ? "—" : `${toNumber(v).toLocaleString("en-GH", { maximumFractionDigits: 1 })}${percent ? "%" : ""}`);

function KpiTracker() {
  const now = new Date().getFullYear();
  const [year, setYear] = React.useState(now);
  const k = useApi<KpiYear>(`${HSE}/kpis`, { year }, { keepPrevious: true });
  return (
    <Section title="Objectives and KPI tracker" actions={<div className="flex items-center gap-2">
      <NativeSelect value={String(year)} onChange={(e) => setYear(Number(e.target.value))} className="h-8 w-24" aria-label="Year">
        {[now, now - 1, now - 2].map((y) => <option key={y} value={y}>{y}</option>)}
      </NativeSelect>
      <Button size="sm" onClick={() => download(`${HSE}/kpis/export`, { year })}><Download />Excel</Button>
    </div>}>
      {!k.data ? <Skeleton className="h-48" /> : (
        <MiniTable rows={k.data.rows} pageSize={20} cols={[
          { h: "KPI", c: (r) => <span className="whitespace-nowrap font-medium text-ink">{r.kpi}</span> },
          ...MONTHS.map((m, i) => ({ h: m, right: true, c: (r: KpiYear["rows"][number]) => <span className="tabular text-muted">{figure(r.months[i], r.percent)}</span> })),
          { h: "Total", right: true, c: (r) => <span className="tabular font-semibold text-ink">{figure(r.total, r.percent)}</span> },
        ]} />
      )}
    </Section>
  );
}

