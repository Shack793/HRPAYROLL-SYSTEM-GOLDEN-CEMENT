"use client";

import { Button, Dialog } from "@pms/ui";
import { Clock } from "lucide-react";
import * as React from "react";
import { financePath } from "@/lib/paths";

/**
 * Signs people out after 30 minutes without touching the app (the same limit as Keycloak's idle
 * session), with a two-minute warning. Activity in any tab of the app counts for all of them.
 * Live refreshes don't count: only a person moving, typing, scrolling or tapping does.
 */
const IDLE_MS = 30 * 60 * 1000;
const WARN_MS = 2 * 60 * 1000;
const KEY = "pms-last-activity";

/** The last activity in any tab (shared through localStorage); this tab's own if storage isn't available. */
function lastActivity(local: number) {
  try {
    const shared = Number(localStorage.getItem(KEY));
    return Number.isFinite(shared) && shared > 0 ? shared : local;
  } catch {
    return local;
  }
}

export function IdleGuard({ idleMs = IDLE_MS, warnMs = WARN_MS }: { idleMs?: number; warnMs?: number }) {
  const local = React.useRef(Date.now());
  const [left, setLeft] = React.useState<number | null>(null);

  const touch = React.useCallback(() => {
    const now = Date.now();
    if (now - local.current < 5_000) return;
    local.current = now;
    try { localStorage.setItem(KEY, String(now)); } catch { /* private mode: this tab still counts */ }
  }, []);

  React.useEffect(() => {
    const events = ["pointerdown", "pointermove", "keydown", "wheel", "touchstart", "scroll"] as const;
    events.forEach((e) => window.addEventListener(e, touch, { passive: true }));
    try { localStorage.setItem(KEY, String(Date.now())); } catch { /* ignore */ }
    const tick = window.setInterval(() => {
      const idle = Date.now() - lastActivity(local.current);
      if (idle >= idleMs) {
        window.clearInterval(tick);
        window.location.href = `${financePath("/api/auth/logout")}?reason=idle`;
      } else if (idle >= idleMs - warnMs) {
        setLeft(idleMs - idle);
      } else {
        setLeft(null);
      }
    }, 1_000);
    return () => {
      events.forEach((e) => window.removeEventListener(e, touch));
      window.clearInterval(tick);
    };
  }, [idleMs, warnMs, touch]);

  const stay = () => {
    local.current = 0;
    touch();
    setLeft(null);
  };
  const seconds = Math.ceil((left ?? 0) / 1000);
  const clock = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;

  return (
    <Dialog open={left !== null} onOpenChange={(o) => { if (!o) stay(); }} title="Are you still there?"
      description="For security, your session ends after 30 minutes without activity."
      footer={<>
        <Button variant="ghost" onClick={() => { window.location.href = financePath("/api/auth/logout"); }}>Sign out now</Button>
        <Button variant="primary" onClick={stay}>Stay signed in</Button>
      </>}>
      <div className="flex items-center gap-3 text-[14px] text-fg" role="timer" aria-live="polite">
        <span className="grid size-10 place-items-center rounded-full bg-warn-soft text-warn"><Clock className="size-5" /></span>
        <span>You&apos;ll be signed out in <b className="tabular font-semibold">{clock}</b>.</span>
      </div>
    </Dialog>
  );
}
