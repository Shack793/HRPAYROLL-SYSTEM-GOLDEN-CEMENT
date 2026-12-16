// Licences and permits: what the company holds, when each expires and the renewal requests.
"use client";

import { Badge, Button, date, Dialog, Field, Input, PageHeader, Textarea } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { CAC, daysText, LICENCE_STATE, type LicenceInput, type LicenceView, plural, renewalDue } from "@/lib/corporate";
import { useCan } from "@/lib/me";
import { addYears } from "@/lib/operations";
import { Dash, invalidate, type Preset, RequestDialog, Sub } from "../parts";

export default function Licences() {
  const can = useCan();
  const manage = can("COMPLIANCE_MANAGE");
  const [retired, setRetired] = useQueryState("retired", parseAsString);
  const all = retired === "1";
  const list = useApi<LicenceView[]>(`${CAC}/licences`, { all }, { keepPrevious: true });
  const [editing, setEditing] = React.useState<{ licence: LicenceView | null } | null>(null);
  const [toggle, setToggle] = React.useState<LicenceView | null>(null);
  const [renew, setRenew] = React.useState<Preset | null>(null);
  const active = useAction(({ id, value }: { id: string; value: boolean }) => api(`${CAC}/licences/${id}/active`, { body: { active: value } }),
    { success: (_, i) => (i.value ? "Licence restored" : "Licence retired"), invalidate });
  return (
    <>
      <PageHeader eyebrow="Corporate affairs" title="Licences and permits" description="Every licence and permit, its expiry date and any renewal under way."
        actions={manage ? <Button variant="primary" onClick={() => setEditing({ licence: null })}>Add a licence</Button> : null} />
      <label className="mb-4 flex w-fit items-center gap-2 text-[13px] text-muted">
        <input type="checkbox" checked={all} onChange={(e) => setRetired(e.target.checked ? "1" : null)} />Show retired
      </label>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No licences here."} pageSize={25} cols={[
        { h: "Name", sort: (l) => l.name, c: (l) => (
          <span className="block text-ink">{l.name}{!l.active ? <Badge tone="neutral" className="ml-2">Retired</Badge> : null}{l.law ? <Sub>{l.law}</Sub> : null}</span>) },
        { h: "Authority", sort: (l) => l.authority, c: (l) => l.authority },
        { h: "Reference", sort: (l) => l.referenceNo, c: (l) => l.referenceNo ? <span className="font-mono">{l.referenceNo}</span> : <Dash /> },
        { h: "Expires", sort: (l) => l.expiresOn, c: (l) => (
          <div className="grid justify-items-start gap-1">
            <span>{l.expiresOn ? date(l.expiresOn) : "No date set"}</span>
            <Badge tone={LICENCE_STATE[l.state][1]}>{LICENCE_STATE[l.state][0]}</Badge>
            <Sub>{daysText(l)}</Sub>
          </div>) },
        { h: "Renewal starts", c: (l) => `${plural(l.renewDaysBefore, "day")} before` },
        { h: "Owner", sort: (l) => l.ownerName, c: (l) => l.ownerName ?? <Dash /> },
        { h: "Request", c: (l) => l.openRequestId ? (
          <Link className="font-mono text-accent hover:underline" href={`/corporate/requests?open=${l.openRequestId}`}>{l.openRequestNo}</Link>
        ) : <Dash /> },
        ...(manage ? [{ h: "", c: (l: LicenceView) => (
          <div className="flex flex-wrap gap-1.5">
            <Button size="sm" variant="ghost" onClick={() => setEditing({ licence: l })}>Edit</Button>
            {l.active && !l.openRequestId ? <Button size="sm" variant="primary" onClick={() => setRenew(renewal(l))}>Request renewal</Button> : null}
            <Button size="sm" variant="ghost" onClick={() => l.active ? setToggle(l) : active.mutate({ id: l.id, value: true })}>{l.active ? "Retire" : "Restore"}</Button>
          </div>) }] : []),
      ]} />
      <LicenceDialog target={editing} onClose={() => setEditing(null)} />
      <ConfirmDialog open={!!toggle} onClose={() => setToggle(null)} title="Retire this licence"
        description={toggle ? `${toggle.name} will leave the list and stop raising renewal alerts. You can restore it later.` : undefined}
        action="Retire" danger onConfirm={() => active.mutateAsync({ id: toggle!.id, value: false })} />
      <RequestDialog open={!!renew} onClose={() => setRenew(null)} preset={renew} />
    </>
  );
}

