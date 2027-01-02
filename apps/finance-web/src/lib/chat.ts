"use client";

import * as React from "react";

/** Messages: live chat between distributors, retailers, the desks and staff. */
export const CHAT = "/api/v1/chat";
export const CONVERSATIONS = `${CHAT}/conversations`;
export const UNREAD = `${CHAT}/unread`;

export type PartyType = "DESK" | "CUSTOMER" | "USER";

export type ChatParty = {
  side: "A" | "B"; type: PartyType; key: string; label: string;
  assigneeId: string | null; assigneeName: string | null; online: number | null; onlineNames?: string[];
};

export type ChatLast = { id: number; body: string | null; senderName: string; kind: "TEXT" | "SYSTEM"; side: string | null; attachment: boolean; at: string };

export type Conversation = {
  id: string | null; kind: "DESK" | "RETAILER" | "DIRECT"; status: "OPEN" | "RESOLVED";
  topicType: "SLIP" | "ORDER" | null; topicId: string | null; topicRef: string | null; topicDetail: string | null;
  mySide: "A" | "B"; me: ChatParty; other: ChatParty; last: ChatLast | null; unread: number;
  waitingSince: string | null; otherReadId: number | null; watching: boolean; createdAt: string | null;
  resolvedName: string | null; resolvedAt: string | null;
};

export type ChatAttachment = { id: string; fileName: string; contentType: string; size: number };

export type ChatMessage = {
  id: number; conversationId: string; clientId: string | null; side: string | null; senderId: string; senderName: string;
  kind: "TEXT" | "SYSTEM"; body: string; attachment: ChatAttachment | null; at: string;
  /** Only on this screen: still sending, or failed to send. */
  pending?: "sending" | "failed";
};

export type ChatUnread = { conversations: number; messages: number };

export type ChatContacts = {
  staff: boolean; retailer: boolean; myDesks: string[];
  desks: { code: string; label: string; online: number; onlineNames?: string[]; needsSlip: boolean; mine: boolean }[];
  people: { id: string; name: string; detail: string; online: boolean }[];
  distributors: { id: string; code: string; name: string; online: number }[];
};

/** Who to write to, and about what: a desk, a distributor or a person; a loading slip or an order. */
export type ChatTarget = {
  toType: PartyType; toKey: string; asDesk?: string;
  topicType?: "SLIP" | "ORDER"; topicId?: string;
};

/** The desks a member of staff answers for, from their roles (the same map as the server's). */
export const DESK_ROLES: Record<string, string[]> = {
  SALES: ["sales_officer", "sales_manager"], ACCOUNTS: ["cashier", "credit_controller"],
  WEIGHBRIDGE: ["weighbridge_operator", "weighbridge_supervisor"], GATE: ["weighbridge_operator"],
  LOADING_BAY: ["finished_goods_officer"], APPOINTMENTS: ["appointment_officer"],
};

export function desksOf(roles: readonly string[] | null | undefined): string[] {
  const have = new Set(roles ?? []);
  return Object.entries(DESK_ROLES).filter(([, r]) => r.some((x) => have.has(x))).map(([d]) => d);
}

/** The desks someone may write for: their own, then those they supervise (as the server decides). */
export function speaksFor(roles: readonly string[] | null | undefined): string[] {
  const own = desksOf(roles);
  const have = new Set(roles ?? []);
  const watched = [
    ...(have.has("operations_supervisor") ? ["WEIGHBRIDGE", "GATE", "LOADING_BAY", "APPOINTMENTS"] : []),
    ...(have.has("sales_manager") ? ["ACCOUNTS"] : []),
  ].filter((d) => !own.includes(d));
  return [...own, ...watched];
}

/**
 * Staff write about a truck: to its distributor, or to another desk it passes. {@code prefer} is the desk of the screen
 * (the gate on the gate's page) when they answer for it.
 */
