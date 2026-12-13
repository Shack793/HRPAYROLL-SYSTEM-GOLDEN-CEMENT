"use client";

import { Button } from "@pms/ui";
import { LocateFixed, RotateCcw } from "lucide-react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import * as React from "react";
import { api, useApi } from "@/lib/api";
import { type Accepted, ago, DRIVER, type DriverHome, type LatLng, metres } from "@/lib/fleet";
import type { Appointment } from "@/lib/operations";

type Point = { lat: number; lng: number; accuracy: number | null; speed: number | null; heading: number | null; at: string };

export type Sharing = {
  /** The trip the phone shares for: the one out now, or one leaving within the hour. */
  trip: Appointment | null;
  on: boolean; error: string | null; lastSent: string | null; accuracy: number | null; here: LatLng | null; trail: LatLng[];
  offRoute: boolean; offRouteM: number | null;
  /** From the last positions sent: kilometres left and the arrival, at the destination or back at the plant. */
  eta: Pick<Accepted, "leftKm" | "etaMin" | "etaAt" | "homeward"> | null;
  /** Share before the truck leaves (a trip leaving within the hour). Once shared, it can't be switched off. */
  start: () => void;
  /** Ask the phone for its location again, after the driver allowed it in the browser's settings. */
  retry: () => void;
};

const SharingContext = React.createContext<Sharing | null>(null);

/** The phone's location sharing, as the trip pages see it (null outside the driver's pages). */
export function useDriverSharing() {
  return React.useContext(SharingContext);
}

const out = (t: Appointment) => t.status === "DEPARTED" || t.status === "BETWEEN_TRIPS";

/**
 * The driver's pages share the truck's location while a trip is out: on by itself (the browser asks once for permission)
 * and not something the driver can switch off. A point every 5 seconds or 25 metres, sent every 10 seconds; points that
 * can't be sent wait for the next try. The screen is kept on while sharing, where the phone allows. Sharing for a trip
 * leaving within the hour can be started early, and then stays on too.
 */
