"use client";

import { useQueryClient } from "@tanstack/react-query";
import { usePathname, useRouter } from "next/navigation";
import * as React from "react";
import { useApi } from "@/lib/api";
import {
  type ChatMessage, type ChatUnread, chime, CHAT, desksOf, isLooking, messagesKey, noteTyping, showPeek, stopTyping, UNREAD, unlockSound,
} from "@/lib/chat";
import { useLiveEvents } from "@/lib/live";
import { isRetailer, useMe } from "@/lib/me";

/** Every chat query: the lists, one conversation, its messages, the unread count. */
const isChat = (key: readonly unknown[]) => typeof key[0] === "string" && (key[0] as string).startsWith(CHAT) && !(key[0] as string).includes("/contacts");

/**
 * Keeps Messages up to date everywhere in the app: a new message lands in its conversation straight away, the lists and
 * the unread badge refresh, a chime plays (unless the conversation is on screen), a browser notification shows when the
 * tab is in the background, and the tab title carries the unread count.
 */
export function ChatNotifier({ portal }: { portal: boolean }) {
  const me = useMe();
  const qc = useQueryClient();
  const router = useRouter();
  const pathname = usePathname();
  const unread = useApi<ChatUnread>(UNREAD, undefined, { refetchInterval: 120_000 });
  const messagesHref = portal ? "/portal/messages" : "/messages";
  const desks = desksOf(me.roles);
  const team = portal && !isRetailer(me) ? me.customerId : null;
  const ownsParty = (p: { type: string; key: string }) =>
    (p.type === "DESK" && desks.includes(p.key)) || (p.type === "CUSTOMER" && p.key === team) || (p.type === "USER" && p.key === me.id);

  // Browsers stay silent until the person clicks or types on the page: open the sound then, so the first message is heard.
  React.useEffect(() => {
    window.addEventListener("pointerdown", unlockSound, { passive: true });
    window.addEventListener("keydown", unlockSound);
    return () => {
      window.removeEventListener("pointerdown", unlockSound);
      window.removeEventListener("keydown", unlockSound);
    };
  }, []);

  useLiveEvents((event, data) => {
    if (event === "reconnected") {
      qc.invalidateQueries({ predicate: (q) => isChat(q.queryKey) });
      return;
    }
    const conversationId = String(data.conversationId ?? "");
    if (!conversationId) return;
    if (event === "chat.typing") {
      if (data.userId !== me.id) noteTyping({ conversationId, userId: String(data.userId), name: String(data.name ?? ""), side: String(data.side ?? "") });
      return;
    }
    if (event === "chat.message") {
      const m = data.message as ChatMessage;
      stopTyping(conversationId, m.senderId);
      qc.setQueryData<ChatMessage[]>(messagesKey(conversationId), (old) => {
        if (!old) return old;
        if (old.some((x) => x.id === m.id)) return old;
        // Our own message comes back from the server: it replaces the copy shown while sending.
        const mine = m.clientId ? old.findIndex((x) => x.clientId === m.clientId) : -1;
        if (mine >= 0) return old.map((x, i) => (i === mine ? m : x));
        return [...old, m];
      });
      // A supervisor hears only conversations they are a party to, not every one of the desks they watch.
      const parties = (data.parties as { type: string; key: string }[] | undefined) ?? [];
      const mine = parties.length === 0 || parties.some((p) => ownsParty(p));
      if (mine && m.senderId !== me.id && m.kind === "TEXT" && !isLooking(conversationId)) {
        chime();
        showPeek({ conversationId, senderName: m.senderName, body: m.body || (m.attachment ? (m.attachment.contentType === "application/pdf" ? "Sent a PDF" : "Sent a photo") : "") });
        if (typeof document !== "undefined" && document.visibilityState !== "visible" && "Notification" in window && Notification.permission === "granted") {
          try {
            const n = new Notification(m.senderName, {
              body: m.body || (m.attachment ? `Sent ${m.attachment.contentType === "application/pdf" ? "a PDF" : "a photo"}` : ""),
              tag: `chat-${conversationId}`,
            });
            n.onclick = () => { window.focus(); router.push(`${messagesHref}?c=${conversationId}`); n.close(); };
          } catch { /* Some browsers allow notifications only from a service worker. */ }
        }
      }
    }
    // chat.message and chat.read: the lists, the conversation (Seen, who took it) and the badge.
    qc.invalidateQueries({ predicate: (q) => isChat(q.queryKey) && !(q.queryKey[0] as string).endsWith("/messages") });
  });

  // "(3) Orders · Distributor portal": the unread count in the tab title.
  const count = unread.data?.messages ?? 0;
  React.useEffect(() => {
    const apply = () => {
      const base = document.title.replace(/^\(\d+\+?\) /, "");
      const next = count > 0 ? `(${count > 99 ? "99+" : count}) ${base}` : base;
      if (document.title !== next) document.title = next;
    };
    apply();
    const t = setTimeout(apply, 300);
    const title = document.querySelector("title");
    const watch = title ? new MutationObserver(apply) : null;
    if (title) watch!.observe(title, { childList: true });
    return () => { clearTimeout(t); watch?.disconnect(); };
  }, [count, pathname]);

  return null;
}
