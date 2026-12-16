import type { NextRequest } from "next/server";
import { env } from "@/server/env";
import { decodeJwt } from "jose";
import { getSession, store } from "@/server/session";
import { freshToken } from "@/server/oidc";
import { crossSite } from "@/server/public-forms";
import { rateLimit } from "@/server/rate-limit";

type Context = { params: Promise<{ operation?: string[] }> };
const noStore = { "cache-control": "no-store", pragma: "no-cache" };
const problem = (status: number, code: string, detail: string) => Response.json({ code, detail }, { status, headers: noStore });

async function handle(request: NextRequest, context: Context) {
  const { operation = [] } = await context.params;
  const action = operation.join("/");
  if (!(request.method === "GET" && !action) && !(request.method === "DELETE" && !action)
      && !(request.method === "POST" && ["begin", "verify", "confirm", "disable"].includes(action))) return problem(404, "NOT_FOUND", "Unknown security action.");
  if (request.method !== "GET") {
    const refused = crossSite(request);
    if (refused) return refused;
  }
  const session = await getSession();
  const token = session ? await freshToken(session) : null;
  if (!session || !token) return problem(401, "SIGNED_OUT", "Sign in again to manage your authenticator.");
  const limit = await rateLimit(`authenticator:${request.method}:${action}`, session.sub, request.method === "GET" ? 60 : 10);
  if (!limit.allowed) return problem(429, "TOO_MANY_ATTEMPTS", "Too many attempts. Wait a minute and try again.");
  let body: string | undefined;
  if (request.method === "POST") {
    const raw = await request.text();
    if (raw.length > 2048) return problem(413, "TOO_LARGE", "This request is too large.");
    try {
      const input = raw ? JSON.parse(raw) : {};
      // Do not forward arbitrary fields or any credential secret supplied by the browser.
      body = action === "verify" ? JSON.stringify({ id: input.id, code: input.code, name: input.name })
        : ["confirm", "disable"].includes(action) ? JSON.stringify({ code: input.code }) : "{}";
    } catch { return problem(400, "INVALID_REQUEST", "Check the setup details and try again."); }
  }
  const issuer = new URL(env.issuer);
  const target = new URL(`${env.issuer.replace(/\/$/, "")}/pms-authenticator${action ? `/${action}` : ""}`);
  const headers: Record<string, string> = { authorization: `Bearer ${token}`, accept: "application/json", "content-type": "application/json" };
  if (env.oidcInternalUrl) {
    const internal = new URL(env.oidcInternalUrl);
    target.protocol = internal.protocol;
    target.host = internal.host;
    headers["x-forwarded-host"] = issuer.host;
    headers["x-forwarded-proto"] = issuer.protocol.replace(":", "");
  }
  try {
    const upstream = await fetch(target, { method: request.method, headers, body, cache: "no-store", signal: AbortSignal.timeout(15000), redirect: "error" });
    if (upstream.status === 404) return problem(503, "UNAVAILABLE", "Authenticator setup is not available yet. Please contact your administrator.");
    if (!upstream.headers.get("content-type")?.includes("application/json"))
      return problem(503, "UNAVAILABLE", "The sign-in service is unavailable. Try again shortly.");
    if (action === "disable" && upstream.ok) {
      const latest = await store.get(session.id);
      if (latest) await store.set({ ...latest, walletConfirmation: undefined });
    }
    if (action === "confirm" && upstream.ok) {
      const result = await upstream.json() as { proof: string; confirmedUntil: string };
      // The API independently verifies the signature, purpose, expiry and session binding on every use.
      const claims = decodeJwt(result.proof);
      if (claims.sub !== session.sub || claims.sid !== session.sid || claims.purpose !== "wallet-payment")
        return problem(503, "UNAVAILABLE", "Confirmation could not be completed. Please try again.");
      const latest = await store.get(session.id);
      if (!latest) return problem(401, "SIGNED_OUT", "Your session has ended. Sign in again.");
      await store.set({ ...latest, walletConfirmation: result.proof });
      return Response.json({ confirmedUntil: result.confirmedUntil }, { headers: noStore });
    }
    return new Response(await upstream.text(), { status: upstream.status, headers: { ...noStore, "content-type": "application/json" } });
  } catch { return problem(503, "UNAVAILABLE", "The sign-in service is unavailable. Try again shortly."); }
}

export const GET = handle;
export const POST = handle;
export const DELETE = handle;
