"use client";

import { PayablesPanel } from "@/components/payables/presentation";
import type { SettingView } from "@pms/api-client";
import { Badge, Button, Card, cn, dateTime, Field, humanize, Input, NativeSelect, PageHeader, Segmented, Skeleton, StatusBadge, EmptyState, Sheet } from "@pms/ui";
import { Check, ChevronRight, Mail, MessageSquare, RotateCcw, Send, Settings2, ShieldCheck } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MiniTable, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";

type Outbox = { id: string; channel: string; recipient: string; subject: string | null; body: string; relatedType: string | null; status: string; attempts: number; lastError: string | null; createdAt: string; sentAt: string | null;
  template?: string | null; sentVia?: string | null; bouncedAt?: string | null; hasHtml?: boolean };
const GROUPS: Record<string, string> = { company: "Company", billing: "Billing", sales: "Sales and orders", credit: "Credit and wallets", tax: "Tax", payables: "Payables", collections: "Collections", notifications: "Notifications", costing: "Costing", security: "Security", correspondence: "Correspondence" };

export default function SettingsPage() {
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("settings"));
  return (
    <>
      <PageHeader title="Settings" />
      <div className="mb-5"><Segmented value={tab} onChange={setTab} options={[{ value: "settings", label: "Settings" }, { value: "outbox", label: "Messages sent" }, { value: "roles", label: "Roles" }]} /></div>
      {tab === "settings" ? <SettingsForm /> : tab === "outbox" ? <OutboxView /> : <Roles />}
    </>
  );
}

function SettingsForm() {
  const can = useCan();
  const { data, isLoading } = useApi<SettingView[]>("/api/v1/settings");
  const [q, setQ] = React.useState("");
  const groups = new Map<string, SettingView[]>();
  for (const s of (data ?? []).filter((x) => matchesQuery(q, x.label, x.description, x.key, x.group))) groups.set(s.group!, [...(groups.get(s.group!) ?? []), s]);
  if (!can("SETTINGS_EDIT")) return null;
  if (isLoading) return <Skeleton className="h-96" />;
  return (
    <>
    <Toolbar><SearchBox value={q} onChange={setQ} placeholder="Find a setting, e.g. TIN or withholding" /></Toolbar>
    {!groups.size ? <EmptyState title="No setting matches" /> : null}
    <div className="grid gap-4 xl:grid-cols-2">
      {[...groups.entries()].map(([g, items]) => (
        <PayablesPanel key={g} title={GROUPS[g] ?? humanize(g)} icon={g === "payables" ? ShieldCheck : Settings2} description={g === "payables" ? "Matching tolerance and the finance approval handoff." : undefined}>
          <div className="grid gap-5">{items.map((s) => <SettingRow key={s.key} s={s} />)}</div>
        </PayablesPanel>
      ))}
    </div>
    </>
  );
}

function SettingRow({ s }: { s: SettingView }) {
  const [v, setV] = React.useState(s.value ?? "");
  React.useEffect(() => setV(s.value ?? ""), [s.value]);
  const dirty = v !== (s.value ?? "");
  const m = useAction((value: string) => api(`/api/v1/settings/${s.key}`, { method: "PUT", body: { value } }), { success: `${s.label} saved`, invalidate: ["/api/v1/settings"] });
  const control = s.type === "BOOLEAN" ? (
    <button type="button" role="switch" aria-checked={v === "true"} onClick={() => { const n = v === "true" ? "false" : "true"; setV(n); m.mutate(n); }}
      className={cn("relative h-6 w-11 rounded-full transition-colors disabled:opacity-50", v === "true" ? "bg-accent" : "bg-surface-3")}>
      <span className={cn("absolute top-0.5 size-5 rounded-full bg-white shadow transition-[left]", v === "true" ? "left-[22px]" : "left-0.5")} />
    </button>
  ) : s.type === "CHOICE" ? (
    <NativeSelect value={v} onChange={(e) => setV(e.target.value)}>{(s.choices ?? []).map((c) => <option key={c} value={c}>{humanize(c)}</option>)}</NativeSelect>
  ) : (
    <Input value={v} type={s.type === "DATE" ? "date" : "text"} inputMode={s.type === "INTEGER" || s.type === "DECIMAL" ? "decimal" : undefined}
      onChange={(e) => setV(e.target.value)} onKeyDown={(e) => e.key === "Enter" && dirty && m.mutate(v)} className={s.type === "DECIMAL" || s.type === "INTEGER" ? "text-right tabular" : undefined} />
  );
  return (
    <Field hint={s.description || undefined} label={<span title={s.updatedBy ? `Updated by ${s.updatedBy}, ${dateTime(s.updatedAt)}` : undefined} className="flex items-center gap-2">{s.label}{s.value !== s.defaultValue && s.defaultValue ? <Badge tone="accent" dot={false}>changed</Badge> : null}</span>}>
      <div className="flex items-center gap-2">
        <div className="flex-1">{control}</div>
        {s.type !== "BOOLEAN" && dirty ? <>
          <Button size="icon-sm" variant="primary" aria-label="Save" loading={m.isPending} onClick={() => m.mutate(v)}><Check /></Button>
          <Button size="icon-sm" variant="ghost" aria-label="Undo" onClick={() => setV(s.value ?? "")}><RotateCcw /></Button>
        </> : null}
      </div>
    </Field>
  );
}

