import { NextResponse } from "next/server";
import * as client from "openid-client";
import { env } from "@/server/env";
import { oidc } from "@/server/oidc";
import { getSession, SESSION_COOKIE, store } from "@/server/session";
import { FINANCE_BASE_PATH } from "@/lib/paths";

/**
 * Ends the session here and in Keycloak (RP-initiated logout). ?reason=idle (the inactivity guard) is
 * carried in a one-minute cookie, because Keycloak only returns to the registered address as it is.
 */
export async function GET(request: Request) {
  const idle = new URL(request.url).searchParams.get("reason") === "idle";
  const back = idle ? `${env.appUrl}/signed-out` : env.moduleChooserUrl;
  const session = await getSession();
  let target = back;
  if (session) {
    await store.delete(session.id);
    try {
      target = client.buildEndSessionUrl(await oidc(), {
        post_logout_redirect_uri: back,
        ...(session.idToken ? { id_token_hint: session.idToken } : { client_id: env.clientId }),
      }).href;
    } catch {
      // Keycloak unreachable: the local session is gone, which is what matters here
    }
  }
  const res = NextResponse.redirect(target);
  res.cookies.delete(SESSION_COOKIE);
  if (idle) res.cookies.set("pms_signed_out", "expired", { httpOnly: true, secure: env.secureCookies, sameSite: "lax", path: `${FINANCE_BASE_PATH}/signed-out`, maxAge: 60 });
  return res;
}