export function DriverSharing({ children }: { children: React.ReactNode }) {
  const home = useApi<DriverHome>(`${DRIVER}/me`, undefined, { refetchInterval: 30_000 });
  const trips = home.data?.trips ?? [];
  const trip = trips.find(out)
    ?? trips.find((t) => t.status === "SCHEDULED" && new Date(t.departAt).getTime() - Date.now() < 3_600_000) ?? null;
  const tripId = trip?.id ?? null;
  const key = tripId ? `pms-share-${tripId}` : null;
  const [early, setEarly] = React.useState(false);
  const [attempt, setAttempt] = React.useState(0);
  const [error, setError] = React.useState<string | null>(null);
  const [lastSent, setLastSent] = React.useState<string | null>(null);
  const [accuracy, setAccuracy] = React.useState<number | null>(null);
  const [here, setHere] = React.useState<LatLng | null>(null);
  const [trail, setTrail] = React.useState<LatLng[]>([]);
  const [answer, setAnswer] = React.useState<Accepted | null>(null);
  const buffer = React.useRef<Point[]>([]);
  const lastKept = React.useRef<Point | null>(null);

  React.useEffect(() => {
    let saved: string | null = null;
    try { saved = key ? localStorage.getItem(key) : null; } catch { /* storage may be off */ }
    setEarly(saved === "1");
    setTrail([]);
    setAnswer(null);
    buffer.current = [];
    lastKept.current = null;
  }, [key]);

  // Always on for a trip out; before it leaves, once the driver started it early.
  const on = !!trip && (out(trip) || early);

  React.useEffect(() => {
    if (!on || !tripId) return;
    if (!("geolocation" in navigator)) { setError("This phone can't share its location."); return; }
    setError(null);
    const watch = navigator.geolocation.watchPosition((p) => {
      const point: Point = {
        lat: p.coords.latitude, lng: p.coords.longitude, accuracy: p.coords.accuracy ?? null,
        speed: p.coords.speed != null && p.coords.speed >= 0 ? p.coords.speed * 3.6 : null,
        heading: p.coords.heading != null && !Number.isNaN(p.coords.heading) ? p.coords.heading : null,
        at: new Date(p.timestamp).toISOString(),
      };
      setHere([point.lat, point.lng]);
      setAccuracy(point.accuracy);
      setError(null);
      const prev = lastKept.current;
      if (!prev || new Date(point.at).getTime() - new Date(prev.at).getTime() >= 5_000 || metres([prev.lat, prev.lng], [point.lat, point.lng]) >= 25) {
        lastKept.current = point;
        buffer.current.push(point);
        setTrail((t) => [...t, [point.lat, point.lng] as LatLng].slice(-800));
      }
    }, (e) => setError(e.code === 1 ? "Location is blocked for this site. Allow it in the browser's settings, then tap Try again."
      : "The phone can't find its location just now."), { enableHighAccuracy: true, maximumAge: 3000, timeout: 30_000 });
    let sending = false;
    const send = async () => {
      if (sending || !buffer.current.length) return;
      sending = true;
      const batch = buffer.current.slice(0, 200);
      try {
        const res = await api<Accepted>(`${DRIVER}/trips/${tripId}/positions`, { body: { points: batch, device: navigator.userAgent.slice(0, 120) } });
        buffer.current.splice(0, batch.length);
        setLastSent(new Date().toISOString());
        setAnswer(res);
      } catch (e) {
        const problem = (e as { problem?: { code?: string; detail?: string } }).problem;
        if (problem?.code === "NOT_TRACKING") { buffer.current = []; setError(problem.detail ?? "The trip isn't out."); }
        else if (buffer.current.length > 3000) buffer.current.splice(0, buffer.current.length - 3000);
      } finally {
        sending = false;
      }
    };
    const timer = window.setInterval(send, 10_000);
    type Lock = { release: () => Promise<void> };
    let lock: Lock | null = null;
    const wake = () => {
      (navigator as unknown as { wakeLock?: { request: (t: "screen") => Promise<Lock> } }).wakeLock?.request("screen")
        .then((l) => { lock = l; }).catch(() => undefined);
    };
    const visible = () => { if (document.visibilityState === "visible") { wake(); void send(); } };
    wake();
    document.addEventListener("visibilitychange", visible);
    return () => {
      navigator.geolocation.clearWatch(watch);
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", visible);
      void send();
      void (lock as Lock | null)?.release();
    };
  }, [on, tripId, attempt]);

  // Location allowed again in the browser's settings: sharing starts again by itself, where the browser says so.
  React.useEffect(() => {
    if (!on || !navigator.permissions?.query) return;
    let status: PermissionStatus | null = null;
    let gone = false;
    const changed = () => { if (status?.state === "granted") setAttempt((n) => n + 1); };
    navigator.permissions.query({ name: "geolocation" as PermissionName }).then((s) => {
      if (gone) return;
      status = s;
      s.addEventListener("change", changed);
    }).catch(() => undefined);
    return () => { gone = true; status?.removeEventListener("change", changed); };
  }, [on]);

  const retry = React.useCallback(() => setAttempt((n) => n + 1), []);

  const start = React.useCallback(() => {
    try { if (key) localStorage.setItem(key, "1"); } catch { /* storage may be off */ }
    setEarly(true);
  }, [key]);

  const value: Sharing = {
    trip, on, error, lastSent, accuracy, here, trail, start, retry,
    offRoute: answer?.offRoute ?? false, offRouteM: answer?.offRouteM ?? null,
    eta: answer && answer.etaAt ? { leftKm: answer.leftKm, etaMin: answer.etaMin, etaAt: answer.etaAt, homeward: answer.homeward } : null,
  };
  return (
    <SharingContext.Provider value={value}>
      {children}
      <SharingBar sharing={value} />
    </SharingContext.Provider>
  );
}

/** A slim bar on the driver's other pages while the location is shared, so the driver knows it is on. */
function SharingBar({ sharing: s }: { sharing: Sharing }) {
  const path = usePathname();
  if (!s.trip || (!s.on && !s.error) || path.endsWith(`/driver/trips/${s.trip.id}`)) return null;
  return (
    <div className="fixed inset-x-0 bottom-0 z-40 border-t border-border bg-surface/95 px-4 py-2.5 backdrop-blur supports-[padding:max(0px)]:pb-[max(0.625rem,env(safe-area-inset-bottom))]">
      <div className="mx-auto flex max-w-xl items-center gap-3 text-[12.5px]">
        <Link href={`/driver/trips/${s.trip.id}`} className="flex min-w-0 items-center gap-2 text-fg">
          <LocateFixed className={s.error ? "size-4 shrink-0 text-warn" : "size-4 shrink-0 text-good"} />
          <span className="truncate">{s.error ?? `Sharing the location for ${s.trip.apptNo} · sent ${ago(s.lastSent)}`}</span>
        </Link>
        {s.on && s.error ? <Button size="sm" variant="ghost" className="ml-auto shrink-0" onClick={s.retry}><RotateCcw />Try again</Button> : null}
      </div>
    </div>
  );
}
