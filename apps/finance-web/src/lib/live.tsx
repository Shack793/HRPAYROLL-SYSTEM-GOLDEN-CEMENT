"use client";

import { useQueryClient } from "@tanstack/react-query";
import * as React from "react";
import { financePath } from "./paths";

export type Activity = { type: string; ref: string | null; party: string | null; amount: string | null; id: string; at: string };

type LiveState = {
  connected: boolean;
  activity: Activity[];
  metrics: Record<string, unknown> | null;
  lastEventAt: number | null;
};

const LiveContext = React.createContext<LiveState>({ connected: false, activity: [], metrics: null, lastEventAt: null });

/**
 * One Server-Sent Events connection per tab. Postings arrive as {@code activity}; a fresh command
 * centre snapshot arrives as {@code metrics}. Lists refresh themselves when something is posted.
 */
export function LiveProvider({ children }: { children: React.ReactNode }) {
  const qc = useQueryClient();
  const [state, setState] = React.useState<LiveState>({ connected: false, activity: [], metrics: null, lastEventAt: null });

  React.useEffect(() => {
    let source: EventSource | null = null;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let closed = false;

    const connect = () => {
      source = new EventSource(financePath("/api/bff/api/v1/live/stream"));
      source.addEventListener("ready", () => setState((s) => ({ ...s, connected: true })));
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
      source.addEventListener("approval", () => {
        qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith("/api/v1/approvals") });
      });
      source.onerror = () => {
        setState((s) => ({ ...s, connected: false }));
        source?.close();
        if (!closed) retry = setTimeout(connect, 4000);
      };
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
