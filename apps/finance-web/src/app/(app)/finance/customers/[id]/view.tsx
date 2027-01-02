"use client";
import { Can } from "@/components/can";

import type { CustomerView } from "@pms/api-client";
import {
  Badge, Button, Card, CardHeader, compactMoney, date, Dialog, Field, humanize, Input, Menu, money, relative,
  Skeleton, StatCard, StatGrid, StatusBadge, Textarea, toNumber, tonnes,
  Pagination, usePaged,
} from "@pms/ui";
import {
  Ban, Banknote, Copy, Ellipsis, FileDown, FileText, Link2, Pencil, Plus, Receipt, ShieldCheck, Trash2, TrendingUp, Undo2, UserPlus,
} from "lucide-react";
import { useParams, useRouter } from "next/navigation";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { AccountHeader, ActivityList, type ActivityItem, Breakdown, FilterNote, MonthlyChart, monthName, SPLIT } from "@/components/account/parts";
import { categoryLabel, CustomerForm } from "@/components/customer-form";
import { InvoiceSheet } from "@/components/invoice-sheet";
import { MoneyInput } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { BouncedEmail } from "@/components/bounced-email";

type Overview = {
  customer: Record<string, string | number | boolean | null> & { id: string; code: string; name: string; account_type: string; status: string };
  balances: Record<string, string | number>;
  holds: { id: string; reason: string; note: string | null; placed_name: string; placed_at: string }[];
  monthly: { month: string; billed: string; paid: string; tonnes: string }[];
  averageDaysToPay: string | null;
  openInvoices: { id: string; invoice_no: string; invoice_date: string; due_date: string; total: string; balance: string; status: string; days_overdue: number }[];
  timeline: { type: string; at: string; ref: string | null; amount: string | null; detail: string | null; id: string }[];
};
type Contact = { id: string; name: string; role: string | null; email: string | null; phone: string | null; receivesStatements: boolean };
type PortalLink = { id: string; sent_to: string | null; created_name: string; created_at: string; expires_at: string; revoked_at: string | null; last_opened_at: string | null; open_count: number };

/** Which open invoices a card, an ageing row or a month shows. */
const AGE: Record<string, { label: string; test: (days: number) => boolean }> = {
  overdue: { label: "overdue", test: (d) => d > 0 },
  current: { label: "not yet due", test: (d) => d <= 0 },
  d1_30: { label: "1–30 days late", test: (d) => d >= 1 && d <= 30 },
  d31_60: { label: "31–60 days late", test: (d) => d >= 31 && d <= 60 },
  d60: { label: "over 60 days late", test: (d) => d > 60 },
};

