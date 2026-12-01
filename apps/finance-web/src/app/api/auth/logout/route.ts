import { NextResponse } from "next/server";
import * as client from "openid-client";
import { env } from "@/server/env";
import { browserUrl, oidc } from "@/server/oidc";
import { getSession, SESSION_COOKIE, store } from "@/server/session";

/** Ends the session here and in Keycloak (RP-initiated logout), then returns to the shared sign-in. */
export async function GET() {
  // Every sign-out, the inactivity one included, goes straight back to the shared sign-in.
  const back = env.moduleChooserUrl;
  const session = await getSession();
  let target = back;
  if (session) {
    await store.delete(session.id);
    try {
      target = browserUrl(client.buildEndSessionUrl(await oidc(), {
        post_logout_redirect_uri: back,
        ...(session.idToken ? { id_token_hint: session.idToken } : { client_id: env.clientId }),
      }));
    } catch {
      // Keycloak unreachable: the local session is gone, which is what matters here
    }
  }
  const res = NextResponse.redirect(target);
  res.cookies.delete(SESSION_COOKIE);
  return res;
}
