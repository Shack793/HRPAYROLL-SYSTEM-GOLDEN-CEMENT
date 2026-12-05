import { BrandLockup } from "@/components/brand";
import { PlantScene } from "@/components/plant-scene";
import { financePath } from "@/lib/paths";

/** The public landing: shown to link-preview bots (see proxy.ts), and when the system or sign-in is unavailable. */
export function AuthLanding({ title, body, cta, ctaHref }: { title: string; body: string; cta?: string; ctaHref?: string }) {
  return (
    <main className="auth-layout">
      <PlantScene />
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