export default function CustomerPage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const router = useRouter();
  const { data, isLoading } = useApi<Overview>(`/api/v1/customers/${id}/overview`);
  const view = useApi<CustomerView>(`/api/v1/customers/${id}`);
  const [dialog, setDialog] = React.useState<null | "edit" | "limit" | "link" | "contact" | "hold">(null);
  const [invoice, setInvoice] = React.useState<string | null>(null);
  const [age, setAge] = React.useState<string | null>(null);
  const [month, setMonth] = React.useState<string | null>(null);
  const shown = React.useMemo(() => (data?.openInvoices ?? []).filter((i) =>
    (!age || AGE[age].test(i.days_overdue)) && (!month || i.invoice_date.slice(0, 7) === month)), [data?.openInvoices, age, month]);
  const openInvoices = usePaged(shown, 10);
  const table = React.useRef<HTMLDivElement>(null);
  const focus = () => requestAnimationFrame(() => table.current?.scrollIntoView({ behavior: "smooth", block: "nearest" }));

  if (isLoading || !data) return <div className="grid gap-4"><Skeleton className="h-16 w-1/2" /><Skeleton className="h-32" /><Skeleton className="h-72" /></div>;
  const c = data.customer;
  const b = data.balances;
  const account = c.account_type === "ACCOUNT";
  const overdue = toNumber(b.overdue);
  const ageing = [
    { key: "current", label: "Current", value: toNumber(b.current), color: "var(--accent)" },
    { key: "d1_30", label: "1–30 days", value: toNumber(b.d1_30), color: "var(--age-1)" },
    { key: "d31_60", label: "31–60 days", value: toNumber(b.d31_60), color: "var(--age-2)" },
    { key: "d60", label: "Over 60", value: toNumber(b.d61_90) + toNumber(b.d90_plus), color: "var(--age-3)" },
  ];
  const pickAge = (k: string | null) => { setAge(k); if (k) focus(); };
  const activity: ActivityItem[] = data.timeline.map((t, i) => ({
    key: `${t.type}-${t.id}-${i}`, at: t.at, icon: ICON[t.type] ?? <FileText />,
    tone: t.type === "RECEIPT" ? "good" : t.type === "INVOICE" ? "accent" : t.type === "HOLD" ? "warn" : "violet",
    title: <><span className="font-mono text-[12px]">{t.ref}</span> <span className="text-muted">{humanize(t.detail)}</span></>,
    amount: t.amount ? money(t.amount) : null,
    onClick: t.type === "INVOICE" ? () => setInvoice(t.id) : undefined,
  }));

  return (
    <div className="grid gap-6">
      <AccountHeader back={{ href: "/finance/customers", label: "Customers" }} code={`${c.code}${c.tin ? ` · TIN ${c.tin}` : ""}`} title={c.name}
        badges={<>
          <Badge tone={account ? "accent" : "violet"} dot={false}>{account ? `On credit · ${c.terms_days} days` : humanize(c.account_type)}</Badge>
          <StatusBadge status={c.status} />
          {data.holds.length ? <Badge tone="warn">On credit hold</Badge> : null}
        </>}
        subtitle={[view.data?.tradeName ? `Trading as ${view.data.tradeName}` : null, view.data?.category ? categoryLabel(view.data.category) : humanize(String(c.segment)),
          c.region ?? "—", view.data?.taxClass === "EXEMPT" ? "VAT exempt" : view.data?.taxClass === "ZERO_RATED" ? "zero-rated" : null,
          view.data?.whtAgent ? "withholds tax" : null,
          ["DAILY","WEEKLY","MONTHLY"].includes(String(c.billing_policy)) ? `${humanize(String(c.billing_policy)).toLowerCase()} statement` : "invoiced per truck"].filter(Boolean).join(" · ")}>
        {can("RECEIPTS_RECORD") ? <Button onClick={() => router.push(`/finance/receivables/receipts?new=1&customer=${id}`)}><Receipt />Record receipt</Button> : null}
        <Button onClick={() => download(`/api/v1/receivables/customers/${id}/statement.pdf`)}><FileDown />Statement</Button>
        <Menu trigger={<Button size="icon" aria-label="More"><Ellipsis /></Button>} items={[
          ...(can("CUSTOMERS_EDIT") ? [{ label: "Edit details", icon: <Pencil />, onSelect: () => setDialog("edit") }] : []),
          ...(account && can("CREDIT_LIMITS_EDIT") ? [{ label: "Change credit limit", icon: <TrendingUp />, onSelect: () => setDialog("limit") }] : []),
          ...(can("CREDIT_CONTROL") && !data.holds.length ? [{ label: "Place on credit hold", icon: <Ban />, onSelect: () => setDialog("hold") }] : []),
          ...(can("CUSTOMERS_EDIT") ? ["separator" as const, { label: "Send account link", icon: <Link2 />, onSelect: () => setDialog("link") }, { label: "Add contact", icon: <UserPlus />, onSelect: () => setDialog("contact") }] : []),
        ]} />
      </AccountHeader>

      {view.data?.status === "PENDING" ? <PendingApproval customer={view.data} /> : null}
      <BouncedEmail email={c.email as string | null} />

      <StatGrid>
        <StatCard label={account ? "Owes" : "Wallet balance"} value={toNumber(account ? b.owed : b.credit)} money
          onClick={account && overdue > 0 ? () => pickAge(age === "overdue" ? null : "overdue") : undefined} active={age === "overdue"}
          sub={account ? (overdue > 0 ? <span className="text-bad">{money(b.overdue)} overdue · oldest {b.oldest_days} day{Number(b.oldest_days) === 1 ? "" : "s"}</span> : `${b.open_invoices} open invoices, none overdue`) : "Available to load against"} />
        {account ? (
          <StatCard label="Credit available" value={toNumber(b.available)} money tone={toNumber(b.available) < 0 ? "bad" : undefined}
            meter={b.utilisation == null ? null : toNumber(b.utilisation)}
            sub={`limit ${money(String(c.credit_limit))} · includes ${compactMoney(b.unbilled)} unbilled`} />
        ) : <StatCard label="Reserved for loads" value={toNumber(b.reserved)} money sub="Held for trucks being loaded" />}
        <StatCard label="Pays in" value={data.averageDaysToPay ? Math.round(toNumber(data.averageDaysToPay)) : null} suffix="days" sub="Average, invoice to payment, last 12 months" />
        <StatCard label="Credit on account" value={toNumber(b.credit)} money tone={toNumber(b.credit) > 0 ? "violet" : undefined}
          href={toNumber(b.credit) > 0 && account ? `/finance/receivables/allocation?customer=${id}` : undefined} onNavigate={(h) => router.push(h)}
          sub={toNumber(b.credit) > 0 && account ? <span className="text-accent">Apply it to invoices</span> : "Unapplied payments and deposits"} />
      </StatGrid>

      <div className={SPLIT}>
        <Card>
          <CardHeader title="Twelve months" />
          <MonthlyChart rows={data.monthly.map((m) => ({ month: m.month, billed: toNumber(m.billed), paid: toNumber(m.paid), tonnes: toNumber(m.tonnes) }))}
            series={[{ key: "billed", label: "Billed", color: "var(--chart-1)" }, { key: "paid", label: "Paid", color: "var(--chart-2)" }]}
            format={(v) => money(v)} axisFormat={(v) => compactMoney(v, false)} extra={[{ key: "tonnes", label: "Tonnes", format: (v) => tonnes(v) }]}
            onMonth={(m) => { setMonth(month === m ? null : m); focus(); }} picked={month} />
        </Card>
        <Card>
          <CardHeader title="Ageing" />
          <Breakdown parts={ageing} format={(v) => money(v)} onPick={pickAge} picked={age}>
            {data.holds.map((h) => (
              <div key={h.id} className="rounded-lg border border-warn/30 bg-warn-soft px-3 py-2.5 text-[13px]">
                <p className="font-semibold text-warn">On hold: {humanize(h.reason)}</p>
                <p className="text-fg">{h.note}</p>
                <p className="text-[12px] text-muted">{h.placed_name} · {relative(h.placed_at)} · <Link href="/finance/credit" className="text-accent hover:underline">Credit desk</Link></p>
              </div>
            ))}
          </Breakdown>
        </Card>
      </div>

      <div className={SPLIT}>
        <div ref={table} className="min-w-0 scroll-mt-20"><Card>
          <CardHeader title="Open invoices" actions={<Link href={`/finance/billing/invoices?q=${c.code}`} className="text-[12.5px] font-medium text-accent hover:underline">All invoices</Link>} />
          {age || month ? (
            <FilterNote onClear={() => { setAge(null); setMonth(null); }}>
              {shown.length} invoice{shown.length === 1 ? "" : "s"}{age ? ` ${AGE[age].label}` : ""}{month ? ` from ${monthName(month, true)}` : ""} · {money(shown.reduce((s, i) => s + toNumber(i.balance), 0))}
            </FilterNote>
          ) : null}
          <div className="overflow-x-auto px-2 pb-2">
            <table className="w-full text-[13px]">
              <thead><tr className="text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                <th className="px-3 py-2">Invoice</th><th className="px-3 py-2">Date</th><th className="px-3 py-2">Due</th><th className="px-3 py-2">Status</th><th className="px-3 py-2 text-right">Total</th><th className="px-3 py-2 text-right">Balance</th>
              </tr></thead>
              <tbody>
                {openInvoices.rows.map((i) => (
                  <tr key={i.id} onClick={() => setInvoice(i.id)} className="cursor-pointer whitespace-nowrap border-t border-border hover:bg-surface-2">
                    <td className="px-3 py-2 font-mono text-[12.5px] text-ink">{i.invoice_no}</td>
                    <td className="px-3 py-2 text-muted">{date(i.invoice_date)}</td>
                    <td className={`px-3 py-2 ${i.days_overdue > 0 ? "font-medium text-bad" : "text-muted"}`}>{date(i.due_date)}{i.days_overdue > 0 ? ` · ${i.days_overdue}d` : ""}</td>
                    <td className="px-3 py-2"><StatusBadge status={i.status} /></td>
                    <td className="px-3 py-2 text-right tabular">{money(i.total)}</td>
                    <td className="px-3 py-2 text-right font-semibold tabular">{money(i.balance)}</td>
                  </tr>
                ))}
                {!shown.length ? <tr><td colSpan={6} className="px-3 py-8 text-center text-muted">{data.openInvoices.length ? "No open invoice matches." : "Nothing owed."}</td></tr> : null}
              </tbody>
            </table>
            <Pagination {...openInvoices.pager} />
          </div>
        </Card></div>
        <div className="grid h-fit gap-4">
          <ActivityList items={activity} />
          <Contacts id={id} />
          {can("CUSTOMERS_EDIT") ? <PortalLinks id={id} onNew={() => setDialog("link")} /> : null}
        </div>
      </div>

      <InvoiceSheet id={invoice} onClose={() => setInvoice(null)} />
      <Can any={["CUSTOMERS_EDIT"]}><CustomerForm open={dialog === "edit"} onClose={() => setDialog(null)} customer={view.data} /></Can>
      <Can any={["CREDIT_LIMITS_EDIT"]}><LimitDialog open={dialog === "limit"} onClose={() => setDialog(null)} id={id} current={String(c.credit_limit)} /></Can>
      <Can any={["CUSTOMERS_EDIT"]}><LinkDialog open={dialog === "link"} onClose={() => setDialog(null)} id={id} email={c.email as string | null} /></Can>
      <Can any={["CUSTOMERS_EDIT"]}><ContactDialog open={dialog === "contact"} onClose={() => setDialog(null)} id={id} /></Can>
      <Can any={["CREDIT_CONTROL"]}><HoldDialog open={dialog === "hold"} onClose={() => setDialog(null)} id={id} name={c.name} /></Can>
    </div>
  );
}

