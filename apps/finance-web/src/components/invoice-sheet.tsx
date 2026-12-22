"use client";
import { Can } from "@/components/can";
import { DocumentHeading, DocumentJournals } from "@/components/document-detail";

import {
  Badge, Button, date, dateTime, Dialog, Field, humanize, Input, Menu, money, NativeSelect, paymentMethod, Sheet, Skeleton, StatusBadge,
  Textarea, tonnes, toNumber,
} from "@pms/ui";
import { CircleCheck, Download, Ellipsis, FileText, Receipt, RotateCcw, Send, ShieldCheck, Trash2, Undo2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { Facts, MiniTable, MoneyInput, Section } from "./toolbar";
import { ReceiptDialog } from "./receipt-dialog";
import { BilledWeight } from "@/components/sales/weights";
import { HistoryFold } from "@/components/history-fold";

type Row = Record<string, string | number | null>;
export type InvoiceDetailData = {
  invoice: {
    id: string; invoiceNo: string | null; kind: string; status: string; customerId: string; customerCode: string; customerName: string;
    accountType: string; invoiceDate: string | null; dueDate: string | null; total: string; paidTotal: string; creditedTotal: string;
    writtenOffTotal: string; balance: string; daysOverdue: number; orderRef: string | null; evatStatus: string; documentId: string | null;
  };
  details: Row;
  lines: Row[];
  taxes: Row[];
  allocations: Row[];
  creditNotes: Row[];
  writeOffs: Row[];
  journals: Row[];
  documents: Row[];
  timeline: { at: string; actor_name: string; action: string; detail: string | null }[];
};

/** Everything about one invoice in a side panel: what was billed, how it was taxed and paid, its journals, and what can be done next. */
export function InvoiceSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const { data, isLoading } = useApi<InvoiceDetailData>(id ? `/api/v1/billing/invoices/${id}` : null);
  const can = useCan();
  const router = useRouter();
  const [dialog, setDialog] = React.useState<null | "discard" | "credit" | "writeoff" | "payment">(null);
  const inv = data?.invoice;

  const issue = useAction(() => api(`/api/v1/billing/invoices/${id}/issue`, { method: "POST" }), {
    success: (o: unknown) => `Issued ${(o as { invoiceNo: string }).invoiceNo}`, invalidate: ["/api/v1/billing", "/api/v1/command-centre"],
  });
  const render = useAction(() => api<{ documentId?: string }>(`/api/v1/billing/invoices/${id}/render`, { method: "POST" }), {
    success: "PDF created", invalidate: ["/api/v1/billing/invoices"],
  });

  const open = (docId: string, download = false) => window.open(`/api/bff/api/v1/documents/${docId}/pdf${download ? "?download=true" : ""}`, "_blank", "noopener");
  const isOpen = inv && (inv.status === "ISSUED" || inv.status === "PART_PAID");

  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" className="document-sheet"
      title={inv ? <DocumentHeading kind="Invoice" reference={inv.invoiceNo ?? "Draft invoice"} status={inv.status} /> : "Invoice"}
      subtitle={inv ? <Link textOnly href={`/finance/customers/${inv.customerId}`} className="hover:text-accent hover:underline">{inv.customerCode} · {inv.customerName}</Link> : null}
      actions={inv ? (
        <>
          {inv.status === "DRAFT" && can("INVOICE_ISSUE") ? <Button variant="primary" size="sm" loading={issue.isPending} onClick={() => issue.mutate(undefined)}><Send />Issue</Button> : null}
          {isOpen && toNumber(inv.balance) > 0 && can("RECEIPTS_RECORD") ? <Button variant="primary" size="sm" onClick={() => setDialog("payment")}><CircleCheck />Mark as Paid</Button> : null}
          {inv.documentId ? <Button size="sm" onClick={() => open(inv.documentId!)}><FileText />PDF</Button>
            : inv.status !== "DRAFT" && can("INVOICE_ISSUE") ? <Button size="sm" loading={render.isPending} onClick={() => render.mutate(undefined)}><FileText />Create PDF</Button> : null}
          <Menu trigger={<Button size="icon-sm" variant="ghost" aria-label="More actions"><Ellipsis /></Button>} items={[
            ...(isOpen && can("RECEIPTS_RECORD") ? [{ label: "Record a receipt", icon: <Receipt />, onSelect: () => router.push(`/finance/receivables/receipts?new=1&customer=${inv.customerId}&invoice=${inv.id}`) }] : []),
            ...(isOpen && can("CREDIT_NOTE_REQUEST") ? [{ label: "Request a credit note", icon: <Undo2 />, onSelect: () => setDialog("credit") }] : []),
            ...(isOpen && can("WRITE_OFF_REQUEST") ? [{ label: "Request a write-off", icon: <RotateCcw />, onSelect: () => setDialog("writeoff") }] : []),
            ...(inv.documentId ? [{ label: "Download PDF", icon: <Download />, onSelect: () => open(inv.documentId!, true) }] : []),
            ...(inv.status === "DRAFT" && can("BILLING_RUN") ? ["separator" as const, { label: "Discard draft", icon: <Trash2 />, danger: true, onSelect: () => setDialog("discard") }] : []),
          ]} />
        </>
      ) : null}>
      {isLoading || !data || !inv ? (
        <div className="grid gap-4"><Skeleton className="h-28" /><Skeleton className="h-40" /><Skeleton className="h-32" /></div>
      ) : (
        <div className="document-detail grid gap-5">
          <Amounts inv={inv} />
          <Facts items={[
            ["Invoice date", date(inv.invoiceDate)],
            ["Due", <span key="d" className={inv.daysOverdue > 0 ? "text-bad" : undefined}>{date(inv.dueDate)}{inv.daysOverdue > 0 ? ` · ${inv.daysOverdue} days late` : ""}</span>],
            ["Account", humanize(inv.accountType)],
            ["Order", inv.orderRef ?? "—"],
            ["Billing run", data.details.billing_run_no ? <Link textOnly key="r" href={`/finance/billing/runs?open=${data.details.billing_run_id}`} className="text-accent hover:underline">{String(data.details.billing_run_no)}</Link> : "—"],
            ["GRA E-VAT", <EvatBadge key="e" status={inv.evatStatus} reference={data.details.evat_reference as string | null} error={data.details.evat_error as string | null} />],
          ]} />

          <Section title="What was billed">
            <MiniTable rows={data.lines} cols={[
              { h: "Delivery", c: (l) => <div><p className="font-mono text-[12px]">{l.source_ref ?? "—"}</p><p className="text-[11.5px] text-faint">{date(l.delivery_date as string)}{l.vehicle ? ` · ${l.vehicle}` : ""}</p></div> },
              { h: "Product", c: (l) => <div><p>{l.description}</p><BilledWeight line={l} /></div> },
              { h: "Qty", right: true, c: (l) => <span>{toNumber(l.quantity).toLocaleString("en-GH")} {String(l.uom).toLowerCase()}{l.tonnes ? <span className="block text-[11.5px] text-faint">{tonnes(l.tonnes, true)}</span> : null}</span> },
              { h: "Price", right: true, c: (l) => money(l.unit_price) },
              { h: "Net", right: true, c: (l) => money(l.net_amount) },
              { h: "Total", right: true, c: (l) => <span className="font-medium">{money(l.line_total)}</span> },
            ]} />
            <div className="ml-auto grid w-full max-w-xs gap-1.5 text-[13px]">
              <Line label="Net" value={money(data.details.subtotal)} />
              {data.taxes.map((t) => <Line key={String(t.component)} label={`${t.component} ${toNumber(t.rate).toFixed(1)}%`} value={money(t.amount)} muted />)}
              <div className="mt-1 border-t border-border pt-2"><Line label="Total" value={money(inv.total)} strong /></div>
            </div>
          </Section>

          <Section title="Payments and credits">
            <MiniTable empty="Nothing paid or credited yet." rows={[
              ...data.allocations.map((a) => ({ kind: a.kind === "DEPOSIT" ? "Prepaid wallet" : a.receipt_no ? `Receipt ${a.receipt_no}` : humanize(String(a.kind)), detail: a.method ? paymentMethod(String(a.method)) : "", at: (a.received_at ?? a.created_at) as string, amount: a.amount, href: a.receipt_id ? `/finance/receivables/receipts?open=${a.receipt_id}` : null })),
              ...data.creditNotes.map((c) => ({ kind: `Credit note ${c.cn_no ?? ""}`, detail: `${humanize(String(c.status))} · ${c.reason ?? ""}`, at: c.created_at as string ?? c.requested_at as string, amount: c.total, href: null })),
              ...data.writeOffs.map((w) => ({ kind: "Write-off", detail: `${humanize(String(w.status))} · ${w.reason ?? ""}`, at: w.created_at as string, amount: w.amount, href: null })),
            ]} cols={[
              { h: "", c: (r) => r.href ? <Link textOnly href={r.href} className="font-medium text-accent hover:underline">{r.kind}</Link> : <span className="font-medium">{r.kind}</span> },
              { h: "", c: (r) => <span className="text-muted">{r.detail}</span> },
              { h: "", c: (r) => <span className="text-muted">{dateTime(r.at)}</span> },
              { h: "", right: true, c: (r) => money(r.amount) },
            ]} />
          </Section>

          {data.journals.length ? (
            <Section title="Ledger">
              <DocumentJournals journals={data.journals} label="Invoice ledger entries" />
            </Section>
          ) : null}

          <HistoryFold title="History" count={data.timeline.length} latest={newest(data.timeline)}>
            <ol className="relative grid gap-3 border-l border-border pl-5">
              {data.timeline.map((t, i) => (
                <li key={i} className="relative text-[13px]">
                  <span className="absolute -left-[25px] top-1 size-2.5 rounded-full border-2 border-surface bg-accent" />
                  <p className="text-fg"><span className="font-medium">{humanize(t.action.split(".").pop())}</span> <span className="text-muted">by {t.actor_name}</span></p>
                  <p className="text-[12px] text-faint">{dateTime(t.at)}</p>
                </li>
              ))}
            </ol>
          </HistoryFold>
        </div>
      )}
      {inv ? (
        <>
          {can("RECEIPTS_RECORD") ? <ReceiptDialog key={inv.id} open={dialog === "payment"} onClose={() => setDialog(null)} customerId={inv.customerId} invoiceId={inv.id} invoicePayment /> : null}
          <Can any={["BILLING_RUN"]}><DiscardDialog open={dialog === "discard" && can("BILLING_RUN")} onClose={() => setDialog(null)} id={inv.id} onDone={onClose} /></Can>
          <Can any={["CREDIT_NOTE_REQUEST"]}><CreditNoteDialog open={dialog === "credit" && can("CREDIT_NOTE_REQUEST")} onClose={() => setDialog(null)} invoice={inv} /></Can>
          <Can any={["WRITE_OFF_REQUEST"]}><WriteOffDialog open={dialog === "writeoff" && can("WRITE_OFF_REQUEST")} onClose={() => setDialog(null)} invoice={inv} /></Can>
        </>
      ) : null}
    </Sheet>
  );
}

