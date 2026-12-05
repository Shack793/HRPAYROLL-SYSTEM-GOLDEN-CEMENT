"use client";

import { Button, dateTime, Dialog, Field, Input, Skeleton } from "@pms/ui";
import { FileText, Lock } from "lucide-react";
import * as React from "react";
import { api, url, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { OPS, type Ticket, type WaybillState } from "@/lib/operations";

/**
 * Prints a weighed truck's waybill: four copies in one PDF. The seals on a bulk load and the driver's licence go on it
 * first; once printed it is stored, and printing again gives the same document. Left blank, they are written in by hand.
 */
export function WaybillDialog({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const can = useCan();
  const path = `${OPS}/weighbridge/tickets/${ticket.id}/waybill`;
  const state = useApi<WaybillState>(open ? path : null);
  const w = state.data;
  const [seals, setSeals] = React.useState("");
  const [licence, setLicence] = React.useState("");
  React.useEffect(() => {
    if (open && w) { setSeals(w.sealNos ?? ""); setLicence(w.driverLicence ?? ""); }
  }, [open, w]);
  const mayEdit = !!w && !w.printed && (can("WEIGHBRIDGE_RECORD") || can("RAW_MATERIALS_MANAGE"));
  const save = useAction((body: { sealNos: string | null; driverLicence: string | null }) => api<WaybillState>(path, { method: "PUT", body }),
    { invalidate: [`${OPS}/weighbridge`] });
  const copies = ticket.operation === "DISPATCH" ? "customer, driver, gate and office" : "supplier, driver, stores and office";

  const print = async () => {
    // Opened on the click itself, so the browser doesn't block it while the details are saved.
    const tab = window.open("", "_blank");
    try {
      if (mayEdit) await save.mutateAsync({ sealNos: w!.bulk ? seals.trim() || null : null, driverLicence: licence.trim() || null });
      if (tab) tab.location.href = url(`${path}.pdf`);
      else window.location.assign(url(`${path}.pdf`));
      onClose();
    } catch {
      tab?.close();
    }
  };

  return (
    <Dialog open={open} onOpenChange={(o) => !o && !save.isPending && onClose()} title={`Waybill for ${ticket.vehicleReg}`}
      description={`Four copies: ${copies}.`}
      footer={<>
        <Button variant="ghost" onClick={onClose} disabled={save.isPending}>Back</Button>
        <Button variant="primary" disabled={!w?.ready} loading={save.isPending} onClick={print}><FileText />{w?.printed ? "Print again" : "Print waybill"}</Button>
      </>}>
      {!w ? <Skeleton className="h-24" /> : w.printed ? (
        <div className="grid gap-3">
          <p className="flex items-center gap-2 rounded-lg bg-surface-2 px-3 py-2.5 text-[13px] text-muted">
            <Lock className="size-4 shrink-0 text-faint" />Printed {w.printedAt ? dateTime(w.printedAt) : ""}. Every print is the same document.
          </p>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-1.5 text-[13px]">
            <dt className="text-muted">Driver&apos;s licence</dt><dd className="font-mono text-ink">{w.driverLicence ?? "Written by hand"}</dd>
            {w.bulk || w.sealNos ? <><dt className="text-muted">Seal numbers</dt><dd className="font-mono text-ink">{w.sealNos ?? "Written by hand"}</dd></> : null}
          </dl>
        </div>
      ) : (
        <div className="grid gap-4">
          {w.bulk ? (
            <Field label="Seal numbers" htmlFor="waybill-seals" hint="Separate them with commas or spaces.">
              <Input id="waybill-seals" value={seals} onChange={(e) => setSeals(e.target.value)} placeholder="GC-7781, GC-7782" maxLength={200}
                autoComplete="off" spellCheck={false} disabled={!mayEdit} className="font-mono" />
            </Field>
          ) : null}
          <Field label="Driver's licence" htmlFor="waybill-licence" hint={ticket.driverName ? `${ticket.driverName}'s licence number.` : undefined}>
            <Input id="waybill-licence" value={licence} onChange={(e) => setLicence(e.target.value)} placeholder="G 0123 4567" maxLength={40}
              autoComplete="off" spellCheck={false} disabled={!mayEdit} className="font-mono" />
          </Field>
        </div>
      )}
    </Dialog>
  );
}