export function slipChats(slipId: string, roles: readonly string[] | null | undefined, prefer?: string): { label: string; target: ChatTarget }[] {
  const mine = speaksFor(roles);
  const as = prefer && mine.includes(prefer) ? prefer : mine[0];
  const out: { label: string; target: ChatTarget }[] = [];
  if (as) out.push({ label: "Distributor", target: { toType: "CUSTOMER", toKey: "TOPIC", asDesk: as, topicType: "SLIP", topicId: slipId } });
  for (const [d, label] of [["GATE", "Gate"], ["WEIGHBRIDGE", "Weighbridge"], ["LOADING_BAY", "Loading bay"], ["SALES", "Sales"]]) {
    if (d !== as) out.push({ label, target: { toType: "DESK", toKey: d, asDesk: as, topicType: "SLIP", topicId: slipId } });
  }
  return out;
}

/** A distributor writes to the desks a truck passes, about that truck. */
export function truckChats(slipId: string): { label: string; target: ChatTarget }[] {
  return [["GATE", "Gate"], ["WEIGHBRIDGE", "Weighbridge"], ["LOADING_BAY", "Loading bay"], ["SALES", "Sales"]].map(([desk, label]) => ({
    label, target: { toType: "DESK" as const, toKey: desk, topicType: "SLIP" as const, topicId: slipId },
  }));
}

export const DESK_LABEL: Record<string, string> = {
  SALES: "Sales", ACCOUNTS: "Accounts", WEIGHBRIDGE: "Weighbridge", GATE: "Gate", LOADING_BAY: "Loading bay", APPOINTMENTS: "Appointments",
};

/** One-tap answers for each desk. */
export const QUICK_REPLIES: Record<string, string[]> = {
  SALES: ["Checking your order now.", "Approved and going to loading.", "Please send the payment proof here.", "Call me on this number when you can."],
  ACCOUNTS: ["Payment received, thank you.", "Please send the teller or MoMo receipt here.", "Checking your account now."],
  WEIGHBRIDGE: ["Weighed in. Go to the loading bay.", "Bring the truck back to the bridge.", "Weighed out. Go to the gate."],
  GATE: ["Truck admitted.", "Driver must show the loading slip.", "Truck has left the plant."],
  LOADING_BAY: ["Loading has started.", "Loaded. Truck going to the weighbridge.", "Short of stock for this load. Sales will call."],
  APPOINTMENTS: ["Booking confirmed.", "Please choose another time."],
};

export const messagesKey = (id: string) => [`${CONVERSATIONS}/${id}/messages`, {}] as const;
export const conversationKey = (id: string) => [`${CONVERSATIONS}/${id}`, {}] as const;
export const attachmentUrl = (id: string) => `/api/bff${CHAT}/attachments/${id}`;

export function initials(label: string): string {
  const words = label.replace(/[^\p{L}\p{N} ]/gu, " ").split(/\s+/).filter(Boolean);
  return ((words[0]?.[0] ?? "?") + (words.length > 1 ? words[words.length - 1][0] : "")).toUpperCase();
}

/** Minutes a message has waited for an answer, and how urgent that is: under 5 calm, to 15 amber, beyond red. */
export function waiting(since: string | null, now = Date.now()): { minutes: number; tone: "neutral" | "warn" | "bad" } | null {
  if (!since) return null;
  const minutes = Math.max(0, Math.floor((now - new Date(since).getTime()) / 60_000));
  return { minutes, tone: minutes >= 15 ? "bad" : minutes >= 5 ? "warn" : "neutral" };
}

export function waited(minutes: number): string {
  if (minutes < 1) return "now";
  if (minutes < 60) return `${minutes}m`;
  const h = Math.floor(minutes / 60);
  return h < 24 ? `${h}h` : `${Math.floor(h / 24)}d`;
}

/* ------------------------------------------------------------ who is typing (from the live stream) */

type Typing = { conversationId: string; userId: string; name: string; side: string; until: number };
let typing: Typing[] = [];
const typingListeners = new Set<() => void>();

