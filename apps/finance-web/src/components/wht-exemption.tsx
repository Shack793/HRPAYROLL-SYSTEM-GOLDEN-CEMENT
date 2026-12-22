"use client";

import { Badge, Button, Card, CardHeader, date, Dialog, Field, Input, Textarea } from "@pms/ui";
import { FileText, Plus, ShieldCheck } from "lucide-react";
import * as React from "react";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Exemption = {
  id: string; certificate_no: string; valid_from: string; valid_to: string; notes?: string | null; file_name?: string | null;
  created_name: string; created_at: string; revoked_name?: string | null; revoke_reason?: string | null;
  state: "VALID" | "UPCOMING" | "EXPIRED" | "REVOKED"; daysLeft?: number | null; hasFile: boolean;
};

const TONE = { VALID: "good", UPCOMING: "accent", EXPIRED: "neutral", REVOKED: "bad" } as const;
const LABEL = { VALID: "Valid", UPCOMING: "Starts later", EXPIRED: "Expired", REVOKED: "Revoked" } as const;

/**
 * Golden Cement's own withholding-tax exemption from GRA. While one is valid, customers don't withhold tax: receipts refuse
 * a deduction and invoices say so. Only the finance manager records or revokes one; they are e-mailed 30 days before expiry.
 */
export function WhtExemptionCard() {
  const can = useCan();
  const manage = can("TAX_EXEMPTION_MANAGE");
  const list = useApi<Exemption[]>("/api/v1/tax/wht-exemptions");
  const [adding, setAdding] = React.useState(false);
  const [revoking, setRevoking] = React.useState<Exemption | null>(null);
  const items = list.data ?? [];
  const current = items.find((x) => x.state === "VALID");

  return (
    <Card>
      <CardHeader title="Our withholding exemption" actions={manage ? <Button size="sm" onClick={() => setAdding(true)}><Plus />Record certificate</Button> : null} />
      <div className="grid gap-3 px-5 pb-5">
        <div className={`flex items-start gap-3 rounded-xl px-4 py-3 text-[13.5px] ${current ? "bg-good-soft" : "bg-surface-2"}`}>
          <ShieldCheck className={`mt-0.5 size-4 shrink-0 ${current ? "text-good" : "text-muted"}`} />
          {current ? (
            <p className="text-fg">Exempt until <span className="font-semibold">{date(current.valid_to)}</span> ({current.daysLeft} day{current.daysLeft === 1 ? "" : "s"} left).
              Customers don&apos;t withhold tax and invoices say so.</p>
          ) : <p className="text-muted">Not exempt: customers who are withholding agents deduct tax as normal.</p>}
        </div>
        {items.length ? (
          <ul className="grid gap-2">
            {items.map((x) => (
              <li key={x.id} className="flex flex-wrap items-center gap-3 rounded-lg border border-border px-3 py-2.5 text-[13px]">
                <div className="min-w-0 flex-1">
                  <p className="font-medium text-fg"><span className="font-mono">{x.certificate_no}</span> · {date(x.valid_from)} to {date(x.valid_to)}</p>
                  <p className="text-[12px] text-muted">
                    Recorded by {x.created_name}{x.revoke_reason ? ` · revoked by ${x.revoked_name}: ${x.revoke_reason}` : ""}{x.notes ? ` · ${x.notes}` : ""}
                  </p>
                </div>
                <Badge tone={TONE[x.state]} dot={false}>{LABEL[x.state]}</Badge>
                {x.hasFile ? <Button size="sm" variant="ghost" onClick={() => download(`/api/v1/tax/wht-exemptions/${x.id}/file`)}><FileText />Certificate</Button> : null}
                {manage && (x.state === "VALID" || x.state === "UPCOMING") ? <Button size="sm" variant="ghost" onClick={() => setRevoking(x)}>Revoke</Button> : null}
              </li>
            ))}
          </ul>
        ) : null}
      </div>
      <RecordDialog open={adding} onClose={() => setAdding(false)} />
      <RevokeDialog exemption={revoking} onClose={() => setRevoking(null)} />
    </Card>
  );
}

function RecordDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [no, setNo] = React.useState("");
  const [from, setFrom] = React.useState("");
  const [to, setTo] = React.useState("");
  const [notes, setNotes] = React.useState("");
  const [file, setFile] = React.useState<File | null>(null);
  React.useEffect(() => { if (open) { setNo(""); setFrom(""); setTo(""); setNotes(""); setFile(null); } }, [open]);
  const save = useAction(() => {
    const fd = new FormData();
    fd.set("certificateNo", no.trim()); fd.set("validFrom", from); fd.set("validTo", to);
    if (notes.trim()) fd.set("notes", notes.trim());
    if (file) fd.set("file", file);
    return api("/api/v1/tax/wht-exemptions", { body: fd });
  }, { success: "Exemption recorded", invalidate: ["/api/v1/tax/wht-exemptions"], onSuccess: onClose });
  const tooBig = !!file && file.size > 3 * 1024 * 1024;
  const valid = no.trim().length >= 3 && !!from && !!to && to >= from && !!file && !tooBig;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record the exemption certificate"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Certificate number" className="sm:col-span-2"><Input autoFocus value={no} onChange={(e) => setNo(e.target.value)} className="font-mono" /></Field>
        <Field label="Valid from"><Input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
        <Field label="Expires on" error={from && to && to < from ? "Before the start date" : undefined}><Input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></Field>
        <Field label="Scanned certificate" hint="PDF or photo, up to 3 MB" error={tooBig ? "Larger than 3 MB" : undefined} className="sm:col-span-2">
          <Input type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </Field>
        <Field label="Note" className="sm:col-span-2"><Textarea value={notes} onChange={(e) => setNotes(e.target.value)} rows={2} /></Field>
      </div>
    </Dialog>
  );
}

function RevokeDialog({ exemption, onClose }: { exemption: Exemption | null; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  React.useEffect(() => setReason(""), [exemption]);
  const revoke = useAction(() => api(`/api/v1/tax/wht-exemptions/${exemption!.id}/revoke`, { body: { reason: reason.trim() } }),
    { success: "Exemption revoked", invalidate: ["/api/v1/tax/wht-exemptions"], onSuccess: onClose });
  return (
    <Dialog open={!!exemption} onOpenChange={(o) => !o && onClose()} title={`Revoke ${exemption?.certificate_no ?? ""}`}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={reason.trim().length < 5} loading={revoke.isPending} onClick={() => revoke.mutate(undefined)}>Revoke</Button></>}>
      <Field label="Why?" hint="Customers withhold tax again from today"><Textarea autoFocus value={reason} onChange={(e) => setReason(e.target.value)} rows={3} /></Field>
    </Dialog>
  );
}
