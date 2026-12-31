"use client";

import "@/components/mail/mailbox.css";
import "./emeet.css";
import * as React from "react";
import { parseAsString, useQueryState } from "nuqs";
import {
  ArrowRight, CalendarCheck, CalendarDays, CalendarPlus, Check, Copy, History, Inbox, KeyRound, Lock, MailOpen, Radio, RefreshCw,
  Search, Users, Video, X,
} from "lucide-react";
import { Button, EmptyState, Segmented, Skeleton, toast } from "@pms/ui";
import { api, useAction, useApi } from "@/lib/api";
import { useMe } from "@/lib/me";
import {
  clockTime, dayLabel, endsAt, enterRoom, faceTone, initialsOf, joinable, MEET, meetingCode, meetingState, minutesLabel, roomHref,
  type Meeting, type MeetingDetail, type MeetSummary,
} from "@/lib/meet";
import { useLiveEvents } from "@/lib/live";
import { useQueryClient } from "@tanstack/react-query";
import { MeetingDialog } from "./meeting-dialog";
import { ScheduleDialog } from "./schedule-dialog";

type Scope = "upcoming" | "invitations" | "past";
const STATS = [
  { key: "liveNow", label: "Live now", icon: Radio, scope: "upcoming" },
  { key: "today", label: "Today", icon: CalendarCheck, scope: "upcoming" },
  { key: "upcoming", label: "Coming up", icon: CalendarDays, scope: "upcoming" },
  { key: "invitations", label: "Invitations", icon: MailOpen, scope: "invitations" },
] as const;

function greeting(hour: number) {
  return hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
}

/** eMeet: meet colleagues on video. Start one now, book one for later, answer invitations, rejoin from the list. */
export function Emeet() {
  const me = useMe();
  const qc = useQueryClient();
  const [scope, setScope] = useQueryState("show", parseAsString.withDefault("upcoming"));
  const [open, setOpen] = useQueryState("m", parseAsString);
  const [search, setSearch] = React.useState("");
  const [scheduling, setScheduling] = React.useState(false);
  const [editing, setEditing] = React.useState<MeetingDetail | null>(null);
  const summary = useApi<MeetSummary>(`${MEET}/summary`, undefined, { refetchInterval: 30_000 });
  const list = useApi<Meeting[]>(`${MEET}/meetings`, { scope }, { refetchInterval: 30_000, keepPrevious: true });
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => { const t = window.setInterval(() => setNow(Date.now()), 30_000); return () => window.clearInterval(t); }, []);

  // Someone invited me, or a meeting I'm in changed: refresh at once.
  useLiveEvents((event) => {
    if (event === "meet" || event === "reconnected") void qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith(MEET) });
  });

  const start = useAction(() => api<MeetingDetail>(`${MEET}/meetings`, { body: { title: "", instant: true, invitees: [] } }), {
    invalidate: [MEET], onSuccess: (d) => enterRoom(d.meeting.code),
  });

  const respond = useAction(({ code, response }: { code: string; response: "ACCEPTED" | "DECLINED" }) =>
    api(`${MEET}/meetings/${code}/respond`, { body: { response } }), {
    success: (_, v) => (v.response === "ACCEPTED" ? "You're down as coming" : "You've said you can't come"), invalidate: [MEET],
  });

  const needle = search.trim().toLowerCase();
  const rows = (list.data ?? []).filter((m) => !needle || m.title.toLowerCase().includes(needle) || m.hostName.toLowerCase().includes(needle)
    || m.code.includes(needle) || m.faces.some((f) => f.name.toLowerCase().includes(needle)));
  const groups = React.useMemo(() => {
    const g = new Map<string, Meeting[]>();
    for (const m of rows) {
      const key = m.status === "LIVE" ? "Live now" : dayLabel(scope === "past" ? (m.endedAt ?? m.startsAt) : m.startsAt);
      g.set(key, [...(g.get(key) ?? []), m]);
    }
    return [...g.entries()];
  }, [rows, scope]);

  const s = summary.data;
  const refreshing = summary.isFetching || list.isFetching;

  return (
    <div className="emeet space-y-5">
      <EmeetHero name={me.name ?? me.username ?? ""} summary={s} scope={scope as Scope} refreshing={refreshing}
        onScope={(v) => void setScope(v === "upcoming" ? null : v)}
        actions={(
          <>
            <Button variant="ghost" size="icon" className="mailbox-hero-refresh" aria-label="Refresh" title="Refresh"
              onClick={() => { void summary.refetch(); void list.refetch(); }}><RefreshCw /></Button>
            <JoinWithCode onJoin={enterRoom} />
            <Button variant="secondary" onClick={() => { setEditing(null); setScheduling(true); }}><CalendarPlus />Schedule</Button>
            <Button variant="primary" loading={start.isPending} disabled={s ? !s.ready || !s.answering : false} onClick={() => start.mutate(undefined)}
              title={s && !s.ready ? "The video server isn't connected yet" : s && !s.answering ? "The video server isn't answering right now" : undefined}><Video />Start a meeting</Button>
          </>
        )} />

      {s && !s.ready ? (
        <p className="emeet-offline" role="status"><Radio />Video calls aren&apos;t connected on this server yet. You can still book meetings and invite people.</p>
      ) : s && !s.answering ? (
        <p className="emeet-offline" role="status"><Radio />The video server isn&apos;t answering right now. You can still book meetings; joining works again as soon as it&apos;s back.</p>
      ) : null}

      <div className="emeet-toolbar">
        <Segmented<Scope>
          value={scope as Scope}
          onChange={(v) => void setScope(v === "upcoming" ? null : v)}
          options={[
            { value: "upcoming", label: "Coming up", count: s?.upcoming },
            { value: "invitations", label: "Invitations", count: s?.invitations },
            { value: "past", label: "Past" },
          ]}
        />
        <label className="emeet-search">
          <Search aria-hidden />
          <input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Search meetings, hosts or people" aria-label="Search meetings" />
          {search ? <button type="button" aria-label="Clear search" onClick={() => setSearch("")}><X /></button> : null}
        </label>
      </div>

      {list.isLoading ? (
        <div className="emeet-list">{Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-[104px] w-full rounded-2xl" />)}</div>
      ) : rows.length === 0 ? (
        <EmptyState
          className="emeet-empty"
          icon={scope === "past" ? <History /> : scope === "invitations" ? <Inbox /> : <Video />}
          title={needle ? "No meeting matches your search" : scope === "past" ? "No past meetings yet" : scope === "invitations" ? "No invitations waiting" : "Nothing booked"}
          description={needle ? undefined : scope === "upcoming" ? "Start a meeting now, or book one and invite colleagues." : undefined}
          action={!needle && scope === "upcoming" ? (
            <div className="flex flex-wrap justify-center gap-2">
              <Button variant="secondary" onClick={() => { setEditing(null); setScheduling(true); }}><CalendarPlus />Schedule</Button>
              <Button variant="primary" disabled={s ? !s.ready : false} loading={start.isPending} onClick={() => start.mutate(undefined)}><Video />Start a meeting</Button>
            </div>
          ) : undefined}
        />
      ) : (
        <div className="emeet-list">
          {groups.map(([label, items]) => (
            <section key={label} className="emeet-day" aria-label={label}>
              <h2 className="emeet-day-label" data-live={label === "Live now" || undefined}>{label === "Live now" ? <i /> : null}{label}<span>{items.length}</span></h2>
              <ul className="emeet-cards">
                {items.map((m, i) => (
                  <MeetingCard key={m.id} m={m} i={i} now={now} past={scope === "past"} onOpen={() => void setOpen(m.code)}
                    onRespond={(response) => respond.mutate({ code: m.code, response })}
                    responding={respond.isPending && respond.variables?.code === m.code ? respond.variables.response : null} />
                ))}
              </ul>
            </section>
          ))}
        </div>
      )}

      <MeetingDialog code={open} onOpenChange={(o) => { if (!o) void setOpen(null); }}
        onEdit={(d) => { void setOpen(null); setEditing(d); setScheduling(true); }} />
      <ScheduleDialog open={scheduling} onOpenChange={setScheduling} editing={editing}
        onSaved={(d) => { if (!editing) void setOpen(d.meeting.code); }} />
    </div>
  );
}

