// Licences and permits by department: what each department holds, when it expires, its evidence and legal backing, past terms and why each one matters.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { Download, FileText, Info } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, Section, today, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import {
  CAC, CAC_DEPARTMENT, CAC_DEPARTMENTS, daysText, LICENCE_STATE, type LicenceDetail, type LicenceFile, type LicenceHistoryRow, type LicenceInput, type LicenceType,
  type LicenceView, MOST_LICENCE_FILES, plural, renewalDue, type RenewInput,
} from "@/lib/corporate";
import { IMAGE_OR_PDF, MB, type FileRules } from "@/lib/files";
import { useCan } from "@/lib/me";
import { addYears } from "@/lib/operations";
import { Dash, invalidate, Muted, type Preset, RequestDialog, Sub } from "../parts";

type Tab = "IN_FORCE" | "EXPIRED" | "HISTORY";
const TABS: Tab[] = ["IN_FORCE", "EXPIRED", "HISTORY"];
const LICENCE_FILE_RULES: FileRules = { max: MOST_LICENCE_FILES, maxBytes: 5 * MB, totalBytes: 50 * MB, accept: IMAGE_OR_PDF.filter((t) => t !== "image/heic") };
const department = (code: string | null | undefined) => (code ? CAC_DEPARTMENT[code] ?? code : "No department yet");

