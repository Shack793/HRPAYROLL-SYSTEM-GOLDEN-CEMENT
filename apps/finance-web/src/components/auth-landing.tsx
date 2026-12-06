import { BrandLockup } from "@/components/brand";
import { financePath } from "@/lib/paths";

export const SLOGAN = "The eye of the eagle";

/** The slogan: the eagle glides across the line and the words appear in its wake (still for reduced motion). */
export function Slogan() {
  return (
    <span className="slogan">
      <span className="slogan-window"><span className="slogan-text">{SLOGAN}</span></span>
      <span className="slogan-track" aria-hidden="true">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img className="slogan-eagle" src={financePath("/brand/golden-cement-eagle.webp")} alt="" width={64} height={64} />
      </span>
    </span>
  );
}

/** The gold panel beside the public pages (wide screens only), as on the sign-in page: the system's name, its slogan and the app. */
export function AuthBrandPanel() {
  return (
    <aside className="auth-brand" aria-hidden="true">
      {/* eslint-disable-next-line @next/next/no-img-element */}
      <img className="auth-brand-eagle" src={financePath("/brand/golden-cement-eagle.webp")} alt="" width={64} height={64} />
      <div className="auth-brand-copy">
        <p className="auth-brand-title">Golden Cement SmartProSys</p>
        <span className="auth-brand-bar" />
        <p className="auth-brand-slogan"><Slogan /></p>
      </div>
      <div className="auth-brand-shot">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src={financePath("/brand/app-plant.webp")} alt="" width={1440} height={900} />
      </div>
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
        <p className="auth-slogan"><Slogan /></p>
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
