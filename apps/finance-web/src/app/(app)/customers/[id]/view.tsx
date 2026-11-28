"use client";
import { Can } from "@/components/can";

import type { CustomerView } from "@pms/api-client";
import {
  Badge, Button, Card, CardHeader, compactMoney, date, dateTime, Dialog, Field, humanize, Input, Menu, Meter, money, relative, SegmentedBar,
  Skeleton, StatusBadge, Textarea, toNumber, tonnes,
  Pagination, usePaged,
} from "@pms/ui";
import {
  Ban, Banknote, ChevronLeft, Copy, Ellipsis, FileDown, FileText, Link2, Pencil, Plus, Receipt, ShieldCheck, Trash2, TrendingUp, Undo2, UserPlus,
} from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useParams, useRouter } from "next/navigation";
import * as React from "react";
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { CustomerForm } from "@/components/customer-form";
import { InvoiceSheet } from "@/components/invoice-sheet";
import { MoneyInput } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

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

export default function CustomerPage() {
  const { id } = useParams<{ id: string }>();
  const can = useCan();
  const router = useRouter();
  const { data, isLoading } = useApi<Overview>(`/api/v1/customers/${id}/overview`);
  const view = useApi<CustomerView>(`/api/v1/customers/${id}`);
  const [dialog, setDialog] = React.useState<null | "edit" | "limit" | "link" | "contact" | "hold">(null);
  const [invoice, setInvoice] = React.useState<string | null>(null);
  const openInvoices = usePaged(data?.openInvoices, 10);

  if (isLoading || !data) return <div className="grid gap-4"><Skeleton className="h-16 w-1/2" /><Skeleton className="h-32" /><Skeleton className="h-72" /></div>;
  const c = data.customer;
  const b = data.balances;
  const account = c.account_type === "ACCOUNT";
  const ageing = [
    { label: "Current", value: toNumber(b.current), color: "var(--accent)" },
    { label: "1–30 days", value: toNumber(b.d1_30), color: "var(--age-1)" },
    { label: "31–60 days", value: toNumber(b.d31_60), color: "var(--age-2)" },
    { label: "Over 60", value: toNumber(b.d61_90) + toNumber(b.d90_plus), color: "var(--age-3)" },
  ];

  return (
    <div className="grid gap-6">
      <div>
        <Link href="/customers" className="mb-3 inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg"><ChevronLeft className="size-4" />Distributor accounts</Link>
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div className="min-w-0">
            <p className="mb-1 font-mono text-[12px] text-faint">{c.code}{c.tin ? ` · TIN ${c.tin}` : ""}</p>
            <h1 className="flex flex-wrap items-center gap-2.5 text-[26px] font-semibold leading-tight">
              {c.name}
              <Badge tone={account ? "accent" : "violet"} dot={false}>{account ? `On credit · ${c.terms_days} days` : humanize(c.account_type)}</Badge>
              <StatusBadge status={c.status} />
              {data.holds.length ? <Badge tone="warn">On credit hold</Badge> : null}
            </h1>
            <p className="mt-1 text-[13.5px] text-muted">{humanize(String(c.segment))} · {c.region ?? "—"} · billed {humanize(String(c.billing_policy)).toLowerCase()}</p>
          </div>
          <div className="flex flex-wrap gap-2">
            {can("RECEIPTS_RECORD") ? <Button onClick={() => router.push(`/receivables/receipts?new=1&customer=${id}`)}><Receipt />Record receipt</Button> : null}
            <Button onClick={() => download(`/api/v1/receivables/customers/${id}/statement.pdf`)}><FileDown />Statement</Button>
            <Menu trigger={<Button size="icon" aria-label="More"><Ellipsis /></Button>} items={[
              ...(can("CUSTOMERS_EDIT") ? [{ label: "Edit details", icon: <Pencil />, onSelect: () => setDialog("edit") }] : []),
              ...(account && can("CREDIT_LIMITS_EDIT") ? [{ label: "Change credit limit", icon: <TrendingUp />, onSelect: () => setDialog("limit") }] : []),
              ...(can("CREDIT_CONTROL") && !data.holds.length ? [{ label: "Place on credit hold", icon: <Ban />, onSelect: () => setDialog("hold") }] : []),
              ...(can("CUSTOMERS_EDIT") ? ["separator" as const, { label: "Send account link", icon: <Link2 />, onSelect: () => setDialog("link") }, { label: "Add contact", icon: <UserPlus />, onSelect: () => setDialog("contact") }] : []),
            ]} />
          </div>
        </div>
      </div>

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Figure label={account ? "Owes" : "Wallet balance"} value={money(account ? b.owed : b.credit)}
          sub={account ? (toNumber(b.overdue) > 0 ? <span className="text-bad">{money(b.overdue)} overdue · oldest {b.oldest_days} day{Number(b.oldest_days) === 1 ? "" : "s"}</span> : `${b.open_invoices} open invoices, none overdue`) : "Available to load against"} />
        {account ? (
          <Figure label="Credit available" value={money(b.available)} tone={toNumber(b.available) < 0 ? "bad" : undefined}
            sub={<div className="grid gap-1"><Meter value={b.utilisation == null ? null : toNumber(b.utilisation)} showLabel /><span>limit {money(String(c.credit_limit))} · includes {compactMoney(b.unbilled)} unbilled</span></div>} />
        ) : <Figure label="Reserved for loads" value={money(b.reserved)} sub="Held for trucks being loaded" />}
        <Figure label="Pays in" value={data.averageDaysToPay ? `${toNumber(data.averageDaysToPay).toFixed(0)} days` : "—"} sub="Average, invoice to payment, last 12 months" />
        <Figure label="Credit on account" value={money(b.credit)} tone={toNumber(b.credit) > 0 ? "violet" : undefined}
          sub={toNumber(b.credit) > 0 && account ? <Link href={`/receivables/allocation?customer=${id}`} className="text-accent hover:underline">Apply it to invoices</Link> : "Unapplied payments and deposits"} />
      </div>

      <div className="grid gap-4 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader title="Twelve months" />
          <div className="h-[250px] px-3 pb-4"><Monthly data={data.monthly} /></div>
        </Card>
        <Card>
          <CardHeader title="Ageing" description={account ? `${money(b.owed)} owed` : "Not on credit"} />
          <div className="grid gap-4 px-5 pb-5">
            <SegmentedBar parts={ageing} height={10} />
            {ageing.map((a) => (
              <div key={a.label} className="flex items-center gap-3 text-[13.5px]">
                <span className="size-2.5 rounded-[3px]" style={{ background: a.color }} />
                <span className="flex-1 text-muted">{a.label}</span>
                <span className="font-semibold tabular text-ink">{money(a.value)}</span>
              </div>
            ))}
            {data.holds.map((h) => (
              <div key={h.id} className="rounded-lg border border-warn/30 bg-warn-soft px-3 py-2.5 text-[13px]">
                <p className="font-semibold text-warn">On hold: {humanize(h.reason)}</p>
                <p className="text-fg">{h.note}</p>
                <p className="text-[12px] text-muted">{h.placed_name} · {relative(h.placed_at)} · <Link href="/credit" className="text-accent hover:underline">Credit desk</Link></p>
              </div>
            ))}
          </div>
        </Card>
      </div>

      <div className="grid gap-4 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader title="Open invoices" description={`${data.openInvoices.length} with something owed`} actions={<Link href={`/billing/invoices?q=${c.code}`} className="text-[12.5px] font-medium text-accent hover:underline">All invoices</Link>} />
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
                {!data.openInvoices.length ? <tr><td colSpan={6} className="px-3 py-8 text-center text-muted">Nothing owed.</td></tr> : null}
              </tbody>
            </table>
            <Pagination {...openInvoices.pager} />
          </div>
        </Card>
        <div className="grid h-fit gap-4">
          <Activity items={data.timeline} onInvoice={setInvoice} />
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

function Figure({ label, value, sub, tone }: { label: string; value: string; sub?: React.ReactNode; tone?: "bad" | "violet" }) {
  return (
    <div className="grid gap-1.5 rounded-xl border border-border bg-surface p-4 shadow-card">
      <p className="text-[13px] font-medium text-muted">{label}</p>
      <p className={`text-[24px] font-semibold leading-none tracking-[-0.02em] tabular ${tone === "bad" ? "text-bad" : tone === "violet" ? "text-violet" : "text-ink"}`}>{value}</p>
      {sub ? <div className="text-[12.5px] text-muted">{sub}</div> : null}
    </div>
  );
}

function Monthly({ data }: { data: Overview["monthly"] }) {
  const rows = data.map((m) => ({ m: new Date(`${m.month}-15T12:00:00Z`).toLocaleDateString("en-GB", { month: "short" }), billed: toNumber(m.billed), paid: toNumber(m.paid), t: toNumber(m.tonnes) }));
  return (
    <ResponsiveContainer width="100%" height="100%">
      <BarChart data={rows} barGap={2} margin={{ top: 8, right: 8, left: 4, bottom: 0 }}>
        <CartesianGrid vertical={false} stroke="var(--border)" />
        <XAxis dataKey="m" tickLine={false} axisLine={false} tick={{ fill: "var(--faint)", fontSize: 11 }} />
        <YAxis tickLine={false} axisLine={false} width={52} tick={{ fill: "var(--faint)", fontSize: 11 }} tickFormatter={(v: number) => compactMoney(v, false)} />
        <Tooltip cursor={{ fill: "var(--surface-3)", opacity: 0.6 }} content={({ active, payload, label }) => active && payload?.length ? (
          <div className="rounded-lg border border-border bg-surface px-3 py-2 text-[12px] shadow-pop">
            <p className="mb-1 font-semibold text-ink">{label}</p>
            <p className="tabular text-muted">Billed <span className="font-medium text-fg">{money(payload[0]?.payload.billed)}</span></p>
            <p className="tabular text-muted">Paid <span className="font-medium text-fg">{money(payload[0]?.payload.paid)}</span></p>
            <p className="tabular text-muted">Tonnes <span className="font-medium text-fg">{tonnes(payload[0]?.payload.t)}</span></p>
          </div>
        ) : null} />
        <Bar dataKey="billed" fill="var(--chart-1)" radius={[4, 4, 0, 0]} maxBarSize={18} />
        <Bar dataKey="paid" fill="var(--chart-2)" radius={[4, 4, 0, 0]} maxBarSize={18} />
      </BarChart>
    </ResponsiveContainer>
  );
}

const ICON: Record<string, React.ReactNode> = { INVOICE: <FileText />, RECEIPT: <Banknote />, CREDIT_NOTE: <Undo2 />, HOLD: <Ban /> };

function Activity({ items, onInvoice }: { items: Overview["timeline"]; onInvoice: (id: string) => void }) {
  return (
    <Card>
      <CardHeader title="Recent activity" />
      <ol className="grid max-h-[340px] overflow-y-auto px-3 pb-3 scrollbar-thin">
        {items.slice(0, 20).map((t, i) => (
          <li key={i}>
            <button type="button" onClick={() => t.type === "INVOICE" && onInvoice(t.id)} className="flex w-full items-center gap-3 rounded-lg px-2 py-2 text-left hover:bg-surface-2">
              <span className={`grid size-7 shrink-0 place-items-center rounded-lg [&_svg]:size-3.5 ${t.type === "RECEIPT" ? "bg-good-soft text-good" : t.type === "INVOICE" ? "bg-accent-soft text-accent-ink" : "bg-violet-soft text-violet"}`}>{ICON[t.type] ?? <FileText />}</span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-[13px] text-fg"><span className="font-mono text-[12px]">{t.ref}</span> <span className="text-muted">{humanize(t.detail)}</span></span>
                <span className="block text-[11.5px] text-faint">{dateTime(t.at)}</span>
              </span>
              {t.amount ? <span className="text-[13px] font-medium tabular">{money(t.amount)}</span> : null}
            </button>
          </li>
        ))}
      </ol>
    </Card>
  );
}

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
      <CardHeader title="Account links" description="Read-only access without signing in" actions={<Button size="sm" variant="ghost" onClick={onNew}><Plus />New</Button>} />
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
      description="Anyone with this link can view the account until it expires or is revoked."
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
