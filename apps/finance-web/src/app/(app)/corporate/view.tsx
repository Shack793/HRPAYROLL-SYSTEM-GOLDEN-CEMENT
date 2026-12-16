// CA&C dashboard: progress by pillar, open tasks and approvals, licences due and the workflow.
"use client";

import { Badge, Button, Card, date, Dialog, Field, NativeSelect, PageHeader, Skeleton } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  barPercent, CAC, cycleLabel, daysText, LICENCE_STATE, type LicenceView, MOST_EVIDENCE, type Overview, PILLAR, type Pillar, progressText, type RequestView, renewalDue,
  WORKFLOW,
} from "@/lib/corporate";
import { useCan, useMe } from "@/lib/me";
import { Dash, EvidenceUpload, invalidate, Muted, type Preset, RequestDialog, StatusBadge, Sub, useOptions } from "./parts";

export default function Dashboard() {
  const can = useCan();
  const manage = can("COMPLIANCE_MANAGE");
  const head = manage && can("COMPLIANCE_APPROVE");
  const [cycle, setCycle] = useQueryState("cycle", parseAsString);
  const q = useApi<Overview>(`${CAC}/overview`, { cycle: cycle || undefined }, { keepPrevious: true, refetchInterval: 60_000 });
  const [creating, setCreating] = React.useState<Preset | null>(null);
  const [uploading, setUploading] = React.useState(false);
  const [changing, setChanging] = React.useState<Pillar | null>(null);
  const o = q.data;
  return (
    <>
      <PageHeader eyebrow="Corporate affairs" title="CA&C dashboard" description={`Golden Cement · ${cycleLabel(o?.cycle)}`}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {o ? (
              <NativeSelect value={o.cycle} onChange={(e) => setCycle(e.target.value || null)} className="h-9 w-32" aria-label="Quarter">
                {o.cycles.map((c) => <option key={c} value={c}>{cycleLabel(c)}</option>)}
              </NativeSelect>
            ) : null}
            {manage ? <Button variant="ghost" onClick={() => setUploading(true)}>Upload evidence</Button> : null}
            {manage ? <Button variant="primary" onClick={() => setCreating({})}>New request</Button> : null}
          </div>
        } />
      {!o ? <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">{Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-24" />)}</div> : (
        <div className="grid gap-6">
          <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
            <Tile label="Overall progress" value={`${o.overallPct}%`} sub="this quarter" />
            <Tile label="Open requests" value={o.counts.open} />
            <Tile label="Awaiting your approval" value={o.counts.awaiting_me} tone={o.counts.awaiting_me ? "warn" : undefined} />
            <Tile label="Overdue tasks" value={o.counts.overdue} tone={o.counts.overdue ? "bad" : undefined} />
          </div>
          <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
            <Section title="Progress by pillar">
              <Card className="grid gap-4 p-4">
                {o.pillars.map((p) => (
                  <div key={p.pillar}>
                    <div className="flex items-baseline justify-between gap-3">
                      <p className="text-[13.5px] font-medium text-ink">{p.label}</p>
                      <p className="text-[13px] tabular text-muted">{progressText(p)}</p>
                    </div>
                    <div className="mt-1.5 h-2 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${p.label} ${progressText(p)}`}>
                      <div className="h-full rounded-full bg-accent" style={{ width: `${barPercent(p)}%` }} />
                    </div>
                    <p className="mt-1 text-[11.5px] text-faint">
                      Default approver: {p.approverName ?? "not set"}
                      {head ? <> · <button type="button" className="text-accent hover:underline" onClick={() => setChanging(p)}>Change</button></> : null}
                    </p>
                  </div>
                ))}
              </Card>
            </Section>
            <Section title="Tasks and approvals">
              <TaskTable rows={o.tasks} />
            </Section>
          </div>
          {o.licencesDue.length ? (
            <Section title="Licences due">
              <MiniTable rows={o.licencesDue} cols={[
                { h: "Licence", sort: (l) => l.name, c: (l) => l.name },
                { h: "Authority", sort: (l) => l.authority, c: (l) => l.authority },
                { h: "Expires", sort: (l) => l.expiresOn, c: (l) => l.expiresOn ? date(l.expiresOn) : <Dash /> },
                { h: "State", c: (l) => <div className="grid justify-items-start gap-1"><Badge tone={LICENCE_STATE[l.state][1]}>{LICENCE_STATE[l.state][0]}</Badge><Sub>{daysText(l)}</Sub></div> },
                { h: "", c: (l) => l.openRequestId ? (
                  <Link className="text-accent hover:underline" href={`/corporate/requests?open=${l.openRequestId}`}>{l.openRequestNo}</Link>
                ) : manage ? <Button size="sm" variant="primary" onClick={() => setCreating(renewal(l))}>Request renewal</Button> : null },
              ]} />
            </Section>
          ) : null}
          <Card className="p-4">
            <ol className="grid grid-cols-1 gap-x-6 gap-y-3 sm:grid-cols-2 lg:grid-cols-3">
              {WORKFLOW.map(([name, what], i) => (
                <li key={name} className="flex items-start gap-3">
                  <span className="grid size-6 shrink-0 place-items-center rounded-full bg-surface-3 text-[12px] font-semibold text-muted">{i + 1}</span>
                  <div className="min-w-0">
                    <p className="text-[13.5px] font-medium text-ink">{name}</p>
                    <p className="text-[12px] text-faint">{what}</p>
                  </div>
                </li>
              ))}
            </ol>
          </Card>
        </div>
      )}
      <RequestDialog open={!!creating} onClose={() => setCreating(null)} preset={creating} />
      <UploadDialog open={uploading} onClose={() => setUploading(false)} />
      <ApproverDialog pillar={changing} onClose={() => setChanging(null)} />
    </>
  );
}

