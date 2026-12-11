import { BrandLockup } from "@/components/brand";
import { PlantScene } from "@/components/plant-scene";

export const SLOGAN = "The eye of the eagle";

/** The slogan: the eagle flies across the line, beating its wings, and the words appear in its wake (still for reduced motion). */
export function Slogan() {
  return (
    <span className="slogan">
      <span className="slogan-window"><span className="slogan-text">{SLOGAN}</span></span>
      <span className="slogan-track" aria-hidden="true">
        <span className="slogan-eagle">
          <span className="slogan-bird">
            {/* The same picture three times, cut into the far wing, the body and the near wing (globals.css). */}
            {/* eslint-disable-next-line @next/next/no-img-element */}
            {(["far", "body", "near"] as const).map((part) => <img key={part} className={`slogan-${part}`} src={"/brand/golden-cement-eagle.webp"} alt="" width={64} height={64} />)}
          </span>
        </span>
      </span>
    </span>
  );
}

/** The public landing: shown to link-preview bots (see proxy.ts), and when the system or sign-in is unavailable. */
export function AuthLanding({ title, body, cta, ctaHref }: { title: string; body: string; cta?: string; ctaHref?: string }) {
  return (
    <main className="auth-layout">
      <PlantScene />
      <section className="auth-panel">
        <BrandLockup product="Golden Cement Ghana Ltd." markClassName="w-[72px]" />
        <p className="auth-slogan"><Slogan /></p>
        <div className="auth-content">
          <h1 className="auth-title">{title}</h1>
          <p className="auth-body">{body}</p>
          <a href={ctaHref ?? "/api/auth/login"} className="auth-cta">{cta ?? "Sign in"}</a>
        </div>
        <footer>© Golden Cement Ghana Ltd.</footer>
      </section>
    </main>
  );
}
