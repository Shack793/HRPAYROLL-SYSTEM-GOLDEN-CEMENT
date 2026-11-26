"use client";

import { Toaster, TooltipProvider } from "@pms/ui";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NuqsAdapter } from "nuqs/adapters/next/app";
import * as React from "react";

export function Providers({ children }: { children: React.ReactNode }) {
  const [client] = React.useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: { staleTime: 15_000, refetchOnWindowFocus: true, retry: (n, e) => n < 2 && (e as { status?: number }).status !== 403 && (e as { status?: number }).status !== 404 },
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
  return <Toaster position="bottom-right" closeButton theme={resolvedTheme}
    toastOptions={{ classNames: { toast: "!rounded-xl !border-border !bg-surface !text-fg !shadow-pop", description: "!text-muted" } }} />;
}

type Theme = "light" | "dark" | "system";

function savedTheme(): Theme {
  try {
    const value = localStorage.getItem("pms-theme");
    return value === "light" || value === "dark" ? value : "system";
  } catch { return "system"; }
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
    try {
      if (next === "system") localStorage.removeItem("pms-theme");
      else localStorage.setItem("pms-theme", next);
      window.dispatchEvent(new Event("pms-theme-change"));
    } catch { /* Theme selection still works when browser storage is unavailable. */ }
  }, []);
  return { theme, resolvedTheme, setTheme: apply };
}

export const themeScript = `(function(){try{var t=localStorage.getItem('pms-theme');var d=t==='dark'||(t!=='light'&&t!=='dark'&&matchMedia('(prefers-color-scheme: dark)').matches);document.documentElement.classList.toggle('dark',d)}catch(e){if(matchMedia('(prefers-color-scheme: dark)').matches)document.documentElement.classList.add('dark')}})()`;
