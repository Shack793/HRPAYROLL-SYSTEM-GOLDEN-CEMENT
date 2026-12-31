"use client";

import "./emeet.css";
import * as React from "react";
import Link from "next/link";
import { ArrowLeft, DoorOpen, PhoneOff, RotateCcw, UserX } from "lucide-react";
import { LiveKitRoom } from "@livekit/components-react";
import { DisconnectReason } from "livekit-client";
import { useQueryClient } from "@tanstack/react-query";
import { Button, toast } from "@pms/ui";
import { api, ApiError, useApi } from "@/lib/api";
import { useLiveEvents } from "@/lib/live";
import { useMe } from "@/lib/me";
import { MEET, type JoinPass, type MeetingDetail } from "@/lib/meet";
import { MeetCall } from "./meet-call";
import { type Choices, MeetLobby } from "./meet-lobby";

type Phase = "lobby" | "call" | "left" | "ended" | "removed";

/** A meeting's own page: the lobby, then the call, then what happened when it finished. */
export function MeetRoom({ code }: { code: string }) {
  const me = useMe();
  const qc = useQueryClient();
  const detail = useApi<MeetingDetail>(`${MEET}/meetings/${code}`, undefined, { refetchInterval: 15_000 });
  const [phase, setPhase] = React.useState<Phase>("lobby");
  const [pass, setPass] = React.useState<JoinPass | null>(null);
  const [choices, setChoices] = React.useState<Choices | null>(null);
  const [joining, setJoining] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const ending = React.useRef(false);

  useLiveEvents((event, data) => {
    if ((event === "meet" && data.code === code) || event === "reconnected") void detail.refetch();
  });

  React.useEffect(() => {
    if (detail.error) setError(problem(detail.error));
  }, [detail.error]);

  React.useEffect(() => {
    const title = detail.data?.meeting.title;
    document.title = `${phase === "call" ? "● " : ""}${title ?? "eMeet"} · eMeet`;
  }, [detail.data?.meeting.title, phase]);

  // Set once the call is actually connected: a failure before then goes back to the lobby with the reason.
  const connected = React.useRef(false);
  const couldNotConnect = React.useCallback(() => {
    setPass(null);
    setPhase("lobby");
    setError("Couldn't reach the video server. Check your connection and try again; if it keeps happening, tell IT.");
    void qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith(MEET) });
  }, [qc]);

  const join = async (c: Choices) => {
    setJoining(true);
    setError(null);
    connected.current = false;
    try {
      const p = await api<JoinPass>(`${MEET}/meetings/${code}/join`, { method: "POST" });
      setChoices(c);
      setPass(p);
      setPhase("call");
      void qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith(MEET) });
    } catch (e) {
      setError(problem(e));
    } finally {
      setJoining(false);
    }
  };

  const leave = React.useCallback(() => {
    void api(`${MEET}/meetings/${code}/leave`, { method: "POST" }).catch(() => undefined);
    setPhase("left");
    setPass(null);
  }, [code]);

  const endForAll = async () => {
    ending.current = true;
    try {
      await api(`${MEET}/meetings/${code}/end`, { method: "POST" });
      setPhase("ended");
      setPass(null);
      toast.success("Meeting ended for everyone");
    } catch (e) {
      ending.current = false;
      toast.error(problem(e));
    }
    void qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith(MEET) });
  };

  const onDisconnected = (reason?: DisconnectReason) => {
    if (ending.current) return;
    if (!connected.current) { couldNotConnect(); return; }
    if (reason === DisconnectReason.ROOM_DELETED) setPhase("ended");
    else if (reason === DisconnectReason.PARTICIPANT_REMOVED) setPhase("removed");
    else if (reason === DisconnectReason.DUPLICATE_IDENTITY) { setPhase("left"); toast("You joined this meeting in another tab or device"); }
    else setPhase((p) => (p === "call" ? "left" : p));
    setPass(null);
    void qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith(MEET) });
  };

  if (phase === "call" && pass && choices) {
    return (
      <LiveKitRoom
        className="emeet-room"
        serverUrl={pass.url}
        token={pass.token}
        connect
        audio={choices.audio ? { deviceId: choices.audioDeviceId, echoCancellation: true, noiseSuppression: true, autoGainControl: true } : false}
        video={choices.video ? { deviceId: choices.videoDeviceId, resolution: { width: 1280, height: 720, frameRate: 30 } } : false}
        options={{ adaptiveStream: true, dynacast: true, disconnectOnPageLeave: true }}
        onConnected={() => { connected.current = true; }}
        onDisconnected={onDisconnected}
        onError={(e) => { if (!connected.current) couldNotConnect(); else toast.error(e.message || "The call had a problem"); }}
        onMediaDeviceFailure={() => toast.warning("Your camera or microphone couldn't start. Check the browser's permission.")}
      >
        <MeetCall pass={pass} detail={detail.data} onLeave={leave} onEndForAll={() => void endForAll()} />
      </LiveKitRoom>
    );
  }

  if (phase === "left" || phase === "ended" || phase === "removed") {
    const host = detail.data?.canManage;
    const Icon = phase === "removed" ? UserX : phase === "ended" ? PhoneOff : DoorOpen;
    return (
      <main className="emeet-after">
        <div className="emeet-after-card">
          <span className="emeet-after-icon" data-tone={phase}><Icon /></span>
          <h1>{phase === "removed" ? "The host removed you from the meeting" : phase === "ended" ? "The meeting has ended" : "You left the meeting"}</h1>
          <p>{detail.data?.meeting.title}</p>
          <div className="flex flex-wrap justify-center gap-2">
            {phase === "left" || (phase === "ended" && host) ? (
              <Button variant="primary" onClick={() => { setPhase("lobby"); void detail.refetch(); }}><RotateCcw />{phase === "ended" ? "Reopen" : "Rejoin"}</Button>
            ) : null}
            <Button asChild variant="secondary"><Link href="/emeet"><ArrowLeft />Back to eMeet</Link></Button>
          </div>
        </div>
      </main>
    );
  }

  return <MeetLobby detail={detail.data} name={me.name ?? me.username ?? "You"} joining={joining} error={error} onJoin={(c) => void join(c)} />;
}

function problem(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.status === 404) return "There's no meeting with this code. Check the link.";
    if (e.status === 403) return e.problem.detail || "The host has locked this meeting to the people they invited.";
    return e.problem.detail || e.problem.title || "Something went wrong. Try again.";
  }
  return "Something went wrong. Try again.";
}