export function noteTyping(t: Omit<Typing, "until">) {
  typing = [...typing.filter((x) => !(x.conversationId === t.conversationId && x.userId === t.userId)), { ...t, until: Date.now() + 5000 }];
  typingListeners.forEach((l) => l());
  setTimeout(() => {
    const before = typing.length;
    typing = typing.filter((x) => x.until > Date.now());
    if (typing.length !== before) typingListeners.forEach((l) => l());
  }, 5200);
}

export function stopTyping(conversationId: string, userId: string) {
  const before = typing.length;
  typing = typing.filter((x) => !(x.conversationId === conversationId && x.userId === userId));
  if (typing.length !== before) typingListeners.forEach((l) => l());
}

/** The names typing in a conversation now, other than {@code me}. */
export function useTyping(conversationId: string | null, me: string): string[] {
  const snapshot = React.useSyncExternalStore(
    (l) => { typingListeners.add(l); return () => { typingListeners.delete(l); }; },
    () => typing,
    () => typing,
  );
  return React.useMemo(() => snapshot.filter((t) => t.conversationId === conversationId && t.userId !== me && t.until > Date.now()).map((t) => t.name),
    [snapshot, conversationId, me]);
}

/* ------------------------------------------------------------ a spot on the page for the chat button */

// A page with a bar pinned to the bottom (Cash allocation's Apply bar) offers a spot in it; the chat button then sits
// there, small and round, instead of floating over the bar.
let dock: HTMLElement | null = null;
const dockListeners = new Set<() => void>();
export function setChatDock(el: HTMLElement | null) {
  if (dock === el) return;
  dock = el;
  dockListeners.forEach((l) => l());
}
export function useChatDock(): HTMLElement | null {
  return React.useSyncExternalStore(
    (l) => { dockListeners.add(l); return () => { dockListeners.delete(l); }; },
    () => dock,
    () => null,
  );
}

/* ------------------------------------------------------------ the conversation on screen (no chime for it) */

let looking: string | null = null;
export function setLooking(id: string | null) { looking = id; }
export function isLooking(id: string) { return looking === id && typeof document !== "undefined" && document.visibilityState === "visible"; }

/* ------------------------------------------------------------ sound */

const SOUND_KEY = "pms-chat-sound";
export function soundOn(): boolean {
  try { return localStorage.getItem(SOUND_KEY) !== "off"; } catch { return true; }
}
export function setSound(on: boolean) {
  try { localStorage.setItem(SOUND_KEY, on ? "on" : "off"); } catch { /* Browsers may disable storage. */ }
}

let audio: AudioContext | null = null;
let out: AudioNode | null = null;
let lastChime = 0;

/** One sound output for the page: loud notes pass through a limiter, so they ring out without crackling. */
function soundOutput(): { ctx: AudioContext; out: AudioNode } | null {
  if (typeof window === "undefined") return null;
  if (!audio) {
    const Ctx = window.AudioContext ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!Ctx) return null;
    audio = new Ctx();
    const limiter = audio.createDynamicsCompressor();
    limiter.threshold.value = -6;
    limiter.knee.value = 3;
    limiter.ratio.value = 12;
    limiter.attack.value = 0.002;
    limiter.release.value = 0.15;
    limiter.connect(audio.destination);
    out = limiter;
  }
  return { ctx: audio, out: out! };
}

/**
 * Browsers keep a page silent until the person first clicks or types on it. Called on every click and key press, so
 * sound is ready before the first message arrives (and comes back if the browser paused it).
 */
export function unlockSound() {
  try {
    const s = soundOutput();
    if (s && s.ctx.state === "suspended") void s.ctx.resume().catch(() => undefined);
  } catch { /* No sound on this browser. */ }
}