const ICON: Record<string, React.ReactNode> = { INVOICE: <FileText />, RECEIPT: <Banknote />, CREDIT_NOTE: <Undo2 />, HOLD: <Ban /> };

function Contacts({ id }: { id: string }) {
  const can = useCan();
  const { data } = useApi<Contact[]>(`/api/v1/customers/${id}/contacts`);
  const remove = useAction((cid: string) => api(`/api/v1/customers/${id}/contacts/${cid}`, { method: "DELETE" }), { success: "Contact removed", invalidate: [`/api/v1/customers/${id}`] });
  if (!data?.length) return null;
  return (
    <Card>
      <CardHeader title="Contacts" />
      <div className="grid gap-1 px-3 pb-3">
        {data.map((k) => (
          <div key={k.id} className="group flex items-start gap-3 rounded-lg px-2 py-2 text-[13px]">
            <div className="min-w-0 flex-1">
              <p className="font-medium text-fg">{k.name} {k.receivesStatements ? <Badge tone="accent" dot={false} className="ml-1">Statements</Badge> : null}</p>
              <p className="text-[12px] text-muted">{[k.role, k.phone, k.email].filter(Boolean).join(" · ")}</p>
            </div>
            {can("CUSTOMERS_EDIT") ? <button type="button" aria-label={`Remove ${k.name}`} onClick={() => remove.mutate(k.id)} className="rounded p-1 text-faint opacity-0 hover:text-bad group-hover:opacity-100"><Trash2 className="size-3.5" /></button> : null}
          </div>
        ))}
      </div>
    </Card>
  );
}

