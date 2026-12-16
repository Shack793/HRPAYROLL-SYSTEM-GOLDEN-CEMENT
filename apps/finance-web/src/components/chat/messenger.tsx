"use client";

import { Badge, Button, cn, EmptyState, Input, Segmented, Skeleton, time, Tooltip, toast } from "@pms/ui";
import { BellRing, MessagesSquare, Paperclip, Plus, Search, Truck, Volume2, VolumeX } from "lucide-react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { api, ApiError, useApi } from "@/lib/api";
import {
  type ChatTarget, type ChatUnread, type Conversation, CONVERSATIONS, desksOf, setSound, soundOn, UNREAD, waited, waiting,
} from "@/lib/chat";
import { useMe } from "@/lib/me";
import { NewChat } from "./new-chat";
import { Avatar, ChatThread } from "./thread";

type Filter = "all" | "unread" | "unassigned" | "mine" | "trucks";

function useDebounced<T>(value: T, ms = 300): T {
  const [v, setV] = React.useState(value);
  React.useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

/** Every conversation on the left, newest first; the one chosen on the right. On a phone, one at a time. */
export function Messenger({ portal = false }: { portal?: boolean }) {
  const me = useMe();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const selected = params.get("c");
  const atDesk = !portal && (desksOf(me.roles).length > 0 || (me.roles ?? []).includes("operations_supervisor"));
  const [filter, setFilter] = React.useState<Filter>("all");
  const [q, setQ] = React.useState("");
  const query = useDebounced(q.trim());
  const [newOpen, setNewOpen] = React.useState(false);
  const [draft, setDraft] = React.useState<{ conversation: Conversation; target: ChatTarget } | null>(null);
  const list = useApi<Conversation[]>(CONVERSATIONS, { filter, q: query }, { keepPrevious: true, refetchInterval: 60_000 });
  const unread = useApi<ChatUnread>(UNREAD);
  const one = useApi<Conversation>(selected && !list.data?.some((c) => c.id === selected) ? `${CONVERSATIONS}/${selected}` : null);
  const current = draft?.conversation ?? list.data?.find((c) => c.id === selected) ?? one.data ?? null;
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(t);
  }, []);

  const choose = (id: string | null) => {
    setDraft(null);
    router.replace(id ? `${pathname}?c=${id}` : pathname, { scroll: false });
  };

  const start = async (target: ChatTarget) => {
    try {
      const c = await api<Conversation>(CONVERSATIONS, { method: "POST", body: target });
      if (c.id) choose(c.id);
      else setDraft({ conversation: c, target });
    } catch (e) {
      toast.error(e instanceof ApiError ? e.message : "Couldn't open that conversation.");
    }
  };

  const filters: { value: Filter; label: string; count?: number }[] = [
    { value: "all", label: "All" },
    { value: "unread", label: "Unread", count: unread.data?.conversations || undefined },
    ...(atDesk ? [{ value: "unassigned" as const, label: "Waiting" }, { value: "mine" as const, label: "Mine" }] : []),
    { value: "trucks", label: "Trucks" },
  ];

  return (
    <div className="chat-messenger grid h-[calc(100dvh-76px-4rem)] min-h-[520px] overflow-hidden rounded-2xl border border-border bg-surface shadow-[0_1px_2px_rgba(11,27,51,.05)] md:grid-cols-[minmax(300px,360px)_1fr]">
      <aside className={cn("flex min-h-0 flex-col border-border md:border-r", current && "hidden md:flex")} aria-label="Conversations">
        <div className="flex items-center gap-2 px-4 pb-3 pt-4">
          <h1 className="mr-auto text-[18px] font-semibold text-ink">Live Chat</h1>
          <Alerts />
          <Button size="sm" variant="primary" onClick={() => setNewOpen(true)}><Plus />New</Button>
        </div>
        <div className="grid gap-2.5 px-4 pb-3">
          <div className="relative">
            <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
            <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search messages" className="pl-9" aria-label="Search messages" />
          </div>
          <div className="-mx-1 overflow-x-auto px-1 scrollbar-thin">
            <Segmented value={filter} onChange={setFilter} options={filters} />
          </div>
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto border-t border-border scrollbar-thin">
          {list.isLoading ? (
            <div className="grid gap-2 p-3">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-16" />)}</div>
          ) : !list.data?.length ? (
            <EmptyState icon={<MessagesSquare />} title={query ? "Nothing found" : filter === "all" ? "No messages yet" : "Nothing here"}
              action={filter === "all" && !query ? <Button size="sm" onClick={() => setNewOpen(true)}><Plus />New message</Button> : undefined} />
          ) : (
            <ul>
              {list.data.map((c) => <Row key={c.id} c={c} active={c.id === (current?.id ?? selected)} now={now} me={me.id ?? ""} onClick={() => choose(c.id)} />)}
            </ul>
          )}
        </div>
      </aside>
      <section className={cn("min-h-0", !current && "hidden md:block")} aria-label="Conversation">
        {current ? (
          <ChatThread key={current.id ?? `draft-${current.other.key}`} conversation={current} target={draft?.target} portal={portal}
            onBack={() => choose(null)}
            onStarted={(c) => { setDraft(null); if (c.id) choose(c.id); }} />
        ) : selected && one.isLoading ? (
          <div className="p-6"><Skeleton className="h-full min-h-60" /></div>
        ) : (
          <div className="grid h-full place-items-center p-8 text-center">
            <div>
              <span className="mx-auto grid size-14 place-items-center rounded-2xl bg-accent-soft text-accent-ink"><MessagesSquare className="size-6" /></span>
              <p className="mt-4 text-[15px] font-semibold text-ink">Choose a conversation</p>
              <Button className="mt-4" size="sm" onClick={() => setNewOpen(true)}><Plus />New message</Button>
            </div>
          </div>
        )}
      </section>
      <NewChat open={newOpen} onOpenChange={setNewOpen} onPick={start} />
    </div>
  );
}

