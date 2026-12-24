// Emergency contacts: who to call (the services, then the plant's people), with numbers that dial on a phone; the HSE team adds, changes and removes them.
"use client";

import { Button, Dialog, Field, Input, NativeSelect } from "@pms/ui";
import { Pencil, Phone, Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type Contact, HSE } from "@/lib/hse";

const invalidate = ["/api/v1/hse"];
const dial = (phone: string) => `tel:${phone.replace(/\s/g, "")}`;

export function EmergencyContacts({ path, manage = false, className }: { path: string; manage?: boolean; className?: string }) {
  const list = useApi<Contact[]>(path);
  const [edit, setEdit] = React.useState<Contact | "new" | null>(null);
  const [remove, setRemove] = React.useState<Contact | null>(null);
  const drop = useAction((id: string) => api(`${HSE}/contacts/${id}`, { method: "DELETE" }), { success: "Contact removed", invalidate });
  const rows = list.data ?? [];
  return (
    <Section title="Emergency contacts" className={className}
      actions={manage ? <Button size="sm" onClick={() => setEdit("new")}><Plus />Add a contact</Button> : null}>
      <div className="rounded-xl border border-bad/30 bg-bad-soft px-4 py-3 text-[13.5px] text-bad">
        <p className="font-semibold">In an emergency, raise the alarm and call 112.</p>
        <p className="text-[12.5px]">Then tell the HSE office. Make the area safe only if you can do it without danger.</p>
      </div>
      {!rows.length ? <p className="text-[13px] text-muted">{list.isLoading ? "Loading…" : "No contacts yet."}</p> : (
        <ul className="grid gap-2 sm:grid-cols-2 xl:grid-cols-3">
          {rows.map((c) => (
            <li key={c.id} className="flex items-start justify-between gap-3 rounded-xl border border-border bg-surface px-3.5 py-3">
              <div className="min-w-0">
                <p className="text-[13.5px] font-medium text-ink">{c.role}</p>
                {c.person ? <p className="text-[12.5px] text-muted">{c.person}</p> : null}
                <a href={dial(c.phone)} className="mt-1 inline-flex items-center gap-1.5 font-mono text-[14px] font-semibold text-accent hover:underline"><Phone className="size-3.5" />{c.phone}</a>
                {c.email ? <a href={`mailto:${c.email}`} className="block truncate text-[12px] text-muted hover:underline">{c.email}</a> : null}
              </div>
              {manage ? (
                <div className="flex shrink-0 gap-1">
                  <Button size="icon-sm" variant="ghost" aria-label={`Edit ${c.role}`} onClick={() => setEdit(c)}><Pencil /></Button>
                  <Button size="icon-sm" variant="ghost" aria-label={`Remove ${c.role}`} onClick={() => setRemove(c)}><Trash2 /></Button>
                </div>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {manage ? <ContactDialog value={edit} onClose={() => setEdit(null)} /> : null}
      {manage ? (
        <ConfirmDialog open={!!remove} onClose={() => setRemove(null)} title={`Remove ${remove?.role ?? ""}`} action="Remove" danger
          description="It no longer shows to anyone reporting a safety concern." onConfirm={() => drop.mutateAsync(remove!.id)} />
      ) : null}
    </Section>
  );
}

function ContactDialog({ value, onClose }: { value: Contact | "new" | null; onClose: () => void }) {
  const editing = value && value !== "new" ? value : null;
  const blank = { service: "no", role: "", person: "", phone: "", email: "", position: "0" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(editing ? { service: editing.service ? "yes" : "no", role: editing.role, person: editing.person ?? "", phone: editing.phone, email: editing.email ?? "",
      position: String(editing.position) } : blank);
  }, [value]);
  const phoneOk = /^\+?[0-9 ]{3,20}$/.test(f.phone.trim());
  const emailOk = !f.email.trim() || /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(f.email.trim());
  const ok = f.role.trim().length >= 2 && phoneOk && emailOk;
  const save = useAction(() => api(editing ? `${HSE}/contacts/${editing.id}` : `${HSE}/contacts`, {
    method: editing ? "PUT" : "POST",
    body: { service: f.service === "yes", role: f.role.trim(), person: f.person.trim() || null, phone: f.phone.trim(), email: f.email.trim() || null,
      position: Number(f.position) || 0 },
  }), { success: editing ? "Contact saved" : "Contact added", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.role}` : "Add a contact"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Kind">
          <NativeSelect value={f.service} onChange={(e) => setF({ ...f, service: e.target.value })}>
            <option value="no">Someone at the plant</option><option value="yes">Emergency service</option>
          </NativeSelect>
        </Field>
        <Field label="Order" hint="Lower shows first"><Input inputMode="numeric" className="text-right tabular" value={f.position} onChange={(e) => setF({ ...f, position: e.target.value.replace(/\D/g, "").slice(0, 3) })} /></Field>
        <Field label={f.service === "yes" ? "Service" : "Position"} className="sm:col-span-2">
          <Input value={f.role} onChange={(e) => setF({ ...f, role: e.target.value })} maxLength={120} placeholder={f.service === "yes" ? "Nearest hospital" : "HSE Head"} />
        </Field>
        <Field label="Name (optional)"><Input value={f.person} onChange={(e) => setF({ ...f, person: e.target.value })} maxLength={120} /></Field>
        <Field label="Phone" error={f.phone.trim() && !phoneOk ? "Digits only, for example 024 412 3456." : undefined}>
          <Input inputMode="tel" value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} maxLength={20} />
        </Field>
        <Field label="Email (optional)" className="sm:col-span-2" error={emailOk ? undefined : "Enter a valid email address."}>
          <Input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} maxLength={160} />
        </Field>
      </div>
    </Dialog>
  );
}