function EmeetHero({ name, summary, scope, refreshing, onScope, actions }: {
  name: string; summary?: MeetSummary; scope: Scope; refreshing: boolean; onScope: (s: Scope) => void; actions: React.ReactNode;
}) {
  const [hello, setHello] = React.useState<string | null>(null);
  React.useEffect(() => { setHello(greeting(new Date().getHours())); }, []);
  return (
    <section className="mailbox-hero emeet-hero" aria-labelledby="emeet-title" data-refreshing={refreshing || undefined}>
      <span className="mailbox-hero-mark" aria-hidden><Video /></span>
      <div className="mailbox-hero-top">
        <div className="mailbox-hero-id">
          <span className="mailbox-hero-avatar emeet-hero-avatar" aria-hidden><Video /><i /></span>
          <div className="min-w-0">
            <p className="mailbox-hero-eyebrow"><Users />Video meetings</p>
            <h1 id="emeet-title" className="mailbox-hero-title">eMeet</h1>
            <div className="mailbox-hero-who">
              <span className="mailbox-hero-hello">{hello ? `${hello}, ${name.split(" ")[0]}` : name}</span>
              {summary?.liveNow ? <span className="emeet-state" data-tone="live"><i />{summary.liveNow} live now</span> : null}
            </div>
          </div>
        </div>
        <div className="mailbox-hero-actions emeet-hero-actions">{actions}</div>
      </div>
      <div className="mailbox-hero-stats" role="group" aria-label="Your meetings">
        {STATS.map((t, i) => {
          const n = summary ? summary[t.key] : undefined;
          const active = t.key === "invitations" ? scope === "invitations" : t.key === "upcoming" ? scope === "upcoming" : false;
          return (
            <button key={t.key} type="button" className="mailbox-hero-stat" style={{ "--i": i } as React.CSSProperties}
              data-active={active || undefined} data-hot={((t.key === "liveNow" || t.key === "invitations") && !!n) || undefined}
              aria-pressed={active} onClick={() => onScope(t.scope)}>
              <span className="mailbox-hero-stat-icon"><t.icon /></span>
              <span className="min-w-0">
                <span className="mailbox-hero-stat-value">{n === undefined ? "–" : n.toLocaleString()}</span>
                <span className="mailbox-hero-stat-label">{t.label}</span>
              </span>
            </button>
          );
        })}
      </div>
    </section>
  );
}

