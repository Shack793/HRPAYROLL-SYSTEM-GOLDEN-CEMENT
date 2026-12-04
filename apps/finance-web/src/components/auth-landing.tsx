import { BrandLockup } from "@/components/brand";
import { financePath } from "@/lib/paths";

/** The gold panel beside the public pages (wide screens only): the title and one line about the sign-in. */
export function AuthBrandPanel() {
  return (
    <aside className="auth-brand" aria-hidden="true">
      {/* eslint-disable-next-line @next/next/no-img-element */}
      <img className="auth-brand-eagle" src={financePath("/brand/golden-cement-eagle.webp")} alt="" width={64} height={64} />
      <p className="auth-brand-title">Golden Cement SmartProSys</p>
      <span className="auth-brand-bar" />
      <p className="auth-brand-line">One sign-in for HR &amp; Payroll, Finance &amp; Billing and Plant Operations.</p>
    </aside>
  );
}

/** The public landing: shown to link-preview bots (see proxy.ts), and when the system or sign-in is unavailable. */
export function AuthLanding({ title, body, cta, ctaHref }: { title: string; body: string; cta?: string; ctaHref?: string }) {
  return (
    <main className="auth-layout">
      <AuthBrandPanel />
      <section className="auth-panel">
        <BrandLockup product="Golden Cement Ghana Ltd." markClassName="w-[72px]" />
        <div className="auth-content">
          <h1 className="auth-title">{title}</h1>
          <p className="auth-body">{body}</p>
          <a href={financePath(ctaHref ?? "/api/auth/login")} className="auth-cta">{cta ?? "Sign in"}</a>
        </div>
        <footer>© Golden Cement Ghana Ltd.</footer>
      </section>
    </main>
  );
}
