"use client";

import type { Problem } from "@pms/api-client";
import { toast } from "@pms/ui";
import { type QueryKey, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import * as React from "react";
import { confirmSecondFactor, WALLET_CONFIRM } from "@/lib/second-factor";
import { forgetSignedInWork } from "@/lib/signed-in-work";

export class ApiError extends Error {
  constructor(public status: number, public problem: Problem) {
    super(problem.detail ?? problem.title ?? `Request failed (${status})`);
  }
}

type Query = Record<string, string | number | boolean | null | undefined | string[]>;

/**
 * Set once this page starts signing out. Sign-out ends the session at once, but the page stays up until the welcome
 * page arrives (seconds on a slow line), and a request still queued then finds itself signed out: it must not send
 * the page to sign-in instead, which would cut the sign-out short.
 */
let signingOut = false;

type ClickLike = { button?: number; metaKey?: boolean; ctrlKey?: boolean; shiftKey?: boolean; altKey?: boolean };

/**
 * Marks the page as leaving through sign-out; for links that go to the sign-out address themselves. The page shows
 * "Signing out…" at once, so the click answers before the welcome page arrives.
 */
export function markSigningOut(click?: ClickLike) {
  signingOut = true;
  forgetSignedInWork();
  const elsewhere = !!click && (click.button !== 0 || click.metaKey || click.ctrlKey || click.shiftKey || click.altKey);
  if (!elsewhere) showSigningOut();
}

function showSigningOut() {
  if (typeof document === "undefined" || document.getElementById("signing-out")) return;
  const screen = document.createElement("div");
  screen.id = "signing-out";
  screen.className = "signing-out";
  screen.setAttribute("role", "status");
  screen.setAttribute("aria-live", "assertive");
  screen.innerHTML = '<div class="signing-out-card"><span class="signing-out-spin" aria-hidden="true"></span><span>Signing out…</span></div>';
  document.body.appendChild(screen);
}

// A page left through sign-out and later brought back by Back is loaded afresh: it asks for sign-in, it doesn't show
// what the last person had open.
if (typeof window !== "undefined") {
  window.addEventListener("pageshow", (e) => {
    if (e.persisted && signingOut) window.location.reload();
  });
}

/** True once this page is leaving through sign-out: screens stop saving unsent work then. */
export function isSigningOut() {
  return signingOut;
}

/** Signs out here and in Keycloak, then shows the welcome page. Unsent drafts go with the session. */
export function signOut() {
  markSigningOut();
  window.location.href = "/api/auth/logout";
}

export function url(path: string, query?: Query): string {
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(query ?? {})) {
    if (v === undefined || v === null || v === "") continue;
    if (Array.isArray(v)) v.forEach((x) => qs.append(k, x));
    else qs.set(k, String(v));
  }
  const s = qs.toString();
  return `/api/bff${path}${s ? `?${s}` : ""}`;
}

/**
 * Calls the API through the BFF. Throws ApiError with the server's problem document. Every call carries
 * x-pms-csrf, which the BFF requires on writes (another site's page can't add it). A signed-out session
 * goes to sign-in; MFA_REQUIRED goes to Keycloak for the second factor; both come back to this page.
 */
