// Ends the session here and in Keycloak, then returns to the shared sign-in; another site cannot sign someone out.
import { type NextRequest, NextResponse } from "next/server";
import * as client from "openid-client";
import { env } from "@/server/env";
import { oidc } from "@/server/oidc";
import { getSession, SESSION_COOKIE, store } from "@/server/session";

export async function GET(request: NextRequest) {
  if (request.headers.get("sec-fetch-site") === "cross-site") {
    return NextResponse.redirect(new URL("/", env.appUrl));
  }
  const back = env.moduleChooserUrl;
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
      target = back;
    }
  }
  const res = NextResponse.redirect(target);
  res.cookies.delete(SESSION_COOKIE);
  return res;
}
