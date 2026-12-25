"use client";

import { Button, cn, date, Menu } from "@pms/ui";
import { ChevronDown, FileText } from "lucide-react";

/** Invoice statuses that mean it was issued: paid or not, but not a draft, voided or discarded. */
export const ISSUED_INVOICE = ["ISSUED", "PART_PAID", "PAID", "CREDITED", "WRITTEN_OFF"];

export type InvoiceLink = { id: string; invoiceNo: string; invoiceDate: string };

/** One of the order's own invoices as a PDF, checked against the order on the server. */
export const orderInvoicePdf = (base: string, orderId: string, invoiceId: string) =>
  `/api/bff${base}/orders/${orderId}/invoices/${invoiceId}/pdf`;

const open = (href: string) => window.open(href, "_blank", "noopener");

/**
 * The order's document: its pro-forma until the first tax invoice is issued, then the invoice itself,
 * or a short list when trucks were invoiced one by one.
 */
export function OrderDocument({ base, orderId, invoices, proforma, variant = "button" }: {
  base: string; orderId: string; invoices: InvoiceLink[];
  proforma: { href: string; label: string };
  /** "button" for the order page's header, "link" for a row in a table. */
  variant?: "button" | "link";
}) {
  const looks = variant === "button"
    ? "inline-flex h-9 items-center gap-2 rounded-lg border border-border-strong bg-surface px-3.5 text-sm font-medium text-fg hover:bg-surface-3 [&_svg]:size-4"
    : "inline-flex items-center gap-1 whitespace-nowrap text-xs font-medium text-accent hover:underline [&_svg]:size-3.5";
  if (!invoices.length) {
    return <a href={proforma.href} target="_blank" rel="noopener" className={looks}><FileText />{proforma.label}</a>;
  }
  if (invoices.length === 1) {
    const [only] = invoices;
    return (
      <a href={orderInvoicePdf(base, orderId, only.id)} target="_blank" rel="noopener" className={looks} title={only.invoiceNo}>
        <FileText />{variant === "button" ? "Invoice" : "Invoice PDF"}
      </a>
    );
  }
  const trigger = variant === "button"
    ? <Button type="button"><FileText />Invoices<span className="tabular text-muted">{invoices.length}</span><ChevronDown className="opacity-60" /></Button>
    : <button type="button" className={cn(looks, "cursor-pointer")}><FileText />{invoices.length} invoices<ChevronDown className="opacity-60" /></button>;
  return (
    <Menu trigger={trigger} items={invoices.map((i) => ({
      icon: <FileText />,
      label: <span className="flex w-full items-center justify-between gap-4"><span className="font-mono text-[12.5px]">{i.invoiceNo}</span><span className="text-[12px] text-muted">{date(i.invoiceDate)}</span></span>,
      onSelect: () => open(orderInvoicePdf(base, orderId, i.id)),
    }))} />
  );
}