export function Row({ c, active, now, me, onClick }: { c: Conversation; active: boolean; now: number; me: string; onClick: () => void }) {
  const wait = c.me.type === "DESK" && !c.watching ? waiting(c.waitingSince, now) : null;
  const last = c.last;
  const fromMe = last && last.side === c.mySide;
  const preview = !last ? "" : last.kind === "SYSTEM" ? last.body ?? ""
    : `${fromMe ? (last.senderName && c.me.type === "DESK" ? `${last.senderName.split(" ")[0]}: ` : "You: ") : c.other.type !== "USER" ? `${last.senderName.split(" ")[0]}: ` : ""}${last.body || (last.attachment ? "Attachment" : "")}`;
  return (
    <li>
      <button type="button" onClick={onClick} aria-current={active ? "true" : undefined}
        className={cn("flex w-full items-start gap-3 border-b border-border/70 px-4 py-3 text-left transition-colors",
          active ? "bg-accent-soft/60" : "hover:bg-surface-2")}>
        <span className="relative">
          <Avatar label={c.other.label} type={c.other.type} />
          {(c.other.online ?? 0) > 0 ? <span className="absolute -bottom-0.5 -right-0.5 size-3 rounded-full bg-good ring-2 ring-surface" aria-hidden /> : null}
        </span>
        <span className="min-w-0 flex-1">
          <span className="flex items-center gap-2">
            <span className={cn("truncate text-[14px] text-ink", c.unread ? "font-semibold" : "font-medium")}>{c.other.label}</span>
            <span className="ml-auto shrink-0 text-[11.5px] text-faint">{last ? shortTime(last.at, now) : ""}</span>
          </span>
          {c.topicRef ? (
            <span className="mt-0.5 flex items-center gap-1 text-[11.5px] text-muted">
              {c.topicType === "SLIP" ? <Truck className="size-3" /> : null}
              <span className="font-mono">{c.topicRef}</span>
              {c.topicDetail ? <span className="truncate">· {c.topicDetail.split(" · ")[0]}</span> : null}
            </span>
          ) : null}
          <span className="mt-0.5 flex items-center gap-2">
            <span className={cn("min-w-0 flex-1 truncate text-[13px]", c.unread ? "text-fg" : "text-muted")}>
              {last?.attachment && !last.body ? <Paperclip className="mr-1 inline size-3" /> : null}{preview}
            </span>
            {wait ? (
              <Tooltip content={`Waiting ${waited(wait.minutes)} for an answer`}>
                <span className={cn("shrink-0 rounded-full px-1.5 text-[11px] font-semibold leading-[18px] tabular",
                  wait.tone === "bad" ? "bg-bad-soft text-bad" : wait.tone === "warn" ? "bg-warn-soft text-warn" : "bg-surface-3 text-muted")}>{waited(wait.minutes)}</span>
              </Tooltip>
            ) : null}
            {c.unread ? <span className="shrink-0 rounded-full bg-accent px-1.5 text-[11px] font-semibold leading-[18px] text-accent-fg tabular">{c.unread > 99 ? "99+" : c.unread}</span> : null}
          </span>
          {c.me.type === "DESK" ? (
            <span className="mt-1 flex items-center gap-2 text-[11.5px] text-faint">
              <span>{c.watching ? `Supervising ${c.me.label}` : c.me.label}</span>
              {c.me.assigneeName ? <span>· {c.me.assigneeId === me ? "You have it" : c.me.assigneeName}</span> : c.status === "OPEN" ? <Badge tone="warn" dot={false} className="px-1.5 py-0 text-[10.5px] leading-4">Not taken</Badge> : null}
              {c.status === "RESOLVED" ? <span>· Resolved</span> : null}
            </span>
          ) : c.status === "RESOLVED" ? <span className="mt-1 block text-[11.5px] text-faint">Resolved</span> : null}
        </span>
      </button>
    </li>
  );
}

function shortTime(at: string, now: number): string {
  const d = new Date(at);
  if (now - d.getTime() < 20 * 3600_000 && new Date(now).toDateString() === d.toDateString()) return time(at);
  if (now - d.getTime() < 6 * 86_400_000) return d.toLocaleDateString("en-GB", { weekday: "short", timeZone: "Africa/Accra" });
  return d.toLocaleDateString("en-GB", { day: "numeric", month: "short", timeZone: "Africa/Accra" });
}

/** Sound on or off, and the browser's own notifications (asked for only when they choose to). */
function Alerts() {
  const [sound, setSoundState] = React.useState(true);
  const [permission, setPermission] = React.useState<NotificationPermission | "unsupported">("unsupported");
  React.useEffect(() => {
    setSoundState(soundOn());
    setPermission(typeof window !== "undefined" && "Notification" in window ? Notification.permission : "unsupported");
  }, []);
  return (
    <>
      {permission === "default" ? (
        <Tooltip content="Notify me when this tab is in the background">
          <Button size="icon-sm" variant="ghost" aria-label="Turn on notifications"
            onClick={async () => setPermission(await Notification.requestPermission())}><BellRing /></Button>
        </Tooltip>
      ) : null}
      <Tooltip content={sound ? "Sound on" : "Sound off"}>
        <Button size="icon-sm" variant="ghost" aria-label={sound ? "Turn sound off" : "Turn sound on"} aria-pressed={sound}
          onClick={() => { setSound(!sound); setSoundState(!sound); }}>{sound ? <Volume2 /> : <VolumeX />}</Button>
      </Tooltip>
    </>
  );
}
