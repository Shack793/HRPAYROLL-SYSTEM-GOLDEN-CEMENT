import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import type * as React from "react";
import { AuthScene } from "@/components/auth-scene";
import { LogoLockup } from "@/components/brand";

/** The frame of the public registration pages: the plant scene beside a card, as on the sign-in page. */
export function PublicShell({ product, children }: { product: string; children: React.ReactNode }) {
  return (
    <main className="auth-layout auth-layout-wide">
      <AuthScene />
      <div className="auth-band" aria-hidden="true">
        <span className="auth-band-tag">GOLDEN CEMENT · DISTRIBUTOR REGISTRATION</span>
        <p className="auth-band-title">Order cement online. <span>Track every truck.</span></p>
        <p className="auth-band-note">Register once; the sales team approves your account.</p>
      </div>
      <section className="auth-panel">
        <div className="auth-panel-head">
          <LogoLockup product={product} />
          <Link href="/api/auth/login" className="auth-back">
            <ArrowLeft className="size-4" aria-hidden /><span className="hidden sm:inline">Back to sign in</span><span className="sm:hidden">Sign in</span>
          </Link>
        </div>
        <div className="auth-content auth-content-wide">{children}</div>
        <footer className="flex justify-between gap-3"><span>Golden Cement Ghana Ltd.</span><span>Accounts are approved by the sales team</span></footer>
      </section>
    </main>
  );
}

const STEPS = ["Your details", "Confirm your email", "Sales approves"];

/** Where the person is in registering: details, then the e-mailed link, then the sales manager. */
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