function PortalLinks({ id, onNew }: { id: string; onNew: () => void }) {
  const { data } = useApi<PortalLink[]>(`/api/v1/customers/${id}/portal-links`);
  const revoke = useAction((lid: string) => api(`/api/v1/customers/${id}/portal-links/${lid}/revoke`, { method: "POST" }), { success: "Link revoked", invalidate: [`/api/v1/customers/${id}/portal-links`] });
  const live = (data ?? []).filter((l) => !l.revoked_at && new Date(l.expires_at) > new Date());
  return (
    <Card>
      <CardHeader title="Account links" actions={<Button size="sm" variant="ghost" onClick={onNew}><Plus />New</Button>} />
      <div className="grid gap-1 px-3 pb-3 text-[13px]">
        {!live.length ? <p className="px-2 pb-2 text-muted">No link is active.</p> : live.map((l) => (
          <div key={l.id} className="flex items-center gap-3 rounded-lg px-2 py-2">
            <ShieldCheck className="size-4 text-good" />
            <div className="min-w-0 flex-1"><p className="truncate text-fg">{l.sent_to ?? "Shared manually"}</p><p className="text-[11.5px] text-faint">expires {date(l.expires_at)}{l.last_opened_at ? ` · opened ${l.open_count} times, last ${relative(l.last_opened_at)}` : " · not opened yet"}</p></div>
            <Button size="sm" variant="ghost" onClick={() => revoke.mutate(l.id)}>Revoke</Button>
          </div>
        ))}
      </div>
    </Card>
  );
}