const KINDS: { value: string; label: string }[] = [
  { value: "", label: "Every kind" }, { value: "invoice", label: "Invoices" }, { value: "receipt", label: "Receipts" },
  { value: "proforma", label: "Pro-forma invoices" }, { value: "statement", label: "Statements" }, { value: "order", label: "Orders" },
  { value: "payment_notice", label: "Payment notices" }, { value: "collection", label: "Payment reminders" },
  { value: "credit_note", label: "Credit notes" }, { value: "wallet", label: "Wallet" }, { value: "registration", label: "Registrations" },
];
const STATES = [
  { value: "", label: "All" }, { value: "PENDING", label: "Waiting" }, { value: "SENT", label: "Sent" }, { value: "FAILED", label: "Failed" },
  { value: "HELD", label: "Held" }, { value: "BOUNCED", label: "Bounced" },
];
const LOG_PAGE = 50;
type Bounced = { address: string; reason: string; outboxId: string | null; bouncedAt: string };

/** Which way an e-mail went out: from a Microsoft 365 mailbox, or through the mail server. */
function route(via: string | null | undefined) {
  if (!via) return null;
  if (via.startsWith("m365:")) return `Microsoft 365 · ${via.slice(5)}`;
  if (via.startsWith("smtp (365")) return "Mail server (365 refused it)";
  return "Mail server";
}

