"use client";

import { matchesQuery, SearchBox } from "@/components/toolbar";
import { cn, compactMoney, date, money, Pagination, paymentMethod, Segmented, StatusBadge, toNumber, tonnes, usePaged } from "@pms/ui";
import { Download, FileText } from "lucide-react";
import * as React from "react";

export type AccountSummary = {
  customer: { id: string; code: string; name: string; accountType: string; termsDays: number };
  balances: { owed: string; overdue: string; open_invoices: number; next_due: string | null; credit: string; creditLimit: string; available: string; reserved?: string; exposure?: string };
  recentInvoices: AccountInvoice[];
  recentReceipts: AccountReceipt[];
  monthly: { month: string; billed: string; tonnes: string }[];
};
export type AccountInvoice = {
  id: string; invoice_no: string; kind: string; invoice_date: string; due_date: string; total: string; settled: string; balance: string; status: string;
  order_ref: string | null; document_id: string | null;
  /** The cement billed, in tonnes (the weighbridge's weight when the truck was weighed), and how many of its trucks were weighed. */
  tonnes?: string | null; trucks?: number; weighed_trucks?: number;
};
export type AccountReceipt = {
  id: string; receipt_no: string; received_at: string; method: string; amount: string; wht_amount: string; vat_withheld_amount: string; settled_amount: string;
  reference: string | null; status: string; document_id: string | null;
  /** The invoices this payment settled and the cement on them, in tonnes. */
  paid_for?: string | null; tonnes?: string | null;
};
export type AccountStatement = {
  from: string; to: string; opening: string; closing: string; overdue: string; credit: string;
  period?: { charges: string; paid: string; wht: string; vatWithheld: string; credited: string };
  lines: { date: string; type: string; docNo: string; description: string; debit: string; credit: string; balance: string }[];
  ageing: { current: string; d30: string; d60: string; d90: string; over90: string };
};

/**
 * A customer's own view of their account, shared by the signed-in portal and the read-only link:
 * what they owe and when, their invoices and payments, and the statement. Written for the customer,
 * not the finance office.
 */
export function AccountView({ summary, invoices, receipts, statement, docBase, statementPdf, onInvoice, activeTab, onTabChange, showPurchasesChart = true }: {
  showPurchasesChart?: boolean;
  summary: AccountSummary;
  invoices: AccountInvoice[];
  receipts?: AccountReceipt[];
  statement?: AccountStatement | null;
  /** Documents are served at docBase + document id. A string, so a server page can pass it. */
  docBase: string;
  statementPdf?: string;
  onInvoice?: (id: string) => void;
  activeTab?: "invoices" | "payments" | "statement";
  onTabChange?: (tab: "invoices" | "payments" | "statement") => void;
}) {
  const [localTab, setLocalTab] = React.useState<string>("invoices");
  const tab = activeTab ?? localTab;
  const setTab = (onTabChange as ((t: string) => void) | undefined) ?? setLocalTab;
  const b = summary.balances;
  const account = summary.customer.accountType === "ACCOUNT";
  const maxBilled = Math.max(...summary.monthly.map((m) => toNumber(m.billed)), 1);

  return (
    <div className="grid gap-6">
      <section className="grid gap-4 sm:grid-cols-3">
        <div className="grid gap-1 rounded-2xl border border-border bg-surface p-5 shadow-card sm:col-span-2">
          <p className="text-[13px] text-muted">{account ? "You owe" : "Your prepaid balance"}</p>
          <p className="text-[clamp(22px,6vw,36px)] font-semibold leading-tight tracking-[-0.02em] text-ink tabular">{money(account ? b.owed : b.credit)}</p>
          {account ? (
            <p className="text-[13.5px] text-muted">
              {toNumber(b.overdue) > 0 ? <span className="font-medium text-bad">{money(b.overdue)} is past due. </span> : "Nothing is past due. "}
              {b.next_due ? `Next payment due ${date(b.next_due)}.` : ""} {b.open_invoices} open invoice{b.open_invoices === 1 ? "" : "s"}.
            </p>
          ) : null}
        </div>
        <div className="grid content-between gap-3 rounded-2xl border border-border bg-surface p-5 shadow-card">
          {account ? (
            <>
              <div><p className="text-[13px] text-muted">Credit available</p><p className={cn("text-[22px] font-semibold tabular", toNumber(b.available) < 0 ? "text-bad" : "text-ink")}>{money(b.available)}</p></div>
              <p className="text-[12.5px] text-muted">Limit {money(b.creditLimit)} · {summary.customer.termsDays}-day terms</p>
            </>
          ) : (
            <><p className="text-[13px] text-muted">Account</p><p className="text-[15px] font-semibold text-ink">Prepaid</p></>
          )}
          {toNumber(b.credit) > 0 && account ? <p className="text-[12.5px] text-violet">{money(b.credit)} paid in advance, applied to your next invoices</p> : null}
        </div>
      </section>

      {showPurchasesChart && summary.monthly.length ? (
        <section className="rounded-2xl border border-border bg-surface p-5 shadow-card">
          <p className="mb-4 text-[13px] font-medium text-muted">What you bought</p>
          <div className="flex h-28 items-end gap-3">
            {summary.monthly.map((m) => (
              <div key={m.month} className="grid flex-1 justify-items-center gap-1.5">
                <span className="text-[11.5px] font-medium tabular text-fg">{compactMoney(m.billed)}</span>
                <div className="w-full max-w-14 rounded-t-md bg-accent/80" style={{ height: `${Math.max(4, (toNumber(m.billed) / maxBilled) * 72)}px` }} title={`${tonnes(m.tonnes)}`} />
                <span className="text-[11.5px] text-faint">{new Date(`${m.month}-15T12:00:00Z`).toLocaleDateString("en-GB", { month: "short", year: "2-digit" })}</span>
              </div>
            ))}
          </div>
        </section>
      ) : null}

      <AccountRecords invoices={invoices} receipts={receipts} statement={statement} docBase={docBase} statementPdf={statementPdf}
        onInvoice={onInvoice} tab={tab} onTabChange={setTab} />
      <p className="text-center text-[12.5px] text-faint">Pay by bank transfer or mobile money and quote your invoice number, or your customer code {summary.customer.code}. Payments show here once received.</p>
    </div>
  );
}