function Amounts({ inv }: { inv: InvoiceDetailData["invoice"] }) {
  const total = toNumber(inv.total) || 1;
  const parts = [
    { label: "Paid", v: toNumber(inv.paidTotal), color: "var(--good)" },
    { label: "Credited", v: toNumber(inv.creditedTotal), color: "var(--violet)" },
    { label: "Written off", v: toNumber(inv.writtenOffTotal), color: "var(--faint)" },
  ];
  return (
    <div className="document-summary grid gap-5">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="document-eyebrow">Outstanding balance</p>
          <p className="document-total">{money(inv.balance)}</p>
        </div>
        <div className="text-right">
          <p className="document-eyebrow">Invoice total</p>
          <p className="text-[17px] font-semibold tabular text-fg">{money(inv.total)}</p>
        </div>
      </div>
      <div className="flex h-2 gap-[2px] overflow-hidden rounded-full bg-surface-3">
        {parts.filter((p) => p.v > 0).map((p) => <span key={p.label} className="h-full rounded-full" style={{ width: `${(p.v / total) * 100}%`, background: p.color }} />)}
      </div>
      <div className="document-summary-footer flex flex-wrap gap-x-5 gap-y-3 text-[12.5px] text-muted">
        {parts.map((p) => (
          <span key={p.label} className="flex items-center gap-1.5"><span className="size-2 rounded-[2px]" style={{ background: p.color }} />{p.label} <span className="font-medium text-fg tabular">{money(p.v)}</span></span>
        ))}
      </div>
    </div>
  );
}

