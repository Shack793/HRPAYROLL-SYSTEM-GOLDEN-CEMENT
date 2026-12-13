import type { Metadata } from "next";
import { AuthLanding } from "@/components/auth-landing";

export const metadata: Metadata = { title: "Unavailable" };

/** What to say and the one way forward. Any reason other than "auth" or "no-access" means the system is not responding. */
function message(reason: string | undefined, returnTo: string) {
  if (reason === "auth") {
    return { title: "Sign-in is temporarily unavailable", body: "The secure sign-in service is not responding. Please try again shortly.",
      cta: "Try signing in again", ctaHref: `/api/auth/login?returnTo=${encodeURIComponent(returnTo)}` };
  }
  if (reason === "no-access") {
    return { title: "No access yet", body: "You are signed in, but your account has no work here yet. Ask your system administrator to give you a role in Manage Staff.",
      cta: "Sign out", ctaHref: "/api/auth/logout" };
  }
  return { title: "Golden Cement SmartProSys is temporarily unavailable", body: "The system is not responding. Please try again shortly.", cta: "Try again", ctaHref: returnTo };
}

/** Shown when someone cannot carry on: the system or sign-in is not responding, or the account has no work here yet. */
export default async function Unavailable({ searchParams }: { searchParams: Promise<{ reason?: string | string[]; returnTo?: string | string[] }> }) {
  const params = await searchParams;
  const first = (value?: string | string[]) => (Array.isArray(value) ? value[0] : value);
  const asked = first(params.returnTo);
  const returnTo = asked?.startsWith("/") && !asked.startsWith("//") ? asked : "/";
  return <AuthLanding {...message(first(params.reason), returnTo)} />;
}
