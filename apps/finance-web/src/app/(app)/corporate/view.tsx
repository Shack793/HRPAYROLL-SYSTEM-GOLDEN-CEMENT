// CA&C dashboard: progress by pillar, open tasks and approvals, licences due and the workflow.
"use client";

import { Badge, Button, Card, date, Dialog, Field, Input, NativeSelect, PageHeader, Sheet, Skeleton, Textarea } from "@pms/ui";
import { Plus } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog, Tile } from "@/components/operations/bits";
import { Facts, MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  barPercent, CAC, cycleLabel, daysText, isOpen, LICENCE_STATE, type LicenceView, MOST_EVIDENCE, type Overview, type Pillar, type PillarInput, plural, progressText,
  type RequestView, renewalDue,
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
  const [openPillar, setOpenPillar] = React.useState<string | null>(null);
  const [editing, setEditing] = React.useState<Pillar | "new" | null>(null);
  const all = useApi<Pillar[]>(head ? `${CAC}/pillars` : null);
  const retired = (all.data ?? []).filter((p) => !p.active);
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
          <Section title="Progress by pillar" actions={head ? <button type="button" className="text-[12.5px] text-accent hover:underline" onClick={() => setEditing("new")}>Add a pillar</button> : null}>
            <div className="grid items-start gap-4 xl:grid-cols-2">
              {o.pillars.map((p) => (
                <PillarCard key={p.pillar} pillar={p} items={o.items.filter((r) => r.pillar === p.pillar)} onOpen={() => setOpenPillar(p.pillar)}
                  onNew={manage ? () => setCreating({ pillar: p.pillar }) : undefined} />
              ))}
            </div>
            {o.weightsPct !== 100 ? <p className="text-[12px] text-faint">The weights add up to {o.weightsPct}%, so overall progress is scaled to 100%.</p> : null}
            {head && retired.length ? (
              <p className="text-[12px] text-faint">Retired: {retired.map((p, i) => (
                <span key={p.pillar}>{i ? ", " : ""}<button type="button" className="text-accent hover:underline" onClick={() => setOpenPillar(p.pillar)}>{p.label}</button></span>
              ))}</p>
            ) : null}
          </Section>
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
      <PillarSheet code={openPillar} pillars={[...o?.pillars ?? [], ...retired]} onClose={() => setOpenPillar(null)}
        onNew={(pillar) => { setOpenPillar(null); setCreating({ pillar }); }} onEdit={(p) => setEditing(p)} />
      <PillarDialog value={editing} onClose={() => setEditing(null)} />
    </>
  );
}

