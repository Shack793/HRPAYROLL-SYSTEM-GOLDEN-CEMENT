"use client";

import { Toaster, TooltipProvider } from "@pms/ui";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NuqsAdapter } from "nuqs/adapters/next/app";
import * as React from "react";
import { forgetWorkIfNewSignIn } from "@/lib/signed-in-work";

// At load, before any screen mounts: a new sign-in never finds the last one's unsent work.
if (typeof window !== "undefined") forgetWorkIfNewSignIn();

const statusOf = (e: unknown) => (e as { status?: number } | null)?.status;

/** Not allowed and not found are final. "Too many requests" waits a few seconds, spread out so the tabs in one office
 *  do not all come back in the same instant; anything else retries quickly. */
function retries(n: number, e: unknown) {
  const status = statusOf(e);
  if (status === 403 || status === 404) return false;
  return n < (status === 429 ? 3 : 2);
}
function retryDelay(n: number, e: unknown) {
  return statusOf(e) === 429 ? 4_000 + Math.random() * 6_000 : Math.min(1_000 * 2 ** n, 30_000);
}

export function Providers({ children }: { children: React.ReactNode }) {
  const [client] = React.useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: { staleTime: 15_000, refetchOnWindowFocus: true, retry: retries, retryDelay },
        },
      }),
  );
  return (
    <QueryClientProvider client={client}>
      <NuqsAdapter>
        <TooltipProvider>
          {children}
          <ThemeToaster />
        </TooltipProvider>
      </NuqsAdapter>
    </QueryClientProvider>
  );
}

function ThemeToaster() {
  const { resolvedTheme } = useTheme();
  return <Toaster position="bottom-right" closeButton theme={resolvedTheme} offset={{ bottom: 88 }} mobileOffset={{ bottom: 148 }}
    toastOptions={{ classNames: { toast: "!rounded-xl !border-border !bg-surface !text-fg !shadow-pop", description: "!text-muted" } }} />;
}

type Theme = "light" | "dark" | "system";

function cookieTheme(): Theme {
  const value = document.cookie.split("; ").find(cookie => cookie.startsWith("pms-theme="))?.slice("pms-theme=".length);
  return value === "light" || value === "dark" ? value : "system";
}

function savedTheme(): Theme {
  try {
    const value = localStorage.getItem("pms-theme");
    if (value === "light" || value === "dark") return value;
  } catch {
    return cookieTheme();
  }
  return cookieTheme();
}

function saveThemeCookie(theme: Theme) {
  const maxAge = theme === "system" ? 0 : 31_536_000;
  const secure = window.location.protocol === "https:" ? "; Secure" : "";
  document.cookie = `pms-theme=${theme === "system" ? "" : theme}; Path=/finance; Max-Age=${maxAge}; SameSite=Lax${secure}`;
}

/** Follow the device until a user chooses a mode; sync preferences between tabs. */
export function useTheme() {
  const [theme, setTheme] = React.useState<Theme>("system");
  const [resolvedTheme, setResolvedTheme] = React.useState<"light" | "dark">("light");
  React.useEffect(() => {
    const media = window.matchMedia("(prefers-color-scheme: dark)");
    const sync = () => {
      const next = savedTheme();
      const resolved = next === "system" ? (media.matches ? "dark" : "light") : next;
      setTheme(next);
      setResolvedTheme(resolved);
      document.documentElement.classList.toggle("dark", resolved === "dark");
      document.documentElement.classList.toggle("light", next === "light");
      saveThemeCookie(next);
    };
    const storage = (event: StorageEvent) => { if (event.key === "pms-theme" || event.key === null) sync(); };
    sync();
    media.addEventListener("change", sync);
    window.addEventListener("storage", storage);
    window.addEventListener("pms-theme-change", sync);
    return () => {
      media.removeEventListener("change", sync);
      window.removeEventListener("storage", storage);
      window.removeEventListener("pms-theme-change", sync);
    };
  }, []);
  const apply = React.useCallback((next: Theme) => {
    const resolved = next === "system" ? (window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light") : next;
    setTheme(next);
    setResolvedTheme(resolved);
    document.documentElement.classList.toggle("dark", resolved === "dark");
    document.documentElement.classList.toggle("light", next === "light");
    try {
      if (next === "system") localStorage.removeItem("pms-theme");
      else localStorage.setItem("pms-theme", next);
    } catch { /* Theme selection still works when browser storage is unavailable. */ }
    try { saveThemeCookie(next); } catch { /* Theme selection still works when cookies are unavailable. */ }
    window.dispatchEvent(new Event("pms-theme-change"));
  }, []);
  return { theme, resolvedTheme, setTheme: apply };
}
