import { LockKeyhole } from "lucide-react";
import Link from "next/link";
import { AuthScene } from "@/components/auth-scene";
import { BrandLockup } from "@/components/brand";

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
        <BrandLockup product="Finance, Billing & Sales" markClassName="w-[132px]" />
        <div className="auth-content">
          <span className="mb-6 inline-flex items-center gap-2 rounded-full bg-accent-soft px-3 py-1.5 text-[11px] font-semibold uppercase tracking-[.12em] text-accent-ink"><LockKeyhole className="size-3" />Your secure workspace</span>
          <h1 className="text-[clamp(32px,4vw,46px)] font-semibold leading-[1.1] tracking-[-.05em]">{title ?? "Great work starts here."}</h1>
          <p className="mt-5 text-[15px] leading-7 text-muted">{body ?? "A clearer view of your operations. A closer connection to your numbers. Sign in to bring it all together."}</p>
          {alert ? <p role="alert" className="mt-5 rounded-xl border border-warn/20 bg-warn-soft p-4 text-sm text-warn">{alert}</p> : null}
          <Link href={ctaHref ?? "/api/auth/login"} className="auth-cta">{cta ?? "Sign in to your workspace"} <span aria-hidden>↗</span></Link>
          <div className="mt-6 flex items-center justify-center gap-2 text-xs text-faint"><LockKeyhole className="size-3.5" />Protected with your organisation’s single sign-on</div>
        </div>
        <footer className="flex justify-between gap-3"><span>Finance, Billing &amp; Sales · Golden Cement Ghana Ltd.</span><span>Built for the way you work.</span></footer>
      </section>
    </main>
  );
}