function renewal(l: LicenceView): Preset {
  return {
    pillar: "GOVERNMENT", trigger: "ALERT", title: `Renew ${l.name}`, licenceId: l.id,
    details: `${l.name} from ${l.authority} expires on ${l.expiresOn ? date(l.expiresOn) : "an unknown date"}.`, dueOn: renewalDue(l.expiresOn, today()),
  };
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

const SHOWN = 8;

function PillarCard({ pillar: p, items, onOpen, onNew }: { pillar: Pillar; items: RequestView[]; onOpen: () => void; onNew?: () => void }) {
  const open = items.filter((r) => isOpen(r.status)).length;
  const done = items.filter((r) => r.status === "COMPLETED").length;
  return (
    <Card className="grid gap-3 p-4">
      <div className="flex items-start justify-between gap-3">
        <button type="button" onClick={onOpen} className="min-w-0 text-left">
          <span className="block text-[14px] font-semibold text-ink hover:underline">{p.label}</span>
          <span className="block text-[12px] text-faint">{plural(open, "open request")} · {done} done this quarter · Approver: {p.approverName ?? "not set"}</span>
        </button>
        <span className="shrink-0 text-[13px] tabular text-muted">{progressText(p)}</span>
      </div>
      <span className="block h-2 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${p.label} ${progressText(p)}`}>
        <span className="block h-full rounded-full bg-accent" style={{ width: `${barPercent(p)}%` }} />
      </span>
      {items.length ? (
        <ul className="grid">
          {items.slice(0, SHOWN).map((r) => (
            <li key={r.id} className="flex items-center justify-between gap-3 border-t border-border py-2 first:border-t-0">
              <Link href={`/corporate/requests?open=${r.id}`} className="min-w-0">
                <span className="block truncate text-[13.5px] text-ink hover:underline">{r.title}</span>
                <Sub>{r.requestNo} · {r.ownerName} · {r.doneOn ? `Done ${date(r.doneOn)}` : `Due ${date(r.dueOn)}`}</Sub>
              </Link>
              <StatusBadge request={r} />
            </li>
          ))}
        </ul>
      ) : <p className="text-[13px] text-muted">Nothing logged in this pillar this quarter.</p>}
      <div className="flex flex-wrap items-center justify-between gap-2">
        {onNew ? <Button size="sm" variant="ghost" onClick={onNew}><Plus />New request</Button> : <span />}
        {items.length > SHOWN ? <button type="button" className="text-[12.5px] text-accent hover:underline" onClick={onOpen}>{items.length - SHOWN} more in this pillar</button> : null}
      </div>
    </Card>
  );
}

function PillarSheet({ code, pillars, onClose, onNew, onEdit }: {
  code: string | null; pillars: Pillar[]; onClose: () => void; onNew: (pillar: string) => void; onEdit: (p: Pillar) => void;
}) {
  const can = useCan();
  const manage = can("COMPLIANCE_MANAGE");
  const head = manage && can("COMPLIANCE_APPROVE");
  const found = pillars.find((x) => x.pillar === code) ?? null;
  const [p, setShown] = React.useState<Pillar | null>(found);
  React.useEffect(() => { if (found) setShown(found); }, [found]);
  const items = useApi<RequestView[]>(found ? `${CAC}/requests` : null, { filter: "ALL", pillar: found?.pillar });
  const [confirm, setConfirm] = React.useState<"retire" | "restore" | null>(null);
  const change = useAction((what: "retire" | "restore") => api(`${CAC}/pillars/${p!.pillar}/${what}`, { method: "POST" }),
    { success: confirm === "restore" ? "Pillar back in use" : "Pillar retired", invalidate });
  return (
    <>
      <Sheet open={!!found} onOpenChange={(o) => !o && onClose()} title={p?.label ?? "Pillar"} subtitle={p ? (p.active ? `${progressText(p)} this quarter` : "Retired") : undefined}
        actions={p && head ? <Button size="sm" variant="ghost" onClick={() => onEdit(p)}>Edit pillar</Button> : undefined}>
        {p ? (
          <div className="grid gap-6">
            {p.description ? <p className="whitespace-pre-line text-[13.5px] text-muted">{p.description}</p> : null}
            <Facts cols={2} items={[
              ["Weight", `${p.weightPct}%`], ["Default approver", p.approverName ?? "Not set"], ["Open requests", p.open], ["Completed this quarter", p.completed],
            ]} />
            <Section title="Requests" actions={manage && p.active ? <Button size="sm" variant="primary" onClick={() => onNew(p.pillar)}>New request</Button> : null}>
              <MiniTable rows={items.data} empty={items.isLoading ? "Loading…" : "No requests in this pillar yet."} cols={[
                { h: "Request", sort: (r) => r.createdAt, c: (r) => (
                  <Link href={`/corporate/requests?open=${r.id}`} className="block text-left">
                    <span className="block text-ink hover:underline">{r.title}</span><Sub>{r.requestNo}</Sub>
                  </Link>) },
                { h: "Owner", sort: (r) => r.ownerName, c: (r) => r.ownerName },
                { h: "Due", sort: (r) => r.dueOn, c: (r) => <span className={r.overdue ? "font-semibold text-bad" : undefined}>{date(r.dueOn)}</span> },
                { h: "Status", sort: (r) => r.status, c: (r) => <StatusBadge request={r} /> },
              ]} />
            </Section>
            {head ? (
              <p className="text-[12px] text-faint">
                {p.active
                  ? <>A pillar with no open requests can be retired: it leaves the dashboard and new requests, and keeps its history. <button type="button" className="text-bad hover:underline" onClick={() => setConfirm("retire")}>Retire this pillar</button></>
                  : <button type="button" className="text-accent hover:underline" onClick={() => setConfirm("restore")}>Put this pillar back in use</button>}
              </p>
            ) : null}
          </div>
        ) : null}
      </Sheet>
      <ConfirmDialog open={!!confirm && !!found} onClose={() => setConfirm(null)} title={confirm === "restore" ? `Put ${p?.label} back in use` : `Retire ${p?.label}`}
        description={confirm === "restore" ? "It shows on the dashboard again and new requests can go into it." : "It leaves the dashboard and new requests. Its requests stay on record."}
        action={confirm === "restore" ? "Put back" : "Retire"} danger={confirm === "retire"}
        onConfirm={() => change.mutateAsync(confirm!).then(() => { setConfirm(null); if (confirm === "retire") onClose(); })} />
    </>
  );
}

const PILLAR_BLANK = { label: "", description: "", weight: "", approverId: "" };

function PillarDialog({ value, onClose }: { value: Pillar | "new" | null; onClose: () => void }) {
  const me = useMe();
  const options = useOptions(!!value);
  const editing = value && value !== "new" ? value : null;
  const [f, setF] = React.useState(PILLAR_BLANK);
  React.useEffect(() => {
    if (!value) return;
    setF(editing ? { label: editing.label, description: editing.description ?? "", weight: String(editing.weightPct), approverId: editing.approverId ?? "" } : PILLAR_BLANK);
  }, [value, editing]);
  const weight = Number(f.weight);
  const weightOk = /^\d{1,3}$/.test(f.weight) && weight >= 1 && weight <= 100;
  const ok = f.label.trim().length >= 2 && weightOk;
  const save = useAction(() => {
    const body: PillarInput = { label: f.label.trim(), description: f.description.trim() || undefined, weightPct: weight, approverId: f.approverId || undefined };
    return editing ? api<Pillar>(`${CAC}/pillars/${editing.pillar}`, { method: "PUT", body }) : api<Pillar>(`${CAC}/pillars`, { body });
  }, { success: editing ? "Pillar saved" : "Pillar added", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.label}` : "Add a pillar"}
      description="Each completed request adds 5% to its pillar, up to the pillar's weight."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save" : "Add pillar"}</Button></>}>
      <div className="grid gap-4">
        <Field label="Name"><Input value={f.label} maxLength={80} onChange={(e) => setF({ ...f, label: e.target.value })} /></Field>
        <Field label="Description (optional)" hint="What belongs in this pillar."><Textarea rows={3} value={f.description} maxLength={500} onChange={(e) => setF({ ...f, description: e.target.value })} /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Weight (%)" error={f.weight && !weightOk ? "A whole number from 1 to 100." : undefined}>
            <Input inputMode="numeric" value={f.weight} className="text-right tabular" onChange={(e) => setF({ ...f, weight: e.target.value.replace(/\D/g, "").slice(0, 3) })} />
          </Field>
          <Field label="Default approver">
            <NativeSelect value={f.approverId} onChange={(e) => setF({ ...f, approverId: e.target.value })}>
              <option value="">No default approver</option>
              {(options.data?.approvers ?? []).map((a) => <option key={a.id} value={a.id}>{a.name}{a.id === me.id ? " (you)" : ""}</option>)}
            </NativeSelect>
          </Field>
        </div>
      </div>
    </Dialog>
  );
}