function renewal(l: LicenceView): Preset {
  return {
    pillar: "GOVERNMENT", trigger: "ALERT", title: `Renew ${l.name}`, licenceId: l.id,
    details: `${l.name} from ${l.authority} expires on ${l.expiresOn ? date(l.expiresOn) : "an unknown date"}.`, dueOn: renewalDue(l.expiresOn, today()),
  };
}

function TaskTable({ rows }: { rows: RequestView[] }) {
  return (
    <MiniTable rows={rows} empty="No open tasks." cols={[
      { h: "Task", sort: (r) => r.title, c: (r) => (
        <Link href={`/corporate/requests?open=${r.id}`} className="block text-left">
          <span className="block text-ink hover:underline">{r.title}</span><Sub>{r.requestNo}</Sub>
        </Link>) },
      { h: "Pillar", sort: (r) => r.pillar, c: (r) => PILLAR[r.pillar] },
      { h: "Approver", sort: (r) => r.approverName, c: (r) => r.approverName },
      { h: "Due", sort: (r) => r.dueOn, c: (r) => <span className={r.overdue ? "font-semibold text-bad" : undefined}>{date(r.dueOn)}</span> },
      { h: "Status", sort: (r) => r.status, c: (r) => <StatusBadge request={r} /> },
    ]} />
  );
}

function UploadDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const mine = useApi<RequestView[]>(open ? `${CAC}/requests` : null, { filter: "MINE" });
  const list = (mine.data ?? []).filter((r) => r.status === "IN_PROGRESS" || r.status === "EVIDENCE_NEEDED");
  const [id, setId] = React.useState("");
  React.useEffect(() => { if (open) setId(""); }, [open]);
  const chosen = list.find((r) => r.id === id);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Upload evidence" description="Choose one of your requests that is waiting for evidence or being worked on."
      footer={<Button variant="ghost" onClick={onClose}>Back</Button>}>
      <div className="grid gap-4">
        <Field label="Request" hint={mine.data && !list.length ? "None of your requests is in progress." : undefined}>
          <NativeSelect value={id} onChange={(e) => setId(e.target.value)}>
            <option value="">Choose a request</option>
            {list.map((r) => <option key={r.id} value={r.id}>{r.requestNo} · {r.title}</option>)}
          </NativeSelect>
        </Field>
        {chosen && chosen.evidence >= MOST_EVIDENCE ? <Muted>A request can have up to {MOST_EVIDENCE} evidence files.</Muted> : chosen ? (
          <>
            {chosen.status === "EVIDENCE_NEEDED" ? <Muted>Filing the evidence completes the request.</Muted> : null}
            <EvidenceUpload requestId={chosen.id} completes={chosen.status === "EVIDENCE_NEEDED"} onDone={onClose} />
          </>
        ) : null}
      </div>
    </Dialog>
  );
}

function ApproverDialog({ pillar, onClose }: { pillar: Pillar | null; onClose: () => void }) {
  const me = useMe();
  const options = useOptions(!!pillar);
  const [id, setId] = React.useState("");
  React.useEffect(() => { setId(pillar?.approverId ?? ""); }, [pillar]);
  const save = useAction(() => api(`${CAC}/pillars/${pillar!.pillar}`, { method: "PUT", body: { approverId: id || null } }),
    { success: "Approver saved", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!pillar} onOpenChange={(o) => !o && onClose()} title={`Default approver for ${pillar?.label ?? ""}`} description="New requests in this pillar go to this person to sign."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <Field label="Approver">
        <NativeSelect value={id} onChange={(e) => setId(e.target.value)}>
          <option value="">No default approver</option>
          {(options.data?.approvers ?? []).map((a) => <option key={a.id} value={a.id}>{a.name}{a.id === me.id ? " (you)" : ""}</option>)}
        </NativeSelect>
      </Field>
    </Dialog>
  );
}