function renewal(l: LicenceView): Preset {
  return {
    pillar: "GOVERNMENT", trigger: "ALERT", title: `Renew ${l.name}`, licenceId: l.id,
    details: `${l.name} from ${l.authority} expires on ${l.expiresOn ? date(l.expiresOn) : "an unknown date"}.`, dueOn: renewalDue(l.expiresOn, today()),
  };
}

const EMPTY = { name: "", authority: "", law: "", referenceNo: "", issuedOn: "", expiresOn: "", renewDaysBefore: "60", ownerName: "", note: "" };

function LicenceDialog({ target, onClose }: { target: { licence: LicenceView | null } | null; onClose: () => void }) {
  const l = target?.licence ?? null;
  const all = useApi<LicenceView[]>(target ? `${CAC}/licences` : null, { all: true });
  const [f, setF] = React.useState(EMPTY);
  React.useEffect(() => {
    if (!target) return;
    setF(l ? {
      name: l.name, authority: l.authority, law: l.law ?? "", referenceNo: l.referenceNo ?? "", issuedOn: l.issuedOn ?? "", expiresOn: l.expiresOn ?? "",
      renewDaysBefore: String(l.renewDaysBefore), ownerName: l.ownerName ?? "", note: l.note ?? "",
    } : EMPTY);
  }, [target, l]);
  const set = (k: keyof typeof EMPTY) => (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const save = useAction(() => {
    const body: LicenceInput = {
      name: f.name.trim(), authority: f.authority.trim(), law: f.law.trim() || undefined, referenceNo: f.referenceNo.trim() || undefined,
      issuedOn: f.issuedOn || undefined, expiresOn: f.expiresOn || undefined, renewDaysBefore: f.renewDaysBefore ? Number(f.renewDaysBefore) : undefined,
      ownerName: f.ownerName.trim() || undefined, note: f.note.trim() || undefined,
    };
    return l ? api(`${CAC}/licences/${l.id}`, { method: "PATCH", body }) : api(`${CAC}/licences`, { body });
  }, { success: l ? "Licence saved" : "Licence added", invalidate, onSuccess: onClose });
  const now = today();
  const duplicate = (all.data ?? []).some((x) => x.id !== l?.id && x.name.toLowerCase() === f.name.trim().toLowerCase());
  const issuedOk = !f.issuedOn || (f.issuedOn >= addYears(now, -30) && f.issuedOn <= now);
  const expiresFrom = f.issuedOn || addYears(now, -30);
  const expiresOk = !f.expiresOn || (f.expiresOn >= expiresFrom && f.expiresOn <= addYears(now, 30));
  const renewOk = f.renewDaysBefore === "" || Number(f.renewDaysBefore) <= 365;
  const ok = !!f.name.trim() && !duplicate && !!f.authority.trim() && issuedOk && expiresOk && renewOk;
  return (
    <Dialog open={!!target} onOpenChange={(o) => !o && onClose()} title={l ? "Edit licence" : "Add a licence"} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" error={duplicate ? "Already in the register." : undefined}><Input value={f.name} onChange={set("name")} maxLength={160} /></Field>
        <Field label="Authority"><Input value={f.authority} onChange={set("authority")} maxLength={160} /></Field>
        <Field label="Law or regulation (optional)"><Input value={f.law} onChange={set("law")} maxLength={200} /></Field>
        <Field label="Reference number (optional)"><Input value={f.referenceNo} onChange={set("referenceNo")} maxLength={80} /></Field>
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
        <div className="sm:col-span-2"><Field label="Note (optional)"><Textarea rows={3} value={f.note} onChange={set("note")} maxLength={500} /></Field></div>
      </div>
    </Dialog>
  );
}