function OutboxView() {
  const can = useCan();
  const [selected, setSelected] = React.useState<Outbox | null>(null);
  const messageTrigger = React.useRef<HTMLButtonElement | null>(null);
  const [status, setStatus] = useQueryState("state", parseAsString.withDefault(""));
  const [kind, setKind] = useQueryState("kind", parseAsString.withDefault(""));
  const [channel, setChannel] = useQueryState("channel", parseAsString.withDefault(""));
  const [q, setQ] = React.useState("");
  const [search, setSearch] = React.useState("");
  const [page, setPage] = React.useState(0);
  React.useEffect(() => { const t = window.setTimeout(() => { setSearch(q.trim()); setPage(0); }, 300); return () => window.clearTimeout(t); }, [q]);
  const { data, isLoading } = useApi<Paged<Outbox>>("/api/v1/notifications/outbox",
    { status, type: kind, channel, q: search, page, size: LOG_PAGE }, { keepPrevious: true, refetchInterval: 30_000 });
  const counts = useApi<Record<string, number>>("/api/v1/notifications/outbox/counts", undefined, { refetchInterval: 60_000 });
  const bounced = useApi<Bounced[]>("/api/v1/notifications/bounced");
  const message = data?.items.find(o => o.id === selected?.id) ?? selected;
  const retry = useAction((id: string) => api(`/api/v1/notifications/outbox/${id}/retry`, { method: "POST" }), { success: "Queued again", invalidate: ["/api/v1/notifications"] });
  const allow = useAction((address: string) => api("/api/v1/notifications/bounced/clear", { body: { address } }),
    { success: "E-mail to this address is allowed again", invalidate: ["/api/v1/notifications"] });
  const canRetry = (o: Outbox) => ["FAILED", "HELD", "BOUNCED"].includes(o.status) && can("SETTINGS_EDIT");
  const total = data?.total ?? 0;
  const pick = (set: (v: string | null) => unknown) => (v: string) => { void set(v || null); setPage(0); };
  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={setQ} placeholder="Recipient or message" />
        <Segmented value={status} onChange={pick(setStatus)} options={STATES.map((s) => ({ value: s.value, label: s.label,
          count: s.value && counts.data?.[s.value] ? counts.data[s.value] : undefined }))} />
        <NativeSelect value={kind} onChange={(e) => pick(setKind)(e.target.value)} className="h-9 w-48" aria-label="Kind of message">
          {KINDS.map((k) => <option key={k.value} value={k.value}>{k.label}</option>)}
        </NativeSelect>
        <NativeSelect value={channel} onChange={(e) => pick(setChannel)(e.target.value)} className="h-9 w-32" aria-label="Channel">
          <option value="">Email and SMS</option><option value="EMAIL">Email</option><option value="SMS">SMS</option>
        </NativeSelect>
      </div>
      {bounced.data?.length ? (
        <Card className="p-4">
          <p className="text-[13px] font-semibold text-ink">Addresses that bounced</p>
          <p className="mt-0.5 text-[12.5px] text-muted">Nothing more goes to these until the address is corrected or allowed again.</p>
          <ul className="mt-3 divide-y divide-border">
            {bounced.data.map((b) => (
              <li key={b.address} className="flex flex-wrap items-center gap-3 py-2 text-[13px]">
                <span className="min-w-0 flex-1"><span className="font-medium text-ink [overflow-wrap:anywhere]">{b.address}</span>
                  <span className="block text-[12px] text-muted [overflow-wrap:anywhere]">{b.reason} · {dateTime(b.bouncedAt)}</span></span>
                {can("SETTINGS_EDIT") ? <Button size="sm" variant="ghost" loading={allow.isPending} onClick={() => allow.mutate(b.address)}><RotateCcw />Allow again</Button> : null}
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
      {isLoading ? <Skeleton className="h-40" /> : !data?.items.length ? (
        <EmptyState icon={<Mail />} title={search || status || kind || channel ? "No messages match" : "No messages yet"} />
      ) : (
        <MiniTable rows={data.items} cols={[
          { h: "To", c: (o) => <div><p className="font-medium [overflow-wrap:anywhere]">{o.recipient}</p><p className="text-[11.5px] text-faint">{o.channel === "EMAIL" ? route(o.sentVia) ?? "Email" : "SMS"}</p></div> },
          { h: "Message", c: (o) => <button type="button" onClick={event => { messageTrigger.current = event.currentTarget; setSelected(o); }} aria-label={`Read message to ${o.recipient}`} aria-haspopup="dialog"
            className="group flex w-full max-w-[520px] items-center gap-3 rounded-lg px-2 py-1 text-left transition-colors hover:bg-accent-soft focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent">
            <span className="min-w-0 flex-1 truncate text-muted group-hover:text-ink">{o.subject ? `${o.subject}: ` : ""}{o.body}</span>
            <ChevronRight aria-hidden="true" className="size-4 shrink-0 text-accent transition-transform group-hover:translate-x-0.5 motion-reduce:transition-none" />
          </button> },
          { h: "When", c: (o) => <span className="text-muted">{dateTime(o.sentAt ?? o.createdAt)}</span> },
          { h: "Status", c: (o) => <span title={o.lastError ?? undefined}><StatusBadge status={o.status} /></span> },
          { h: "", c: (o) => canRetry(o) ? <Button size="sm" variant="ghost" loading={retry.isPending} onClick={() => retry.mutate(o.id)}><Send />Try again</Button> : null },
        ]} />
      )}
      {total > LOG_PAGE ? (
        <div className="flex items-center justify-between gap-2 text-[12.5px] text-muted">
          <Button size="sm" variant="ghost" disabled={page === 0} onClick={() => setPage(page - 1)}>Newer</Button>
          <span>{page * LOG_PAGE + 1}–{Math.min(total, (page + 1) * LOG_PAGE)} of {total.toLocaleString()}</span>
          <Button size="sm" variant="ghost" disabled={(page + 1) * LOG_PAGE >= total} onClick={() => setPage(page + 1)}>Older</Button>
        </div>
      ) : null}
      <Sheet open={!!message} onOpenChange={open => { if (!open) setSelected(null); }} title="Message details" subtitle={message?.channel === "EMAIL" ? "Email" : "SMS"} className="message-sheet" onCloseAutoFocus={event => { event.preventDefault(); messageTrigger.current?.focus(); }}>
        {message ? <div className="grid min-w-0 gap-5">
          <Card className="min-w-0 p-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <span className="flex size-11 items-center justify-center rounded-xl bg-accent-soft text-accent" aria-hidden="true">{message.channel === "EMAIL" ? <Mail className="size-5" /> : <MessageSquare className="size-5" />}</span>
              <StatusBadge status={message.status} />
            </div>
            <p className="mt-4 text-[11px] font-semibold uppercase tracking-wider text-faint">To</p>
            <p className="mt-1 text-[15px] font-semibold text-ink [overflow-wrap:anywhere]">{message.recipient}</p>
            <dl className="mt-5 grid grid-cols-1 gap-4 border-t border-border pt-4 text-[13px] sm:grid-cols-2">
              <div><dt className="text-muted">Created</dt><dd className="mt-1 font-medium text-ink">{dateTime(message.createdAt)}</dd></div>
              <div><dt className="text-muted">Sent</dt><dd className="mt-1 font-medium text-ink">{message.sentAt ? dateTime(message.sentAt) : "Not sent yet"}</dd></div>
              <div><dt className="text-muted">Delivery attempts</dt><dd className="mt-1 font-medium text-ink">{message.attempts}</dd></div>
              {message.channel === "EMAIL" && message.sentVia ? <div><dt className="text-muted">Sent through</dt><dd className="mt-1 font-medium text-ink [overflow-wrap:anywhere]">{route(message.sentVia)}</dd></div> : null}
              {message.bouncedAt ? <div><dt className="text-muted">Bounced</dt><dd className="mt-1 font-medium text-bad">{dateTime(message.bouncedAt)}</dd></div> : null}
              {message.relatedType ? <div><dt className="text-muted">Related to</dt><dd className="mt-1 font-medium text-ink [overflow-wrap:anywhere]">{humanize(message.relatedType)}</dd></div> : null}
            </dl>
          </Card>
          {message.channel === "EMAIL" && message.hasHtml ? (
            <Card className="min-w-0 overflow-hidden p-0">
              <p className="border-b border-border px-5 py-3 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">As the recipient sees it</p>
              <iframe title="The e-mail as sent" className="block h-[560px] w-full border-0 bg-white" sandbox=""
                src={`/api/bff/api/v1/notifications/outbox/${message.id}/html`} />
            </Card>
          ) : null}
          <Card className="min-w-0 p-5">
            <h2 className="border-b border-border pb-4 text-[17px] font-semibold leading-relaxed text-ink [overflow-wrap:anywhere]">{message.subject || "Message"}</h2>
            <div data-testid="message-body" className="pt-4 whitespace-pre-wrap text-[14px] leading-7 text-fg [overflow-wrap:anywhere]">{message.body}</div>
          </Card>
          {message.lastError ? <Card className="min-w-0 p-5"><h2 className="text-[13px] font-semibold text-ink">Delivery issue</h2><p className="mt-2 whitespace-pre-wrap text-[13px] leading-relaxed text-muted [overflow-wrap:anywhere]">{message.lastError}</p></Card> : null}
          {canRetry(message) ? <div className="flex justify-end"><Button loading={retry.isPending} onClick={() => retry.mutate(message.id)}><Send />{message.status === "BOUNCED" ? "Send again (the address was checked)" : "Try again"}</Button></div> : null}
        </div> : null}
      </Sheet>
    </div>
  );
}

function Roles() {
  const me = useMe();
  const { data } = useApi<Record<string, string[]>>("/api/v1/security/roles");
  const roles = Object.keys(data ?? {});
  const perms = [...new Set(Object.values(data ?? {}).flat())].sort();
  return (
    <Card className="overflow-x-auto p-0">
      <p className="px-5 pt-4 text-[13px] text-muted">Your roles are highlighted.</p>
      <table className="mt-3 w-full text-[12.5px]">
        <thead><tr className="border-y border-border bg-surface-2 text-left text-[11px] font-semibold uppercase tracking-[0.06em] text-faint">
          <th className="sticky left-0 bg-surface-2 px-4 py-2">Permission</th>{roles.map((r) => <th key={r} className={cn("px-2 py-2 text-center", me.roles?.includes(r) && "text-accent")}>{humanize(r)}</th>)}
        </tr></thead>
        <tbody>
          {perms.map((p) => (
            <tr key={p} className="border-b border-border">
              <td className="sticky left-0 bg-surface px-4 py-1.5 text-fg">{humanize(p)}</td>
              {roles.map((r) => <td key={r} className={cn("px-2 py-1.5 text-center", me.roles?.includes(r) && "bg-accent-soft/40")}>{data?.[r]?.includes(p) ? <Check className="mx-auto size-4 text-good" /> : <span className="text-border-strong">·</span>}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}
