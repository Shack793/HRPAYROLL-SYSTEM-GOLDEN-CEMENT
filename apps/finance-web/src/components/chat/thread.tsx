"use client";

import { cn, Menu, Skeleton, Spinner, time, toast } from "@pms/ui";
import { useQueryClient } from "@tanstack/react-query";
import {
  ArrowDown, ArrowLeft, Check, CheckCheck, ChevronRight, Copy, FileText, Hand, MoreHorizontal, Paperclip, RotateCcw, SendHorizontal,
  Smile, Truck, X,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { api, ApiError, useApi } from "@/lib/api";
import {
  attachmentUrl, CHAT, type ChatAttachment, type ChatMessage, type ChatTarget, type Conversation, conversationKey, CONVERSATIONS,
  EMOJI, initials, messagesKey, onlineLabel, QUICK_REPLIES, setLooking, STARTERS, useTyping, waited, waiting,
} from "@/lib/chat";
import { useMe } from "@/lib/me";
import { shrinkImage } from "@/lib/shrink-image";

const PAGE = 50;
const LIMIT = 4000;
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

const invalidateChat = (qc: ReturnType<typeof useQueryClient>, withMessages = false) =>
  qc.invalidateQueries({
    predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(CHAT)
      && (withMessages || !(q.queryKey[0] as string).endsWith("/messages")),
  });

export function Presence({ party }: { party: Conversation["other"] }) {
  const n = party.online ?? 0;
  return (
    <span className="inline-flex items-center gap-1.5 text-[12px] text-muted">
      <span className={cn("size-2 rounded-full", n > 0 ? "bg-good" : "bg-border-strong")} aria-hidden />
      {presenceLabel(party)}
    </span>
  );
}

function presenceLabel(party: Conversation["other"]): string {
  return (party.online ?? 0) > 0 ? onlineLabel(party.onlineNames) : party.type === "DESK" ? "Nobody online" : "Offline";
}

export function Avatar({ label, type, size: s = "md", online, ring }: {
  label: string; type: string; size?: "xs" | "sm" | "md" | "lg"; online?: boolean; ring?: boolean;
}) {
  return (
    <span aria-hidden className="relative inline-flex shrink-0">
      <span className={cn("chat-avatar grid place-items-center rounded-full font-semibold",
        s === "xs" ? "size-7 text-[10.5px]" : s === "sm" ? "size-9 text-[12px]" : s === "lg" ? "size-14 text-[17px]" : "size-10 text-[13px]",
        type === "DESK" ? "chat-avatar-desk" : type === "CUSTOMER" ? "chat-avatar-customer" : "chat-avatar-user",
        ring && "ring-2 ring-white/30")}>
        {initials(label)}
      </span>
      {online !== undefined ? (
        <span className={cn("absolute -bottom-0.5 -right-0.5 rounded-full ring-2 ring-[var(--chat-ring,var(--surface))]",
          s === "xs" ? "size-2.5" : "size-3", online ? "chat-online bg-good" : "bg-border-strong")} />
      ) : null}
    </span>
  );
}

type ComposerHandle = { attach: (f: File) => void; retry: (m: ChatMessage) => void };

/**
 * One conversation: its messages (newest at the bottom, grouped by day and by sender), who is typing, "Seen", and the box
 * to write in. A conversation not started yet ({@code conversation.id} null) starts with the first message sent to
 * {@code target}. In the corner window ({@code compact}) the header carries the brand colours.
 */
export function ChatThread({ conversation, target, onStarted, onBack, actions, menu = [], portal = false, compact = false }: {
  conversation: Conversation; target?: ChatTarget; onStarted?: (c: Conversation) => void; onBack?: () => void;
  /** In the corner chat window: the way back to the list shows on every screen, not only on phones. */
  actions?: React.ReactNode;
  /** More choices for the conversation's "⋯" menu. */
  menu?: { label: string; icon?: React.ReactNode; onSelect: () => void }[];
  portal?: boolean; compact?: boolean;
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
  const composer = React.useRef<ComposerHandle>(null);
  const [away, setAway] = React.useState(false);
  const [below, setBelow] = React.useState(0);
  const [dragging, setDragging] = React.useState(false);
  // Messages already on screen when the conversation opened don't animate in; those that arrive afterwards do.
  const seenIds = React.useRef<Set<number | string> | null>(null);

  React.useEffect(() => {
    setOlder([]); setMoreBefore(null); readUpTo.current = 0; atBottom.current = true; setAway(false); setBelow(0); seenIds.current = null;
  }, [id]);
  React.useEffect(() => {
    if (messages.data && moreBefore === null) setMoreBefore(messages.data.length >= PAGE);
  }, [messages.data, moreBefore]);
  React.useEffect(() => {
    if (!messages.isLoading && seenIds.current === null) seenIds.current = new Set(all.map((m) => m.clientId ?? m.id));
  }, [messages.isLoading, all]);

  // This conversation is on screen: no chime for it.
  React.useEffect(() => {
    setLooking(id);
    return () => setLooking(null);
  }, [id]);

  // Keep the newest message in view, unless they have scrolled up to read: then count what arrived below.
  const lastId = all.length ? all[all.length - 1].id : 0;
  const lastCount = React.useRef(all.length);
  React.useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const last = all[all.length - 1];
    const mine = !!last && last.senderId === me.id;
    if (atBottom.current || mine) {
      el.scrollTop = el.scrollHeight;
      setBelow(0);
    } else if (all.length > lastCount.current) {
      setBelow((n) => n + (all.length - lastCount.current));
    }
    lastCount.current = all.length;
  }, [lastId, typing.length, all, me.id]);

  const toBottom = () => {
    const el = scroller.current;
    if (!el) return;
    el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
    atBottom.current = true;
    setAway(false);
    setBelow(0);
  };

  // Read: what the other side wrote, while this is on screen.
  const lastTheirs = React.useMemo(() => [...all].reverse().find((m) => m.id > 0 && m.side !== c.mySide && m.kind === "TEXT")?.id ?? 0, [all, c.mySide]);
  React.useEffect(() => {
    if (!id) return;
    const mark = () => {
      if (document.visibilityState !== "visible" || lastTheirs <= readUpTo.current) return;
      readUpTo.current = lastTheirs;
      api(`${CONVERSATIONS}/${id}/read`, { method: "POST", body: { upTo: lastTheirs } })
        .then(() => invalidateChat(qc))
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
      page.forEach((m) => seenIds.current?.add(m.clientId ?? m.id));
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
  const online = (c.other.online ?? 0) > 0;
  const wait = desk && !c.me.assigneeId ? waiting(c.waitingSince) : null;
  const chips = desk ? QUICK_REPLIES[c.me.key] ?? [] : c.other.type === "DESK" && !all.some((m) => m.side === c.mySide) ? STARTERS[c.other.key] ?? [] : [];

  const drop = (e: React.DragEvent) => {
    if (!e.dataTransfer.types.includes("Files")) return;
    e.preventDefault();
    setDragging(false);
    const f = e.dataTransfer.files?.[0];
    if (f) composer.current?.attach(f);
  };

  return (
    <div className="chat-thread flex h-full min-h-0 flex-col">
      <header className={cn("chat-head relative flex items-center gap-2.5 px-3.5 py-3", compact ? "chat-brand" : "border-b border-border bg-surface")}>
        {onBack ? (
          <button type="button" onClick={onBack} aria-label="Back to conversations" className={cn("chat-icon-btn -ml-1", !compact && "md:hidden")}>
            <ArrowLeft />
          </button>
        ) : null}
        <Avatar label={c.other.label} type={c.other.type} online={online} ring={compact} />
        <div className="min-w-0 flex-1">
          <div className="flex min-w-0 items-center gap-2">
            <h2 title={c.other.label} className={cn("truncate text-[15px] font-semibold leading-tight", compact ? "text-white" : "text-ink")}>{c.other.label}</h2>
            {c.status === "RESOLVED" ? <span className="chat-pill">Resolved</span> : null}
          </div>
          <p className={cn("mt-1 flex min-w-0 items-center gap-1.5 text-[12px] leading-none", compact ? "text-white/75" : "text-muted")}>
            <span className={cn("size-2 shrink-0 rounded-full", online ? "bg-good" : compact ? "bg-white/35" : "bg-border-strong")} aria-hidden />
            <span className="truncate">
              {presenceLabel(c.other)}
              {desk && !c.watching ? ` · as ${c.me.label}` : ""}
              {c.watching ? ` · Supervising ${c.me.label}` : ""}
            </span>
          </p>
        </div>
        <div className="flex shrink-0 items-center gap-0.5">
          {id ? (
            <Menu trigger={<button type="button" className="chat-icon-btn" aria-label="Conversation options"><MoreHorizontal /></button>}
              items={[
                c.status === "OPEN" ? { label: "Mark resolved", icon: <Check />, onSelect: () => setStatus("resolve") } : { label: "Reopen", icon: <RotateCcw />, onSelect: () => setStatus("reopen") },
                ...(c.topicRef ? [{ label: `Copy ${c.topicRef}`, icon: <Copy />, onSelect: () => copy(c.topicRef ?? "") }] : []),
                ...menu,
              ]} />
          ) : null}
          {actions}
        </div>
      </header>

      {id && desk && !c.me.assigneeId ? (
        <div className="chat-take flex items-center gap-3 border-b border-border px-3.5 py-2.5">
          <span className="grid size-8 shrink-0 place-items-center rounded-full bg-warn-soft text-warn"><Hand className="size-4" /></span>
          <div className="min-w-0 flex-1 leading-tight">
            <p className="text-[13px] font-semibold text-ink">Not taken yet</p>
            <p className="mt-0.5 truncate text-[12px] text-muted">{wait ? (wait.minutes < 1 ? "Just asked · " : `Waiting ${waited(wait.minutes)} · `) : ""}answer for {c.me.label}</p>
          </div>
          <button type="button" onClick={claim} className="chat-cta inline-flex h-8 shrink-0 items-center gap-1.5 rounded-full px-3.5 text-[13px] font-semibold">
            <Hand className="size-3.5" />Take it
          </button>
        </div>
      ) : takenByOther ? (
        <div className="flex items-center gap-2 border-b border-border bg-surface-2/70 px-3.5 py-2 text-[12.5px] text-muted">
          <Avatar label={c.me.assigneeName ?? "?"} type="USER" size="xs" />
          <span className="truncate"><b className="font-semibold text-ink">{c.me.assigneeName}</b> has this</span>
        </div>
      ) : null}

      {c.topicRef ? <Topic c={c} href={href} /> : null}

      <div className="relative min-h-0 flex-1"
        onDragOver={(e) => { if (e.dataTransfer.types.includes("Files")) { e.preventDefault(); setDragging(true); } }}
        onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setDragging(false); }}
        onDrop={drop}>
        <div ref={scroller} role="log" aria-live="polite" aria-label={`Messages with ${c.other.label}`}
          onScroll={(e) => {
            const el = e.currentTarget;
            atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
            setAway(!atBottom.current);
            if (atBottom.current) setBelow(0);
          }}
          className="chat-wall h-full overflow-y-auto px-3.5 py-4 scrollbar-thin">
          {id && messages.isLoading ? (
            <div className="grid gap-3">{[0, 1, 2].map((i) => <Skeleton key={i} className={cn("h-12 w-2/3 rounded-2xl", i % 2 && "ml-auto")} />)}</div>
          ) : !all.length ? (
            <div className="grid h-full place-items-center text-center">
              <div className="max-w-xs">
                <span className="inline-flex"><Avatar label={c.other.label} type={c.other.type} size="lg" online={online} /></span>
                <p className="mt-3 text-[15px] font-semibold text-ink">{c.other.label}</p>
                <p className="mt-1 text-[13px] text-muted">{c.topicRef ? `About ${c.topicRef}` : online ? presenceLabel(c.other) : "Say hello"}</p>
              </div>
            </div>
          ) : (
            <ol className="grid">
              {moreBefore ? (
                <li className="mb-3 flex justify-center">
                  <button type="button" onClick={loadOlder} disabled={loadingOlder} className="chat-pill-btn">
                    {loadingOlder ? <Spinner className="size-3.5" /> : null}Earlier messages
                  </button>
                </li>
              ) : null}
              {all.map((m, i) => {
                const prev = all[i - 1];
                const next = all[i + 1];
                const newDay = !prev || day(prev.at) !== day(m.at);
                const isNew = seenIds.current !== null && !seenIds.current.has(m.clientId ?? m.id);
                if (m.kind === "SYSTEM") {
                  return (
                    <React.Fragment key={m.id}>
                      {newDay ? <DayDivider at={m.at} /> : null}
                      <li className={cn("my-2 flex justify-center", isNew && "chat-pop")}>
                        <span className="chat-system">{m.body} · {time(m.at)}</span>
                      </li>
                    </React.Fragment>
                  );
                }
                const mine = m.side === c.mySide;
                const sameRun = (a: ChatMessage | undefined, b: ChatMessage) => !!a && a.kind === "TEXT" && a.senderId === b.senderId
                  && day(a.at) === day(b.at) && Math.abs(new Date(b.at).getTime() - new Date(a.at).getTime()) < 5 * 60_000;
                const grouped = !newDay && sameRun(prev, m);
                const endOfRun = !next || !sameRun(next, m) || day(next.at) !== day(m.at);
                const party = mine ? c.me : c.other;
                const showName = !grouped && ((mine && m.senderId !== me.id) || (!mine && party.type !== "USER"));
                const seen = mine && m.id > 0 && c.otherReadId != null && c.otherReadId >= m.id;
                return (
                  <React.Fragment key={m.clientId ?? m.id}>
                    {newDay ? <DayDivider at={m.at} /> : null}
                    <li className={cn("group flex items-end gap-2", mine ? "justify-end" : "justify-start", grouped ? "mt-[3px]" : "mt-3", isNew && "chat-pop")}>
                      {!mine ? (endOfRun ? <Avatar label={m.senderName || c.other.label} type={c.other.type} size="xs" /> : <span className="w-7 shrink-0" aria-hidden />) : null}
                      <div className={cn("flex min-w-0 max-w-[82%] flex-col", mine ? "items-end" : "items-start")}>
                        {showName ? <span className="mb-1 px-1 text-[11.5px] font-medium text-muted">{m.senderName}</span> : null}
                        <div className={cn("flex items-center gap-1", mine ? "flex-row-reverse" : "flex-row")}>
                          <div className={cn("chat-bubble", mine ? "chat-bubble-mine" : "chat-bubble-theirs",
                            endOfRun && (mine ? "rounded-br-md" : "rounded-bl-md"), m.pending === "failed" && "chat-bubble-failed")}>
                            {m.attachment ? <AttachmentView a={m.attachment} mine={mine} /> : null}
                            {m.body ? <p className="inline whitespace-pre-wrap break-words [overflow-wrap:anywhere]">{m.body}</p> : null}
                            <span className="chat-meta">
                              {m.pending === "sending" ? <Spinner className="size-3" /> : time(m.at)}
                              {mine && m.pending !== "sending" && m.pending !== "failed" ? (seen ? <CheckCheck className="chat-tick-seen" aria-hidden /> : <Check aria-hidden />) : null}
                            </span>
                          </div>
                          {m.body ? (
                            <button type="button" onClick={() => copy(m.body)} aria-label="Copy message"
                              className="chat-hover-action opacity-0 transition-opacity group-hover:opacity-100 focus-visible:opacity-100">
                              <Copy />
                            </button>
                          ) : null}
                        </div>
                        {m.pending === "failed" ? (
                          <button type="button" onClick={() => composer.current?.retry(m)} className="mt-1 inline-flex items-center gap-1 px-1 text-[11.5px] font-medium text-bad hover:underline">
                            <RotateCcw className="size-3" />Not sent · Try again
                          </button>
                        ) : mine && lastMine?.id === m.id && seen ? (
                          <span className="mt-1 inline-flex items-center gap-1 px-1 text-[11px] font-medium text-accent-ink"><CheckCheck className="size-3.5" aria-hidden />Seen</span>
                        ) : null}
                      </div>
                    </li>
                  </React.Fragment>
                );
              })}
            </ol>
          )}
          {typing.length ? (
            <div className="chat-pop mt-3 flex items-end gap-2">
              <Avatar label={typing[0]} type={c.other.type} size="xs" />
              <div className="chat-bubble chat-bubble-theirs rounded-bl-md py-3"><span className="chat-typing" aria-hidden><i /><i /><i /></span></div>
              <span className="mb-1 text-[11.5px] text-muted" aria-live="polite">{typing.length === 1 ? `${typing[0]} is typing` : `${typing.length} people are typing`}</span>
            </div>
          ) : null}
        </div>
        {away ? (
          <button type="button" onClick={toBottom} aria-label={below ? `${below} new, go to the latest` : "Go to the latest"}
            className="chat-jump absolute bottom-3 left-1/2 inline-flex -translate-x-1/2 items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[12.5px] font-semibold">
            <ArrowDown className="size-3.5" />{below ? `${below} new` : "Latest"}
          </button>
        ) : null}
        {dragging ? (
          <div className="pointer-events-none absolute inset-2 grid place-items-center rounded-2xl border-2 border-dashed border-accent bg-accent-soft/85 text-accent-ink backdrop-blur-sm">
            <div className="text-center">
              <Paperclip className="mx-auto size-6" />
              <p className="mt-2 text-[13.5px] font-semibold">Drop a photo or PDF</p>
            </div>
          </div>
        ) : null}
      </div>

      {c.status === "RESOLVED" ? (
        <div className="border-t border-border bg-surface-2/60 px-4 py-2 text-center text-[12.5px] text-muted">
          Resolved{c.resolvedName ? ` by ${c.resolvedName}` : ""}. Writing opens it again.
        </div>
      ) : null}
      <Composer ref={composer} conversation={c} target={target} onStarted={onStarted} chips={chips} chipsLabel={desk ? "Quick replies" : "Suggestions"} />
    </div>
  );
}

function copy(text: string) {
  navigator.clipboard?.writeText(text).then(() => toast.success("Copied"), () => toast.error("Couldn't copy it."));
}

function Topic({ c, href }: { c: Conversation; href: string | null }) {
  const body = (
    <>
      <span className="grid size-9 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent-ink">
        {c.topicType === "SLIP" ? <Truck className="size-4" /> : <FileText className="size-4" />}
      </span>
      <span className="min-w-0 flex-1 leading-tight">
        <span className="block font-mono text-[13px] font-semibold tracking-tight text-ink">{c.topicRef}</span>
        {c.topicDetail ? <span className="mt-0.5 block truncate text-[12px] text-muted">{c.topicDetail}</span> : null}
      </span>
      {href ? <ChevronRight className="size-4 shrink-0 text-faint transition-transform group-hover:translate-x-0.5" /> : null}
    </>
  );
  return (
    <div className="border-b border-border bg-surface-2/70 px-3.5 py-2">
      {href ? (
        <Link href={href} className="group flex items-center gap-3 rounded-xl bg-surface px-2.5 py-2 ring-1 ring-border transition hover:ring-accent/50">{body}</Link>
      ) : (
        <div className="flex items-center gap-3 rounded-xl bg-surface px-2.5 py-2 ring-1 ring-border">{body}</div>
      )}
    </div>
  );
}

function DayDivider({ at }: { at: string }) {
  return (
    <li className="my-3 flex justify-center" aria-hidden>
      <span className="chat-day">{day(at)}</span>
    </li>
  );
}

function AttachmentView({ a, mine }: { a: ChatAttachment; mine: boolean }) {
  const url = attachmentUrl(a.id);
  if (a.contentType.startsWith("image/")) {
    return (
      <a href={url} target="_blank" rel="noreferrer" className="-mx-1.5 -mt-0.5 mb-1.5 block overflow-hidden rounded-xl">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src={url} alt={a.fileName} loading="lazy" className="max-h-64 w-auto max-w-full object-cover transition-transform duration-300 hover:scale-[1.02]" />
      </a>
    );
  }
  return (
    <a href={url} target="_blank" rel="noreferrer"
      className={cn("mb-1.5 flex items-center gap-2.5 rounded-xl px-3 py-2", mine ? "bg-white/15" : "bg-surface-2 ring-1 ring-border")}>
      <span className={cn("grid size-9 shrink-0 place-items-center rounded-lg", mine ? "bg-white/20" : "bg-bad-soft text-bad")}><FileText className="size-4.5" /></span>
      <span className="min-w-0">
        <span className="block truncate text-[13px] font-medium">{a.fileName}</span>
        <span className={cn("block text-[11.5px]", mine ? "opacity-80" : "text-muted")}>PDF · {size(a.size)}</span>
      </span>
    </a>
  );
}

/**
 * The box to write in: Enter sends, Shift+Enter starts a new line. A photo or PDF goes with the message: picked, dropped on
 * the conversation or pasted. One-tap answers (a desk's quick replies, a distributor's usual questions) sit above it.
 */
const Composer = React.forwardRef<ComposerHandle, {
  conversation: Conversation; target?: ChatTarget; onStarted?: (c: Conversation) => void; chips: string[]; chipsLabel: string;
}>(function Composer({ conversation: c, target, onStarted, chips, chipsLabel }, ref) {
  const me = useMe();
  const qc = useQueryClient();
  const [text, setText] = React.useState("");
  const [file, setFile] = React.useState<ChatAttachment | null>(null);
  const [uploading, setUploading] = React.useState(false);
  const [busy, setBusy] = React.useState(false);
  const [faces, setFaces] = React.useState(false);
  const area = React.useRef<HTMLTextAreaElement>(null);
  const picker = React.useRef<HTMLInputElement>(null);
  const facesBox = React.useRef<HTMLDivElement>(null);
  const lastTyping = React.useRef(0);
  const id = c.id;

  React.useEffect(() => {
    const el = area.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  }, [text]);

  React.useEffect(() => {
    if (!faces) return;
    const away = (e: MouseEvent) => { if (!facesBox.current?.contains(e.target as Node)) setFaces(false); };
    document.addEventListener("mousedown", away);
    return () => document.removeEventListener("mousedown", away);
  }, [faces]);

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
      form.append("file", small, picked.name || "photo.png");
      setFile(await api<ChatAttachment>(`${CHAT}/attachments`, { method: "POST", body: form }));
      area.current?.focus();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "Couldn't attach it.");
    } finally {
      setUploading(false);
      if (picker.current) picker.current.value = "";
    }
  };

  const insert = (s: string) => {
    const el = area.current;
    const start = el?.selectionStart ?? text.length;
    const end = el?.selectionEnd ?? text.length;
    setText(text.slice(0, start) + s + text.slice(end));
    requestAnimationFrame(() => { el?.focus(); el?.setSelectionRange(start + s.length, start + s.length); });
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
        invalidateChat(qc, true);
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
      invalidateChat(qc);
    } catch (e) {
      qc.setQueryData<ChatMessage[]>(key, (old) => (old ?? []).map((m) => (m.clientId === clientId ? { ...m, pending: "failed" as const } : m)));
      toast.error(e instanceof ApiError ? e.message : "Not sent. Try it again.");
    }
  };

  React.useImperativeHandle(ref, () => ({ attach: (f: File) => { void attach(f); }, retry: (m: ChatMessage) => { void send(m); } }));

  const ready = (!!text.trim() || !!file) && !uploading;

  return (
    <div className="chat-composer border-t border-border bg-surface px-3 pb-3 pt-2.5">
      {chips.length && !text && !file ? (
        <div role="group" aria-label={chipsLabel} className="chat-fade -mx-3 mb-2.5 flex gap-1.5 overflow-x-auto px-3 pb-0.5 scrollbar-none">
          {chips.map((r) => (
            <button key={r} type="button" onClick={() => { setText(r); area.current?.focus(); }} className="chat-chip shrink-0">{r}</button>
          ))}
        </div>
      ) : null}
      {file || uploading ? (
        <div className="chat-pop mb-2 flex items-center gap-2.5 rounded-xl bg-surface-2 p-2 text-[13px] ring-1 ring-border">
          {uploading ? (
            <span className="grid size-11 place-items-center rounded-lg bg-surface-3"><Spinner /></span>
          ) : file?.contentType.startsWith("image/") ? (
            // eslint-disable-next-line @next/next/no-img-element
            <img src={attachmentUrl(file.id)} alt="" className="size-11 rounded-lg object-cover ring-1 ring-border" />
          ) : (
            <span className="grid size-11 place-items-center rounded-lg bg-bad-soft text-bad"><FileText className="size-5" /></span>
          )}
          <span className="min-w-0 flex-1 leading-tight">
            <span className="block truncate font-medium text-ink">{uploading ? "Attaching…" : file?.fileName}</span>
            {file ? <span className="mt-0.5 block text-[11.5px] text-muted">{file.contentType === "application/pdf" ? "PDF" : "Photo"} · {size(file.size)}</span> : null}
          </span>
          {file ? <button type="button" onClick={() => setFile(null)} aria-label="Remove attachment" className="chat-icon-btn"><X /></button> : null}
        </div>
      ) : null}
      <div className="chat-box group flex items-end gap-1 rounded-2xl border border-border bg-bg p-1.5 transition">
        <input ref={picker} type="file" accept="image/jpeg,image/png,application/pdf" className="hidden" onChange={(e) => attach(e.target.files?.[0])} />
        <button type="button" className="chat-icon-btn size-9" aria-label="Attach a photo or PDF" onClick={() => picker.current?.click()} disabled={uploading}><Paperclip /></button>
        <div ref={facesBox} className="relative"
          onKeyDown={(e) => { if (e.key === "Escape" && faces) { e.stopPropagation(); setFaces(false); area.current?.focus(); } }}>
          <button type="button" className="chat-icon-btn size-9" aria-label="Add an emoji" aria-expanded={faces} onClick={() => setFaces((f) => !f)}><Smile /></button>
          {faces ? (
            <div role="menu" aria-label="Emoji"
              className="chat-pop absolute bottom-11 left-0 z-10 grid w-[232px] grid-cols-8 gap-0.5 rounded-2xl border border-border bg-surface p-2 shadow-pop">
              {EMOJI.map((e) => (
                <button key={e} type="button" role="menuitem" onClick={() => { insert(e); setFaces(false); }}
                  className="grid size-7 place-items-center rounded-lg text-[17px] transition-transform hover:scale-125 hover:bg-surface-3">{e}</button>
              ))}
            </div>
          ) : null}
        </div>
        <label className="sr-only" htmlFor={`chat-box-${id ?? "new"}`}>Message</label>
        <textarea id={`chat-box-${id ?? "new"}`} ref={area} rows={1} value={text} maxLength={LIMIT} placeholder="Write a message"
          onChange={(e) => { setText(e.target.value); typing(); }}
          onPaste={(e) => {
            const f = Array.from(e.clipboardData.files ?? []).find((x) => x.type.startsWith("image/"));
            if (f) { e.preventDefault(); void attach(f); }
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              send();
            }
          }}
          className="max-h-40 min-h-9 flex-1 resize-none bg-transparent px-1.5 py-2 text-[14px] leading-5 text-fg outline-none placeholder:text-faint" />
        <button type="button" aria-label="Send" onClick={() => send()} disabled={!ready || busy} className={cn("chat-send grid size-9 shrink-0 place-items-center rounded-xl", ready && "is-ready")}>
          {busy ? <Spinner className="size-4" /> : <SendHorizontal className="size-4" />}
        </button>
      </div>
      <div className="mt-1.5 flex items-center justify-between gap-3 px-1 text-[11px] text-faint">
        <span className="hidden md:inline">Enter to send · Shift + Enter for a new line</span>
        {text.length > LIMIT - 400 ? <span className={cn("ml-auto tabular", text.length >= LIMIT && "text-bad")}>{text.length} / {LIMIT}</span> : null}
      </div>
    </div>
  );
});
