// Requests and approvals: the list, each request's trail and evidence, and signing, returning and filing.
"use client";

import { Badge, Button, date, dateTime, Dialog, NativeSelect, PageHeader, Segmented, Sheet } from "@pms/ui";
import { Download, Plus } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, Section } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { CAC, EVIDENCE_KIND, isOpen, MOST_EVIDENCE, type Pillar, type RequestDetail, type RequestView, STEP, type Summary, TRIGGER } from "@/lib/corporate";
import { fileSize } from "@/lib/files";
import { useCan, useMe } from "@/lib/me";
import { Dash, EvidenceUpload, invalidate, Muted, RequestDialog, StatusBadge, Sub } from "../parts";

const FILTERS = { OPEN: "Open", MINE: "Mine", APPROVALS: "To sign", OVERDUE: "Overdue", COMPLETED: "Completed", ALL: "All" } as const;
type Filter = keyof typeof FILTERS;

export default function Requests() {
  const can = useCan();
  const manage = can("COMPLIANCE_MANAGE");
  const approve = can("COMPLIANCE_APPROVE");
  const [tab, setTab] = useQueryState("filter", parseAsString.withDefault("OPEN"));
  const [pillar, setPillar] = useQueryState("pillar", parseAsString.withDefault(""));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const summary = useApi<Summary>(`${CAC}/summary`);
  const pillars = useApi<Pillar[]>(`${CAC}/pillars`);
  const keys = (Object.keys(FILTERS) as Filter[]).filter((k) => k !== "APPROVALS" || approve);
  const current = (keys.includes(tab as Filter) ? tab : "OPEN") as Filter;
  const list = useApi<RequestView[]>(`${CAC}/requests`, { filter: current, pillar: pillar || undefined }, { keepPrevious: true, refetchInterval: 60_000 });
  return (
    <>
      <PageHeader eyebrow="Corporate affairs" title="Requests and approvals" description="Every request, who signs it, who does it and what evidence is filed."
        actions={manage ? <Button variant="primary" onClick={() => setCreate("1")}>New request</Button> : null} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <div className="-mx-1 overflow-x-auto px-1 pb-0.5">
          <Segmented className="min-w-max" value={current} onChange={(v) => setTab(v === "OPEN" ? null : v)}
            options={keys.map((k) => ({ value: k, label: FILTERS[k], count: k === "APPROVALS" ? summary.data?.awaitingMe : undefined }))} />
        </div>
        <NativeSelect value={pillar} onChange={(e) => setPillar(e.target.value || null)} className="h-9 w-52" aria-label="Pillar">
          <option value="">Every pillar</option>
          {(pillars.data ?? []).map((p) => <option key={p.pillar} value={p.pillar}>{p.label}{p.active ? "" : " (retired)"}</option>)}
        </NativeSelect>
      </div>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No requests here."} pageSize={25} cols={[
        { h: "Task", sort: (r) => r.title, c: (r) => (
          <button type="button" className="text-left" onClick={() => setOpenId(r.id)}>
            <span className="block text-ink hover:underline">{r.title}</span><Sub>{r.requestNo}</Sub>
          </button>) },
        { h: "Pillar", sort: (r) => r.pillarLabel, c: (r) => r.pillarLabel },
        { h: "Owner", sort: (r) => r.ownerName, c: (r) => r.ownerName },
        { h: "Approver", sort: (r) => r.approverName, c: (r) => r.approverName ?? <Dash /> },
        { h: "Due", sort: (r) => r.doneOn ?? r.dueOn, c: (r) => r.doneOn ? <span>Done {date(r.doneOn)}</span>
          : <span className={r.overdue ? "font-semibold text-bad" : undefined}>{date(r.dueOn)}</span> },
        { h: "Status", sort: (r) => r.status, c: (r) => <StatusBadge request={r} /> },
        { h: "Evidence", right: true, sort: (r) => r.evidence, c: (r) => r.evidence || <Dash /> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <RequestDialog open={create === "1"} onClose={() => setCreate(null)} onSaved={(r) => setOpenId(r.id)} />
    </>
  );
}

type Dialogs = "sign" | "return" | "done" | "cancel" | null;

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const me = useMe();
  const can = useCan();
  const q = useApi<RequestDetail>(id ? `${CAC}/requests/${id}` : null);
  const [dialog, setDialog] = React.useState<Dialogs>(null);
  const [editing, setEditing] = React.useState(false);
  const [adding, setAdding] = React.useState(false);
  const d = q.data;
  const r = d?.request;
  const post = useAction(({ path, body }: { path: string; body?: object }) => api(`${CAC}/requests/${id}/${path}`, { body: body ?? {} }), { invalidate });
  const isAuthor = !!r && r.createdBy === me.id;
  const isOwner = !!r && r.ownerId === me.id;
  const head = can("COMPLIANCE_MANAGE") && can("COMPLIANCE_APPROVE");
  const canSign = !!r && r.status === "AWAITING_APPROVAL" && can("COMPLIANCE_APPROVE") && (r.approverId === me.id || can("COMPLIANCE_MANAGE")) && r.createdBy !== me.id;
  const canEdit = !!r && (r.status === "AWAITING_APPROVAL" || r.status === "RETURNED") && (isAuthor || isOwner);
  const canWork = !!r && (isOwner || can("COMPLIANCE_MANAGE"));
  const canCancel = !!r && isOpen(r.status) && (isAuthor || isOwner || head);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={r?.title ?? "Request"} subtitle={r ? `${r.requestNo} · ${r.pillarLabel}` : undefined}
      actions={r ? <StatusBadge request={r} /> : undefined}>
      {!d || !r ? <Muted>{q.isError ? "This request could not be loaded." : "Loading…"}</Muted> : (
        <div className="grid gap-6">
          <Facts items={[
            ...(r.trigger !== "REQUEST" ? [["Trigger", TRIGGER[r.trigger]] as [string, string]] : []), ["Pillar", r.pillarLabel],
            r.doneOn ? ["Done on", date(r.doneOn)] : ["Due", date(r.dueOn)],
            [r.doneOn ? "Done by" : "Owner", r.ownerName], ["Approver", r.approverName ?? (r.doneOn ? "Not needed: already done" : "—")], ["Logged by", r.createdName],
            ["Licence", r.licenceName],
            ...(r.status === "CANCELLED" ? [["Cancelled because", r.cancelReason] as [string, string | null]] : []),
          ]} />
          {r.details ? <p className="whitespace-pre-line text-[14px] text-ink">{r.details}</p> : null}
          {r.status === "RETURNED" && r.returnReason ? (
            <div className="rounded-xl border border-warn/40 bg-warn/10 p-4 text-[13.5px]">
              <p className="font-semibold text-ink">Returned by {r.approverName}</p>
              <p className="mt-1 whitespace-pre-line text-fg">{r.returnReason}</p>
            </div>
          ) : null}
          <Section title="Trail">
            {d.events.length ? (
              <ol className="grid gap-3 border-l border-border pl-4">
                {d.events.map((e, i) => (
                  <li key={i} className="text-[13px]">
                    <p className="font-medium text-ink">{STEP[e.step]}<span className="ml-2 font-normal text-muted">{e.actorName ?? "—"} · {dateTime(e.at)}</span></p>
                    {e.note ? <p className="mt-0.5 whitespace-pre-line text-muted">{e.note}</p> : null}
                  </li>
                ))}
              </ol>
            ) : <Muted>Nothing yet.</Muted>}
          </Section>
          <Section title="Evidence">
            {d.evidence.length ? (
              <ul className="grid gap-1.5">
                {d.evidence.map((e) => (
                  <li key={e.id} className="flex items-center justify-between gap-3 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
                    <span className="min-w-0 truncate text-ink">
                      <Badge tone="neutral" className="mr-2">{EVIDENCE_KIND[e.kind]}</Badge>{e.fileName}
                      <span className="ml-2 text-faint">{fileSize(e.sizeBytes)} · {e.uploadedName ?? "—"}, {dateTime(e.uploadedAt)}</span>
                    </span>
                    <Button size="sm" variant="ghost" onClick={() => download(`${CAC}/evidence/${e.id}`)} aria-label={`Download ${e.fileName}`}><Download />Open</Button>
                  </li>
                ))}
              </ul>
            ) : <Muted>No evidence filed yet.</Muted>}
            {canWork && d.evidence.length >= MOST_EVIDENCE && (r.status === "IN_PROGRESS" || r.status === "COMPLETED") ? (
              <Muted>A request can have up to {MOST_EVIDENCE} evidence files.</Muted>
            ) : canWork && r.status === "COMPLETED" ? (
              <div className="mt-2">
                <Button size="sm" variant="ghost" onClick={() => setAdding(true)}><Plus />Add another file</Button>
                <Dialog open={adding} onOpenChange={(o) => !o && setAdding(false)} title="Add another file" description="For evidence that arrives later, such as a certificate."
                  footer={<Button variant="ghost" onClick={() => setAdding(false)}>Back</Button>}>
                  <EvidenceUpload requestId={r.id} onDone={() => setAdding(false)} />
                </Dialog>
              </div>
            ) : canWork && (r.status === "IN_PROGRESS" || r.status === "EVIDENCE_NEEDED") ? (
              <div className="mt-2 grid gap-2">
                {r.status === "EVIDENCE_NEEDED" ? <Muted>Filing the evidence completes the request.</Muted> : null}
                <EvidenceUpload requestId={r.id} completes={r.status === "EVIDENCE_NEEDED"} />
              </div>
            ) : canWork && d.evidence.length < MOST_EVIDENCE && (r.status === "AWAITING_APPROVAL" || r.status === "RETURNED") ? (
              <div className="mt-2 grid gap-2">
                <Muted>Files added now support the request; the evidence of the work is filed after it is signed and done.</Muted>
                <EvidenceUpload requestId={r.id} />
              </div>
            ) : null}
          </Section>
          <div className="flex flex-wrap gap-2">
            {canSign ? <><Button variant="primary" onClick={() => setDialog("sign")}>Sign</Button><Button variant="ghost" onClick={() => setDialog("return")}>Return</Button></> : null}
            {canEdit ? <Button variant={r.status === "RETURNED" ? "ghost" : "primary"} onClick={() => setEditing(true)}>Edit</Button> : null}
            {r.status === "RETURNED" && (isAuthor || isOwner) ? (
              <Button variant="primary" loading={post.isPending} onClick={() => post.mutate({ path: "resubmit" })}>Send again</Button>
            ) : null}
            {r.status === "IN_PROGRESS" && canWork ? <Button variant="primary" onClick={() => setDialog("done")}>Action done</Button> : null}
            {canCancel ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("cancel")}>Cancel</Button> : null}
          </div>
          {r.status === "COMPLETED" ? <p className="text-[13px] text-muted">Completed {r.completedAt ? dateTime(r.completedAt) : ""}{r.completedName ? ` by ${r.completedName}` : ""}.</p> : null}
          {r.licenceId ? <Link className="text-[13px] text-accent hover:underline" href="/corporate/licences">Licences and permits</Link> : null}
        </div>
      )}
      <ConfirmDialog open={dialog === "sign"} onClose={() => setDialog(null)} title="Sign this request" description="Signing lets the owner start the work."
        action="Sign" note="optional" onConfirm={(note) => post.mutateAsync({ path: "approve", body: { note: note || undefined } })} />
      <ConfirmDialog open={dialog === "return"} onClose={() => setDialog(null)} title="Return this request" description="It goes back to the form with your reason."
        action="Return" danger note="required" noteLabel="Reason" noteMin={1} onConfirm={(reason) => post.mutateAsync({ path: "return", body: { reason } })} />
      <ConfirmDialog open={dialog === "done"} onClose={() => setDialog(null)} title="Action done" description="Say what was done. Evidence is filed next."
        action="Save" note="required" noteLabel="What was done" noteMin={1} noteMax={1000} onConfirm={(note) => post.mutateAsync({ path: "action-done", body: { note } })} />
      <ConfirmDialog open={dialog === "cancel"} onClose={() => setDialog(null)} title="Cancel this request" action="Cancel request" danger note="required" noteLabel="Reason"
        noteMin={1} onConfirm={(reason) => post.mutateAsync({ path: "cancel", body: { reason } })} />
      <RequestDialog open={editing} onClose={() => setEditing(false)} edit={r} />
    </Sheet>
  );
}
