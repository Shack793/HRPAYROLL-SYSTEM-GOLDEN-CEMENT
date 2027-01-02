"use client";

import { cn, EmptyState, Skeleton, toast, Tooltip } from "@pms/ui";
import { ExternalLink, Maximize2, MessagesSquare, Minimize2, Plus, Search, X } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import * as React from "react";
import { createPortal } from "react-dom";
import { canAccessPage } from "@/lib/access";
import { api, ApiError, useApi } from "@/lib/api";
import {
  CHAT, type ChatContacts, type ChatTarget, type ChatUnread, clearPeek, type Conversation, CONVERSATIONS, desksOf, onlineLabel, setWide,
  UNREAD, useChatDock, usePeek, wideOn,
} from "@/lib/chat";
import { useMe } from "@/lib/me";
import { Row } from "./messenger";
import { NewChat } from "./new-chat";
import { Avatar, ChatThread } from "./thread";

type Filter = "all" | "unread" | "unassigned" | "mine";

function useDebounced<T>(value: T, ms = 300): T {
  const [v, setV] = React.useState(value);
  React.useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

/**
 * The chat in the bottom right corner of every page: a button with the unread count that opens a window with the
 * conversations, newest first, and the one chosen. Wide, it shows both side by side; on phones it fills the screen. A new
 * message shows beside the button while the window is closed. Not shown on Live Chat itself.
 */
export function ChatWidget({ portal }: { portal: boolean }) {
  const me = useMe();
  const router = useRouter();
  const pathname = usePathname();
  const home = portal ? "/portal/messages" : "/messages";
  const hidden = pathname === home || pathname.startsWith(`${home}/`) || (!portal && !canAccessPage(me, "/messages"));
  const [open, setOpen] = React.useState(false);
  const [wide, setWideState] = React.useState(false);
  const [chosen, setChosen] = React.useState<string | null>(null);
  const [draft, setDraft] = React.useState<{ conversation: Conversation; target: ChatTarget } | null>(null);
  const [newOpen, setNewOpen] = React.useState(false);
  const [filter, setFilter] = React.useState<Filter>("all");
  const [q, setQ] = React.useState("");
  const query = useDebounced(q.trim());
  const unread = useApi<ChatUnread>(hidden ? null : UNREAD);
  const list = useApi<Conversation[]>(open ? CONVERSATIONS : null, { filter, q: query }, { keepPrevious: true, refetchInterval: 60_000 });
  const one = useApi<Conversation>(open && chosen && !list.data?.some((c) => c.id === chosen) ? `${CONVERSATIONS}/${chosen}` : null);
  const current = draft?.conversation ?? list.data?.find((c) => c.id === chosen) ?? one.data ?? null;
  const contacts = useApi<ChatContacts>(open && (!current || wide) ? `${CHAT}/contacts` : null, { q: "" }, { keepPrevious: true, refetchInterval: 30_000 });
  const peek = usePeek();
  const dock = useChatDock();
  const panel = React.useRef<HTMLDivElement>(null);
  const [now, setNow] = React.useState(() => Date.now());
  const atDesk = !portal && (desksOf(me.roles).length > 0 || (me.roles ?? []).includes("operations_supervisor"));

  React.useEffect(() => { setWideState(wideOn()); }, []);
  React.useEffect(() => {
    if (!open) return;
    setNow(Date.now());
    const t = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(t);
  }, [open]);
  React.useEffect(() => { if (hidden) setOpen(false); }, [hidden]);
  React.useEffect(() => { if (open) clearPeek(); }, [open]);
  React.useEffect(() => {
    if (!peek) return;
    const t = setTimeout(clearPeek, 9000);
    return () => clearTimeout(t);
  }, [peek]);

  if (hidden) return null;

  const choose = (id: string | null) => { setDraft(null); setChosen(id); };
  const start = async (target: ChatTarget) => {
    try {
      const c = await api<Conversation>(CONVERSATIONS, { method: "POST", body: target });
      if (c.id) choose(c.id);
      else { setChosen(null); setDraft({ conversation: c, target }); }
    } catch (e) {
      toast.error(e instanceof ApiError ? e.message : "Couldn't open that conversation.");
    }
  };
  const toggleWide = () => { setWide(!wide); setWideState(!wide); };

  const count = unread.data?.messages ?? 0;
  // The driver's pages keep a location bar along the bottom; the button sits above it. Cash allocation's Apply bar
  // offers a spot for the button instead (see setChatDock); the window and previews then open above that bar.
  const lift = pathname.startsWith("/driver") ? 56 : dock ? 64 : 0;
  const myDesk = contacts.data?.myDesks[0];
  const shortcuts: { key: string; label: string; online: boolean; detail: string; type: string; target: ChatTarget }[] = contacts.data
    ? contacts.data.retailer
      ? contacts.data.distributors.map((d) => ({ key: d.id, label: d.name, online: d.online > 0, detail: d.online > 0 ? "Online" : "Offline", type: "CUSTOMER", target: { toType: "CUSTOMER" as const, toKey: d.id } }))
      : contacts.data.desks.filter((d) => !d.needsSlip && !d.mine).map((d) => ({
        key: d.code, label: d.label, online: d.online > 0, detail: d.online > 0 ? onlineLabel(d.onlineNames) : "Nobody online", type: "DESK",
        target: { toType: "DESK" as const, toKey: d.code, asDesk: myDesk },
      }))
    : [];
  const filters: { value: Filter; label: string; count?: number }[] = [
    { value: "all", label: "All" },
    { value: "unread", label: "Unread", count: unread.data?.conversations || undefined },
    ...(atDesk ? [{ value: "unassigned" as const, label: "Waiting" }, { value: "mine" as const, label: "Mine" }] : []),
  ];

  const icon = (label: string, onClick: () => void, children: React.ReactNode) => (
    <Tooltip content={label}><button type="button" onClick={onClick} aria-label={label} className="chat-icon-btn">{children}</button></Tooltip>
  );
  const closeButton = (
    <button type="button" onClick={() => setOpen(false)} aria-label="Close chat" className="chat-icon-btn"><X /></button>
  );
  const fullPage = (href: string) => (
    <Tooltip content="Open in Live Chat">
      <Link href={href} aria-label="Open in Live Chat" className="chat-icon-btn"><ExternalLink /></Link>
    </Tooltip>
  );
  const sizeButton = icon(wide ? "Make smaller" : "Make wider", toggleWide, wide ? <Minimize2 /> : <Maximize2 />);
  const first = (me.name ?? "").split(" ")[0];

  const listPane = (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="chat-brand px-4 pb-9 pt-3.5">
        <div className="relative z-[1] flex items-center gap-0.5">
          <span className="chat-eyebrow mr-auto min-w-0 truncate whitespace-nowrap">Golden Cement</span>
          <button type="button" onClick={() => setNewOpen(true)} className="chat-new mr-1 inline-flex h-8 items-center gap-1 rounded-full px-3 text-[13px] font-semibold">
            <Plus className="size-3.5" />New
          </button>
          <span className="hidden md:inline-flex">{sizeButton}</span>
          {fullPage(home)}
          {closeButton}
        </div>
        <h2 className="relative z-[1] mt-2.5 text-[21px] font-semibold tracking-tight text-white">Live Chat</h2>
        <p className="relative z-[1] mt-0.5 text-[13px] text-white/75">{first ? `Hi ${first}. ` : ""}{portal ? "Sales and Accounts answer here." : "Your desks and colleagues, live."}</p>
        {shortcuts.length ? (
          <div className="chat-fade relative z-[1] -mx-4 mt-3.5 flex gap-2 overflow-x-auto px-4 pb-0.5 scrollbar-none" role="group" aria-label="Start a chat">
            {shortcuts.map((s) => (
              <Tooltip key={s.key} content={s.detail}>
                <button type="button" onClick={() => start(s.target)} className="chat-shortcut inline-flex shrink-0 items-center gap-2 rounded-full py-1 pl-1 pr-3 text-[12.5px] font-semibold">
                  <Avatar label={s.label} type={s.type} size="xs" online={s.online} />{s.label}
                </button>
              </Tooltip>
            ))}
          </div>
        ) : null}
      </div>
      <div className="relative z-[1] -mt-6 px-3">
        <div className="chat-search flex items-center gap-2 rounded-xl px-3">
          <Search className="size-4 shrink-0 text-faint" />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search messages" aria-label="Search messages"
            className="h-11 min-w-0 flex-1 bg-transparent text-[14px] text-fg outline-none placeholder:text-faint" />
          {q ? <button type="button" onClick={() => setQ("")} aria-label="Clear search" className="chat-icon-btn size-7"><X /></button> : null}
        </div>
      </div>
      <div className="flex gap-1.5 overflow-x-auto px-3 pb-2 pt-3 scrollbar-none" role="group" aria-label="Show">
        {filters.map((f) => (
          <button key={f.value} type="button" aria-pressed={filter === f.value} onClick={() => setFilter(f.value)} className="chat-filter shrink-0">
            {f.label}{f.count ? <span className="chat-count ml-1.5">{f.count > 99 ? "99+" : f.count}</span> : null}
          </button>
        ))}
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto border-t border-border scrollbar-thin">
        {list.isLoading ? (
          <div className="grid gap-2 p-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-16 rounded-xl" />)}</div>
        ) : !list.data?.length ? (
          <EmptyState icon={<MessagesSquare />} title={query ? "Nothing found" : filter === "all" ? "No messages yet" : "Nothing here"}
            action={!query && filter === "all" ? <button type="button" className="chat-cta inline-flex h-9 items-center gap-1.5 rounded-full px-4 text-[13px] font-semibold" onClick={() => setNewOpen(true)}><Plus className="size-4" />New message</button> : undefined} />
        ) : (
          <ul>
            {list.data.map((c) => <Row key={c.id} c={c} active={wide && c.id === current?.id} now={now} me={me.id ?? ""} onClick={() => choose(c.id)} />)}
          </ul>
        )}
      </div>
    </div>
  );

  const thread = current ? (
    <ChatThread key={current.id ?? `draft-${current.other.key}`} conversation={current} target={draft?.target} portal={portal} compact
      onBack={wide ? undefined : () => choose(null)}
      onStarted={(c) => { setDraft(null); if (c.id) setChosen(c.id); }}
      menu={current.id ? [{ label: "Open in Live Chat", icon: <ExternalLink />, onSelect: () => router.push(`${home}?c=${current.id}`) }] : []}
      actions={wide ? null : <><span className="hidden md:inline-flex">{sizeButton}</span>{closeButton}</>} />
  ) : null;

  return (
    <>
      {open ? (
        <div ref={panel} role="dialog" aria-label="Chat"
          onKeyDown={(e) => { if (e.key === "Escape" && panel.current?.contains(e.target as Node)) setOpen(false); }}
          style={{ "--chat-lift": `${lift}px` } as React.CSSProperties}
          className={cn("chat-widget fixed inset-0 z-[45] flex flex-col overflow-hidden bg-surface pb-[env(safe-area-inset-bottom)]",
            "md:inset-auto md:bottom-[calc(88px+var(--chat-lift))] md:right-5 md:rounded-[22px] md:border md:border-border md:pb-0",
            wide ? "md:h-[min(760px,calc(100dvh-120px-var(--chat-lift)))] md:w-[min(820px,calc(100vw-40px))] md:flex-row" : "md:h-[min(680px,calc(100dvh-120px-var(--chat-lift)))] md:w-[400px]")}>
          {wide ? (
            <>
              <div className={cn("flex min-h-0 flex-col md:w-[320px] md:shrink-0 md:border-r md:border-border", current && "max-md:hidden")}>{listPane}</div>
              <div className={cn("min-h-0 min-w-0 flex-1", !current && "max-md:hidden")}>
                {thread ?? (
                  <div className="chat-wall grid h-full place-items-center p-8 text-center">
                    <div>
                      <span className="chat-empty-mark mx-auto grid size-16 place-items-center rounded-[20px]"><MessagesSquare className="size-7" /></span>
                      <p className="mt-4 text-[15px] font-semibold text-ink">Choose a conversation</p>
                      <p className="mt-1 text-[13px] text-muted">Or start one with New.</p>
                    </div>
                  </div>
                )}
              </div>
            </>
          ) : thread ?? listPane}
        </div>
      ) : null}

      {peek && !open ? (
        <div role="status" style={{ "--chat-lift": `${lift}px` } as React.CSSProperties}
          className={cn("chat-peek fixed right-5 z-[45] w-[min(320px,calc(100vw-40px))]", "bottom-[calc(84px+var(--chat-lift))]",
            portal && "max-md:bottom-[calc(148px+env(safe-area-inset-bottom))]")}>
          <button type="button" onClick={() => { setOpen(true); choose(peek.conversationId); clearPeek(); }}
            className="flex w-full items-start gap-3 rounded-2xl p-3 pr-9 text-left">
            <Avatar label={peek.senderName} type="USER" size="sm" />
            <span className="min-w-0 flex-1">
              <span className="flex items-center gap-2">
                <span className="truncate text-[13.5px] font-semibold text-ink">{peek.senderName}</span>
                <span className="ml-auto shrink-0 text-[11px] text-faint">now</span>
              </span>
              <span className="mt-0.5 line-clamp-2 text-[13px] text-muted">{peek.body}</span>
            </span>
          </button>
          <button type="button" onClick={clearPeek} aria-label="Dismiss" className="chat-icon-btn absolute right-1.5 top-1.5 size-7"><X /></button>
        </div>
      ) : null}

      {dock ? createPortal(
        <Tooltip content={open ? "Close chat" : "Live Chat"}>
          <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open} data-unread={count > 0 && !open ? "true" : undefined}
            aria-label={open ? "Close chat" : count > 0 ? `Live Chat, ${count} unread` : "Live Chat"}
            className="chat-launcher chat-launcher-docked relative grid size-9 shrink-0 place-items-center rounded-full focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent">
            <span className="chat-launcher-icon grid place-items-center">
              {open ? <X className="size-[18px]" /> : <MessagesSquare className="size-[18px]" />}
            </span>
            {count > 0 && !open ? (
              <span aria-hidden className="chat-launcher-badge absolute -right-1.5 -top-1.5 grid h-[18px] min-w-[18px] place-items-center rounded-full px-1 text-[10.5px] font-bold leading-none tabular">
                {count > 9 ? "9+" : count}
              </span>
            ) : null}
          </button>
        </Tooltip>,
        dock,
      ) : null}
      {dock ? null : <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open} data-unread={count > 0 && !open ? "true" : undefined}
        aria-label={open ? "Close chat" : count > 0 ? `Live Chat, ${count} unread` : "Live Chat"}
        style={{ "--chat-lift": `${lift}px` } as React.CSSProperties}
        className={cn(
          "chat-launcher fixed right-5 z-[45] flex h-[54px] items-center gap-2.5 rounded-full pl-4 pr-5 text-[14px] font-semibold focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent max-md:w-[54px] max-md:justify-center max-md:px-0",
          "bottom-[calc(20px+var(--chat-lift))]",
          portal && "max-md:bottom-[calc(84px+env(safe-area-inset-bottom))]",
          open && "max-md:hidden",
        )}>
        <span className="chat-launcher-icon relative grid size-7 place-items-center">
          {open ? <X className="size-5" /> : <MessagesSquare className="size-5" />}
        </span>
        <span className="max-md:sr-only">{open ? "Close" : "Live Chat"}</span>
        {count > 0 && !open ? (
          <span aria-hidden className="chat-launcher-badge absolute -right-1 -top-1 grid h-[22px] min-w-[22px] place-items-center rounded-full px-1.5 text-[11.5px] font-bold leading-none tabular">
            {count > 9 ? "9+" : count}
          </span>
        ) : null}
      </button>}
      <NewChat open={newOpen} onOpenChange={setNewOpen} onPick={start} />
    </>
  );
}