export async function api<T>(path: string, opts: { method?: string; body?: unknown; query?: Query; headers?: Record<string, string> } = {}): Promise<T> {
  const isForm = typeof FormData !== "undefined" && opts.body instanceof FormData;
  const send = () => fetch(url(path, opts.query), {
    method: opts.method ?? (opts.body !== undefined ? "POST" : "GET"),
    headers: {
      accept: "application/json",
      "x-pms-csrf": "1",
      ...(opts.body !== undefined && !isForm ? { "content-type": "application/json" } : {}),
      ...opts.headers,
    },
    body: opts.body === undefined ? undefined : isForm ? (opts.body as FormData) : JSON.stringify(opts.body),
  });
  let res = await send();
  if (res.status === 401 && !signingOut) {
    // Confirming it's you in another window replaces this session with a new one: a request that left with the old
    // cookie just then is turned away before it reaches the API. Once more, with the new cookie, before signing in.
    await new Promise((r) => setTimeout(r, 400));
    res = await send();
  }
  if (res.status === 401) {
    if (!signingOut) {
      const back = window.location.pathname + window.location.search;
      window.location.href = `/api/auth/login?returnTo=${encodeURIComponent(back)}`;
    }
    throw new ApiError(401, { title: "Signed out" });
  }
  if (!res.ok) {
    let problem: Problem = { title: res.statusText };
    try {
      problem = await res.json();
    } catch {
      // not JSON
    }
    if (res.status === 403 && problem.code === "MFA_REQUIRED" && !signingOut) {
      const back = window.location.pathname + window.location.search;
      window.location.href = `/api/auth/login?mfa=1&returnTo=${encodeURIComponent(back)}`;
    }
    throw new ApiError(res.status, problem);
  }
  if (res.status === 204 || res.headers.get("content-length") === "0") return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** A GET as a cached, refreshable query. Pass null as path to wait. */
export function useApi<T>(path: string | null, query?: Query, opts: { refetchInterval?: number; enabled?: boolean; keepPrevious?: boolean } = {}) {
  return useQuery<T, ApiError>({
    queryKey: [path, query ?? {}] as QueryKey,
    queryFn: () => api<T>(path!, { query }),
    enabled: !!path && (opts.enabled ?? true),
    refetchInterval: opts.refetchInterval,
    placeholderData: opts.keepPrevious ? (prev) => prev : undefined,
  });
}

/**
 * A write. Shows the server's own words when it refuses ("Only a draft can be issued"), a short
 * success message when it works, and refreshes every query whose path starts with one of {@code invalidate}.
 */
export function useAction<TIn, TOut = unknown>(fn: (input: TIn) => Promise<TOut>, opts: {
  success?: string | ((out: TOut, input: TIn) => string);
  invalidate?: string[];
  onSuccess?: (out: TOut, input: TIn) => void;
} = {}) {
  const qc = useQueryClient();
  const again = React.useRef<(input: TIn) => void>(() => undefined);
  const mutation = useMutation<TOut, ApiError, TIn>({
    mutationFn: fn,
    onSuccess: (out, input) => {
      if (opts.success) toast.success(typeof opts.success === "function" ? opts.success(out, input) : opts.success);
      const prefixes = opts.invalidate ?? ["/api/v1"];
      qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && prefixes.some((p) => (q.queryKey[0] as string).startsWith(p)) });
      opts.onSuccess?.(out, input);
    },
    onError: (e, input) => {
      if (e.status === 401) return;
      if (e.problem.code === WALLET_CONFIRM) {
        // Wallet money moves only after a fresh 2FA code: ask for it, then send the very same request again.
        void confirmSecondFactor(e.problem.detail).then((confirmed) => {
          if (confirmed) again.current(input);
        });
        return;
      }
      if (e.problem.code === "STEP_UP_REQUIRED") {
        toast.warning("Confirm it's you", {
          description: e.problem.detail ?? "This approval needs a fresh sign-in with your second factor.",
          action: { label: "Sign in again", onClick: stepUp },
          duration: 12_000,
        });
        return;
      }
      const fields = e.problem.fields ? Object.values(e.problem.fields).join(" ") : "";
      toast.error(e.problem.title ?? "Not done", { description: [e.problem.detail, fields].filter(Boolean).join(" ") });
    },
  });
  React.useEffect(() => {
    again.current = mutation.mutate;
  }, [mutation.mutate]);
  return mutation;
}

/** Re-authenticates with a second factor (Keycloak acr 2) and comes back to this page. */
export function stepUp() {
  const back = window.location.pathname + window.location.search;
  window.location.href = `/api/auth/login?prompt=login&returnTo=${encodeURIComponent(back)}`;
}

export type Paged<T> = { items: T[]; page: number; size: number; total: number };

export function download(path: string, query?: Query) {
  window.open(url(path, query), "_blank", "noopener");
}

export function newKey(): string {
  return crypto.randomUUID();
}