/** One bell note: the note itself, with its octave and twelfth fading faster, as a struck bell does. */
function bell(ctx: AudioContext, out: AudioNode, freq: number, start: number, level = 1) {
  ([[1, 0.6 * level, 0.9, "triangle"], [2, 0.22 * level, 0.55, "sine"], [3, 0.1 * level, 0.3, "sine"]] as const).forEach(([times, peak, length, type]) => {
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = type;
    osc.frequency.value = freq * times;
    gain.gain.setValueAtTime(0.0001, start);
    gain.gain.exponentialRampToValueAtTime(peak, start + 0.008);
    gain.gain.exponentialRampToValueAtTime(0.0001, start + length);
    osc.connect(gain).connect(out);
    osc.start(start);
    osc.stop(start + length + 0.05);
  });
}

/** Rising notes, rung twice: loud and bright, so a new message is heard across the room. Made on the spot (no file to load). */
const RING = [784, 1046.5, 1568];
const NOTE_GAP = 0.14;
const RING_AGAIN = 0.75;

/** The new-message sound. A burst of messages rings once; nothing plays when sound is turned off on Live Chat. */
export function chime(force = false) {
  if (!force && !soundOn()) return;
  const now = Date.now();
  if (!force && now - lastChime < 1500) return;
  lastChime = now;
  try {
    const s = soundOutput();
    if (!s) return;
    if (s.ctx.state === "suspended") void s.ctx.resume().catch(() => undefined);
    const t = s.ctx.currentTime + 0.03;
    for (const round of [0, RING_AGAIN]) {
      RING.forEach((freq, i) => bell(s.ctx, s.out, freq, t + round + i * NOTE_GAP));
    }
  } catch { /* No sound on this browser. */ }
}

/** Presence names come from the signed-in people with a live connection to this party. */
export function onlineLabel(names: readonly string[] | undefined): string {
  return names?.length ? `${names.join(", ")} Online` : "Online";
}

/* ------------------------------------------------------------ a new message, shown beside the corner button */

export type Peek = { conversationId: string; senderName: string; body: string; at: number };
let peek: Peek | null = null;
const peekListeners = new Set<() => void>();

export function showPeek(p: Omit<Peek, "at">) {
  peek = { ...p, at: Date.now() };
  peekListeners.forEach((l) => l());
}

export function clearPeek() {
  if (!peek) return;
  peek = null;
  peekListeners.forEach((l) => l());
}

export function usePeek(): Peek | null {
  return React.useSyncExternalStore(
    (l) => { peekListeners.add(l); return () => { peekListeners.delete(l); }; },
    () => peek,
    () => null,
  );
}

/** What a distributor usually asks each desk: one tap fills the box. */
export const STARTERS: Record<string, string[]> = {
  SALES: ["Has my order been approved?", "When can my truck load?", "I'd like to place an order."],
  ACCOUNTS: ["Has my payment been received?", "Please send my statement.", "What do I owe?"],
  WEIGHBRIDGE: ["Has my truck been weighed?", "What is the net weight?"],
  GATE: ["Is my truck inside?", "Has my truck left the plant?"],
  LOADING_BAY: ["Has loading started?", "When will my truck be loaded?"],
};

/** A few faces and signs for the box, no picker to load. */
export const EMOJI = ["👍", "🙏", "✅", "👌", "😊", "🙂", "⏳", "🚚", "📄", "💰", "☎️", "⚠️", "❌", "🎉", "👋", "🔥"];

/** The corner window wide (two panes) or narrow, as each person last left it. */
const WIDE_KEY = "pms-chat-wide";
export function wideOn(): boolean {
  try { return localStorage.getItem(WIDE_KEY) === "on"; } catch { return false; }
}
export function setWide(on: boolean) {
  try { localStorage.setItem(WIDE_KEY, on ? "on" : "off"); } catch { /* Browsers may disable storage. */ }
}

/** A soft two-note chime, once: a truck has come in to the loading bay. Quieter than a chat message. */
export function arrivalChime() {
  try {
    const s = soundOutput();
    if (!s) return;
    if (s.ctx.state === "suspended") void s.ctx.resume().catch(() => undefined);
    const t = s.ctx.currentTime + 0.03;
    [659.25, 987.77].forEach((freq, i) => bell(s.ctx, s.out, freq, t + i * 0.16, 0.35));
  } catch { /* No sound on this browser. */ }
}
