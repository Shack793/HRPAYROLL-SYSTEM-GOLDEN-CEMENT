"use client";

import * as React from "react";
import Link from "next/link";
import { ArrowLeft, Camera, CameraOff, Copy, Crown, Lock, Mic, MicOff, Users, Video } from "lucide-react";
import { createLocalAudioTrack, createLocalVideoTrack, type LocalAudioTrack, type LocalVideoTrack, Room } from "livekit-client";
import { Button, Skeleton, toast } from "@pms/ui";
import { clockTime, dayLabel, endsAt, faceTone, initialsOf, meetingState, type MeetingDetail } from "@/lib/meet";

export type Choices = { video: boolean; audio: boolean; videoDeviceId?: string; audioDeviceId?: string };

/** Before joining: see yourself, check the microphone moves, pick devices, then join. */
export function MeetLobby({ detail, name, joining, error, onJoin }: {
  detail?: MeetingDetail; name: string; joining: boolean; error: string | null; onJoin: (choices: Choices) => void;
}) {
  const [choices, setChoices] = React.useState<Choices>(() => {
    if (typeof window === "undefined") return { video: true, audio: true };
    try { return { video: true, audio: true, ...JSON.parse(window.localStorage.getItem("emeet-choices") ?? "{}") }; }
    catch { return { video: true, audio: true }; }
  });
  const [cams, setCams] = React.useState<MediaDeviceInfo[]>([]);
  const [mics, setMics] = React.useState<MediaDeviceInfo[]>([]);
  const [problem, setProblem] = React.useState<string | null>(null);
  const [level, setLevel] = React.useState(0);
  const videoEl = React.useRef<HTMLVideoElement>(null);
  const videoTrack = React.useRef<LocalVideoTrack | null>(null);
  const audioTrack = React.useRef<LocalAudioTrack | null>(null);

  // Only what the person picks is remembered; a device the browser blocked is
  // switched off for this visit and tried again next time.
  const pick = React.useCallback((change: Partial<Choices>) => {
    setChoices((c) => {
      const next = { ...c, ...change };
      try { window.localStorage.setItem("emeet-choices", JSON.stringify(next)); } catch { /* private mode */ }
      return next;
    });
  }, []);

  // The camera preview follows the camera switch and the chosen camera.
  React.useEffect(() => {
    let stop = false;
    if (!choices.video) return;
    createLocalVideoTrack({ deviceId: choices.videoDeviceId, resolution: { width: 1280, height: 720 } })
      .then((t) => {
        if (stop) { t.stop(); return; }
        videoTrack.current = t;
        if (videoEl.current) t.attach(videoEl.current);
        setProblem(null);
        void Room.getLocalDevices("videoinput").then(setCams);
      })
      .catch((e: Error) => {
        setProblem(e.name === "NotAllowedError" ? "Your browser blocked the camera. Allow it in the address bar, then try again." : "No camera could be started.");
        setChoices((c) => ({ ...c, video: false }));
      });
    return () => { stop = true; videoTrack.current?.stop(); videoTrack.current = null; };
  }, [choices.video, choices.videoDeviceId]);

  // The microphone meter: proof it hears you before anyone else does.
  React.useEffect(() => {
    let stop = false;
    let raf = 0;
    let ctx: AudioContext | null = null;
    if (!choices.audio) { setLevel(0); return; }
    createLocalAudioTrack({ deviceId: choices.audioDeviceId, echoCancellation: true, noiseSuppression: true })
      .then((t) => {
        if (stop) { t.stop(); return; }
        audioTrack.current = t;
        void Room.getLocalDevices("audioinput").then(setMics);
        ctx = new AudioContext();
        const analyser = ctx.createAnalyser();
        analyser.fftSize = 256;
        ctx.createMediaStreamSource(new MediaStream([t.mediaStreamTrack])).connect(analyser);
        const data = new Uint8Array(analyser.frequencyBinCount);
        const tick = () => {
          analyser.getByteFrequencyData(data);
          const avg = data.reduce((a, b) => a + b, 0) / data.length;
          setLevel(Math.min(1, avg / 60));
          raf = requestAnimationFrame(tick);
        };
        tick();
      })
      .catch((e: Error) => {
        setProblem(e.name === "NotAllowedError" ? "Your browser blocked the microphone. Allow it in the address bar, then try again." : "No microphone could be started.");
        setChoices((c) => ({ ...c, audio: false }));
      });
    return () => { stop = true; cancelAnimationFrame(raf); void ctx?.close(); audioTrack.current?.stop(); audioTrack.current = null; };
  }, [choices.audio, choices.audioDeviceId]);

  const m = detail?.meeting;
  const state = m ? meetingState(m) : null;
  const here = detail ? detail.attendees.filter((a) => a.inRoom) : [];
  const copy = async () => {
    if (!detail) return;
    try { await navigator.clipboard.writeText(detail.link); toast.success("Link copied"); } catch { toast.error("Couldn't copy the link"); }
  };

  return (
    <main className="emeet-lobby">
      <header className="emeet-lobby-bar">
        <Button asChild variant="ghost" size="sm"><Link href="/emeet"><ArrowLeft />eMeet</Link></Button>
        <span className="emeet-brand"><Video />eMeet</span>
      </header>
      <div className="emeet-lobby-grid">
        <section className="emeet-preview" aria-label="Your camera">
          <div className="emeet-preview-frame" data-off={!choices.video || undefined}>
            <video ref={videoEl} autoPlay playsInline muted className="emeet-mirror" />
            {!choices.video ? (
              <div className="emeet-preview-off">
                <span className="emeet-face emeet-face-xl" data-tone={faceTone(name)}>{initialsOf(name)}</span>
                <p>Camera is off</p>
              </div>
            ) : null}
            <span className="emeet-preview-name">{name}</span>
            <div className="emeet-meter" aria-hidden data-on={choices.audio || undefined}>
              {Array.from({ length: 5 }, (_, i) => <i key={i} style={{ transform: `scaleY(${Math.max(0.18, Math.min(1, level * 1.6 - i * 0.18))})` }} />)}
            </div>
            <div className="emeet-preview-controls">
              <button type="button" className="emeet-round" data-off={!choices.audio || undefined} aria-pressed={choices.audio}
                aria-label={choices.audio ? "Turn microphone off" : "Turn microphone on"} onClick={() => pick({ audio: !choices.audio })}>
                {choices.audio ? <Mic /> : <MicOff />}
              </button>
              <button type="button" className="emeet-round" data-off={!choices.video || undefined} aria-pressed={choices.video}
                aria-label={choices.video ? "Turn camera off" : "Turn camera on"} onClick={() => pick({ video: !choices.video })}>
                {choices.video ? <Camera /> : <CameraOff />}
              </button>
            </div>
          </div>
          <div className="emeet-devices">
            <label><Mic aria-hidden />
              <select value={choices.audioDeviceId ?? ""} onChange={(e) => pick({ audioDeviceId: e.target.value || undefined, audio: true })} aria-label="Microphone">
                {mics.length ? null : <option value="">Default microphone</option>}
                {mics.map((d) => <option key={d.deviceId} value={d.deviceId}>{d.label || "Microphone"}</option>)}
              </select>
            </label>
            <label><Camera aria-hidden />
              <select value={choices.videoDeviceId ?? ""} onChange={(e) => pick({ videoDeviceId: e.target.value || undefined, video: true })} aria-label="Camera">
                {cams.length ? null : <option value="">Default camera</option>}
                {cams.map((d) => <option key={d.deviceId} value={d.deviceId}>{d.label || "Camera"}</option>)}
              </select>
            </label>
          </div>
          {problem ? <p className="emeet-problem" role="alert">{problem}</p> : null}
        </section>

        <section className="emeet-ready" aria-labelledby="emeet-ready-title">
          {m ? (
            <>
              {state ? <span className="emeet-state" data-tone={state.tone}>{state.tone === "live" ? <i /> : null}{state.label}</span> : null}
              <h1 id="emeet-ready-title">{m.title}</h1>
              <p className="emeet-ready-when">{dayLabel(m.startsAt)} · {clockTime(m.startsAt)} – {clockTime(endsAt(m))}</p>
              <p className="emeet-ready-host"><Crown />{m.hostName}{m.locked ? <span className="emeet-tag ml-2"><Lock />Invited only</span> : null}</p>
              <div className="emeet-ready-here">
                {here.length ? (
                  <>
                    <div className="emeet-faces">
                      {here.slice(0, 5).map((a) => <span key={a.userId} className="emeet-face" data-tone={faceTone(a.userId)} data-live title={a.name}>{initialsOf(a.name)}</span>)}
                    </div>
                    <span>{here.length === 1 ? `${here[0].name} is in the meeting` : `${here.length} people are in the meeting`}</span>
                  </>
                ) : <span><Users className="inline size-4" /> No one is in yet.</span>}
              </div>
              {error ? <p className="emeet-problem" role="alert">{error}</p> : null}
              <Button variant="primary" size="lg" className="emeet-join-glow emeet-join-big" loading={joining}
                disabled={m.status === "CANCELLED" || (m.status === "ENDED" && !detail?.canManage)} onClick={() => onJoin(choices)}>
                <Video />{m.status === "ENDED" ? "Reopen meeting" : here.length ? "Join now" : detail?.canManage ? "Start meeting" : "Join"}
              </Button>
              <button type="button" className="emeet-ready-copy" onClick={() => void copy()}><Copy />Copy link · <span className="font-mono">{m.code}</span></button>
            </>
          ) : error ? (
            <>
              <h1 id="emeet-ready-title">Can&apos;t open this meeting</h1>
              <p className="emeet-problem" role="alert">{error}</p>
              <Button asChild variant="secondary"><Link href="/emeet"><ArrowLeft />Back to eMeet</Link></Button>
            </>
          ) : (
            <div className="grid gap-3"><Skeleton className="h-5 w-24" /><Skeleton className="h-8 w-64" /><Skeleton className="h-4 w-48" /><Skeleton className="mt-4 h-11 w-40" /></div>
          )}
        </section>
      </div>
    </main>
  );
}