function LimitDialog({ open, onClose, id, current }: { open: boolean; onClose: () => void; id: string; current: string }) {
  const [limit, setLimit] = React.useState("");
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (open) setLimit(toNumber(current).toFixed(2)); }, [open, current]);
  const up = toNumber(limit) > toNumber(current);
  const m = useAction(() => api<{ status: string }>(`/api/v1/customers/${id}/credit-limit`, { body: { creditLimit: toNumber(limit).toFixed(2), reason } }), {
    success: (r) => r.status === "APPLIED" ? "Credit limit lowered" : "Increase sent for approval",
    invalidate: [`/api/v1/customers/${id}`, "/api/v1/credit", "/api/v1/approvals"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Change credit limit" description={`Current limit: ${money(current)}`}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={reason.trim().length < 5 || toNumber(limit) === toNumber(current)} loading={m.isPending} onClick={() => m.mutate(undefined)}>{up ? "Send for approval" : "Lower limit"}</Button></>}>
      <div className="grid gap-4">
        <Field label="New limit"><MoneyInput id="cl" value={limit} onChange={setLimit} autoFocus /></Field>
        <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} placeholder={up ? "e.g. Signed a 12-month supply contract; pays within terms" : "e.g. Two cheques returned this quarter"} /></Field>
      </div>
    </Dialog>
  );
}

function LinkDialog({ open, onClose, id, email }: { open: boolean; onClose: () => void; id: string; email: string | null }) {
  const [sentTo, setSentTo] = React.useState("");
  const [days, setDays] = React.useState("30");
  const [url, setUrl] = React.useState<string | null>(null);
  React.useEffect(() => { if (open) { setSentTo(email ?? ""); setUrl(null); } }, [open, email]);
  const m = useAction(() => api<{ url: string }>(`/api/v1/customers/${id}/portal-links`, { body: { sentTo: sentTo || null, days: Number(days) } }), {
    invalidate: [`/api/v1/customers/${id}/portal-links`], onSuccess: (r) => setUrl(r.url),
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Send a read-only account link"
      description="Anyone with the link can view it until it expires."
      footer={url ? <Button variant="primary" onClick={onClose}>Done</Button> : <><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}>Create link</Button></>}>
      {url ? (
        <div className="grid gap-3">
          <p className="text-[13px] text-muted">Copy it now; it is shown only once.</p>
          <div className="flex gap-2">
            <Input readOnly value={url} className="font-mono text-[12px]" onFocus={(e) => e.target.select()} />
            <Button onClick={() => { navigator.clipboard.writeText(url); }}><Copy />Copy</Button>
          </div>
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-[1fr_140px]">
          <Field label="Sent to"><Input value={sentTo} onChange={(e) => setSentTo(e.target.value)} placeholder="accounts@distributor.com.gh" /></Field>
          <Field label="Valid for"><select value={days} onChange={(e) => setDays(e.target.value)} className="h-10 w-full rounded-lg border border-border bg-surface px-3 text-[14px]">
            {["7", "30", "90"].map((d) => <option key={d} value={d}>{d} days</option>)}
          </select></Field>
        </div>
      )}
    </Dialog>
  );
}