/**
 * The account's records: invoices, payments and the statement, each searchable and paged. `extraTabs` adds the page's
 * own tabs (their content comes as children); `filter` narrows the invoices when a card, month or age is picked.
 */
export function AccountRecords({ invoices, receipts, statement, docBase, statementPdf, onInvoice, tab, onTabChange, extraTabs = [], filter, onClearFilter, children }: {
  invoices: AccountInvoice[];
  receipts?: AccountReceipt[];
  statement?: AccountStatement | null;
  docBase: string;
  statementPdf?: string;
  onInvoice?: (id: string) => void;
  tab: string;
  onTabChange: (tab: string) => void;
  extraTabs?: { value: string; label: string }[];
  filter?: { label: React.ReactNode; test: (i: AccountInvoice) => boolean } | null;
  onClearFilter?: () => void;
  children?: React.ReactNode;
}) {
  const docUrl = (id: string) => `${docBase}${id}`;
  const setTab = onTabChange;
  const [q, setQ] = React.useState("");
  const [which, setWhich] = React.useState<"all" | "open" | "paid">("all");
  const picked = invoices.filter((i) => !filter || filter.test(i));
  const inv = usePaged(picked.filter((i) => (which === "all" || (which === "open" ? toNumber(i.balance) > 0 && i.status !== "VOID" : toNumber(i.balance) <= 0)) && matchesQuery(q, i.invoice_no, i.order_ref, i.status)), 15);
  const pay = usePaged((receipts ?? []).filter((r) => matchesQuery(q, r.receipt_no, r.reference, r.method)), 15);
  const newestStatement = React.useMemo(() => [...(statement?.lines ?? [])].reverse(), [statement?.lines]);
  const st = usePaged(newestStatement, 15);
  const open = invoices.filter((i) => toNumber(i.balance) > 0 && i.status !== "VOID");
  const own = ["invoices", "payments", "statement"].includes(tab);
  return (
    <section className="grid gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Segmented value={tab} onChange={setTab} options={[
            { value: "invoices", label: "Invoices", count: open.length }, ...(receipts ? [{ value: "payments" as const, label: "Payments" }] : []),
            ...(statement ? [{ value: "statement" as const, label: "Statement" }] : []), ...extraTabs,
          ]} />
          {tab === "invoices" || tab === "payments" ? (
            <div className="flex flex-wrap items-center gap-2">
              <SearchBox value={q} onChange={setQ} placeholder={tab === "invoices" ? "Invoice or order number" : "Receipt or reference"} className="sm:w-60" />
              {tab === "invoices" ? <Segmented value={which} onChange={setWhich} options={[{ value: "all", label: "All" }, { value: "open", label: "To pay" }, { value: "paid", label: "Paid" }]} /> : null}
            </div>
          ) : null}
          {tab === "statement" && statementPdf ? <a href={statementPdf} target="_blank" rel="noopener" className="inline-flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-3 text-[13px] font-medium hover:border-border-strong"><Download className="size-4" />Statement PDF</a> : null}
        </div>
        {tab === "invoices" && filter ? (
          <div className="flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
            <span className="min-w-0 flex-1">{filter.label}</span>
            {onClearFilter ? <button type="button" onClick={onClearFilter} className="font-semibold hover:underline">Show all</button> : null}
          </div>
        ) : null}
        {own ? <div className="overflow-x-auto rounded-2xl border border-border bg-surface shadow-card">
          {tab === "invoices" ? (
            <><table className="w-full text-[13.5px]">
              <thead><tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                <th className="px-3 py-2.5">Invoice</th><th className="px-3 py-2.5">Date</th><th className="px-3 py-2.5 text-right">Cement</th><th className="px-3 py-2.5 text-right">Total</th><th className="px-3 py-2.5 text-right">To pay</th><th />
              </tr></thead>
              <tbody>
                {inv.rows.map((i) => {
                  const late = toNumber(i.balance) > 0 && i.due_date && i.due_date.slice(0, 10) < new Date().toISOString().slice(0, 10);
                  return (
                    <tr key={i.id} className={cn("whitespace-nowrap border-b border-border last:border-0", onInvoice && "cursor-pointer hover:bg-surface-2")} onClick={() => onInvoice?.(i.id)}>
                      <td className="px-3 py-2"><p className="font-mono text-[12.5px] text-ink">{i.invoice_no}</p><div className="mt-1"><StatusBadge status={i.status} /></div></td>
                      <td className="px-3 py-2 text-muted"><p>{date(i.invoice_date)}</p>{i.due_date ? <p className={cn("text-[11.5px]", late ? "font-medium text-bad" : "text-faint")}>Due {date(i.due_date)}</p> : null}</td>
                      <td className="px-3 py-2 text-right">{toNumber(i.tonnes) > 0 ? <><p className="tabular text-fg">{cementTonnes(i.tonnes)}</p>{i.trucks ? <p className={cn("text-[11.5px]", i.weighed_trucks === i.trucks ? "text-faint" : "text-warn")}>{weighedNote(i.trucks, i.weighed_trucks ?? 0)}</p> : null}</> : <span className="text-faint">—</span>}</td>
                      <td className="px-3 py-2.5 text-right tabular">{money(i.total)}</td>
                      <td className="px-3 py-2.5 text-right font-semibold tabular">{toNumber(i.balance) > 0 ? money(i.balance) : "—"}</td>
                      <td className="px-2 py-2.5 text-right">{i.document_id ? <a href={docUrl(i.document_id)} target="_blank" rel="noopener" onClick={(e) => e.stopPropagation()} aria-label={`Download ${i.invoice_no}`} className="inline-grid size-8 place-items-center rounded-md text-muted hover:bg-surface-3 hover:text-fg"><FileText className="size-4" /></a> : null}</td>
                    </tr>
                  );
                })}
                {!inv.pager.total ? <tr><td colSpan={6} className="px-4 py-10 text-center text-muted">{invoices.length ? "No invoice matches." : "No invoices yet."}</td></tr> : null}
              </tbody>
            </table>
            <Pagination {...inv.pager} /></>
          ) : tab === "payments" && receipts ? (
            <><table className="w-full text-[13.5px]">
              <thead><tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                <th className="px-4 py-2.5">Receipt</th><th className="px-4 py-2.5">Received</th><th className="px-4 py-2.5">How</th><th className="px-4 py-2.5 text-right">Amount</th><th />
              </tr></thead>
              <tbody>
                {pay.rows.map((r) => (
                  <tr key={r.id} className="whitespace-nowrap border-b border-border last:border-0">
                    <td className="max-w-[15rem] px-4 py-2">
                      <p className="font-mono text-[12.5px] text-ink">{r.receipt_no}{r.status === "REVERSED" ? <StatusBadge status="REVERSED" className="ml-2" /> : null}</p>
                      {r.paid_for ? <p className="truncate text-[11.5px] text-faint" title={r.paid_for}>For {r.paid_for}{toNumber(r.tonnes) > 0 ? ` · ${cementTonnes(r.tonnes)}` : ""}</p>
                        : r.status !== "REVERSED" ? <p className="text-[11.5px] text-faint">Held as credit</p> : null}
                    </td>
                    <td className="px-4 py-2.5 text-muted">{date(r.received_at)}</td>
                    <td className="px-4 py-2.5 text-muted">{paymentMethod(r.method)}{r.reference ? <span className="ml-1 font-mono text-[12px] text-faint">{r.reference}</span> : null}</td>
                    <td className="px-4 py-2.5 text-right tabular"><span className="font-semibold">{money(r.settled_amount)}</span>{toNumber(r.wht_amount) > 0 ? <span className="block text-[11.5px] text-faint">incl. {money(r.wht_amount)} WHT certificate</span> : null}</td>
                    <td className="px-3 py-2.5 text-right">{r.document_id ? <a href={docUrl(r.document_id)} target="_blank" rel="noopener" aria-label={`Download ${r.receipt_no}`} className="inline-grid size-8 place-items-center rounded-md text-muted hover:bg-surface-3 hover:text-fg"><FileText className="size-4" /></a> : null}</td>
                  </tr>
                ))}
                {!receipts.length ? <tr><td colSpan={5} className="px-4 py-10 text-center text-muted">No payments yet.</td></tr> : null}
              </tbody>
            </table>
            <Pagination {...pay.pager} /></>
          ) : statement ? (
            <><table className="w-full text-[13.5px]">
              <thead><tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                <th className="px-4 py-2.5">Date</th><th className="px-4 py-2.5">Document</th><th className="px-4 py-2.5">Details</th><th className="px-4 py-2.5 text-right">Charged</th><th className="px-4 py-2.5 text-right">Paid / credited</th><th className="px-4 py-2.5 text-right">Balance</th>
              </tr></thead>
              <tbody>
                {st.rows.map((l, i) => (
                  <tr key={i} className="border-b border-border last:border-0">
                    <td className="px-4 py-2 text-muted">{date(l.date)}</td>
                    <td className="px-4 py-2 font-mono text-[12.5px]">{l.docNo}</td>
                    <td className="px-4 py-2 text-muted">{l.description}</td>
                    <td className="px-4 py-2 text-right tabular">{toNumber(l.debit) ? money(l.debit, { symbol: false }) : ""}</td>
                    <td className="px-4 py-2 text-right tabular text-good">{toNumber(l.credit) ? money(l.credit, { symbol: false }) : ""}</td>
                    <td className="px-4 py-2 text-right font-medium tabular">{money(l.balance, { symbol: false })}</td>
                  </tr>
                ))}
                {(st.pager.page + 1) * st.pager.pageSize >= st.pager.total ? <tr className="border-b border-border bg-surface-2/60 text-muted"><td className="px-4 py-2" colSpan={5}>Brought forward at {date(statement.from)}</td><td className="px-4 py-2 text-right tabular">{money(statement.opening)}</td></tr> : null}
              </tbody>
              <tfoot><tr className="border-t-2 border-border-strong bg-surface-2 font-semibold text-ink"><td className="px-4 py-3" colSpan={5}>Balance at {date(statement.to)}</td><td className="px-4 py-3 text-right tabular">{money(statement.closing)}</td></tr></tfoot>
            </table>
            <Pagination {...st.pager} /></>
          ) : null}
        </div> : children}
      </section>
  );
}

/** Tonnes of cement on an invoice or payment, e.g. "35.00 t". */
function cementTonnes(v: string | number | null | undefined): string {
  return `${toNumber(v ?? 0).toLocaleString("en-GH", { minimumFractionDigits: 2, maximumFractionDigits: 2 })} t`;
}

/** "Weighed", "1 of 2 trucks weighed" or "Not weighed", for the trucks billed on an invoice. */
function weighedNote(trucks: number, weighed: number): string {
  if (weighed === trucks) return trucks === 1 ? "Weighed" : `${trucks} trucks weighed`;
  return weighed ? `${weighed} of ${trucks} trucks weighed` : "Not weighed";
}
