"use client";
import { Can } from "@/components/can";

import {
  Badge, Button, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, humanize, Input, money, NativeSelect, PageHeader,
  relative, Segmented, Sheet, StatCard, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import { BellRing, CalendarClock, Coins, Handshake, MessageSquare, Phone, UserCheck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MoneyInput, today, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";

type Work = {
  id: string; code: string; name: string; phone: string | null; email: string | null; segment: string; overdue: string; oldest_days: number;
  invoices: number; collector_name: string | null; collector_id: string | null; last_note: string | null; last_contact: string | null;
  next_follow_up: string | null; open_promise: string | null; priority: number;
};
type Promise_ = { id: string; customer_id: string; customer_name: string; invoice_no: string | null; amount: string; promised_date: string; status: string; note: string | null; created_name: string; created_at: string };
type Policy = { id: string; name: string; days_after_due: number; channel: string; message: string; active: boolean };
type Note = { id: string; kind: string; body: string; follow_up_on: string | null; created_name: string; created_at: string };

export default function CollectionsPage() {
  const can = useCan();
  const me = useMe();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("worklist"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [promiseStatus, setPromiseStatus] = useQueryState("promise", parseAsString.withDefault(""));
  const [mine, setMine] = React.useState(false);
  const work = useApi<Work[]>("/api/v1/collections/worklist", { mine: mine || undefined });
  const promises = useApi<Promise_[]>("/api/v1/collections/promises");
  const policies = useApi<Policy[]>(tab === "reminders" ? "/api/v1/collections/policies" : null);
  const [note, setNote] = React.useState<Work | null>(null);
  const [promise, setPromise] = React.useState<Work | null>(null);
  const [history, setHistory] = React.useState<Work | null>(null);
  const [editing, setEditing] = React.useState<Policy | null>(null);

  const assign = useAction((w: Work) => api(`/api/v1/collections/customers/${w.id}/collector`, { method: "PUT", body: { collectorId: me.id, collectorName: me.name } }), {
    success: (_, w) => `${w.name} is on your list`, invalidate: ["/api/v1/collections"],
  });
  const run = useAction(() => api<Record<string, number>>("/api/v1/collections/reminders/run", { method: "POST" }), {
    success: (r) => `Reminders queued: ${r.queued ?? r.sent ?? 0}`, invalidate: ["/api/v1/collections", "/api/v1/notifications"],
  });

  const rows = work.data ?? [];
  const overdue = rows.reduce((s, r) => s + toNumber(r.overdue), 0);
  const open = (promises.data ?? []).filter((p) => p.status === "OPEN");
  const dueToday = rows.filter((r) => r.next_follow_up && r.next_follow_up.slice(0, 10) <= today()).length;

  const columns = React.useMemo<ColumnDef<Work, unknown>[]>(() => [
    { accessorKey: "name", header: "Distributor", cell: ({ row: { original: r } }) => (
      <div className="min-w-0"><Link textOnly href={`/customers/${r.id}`} onClick={(e) => e.stopPropagation()} className="block truncate font-medium text-fg hover:text-accent">{r.name}</Link>
        <p className="text-[11.5px] text-faint">{r.phone ?? r.email ?? r.code}</p></div>
    ) },
    { accessorKey: "overdue", header: "Overdue", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <div className="text-right"><p className="font-semibold tabular text-bad">{money(r.overdue)}</p><p className="text-[11.5px] text-faint">{r.invoices} inv · oldest {r.oldest_days}d</p></div>
    ), sortingFn: (a, b) => toNumber(a.original.overdue) - toNumber(b.original.overdue) },
    { id: "last", header: "Last contact", cell: ({ row: { original: r } }) => r.last_contact
      ? <div className="max-w-[260px]"><p className="truncate text-fg" title={r.last_note ?? ""}>{r.last_note}</p><p className="text-[11.5px] text-faint">{relative(r.last_contact)}</p></div>
      : <span className="text-[12.5px] text-warn">Not contacted</span> },
    { id: "next", header: "Next", cell: ({ row: { original: r } }) => r.open_promise
      ? <Badge tone="accent">Promised {money(r.open_promise)}</Badge>
      : r.next_follow_up ? <span className={r.next_follow_up.slice(0, 10) <= today() ? "font-medium text-warn" : "text-muted"}>Follow up {date(r.next_follow_up)}</span> : <span className="text-faint">—</span> },
    { accessorKey: "collector_name", header: "Collector", cell: ({ row: { original: r } }) => r.collector_name
      ? <span className="text-fg">{r.collector_name}</span>
      : can("COLLECTIONS_WORK") ? <Button size="sm" variant="ghost" onClick={(e) => { e.stopPropagation(); assign.mutate(r); }}><UserCheck />Take it</Button> : <span className="text-faint">—</span> },
    { id: "act", header: "", cell: ({ row: { original: r } }) => can("COLLECTIONS_WORK") ? (
      <div className="flex justify-end gap-1">
        <Button size="sm" variant="soft" onClick={(e) => { e.stopPropagation(); setNote(r); }}><Phone />Log</Button>
        <Button size="sm" variant="ghost" onClick={(e) => { e.stopPropagation(); setPromise(r); }}><Handshake />Promise</Button>
      </div>
    ) : null },
  ], [can, assign]);

  return (
    <>
      <PageHeader title="Collections"
        actions={can("COLLECTIONS_WORK") ? <Button onClick={() => run.mutate(undefined)} loading={run.isPending}><BellRing />Send due reminders</Button> : null} />
      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Overdue" icon={<Coins />} prefix="GH₵" value={overdue} sub={`${rows.length} customers`} />
        <StatCard label="Promised" icon={<Handshake />} prefix="GH₵" value={open.reduce((s, p) => s + toNumber(p.amount), 0)} sub={`${open.length} open promises`} href="#" onNavigate={() => setTab("promises")} />
        <StatCard label="Follow-ups due" icon={<CalendarClock />} value={dueToday} sub="today or earlier" />
        <StatCard label="Not yet contacted" icon={<MessageSquare />} value={rows.filter((r) => !r.last_contact).length} sub="overdue with no note" />
      </div>
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        {tab !== "reminders" ? <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Distributor, phone, collector or note" /> : null}
        <Segmented value={tab} onChange={setTab} options={[{ value: "worklist", label: "Worklist" }, { value: "promises", label: "Promises", count: open.length }, { value: "reminders", label: "Reminder rules" }]} />
        {tab === "promises" ? <Segmented value={promiseStatus} onChange={(v) => setPromiseStatus(v || null)} options={[{ value: "", label: "All" }, { value: "OPEN", label: "Open" }, { value: "KEPT", label: "Kept" }, { value: "BROKEN", label: "Broken" }]} /> : null}
        {tab === "worklist" ? <Segmented value={mine ? "mine" : "all"} onChange={(v) => setMine(v === "mine")} options={[{ value: "all", label: "Everyone's" }, { value: "mine", label: "Mine" }]} /> : null}
      </div>

      {tab === "worklist" ? (
        <DataTable columns={columns} data={rows.filter((r) => matchesQuery(q, r.name, r.code, r.phone, r.email, r.collector_name, r.last_note))} loading={work.isLoading} getRowId={(r) => r.id} onRowClick={setHistory}
          empty={<EmptyState icon={<Coins />} title="Nothing overdue" description="Every distributor is within terms." />} />
      ) : null}
      {tab === "promises" ? (
        <DataTable data={(promises.data ?? []).filter((p) => (!promiseStatus || p.status === promiseStatus) && matchesQuery(q, p.customer_name, p.invoice_no, p.note, p.created_name))} loading={promises.isLoading} getRowId={(r) => r.id} columns={[
          { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: p } }) => <Link textOnly href={`/customers/${p.customer_id}`} className="font-medium text-fg hover:text-accent">{p.customer_name}</Link> },
          { accessorKey: "promised_date", header: "Promised for", cell: ({ row: { original: p } }) => <span className={p.status === "OPEN" && p.promised_date.slice(0, 10) < today() ? "font-medium text-bad" : "text-fg"}>{date(p.promised_date)}</span> },
          { accessorKey: "note", header: "Note", cell: ({ row: { original: p } }) => <span className="text-muted">{p.invoice_no ? `${p.invoice_no} · ` : ""}{p.note}</span> },
          { accessorKey: "created_name", header: "Taken by", cell: ({ row: { original: p } }) => <div><p>{p.created_name}</p><p className="text-[11.5px] text-faint">{dateTime(p.created_at)}</p></div> },
          { accessorKey: "status", header: "Status", cell: ({ row: { original: p } }) => <StatusBadge status={p.status} /> },
          { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: p } }) => <span className="font-semibold tabular">{money(p.amount)}</span> },
        ] as ColumnDef<Promise_, unknown>[]} empty={<EmptyState icon={<Handshake />} title="No promises yet" />} />
      ) : null}
      {tab === "reminders" ? (
        <div className="grid gap-3 md:grid-cols-2">
          {(policies.data ?? []).map((p) => (
            <div key={p.id} className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
              <div className="flex items-start justify-between gap-3">
                <div><p className="font-semibold text-ink">{p.name}</p><p className="text-[12.5px] text-muted">{p.days_after_due < 0 ? `${-p.days_after_due} days before the due date` : p.days_after_due === 0 ? "On the due date" : `${p.days_after_due} days after the due date`} · {p.channel === "BOTH" ? "SMS and email" : humanize(p.channel)}</p></div>
                <Badge tone={p.active ? "good" : "neutral"}>{p.active ? "On" : "Off"}</Badge>
              </div>
              <p className="rounded-lg bg-surface-2 p-3 font-mono text-[12px] leading-relaxed text-fg">{p.message}</p>
              {can("SETTINGS_EDIT") ? <Button size="sm" variant="ghost" className="justify-self-start" onClick={() => setEditing(p)}>Edit</Button> : null}
            </div>
          ))}
        </div>
      ) : null}

      <Can any={["COLLECTIONS_WORK"]}><NoteDialog w={note} onClose={() => setNote(null)} /></Can>
      <Can any={["COLLECTIONS_WORK"]}><PromiseDialog w={promise} onClose={() => setPromise(null)} /></Can>
      <HistorySheet w={history} onClose={() => setHistory(null)} />
      <Can any={["SETTINGS_EDIT"]}><PolicyDialog p={editing} onClose={() => setEditing(null)} /></Can>
    </>
  );
}

