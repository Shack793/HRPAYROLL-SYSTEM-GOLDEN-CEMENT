"use client";

import { Badge, Button, Card, Dialog, EmptyState, Field, humanize, Input, NativeSelect, PageHeader, relative, Segmented, Sheet, Skeleton, Textarea, toast } from "@pms/ui";
import { CheckCheck, FileUp, KeyRound, Paperclip, Send, UserPlus, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { addFiles, IMAGE_OR_PDF, MB, PROOF_RULES } from "@/lib/files";
import { shrinkImage } from "@/lib/shrink-image";
import { useCan } from "@/lib/me";

type App = {
  id: string; app_no: string; business_name: string; tin: string | null; segment: string; account_type: string; contact_first: string; contact_last: string;
  email: string; phone: string; region: string | null; address: string | null; digital_address: string | null; officer_id: string | null; officer_name: string | null;
  source: "OFFICER" | "SELF";
  status: "DRAFT" | "SUBMITTED" | "APPROVED" | "REJECTED"; note: string | null; decided_name: string | null; decided_at: string | null; customer_id: string | null;
  created_at: string; updated_at: string; files: number; documents?: { id: string; kind: string; filename: string; size: number; uploaded_at: string }[];
};
const TONE = { DRAFT: "neutral", SUBMITTED: "warn", APPROVED: "good", REJECTED: "bad" } as const;
const LABEL = { DRAFT: "Draft", SUBMITTED: "With the sales manager", APPROVED: "Approved", REJECTED: "Declined" };
const REGIONS = ["Greater Accra", "Ashanti", "Central", "Eastern", "Western", "Western North", "Volta", "Oti", "Bono", "Bono East", "Ahafo", "Northern", "Savannah", "North East", "Upper East", "Upper West"];
const DOCS: Record<string, string> = { REGISTRATION: "Business registration", TIN: "TIN certificate", GHANA_CARD: "Owner's Ghana Card", OTHER: "Other" };

/** New distributors: an officer prepares the application with documents; the sales manager approves and the account opens. */
export default function Applications() {
  const can = useCan();
  const manager = can("SALES_APPROVE");
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(manager ? "SUBMITTED" : "ALL"));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [isNew, setNew] = useQueryState("new", parseAsString);
  const list = useApi<App[]>("/api/v1/sales/applications", { status });
  return (
    <>
      <PageHeader eyebrow="Sales" title="New distributors"
        actions={can("SALES_ORDERS") ? <Button variant="primary" onClick={() => setNew("1")}><UserPlus />New application</Button> : null} />
      <Segmented className="mb-4" value={status} onChange={setStatus} options={[
        { value: "SUBMITTED", label: "Waiting" }, { value: "DRAFT", label: "Drafts" }, { value: "APPROVED", label: "Approved" }, { value: "REJECTED", label: "Declined" }, { value: "ALL", label: "All" },
      ]} />
      {!list.data ? <Skeleton className="h-48" /> : !list.data.length ? (
        <Card><EmptyState icon={<UserPlus />} title="No applications here" /></Card>
      ) : (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {list.data.map((a) => (
            <button key={a.id} type="button" onClick={() => setOpen(a.id)} className="grid gap-2 rounded-xl border border-border bg-surface p-4 text-left shadow-card transition-colors hover:border-border-strong">
              <div className="flex items-start justify-between gap-2"><p className="font-semibold text-ink">{a.business_name}</p><span className="flex shrink-0 gap-1.5">{a.source === "SELF" ? <Badge tone="neutral">Self-registered</Badge> : null}<Badge tone={TONE[a.status]}>{LABEL[a.status]}</Badge></span></div>
              <p className="text-[12.5px] text-muted">{a.contact_first} {a.contact_last} · {a.phone}</p>
              <p className="text-[12px] text-faint"><span className="font-mono">{a.app_no}</span> · {a.region ?? "—"} · {humanize(a.account_type)} · {a.files} document{a.files === 1 ? "" : "s"}</p>
              <p className="text-[12px] text-faint">{a.officer_name ?? "Officer chosen on approval"} · {relative(a.updated_at)}</p>
            </button>
          ))}
        </div>
      )}
      <AppSheet id={open} onClose={() => setOpen(null)} manager={manager} />
      <AppForm open={!!isNew} onClose={() => setNew(null)} onSaved={(id) => { setNew(null); setOpen(id); }} />
    </>
  );
}