export default function Licences() {
  const can = useCan();
  const manage = can("COMPLIANCE_MANAGE");
  const [dept, setDept] = useQueryState("department", parseAsString.withDefault(""));
  const [tabParam, setTab] = useQueryState("view", parseAsString.withDefault("IN_FORCE"));
  const tab = (TABS.includes(tabParam as Tab) ? tabParam : "IN_FORCE") as Tab;
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const list = useApi<LicenceView[]>(tab === "HISTORY" ? null : `${CAC}/licences`, { department: dept || undefined, view: tab }, { keepPrevious: true });
  const history = useApi<LicenceHistoryRow[]>(tab === "HISTORY" ? `${CAC}/licence-history` : null, { department: dept || undefined }, { keepPrevious: true });
  const [editing, setEditing] = React.useState<{ licence: LicenceView | null } | null>(null);
  const [renewing, setRenewing] = React.useState<LicenceView | null>(null);
  const [about, setAbout] = React.useState<LicenceView | null>(null);
  const [retiring, setRetiring] = React.useState<LicenceView | null>(null);
  const [request, setRequest] = React.useState<Preset | null>(null);
  const active = useAction(({ id, value }: { id: string; value: boolean }) => api(`${CAC}/licences/${id}/active`, { body: { active: value } }),
    { success: (_, i) => (i.value ? "Licence back in use" : "Licence retired"), invalidate });
  return (
    <>
      <PageHeader eyebrow="Corporate affairs" title="Licences and permits" description="What each department holds, when it expires, the evidence and the law behind it."
        actions={manage ? <Button variant="primary" onClick={() => setEditing({ licence: null })}>Add a licence</Button> : null} />
      <Toolbar>
        <NativeSelect value={dept} onChange={(e) => setDept(e.target.value || null)} className="h-9 w-72" aria-label="Department">
          <option value="">All departments</option>
          {CAC_DEPARTMENTS.map((d) => <option key={d} value={d}>{CAC_DEPARTMENT[d]}</option>)}
        </NativeSelect>
        <Segmented value={tab} onChange={(v) => setTab(v === "IN_FORCE" ? null : v)}
          options={[{ value: "IN_FORCE", label: "In force" }, { value: "EXPIRED", label: "Expired" }, { value: "HISTORY", label: "History" }]} />
      </Toolbar>
      {tab === "HISTORY" ? (
        <MiniTable rows={history.data} empty={history.isLoading ? "Loading…" : "No past licences yet. Renewed and retired licences show here."} pageSize={25} cols={[
          { h: "Licence", sort: (h) => h.name, c: (h) => (
            <span className="block">
              <button type="button" className="text-left text-accent hover:underline" onClick={() => setOpenId(h.licenceId)}>{h.name}</button>
              <Sub>{department(h.department)}</Sub>
            </span>) },
          { h: "Reference", sort: (h) => h.referenceNo, c: (h) => h.referenceNo ? <span className="font-mono">{h.referenceNo}</span> : <Dash /> },
          { h: "Term", sort: (h) => h.expiresOn, c: (h) => <span className="whitespace-nowrap">{h.issuedOn ? date(h.issuedOn) : "—"} to {h.expiresOn ? date(h.expiresOn) : "—"}</span> },
          { h: "What happened", sort: (h) => h.at, c: (h) => (
            <span className="block">
              {h.kind === "RENEWED" ? `Renewed ${date(h.at)}` : `No longer in use since ${date(h.at)}`}
              <Sub>{h.byName ?? ""}{h.note ? ` · ${h.note}` : ""}</Sub>
            </span>) },
          { h: "Authority", sort: (h) => h.authority, c: (h) => h.authority },
        ]} />
      ) : (
        <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : tab === "EXPIRED" ? "No expired licences here." : "No licences here."} pageSize={25} cols={[
          { h: "Licence", sort: (l) => l.name, c: (l) => (
            <span className="block">
              <button type="button" className="text-left text-accent hover:underline" onClick={() => setOpenId(l.id)}>{l.name}</button>
              <Sub>{l.referenceNo ? `${l.referenceNo} · ` : ""}{l.files ? plural(l.files, "evidence file") : "No evidence yet"}</Sub>
              <button type="button" className="mt-0.5 inline-flex items-center gap-1 text-[12px] text-accent hover:underline" onClick={() => setAbout(l)}><Info className="size-3.5" />About</button>
            </span>) },
          { h: "Department", sort: (l) => l.department, c: (l) => <span className="block">{department(l.department)}{l.supporting ? <Sub>With {l.supporting}</Sub> : null}</span> },
          { h: "Authority", sort: (l) => l.authority, c: (l) => l.authority },
          { h: "Expires", sort: (l) => l.expiresOn, c: (l) => (
            <div className="grid justify-items-start gap-1">
              <span>{l.expiresOn ? date(l.expiresOn) : "No date set"}</span>
              <Badge tone={LICENCE_STATE[l.state][1]}>{LICENCE_STATE[l.state][0]}</Badge>
              <Sub>{daysText(l)}</Sub>
            </div>) },
          { h: "Request", c: (l) => l.openRequestId ? (
            <Link className="font-mono text-accent hover:underline" href={`/corporate/requests?open=${l.openRequestId}`}>{l.openRequestNo}</Link>
          ) : <Dash /> },
          ...(manage ? [{ h: "", c: (l: LicenceView) => (
            <div className="flex flex-wrap gap-1.5">
              <Button size="sm" variant={l.state === "EXPIRED" || l.state === "DUE" ? "primary" : "ghost"} onClick={() => setRenewing(l)}>Renew</Button>
              {!l.openRequestId ? <Button size="sm" variant="ghost" onClick={() => setRequest(renewal(l))}>Request renewal</Button> : null}
              <Button size="sm" variant="ghost" onClick={() => setEditing({ licence: l })}>Edit</Button>
            </div>) }] : []),
        ]} />
      )}
      <LicenceSheet id={openId} manage={manage} onClose={() => setOpenId(null)} onEdit={(l) => setEditing({ licence: l })} onRenew={setRenewing} onAbout={setAbout}
        onRequest={(l) => setRequest(renewal(l))} onRetire={setRetiring} onRestore={(l) => active.mutate({ id: l.id, value: true })} />
      <LicenceDialog target={editing} onClose={() => setEditing(null)} />
      <RenewDialog licence={renewing} onClose={() => setRenewing(null)} />
      <AboutDialog licence={about} onClose={() => setAbout(null)} />
      <ConfirmDialog open={!!retiring} onClose={() => setRetiring(null)} title="Retire this licence"
        description={retiring ? `${retiring.name} moves to History and stops raising renewal alerts. It can be put back in use later.` : undefined}
        action="Retire" danger onConfirm={() => active.mutateAsync({ id: retiring!.id, value: false }).then(() => setOpenId(null))} />
      <RequestDialog open={!!request} onClose={() => setRequest(null)} preset={request} />
    </>
  );
}

