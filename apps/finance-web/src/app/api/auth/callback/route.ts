import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";
import { rateLimit, tooMany } from "@/server/rate-limit";
import { oidc, openTransaction, sessionFromTokens } from "@/server/oidc";
import { getSession, newSessionId, sessionCookie, store } from "@/server/session";
import { FINANCE_BASE_PATH } from "@/lib/paths";

/** Keycloak returns here with a code: exchange it, keep the tokens server-side, set the session cookie. */
export async function GET(request: NextRequest) {
  const limit = await rateLimit("callback", clientIp(request.headers), 60);
  if (!limit.allowed) return tooMany(limit.retryAfter, false);
  const tx = await openTransaction(request.cookies.get("pms_auth")?.value ?? "");
  if (!tx) return NextResponse.redirect(`${env.appUrl}/api/auth/login`);
  // Back from an account action (profile, password, authenticator): say how it went on the page that asked.
  const actionStatus = tx.action ? (request.nextUrl.searchParams.get("kc_action_status") ?? (request.nextUrl.searchParams.get("error") ? "error" : "success")) : null;
  const withStatus = (path: string) => actionStatus ? `${path}${path.includes("?") ? "&" : "?"}account=${encodeURIComponent(actionStatus)}&action=${encodeURIComponent(tx.action!)}` : path;
  if (tx.action && !request.nextUrl.searchParams.get("code")) {
    const res = NextResponse.redirect(`${env.appUrl}${withStatus(tx.returnTo)}`);
    res.cookies.delete({ name: "pms_auth", path: `${FINANCE_BASE_PATH}/api/auth` });
    return res;
  }
  try {
    const current = new URL(`${env.appUrl}/api/auth/callback${request.nextUrl.search}`);
    const tokens = await client.authorizationCodeGrant(await oidc(), current, {
      pkceCodeVerifier: tx.verifier, expectedState: tx.state, expectedNonce: tx.nonce,
    });
    const previous = await getSession();
    const id = newSessionId();
    const session = sessionFromTokens(id, tokens);
    await store.set(session);
    if (previous) await store.delete(previous.id);
    // Distributor sign-ins go to the portal. "customer" is the role's former name and is still honoured.
    const portalRoles = ["distributor", "customer"];
    const isDistributorOnly = session.roles.some((r) => portalRoles.includes(r))
      && !session.roles.some((r) => !portalRoles.includes(r) && !r.startsWith("default-roles") && r !== "offline_access" && r !== "uma_authorization");
    const target = isDistributorOnly && !tx.returnTo.startsWith("/portal") ? "/portal" : tx.returnTo;
    const res = NextResponse.redirect(`${env.appUrl}${withStatus(target)}`);
    res.cookies.set(sessionCookie(id));
    res.cookies.delete({ name: "pms_auth", path: `${FINANCE_BASE_PATH}/api/auth` });
    return res;
  } catch (e) {
    console.error("Sign-in failed", e);
    // Back to the sign-in form (see ?retry=1 in the login route), then on to the page that was asked for.
    return NextResponse.redirect(`${env.appUrl}/api/auth/login?retry=1&returnTo=${encodeURIComponent(tx.returnTo)}`);
  }
}
