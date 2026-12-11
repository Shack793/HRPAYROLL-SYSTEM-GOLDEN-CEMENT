"use client";

import { Badge, Button, cn, Menu, Skeleton, Spinner, time, toast } from "@pms/ui";
import { useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, Check, CheckCheck, FileText, Hand, MessageSquareReply, Paperclip, RotateCcw, SendHorizontal, Truck, X } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { api, ApiError, useApi } from "@/lib/api";
import {
  attachmentUrl, CHAT, type ChatAttachment, type ChatMessage, type ChatTarget, type Conversation, conversationKey, CONVERSATIONS,
  initials, messagesKey, onlineLabel, QUICK_REPLIES, setLooking, useTyping,
} from "@/lib/chat";
import { useMe } from "@/lib/me";
import { shrinkImage } from "@/lib/shrink-image";

const PAGE = 50;
const dayKey = new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Accra" });
const dayLabel = new Intl.DateTimeFormat("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "Africa/Accra" });

function newId(): string {
  if (typeof crypto !== "undefined" && "randomUUID" in crypto) return crypto.randomUUID();
  return "10000000-1000-4000-8000-100000000000".replace(/[018]/g, (c) => (Number(c) ^ (Math.random() * 16 >> Number(c) / 4)).toString(16));
}

function day(at: string): string {
  const k = dayKey.format(new Date(at));
  const today = dayKey.format(new Date());
  const yesterday = dayKey.format(new Date(Date.now() - 86_400_000));
  return k === today ? "Today" : k === yesterday ? "Yesterday" : dayLabel.format(new Date(at));
}

function size(bytes: number): string {
  return bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

/** Where a conversation's topic opens: the order for staff or the distributor. */
function topicHref(c: Conversation, portal: boolean): string | null {
  if (c.topicType === "ORDER" && c.topicId) return portal ? `/portal/orders/${c.topicId}` : `/sales/orders/${c.topicId}`;
  return null;
}

export function Presence({ party }: { party: Conversation["other"] }) {
  const n = party.online ?? 0;
  const label = n > 0 ? onlineLabel(party.onlineNames) : party.type === "DESK" ? "Nobody online" : "Offline";
  return (
    <span className="inline-flex items-center gap-1.5 text-[12px] text-muted">
      <span className={cn("size-2 rounded-full", n > 0 ? "bg-good" : "bg-border-strong")} aria-hidden />
      {label}
    </span>
  );
}

export function Avatar({ label, type, size: s = "md" }: { label: string; type: string; size?: "sm" | "md" }) {
  return (
    <span aria-hidden className={cn("grid shrink-0 place-items-center rounded-full font-semibold",
      s === "sm" ? "size-9 text-[12px]" : "size-10 text-[13px]",
      type === "DESK" ? "bg-accent-soft text-accent-ink" : type === "CUSTOMER" ? "bg-gold-100 text-gold-800" : "bg-violet-soft text-violet")}>
      {initials(label)}
    </span>
  );
}

/**
 * One conversation: its messages (newest at the bottom, grouped by day), who is typing, "Seen", and the box to write in.
 * A conversation not started yet ({@code conversation.id} null) starts with the first message sent to {@code target}.
 */
export function ChatThread({ conversation, target, onStarted, onBack, actions, portal = false, compact = false }: {
  conversation: Conversation; target?: ChatTarget; onStarted?: (c: Conversation) => void; onBack?: () => void;
  /** In the corner chat window: the way back to the list shows on every screen, not only on phones. */
  actions?: React.ReactNode; portal?: boolean; compact?: boolean;
}) {
  const me = useMe();
  const qc = useQueryClient();
  const id = conversation.id;
  const fresh = useApi<Conversation>(id ? `${CONVERSATIONS}/${id}` : null, undefined, { refetchInterval: 15_000 });
  const c = fresh.data ?? conversation;
  const messages = useApi<ChatMessage[]>(id ? `${CONVERSATIONS}/${id}/messages` : null);
  const [older, setOlder] = React.useState<ChatMessage[]>([]);
  const [moreBefore, setMoreBefore] = React.useState<boolean | null>(null);
  const [loadingOlder, setLoadingOlder] = React.useState(false);
  const all = React.useMemo(() => [...older, ...(messages.data ?? [])], [older, messages.data]);
  const typing = useTyping(id, me.id ?? "");
  const scroller = React.useRef<HTMLDivElement>(null);
  const atBottom = React.useRef(true);
  const readUpTo = React.useRef(0);

  React.useEffect(() => { setOlder([]); setMoreBefore(null); readUpTo.current = 0; atBottom.current = true; }, [id]);
  React.useEffect(() => {
    if (messages.data && moreBefore === null) setMoreBefore(messages.data.length >= PAGE);
  }, [messages.data, moreBefore]);

  // This conversation is on screen: no chime for it.
  React.useEffect(() => {
    setLooking(id);
    return () => setLooking(null);
  }, [id]);

  // Keep the newest message in view, unless they have scrolled up to read.
  const lastId = all.length ? all[all.length - 1].id : 0;
  React.useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const mine = all.length > 0 && all[all.length - 1].senderId === me.id;
    if (atBottom.current || mine) el.scrollTop = el.scrollHeight;
  }, [lastId, typing.length, all, me.id]);

  // Read: what the other side wrote, while this is on screen.
  const lastTheirs = React.useMemo(() => [...all].reverse().find((m) => m.id > 0 && m.side !== c.mySide && m.kind === "TEXT")?.id ?? 0, [all, c.mySide]);
  React.useEffect(() => {
    if (!id) return;
    const mark = () => {
      if (document.visibilityState !== "visible" || lastTheirs <= readUpTo.current) return;
      readUpTo.current = lastTheirs;
      api(`${CONVERSATIONS}/${id}/read`, { method: "POST", body: { upTo: lastTheirs } })
        .then(() => qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CHAT) && !(q.queryKey[0] as string).endsWith("/messages") }))
        .catch(() => { readUpTo.current = 0; });
    };
    mark();
    document.addEventListener("visibilitychange", mark);
    return () => document.removeEventListener("visibilitychange", mark);
  }, [id, lastTheirs, qc]);

  const loadOlder = async () => {
    if (!id || !all.length) return;
    const el = scroller.current;
    const before = el ? el.scrollHeight - el.scrollTop : 0;
    setLoadingOlder(true);
    try {
      const page = await api<ChatMessage[]>(`${CONVERSATIONS}/${id}/messages`, { query: { before: all.find((m) => m.id > 0)?.id } });
      setOlder((o) => [...page, ...o]);
      setMoreBefore(page.length >= PAGE);
      requestAnimationFrame(() => { if (el) el.scrollTop = el.scrollHeight - before; });
    } catch (e) {
      toast.error(e instanceof ApiError ? e.message : "Couldn't load earlier messages.");
    } finally {
      setLoadingOlder(false);
    }
  };

  const claim = async () => {
    if (!id) return;
    try {
      const v = await api<Conversation>(`${CONVERSATIONS}/${id}/claim`, { method: "POST" });
      qc.setQueryData(conversationKey(id), v);
    } catch (e) {
      toast.error(e instanceof ApiError ? e.message : "Couldn't take it.");
    }
    qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CONVERSATIONS) });
  };
  const setStatus = async (to: "resolve" | "reopen") => {
    if (!id) return;
    try {
      const v = await api<Conversation>(`${CONVERSATIONS}/${id}/${to}`, { method: "POST" });
      qc.setQueryData(conversationKey(id), v);
      qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CONVERSATIONS) });
    } catch (e) {
      toast.error(e instanceof ApiError ? e.message : "Couldn't change it.");
    }
  };

  const href = topicHref(c, portal);
  const desk = c.me.type === "DESK";
  const takenByOther = desk && c.me.assigneeId && c.me.assigneeId !== me.id;
  const lastMine = [...all].reverse().find((m) => m.side === c.mySide && m.kind === "TEXT" && m.id > 0);

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex items-center gap-3 border-b border-border bg-surface px-4 py-3">
        {onBack ? (
          <button type="button" onClick={onBack} aria-label="Back to conversations" className={cn("-ml-1 rounded-md p-1.5 text-muted hover:bg-surface-3 hover:text-fg", !compact && "md:hidden")}>
            <ArrowLeft className="size-4" />
          </button>
        ) : null}
        <Avatar label={c.other.label} type={c.other.type} />
        <div className="min-w-0 flex-1">
          <div className="flex min-w-0 items-center gap-2">
            <h2 className="truncate text-[15px] font-semibold text-ink">{c.other.label}</h2>
            {c.status === "RESOLVED" ? <Badge tone="neutral" dot={false}>Resolved</Badge> : null}
          </div>
          <div className="mt-0.5 flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
            <Presence party={c.other} />
            {c.me.type === "DESK" && !c.watching ? <span className="text-[12px] text-faint">as {c.me.label}</span> : null}
            {c.watching ? <span className="text-[12px] text-faint">Supervising {c.me.label}</span> : null}
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          {id && desk && !c.me.assigneeId ? <Button size="sm" variant="primary" onClick={claim}><Hand />Take it</Button> : null}
          {id ? (
            <Menu trigger={<Button size="icon-sm" variant="ghost" aria-label="Conversation options"><span className="text-lg leading-none">⋯</span></Button>}
              items={[
                c.status === "OPEN" ? { label: "Mark resolved", icon: <Check />, onSelect: () => setStatus("resolve") } : { label: "Reopen", icon: <RotateCcw />, onSelect: () => setStatus("reopen") },
              ]} />
          ) : null}
          {actions}
        </div>
      </header>

      {c.topicRef || takenByOther ? (
        <div className="flex flex-wrap items-center gap-2 border-b border-border bg-surface-2/60 px-4 py-2 text-[12.5px]">
          {c.topicRef ? (
            href ? (
              <Link href={href} className="inline-flex items-center gap-1.5 rounded-full bg-surface px-2.5 py-1 font-medium text-ink ring-1 ring-border hover:ring-border-strong">
                <FileText className="size-3.5 text-faint" /><span className="font-mono">{c.topicRef}</span>
              </Link>
            ) : (
              <span className="inline-flex items-center gap-1.5 rounded-full bg-surface px-2.5 py-1 font-medium text-ink ring-1 ring-border">
                {c.topicType === "SLIP" ? <Truck className="size-3.5 text-faint" /> : <FileText className="size-3.5 text-faint" />}
                <span className="font-mono">{c.topicRef}</span>
              </span>
            )
          ) : null}
          {c.topicDetail ? <span className="truncate text-muted">{c.topicDetail}</span> : null}
          {takenByOther ? <span className="ml-auto text-muted">{c.me.assigneeName} has this</span> : null}
        </div>
      ) : null}

      <div ref={scroller} role="log" aria-live="polite" aria-label={`Messages with ${c.other.label}`}
        onScroll={(e) => { const el = e.currentTarget; atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 80; }}
        className="min-h-0 flex-1 overflow-y-auto bg-bg px-4 py-4 scrollbar-thin">
        {id && messages.isLoading ? (
          <div className="grid gap-3">{[0, 1, 2].map((i) => <Skeleton key={i} className={cn("h-12 w-2/3 rounded-2xl", i % 2 && "ml-auto")} />)}</div>
        ) : !all.length ? (
          <div className="grid h-full place-items-center text-center">
            <div className="max-w-xs">
              <Avatar label={c.other.label} type={c.other.type} />
              <p className="mt-3 text-sm font-semibold text-ink">{c.other.label}</p>
              <p className="mt-1 text-[13px] text-muted">{c.topicRef ? `About ${c.topicRef}` : "Say hello"}</p>
            </div>
          </div>
        ) : (
          <ol className="grid gap-1">
            {moreBefore ? (
              <li className="mb-2 flex justify-center">
                <Button size="sm" variant="ghost" onClick={loadOlder} loading={loadingOlder}>Earlier messages</Button>
              </li>
            ) : null}
            {all.map((m, i) => {
              const prev = all[i - 1];
              const newDay = !prev || day(prev.at) !== day(m.at);
              if (m.kind === "SYSTEM") {
                return (
                  <React.Fragment key={m.id}>
                    {newDay ? <DayDivider at={m.at} /> : null}
                    <li className="my-1.5 text-center text-[12px] text-faint">{m.body} · {time(m.at)}</li>
                  </React.Fragment>
                );
              }
              const mine = m.side === c.mySide;
              const grouped = !newDay && prev && prev.kind === "TEXT" && prev.senderId === m.senderId
                && new Date(m.at).getTime() - new Date(prev.at).getTime() < 5 * 60_000;
              const party = mine ? c.me : c.other;
              const showName = !grouped && ((mine && m.senderId !== me.id) || (!mine && party.type !== "USER"));
              return (
                <React.Fragment key={m.clientId ?? m.id}>
                  {newDay ? <DayDivider at={m.at} /> : null}
                  <li className={cn("flex flex-col", mine ? "items-end" : "items-start", !grouped && "mt-2")}>
                    {showName ? <span className="mb-1 px-1 text-[11.5px] font-medium text-muted">{m.senderName}</span> : null}
                    <div className={cn("max-w-[min(85%,34rem)] rounded-2xl px-3.5 py-2 text-[14px] leading-relaxed shadow-[0_1px_1px_rgba(11,27,51,.05)]",
                      mine ? "rounded-br-md bg-accent text-accent-fg" : "rounded-bl-md bg-surface text-fg ring-1 ring-border",
                      m.pending === "failed" && "opacity-70 ring-2 ring-bad")}>
                      {m.attachment ? <AttachmentView a={m.attachment} mine={mine} /> : null}
                      {m.body ? <p className="whitespace-pre-wrap break-words [overflow-wrap:anywhere]">{m.body}</p> : null}
                    </div>
                    <span className="mt-0.5 flex items-center gap-1 px-1 text-[11px] text-faint">
                      {m.pending === "sending" ? <><Spinner className="size-3" />Sending</>
                        : m.pending === "failed" ? <span className="text-bad">Not sent</span>
                        : <>
                            {time(m.at)}
                            {mine && lastMine?.id === m.id ? (c.otherReadId != null && c.otherReadId >= m.id
                              ? <span className="inline-flex items-center gap-0.5 text-accent-ink"><CheckCheck className="size-3.5" />Seen</span>
                              : <Check className="size-3.5" aria-label="Sent" />) : null}
                          </>}
                    </span>
                  </li>
                </React.Fragment>
              );
            })}
          </ol>
        )}
        {typing.length ? (
          <div className="mt-2 flex items-center gap-2 text-[12.5px] text-muted" aria-live="polite">
            <span className="chat-typing" aria-hidden><i /><i /><i /></span>
            {typing.length === 1 ? `${typing[0]} is typing` : `${typing.length} people are typing`}
          </div>
        ) : null}
      </div>

      {c.status === "RESOLVED" ? (
        <div className="border-t border-border bg-surface-2/60 px-4 py-2 text-center text-[12.5px] text-muted">
          Resolved{c.resolvedName ? ` by ${c.resolvedName}` : ""}. Writing opens it again.
        </div>
      ) : null}
      <Composer conversation={c} target={target} onStarted={onStarted} quickReplies={desk ? QUICK_REPLIES[c.me.key] ?? [] : []} />
    </div>
  );
}