function AppSheet({ id, onClose, manager }: { id: string | null; onClose: () => void; manager: boolean }) {
  const { data: a } = useApi<App>(id ? `/api/v1/sales/applications/${id}` : null);
  const [kind, setKind] = React.useState("REGISTRATION");
  const [edit, setEdit] = React.useState(false);
  const [decide, setDecide] = React.useState<"approve" | "decline" | null>(null);
  const [opened, setOpened] = React.useState<{ code: string; sent: boolean; password: string | null } | null>(null);
  const fileRef = React.useRef<HTMLInputElement>(null);
  const inv = ["/api/v1/sales/applications"];
  // Several files at once (both sides of a Ghana Card, a certificate page by page), each sent as a document of the chosen kind.
  const upload = useAction(async (files: File[]) => {
    for (const f of files) { const fd = new FormData(); fd.append("file", f, f.name); await api(`/api/v1/sales/applications/${id}/files?kind=${kind}`, { body: fd }); }
    return files.length;
  }, { success: (n) => n === 1 ? "Document attached" : `${n} documents attached`, invalidate: inv });
  const attach = async (picked: File[]) => {
    const ready = await Promise.all(picked.map((f) => shrinkImage(f)));
    const out = addFiles([], ready, { ...PROOF_RULES, max: 10, totalBytes: 100 * MB });
    if (out.errors.length) toast.error(out.errors.join(" "));
    if (out.files.length) upload.mutate(out.files);
  };
  const submit = useAction(() => api(`/api/v1/sales/applications/${id}/submit`, { body: {} }), { success: "Sent to the sales manager", invalidate: inv });
  const editable = a && a.source !== "SELF" && ["DRAFT", "REJECTED"].includes(a.status);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={a ? a.business_name : "Application"} subtitle={a ? `${a.app_no} · ${LABEL[a.status]}` : null}
      actions={a ? <div className="flex gap-2">
        {editable ? <Button size="sm" onClick={() => setEdit(true)}>Edit</Button> : null}
        {editable ? <Button size="sm" variant="primary" loading={submit.isPending} onClick={() => submit.mutate(undefined)}><Send />Send for approval</Button> : null}
        {a.status === "SUBMITTED" && manager ? <><Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDecide("decline")}><X />Decline</Button>
          <Button size="sm" variant="primary" onClick={() => setDecide("approve")}><CheckCheck />Approve</Button></> : null}
      </div> : null}>
      {!a ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          {a.note ? <p className={`rounded-lg px-3 py-2 text-[13px] ${a.status === "REJECTED" ? "bg-bad-soft text-bad" : "bg-surface-2 text-fg"}`}>{a.decided_name}: {a.note}</p> : null}
          {a.status === "APPROVED" && a.customer_id ? <p className="rounded-lg bg-good-soft px-3 py-2 text-[13px] text-good">Account opened. <Link href={`/sales/distributors/${a.customer_id}`} className="font-semibold underline">Open the distributor</Link></p> : null}
          <dl className="grid gap-x-6 gap-y-3 rounded-xl border border-border bg-surface p-4 sm:grid-cols-2">
            {([["Contact", `${a.contact_first} ${a.contact_last}`], ["Phone", a.phone], ["Email (portal sign-in)", a.email], ["TIN", a.tin ?? "—"], ["Pays", a.account_type === "ACCOUNT" ? "Credit account" : humanize(a.account_type)],
              ["Region", a.region ?? "—"], ["Address", a.address ?? "—"], ["Digital address", a.digital_address ?? "—"],
              ["Officer", a.officer_name ?? "Chosen when approved"], ["Came from", a.source === "SELF" ? "Registered online" : "Sales officer"]] as [string, string][]).map(([k, v]) => (
              <div key={k}><dt className="text-[12px] text-muted">{k}</dt><dd className="text-[13.5px] font-medium text-fg">{v}</dd></div>
            ))}
          </dl>
          <div className="grid gap-2.5">
            <p className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Documents</p>
            {(a.documents ?? []).map((d) => (
              <a key={d.id} href={`/api/bff/api/v1/sales/applications/${a.id}/files/${d.id}`} target="_blank" rel="noopener" className="flex items-center gap-2.5 rounded-lg border border-border bg-surface px-3 py-2 text-[13px] hover:border-border-strong">
                <Paperclip className="size-4 text-faint" /><span className="flex-1 truncate font-medium text-fg">{DOCS[d.kind] ?? d.kind}</span><span className="truncate text-[12px] text-muted">{d.filename}</span>
              </a>
            ))}
            {!a.documents?.length ? <p className="text-[13px] text-muted">None yet.</p> : null}
            {["DRAFT", "REJECTED", "SUBMITTED"].includes(a.status) ? (
              <div className="flex flex-wrap items-center gap-2">
                <NativeSelect className="w-52" value={kind} onChange={(e) => setKind(e.target.value)}>{Object.entries(DOCS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect>
                <input ref={fileRef} type="file" hidden multiple accept={IMAGE_OR_PDF.join(",")} onChange={(e) => { void attach(Array.from(e.target.files ?? [])); e.target.value = ""; }} />
                <Button loading={upload.isPending} onClick={() => fileRef.current?.click()}><FileUp />Attach files</Button>
              </div>
            ) : null}
          </div>
        </div>
      )}
      <AppForm open={edit} onClose={() => setEdit(false)} value={a ?? undefined} onSaved={() => setEdit(false)} />
      <DecideDialog id={id} self={a?.source === "SELF"} mode={decide} onClose={() => setDecide(null)} onApproved={(r) => setOpened(r)} />
      <Dialog open={!!opened} onOpenChange={(o) => !o && setOpened(null)} title={`Account ${opened?.code ?? ""} is open`} footer={<Button variant="primary" onClick={() => setOpened(null)}>Done</Button>}>
        {opened?.sent ? <p className="text-[13.5px]">The owner has been emailed a link to choose a password for the distributor portal. Finance sets a credit limit if one is needed.</p> : (
          <div className="grid gap-3 text-[13.5px]"><p>The invitation email couldn't be sent. Give the owner this temporary password:</p>
            <p className="flex items-center gap-2 rounded-lg bg-surface-3 px-3 py-2 font-mono text-[15px]"><KeyRound className="size-4 text-faint" />{opened?.password}</p></div>
        )}
      </Dialog>
    </Sheet>
  );
}

