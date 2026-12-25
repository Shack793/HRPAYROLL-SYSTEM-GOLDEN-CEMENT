// The HSE document register: each policy, procedure and plan with its review cycle, owner, version and next review; reviews are recorded and the files kept with it.
"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { Download, FileText, Plus } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, Section, Toolbar, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import {
  DOCUMENT_CATEGORY, DOCUMENT_STATUS, type DocumentCategory, type DocumentDetail, type DocumentView, frequencyText, HSE,
} from "@/lib/hse";
import { useCan } from "@/lib/me";
import { FilesBlock, invalidate } from "../parts";

const BASE = `${HSE}/documents`;

export default function Documents() {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("ALL"));
  const [category, setCategory] = useQueryState("category", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [edit, setEdit] = React.useState<DocumentView | "new" | null>(null);
  const list = useApi<DocumentView[]>(BASE, { status: status === "ALL" ? undefined : status, category: category || undefined }, { keepPrevious: true });
  const due = list.data?.filter((d) => d.status !== "CURRENT").length ?? 0;
  const cols = React.useMemo<ColumnDef<DocumentView, unknown>[]>(() => [
    { accessorKey: "name", header: "Document", cell: ({ row: { original: d } }) => <div><p className="font-medium text-ink">{d.name}</p><p className="text-[11.5px] text-faint">{DOCUMENT_CATEGORY[d.category]}{d.files ? ` · ${d.files} file${d.files > 1 ? "s" : ""}` : ""}</p></div> },
    { id: "frequency", accessorFn: (d) => d.reviewMonths, header: "Frequency", cell: ({ row: { original: d } }) => <span className="text-muted">{frequencyText(d.reviewMonths, d.alsoWhenNeeded)}</span> },
    { accessorKey: "responsible", header: "Responsible", cell: ({ row: { original: d } }) => <span className="text-muted">{d.responsible}</span> },
    { accessorKey: "lastReviewedOn", header: "Last review", cell: ({ row: { original: d } }) => <span className="text-fg">{d.lastReviewedOn ? date(d.lastReviewedOn) : "—"}</span> },
    { accessorKey: "version", header: "Version", meta: { align: "right" }, cell: ({ row: { original: d } }) => <span className="tabular">{d.version}</span> },
    { accessorKey: "nextReviewOn", header: "Next review", cell: ({ row: { original: d } }) => <span className={d.status === "OVERDUE" ? "font-medium text-bad" : "text-fg"}>{d.nextReviewOn ? date(d.nextReviewOn) : "—"}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: d } }) => <div className="flex flex-wrap gap-1.5"><Badge tone={DOCUMENT_STATUS[d.status][1]}>{DOCUMENT_STATUS[d.status][0]}</Badge>{d.active ? null : <Badge>Not in use</Badge>}</div> },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Document register"
        description="Policies, procedures and plans: who reviews each one, how often, its version and when the next review is due."
        actions={<>
          <Button onClick={() => download(`${BASE}/export`)}><Download />Excel</Button>
          {manage ? <Button variant="primary" onClick={() => setEdit("new")}><Plus />Add a document</Button> : null}
        </>} />
      <Toolbar>
        <Segmented value={status} onChange={(v) => setStatus(v === "ALL" ? null : v)} options={[
          { value: "ALL", label: "All" }, { value: "DUE", label: "To review" }, { value: "OVERDUE", label: "Overdue" },
        ]} />
        <NativeSelect value={category} onChange={(e) => setCategory(e.target.value || null)} className="h-9 w-48" aria-label="Category">
          <option value="">Every kind</option>{(Object.keys(DOCUMENT_CATEGORY) as DocumentCategory[]).map((k) => <option key={k} value={k}>{DOCUMENT_CATEGORY[k]}</option>)}
        </NativeSelect>
        {status === "ALL" && due ? <span className="text-[12.5px] text-warn">{due} to review: never reviewed, overdue or due within a month</span> : null}
      </Toolbar>
      <Card>
        <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(d) => d.id} onRowClick={(d) => setOpen(d.id)}
          empty={<EmptyState icon={<FileText />} title={status === "ALL" && !category ? "No documents in the register yet" : "No documents here"}
            description={manage && status === "ALL" && !category ? "Add each policy, procedure and plan with how often it is reviewed." : undefined} />} />
      </Card>
      <DocumentSheet id={open} manage={manage} onClose={() => setOpen(null)} onEdit={(d) => setEdit(d)} />
      <DocumentDialog value={edit} onClose={() => setEdit(null)} onSaved={(d) => setOpen(d.id)} />
    </>
  );
}