function renewal(l: LicenceView): Preset {
  return {
    pillar: "GOVERNMENT", trigger: "ALERT", title: `Renew ${l.name}`, licenceId: l.id,
    details: `${l.name} from ${l.authority} expires on ${l.expiresOn ? date(l.expiresOn) : "an unknown date"}.`, dueOn: renewalDue(l.expiresOn, today()),
  };
}

function Files({ files, empty }: { files: LicenceFile[]; empty: string }) {
  if (!files.length) return <Muted>{empty}</Muted>;
  const photos = files.filter((f) => f.contentType.startsWith("image/"));
  const pdfs = files.filter((f) => !f.contentType.startsWith("image/"));
  return (
    <div className="grid gap-3">
      {photos.length ? (
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          {photos.map((f) => (
            <a key={f.id} href={`/api/bff${CAC}/licence-files/${f.id}`} target="_blank" rel="noopener" className="group grid gap-1">
              <img src={`/api/bff${CAC}/licence-files/${f.id}`} alt={f.fileName} className="aspect-[4/3] w-full rounded-lg border border-border object-cover" />
              <span className="truncate text-[11.5px] text-faint group-hover:text-ink">{f.fileName}</span>
            </a>
          ))}
        </div>
      ) : null}
      {pdfs.length ? (
        <ul className="grid gap-2">
          {pdfs.map((f) => (
            <li key={f.id} className="flex items-center justify-between gap-3 rounded-lg border border-border px-3 py-2">
              <span className="flex min-w-0 items-center gap-2 text-[13.5px] text-ink"><FileText className="size-4 shrink-0 text-muted" /><span className="truncate">{f.fileName}</span></span>
              <Button size="sm" variant="ghost" onClick={() => download(`${CAC}/licence-files/${f.id}`)} aria-label={`Open ${f.fileName}`}><Download />Open</Button>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

function Upload({ licenceId, kind, room, label }: { licenceId: string; kind: "EVIDENCE" | "LEGAL"; room: number; label: string }) {
  const [picked, setPicked] = React.useState<File[]>([]);
  React.useEffect(() => { setPicked([]); }, [licenceId]);
  const send = useAction(async (list: File[]) => {
    for (const file of list) {
      const body = new FormData();
      body.append("file", file);
      body.append("kind", kind);
      await api(`${CAC}/licences/${licenceId}/files`, { body });
    }
  }, { success: (_, list) => (kind === "EVIDENCE" ? (list.length === 1 ? "Evidence uploaded" : `${list.length} evidence files uploaded`)
    : list.length === 1 ? "Legal document added" : `${list.length} legal documents added`), invalidate, onSuccess: () => setPicked([]) });
  if (room <= 0) return <Muted>{kind === "EVIDENCE" ? `Up to ${MOST_LICENCE_FILES} evidence files for each term.` : `Up to ${MOST_LICENCE_FILES} legal documents.`}</Muted>;
  return (
    <div className="grid gap-2">
      <FileDrop label={label} files={picked} onChange={setPicked} rules={{ ...LICENCE_FILE_RULES, max: room }} compact busy={send.isPending} />
      {picked.length ? <div><Button variant="primary" size="sm" loading={send.isPending} onClick={() => send.mutate(picked)}>Upload</Button></div> : null}
    </div>
  );
}

function LicenceSheet({ id, manage, onClose, onEdit, onRenew, onAbout, onRequest, onRetire, onRestore }: {
  id: string | null; manage: boolean; onClose: () => void; onEdit: (l: LicenceView) => void; onRenew: (l: LicenceView) => void; onAbout: (l: LicenceView) => void;
  onRequest: (l: LicenceView) => void; onRetire: (l: LicenceView) => void; onRestore: (l: LicenceView) => void;
}) {
  const q = useApi<LicenceDetail>(id ? `${CAC}/licences/${id}` : null);
  const l = q.data?.licence;
  const evidence = (q.data?.files ?? []).filter((f) => f.kind === "EVIDENCE");
  const legal = (q.data?.files ?? []).filter((f) => f.kind === "LEGAL");
  const terms = q.data?.terms ?? [];
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={l?.name ?? "Licence"}
      subtitle={l ? <span className="inline-flex flex-wrap items-center gap-2">{department(l.department)}{l.active ? <Badge tone={LICENCE_STATE[l.state][1]}>{LICENCE_STATE[l.state][0]}</Badge> : <Badge tone="neutral">Retired</Badge>}</span> : undefined}
      actions={l ? (
        <>
          <Button size="sm" variant="ghost" onClick={() => onAbout(l)}><Info />About</Button>
          {manage && l.active ? <Button size="sm" variant="ghost" onClick={() => onEdit(l)}>Edit</Button> : null}
          {manage && l.active ? <Button size="sm" variant="primary" onClick={() => onRenew(l)}>Renew</Button> : null}
        </>
      ) : undefined}>
      {!l ? <Muted>{q.isError ? "This licence could not be loaded." : "Loading…"}</Muted> : (
        <div className="grid gap-6">
          <Facts cols={2} items={[
            ["Issued by", l.authority], ["Reference", l.referenceNo ?? "—"], ["Issued", l.issuedOn ? date(l.issuedOn) : "—"],
            ["Expires", l.expiresOn ? `${date(l.expiresOn)}${l.active ? ` · ${daysText(l)}` : ""}` : "No date set"], ["Renewal starts", `${plural(l.renewDaysBefore, "day")} before`],
            ["Owner", l.ownerName ?? "—"], ["Departments involved", l.supporting ?? department(l.department)],
            ["Last changed", l.updatedName ? `${l.updatedName}, ${dateTime(l.updatedAt)}` : "—"],
          ]} />
          {l.note ? <p className="whitespace-pre-line text-[13.5px] text-muted">{l.note}</p> : null}
          <Section title="Evidence">
            <p className="text-[12.5px] text-muted">The licence, permit or policy itself, as issued for the current term.</p>
            <Files files={evidence} empty="No evidence uploaded for this term yet." />
            {manage && l.active ? <Upload licenceId={l.id} kind="EVIDENCE" room={MOST_LICENCE_FILES - evidence.length} label="Upload evidence: photos or PDFs" /> : null}
          </Section>
          <Section title="Legal backing">
            <p className="text-[12.5px] text-muted">{l.law ? `Law or regulation: ${l.law}.` : "The law, regulation or guideline it rests on."}</p>
            <Files files={legal} empty="No legal document added." />
            {manage ? <Upload licenceId={l.id} kind="LEGAL" room={MOST_LICENCE_FILES - legal.length} label="Add a legal document: PDF or photo" /> : null}
          </Section>
          <Section title="Renewal history">
            {terms.length ? (
              <ol className="grid gap-4">
                {terms.map((t) => (
                  <li key={t.id} className="grid gap-2 rounded-xl border border-border p-3">
                    <p className="text-[13.5px] text-ink">
                      {t.issuedOn ? date(t.issuedOn) : "—"} to {t.expiresOn ? date(t.expiresOn) : "—"}{t.referenceNo ? <span className="font-mono text-muted"> · {t.referenceNo}</span> : null}
                    </p>
                    <p className="text-[12.5px] text-faint">Renewed {dateTime(t.renewedAt)} by {t.renewedName}{t.note ? ` · ${t.note}` : ""}</p>
                    <Files files={t.files} empty="No evidence was kept for this term." />
                  </li>
                ))}
              </ol>
            ) : <Muted>Not renewed in the system yet. When it is, this term and its evidence stay here.</Muted>}
          </Section>
          {manage ? (
            <div className="flex flex-wrap gap-2">
              {l.active && !l.openRequestId ? <Button variant="ghost" onClick={() => onRequest(l)}>Request renewal</Button> : null}
              {l.openRequestId ? <Link className="self-center text-[13px] text-accent hover:underline" href={`/corporate/requests?open=${l.openRequestId}`}>Renewal request {l.openRequestNo}</Link> : null}
              {l.active ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => onRetire(l)}>Retire</Button>
                : <Button variant="primary" onClick={() => onRestore(l)}>Put back in use</Button>}
            </div>
          ) : null}
        </div>
      )}
    </Sheet>
  );
}

function AboutDialog({ licence: l, onClose }: { licence: LicenceView | null; onClose: () => void }) {
  return (
    <Dialog open={!!l} onOpenChange={(o) => !o && onClose()} title={l ? `About ${l.name}` : "About"} description={l ? department(l.department) : undefined}
      footer={<Button variant="ghost" onClick={onClose}>Back</Button>}>
      {l ? (
        <div className="grid gap-4">
          <section className="grid gap-1.5">
            <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Why it matters</h3>
            {l.about ? <p className="whitespace-pre-line text-[14px] text-ink">{l.about}</p>
              : <Muted>No explanation yet. Corporate affairs can add one when editing the licence.</Muted>}
          </section>
          <Facts cols={2} items={[
            ["Issued by", l.authority], ["Law or regulation", l.law ?? "Not recorded"], ["Departments involved", l.supporting ?? department(l.department)],
            ["Renewal starts", `${plural(l.renewDaysBefore, "day")} before expiry`],
          ]} />
        </div>
      ) : null}
    </Dialog>
  );
}

function RenewDialog({ licence: l, onClose }: { licence: LicenceView | null; onClose: () => void }) {
  const [f, setF] = React.useState({ referenceNo: "", issuedOn: "", expiresOn: "", note: "" });
  const [picked, setPicked] = React.useState<File[]>([]);
  React.useEffect(() => { if (l) { setF({ referenceNo: "", issuedOn: today(), expiresOn: "", note: "" }); setPicked([]); } }, [l]);
  const now = today();
  const issuedOk = !f.issuedOn || (f.issuedOn >= addYears(now, -2) && f.issuedOn <= now);
  const expiresOk = !!f.expiresOn && f.expiresOn >= now && f.expiresOn <= addYears(now, 30) && (!f.issuedOn || f.expiresOn >= f.issuedOn);
  const save = useAction(async () => {
    const body: RenewInput = { referenceNo: f.referenceNo.trim() || undefined, issuedOn: f.issuedOn || undefined, expiresOn: f.expiresOn, note: f.note.trim() || undefined };
    const renewed = await api<LicenceView>(`${CAC}/licences/${l!.id}/renew`, { body });
    for (const file of picked) {
      const form = new FormData();
      form.append("file", file);
      form.append("kind", "EVIDENCE");
      await api(`${CAC}/licences/${l!.id}/files`, { body: form });
    }
    return renewed;
  }, { success: picked.length ? `Renewed with ${plural(picked.length, "evidence file")}` : "Licence renewed", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!l} onOpenChange={(o) => !o && onClose()} title={l ? `Renew ${l.name}` : "Renew"}
      description="The current reference, dates and evidence move to the renewal history; the new ones take over."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!issuedOk || !expiresOk} loading={save.isPending} onClick={() => save.mutate(undefined)}>Renew</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="New reference number (optional)"><Input value={f.referenceNo} maxLength={80} onChange={(e) => setF({ ...f, referenceNo: e.target.value })} /></Field>
        <Field label="Issued on (optional)" error={issuedOk ? undefined : "In the last two years."}>
          <Input type="date" value={f.issuedOn} min={addYears(now, -2)} max={now} onChange={(e) => setF({ ...f, issuedOn: e.target.value })} />
        </Field>
        <Field label="New expiry date" error={f.expiresOn && !expiresOk ? "Today or later, after the issue date." : undefined}>
          <Input type="date" value={f.expiresOn} min={f.issuedOn > now ? f.issuedOn : now} max={addYears(now, 30)} onChange={(e) => setF({ ...f, expiresOn: e.target.value })} />
        </Field>
        <Field label="Note (optional)"><Input value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
        <div className="sm:col-span-2">
          <FileDrop label="Evidence of the new licence (optional): photos or PDFs" files={picked} onChange={setPicked} rules={LICENCE_FILE_RULES} compact busy={save.isPending} />
        </div>
      </div>
    </Dialog>
  );
}

const OTHER = "OTHER";
const EMPTY = { department: "", typeId: "", name: "", authority: "", law: "", about: "", referenceNo: "", issuedOn: "", expiresOn: "", renewDaysBefore: "60", ownerName: "", note: "" };

function LicenceDialog({ target, onClose }: { target: { licence: LicenceView | null } | null; onClose: () => void }) {
  const l = target?.licence ?? null;
  const all = useApi<LicenceView[]>(target ? `${CAC}/licences` : null, { view: "ALL" });
  const types = useApi<LicenceType[]>(target ? `${CAC}/licence-types` : null);
  const [f, setF] = React.useState(EMPTY);
  const [picked, setPicked] = React.useState<File[]>([]);
  React.useEffect(() => {
    if (!target) return;
    setPicked([]);
    setF(l ? {
      department: l.department ?? "", typeId: l.typeId ?? (l.department ? OTHER : ""), name: l.name, authority: l.authority, law: l.law ?? "", about: l.about ?? "",
      referenceNo: l.referenceNo ?? "", issuedOn: l.issuedOn ?? "", expiresOn: l.expiresOn ?? "", renewDaysBefore: String(l.renewDaysBefore), ownerName: l.ownerName ?? "",
      note: l.note ?? "",
    } : EMPTY);
  }, [target, l]);
  const mine = (types.data ?? []).filter((t) => t.department === f.department);
  const type = mine.find((t) => t.id === f.typeId) ?? null;
  const insurance = f.department === "INSURANCE";
  const set = (k: keyof typeof EMPTY) => (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const choose = (typeId: string) => {
    const t = mine.find((x) => x.id === typeId);
    setF(t ? { ...f, typeId, name: t.name, authority: t.department === "INSURANCE" ? "" : t.authority, law: t.law ?? "", about: t.purpose ?? "" } : { ...f, typeId });
  };
  const save = useAction(() => {
    const body: LicenceInput = {
      department: f.department, typeId: f.typeId && f.typeId !== OTHER ? f.typeId : undefined, name: f.name.trim(), authority: f.authority.trim(),
      law: f.law.trim() || undefined, about: f.about.trim() || undefined, referenceNo: f.referenceNo.trim() || undefined, issuedOn: f.issuedOn || undefined,
      expiresOn: f.expiresOn || undefined, renewDaysBefore: f.renewDaysBefore ? Number(f.renewDaysBefore) : undefined, ownerName: f.ownerName.trim() || undefined,
      note: f.note.trim() || undefined,
    };
    if (l) return api(`${CAC}/licences/${l.id}`, { method: "PATCH", body });
    return api<LicenceView>(`${CAC}/licences`, { body }).then(async (created) => {
      for (const file of picked) {
        const form = new FormData();
        form.append("file", file);
        form.append("kind", "EVIDENCE");
        await api(`${CAC}/licences/${created.id}/files`, { body: form });
      }
      return created;
    });
  }, { success: l ? "Licence saved" : picked.length ? `Licence added with ${plural(picked.length, "evidence file")}` : "Licence added", invalidate, onSuccess: onClose });
  const now = today();
  const duplicate = (all.data ?? []).some((x) => x.id !== l?.id && x.name.toLowerCase() === f.name.trim().toLowerCase());
  const issuedOk = !f.issuedOn || (f.issuedOn >= addYears(now, -30) && f.issuedOn <= now);
  const expiresFrom = f.issuedOn || addYears(now, -30);
  const expiresOk = !f.expiresOn || (f.expiresOn >= expiresFrom && f.expiresOn <= addYears(now, 30));
  const renewOk = f.renewDaysBefore === "" || Number(f.renewDaysBefore) <= 365;
  const ok = !!f.department && !!f.typeId && f.name.trim().length >= 2 && !duplicate && f.authority.trim().length >= 2 && issuedOk && expiresOk && renewOk;
  return (
    <Dialog open={!!target} onOpenChange={(o) => !o && onClose()} title={l ? "Edit licence" : "Add a licence"} className="max-w-2xl"
      description="Choose the department, then the licence, permit or policy from its list."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Department">
          <NativeSelect value={f.department} onChange={(e) => setF({ ...f, department: e.target.value, typeId: "" })}>
            <option value="">Choose a department</option>
            {CAC_DEPARTMENTS.map((d) => <option key={d} value={d}>{CAC_DEPARTMENT[d]}</option>)}
          </NativeSelect>
        </Field>
        <Field label={insurance ? "Policy" : "Licence, permit or registration"}>
          <NativeSelect value={f.typeId} disabled={!f.department} onChange={(e) => choose(e.target.value)}>
            <option value="">{f.department ? (types.isLoading ? "Loading…" : "Choose from the list") : "Choose the department first"}</option>
            {mine.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
            {f.department ? <option value={OTHER}>Other (type the name)</option> : null}
          </NativeSelect>
        </Field>
        {type?.purpose ? <p className="text-[12.5px] text-muted sm:col-span-2"><span className="font-medium text-fg">About: </span>{type.purpose}</p> : null}
        <Field label="Name" error={duplicate ? "Already in the register. Add the site or year to tell them apart." : undefined}>
          <Input value={f.name} onChange={set("name")} maxLength={160} />
        </Field>
        <Field label={insurance ? "Insurer" : "Issued by (authority)"}><Input value={f.authority} onChange={set("authority")} maxLength={160} /></Field>
        <Field label="Law or regulation (optional)"><Input value={f.law} onChange={set("law")} maxLength={200} /></Field>
        <Field label="Reference number (optional)"><Input value={f.referenceNo} onChange={set("referenceNo")} maxLength={80} /></Field>
        <div className="sm:col-span-2">
          <Field label="Why it matters (optional)" hint="Shown under About: why the company needs it and what it means.">
            <Textarea rows={3} value={f.about} onChange={set("about")} maxLength={1000} />
          </Field>
        </div>
        <Field label="Issued on (optional)" error={issuedOk ? undefined : "From 30 years ago to today."}>
          <Input type="date" value={f.issuedOn} min={addYears(now, -30)} max={now} onChange={set("issuedOn")} />
        </Field>
        <Field label="Expires on (optional)" error={expiresOk ? undefined : f.issuedOn ? "From the issue date to 30 years ahead." : "From 30 years ago to 30 years ahead."}>
          <Input type="date" value={f.expiresOn} min={expiresFrom} max={addYears(now, 30)} onChange={set("expiresOn")} />
        </Field>
        <Field label="Renewal starts (days before expiry)" hint="Empty: 60 days" error={renewOk ? undefined : "From 0 to 365 days."}>
          <Input inputMode="numeric" value={f.renewDaysBefore} onChange={(e) => setF({ ...f, renewDaysBefore: e.target.value.replace(/\D/g, "").slice(0, 4) })} />
        </Field>
        <Field label="Owner (optional)"><Input value={f.ownerName} onChange={set("ownerName")} maxLength={120} /></Field>
        <div className="sm:col-span-2"><Field label="Note (optional)"><Textarea rows={2} value={f.note} onChange={set("note")} maxLength={500} /></Field></div>
        {!l ? (
          <div className="sm:col-span-2">
            <FileDrop label="Evidence (optional): photos or PDFs of the licence" files={picked} onChange={setPicked} rules={LICENCE_FILE_RULES} compact busy={save.isPending} />
          </div>
        ) : null}
      </div>
    </Dialog>
  );
}