function DayDivider({ at }: { at: string }) {
  return (
    <li className="my-3 flex items-center gap-3 text-[11.5px] font-medium text-faint" aria-hidden>
      <span className="h-px flex-1 bg-border" />{day(at)}<span className="h-px flex-1 bg-border" />
    </li>
  );
}

function AttachmentView({ a, mine }: { a: ChatAttachment; mine: boolean }) {
  const url = attachmentUrl(a.id);
  if (a.contentType.startsWith("image/")) {
    return (
      <a href={url} target="_blank" rel="noreferrer" className="mb-1.5 block overflow-hidden rounded-xl">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src={url} alt={a.fileName} loading="lazy" className="max-h-64 w-auto max-w-full object-cover" />
      </a>
    );
  }
  return (
    <a href={url} target="_blank" rel="noreferrer"
      className={cn("mb-1.5 flex items-center gap-2.5 rounded-xl px-3 py-2", mine ? "bg-white/15" : "bg-surface-2 ring-1 ring-border")}>
      <FileText className="size-5 shrink-0" />
      <span className="min-w-0">
        <span className="block truncate text-[13px] font-medium">{a.fileName}</span>
        <span className={cn("block text-[11.5px]", mine ? "opacity-80" : "text-muted")}>PDF · {size(a.size)}</span>
      </span>
    </a>
  );
}