function ContactDialog({ open, onClose, id }: { open: boolean; onClose: () => void; id: string }) {
  const [f, setF] = React.useState({ name: "", role: "", email: "", phone: "+233 ", receivesStatements: true });
  const m = useAction(() => api(`/api/v1/customers/${id}/contacts`, { body: { ...f, phone: f.phone.trim() === "+233" ? null : f.phone } }), {
    success: "Contact added", invalidate: [`/api/v1/customers/${id}`], onSuccess: () => { onClose(); setF({ name: "", role: "", email: "", phone: "+233 ", receivesStatements: true }); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Add a contact"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={f.name.trim().length < 2} loading={m.isPending} onClick={() => m.mutate(undefined)}>Add contact</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name"><Input autoFocus value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
        <Field label="Role"><Input value={f.role} onChange={(e) => setF({ ...f, role: e.target.value })} placeholder="Accounts payable" /></Field>
        <Field label="Phone"><Input value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} /></Field>
        <Field label="Email"><Input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
        <label className="flex items-center gap-2 text-[13.5px] sm:col-span-2"><input type="checkbox" checked={f.receivesStatements} onChange={(e) => setF({ ...f, receivesStatements: e.target.checked })} className="size-4 accent-[var(--accent)]" />Sends monthly statements and reminders here</label>
      </div>
    </Dialog>
  );
}

function HoldDialog({ open, onClose, id, name }: { open: boolean; onClose: () => void; id: string; name: string }) {
  const [note, setNote] = React.useState("");
  const m = useAction(() => api("/api/v1/credit/holds", { body: { customerId: id, note } }), {
    success: `${name} is on credit hold`, invalidate: ["/api/v1/customers", "/api/v1/credit"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Hold ${name}?`} description="Blocks new credit loads. Cash and prepaid loads remain available."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={note.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Place hold</Button></>}>
      <Field label="Why"><Textarea autoFocus value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Cheque returned; waiting for replacement" /></Field>
    </Dialog>
  );
}

/** A new customer waits for the sales manager's review and the finance manager's approval; after a rejection it can be sent again. */
function PendingApproval({ customer }: { customer: CustomerView }) {
  const can = useCan();
  const resubmit = useAction(() => api<CustomerView>(`/api/v1/customers/${customer.id}/submit`, { method: "POST" }), {
    success: "Sent for approval again", invalidate: ["/api/v1/customers", "/api/v1/approvals"],
  });
  const waiting = !!customer.approvalRequestId;
  return (
    <div className="flex flex-wrap items-center gap-3 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-[13.5px]">
      <div className="min-w-0 flex-1">
        <p className="font-semibold text-warn">{waiting ? "Waiting for approval" : "Approval declined"}</p>
        <p className="text-fg">{waiting
          ? "The sales manager reviews it and the finance manager approves its tax set-up and credit limit. It can't order or be invoiced until then."
          : "Correct the details, then send it again."}</p>
      </div>
      {waiting ? <Link href="/finance/approvals" className="text-[12.5px] font-medium text-accent hover:underline">Approvals</Link>
        : can("CUSTOMERS_EDIT") ? <Button variant="primary" loading={resubmit.isPending} onClick={() => resubmit.mutate(undefined)}>Send for approval again</Button> : null}
    </div>
  );
}
