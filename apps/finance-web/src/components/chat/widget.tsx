"use client";

import { Button, cn, EmptyState, Input, Skeleton, toast, Tooltip } from "@pms/ui";
import { Maximize2, MessagesSquare, Plus, Search, X } from "lucide-react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import * as React from "react";
import { canAccessPage } from "@/lib/access";
import { api, ApiError, useApi } from "@/lib/api";
import { type ChatTarget, type ChatUnread, type Conversation, CONVERSATIONS, UNREAD } from "@/lib/chat";
import { useMe } from "@/lib/me";
import { Row } from "./messenger";
import { NewChat } from "./new-chat";
import { ChatThread } from "./thread";

function useDebounced<T>(value: T, ms = 300): T {
  const [v, setV] = React.useState(value);
  React.useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

/**
 * The chat in the bottom right corner of every page: a button with the unread count that opens a small window with the
 * conversations, newest first, and the one chosen. Phones get the window full screen. Not shown on Messages itself.
 */
export function ChatWidget({ portal }: { portal: boolean }) {
  const me = useMe();
  const pathname = usePathname();
  const home = portal ? "/portal/messages" : "/messages";
  const hidden = pathname === home || pathname.startsWith(`${home}/`) || (!portal && !canAccessPage(me, "/messages"));
  const [open, setOpen] = React.useState(false);
  const [chosen, setChosen] = React.useState<string | null>(null);
  const [draft, setDraft] = React.useState<{ conversation: Conversation; target: ChatTarget } | null>(null);
  const [newOpen, setNewOpen] = React.useState(false);
  const [q, setQ] = React.useState("");
  const query = useDebounced(q.trim());
  const unread = useApi<ChatUnread>(hidden ? null : UNREAD);
  const list = useApi<Conversation[]>(open ? CONVERSATIONS : null, { filter: "all", q: query }, { keepPrevious: true, refetchInterval: 60_000 });
  const one = useApi<Conversation>(open && chosen && !list.data?.some((c) => c.id === chosen) ? `${CONVERSATIONS}/${chosen}` : null);
  const current = draft?.conversation ?? list.data?.find((c) => c.id === chosen) ?? one.data ?? null;
  const panel = React.useRef<HTMLDivElement>(null);
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    if (!open) return;
    setNow(Date.now());
    const t = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(t);
  }, [open]);
  React.useEffect(() => { if (hidden) setOpen(false); }, [hidden]);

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

  const count = unread.data?.messages ?? 0;
  // The driver's pages keep a location bar along the bottom; the button sits above it.
  const lift = pathname.startsWith("/driver") ? 56 : 0;
  const closeButton = (
    <button type="button" onClick={() => setOpen(false)} aria-label="Close chat" className="rounded-md p-1.5 text-faint hover:bg-surface-3 hover:text-fg">
      <X className="size-4" />
    </button>
  );
  const fullPage = (href: string) => (
    <Tooltip content="Open in Live Chat">
      <Link href={href} aria-label="Open in Live Chat" className="rounded-md p-1.5 text-faint hover:bg-surface-3 hover:text-fg"><Maximize2 className="size-4" /></Link>
    </Tooltip>
  );

  return (
    <>
      {open ? (
        <div ref={panel} role="dialog" aria-label="Chat"
          onKeyDown={(e) => { if (e.key === "Escape" && panel.current?.contains(e.target as Node)) setOpen(false); }}
          style={{ "--chat-lift": `${lift}px` } as React.CSSProperties}
          className="chat-widget fixed inset-0 z-[45] flex flex-col overflow-hidden bg-surface pb-[env(safe-area-inset-bottom)] pt-[env(safe-area-inset-top)] md:inset-auto md:py-0 md:bottom-[calc(88px+var(--chat-lift))] md:right-5 md:h-[min(620px,calc(100dvh-120px))] md:w-[380px] md:rounded-2xl md:border md:border-border md:shadow-pop animate-in fade-in-0 slide-in-from-bottom-3 duration-200">
          {current ? (
            <ChatThread key={current.id ?? `draft-${current.other.key}`} conversation={current} target={draft?.target} portal={portal} compact
              onBack={() => choose(null)}
              onStarted={(c) => { setDraft(null); if (c.id) setChosen(c.id); }}
              actions={<>{current.id ? fullPage(`${home}?c=${current.id}`) : null}{closeButton}</>} />
          ) : (
            <>
              <div className="flex items-center gap-1 border-b border-border px-4 py-3">
                <h2 className="mr-auto text-[16px] font-semibold text-ink">Live Chat</h2>
                <Button size="sm" variant="primary" className="mr-1" onClick={() => setNewOpen(true)}><Plus />New</Button>
                {fullPage(home)}
                {closeButton}
              </div>
              <div className="relative px-3 py-2.5">
                <Search className="pointer-events-none absolute left-6 top-1/2 size-4 -translate-y-1/2 text-faint" />
                <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search messages" className="pl-9" aria-label="Search messages" />
              </div>
              <div className="min-h-0 flex-1 overflow-y-auto border-t border-border scrollbar-thin">
                {list.isLoading ? (
                  <div className="grid gap-2 p-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-16" />)}</div>
                ) : !list.data?.length ? (
                  <EmptyState icon={<MessagesSquare />} title={query ? "Nothing found" : "No messages yet"}
                    action={!query ? <Button size="sm" onClick={() => setNewOpen(true)}><Plus />New message</Button> : undefined} />
                ) : (
                  <ul>
                    {list.data.map((c) => <Row key={c.id} c={c} active={false} now={now} me={me.id ?? ""} onClick={() => choose(c.id)} />)}
                  </ul>
                )}
              </div>
            </>
          )}
        </div>
      ) : null}
      <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open}
        aria-label={open ? "Close chat" : count > 0 ? `Live Chat, ${count} unread` : "Live Chat"}
        style={{ "--chat-lift": `${lift}px` } as React.CSSProperties}
        className={cn(
          "chat-launcher fixed right-5 z-[45] flex h-[52px] items-center gap-2 rounded-full bg-accent px-5 text-[14px] font-semibold text-accent-fg shadow-pop transition-transform hover:-translate-y-0.5 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent max-md:w-[52px] max-md:justify-center max-md:px-0",
          "bottom-[calc(20px+var(--chat-lift))]",
          portal && "max-md:bottom-[calc(84px+env(safe-area-inset-bottom))]",
          open && "max-md:hidden",
        )}>
        {open ? <X className="size-5" /> : <MessagesSquare className="size-5" />}
        <span className="max-md:sr-only">{open ? "Close" : "Live Chat"}</span>
        {count > 0 && !open ? (
          <span aria-hidden className="absolute -right-1 -top-1 grid h-[22px] min-w-[22px] place-items-center rounded-full bg-bad px-1.5 text-[11.5px] font-bold leading-none text-white ring-2 ring-bg tabular">
            {count > 9 ? "9+" : count}
          </span>
        ) : null}
      </button>
      <NewChat open={newOpen} onOpenChange={setNewOpen} onPick={start} />
    </>
  );
}
