import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";
import { ACCOUNT_ACTIONS, type AccountAction, oidc, redirectUri, sealTransaction } from "@/server/oidc";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";
import { rateLimit, tooMany } from "@/server/rate-limit";
import { getSession, SIGNED_OUT_COOKIE } from "@/server/session";
import { safePath } from "@/lib/safe-path";

/**
 * Starts sign-in: Authorization Code with PKCE. The verifier, state and nonce travel in an encrypted cookie.
 * With ?action= it asks Keycloak to run an account action (change password, set up an authenticator, ...)
 * for the signed-in user, so passwords and second factors are only ever entered on Keycloak's pages.
 * ?prompt=login asks for the password and a second factor again (step-up before an approval);
 * ?mfa=1 asks only for the second factor, on top of the current sign-in (staff when MFA is required).
 * ?retry=1 signs in again after a failed sign-in: it shows the sign-in form, so a repeating failure cannot loop.
 * After someone signed out in this browser, a new sign-in goes to their home page whatever page asked for it: a page
 * left open, or reopened with Back, must not bring them straight back into what they were doing.
 * Limited to 60 starts a minute per address.
 */
export async function GET(request: NextRequest) {
  const limit = await rateLimit("login", clientIp(request.headers), 60);
  if (!limit.allowed) return tooMany(limit.retryAfter, false);
  const signedOut = request.cookies.has(SIGNED_OUT_COOKIE) && !(await getSession());
  const returnTo = signedOut ? "/" : safeReturn(request.nextUrl.searchParams.get("returnTo"));
  const prompt = request.nextUrl.searchParams.get("prompt");
  const requested = request.nextUrl.searchParams.get("action");
  const action = ACCOUNT_ACTIONS.find((a) => a === requested) as AccountAction | undefined;
  const verifier = client.randomPKCECodeVerifier();
  const state = client.randomState();
  const nonce = client.randomNonce();
  let configuration: Awaited<ReturnType<typeof oidc>>;
  try {
    configuration = await oidc();
  } catch {
    console.error("Sign-in discovery is unavailable; check the authentication service.");
    const unavailable = new URL(`${env.appUrl}/unavailable`);
    unavailable.searchParams.set("reason", "auth");
    unavailable.searchParams.set("returnTo", returnTo);
    return NextResponse.redirect(unavailable);
  }
  const url = client.buildAuthorizationUrl(configuration, {
    redirect_uri: redirectUri(),
    scope: "openid profile email",
    ...(/^[a-zA-Z0-9._@-]{1,120}$/.test(request.nextUrl.searchParams.get("login_hint") ?? "")
      ? {login_hint:request.nextUrl.searchParams.get("login_hint")!} : {}),
    code_challenge: await client.calculatePKCECodeChallenge(verifier),
    code_challenge_method: "S256",
    state,
    nonce,
    ...(prompt === "login" && !action ? { prompt: "login", acr_values: "2" } : {}),
    ...(request.nextUrl.searchParams.get("retry") === "1" && prompt !== "login" && !action ? { prompt: "login" } : {}),
    ...(request.nextUrl.searchParams.get("mfa") === "1" && prompt !== "login" && !action ? { acr_values: "2" } : {}),
    ...(["1", "2"].includes(request.nextUrl.searchParams.get("reauth") ?? "") && !action
      ? { prompt: "login", max_age: "0", ...(request.nextUrl.searchParams.get("reauth") === "2" ? { acr_values: "2" } : {}) } : {}),
    ...(action ? { kc_action: action } : {}),
  });
  const res = NextResponse.redirect(url);
  res.cookies.set("pms_auth", await sealTransaction({ verifier, state, nonce, returnTo, action }), {
    httpOnly: true, secure: env.secureCookies, sameSite: "lax", path: "/api/auth", maxAge: 600,
  });
  return res;
}

function safeReturn(v: string | null): string {
  return safePath(v);
}