const KINDS = [{ value: "CALL", label: "Phone call" }, { value: "VISIT", label: "Visit" }, { value: "EMAIL", label: "Email" }, { value: "SMS", label: "SMS" }, { value: "NOTE", label: "Note" }];

function NoteDialog({ w, onClose }: { w: Work | null; onClose: () => void }) {
  const [kind, setKind] = React.useState("CALL");
  const [body, setBody] = React.useState("");
  const [follow, setFollow] = React.useState(today(3));
  const m = useAction(() => api(`/api/v1/collections/customers/${w?.id}/notes`, { body: { kind, body, followUpOn: follow || null } }), {
    success: "Logged", invalidate: ["/api/v1/collections"], onSuccess: () => { onClose(); setBody(""); },
  });
  return (
    <Dialog open={!!w} onOpenChange={(o) => !o && onClose()} title={`Log contact with ${w?.name ?? ""}`} description={w ? `${money(w.overdue)} overdue across ${w.invoices} invoices${w.phone ? ` · ${w.phone}` : ""}` : undefined}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={body.trim().length < 3} loading={m.isPending} onClick={() => m.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Segmented value={kind} onChange={setKind} options={KINDS} />
        <Field label="What was said"><Textarea autoFocus value={body} onChange={(e) => setBody(e.target.value)} placeholder="e.g. Spoke to the accountant; cheque is with the MD for signature" /></Field>
        <Field label="Follow up on"><Input type="date" value={follow} min={today()} onChange={(e) => setFollow(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function PromiseDialog({ w, onClose }: { w: Work | null; onClose: () => void }) {
  const [amount, setAmount] = React.useState("");
  const [when, setWhen] = React.useState(today(3));
  const [noteText, setNoteText] = React.useState("");
  React.useEffect(() => { if (w) setAmount(toNumber(w.overdue).toFixed(2)); }, [w]);
  const m = useAction(() => api(`/api/v1/collections/customers/${w?.id}/promises`, { body: { amount, promisedDate: when, note: noteText || null } }), {
    success: "Promise recorded; it is checked against receipts on the day", invalidate: ["/api/v1/collections"], onSuccess: () => { onClose(); setNoteText(""); },
  });
  return (
    <Dialog open={!!w} onOpenChange={(o) => !o && onClose()} title={`Promise to pay from ${w?.name ?? ""}`}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={toNumber(amount) <= 0 || !when} loading={m.isPending} onClick={() => m.mutate(undefined)}>Record promise</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Amount"><MoneyInput id="pp-amt" value={amount} onChange={setAmount} /></Field>
        <Field label="By"><Input type="date" value={when} min={today()} onChange={(e) => setWhen(e.target.value)} /></Field>
        <Field label="Note" className="sm:col-span-2"><Textarea value={noteText} onChange={(e) => setNoteText(e.target.value)} placeholder="e.g. Transfer from GCB once the project payment lands" /></Field>
      </div>
    </Dialog>
  );
}

function HistorySheet({ w, onClose }: { w: Work | null; onClose: () => void }) {
  const notes = useApi<Note[]>(w ? `/api/v1/collections/customers/${w.id}/notes` : null);
  return (
    <Sheet open={!!w} onOpenChange={(o) => !o && onClose()} title={w?.name ?? ""} subtitle={w ? `${money(w.overdue)} overdue · oldest ${w.oldest_days} days` : null}
      actions={w ? <Button size="sm" asChild><Link href={`/customers/${w.id}`}>Open account</Link></Button> : null}>
      <ol className="relative grid gap-4 border-l border-border pl-5">
        {(notes.data ?? []).map((n) => (
          <li key={n.id} className="relative">
            <span className="absolute -left-[25px] top-1.5 size-2.5 rounded-full border-2 border-bg bg-accent" />
            <p className="text-[12px] text-faint">{humanize(n.kind)} · {n.created_name} · {dateTime(n.created_at)}</p>
            <p className="text-[13.5px] text-fg">{n.body}</p>
            {n.follow_up_on ? <p className="text-[12px] text-muted">Follow up {date(n.follow_up_on)}</p> : null}
          </li>
        ))}
        {notes.data && !notes.data.length ? <li className="text-[13px] text-muted">No contact logged yet.</li> : null}
      </ol>
    </Sheet>
  );
}

function PolicyDialog({ p, onClose }: { p: Policy | null; onClose: () => void }) {
  const [f, setF] = React.useState<Policy | null>(null);
  React.useEffect(() => setF(p), [p]);
  const m = useAction(() => api(`/api/v1/collections/policies/${p?.id}`, { method: "PUT", body: { name: f?.name, daysAfterDue: f?.days_after_due, channel: f?.channel, message: f?.message, active: f?.active } }), {
    success: "Reminder rule saved", invalidate: ["/api/v1/collections/policies"], onSuccess: onClose,
  });
  if (!f) return null;
  return (
    <Dialog open={!!p} onOpenChange={(o) => !o && onClose()} title="Reminder rule" description="Placeholders: {company} {customer} {invoice} {amount} {due} {days}"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
        <Field label="Days after due (negative = before)"><Input type="number" value={f.days_after_due} onChange={(e) => setF({ ...f, days_after_due: Number(e.target.value) })} /></Field>
        <Field label="Send by"><NativeSelect value={f.channel} onChange={(e) => setF({ ...f, channel: e.target.value })}><option value="SMS">SMS</option><option value="EMAIL">Email</option><option value="BOTH">SMS and email</option></NativeSelect></Field>
        <Field label="Message" className="sm:col-span-2" hint={`${f.message.length} characters${f.message.length > 160 ? " · more than one SMS" : ""}`}><Textarea rows={4} value={f.message} onChange={(e) => setF({ ...f, message: e.target.value })} /></Field>
        <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} className="size-4 accent-[var(--accent)]" />Active</label>
      </div>
    </Dialog>
  );
}
