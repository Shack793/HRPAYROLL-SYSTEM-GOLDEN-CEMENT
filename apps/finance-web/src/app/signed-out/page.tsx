import type { Metadata } from "next";
import { cookies } from "next/headers";
import { AuthLanding } from "@/components/auth-landing";

export const metadata: Metadata = { title: "Signed out" };

const MESSAGES: Record<string, { title: string; body: string }> = {
  "auth-unavailable": { title: "Sign-in is temporarily unavailable", body: "The secure sign-in service is not responding. Please try again shortly." },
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
  return (
    <AuthLanding title={m?.title ?? "You're signed out"} body={m?.body ?? "Sign in again to carry on."}
      alert={m ? (error === "no-access" ? "Contact your administrator to request access." : "You can sign in again below.") : null}
      cta={error === "auth-unavailable" ? "Try signing in again" : undefined}
      ctaHref={error === "auth-unavailable" ? `/api/auth/login?returnTo=${encodeURIComponent(returnTo)}` : undefined} />
  );
}
