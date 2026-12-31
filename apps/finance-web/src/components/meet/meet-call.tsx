"use client";

import * as React from "react";
import {
  Camera, CameraOff, Copy, Crown, Hand, Lock, LockOpen, MessageSquare, Mic, MicOff, MonitorUp, MoreVertical,
  PhoneOff, Send, Smile, UserMinus, UserPlus, Users, VolumeX, X,
} from "lucide-react";
import {
  isTrackReference, RoomAudioRenderer, useConnectionQualityIndicator, useDataChannel, useIsMuted, useIsSpeaking,
  useLocalParticipant, useParticipantAttribute, useParticipants, useRoomContext, useStartAudio, useTracks, VideoTrack,
  type TrackReferenceOrPlaceholder,
} from "@livekit/components-react";
import { ConnectionQuality, type Participant, RoomEvent, Track } from "livekit-client";
import { Button, Menu, toast } from "@pms/ui";
import { api, useAction } from "@/lib/api";
import { faceTone, initialsOf, MEET, type ChatLine, type JoinPass, type MeetingDetail, type Person } from "@/lib/meet";
import { PeoplePicker } from "./people-picker";

const REACTIONS = ["👍", "👏", "😂", "❤️", "🎉", "🙏"];
const encoder = new TextEncoder();
const decoder = new TextDecoder();

type Panel = "chat" | "people" | null;
type Floating = { id: number; emoji: string; name: string; left: number };

function isHost(p: Participant): boolean {
  try { return JSON.parse(p.metadata || "{}").host === true; } catch { return false; }
}

