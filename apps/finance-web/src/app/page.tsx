import { headers } from "next/headers";
import { redirect } from "next/navigation";
import { AuthLanding } from "@/components/auth-landing";
import { ForgetSignedInWork } from "@/components/forget-signed-in-work";
import { FORGET_WORK_SCRIPT } from "@/lib/signed-in-work";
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
  // Unsent work is cleared as the page arrives (the nonce lets it past the page's script policy, see proxy.ts);
  // ForgetSignedInWork repeats it once the page is running, for arrivals that don't load the page afresh.
  const nonce = (await headers()).get("x-nonce") ?? undefined;
  return <><script nonce={nonce} dangerouslySetInnerHTML={{ __html: FORGET_WORK_SCRIPT }} /><ForgetSignedInWork /><AuthLanding title="Golden Cement SmartProSys" body="Sign in with your Golden Cement Ghana Ltd. account." /></>;
}
