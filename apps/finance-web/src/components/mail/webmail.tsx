"use client";

import "@/components/payables/presentation.css";
import "./mailbox.css";
import * as React from "react";
import Link from "next/link";
import { useQueryClient } from "@tanstack/react-query";
import { parseAsString, useQueryState } from "nuqs";
import {
  Archive, ArrowLeft, Check, ChevronLeft, ChevronRight, Clock, Copy, Download, Forward, Inbox, Mail, MailOpen, PenLine, PenSquare, RefreshCw,
  Reply, ReplyAll, RotateCcw, Search, Send, Settings, ShieldAlert, Star, Trash2, UserPlus, Users, Video, X,
} from "lucide-react";
import {
  Badge, Button, Card, cn, dateTime, Dialog, DialogClose, DialogDescription, DialogTitle, EmptyState, Field, Input, NativeSelect,
  Pagination, relative, Segmented, Skeleton, Textarea, toast, usePaged,
} from "@pms/ui";
import { SearchBox } from "@/components/toolbar";
import { MailComposer } from "./mail-composer";
import { api, download, useApi } from "@/lib/api";
import { useMe } from "@/lib/me";

type Box = { userId: string; email: string; displayName: string; signature: string };
/** A mailbox one can open: one's own ("me"), or a shared company one (Accounts, Sales, HR) in Microsoft 365. */
type Choice = { key: string; email: string; name: string; shared: boolean };
type Summary = { mailbox: Box; folders: Record<string, number>; unread: number; deliveryEnabled: boolean; domainConfigured: boolean;
  provider?: "STAFF" | "M365"; current?: string; mailboxes?: Choice[] };
type Message = { id: string; folder: string; sender: string; recipients: string; cc: string; bcc: string; subject: string; body: string; isRead: boolean; starred: boolean; status: string; attempts: number; lastError?: string; createdAt: string; sentAt?: string };
type Attachment = { id: string; filename: string; contentType: string; size: number };
type Detail = { message: Message; attachments: Attachment[]; html?: string | null };
type Draft = { recipients: string; cc: string; bcc: string; subject: string; body: string };
type Compose = { id?: string; draft: Draft; files: Attachment[] };

const ROOT = "/api/v1/mail";
/** The same path, for the mailbox on screen (one's own, or a shared one). */
const inBox = (path: string, box: string) =>
  box === "me" ? path : `${path}${path.includes("?") ? "&" : "?"}mailbox=${encodeURIComponent(box)}`;
const seg = (id: string) => encodeURIComponent(id);
const FOLDERS = [
  { key: "INBOX", label: "Inbox", icon: Inbox },
  { key: "DRAFTS", label: "Drafts", icon: PenLine },
  { key: "OUTBOX", label: "Outbox", icon: Clock },
  { key: "SENT", label: "Sent", icon: Send },
  { key: "ARCHIVE", label: "Archive", icon: Archive },
  { key: "SPAM", label: "Spam", icon: ShieldAlert },
  { key: "TRASH", label: "Trash", icon: Trash2 },
] as const;
/** Folders where the other side of a message is who it went to, not who sent it. */
const OUTGOING = ["SENT", "OUTBOX", "DRAFTS"];
const PAGE = 50;
const blank = (): Draft => ({ recipients: "", cc: "", bcc: "", subject: "", body: "" });
const describe = (error: unknown) => (error instanceof Error ? error.message : "Please try again.");
const folderLabel = (key: string) => FOLDERS.find((f) => f.key === key)?.label ?? key;
const reSubject = (s: string) => (/^re:/i.test(s) ? s : `Re: ${s}`);
const quoted = (m: Message, signature?: string) =>
  `\n\n${signature || ""}\n\nOn ${dateTime(m.createdAt)}, ${m.sender} wrote:\n${m.body.split("\n").map((line) => `> ${line}`).join("\n")}`;

/** "Ama Owusu <ama@…>" or a bare address: the name to show and the address. */
function address(raw: string, people: Box[]) {
  const m = raw.match(/^\s*"?([^"<]*?)"?\s*<([^>]+)>\s*$/);
  const email = (m ? m[2] : raw).trim();
  const known = people.find((p) => p.email.toLowerCase() === email.toLowerCase());
  return { name: known?.displayName || (m?.[1].trim() || email), email };
}
function initials(name: string) {
  const words = name.replace(/@.*/, "").split(/[\s._-]+/).filter(Boolean);
  return ((words[0]?.[0] ?? "") + (words[1]?.[0] ?? "")).toUpperCase() || "?";
}
function statusBadge(m: Message) {
  if (m.status === "QUEUED") return <Badge tone="accent">Queued</Badge>;
  if (m.status === "FAILED") return <Badge tone="bad">Not delivered</Badge>;
  if (m.status === "DRAFT") return <Badge tone="neutral">Draft</Badge>;
  return null;
}