/** The call: everyone's video, screen sharing, chat, people, reactions, raised hands and the host's controls. */
export function MeetCall({ pass, detail, onLeave, onEndForAll }: {
  pass: JoinPass; detail?: MeetingDetail; onLeave: () => void; onEndForAll: () => void;
}) {
  const room = useRoomContext();
  const { localParticipant, isMicrophoneEnabled, isCameraEnabled, isScreenShareEnabled } = useLocalParticipant();
  const participants = useParticipants();
  const tracks = useTracks([{ source: Track.Source.Camera, withPlaceholder: true }, { source: Track.Source.ScreenShare, withPlaceholder: false }], { onlySubscribed: false });
  const screens = tracks.filter((t) => isTrackReference(t) && t.source === Track.Source.ScreenShare);
  const cams = tracks.filter((t) => t.source === Track.Source.Camera);
  const [panel, setPanel] = React.useState<Panel>(null);
  const [chat, setChat] = React.useState<ChatLine[]>([]);
  const [unread, setUnread] = React.useState(0);
  const [floating, setFloating] = React.useState<Floating[]>([]);
  const [reacting, setReacting] = React.useState(false);
  const hand = useParticipantAttribute("hand", { participant: localParticipant });
  const audio = useStartAudio({ room, props: {} });
  const panelRef = React.useRef<Panel>(null);
  panelRef.current = panel;
  const host = pass.host;
  const m = detail?.meeting ?? pass.meeting;

  // Timer from when the meeting started.
  const [elapsed, setElapsed] = React.useState("");
  React.useEffect(() => {
    const from = m.startedAt ? new Date(m.startedAt).getTime() : Date.now();
    const tick = () => {
      const s = Math.max(0, Math.floor((Date.now() - from) / 1000));
      const h = Math.floor(s / 3600), mm = Math.floor((s % 3600) / 60), ss = s % 60;
      setElapsed(`${h ? `${h}:` : ""}${String(mm).padStart(h ? 2 : 1, "0")}:${String(ss).padStart(2, "0")}`);
    };
    tick();
    const t = window.setInterval(tick, 1000);
    return () => window.clearInterval(t);
  }, [m.startedAt]);

  // Chat history, then live lines over the call's data channel. A line is kept once, however it arrives.
  React.useEffect(() => {
    void api<ChatLine[]>(`${MEET}/meetings/${pass.room}/messages`).then((lines) => setChat(lines)).catch(() => undefined);
  }, [pass.room]);
  const addLine = React.useCallback((line: ChatLine) => {
    setChat((c) => (c.some((x) => x.clientId === line.clientId) ? c : [...c, line]));
  }, []);
  const chatChannel = useDataChannel("chat", (msg) => {
    try {
      const line = JSON.parse(decoder.decode(msg.payload)) as ChatLine;
      addLine(line);
      if (panelRef.current !== "chat") {
        setUnread((n) => n + 1);
        toast(line.name, { description: line.body.length > 90 ? `${line.body.slice(0, 90)}…` : line.body, duration: 3500 });
      }
    } catch { /* not a chat line */ }
  });
  const reactChannel = useDataChannel("reaction", (msg) => {
    try { const r = JSON.parse(decoder.decode(msg.payload)) as { emoji: string; name: string }; float(r.emoji, r.name); } catch { /* ignore */ }
  });

  const float = (emoji: string, name: string) => {
    const id = Date.now() + Math.random();
    setFloating((f) => [...f.slice(-14), { id, emoji, name, left: 8 + Math.random() * 30 }]);
    window.setTimeout(() => setFloating((f) => f.filter((x) => x.id !== id)), 3600);
  };
  const react = (emoji: string) => {
    float(emoji, "You");
    void reactChannel.send(encoder.encode(JSON.stringify({ emoji, name: pass.name })), { reliable: false });
    setReacting(false);
  };

  const send = async (body: string) => {
    const clientId = crypto.randomUUID();
    const optimistic: ChatLine = { id: -Date.now(), userId: pass.identity, name: pass.name, body, sentAt: new Date().toISOString(), clientId };
    addLine(optimistic);
    try {
      const saved = await api<ChatLine>(`${MEET}/meetings/${pass.room}/messages`, { body: { body, clientId } });
      setChat((c) => c.map((x) => (x.clientId === clientId ? saved : x)));
      await chatChannel.send(encoder.encode(JSON.stringify(saved)), { reliable: true });
    } catch {
      setChat((c) => c.filter((x) => x.clientId !== clientId));
      toast.error("Message not sent. Try again.");
    }
  };

  // Who came and went, in a quiet line.
  React.useEffect(() => {
    const joined = (p: Participant) => toast(`${p.name || "Someone"} joined`, { duration: 2500 });
    const left = (p: Participant) => toast(`${p.name || "Someone"} left`, { duration: 2500 });
    room.on(RoomEvent.ParticipantConnected, joined).on(RoomEvent.ParticipantDisconnected, left);
    return () => { room.off(RoomEvent.ParticipantConnected, joined).off(RoomEvent.ParticipantDisconnected, left); };
  }, [room]);

  const toggleMic = React.useCallback(() => void localParticipant.setMicrophoneEnabled(!isMicrophoneEnabled).catch(() => toast.error("The microphone couldn't start")), [localParticipant, isMicrophoneEnabled]);
  const toggleCam = React.useCallback(() => void localParticipant.setCameraEnabled(!isCameraEnabled).catch(() => toast.error("The camera couldn't start")), [localParticipant, isCameraEnabled]);
  const toggleScreen = () => void localParticipant.setScreenShareEnabled(!isScreenShareEnabled, { audio: true }).catch((e: Error) => {
    if (e.name !== "NotAllowedError") toast.error("Screen sharing couldn't start");
  });
  const toggleHand = () => void localParticipant.setAttributes({ hand: hand ? "" : String(Date.now()) });

  // Ctrl/⌘+D microphone, Ctrl/⌘+E camera, as in other meeting apps.
  React.useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (!(e.ctrlKey || e.metaKey) || e.altKey) return;
      if (e.key.toLowerCase() === "d") { e.preventDefault(); toggleMic(); }
      if (e.key.toLowerCase() === "e") { e.preventDefault(); toggleCam(); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [toggleMic, toggleCam]);

  const muteAll = useAction(() => api<{ muted: number }>(`${MEET}/meetings/${pass.room}/participants/all/mute`, { method: "POST" }), {
    success: (r) => (r.muted ? `Muted ${r.muted} microphone${r.muted === 1 ? "" : "s"}` : "Everyone is already muted"), invalidate: [],
  });
  const lock = useAction((locked: boolean) => api(`${MEET}/meetings/${pass.room}`, { method: "PATCH", body: { locked } }), {
    success: (_, l) => (l ? "Locked: only invited people can join" : "Unlocked: anyone with the link can join"), invalidate: [MEET],
  });

  const copyLink = async () => {
    try { await navigator.clipboard.writeText(detail?.link ?? `${window.location.origin}/emeet/${pass.room}`); toast.success("Link copied"); }
    catch { toast.error("Couldn't copy the link"); }
  };

  const open = (p: Panel) => { setPanel((cur) => (cur === p ? null : p)); if (p === "chat") setUnread(0); };
  const hands = participants.filter((p) => p.attributes?.hand).length;
  const stageClass = screens.length ? "is-stage" : "";
  const count = cams.length;

  return (
    <div className="emeet-call" data-panel={panel ?? undefined}>
      <header className="emeet-call-bar">
        <div className="emeet-call-title">
          <span className="emeet-rec" aria-hidden><i /></span>
          <strong className="truncate">{m.title}</strong>
          <span className="emeet-call-meta">{elapsed}</span>
          {m.locked ? <span className="emeet-call-chip"><Lock />Invited only</span> : null}
        </div>
        <div className="flex items-center gap-1.5">
          {hands ? <span className="emeet-call-chip is-hand"><Hand />{hands}</span> : null}
          <button type="button" className="emeet-call-chip is-button is-copy" onClick={() => void copyLink()} title="Copy link"><Copy /><span className="font-mono">{pass.room}</span></button>
          <button type="button" className="emeet-call-chip is-button is-tap" onClick={() => open("people")} aria-label="Show people" title="People">
            <Users />{participants.length}
          </button>
          <button type="button" className="emeet-call-chip is-button is-phone" onClick={() => open("chat")} aria-label="Open chat" title="Chat">
            <MessageSquare />{unread ? <span className="emeet-unread">{unread > 9 ? "9+" : unread}</span> : null}
          </button>
        </div>
      </header>

      <div className="emeet-call-body">
        <div className={`emeet-stage ${stageClass}`} data-count={Math.min(count, 9)}>
          {screens.length ? (
            <>
              <div className="emeet-stage-main">
                {screens.slice(0, 1).map((t) => <Tile key={`${t.participant.identity}-screen`} trackRef={t} screen />)}
              </div>
              <div className="emeet-stage-strip scrollbar-thin">
                {cams.map((t) => <Tile key={t.participant.identity} trackRef={t} small />)}
              </div>
            </>
          ) : (
            <div className="emeet-grid" style={{ "--cols": count <= 1 ? 1 : count <= 4 ? 2 : count <= 9 ? 3 : 4 } as React.CSSProperties}>
              {cams.map((t) => <Tile key={t.participant.identity} trackRef={t} />)}
            </div>
          )}
          {count === 1 && !screens.length ? (
            <div className="emeet-alone">
              <p>You&apos;re the only one here</p>
              <div className="flex gap-2">
                <button type="button" onClick={() => void copyLink()}><Copy />Copy link</button>
                <button type="button" onClick={() => open("people")}><UserPlus />Invite</button>
              </div>
            </div>
          ) : null}
          <div className="emeet-floats" aria-hidden>
            {floating.map((f) => (
              <span key={f.id} className="emeet-float" style={{ left: `${f.left}%` }}><b>{f.emoji}</b><small>{f.name}</small></span>
            ))}
          </div>
          {!audio.canPlayAudio ? (
            <button type="button" className="emeet-allow-audio" onClick={() => audio.mergedProps.onClick()}>
              Click to hear the meeting
            </button>
          ) : null}
        </div>

        {panel ? (
          <aside className="emeet-panel" aria-label={panel === "chat" ? "Chat" : "People"}>
            <header>
              <div className="emeet-panel-tabs" role="tablist">
                <button type="button" role="tab" aria-selected={panel === "people"} onClick={() => setPanel("people")}><Users />People <span>{participants.length}</span></button>
                <button type="button" role="tab" aria-selected={panel === "chat"} onClick={() => { setPanel("chat"); setUnread(0); }}><MessageSquare />Chat</button>
              </div>
              <button type="button" className="emeet-panel-close" aria-label="Close panel" onClick={() => setPanel(null)}><X /></button>
            </header>
            {panel === "chat"
              ? <ChatPanel lines={chat} me={pass.identity} onSend={send} />
              : <PeoplePanel participants={participants} detail={detail} host={host} room={pass.room} me={pass.identity} />}
          </aside>
        ) : null}
      </div>

      <footer className="emeet-controls" role="toolbar" aria-label="Call controls">
        <div className="emeet-controls-side max-md:hidden"><span className="font-mono text-xs opacity-70">{pass.room}</span></div>
        <div className="emeet-controls-main">
          <Control on={isMicrophoneEnabled} onClick={toggleMic} label={isMicrophoneEnabled ? "Mute (Ctrl+D)" : "Unmute (Ctrl+D)"} icon={isMicrophoneEnabled ? Mic : MicOff} danger={!isMicrophoneEnabled} />
          <Control on={isCameraEnabled} onClick={toggleCam} label={isCameraEnabled ? "Turn camera off (Ctrl+E)" : "Turn camera on (Ctrl+E)"} icon={isCameraEnabled ? Camera : CameraOff} danger={!isCameraEnabled} />
          <Control on={isScreenShareEnabled} onClick={toggleScreen} label={isScreenShareEnabled ? "Stop sharing" : "Share your screen"} icon={MonitorUp} active={isScreenShareEnabled} className="is-wide" />
          <Control on={!!hand} onClick={toggleHand} label={hand ? "Lower your hand" : "Raise your hand"} icon={Hand} active={!!hand} />
          <div className="relative">
            <Control on={reacting} onClick={() => setReacting((r) => !r)} label="React" icon={Smile} active={reacting} />
            {reacting ? (
              <div className="emeet-reactions" role="menu">
                {REACTIONS.map((e) => <button key={e} type="button" role="menuitem" onClick={() => react(e)} aria-label={`React ${e}`}>{e}</button>)}
              </div>
            ) : null}
          </div>
          {host ? (
            <Menu
              align="start"
              trigger={<button type="button" className="emeet-ctl" aria-label="Host controls" title="Host controls"><MoreVertical /></button>}
              items={[
                { label: "Mute everyone", icon: <VolumeX />, onSelect: () => muteAll.mutate(undefined) },
                { label: m.locked ? "Unlock meeting" : "Lock to invited people", icon: m.locked ? <LockOpen /> : <Lock />, onSelect: () => lock.mutate(!m.locked) },
                "separator",
                { label: "End meeting for everyone", icon: <PhoneOff />, danger: true, onSelect: () => { if (window.confirm("End the meeting for everyone?")) onEndForAll(); } },
              ]}
            />
          ) : null}
          <button type="button" className="emeet-leave" onClick={onLeave} aria-label="Leave the meeting" title="Leave"><PhoneOff /><span className="max-sm:hidden">Leave</span></button>
        </div>
        <div className="emeet-controls-side is-end">
          <Control on={panel === "people"} onClick={() => open("people")} label="People" icon={Users} active={panel === "people"} />
          <span className="relative">
            <Control on={panel === "chat"} onClick={() => open("chat")} label="Chat" icon={MessageSquare} active={panel === "chat"} />
            {unread ? <span className="emeet-unread">{unread > 9 ? "9+" : unread}</span> : null}
          </span>
        </div>
      </footer>
      <RoomAudioRenderer />
    </div>
  );
}

