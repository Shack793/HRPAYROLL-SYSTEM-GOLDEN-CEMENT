import { createRemoteJWKSet, jwtVerify } from "jose";
import { NextResponse, type NextRequest } from "next/server";
import { env } from "@/server/env";
import { store } from "@/server/session";

// The signing keys are the same on every address; a tunnel copy fetches them from Keycloak directly.
const jwks = createRemoteJWKSet(new URL(`${env.oidcInternalUrl ? `${env.oidcInternalUrl}/realms/${env.issuer.split("/realms/")[1]}` : env.issuer}/protocol/openid-connect/certs`));

/**
 * Keycloak calls this when a user signs out elsewhere or an administrator ends their session:
 * every session of this app tied to that Keycloak session is removed.
 */
export async function POST(request: NextRequest) {
  const form = await request.formData();
  const token = String(form.get("logout_token") ?? "");
  try {
    const { payload } = await jwtVerify(token, jwks, { issuer: env.issuer, audience: env.clientId });
    const events = payload.events as Record<string, unknown> | undefined;
    if (!events?.["http://schemas.openid.net/event/backchannel-logout"]) throw new Error("not a logout token");
    const removed = payload.sid ? await store.deleteBySid(String(payload.sid)) : 0;
    return NextResponse.json({ removed });
  } catch {
    return NextResponse.json({ error: "invalid logout token" }, { status: 400 });
  }
}