function DocumentSheet({ id, manage, onClose, onEdit }: { id: string | null; manage: boolean; onClose: () => void; onEdit: (d: DocumentView) => void }) {
  const one = useApi<DocumentDetail>(id ? `${BASE}/${id}` : null);
  const [review, setReview] = React.useState(false);
  const d = one.data?.document;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={d?.name ?? "Document"} subtitle={d ? DOCUMENT_CATEGORY[d.category] : undefined}
      actions={d ? <Badge tone={DOCUMENT_STATUS[d.status][1]}>{DOCUMENT_STATUS[d.status][0]}</Badge> : undefined}>
      {!d ? <p className="text-[13px] text-muted">{one.isError ? "This document could not be loaded." : "Loading…"}</p> : (
        <div className="grid gap-6">
          <Facts items={[
            ["Frequency", frequencyText(d.reviewMonths, d.alsoWhenNeeded)], ["Responsible", d.responsible], ["Version", String(d.version)],
            ["Last review", d.lastReviewedOn ? date(d.lastReviewedOn) : "Not yet"], ["Next review", d.nextReviewOn ? date(d.nextReviewOn) : "After the first review"],
            ["Last change", d.lastChange],
          ]} />
          {manage ? (
            <div className="flex flex-wrap gap-2">
              <Button variant="primary" onClick={() => setReview(true)}>Record a review</Button>
              <Button onClick={() => onEdit(d)}>Edit</Button>
            </div>
          ) : null}
          <Section title="Version history">
            <MiniTable rows={one.data?.reviews} empty="No review recorded yet." cols={[
              { h: "Reviewed", c: (r) => date(r.reviewedOn) },
              { h: "Version", right: true, c: (r) => r.version },
              { h: "Description of change", c: (r) => r.change },
              { h: "Approved by", c: (r) => r.approvedBy ?? "—" },
              { h: "Recorded", c: (r) => <span className="text-muted">{r.recordedName}, {dateTime(r.recordedAt)}</span> },
            ]} />
          </Section>
          <FilesBlock subjectType="DOCUMENT" subjectId={d.id} files={one.data?.files} manage={manage} />
        </div>
      )}
      <ReviewDialog document={review ? d ?? null : null} onClose={() => setReview(false)} />
    </Sheet>
  );
}

function ReviewDialog({ document: d, onClose }: { document: DocumentView | null; onClose: () => void }) {
  const [f, setF] = React.useState({ reviewedOn: today(), version: "", change: "", approvedBy: "" });
  React.useEffect(() => { if (d) setF({ reviewedOn: today(), version: String(Math.max(d.version, 1)), change: "", approvedBy: "" }); }, [d]);
  const versionOk = /^\d{1,3}$/.test(f.version) && !!d && Number(f.version) >= d.version;
  const dateOk = !!f.reviewedOn && f.reviewedOn <= today() && (!d?.lastReviewedOn || f.reviewedOn >= d.lastReviewedOn);
  const ok = versionOk && dateOk && f.change.trim().length >= 2;
  const save = useAction(() => api(`${BASE}/${d!.id}/reviews`, { body: { reviewedOn: f.reviewedOn, version: Number(f.version), change: f.change.trim(), approvedBy: f.approvedBy.trim() || null } }),
    { success: "Review recorded", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!d} onOpenChange={(o) => !o && onClose()} title={d ? `Review: ${d.name}` : "Review"}
      description="The next review date follows from the document's review cycle."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Reviewed on" error={f.reviewedOn && !dateOk ? "From the last review up to today." : undefined}>
          <Input type="date" value={f.reviewedOn} min={d?.lastReviewedOn ?? undefined} max={today()} onChange={(e) => setF({ ...f, reviewedOn: e.target.value })} />
        </Field>
        <Field label="Version" hint="Raise it when the document changed" error={f.version && !versionOk ? `${d?.version ?? 0} or higher.` : undefined}>
          <Input inputMode="numeric" className="text-right tabular" value={f.version} onChange={(e) => setF({ ...f, version: e.target.value.replace(/\D/g, "").slice(0, 3) })} />
        </Field>
        <Field label="Description of change" hint="Write Nil when nothing changed" className="sm:col-span-2">
          <Textarea rows={2} value={f.change} onChange={(e) => setF({ ...f, change: e.target.value })} maxLength={500} />
        </Field>
        <Field label="Approved by (optional)" className="sm:col-span-2"><Input value={f.approvedBy} onChange={(e) => setF({ ...f, approvedBy: e.target.value })} maxLength={120} placeholder="Group HSE Practitioner" /></Field>
      </div>
    </Dialog>
  );
}

