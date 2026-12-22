"use client";

import * as React from "react";
import { Button, date, Dialog, Field, NativeSelect } from "@pms/ui";
import { FileCheck2, FileText, Trash2, Upload } from "lucide-react";
import { ContextNote } from "./presentation";
import { api, url, useAction } from "@/lib/api";
import { useCan } from "@/lib/me";
import { Section } from "@/components/toolbar";

export type BillDocument = { id: string; kind: string; file_name: string; size_bytes: number; uploaded_name: string; uploaded_at: string };
const KINDS = { INVOICE: "Invoice copy", WAYBILL: "Supplier waybill", WEIGHBRIDGE_TICKET: "Weighbridge ticket", OTHER: "Other supporting document" };

export function BillDocuments({ billId, status, files = [] }: { billId: string; status: string; files?: BillDocument[] }) {
  const can = useCan();
  const input = React.useRef<HTMLInputElement>(null);
  const [kind, setKind] = React.useState("INVOICE");
  const [removing, setRemoving] = React.useState<BillDocument | null>(null);
  const editable = can("PAYABLES_EDIT") && !["VOID", "REJECTED"].includes(status);
  const upload = useAction((file: File) => { const body = new FormData(); body.append("file", file); return api(`/api/v1/payables/bills/${billId}/files`, { body, query: { kind } }); }, { success: "Document attached", invalidate: ["/api/v1/payables"] });
  const remove = useAction(() => api(`/api/v1/payables/bills/${billId}/files/${removing?.id}`, { method: "DELETE" }), { success: "Document removed", invalidate: ["/api/v1/payables"], onSuccess: () => setRemoving(null) });
  return <Section title="Invoice pack">
    <div className="grid gap-3">
      {!files.length ? <ContextNote title="Keep the invoice pack with this bill" icon={FileCheck2}>Attach the supplier invoice, waybill or weighbridge ticket for review.</ContextNote> : files.map(f => <div key={f.id} className="ap-file-card"><span className="ap-panel-icon"><FileText /></span><div className="min-w-0 flex-1"><p className="break-words text-[12.5px] font-medium text-ink">{f.file_name}</p><p className="mt-1 text-[11px] text-muted">{KINDS[f.kind as keyof typeof KINDS] ?? f.kind} · {date(f.uploaded_at)} · {f.uploaded_name}</p></div><Button size="sm" asChild><a href={url(`/api/v1/payables/bills/${billId}/files/${f.id}`)} target="_blank" rel="noopener noreferrer">View</a></Button>{editable && ["DRAFT", "ON_HOLD"].includes(status) ? <Button size="icon-sm" variant="ghost" aria-label={`Remove ${f.file_name}`} onClick={() => setRemoving(f)}><Trash2 /></Button> : null}</div>)}
      {editable ? <div className="flex flex-wrap items-end gap-3"><Field label="Document type" className="min-w-0 flex-1"><NativeSelect value={kind} onChange={e => setKind(e.target.value)}>{Object.entries(KINDS).map(([v,l]) => <option key={v} value={v}>{l}</option>)}</NativeSelect></Field><input ref={input} className="hidden" type="file" accept="application/pdf,image/jpeg,image/png" onChange={e => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} /><Button loading={upload.isPending} onClick={() => input.current?.click()}><Upload />Attach document</Button><p className="w-full text-[11px] text-faint">PDF, JPEG or PNG · up to 3 MB. Submitted documents stay with the record.</p></div> : null}
    </div>
    <Dialog className="ap-modal" open={!!removing} onOpenChange={o => !o && setRemoving(null)} title="Remove this document?" description={removing?.file_name} footer={<><Button onClick={() => setRemoving(null)}>Keep document</Button><Button variant="danger" loading={remove.isPending} onClick={() => remove.mutate(undefined)}>Remove document</Button></>}><p className="text-sm text-muted">The removal is recorded in the bill’s audit trail.</p></Dialog>
  </Section>;
}
