import { LockKeyhole } from "lucide-react";
import type { Metadata } from "next";
import { cookies } from "next/headers";
import Link from "next/link";
import { BrandLockup } from "@/components/brand";

export const metadata: Metadata = { title: "Signed out" };

const MESSAGES: Record<string, { title: string; body: string }> = {
  "auth-unavailable": { title: "Sign-in is temporarily unavailable", body: "The secure sign-in service is not responding. Please try again shortly." },
  "api-unavailable": { title: "Finance data is unavailable", body: "The Finance web app could not reach its API. Ensure PostgreSQL and the Finance API are running, then retry." },
  "no-access": { title: "No access to Finance", body: "You are signed in, but your account has no finance role. Ask the finance manager or IT to add one in Keycloak." },
  signin: { title: "Sign-in did not complete", body: "The sign-in was interrupted or took too long. Please try again." },
  expired: { title: "Your session ended", body: "For security, sessions end after a period without activity." },
};

export default async function SignedOut({ searchParams }: { searchParams: Promise<{ error?: string; returnTo?: string }> }) {
  // The inactivity sign-out leaves its reason in a short cookie (Keycloak returns here without a query).
  const params = await searchParams;
  const error = params.error ?? (await cookies()).get("pms_signed_out")?.value;
  const returnTo = params.returnTo?.startsWith("/") && !params.returnTo.startsWith("//") ? params.returnTo : "/";
  const m = error ? MESSAGES[error] ?? MESSAGES.signin : null;
  const apiUnavailable = error === "api-unavailable";
  return (
    <main className="auth-layout">
      <iframe className="auth-simulation" src="/finance/operations/index.html" title="Interactive cement operations illustration" sandbox="allow-scripts" />
      <section className="auth-panel">
        <BrandLockup product="Finance & Billing" markClassName="w-[132px]" />
        <div className="auth-content">
          <span className="mb-6 inline-flex items-center gap-2 rounded-full bg-accent-soft px-3 py-1.5 text-[11px] font-semibold uppercase tracking-[.12em] text-accent-ink"><LockKeyhole className="size-3" />Your secure workspace</span>
          <h1 className="text-[clamp(32px,4vw,46px)] font-semibold leading-[1.1] tracking-[-.05em]">{m?.title ?? "Great work starts here."}</h1>
          <p className="mt-5 text-[15px] leading-7 text-muted">{m?.body ?? "A clearer view of your operations. A closer connection to your numbers. Sign in to bring it all together."}</p>
          {m ? <p role="alert" className="mt-5 rounded-xl border border-warn/20 bg-warn-soft p-4 text-sm text-warn">{error === "no-access" ? "Contact your administrator to request access." : apiUnavailable ? "Your sign-in is still active. Finance data will load once the service is available." : "You can securely sign in again below."}</p> : null}
          <Link href={apiUnavailable ? returnTo : error === "auth-unavailable" ? `/api/auth/login?returnTo=${encodeURIComponent(returnTo)}` : "/api/auth/login"} className="auth-cta">{apiUnavailable ? "Retry Finance workspace" : error === "auth-unavailable" ? "Try signing in again" : "Sign in to your workspace"} <span aria-hidden>↗</span></Link>
          <div className="mt-6 flex items-center justify-center gap-2 text-xs text-faint"><LockKeyhole className="size-3.5" />Protected with your organisation’s single sign-on</div>
        </div>
        <footer className="flex justify-between gap-3"><span>Finance &amp; Billing · Golden Cement</span><span>Built for the way you work.</span></footer>
      </section>
    </main>
  );
}