function DocumentDialog({ value, onClose, onSaved }: { value: DocumentView | "new" | null; onClose: () => void; onSaved: (d: DocumentView) => void }) {
  const editing = value && value !== "new" ? value : null;
  const blank = { category: "POLICY" as DocumentCategory, name: "", reviewMonths: "12", alsoWhenNeeded: false, responsible: "HSE & Sr Management", active: true };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(editing ? { category: editing.category, name: editing.name, reviewMonths: String(editing.reviewMonths), alsoWhenNeeded: editing.alsoWhenNeeded,
      responsible: editing.responsible, active: editing.active } : blank);
  }, [value]);
  const months = Number(f.reviewMonths);
  const ok = f.name.trim().length >= 2 && f.responsible.trim().length >= 2 && months >= 1 && months <= 60;
  const save = useAction(() => api<DocumentView>(editing ? `${BASE}/${editing.id}` : BASE, {
    method: editing ? "PUT" : "POST",
    body: { category: f.category, name: f.name.trim(), reviewMonths: months, alsoWhenNeeded: f.alsoWhenNeeded, responsible: f.responsible.trim(), active: f.active },
  }), { success: editing ? "Document saved" : "Document added", invalidate, onSuccess: (d) => { onClose(); onSaved(d); } });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.name}` : "Add a document"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Kind">
          <NativeSelect value={f.category} onChange={(e) => setF({ ...f, category: e.target.value as DocumentCategory })}>
            {(Object.keys(DOCUMENT_CATEGORY) as DocumentCategory[]).map((k) => <option key={k} value={k}>{DOCUMENT_CATEGORY[k]}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Review every" hint="Months; 12 is annual" error={f.reviewMonths && !(months >= 1 && months <= 60) ? "1 to 60 months." : undefined}>
          <Input inputMode="numeric" className="text-right tabular" value={f.reviewMonths} onChange={(e) => setF({ ...f, reviewMonths: e.target.value.replace(/\D/g, "").slice(0, 2) })} />
        </Field>
        <Field label="Document name" className="sm:col-span-2"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} maxLength={200} placeholder="Fire Safety Policy" /></Field>
        <Field label="Responsible" className="sm:col-span-2"><Input value={f.responsible} onChange={(e) => setF({ ...f, responsible: e.target.value })} maxLength={120} /></Field>
        <label className="flex items-center gap-2 text-[13.5px] text-fg sm:col-span-2">
          <input type="checkbox" checked={f.alsoWhenNeeded} onChange={(e) => setF({ ...f, alsoWhenNeeded: e.target.checked })} />Also review whenever necessary (after an incident or a change)
        </label>
        {editing ? (
          <Field label="In use">
            <NativeSelect value={f.active ? "yes" : "no"} onChange={(e) => setF({ ...f, active: e.target.value === "yes" })}><option value="yes">Yes</option><option value="no">No</option></NativeSelect>
          </Field>
        ) : null}
      </div>
    </Dialog>
  );
}