function JoinWithCode({ onJoin }: { onJoin: (code: string) => void }) {
  const [value, setValue] = React.useState("");
  const [bad, setBad] = React.useState(false);
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const code = meetingCode(value);
    if (!code) { setBad(true); return; }
    onJoin(code);
  };
  return (
    <form className="emeet-code" onSubmit={submit} data-bad={bad || undefined}>
      <KeyRound aria-hidden />
      <input value={value} onChange={(e) => { setValue(e.target.value); setBad(false); }} placeholder="Code or link" aria-label="Meeting code or link"
        aria-invalid={bad} spellCheck={false} autoComplete="off" />
      <button type="submit" aria-label="Join with this code" disabled={!value.trim()}><ArrowRight /></button>
    </form>
  );
}

function MeetingCard({ m, i, now, past, onOpen, onRespond, responding }: {
  m: Meeting; i: number; now: number; past: boolean; onOpen: () => void;
  onRespond: (r: "ACCEPTED" | "DECLINED") => void; responding: "ACCEPTED" | "DECLINED" | null;
}) {
  const state = meetingState(m, now);
  const lead = joinable(m, now);
  const pending = m.myRole === "GUEST" && m.myResponse === "PENDING" && !past;
  const [copied, setCopied] = React.useState(false);
  const copy = async (e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await navigator.clipboard.writeText(`${window.location.origin}/emeet/${m.code}`);
      setCopied(true); toast.success("Link copied"); window.setTimeout(() => setCopied(false), 1500);
    } catch { toast.error("Couldn't copy the link"); }
  };
  const extra = m.invited - m.faces.length;
  return (
    <li className="emeet-card" data-tone={state.tone} data-pending={pending || undefined} style={{ "--i": i } as React.CSSProperties}>
      <button type="button" className="emeet-card-hit" onClick={onOpen} aria-label={`Open ${m.title}`} />
      <div className="emeet-card-time" aria-hidden>
        <strong>{clockTime(m.startsAt)}</strong>
        <span>{clockTime(endsAt(m))}</span>
      </div>
      <div className="emeet-card-main">
        <div className="emeet-card-top">
          <span className="emeet-state" data-tone={state.tone}>{state.tone === "live" ? <i /> : null}{state.label}</span>
          {m.locked ? <span className="emeet-tag"><Lock />Invited only</span> : null}
          {m.myRole === "HOST" ? <span className="emeet-tag is-host">You host</span> : null}
          {pending ? <span className="emeet-tag is-new">New invitation</span> : null}
        </div>
        <h3 className="emeet-card-title">{m.title}</h3>
        <p className="emeet-card-sub">
          {m.myRole === "HOST" ? "Your meeting" : `${m.hostName}`} · {minutesLabel(m.durationMinutes)}
          {past && m.peak ? ` · ${m.peak} joined` : ""}
        </p>
      </div>
      <div className="emeet-faces" aria-label={`${m.invited} people`}>
        {m.faces.map((f) => (
          <span key={f.userId} className="emeet-face" data-tone={faceTone(f.userId)} data-live={f.inRoom || undefined} title={f.name}>{initialsOf(f.name)}</span>
        ))}
        {extra > 0 ? <span className="emeet-face is-more">+{extra}</span> : null}
      </div>
      <div className="emeet-card-actions">
        {pending ? (
          <>
            <Button size="sm" variant="secondary" loading={responding === "DECLINED"} onClick={(e) => { e.stopPropagation(); onRespond("DECLINED"); }}><X />No</Button>
            <Button size="sm" variant="soft" loading={responding === "ACCEPTED"} onClick={(e) => { e.stopPropagation(); onRespond("ACCEPTED"); }}><Check />Yes</Button>
          </>
        ) : null}
        {!past && m.status !== "CANCELLED" ? (
          <>
            <Button size="icon-sm" variant="ghost" onClick={copy} aria-label="Copy link" title="Copy link">{copied ? <Check /> : <Copy />}</Button>
            <Button asChild size="sm" variant={lead ? "primary" : "secondary"} className={lead ? "emeet-join-glow" : undefined}>
              <a href={roomHref(m.code)} onClick={(e) => e.stopPropagation()}><Video />{m.status === "LIVE" ? "Join now" : "Join"}</a>
            </Button>
          </>
        ) : null}
      </div>
    </li>
  );
}