function Control({ on, onClick, label, icon: Icon, danger, active, className }: {
  on: boolean; onClick: () => void; label: string; icon: React.ElementType; danger?: boolean; active?: boolean; className?: string;
}) {
  return (
    <button type="button" className={`emeet-ctl ${className ?? ""}`} data-danger={danger || undefined} data-active={active || undefined}
      aria-pressed={on} aria-label={label} title={label} onClick={onClick}>
      <Icon />
    </button>
  );
}

/** One person's video (or their initials), with their name, microphone, hand and how good their connection is. */
function Tile({ trackRef, screen = false, small = false }: { trackRef: TrackReferenceOrPlaceholder; screen?: boolean; small?: boolean }) {
  const p = trackRef.participant;
  const speaking = useIsSpeaking(p);
  const micMuted = useIsMuted({ participant: p, source: Track.Source.Microphone } as TrackReferenceOrPlaceholder);
  const camMuted = useIsMuted(trackRef);
  const hand = useParticipantAttribute("hand", { participant: p });
  const { quality } = useConnectionQualityIndicator({ participant: p });
  const showVideo = isTrackReference(trackRef) && !camMuted;
  const name = p.name || p.identity;
  const crown = isHost(p);
  return (
    <figure className="emeet-tile" data-speaking={(speaking && !screen) || undefined} data-screen={screen || undefined} data-small={small || undefined}
      data-local={p.isLocal || undefined}>
      {showVideo ? (
        <VideoTrack trackRef={trackRef} className={p.isLocal && !screen ? "emeet-mirror" : undefined} />
      ) : (
        <div className="emeet-tile-off">
          <span className="emeet-face emeet-face-xl" data-tone={faceTone(p.identity)} data-speaking={speaking || undefined}>{initialsOf(name)}</span>
        </div>
      )}
      {hand ? <span className="emeet-tile-hand" title="Hand raised"><Hand /></span> : null}
      <figcaption>
        {micMuted && !screen ? <MicOff className="is-muted" aria-label="Muted" /> : !screen ? <span className="emeet-eq" data-on={speaking || undefined} aria-hidden><i /><i /><i /></span> : <MonitorUp />}
        <span className="truncate">{screen ? `${p.isLocal ? "You are" : `${name} is`} presenting` : p.isLocal ? `${name} (you)` : name}</span>
        {crown && !screen ? <Crown className="emeet-crown" aria-label="Host" /> : null}
        {!screen ? <Signal quality={quality} /> : null}
      </figcaption>
    </figure>
  );
}