export function Webmail() {
  const me = useMe();
  const qc = useQueryClient();
  const [mb, setMb] = useQueryState("mb", parseAsString.withDefault("me"));
  const [folder, setFolder] = useQueryState("box", parseAsString.withDefault("INBOX"));
  const [selected, setSelected] = useQueryState("open");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [show, setShow] = useQueryState("show", parseAsString.withDefault(""));
  const [page, setPage] = React.useState(0);
  const [compose, setCompose] = React.useState<Compose | null>(null);
  const [dialog, setDialog] = React.useState<"directory" | "settings" | null>(null);
  const [busy, setBusy] = React.useState(false);
  const busyRef = React.useRef(false);
  const search = React.useRef<HTMLInputElement>(null);

  const where = mb === "me" ? {} : { mailbox: mb };
  const summary = useApi<Summary>(`${ROOT}/summary`, where, { refetchInterval: 30_000 });
  const directory = useApi<Box[]>(`${ROOT}/directory`, where);
  const list = useApi<Message[]>(`${ROOT}/messages`, { ...where, folder, q, page, starred: show === "starred" }, { refetchInterval: 30_000 });
  const detail = useApi<Detail>(selected ? `${ROOT}/messages/${seg(selected)}` : null, where);
  const at = (path: string) => inBox(path, mb);
  const choices = summary.data?.mailboxes ?? [];
  const sharedBox = choices.find((c) => c.key === mb && c.shared);
  const box = summary.data?.mailbox;
  const people = React.useMemo(() => directory.data ?? [], [directory.data]);
  const counts = summary.data?.folders ?? {};
  const items = React.useMemo(() => (list.data ?? []).filter((m) => show !== "unread" || !m.isRead), [list.data, show]);
  const paged = usePaged(items, 8);
  const message = detail.data?.message;

  React.useEffect(() => {
    if (!detail.data) return;
    // Opening a message marks it read: the counts and the list follow.
    void qc.invalidateQueries({ predicate: (query) => query.queryKey[0] === `${ROOT}/summary` || query.queryKey[0] === `${ROOT}/messages` });
  }, [detail.data, qc]);

  const refresh = React.useCallback(
    () => qc.invalidateQueries({ predicate: (query) => typeof query.queryKey[0] === "string" && query.queryKey[0].startsWith(ROOT) }), [qc]);
  async function act(work: () => Promise<unknown>, success?: string): Promise<boolean> {
    if (busyRef.current) return false;
    busyRef.current = true; setBusy(true);
    try { await work(); await refresh(); if (success) toast.success(success); return true; }
    catch (error) { toast.error("That didn't work", { description: describe(error) }); return false; }
    finally { busyRef.current = false; setBusy(false); }
  }
  const start = React.useCallback((draft = blank(), id?: string, files: Attachment[] = []) => {
    setCompose({ id, draft: { ...draft, body: id ? draft.body : draft.body || (box?.signature ? `\n\n${box.signature}` : "") }, files });
    setDialog(null);
  }, [box?.signature]);
  const pickFolder = (key: string) => { void setFolder(key); void setSelected(null); setPage(0); };
  const open = React.useCallback((id: string | null) => {
    void setSelected(id);
    if (id && window.matchMedia("(max-width: 1023px)").matches) window.scrollTo({ top: 0, behavior: "smooth" });
  }, [setSelected]);
  const change = (m: Message, body: object, success?: string, leave = false) =>
    act(async () => { await api(at(`${ROOT}/messages/${seg(m.id)}`), { method: "PATCH", body }); if (leave) void setSelected(null); }, success);

  const reply = React.useCallback((m: Message) => start({ ...blank(), recipients: m.sender, subject: reSubject(m.subject), body: quoted(m, box?.signature) }), [box?.signature, start]);
  const replyAll = (m: Message) => {
    const recipients = [...new Set([m.sender, ...m.recipients.split(","), ...m.cc.split(",")].map((v) => v.trim())
      .filter((v) => v && v.toLowerCase() !== box?.email.toLowerCase()))].join(", ");
    start({ ...blank(), recipients, subject: reSubject(m.subject), body: quoted(m, box?.signature) });
  };
  const forward = (m: Message) => act(async () => {
    const draft = { ...blank(), subject: /^fwd:/i.test(m.subject) ? m.subject : `Fwd: ${m.subject}`,
      body: `\n\n${box?.signature || ""}\n\n---------- Forwarded message ----------\nFrom: ${m.sender}\nDate: ${dateTime(m.createdAt)}\nTo: ${m.recipients}\nSubject: ${m.subject}\n\n${m.body}` };
    const result = await api<{ id: string }>(at(`${ROOT}/messages/${seg(m.id)}/forward`), { body: draft });
    const copied = await api<Detail>(at(`${ROOT}/messages/${seg(result.id)}`));
    setCompose({ id: result.id, draft, files: copied.attachments });
  });

  // Keyboard: c writes, j/k move through the list, r replies, e archives, / searches.
  React.useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (compose || dialog || event.metaKey || event.ctrlKey || event.altKey) return;
      const target = event.target as HTMLElement | null;
      if (target && (target.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName))) return;
      if (document.querySelector("[role=dialog]")) return;
      const rows = paged.rows;
      const at = rows.findIndex((m) => m.id === selected);
      if (event.key === "c") { event.preventDefault(); start(); }
      else if (event.key === "/") { event.preventDefault(); search.current?.focus(); }
      else if ((event.key === "j" || event.key === "k") && rows.length) {
        event.preventDefault();
        const next = event.key === "j" ? Math.min(rows.length - 1, at + 1) : Math.max(0, at < 0 ? 0 : at - 1);
        open(rows[next].id);
      } else if (event.key === "r" && message && message.status !== "DRAFT") { event.preventDefault(); reply(message); }
      else if (event.key === "e" && message && message.folder !== "ARCHIVE" && message.status !== "QUEUED" && message.status !== "DRAFT") {
        event.preventDefault(); void change(message, { folder: "ARCHIVE" }, "Archived", true);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const unread = summary.data?.unread ?? 0;
  const count = (key: string) => (key === "INBOX" ? unread : key === "DRAFTS" || key === "OUTBOX" ? counts[key] ?? 0 : 0) || undefined;

  return (
    <div className="ap-workspace mailbox">
      <MailboxHero box={box} fallbackName={me.name} shared={sharedBox?.name} provider={summary.data?.provider} unread={unread} counts={counts} folder={folder} show={show}
        refreshing={list.isFetching || summary.isFetching}
        onFolder={(key, filter) => { pickFolder(key); void setShow(filter ?? null); }}
        actions={<>
          <Button variant="ghost" size="icon" className="mailbox-hero-refresh" aria-label="Refresh mail" title="Refresh" onClick={() => void refresh()}><RefreshCw className={cn((list.isFetching || summary.isFetching) && "animate-spin")} /></Button>
          <Button onClick={() => setDialog("directory")}><Users />Directory</Button>
          <Button asChild title="Video meetings with colleagues"><Link href="/emeet"><Video />eMeet</Link></Button>
          <Button onClick={() => setDialog("settings")}><Settings />Settings</Button>
          <Button variant="primary" onClick={() => start()} title="New message (c)"><PenSquare />New message</Button>
        </>} />

      {summary.error ? (
        <div role="alert" className="mailbox-notice" data-tone="bad"><ShieldAlert /><span>{summary.error.message}</span><Button size="sm" onClick={() => void summary.refetch()}>Try again</Button></div>
      ) : null}

      <div className="ap-toolbar">
        {choices.length > 1 ? (
          <NativeSelect value={mb} className="h-9 w-56" aria-label="Mailbox"
            onChange={(e) => { void setMb(e.target.value === "me" ? null : e.target.value); pickFolder("INBOX"); void setQ(null); void setShow(null); }}>
            {choices.map((c) => <option key={c.key} value={c.key}>{c.shared ? `${c.name} · ${c.email}` : `My mailbox${c.email ? ` · ${c.email}` : ""}`}</option>)}
          </NativeSelect>
        ) : null}
        <Segmented value={folder} onChange={pickFolder}
          options={FOLDERS.map((f) => ({ value: f.key, label: <span className="inline-flex items-center gap-1.5"><f.icon className="size-3.5" />{f.label}</span>, count: count(f.key) }))} />
        <SearchBox value={q} inputRef={search} label="Search this folder" onChange={(v) => { void setQ(v || null); void setSelected(null); setPage(0); }} placeholder="Sender, subject or words" />
        <NativeSelect value={show} onChange={(e) => { void setShow(e.target.value || null); void setSelected(null); setPage(0); }} className="h-9 w-48" aria-label="Show">
          <option value="">Every message</option>
          <option value="unread">Unread</option>
          <option value="starred">Starred</option>
        </NativeSelect>
      </div>

      <div className="grid gap-4 lg:grid-cols-[minmax(0,370px)_minmax(0,1fr)]">
        <Card className={cn("mailbox-list h-fit overflow-hidden rounded-[18px]", selected && "max-lg:hidden")} aria-label="Messages">
          <div className="flex items-center justify-between gap-2 border-b border-border px-4 py-2.5 text-[12px] text-muted">
            <span className="font-semibold text-ink">{folderLabel(folder)}</span>
            <span>{list.isLoading ? "Loading…" : `${items.length}${items.length === PAGE ? "+" : ""} ${items.length === 1 ? "message" : "messages"}`}</span>
          </div>
          {list.isLoading ? <div className="grid gap-2 p-3">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-16" />)}</div> : null}
          {list.error ? <EmptyState icon={<ShieldAlert />} title="Couldn't load this folder" description={list.error.message} action={<Button size="sm" onClick={() => void list.refetch()}>Try again</Button>} /> : null}
          {!list.isLoading && !list.error && !items.length ? (
            <EmptyState icon={q ? <Search /> : <Inbox />} title={q ? "No matching messages" : show === "unread" ? "Nothing unread" : `${folderLabel(folder)} is empty`}
              description={q ? "Try other words, or another folder." : folder === "INBOX" ? "New company email lands here." : undefined} />
          ) : null}
          <ul className="divide-y divide-border">
            {paged.rows.map((m, i) => {
              const out = OUTGOING.includes(folder);
              const who = out ? (m.recipients ? address(m.recipients.split(",")[0], people).name + (m.recipients.split(",").length > 1 ? ` +${m.recipients.split(",").length - 1}` : "") : "No recipient") : address(m.sender, people).name;
              const active = selected === m.id;
              return (
                <li key={m.id} className="mailbox-row" style={{ "--i": i } as React.CSSProperties} data-active={active} data-unread={!m.isRead}>
                  <button type="button" onClick={() => open(m.id)} aria-current={active ? "true" : undefined}
                    className={cn("flex w-full items-start gap-3 px-4 py-3 pr-11 text-left transition-colors", active ? "bg-accent-soft/60" : "hover:bg-surface-2")}>
                    <span className={cn("mailbox-avatar mt-0.5 size-9", active && "is-active")}>{out ? <Send className="size-3.5" /> : initials(who)}</span>
                    <span className="min-w-0 flex-1">
                      <span className="flex items-center justify-between gap-2">
                        <span className={cn("truncate text-[12.5px]", m.isRead ? "font-medium text-muted" : "font-semibold text-ink")}>{out ? `To ${who}` : who}</span>
                        <span className="shrink-0 text-[11.5px] text-faint">{relative(m.sentAt || m.createdAt)}</span>
                      </span>
                      <span className={cn("line-clamp-1 text-[13.5px]", m.isRead ? "text-fg" : "font-semibold text-ink")}>{m.subject || "(No subject)"}</span>
                      <span className="mt-0.5 flex items-center gap-2 text-[12px] text-faint">
                        <span className="line-clamp-1 flex-1">{m.body.replace(/\s+/g, " ").trim().slice(0, 120) || "No message text"}</span>
                        {statusBadge(m)}
                      </span>
                    </span>
                  </button>
                  <button type="button" className="mailbox-star" data-on={m.starred} aria-label={m.starred ? "Unstar message" : "Star message"}
                    disabled={busy || m.status === "QUEUED"} onClick={() => void change(m, { starred: !m.starred })}>
                    <Star fill={m.starred ? "currentColor" : "none"} />
                  </button>
                </li>
              );
            })}
          </ul>
          <Pagination {...paged.pager} sizes={[8, 15, 25]} />
          {page > 0 || (list.data?.length ?? 0) === PAGE ? (
            <div className="flex items-center justify-between gap-2 border-t border-border px-4 py-2.5">
              <Button size="sm" variant="ghost" disabled={page === 0} onClick={() => setPage(page - 1)}><ChevronLeft />Newer</Button>
              <span className="text-[12px] text-faint">Messages {page * PAGE + 1}–{page * PAGE + (list.data?.length ?? 0)}</span>
              <Button size="sm" variant="ghost" disabled={(list.data?.length ?? 0) < PAGE} onClick={() => setPage(page + 1)}>Older<ChevronRight /></Button>
            </div>
          ) : null}
        </Card>

        {selected ? (
          <Reader key={selected} detail={detail.data} loading={detail.isLoading} error={detail.error?.message} people={people} me={box} busy={busy}
            onBack={() => open(null)} onReply={reply} onReplyAll={replyAll} onForward={(m) => void forward(m)}
            onEdit={(m, files) => start({ recipients: m.recipients, cc: m.cc, bcc: m.bcc, subject: m.subject, body: m.body }, m.id, files)}
            onChange={(m, body, success, leave) => void change(m, body, success, leave)}
            onRetry={(m) => void act(() => api(at(`${ROOT}/messages/${seg(m.id)}/retry`), { method: "POST" }), "Sending again")}
            onDelete={(m) => { if (window.confirm("Delete this message and its attachments for good?")) void act(async () => { await api(at(`${ROOT}/messages/${seg(m.id)}`), { method: "DELETE" }); void setSelected(null); }, "Message deleted"); }}
            fileUrl={(m, file) => at(`${ROOT}/messages/${seg(m.id)}/attachments/${seg(file.id)}`)} />
        ) : (
          <Welcome onWrite={() => start()} onDirectory={() => setDialog("directory")} />
        )}
      </div>

      <DirectoryDialog open={dialog === "directory"} onClose={() => setDialog(null)} people={people} me={box} loading={directory.isLoading} onWrite={(p) => start({ ...blank(), recipients: p.email })} />
      <SettingsDialog open={dialog === "settings"} onClose={() => setDialog(null)} box={box} admin={me.permissions?.includes("SETTINGS_EDIT") ?? false} busy={busy} act={act} />

      {compose ? <MailComposer initial={compose} mailbox={box} mailboxKey={mb} people={people} domainConfigured={summary.data?.domainConfigured ?? false} deliveryEnabled={summary.data?.deliveryEnabled ?? false}
        onClose={() => setCompose(null)}
        onSaved={() => { void qc.invalidateQueries({ predicate: (query) => query.queryKey[0] === `${ROOT}/summary` || query.queryKey[0] === `${ROOT}/messages` }); }}
        onSent={(id) => { setCompose(null); void setFolder("OUTBOX"); void setSelected(id); setPage(0); void refresh(); toast.success("Message on its way"); }} /> : null}
    </div>
  );
}

/* ---------------------------------------------------------------- the open message */

function Reader({ detail, loading, error, people, me, busy, onBack, onReply, onReplyAll, onForward, onEdit, onChange, onRetry, onDelete, fileUrl }: {
  detail?: Detail; loading: boolean; error?: string; people: Box[]; me?: Box; busy: boolean; onBack: () => void;
  onReply: (m: Message) => void; onReplyAll: (m: Message) => void; onForward: (m: Message) => void; onEdit: (m: Message, files: Attachment[]) => void;
  onChange: (m: Message, body: object, success?: string, leave?: boolean) => void; onRetry: (m: Message) => void; onDelete: (m: Message) => void;
  fileUrl: (m: Message, file: Attachment) => string;
}) {
  const m = detail?.message;
  const back = <Button variant="ghost" size="sm" className="lg:hidden" onClick={onBack}><ArrowLeft />Messages</Button>;
  if (loading || error || !m) {
    return (
      <Card className="ap-approval-detail mailbox-reader h-fit overflow-hidden" aria-label="Message reader" role="region">
        <div className="border-b border-border p-5">{back}{error ? <p role="alert" className="text-[13.5px] text-bad">{error}</p> : <><Skeleton className="h-4 w-40" /><Skeleton className="mt-3 h-6 w-3/4" /></>}</div>
        {!error ? <div className="grid gap-3 p-5"><Skeleton className="h-12" /><Skeleton className="h-40" /></div> : null}
      </Card>
    );
  }
  const from = address(m.sender, people);
  const draft = m.status === "DRAFT";
  const locked = busy || m.status === "QUEUED";
  const tool = (label: string, icon: React.ReactNode, onClick: () => void, disabled = false, pressed?: boolean) => (
    <button type="button" className="mailbox-tool" aria-label={label} title={label} disabled={disabled} aria-pressed={pressed} onClick={onClick}>{icon}</button>
  );
  const people_ = (list: string) => list.split(",").map((s) => s.trim()).filter(Boolean).map((s) => address(s, people));
  const to = people_(m.recipients);
  const cc = people_(m.cc);
  return (
    <Card className="ap-approval-detail mailbox-reader h-fit overflow-hidden" aria-label="Message reader" role="region">
      <div className="border-b border-border p-5">
        <div className="flex flex-wrap items-center gap-2 text-[12.5px] text-muted">
          {back}
          <span>{folderLabel(m.folder)}</span><span>·</span><span>{relative(m.sentAt || m.createdAt)}</span>{statusBadge(m)}
          <div className="ml-auto flex items-center gap-0.5" role="toolbar" aria-label="Message actions">
            {tool(m.starred ? "Unstar" : "Star", <Star fill={m.starred ? "currentColor" : "none"} />, () => onChange(m, { starred: !m.starred }), locked, m.starred)}
            {!draft ? tool("Mark unread", <MailOpen />, () => onChange(m, { isRead: false }, "Marked unread", true), locked) : null}
            {tool("Archive", <Archive />, () => onChange(m, { folder: "ARCHIVE" }, "Archived", true), locked || m.folder === "ARCHIVE" || draft)}
            {tool("Move to spam", <ShieldAlert />, () => onChange(m, { folder: "SPAM" }, "Moved to spam", true), locked || m.folder === "SPAM" || draft)}
            {tool("Move to trash", <Trash2 />, () => onChange(m, { folder: "TRASH" }, "Moved to trash", true), locked || m.folder === "TRASH")}
          </div>
        </div>
        <h2 className="mt-2 text-[19px] font-semibold leading-snug text-ink">{m.subject || "(No subject)"}</h2>
        <div className="mt-4 flex items-center gap-3">
          <span className="mailbox-avatar is-active size-11 text-[14px]">{initials(from.name)}</span>
          <div className="min-w-0">
            <p className="truncate text-[14.5px] font-semibold text-ink">{from.name}</p>
            <p className="truncate text-[12.5px] text-muted">{from.email}</p>
          </div>
        </div>
      </div>
      <div className="grid gap-5 p-5">
        <dl className="grid gap-x-6 gap-y-3 text-[13.5px] sm:grid-cols-3">
          <div className="min-w-0"><dt className="text-[12px] text-muted">To</dt>
            <dd className="font-medium">{to.length ? to.map((p) => <span key={p.email} className="block truncate" title={p.email}>{p.email === me?.email ? "You" : p.name}</span>) : "No recipient"}</dd></div>
          <div className="min-w-0"><dt className="text-[12px] text-muted">{cc.length ? "Cc" : m.bcc ? "Bcc" : "Cc"}</dt>
            <dd className="font-medium">{cc.length ? cc.map((p) => <span key={p.email} className="block truncate" title={p.email}>{p.name}</span>) : m.bcc ? <span className="block truncate">{m.bcc}</span> : <span className="text-faint">—</span>}</dd></div>
          <div><dt className="text-[12px] text-muted">{m.sentAt ? "Sent" : "Written"}</dt><dd className="font-medium">{dateTime(m.sentAt || m.createdAt)}</dd></div>
        </dl>
        {m.status === "FAILED" ? (
          <div role="alert" className="mailbox-notice" data-tone="bad"><ShieldAlert /><span><strong>Not delivered.</strong> {m.lastError} Tried {m.attempts} {m.attempts === 1 ? "time" : "times"}.</span>
            <Button size="sm" disabled={busy} onClick={() => onRetry(m)}><RotateCcw />Retry</Button></div>
        ) : m.status === "QUEUED" ? (
          <div role="status" className="mailbox-notice"><Clock /><span><strong>Queued.</strong> It moves to Sent once every recipient&apos;s mail server accepts it.</span></div>
        ) : null}
        {detail.html ? <HtmlBody html={detail.html} /> : <MessageBody text={m.body} />}
        {detail.attachments.length ? (
          <div>
            <p className="mb-2 text-[11.5px] font-semibold uppercase tracking-[0.08em] text-muted">{detail.attachments.length} {detail.attachments.length === 1 ? "attachment" : "attachments"}</p>
            <div className="grid gap-2 sm:grid-cols-2">
              {detail.attachments.map((file) => (
                <button key={file.id} type="button" className="mailbox-file" onClick={() => download(fileUrl(m, file))}>
                  <span className="mailbox-file-icon">{file.filename.split(".").pop()?.slice(0, 4).toUpperCase() || "FILE"}</span>
                  <span className="min-w-0 flex-1"><strong className="block truncate">{file.filename}</strong><small>{Math.max(1, Math.ceil(file.size / 1024)).toLocaleString()} KB</small></span>
                  <Download className="size-4 text-faint" />
                </button>
              ))}
            </div>
          </div>
        ) : null}
        <div className="flex flex-wrap gap-2 border-t border-border pt-4">
          {draft && m.folder === "DRAFTS" ? <Button variant="primary" onClick={() => onEdit(m, detail.attachments)}><PenLine />Edit draft</Button> : !draft ? <>
            <Button variant="primary" onClick={() => onReply(m)} title="Reply (r)"><Reply />Reply</Button>
            <Button onClick={() => onReplyAll(m)}><ReplyAll />Reply all</Button>
            <Button disabled={busy} onClick={() => onForward(m)}><Forward />Forward</Button>
          </> : null}
          {m.folder === "TRASH" && draft ? <Button disabled={busy} onClick={() => onChange(m, { folder: "DRAFTS" }, "Draft restored")}><RotateCcw />Restore draft</Button> : null}
          {["ARCHIVE", "SPAM", "TRASH"].includes(m.folder) && !draft ? <Button disabled={busy} onClick={() => onChange(m, { folder: "INBOX" }, "Back in the inbox")}><Inbox />Restore to inbox</Button> : null}
          {m.folder === "TRASH" ? <Button variant="danger" disabled={busy} onClick={() => onDelete(m)}><Trash2 />Delete permanently</Button> : null}
        </div>
      </div>
    </Card>
  );
}

/**
 * A designed (HTML) e-mail, as Outlook shows it. The server has already cleaned it (no scripts, forms or frames); it is
 * drawn in a sandbox that can't run scripts either, links open in a new tab, and only pictures in the message or on
 * https addresses load.
 */
function HtmlBody({ html }: { html: string }) {
  const frame = React.useRef<HTMLIFrameElement>(null);
  const [height, setHeight] = React.useState(240);
  const doc = React.useMemo(() => `<!doctype html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data: https:; style-src 'unsafe-inline'; font-src data: https:">
<base target="_blank"><style>html,body{margin:0;background:#fff;color:#1f2328;font:14px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;overflow-wrap:anywhere}
body{padding:14px 16px}img{max-width:100%;height:auto}table{max-width:100%}pre{white-space:pre-wrap}a{color:#0b63c4}
blockquote{margin:0 0 0 .5em;padding-left:.8em;border-left:3px solid #d0d7de;color:#57606a}</style></head><body>${html}</body></html>`, [html]);
  const fit = React.useCallback(() => {
    const d = frame.current?.contentDocument;
    if (d?.documentElement) setHeight(Math.min(6000, Math.max(80, d.documentElement.scrollHeight + 2)));
  }, []);
  const loaded = () => {
    fit();
    frame.current?.contentDocument?.querySelectorAll("img").forEach((img) => img.addEventListener("load", fit, { once: true }));
  };
  return <iframe ref={frame} title="Message" className="mailbox-html" sandbox="allow-same-origin allow-popups allow-popups-to-escape-sandbox"
    srcDoc={doc} onLoad={loaded} style={{ height }} />;
}

/** Plain text, with the "> " lines of an earlier message drawn as a quote. */
function MessageBody({ text }: { text: string }) {
  const blocks: { quote: boolean; lines: string[] }[] = [];
  for (const line of text.split("\n")) {
    const quote = /^>\s?/.test(line);
    const last = blocks[blocks.length - 1];
    if (last && last.quote === quote) last.lines.push(quote ? line.replace(/^>\s?/, "") : line);
    else blocks.push({ quote, lines: [quote ? line.replace(/^>\s?/, "") : line] });
  }
  if (!text.trim()) return <div className="mailbox-body text-faint">No message text</div>;
  return (
    <div className="mailbox-body">
      {blocks.map((b, i) => b.quote
        ? <blockquote key={i}>{b.lines.join("\n")}</blockquote>
        : <p key={i}>{b.lines.join("\n")}</p>)}
    </div>
  );
}

/* ---------------------------------------------------------------- nothing open */

const HERO_STATS = [
  { key: "UNREAD", folder: "INBOX", filter: "unread", label: "Unread", icon: Mail },
  { key: "DRAFTS", folder: "DRAFTS", label: "Drafts", icon: PenLine },
  { key: "OUTBOX", folder: "OUTBOX", label: "Outbox", icon: Clock },
  { key: "SENT", folder: "SENT", label: "Sent", icon: Send },
] as const;

function greeting(hour: number) {
  return hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
}

function MailboxHero({ box, fallbackName, shared, provider, unread, counts, folder, show, refreshing, onFolder, actions }: {
  box?: Box; fallbackName?: string; shared?: string; provider?: "STAFF" | "M365"; unread: number; counts: Record<string, number>; folder: string; show: string; refreshing: boolean;
  onFolder: (folder: string, filter?: string) => void; actions: React.ReactNode;
}) {
  // A shared mailbox greets the person reading it; its own name shows as the mailbox.
  const name = (shared ? fallbackName : box?.displayName) || fallbackName || "";
  // The greeting follows the reader's own clock, so it is worked out after the page loads.
  const [hello, setHello] = React.useState<string | null>(null);
  React.useEffect(() => { setHello(greeting(new Date().getHours())); }, []);
  const [copied, setCopied] = React.useState(false);
  const copy = async () => {
    if (!box) return;
    try { await navigator.clipboard.writeText(box.email); setCopied(true); toast.success("Address copied"); window.setTimeout(() => setCopied(false), 1600); }
    catch { toast.error("Couldn't copy the address"); }
  };
  const value = (key: string) => (key === "UNREAD" ? unread : counts[key] ?? 0);
  return (
    <section className="mailbox-hero" aria-labelledby="mailbox-title" data-refreshing={refreshing || undefined}>
      <span className="mailbox-hero-mark" aria-hidden><Mail /></span>
      <div className="mailbox-hero-top">
        <div className="mailbox-hero-id">
          <span className="mailbox-hero-avatar" aria-hidden>{name ? initials(name) : <Mail />}</span>
          <div className="min-w-0">
            <p className="mailbox-hero-eyebrow"><Mail />{provider === "M365" ? "Microsoft 365" : "Company mail"}</p>
            <h1 id="mailbox-title" className="mailbox-hero-title">{shared ? `${shared} mailbox` : "My MailBox"}</h1>
            <div className="mailbox-hero-who">
              {name ? <span className="mailbox-hero-hello">{hello ? `${hello}, ${name.split(" ")[0]}` : name}</span> : <Skeleton className="h-4 w-32" />}
              {box ? (
                <button type="button" className="mailbox-hero-email" onClick={() => void copy()} title="Copy address" aria-label={`Copy ${box.email}`}>
                  <span className="truncate">{box.email}</span>
                  {copied ? <Check className="is-done" /> : <Copy />}
                </button>
              ) : null}
            </div>
          </div>
        </div>
        <div className="mailbox-hero-actions">{actions}</div>
      </div>
      <div className="mailbox-hero-stats" role="group" aria-label="Your mailbox">
        {HERO_STATS.map((t, i) => {
          const n = value(t.key);
          const active = folder === t.folder && ("filter" in t ? show === t.filter : true);
          return (
            <button key={t.key} type="button" className="mailbox-hero-stat" style={{ "--i": i } as React.CSSProperties}
              data-active={active || undefined} data-hot={(t.key === "UNREAD" && n > 0) || (t.key === "OUTBOX" && n > 0) || undefined}
              aria-pressed={active} onClick={() => onFolder(t.folder, "filter" in t ? t.filter : undefined)}>
              <span className="mailbox-hero-stat-icon"><t.icon /></span>
              <span className="min-w-0">
                <span className="mailbox-hero-stat-value">{box ? n.toLocaleString() : "–"}</span>
                <span className="mailbox-hero-stat-label">{t.label}</span>
              </span>
            </button>
          );
        })}
      </div>
    </section>
  );
}

function Welcome({ onWrite, onDirectory }: { onWrite: () => void; onDirectory: () => void }) {
  return (
    <Card className="ap-approval-detail mailbox-welcome h-fit overflow-hidden max-lg:hidden">
      <div className="p-8 text-center">
        <span className="mailbox-welcome-mark"><Mail /></span>
        <h2 className="mt-4 text-[19px] font-semibold text-ink">Pick a message to read it</h2>
        <p className="mt-1 text-[13.5px] text-muted">Or start a new one.</p>
        <div className="mt-4 flex flex-wrap justify-center gap-2">
          <Button variant="primary" onClick={onWrite}><PenSquare />New message</Button>
          <Button onClick={onDirectory}><Users />Directory</Button>
        </div>
      </div>
      <p className="border-t border-border px-5 py-3 text-center text-[12px] text-faint">
        <kbd>c</kbd> new message · <kbd>j</kbd>/<kbd>k</kbd> next and previous · <kbd>r</kbd> reply · <kbd>e</kbd> archive · <kbd>/</kbd> search
      </p>
    </Card>
  );
}

/* ---------------------------------------------------------------- windows */

function DirectoryDialog({ open, onClose, people, me, loading, onWrite }: {
  open: boolean; onClose: () => void; people: Box[]; me?: Box; loading: boolean; onWrite: (p: Box) => void;
}) {
  const [q, setQ] = React.useState("");
  React.useEffect(() => { if (!open) setQ(""); }, [open]);
  const shown = people.filter((p) => `${p.displayName} ${p.email}`.toLowerCase().includes(q.trim().toLowerCase()));
  return (
    <Dialog bare open={open} onOpenChange={(o) => !o && onClose()} className="order-modal mailbox-modal" title="Company directory">
      <header className="order-review-hero">
        <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
        <p className="order-review-eyebrow"><Users />Company directory</p>
        <DialogTitle className="order-review-title">Find a colleague</DialogTitle>
        <DialogDescription className="order-review-sub">{loading ? "Loading…" : `${people.length} ${people.length === 1 ? "mailbox" : "mailboxes"} at Golden Cement`}</DialogDescription>
        <label className="mailbox-modal-search"><Search /><input autoFocus aria-label="Search the directory" placeholder="Name or email" value={q} onChange={(e) => setQ(e.target.value)} /></label>
      </header>
      <div className="order-review-scroll scrollbar-thin mailbox-modal-scroll">
        {loading ? [0, 1, 2].map((i) => <Skeleton key={i} className="h-14" />) : null}
        {!loading && !shown.length ? <EmptyState icon={<Users />} title={q ? "No one by that name" : "No mailboxes yet"} description={q ? undefined : "Colleagues appear here once their mailbox is set up."} /> : null}
        {shown.map((p, i) => (
          <div key={p.userId} className="order-review-section mailbox-person" style={{ "--i": Math.min(i, 8) } as React.CSSProperties}>
            <span className="mailbox-avatar size-10">{initials(p.displayName)}</span>
            <span className="min-w-0 flex-1"><strong className="block truncate text-[13.5px] text-ink">{p.displayName}{p.email === me?.email ? <span className="ml-1.5 text-[12px] font-normal text-faint">(you)</span> : null}</strong><small className="block truncate text-[12px] text-muted">{p.email}</small></span>
            <Button size="sm" variant="soft" disabled={p.email === me?.email} onClick={() => onWrite(p)}><PenSquare />Write</Button>
          </div>
        ))}
      </div>
      <div className="order-modal-actions"><Button onClick={onClose}>Close</Button></div>
    </Dialog>
  );
}

function SettingsDialog({ open, onClose, box, admin, busy, act }: {
  open: boolean; onClose: () => void; box?: Box; admin: boolean; busy: boolean; act: (work: () => Promise<unknown>, success?: string) => Promise<boolean>;
}) {
  const [signature, setSignature] = React.useState(box?.signature ?? "");
  const [userId, setUserId] = React.useState("");
  const [email, setEmail] = React.useState("");
  const [name, setName] = React.useState("");
  React.useEffect(() => { if (open) setSignature(box?.signature ?? ""); }, [open, box?.signature]);
  return (
    <Dialog bare open={open} onOpenChange={(o) => !o && onClose()} className="order-modal mailbox-modal" title="Mailbox settings">
      <header className="order-review-hero">
        <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
        <p className="order-review-eyebrow"><Settings />Settings</p>
        <DialogTitle className="order-review-title">Your mailbox</DialogTitle>
        <DialogDescription className="order-review-sub">{box?.email ?? "Loading…"}</DialogDescription>
      </header>
      <div className="order-review-scroll scrollbar-thin mailbox-modal-scroll">
        <section className="order-review-section" style={{ "--i": 0 } as React.CSSProperties}>
          <div className="order-review-section-head"><span className="order-review-section-icon"><PenLine /></span><h3>Email signature</h3><span className="ml-auto text-[12px] text-faint">Added to new messages</span></div>
          <Textarea aria-label="Email signature" rows={5} value={signature} maxLength={4000} onChange={(e) => setSignature(e.target.value)} placeholder={"Kwaku Mensah\nSales Manager · Golden Cement Ghana Ltd"} />
        </section>
        {admin ? (
          <form className="order-review-section" style={{ "--i": 1 } as React.CSSProperties} onSubmit={(e) => { e.preventDefault(); void act(() => api(`${ROOT}/mailboxes`, { body: { userId, email, displayName: name } }), "Mailbox set up").then((ok) => { if (ok) { setUserId(""); setEmail(""); setName(""); } }); }}>
            <div className="order-review-section-head"><span className="order-review-section-icon"><UserPlus /></span><h3>Provision a staff mailbox</h3></div>
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label="Staff user ID" className="sm:col-span-2"><Input required value={userId} onChange={(e) => setUserId(e.target.value)} placeholder="Their sign-in ID" /></Field>
              <Field label="Display name"><Input required maxLength={200} value={name} onChange={(e) => setName(e.target.value)} /></Field>
              <Field label="Company email"><Input required type="email" value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
            </div>
            <p className="mt-2 text-[12px] text-faint">Your sign-in ID: <code className="font-mono">{box?.userId}</code></p>
            <Button type="submit" className="mt-3" disabled={busy}><UserPlus />Save mailbox</Button>
          </form>
        ) : null}
      </div>
      <div className="order-modal-actions">
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" disabled={busy || !box} onClick={() => void act(() => api(`${ROOT}/preferences`, { method: "PUT", body: { signature } }), "Signature saved").then((ok) => { if (ok) onClose(); })}>Save signature</Button>
      </div>
    </Dialog>
  );
}
