"use client";

import { Badge, Button, Card, Dialog, EmptyState, Field, Input, relative, Textarea, toNumber } from "@pms/ui";
import { PackageCheck, Undo2 } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { OPS } from "@/lib/operations";

type AwaitingReturn = {
  creditNoteId: string; cnNo: string | null; invoiceNo: string | null; customerId: string; customerName: string; sku: string;
  description: string; quantity: string; uom: string; tonnes: string; reason: string; approvedAt: string;
};

const unit = (uom: string, n: number) => (uom === "BAG" ? (n === 1 ? "bag" : "bags") : "t");

/** Cement customers brought back undamaged (approved credit notes), waiting for the finished goods store to take it in. Oldest first. */
export function SalesReturns() {
  const can = useCan();
  const list = useApi<AwaitingReturn[]>(`${OPS}/inventory/returns`, undefined, { refetchInterval: 60_000 });
  const [open, setOpen] = React.useState<AwaitingReturn | null>(null);
  const items = list.data ?? [];
  if (list.isLoading) return null;
  if (!items.length) return <Card><EmptyState icon={<Undo2 />} title="No returns waiting" /></Card>;

  return (
    <div className="grid gap-2.5">
      {items.map((r) => {
        const q = toNumber(r.quantity);
        return (
          <Card key={r.creditNoteId} className="flex flex-wrap items-center gap-3 p-4">
            <div className="min-w-0 flex-1">
              <div className="flex flex-wrap items-center gap-2">
                <p className="text-[14px] font-semibold text-fg">{q.toLocaleString("en-GH")} {unit(r.uom, q)} of {r.description}</p>
                <Badge tone="warn" dot={false}>Awaiting the store</Badge>
              </div>
              <p className="mt-0.5 text-[12.5px] text-muted">{r.customerName} · {r.cnNo} on {r.invoiceNo} · {toNumber(r.tonnes).toLocaleString("en-GH")} t · approved {relative(r.approvedAt)}</p>
              <p className="mt-0.5 text-[12.5px] text-faint">{r.reason}</p>
            </div>
            {can("FINISHED_GOODS_MANAGE") ? <Button variant="primary" onClick={() => setOpen(r)}><PackageCheck />Take into store</Button> : null}
          </Card>
        );
      })}
      <ReceiveDialog r={open} onClose={() => setOpen(null)} />
    </div>
  );
}

function ReceiveDialog({ r, onClose }: { r: AwaitingReturn | null; onClose: () => void }) {
  const [quantity, setQuantity] = React.useState("");
  const [note, setNote] = React.useState("");
  React.useEffect(() => { if (r) { setQuantity(String(toNumber(r.quantity))); setNote(""); } }, [r]);
  const max = toNumber(r?.quantity);
  const m = useAction(() => api(`${OPS}/inventory/returns/${r?.creditNoteId}/receive`, { body: { quantity, note: note || null } }), {
    success: "Back in the store", invalidate: [`${OPS}/inventory`, "/api/v1/receivables"], onSuccess: onClose,
  });
  const n = toNumber(quantity);
  return (
    <Dialog open={!!r} onOpenChange={(o) => !o && onClose()} title={r ? `Take ${r.description} into the store` : ""}
      description="Count what actually came back. It goes into finished goods stock at the cost it left with."
      footer={<><Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" loading={m.isPending} disabled={n <= 0 || n > max || (r?.uom === "BAG" && !Number.isInteger(n))} onClick={() => m.mutate(undefined)}>Take into store</Button></>}>
      <div className="grid gap-4">
        <Field label={r?.uom === "BAG" ? `Bags back (approved ${max.toLocaleString("en-GH")})` : `Quantity back (approved ${max.toLocaleString("en-GH")} t)`}
          error={n > max ? "More than the credit note covers" : undefined}>
          <Input autoFocus inputMode="decimal" value={quantity} onChange={(e) => setQuantity(e.target.value.replace(/[^0-9.]/g, ""))} className="tabular" />
        </Field>
        <Field label="Note (optional)"><Textarea value={note} onChange={(e) => setNote(e.target.value)} rows={2} placeholder="e.g. Stacked in bay 3" /></Field>
      </div>
    </Dialog>
  );
}