function Signal({ quality }: { quality: ConnectionQuality }) {
  const bars = quality === ConnectionQuality.Excellent ? 3 : quality === ConnectionQuality.Good ? 2 : quality === ConnectionQuality.Poor ? 1 : 0;
  const label = quality === ConnectionQuality.Excellent ? "Excellent connection" : quality === ConnectionQuality.Good ? "Good connection" : quality === ConnectionQuality.Poor ? "Poor connection" : "Connection lost";
  return (
    <span className="emeet-signal" data-bars={bars} title={label} aria-label={label}>
      <i /><i /><i />
    </span>
  );
}

function ChatPanel({ lines, me, onSend }: { lines: ChatLine[]; me: string; onSend: (body: string) => void }) {
  const [text, setText] = React.useState("");
  const list = React.useRef<HTMLOListElement>(null);
  React.useEffect(() => { list.current?.scrollTo({ top: list.current.scrollHeight, behavior: "smooth" }); }, [lines.length]);
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const body = text.trim();
    if (!body) return;
    onSend(body);
    setText("");
  };
  return (
    <div className="emeet-chat">
      {lines.length === 0 ? (
        <div className="emeet-chat-empty"><MessageSquare /><p>Messages here are seen by everyone in the meeting and kept with it.</p></div>
      ) : (
        <ol ref={list} className="emeet-chat-lines scrollbar-thin">
          {lines.map((l, i) => {
            const mine = l.userId === me;
            const same = i > 0 && lines[i - 1].userId === l.userId;
            return (
              <li key={l.clientId} data-mine={mine || undefined} data-same={same || undefined}>
                {!same ? <span className="emeet-chat-who">{mine ? "You" : l.name}<time>{new Date(l.sentAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}</time></span> : null}
                <p data-pending={l.id < 0 || undefined}>{l.body}</p>
              </li>
            );
          })}
        </ol>
      )}
      <form onSubmit={submit} className="emeet-chat-form">
        <input value={text} onChange={(e) => setText(e.target.value)} maxLength={2000} placeholder="Send a message to everyone" aria-label="Message" />
        <button type="submit" aria-label="Send" disabled={!text.trim()}><Send /></button>
      </form>
    </div>
  );
}