/** The box to write in: Enter sends, Shift+Enter starts a new line; a photo or PDF goes with the message. */
function Composer({ conversation: c, target, onStarted, quickReplies }: {
  conversation: Conversation; target?: ChatTarget; onStarted?: (c: Conversation) => void; quickReplies: string[];
}) {
  const me = useMe();
  const qc = useQueryClient();
  const [text, setText] = React.useState("");
  const [file, setFile] = React.useState<ChatAttachment | null>(null);
  const [uploading, setUploading] = React.useState(false);
  const [busy, setBusy] = React.useState(false);
  const area = React.useRef<HTMLTextAreaElement>(null);
  const picker = React.useRef<HTMLInputElement>(null);
  const lastTyping = React.useRef(0);
  const id = c.id;

  React.useEffect(() => {
    const el = area.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  }, [text]);

  const typing = () => {
    if (!id || Date.now() - lastTyping.current < 3000) return;
    lastTyping.current = Date.now();
    api(`${CONVERSATIONS}/${id}/typing`, { method: "POST" }).catch(() => undefined);
  };

  const attach = async (picked: File | undefined) => {
    if (!picked) return;
    if (!["image/jpeg", "image/png", "application/pdf"].includes(picked.type)) {
      toast.error("Attach a photo (JPG or PNG) or a PDF.");
      return;
    }
    setUploading(true);
    try {
      const small = picked.type.startsWith("image/") ? await shrinkImage(picked) : picked;
      if (small.size > 5 * 1024 * 1024) throw new Error("Attach a file of 5 MB or less.");
      const form = new FormData();
      form.append("file", small, picked.name);
      setFile(await api<ChatAttachment>(`${CHAT}/attachments`, { method: "POST", body: form }));
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "Couldn't attach it.");
    } finally {
      setUploading(false);
      if (picker.current) picker.current.value = "";
    }
  };

  const send = async (retry?: ChatMessage) => {
    const body = retry ? retry.body : text.trim();
    const attachment = retry ? retry.attachment : file;
    if ((!body && !attachment) || busy) return;
    const clientId = retry?.clientId ?? newId();
    if (!id) {
      // The first message starts the conversation.
      if (!target) return;
      setBusy(true);
      try {
        const started = await api<Conversation>(CONVERSATIONS, { method: "POST", body: { ...target, body, clientId, attachmentId: attachment?.id } });
        setText("");
        setFile(null);
        onStarted?.(started);
        qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CHAT) });
      } catch (e) {
        toast.error(e instanceof ApiError ? e.message : "Couldn't send it. Try again.");
      } finally {
        setBusy(false);
      }
      return;
    }
    const temp: ChatMessage = {
      id: -Date.now(), conversationId: id, clientId, side: c.mySide, senderId: me.id ?? "", senderName: me.name ?? "",
      kind: "TEXT", body, attachment, at: new Date().toISOString(), pending: "sending",
    };
    const key = messagesKey(id);
    qc.setQueryData<ChatMessage[]>(key, (old) => [...(old ?? []).filter((m) => m.clientId !== clientId), temp]);
    if (!retry) {
      setText("");
      setFile(null);
    }
    try {
      const saved = await api<ChatMessage>(`${CONVERSATIONS}/${id}/messages`, { method: "POST", body: { body, clientId, attachmentId: attachment?.id } });
      qc.setQueryData<ChatMessage[]>(key, (old) => {
        const list = old ?? [];
        if (list.some((m) => m.id === saved.id)) return list.filter((m) => m.clientId !== clientId || m.id === saved.id);
        return list.map((m) => (m.clientId === clientId ? saved : m));
      });
      qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CHAT) && !(q.queryKey[0] as string).endsWith("/messages") });
    } catch (e) {
      qc.setQueryData<ChatMessage[]>(key, (old) => (old ?? []).map((m) => (m.clientId === clientId ? { ...m, pending: "failed" as const } : m)));
      toast.error(e instanceof ApiError ? e.message : "Not sent. Tap the message to try again.", {
        action: { label: "Try again", onClick: () => send({ ...temp, pending: "failed" }) },
      });
    }
  };

  return (
    <div className="border-t border-border bg-surface px-3 py-3">
      {file || uploading ? (
        <div className="mb-2 flex items-center gap-2 rounded-lg bg-surface-2 px-3 py-2 text-[13px] ring-1 ring-border">
          {uploading ? <Spinner /> : <Paperclip className="size-4 text-faint" />}
          <span className="min-w-0 flex-1 truncate">{uploading ? "Attaching…" : file?.fileName}</span>
          {file ? <button type="button" onClick={() => setFile(null)} aria-label="Remove attachment" className="rounded p-1 text-faint hover:text-fg"><X className="size-3.5" /></button> : null}
        </div>
      ) : null}
      <div className="flex items-end gap-2">
        <input ref={picker} type="file" accept="image/jpeg,image/png,application/pdf" className="hidden" onChange={(e) => attach(e.target.files?.[0])} />
        <Button size="icon" variant="ghost" aria-label="Attach a photo or PDF" onClick={() => picker.current?.click()} disabled={uploading}><Paperclip /></Button>
        {quickReplies.length ? (
          <Menu align="start" trigger={<Button size="icon" variant="ghost" aria-label="Quick replies"><MessageSquareReply /></Button>}
            items={quickReplies.map((r) => ({ label: r, onSelect: () => { setText(r); area.current?.focus(); } }))} />
        ) : null}
        <label className="sr-only" htmlFor={`chat-box-${id ?? "new"}`}>Message</label>
        <textarea id={`chat-box-${id ?? "new"}`} ref={area} rows={1} value={text} maxLength={4000} placeholder="Write a message"
          onChange={(e) => { setText(e.target.value); typing(); }}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              send();
            }
          }}
          className="max-h-40 min-h-10 flex-1 resize-none rounded-xl border border-border bg-bg px-3.5 py-2.5 text-[14px] leading-5 text-fg outline-none placeholder:text-faint focus:border-accent focus:ring-2 focus:ring-accent/20" />
        <Button size="icon" variant="primary" aria-label="Send" onClick={() => send()} disabled={(!text.trim() && !file) || uploading} loading={busy}><SendHorizontal /></Button>
      </div>
    </div>
  );
}
