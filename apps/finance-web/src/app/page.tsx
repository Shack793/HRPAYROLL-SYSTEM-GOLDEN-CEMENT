import { redirect } from "next/navigation";
import { AuthLanding } from "@/components/auth-landing";
import { homeAddress } from "@/server/access";
import { getSession } from "@/server/session";

/**
 * The public front door for every module: the site's root address opens it, and signing out of any module comes
 * back to it. Link-preview bots (WhatsApp, Teams, Slack, LinkedIn, X...) asking for any page without a session are
 * shown this page (see proxy.ts), so a shared link carries the app's title, description and image instead of a
 * redirect to sign-in. Someone already signed in goes straight on to their own work.
 */
export default async function Welcome() {
  if (await getSession()) redirect(await homeAddress());
  return <AuthLanding title="Golden Cement SmartProSys" body="Sign in with your Golden Cement Ghana Ltd. account." />;
}
