// The frame of the public registration pages (light and still, with the sign-in page's gold panel) and the registration steps.
import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import type * as React from "react";
import { BrandLockup } from "@/components/brand";
import { SLOGAN } from "@/components/auth-landing";

export function PublicShell({ product, children }: { product: string; children: React.ReactNode }) {
  return (
    <main className="auth-layout theme-light">
      <aside className="auth-brand auth-still" aria-label="Golden Cement SmartProSys">
        <img className="auth-still-eagle" src="/brand/golden-cement-eagle.webp" alt="" width={64} height={64} />
        <p className="auth-still-title">Golden Cement SmartProSys</p>
        <span className="auth-still-bar" aria-hidden="true" />
        <p className="auth-still-slogan">{SLOGAN}</p>
      </aside>
      <section className="auth-panel">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <BrandLockup product={product} markClassName="w-[96px]" />
            <p className="auth-slogan">{SLOGAN}</p>
          </div>
          <Link href="/api/auth/login" className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-surface px-3 py-2 text-[13px] font-medium text-fg shadow-sm transition-colors hover:border-border-strong">
            <ArrowLeft className="size-4" />Back to sign in
          </Link>
        </div>
        <div className="auth-content" style={{ maxWidth: 620 }}>{children}</div>
        <footer><span>Golden Cement Ghana Ltd.</span></footer>
      </section>
    </main>
  );
}

const STEPS = ["Your details", "Confirm your email", "Sales approves"];

export function Steps({ at }: { at: 1 | 2 | 3 }) {
  return (
    <ol className="mb-6 grid grid-cols-3 gap-2" aria-label="Registration steps">
      {STEPS.map((label, i) => {
        const n = i + 1;
        const state = n < at ? "done" : n === at ? "now" : "next";
        return (
          <li key={label} aria-current={state === "now" ? "step" : undefined} className="grid gap-2">
            <span className={`h-1 rounded-full ${state === "next" ? "bg-surface-3" : "bg-accent"}`} />
            <span className={`flex items-center gap-1.5 text-[12px] font-medium ${state === "next" ? "text-faint" : "text-ink"}`}>
              <span className={`grid size-5 shrink-0 place-items-center rounded-full text-[11px] ${state === "next" ? "bg-surface-3 text-faint" : "bg-accent text-accent-fg"}`}>{n}</span>
              {label}
            </span>
          </li>
        );
      })}
    </ol>
  );
}