function Line({ label, value, muted, strong }: { label: string; value: string; muted?: boolean; strong?: boolean }) {
  return (
    <div className={`flex justify-between gap-4 ${muted ? "text-muted" : "text-fg"} ${strong ? "text-[15px] font-semibold text-ink" : ""}`}>
      <span>{label}</span><span className="tabular">{value}</span>
    </div>
  );
}

function EvatBadge({ status, reference, error }: { status: string; reference: string | null; error: string | null }) {
  if (status === "SIGNED") return <span className="inline-flex items-center gap-1.5 text-good"><ShieldCheck className="size-4" />Signed <span className="font-mono text-[11.5px] text-muted">{reference}</span></span>;
  if (status === "FAILED") return <span title={error ?? undefined}><Badge tone="bad">Not signed</Badge></span>;
  return <StatusBadge status={status} />;
}

function DiscardDialog({ open, onClose, id, onDone }: { open: boolean; onClose: () => void; id: string; onDone: () => void }) {
  const [reason, setReason] = React.useState("");
  const m = useAction(() => api(`/api/v1/billing/invoices/${id}/discard`, { body: { reason } }), {
    success: "Draft discarded; its deliveries are back on the unbilled list", invalidate: ["/api/v1/billing"],
    onSuccess: () => { onClose(); onDone(); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Discard this draft?" description="Deliveries return to unbilled."
      footer={<><Button onClick={onClose}>Keep it</Button><Button variant="danger" disabled={reason.trim().length < 3} loading={m.isPending} onClick={() => m.mutate(undefined)}>Discard draft</Button></>}>
      <Field label="Why"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Wrong price list; will re-run after correction" autoFocus /></Field>
    </Dialog>
  );
}

export function CreditNoteDialog({ open, onClose, invoice }: { open: boolean; onClose: () => void; invoice: { id: string; invoiceNo: string | null; balance: string; total: string } }) {
  const [kind, setKind] = React.useState<"PARTIAL" | "FULL" | "RETURN">("PARTIAL");
  const [amount, setAmount] = React.useState("");
  const [sku, setSku] = React.useState("");
  const [quantity, setQuantity] = React.useState("");
  const [reason, setReason] = React.useState("");
  const detail = useApi<InvoiceDetailData>(open && kind === "RETURN" ? `/api/v1/billing/invoices/${invoice.id}` : null);
  const products = React.useMemo(() => {
    const by = new Map<string, { sku: string; description: string; uom: string; quantity: number; gross: number }>();
    for (const l of detail.data?.lines ?? []) {
      if (!l.sku) continue;
      const k = String(l.sku);
      const p = by.get(k) ?? { sku: k, description: String(l.description), uom: String(l.uom), quantity: 0, gross: 0 };
      p.quantity += toNumber(l.quantity); p.gross += toNumber(l.line_total);
      by.set(k, p);
    }
    return [...by.values()];
  }, [detail.data]);
  React.useEffect(() => { if (kind === "RETURN" && !sku && products.length) setSku(products[0].sku); }, [kind, sku, products]);
  const product = products.find((p) => p.sku === sku);
  const credit = kind === "FULL" ? toNumber(invoice.total) : kind === "RETURN"
    ? (product && product.quantity > 0 ? Math.round((product.gross * toNumber(quantity) / product.quantity) * 100) / 100 : 0)
    : toNumber(amount);
  const toAccount = Math.max(0, credit - toNumber(invoice.balance));
  const m = useAction(() => api("/api/v1/receivables/credit-notes", { body: {
    invoiceId: invoice.id, kind, reason,
    amount: kind === "PARTIAL" ? amount : null,
    sku: kind === "RETURN" ? sku : null, quantity: kind === "RETURN" ? quantity : null,
  } }), {
    success: "Credit note sent to the sales manager and finance manager", invalidate: ["/api/v1/billing", "/api/v1/receivables", "/api/v1/approvals"],
    onSuccess: () => { onClose(); setAmount(""); setQuantity(""); setReason(""); },
  });
  const ready = reason.trim().length >= 5 && (kind === "FULL" || (kind === "PARTIAL" && toNumber(amount) > 0)
    || (kind === "RETURN" && !!product && toNumber(quantity) > 0 && toNumber(quantity) <= product.quantity));
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Credit note on ${invoice.invoiceNo}`}
      description="The sales manager reviews it, then the finance manager approves it."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} disabled={!ready} onClick={() => m.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4">
        <Field label="Credit">
          <NativeSelect value={kind} onChange={(e) => setKind(e.target.value as "PARTIAL" | "FULL" | "RETURN")}>
            <option value="PARTIAL">Part of the invoice (amount including tax)</option>
            <option value="RETURN">Cement returned to the store, undamaged</option>
            <option value="FULL">The whole invoice ({money(invoice.total)})</option>
          </NativeSelect>
        </Field>
        {kind === "PARTIAL" ? <Field label="Amount, including tax"><MoneyInput id="cn-amount" value={amount} onChange={setAmount} autoFocus /></Field> : null}
        {kind === "RETURN" ? (
          <div className="grid gap-4 sm:grid-cols-[1fr_160px]">
            <Field label="Product">
              <NativeSelect value={sku} onChange={(e) => setSku(e.target.value)} disabled={!products.length}>
                {products.length ? products.map((p) => <option key={p.sku} value={p.sku}>{p.description} ({p.quantity.toLocaleString("en-GH")} {p.uom.toLowerCase()})</option>)
                  : <option value="">{detail.isLoading ? "Loading…" : "No products on this invoice"}</option>}
              </NativeSelect>
            </Field>
            <Field label={product?.uom === "BAG" ? "Bags back" : "Quantity back"}>
              <Input inputMode="decimal" value={quantity} onChange={(e) => setQuantity(e.target.value.replace(/[^0-9.]/g, ""))} className="tabular" />
            </Field>
            <p className="-mt-2 text-[12.5px] text-muted sm:col-span-2">The warehouse confirms the bags are back before they go into stock.</p>
          </div>
        ) : null}
        {credit > 0 ? (
          <div className="rounded-lg border border-border bg-surface-2 px-3 py-2.5 text-[13px]">
            <div className="flex justify-between"><span className="text-muted">Credit</span><span className="font-semibold tabular">{money(credit)}</span></div>
            {toAccount > 0.004 ? <>
              <div className="flex justify-between"><span className="text-muted">Off the invoice</span><span className="tabular">{money(credit - toAccount)}</span></div>
              <div className="flex justify-between"><span className="text-muted">To the distributor&apos;s account</span><span className="tabular">{money(toAccount)}</span></div>
            </> : null}
          </div>
        ) : null}
        <Field label="Reason">
          <Textarea value={reason} onChange={(e) => setReason(e.target.value)}
            placeholder={kind === "RETURN" ? "e.g. Over-ordered for the site; 40 bags brought back sealed" : "e.g. 23 bags torn in transit; distributor kept the cement at a discount"} />
        </Field>
      </div>
    </Dialog>
  );
}

export function WriteOffDialog({ open, onClose, invoice }: { open: boolean; onClose: () => void; invoice: { id: string; invoiceNo: string | null; balance: string } }) {
  const [amount, setAmount] = React.useState("");
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (open) setAmount(toNumber(invoice.balance).toFixed(2)); }, [open, invoice.balance]);
  const m = useAction(() => api("/api/v1/receivables/write-offs", { body: { invoiceId: invoice.id, amount, reason } }), {
    success: "Write-off sent for approval", invalidate: ["/api/v1/billing", "/api/v1/receivables", "/api/v1/approvals"],
    onSuccess: () => { onClose(); setReason(""); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Write off on ${invoice.invoiceNo}`}
      
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} disabled={reason.trim().length < 5 || toNumber(amount) <= 0} onClick={() => m.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4">
        <Field label={`Amount (balance ${money(invoice.balance)})`}><MoneyInput id="wo-amount" value={amount} onChange={setAmount} /></Field>
        <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Haulage charge disputed since delivery; not recoverable" /></Field>
      </div>
    </Dialog>
  );
}

/** The newest entry of a timeline, for the folded history's summary. */
function newest(timeline: { action: string; at: string }[]) {
  const t = timeline.reduce<{ action: string; at: string } | null>((m, x) => (!m || x.at > m.at ? x : m), null);
  return t ? { text: humanize(t.action.split(".").pop()), at: t.at } : null;
}
