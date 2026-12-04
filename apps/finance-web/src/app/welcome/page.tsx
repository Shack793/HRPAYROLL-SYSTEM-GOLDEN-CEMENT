import { AuthLanding } from "@/components/auth-landing";

/**
 * The public front door. Link-preview bots (WhatsApp, Teams, Slack, LinkedIn, X...) asking for any page
 * without a session are shown this page (see proxy.ts), so a shared link carries the app's title,
 * description and image instead of a redirect to sign-in. People are still sent straight to sign-in.
 */
export default function Welcome() {
  return <AuthLanding title="Golden Cement SmartProSys" body="Sign in with your Golden Cement Ghana Ltd. account." />;
}
