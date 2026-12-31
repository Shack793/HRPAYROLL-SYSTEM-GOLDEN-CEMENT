/** eMeet: video meetings between staff. Shapes match finance-api's /api/v1/meet answers. */

export const MEET = "/api/v1/meet";

export type Face = { userId: string; name: string; inRoom: boolean };
export type MeetingStatus = "SCHEDULED" | "LIVE" | "ENDED" | "CANCELLED";
export type Meeting = {
  id: string; code: string; title: string; agenda: string; hostId: string; hostName: string;
  startsAt: string; durationMinutes: number; instant: boolean; locked: boolean; status: MeetingStatus;
  startedAt?: string | null; endedAt?: string | null; peak: number; invited: number; accepted: number; inRoom: number;
  myRole?: "HOST" | "GUEST" | null; myResponse?: "PENDING" | "ACCEPTED" | "DECLINED" | null; faces: Face[];
};
export type Attendee = {
  userId: string; name: string; detail: string; role: "HOST" | "GUEST"; response: "PENDING" | "ACCEPTED" | "DECLINED";
  inRoom: boolean; firstJoinedAt?: string | null; lastLeftAt?: string | null; cameWithLink: boolean;
};
export type MeetingDetail = { meeting: Meeting; attendees: Attendee[]; canManage: boolean; link: string };
export type MeetSummary = { ready: boolean; answering: boolean; liveNow: number; today: number; upcoming: number; invitations: number };
export type Person = { id: string; name: string; detail: string; online: boolean };
export type JoinPass = { url: string; token: string; room: string; identity: string; name: string; host: boolean; meeting: Meeting };
export type ChatLine = { id: number; userId: string; name: string; body: string; sentAt: string; clientId: string };

const CODE = /([a-z]{3}-[a-z]{4}-[a-z]{3})/;

/** A meeting code typed or pasted any way: "abc-defg-hij", a full link, or with capitals and spaces. */
export function meetingCode(text: string): string | null {
  const t = text.trim().toLowerCase().replace(/\s+/g, "");
  const m = CODE.exec(t);
  if (m) return m[1];
  const bare = t.replace(/[^a-z]/g, "");
  return bare.length === 10 ? `${bare.slice(0, 3)}-${bare.slice(3, 7)}-${bare.slice(7)}` : null;
}

/** The meeting room's address. */
export function roomHref(code: string): string {
  return `/emeet/${code}`;
}

/**
 * Opens a meeting room with a full page load. The browser applies the camera,
 * microphone and screen-sharing rules of the page that was first loaded, and
 * only the room's own page allows them, so a quick in-app jump would leave
 * them blocked.
 */
export function enterRoom(code: string): void {
  window.location.assign(roomHref(code));
}

export function endsAt(m: Pick<Meeting, "startsAt" | "durationMinutes">): Date {
  return new Date(new Date(m.startsAt).getTime() + m.durationMinutes * 60_000);
}

export function minutesLabel(minutes: number): string {
  if (minutes < 60) return `${minutes} min`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return m ? `${h} h ${m} min` : `${h} h`;
}

const clock = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit" });
const dayName = new Intl.DateTimeFormat("en-GB", { weekday: "long", day: "numeric", month: "long" });
const shortDay = new Intl.DateTimeFormat("en-GB", { weekday: "short", day: "numeric", month: "short" });

export function clockTime(v: string | Date): string {
  return clock.format(new Date(v));
}

export function shortDate(v: string | Date): string {
  return shortDay.format(new Date(v));
}

/** "Today", "Tomorrow", "Yesterday" or "Monday 4 January", by the reader's own calendar. */
export function dayLabel(v: string | Date, now = new Date()): string {
  const d = new Date(v);
  const start = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((start(d) - start(now)) / 86_400_000);
  if (diff === 0) return "Today";
  if (diff === 1) return "Tomorrow";
  if (diff === -1) return "Yesterday";
  return dayName.format(d);
}

/** What a meeting is doing right now, in a few words, and how loud to show it. */
export function meetingState(m: Meeting, now = Date.now()): { label: string; tone: "live" | "soon" | "later" | "over" | "cancelled" } {
  if (m.status === "CANCELLED") return { label: "Cancelled", tone: "cancelled" };
  if (m.status === "LIVE") return { label: m.inRoom > 0 ? `Live · ${m.inRoom} in the room` : "Live now", tone: "live" };
  if (m.status === "ENDED") return { label: "Ended", tone: "over" };
  const start = new Date(m.startsAt).getTime();
  const mins = Math.round((start - now) / 60_000);
  if (mins <= 0) return { label: now < endsAt(m).getTime() ? "Starting now" : "Didn't start", tone: now < endsAt(m).getTime() ? "soon" : "over" };
  if (mins < 60) return { label: `Starts in ${mins} min`, tone: "soon" };
  if (mins < 24 * 60) return { label: `In ${Math.round(mins / 60)} h`, tone: "later" };
  return { label: shortDate(m.startsAt), tone: "later" };
}

/** Whether the Join button should lead: live, or within ten minutes of the start. */
export function joinable(m: Meeting, now = Date.now()): boolean {
  if (m.status === "LIVE") return true;
  if (m.status !== "SCHEDULED") return false;
  const start = new Date(m.startsAt).getTime();
  return now >= start - 10 * 60_000 && now < endsAt(m).getTime() + 30 * 60_000;
}

/** A local date and time for the date and time pickers, and back. */
export function localParts(d: Date): { date: string; time: string } {
  const pad = (n: number) => String(n).padStart(2, "0");
  return { date: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`, time: `${pad(d.getHours())}:${pad(d.getMinutes())}` };
}

export function fromLocalParts(date: string, time: string): Date | null {
  if (!date || !time) return null;
  const d = new Date(`${date}T${time}:00`);
  return Number.isNaN(d.getTime()) ? null : d;
}

/** The next quarter hour at least 10 minutes away: a sensible default start. */
export function nextSlot(now = new Date()): Date {
  const d = new Date(now.getTime() + 10 * 60_000);
  d.setSeconds(0, 0);
  d.setMinutes(Math.ceil(d.getMinutes() / 15) * 15);
  return d;
}

export function initialsOf(name: string): string {
  const words = name.replace(/[^\p{L}\p{N} ]/gu, " ").split(/\s+/).filter(Boolean);
  return ((words[0]?.[0] ?? "?") + (words.length > 1 ? words[words.length - 1][0] : "")).toUpperCase();
}

/** A steady colour per person, from the Golden Cement palette, so the same face is always the same colour. */
export function faceTone(id: string): number {
  let h = 0;
  for (let i = 0; i < id.length; i++) h = (h * 31 + id.charCodeAt(i)) >>> 0;
  return h % 6;
}
