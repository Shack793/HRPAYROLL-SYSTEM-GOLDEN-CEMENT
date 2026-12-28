// Ends the session here and in Keycloak, then returns to the shared sign-in; another site cannot sign someone out.
// Keycloak is told from this server, so the browser goes straight to the welcome page; only if that fails does it go
// through Keycloak's sign-out page. The browser keeps a note that it signed out (SIGNED_OUT_COOKIE): the next sign-in
// starts on the person's home page, not on whatever page they had open, even if they come back to it with Back or an old tab.
import { type NextRequest, NextResponse } from "next/server";
import * as client from "openid-client";
import { env } from "@/server/env";
import { endKeycloakSession, oidc } from "@/server/oidc";
import { getSession, SESSION_COOKIE, SIGNED_OUT_COOKIE, store } from "@/server/session";

export async function GET(request: NextRequest) {
  if (request.headers.get("sec-fetch-site") === "cross-site") {
    return NextResponse.redirect(new URL("/", env.appUrl));
  }
  const back = env.moduleChooserUrl;
  const session = await getSession();
  let target = back;
  if (session) {
    await store.delete(session.id);
    if (!(await endKeycloakSession(session.refreshToken))) {
      try {
        target = client.buildEndSessionUrl(await oidc(), {
          post_logout_redirect_uri: back,
          ...(session.idToken ? { id_token_hint: session.idToken } : { client_id: env.clientId }),
        }).href;
      } catch {
        target = back;
      }
    }
  }
  const res = NextResponse.redirect(target);
  res.cookies.delete(SESSION_COOKIE);
  res.cookies.set(SIGNED_OUT_COOKIE, "1", { httpOnly: true, secure: env.secureCookies, sameSite: "lax", path: "/", maxAge: 7 * 24 * 60 * 60 });
  res.headers.set("cache-control", "no-store");
  return res;
}
