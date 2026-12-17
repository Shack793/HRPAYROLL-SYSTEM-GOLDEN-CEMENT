"use client";

import { useQueryClient } from "@tanstack/react-query";
import * as React from "react";

export type Activity = { type: string; ref: string | null; party: string | null; amount: string | null; id: string; at: string };

type LiveState = {
  connected: boolean;
  activity: Activity[];
  metrics: Record<string, unknown> | null;
  lastEventAt: number | null;
};

const LiveContext = React.createContext<LiveState>({ connected: false, activity: [], metrics: null, lastEventAt: null });

/** A personal event from the stream (a chat message, someone typing), or "reconnected" after the stream was lost. */
export type LiveListener = (event: string, data: Record<string, unknown>) => void;
const listeners = new Set<LiveListener>();
const PERSONAL = ["chat.message", "chat.read", "chat.typing"];

/** Calls {@code listener} for every personal event while the component is mounted. */
export function useLiveEvents(listener: LiveListener) {
  const latest = React.useRef(listener);
  React.useEffect(() => { latest.current = listener; });
  React.useEffect(() => {
    const l: LiveListener = (e, d) => latest.current(e, d);
    listeners.add(l);
    return () => { listeners.delete(l); };
  }, []);
}

/**
 * One Server-Sent Events connection per tab, for everyone signed in. Finance staff get postings as {@code activity} and
 * command centre snapshots as {@code metrics}; everyone gets their own messages. The server ends a connection every
 * 15 minutes and this one opens again at once; after any break, listeners hear "reconnected" and fetch what they missed.
 */
export function LiveProvider({ children }: { children: React.ReactNode }) {
  const qc = useQueryClient();
  const [state, setState] = React.useState<LiveState>({ connected: false, activity: [], metrics: null, lastEventAt: null });

  React.useEffect(() => {
    let source: EventSource | null = null;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let closed = false;

    let opened = false;
    let failures = 0;
    const connect = () => {
      source = new EventSource("/api/bff/api/v1/live/stream");
      source.addEventListener("ready", () => {
        setState((s) => ({ ...s, connected: true }));
        if (opened) listeners.forEach((l) => l("reconnected", {}));
        opened = true;
      });
      for (const name of PERSONAL) {
        source.addEventListener(name, (e) => {
          let data: Record<string, unknown> = {};
          try { data = JSON.parse((e as MessageEvent).data); } catch { return; }
          listeners.forEach((l) => l(name, data));
        });
      }
      source.addEventListener("activity", (e) => {
        const a = JSON.parse((e as MessageEvent).data) as Activity;
        setState((s) => ({ ...s, activity: [a, ...s.activity].slice(0, 30), lastEventAt: Date.now() }));
        qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && !(q.queryKey[0] as string).includes("command-centre") });
      });
      source.addEventListener("metrics", (e) => {
        const m = JSON.parse((e as MessageEvent).data) as Record<string, unknown>;
        setState((s) => ({ ...s, metrics: m, lastEventAt: Date.now() }));
        qc.setQueryData(["/api/v1/command-centre", {}], m);
      });
      // Orders and trucks moving: the sales screens refresh themselves.
      for (const name of ["order", "slip"]) {
        source.addEventListener(name, () => {
          setState((s) => ({ ...s, lastEventAt: Date.now() }));
          qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith("/api/v1/sales") });
        });
      }
      // A truck in at the gate or a slip moving: the loading bay refreshes at once.
      source.addEventListener("bay", () => {
        qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith("/api/v1/operations") });
      });
      source.addEventListener("approval", () => {
        qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith("/api/v1/approvals") });
      });
      source.onerror = () => {
        setState((s) => ({ ...s, connected: false }));
        source?.close();
        // The server closes every connection after 15 minutes: open the next one straight away, then back off.
        if (!closed) retry = setTimeout(connect, failures++ === 0 ? 300 : 4000);
      };
      source.addEventListener("ready", () => { failures = 0; });
    };
    connect();
    return () => {
      closed = true;
      clearTimeout(retry);
      source?.close();
    };
  }, [qc]);

  return <LiveContext.Provider value={state}>{children}</LiveContext.Provider>;
}

export function useLive() {
  return React.useContext(LiveContext);
}