function DecideDialog({ id, self, mode, onClose, onApproved }: { id: string | null; self: boolean; mode: "approve" | "decline" | null; onClose: () => void; onApproved: (r: { code: string; sent: boolean; password: string | null }) => void }) {
  const [note, setNote] = React.useState("");
  const [officerId, setOfficerId] = React.useState("");
  const staff = useApi<{ id: string; name: string; enabled: boolean }[]>(self && mode === "approve" ? "/api/v1/sales/staff" : null);
  React.useEffect(() => { if (mode) { setNote(""); setOfficerId(""); } }, [mode]);
  const go = useAction(() => api<{ customerCode?: string; invitationSent?: boolean; temporaryPassword?: string | null }>(`/api/v1/sales/applications/${id}/decide`, { body: { approve: mode === "approve", note: note || null, officerId: self && mode === "approve" ? officerId : null } }), {
    success: mode === "approve" ? "Approved: account opened" : "Declined", invalidate: ["/api/v1/sales"],
    onSuccess: (r) => { onClose(); if (mode === "approve") onApproved({ code: r.customerCode ?? "", sent: !!r.invitationSent, password: r.temporaryPassword ?? null }); },
  });
  return (
    <Dialog open={!!mode} onOpenChange={(o) => !o && onClose()} title={mode === "approve" ? "Approve and open the account" : "Decline this application"}
      description={mode === "approve" ? (self ? "Opens the distributor account on prepaid terms, gives it to the officer you choose, and invites the owner to the portal." : "Opens the distributor account on prepaid or cash terms as applied, gives it to the officer, and invites the owner to the portal.") : self ? "The applicant is emailed your reason and can register again." : "The officer sees your reason and can fix and resend it."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant={mode === "approve" ? "primary" : "danger"} disabled={(mode === "decline" && note.trim().length < 3) || (self && mode === "approve" && !officerId)} loading={go.isPending} onClick={() => go.mutate(undefined)}>{mode === "approve" ? "Approve" : "Decline"}</Button></>}>
      {self && mode === "approve" ? (
        <Field label="Sales officer" hint="Looks after this distributor from now on">
          <NativeSelect value={officerId} onChange={(e) => setOfficerId(e.target.value)}>
            <option value="">Choose…</option>
            {(staff.data ?? []).filter((m) => m.enabled).map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
          </NativeSelect>
        </Field>
      ) : null}
      <Field label={mode === "approve" ? "Note (optional)" : "What is missing or why"}><Textarea rows={3} autoFocus={!self || mode !== "approve"} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
    </Dialog>
  );
}

function AppForm({ open, onClose, value, onSaved }: { open: boolean; onClose: () => void; value?: App; onSaved: (id: string) => void }) {
  const blank = { businessName: "", tin: "", accountType: "PREPAID", contactFirst: "", contactLast: "", email: "", phone: "", region: "Greater Accra", address: "", digitalAddress: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!open) return;
    setF(value ? { businessName: value.business_name, tin: value.tin ?? "", accountType: value.account_type, contactFirst: value.contact_first, contactLast: value.contact_last,
      email: value.email, phone: value.phone, region: value.region ?? "Greater Accra", address: value.address ?? "", digitalAddress: value.digital_address ?? "" } : blank);
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api<App>(value ? `/api/v1/sales/applications/${value.id}` : "/api/v1/sales/applications", { method: value ? "PUT" : "POST", body: { ...f, segment: "DISTRIBUTOR" } }),
    { success: value ? "Saved" : "Application started: attach the documents next", invalidate: ["/api/v1/sales/applications"], onSuccess: (a) => onSaved(a.id) });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={value ? `Edit ${value.business_name}` : "New distributor application"} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!f.businessName.trim() || !f.contactFirst.trim() || !f.contactLast.trim() || !f.email.includes("@") || !f.phone.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Business name" className="sm:col-span-2"><Input autoFocus value={f.businessName} onChange={set("businessName")} /></Field>
        <Field label="TIN"><Input value={f.tin} onChange={set("tin")} placeholder="C0012345678" /></Field>
        <Field label="Pays"><NativeSelect value={f.accountType} onChange={set("accountType")}><option value="PREPAID">Prepaid (pays before loading)</option><option value="CASH">Cash</option><option value="ACCOUNT">Credit account (finance sets the limit)</option></NativeSelect></Field>
        <Field label="Contact first name"><Input value={f.contactFirst} onChange={set("contactFirst")} /></Field>
        <Field label="Contact last name"><Input value={f.contactLast} onChange={set("contactLast")} /></Field>
        <Field label="Email" hint="Becomes their portal sign-in"><Input type="email" value={f.email} onChange={set("email")} /></Field>
        <Field label="Phone"><Input inputMode="tel" value={f.phone} onChange={set("phone")} placeholder="+233 24 000 0000" /></Field>
        <Field label="Region"><NativeSelect value={f.region} onChange={set("region")}>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect></Field>
        <Field label="GhanaPost digital address"><Input value={f.digitalAddress} onChange={set("digitalAddress")} placeholder="GA-123-4567" /></Field>
        <Field label="Address" className="sm:col-span-2" hint="Becomes their first delivery site"><Input value={f.address} onChange={set("address")} /></Field>
      </div>
    </Dialog>
  );
}
