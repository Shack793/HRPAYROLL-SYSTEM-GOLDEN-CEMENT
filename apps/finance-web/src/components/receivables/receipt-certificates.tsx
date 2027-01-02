"use client";

import * as React from "react";
import { Button, date, Dialog, NativeSelect } from "@pms/ui";
import { FileCheck2, FileText, Trash2, Upload } from "lucide-react";
import { Section } from "@/components/toolbar";
import { api, useAction } from "@/lib/api";
import { useCan } from "@/lib/me";

export type ReceiptFile = { id: string; kind: string; file_name: string; content_type: string; size_bytes: number; uploaded_name: string | null; uploaded_at: string };
const KINDS: Record<string, string> = { WHT_CERTIFICATE: "Withholding tax certificate", VAT_CERTIFICATE: "VAT withholding certificate", OTHER: "Other paper" };

/** The customer's withholding certificate kept with the receipt: optional, a PDF or photo up to 3 MB. */
export function ReceiptCertificates({ receiptId, status, withheld, files = [] }: { receiptId: string; status: string; withheld: boolean; files?: ReceiptFile[] }) {
  const can = useCan();
  const input = React.useRef<HTMLInputElement>(null);
  const [kind, setKind] = React.useState(withheld ? "WHT_CERTIFICATE" : "OTHER");
  const [removing, setRemoving] = React.useState<ReceiptFile | null>(null);
  const editable = can("RECEIPTS_RECORD") && status !== "REVERSED";
  const upload = useAction((file: File) => { const body = new FormData(); body.append("file", file, file.name); return api(`/api/v1/receivables/receipts/${receiptId}/files`, { body, query: { kind } }); },
    { success: "Certificate attached", invalidate: ["/api/v1/receivables/receipts", "/api/v1/reports"] });
  const remove = useAction(() => api(`/api/v1/receivables/receipts/${receiptId}/files/${removing?.id}`, { method: "DELETE" }),
    { success: "Removed", invalidate: ["/api/v1/receivables/receipts", "/api/v1/reports"], onSuccess: () => setRemoving(null) });
  if (!files.length && !editable) return null;
  return (
    <Section title="Certificates">
      <div className="grid gap-2.5">
        {files.map((f) => (
          <div key={f.id} className="flex items-center gap-3 rounded-xl border border-border bg-surface px-3.5 py-2.5">
            <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-good-soft text-good"><FileCheck2 className="size-4" /></span>
            <a className="min-w-0 flex-1" href={`/api/bff/api/v1/receivables/receipts/${receiptId}/files/${f.id}`} target="_blank" rel="noreferrer">
              <span className="block truncate text-[13.5px] font-medium text-fg hover:text-accent-ink">{f.file_name}</span>
              <span className="block text-[12px] text-faint">{KINDS[f.kind] ?? f.kind} · {f.uploaded_name ?? "—"} · {date(f.uploaded_at)}</span>
            </a>
            {editable ? <Button size="icon" variant="ghost" aria-label={`Remove ${f.file_name}`} onClick={() => setRemoving(f)}><Trash2 /></Button> : null}
          </div>
        ))}
        {editable ? (
          <div className="flex flex-wrap items-center gap-2">
            <NativeSelect aria-label="Paper" value={kind} onChange={(e) => setKind(e.target.value)} className="min-w-0 sm:w-64">
              {Object.entries(KINDS).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
            </NativeSelect>
            <input ref={input} type="file" accept="application/pdf,image/jpeg,image/png" className="hidden"
              onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} />
            <Button loading={upload.isPending} onClick={() => input.current?.click()}><Upload />Attach</Button>
            {!files.length ? <span className="inline-flex items-center gap-1.5 text-[12px] text-faint"><FileText className="size-3.5" />Optional · PDF or photo, 3 MB</span> : null}
          </div>
        ) : null}
      </div>
      <Dialog className="ap-modal" open={!!removing} onOpenChange={(o) => !o && setRemoving(null)} title="Remove this paper?" description={removing?.file_name}
        footer={<><Button onClick={() => setRemoving(null)}>Keep it</Button><Button variant="danger" loading={remove.isPending} onClick={() => remove.mutate(undefined)}>Remove</Button></>}>
        <p className="text-[13.5px] text-muted">The receipt and its ledger entries stay as they are.</p>
      </Dialog>
    </Section>
  );
}