function PeoplePanel({ participants, detail, host, room, me }: { participants: Participant[]; detail?: MeetingDetail; host: boolean; room: string; me: string }) {
  const [inviting, setInviting] = React.useState(false);
  const [people, setPeople] = React.useState<Person[]>([]);
  const here = new Set(participants.map((p) => p.identity));
  const away = (detail?.attendees ?? []).filter((a) => !here.has(a.userId) && a.response !== "DECLINED");
  const canInvite = host || !detail?.meeting.locked;
  const invite = useAction(() => api<MeetingDetail>(`${MEET}/meetings/${room}/invite`, { body: { invitees: people.map((p) => p.id) } }), {
    success: () => `${people.length} invited. They'll see it on screen and in My MailBox.`, invalidate: [MEET],
    onSuccess: () => { setPeople([]); setInviting(false); },
  });
  const mute = useAction((id: string) => api(`${MEET}/meetings/${room}/participants/${id}/mute`, { method: "POST" }), { success: "Muted", invalidate: [] });
  const remove = useAction((id: string) => api(`${MEET}/meetings/${room}/participants/${id}/remove`, { method: "POST" }), { success: "Removed from the meeting", invalidate: [MEET] });
  const sorted = [...participants].sort((a, b) => Number(!!b.attributes?.hand) - Number(!!a.attributes?.hand) || Number(isHost(b)) - Number(isHost(a)));
  return (
    <div className="emeet-people-panel scrollbar-thin">
      {canInvite ? (
        inviting ? (
          <div className="emeet-invite-row">
            <PeoplePicker value={people} onChange={setPeople} exclude={[...here, ...(detail?.attendees.map((a) => a.userId) ?? [])]} autoFocus />
            <div className="flex justify-end gap-2">
              <Button size="sm" variant="ghost" onClick={() => { setInviting(false); setPeople([]); }}>Cancel</Button>
              <Button size="sm" variant="primary" disabled={!people.length} loading={invite.isPending} onClick={() => invite.mutate(undefined)}>Invite {people.length || ""}</Button>
            </div>
          </div>
        ) : (
          <button type="button" className="emeet-add-people" onClick={() => setInviting(true)}><UserPlus />Add people</button>
        )
      ) : null}
      <p className="emeet-people-label">In the meeting · {participants.length}</p>
      <ul className="emeet-people">
        {sorted.map((p) => <PersonRow key={p.identity} p={p} host={host} me={me} onMute={() => mute.mutate(p.identity)}
          onRemove={() => { if (window.confirm(`Remove ${p.name || "this person"} from the meeting?`)) remove.mutate(p.identity); }} />)}
      </ul>
      {away.length ? (
        <>
          <p className="emeet-people-label">Invited, not here · {away.length}</p>
          <ul className="emeet-people is-away">
            {away.map((a) => (
              <li key={a.userId}>
                <span className="emeet-face" data-tone={faceTone(a.userId)} aria-hidden>{initialsOf(a.name)}</span>
                <span className="min-w-0 flex-1"><strong className="block truncate">{a.name}</strong><small className="block truncate">{a.detail || "Staff"}</small></span>
                <span className="emeet-pill" data-tone={a.response.toLowerCase()}>{a.response === "ACCEPTED" ? "Coming" : "Not answered"}</span>
              </li>
            ))}
          </ul>
        </>
      ) : null}
    </div>
  );
}

