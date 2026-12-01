import Link from "next/link";
import { AuthScene } from "@/components/auth-scene";
import { LogoLockup } from "@/components/brand";

/** The public landing beside the plant scene: shown after signing out, and to link-preview bots. */
export function AuthLanding({ title, body, alert, cta, ctaHref }: {
  title?: string; body?: string; alert?: string | null; cta?: string; ctaHref?: string;
}) {
  return (
    <main className="auth-layout">
      <AuthScene />
      <div className="auth-band" aria-hidden="true">
        <span className="auth-band-tag">GOLDEN CEMENT · FINANCE, BILLING &amp; SALES</span>
        <p className="auth-band-title">A plant in motion. <span>Finance in flow.</span></p>
        <p className="auth-band-note">From the loading bay to a balanced ledger.</p>
      </div>
      <section className="auth-panel">
        <LogoLockup product="Finance, Billing & Sales" />
        <div className="auth-content">
          <h1 className="text-[clamp(32px,4vw,46px)] font-semibold leading-[1.1] tracking-[-.05em]">{title ?? "Sign in"}</h1>
          <p className="mt-5 text-[15px] leading-7 text-muted">{body ?? "Use your Golden Cement Ghana Ltd. account."}</p>
          {alert ? <p role="alert" className="mt-5 rounded-xl border border-warn/20 bg-warn-soft p-4 text-sm text-warn">{alert}</p> : null}
          <Link href={ctaHref ?? "/api/auth/login"} className="auth-cta">{cta ?? "Sign in"}</Link>
          <p className="mt-5 text-center text-[13px] text-muted">New distributor? <Link href="/register" className="font-medium text-accent-ink underline">Register your business</Link></p>
        </div>
        <footer className="flex justify-between gap-3"><span>Golden Cement Ghana Ltd.</span></footer>
      </section>
    </main>
  );
}
