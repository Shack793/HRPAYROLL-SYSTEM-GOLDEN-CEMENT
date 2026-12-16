// Keycloak calls this when someone signs out elsewhere: every session of this app tied to that Keycloak session ends.
import { createRemoteJWKSet, jwtVerify } from "jose";
import { NextResponse, type NextRequest } from "next/server";
import { env } from "@/server/env";
import { store } from "@/server/session";
import { clientIp } from "@/server/client-ip";
import { rateLimit, tooMany } from "@/server/rate-limit";

const jwks = createRemoteJWKSet(new URL(`${env.oidcInternalUrl ? `${env.oidcInternalUrl}/realms/${env.issuer.split("/realms/")[1]}` : env.issuer}/protocol/openid-connect/certs`));

export async function POST(request: NextRequest) {
  const limit = await rateLimit("backchannel", clientIp(request.headers), 600);
  if (!limit.allowed) return tooMany(limit.retryAfter);
  try {
    const form = await request.formData();
    const token = String(form.get("logout_token") ?? "");
    if (!token || token.length > 8192) throw new Error("no logout token");
    const { payload } = await jwtVerify(token, jwks, { issuer: env.issuer, audience: env.clientId, maxTokenAge: "10 minutes" });
    const events = payload.events as Record<string, unknown> | undefined;
    if (!events?.["http://schemas.openid.net/event/backchannel-logout"]) throw new Error("not a logout token");
    if (payload.nonce !== undefined || !payload.sid) throw new Error("not a session logout token");
    const removed = await store.deleteBySid(String(payload.sid));
    return NextResponse.json({ removed });
  } catch {
    return NextResponse.json({ error: "invalid logout token" }, { status: 400 });
  }
}