function PersonRow({ p, host, me, onMute, onRemove }: { p: Participant; host: boolean; me: string; onMute: () => void; onRemove: () => void }) {
  const speaking = useIsSpeaking(p);
  const micMuted = useIsMuted({ participant: p, source: Track.Source.Microphone } as TrackReferenceOrPlaceholder);
  const hand = useParticipantAttribute("hand", { participant: p });
  const name = p.name || p.identity;
  let detail = "";
  try { detail = JSON.parse(p.metadata || "{}").detail ?? ""; } catch { /* none */ }
  return (
    <li>
      <span className="emeet-face" data-tone={faceTone(p.identity)} data-live data-speaking={speaking || undefined} aria-hidden>{initialsOf(name)}</span>
      <span className="min-w-0 flex-1">
        <strong className="flex items-center gap-1.5 truncate">{p.identity === me ? `${name} (you)` : name}{isHost(p) ? <Crown className="emeet-crown" aria-label="Host" /> : null}</strong>
        <small className="block truncate">{detail || "Staff"}</small>
      </span>
      {hand ? <Hand className="emeet-row-hand" aria-label="Hand raised" /> : null}
      {micMuted ? <MicOff className="emeet-row-muted" aria-label="Muted" /> : <Mic className="emeet-row-mic" data-speaking={speaking || undefined} aria-label="Microphone on" />}
      {host && p.identity !== me ? (
        <Menu
          trigger={<button type="button" className="emeet-row-more" aria-label={`Options for ${name}`}><MoreVertical /></button>}
          items={[
            { label: "Mute", icon: <MicOff />, onSelect: onMute, disabled: micMuted },
            { label: "Remove from meeting", icon: <UserMinus />, danger: true, onSelect: onRemove },
          ]}
        />
      ) : null}
    </li>
  );
}
